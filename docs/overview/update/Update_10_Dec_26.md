# Update_10_Dec_26

## 1. Tổng quan cập nhật

Tài liệu ghi lại các quyết định thiết kế được bổ sung sau `Update_9_Dec_26`, trong
quá trình hiện thực UC10 – UC13 và rà soát (review) mã nguồn của bản cập nhật đó.

Nội dung chính:

1.  Mở rộng `OTPChallenge`: thêm mục đích `EMAIL_VERIFICATION`, một challenge cho mỗi
    nghiệp vụ, gửi lại OTP không làm mới số lần thử.
2.  Bổ sung phiên bản email (`email_version`) cho `Account` và `OTPChallenge` để đổi email
    an toàn.
3.  Bổ sung thực thể `IdempotencyRecord` chống tạo trùng giao dịch và trùng OTP khi
    client hoặc service gọi lại (retry).
4.  Bổ sung thực thể `Notification` (trung tâm thông báo trong ứng dụng).
5.  Giới hạn ngày sinh từ năm 1930 đến hiện tại.

Các thực thể chính sau cập nhật: `Account`, `Wallet`, `LinkedBankAccount`, `Transaction`,
`LedgerAccount`, `LedgerEntry`, `OTPChallenge`, `Notification`, `IdempotencyRecord`.

## 2. Account

### 2.1. Thuộc tính bổ sung

| Thuộc tính      | Kiểu dữ liệu | Ý nghĩa                                                              |
| --------------- | ------------ | -------------------------------------------------------------------- |
| `email_version` | INTEGER      | Số phiên bản email, bắt đầu từ 0, tăng 1 mỗi lần đổi email thành công |

### 2.2. Ràng buộc ngày sinh (`dob`)

-   `dob` không bắt buộc. Nếu có, phải nằm trong khoảng **từ 01/01/1930 đến trước ngày hiện
    tại** (ngày sinh phải ở trong quá khứ).
-   Áp dụng cho cả đăng ký (UC Đăng ký) và chỉnh sửa thông tin (UC10).
-   Kiểm tra ở cả hai phía:
    -   Frontend: ô chọn ngày giới hạn `min = 1930-01-01`, `max = hôm qua`; báo lỗi ngay tại
        trường nhập.
    -   Backend (Auth Service): `@BirthYearAfter(minYear = 1930)` và `@Past`; vi phạm trả
        `400 VALIDATION_ERROR` với thông báo "Năm sinh không được trước 1930" hoặc
        "Ngày sinh phải ở trong quá khứ".

## 3. OTPChallenge

### 3.1. Purpose

Bổ sung giá trị `EMAIL_VERIFICATION` (đã được dự kiến ở mục 4 của `Update_9_Dec_26`):

| Giá trị                 | Reference type | Reference ID                 | Thời hạn OTP |
| ----------------------- | -------------- | ---------------------------- | ------------ |
| `TRANSFER_CONFIRMATION` | `TRANSACTION`  | `transaction_id`             | 5 phút       |
| `DEPOSIT_CONFIRMATION`  | `TRANSACTION`  | `transaction_id`             | 5 phút       |
| `EMAIL_VERIFICATION`    | `ACCOUNT`      | `account_id` của chính người dùng | 15 phút |

Auth Service kiểm tra cặp `purpose` – `reference_type` hợp lệ. `EMAIL_VERIFICATION` chỉ được
tạo qua API của chính người dùng (`/api/auth/verify-email/otp`), không qua API nội bộ.

### 3.2. Thuộc tính bổ sung

| Thuộc tính      | Kiểu dữ liệu        | Ý nghĩa                                                                 |
| --------------- | ------------------- | ----------------------------------------------------------------------- |
| `email_version` | INTEGER             | `Account.email_version` tại thời điểm tạo challenge                     |
| `resend_count`  | INTEGER             | Số lần đã gửi lại OTP cho challenge này                                 |
| `last_sent_at`  | TIMESTAMP           | Thời điểm gửi OTP gần nhất (dùng tính thời gian chờ gửi lại)            |
| `locked_until`  | TIMESTAMP, nullable | Chỉ dùng cho `EMAIL_VERIFICATION`: thời điểm hết khóa sau khi nhập sai quá số lần |

`recipient` (đã có) chính là email nhận OTP, nên không cần thêm thuộc tính `target_email`.

