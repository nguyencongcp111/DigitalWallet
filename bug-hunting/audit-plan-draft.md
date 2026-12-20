# Kế hoạch Defensive Code Audit — 20/12/2026

> Giai đoạn 1: khảo sát codebase và lập kế hoạch. **Chưa sửa code, chưa thay đổi database, migration, cấu hình
> hay dữ liệu.** Các "giả thuyết" ở mục 5 là điểm cần kiểm chứng, chưa phải kết luận.

## 1. Phạm vi

- **Mã nguồn:** nhánh `main` tại commit `a42ca04` (~7.900 dòng). Repo: `nguyencongcp111/DigitalWallet`.
- **Thành phần:** API Gateway, Auth Service, Payment Service, Wallet & Ledger Service, Fraud Detection Service (FDS),
  Bank Payment Simulator (BPS), web app React, hạ tầng Docker Compose.
- **Ngoài phạm vi:** triển khai production, hạ tầng mạng thật, thư viện bên thứ ba (chỉ ghi nhận phiên bản),
  ngân hàng thật.
- **Loại lỗi cần tìm:** functional bug, business logic, authentication/authorization, race condition /
  concurrency, transaction consistency, database integrity, distributed transaction / failure handling,
  OWASP Top 10 (2021) và OWASP API Security Top 10 (2023).

## 2. Kết quả khảo sát

### 2.1. Thành phần và kích thước

| Thành phần | Công nghệ | Dòng code chính | Kho dữ liệu |
|---|---|---|---|
| `backend/api-gateway` | Spring Cloud Gateway (WebFlux) | `JwtAuthenticationFilter` (89) | — |
| `backend/auth-service` | Spring Boot 3.4, JPA, Flyway | `AuthService` (246), `OtpChallengeService` (346) | `auth_db` (PostgreSQL), Redis db 0 |
| `backend/payment-service` | Spring Boot 3.4, JPA, Flyway | `PaymentFlowService` (386), `IdempotencyService` (124), `TransactionExecutor` (120), `ReconciliationJob` (72) | `payment_db` (PostgreSQL) |
| `backend/wallet-ledger-service` | Spring Boot 3.4, JPA, Flyway | `LedgerService` (128), `WalletService` (77) | `wallet_db` (PostgreSQL) |
| `fraud-detection-service` | FastAPI | `rule_based.py` (50) | **Không có database** (stateless) |
| `bank-payment-simulator` | FastAPI | `main.py` (201), `store.py` (45) | SQLite (volume) |
| `frontend/web-app` | React 18 + TS | `TxAuthFlow.tsx` (179), `api.ts` (99) | localStorage (JWT) |

> **Khác với mô tả trong yêu cầu audit:** FDS hiện **không có database riêng** — chỉ chấm điểm theo luật, không lưu
> lịch sử. Thành phần có database riêng ngoài 3 PostgreSQL là BPS (SQLite). Audit sẽ kiểm tra theo code thực tế.

### 2.2. Ranh giới tin cậy

```
Internet ──► web :3000 (nginx) ──► api-gateway :8080 ──JWT──► auth / payment / wallet (không publish port)
                                                     │
                     X-Account-Id (gateway gắn)  ◄───┘   Service ↔ service: /internal/** + X-Internal-Token (dùng chung)
Host-only: postgres 127.0.0.1:15432, mailpit 127.0.0.1:8025
```

- Gateway xoá `X-Account-Id`, `X-Account-Email`, `X-Internal-Token` từ client rồi gắn `X-Account-Id` từ JWT
  (HS256, kiểm tra issuer). Public: `POST /api/auth/register`, `POST /api/auth/login`, mọi `OPTIONS`.
- Downstream **tin hoàn toàn** `X-Account-Id`; không tự kiểm JWT. `/internal/**` bảo vệ bằng một token dùng chung.
- FDS và BPS không có xác thực (chỉ truy cập trong mạng Docker).
- Secret có giá trị mặc định trong `compose.yaml` / `application.yml` (`JWT_SECRET`, `INTERNAL_TOKEN`, `OTP_PEPPER`).

### 2.3. Bề mặt API

