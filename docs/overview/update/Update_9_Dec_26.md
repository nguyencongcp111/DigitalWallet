# Update_9_Dec_26

## 1. Tổng quan cập nhật

Tài liệu ghi lại các quyết định thiết kế liên quan đến thực thể
`OTPChallenge` trong Class Diagram của hệ thống mô phỏng ví điện tử
phiên bản v0.1.

Các thực thể chính hiện tại gồm: `Account`, `Wallet`,
`LinkedBankAccount`, `Transaction`, `LedgerAccount`, `LedgerEntry` và
`OTPChallenge`.

`OTPChallenge` được bổ sung để quản lý các yêu cầu xác thực OTP và có
thể tái sử dụng trong nhiều nghiệp vụ.

## 2. Vị trí và quan hệ của OTPChallenge

`OTPChallenge` được đặt gần `Account` trong Class Diagram và có quan hệ
trực tiếp với `Account`.

-   Một `Account` có thể có từ 0 đến nhiều `OTPChallenge`.
-   Mỗi `OTPChallenge` thuộc về đúng một `Account`.

**Cardinality:** `Account (1) — (0..N) OTPChallenge`

Không tạo quan hệ trực tiếp bắt buộc giữa `OTPChallenge` với `Wallet`,
`LedgerAccount` hoặc `Transaction`.

## 3. Cấu trúc OTPChallenge

  -----------------------------------------------------------------------
  Thuộc tính              Kiểu dữ liệu            Ý nghĩa
  ----------------------- ----------------------- -----------------------
  `otp_id`                UUID (PK)               Định danh yêu cầu OTP

  `account_id`            UUID (FK)               Tài khoản yêu cầu xác
                                                  thực

  `purpose`               ENUM                    Mục đích xác thực OTP

  `recipient`             VARCHAR                 Email nhận OTP tại thời
                                                  điểm gửi

  `code_hash`             VARCHAR                 Mã OTP đã được băm

  `reference_type`        ENUM / VARCHAR          Loại đối tượng được yêu
                                                  cầu xác thực

  `reference_id`          UUID / VARCHAR          Định danh đối tượng
                                                  được yêu cầu xác thực

  `status`                ENUM                    Trạng thái OTP

  `attempt_count`         INTEGER                 Số lần nhập OTP sai

  `max_attempts`          INTEGER                 Số lần nhập sai tối đa

  `expires_at`            TIMESTAMP               Thời điểm OTP hết hạn

  `created_at`            TIMESTAMP               Thời điểm tạo
                                                  OTPChallenge

  `used_at`               TIMESTAMP, nullable     Thời điểm OTP được sử
                                                  dụng thành công
  -----------------------------------------------------------------------

`locked_until` là thuộc tính tùy chọn. Nếu Redis đảm nhiệm việc quản lý
thời gian khóa, không bắt buộc phải thêm thuộc tính này vào
`OTPChallenge`.

## 4. Purpose

Trong phạm vi v0.1, `Purpose` có hai giá trị:

  Giá trị                   Ý nghĩa
  ------------------------- --------------------------------
  `TRANSFER_CONFIRMATION`   Xác thực giao dịch chuyển tiền
  `DEPOSIT_CONFIRMATION`    Xác thực giao dịch nạp tiền

Có thể mở rộng thêm các mục đích xác thực khác ở phiên bản sau, chẳng
hạn xác thực email, thay đổi thông tin cá nhân hoặc đổi mật khẩu.

## 5. Status

Các trạng thái được thống nhất:

  -----------------------------------------------------------------------
  Giá trị                             Ý nghĩa
  ----------------------------------- -----------------------------------
  `AVAILABLE`                         OTP đã được tạo, còn hiệu lực và
                                      chưa được sử dụng

  `USED`                              OTP đã được xác thực thành công và
                                      không được phép sử dụng lại

  `EXPIRED`                           OTP đã hết thời hạn sử dụng

  `INVALIDATED`                       OTP bị vô hiệu hóa, ví dụ khi người
                                      dùng yêu cầu gửi lại OTP
  -----------------------------------------------------------------------

`USED` giúp phân biệt OTP đã xác thực thành công với OTP vẫn còn khả
dụng.

`INVALIDATED` dùng khi challenge cũ cần bị vô hiệu hóa, chẳng hạn khi
phát hành OTP mới thay thế OTP trước đó.

