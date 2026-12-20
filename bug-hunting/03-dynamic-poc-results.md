# 03 — Dynamic PoC Results

- **Môi trường:** stack dev local, gateway `http://localhost:8080`, Docker Desktop local (xác minh ở Phase 0). Image khớp
  từng byte với `a42ca04`.
- **An toàn:** `bh.guard()` dừng nếu Docker context không local hoặc gateway không phải localhost; mọi dữ liệu tiền tố
  `BUGHUNTER_`; SQL chỉ-đọc (`default_transaction_read_only`); request đồng thời ≤ 10 mỗi đợt; `docker pause` ≤ 25s, luôn
  `unpause` trong `finally`.
- **Baseline trước PoC:** `evidence/baseline-before-poc.txt` (ledger cân, 0 ví lệch, 0 giao dịch dở dang).
- **Sau PoC:** dữ liệu không thuộc BUGHUNTER không đổi (`evidence/post-audit-non-bughunter-check.json`); ledger toàn hệ
  thống DEBIT = CREDIT, 0 ví lệch, 0 ví âm.
- Script: `bug-hunting/poc/`; chạy: `python bug-hunting/poc/<poc>.py` (PoC08 chạy trong container FDS, PoC10 bằng `jshell`).

| PoC | Kịch bản | Kết quả | Kết luận |
|---|---|---|---|
| poc01 | **Double spending**: nạp 1.000.000; 5 giao dịch × 400.000 xác nhận OTP đồng thời; ×3 vòng | Mỗi vòng **2/5 COMPLETED**, 3 FAILED `INSUFFICIENT_BALANCE`; số dư 200.000 = ledger; mọi request HTTP 200 dù giao dịch thất bại | Not reproducible (an toàn). HTTP 200 ≠ giao dịch thành công |
| poc02 | **Hạn mức ngày**: 5 × 50.000.000 tạo trước, xác nhận sau | **5/5 tạo được, 5/5 COMPLETED = 250.000.000 > 200.000.000**; mọi giao dịch HIGH, qua step-up bằng `confirmed:true` | **Confirmed BH-01**, minh hoạ BH-07 |
| poc03 | **Idempotency-Key trùng**: 10 request đồng thời cùng key/payload ×3; replay sau hoàn tất; `2000.00`; khác payload | Mỗi vòng 1 hàng `transactions`, 1 email OTP, còn lại `409 REQUEST_IN_PROGRESS` hoặc cùng id; replay → cùng id, số dư không đổi, 2 bút toán; `2000.00` → cùng id; khác số tiền → `409 IDEMPOTENCY_KEY_REUSED` | Not reproducible (an toàn) |
| poc04 | **OTP**: 10 verify đồng thời cùng mã ×3; dùng lại; chéo giao dịch; 10 đoán sai đồng thời ×2; sau huỷ; OTP email cho giao dịch; 10 đoán sai OTP email | 1 thành công + 9 `OTP_ALREADY_USED`, 1 posting; dùng lại → `INVALID_STATE`; chéo → `OTP_INVALID`; đoán sai → `attempt_count=5`, `INVALIDATED`, giao dịch FAILED, mã đúng sau đó bị từ chối; sau huỷ → `INVALID_STATE`; OTP email → `OTP_INVALID`; OTP email khoá sau 5 lần + `locked_until` | Not reproducible (an toàn) |
| poc05 | **Đổi email khi xác minh**: tuần tự; race verify ↔ đổi email ×6; token cũ | Tuần tự → mã cũ bị từ chối nhưng trả `OTP_INVALID` (tính 1 lần sai cho challenge mới); race: 4 vòng verify thắng, 2 vòng đổi email thắng, **không vòng nào email mới được xác minh**; token cũ vẫn dùng được, email cũ không đăng nhập được | Not reproducible (race); **Confirmed BH-11, BH-12** |
| poc06 | **Race trạng thái**: verify ↔ cancel ×5; 2× step-up + cancel ×2; thao tác sau COMPLETED | Cancel thắng 5/5, 0 posting; step-up: 1 vòng CANCELLED (0 posting), 1 vòng COMPLETED (2 bút toán), request còn lại `INVALID_STATE`; sau COMPLETED mọi thao tác `INVALID_STATE` | Not reproducible (an toàn) |
| poc07 | **Phân quyền / xác thực** | IDOR → 404 cho mọi tài nguyên; header `X-Account-Id` giả bị gateway ghi đè; JWT `none`/sai khoá/sai issuer/hết hạn → 401; **JWT ký bằng secret mặc định → 200, mở ví nạn nhân**; **5 lần sai không cần đăng nhập → nạn nhân bị 429**; mass assignment bị bỏ qua; số tiền 0/âm/lẻ/khổng lồ bị từ chối; **thiếu `Idempotency-Key` → 401**; path traversal qua gateway → 500 (không lộ dữ liệu) | **Confirmed BH-03, BH-06, BH-09, BH-10** |
| poc08 | **Filter API nội bộ** (từ trong container FDS) | `/internal/...` → 403; `/internal;x=1/...`, `/%69nternal/...` → **200** ở Auth và Wallet; `POST /%69nternal/ledger/deposits` 1 ₫ → **APPLIED**, ví +1 ₫, không có giao dịch Payment | **Confirmed BH-02** |
| poc09 | **Timeout phân tán** (`docker pause`) | FDS dừng → fallback `NOT_EVALUATED`, giao dịch nhỏ COMPLETED; Wallet dừng khi xác minh → client **504 sau 25s**, giao dịch **COMPLETED**, 1 posting; FDS chấm giao dịch 95% số dư **LOW/EVALUATED, thiếu `BALANCE_DRAIN`** (đối chứng: MEDIUM có `BALANCE_DRAIN`); BPS dừng khi nạp → PROCESSING → reconciler → COMPLETED, BPS 1 thanh toán SUCCEEDED | Not reproducible (ghi đôi / mất tiền); **Confirmed BH-05, BH-08**; quan sát BH-16 |
| poc10 | **FDS trả dữ liệu không hợp lệ** (harness offline trên class đã compile) | `HIGH` → step-up; `high`, `CRITICAL`, `" HIGH"`, `LOW/0.99`, `MEDIUM/1.70`, `LOW/-1` → **không step-up** | **Confirmed BH-04** (phần kẹt OTP_VERIFIED: Potential) |
| poc11 | **OTP hết hạn** (chờ 310s) và gửi lại | 1 lần sai trước hạn; sau 310s mã đúng → `OTP_EXPIRED`, challenge `EXPIRED`; gửi lại → 200; mã cũ → `OTP_INVALID` "còn 3 lần thử" (lần sai trước đó được giữ); mã mới → COMPLETED, 2 bút toán, challenge `USED`, `resend_count=1` | Not reproducible (an toàn) |

## Không thực hiện (ngoài phạm vi / cần thay đổi dữ liệu)

| Kịch bản | Lý do | Xử lý |
|---|---|---|
| Ví bị khoá giữa lúc nạp tiền (refund) | Cần sửa `wallet_status` trong DB | Phân tích tĩnh → BH-13 Potential |
| Huỷ liên kết ngân hàng giữa tạo và xác nhận nạp tiền | Khả thi nhưng không ưu tiên; hành vi đọc được rõ từ code | BH-14 Potential |
| `step_up_method` > 30 ký tự | Cần giao dịch HIGH mới (nạp ≥ 20 triệu) | BH-15 Potential |
| Nhiều instance Payment / reconciler song song | Cần đổi cấu hình compose | BH-16 phân tích tĩnh |
| FDS thật trả dữ liệu lỗi | Cần sửa FDS | Thay bằng harness offline (poc10) |
