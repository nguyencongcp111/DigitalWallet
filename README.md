# Ví điện tử mô phỏng — V1

Hệ thống mô phỏng ví điện tử theo kiến trúc microservices, tích hợp Fraud Detection Service (FDS).
**Không xử lý tiền thật.** Tài liệu định hướng: [docs/overview/digital_wallet_v1_overview.md](docs/overview/digital_wallet_v1_overview.md).

## Kiến trúc

```
Browser ──► web (Nginx, React SPA) ──/api──► API Gateway (JWT) ──┬─► Auth Service ────────────► auth_db
                                                                 ├─► Wallet & Ledger Service ─► wallet_db
                                                                 └─► Payment Service ─────────► payment_db, Redis (OTP)
                                                                        ├─► Wallet & Ledger (/internal)
                                                                        ├─► Auth (/internal: email, tên)
                                                                        ├─► FDS (FastAPI, rule-based)
                                                                        ├─► Bank Payment Simulator (FastAPI + SQLite)
                                                                        └─► SMTP → Mailpit
```

| Thành phần | Công nghệ | Trách nhiệm |
|---|---|---|
| `backend/api-gateway` | Spring Cloud Gateway | Định tuyến `/api/**`, xác thực JWT, gắn `X-Account-Id` (xoá header giả mạo từ client) |
| `backend/auth-service` | Spring Boot, BCrypt, JWT | Đăng ký (tạo ví), đăng nhập, hồ sơ, xác minh email, khoá tạm khi sai mật khẩu 5 lần |
| `backend/wallet-ledger-service` | Spring Boot, PostgreSQL | Ví, số dư, LedgerAccount/LedgerEntry; **nơi duy nhất thay đổi số dư** |
| `backend/payment-service` | Spring Boot, Redis | Chuyển/nạp tiền, OTP, tài khoản liên kết, gọi FDS/BPS, chính sách rủi ro, đối soát |
| `fraud-detection-service` | FastAPI | Tính Risk Score và LOW/MEDIUM/HIGH (rule-based baseline) |
| `bank-payment-simulator` | FastAPI + SQLite | Ngân hàng giả lập: xác nhận liên kết, trừ tiền, hoàn tiền |
| `frontend/web-app` | React 18 + TypeScript + Vite | Giao diện UC01–UC09 |

## Chạy hệ thống

Yêu cầu: Docker Desktop.

```powershell
docker compose -f infrastructure/compose.yaml up -d --build
```

| URL | Mô tả |
|---|---|
| http://localhost:3000 | Ứng dụng web |
| http://localhost:8025 | Mailpit — đọc email OTP / mã xác minh |
| http://localhost:8080 | API Gateway |

Lần đầu build mất vài phút (tải dependency Maven/npm). Mọi secret đều có giá trị mặc định cho môi trường dev;
trước khi triển khai thật, copy `.env.example` thành `infrastructure/.env` và đổi toàn bộ giá trị.

### Kiểm thử

```powershell
python scripts/development/e2e_test.py --fds-outage
```

Script chạy qua gateway thật, đọc OTP từ Mailpit và kiểm tra: bảo mật gateway, đăng ký/xác minh email,
liên kết ngân hàng, nạp tiền, idempotency, chuyển tiền + OTP sai/đúng, khoá OTP sau 5 lần sai,
lịch sử/chi tiết và quyền xem, **2 giao dịch tranh chấp cùng số dư (không âm tiền)**, rủi ro HIGH → xác thực
bổ sung, FDS ngừng hoạt động (Conditional Fail-open), và đối soát Ledger toàn hệ thống.

Unit test:

```powershell
cd backend/payment-service; ./mvnw test        # tương tự cho các service Java khác
cd fraud-detection-service; pip install -r requirements-dev.txt; python -m pytest
```

Chạy frontend ở chế độ dev (proxy `/api` → `localhost:8080`): `cd frontend/web-app; npm install; npm run dev` → http://localhost:5173

### Dữ liệu thử với ngân hàng mô phỏng

Số tài khoản (6–20 chữ số) quyết định phản hồi của BPS:

| Số tài khoản kết thúc bằng | Kết quả |
|---|---|
| `404` | Không tồn tại |
| `999` | Ngân hàng từ chối liên kết |
| `000` | Số dư thấp (100.000 ₫) → nạp nhiều hơn sẽ thất bại |
| khác | Liên kết thành công, số dư 50.000.000 ₫ |

Ngân hàng xác nhận chủ tài khoản là họ tên chủ ví (viết hoa, bỏ dấu).

## Quyết định thiết kế V1

Các mục tài liệu để "chưa chốt" được quyết định như sau trong bản cài đặt này:

