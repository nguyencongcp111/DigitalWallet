# Tổng quan hệ thống Ví điện tử mô phỏng -- Phiên bản 1

> \\\*\\\*Tên đề tài:\\\*\\\* Xây dựng hệ thống mô phỏng ví điện tử theo kiến trúc
> vi dịch vụ, tích hợp phát hiện giao dịch bất thường\\\\
> \\\*\\\*Phiên bản tài liệu:\\\*\\\* 1.0 -- Tổng quan định hướng ban đầu\\\\
> \\\*\\\*Phạm vi:\\\*\\\* Phiên bản 1 (V1), phục vụ xây dựng, kiểm thử và trình
> diễn đồ án.

\---

## 1\. Tổng quan dự án

Dự án xây dựng một hệ thống mô phỏng ví điện tử theo kiến trúc
Microservices. Người dùng có thể đăng ký/đăng nhập, quản lý ví, liên kết
tài khoản ngân hàng mô phỏng, chuyển tiền giữa các ví, nạp tiền từ tài
khoản ngân hàng mô phỏng và tra cứu lịch sử giao dịch.

Hệ thống tích hợp **Fraud Detection Service (FDS)** để phân tích giao
dịch và đưa ra đánh giá rủi ro. FDS đóng vai trò hỗ trợ phân tích; các
quyết định nghiệp vụ và việc thực thi giao dịch vẫn do các service
nghiệp vụ đảm nhiệm.

Đây là hệ thống mô phỏng: không xử lý tiền thật, không kết nối trực tiếp
đến hệ thống ngân hàng thực tế. Việc nạp tiền được thực hiện thông qua
**Bank Payment Simulator (BPS)**.

### 1.1. Mục tiêu V1

* Xây dựng các luồng nghiệp vụ cốt lõi của ví điện tử.
* Áp dụng kiến trúc Microservices với các service có trách nhiệm rõ
ràng.
* Đảm bảo tính nhất quán số dư và ghi nhận sổ cái (Ledger).
* Hỗ trợ xác thực giao dịch bằng OTP gửi qua email.
* Tích hợp FDS để đánh giá rủi ro giao dịch.
* Đóng gói và triển khai hệ thống bằng Docker trên môi trường máy chủ.

### 1.2. Phạm vi chức năng V1

Các chức năng đã được đưa vào phạm vi thiết kế ban đầu:

1. Đăng nhập và quản lý thông tin tài khoản.
2. Xem số dư và thông tin ví.
3. Chuyển tiền giữa các ví trong hệ thống.
4. Xác thực giao dịch bằng OTP.
5. Xem danh sách lịch sử giao dịch.
6. Xem chi tiết một giao dịch.
7. Nạp tiền từ tài khoản ngân hàng đã liên kết thông qua BPS.
8. Xem danh sách tài khoản ngân hàng liên kết.
9. Thêm tài khoản ngân hàng liên kết và xác nhận thông qua BPS.
10. Đánh giá rủi ro giao dịch thông qua FDS.

Các tính năng quản lý ngân sách cá nhân, thống kê chi tiêu nâng cao và
ứng dụng di động độc lập chưa được xem là chức năng bắt buộc của V1. Có
thể xem xét ở giai đoạn mở rộng sau khi các nghiệp vụ tài chính cốt lõi
đã ổn định.

\---

## 2\. Kiến trúc tổng thể

V1 gồm **01 API Gateway và 04 service**:

\---

Thành phần                          Trách nhiệm chính

\---

API Gateway                         Điểm tiếp nhận request từ client,
định tuyến đến service phù hợp và
áp dụng các xử lý ở tầng gateway

Auth Service                        Đăng ký, đăng nhập, xác thực danh
tính ứng dụng, quản lý thông tin
tài khoản và trạng thái xác minh
email

Payment Service                     Điều phối các nghiệp vụ chuyển
tiền/nạp tiền, xác thực OTP, quản
lý tài khoản ngân hàng liên kết và
trạng thái giao dịch

