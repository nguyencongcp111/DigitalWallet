# CLAUDE.md — Digital Wallet (mô phỏng)

File này được Claude Code đọc tự động khi mở session trong repo, ở **mọi máy** (Windows, Linux).
Lịch sử chat và thư mục memory của Claude **không** đồng bộ giữa các máy — ngữ cảnh dùng chung phải nằm
trong repo: file này, `README.md` và `docs/overview/update/Update_*.md`.

## Ngôn ngữ

- Trả lời người dùng bằng **tiếng Việt**.
- Thông báo lỗi / nội dung hiển thị cho người dùng cuối: tiếng Việt. Mã nguồn, tên biến, comment: tiếng Anh.

## Đọc trước khi làm

1. `README.md` — kiến trúc, cách chạy, bảng quyết định thiết kế, danh sách API.
2. `docs/overview/update/Update_*.md` — các quyết định đã chốt theo từng đợt (đọc bản mới nhất trước).
3. `docs/diagrams/` — use case và class diagram (file `.drawio.xml`).

## Kiến trúc (tóm tắt)

| Thành phần | Công nghệ | Sở hữu |
|---|---|---|
| `backend/api-gateway` | Spring Cloud Gateway | Xác thực JWT, gắn `X-Account-Id`, xoá header giả mạo |
| `backend/auth-service` | Spring Boot, auth_db, Redis | Account, OTPChallenge (tạo/xác thực OTP, gửi email), Notification, IdempotencyRecord (Auth) |
| `backend/wallet-ledger-service` | Spring Boot, wallet_db | Ví, sổ cái kép — **nơi duy nhất thay đổi số dư** |
| `backend/payment-service` | Spring Boot, payment_db | Transaction, tài khoản liên kết, rủi ro, IdempotencyRecord (Payment) |
| `fraud-detection-service` | FastAPI | Risk score: bộ luật quyết định, ML chấm kèm (`FDS_MODEL_MODE=shadow`) |
| `bank-payment-simulator` | FastAPI + SQLite | Ngân hàng giả lập |
| `frontend/web-app` | React 18 + TS + Vite | Giao diện |
| `frontend/admin-app` | React 18 + TS + Vite | Trang quản trị (cổng 3001): gán nhãn, giao dịch kẹt, so sánh, sổ cái |

Java 21, Spring Boot 3.4, Maven wrapper; Python 3.12; Node 22 (theo Dockerfile của web).

## Bất biến không được phá vỡ

- Số dư chỉ thay đổi qua Wallet & Ledger Service (bút toán kép). Payment không tự sửa số dư.
- OTP do **Auth Service** sở hữu. Payment chỉ gọi `/internal/otp-challenges` (tạo) và `/verify`.
- Một OTPChallenge cho mỗi nghiệp vụ + `email_version`; gửi lại **không** đặt lại `attempt_count`.
- Đổi email: tăng `email_version`, vô hiệu hoá mọi OTP còn hiệu lực. Đổi email / tạo OTP / xác thực OTP
  đều khoá dòng `Account`.
- Idempotency: Client → Payment theo `(account_id, idempotency_key)` + `request_hash`; Payment → Auth theo
  `(caller_service, idempotency_key)`. Retry dùng lại key cũ; gửi lại OTP là request mới với key mới.
- Không lưu mật khẩu / OTP dạng rõ (BCrypt; SHA-256 có pepper).
- Không có FK vật lý xuyên database; `reference_id` là tham chiếu logic.
- Endpoint `/internal/**` yêu cầu `X-Internal-Token`; `InternalTokenFilter` quyết định theo đường dẫn **đã chuẩn hoá**
  (không theo URI thô — audit BH-02). Không thêm giá trị mặc định cho secret (audit BH-03).
- Hạn mức chuyển tiền/ngày tính cả giao dịch đang chờ và được kiểm tra dưới advisory lock theo tài khoản trong cùng DB
  transaction với lệnh insert (audit BH-01).
