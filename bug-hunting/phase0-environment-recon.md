# Phase 0 — Environment Reconnaissance (20/12/2026)

> Chỉ đọc. Không chạy PoC, không khởi động container, không sửa source / cấu hình / database.
> Không ghi secret, OTP hay token vào tài liệu này.

## 1. Repository

| Mục | Kết quả |
|---|---|
| Nhánh / commit | `main` @ `a42ca04`, trùng `origin/main` (`nguyencongcp111/DigitalWallet`) |
| Working tree | Sạch, chỉ có thư mục audit `bug-hunting/` (chưa track) |
| Tài liệu | `README.md`, `CLAUDE.md`, `docs/overview/digital_wallet_v1_overview.md`, `docs/overview/update/Update_9_Dec_26.md`, `Update_10_Dec_26.md`, `docs/diagrams/*.drawio.*` |
| Test hiện có | Unit: `OtpChallengeTest` (auth), `IdempotencyHashTest`, `PaymentFlowServiceTest`, `RiskPolicyTest` (payment), `LedgerPostingRulesTest` (wallet); pytest cho FDS và BPS; E2E `scripts/development/e2e_test.py` (79 check, có `--fds-outage`) |

## 2. Kiến trúc thực tế

| Service | Công nghệ | Port trong mạng Docker | Publish ra host | Kho dữ liệu |
|---|---|---|---|---|
| web (nginx + React) | Node 22 build, nginx | 80 | `0.0.0.0:3000` | — |
| api-gateway | Spring Cloud Gateway | 8080 | `0.0.0.0:8080` | — |
| auth-service | Spring Boot 3.4 | 8080 | không | PostgreSQL `auth_db` (user `auth_user`), Redis |
| payment-service | Spring Boot 3.4 | 8080 | không | PostgreSQL `payment_db` (user `payment_user`) |
| wallet-ledger-service | Spring Boot 3.4 | 8080 | không | PostgreSQL `wallet_db` (user `wallet_user`) |
| fraud-detection-service | FastAPI | 8000 | không | **không có** (stateless, rule-based) |
| bank-payment-simulator | FastAPI | 8090 | không | SQLite trong volume `digital-wallet-v1_bpsdata` |
| postgres 16 | — | 5432 | `127.0.0.1:15432` | volume `digital-wallet-v1_pgdata` |
| redis 7 | — | 6379 | không | trong container |
| mailpit | — | 1025 / 8025 | `127.0.0.1:8025` | trong container |

Kết nối giữa các service (từ biến môi trường container): Gateway → `auth-service:8080`, `payment-service:8080`,
`wallet-ledger-service:8080`; Payment → Auth, Wallet, `fraud-detection-service:8000`, `bank-payment-simulator:8090`;
Auth → Wallet, SMTP `mailpit:1025`, Redis `redis`. Tất cả là tên DNS nội bộ của Compose, **không có URL ra ngoài**.

### Khác biệt giữa tài liệu / mô tả audit và code

| Mô tả | Thực tế trong code | Ghi chú |
|---|---|---|
| Register, Login, **Logout** | Không có endpoint logout / thu hồi token; frontend chỉ xoá JWT ở localStorage | Đưa vào static audit (thu hồi phiên) |
| OTP gửi tự động khi email chưa xác minh | OTP email được gửi khi **đăng ký** và khi **đổi email**; đăng nhập không tự gửi | Cần xác minh business rule |
| FDS có database riêng | FDS không có database | BPS là thành phần có SQLite |
| PaymentTransaction thống nhất | Một entity `Transaction` (bảng `transactions`) cho cả TRANSFER và DEPOSIT | Khớp về khái niệm, khác tên |
| Conditional Fail-open sau đánh giá | Fallback chỉ áp dụng khi FDS lỗi / trả dữ liệu không hợp lệ; LOW/MEDIUM đi tiếp, HIGH → step-up | Kiểm tra trong static audit |

## 3. Cách chạy stack dev

```bash
docker compose -f infrastructure/compose.yaml up -d          # dùng image đã build, không rebuild
docker compose -f infrastructure/compose.yaml ps -a
```

**API base URL:** `http://localhost:8080/api` (gateway). Mailpit API: `http://localhost:8025/api/v1`.
PostgreSQL (đọc): `docker compose exec postgres psql ...` hoặc `localhost:15432`.

## 4. Xác minh môi trường dev

