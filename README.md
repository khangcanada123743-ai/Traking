# TrackVN Super App — Android APK Project (v8 — Trọn bộ 10 Dịch vụ Cookie Shopee)

Ứng dụng Android **TrackVN Live** bản v8 đã tích hợp đầy đủ **5 nhóm tiện ích riêng biệt**, bao gồm trọn bộ **10 Dịch vụ Cookie Shopee**:
1. **Tra mã vận đơn** (SPX, GHN +4 số cuối SĐT, Cookie Shopee, Cookie J&T/JVT)
2. **Thêm Voucher Shopee** (lưu 1 hoặc hàng loạt tài khoản)
3. **Quét Voucher Người Mới (NEW)** (tự động quét, báo chuông video + tự lưu hàng loạt)
4. **Đăng nhập bằng mã QR** (giải mã QR offline bằng ZXing + dán ảnh/Universal Link)
5. **Bộ 10 Dịch vụ Cookie Shopee (Mới ở v8)**:
   - Làm mới `F → ST`
   - Đổi Mật Khẩu
   - Check đơn GTC SLL
   - Sửa Địa Chỉ
   - Xác nhận & Đánh Giá 5*
   - Check Voucher
   - Check Nhóm Mã
   - Check Acc Shopee
   - Check Xu Shopee
   - Tạo Link Mở Mã 120k

## Cách xuất tệp `.apk` qua GitHub Actions
1. Giải nén tệp zip này và tải toàn bộ thư mục lên kho **GitHub** của bạn.
2. Mở tab **Actions** → chọn **Build TrackVN Live Android APK** → bấm **Run workflow**.
3. Đợi khoảng 2 phút, tải tệp `app-debug.apk` ở mục **Artifacts** và cài trực tiếp lên điện thoại Android.

## Mới ở bản v9
- **Lấy Cookie Shopee bằng mã QR (`ShopeeQrCookieGetter.java`)**: Ngay trong mục **Đăng nhập QR**, thêm khung **Lấy Cookie Shopee bằng mã QR** để tạo mã QR (vẽ QR offline bằng ZXing nếu API chỉ trả `qrcode_id`), tự động kiểm tra trạng thái mỗi 2,5 giây (`WAITING` → `SCANNED` → `CONFIRMED`), xuất Cookie `SPC_ST=...`, sao chép nhanh hoặc bấm **+ Lưu vào Kho Cookie** dùng chung cho toàn bộ tiện ích.

## Mới ở bản v10
- **Tiện ích Thuê OTP qua API Web (`OtpApiClient.java`)**: Hỗ trợ thêm API Key & URL của bất kỳ web thuê OTP nào (có sẵn mẫu ViOTP, ChoThueSimCode, FunOTP, SMS-Activate và chế độ Tùy chỉnh), kiểm tra số dư, thuê số mới, tự động quét mã OTP mỗi 3 giây, sao chép nhanh SĐT/OTP và phát chuông video + thông báo APK ngay khi có mã.

## Mới ở bản v11
- **Tiện ích Thuê Mail qua API Web (`MailApiClient.java`)**: Hỗ trợ thêm API Key & URL của bất kỳ web thuê/mua Email nào (có sẵn mẫu **DongVanFB**, **Kopeechka**, **1secmail** và chế độ **Tùy chỉnh**), lấy Email + Mật khẩu, tự động đọc hộp thư mỗi 4 giây, tách mã OTP & link xác minh rồi báo chuông video + thông báo APK.

## Mới ở bản v12
- **Tiện ích Đọc hòm thư (`MailReaderClient.java`)**: Hỗ trợ dán 1 hoặc nhiều tài khoản dạng `email|password|refresh_token|client_id` (giao diện tối xanh teal trực quan theo bố cục đọc mail Hotmail/Outlook).
- **2 chế độ đọc trực tiếp trên Android**:
  - **OAuth2 (IMAP XOAUTH2)**: Đổi `refresh_token` + `client_id` qua Microsoft OAuth2 và đọc trực tiếp hộp thư `INBOX` / `Junk` từ `outlook.office365.com:993` bằng TLS `SSLSocket` (giải mã Base64, Quoted-Printable, RFC 2047 UTF-8).
  - **Graph API**: Gọi trực tiếp `graph.microsoft.com/v1.0/me/mailFolders/inbox/messages` (và `junkemail` khi bật quét thư rác). Nếu bật cả 2 chế độ, ứng dụng tự ưu tiên Graph API và fallback sang OAuth2 IMAP.
- **Tự động tách mã OTP & Link xác minh**, xem toàn bộ nội dung văn bản hoặc HTML cô lập an toàn (`<iframe sandbox="">`), hỗ trợ **Tự đọc lại** mỗi 5s / 10s / 15s và báo chuông video + thông báo APK khi có thư mới.
- Hỗ trợ tùy chọn **URL API trung gian** trong mục Cấu hình nâng cao.

## Mới ở bản v13
- **Logo & Icon ứng dụng mới**: Đã cắt và nhúng trực tiếp logo **TrackVN Live** làm icon launcher Android (`mipmap-mdpi` đến `mipmap-xxxhdpi`, cả bản thường và bản tròn `ic_launcher_round`) cũng như hiển thị ngay trên thanh tiêu đề trong app (`assets/logo.png`).
