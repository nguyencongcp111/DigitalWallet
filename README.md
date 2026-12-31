# Ví điện tử mô phỏng — V1

Hệ thống mô phỏng ví điện tử theo kiến trúc microservices, tích hợp Fraud Detection Service (FDS).
**Không xử lý tiền thật.** Tài liệu định hướng: [docs/overview/digital_wallet_v1_overview.md](docs/overview/digital_wallet_v1_overview.md).

## Kiến trúc

```
Browser ──► web (Nginx, React SPA) ──/api──► API Gateway (JWT) ──┬─► Auth Service ────────────► auth_db, Redis (giới hạn gửi OTP)
                                                                 ├─► Wallet & Ledger Service ─► wallet_db
                                                                 └─► Payment Service ─────────► payment_db
                                                                        ├─► Wallet & Ledger (/internal)
                                                                        ├─► Auth (/internal: tài khoản, tạo/xác thực OTPChallenge)
                                                                        ├─► FDS (FastAPI, bộ luật + ML shadow)
                                                                        ├─► Bank Payment Simulator (FastAPI + SQLite)
                                                                        └─► (email OTP do Auth Service gửi qua SMTP → Mailpit)
```

| Thành phần | Công nghệ | Trách nhiệm |
|---|---|---|
| `backend/api-gateway` | Spring Cloud Gateway | Định tuyến `/api/**`, xác thực JWT, gắn `X-Account-Id` (xoá header giả mạo từ client) |
| `backend/auth-service` | Spring Boot, BCrypt, JWT | Đăng ký (tạo ví), đăng nhập, hồ sơ (UC10), xác thực email (UC11), **OTPChallenge (UC12/UC13)**, trung tâm thông báo, khoá tạm khi sai mật khẩu 5 lần |
| `backend/wallet-ledger-service` | Spring Boot, PostgreSQL | Ví, số dư, LedgerAccount/LedgerEntry; **nơi duy nhất thay đổi số dư** |
| `backend/payment-service` | Spring Boot | Chuyển/nạp tiền (yêu cầu OTP qua Auth), tài khoản liên kết, gọi FDS/BPS, chính sách rủi ro, đối soát |
| `fraud-detection-service` | FastAPI | Tính Risk Score và LOW/MEDIUM/HIGH (bộ luật; mô hình ML chạy kèm ở chế độ `shadow`) |
| `bank-payment-simulator` | FastAPI + SQLite | Ngân hàng giả lập: xác nhận liên kết, trừ tiền, hoàn tiền |
| `frontend/web-app` | React 18 + TypeScript + Vite | Giao diện UC01–UC11, chuông thông báo |
| `frontend/admin-app` | React 18 + TypeScript + Vite | Trang quản trị: gán nhãn giao dịch, xử lý giao dịch bị kẹt, so sánh bộ luật với mô hình, kiểm tra sổ cái |

## Chạy hệ thống

Yêu cầu: Docker Desktop (Windows/macOS) hoặc Docker Engine + compose plugin (Linux). Làm việc trên nhiều máy: xem `CLAUDE.md`.

```powershell
python scripts/development/init_env.py          # lần đầu: tạo infrastructure/.env với secret ngẫu nhiên
docker compose -f infrastructure/compose.yaml up -d --build
```

| URL | Mô tả |
|---|---|
| http://localhost:3000 | Ứng dụng web |
| http://localhost:3001 | Trang quản trị (đăng nhập bằng `ADMIN_EMAIL` / `ADMIN_PASSWORD` trong `infrastructure/.env`) |
| http://localhost:8025 | Mailpit — đọc email OTP / mã xác minh |
| http://localhost:8080 | API Gateway |

Lần đầu build mất vài phút (tải dependency Maven/npm). `JWT_SECRET`, `INTERNAL_TOKEN`, `OTP_PEPPER` **không có giá trị
mặc định**: `init_env.py` sinh giá trị ngẫu nhiên riêng cho từng máy vào `infrastructure/.env` (không commit). Service từ chối
khởi động nếu secret thiếu, ngắn hơn 32 ký tự hoặc là placeholder. Mọi cổng chỉ mở trên `127.0.0.1`. Máy đã có `.env` từ trước:
chạy lại `init_env.py` để thêm `ADMIN_PASSWORD`; Auth tạo tài khoản quản trị khi khởi động nếu chưa có.

### Kiểm thử

