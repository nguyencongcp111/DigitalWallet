# Thiết kế: Thực nghiệm mô hình FDS hai tầng dữ liệu

Trạng thái: **chờ duyệt** · 25/12/2026 · Nhánh `feature/fds-experiments`

Ký hiệu: **[Bạn]** = bạn đã quyết định; **[Đề xuất]** = mình chọn thay, có thể sửa.

## 1. Mục đích

Đề tài: *Xây dựng hệ thống mô phỏng ví điện tử theo kiến trúc vi dịch vụ, tích hợp phát hiện giao dịch bất thường.*
Trọng tâm là **thực nghiệm mô hình [Bạn]**. Hiện FDS chỉ có luật cộng điểm. Kết quả cần có: số liệu so sánh đáng tin giữa
luật và các mô hình học máy, và mô hình thắng (nếu có) chạy được trong ví.

Bốn câu hỏi nghiên cứu [Đề xuất]:

1. **RQ1:** Trên PaySim, mô hình nào tốt nhất, và các cột số dư thổi phồng kết quả bao nhiêu?
2. **RQ2:** Trên dữ liệu ví, học máy có hơn bộ luật đang chạy ở cùng mức báo nhầm không?
3. **RQ3:** Mô hình còn bắt được bao nhiêu khi gặp kiểu gian lận chưa từng học?
4. **RQ4:** Mô hình có đáp ứng được độ trễ và cách tích hợp của hệ thống không?

## 2. Phạm vi

**Làm:** thực nghiệm PaySim; bộ sinh dữ liệu ví; thực nghiệm trên dữ liệu ví; lưu dữ liệu đầu vào của FDS; đưa mô hình vào
FDS ở chế độ chạy ngầm rồi mới tới chế độ quyết định.

**Không làm trong bản này:** trang quản trị và gán nhãn (thiết kế riêng, làm sau), tự động huấn luyện lại, học sâu / đồ thị,
RabbitMQ, dashboard Grafana.

**Coi là thất bại, dù code chạy đúng:**

- Báo cáo điểm cao nhờ lộ nhãn mà không chỉ ra.
- Mô hình chỉ học lại chính các luật dùng để sinh dữ liệu.
- Tập kiểm tra bị dùng để chỉnh mô hình.
- Mô hình thắng trên giấy nhưng dùng feature mà ví không tính được.

## 3. Các phương án đã cân nhắc

| Phương án | Ưu | Nhược |
|---|---|---|
| A. Chỉ PaySim | Ít việc, đối chiếu được với bài báo | Có thể thiếu lịch sử người gửi, khó đưa vào ví |
| B. Chỉ dữ liệu tự sinh | Khớp với ví | Dễ bị hỏi "tự ra đề, tự giải" |
| **C. Hai tầng — đã chọn [Bạn]** | Vừa đối chiếu được, vừa dùng thật | Nhiều việc nhất |

## 4. Tầng 1 — PaySim (RQ1)

- **Nguồn:** người dùng tự tải từ Kaggle, đặt tại `fraud-detection-service/datasets/paysim.csv`; không commit.
- **Kiểm tra trước khi dùng:** số dòng, tỉ lệ gian lận theo loại giao dịch, và **số lần lặp lại của `nameOrig` / `nameDest`**.
  Hiện mới là giả định rằng người gửi gần như không lặp lại; kết quả kiểm tra được ghi vào báo cáo.
- **Lọc:** chỉ `TRANSFER` và `CASH_OUT` (theo tài liệu, gian lận chỉ nằm ở hai loại này). Bỏ `isFlaggedFraud` và mã tài khoản.
- **Ba bộ feature:**
  - P0: loại, số tiền, giờ trong ngày.
  - P1: P0 + số dư **trước** giao dịch của người gửi và tỉ lệ số tiền / số dư.
  - P2: P1 + số dư **sau** giao dịch và số dư người nhận.
- Chênh lệch P0 → P1 → P2 là câu trả lời về lộ nhãn. P2 chỉ để minh hoạ, không dùng để chọn mô hình.
- **Chia:** theo `step`, 60% khoảng thời gian đầu để học, 20% chọn tham số, 20% kiểm tra; ghi số giao dịch và tỉ lệ gian lận
  từng phần vì PaySim phân bố không đều theo thời gian.
