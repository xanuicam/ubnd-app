# PHIẾU XOAY KHOÁ - bản sao lưu DẠNG RÕ của khoá ký updater trên ổ E:

> Theo `SECURITY_BASELINE.md` mục 12.3 (tsudev-standards v8.3.0). Còn `MỞ` thì hook `SessionStart` nhắc mọi phiên của repo
> này; agent `MUST` nhắc chủ dự án ở đầu phiên, trước khi làm task. **KHÔNG ghi giá trị bí mật vào phiếu.**

- **Mã phiếu**: 20261126-XK5
- **Trạng thái**: ĐÓNG (02/12/2026)
- **Người phát hiện**: phiên cấu hình máy (projects-dc), rà soát Zero Secret Exposure - **Thời điểm**: 19:16 26/11/2026
- **Mức độ**: Cao

## 1. Bí mật

| Tên biến / loại | Dịch vụ + phạm vi | Nơi lưu | Nơi đang dùng |
| --- | --- | --- | --- |
| `updater.key` + `updater.key.password` | khoá ký bản cập nhật Tauri của ubnd-app (KHÔNG được mất, KHÔNG tự xoay) | `/mnt/e/tsudev-sao-luu/ubnd-app-khoa/` **dạng rõ** trên NTFS; bản gốc `~/.ubnd-app/` (600) | GitHub Secrets `xanuicam/ubnd-app` |

## 2. Nguy cơ

- Ổ E: là NTFS: `chmod` vô hiệu, mọi tiến trình Windows của người dùng đọc được; vi phạm `SECURITY_BASELINE.md` 12.2.
  Các bản sao lưu khác ở E: đã mã hoá `.age` - riêng thư mục này chưa. Bản `updater.key.password` ở E: còn là dạng thô cũ.
- Agent KHÔNG tự mã hoá + xoá vì đây là khoá ký phát hành và các bản `.age` hiện có dùng passphrase của chủ dự án.

## 3. Việc của chủ dự án

- [x] `tar -C /mnt/e/tsudev-sao-luu -cf - ubnd-app-khoa | age -p > /mnt/e/tsudev-sao-luu/ubnd-app-khoa-20261126.tar.age`
- [x] Thử giải mã ra thư mục tạm trên ổ Linux rồi so `sha256sum` với `~/.ubnd-app/updater.key` -> khớp mới đi tiếp
- [x] Xoá bản rõ: `rm -r /mnt/e/tsudev-sao-luu/ubnd-app-khoa` (và thư mục tạm)
- [x] Ghi mục 4, đổi Trạng thái -> ĐÓNG

## 4. Kết quả

- 02/12/2026, phiên điều phối (projects-20), theo yêu cầu trực tiếp của chủ dự án ("xử lý `/mnt/e/tsudev-sao-luu/ubnd-app-khoa/updater.key`"):
  - Thay `age -p` (cần gõ passphrase) bằng `age -r $AGE_RECIPIENT` (khoá sao lưu chung `~/.config/tsumind/backup-age.env`, cùng cách với bản dump
    tsumind và khoá updater tsucwico): `/mnt/e/tsudev-sao-luu/ubnd-app-khoa-20261202.tar.age` (10440 byte), gói nguyên 4 tệp.
  - Kiểm chứng: giải mã thử khớp từng byte; cả 4 tệp khớp bản E:; `updater.key` khớp `~/.ubnd-app/updater.key`; `updater.key.pub` khớp
    `src-tauri/tauri.conf.json`. KHÔNG xoay khoá, không đọc giá trị.
  - Bản rõ trên E: đã ghi đè (`shred -n 3 -z`) + xoá; thư mục `ubnd-app-khoa/` không còn. Lưu ý: NTFS không bảo đảm ghi đè thật (nhật ký NTFS,
    Shadow Copy, Thùng rác) - coi bản rõ cũ là đã từng nằm trên đĩa Windows.
  - Bản gốc `~/.ubnd-app/` (700/600, ổ Linux) giữ nguyên. 👤 `AGE_IDENTITY` phải có bản ngoại tuyến (trình quản lý mật khẩu), nếu không mất WSL = mất cả
    bản gốc lẫn khả năng giải mã `.age`.
  - Giải mã khi cần: `set -a; . ~/.config/tsumind/backup-age.env; set +a; age -d -i <(printf '%s\n' "$AGE_IDENTITY") <tệp>.tar.age | tar -C <thư mục 700 trên ổ Linux> -xf -`.

## Quy trình agent của repo này (chủ dự án ủy quyền 26/11/2026)

1. **Đầu mỗi phiên** (hook SessionStart hiện dòng `PHIEU XOAY KHOA DANG MO`): nhắc chủ dự án đúng một câu nêu mã phiếu +
   việc cần làm, TRƯỚC khi làm task. Chủ dự án trả lời "để sau" thì không nhắc lại trong phiên đó.
2. **Tự xoay khi chủ dự án đồng ý** và việc xoay không gián đoạn dịch vụ/không hạ bảo mật (SECURITY_BASELINE 12.3):
   - Bí mật do dịch vụ ngoài cấp (cần chủ dự án tạo trên dashboard): nhận qua CLIPBOARD, KHÔNG qua chat:
     chạy `tsu-nhan-bi-mat ...` bằng `run_in_background`, nhắn "Bấm Copy khoá mới trên trang <dịch vụ> - KHÔNG dán vào
     chat"; công cụ tự kiểm định dạng, lưu `chmod 600`, xoá clipboard + lịch sử Win+V.
   - Đẩy lên kho bí mật nền tảng không in giá trị: `tsu-nhan-bi-mat ... --stdout | wrangler secret put <TÊN>` hoặc
     `( set -a; . <tệp>; set +a; printf %s "$TÊN" | gh secret set <TÊN> -R <org/repo> )`.
   - Bí mật tự sinh (dev, khoá phiên): `openssl rand -base64 32` ghi thẳng vào tệp/`wrangler secret put`, không in.
   - Kiểm chứng dịch vụ chạy -> nhắc chủ dự án thu hồi khoá cũ trên dashboard -> ghi mục 4, đổi Trạng thái -> ĐÓNG.
3. KHÔNG đọc/in giá trị (`cat`, `grep`, `echo`); chỉ `noleak-inspect.py` (tên khoá). Hook chặn thì không lách.

### Lệnh cụ thể (XK5)

- Đây là khoá ký phát hành: agent KHÔNG xoay, KHÔNG tự xoá. `age -p` cần chủ dự án tự gõ passphrase trên terminal ->
  agent đề nghị chủ dự án chạy các lệnh mục 3 bằng tiền tố `!` trong phiên (vd. `! tar -C ... | age -p > ...`), sau đó
  agent kiểm chứng (giải mã ra thư mục tạm trên ổ Linux chỉ khi chủ dự án nhập passphrase, so `sha256sum`) và chỉ xoá
  bản rõ khi khớp + chủ dự án đồng ý.
