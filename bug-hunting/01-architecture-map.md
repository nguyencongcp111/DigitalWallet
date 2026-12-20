# 01 — Architecture Map (đối chiếu với code tại `a42ca04`)

Chi tiết môi trường: `phase0-environment-recon.md`. Các sơ đồ dưới đây được dựng từ code, không chỉ từ tài liệu.

## 1. Ranh giới service và quyền sở hữu dữ liệu

```mermaid
flowchart LR
  Browser -->|":3000"| Web[web nginx + React]
  Browser -->|":8080 /api/**"| GW[API Gateway<br/>JWT HS256, strip X-Account-*, X-Internal-Token]
  Web -->|/api| GW
  GW -->|"/api/auth/**, /api/notifications/**<br/>+X-Account-Id"| AUTH[Auth Service]
  GW -->|"/api/wallets/**"| WAL[Wallet & Ledger]
  GW -->|"/api/transfers|deposits|transactions|bank-accounts|banks"| PAY[Payment Service]
  PAY -->|"/internal/accounts, /internal/otp-challenges<br/>X-Internal-Token"| AUTH
  PAY -->|"/internal/wallets, /internal/ledger<br/>X-Internal-Token"| WAL
  AUTH -->|"/internal/wallets (tạo ví)"| WAL
  PAY -->|"/api/v1/evaluate (không xác thực)"| FDS[FDS FastAPI]
  PAY -->|"/api/v1/payments|account-links (không xác thực)"| BPS[BPS FastAPI]
  AUTH --> AUTHDB[(auth_db)]
  AUTH --> REDIS[(Redis)]
  AUTH -->|SMTP| MAIL[Mailpit]
  PAY --> PAYDB[(payment_db)]
  WAL --> WALDB[(wallet_db)]
  BPS --> SQLITE[(SQLite)]
```

| Database | Bảng | Chủ sở hữu |
|---|---|---|
| `auth_db` | `accounts`, `otp_challenges`, `notifications`, `idempotency_records` (caller_service) | Auth |
| `payment_db` | `transactions`, `linked_bank_accounts`, `idempotency_records` (account_id) | Payment |
| `wallet_db` | `wallets`, `ledger_accounts`, `ledger_postings`, `ledger_entries` | Wallet & Ledger |
| Redis | `auth:login-fail:{email}`, `auth:otp:account:{id}:sends` | Auth |
| SQLite (BPS) | `bank_accounts`, `links`, `payments` | BPS |

Tham chiếu chéo service là logic (UUID), không có FK vật lý.

## 2. Authentication flow

```mermaid
sequenceDiagram
  participant C as Client
  participant G as Gateway
  participant A as Auth
  participant W as Wallet
  C->>G: POST /api/auth/register (public)
  G->>A: forward (strip X-Account-*)
  A->>A: BCrypt, insert account (TX)
  A->>W: POST /internal/wallets (trong TX của account)
  A-->>C: JWT {sub=accountId, email, iss, exp=60'}
  A->>A: OTP EMAIL_VERIFICATION (sau commit, lỗi bị nuốt)
  C->>G: GET /api/** + Bearer
  G->>G: verify HS256 + issuer + exp
  G->>A: X-Account-Id = sub
```

Khác tài liệu: không có logout / thu hồi token (BH-11). Khoá đăng nhập theo email (BH-06).

## 3. Transfer flow

```mermaid
sequenceDiagram
  participant C as Client
  participant P as Payment
  participant A as Auth
  participant F as FDS
  participant W as Wallet&Ledger
  C->>P: POST /transfers (Idempotency-Key)
  P->>P: claim idempotency_records (IN_PROGRESS)
  P->>W: wallet sender/receiver, kiểm tra số dư sơ bộ
  P->>P: hạn mức ngày (không tính PENDING_OTP — BH-01)
  P->>P: insert Transaction PENDING_OTP + record COMPLETED (1 TX)
  P->>A: issue OTP (key create:otp_request_key)
  C->>P: POST /transactions/{id}/otp/verify
  P->>A: verify (khoá Account + challenge)
  P->>P: PENDING_OTP → OTP_VERIFIED
  P->>W: số dư (feature) — lỗi ⇒ null (BH-05)
  P->>F: evaluate (timeout 2s) — lỗi ⇒ fallback
  alt HIGH
    P->>P: PENDING_STEP_UP → client POST /step-up {confirmed:true} (BH-07)
  end
  P->>P: PROCESSING
  P->>W: /internal/ledger/transfers (khoá 2 ví theo id, PK ledger_postings)
  W-->>P: APPLIED / ALREADY_APPLIED / INSUFFICIENT_BALANCE
  P->>P: COMPLETED / FAILED (timeout ⇒ giữ PROCESSING → reconciler)
```

