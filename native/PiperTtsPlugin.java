package com.studyleague.app;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;

/** Đọc văn bản bằng giọng Piper (VITS) chạy ngay trên máy qua sherpa-onnx. */
@CapacitorPlugin(name = "PiperTts")
public class PiperTtsPlugin extends Plugin {
    private static final String BASE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/";

    private final ExecutorService speaker = Executors.newSingleThreadExecutor();
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final AtomicInteger generation = new AtomicInteger();

    // Giữ 2 giọng trong bộ nhớ để hội thoại nam/nữ không phải nạp lại liên tục.
    private final LinkedHashMap<String, OfflineTts> engines = new LinkedHashMap<>(4, .75f, true);
    private final LinkedHashMap<String, GeneratedAudio> cache = new LinkedHashMap<>(16, .75f, true);

    @Override
    public void load() {
        network.execute(() -> {
            for (String id : bundled()) {
                try { ensureInstalled(id); } catch (Exception ignored) { }
            }
        });
    }

    private File root() { return new File(getContext().getFilesDir(), "piper"); }

    private boolean installed(String id) { return new File(new File(root(), id), ".ok").exists(); }

    private String[] bundled() {
        try {
            String[] files = getContext().getAssets().list("piper");
            if (files == null) return new String[0];
            for (int i = 0; i < files.length; i++) files[i] = files[i].replace(".tbz2", "");
            return files;
        } catch (IOException e) {
            return new String[0];
        }
    }

    private static boolean validId(String id) { return id != null && id.matches("[A-Za-z0-9_\\-]+"); }

    private synchronized void ensureInstalled(String id) throws IOException {
        if (installed(id)) return;
        try (InputStream in = getContext().getAssets().open("piper/" + id + ".tbz2")) {
            unpack(id, in);
        }
    }

    private void unpack(String id, InputStream source) throws IOException {
        File tmp = new File(root(), id + ".tmp");
        delete(tmp);
        if (!tmp.mkdirs()) throw new IOException("Không tạo được thư mục");
        String prefix = tmp.getCanonicalPath() + File.separator;
        try (TarArchiveInputStream tar = new TarArchiveInputStream(
                new BZip2CompressorInputStream(new BufferedInputStream(source)))) {
            byte[] buf = new byte[65536];
            TarArchiveEntry entry;
            while ((entry = tar.getNextTarEntry()) != null) {
                int slash = entry.getName().indexOf('/');
                String name = entry.getName().substring(slash + 1);
                if (name.isEmpty()) continue;
                File out = new File(tmp, name);
                if (!out.getCanonicalPath().startsWith(prefix)) throw new IOException("Gói giọng không hợp lệ");
                if (entry.isDirectory()) { out.mkdirs(); continue; }
                out.getParentFile().mkdirs();
                try (OutputStream os = new FileOutputStream(out)) {
                    int n;
                    while ((n = tar.read(buf)) != -1) os.write(buf, 0, n);
                }
            }
        }
        if (model(tmp) == null || !new File(tmp, "tokens.txt").exists()) throw new IOException("Gói giọng thiếu tệp");
        File dir = new File(root(), id);
        delete(dir);
        if (!tmp.renameTo(dir) || !new File(dir, ".ok").createNewFile()) throw new IOException("Không lưu được giọng");
    }

