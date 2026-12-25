# Nhật ký thực nghiệm dữ liệu ví

- **Kiểm tra trước đóng băng (`check`, 5 seed):** feature đơn lẻ mạnh nhất là `amount`, PR-AUC trung bình 0,22, dưới ngưỡng
  cảnh báo 0,80. Không chỉnh cấu hình bộ sinh lần nào sau bước này.
- Trước khi đóng băng đã xem tỉ lệ bộ luật chấm HIGH theo từng kiểu gian lận trên seed 42 (test `S2/S3/S6 né luật`);
  kết quả đó không dẫn tới thay đổi nào trong cấu hình.
