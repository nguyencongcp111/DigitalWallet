# Thực nghiệm mô hình (sau V1)

V1 chạy **rule-based baseline** (`app/models/rule_based.py`). Kế hoạch thực nghiệm:

1. Isolation Forest (unsupervised) trên đặc trưng đã ánh xạ.
2. Random Forest / XGBoost (supervised) nếu dữ liệu phù hợp.
3. So sánh bằng Precision, Recall, F1, PR-AUC, False Positive Rate, thời gian suy luận (không dùng Accuracy làm chỉ số duy nhất).

Mô hình được chọn cần cung cấp cùng hợp đồng `score(features) -> (score, reasons)`, lưu artifact bằng Joblib vào `artifacts/`.