Wallet \& Ledger Service             Quản lý ví, số dư, LedgerAccount,
LedgerEntry và thực thi các thay
đổi số dư có tính nguyên tử

Fraud Detection Service (FDS)       Phân tích đặc trưng giao dịch, tính
Risk Score và phân loại
LOW/MEDIUM/HIGH
---

### 2.1. Luồng trách nhiệm chính

* Client gửi request đến API Gateway.
* API Gateway định tuyến request đến service tương ứng.
* Auth Service chịu trách nhiệm xác thực người dùng và cung cấp thông
tin xác thực cần thiết cho các service.
* Payment Service điều phối quy trình giao dịch.
* Payment Service gọi FDS để đánh giá rủi ro theo chính sách đã cấu
hình.
* Khi giao dịch đủ điều kiện, Payment Service yêu cầu Wallet \& Ledger
Service thực thi nghiệp vụ tài chính.
* Wallet \& Ledger Service cập nhật số dư và ghi các bút toán Ledger
trong phạm vi giao dịch database của chính service này.
* Kết quả được trả về qua Payment Service và API Gateway đến client.

### 2.2. Nguyên tắc phân chia service

* Không tách Wallet và Ledger thành hai service riêng trong V1. Hai
phần này nằm chung trong Wallet \& Ledger Service để hỗ trợ cập nhật
số dư và ghi sổ cái nhất quán.
* Payment Service điều phối giao dịch nhưng không trực tiếp sửa số dư
hoặc ghi LedgerEntry.
* FDS chỉ đánh giá rủi ro, không trực tiếp cập nhật số dư, Ledger hoặc
tự quyết định trạng thái tài chính.
* Không tạo foreign key vật lý xuyên database giữa các service. Các ID
tham chiếu giữa service được quản lý ở tầng ứng dụng/API.
* Mỗi service sở hữu dữ liệu và schema/database thuộc phạm vi trách
nhiệm của mình.

\---

## 3\. Công nghệ dự kiến sử dụng

Các công nghệ dưới đây là stack định hướng cho V1. Những thành phần chưa
được chốt ở mức triển khai được ghi chú rõ.

\---

Hạng mục                Công nghệ               Vai trò

\---

Backend nghiệp vụ       Java 21, Spring Boot    Xây dựng các service
nghiệp vụ

API Gateway             Spring Cloud Gateway    Định tuyến và xử lý
request ở gateway

Bảo mật                 Spring Security, JWT    Xác thực và phân quyền

Cơ sở dữ liệu nghiệp vụ PostgreSQL              Lưu dữ liệu có cấu trúc
và giao dịch

Cache / dữ liệu tạm     Redis                   OTP, TTL, giới hạn số
thời                                            lần nhập sai và dữ liệu
tạm phù hợp

Giao tiếp bất đồng bộ   RabbitMQ                Hỗ trợ xử lý sự
kiện/thông báo khi cần

FDS                     Python, FastAPI         Cung cấp API đánh giá
rủi ro

Machine Learning        Scikit-learn, Pandas,   Tiền xử lý dữ liệu,
NumPy                   huấn luyện và suy luận
mô hình

Lưu mô hình             Joblib                  Đóng gói/lưu artifact
mô hình ML

Email OTP               Spring Boot Mail / SMTP Gửi OTP qua email

Email testing           Mailpit hoặc MailHog    Thu nhận email trong
môi trường phát triển

Frontend Web            React, TypeScript (định Giao diện người dùng;
hướng)                  cần chốt phiên bản và
thư viện UI khi triển
khai

Container               Docker, Docker Compose  Đóng gói và chạy các
thành phần

Reverse proxy           Nginx                   Tiếp nhận và chuyển
tiếp lưu lượng đến hệ
thống

CI/CD                   GitHub Actions          Tự động hóa build, test
và triển khai

Kiểm thử API            Postman                 Kiểm thử các endpoint
và luồng nghiệp vụ

Kiểm thử Backend        JUnit, Mockito          Unit test và kiểm thử
thành phần

Monitoring              Prometheus, Grafana     Theo dõi metrics và
(định hướng)            tình trạng hệ thống
---