- **Mốc so sánh:** một bộ luật rút gọn chỉ gồm số tiền, giờ và (ở P1, P2) tỉ lệ rút cạn số dư. Bộ luật đầy đủ không áp dụng
  được vì thiếu dữ liệu lịch sử.
- Đơn vị tiền không quy đổi. Mô hình của tầng 1 **không** đưa vào ví.

## 5. Tầng 2 — Dữ liệu ví tự sinh (RQ2, RQ3)

### 5.1. Bộ sinh

Chương trình Python chạy offline, có `seed`, cấu hình trong một file YAML. Mặc định [Đề xuất]: 2.000 người dùng, 180 ngày,
khoảng 360.000 giao dịch, gian lận khoảng 0,5% số giao dịch chuyển tiền.

**Hành vi bình thường:** sinh viên, nhân viên văn phòng, chủ cửa hàng nhỏ, người ít dùng. Mỗi nhóm có nhịp lương, khung giờ,
danh sách người nhận quen và phân bố số tiền riêng. Bắt buộc có **trường hợp bình thường nhưng trông đáng ngờ**: trả tiền nhà lớn
cho người mới, mua hàng lúc khuya, chia tiền nhóm nhiều giao dịch liên tiếp, cửa hàng nhận tiền từ nhiều người, rút gần cạn ví
cuối tháng.

**Bảy kiểu gian lận:**

| Mã | Kiểu | Đặc điểm |
|---|---|---|
| S1 | Chiếm tài khoản, rút cạn nhanh | Vài giao dịch lớn tới người mới trong thời gian ngắn |
| S2 | Chiếm tài khoản, rút rỉ rả | Nhiều khoản nhỏ, trải nhiều ngày |
| S3 | Nạn nhân bị lừa tự chuyển | Một khoản lớn, người mới, giờ bình thường |
| S4 | Tài khoản trung gian | Nhận từ nhiều người rồi chuyển đi ngay |
| S5 | Tài khoản mới, nạp rồi chuyển ngay | Tuổi tài khoản thấp, nạp và chuyển sát nhau |
| S6 | Chia nhỏ dưới ngưỡng | Nhiều khoản ngay dưới các ngưỡng phổ biến |
| S7 | Tài khoản ngủ lâu hoạt động lại | Im lặng dài rồi chuyển lớn |

**Chống tự ra đề, tự giải:**

- Tham số gian lận được mô tả bằng hành vi, không lấy từ điều kiện của bộ luật; S2, S3, S6 cố ý né luật.
- Đóng băng cấu hình (ghi mã commit) **trước** lần huấn luyện đầu tiên. Sửa cấu hình sau đó thì phải chạy lại toàn bộ.
- Có thêm một tập kiểm tra "lệch phân bố": số tiền và nhịp giao dịch thay đổi khoảng ±30%.
- Báo cáo nói rõ dữ liệu là mô phỏng và kết luận không suy rộng ra gian lận ngoài đời.

### 5.2. Feature

Tính theo **đúng định nghĩa của Payment** (`RiskService.features`), chỉ dùng dữ liệu có trước thời điểm chấm:

| Bộ | Nội dung |
|---|---|
| F0 (đang có) | số tiền, phí, số dư người gửi, người nhận mới, số giao dịch 1 giờ, tổng chuyển 24 giờ, giờ (Asia/Ho_Chi_Minh), tuổi tài khoản |
| F1 = F0 + 4 | số tiền so với trung bình 30 ngày của chính người gửi; số người nhận khác nhau trong 24 giờ; số người gửi khác nhau tới người nhận trong 24 giờ; số phút từ lần nạp gần nhất |

- Tỉ lệ số tiền / số dư và cờ "thiếu số dư" được FDS tự suy ra từ F0.
- Bốn feature của F1 đều tính được từ bảng `transactions` của Payment.
- F1 chỉ được đưa vào Payment nếu cải thiện PR-AUC trung bình trên tập chọn ít nhất 0,02 so với F0. Nếu không, giữ F0.
- Một bài test đối chiếu chạy cùng một chuỗi giao dịch qua bộ tính Python và qua câu truy vấn của Payment; kết quả phải bằng nhau.

