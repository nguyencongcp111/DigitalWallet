# 04 — Findings (chi tiết)

Commit kiểm toán: `a42ca04`. Môi trường PoC: stack dev local (`localhost:8080`), dữ liệu `BUGHUNTER_` (xem `05-test-data-inventory.md`).
Bằng chứng gốc: `bug-hunting/evidence/*.json|txt`, script: `bug-hunting/poc/`.
Không có password, OTP, token hay secret thật trong tài liệu này (secret mặc định dev được nhắc tên, không phải giá trị).

| ID | Tiêu đề | Severity | Confidence | Trạng thái | Service |
|---|---|---|---|---|---|
| BH-01 | Vượt hạn mức chuyển tiền/ngày bằng các giao dịch PENDING_OTP | **High** | Cao | Confirmed → **Đã khắc phục** | Payment |
| BH-02 | Vượt `InternalTokenFilter` bằng path parameter / percent-encoding → gọi API nội bộ, ghi có ví không qua Payment | **High** | Cao | Confirmed → **Đã khắc phục** | Auth, Wallet |
| BH-03 | Secret mặc định (JWT, internal token, OTP pepper) được dùng thật; gateway bind `0.0.0.0` → giả mạo JWT | **High** | Cao | Confirmed → **Đã khắc phục** | Gateway, Auth, hạ tầng |
| BH-04 | Kết quả FDS sai định dạng / mâu thuẫn bị coi là an toàn (fail-open) hoặc làm giao dịch kẹt OTP_VERIFIED | **Medium** | Cao | Confirmed (offline) + Potential → **Đã khắc phục** | Payment |
| BH-05 | Thiếu số dư khi chấm điểm → luật `BALANCE_DRAIN` bị bỏ qua nhưng vẫn ghi `EVALUATED` | **Medium** | Cao | Confirmed → **Đã khắc phục** | Payment, FDS |
| BH-06 | Khoá đăng nhập theo email → kẻ tấn công không cần xác thực khoá tài khoản nạn nhân | **Medium** | Cao | Confirmed → **Đã khắc phục** | Auth |
| BH-07 | Step-up chỉ là cờ `confirmed=true` do client gửi; `method` không kiểm tra | **Medium** | Cao | Confirmed (thiết kế) → **Đã khắc phục** | Payment |
| BH-08 | Client nhận 504 trong khi giao dịch vẫn COMPLETED (chuỗi timeout > timeout gateway) | **Low** | Cao | Confirmed → **Đã khắc phục** | Gateway, Payment |
| BH-09 | Thiếu header `Idempotency-Key` trả 401 `UNAUTHENTICATED` (frontend đăng xuất người dùng) | **Low** | Cao | Confirmed → **Đã khắc phục** | Payment, Web |
| BH-10 | Gateway chuyển tiếp path traversal; service trả 500 + stack trace cho 404 | **Low** | Cao | Confirmed → **Đã khắc phục** | Gateway, mọi service |
| BH-11 | Không thu hồi JWT (không có logout server, đổi mật khẩu / email không vô hiệu token) | **Low** | Cao | Confirmed → **Đã khắc phục** | Auth, Gateway |
| BH-12 | OTP email cũ sau khi đổi email bị tính là lần sai của challenge mới | **Low** | Cao | Confirmed → **Đã khắc phục** | Auth |
| BH-13 | Giao dịch PROCESSING có thể lặp vô hạn (refund lỗi / downstream 5xx), không có giới hạn hay cảnh báo | **Low** | Trung bình | Potential → **Đã khắc phục** | Payment |
| BH-14 | Nạp tiền vẫn trừ tài khoản ngân hàng đã huỷ liên kết sau khi tạo giao dịch | **Low** | Trung bình | Potential → **Đã khắc phục** | Payment |
| BH-15 | Giá trị không giới hạn độ dài vào cột giới hạn (`step_up_method` 30, `risk_reasons` 1000) → 500 / kẹt | **Low** | Trung bình | Potential → **Đã khắc phục** | Payment |
| BH-16 | Reconciler không có khoá phân tán; ngưỡng 10s trùng read-timeout ví 10s → thực thi chồng | **Informational** | Cao | Confirmed (quan sát) → **Đã khắc phục** | Payment |
| BH-17 | FDS, BPS không xác thực; BPS có endpoint dev (top-up) trong cùng mạng | **Informational** | Cao | Confirmed (cấu hình) → **Đã khắc phục** | FDS, BPS |
| BH-18 | Dò email qua đăng ký (409 `EMAIL_EXISTS`); không giới hạn theo IP cho register/login | **Informational** | Cao | Confirmed (tĩnh) → **Đã khắc phục** | Auth |
| BH-19 | Khác biệt tài liệu ↔ code (logout, FDS database, OTP tự gửi, không yêu cầu email đã xác minh để giao dịch) | **Informational** | Cao | Confirmed (tĩnh) → **Đã khắc phục** | — |

