# Datasets

Không commit dataset vào Git (dung lượng lớn / bản quyền).

- **PaySim** (tầng 1): đăng nhập Kaggle, tải bộ *Synthetic Financial Datasets For Fraud Detection* (`ealaxi/paysim1`), giải nén
  và đổi tên file CSV thành `datasets/paysim.csv`. Chạy: `python -m experiments.paysim.run`.
- **Dữ liệu ví tự sinh** (tầng 2): `datasets/wallet/`, tạo tự động từ `seed` và cấu hình đã đóng băng.