`locked_until` được đưa vào thực thể (thay vì để Redis quản lý như phương án tùy chọn ở
`Update_9_Dec_26`) vì trạng thái khóa cần nhất quán với `attempt_count` trong cùng giao dịch
cơ sở dữ liệu.

### 3.3. Một challenge cho mỗi nghiệp vụ – quy tắc gửi lại OTP

Mỗi đối tượng nghiệp vụ (`purpose` + `reference_type` + `reference_id`) ứng với **một**
challenge cho mỗi phiên bản email. Khi người dùng yêu cầu gửi lại:

1.  Giữ nguyên challenge, chỉ thay `code_hash`, cập nhật `expires_at`, `last_sent_at` và
    tăng `resend_count`.
2.  **Không** đặt lại `attempt_count`. Tối đa 5 lần nhập sai được tính cho cả giao dịch,
    không phải cho từng mã.
3.  Mã cũ mất hiệu lực ngay vì `code_hash` đã bị thay.
4.  Chỉ gửi lại được khi challenge ở trạng thái `AVAILABLE` hoặc `EXPIRED`. Challenge
    `EXPIRED` được gửi lại sẽ trở về `AVAILABLE`.
5.  Challenge `USED` hoặc `INVALIDATED` do nhập sai quá số lần **không** được gửi lại.
6.  Thời gian chờ giữa hai lần gửi: 60 giây (tính từ `last_sent_at`).
7.  Tối đa 3 lần gửi lại cho một challenge.
    -   Giao dịch: vượt giới hạn thì phải tạo giao dịch mới.
    -   Xác thực email: vượt giới hạn thì chờ 15 phút, sau đó được tạo challenge mới.
8.  Giới hạn chung: tối đa 20 OTP mỗi tài khoản mỗi giờ (lưu ở Redis).

Riêng `EMAIL_VERIFICATION`: nhập sai 5 lần thì challenge chuyển `INVALIDATED` và
`locked_until = now + 15 phút`. Hết thời gian khóa, người dùng được yêu cầu OTP mới.

### 3.4. Vòng đời trạng thái

```
                 gửi lại (≤ 3 lần)
              ┌─────────────────────┐
              ▼                     │
 (tạo) ──► AVAILABLE ──hết hạn──► EXPIRED
              │  │
   đúng mã ───┘  └── sai đủ 5 lần / đổi email / bị thay thế ──► INVALIDATED
      │
      ▼
    USED
```

-   `USED`, `INVALIDATED` là trạng thái kết thúc.
-   `INVALIDATED` được dùng khi: nhập sai quá số lần; người dùng đổi email (mục 4); challenge
    cũ bị thay bằng challenge mới.

### 3.5. Kiểm tra khi xác thực OTP (bổ sung cho UC13)

Ngoài các bước ở mục 7 của `Update_9_Dec_26`, Auth Service kiểm tra thêm
`OTPChallenge.email_version == Account.email_version`. Nếu khác, challenge bị
`INVALIDATED` và trả kết quả "chưa có mã OTP hợp lệ".

## 4. Đổi email (UC10) và xác thực email (UC11)

### 4.1. Quy tắc

Khi người dùng đổi sang email mới, trong **cùng một giao dịch cơ sở dữ liệu** có khóa dòng
`Account`:

1.  Cập nhật email ngay, đặt `email_verified = false`.
2.  Tăng `email_version` lên 1.
3.  Chuyển **mọi** OTPChallenge đang `AVAILABLE` / `EXPIRED` của tài khoản sang
    `INVALIDATED`, gồm cả OTP xác thực email và OTP giao dịch.
4.  Tạo thông báo "Thay đổi thông tin thành công" và thông báo nhắc xác thực email mới.

Sau đó Auth Service gửi OTP `EMAIL_VERIFICATION` tới email mới.

Hệ quả:

-   OTP đã gửi tới email cũ không còn dùng được, kể cả cho giao dịch đang chờ.
-   Giao dịch đang chờ OTP phải bấm "Gửi lại mã" để nhận OTP ở email mới. Challenge mới
    **mang theo `attempt_count`** của challenge cũ, để việc đổi email không trở thành cách
    lách giới hạn nhập sai. Thời gian chờ 60 giây không áp dụng cho lần gửi đầu tiên tới
    email mới.
-   OTP giao dịch tạo sau khi đổi email được gửi tới email mới.