| Nhóm | Endpoint | Service |
|---|---|---|
| Public | `POST /api/auth/register`, `/login` | Auth |
| Người dùng | `GET/PUT /api/auth/me`, `POST /me/password`, `GET/POST /verify-email/otp`, `POST /verify-email` | Auth |
| Người dùng | `GET /api/notifications`, `POST /{id}/read`, `/read-all` | Auth |
| Người dùng | `GET /api/wallets/me`, `/me/reconciliation` | Wallet |
| Người dùng | `GET /api/transfers/recipient`, `POST /api/transfers`, `POST /api/deposits` | Payment |
| Người dùng | `POST /api/transactions/{id}/otp/verify`, `/otp/resend`, `/step-up`, `/cancel`; `GET /api/transactions[/{id}]` | Payment |
| Người dùng | `GET /api/banks`, `GET/POST /api/bank-accounts`, `DELETE /{id}`, `POST /{id}/default` | Payment |
| Nội bộ | `GET /internal/accounts/{id}`, `POST /internal/otp-challenges[/verify]` | Auth |
| Nội bộ | `POST /internal/wallets`, `GET /internal/wallets/...`, `POST /internal/ledger/transfers|deposits`, `GET /internal/ledger/postings/{id}`, `/integrity` | Wallet |
| Không xác thực (mạng nội bộ) | `POST /api/v1/evaluate` | FDS |
| Không xác thực (mạng nội bộ) | `/api/v1/account-links`, `/payments`, `/payments/{id}/refund`, `/accounts/.../top-up` | BPS |

### 2.4. Luồng nghiệp vụ trọng yếu

1. **Chuyển tiền / nạp tiền:** `PaymentController` → `PaymentFlowService.createTransfer/createDeposit`
   → `IdempotencyService.claim` → kiểm tra hạn mức, ví, số dư sơ bộ → `IdempotencyService.complete` (insert
   `Transaction` PENDING_OTP) → `AuthClient.issueOtp`.
2. **Xác thực OTP:** `verifyOtp` → Auth `OtpChallengeService.verify` (khoá `Account` + challenge) → OTP_VERIFIED
   → `continueAfterOtp` → `RiskService.assess` (FDS, timeout 2s, fallback) → PENDING_STEP_UP hoặc PROCESSING
   → `TransactionExecutor`.
3. **Thực thi:** chuyển tiền → `LedgerService.transfer` (khoá 2 ví theo thứ tự id, kiểm `ledger_postings` PK,
   bút toán kép). Nạp tiền → BPS charge → `LedgerService.deposit` → refund nếu ví từ chối.
4. **Phục hồi:** `ReconciliationJob` mỗi chu kỳ: PROCESSING > 10s → chạy lại; OTP_VERIFIED > 30s → chạy tiếp;
   PENDING_OTP / PENDING_STEP_UP quá 15 phút (theo `created_at`) → EXPIRED.
5. **Trạng thái:** `PENDING_OTP → OTP_VERIFIED → (PENDING_STEP_UP →) PROCESSING → COMPLETED | FAILED`,
   hoặc `CANCELLED | EXPIRED`.

## 3. Phương pháp

1. **Truy vết tĩnh** từ Controller → Service → Repository → SQL/migration cho từng luồng, cả nhánh thành công và
   thất bại (timeout, 4xx, 5xx, exception, crash giữa hai bước).
2. **Phân tích concurrency:** xác định ranh giới DB transaction, khoá (`PESSIMISTIC_WRITE`, unique constraint), thứ tự
   khoá, khoảng hở giữa "kiểm tra" và "ghi" (TOCTOU), hành vi khi hai instance / reconciler chạy song song.
3. **Phân tích tính nhất quán phân tán:** với mỗi lời gọi liên service, trả lời: gọi lại có idempotent không? Nếu
   timeout thì trạng thái nào được ghi? Ai phục hồi? Có vòng lặp vô hạn hoặc trạng thái treo không?
4. **Đối chiếu business rule** với `README.md`, `Update_9_Dec_26.md`, `Update_10_Dec_26.md`, `CLAUDE.md` trước khi
   kết luận một hành vi là lỗi.
