# ADR-0007 - Đăng nhập ứng dụng (OIDC + PKCE) và khoá sinh trắc trên Android (pha A2b-2)

- Ngày: 30/11/2026
- Trạng thái: Chấp nhận
- Liên quan: ADR-0006 (vỏ Android, mục "A2b-2"), ADR 009 của repo chính (OIDC + PKCE cho mã native), RFC 8252, RFC 7636,
  RFC 9207, RFC 7009, OpenID Connect Core 1.0

## Bối cảnh

Repo chính có nhà cung cấp OIDC sau cờ `OIDC_ENABLED` (client tĩnh `ubnd-app-android`, redirect
`vn.xanuicam.dieuhanh:/callback`, refresh token mờ xoay vòng mỗi lần dùng, trần phiên 12 giờ). Chủ dự án yêu cầu
(27/11/2026) khoá sinh trắc và refresh token gắn khoá phần cứng.

Trang `dieuhanh.` trong WebView đăng nhập bằng cookie SSO như trình duyệt; ADR 009 cấm đổi bearer native thành cookie
(rửa phiên). Vì vậy phiên ứng dụng **không** đăng nhập hộ trang web. Nó dành cho tính năng native (bộ quét QR xác nhận
đăng nhập ở pha sau). Chủ dự án chốt hướng này ngày 30/11/2026: khoá sinh trắc cho cả app, token native cất sẵn chờ QR.

## Quyết định

1. **Khoá màn hình riêng của app** (`KhoaActivity`): app khởi động ở trạng thái KHOÁ và khoá lại khi đã ở nền
   ≥ 60 giây (đủ để chọn tệp hoặc chụp ảnh từ WebView mà không bị hỏi lại; riêng lúc đang ở Custom Tab đăng nhập thì
   được miễn tới 10 phút). Khoá thì access/refresh token bị xoá khỏi bộ nhớ.
   - Có phiên ứng dụng đã cất: BiometricPrompt `BIOMETRIC_STRONG` với `CryptoObject`. Một lần chạm vừa mở app vừa
     giải mã phiên. Nút phụ "Dùng mã khoá máy" mở app nhưng phiên ứng dụng vẫn đóng.
   - Chưa có phiên: sinh trắc hoặc mã khoá máy (Android 11+: `BIOMETRIC_STRONG | DEVICE_CREDENTIAL`; Android 7-10:
     `BIOMETRIC_WEAK | DEVICE_CREDENTIAL`, giới hạn của `androidx.biometric`). Ở đây chỉ là cổng giao diện, không giải
     mã gì.
   - **Máy không đặt khoá màn hình thì không mở**: app chứa dữ liệu công dân, mất máy không khoá là lộ. Màn khoá chỉ dẫn
     vào Cài đặt bảo mật. Muốn nới điều này phải có ADR mới.
2. **Refresh token mã hoá lai trong Android Keystore** (`KhoToken`). Mỗi lần ghi sinh một khoá AES-256-GCM ngẫu nhiên
   để mã hoá token, rồi bọc khoá AES bằng RSA-2048 OAEP (SHA-256, MGF1-SHA1 để tương thích Keystore trước Android 13).
   Cặp RSA nằm trong Keystore, ưu tiên StrongBox, khoá riêng có `setUserAuthenticationRequired(true)` (xác thực cho
   từng lần dùng, Android 11+ chỉ nhận `AUTH_BIOMETRIC_STRONG`) và `setInvalidatedByBiometricEnrollment(true)`.
   - Vì sao không dùng khoá AES gắn sinh trắc: refresh token xoay mỗi lần làm mới nên phải ghi lại thường xuyên. Khoá
     AES đòi xác thực thì lần ghi nào cũng phải hỏi vân tay. Khoá công khai thì ghi được bất cứ lúc nào nhưng không giải
     mã được gì.
   - Bản refresh token mới **luôn được cất ngay**, kể cả khi app vừa bị khoá giữa lúc đang làm mới. Nếu bỏ bản mới,
     bản cũ trên đĩa trở thành "token dùng lại" và máy chủ huỷ cả phiên.
   - Thêm vân tay hoặc khuôn mặt mới vào máy làm khoá riêng hỏng vĩnh viễn, phải đăng nhập lại. Người mượn máy không
     tự đăng ký vân tay của mình để mở phiên của cán bộ được.
   - Máy không có sinh trắc lớp mạnh thì **không cất** token (không hạ xuống cất không bảo vệ). Phiên chỉ sống trong bộ
     nhớ tới lần khoá kế tiếp.
   - Không dùng `EncryptedSharedPreferences`: thư viện `security-crypto` đã ngừng phát triển, và nó không gắn sinh trắc.
     ADR 009 mục 5 ghi tên thư viện này như một ví dụ; quyết định này thay thế ví dụ đó.