### 4.2. Chống tranh chấp đồng thời

Đổi email, tạo OTP và xác thực OTP đều khóa dòng `Account` (`SELECT … FOR UPDATE`) nên luôn
được xử lý tuần tự cho cùng một tài khoản.

Xác thực email (UC11) được thực hiện trong **một** giao dịch cơ sở dữ liệu: kiểm tra mã →
kiểm tra `email_version` → đánh dấu challenge `USED` → đặt `email_verified = true`. Nhờ vậy
không thể xảy ra trường hợp email mới được đánh dấu "Đã xác thực" bằng mã của email cũ.

Không chặn thao tác ở giao diện người dùng: ràng buộc được bảo đảm ở server.

## 5. IdempotencyRecord

### 5.1. Nguyên tắc

1.  Client → Payment: `Idempotency-Key` chống tạo `Transaction` trùng.
2.  Payment → Auth: `Idempotency-Key` chống tạo / gửi `OTPChallenge` trùng.
3.  Retry phải sử dụng lại key của request ban đầu.
4.  Gửi lại OTP chủ động là một request mới, có key mới.
5.  Unique constraint và giao dịch cơ sở dữ liệu bảo đảm tính nguyên tử khi có request đồng
    thời.
6.  Timeout không đồng nghĩa với thất bại; cần retry hoặc truy vấn kết quả bằng key cũ.

Giá trị key là UUID v4 ngẫu nhiên.

### 5.2. Cấu trúc tại Payment Service (bảng `idempotency_records`, payment_db)

| Thuộc tính        | Kiểu dữ liệu | Ý nghĩa                                   |
| ----------------- | ------------ | ----------------------------------------- |
| `id`              | UUID (PK)    | Định danh bản ghi                         |
| `account_id`      | UUID         | Chủ sở hữu request                        |
| `idempotency_key` | VARCHAR      | Key do client cung cấp                    |
| `request_hash`    | VARCHAR      | Hash của nội dung request                 |
| `resource_id`     | UUID         | ID `Transaction` được tạo                 |
| `status`          | ENUM         | `IN_PROGRESS`, `COMPLETED`                |
| `created_at`      | TIMESTAMP    | Thời điểm tạo                             |
| `expires_at`      | TIMESTAMP    | Thời điểm hết hiệu lực lưu key (24 giờ)   |

Ràng buộc: `UNIQUE (account_id, idempotency_key)`.

`Transaction` bổ sung:

| Thuộc tính        | Kiểu dữ liệu        | Ý nghĩa                                                |
| ----------------- | ------------------- | ------------------------------------------------------ |
| `otp_request_key` | UUID                | Key Payment dùng khi yêu cầu Auth tạo OTP lần đầu      |
| `otp_sent_at`     | TIMESTAMP, nullable | Thời điểm OTP đầu tiên được gửi thành công             |

`transactions.idempotency_key` không còn unique toàn hệ thống (tính duy nhất chuyển sang
`idempotency_records`, theo từng tài khoản).

### 5.3. Cấu trúc tại Auth Service (bảng `idempotency_records`, auth_db)

Giống mục 5.2, bổ sung:

| Thuộc tính       | Kiểu dữ liệu | Ý nghĩa                                                       |
| ---------------- | ------------ | ------------------------------------------------------------- |
| `caller_service` | VARCHAR      | Service gọi (`payment-service`, `web-app`)                    |
| `response_body`  | TEXT         | Kết quả đã trả (otp_id, email đã che, thời hạn) để trả lại khi retry |

Ràng buộc: `UNIQUE (caller_service, idempotency_key)`. `resource_id` là `otp_id`.

Payment gửi `X-Caller-Service` cùng `Idempotency-Key`; header này đáng tin vì request đã qua
`X-Internal-Token`. Key gửi sang Auth:

-   Tạo OTP lần đầu: `create:{otp_request_key}`.
-   Gửi lại OTP: `resend:{transaction_id}:{key do client gửi}`.

### 5.4. Xử lý request tạo giao dịch