### 3.1. Định hướng FDS

FDS trả về tối thiểu các thông tin:

* `transactionId`
* `evaluationStatus`
* `riskScore`
* `riskLevel`: `LOW`, `MEDIUM`, `HIGH`
* Thông tin model/version và các chỉ báo rủi ro phù hợp.

Chiến lược mô hình:

1. Xây dựng rule-based baseline.
2. Thực nghiệm Isolation Forest.
3. Thực nghiệm mô hình supervised như Random Forest và/hoặc XGBoost nếu
dữ liệu và kết quả thực nghiệm phù hợp.
4. So sánh kết quả và chọn mô hình cuối cùng dựa trên thực nghiệm;
không mặc định đưa tất cả mô hình vào sản phẩm.

Dữ liệu PaySim được định hướng sử dụng cho huấn luyện/đánh giá ban đầu.
Dữ liệu giao dịch mô phỏng của ứng dụng được sử dụng cho kiểm thử tích
hợp và kiểm tra pipeline. Cần xây dựng bước ánh xạ đặc trưng giữa
dataset và dữ liệu nội bộ, không giả định các trường dữ liệu tương đương
hoàn toàn.

Các chỉ số đánh giá dự kiến gồm Precision, Recall, F1-score, PR-AUC,
False Positive Rate và thời gian suy luận. Không dùng Accuracy làm chỉ
số duy nhất.

### 3.2. Chính sách xử lý khi FDS không khả dụng

Chính sách đã thống nhất là **Conditional Fail-open**:

* Không để giao dịch chờ vô thời hạn khi FDS gặp sự cố.
* Ghi nhận trạng thái đánh giá là chưa thực hiện được
(`NOT\\\_EVALUATED`) khi phù hợp.
* Áp dụng các quy tắc dự phòng và bước xác thực bổ sung cho những
trường hợp có dấu hiệu rủi ro.
* Không coi việc FDS không phản hồi là bằng chứng giao dịch an toàn.

### 3.3. Xác thực tăng cường khi rủi ro cao

Chính sách nghiệp vụ định hướng: giao dịch có mức `HIGH` cần một bước
xác thực bổ sung.

Các phương án đã được thảo luận:

* A. Mô phỏng xác thực: người dùng thực hiện bước xác nhận khuôn mặt
giả lập trên giao diện.
* B. Nhận diện khuôn mặt thực tế bằng camera và thuật toán so khớp:
**không lựa chọn**.
* C. Xác thực sinh trắc học qua thiết bị bằng cơ chế như
WebAuthn/Passkeys.

Phương án kỹ thuật giữa A và C chưa được chốt trong tài liệu này. Không
triển khai nhận diện khuôn mặt thực tế theo phương án B.

\---

## 4\. Các thực thể dữ liệu V1

Mô hình dữ liệu nghiệp vụ ban đầu gồm 06 thực thể chính.

### 4.1. Account

Đại diện tài khoản người dùng trong hệ thống.

Thuộc tính         Kiểu dữ liệu dự kiến   Ghi chú

\---

`account\\\_id`       UUID                   PK
`full\\\_name`        VARCHAR                Họ và tên
`dob`              DATE                   Ngày sinh
`email`            VARCHAR                Email, cần unique
`phone\\\_number`     VARCHAR                Số điện thoại
`password\\\_hash`    VARCHAR                Chỉ lưu password hash
`account\\\_status`   ENUM                   Trạng thái tài khoản
`email\\\_verified`   BOOLEAN                Trạng thái xác minh email
`created\\\_at`       TIMESTAMP              Thời điểm tạo
`updated\\\_at`       TIMESTAMP              Thời điểm cập nhật

### 4.2. Wallet

Đại diện ví điện tử của người dùng.

\---

Thuộc tính              Kiểu dữ liệu dự kiến    Ghi chú

\---

`wallet\\\_id`             UUID                    PK

`account\\\_id`            UUID                    Tham chiếu Account;
UNIQUE, NOT NULL theo
quan hệ 1-1