| Kiểm tra | Kết quả | Bằng chứng |
|---|---|---|
| Docker engine | **Local** — Docker Desktop, context `desktop-linux`, endpoint named pipe `npipe:////./pipe/dockerDesktopLinuxEngine` | `docker context ls`, `docker info` |
| Trạng thái stack | **Đang dừng** — mọi container `Exited` từ 9 ngày trước | `docker compose ps -a` |
| Nguồn cấu hình | Không có `infrastructure/.env` → dùng giá trị mặc định dev trong `compose.yaml`; `JWT_SECRET` trùng giá trị mặc định dev | `docker inspect` (chỉ so sánh, không in giá trị) |
| Database | Container `postgres` cục bộ, volume `digital-wallet-v1_pgdata`; 3 DB `auth_db`, `payment_db`, `wallet_db` | Biến `DB_URL` của từng service |
| Email | SMTP tới `mailpit` (bẫy email cục bộ), không gửi email thật | `SMTP_HOST=mailpit` |
| Endpoint ngoài | Không có URL production / staging / internet trong cấu hình service | `docker inspect` env |
| Image khớp source | **Khớp từng byte** với `a42ca04`: compile lại auth, payment, wallet, gateway trong scratchpad và so với `BOOT-INF/classes` trong image; code Python của FDS và BPS trong image trùng repo. Frontend chưa so byte-level (không ảnh hưởng PoC qua API) | diff trong scratchpad |
| Tình trạng database | **Chưa kiểm tra được** — cần khởi động container `postgres` | Xem mục 6 |

Kết luận: các bằng chứng đều chỉ ra đây là môi trường **development cục bộ**, không trỏ tới production. Còn thiếu
bước kiểm tra trạng thái dữ liệu trong PostgreSQL.

## 5. Rủi ro môi trường

| ID | Rủi ro | Mức | Biện pháp đề xuất |
|---|---|---|---|
| R1 | Khởi động `payment-service` sẽ chạy `ReconciliationJob` (mỗi 15s): tự **chuyển EXPIRED** các giao dịch PENDING_OTP/PENDING_STEP_UP cũ và **chạy lại** giao dịch PROCESSING cũ — tức là thay đổi dữ liệu có sẵn (không phải dữ liệu BUGHUNTER) ngay khi stack chạy | Cao | Khởi động **chỉ postgres** trước, khảo sát read-only các giao dịch chưa kết thúc; bạn quyết định có chấp nhận hay không trước khi bật payment-service |
| R2 | Gateway (8080) và web (3000) bind `0.0.0.0` + JWT secret mặc định → máy khác trong cùng mạng LAN có thể gọi API, thậm chí giả mạo token trong lúc audit | Trung bình | Chạy audit trên mạng tin cậy / bật firewall; không đổi cấu hình (ngoài phạm vi được phép) |
| R3 | Database dev đã có dữ liệu thử từ E2E và kiểm thử giao diện (email `@example.test`), không có tiền tố `BUGHUNTER_` | Trung bình | Mọi PoC chỉ tác động ví / giao dịch BUGHUNTER; so sánh theo chênh lệch trên ví BUGHUNTER, kiểm tra tính toàn vẹn ledger toàn cục trước / sau |
| R4 | Mô phỏng timeout / lỗi downstream cần `docker pause/stop` một container (FDS, wallet, BPS) — **không nằm trong Allowed Actions** | — | Cần bạn đồng ý riêng; nếu không, phần này làm bằng static analysis |
| R5 | Giả lập FDS trả dữ liệu sai cần sửa FDS → **bị cấm** | — | Thay bằng harness offline: gọi trực tiếp lớp `RiskPolicy` / `RiskService` đã compile trong scratchpad (không chạm stack) |
| R6 | Redis giới hạn 20 OTP/tài khoản/giờ, cooldown 60s, khoá đăng nhập 15 phút | Thấp | Dùng tài khoản BUGHUNTER mới cho từng kịch bản |
| R7 | Mailpit lưu OTP của mọi tài khoản thử | Thấp | PoC chỉ đọc email của tài khoản BUGHUNTER; không ghi OTP vào báo cáo |

## 6. Kế hoạch Static Audit (Phase 1–2)

Truy vết đầu vào → kết quả cho từng luồng, cả nhánh lỗi:

1. **Gateway & xác thực:** `JwtAuthenticationFilter` (public path, path normalization, header stripping), `JwtService`,
   thu hồi token, `InternalTokenFilter` (so sánh token, đường dẫn được bảo vệ).
2. **Auth / OTP:** `AuthService` (register, login lockout, updateProfile, verifyEmail), `OtpChallengeService`
   (issue / verify / idempotency / rate limit), `OtpChallenge`, migration V1–V3, `InternalOtpController`.
3. **Payment:** `PaymentController` (validation DTO, Idempotency-Key), `PaymentFlowService` (create, hạn mức,
   resume, OTP, step-up, cancel, expiry), `IdempotencyService`, `TxStore`, `TransactionExecutor`,
   `ReconciliationJob`, `RiskService` / `RiskPolicy`, `BankAccountService`, `HistoryService` / `TransactionViews`
   (IDOR, rò rỉ thông tin), migration V1–V2.
4. **Wallet & Ledger:** `LedgerService`, `LedgerPostingRules`, `WalletService`, `Wallet` (debit / credit), repository
   integrity query, migration V1 (CHECK constraint, unique, kiểu số).