1.  Payment chèn bản ghi `IN_PROGRESS` trong một giao dịch ngắn.
2.  Nếu key đã tồn tại:
    -   `request_hash` khác → `409 IDEMPOTENCY_KEY_REUSED`.
    -   `COMPLETED` → trả lại đúng `Transaction` đã tạo; nếu giao dịch còn chờ OTP thì gọi lại
        Auth bằng **cùng** key, Auth trả lại kết quả cũ và không gửi email lần hai.
    -   `IN_PROGRESS` chưa quá 60 giây → `409 REQUEST_IN_PROGRESS`.
    -   `IN_PROGRESS` quá 60 giây (tiến trình trước bị dừng giữa chừng) → được tiếp quản.
3.  Lỗi kiểm tra nghiệp vụ (số dư, hạn mức…) → xóa bản ghi để client có thể thử lại bằng key
    cũ.
4.  Chèn `Transaction` và chuyển bản ghi sang `COMPLETED` trong cùng một giao dịch cơ sở dữ
    liệu.

`request_hash` là SHA-256 của nội dung đã chuẩn hóa: loại giao dịch, số tiền (so theo giá
trị: `2000000` và `2000000.00` là một), ví nhận hoặc tài khoản ngân hàng liên kết, nội dung
chuyển khoản đã chuẩn hóa khoảng trắng.

### 5.5. Khi không gửi được OTP lúc tạo giao dịch

| Tình huống                                                 | Xử lý                                                                                  |
| ---------------------------------------------------------- | -------------------------------------------------------------------------------------- |
| Auth không phản hồi / timeout / không gửi được email (5xx) | `Transaction` vẫn `PENDING_OTP`, chưa có OTP. Client retry bằng key cũ hoặc bấm "Gửi lại mã" |
| Auth từ chối hẳn (4xx, ví dụ vượt 20 OTP/giờ)              | `Transaction` chuyển `FAILED`, lý do `OTP_UNAVAILABLE`                                  |

Nếu Auth không gửi được email, toàn bộ thay đổi (challenge, bản ghi idempotency) bị hoàn tác
và trả `503 OTP_DELIVERY_FAILED`. Hệ thống không bao giờ báo "đã gửi" cho một mã chưa gửi.

### 5.6. Bảo vệ

-   Không xem `Idempotency-Key` là thông tin xác thực hay bằng chứng người dùng có quyền thực
    hiện giao dịch; mọi tra cứu đều giới hạn trong tài khoản đã đăng nhập.
-   Không tạo key mới khi retry do timeout hoặc lỗi mạng. Giao diện giữ nguyên key cho tới khi
    request thành công hoặc bị từ chối (4xx).
-   Bản ghi hết hạn sau 24 giờ và được dọn định kỳ mỗi giờ.

## 6. Notification

| Thuộc tính        | Kiểu dữ liệu        | Ý nghĩa                                                 |
| ----------------- | ------------------- | ------------------------------------------------------- |
| `notification_id` | UUID (PK)           | Định danh thông báo                                     |
| `account_id`      | UUID (FK)           | Tài khoản nhận thông báo                                |
| `type`            | VARCHAR             | Loại thông báo                                          |
| `title`           | VARCHAR             | Tiêu đề                                                 |
| `message`         | VARCHAR             | Nội dung                                                |
| `action`          | VARCHAR, nullable   | Hành động khi nhấn, ví dụ `VERIFY_EMAIL` mở form OTP    |
| `read_at`         | TIMESTAMP, nullable | Thời điểm đọc                                           |
| `created_at`      | TIMESTAMP           | Thời điểm tạo                                           |

**Cardinality:** `Account (1) — (0..N) Notification`. Thuộc quyền quản lý của Auth Service
(auth_db).

Các loại thông báo hiện có:

| `type`                        | Khi nào                                       | `action`       |
| ----------------------------- | --------------------------------------------- | -------------- |
| `EMAIL_VERIFICATION_REQUIRED` | Sau khi đăng ký hoặc đổi sang email mới       | `VERIFY_EMAIL` |
| `PROFILE_UPDATED`             | Sau khi chỉnh sửa thông tin thành công (UC10) | —              |
| `EMAIL_VERIFIED`              | Sau khi xác thực email thành công (UC11)      | —              |

Khi email được xác thực, các thông báo `VERIFY_EMAIL` chưa đọc được tự động đánh dấu đã đọc.

## 7. API bổ sung / thay đổi

