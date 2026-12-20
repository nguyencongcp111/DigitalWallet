# 02 — Static Analysis

Phạm vi đọc: toàn bộ `backend/*` (controller, service, repository, entity/DTO, migration, exception handler, filter,
cấu hình), `fraud-detection-service/app`, `bank-payment-simulator/app`, `frontend/web-app/src` (lưu token, xử lý lỗi,
sink XSS), `infrastructure/compose.yaml`, test hiện có. Không có message broker / event handler trong code.

## 1. Kết quả theo hạng mục

| Hạng mục | Nhận xét | Finding |
|---|---|---|
| Controller / endpoint | Mọi endpoint người dùng lấy danh tính từ `X-Account-Id` do gateway gắn; DTO dùng record + Bean Validation; số tiền `@Positive` + `requireWholeVnd` + khoảng min/max | BH-09, BH-15 |
| Service layer | Kiểm tra sở hữu (`owned`, `filter(accountId)`) có mặt ở giao dịch, tài khoản ngân hàng, thông báo | — |
| Hạn mức / business rule | Hạn mức ngày kiểm tra một lần lúc tạo, bỏ qua PENDING_OTP | **BH-01** |
| Repository / query | JPQL tham số hoá; native query chỉ đọc (integrity); không thấy SQL ghép chuỗi. BPS SQLite dùng tham số `?` | — |
| Ràng buộc DB | `balance >= 0`, `amount > 0`, PK `ledger_postings`, unique `(account_id, idempotency_key)`, partial unique OTP AVAILABLE, CHECK `risk_level` | BH-04, BH-15 |
| Ranh giới transaction | Ledger: 1 DB TX khoá 2 ví theo thứ tự; Payment: TX ngắn quanh `lockById`; Auth: OTP issue/verify khoá `Account` | — |
| Exception handling | Catch-all `Exception` → 500 + log ERROR (cả 404 tĩnh); lỗi Wallet/FDS khi lấy feature bị nuốt im lặng | BH-05, BH-10 |
| Security config | Không dùng Spring Security; gateway filter tự viết; `/internal/**` bảo vệ bằng filter so URI thô | **BH-02** |
| Secrets / cấu hình | Giá trị mặc định cho JWT secret, internal token, OTP pepper; cổng 8080/3000 bind mọi interface | **BH-03** |
| Xác thực | HS256 + issuer + exp được kiểm; không thu hồi; khoá đăng nhập theo email | BH-06, BH-11 |
| OTP | Hash có pepper + otp_id, so sánh constant-time, khoá Account, giữ attempt khi resend, `email_version` | BH-12 |
| Step-up | Cờ boolean do client gửi (thiết kế mô phỏng) | BH-07 |
| Inter-service | Timeout cấu hình (Auth 8s, Wallet 10s, BPS 8s, FDS 2s); Remote 4xx → business, còn lại → unknown | BH-08, BH-16 |
| Recovery | Reconciler: PROCESSING > 10s chạy lại, OTP_VERIFIED > 30s tiếp tục, PENDING_* > 15' hết hạn; không giới hạn số lần | BH-13, BH-16 |
| FDS | Schema Pydantic chặt; Payment không kiểm tra lại kết quả | BH-04 |
| BPS | Idempotent theo `paymentRequestId`, khoá ghi tuần tự; endpoint dev không xác thực | BH-17 |
| Logging | Không log OTP / token / mật khẩu; log email khi gửi lỗi (chấp nhận được) | — |
| Frontend | JWT trong `localStorage`; không có `dangerouslySetInnerHTML` / `eval`; 401 ⇒ đăng xuất | BH-09 |
| Test hiện có | Unit: OTP entity, hash idempotency, RiskPolicy (case hợp lệ), posting rules; E2E 79 check. **Chưa có**: hạn mức ngày đồng thời, filter nội bộ với URI biến thể, FDS trả dữ liệu lỗi, thiếu feature | — |

## 2. Danh sách finding ban đầu (trước PoC) và kết quả kiểm chứng

| Giả thuyết | Kết luận sau Phase 4 |
|---|---|
| H1 hạn mức ngày bỏ qua PENDING_OTP | **Confirmed** → BH-01 |
| H2 `RiskPolicy` chỉ nhận `"HIGH"` | **Confirmed (offline)** → BH-04 |
| H3 thiếu số dư ⇒ bỏ luật drain | **Confirmed** → BH-05 |
| H4 step-up do client khẳng định | **Confirmed (thiết kế)** → BH-07 |
| H5 refund lỗi ⇒ PROCESSING vô hạn | Potential → BH-13 (cần làm ví bị khoá, ngoài phạm vi) |
| H6 khoá đăng nhập theo email | **Confirmed** → BH-06 |
| H7 không thu hồi JWT | **Confirmed** → BH-11 |
| H8 secret mặc định | **Confirmed** → BH-03 |
| H9 reconciler chạy chồng | Quan sát được, an toàn nhờ idempotency → BH-16 |
| H10 `ALREADY_APPLIED` không so số tiền | Đúng về code nhưng chỉ khai thác được qua API nội bộ (xem BH-02); không tách finding riêng |
| H11 BPS idempotency khi timeout | **Not reproducible** — 1 thanh toán, trạng thái SUCCEEDED (PoC09 c) |
| H12 IDOR | **Not reproducible** (PoC07 a) |
| Mới: bypass `InternalTokenFilter` | **Confirmed** → BH-02 |
| Mới: thiếu `Idempotency-Key` ⇒ 401 | **Confirmed** → BH-09 |
| Mới: 504 khi giao dịch vẫn thành công | **Confirmed** → BH-08 |
| Mới: path traversal qua gateway | **Confirmed (không lộ dữ liệu)** → BH-10 |

## 3. Bất biến tài chính kiểm tra bằng đọc code

1. Không chuyển quá số dư — kiểm tra lại trong `LedgerService.transfer` dưới khoá ví + CHECK `balance >= 0`. ✔
2. Không ghi nợ hai lần — PK `ledger_postings.transaction_id`, kiểm tra tồn tại dưới khoá ví. ✔ (nhưng BH-02 cho phép posting không có giao dịch Payment)
3. Retry không tạo tác động thêm — idempotency Client→Payment, Payment→Auth, Payment→Wallet (tx id), Payment→BPS (tx id). ✔
4. Không chuyển sang trạng thái cuối trái quy tắc — kiểm tra trạng thái dưới khoá ở mọi caller. ✔
5. Giao dịch thất bại không để lại biến động — FAILED chỉ khi Wallet từ chối (không ghi) hoặc trước khi gọi Wallet; nạp tiền có refund. ✔ (trừ BH-13 khi refund lỗi)
