// Android 11+ cần khai báo để liệt kê giọng đọc của máy (chỉ thêm đúng khai báo này).
const fs = require('fs');
const path = require('path');
const manifest = path.join(__dirname, '..', 'android', 'app', 'src', 'main', 'AndroidManifest.xml');
if (!fs.existsSync(manifest)) {
  console.error('Không tìm thấy AndroidManifest.xml. Hãy chạy npx cap add android trước.');
  process.exit(1);
}
let xml = fs.readFileSync(manifest, 'utf8');
if (!xml.includes('android.intent.action.TTS_SERVICE')) {
  xml = xml.replace('</manifest>', '    <queries><intent><action android:name="android.intent.action.TTS_SERVICE" /></intent></queries>\n</manifest>');
  fs.writeFileSync(manifest, xml, 'utf8');
}
console.log('Đã thêm khai báo đọc giọng máy.');