5. **Kiểm chứng động (cần bạn đồng ý — xem mục 8):** viết PoC chạy trên stack dev local (`localhost`) để xác nhận
   finding: request đồng thời, replay key, giả lập FDS trả dữ liệu sai bằng cách gọi thẳng service trong mạng Docker.
6. **Phân loại:** `Confirmed` (có PoC hoặc chứng minh từ code không còn nghi ngờ), `Potential` (cần điều kiện chưa
   kiểm chứng), `Informational` (rủi ro thiết kế / cấu hình, chấp nhận được trong môi trường mô phỏng).
7. **Mức độ:**
   - **Critical:** tạo / mất tiền, sai sổ cái, chiếm tài khoản, bỏ qua OTP.
   - **High:** vượt hạn mức, bỏ qua step-up / FDS, giao dịch treo cần can thiệp tay, lộ dữ liệu người khác.
   - **Medium:** DoS logic (khoá tài khoản người khác), rò rỉ thông tin, xử lý lỗi sai nhưng tự phục hồi được.
   - **Low:** hardening, cấu hình mặc định, log.

## 4. Ma trận 10 kịch bản trọng tâm

| # | Kịch bản | Code cần truy vết | Câu hỏi kiểm chứng |
|---|---|---|---|
| 1 | Hai giao dịch dùng cùng số dư | `LedgerService.transfer` (L46-70), `WalletRepository.lockById`, `PaymentFlowService` L93-116 | Khoá ví có bao trọn kiểm tra số dư + ghi? Số dư sơ bộ ở Payment có bị dựa vào không? Hạn mức ngày có bị vượt khi nhiều giao dịch song song? |
| 2 | Retry chuyển / nạp tiền | `IdempotencyService.claim/complete/release`, `PaymentFlowService.resume`, `deliverFirstOtp` | Retry giữa các bước (sau claim, sau complete, sau OTP) có tạo giao dịch / email thứ hai? Takeover sau 60s có thể chạy song song với request gốc? |
| 3 | Idempotency key tái sử dụng / không nhất quán | `requestHash` (canonical), `IdempotencyRecord`, Auth `IdempotencyRecord`, migration `V2__idempotency_records.sql` | Field nào **không** có trong hash? Key hết hạn 24h rồi dùng lại? Hai service có cùng ngữ nghĩa? Bản ghi legacy? |
| 4 | OTP hết hạn / cũ / dùng nhiều lần | `OtpChallengeService.issue/verify`, `OtpChallenge.resend`, `PaymentFlowService.verifyOtp` | Gửi lại sau EXPIRED, verify song song, OTP của giao dịch A dùng cho B, OTP sau khi giao dịch đã CANCELLED/EXPIRED. |
| 5 | Đổi email khi OTP còn hiệu lực | `AuthService.updateProfile`, `invalidateAllUsable`, `email_version`, `verifyEmail` | Mọi đường tạo / xác thực OTP có kiểm `email_version`? JWT cũ (chứa email cũ) còn dùng được? Đổi email sang email đang chờ của người khác? |
| 6 | Payment timeout khi Ledger đã ghi | `TransactionExecutor.executeTransfer/Deposit`, `Remote.call`, `ReconciliationJob` | Timeout → giữ PROCESSING? Lần chạy lại nhận `ALREADY_APPLIED` → COMPLETED? Nạp tiền: BPS đã trừ, ví timeout, refund? |
| 7 | Ledger không cân / lệch số dư | `LedgerPostingRules`, `LedgerEntryRepository` (truy vấn integrity), `Wallet.debit/credit`, migration V1 wallet | Có đường nào cập nhật `wallets.balance` mà không có entry? Ràng buộc DB (CHECK balance ≥ 0, entry > 0)? Phí đi về đâu? |
| 8 | Giao dịch treo ở trạng thái trung gian | `ReconciliationJob`, `TransactionExecutor` nhánh refund lỗi, PENDING_OTP không có OTP | Trạng thái nào không bao giờ kết thúc? Có cảnh báo khi retry vô hạn? Reconciler chạy nhiều instance? |
| 9 | Bỏ qua step-up | `PaymentFlowService.stepUp`, `continueAfterOtp`, `PaymentController` step-up | Server có kiểm tra thật hay tin `confirmed=true` từ client? Có đường gọi `execute` khi chưa qua step-up? |
| 10 | FDS timeout / kết quả không hợp lệ | `RiskService.assess`, `RiskPolicy.fromFds/fallback`, `FdsClient`, `fraud-detection-service/app` | Giá trị `riskLevel` lạ / chữ thường, `riskScore` mâu thuẫn level, thiếu số dư → fallback có "fail-open" quá mức? |