### 5.3. Chia dữ liệu

- 30 ngày đầu chỉ để tạo lịch sử; ngày 31–120 học; 121–150 chọn mô hình và ngưỡng; 151–180 kiểm tra **một lần**.
- Chỉ huấn luyện trên giao dịch **chuyển tiền**. Nạp tiền tiếp tục dùng luật.
- **RQ3:** lần lượt bỏ từng kiểu S1–S7 khỏi dữ liệu học, rồi đo khả năng bắt đúng kiểu đó trên tập kiểm tra.
- Lặp lại với 5 `seed`; báo trung bình và độ lệch chuẩn.

## 6. Mô hình và cách đánh giá (cả hai tầng)

| Mô hình | Ghi chú |
|---|---|
| Luật | Mốc so sánh; ở tầng 2 dùng nguyên `rule_based.score` đang chạy |
| Isolation Forest | Không dùng nhãn khi học |
| Random Forest | Cân bằng lớp bằng trọng số, không sinh mẫu giả |
| XGBoost | Như trên |

- Chỉnh tham số: tối đa 30 cấu hình ngẫu nhiên mỗi mô hình, chọn trên tập chọn.
- **Chỉ số chính:** PR-AUC. **Chỉ số vận hành:** Recall khi tỉ lệ báo nhầm là 0,5% và 1%; số cảnh báo trên 1.000 giao dịch;
  tỉ lệ *số tiền* gian lận chặn được. Kèm Precision, F1, độ trễ p95 của một lần chấm. Không dùng Accuracy.
- Khoảng tin cậy 95% bằng bootstrap theo tài khoản (tầng 2) và theo giao dịch (tầng 1).

**Tiêu chí chọn, chốt trước khi chạy:**

1. Mô hình có PR-AUC trung bình cao nhất trên tập chọn của tầng 2 là ứng viên.
2. Ứng viên chỉ thay luật khi, trên tập kiểm tra ở mức báo nhầm 0,5%, khoảng tin cậy của **mức chênh** Recall so với luật nằm
   hoàn toàn trên 0, và p95 của lời gọi `/api/v1/evaluate` dưới 100 ms.
3. Không đạt thì **giữ luật** và báo cáo đúng như vậy. Đây vẫn là một kết quả hợp lệ.

## 7. Tích hợp vào hệ thống (RQ4)

### 7.1. Lưu dữ liệu đầu vào

- Payment thêm bảng `risk_evaluations` (migration kế tiếp, hiện là **V4**; kiểm tra lại `main` trước khi tạo):
  `transaction_id`, `features` (JSONB), kết quả quyết định, kết quả chạy ngầm (nếu có), tên và phiên bản mô hình, thời điểm.
- Ghi cả khi FDS lỗi và Payment dùng luật dự phòng. Ghi lỗi không được làm hỏng giao dịch.
- Không lưu tên, email hay số ví.

### 7.2. Ba chế độ của FDS

Biến môi trường `FDS_MODEL_MODE`:

| Chế độ | Quyết định theo | Mô hình |
|---|---|---|
| `rules` (mặc định) | Luật | Không nạp |
| `shadow` | Luật | Chấm song song, trả trong trường tuỳ chọn `shadow`; Payment chỉ lưu |
| `model` | Mô hình cho chuyển tiền, luật cho nạp tiền | Lỗi lúc chấm thì quay về luật và ghi lý do |

- Thiếu file mô hình: chế độ `model` không khởi động; chế độ `shadow` ghi log và chạy như `rules`.
- **Quy đổi điểm:** Payment tự suy mức rủi ro từ điểm theo ngưỡng 0,40 / 0,70 (BH-04), nên điểm thô của mô hình được quy về
  thang 0–1 bằng hàm tăng từng đoạn. Ngưỡng ở mức báo nhầm 0,5% ứng với 0,70 (HIGH, phải nhập lại mật khẩu); ngưỡng ở mức 2% ứng
  với 0,40 (MEDIUM). Không cần sửa Payment.
- **Lý do:** ba feature làm giảm điểm nhiều nhất khi thay bằng giá trị trung vị của dữ liệu học; dùng chung cho mọi mô hình.
- Hợp đồng `score(features) -> (score, reasons)`, `X-Service-Token` và luật dự phòng của Payment giữ nguyên.