5. **FDS / BPS:** validation input, xử lý giá trị biên, idempotency thanh toán / hoàn tiền trong SQLite.
6. **Frontend:** lưu token, xử lý lỗi, sink XSS.
7. **OWASP Top 10 / API Top 10:** đối chiếu từng mục; log và xử lý exception.

Đầu ra: `02-static-analysis.md` (danh sách finding ban đầu, trạng thái Potential).

## 7. Kế hoạch Dynamic PoC (Phase 3–4) — chỉ sau khi bạn xác nhận

**Quy ước dữ liệu thử:** họ tên `BUGHUNTER_USER_<X>`; email `bughunter_user_<x>.<run-id>@example.test`;
nội dung giao dịch `BUGHUNTER_TRANSFER_<nnn>` / `BUGHUNTER_DEPOSIT_<nnn>`; tài khoản ngân hàng giả lập số kết thúc
khác `404/999/000` (số dư BPS 50.000.000 ₫). **Idempotency-Key chỉ cho phép `[A-Za-z0-9-]`** nên dùng dạng
`BUGHUNTER-TRANSFER-001-<uuid>`. Mọi ID được ghi vào `05-test-data-inventory.md`; không tự xoá.

**Đối chiếu tài chính** (mọi PoC có dòng tiền): trước / sau đọc **read-only** (`SET default_transaction_read_only = on`)
số dư ví, `ledger_entries` theo `transaction_id`, tổng debit / credit, trạng thái `transactions`, `idempotency_records`,
`otp_challenges`.

| Ưu tiên | PoC | Endpoint | Kỳ vọng đúng | Rủi ro |
|---|---|---|---|---|
| 1 | **Double spending:** nạp 1.000.000 ₫ cho A; tạo N giao dịch chuyển (tổng > số dư), xác nhận OTP đồng thời | `POST /transfers`, `/otp/verify` | Số giao dịch COMPLETED × tiền ≤ số dư; ví không âm; ledger cân | Chỉ ví BUGHUNTER |
| 2 | **Vượt hạn mức ngày (H1):** nhiều giao dịch PENDING_OTP rồi xác nhận | như trên | Tổng chuyển trong ngày ≤ hạn mức | Chỉ ví BUGHUNTER |
| 3 | **Idempotency-Key trùng:** N request đồng thời cùng key + cùng payload; sau đó cùng key khác payload | `POST /transfers` | 1 giao dịch, 1 email OTP; khác payload → 409 | Thấp |
| 4 | **OTP replay:** OTP đã dùng; OTP cũ sau gửi lại; OTP của giao dịch A cho B; OTP sau cancel / expire | `/otp/verify`, `/otp/resend`, `/cancel` | Đều bị từ chối | Thấp (cần chờ cooldown 60s) |
| 5 | **Xác minh OTP đồng thời:** N request cùng mã đúng; N request mã sai vượt giới hạn | `/otp/verify`, `/auth/verify-email` | Đúng 1 thành công; số lần sai không vượt 5 | Thấp |
| 6 | **Đổi email đồng thời với xác minh email** | `PUT /auth/me`, `POST /auth/verify-email` | Email mới không được đánh dấu đã xác minh bằng mã cũ | Thấp |
| 7 | **Race trạng thái giao dịch:** verify ↔ cancel, step-up ↔ cancel, step-up đôi | `/otp/verify`, `/cancel`, `/step-up` | Một trạng thái cuối hợp lệ, không ghi sổ khi CANCELLED | Chỉ ví BUGHUNTER |
| 8 | **IDOR / phân quyền:** B đọc / huỷ / xác minh giao dịch của A; tài khoản ngân hàng, thông báo của A; giả header `X-Account-Id` | các endpoint `{id}` | 404 / 401 | Thấp |
| 9 | **Timeout phân tán** (pause FDS / wallet / BPS trong vài giây) | luồng chuyển / nạp | Giao dịch PROCESSING rồi được reconciler hoàn tất, không ghi sổ đôi | **Cần đồng ý riêng (R4)** |
| 10 | **FDS trả dữ liệu không hợp lệ** — harness offline trên lớp đã compile | — | Dữ liệu lạ không được coi là an toàn | Không chạm stack |

Không có PoC DoS / stress không giới hạn: request đồng thời tối đa ~10–20 mỗi kịch bản.
Nếu phát hiện thay đổi dữ liệu ngoài ví / giao dịch BUGHUNTER → dừng ngay và báo cáo.

## 8. Các điểm cần xác nhận trước khi tiếp tục

1. Cho phép khởi động **chỉ container `postgres`** để khảo sát read-only dữ liệu hiện có (đặc biệt giao dịch chưa kết
   thúc liên quan R1)?
2. Sau khảo sát, cho phép khởi động **toàn bộ stack** bằng image hiện có (`up -d`, không rebuild), chấp nhận việc
   reconciler xử lý các giao dịch thử cũ chưa kết thúc (nếu có)?
3. Cho phép `docker pause` / `unpause` ngắn FDS / wallet / BPS để kiểm chứng timeout (R4)? Nếu không, phần này chỉ
   phân tích tĩnh.