## 5. Giả thuyết ban đầu cần kiểm chứng (từ khảo sát)

| ID | Giả thuyết | Vị trí | Liên quan |
|---|---|---|---|
| H1 | Hạn mức chuyển tiền/ngày chỉ tính COMPLETED, PROCESSING, OTP_VERIFIED, PENDING_STEP_UP lúc **tạo** giao dịch; nhiều giao dịch PENDING_OTP tạo song song rồi xác nhận lần lượt có thể vượt hạn mức; không kiểm tra lại khi thực thi. | `PaymentFlowService` L110-116 | KB1, business logic |
| H2 | `RiskPolicy.fromFds` chỉ coi `"HIGH"` (đúng chữ hoa) là cần step-up; `riskLevel` lạ hoặc `riskScore` cao với level LOW đều được cho qua. | `RiskPolicy` L19-24, `RiskService` L43 | KB10 |
| H3 | Fallback bỏ luật "rút cạn số dư" khi không lấy được số dư (null) → fail-open rộng hơn thiết kế. | `RiskService` L70-75, `RiskPolicy` L37 | KB10 |
| H4 | Step-up mô phỏng: server tin `confirmed=true` do client gửi (thiết kế phương án A) → kiểm tra xem có kiểm soát bù nào không. | `PaymentFlowService.stepUp` | KB9 |
| H5 | Nạp tiền: ví từ chối và refund BPS lỗi → giao dịch ở PROCESSING, reconciler lặp vô hạn, không cảnh báo. | `TransactionExecutor` L93-101 | KB6, KB8 |
| H6 | Khoá đăng nhập theo email (`auth:login-fail:{email}`) → kẻ tấn công khoá được tài khoản người khác; không giới hạn theo IP. | `AuthService.login` | OWASP A07 |
| H7 | JWT không bị thu hồi khi đổi mật khẩu / đổi email; claim `email` cũ được gateway chuyển xuống dưới dạng `X-Account-Email`. | `JwtAuthenticationFilter` L66-69, `JwtService` | KB5, A07 |
| H8 | Secret mặc định (`JWT_SECRET`, `INTERNAL_TOKEN`, `OTP_PEPPER`) → giả mạo token / gọi API nội bộ nếu triển khai thiếu `.env`. | `compose.yaml`, `application.yml` | A02, A05 |
| H9 | Reconciler + request gốc cùng thực thi một giao dịch (PROCESSING > 10s trong khi lời gọi ví còn chạy); tính đúng dựa hoàn toàn vào idempotency của Ledger/BPS. | `ReconciliationJob` L43-47 | KB6 |
| H10 | Ledger `ALREADY_APPLIED` không so sánh số tiền / ví với lần ghi trước. | `LedgerService` L53-55, L77-79 | KB7 |
| H11 | BPS SQLite: idempotency theo `payment_request_id` dưới truy cập đồng thời. | `bank-payment-simulator/app/main.py`, `store.py` | KB2, KB6 |
| H12 | Kiểm soát truy cập: xem chi tiết giao dịch, tài khoản ngân hàng, thông báo của người khác (IDOR). | `TransactionViews`, `BankAccountService`, `NotificationService` | A01 / API1 |

## 6. Checklist OWASP bổ sung