**Giai đoạn 3 (nhánh `fix/audit-phase3`)** — BH-07 (step-up bằng mật khẩu), BH-09, BH-10, BH-11 (logout + thu hồi token),
BH-12, BH-14, BH-16, BH-17 (token dịch vụ FDS/BPS), BH-18 (giới hạn đăng ký theo IP), BH-19 (bắt buộc email đã xác minh):
đã khắc phục theo `docs/overview/update/Update_21_Dec_26.md` §8; E2E 109/109 với hồi quy cho từng finding.

---

## BH-01 — Vượt hạn mức chuyển tiền/ngày bằng các giao dịch PENDING_OTP

- **Severity:** High · **Confidence:** Cao · **Status:** Confirmed · **Service:** Payment
- **File:** `backend/payment-service/src/main/java/com/digitalwallet/payment/service/PaymentFlowService.java:110-116`;
  `.../domain/TransactionRepository.java` (`sumTransfers`).
- **Root cause:** hạn mức chỉ được kiểm tra **khi tạo** giao dịch, và tổng "đã dùng" chỉ tính
  `COMPLETED, PROCESSING, OTP_VERIFIED, PENDING_STEP_UP` — **không tính `PENDING_OTP`**. Không có kiểm tra lại khi xác
  minh OTP, sau step-up hay khi thực thi; cũng không có khoá / giữ chỗ hạn mức theo tài khoản.
- **Evidence (PoC02, `evidence/poc02_daily_limit.json`):** C có 250.000.000 ₫ (5 lần nạp hợp lệ). Tạo 5 giao dịch 50.000.000 ₫
  liên tiếp → **cả 5 được tạo** (`rejected_at_creation: []`); xác nhận lần lượt → **cả 5 COMPLETED**, tổng
  **250.000.000 > 200.000.000**. Ledger vẫn cân (đây là lỗi nghiệp vụ, không phải lỗi sổ cái). Lỗi mang tính tất định.
- **Business impact:** hạn mức ngày (kiểm soát chống gian lận / tuân thủ) mất tác dụng; kẻ chiếm được phiên + OTP rút
  được toàn bộ số dư vượt hạn mức trong một ngày.
- **Reproduction:** `python bug-hunting/poc/poc02_daily_limit.py`.
- **Expected:** giao dịch thứ 5 bị từ chối (`DAILY_LIMIT_EXCEEDED`) khi tạo hoặc khi thực thi.
- **Actual:** cả 5 hoàn tất.
- **Recommended fix:** tính cả `PENDING_OTP` vào hạn mức (giữ chỗ), **và** kiểm tra lại trong cùng DB transaction có khoá
  theo tài khoản ngay trước khi chuyển sang `PROCESSING` (ví dụ bảng `daily_limit_usage(account_id, day)` cập nhật
  `UPDATE ... SET used = used + :amt WHERE used + :amt <= :max`). Giải phóng phần giữ chỗ khi CANCELLED/EXPIRED/FAILED.
- **Regression test:** integration test: tạo N giao dịch PENDING_OTP với tổng > hạn mức → giao dịch vượt bị từ chối;
  test song song: 2 luồng xác nhận đồng thời không vượt hạn mức; test giải phóng hạn mức khi huỷ.

- **Khắc phục (nhánh `fix/audit-high-findings`):** `PaymentFlowService.reserveDailyLimit` — advisory lock theo tài khoản
  (`AccountLocks`) + kiểm tra hạn mức trong cùng DB transaction với insert (`IdempotencyService.complete(..., guard)`); tổng
  tính `PENDING_OTP, OTP_VERIFIED, PENDING_STEP_UP, PROCESSING, COMPLETED`. Kiểm chứng lại: PoC02 → 4 tạo được, lần thứ 5
  `DAILY_LIMIT_EXCEEDED`, tổng 200.000.000 (`evidence/poc02_daily_limit_after_fix.json`); E2E mới: 6 giao dịch 50 triệu
  đồng thời → đúng 4 được giữ chỗ, huỷ 1 thì tạo lại được.