## 6. Tham chiếu đến nghiệp vụ cần xác thực

Sử dụng hai thuộc tính:

-   `reference_type`
-   `reference_id`

Ví dụ:

  -------------------------------------------------------------------------
  Purpose                   Reference type          Reference ID
  ------------------------- ----------------------- -----------------------
  `TRANSFER_CONFIRMATION`   `TRANSACTION`           `transaction_id` của
                                                    giao dịch chuyển tiền

  `DEPOSIT_CONFIRMATION`    `TRANSACTION`           `transaction_id` của
                                                    giao dịch nạp tiền
  -------------------------------------------------------------------------

Đây là tham chiếu logic. `reference_id` không nhất thiết là Foreign Key
vật lý đến bảng `Transaction`, đặc biệt khi dữ liệu thuộc quyền sở hữu
của các service khác nhau. Backend cần kiểm tra tính hợp lệ của đối
tượng được tham chiếu.

## 7. Luồng xử lý OTP ở mức tổng quan

1.  Payment Service tạo yêu cầu giao dịch ở trạng thái chờ xác thực.
2.  Payment Service yêu cầu Auth Service tạo OTPChallenge với mục đích
    tương ứng.
3.  Auth Service tạo OTP, lưu thông tin xác thực và gửi OTP qua Email
    Provider.
4.  Người dùng nhập OTP.
5.  Auth Service kiểm tra challenge, thời hạn, trạng thái, mục đích và
    mã OTP.
6.  Nếu hợp lệ, challenge được đánh dấu `USED`; Auth Service trả kết quả
    xác thực cho Payment Service.
7.  Payment Service tiếp tục luồng xử lý giao dịch.

OTP phải gắn với đúng giao dịch cần xác thực. Không được dùng một OTP đã
xác thực cho giao dịch khác.

## 8. Phân chia trách nhiệm Service

-   **Auth Service:** quản lý Account, OTPChallenge và xử lý việc
    tạo/xác thực OTP.
-   **Payment Service:** quản lý Transaction, khởi tạo yêu cầu xác thực
    OTP và tiếp tục xử lý giao dịch sau khi nhận kết quả xác thực.
-   **Email Provider:** thành phần bên ngoài dùng để gửi OTP đến địa chỉ
    email của người dùng.

`reference_id` là tham chiếu giữa các service, không phải quan hệ
Foreign Key vật lý xuyên database.

## 9. Lưu trữ OTP và Redis

`OTPChallenge` là thực thể nghiệp vụ trong Class Diagram. Điều đó không
đồng nghĩa bắt buộc phải có một bảng SQL tương ứng.

Định hướng lưu trữ:

-   Redis có thể lưu dữ liệu OTP tạm thời, thời hạn sống (TTL), số lần
    nhập sai và thông tin khóa.
-   Không lưu OTP nguyên bản; chỉ lưu giá trị đã băm hoặc cơ chế xác
    minh an toàn tương đương.
-   Nếu cần lịch sử phục vụ kiểm toán, có thể lưu metadata của challenge
    trong PostgreSQL; không lưu mã OTP gốc.
-   Nếu Redis quản lý thời gian khóa, `locked_until` không bắt buộc phải
    nằm trong thực thể nghiệp vụ.

## 10. Các quyết định đã thống nhất

1.  Bổ sung `OTPChallenge` vào Class Diagram.
2.  Quan hệ `Account (1) — (0..N) OTPChallenge`.
3.  `Purpose` của v0.1 gồm `TRANSFER_CONFIRMATION` và
    `DEPOSIT_CONFIRMATION`.
4.  `Status` gồm `AVAILABLE`, `USED`, `EXPIRED` và `INVALIDATED`.
5.  OTP được gắn với nghiệp vụ cụ thể thông qua `reference_type` và
    `reference_id`.
6.  Auth Service chịu trách nhiệm tạo và xác thực OTP; Payment Service
    khởi tạo yêu cầu và tiếp tục giao dịch sau khi xác thực thành công.
7.  Redis có thể được sử dụng để quản lý OTP tạm thời, TTL và giới hạn
    thử; không bắt buộc phải ánh xạ toàn bộ `OTPChallenge` thành một
    bảng PostgreSQL.