    private static File model(File dir) {
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) if (f.getName().endsWith(".onnx")) return f;
        return null;
    }

    private static void delete(File f) {
        File[] children = f.listFiles();
        if (children != null) for (File c : children) delete(c);
        f.delete();
    }

    @PluginMethod
    public void list(PluginCall call) {
        JSArray have = new JSArray();
        JSArray built = new JSArray();
        for (String id : bundled()) { built.put(id); if (!installed(id)) have.put(id); }
        File[] dirs = root().listFiles();
        if (dirs != null) for (File d : dirs) if (installed(d.getName())) have.put(d.getName());
        JSObject result = new JSObject();
        result.put("installed", have);
        result.put("bundled", built);
        call.resolve(result);
    }

    /* Bộ giọng tiếng Việt 5 người nói (MIT) trên Hugging Face, ở dạng Piper gốc. */
    private static final String CSA = "vi_VN-csa";
    private static final String CSA_URL = "https://huggingface.co/CakeByVPBank/piper-pgl-v4-vi_VN-version39_epoch39/resolve/main/vi_VN-csa-voice-piper-v3-medium.onnx";

    private InputStream fetch(String url, String id, int from, int to) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
        final long total = c.getContentLength();
        return new FilterInputStream(c.getInputStream()) {
            long done;
            int last = -1;
            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                int n = super.read(b, off, len);
                if (n > 0 && total > 0) {
                    done += n;
                    int percent = from + (int) (done * (to - from) / total);
                    if (percent != last) {
                        last = percent;
                        JSObject p = new JSObject();
                        p.put("id", id);
                        p.put("percent", percent);
                        notifyListeners("progress", p);
                    }
                }
                return n;
            }
        };
    }

    private static void copy(InputStream in, OutputStream os) throws IOException {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) != -1) os.write(buf, 0, n);
    }

    /* Một trường protobuf dạng chuỗi (độ dài dưới 128 byte). */
    private static void field(java.io.ByteArrayOutputStream out, int tag, byte[] value) throws IOException {
        out.write(tag);
        out.write(value.length);
        out.write(value);
    }

    /* sherpa-onnx cần metadata trong tệp ONNX: nối thêm ModelProto.metadata_props (trường 14). */
    private static void appendMeta(OutputStream os, String key, String value) throws IOException {
        java.io.ByteArrayOutputStream entry = new java.io.ByteArrayOutputStream();
        field(entry, 0x0A, key.getBytes("UTF-8"));
        field(entry, 0x12, value.getBytes("UTF-8"));
        java.io.ByteArrayOutputStream prop = new java.io.ByteArrayOutputStream();
        field(prop, 0x72, entry.toByteArray());
        os.write(prop.toByteArray());
    }

    private void installCsa(String id) throws Exception {
        File tmp = new File(root(), id + ".tmp");
        delete(tmp);
        if (!tmp.mkdirs()) throw new IOException("Không tạo được thư mục");
        // Dữ liệu phát âm espeak-ng lấy từ gói giọng Việt của sherpa-onnx.
        try (TarArchiveInputStream tar = new TarArchiveInputStream(new BZip2CompressorInputStream(new BufferedInputStream(
                fetch(BASE + "vits-piper-vi_VN-vais1000-medium-int8.tar.bz2", id, 0, 20))))) {
            String prefix = tmp.getCanonicalPath() + File.separator;
            TarArchiveEntry entry;
            while ((entry = tar.getNextTarEntry()) != null) {
                String name = entry.getName().substring(entry.getName().indexOf('/') + 1);
                if (!name.startsWith("espeak-ng-data/") || entry.isDirectory()) continue;
                File out = new File(tmp, name);
                if (!out.getCanonicalPath().startsWith(prefix)) throw new IOException("Gói giọng không hợp lệ");
                out.getParentFile().mkdirs();
                try (OutputStream os = new FileOutputStream(out)) { copy(tar, os); }
            }
        }
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (InputStream in = fetch(CSA_URL + ".json", id, 20, 20)) { copy(in, bytes); }
        org.json.JSONObject config = new org.json.JSONObject(bytes.toString("UTF-8"));
        org.json.JSONObject map = config.getJSONObject("phoneme_id_map");
        try (OutputStream os = new FileOutputStream(new File(tmp, "tokens.txt"))) {
            java.util.Iterator<String> keys = map.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                os.write((k + " " + map.getJSONArray(k).getInt(0) + "\n").getBytes("UTF-8"));
            }
        }
        try (OutputStream os = new FileOutputStream(new File(tmp, "model.onnx"))) {
            try (InputStream in = fetch(CSA_URL, id, 20, 99)) { copy(in, os); }
            appendMeta(os, "model_type", "vits");
            appendMeta(os, "comment", "piper");
            appendMeta(os, "language", "Vietnamese");
            appendMeta(os, "voice", "vi");
            appendMeta(os, "has_espeak", "1");
            appendMeta(os, "n_speakers", String.valueOf(config.getInt("num_speakers")));
            appendMeta(os, "sample_rate", String.valueOf(config.getJSONObject("audio").getInt("sample_rate")));
        }
        File dir = new File(root(), id);
        delete(dir);
        if (!tmp.renameTo(dir) || !new File(dir, ".ok").createNewFile()) throw new IOException("Không lưu được giọng");
    }

    @PluginMethod
    public void download(PluginCall call) {
        String id = call.getString("id");
        if (!validId(id)) { call.reject("Giọng không hợp lệ"); return; }
        network.execute(() -> {
            HttpURLConnection http = null;
            try {
                if (CSA.equals(id)) { installCsa(id); call.resolve(); return; }
                // Gói glados không có bản int8.
                String suffix = id.equals("glados") ? "" : "-int8";
                http = (HttpURLConnection) new URL(BASE + "vits-piper-" + (id.startsWith("vi_VN-") ? "" : "en_US-") + id + suffix + ".tar.bz2").openConnection();
                http.setConnectTimeout(20000);
                http.setReadTimeout(30000);
                if (http.getResponseCode() != 200) throw new IOException("HTTP " + http.getResponseCode());
                final long total = http.getContentLength();
                try (InputStream in = new FilterInputStream(http.getInputStream()) {
                    long done;
                    int last = -1;
                    @Override
                    public int read(byte[] b, int off, int len) throws IOException {
                        int n = super.read(b, off, len);
                        if (n > 0 && total > 0) {
                            done += n;
                            int percent = (int) (done * 100 / total);
                            if (percent != last) {
                                last = percent;
                                JSObject p = new JSObject();
                                p.put("id", id);
                                p.put("percent", percent);
                                notifyListeners("progress", p);
                            }
                        }
                        return n;
                    }
                }) {
                    unpack(id, in);
                }
                call.resolve();
            } catch (Exception e) {
                delete(new File(root(), id + ".tmp"));
                call.reject("Tải không thành công: " + e.getMessage());
            } finally {
                if (http != null) http.disconnect();
            }
        });
    }

    @PluginMethod
    public void remove(PluginCall call) {
        String id = call.getString("id");
        if (!validId(id)) { call.reject("Giọng không hợp lệ"); return; }
        speaker.execute(() -> {
            OfflineTts old = engines.remove(id);
            if (old != null) old.release();
            cache.clear();
            delete(new File(root(), id));
            call.resolve();
        });
    }

    private OfflineTts engine(String id) throws IOException {
        OfflineTts tts = engines.get(id);
        if (tts != null) return tts;
        ensureInstalled(id);
        File dir = new File(root(), id);
        OfflineTtsVitsModelConfig vits = new OfflineTtsVitsModelConfig();
        vits.setModel(model(dir).getAbsolutePath());
        vits.setTokens(new File(dir, "tokens.txt").getAbsolutePath());
        vits.setDataDir(new File(dir, "espeak-ng-data").getAbsolutePath());
        OfflineTtsModelConfig config = new OfflineTtsModelConfig();
        config.setVits(vits);
        config.setNumThreads(2);
        OfflineTtsConfig full = new OfflineTtsConfig();
        full.setModel(config);
        while (engines.size() >= 2) {
            String eldest = engines.keySet().iterator().next();
            engines.remove(eldest).release();
        }
        tts = new OfflineTts(null, full);
        engines.put(id, tts);
        return tts;
    }

    @PluginMethod
    public void speak(PluginCall call) {
        String id = call.getString("id");
        String text = call.getString("text", "");
        int sid = call.getInt("sid", 0);
        float rate = call.getFloat("rate", 1f);
        if (!validId(id)) { call.reject("Giọng không hợp lệ"); return; }
        final int mine = generation.get();
        speaker.execute(() -> {
            try {
                if (mine != generation.get()) { call.resolve(); return; }
                String key = id + '|' + sid + '|' + rate + '|' + text;
                GeneratedAudio audio = cache.get(key);
                if (audio == null) {
                    OfflineTts tts = engine(id);
                    int speakerId = Math.max(0, Math.min(sid, tts.numSpeakers() - 1));
                    audio = tts.generate(text, Math.max(0, speakerId), rate);
                    cache.put(key, audio);
                    if (cache.size() > 30) {
                        Map.Entry<String, GeneratedAudio> eldest = cache.entrySet().iterator().next();
                        cache.remove(eldest.getKey());
                    }
                }
                if (mine == generation.get()) play(audio, mine);
                call.resolve();
            } catch (Throwable e) {
                call.reject("Giọng ứng dụng lỗi: " + e.getMessage());
            }
        });
    }

    private void play(GeneratedAudio audio, int mine) throws InterruptedException {
        float[] samples = audio.getSamples();
        if (samples.length == 0) return;
        short[] pcm = new short[samples.length];
        for (int i = 0; i < samples.length; i++) pcm[i] = (short) (Math.max(-1f, Math.min(1f, samples[i])) * 32767);
        AudioTrack track = new AudioTrack(
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(audio.getSampleRate())
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                pcm.length * 2, AudioTrack.MODE_STATIC, 0);
        try {
            track.write(pcm, 0, pcm.length);
            track.play();
            long end = System.currentTimeMillis() + pcm.length * 1000L / audio.getSampleRate() + 1500;
            while (mine == generation.get() && track.getPlaybackHeadPosition() < pcm.length
                    && System.currentTimeMillis() < end) {
                Thread.sleep(20);
            }
            track.stop();
        } finally {
            track.release();
        }
    }

    /** Tên các giọng tiếng Việt, tiếng Anh đã tải về máy (đọc được khi không có mạng). */
    @PluginMethod
    public void deviceVoices(PluginCall call) {
        final TextToSpeech[] engine = new TextToSpeech[1];
        // Tạo mới mỗi lần để thấy ngay gói giọng vừa tải thêm.
        getActivity().runOnUiThread(() -> engine[0] = new TextToSpeech(getContext(), status ->
            getActivity().runOnUiThread(() -> {
                try {
                    if (status != TextToSpeech.SUCCESS) { call.reject("Không mở được bộ đọc của máy"); return; }
                    JSArray names = new JSArray();
                    for (Voice v : engine[0].getVoices()) {
                        String lang = v.getLocale().getLanguage();
                        boolean wanted = lang.startsWith("vi") || lang.startsWith("en");
                        boolean missing = v.getFeatures() != null
                                && v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED);
                        if (wanted && !missing && !v.isNetworkConnectionRequired()) names.put(v.getName());
                    }
                    JSObject result = new JSObject();
                    result.put("names", names);
                    call.resolve(result);
                } catch (Exception e) {
                    call.reject("Không đọc được danh sách giọng: " + e.getMessage());
                } finally {
                    if (engine[0] != null) engine[0].shutdown();
                }
            })));
    }

    @PluginMethod
    public void stop(PluginCall call) {
        generation.incrementAndGet();
        call.resolve();
    }
}