### 7.3. File mô hình

Một file `.joblib` kèm `metadata.json` (phiên bản, feature, ngưỡng, commit, mã băm). `.gitignore` đang chặn `*.joblib`; chỉ mở
ngoại lệ cho **một** mô hình được chọn, dưới 10 MB, để máy khác build được. FDS kiểm tra mã băm trước khi nạp.

### 7.4. Demo

Tài khoản tạo mới luôn có tuổi 0 ngày, và OTP lẫn đăng ký đều bị giới hạn, nên không phát lại hàng nghìn giao dịch qua API.
Thay vào đó: (a) kịch bản S1 và S6 chạy qua hệ thống thật; (b) script gửi các mẫu của tập kiểm tra thẳng vào FDS để so luật với
mô hình.

## 8. Tổ chức mã và môi trường

```
fraud-detection-service/
  experiments/
    simulator/      bộ sinh + cấu hình YAML
    features/       tính F0, F1 và P0–P2
    paysim/  wallet/   script huấn luyện, đánh giá
    results/        bảng CSV, hình, báo cáo (commit)
  requirements-ml.txt   pandas, numpy, scikit-learn, xgboost, joblib, matplotlib, pyyaml
```

- Phiên bản thư viện được ghim. Huấn luyện và FDS dùng cùng phiên bản, chạy trong Docker Python 3.12 (máy Windows đang có
  Python 3.14).
- Mỗi tầng chạy lại được bằng **một lệnh**. Dữ liệu sinh ra không commit; `seed` và cấu hình đủ để tạo lại.
- CI chạy test trên mẫu nhỏ, không huấn luyện đầy đủ.

## 9. Kiểm thử

- Bộ sinh: cùng `seed` cho cùng kết quả; không có số dư âm; mỗi kiểu gian lận có mặt với tỉ lệ đúng cấu hình.
- Feature: không dùng dữ liệu tương lai; khớp với Payment.
- FDS: ba chế độ, thiếu hoặc hỏng file mô hình, hàm quy đổi luôn tăng và đi qua đúng 0,40 / 0,70.
- Payment: lưu được đầu vào, lỗi ghi không chặn giao dịch, kết quả chạy ngầm không đổi quyết định.
- Bổ sung E2E cho chế độ `shadow`; các check cũ vẫn phải qua.

## 10. Thứ tự làm và phần có thể cắt

| Mốc | Nội dung | Cắt được? |
|---|---|---|
| M1 | Bộ sinh + feature F0/F1 + test đối chiếu với Payment | Không |
| M2 | Thực nghiệm dữ liệu ví: RQ2, RQ3 | Không |
| M3 | Thực nghiệm PaySim: RQ1 | Có thể rút còn P0 và P2, hai mô hình |
| M4 | Lưu đầu vào, chế độ `shadow` và `model` | Có thể dừng ở `shadow` |
| M5 | Báo cáo tổng hợp, hình, cập nhật tài liệu | Không |

Tầng 2 làm trước vì nếu thiếu thời gian thì đây là phần gắn với đề tài nhất. Chưa có ngày bảo vệ nên chưa gắn lịch.

## 11. Rủi ro

| Rủi ro | Cách xử lý |
|---|---|
| Gian lận tự sinh quá dễ, mọi mô hình gần 100% | Kiểm tra trước khi đóng băng: riêng feature nào tách được gần hết thì thêm trường hợp bình thường gây nhiễu |
| Mẫu gian lận từng kiểu quá ít để kết luận | Báo khoảng tin cậy; tăng số người dùng thay vì tăng tỉ lệ gian lận |
| PaySim quá nặng cho máy | Học trên mẫu lấy theo thời gian, vẫn kiểm tra trên toàn bộ phần kiểm tra |
| Feature lúc học lệch với lúc chạy | Test đối chiếu ở mục 5.2 và dữ liệu lưu ở mục 7.1 |

## 12. Để lại cho lúc triển khai

Con số cụ thể của từng nhóm người dùng và từng kiểu gian lận, lưới tham số, cách trình bày hình, tên file.
