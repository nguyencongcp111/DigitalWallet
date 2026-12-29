# Thực nghiệm mô hình FDS

Kết quả và kết luận: [`results/REPORT.md`](results/REPORT.md). Chạy hoàn toàn trong Docker (Python 3.12), từ thư mục
`fraud-detection-service/`; viết tắt `ML` = `docker compose -f experiments/compose.yaml run --rm ml`.

| Lệnh | Việc |
|---|---|
| `ML python -m pytest tests experiments/tests -q` | Test của FDS và của thực nghiệm |
| `ML python -m experiments.wallet.run check` | Độ mạnh của từng feature đơn lẻ trên tập học |
| `ML python -m experiments.wallet.run tune` | Chọn tham số, bộ feature, ứng viên trên tập chọn |
| `ML python -m experiments.wallet.run final --rerun-reason "..."` | Đánh giá trên tập kiểm tra (đã dùng một lần; chạy lại phải ghi lý do) |
| `ML python -m experiments.paysim.run` | PaySim (cần `datasets/paysim.csv`, xem `datasets/README.md`) |
| `ML python -m experiments.threshold` | Chọn ngưỡng HIGH trên tập chọn; thêm `unseen` để đo kiểu gian lận chưa học |
| `ML python -m experiments.combined scores <seed>`, rồi `... combined report` | So phương án "bộ luật hoặc mô hình" với mô hình một mình |
| `ML python -m experiments.export --commit <sha>` | Đóng gói mô hình vào `artifacts/` |
| `ML python -m experiments.serving_tradeoff` | Báo nhầm / bắt được ở ngưỡng đang đóng gói |

Từ gốc repo, khi stack đang chạy: `python scripts/development/fds_demo.py latency | compare | live`.

**Không sửa** `simulator/{config.yaml,config.py,normal.py,fraud.py,run.py}`: chúng đã đóng băng trước khi huấn luyện
(`simulator/config.lock.json`). Sửa một file là phải làm lại toàn bộ kết quả.