- Kết quả FDS được đọc chặt (BH-04); thiếu số dư khi chấm điểm ⇒ step-up cho chuyển ≥ 1 triệu (BH-05).
- Đăng nhập: backoff theo (email, IP client do gateway gắn `X-Client-IP`), không khoá cứng theo email (BH-06).
- OTP verify / step-up trả về ngay, xử lý nền (BH-08) — test / client phải chờ trạng thái cuối bằng polling.
- `PROCESSING` được thử lại có giới hạn rồi chuyển `NEEDS_REVIEW` (BH-13).
- Step-up = nhập lại mật khẩu (BH-07); token thu hồi qua Redis `token-version` / `revoked-jti`, gateway kiểm tra (BH-11);
  phải xác minh email mới giao dịch (BH-19); FDS/BPS cần `X-Service-Token` (BH-17). Sau khi pull, chạy lại
  `python scripts/development/init_env.py` để thêm token còn thiếu vào `infrastructure/.env`. Chi tiết: `docs/overview/update/Update_21_Dec_26.md`.
- FDS có ba chế độ `rules | shadow | model`; không đổi mặc định sang `model` khi chưa hỏi người dùng. Feature của mô hình được
  định nghĩa ở **hai nơi phải khớp**: `RiskService.features` (Java) và `experiments/features/wallet.py`; sửa một bên phải sửa bên
  kia, `parity_cases.json` (hai bản giống nhau) và học lại mô hình.
- Không sửa bộ sinh dữ liệu đã đóng băng (`experiments/simulator/`, có `config.lock.json`). Chi tiết: `Update_25_Dec_26.md`.
- Quyền quản trị: gateway kiểm tra `/api/admin/**` theo đường dẫn đã giải mã, xoá `X-Account-Role` của client rồi gắn lại; Payment và
  Wallet kiểm tra lần nữa. Không thêm endpoint quản trị nằm ngoài `/api/admin/**`.
- Gán nhãn mù: trước khi hồ sơ có nhãn, API không được trả điểm, mức, lý do, nhóm, trạng thái hay danh tính. Nhãn đầu tiên không bao
  giờ bị ghi đè; phần so sánh chỉ dùng nhãn đầu tiên. Mẫu đối chứng chọn theo `evaluation_id`: không gửi id này ra API.
- Thử lại giao dịch kẹt: chỉ từ `NEEDS_REVIEW`, dùng lại đúng các khoá idempotency cũ, mỗi lần bấm là một lần chạy, ghi `admin_actions`.
  Quản trị viên không sửa được số dư. `transactions.review_since` giữ thời điểm kẹt đầu tiên, thử lại không đặt lại.
- Tuổi tài khoản không lấy được từ Auth: vẫn gửi FDS giá trị 0 như cũ (không đổi quyết định, không đổi feature), nhưng
  `risk_evaluations.features` ghi thêm `accountAgeKnown: false`; trang quản trị hiện "Không rõ", CSV để trống.
- `/api/transactions/**` không trả điểm, mức hay lý do rủi ro cho người dùng ví; test và trang quản trị đọc `risk_evaluations`.
- Tổng tháng (`/api/transactions/summary`) và ngày tháng trên ví tính theo giờ Việt Nam, chỉ cộng giao dịch `COMPLETED`; ô lỗi phải báo lỗi,
  không hiện `0 ₫`.
- Trang ví: quy tắc hiển thị nằm ở `src/utils/tx.ts` (có test). Chuyển động dưới 300 ms và phải có bản `prefers-reduced-motion`.
- Nạp tiền thiếu `bank_reference` nghĩa là **chưa rõ** đã trừ tiền chưa. Tài khoản đã huỷ liên kết thì hỏi BPS (`GET /payments/{id}`),
  không đánh `FAILED` khi chưa có câu trả lời.
- So sánh / băm số tiền theo **giá trị**, không theo scale (`2000000` == `2000000.00`) — đã từng có lỗi OTP
  luôn sai vì chuyện này.
- Ngày sinh: 01/01/1930 ≤ dob < hôm nay (frontend `utils/format.ts` + backend `@BirthYearAfter`, `@Past`).
- Không ghi đè thay đổi của người dùng trong working tree; file "changed on disk" là chủ ý của họ.

## Flyway migration (quan trọng khi làm song song nhiều máy)