## BH-02 — Vượt `InternalTokenFilter` bằng path parameter / percent-encoding

- **Severity:** High · **Confidence:** Cao · **Status:** Confirmed · **Service:** Auth, Wallet & Ledger
- **File:** `backend/auth-service/src/main/java/com/digitalwallet/auth/common/InternalTokenFilter.java:24-26`,
  `backend/wallet-ledger-service/src/main/java/com/digitalwallet/wallet/common/InternalTokenFilter.java:24-26`.
- **Root cause:** filter quyết định bỏ qua bằng `!request.getRequestURI().startsWith("/internal/")` trên URI **thô**, trong khi
  Spring MVC so khớp handler trên đường dẫn **đã giải mã và bỏ `;params`**. `/internal;x=1/...` hay `/%69nternal/...`
  không bắt đầu bằng `/internal/` (filter bỏ qua) nhưng vẫn khớp `@RequestMapping("/internal")`.
- **Evidence (PoC08, `evidence/poc08_internal_filter.txt`, chạy từ trong container FDS):**
  - `GET /internal/accounts/{id}` → **403**; `GET /internal;x=1/accounts/{id}` và `/%69nternal/accounts/{id}` → **200** (lộ hồ sơ).
  - `GET /internal;x=1/ledger/integrity` → **200**; `/%69nternal/wallets/by-account/{id}` → **200**.
  - `POST /%69nternal/ledger/deposits` (1 ₫, ví BUGHUNTER_I07) → **200 APPLIED**, số dư 100.000 → 100.001, có 2 bút toán,
    **không có giao dịch tương ứng trong `payment_db`** và không có thanh toán ngân hàng.
  - Qua gateway (internet) **không** khai thác được: route chỉ nhận `/api/**` và MVC không chuẩn hoá `..` (PoC07 g, BH-10).
- **Business impact:** bất kỳ thành phần nào trong mạng nội bộ (FDS, BPS — vốn không xác thực, BH-17 — hoặc một SSRF trong
  tương lai) có thể **tạo tiền** (`/internal/ledger/deposits`), chuyển tiền giữa ví bất kỳ (`/internal/ledger/transfers`),
  phát / xác minh OTP thay người dùng (`/internal/otp-challenges`), đọc hồ sơ. Ledger vẫn "cân" nên kiểm tra integrity
  không phát hiện; chỉ đối soát chéo Payment ↔ Ledger mới thấy.
- **Reproduction:** `docker compose exec -T fraud-detection-service python - <ACCOUNT_ID> < bug-hunting/poc/poc08_internal_filter.py`.
- **Expected:** mọi request tới handler `/internal/**` đều phải có `X-Internal-Token` hợp lệ.
- **Actual:** chỉ request có URI thô đúng tiền tố mới bị kiểm tra.
- **Recommended fix:** không quyết định dựa trên URI thô: áp filter cho **mọi** request và kiểm tra theo đường dẫn đã
  chuẩn hoá (`ServletRequestPathUtils`/`UrlPathHelper.getPathWithinApplication`) hoặc dùng Spring Security
  `requestMatchers("/internal/**")` (có `StrictHttpFirewall` chặn `;` và ký tự mã hoá); cách ly mạng (network riêng cho
  internal API), token riêng từng service hoặc mTLS. Bổ sung đối soát Payment ↔ Ledger (posting không có transaction).
- **Regression test:** MockMvc: `/internal;x/accounts/..`, `/%69nternal/...`, `/INTERNAL/...`, `//internal/...` không có token → 403.

- **Khắc phục:** `InternalTokenFilter` (Auth, Wallet) kiểm tra theo đường dẫn đã giải mã, bỏ `;params`, gộp `//`, giải
  `.`/`..`, không phân biệt hoa thường. Unit test 17 trường hợp mỗi service. Kiểm chứng lại PoC08: mọi biến thể → 403, kể cả
  `POST /%69nternal/ledger/deposits` (`evidence/poc08_internal_filter_after_fix.txt`); E2E mới chạy từ trong mạng nội bộ.
- **Chưa xử lý (khuyến nghị bổ sung):** tách mạng nội bộ / token riêng từng service; đối soát chéo Payment ↔ Ledger.

## BH-03 — Secret mặc định được dùng thật; giả mạo JWT

