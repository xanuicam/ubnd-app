# ADR-0006 - Vỏ Android (pha A2b)

- Ngày: 30/11/2026
- Trạng thái: Chấp nhận (A2b-1); A2b-2 chấp nhận ở ADR-0007
- Liên quan: ADR-0002 (Android 7.0+, minSdk 24), ADR-0004 (điều hướng), ADR-0005 (cửa sổ riêng theo ứng dụng),
  ADR 009 của repo chính (OIDC + PKCE cho mã native)

## Bối cảnh

Repo chính đã có nhà cung cấp OIDC (A2a, sau cờ `OIDC_ENABLED`, mặc định TẮT). Vỏ Windows là WebView nạp thẳng origin
của hệ thống, đăng nhập bằng cookie như trình duyệt. Android dùng cùng mô hình, cộng yêu cầu bảo mật thiết bị của chủ dự
án (27/11/2026): chặn chụp màn hình, khoá sinh trắc, refresh token gắn khoá phần cứng.

A2b tách làm hai bước để mỗi PR kiểm được:

- **A2b-1 (ADR này, chấp nhận)**: đích Android cho vỏ hiện có - WebView nạp `dieuhanh.`, chính sách điều hướng của
  ADR-0004, cấu hình nền tảng chặt. Không mã native gọi API, không token.
- **A2b-2 (đề xuất)**: plugin Kotlin đăng nhập native (Custom Tab + OIDC PKCE), refresh token trong Android Keystore
  mở khoá bằng BiometricPrompt. Chỉ khi đó mới bật `OIDC_ENABLED` trên máy chủ.

## Quyết định (A2b-1)

1. **Dự án Android commit trong repo** (`src-tauri/gen/android`, trước đây bị `.gitignore` bỏ qua): manifest,
   `MainActivity`, cấu hình mạng là mã nguồn bảo mật của vỏ, phải đi qua PR. `gen/schemas` vẫn bỏ qua (sinh mỗi lần build).
2. **Một WebView**: Tauri di động không có nhiều cửa sổ. Ô "ứng dụng khác" (ADR-0005) mở bằng **trình duyệt hệ thống**
   - có thanh địa chỉ, SSO của `id.` chạy ở đó. Không nạp vào WebView chính (chính sách cửa sổ chính sẽ lại trả
   `MoCuaSoUngDung` cho mọi điều hướng trong origin đó ⇒ vòng lặp). Liên kết ngoài, `mailto:`, `tel:` như ADR-0004.
3. **Mạng**: cấm cleartext ở MỌI bản (kể cả debug - vỏ không có dev server cục bộ, chỉ nạp HTTPS từ xa);
   `network_security_config.xml` chỉ tin CA **hệ thống** - CA người dùng tự cài (công cụ chặn bắt, hồ sơ lạ) không giải
   mã được lưu lượng của app.
4. **Không sao lưu**: `allowBackup=false`, `fullBackupContent=false`, `dataExtractionRules` loại trừ mọi miền ở cả sao
   lưu đám mây lẫn chuyển máy. Cookie phiên WebView (và token của A2b-2) không được rời máy.
5. **`FLAG_SECURE` toàn app** + tắt ảnh màn "Gần đây" (Android 13+). Trang không có IPC nên vỏ không biết màn nào chứa
   dữ liệu công dân - mà hầu hết các màn đều có. Đổi ý (chỉ chặn một số màn) cần IPC từ trang ⇒ phải có ADR mới, vì mở
   IPC là nới bề mặt tấn công (ADR-0004 mục 1).
6. **Bỏ khai báo Android TV** (`leanback`) mà mẫu Tauri sinh sẵn: ngoài phạm vi ADR-0002.
7. **Chuỗi cung ứng**: `gradle-wrapper.jar` đối chiếu băm chính thức của Gradle; `gradle-wrapper.properties` ghim
   `distributionSha256Sum`. Cập nhật Gradle = cập nhật cả URL lẫn băm trong cùng PR.
8. **Định danh** `vn.xanuicam.dieuhanh` (như Windows, ADR-0004 mục 5) - bất biến sau khi lên cửa hàng.

## A2b-2 (đã quyết ở ADR-0007 - phần dưới là đề xuất gốc)

- Plugin Kotlin trong `gen/android`: Custom Tab mở `https://id.xanuicam.vn/authorize?...` (PKCE S256, `state` ≥ 16 ký
  tự, `nonce`), bắt `vn.xanuicam.dieuhanh:/callback` bằng intent-filter riêng, kiểm `iss` + `state`, đổi mã ở
  `/api/oidc/token` (form-urlencoded, không cookie). Access token chỉ ở bộ nhớ, gửi qua `Authorization: Bearer`.
- Refresh token mã hoá AES-GCM bằng khoá Android Keystore `setUserAuthenticationRequired(true)` +
  `setInvalidatedByBiometricEnrollment(true)`, mở bằng BiometricPrompt `BIOMETRIC_STRONG` (StrongBox nếu có).
- Lệnh IPC duy nhất (nếu cần) chỉ cấp cho origin `dieuhanh.` qua capability có `remote.urls` đích danh.
- Máy chủ: sinh khoá P-256 vào `OIDC_SIGNING_KEY`, đặt `OIDC_ENABLED=true` (ADR 009 mục "Bật ở A2b"), kiểm JWKS không có `d`.
- Khoá ký tải lên Play: chủ dự án tự tạo/giữ mật khẩu; agent không tự xoay khoá ký.

## Hệ quả

- Build Android cần SDK + NDK 27 + target Rust `aarch64/armv7/x86_64/i686-linux-android`.
- Chụp màn hình để hướng dẫn sử dụng phải làm trên web hoặc vỏ Windows.
- Ô ứng dụng khác trên Android đòi đăng nhập SSO một lần trong trình duyệt (phiên trình duyệt tách khỏi WebView).