- Không bao giờ sửa migration đã được áp dụng; luôn tạo file mới `V<n>__mo_ta.sql`.
- Mỗi service đánh số riêng (`backend/<service>/src/main/resources/db/migration`). Trước khi tạo migration:
  `git pull` nhánh `main`, dùng số kế tiếp.
- Nếu hai nhánh cùng tạo một số phiên bản: đổi số ở nhánh **chưa merge** trước khi merge. Không đổi số của
  migration đã chạy trên database dùng chung.
- Stack dev tự xoá được: `docker compose -f infrastructure/compose.yaml down -v` để chạy lại từ đầu.

## Chạy và kiểm thử

Chạy toàn bộ stack (Windows cần Docker Desktop đang chạy; Linux dùng Docker Engine + compose plugin):

```bash
python scripts/development/init_env.py      # lần đầu trên mỗi máy: tạo infrastructure/.env (secret ngẫu nhiên, không commit)
docker compose -f infrastructure/compose.yaml up -d --build
```

Web http://localhost:3000 · Quản trị http://localhost:3001 · Gateway http://localhost:8080 · Mailpit http://localhost:8025 · Postgres
`localhost:15432`. Sau khi Docker khởi động lại, một số container (Mailpit, FDS) có thể dừng — chạy lại
`up -d` cho cả stack rồi kiểm tra `docker compose ps -a`.

Sau mỗi thay đổi, chạy các bước liên quan và báo kết quả thật:

| Phần | Lệnh |
|---|---|
| Unit test Java (không cần JDK cài sẵn) | `docker run --rm -v "<repo>/backend:/w" -v dw-m2:/root/.m2 -w /w/<service> maven:3.9-eclipse-temurin-21 mvn -B -q test` |
| Unit test Java (có JDK 21) | `cd backend/<service> && ./mvnw -B test` |
| Python | `cd fraud-detection-service && python -m pytest -q` (tương tự `bank-payment-simulator`) |
| Thực nghiệm FDS (Docker) | `cd fraud-detection-service && docker compose -f experiments/compose.yaml run --rm ml python -m pytest tests experiments/tests -q` |
| Frontend | `cd frontend/web-app && npm test && npx tsc -b` (`frontend/admin-app`: chỉ `npx tsc -b`) |
| E2E (stack phải đang chạy) | `python3 scripts/development/e2e_test.py --fds-outage`; chỉ phần quản trị: `--admin-only` (vài giây) |

- E2E mất ~100 giây (có một lần chờ 61 giây cooldown gửi lại OTP). Mọi check phải `PASSED`.
- Windows: đặt `PYTHONIOENCODING=utf-8` khi chạy E2E (console cp1252 không in được tiếng Việt).
  Trong Git Bash, `docker run -v` cần `MSYS_NO_PATHCONV=1` và đường dẫn dạng `C:/...`.
- Sau khi sửa service nào thì build lại service đó: `docker compose -f infrastructure/compose.yaml up -d --build <service>`.

## Quy ước Git (làm việc trên nhiều máy)

- Mỗi máy làm trên **nhánh riêng** (`feature/...`); merge vào `main` qua PR; máy kia `git pull` sau khi merge.
- Tránh hai máy cùng sửa một file lớn cùng lúc (`PaymentFlowService`, `AuthService`, `OtpChallengeService`,
  `e2e_test.py`).
- Chỉ commit / push khi người dùng yêu cầu. Không commit `.env`, secret, `node_modules`, `dist`, `target`.
- `.gitattributes` đã chuẩn hoá xuống dòng (`*.sh`, `mvnw` dùng LF).

## Tài liệu

- Quyết định thiết kế mới → thêm vào `docs/overview/update/Update_<ngày>_<Tháng>_<yy>.md` (ví dụ
  `Update_10_Dec_26.md`) và cập nhật bảng quyết định trong `README.md`.
- Khi thay đổi lệch so với class diagram / use case, ghi rõ ở mục "Cập nhật Class Diagram cần thực hiện".
- Khi thêm luồng mới, bổ sung kịch bản vào `scripts/development/e2e_test.py`.