- **Severity:** High (dev đang chạy, bind `0.0.0.0`); Critical nếu triển khai với cấu hình này · **Confidence:** Cao ·
  **Status:** Confirmed · **Service:** Gateway, Auth, hạ tầng
- **File:** `infrastructure/compose.yaml:9,100,102,138,147,156`; `backend/auth-service/src/main/resources/application.yml:29,32`;
  `backend/api-gateway/src/main/resources/application.yml` (`app.jwt.secret`); không có `infrastructure/.env`.
- **Root cause:** `JWT_SECRET`, `INTERNAL_TOKEN`, `OTP_PEPPER` có giá trị mặc định nằm trong repo; ứng dụng khởi động bình
  thường với giá trị đó; gateway (8080) và web (3000) publish trên mọi interface.
- **Evidence (PoC07 c):** token HS256 tự ký bằng secret mặc định cho một tài khoản BUGHUNTER → gateway trả **200** và mở đúng
  ví của tài khoản đó. Kiểm tra âm tính đều đúng: `alg=none`, sai secret, sai issuer, hết hạn → 401.
- **Business impact:** ai đọc được repo và biết `accountId` (UUID) của nạn nhân có thể mạo danh hoàn toàn (OTP vẫn cần để
  chuyển tiền, nhưng xem dữ liệu, đổi email → nhận OTP về email của kẻ tấn công → chiếm tài khoản). `INTERNAL_TOKEN` mặc
  định khiến BH-02 không cần bypass.
- **Reproduction:** `python bug-hunting/poc/poc07_authz.py` (mục c).
- **Recommended fix:** bỏ giá trị mặc định cho secret (`${JWT_SECRET:?required}`), fail-fast khi secret ngắn / trùng giá trị
  mẫu; dùng RS256/EdDSA với khoá riêng chỉ ở Auth; bind cổng dev vào `127.0.0.1`.
- **Regression test:** test khởi động: thiếu / dùng secret mẫu → ứng dụng không khởi động.

- **Khắc phục:** bỏ giá trị mặc định của `JWT_SECRET`, `INTERNAL_TOKEN`, `OTP_PEPPER` trong `application.yml` và
  `compose.yaml` (compose báo lỗi nếu thiếu); `Secrets.require` ở cả 4 service từ chối khởi động với secret thiếu / < 32 ký
  tự / placeholder; `scripts/development/init_env.py` sinh `infrastructure/.env` ngẫu nhiên cho từng máy; mọi cổng publish
  bind `127.0.0.1`. Kiểm chứng lại: token ký bằng secret mặc định cũ → 401; gateway không truy cập được từ IP LAN
  (`evidence/poc07c_after_fix.json`); gateway khởi động với secret mẫu → `IllegalStateException`.
- **Chưa xử lý:** chuyển sang RS256/EdDSA; mật khẩu database dev vẫn có giá trị mặc định (chỉ mở trên localhost).

## BH-04 — Kết quả FDS sai định dạng / mâu thuẫn bị coi là an toàn hoặc làm giao dịch kẹt

- **Severity:** Medium · **Confidence:** Cao · **Status:** Confirmed (harness offline) + Potential (kẹt trạng thái)
- **File:** `backend/payment-service/src/main/java/com/digitalwallet/payment/service/RiskPolicy.java:19-24`,
  `RiskService.java:43-46`; ràng buộc `payment_db` `risk_level CHECK (LOW|MEDIUM|HIGH)` (`V1__init.sql:44`).
- **Root cause:** chỉ kiểm tra `riskLevel != null` và `evaluationStatus == "EVALUATED"`; step-up chỉ khi chuỗi đúng `"HIGH"`.
  Không đối chiếu `riskScore` với ngưỡng, không kiểm tra miền giá trị.
- **Evidence (PoC10, `evidence/poc10_fds_invalid.txt`):** `LOW/0.99`, `MEDIUM/1.70`, `LOW/-1` → `stepUpRequired=false`;
  `high`, `CRITICAL`, `" HIGH"` → `stepUpRequired=false` và giá trị này sẽ vi phạm CHECK khi ghi (`recordRisk`) →
  exception trong `continueAfterOtp` → giao dịch ở `OTP_VERIFIED`, reconciler gọi lại mỗi 30s vô hạn (Potential, suy ra từ code + schema).