- **A01 / API1, API5:** IDOR trên `{id}`; endpoint nội bộ lộ qua gateway (path normalization `..`, `%2e`).
- **A02:** HS256 + secret mặc định; hash OTP / pepper; BCrypt cost.
- **A03:** JPQL/native query, SQLite trong BPS, header injection.
- **A04:** step-up mô phỏng, giới hạn OTP, hạn mức.
- **A05 / API8:** actuator (`health,info`), CORS, secret mặc định, cổng publish.
- **A07 / API2:** brute-force đăng nhập/OTP, enumeration qua thông báo lỗi đăng ký/đăng nhập, thu hồi phiên.
- **A08:** tin tưởng dữ liệu FDS/BPS không kiểm tra.
- **A09:** log có chứa OTP / email / token?
- **API3, API6:** mass assignment trong request DTO; luồng nghiệp vụ nhạy cảm không có rate limit (tạo giao dịch,
  liên kết ngân hàng).
- **Frontend:** JWT trong localStorage, XSS sink (`dangerouslySetInnerHTML`), xử lý lỗi.

## 7. Skills sử dụng (Claude-BugHunter)

Các skill của Claude-BugHunter được thiết kế cho săn lỗi qua HTTP trên target thật (recon, scope, autopilot).
Audit này là **white-box trên mã nguồn local**, nên chỉ dùng các skill làm checklist / phương pháp, **không** chạy
recon, quét mạng hay gửi request ra ngoài.

| Giai đoạn | Skill | Dùng cho |
|---|---|---|
| Concurrency | `hunt-race-condition` | KB1, KB2, KB4, H1, H9 |
| Business logic | `hunt-business-logic`, `hunt-fintech-graphql` (phần decimal / ledger / money-movement) | KB1–3, KB7, H1, H10 |
| Xác thực | `hunt-auth-bypass`, `hunt-jwt-crypto`, `hunt-session` | Gateway, H7, H8 |
| OTP / step-up | `hunt-mfa-bypass`, `hunt-brute-force` | KB4, KB5, KB9, H4, H6 |
| Phân quyền | `hunt-idor`, `hunt-api-misconfig` | H12, mass assignment |
| Lỗi & fail-open | `hunt-exceptional-conditions` | KB6, KB8, KB10, H2, H3, H5 |
| Spring | `hunt-springboot` | Actuator, cấu hình |
| Thẩm định | `triage-validation` | Phân loại Confirmed / Potential / Informational, loại finding yếu |
| Báo cáo | `report-writing` (chỉ lấy cấu trúc impact / root cause / remediation, không dùng định dạng nộp bounty) | Bug Hunting Report |

## 8. Các bước thực hiện

| Bước | Nội dung | Đầu ra |
|---|---|---|
| 1 | Khảo sát, lập kế hoạch (tài liệu này) | `docs/audit/Audit_Plan_20_Dec_26.md` |
| 2 | Truy vết tĩnh KB1–KB3, H1, H10 (tiền, hạn mức, idempotency) | Ghi chú finding |
| 3 | Truy vết tĩnh KB4, KB5, KB9, H4, H6, H7 (OTP, email, step-up, phiên) | Ghi chú finding |
| 4 | Truy vết tĩnh KB6–KB8, KB10, H2, H3, H5, H9, H11 (phân tán, phục hồi, FDS, BPS) | Ghi chú finding |
| 5 | Checklist OWASP, IDOR, cấu hình, frontend | Ghi chú finding |
| 6 | (Nếu được đồng ý) PoC động trên stack dev local cho các finding Critical/High | Kết quả PoC |
| 7 | Thẩm định (`triage-validation`), xếp mức độ, viết báo cáo | `docs/audit/Bug_Hunting_Report_20_Dec_26.md` |

**Kiểm chứng động** (bước 6) chỉ gửi request tới `localhost` của stack dev, tạo thêm tài khoản / giao dịch thử trong
database dev (giống `e2e_test.py`). Không sửa schema, migration, cấu hình hay source. Không chạy được bước này thì các
finding tương ứng sẽ được ghi là `Potential` kèm kịch bản tái hiện.

## 9. Giới hạn đã biết

- Không có môi trường production / nhiều instance → hành vi khi scale ngang chỉ phân tích lý thuyết.
- Phiên bản thư viện (Spring, jjwt, FastAPI…) chỉ được ghi nhận, không quét CVE tự động.
- Step-up "khuôn mặt" là mô phỏng theo quyết định thiết kế (phương án A) — sẽ đánh giá như rủi ro chấp nhận, không
  phải lỗi, trừ khi có đường bỏ qua ngoài thiết kế.