```powershell
python scripts/development/e2e_test.py --fds-outage
python scripts/development/e2e_test.py --admin-only      # chỉ phần quản trị, vài giây
```

Script chạy qua gateway thật, đọc OTP từ Mailpit và kiểm tra: bảo mật gateway, đăng ký/xác minh email,
liên kết ngân hàng, nạp tiền, idempotency, chuyển tiền + OTP sai/đúng, khoá OTP sau 5 lần sai,
lịch sử/chi tiết và quyền xem, **2 giao dịch tranh chấp cùng số dư (không âm tiền)**, rủi ro HIGH → xác thực
bổ sung, FDS ngừng hoạt động (Conditional Fail-open), đối soát Ledger toàn hệ thống, và trang quản trị (quyền truy cập, gán nhãn
khi chưa thấy kết quả, thử lại giao dịch kẹt). Script gán nhãn thử cho giao dịch của chính nó: hãy xoá dữ liệu dev trước khi gán nhãn thật.

Unit test:

```powershell
cd backend/payment-service; ./mvnw test        # tương tự cho các service Java khác
cd fraud-detection-service; pip install -r requirements-dev.txt; python -m pytest
```

Chạy frontend ở chế độ dev (proxy `/api` → `localhost:8080`): `cd frontend/web-app; npm install; npm run dev` → http://localhost:5173 (trang quản trị: `frontend/admin-app` → http://localhost:5174)

