# Study League - APK

Đưa toàn bộ file này lên repo GitHub (giữ thư mục .github), rồi vào Actions > Build APK > Run workflow.

Gồm:
- www/index.html: toàn bộ app.
- native/PiperTtsPlugin.java: plugin giọng Piper (sherpa-onnx). Tải giọng khi bấm Tải trong app.
- scripts/add-piper.js: gắn plugin Piper vào project Android lúc build.
- scripts/manifest-queries.js: khai báo đọc giọng máy.
- .github/workflows/build-apk.yml: workflow build APK.

Lưu ý: APK sẽ lớn hơn vì có sẵn 2 giọng tiếng Anh (khoảng 40 MB).