`ledger\\\_account\\\_id`     UUID                    Tham chiếu
LedgerAccount đại diện;
UNIQUE, NOT NULL theo
thiết kế

`wallet\\\_number`         VARCHAR                 Số ví, cần unique

`balance`               NUMERIC(19,2)           Số dư được lưu tại
Wallet

`wallet\\\_status`         ENUM                    Trạng thái ví

`created\\\_at`            TIMESTAMP               Thời điểm tạo

## `updated\\\_at`            TIMESTAMP               Thời điểm cập nhật

### 4.3. LinkedBankAccount

Đại diện tài khoản ngân hàng được người dùng liên kết trong môi trường
mô phỏng.

Thuộc tính                 Kiểu dữ liệu dự kiến   Ghi chú

\---

`linked\\\_bank\\\_account\\\_id`   UUID                   PK
`account\\\_id`               UUID                   Chủ sở hữu tài khoản liên kết
`bank\\\_code`                VARCHAR                Mã ngân hàng
`bank\\\_name`                VARCHAR                Tên ngân hàng
`account\\\_number`           VARCHAR                Số tài khoản ngân hàng
`account\\\_holder\\\_name`      VARCHAR                Tên chủ tài khoản
`status`                   ENUM                   Trạng thái liên kết
`is\\\_default`               BOOLEAN                Tài khoản mặc định
`linked\\\_at`                TIMESTAMP              Thời điểm liên kết

`provider\\\_reference` chưa được đưa vào mô hình chính thức vì giao thức
và dữ liệu phản hồi của Bank Payment Simulator chưa được đặc tả. Có thể
bổ sung sau khi thiết kế API của BPS.

### 4.4. Transaction

Một bảng giao dịch chung cho chuyển tiền và nạp tiền.

\---

Thuộc tính                 Kiểu dữ liệu dự kiến    Ghi chú

\---

`transaction\\\_id`           UUID                    PK

`transaction\\\_type`         ENUM                    `TRANSFER` hoặc
`DEPOSIT` trong V1

`sender\\\_wallet\\\_id`         UUID                    Ví gửi; NULL với
DEPOSIT

`receiver\\\_wallet\\\_id`       UUID                    Ví nhận; bắt buộc

`linked\\\_bank\\\_account\\\_id`   UUID                    Tài khoản ngân hàng
nguồn; NULL với
TRANSFER

`amount`                   NUMERIC(19,2)           Số tiền giao dịch

`fee`                      NUMERIC(19,2)           Phí giao dịch

`description`              VARCHAR                 Nội dung giao dịch

`status`                   ENUM                    Trạng thái giao dịch

`idempotency\\\_key`          UUID/VARCHAR            Khóa chống xử lý trùng

`created\\\_at`               TIMESTAMP               Thời điểm tạo

## `completed\\\_at`             TIMESTAMP               Thời điểm hoàn tất

Quy tắc dữ liệu:

\---

Loại giao dịch    `sender\\\_wallet\\\_id`   `receiver\\\_wallet\\\_id`   `linked\\\_bank\\\_account\\\_id`

\---

`TRANSFER`        NOT NULL             NOT NULL               NULL

## `DEPOSIT`         NULL                 NOT NULL               NOT NULL

Các quy tắc này cần được bảo vệ ở backend và bằng constraint phù hợp
trong database của Payment Service.

### 4.5. LedgerAccount

Đại diện tài khoản kế toán trong hệ thống sổ cái.

Thuộc tính            Kiểu dữ liệu dự kiến   Ghi chú

\---

`ledger\\\_account\\\_id`   UUID                   PK
`account\\\_code`        VARCHAR                Mã tài khoản, unique
`account\\\_name`        VARCHAR                Tên tài khoản
`account\\\_type`        ENUM                   Nhóm tài khoản kế toán
`status`              ENUM                   Trạng thái
`created\\\_at`          TIMESTAMP              Thời điểm tạo