- **Business impact:** trái chính sách "không coi FDS không phản hồi là bằng chứng an toàn"; một FDS lỗi / bị thay thế /
  mô hình mới trả dữ liệu lệch có thể cho qua giao dịch rủi ro cao mà không có step-up hoặc làm kẹt giao dịch.
- **Reproduction:** `jshell --class-path <payment classes> bug-hunting/poc/poc10_fds_invalid.jsh`.
- **Recommended fix:** parse `riskLevel` thành enum (không phân biệt hoa thường), kiểm tra `0 ≤ score ≤ 1` và level khớp
  ngưỡng; nếu không hợp lệ → coi như `NOT_EVALUATED` và áp fallback; lấy `max(level theo score, level trả về)`.
- **Regression test:** unit test `RiskPolicy` cho các trường hợp trên; integration test với FDS stub trả dữ liệu lỗi.

- **Khắc phục (nhánh `fix/audit-phase2`):** `RiskPolicy.fromFds` đọc chặt (enum không phân biệt hoa thường, điểm ∈ [0,1],
  mức không thấp hơn mức suy ra từ điểm 0,40/0,70); không hợp lệ ⇒ `NOT_EVALUATED` + fallback (`FDS_INVALID_RESPONSE`).
  Unit test `RiskPolicyAuditTest` (16 trường hợp). Phần kẹt `OTP_VERIFIED` hết khả năng vì mức luôn được chuẩn hoá.

## BH-05 — Thiếu số dư khi chấm điểm → bỏ qua `BALANCE_DRAIN` nhưng vẫn ghi `EVALUATED`

- **Severity:** Medium · **Confidence:** Cao · **Status:** Confirmed · **Service:** Payment, FDS
- **File:** `RiskService.java:70-75` (nuốt lỗi, `balance = null`); `fraud-detection-service/app/models/rule_based.py`
  (luật drain chỉ chạy khi có `senderBalance`); `RiskPolicy.java:37` (fallback cũng bỏ qua khi null).
- **Evidence (PoC09, `evidence/poc09_timeouts.json`):** giao dịch đối chứng 95% số dư → `MEDIUM 0.55 [BALANCE_DRAIN, …]`;
  cùng loại giao dịch khi Wallet chậm → `LOW 0.25 [NEW_ACCOUNT, ELEVATED_VELOCITY]`, `evaluationStatus=EVALUATED`.
- **Business impact:** tín hiệu rủi ro quan trọng nhất (rút cạn ví) biến mất đúng lúc hệ thống đang suy giảm; báo cáo ghi
  "đã đánh giá đầy đủ" nên không thể truy vết.
- **Recommended fix:** khi thiếu feature bắt buộc → đánh dấu `DEGRADED/NOT_EVALUATED` và áp fallback có luật drain dựa trên
  số dư lúc thực thi (Ledger đã biết số dư khi khoá ví), hoặc yêu cầu step-up cho giao dịch lớn khi thiếu số dư.
- **Regression test:** stub WalletClient ném timeout → giao dịch 95% số dư phải `stepUpRequired=true` hoặc `NOT_EVALUATED`.

- **Khắc phục:** `RiskPolicy.applyMissingFeatures` — thiếu số dư ⇒ lý do `FEATURE_MISSING_BALANCE` và step-up cho chuyển
  tiền ≥ 1.000.000 ₫. Kiểm chứng lại PoC09 b: giao dịch 95% số dư khi Wallet chậm → `PENDING_STEP_UP`, không ghi sổ
  (`evidence/poc09_timeouts_after_fix.json`).

## BH-06 — Khoá đăng nhập theo email → DoS tài khoản nạn nhân

- **Severity:** Medium · **Confidence:** Cao · **Status:** Confirmed · **Service:** Auth
- **File:** `backend/auth-service/src/main/java/com/digitalwallet/auth/service/AuthService.java:89-106`.
- **Root cause:** bộ đếm `auth:login-fail:{email}` không gắn với nguồn (IP / thiết bị); đủ 5 lần sai là khoá cứng 15 phút,
  kể cả với mật khẩu đúng.
- **Evidence (PoC07 d):** kẻ tấn công **không đăng nhập** gửi 5 lần mật khẩu sai cho email của nạn nhân (401 ×5) → nạn nhân
  đăng nhập đúng mật khẩu nhận **429 `LOGIN_TEMPORARILY_LOCKED`**.
- **Business impact:** khoá liên tục bất kỳ tài khoản nào biết email (lặp mỗi 15 phút); không có giới hạn theo IP nên cũng
  không chặn được password spraying trên nhiều email.
