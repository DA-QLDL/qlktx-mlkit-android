# KTX Hóc Môn – Android ML Kit (P21)

Ứng dụng Android bọc trang web QLKTX chính thức và bổ sung chức năng **chọn ảnh CCCD → đọc QR trước → nhận dạng chữ bằng Google ML Kit nếu QR không đọc được → xem và sửa → điền vào biểu mẫu**.

## Không mất phí dịch vụ OCR

- Sử dụng mô hình Google ML Kit Text Recognition (Latin/Vietnamese) **đóng gói sẵn trong ứng dụng** và Barcode Scanning (QR) đóng gói sẵn.
- Ảnh được đọc trên điện thoại, không tải lên FPT hay Supabase để OCR.
- Không yêu cầu API key, không cần thêm biến môi trường Vercel hoặc chạy SQL.
- **Không cam kết mọi ảnh đều đọc đúng**, nhất là ảnh photocopy mờ, ảnh quá nhỏ hoặc CCCD mới không có địa chỉ ở mặt trước.

## Tách biệt hai phần

1. **Web P21:** đưa 5 tệp của ZIP web lên repo QLKTX hiện đang triển khai qua Vercel.
2. **Ứng dụng Android:** tạo **repo GitHub riêng** (ví dụ `qlktx-mlkit-android`) và tải toàn bộ nội dung thư mục dự án này lên đó.

Không đưa cả dự án Android vào thư mục gốc của repo website và không thay thế tệp SQL nào.

## Biên dịch APK miễn phí trên GitHub Actions

1. Tạo một GitHub repository mới để chứa mã nguồn Android này.
2. Tải **toàn bộ** nội dung dự án vào repo (gồm thư mục ẩn `.github/workflows`).
3. Mở tab **Actions → Build QLKTX ML Kit APK → Run workflow**.
4. Khi workflow hoàn tất, mở lượt chạy và tải artifact `QLKTX-MLKit-Android-debug-APK`.
5. Giải nén artifact, chuyển tệp `.apk` vào điện thoại Android và cài đặt. Hệ thống có thể yêu cầu bật quyền cài ứng dụng từ nguồn này.
6. Mở app, đăng nhập QLKTX, chọn **Thêm công nhân → biểu tượng chọn ảnh** hoặc vào biểu mẫu đăng ký vào/ra rồi chọn ảnh CCCD.
7. Chọn tối đa hai ảnh, đợi ML Kit đọc QR hoặc chữ; **xác minh và sửa** các trường trước khi nhấn "Điền vào biểu mẫu".

APK debug này dành để **kiểm thử nội bộ**. Để triển khai diện rộng cần ký release và kiểm thử camera, quyền riêng tư, đăng nhập và trình duyệt trên thiết bị thực tế.

## Biên dịch bằng Android Studio

- Mở thư mục dự án như một Android Gradle project.
- JDK 17, Android SDK Platform 35 và Android Studio/Gradle tương thích với AGP 8.7.3.
- Sync Gradle, Build → Build APK(s) (hoặc chạy `gradle :app:assembleDebug` sau khi cấu hình Android SDK).
- Kết quả tại `app/build/outputs/apk/debug/app-debug.apk`.

## Bảo mật

- Cầu nối WebView dùng `WebViewCompat.addWebMessageListener` giới hạn chính xác `https://ql-ktx-hoc-mon.vercel.app`; không dùng `addJavascriptInterface` không giới hạn nguồn.
- Ảnh được chọn bằng giao diện Android; không có mã gửi ảnh lên OCR Cloud. Kết quả chữ chỉ đi tới trang QLKTX cùng tên miền để người dùng kiểm tra.
- Không ghi nhật ký chứa CCCD, không tự lưu hoặc gửi hồ sơ trước khi người dùng xác nhận.
- Nếu miền website thay đổi, **phải sửa hằng `ORIGIN` và `HOME` trong `MainActivity.java`** rồi biên dịch lại. Không mở rộng cầu nối tới mọi miền.

## Phạm vi và giới hạn

- **Quét QR bằng camera** vẫn sử dụng chức năng hiện có trên website. Android WebView xin quyền camera riêng nếu cần.
- **Google ML Kit chỉ chạy trong ứng dụng Android**. Người dùng truy cập website qua Chrome/Cốc Cốc bình thường sẽ không có phần OCR ML Kit; các luồng của website vẫn giữ nguyên.
- Có thể cần đăng nhập lại trong app Android vì bộ nhớ trình duyệt của ứng dụng khác Chrome.
- Chưa thử nghiệm APK trên thiết bị thực tế trong môi trường tạo gói; cần làm bước build và kiểm thử ở trên.

## Thông tin kỹ thuật

- Google ML Kit Text Recognition v2: `com.google.mlkit:text-recognition:16.0.1`
- ML Kit Barcode Scanning: `com.google.mlkit:barcode-scanning:17.3.0`
- WebViewCompat origin-safe listener: `androidx.webkit:webkit:1.13.0`
- Android API tối thiểu: 23
- Kết nối: web QLKTX HTTPS; ML Kit đọc offline ngay trên thiết bị sau khi cài.