| Vấn đề | Quyết định |
|---|---|
| Xác thực tăng cường khi HIGH | **Phương án A** — xác thực khuôn mặt mô phỏng trên giao diện (không dùng camera) |
| Thuật toán FDS | Rule-based baseline; ML (Isolation Forest, RF/XGBoost) để thực nghiệm sau — xem `fraud-detection-service/experiments/` |
| Ngưỡng rủi ro | `MEDIUM ≥ 0.40`, `HIGH ≥ 0.70` (biến môi trường của FDS) |
| Chính sách theo mức rủi ro | LOW/MEDIUM: thực hiện (ghi nhận); HIGH: yêu cầu xác thực bổ sung |
| Conditional Fail-open | Timeout FDS 2s → `NOT_EVALUATED`; yêu cầu xác thực bổ sung nếu: số tiền ≥ 10 triệu, người nhận mới & ≥ 5 triệu, ≥ 5 giao dịch/giờ, hoặc chuyển ≥ 90% số dư |
| Thứ tự gọi khi nạp tiền | OTP → FDS → BPS trừ tiền → Wallet ghi có. Nếu ví từ chối ghi có sau khi ngân hàng đã trừ tiền → hoàn tiền qua BPS |
| `provider_reference` | Lưu ở `transactions.bank_reference` (mã thanh toán) và `linked_bank_accounts.link_reference` (mã liên kết) |
| Giao tiếp giữa service | REST đồng bộ, endpoint nội bộ `/internal/**` bảo vệ bằng `X-Internal-Token`, không đi qua gateway. RabbitMQ chưa dùng trong V1 |
| OTP | 6 số, hiệu lực 5 phút, tối đa 5 lần nhập sai/giao dịch, gửi lại tối đa 3 lần (cách nhau 60s); lưu SHA-256 có pepper, gắn với dữ liệu giao dịch |
| Hạn mức | Chuyển: 1.000 ₫ – 50 triệu/giao dịch, 200 triệu/ngày; Nạp: 10.000 ₫ – 100 triệu; phí chuyển 0 ₫ (cấu hình được) |
| Trạng thái Transaction | `PENDING_OTP → OTP_VERIFIED → (PENDING_STEP_UP →) PROCESSING → COMPLETED/FAILED`, hoặc `CANCELLED`/`EXPIRED` (15 phút) |
| Định danh đăng nhập | Email (hiển thị làm "Username") |
| Thư viện UI | Không dùng thư viện UI; CSS thuần, hỗ trợ dark mode và mobile |

### Tính toàn vẹn tài chính

- **Double-entry:** chuyển tiền = DEBIT ví gửi / CREDIT ví nhận (+ CREDIT doanh thu phí nếu có);
  nạp tiền = DEBIT `SYS_BANK_SETTLEMENT` / CREDIT ví. Bút toán được kiểm tra cân bằng trước khi ghi.
- **Atomicity:** cập nhật số dư + ghi LedgerEntry trong một DB transaction của Wallet & Ledger Service.
- **Recheck balance + chống tranh chấp:** khoá `SELECT … FOR UPDATE` theo thứ tự `wallet_id` (tránh deadlock), kiểm tra số dư lại lúc thực thi; `CHECK (balance >= 0)` ở DB.
- **Idempotency:** header `Idempotency-Key` cho tạo giao dịch; `ledger_postings.transaction_id` (PK) chặn ghi sổ trùng; BPS idempotent theo `paymentRequestId`.
- **Kết quả không xác định** (timeout): giao dịch giữ `PROCESSING`, job đối soát chạy lại mỗi 15s (mọi lời gọi xuống dưới đều idempotent).
- **Đối soát:** `GET /api/wallets/me/reconciliation` (từng ví) và `/internal/ledger/integrity` (toàn hệ thống).
- Không lưu mật khẩu/OTP dạng rõ; không có FK vật lý xuyên database.

## API chính (qua gateway, cần `Authorization: Bearer <token>` trừ đăng ký/đăng nhập)

| Method | Path | UC |
|---|---|---|
| POST | `/api/auth/register`, `/api/auth/login` | Đăng ký / đăng nhập |
| GET/PUT | `/api/auth/me` · POST `/api/auth/me/password` | UC06 |
| POST | `/api/auth/verify-email`, `/api/auth/verify-email/resend` | Xác minh email |
| GET | `/api/wallets/me` · `/api/wallets/me/reconciliation` | UC03 |
| GET | `/api/transfers/recipient?walletNumber=` | UC01 xác minh người nhận |
| POST | `/api/transfers` (header `Idempotency-Key`) | UC01 |
| POST | `/api/deposits` (header `Idempotency-Key`) | UC07 |
| POST | `/api/transactions/{id}/otp/verify` · `/otp/resend` | UC02 |
| POST | `/api/transactions/{id}/step-up` · `/cancel` | Xác thực bổ sung / huỷ |
| GET | `/api/transactions?page=&size=&type=` · `/api/transactions/{id}` | UC04 / UC05 |
| GET | `/api/banks` · `/api/bank-accounts` | UC08 |
| POST/DELETE | `/api/bank-accounts` · `/api/bank-accounts/{id}` · POST `/{id}/default` | UC09 |

Lỗi có dạng `{"code": "...", "message": "..."}` (422 cho lỗi nghiệp vụ).

## Chưa làm trong V1

RabbitMQ, Prometheus/Grafana, mô hình ML cho FDS, WebAuthn (phương án C), triển khai VPS và trang quản trị.
