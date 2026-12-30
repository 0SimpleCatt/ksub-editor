# Vietsub Android (Rust): việc còn lại

Yêu cầu của người dùng
- App Android, chỉ có điện thoại. Viết bằng Rust.
- Thuyết minh bằng Piper TTS, giọng bé (thay cho CapCut, người dùng đã chọn).
- Có nhập/xuất SRT. Dịch bằng Gemini (key lưu trong app, có nút kiểm tra).
- Quét: âm thanh (offline) và OCR ONNX trên khung phụ đề người dùng kéo chọn.
- Giao diện: 3 tab (Chỉnh sửa, Công cụ, Hệ thống), danh sách dự án, màn hình sửa có video và timeline.
  Dùng tên, màu, biểu tượng riêng.

Đã có: src/lib.rs (chạy `cargo test`).

Còn lại
1. Khung app Android + giao diện.
2. sherpa-onnx: nhận diện tiếng Trung và Piper; OCR bằng model ONNX.
3. FFmpeg: tách khung hình/âm thanh, ghép giọng, xuất MP4.
4. Gemini.
5. Build APK (cần mạng tới crates.io và nơi tải Android SDK/NDK, hoặc dùng GitHub Actions).

Giọng bé: chưa tìm được model Piper trẻ em tiếng Việt. Tạm dùng giọng nữ rồi nâng cao độ
(piper_speed + raise_pitch), và cho phép chọn file .onnx khác. Kiểm tra giấy phép model trước khi dùng.