3. **Đăng nhập ứng dụng bằng Custom Tab** (RFC 8252 mục 8.12; trang đăng nhập không chạy trong WebView). Tham số:
   PKCE S256 với verifier 32 byte ngẫu nhiên, `state` và `nonce` 32 byte. Verifier chỉ nằm trong bộ nhớ, dùng một lần,
   hạn 10 phút. Callback được kiểm theo thứ tự: đúng đường dẫn → có lượt đang chờ → còn hạn → `state` khớp (so sánh
   thời gian hằng) → `error` → `iss` = issuer (RFC 9207; thiếu cũng từ chối) → `code`.
   - Đổi mã ở `/api/oidc/token` (form-urlencoded, không cookie, không theo chuyển hướng, chỉ HTTPS tới
     `id.xanuicam.vn`).
   - id_token được kiểm `iss`, `aud` (mảng nhiều aud thì bắt buộc `azp`), `nonce`, `exp`/`iat` (lệch tối đa 120 giây),
     `sub`. **Không kiểm chữ ký**: id_token nhận trực tiếp từ token endpoint qua TLS, OIDC Core mục 3.1.3.7 điểm 6 cho
     phép như vậy.
   - Access token chỉ ở bộ nhớ, làm mới single-flight. Gặp `invalid_grant` thì xoá phiên trên máy.
4. **Không mở IPC cho trang web**. Lối vào là màn native "Bảo mật ứng dụng" (`BaoMatActivity`), mở từ lối tắt khi
   nhấn giữ biểu tượng app. Màn này chạy ở task riêng, vì launcher mở lối tắt bằng `CLEAR_TASK`; chung task thì WebView
   đang làm dở sẽ bị xoá. Màn có: đăng nhập, kiểm tra phiên (`/userinfo`), đăng xuất.
5. **Đăng xuất ứng dụng**: xoá token và cặp khoá trên máy ngay, rồi gọi `/api/oidc/revoke` (RFC 7009). Nếu mất mạng
   thì phiên phía máy chủ tự hết trong tối đa 12 giờ.
6. **Thư viện thêm**: `androidx.biometric:biometric:1.1.0`, `androidx.browser:browser:1.8.0` (AndroidX chính thức).
   `org.json:json` chỉ dùng trong unit test JVM, không vào APK. Mã mới viết bằng Kotlin, như `MainActivity` sẵn có.
   Phần Rust của vỏ không đổi.

## Kiểm chứng

- Unit test JVM `app/src/test/.../OidcTest.kt`: vector chuẩn S256 của RFC 7636, URL uỷ quyền (verifier không bao giờ
  xuất hiện trong URL), mọi nhánh từ chối của callback và id_token, phản hồi token lỗi. CI job `android` chạy bộ test
  này.
- Trên máy thật (chủ dự án): khoá khi mở app hoặc quay lại sau 60 giây; máy không đặt khoá thì bị chặn; đăng nhập qua
  lối tắt; khoá rồi mở bằng vân tay thì "Kiểm tra phiên" ra đúng tên; thêm vân tay mới thì phải đăng nhập lại.

## Hệ quả

- Bật được `OIDC_ENABLED` trên máy chủ (ADR 009 mục "Bật ở A2b") sau khi A2a đã merge.
- Người dùng có hai phiên tách biệt: phiên trang web (cookie trong WebView) và phiên ứng dụng (native).
- DPoP (gắn token với khoá thiết bị) và Play Integrity để ở A2c, theo ADR 009.
