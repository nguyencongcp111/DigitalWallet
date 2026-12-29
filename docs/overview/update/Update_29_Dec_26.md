# Update_29_Dec_26

## 1. Tổng quan cập nhật

Chọn lại ngưỡng HIGH của mô hình FDS (`wallet-rf 1.1.0`). Chi tiết: mục "Chọn ngưỡng HIGH" trong
`fraud-detection-service/experiments/results/REPORT.md`.

| Chủ đề | Quyết định |
|---|---|
| Quy tắc chọn | Mức báo nhầm cao nhất mà khoản bình thường từ 5 triệu gửi người nhận mới không bị hỏi nhiều hơn bộ luật |
| Ngưỡng HIGH | Báo nhầm 0,05% ↔ 0,70 (trước đây 0,5%). MEDIUM giữ 2% ↔ 0,40 vì chỉ để ghi nhận |
| Mô hình | Không học lại; file `wallet-model.joblib` không đổi |
| Chế độ mặc định | Vẫn là `shadow` |

## 2. Kết quả trên tập chọn (trung bình 5 seed)

- Khoản từ 5 triệu gửi người nhận mới bị hỏi nhầm: 8,6% (bộ luật 9,0%, ngưỡng cũ 62,8%).
- Gian lận bắt được: 57% (bộ luật 19%, ngưỡng cũ 80%).
- Kiểu gian lận chưa từng học: mô hình kém bộ luật ở S4, S5, S7.

## 3. Phương án kết hợp (bộ luật hoặc mô hình)

Đã đo, **chưa áp dụng**. Khi báo nhầm bằng nhau, kết hợp bắt được 30,8% gian lận chưa từng học (mô hình một mình 20,9%) nhưng chỉ
58,6% gian lận đã học (mô hình một mình 63,3%), nên không đạt tiêu chí chốt trước. FDS giữ `shadow`.

## 4. Cập nhật Class Diagram cần thực hiện

Không có.
