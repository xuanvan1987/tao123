// Gắn giọng Piper vào dự án Android (chạy sau `npx cap add android`).
const fs = require('fs');
const path = require('path');

const root = path.join(__dirname, '..');
const app = path.join(root, 'android', 'app');
if (!fs.existsSync(app)) {
  console.error('Chưa có thư mục android. Hãy chạy `npx cap add android` trước.');
  process.exit(1);
}
const SHERPA = '1.12.28';
const RELEASES = 'https://github.com/k2-fsa/sherpa-onnx/releases/download';
// Hai giọng đóng sẵn trong APK (dữ liệu huấn luyện thuộc phạm vi công cộng).
const BUNDLED = ['ljspeech-medium', 'norman-medium'];

async function download(url, file) {
  if (fs.existsSync(file)) return;
  console.log('Tải', url);
  const res = await fetch(url);
  if (!res.ok) throw new Error(`HTTP ${res.status}: ${url}`);
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file + '.part', Buffer.from(await res.arrayBuffer()));
  fs.renameSync(file + '.part', file);
}

(async () => {
  const java = path.join(app, 'src', 'main', 'java', 'com', 'studyleague', 'app');
  fs.mkdirSync(java, { recursive: true });
  for (const f of ['MainActivity.java', 'PiperTtsPlugin.java']) fs.copyFileSync(path.join(root, 'native', f), path.join(java, f));

  await download(`${RELEASES}/v${SHERPA}/sherpa-onnx-${SHERPA}.aar`, path.join(app, 'libs', 'sherpa-onnx.aar'));
  for (const id of BUNDLED) {
    await download(`${RELEASES}/tts-models/vits-piper-en_US-${id}-int8.tar.bz2`,
      path.join(app, 'src', 'main', 'assets', 'piper', `${id}.tbz2`));
  }

  const gradle = path.join(app, 'build.gradle');
  const text = fs.readFileSync(gradle, 'utf8');
  if (!text.includes('sherpa-onnx.aar')) {
    fs.writeFileSync(gradle, text + `
android {
    defaultConfig {
        ndk { abiFilters "arm64-v8a", "armeabi-v7a" }
    }
}
dependencies {
    implementation files('libs/sherpa-onnx.aar')
    implementation platform('org.jetbrains.kotlin:kotlin-bom:1.9.24')
    implementation 'org.jetbrains.kotlin:kotlin-stdlib'
    implementation 'org.apache.commons:commons-compress:1.26.2'
}
`);
  }
  console.log('Đã gắn giọng Piper.');
})().catch(e => { console.error(e.message); process.exit(1); });