LedgerAccount có thể đại diện cho ví người dùng hoặc các tài khoản kế
toán hệ thống như tài khoản đối ứng nguồn tiền ngân hàng mô phỏng. Do
đó, không phải mọi LedgerAccount đều phải có Wallet.

### 4.6. LedgerEntry

Đại diện từng bút toán phát sinh từ một giao dịch.

Thuộc tính            Kiểu dữ liệu dự kiến   Ghi chú

\---

`entry\\\_id`            UUID                   PK
`transaction\\\_id`      UUID                   Tham chiếu Transaction
`ledger\\\_account\\\_id`   UUID                   Tham chiếu LedgerAccount
`entry\\\_type`          ENUM                   `DEBIT` hoặc `CREDIT`
`amount`              NUMERIC(19,2)          Số tiền bút toán
`created\\\_at`          TIMESTAMP              Thời điểm ghi nhận

Một Transaction có thể tạo nhiều LedgerEntry. Tổng Debit và Credit của
mỗi giao dịch phải cân bằng theo quy tắc Double-entry Ledger. Với giao
dịch có phí hoặc nhiều tài khoản đối ứng, số lượng bút toán có thể lớn
hơn hai.

### 4.7. Quy tắc dữ liệu và quan hệ quan trọng

* Một Account sở hữu đúng một Wallet.
* Một Account có thể liên kết nhiều LinkedBankAccount.
* Một LinkedBankAccount có thể được sử dụng trong nhiều giao dịch nạp
tiền; một Transaction tham chiếu tối đa một LinkedBankAccount.
* Một Wallet có thể tham gia nhiều Transaction với vai trò gửi hoặc
nhận.
* Một Wallet có đúng một LedgerAccount đại diện.
* Một LedgerAccount có thể không liên kết Wallet nào hoặc đại diện tối
đa một Wallet.
* Một LedgerAccount có nhiều LedgerEntry.
* Một Transaction có nhiều LedgerEntry.
* `Wallet.balance` được lưu để phục vụ nghiệp vụ; Ledger là cơ sở để
đối chiếu và kiểm tra biến động số dư.

**Lưu ý kiến trúc:** đây là mô hình logic tổng quan. Khi chia database
theo service, các ID tham chiếu giữa service không nhất thiết là foreign
key vật lý. Ví dụ, `Payment Service` giữ `receiver\\\_wallet\\\_id` như một ID
tham chiếu đến Wallet do Wallet \& Ledger Service sở hữu.

\---

## 5\. Cấu trúc thư mục đề xuất

Định hướng tổ chức theo **monorepo** để quản lý frontend, các backend
service, FDS và hạ tầng triển khai trong cùng một repository.

``` text
digital-wallet-v1/
├── README.md
├── .gitignore
├── .env.example
│
├── docs/
│   ├── overview/
│   │   └── system-overview.md
│   ├── requirements/
│   │   ├── use-cases.md
│   │   └── business-rules.md
│   ├── architecture/
│   │   ├── system-architecture.md
│   │   └── service-boundaries.md
│   ├── database/
│   │   ├── erd.md
│   │   └── data-dictionary.md
│   ├── api/
│   │   └── api-specification.md
│   └── diagrams/
│       ├── use-cases/
│       ├── erd/
│       ├── class-diagrams/
│       └── sequence-diagrams/
│
├── frontend/
│   └── web-app/
│       ├── public/
│       └── src/
│           ├── components/
│           ├── pages/
│           ├── features/
│           ├── services/
│           ├── hooks/
│           ├── types/
│           └── utils/
│
├── backend/
│   ├── api-gateway/
│   │   └── src/
│   ├── auth-service/
│   │   └── src/
│   ├── payment-service/
│   │   └── src/
│   └── wallet-ledger-service/
│       └── src/
│
├── fraud-detection-service/
│   ├── app/
│   │   ├── api/
│   │   ├── schemas/
│   │   ├── services/
│   │   ├── models/
│   │   └── core/
│   ├── artifacts/
│   ├── datasets/
│   │   └── README.md
│   ├── experiments/
│   ├── tests/
│   ├── requirements.txt
│   └── Dockerfile
│
├── bank-payment-simulator/
│   ├── README.md
│   └── ...
│
├── infrastructure/
│   ├── docker/
│   ├── nginx/
│   ├── postgres/
│   ├── redis/
│   ├── rabbitmq/
│   ├── monitoring/
│   └── compose.yaml
│
├── scripts/
│   ├── development/
│   ├── database/
│   └── deployment/
│
└── .github/
    └── workflows/
        ├── backend-ci.yml
        ├── fds-ci.yml
        └── frontend-ci.yml
```