Test quy tắc giao diện của ví: `cd frontend/web-app; npm test` (bộ chạy test có sẵn của Node, từ bản 22.18, không cần thêm thư viện)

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
| Thuật toán FDS | `FDS_MODEL_MODE`: `rules`, `shadow` (mặc định của stack: bộ luật quyết định, Random Forest chỉ chấm kèm), `model`. Ngưỡng HIGH của mô hình được chọn sao cho không hỏi thêm mật khẩu nhiều hơn bộ luật (mục "Chọn ngưỡng HIGH" trong báo cáo). Kết quả so sánh: `fraud-detection-service/experiments/results/REPORT.md` |
| Lưu kết quả chấm rủi ro | Bảng `risk_evaluations` (payment_db): đầu vào, quyết định và điểm shadow của mỗi lần chấm; ghi lỗi không chặn giao dịch |
| Ngưỡng rủi ro | `MEDIUM ≥ 0.40`, `HIGH ≥ 0.70` (biến môi trường của FDS) |
| Chính sách theo mức rủi ro | LOW/MEDIUM: thực hiện (ghi nhận); HIGH: yêu cầu xác thực bổ sung |
| Conditional Fail-open | Timeout FDS 2s → `NOT_EVALUATED`; yêu cầu xác thực bổ sung nếu: số tiền ≥ 10 triệu, người nhận mới & ≥ 5 triệu, ≥ 5 giao dịch/giờ, hoặc chuyển ≥ 90% số dư |
| Thứ tự gọi khi nạp tiền | OTP → FDS → BPS trừ tiền → Wallet ghi có. Nếu ví từ chối ghi có sau khi ngân hàng đã trừ tiền → hoàn tiền qua BPS |
| `provider_reference` | Lưu ở `transactions.bank_reference` (mã thanh toán) và `linked_bank_accounts.link_reference` (mã liên kết) |
| Giao tiếp giữa service | REST đồng bộ, endpoint nội bộ `/internal/**` bảo vệ bằng `X-Internal-Token`, không đi qua gateway. RabbitMQ chưa dùng trong V1 |
| OTP (Update 9/12/2026) | Auth Service sở hữu `otp_challenges` (auth_db): purpose `TRANSFER_CONFIRMATION`/`DEPOSIT_CONFIRMATION`/`EMAIL_VERIFICATION`, reference `TRANSACTION`/`ACCOUNT`, trạng thái `AVAILABLE → USED/EXPIRED/INVALIDATED`, chỉ lưu SHA-256(pepper, otp_id, code). 6 số; 5 phút (giao dịch) / 15 phút (email); dùng một lần. **Một challenge cho mỗi đối tượng**: gửi lại chỉ thay `code_hash`, `expires_at`, tăng `resend_count` và **giữ `attempt_count`** (tối đa 5 lần sai cho cả giao dịch). Cooldown 60s và tối đa 3 lần gửi lại tính từ `last_sent_at`/`resend_count` trong DB; Redis chỉ giữ giới hạn 20 OTP/tài khoản/giờ. OTP email sai 5 lần → khoá 15 phút (`locked_until`). Email được gửi trước khi commit; gửi lỗi → rollback, trả 503 `OTP_DELIVERY_FAILED` |
| Đổi email (UC10) | Đổi ngay: email mới → `email_verified=false`, `accounts.email_version++`, **mọi OTP còn hiệu lực bị `INVALIDATED`** (cả OTP giao dịch). Mỗi OTP mang `email_version`; tạo/xác thực OTP và đổi email đều khoá dòng Account nên không thể chen ngang. Giao dịch đang chờ phải bấm "Gửi lại mã" để nhận OTP ở email mới (số lần sai được giữ nguyên) |
| Idempotency | Client → Payment: bảng `idempotency_records` (payment_db), unique `(account_id, idempotency_key)`, lưu `request_hash` (số tiền chuẩn hoá) → cùng key khác nội dung trả 409; `IN_PROGRESS` quá 60s được tiếp quản; lỗi kiểm tra thì xoá record để thử lại bằng key cũ. Payment → Auth: `transactions.otp_request_key` + bảng `idempotency_records` (auth_db, unique `(caller_service, idempotency_key)`) lưu câu trả lời nên thử lại không gửi email lần hai. Gửi lại OTP là request mới với key mới. Auth không phản hồi → giao dịch vẫn `PENDING_OTP` (chưa có OTP), thử lại bằng key cũ hoặc bấm "Gửi lại mã"; Auth từ chối hẳn (vd. vượt 20 OTP/giờ) → giao dịch `FAILED` (`OTP_UNAVAILABLE`). Bản ghi hết hạn sau 24h |
| Thông báo | Bảng `notifications` trong auth_db: đổi thông tin, nhắc xác thực email (nhấn → mở form OTP), xác thực thành công |
| Hạn mức ngày (audit BH-01) | Giao dịch đang chờ giữ chỗ hạn mức; kiểm tra dưới advisory lock theo tài khoản trong cùng DB transaction với insert |
| Kết quả FDS (BH-04, BH-05) | Chỉ nhận `LOW/MEDIUM/HIGH` + điểm trong [0,1], mức không thấp hơn mức suy ra từ điểm; lỗi ⇒ `NOT_EVALUATED` + fallback. Thiếu số dư ⇒ step-up cho chuyển ≥ 1 triệu |
| Đăng nhập (BH-06) | Backoff theo (email, IP) 1, 2, 4… giây (tối đa 15'), 50 lần sai/IP/15', 100 lần sai/email/giờ; IP do gateway xác định |
| Xử lý nền (BH-08) | OTP verify / step-up trả ngay, chấm điểm + ghi sổ chạy nền; client polling trạng thái |
| Thử lại (BH-13) | Reconciler thử tối đa 10 lần với backoff (15s … 30'), sau đó `NEEDS_REVIEW` cần xử lý thủ công |
| Step-up (BH-07) | Giao dịch HIGH: nhập lại mật khẩu (`method: PASSWORD`), Auth kiểm tra BCrypt có chống dò — thay phương án mô phỏng khuôn mặt |
| Phiên đăng nhập (BH-11) | JWT có `jti` + `tv`; logout / đổi mật khẩu / đổi email thu hồi token qua Redis, gateway kiểm tra mỗi request |
| Email (BH-19) | Phải xác minh email trước khi chuyển / nạp tiền; OTP giao dịch chỉ gửi tới email đã xác minh |
| Giao diện ví (12/2026) | Mỗi giao dịch có địa chỉ `/history/:id`: OTP, mật khẩu và kết quả đều ở đó, tải lại hay mở tab khác vẫn đúng bước. Ví mới bấm Chuyển / Nạp được dẫn tới liên kết ngân hàng. "Chuyển lại" điền sẵn; không có khi giao dịch đang xử lý hoặc chờ kiểm tra |
| Rủi ro phía người dùng | Ví chỉ thấy "cần xác thực thêm"; điểm, mức và lý do nằm trong `risk_evaluations` và trang quản trị |
| Dịch vụ nội bộ (BH-17) | FDS / BPS yêu cầu `X-Service-Token` (`FDS_TOKEN`, `BPS_TOKEN` trong `infrastructure/.env`) |
| Tài khoản quản trị | `accounts.role` = `USER`/`ADMIN`, claim `role` trong JWT. Gateway chặn `/api/admin/**` với người không phải ADMIN (theo đường dẫn đã giải mã) và gắn `X-Account-Role`; Payment và Wallet kiểm tra lại. Quản trị viên không có ví, ví web từ chối tài khoản này và ngược lại |
| Gán nhãn | Nhãn đầu tiên được gán khi **chưa thấy** điểm, mức, lý do của máy (API không gửi các trường đó); nhãn sửa sau được lưu thêm, không thay thế. So sánh chỉ dùng nhãn đầu tiên, bỏ `UNSURE`. Hàng chờ: mọi giao dịch có một bên báo HIGH, cộng khoảng 10% số còn lại làm mẫu đối chứng |
| So sánh bộ luật và mô hình | Tỉ lệ "đúng khi báo" chỉ hiện khi có từ 30 lần báo HIGH đã gán nhãn. Không tính tỉ lệ bắt được, vì gian lận bị cả hai bỏ sót không được đếm đủ |
| Giao dịch kẹt | Quản trị viên cho giao dịch `NEEDS_REVIEW` chạy lại **một lần** với khoá idempotency cũ, nên không trừ tiền hai lần; thao tác ghi vào `admin_actions`. Trang sổ cái chỉ để xem |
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
| PUT | `/api/auth/me` (fullName, dob, phoneNumber, email) | UC10 |
| GET/POST | `/api/auth/verify-email/otp` (POST nhận `Idempotency-Key`) · POST `/api/auth/verify-email` | UC11 (trạng thái / gửi OTP / xác thực) |
| GET | `/api/notifications` · POST `/api/notifications/{id}/read` · `/read-all` | Thông báo |
| GET | `/api/wallets/me` · `/api/wallets/me/reconciliation` | UC03 |
| GET | `/api/transfers/recipient?walletNumber=` | UC01 xác minh người nhận |
| POST | `/api/transfers` (header `Idempotency-Key`) | UC01 |
| POST | `/api/deposits` (header `Idempotency-Key`) | UC07 |
| POST | `/api/transactions/{id}/otp/verify` · `/otp/resend` (header `Idempotency-Key`, mỗi lần bấm một key) | UC02 |
| POST | `/api/transactions/{id}/step-up` · `/cancel` | Xác thực bổ sung / huỷ |
| GET | `/api/transactions?page=&size=&type=` · `/api/transactions/{id}` | UC04 / UC05; không trả điểm, mức hay lý do rủi ro |
| GET | `/api/transactions/summary?months=6` | Tổng thu và chi từng tháng (giờ Việt Nam), mới nhất trước |
| GET | `/api/banks` · `/api/bank-accounts` | UC08 |
| POST/DELETE | `/api/bank-accounts` · `/api/bank-accounts/{id}` · POST `/{id}/default` | UC09 |

Dành cho quản trị viên (người khác nhận 403):

| Method | Endpoint | Mô tả |
|---|---|---|
| GET | `/api/admin/summary` | Số hồ sơ chưa gán, đã gán, giao dịch kẹt |
| GET | `/api/admin/cases?state=open\|labelled&page=` | Hàng chờ; danh sách đã gán lọc được theo `label`, `group`, `rules`, `model`, `version` |
| GET | `/api/admin/cases/{id}` | Dữ kiện của một hồ sơ; kết quả của máy chỉ có sau khi đã gán nhãn |
| POST | `/api/admin/cases/{id}/labels` | Gán nhãn, hoặc sửa nhãn với `correction: true` |
| GET | `/api/admin/comparison?version=` · `/api/admin/labels.csv` | So sánh bộ luật với mô hình; xuất nhãn để học lại (không có tài khoản, không có ghi chú) |
| GET | `/api/admin/stuck` · `/api/admin/stuck/{id}` · POST `/api/admin/stuck/{id}/retry` | Giao dịch `NEEDS_REVIEW`, kết quả sau khi thử lại, thử lại một lần |
| GET | `/api/admin/ledger/integrity` | Đối soát sổ cái toàn hệ thống |

Lỗi có dạng `{"code": "...", "message": "..."}` (422 cho lỗi nghiệp vụ).

## Chưa làm trong V1

RabbitMQ, Prometheus/Grafana, dùng mô hình ML để quyết định (hiện chỉ `shadow`), WebAuthn (phương án C), triển khai VPS.