| Method   | Đường dẫn                                       | Ghi chú                                                         |
| -------- | ----------------------------------------------- | --------------------------------------------------------------- |
| PUT      | `/api/auth/me`                                  | Cho phép đổi `email`; kiểm tra năm sinh 1930 – hiện tại         |
| GET      | `/api/auth/verify-email/otp`                    | Trạng thái OTP email: thời gian chờ còn lại, số lần thử, khóa  |
| POST     | `/api/auth/verify-email/otp`                    | Gửi OTP email; nhận `Idempotency-Key` (tùy chọn)                |
| POST     | `/api/auth/verify-email`                        | Xác thực email bằng OTP                                         |
| GET      | `/api/notifications`                            | Danh sách thông báo và số chưa đọc                              |
| POST     | `/api/notifications/{id}/read`, `/read-all`     | Đánh dấu đã đọc                                                 |
| POST     | `/api/transactions/{id}/otp/resend`             | Nhận `Idempotency-Key`, mỗi lần bấm một key                     |
| POST     | `/internal/otp-challenges`                      | Nội bộ: tạo / gửi lại OTP; header `X-Caller-Service`, `Idempotency-Key` |
| POST     | `/internal/otp-challenges/verify`               | Nội bộ: xác thực OTP giao dịch                                  |

Mã lỗi mới: `IDEMPOTENCY_KEY_REUSED` (409), `REQUEST_IN_PROGRESS` (409), `OTP_DELIVERY_FAILED`
(503), `OTP_LOCKED`, `OTP_UNAVAILABLE` (lý do thất bại của giao dịch).

## 8. Lưu trữ OTP và Redis (điều chỉnh mục 9 của Update_9_Dec_26)

-   `OTPChallenge` được lưu thành bảng `otp_challenges` trong PostgreSQL (auth_db): trạng thái,
    số lần thử, thời gian chờ gửi lại và khóa đều nằm trong bảng, cập nhật trong cùng giao
    dịch có khóa dòng.
-   Chỉ lưu `code_hash = SHA-256(pepper | otp_id | code)`, không lưu mã gốc.
-   Redis chỉ còn lưu giới hạn 20 OTP mỗi tài khoản mỗi giờ (và khóa đăng nhập sai mật khẩu
    như trước).

## 9. Các quyết định đã thống nhất

1.  `Purpose` gồm `TRANSFER_CONFIRMATION`, `DEPOSIT_CONFIRMATION`, `EMAIL_VERIFICATION`;
    `reference_type` gồm `TRANSACTION`, `ACCOUNT`.
2.  Một OTPChallenge cho mỗi nghiệp vụ và phiên bản email; gửi lại chỉ thay `code_hash`,
    `expires_at`, tăng `resend_count`, giữ `attempt_count`.
3.  `Account.email_version` và `OTPChallenge.email_version`; đổi email làm tăng version và vô
    hiệu hóa mọi OTP còn hiệu lực, kể cả OTP giao dịch.
4.  Đổi email, tạo OTP, xác thực OTP khóa dòng `Account`; xác thực email trong một giao dịch
    cơ sở dữ liệu.
5.  Bổ sung `IdempotencyRecord` tại Payment Service (unique theo tài khoản) và Auth Service
    (unique theo service gọi), có `request_hash`, hết hạn sau 24 giờ.
6.  `Transaction` bổ sung `otp_request_key`, `otp_sent_at`; tạo giao dịch có thể tiếp tục khi
    retry bằng key cũ.
7.  Không gửi được email thì hoàn tác và trả 503; Auth từ chối hẳn thì giao dịch `FAILED`.
8.  Bổ sung `Notification`, quan hệ `Account (1) — (0..N) Notification`.
9.  Ngày sinh nằm trong khoảng 01/01/1930 – trước ngày hiện tại, kiểm tra ở cả frontend và
    backend.

## 10. Cập nhật Class Diagram cần thực hiện

-   `Account`: thêm `email_version`; ghi chú ràng buộc `dob`.
-   `OTPChallenge`: thêm `email_version`, `resend_count`, `last_sent_at`, `locked_until`;
    bổ sung `INVALIDATED` vào enum `Status` (sơ đồ hiện chỉ có `AVAILABLE`, `USED`,
    `EXPIRED`); bổ sung `EMAIL_VERIFICATION` vào `Purpose`, `ACCOUNT` vào `ReferenceType`.
-   `Transaction`: thêm `otp_request_key`, `otp_sent_at`.
-   Thêm `Notification` và `IdempotencyRecord` cùng các quan hệ ở mục 5 và 6.