### 5.1. Lưu ý về cây thư mục

* Đây là cấu trúc đề xuất, không phải yêu cầu phải tạo tất cả thư mục
ngay từ đầu.
* Mỗi Spring Boot service là một project độc lập, có build file, cấu
hình và test riêng.
* `bank-payment-simulator/` là thành phần mô phỏng đối tác ngân hàng.
Có thể triển khai như một ứng dụng nhỏ riêng hoặc một mock service
phục vụ tích hợp.
* Không đưa dữ liệu nhạy cảm, mật khẩu, JWT secret hoặc SMTP
credential vào Git. Chỉ commit `.env.example`.
* Dataset và model artifact cần có chính sách quản lý riêng; không
commit dữ liệu có bản quyền hoặc dung lượng lớn nếu không cần thiết.

\---

## 6\. Luồng nghiệp vụ chính

### 6.1. Chuyển tiền giữa hai ví

1. Người dùng đăng nhập.
2. Nhập thông tin người nhận và số tiền.
3. Hệ thống kiểm tra thông tin người nhận và điều kiện sơ bộ.
4. Hiển thị thông tin xác nhận giao dịch.
5. Payment Service tạo yêu cầu xác thực và gửi OTP qua email.
6. Người dùng nhập OTP.
7. Hệ thống xác thực OTP.
8. Payment Service gọi FDS đánh giá rủi ro theo chính sách.
9. Nếu cần xác thực tăng cường, hệ thống yêu cầu hoàn tất bước xác thực
bổ sung.
10. Payment Service yêu cầu Wallet \& Ledger Service thực thi.
11. Wallet \& Ledger Service kiểm tra lại điều kiện số dư và thực hiện
cập nhật số dư cùng LedgerEntry trong một transaction database.
12. Trả kết quả giao dịch.

Không giữ transaction database mở trong thời gian người dùng đọc email
và nhập OTP. Việc kiểm tra số dư trước OTP chỉ là kiểm tra sơ bộ; điều
kiện tài chính phải được kiểm tra lại tại thời điểm thực thi.

### 6.2. Nạp tiền từ tài khoản ngân hàng mô phỏng

1. Người dùng chọn ví và nhập số tiền cần nạp.
2. Chọn tài khoản ngân hàng đã liên kết.
3. Hệ thống kiểm tra thông tin và điều kiện giao dịch.
4. Hiển thị thông tin xác nhận.
5. Người dùng xác thực OTP.
6. Payment Service yêu cầu BPS mô phỏng xác nhận thanh toán.
7. Payment Service đánh giá rủi ro qua FDS theo luồng đã thiết kế.
8. Khi kết quả và điều kiện nghiệp vụ hợp lệ, Payment Service yêu cầu
Wallet \& Ledger Service ghi nhận tiền vào ví và tạo bút toán.
9. Trả kết quả giao dịch.

Thứ tự gọi BPS và FDS, cũng như xử lý trường hợp một bên thành công
nhưng bên còn lại lỗi, cần được đặc tả chi tiết trong thiết kế sequence
diagram và quy trình xử lý lỗi. Không được ghi có vào ví chỉ dựa trên
việc người dùng gửi yêu cầu nạp tiền.

\---

## 7\. Nguyên tắc nghiệp vụ và tính toàn vẹn tài chính