## 4. Deposit flow

Như transfer tới bước PROCESSING, sau đó: BPS `POST /payments` (idempotent theo `paymentRequestId = transactionId`) →
ghi `bank_reference` → Wallet `/internal/ledger/deposits` → COMPLETED. Ví từ chối → BPS refund → FAILED `DEPOSIT_REVERSED`;
refund lỗi → giữ PROCESSING (BH-13). Tài khoản ngân hàng không được kiểm tra lại trạng thái khi thực thi (BH-14).

## 5. OTP verification flow (Auth)

- `issue`: khoá `Account` → idempotency `(caller_service, key)` → challenge mới nhất cùng `email_version`:
  AVAILABLE/EXPIRED ⇒ gửi lại (cooldown 60s, ≤3 lần, giữ `attempt_count`); USED ⇒ lỗi; INVALIDATED do sai ⇒ lỗi / khoá 15'
  (email) → flush → gửi email trước commit (lỗi ⇒ rollback, 503).
- `verify`: khoá `Account` → challenge mới nhất → khác `email_version` ⇒ INVALIDATED / NOT_FOUND → hết hạn ⇒ EXPIRED → so hash
  (constant-time) → sai ⇒ `attempt_count++` (đủ 5 ⇒ INVALIDATED) → đúng ⇒ USED.

## 6. FDS evaluation flow

`RiskService.features` (Payment tự tính: số giao dịch/giờ, tổng 24h, người nhận mới, giờ, tuổi tài khoản, số dư từ Wallet)
→ FDS rule-based (điểm cộng dồn, cắt [0,1], ngưỡng 0.40 / 0.70) → `RiskPolicy.fromFds` (chỉ `"HIGH"` ⇒ step-up, BH-04).
FDS lỗi / không phản hồi ⇒ `RiskPolicy.fallback` (≥10tr, người nhận mới ≥5tr, ≥5 giao dịch/giờ, ≥90% số dư) — luật số dư
bị bỏ qua khi không có số dư (BH-05).

## 7. Wallet & Ledger flow

Mô hình kế toán: ví = tài khoản **LIABILITY** (credit-normal). Chuyển: DEBIT ví gửi (amount+fee), CREDIT ví nhận (amount),
CREDIT `SYS_FEE_REVENUE` (fee). Nạp: DEBIT `SYS_BANK_SETTLEMENT` (ASSET), CREDIT ví. `ledger_postings.transaction_id` là PK
(chống ghi đôi), `wallets.balance CHECK >= 0`, `ledger_entries.amount CHECK > 0`. Số dư lưu trên `wallets` và cập nhật trong
cùng DB transaction với bút toán, khoá ví bằng `SELECT … FOR UPDATE` theo thứ tự id.

## 8. Trạng thái giao dịch

```mermaid
stateDiagram-v2
  [*] --> PENDING_OTP
  PENDING_OTP --> OTP_VERIFIED: OTP đúng
  PENDING_OTP --> CANCELLED: user huỷ
  PENDING_OTP --> EXPIRED: 15' (reconciler)
  PENDING_OTP --> FAILED: sai OTP 5 lần / Auth từ chối phát OTP
  OTP_VERIFIED --> PENDING_STEP_UP: HIGH / fallback
  OTP_VERIFIED --> PROCESSING
  PENDING_STEP_UP --> PROCESSING: confirmed=true
  PENDING_STEP_UP --> CANCELLED: confirmed=false / huỷ
  PENDING_STEP_UP --> EXPIRED
  PROCESSING --> COMPLETED
  PROCESSING --> FAILED
```

`Transaction.moveTo` không tự kiểm tra chuyển trạng thái hợp lệ; mọi kiểm tra nằm ở caller dưới khoá dòng (`TxStore.withLock`).
PoC06 không tìm thấy chuyển trạng thái sai.