- **Recommended fix:** đếm theo `(email, IP)` và theo IP; backoff tăng dần / CAPTCHA thay vì khoá cứng; thông báo cho chủ tài khoản.
- **Regression test:** 5 lần sai từ IP A không chặn đăng nhập đúng từ IP B; vượt ngưỡng theo IP bị chặn.

- **Khắc phục:** `LoginThrottle` — backoff theo (email, IP) 1, 2, 4… giây (tối đa 15'), 50 lần sai/IP/15', 100 lần sai/email/giờ;
  gateway gắn `X-Client-IP` (chỉ tin `X-Real-IP` từ container `web`). E2E: kẻ tấn công từ IP khác bị chậm lại
  (`401 401 401 429 429 429`), chủ tài khoản vẫn đăng nhập được.

## BH-07 — Step-up chỉ là cờ `confirmed=true` từ client

- **Severity:** Medium (rủi ro thiết kế đã chấp nhận — phương án A "mô phỏng") · **Confidence:** Cao · **Status:** Confirmed
- **File:** `PaymentFlowService.java:232-253` (`stepUp`), `PaymentController.java:29,85-89` (`StepUpRequest(method, confirmed)`).
- **Evidence:** PoC02 — cả 5 giao dịch 50.000.000 ₫ mức **HIGH** đều hoàn tất chỉ bằng `{"method":"SIMULATED_FACE","confirmed":true}`;
  PoC06 — hai request step-up song song chỉ một thành công (không có lỗi race). `method` chỉ `@NotBlank`, không có danh sách
  cho phép.
- **Business impact:** với giao dịch HIGH, step-up không thêm yếu tố xác thực nào so với phiên đã có (JWT + OTP email).
- **Recommended fix (khi thoát chế độ mô phỏng):** step-up phải là yếu tố độc lập do server kiểm tra (nhập lại mật khẩu,
  OTP kênh khác, WebAuthn — phương án C); tối thiểu: whitelist `method`, lưu bằng chứng.
- **Regression test:** step-up không có bằng chứng hợp lệ → 422; `method` ngoài whitelist → 400.

## BH-08 — Client nhận 504 trong khi giao dịch vẫn hoàn tất

- **Severity:** Low · **Confidence:** Cao · **Status:** Confirmed · **Service:** Gateway, Payment
- **File:** `backend/api-gateway/src/main/resources/application.yml:31` (`response-timeout: 20s`); `WalletClient.java:19`
  (read 10s); `RiskService.features` + `TransactionExecutor.executeTransfer` gọi Wallet tuần tự trong request xác minh OTP.
- **Evidence (PoC09 b):** Wallet chậm → client nhận **504 sau 25s**; giao dịch **COMPLETED** với đúng 1 posting.
- **Business impact:** người dùng thấy lỗi cho một khoản tiền đã đi; có thể tạo giao dịch mới (key mới) → chuyển hai lần.
- **Recommended fix:** trả về sớm trạng thái `PROCESSING` (xử lý bất đồng bộ) hoặc đặt ngân sách timeout tổng < timeout
  gateway; frontend khi lỗi mạng/5xx ở bước xác nhận phải tải lại trạng thái giao dịch thay vì báo thất bại.
- **Regression test:** Wallet stub trễ 15s → API trả 200/202 `PROCESSING` trong < 20s.

- **Khắc phục:** OTP verify / step-up trả về ngay, chấm điểm + ghi sổ chạy nền (`txProcessingExecutor`), giao diện polling.
  Kiểm chứng lại PoC09 b: Wallet bị pause → client HTTP 200 (trước: 504).

## BH-09 — Thiếu `Idempotency-Key` trả 401

- **Severity:** Low · **Status:** Confirmed · **File:** `backend/payment-service/.../common/GlobalExceptionHandler.java:31-34`.
- **Evidence (PoC07 f):** `POST /api/transfers` không có header → **401 `UNAUTHENTICATED`**. `frontend/web-app/src/services/api.ts:44`
  gọi `onUnauthorized` (đăng xuất) với mọi 401 khi có token.
- **Fix:** chỉ ánh xạ thiếu `X-Account-Id` thành 401; header khác → 400 `VALIDATION_ERROR`.
- **Regression test:** thiếu `Idempotency-Key` → 400.

## BH-10 — Gateway chuyển tiếp path traversal; 404 thành 500 + stack trace

- **Severity:** Low · **Status:** Confirmed · **File:** route trong `api-gateway/.../application.yml`; `GlobalExceptionHandler`
  (catch-all `Exception` → 500) ở mọi service.
- **Evidence (PoC07 g + log):** `/api/auth/..;/../internal/...`, `/api/wallets/%2e%2e/%2e%2e/internal/...` được gateway chuyển
  xuống; service ghi `ERROR ... NoResourceFoundException` kèm stack trace và trả **500** (không lộ dữ liệu).
- **Fix:** gateway từ chối path có `..`, `;`, `%2e`, `%2f`; xử lý `NoResourceFoundException` → 404 không log ERROR.

## BH-11 — Không thu hồi JWT

- **Severity:** Low · **Status:** Confirmed · **File:** `JwtService.java`, `JwtAuthenticationFilter.java:63-70`; không có endpoint logout.
- **Evidence (PoC05 c):** token phát hành trước khi đổi email vẫn dùng được (200); claim `email` cũ được gateway chuyển thành
  `X-Account-Email` (hiện không service nào dùng). Đổi mật khẩu cũng không vô hiệu hoá token (tĩnh).
- **Fix:** `token_version` / `iat` tối thiểu lưu theo tài khoản, tăng khi đổi mật khẩu/email/logout; gateway hoặc service kiểm tra;
  TTL ngắn + refresh token.

## BH-12 — OTP email cũ bị tính là lần sai của challenge mới

- **Severity:** Low · **Status:** Confirmed · **File:** `OtpChallengeService.verify` (so mã với challenge mới nhất).
- **Evidence (PoC05 a):** sau đổi email, gửi mã của email cũ → `OTP_INVALID` (tính 1 lần sai vào challenge của email mới)
  thay vì `OTP_NOT_FOUND`. Hệ quả: người dùng nhập nhầm mã cũ 5 lần sẽ khoá OTP email mới 15 phút.
- **Fix:** chấp nhận; hoặc thông báo rõ "mã thuộc email cũ" mà không tính lần sai (cần lưu hash theo challenge cũ).

## BH-13 — PROCESSING lặp vô hạn, không cảnh báo (Potential)

- **File:** `TransactionExecutor.java:93-104`, `ReconciliationJob.java:43-47`.
- **Phân tích:** nếu Wallet từ chối ghi có và lệnh refund BPS lỗi, giao dịch giữ `PROCESSING`; reconciler chạy lại mỗi 15s:
  ghi có lại → bị từ chối → refund lại… không có số lần thử tối đa, trạng thái `NEEDS_ATTENTION` hay cảnh báo. Tương tự với
  Wallet trả 5xx kéo dài. Không tái hiện được vì cần làm ví bị khoá (sửa DB — ngoài phạm vi).
- **Fix:** đếm lần thử, backoff, chuyển trạng thái cần xử lý thủ công + cảnh báo; metric số giao dịch PROCESSING > N phút.

- **Khắc phục:** trạng thái `NEEDS_REVIEW` (migration payment V3), reconciler thử tối đa 10 lần với backoff 15s … 30',
  log ERROR khi hết lượt. Unit test `TransactionRetryTest`. Chưa tái hiện động (cần làm Wallet từ chối kéo dài).

## BH-14 — Nạp tiền trừ tài khoản ngân hàng đã huỷ liên kết (Potential)

- **File:** `TransactionExecutor.java:58-62` dùng `banks.findById` không kiểm tra `isActive()`.
- **Kịch bản:** tạo giao dịch nạp → huỷ liên kết tài khoản ngân hàng → xác nhận OTP → BPS vẫn bị trừ tiền.
- **Fix:** kiểm tra trạng thái liên kết khi thực thi; huỷ liên kết thì huỷ các giao dịch nạp đang chờ.

## BH-15 — Giá trị không giới hạn độ dài vào cột giới hạn (Potential)

- **File:** `PaymentController.StepUpRequest.method` (`@NotBlank`, không `@Size`) → `step_up_method VARCHAR(30)`;
  `risk_reasons VARCHAR(1000)` nhận danh sách lý do từ FDS.
- **Kịch bản:** `method` dài 31+ ký tự → lỗi DB → 500, giao dịch giữ `PENDING_STEP_UP` đến khi hết hạn; FDS trả nhiều lý do →
  lỗi DB trong `recordRisk` → kẹt `OTP_VERIFIED` (như BH-04).
- **Fix:** `@Size(max=30)` + whitelist; cắt / chuẩn hoá `reasons`.

- **Khắc phục:** `method` step-up chỉ nhận `SIMULATED_FACE` (400 nếu khác — E2E), cắt `risk_reasons`/`risk_model` theo độ dài cột.

## BH-16 — Reconciler không có khoá phân tán; thực thi chồng (Informational)

- **Quan sát (PoC09 b):** trong lúc Wallet bị pause, request gốc và reconciler cùng gửi lệnh chuyển; sau khi unpause Wallet
  nhận cả hai — kết quả đúng nhờ `ledger_postings` PK (`ALREADY_APPLIED`). Ngưỡng PROCESSING > 10s bằng đúng read-timeout
  của Wallet (10s). Khi chạy nhiều instance Payment, mọi instance cùng quét.
- **Khuyến nghị:** `SELECT … FOR UPDATE SKIP LOCKED` / ShedLock; ngưỡng > tổng timeout.

## BH-17 — FDS, BPS không xác thực (Informational)

FDS `/api/v1/evaluate` và BPS (kể cả `top-up` "development only") không có xác thực; chỉ dựa vào mạng Docker. Kết hợp BH-02,
một container bị chiếm có thể vừa tạo tiền trong ví vừa nạp tiền "ngân hàng". Khuyến nghị: token dịch vụ / mạng tách biệt,
tắt endpoint dev ngoài môi trường dev.

## BH-18 — Dò email; không rate-limit theo IP (Informational)

`POST /api/auth/register` trả `409 EMAIL_EXISTS` → xác định email đã có tài khoản. Không có giới hạn theo IP cho register / login.
Đăng nhập trả cùng thông báo cho email sai và mật khẩu sai (tốt).

## BH-19 — Khác biệt tài liệu ↔ code (Informational)

- Không có logout phía server (tài liệu: "Register, Login, Logout").
- FDS không có database (mô tả audit).
- OTP xác minh email chỉ gửi khi đăng ký / đổi email, không tự gửi khi đăng nhập lúc email chưa xác minh.
- Payment **không yêu cầu email đã xác minh** để chuyển / nạp tiền — tài liệu không nêu rõ; cần chốt business rule.
- Class diagram chưa có `INVALIDATED`, `email_version`, `IdempotencyRecord`, `Notification` (đã ghi ở `Update_10_Dec_26.md`).

---

## Kịch bản đã kiểm chứng và KHÔNG tái hiện được lỗi

| Kịch bản | PoC | Kết quả |
|---|---|---|
| Double spending (5 xác nhận đồng thời, tổng gấp đôi số dư) ×3 | poc01 | Đúng 2/5 COMPLETED mỗi vòng, không âm, ledger cân |
| Idempotency-Key trùng, 10 request đồng thời ×3 | poc03 | 1 giao dịch, 1 email; replay sau hoàn tất không trừ thêm; khác payload → 409; `2000`≡`2000.00` |
| Cùng OTP đúng, 10 request đồng thời ×3 | poc04 a | 1 thành công, 9 `OTP_ALREADY_USED`, 1 posting |
| Dùng lại OTP, OTP chéo giao dịch, OTP sau huỷ, OTP email cho giao dịch | poc04 b,c,e,f | Đều bị từ chối |
| 10 lần đoán sai đồng thời (giao dịch ×2, email ×1) | poc04 d,g | Đúng 5 lần được tính, sau đó khoá; mã đúng sau đó bị từ chối |
| Đổi email đồng thời với xác minh email ×6 | poc05 | Không vòng nào email mới được đánh dấu đã xác minh |
| verify ↔ cancel ×5; step-up ×2 + cancel ×2 | poc06 | Trạng thái cuối nhất quán với posting |
| IDOR giao dịch / tài khoản ngân hàng / thông báo; giả header | poc07 a,b | 404 / bị gateway ghi đè |
| JWT `alg=none`, sai secret, sai issuer, hết hạn; mass assignment | poc07 c,e | Bị từ chối / bị bỏ qua |
| FDS ngừng; BPS chậm khi nạp; Wallet chậm khi chuyển | poc09 | Fallback đúng; PROCESSING → reconciler → COMPLETED; BPS trừ đúng 1 lần; 1 posting |
| OTP hết hạn và gửi lại sau hết hạn | poc11 | Xem `03-dynamic-poc-results.md` |
