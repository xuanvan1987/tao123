# Study League - APK

Cách làm trên GitHub:
1. Đưa toàn bộ file trong thư mục này lên repo (giữ nguyên thư mục `.github`).
2. Vào tab **Actions** > **Build APK** > **Run workflow**.
3. Khi xong, tải **StudyLeague-debug-apk** trong phần Artifacts, giải nén để lấy `app-debug.apk`.

Plugin dùng trong app:
- `@capacitor-community/text-to-speech` (đọc to bằng giọng máy).
- `@capacitor-community/speech-recognition` (nhận diện giọng nói khi luyện nói).
- Giọng Piper chưa có trong gói này.
