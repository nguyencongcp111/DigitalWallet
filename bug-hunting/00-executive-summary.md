# 00 — Executive Summary — DigitalWallet Bug Hunting (20/12/2026)

## Phạm vi và phương pháp

- **Mã nguồn:** `main` @ `a42ca04` — API Gateway, Auth, Payment, Wallet & Ledger, FDS, Bank Payment Simulator, web app.
- **Phase A (tĩnh):** truy vết controller → service → repository → schema cho mọi luồng, cả nhánh lỗi.
- **Phase B (động):** 11 PoC trên stack dev local (`localhost`), dữ liệu riêng tiền tố `BUGHUNTER_`, đọc DB chỉ-đọc,
  `docker pause` ngắn (đã được phép) để giả lập timeout. Môi trường được xác minh trước (`phase0-environment-recon.md`):
  Docker local, image khớp từng byte với source, không có endpoint ngoài.
- **Không sửa** source, schema, migration, cấu hình hay dữ liệu có sẵn. Dữ liệu không thuộc BUGHUNTER được đối chiếu trước/sau:
  **không thay đổi** (59 tài khoản, 59 ví tổng 333.100.000 ₫, số giao dịch theo trạng thái giữ nguyên; ledger cân).

## Kết quả

| Mức | Số lượng | Finding |
|---|---|---|
| Critical | 0 | — |
| High | 3 | BH-01 vượt hạn mức ngày · BH-02 bypass filter API nội bộ (tạo tiền) · BH-03 secret mặc định ⇒ giả mạo JWT |
| Medium | 4 | BH-04 FDS trả dữ liệu lỗi bị coi là an toàn · BH-05 thiếu số dư ⇒ mất luật rút cạn · BH-06 khoá tài khoản người khác · BH-07 step-up chỉ là cờ client |
| Low | 8 | BH-08 … BH-15 |
| Informational | 4 | BH-16 … BH-19 |

Trạng thái: **12 Confirmed** bằng PoC hoặc thực thi (BH-01 … BH-12; BH-04 bằng harness offline), **3 Potential**
(BH-13, BH-14, BH-15 — chỉ có bằng chứng tĩnh), **4 Informational** (BH-16 quan sát trong PoC, BH-17 … BH-19 từ cấu hình / code).

## Điểm chính

1. **Lõi tài chính đứng vững dưới tấn công đồng thời.** Double spending, Idempotency-Key trùng, OTP dùng nhiều lần / đồng thời,
   đổi email khi đang xác minh, race giữa verify / cancel / step-up, IDOR, timeout Wallet/BPS: **không tái hiện được lỗi**.
   Ledger luôn cân, số dư luôn khớp ledger, không có ví âm, mỗi giao dịch ghi sổ đúng một lần.
2. **Lỗ hổng nằm ở quy tắc nghiệp vụ và ranh giới tin cậy, không ở sổ cái:**
   - Hạn mức 200 triệu/ngày bị vượt (250 triệu chuyển thành công) vì giao dịch chờ OTP không được tính (BH-01).
   - Lớp bảo vệ `/internal/**` bị vượt bằng `;x=1` hoặc `%69`: từ trong mạng nội bộ đã ghi có 1 ₫ vào ví thử **không qua
     Payment, không qua ngân hàng** (BH-02). Kiểm tra integrity hiện tại không phát hiện vì sổ vẫn cân.
   - JWT ký bằng secret mặc định trong repo được chấp nhận; gateway mở trên mọi interface (BH-03).
3. **Chính sách Conditional Fail-open bị lách ở hai chỗ:** kết quả FDS lệch (`LOW` + điểm 0.99, `high` chữ thường…) không
   kích hoạt step-up hoặc làm kẹt giao dịch (BH-04); khi Wallet chậm, FDS mất tín hiệu "rút cạn số dư" nhưng vẫn ghi
   `EVALUATED` (BH-05).

## Khuyến nghị ưu tiên

1. Sửa `InternalTokenFilter` (BH-02) và bỏ secret mặc định + bind cổng vào localhost (BH-03) **trước khi** mở stack ra mạng.
2. Giữ chỗ và kiểm tra lại hạn mức nguyên tử (BH-01).
3. Kiểm tra chặt kết quả FDS và xử lý feature thiếu như `NOT_EVALUATED` (BH-04, BH-05).
4. Thêm đối soát chéo Payment ↔ Ledger để phát hiện posting không có giao dịch.

## Khắc phục (cập nhật sau audit)

Ba finding High đã được sửa trên nhánh `fix/audit-high-findings` (chưa commit) và kiểm chứng lại bằng chính các PoC:
BH-01 (PoC02: dừng ở 200 triệu), BH-02 (PoC08: mọi biến thể → 403), BH-03 (token secret cũ → 401, cổng chỉ localhost,
fail-fast khi secret yếu). Unit test mới: `InternalTokenFilterTest` (Auth, Wallet), `SecretsTest`; E2E thêm hồi quy BH-01,
BH-02. Các finding Medium/Low còn lại giữ nguyên trạng thái — xem `06-remediation-roadmap.md`.

Giai đoạn 3 (nhánh `fix/audit-phase3`): toàn bộ finding còn lại đã khắc phục — step-up bằng mật khẩu, logout và thu
hồi token, bắt buộc email đã xác minh, token dịch vụ FDS/BPS, chặn path traversal ở gateway, giới hạn đăng ký; E2E 109/109.

Giai đoạn 2 (nhánh `fix/audit-phase2`): BH-04, BH-05, BH-06, BH-08, BH-13, BH-15 đã khắc phục theo các quyết định trong
`docs/overview/update/Update_21_Dec_26.md`; E2E 91/91. Còn lại: BH-07 (step-up mô phỏng theo thiết kế), BH-09 … BH-12,
BH-14, BH-16 … BH-19.

## Tài liệu

| File | Nội dung |
|---|---|
| `phase0-environment-recon.md` | Xác minh môi trường, rủi ro môi trường |
| `01-architecture-map.md` | Sơ đồ service, dữ liệu, luồng auth / transfer / deposit / OTP / FDS / ledger |
| `02-static-analysis.md` | Kết quả phân tích tĩnh, giả thuyết và kết luận |
| `03-dynamic-poc-results.md` | Kết quả từng PoC |
| `04-findings.md` | Chi tiết từng finding (root cause, bằng chứng, tái hiện, fix, regression test) |
| `05-test-data-inventory.md` | Dữ liệu BUGHUNTER đã tạo để dọn dẹp |
| `06-remediation-roadmap.md` | Lộ trình khắc phục |
| `poc/`, `evidence/` | Script PoC và bằng chứng gốc (JSON / text) |