1. **Double-entry Ledger:** mỗi giao dịch được ghi nhận bằng các bút
toán Debit/Credit cân bằng.
2. **Atomicity trong Wallet \& Ledger Service:** cập nhật số dư và ghi
LedgerEntry phải commit hoặc rollback cùng nhau trong database của
service.
3. **Idempotency:** cùng một yêu cầu được gửi lại không được làm phát
sinh giao dịch tài chính trùng lặp.
4. **Recheck balance:** số dư phải được kiểm tra lại tại thời điểm thực
thi, không chỉ ở bước nhập số tiền.
5. **No direct balance mutation from Payment:** Payment Service không
trực tiếp sửa số dư.
6. **OTP transaction-bound:** OTP phải gắn với đúng giao dịch và thông
tin giao dịch; thay đổi thông tin quan trọng cần tạo yêu cầu xác
thực mới.
7. **No plaintext secrets:** không lưu mật khẩu hoặc OTP dạng rõ trong
database/log.
8. **No real-money processing:** mọi giao dịch V1 là mô phỏng.
9. **Ledger reconciliation:** số dư Wallet cần có cơ chế đối chiếu với
Ledger.
10. **Service ownership:** mỗi service chịu trách nhiệm dữ liệu thuộc
phạm vi của mình.

\---

## 8\. Các nội dung chưa chốt hoặc cần đặc tả tiếp

Để tránh nhầm lẫn giữa quyết định đã thống nhất và đề xuất kỹ thuật, các
mục sau vẫn cần được hoàn thiện:

* Cấu trúc API, cơ chế xác minh và phản hồi của Bank Payment
Simulator.
* Có cần `provider\\\_reference` trong LinkedBankAccount hay lưu mã tham
chiếu ở Transaction.
* Phương án xác thực tăng cường khi FDS trả về `HIGH`: mô phỏng giao
diện (A) hay WebAuthn/Passkeys (C). Phương án nhận diện khuôn mặt
thực tế (B) đã bị loại.
* Thuật toán FDS cuối cùng: sẽ chọn sau thực nghiệm so sánh.
* Ngưỡng phân loại LOW/MEDIUM/HIGH và cách hiệu chỉnh Risk Score.
* Timeout và bộ quy tắc fallback cụ thể cho Conditional Fail-open.
* Chi tiết trạng thái Transaction và quy trình xử lý lỗi/đối soát giữa
Payment, BPS và Wallet \& Ledger.
* Cơ chế giao tiếp đồng bộ/bất đồng bộ và phạm vi sử dụng RabbitMQ.
* Quy tắc lưu trữ, thời hạn và giới hạn gửi lại OTP.
* Các chỉ tiêu định lượng nghiệm thu: độ chính xác số dư, cân bằng
Ledger, chống giao dịch trùng, latency và chỉ số đánh giá FDS.

\---

## 9\. Thứ tự triển khai đề xuất

1. Chốt Use Case, luồng nghiệp vụ và quy tắc nghiệp vụ V1.
2. Hoàn thiện ERD/Logical Data Model và phân chia quyền sở hữu dữ liệu
theo service.
3. Đặc tả API và luồng giao tiếp giữa các service.
4. Xây dựng Auth Service và API Gateway.
5. Xây dựng Wallet \& Ledger Service, kiểm thử số dư và Double-entry
Ledger.
6. Xây dựng Payment Service, chuyển tiền, OTP và idempotency.
7. Xây dựng LinkedBankAccount và Bank Payment Simulator, hoàn thiện nạp
tiền.
8. Tạo dữ liệu phù hợp, thực nghiệm và tích hợp FDS.
9. Hoàn thiện xác thực tăng cường, chính sách fallback và xử lý ngoại
lệ.
10. Tích hợp frontend, kiểm thử end-to-end, Docker, CI/CD và triển khai
VPS.

**Ưu tiên xuyên suốt:** tính đúng đắn của giao dịch, số dư và Ledger
quan trọng hơn việc tăng số lượng service hoặc bổ sung nhiều tính năng
phụ.

\---

*Tài liệu này là bản tổng quan định hướng cho V1. Các nội dung được đánh
dấu là đề xuất hoặc chưa chốt cần được xác nhận trong các tài liệu thiết
kế chi tiết trước khi triển khai.*

