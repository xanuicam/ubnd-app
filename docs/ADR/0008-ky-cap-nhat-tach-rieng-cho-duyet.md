# ADR-0008 - Ký bản cập nhật ở job riêng, chờ chủ dự án duyệt

- Ngày: 25/12/2026
- Trạng thái: Chấp nhận
- Liên quan: ADR-0004 (cập nhật tự động), `docs/PHAT_HANH.md`

## Bối cảnh

Ai có khoá ký cập nhật thì đẩy được phần mềm tới mọi máy đã cài. Trước đây khoá nằm ở secret cấp repo và được nạp vào
chính bước `tauri build`, nơi chạy build script và macro của mọi crate phụ thuộc. Một phụ thuộc bị chiếm, hoặc một
workflow lạ được thêm vào repo, đều đọc được khoá.

## Quyết định

1. Workflow `phat-hanh` tách ba job: `build` (chạy mã phụ thuộc, `--no-sign`, không thấy khoá), `ky` (thấy khoá, không
   biên dịch, không có quyền ghi repo), `phat-hanh` (ghi được bản phát hành nháp, không thấy khoá).
2. Khoá chỉ ở Environment `release`: chủ dự án duyệt từng lần, chỉ thẻ `v*`, quản trị viên không vượt được.
3. Chữ ký gắn phiên bản (`signer sign --app-version`) và app bật `requireSignedVersion`: `latest.json` không được ký,
   nên thiếu điều này thì kẻ sửa được nó có thể ghép số phiên bản mới với bộ cài cũ có lỗ hổng. Bật được ngay vì chưa có
   bản nào tới người dùng.
4. `scripts/kiem-chu-ky.mjs` kiểm chữ ký bằng khoá công khai trong app trước khi tạo bản nháp.
5. Đổi khoá ký ngày 25/12/2026: bản gốc của khoá cũ bị mất. Không cần bước chuyển tiếp trong `docs/PHAT_HANH.md` vì
   chưa có bản nào công bố (`v0.1.0` chỉ là bản nháp, 0 lượt tải). Bản nháp đó ký bằng khoá cũ, `MUST NOT` công bố.

## Hệ quả

- Mỗi bản phát hành có hai điểm chủ dự án bấm: duyệt ký, rồi Publish.
- Chạy tay workflow cho bộ cài chưa ký: thử cài đặt được, không thử được cập nhật.
