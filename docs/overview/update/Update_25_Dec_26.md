# Update_25_Dec_26

## 1. Tổng quan cập nhật

Thực nghiệm mô hình phát hiện giao dịch bất thường và đưa mô hình vào FDS. Báo cáo đầy đủ:
`fraud-detection-service/experiments/results/REPORT.md`.

| Chủ đề | Quyết định |
|---|---|
| Mô hình được chọn | Random Forest (`wallet-rf 1.0.0`), 12 feature + 2 feature suy ra |
| Chế độ FDS | `FDS_MODEL_MODE` = `rules` \| `shadow` \| `model`; stack dev mặc định `shadow` |
| Lưu kết quả chấm | Bảng `risk_evaluations` (payment_db, migration `V4`) |

## 2. Chế độ của FDS

- `rules`: chỉ bộ luật. `shadow`: **bộ luật quyết định**, mô hình chấm kèm trong trường `shadow` của phản hồi. `model`: mô hình
  quyết định cho chuyển tiền.
- Nạp tiền luôn dùng bộ luật.
- Mô hình lỗi khi chấm: `shadow` bỏ qua; `model` quay về bộ luật và thêm lý do `MODEL_ERROR`.
- Thiếu file mô hình: `shadow` ghi cảnh báo và chạy như `rules`; `model` từ chối khởi động.
- Mô hình chỉ được nạp khi mã băm SHA-256 và phiên bản scikit-learn khớp `artifacts/metadata.json`.
- Điểm mô hình được quy đổi sang thang của Payment: báo nhầm 2% ↔ 0,40 (MEDIUM), 0,5% ↔ 0,70 (HIGH; đổi thành 0,05%
  từ bản 1.1.0, xem mục "Chọn ngưỡng HIGH" trong `REPORT.md`).

## 3. Payment

- Gửi thêm 4 feature: `amountToAvg30d`, `distinctRecipients24h`, `distinctSendersToReceiver24h`, `minutesSinceLastDeposit`
  (null khi không có lịch sử). Bộ luật không dùng chúng.
- Mỗi lần chấm ghi một dòng `risk_evaluations`: đầu vào, quyết định, điểm shadow. Không ghi tên, email, số ví. Một giao dịch có
  thể có nhiều dòng khi reconciler chấm lại. Ghi lỗi không chặn giao dịch.

## 4. Vì sao chưa bật `model`

Mô hình thắng bộ luật theo tiêu chí chốt trước, nhưng ở ngưỡng đang đóng gói nó hỏi thêm xác thực 57% khoản bình thường từ
5 triệu gửi người nhận mới, và kém bộ luật ở hai kiểu gian lận khi chưa từng học. Việc bật `model` cần quyết định riêng.

## 5. Cập nhật Class Diagram cần thực hiện

- Payment Service: thêm lớp `RiskEvaluation` (evaluationId, features, evaluationStatus, riskScore, riskLevel, model, reasons,
  stepUpRequired, shadowScore, shadowLevel, shadowModel, shadowReasons, createdAt); quan hệ `Transaction 1 — 0..* RiskEvaluation`.
- FDS: thêm `WalletModel`, `Calibrator`, `Engine` (chế độ `rules/shadow/model`).
