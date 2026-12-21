# Update_21_Dec_26

## 1. Tổng quan cập nhật

Tài liệu ghi lại các quyết định thiết kế sau đợt Defensive Code Audit (báo cáo: `bug-hunting/`). Giai đoạn 1 (BH-01,
BH-02, BH-03) đã merge qua PR #1; giai đoạn 2 xử lý các finding mức Medium/Low ảnh hưởng tới nghiệp vụ:

| Finding | Chủ đề | Quyết định |
|---|---|---|
| BH-01 | Hạn mức chuyển tiền/ngày | Giao dịch đang chờ giữ chỗ hạn mức; kiểm tra nguyên tử theo tài khoản |
| BH-02 | API nội bộ | Kiểm tra token theo đường dẫn đã chuẩn hoá |
| BH-03 | Secret | Không có giá trị mặc định; sinh riêng từng máy |
| BH-04 | Kết quả FDS không hợp lệ | Đọc chặt, mức rủi ro không thấp hơn mức suy ra từ điểm |
| BH-05 | Thiếu số dư khi chấm điểm | Bắt step-up cho chuyển tiền từ 1.000.000 ₫ |
| BH-06 | Chống dò mật khẩu | Backoff theo (email, IP), không khoá cứng theo email |
| BH-08 | Xác nhận OTP / step-up | Trả kết quả ngay, xử lý nền |
| BH-13 | Thử lại khi PROCESSING | Giới hạn số lần thử, trạng thái `NEEDS_REVIEW` |
| BH-15 | Giới hạn trường | `method` step-up chỉ nhận `SIMULATED_FACE`; cắt `risk_reasons` |

## 2. Hạn mức chuyển tiền trong ngày (BH-01)

- Tổng "đã dùng" gồm mọi giao dịch chuyển tiền tạo trong ngày ở trạng thái `PENDING_OTP`, `OTP_VERIFIED`,
  `PENDING_STEP_UP`, `PROCESSING`, `COMPLETED`, `NEEDS_REVIEW` — giao dịch đang chờ **giữ chỗ** hạn mức.
- Giao dịch `CANCELLED`, `EXPIRED`, `FAILED` tự giải phóng phần giữ chỗ (tổng luôn tính lại từ bảng `transactions`).
- Kiểm tra chạy trong cùng DB transaction với lệnh insert, dưới PostgreSQL advisory lock theo `account_id`.

## 3. Fraud Detection — đọc kết quả và thiếu dữ liệu (BH-04, BH-05)

- Payment chỉ chấp nhận `evaluationStatus = EVALUATED`, `riskLevel ∈ {LOW, MEDIUM, HIGH}` (không phân biệt hoa thường)
  và `0 ≤ riskScore ≤ 1`.
- Mức rủi ro hiệu lực = mức cao hơn giữa mức FDS trả về và mức suy ra từ điểm theo ngưỡng 0,40 / 0,70 (cùng ngưỡng với
  FDS). Khi bị nâng mức, ghi thêm lý do `LEVEL_RAISED_BY_SCORE`.
- Kết quả không hợp lệ ⇒ coi như `NOT_EVALUATED`, áp luật fallback, lý do `FDS_INVALID_RESPONSE`.
- Không lấy được số dư ví gửi khi chấm điểm giao dịch chuyển tiền ⇒ ghi lý do `FEATURE_MISSING_BALANCE` và **bắt step-up**
  nếu số tiền ≥ `missing-balance-step-up-amount` (1.000.000 ₫). Áp dụng cả khi FDS trả lời lẫn khi dùng fallback.

## 4. Đăng nhập (BH-06)

- Bỏ khoá cứng 15 phút theo email (cho phép kẻ tấn công khoá tài khoản người khác).
- Đếm lần sai theo cặp **(email, IP client)**: 2 lần đầu không chờ; từ lần thứ 3 nguồn đó phải chờ 1, 2, 4, 8… giây
  (tối đa 15 phút). Trong thời gian chờ, cả mật khẩu đúng cũng bị từ chối (`429 LOGIN_TOO_MANY_ATTEMPTS`).
- Theo IP: tối đa 50 lần sai / 15 phút. Theo email (mọi IP): tối đa 100 lần sai / giờ (`429 LOGIN_TEMPORARILY_LOCKED`).
- IP client do gateway xác định và gửi xuống trong `X-Client-IP` (xoá giá trị client gửi lên). Gateway chỉ tin
  `X-Real-IP` khi request đến từ container `web` (nginx); trường hợp khác dùng địa chỉ kết nối TCP.

## 5. Xác nhận OTP và step-up bất đồng bộ (BH-08)

- `POST /transactions/{id}/otp/verify` trả ngay sau khi OTP đúng (trạng thái `OTP_VERIFIED`); chấm điểm rủi ro, step-up
  (nếu cần) và ghi sổ chạy nền (thread pool `txProcessingExecutor`).
- `POST /transactions/{id}/step-up` trả trạng thái `PROCESSING`; ghi sổ chạy nền.
- Giao diện tự hỏi lại trạng thái (polling 2 giây) tới khi có kết quả hoặc cần step-up. Client API khác cần làm tương tự.
- Pool đầy ⇒ reconciler xử lý (`OTP_VERIFIED` > 30 giây, `PROCESSING` > 10 giây).

## 6. Thử lại và `NEEDS_REVIEW` (BH-13)

- Bổ sung trạng thái `NEEDS_REVIEW` (không phải trạng thái cuối, không tự động xử lý, không huỷ được) và cột
  `processing_attempts`, `next_attempt_at` (migration payment `V3`).
- Reconciler thử lại giao dịch `PROCESSING` tối đa `max-attempts` (10) lần, khoảng cách 15s, 30s, 60s… tối đa 30 phút;
  hết lượt ⇒ `NEEDS_REVIEW`, mã `RETRIES_EXHAUSTED`, log `ERROR`. Lần thực thi đầu (theo request) không tính.
- Người dùng thấy "Đang xử lý (chờ kiểm tra)"; giao dịch vẫn được tính vào hạn mức ngày.

## 7. Giới hạn trường (BH-15)

- `StepUpRequest.method` chỉ nhận `SIMULATED_FACE` (400 nếu khác).
- `risk_reasons` cắt còn 1000 ký tự, `risk_model` 100 ký tự trước khi lưu.

## 8. Cập nhật Class Diagram cần thực hiện

- `Transaction.status`: thêm `NEEDS_REVIEW`; thêm thuộc tính `processing_attempts`, `next_attempt_at`
  (cùng `otp_request_key`, `otp_sent_at` đã ghi ở `Update_10_Dec_26.md`).
- Ghi chú quy tắc hạn mức ngày và chính sách đăng nhập ở `Account` / `Transaction` nếu sơ đồ có phần ràng buộc.
