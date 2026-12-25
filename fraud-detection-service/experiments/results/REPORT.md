# Báo cáo thực nghiệm mô hình phát hiện giao dịch bất thường

Thiết kế: `docs/superpowers/specs/2026-12-25-fds-model-experiments-design.md`. Mọi con số lấy từ các file CSV/JSON được dẫn
bên cạnh, nằm trong `results/wallet/` và `results/paysim/`.

## Tóm tắt

- Trên dữ liệu ví mô phỏng, **Random Forest thắng bộ luật** theo tiêu chí chốt trước: ở mức báo nhầm 0,5%, bắt được 80,2%
  giao dịch gian lận so với 40,5%.
- Lợi thế đó **giảm mạnh với kiểu gian lận chưa từng học**, và ở hai kiểu (S4, S7) bộ luật còn tốt hơn.
- Ở ngưỡng đang đóng gói, mô hình cảnh báo nhầm nhiều ở **khoản lớn gửi người nhận mới**.
- Vì vậy hệ thống chạy ở chế độ `shadow`: mô hình chấm điểm và được ghi lại, bộ luật vẫn quyết định.

## Cách làm

- **Dữ liệu ví:** 2.000 người dùng, 180 ngày, 7 kiểu gian lận (0,59% giao dịch chuyển tiền ở seed 42), 5 seed 42–46.
- **Chia theo thời gian:** ngày 1–30 lịch sử, 31–120 học, 121–150 chọn, 151–180 kiểm tra. Chỉ xét chuyển tiền đã hoàn tất.
- **Chống thiên vị:** bộ sinh dữ liệu được đóng băng ở commit `be3c6dc` trước khi huấn luyện (mã băm trong
  `simulator/config.lock.json`); việc đánh giá trên tập kiểm tra chạy đúng một lần (không có
  `reruns.log`); sau đó tập này chỉ được đọc thêm để rút 20 mẫu demo, không ảnh hưởng lựa chọn nào.
- **Tiêu chí thắng chốt trước:** (1) khoảng tin cậy 95% của chênh lệch tỉ lệ bắt được ở mức báo nhầm 0,5% nằm trên 0 với
  seed 42; (2) chênh lệch dương ở cả 5 seed; (3) độ trễ p95 dưới 100 ms.
- Feature dùng khi học khớp với giá trị Payment gửi: `FeatureParityTest` (Java) và `test_wallet_features.py` dùng chung
  `parity_cases.json`.

## RQ1 — PaySim: các cột số dư thổi phồng kết quả bao nhiêu?

PR-AUC trên tập kiểm tra (`paysim/results.csv`):

| Bộ feature | Bộ luật rút gọn | Isolation Forest | Random Forest | XGBoost |
|---|---|---|---|---|
| P0: không có số dư | 0,182 | 0,455 | 0,466 | **0,497** |
| P1: thêm số dư người gửi trước giao dịch | 0,248 | 0,620 | **1,000** | 0,990 |
| P2: thêm số dư sau giao dịch | 0,248 | 0,433 | **1,000** | 0,995 |

- **Các cột số dư gần như cho sẵn đáp án.** Chỉ cần số dư *trước* giao dịch, PR-AUC đã tăng từ khoảng 0,5 lên gần 1. Lý do:
  97,8% giao dịch gian lận của PaySim có số tiền đúng bằng số dư người gửi (`paysim/audit.json`).
- Kết quả gần 100% trên PaySim vì thế phản ánh cách PaySim sinh gian lận, không phải năng lực phát hiện. Mức thực tế hơn để
  so sánh là P0.
- PaySim không cho phép tính feature theo lịch sử người gửi: chỉ 0,29% dòng có `nameOrig` lặp lại. Đây là lý do cần dữ liệu ví.
- Tỉ lệ gian lận tăng từ 0,19% (học) lên 1,6% (chọn) và 3,2% (kiểm tra) do giao dịch bình thường thưa dần, nên không so trực
  tiếp PR-AUC của PaySim với dữ liệu ví.
- Tham số được tìm trên 250.000 dòng, mô hình tốt nhất học lại trên 1.000.000 dòng; mỗi mô hình 10 cấu hình, một seed.

## RQ2 — Trên dữ liệu ví, học máy có hơn bộ luật không?

Trung bình 5 seed (`test.csv`, `drift.csv`):

| Mô hình | PR-AUC | Bắt được (báo nhầm 0,5%) | Độ chính xác của cảnh báo | Bắt được khi hành vi thay đổi |
|---|---|---|---|---|
| Bộ luật | 0,250 | 40,5% | 27,8% | 39,5% |
| Isolation Forest | 0,283 | 39,7% | 25,1% | 42,3% |
| XGBoost | 0,741 | 80,3% | 44,3% | 82,4% |
| **Random Forest** | **0,748** | 80,2% | 44,0% | 83,0% |

Cột "bắt được" tính tại đúng mức báo nhầm 0,5% trên chính tập đang xét. Cột "độ chính xác" dùng ngưỡng lấy từ tập chọn, nên
mức báo nhầm thật hơi khác (Isolation Forest 0,6%). Dùng ngưỡng cố định đó khi hành vi thay đổi, Random Forest bắt được 82,6%.

- **Có.** Chênh lệch của Random Forest so với bộ luật ở seed 42 là +31,4 điểm phần trăm, khoảng tin cậy 95% [+20,9; +41,2]
  (`vs_rules_ci.csv`); 5 seed đều dương, từ +31,4 đến +50,4 (`decision.json`).
- **Isolation Forest với 12 feature không hơn bộ luật** về tỉ lệ bắt được: +1,2 điểm, khoảng tin cậy [−6,4; +8,6]. Kết luận này chỉ
  đúng cho bộ feature đó, vốn được chọn vì có lợi cho Random Forest. Với 8 feature gốc, trên **tập chọn**, Isolation Forest bắt
  được 50,6% so với 38,6% của bộ luật và hơn ở cả 5 seed (`validation.csv`); cấu hình này không được đánh giá trên tập kiểm tra.
- **Random Forest và XGBoost ngang nhau.** Random Forest được giữ vì đã được chọn trên tập chọn.
- **Bốn feature lịch sử được dùng**: PR-AUC cao nhất trên tập chọn tăng từ 0,708 lên 0,768, vượt ngưỡng +0,02
  (`validation.csv`).
- Phép thử thay đổi hành vi không làm hai mô hình này giảm điểm, nên nhiều khả năng nó còn nhẹ; không đủ để kết luận chúng bền.

## RQ3 — Kiểu gian lận chưa từng học

Tỉ lệ bắt được, trung bình 5 seed (`scenarios.csv`, `unseen_scenarios.csv`, hình `scenarios.png`):

| Kiểu | Bộ luật | RF đã học | RF chưa học | XGBoost chưa học |
|---|---|---|---|---|
| S1 Rút cạn nhanh | 42% | 83% | 72% | 69% |
| S2 Rút rỉ rả | 0% | 32% | 14% | 10% |
| S3 Bị lừa tự chuyển | 14% | 70% | 35% | 40% |
| S4 Tài khoản trung gian | **83%** | 93% | 62% | 68% |
| S5 Tài khoản mới | 58% | 100% | 57% | 49% |
| S6 Chia nhỏ dưới ngưỡng | 2% | 68% | 47% | 44% |
| S7 Tài khoản ngủ lâu | **75%** | 99% | 65% | 75% |

- Số liệu "chưa học" hơi lạc quan: kiểu gian lận bị bỏ khỏi dữ liệu học và khi đặt ngưỡng, nhưng tham số và bộ feature đã được
  chọn trên tập chọn có chứa nó.
- Khi chưa từng học, Random Forest giảm ở cả 7 kiểu. Nó vẫn hơn bộ luật ở S1, S2, S3, S6; ngang ở S5; **kém hơn ở S4 và S7**.
- **S2 khó với mọi mô hình**, kể cả khi đã học (32%).
- S5 đạt 100% khi đã học cho thấy kiểu này trong bộ mô phỏng còn quá dễ nhận ra.
- Kết luận thực tế: không nên bỏ bộ luật khi có mô hình.

## RQ4 — Tích hợp và độ trễ

- **Độ trễ** (`latency.csv`, 1.000 lời gọi trong mạng Docker, máy phát triển):

  | | p50 | p95 | p99 |
  |---|---|---|---|
  | Bộ luật, gọi tuần tự | 1,5 ms | 3,5 ms | 6,1 ms |
  | Mô hình, gọi tuần tự | 8,8 ms | **16,7 ms** | 20,5 ms |
  | Bộ luật, 4 lời gọi đồng thời | 5,8 ms | 9,3 ms | 12,7 ms |
  | Mô hình, 4 lời gọi đồng thời | 51,0 ms | 84,4 ms | 106,2 ms |

  Tiêu chí p95 dưới 100 ms được chốt cho gọi tuần tự, và đạt; cả ba tiêu chí thắng vì thế đều đạt (`decision.json`:
  `adopted = true`). Bốn lời gọi đồng thời (bằng số luồng nền của Payment) đã gần chạm giới hạn: muốn tăng tải cần thêm tiến trình
  FDS hoặc mô hình nhỏ hơn. Payment chờ tối đa 2 giây.
- **Mô hình** nặng 5,0 MB, chỉ được nạp khi mã băm và phiên bản scikit-learn khớp. Ở chế độ `shadow`, thiếu hoặc lỗi mô hình
  không ảnh hưởng giao dịch.
- **Mọi lần chấm** được lưu vào bảng `risk_evaluations` của Payment (đầu vào, quyết định, điểm shadow).

**Cái giá khi bật `model`** (`serving_tradeoff.csv`, tập chọn, seed 42, ngưỡng HIGH đang đóng gói):

| Nhóm giao dịch | Báo nhầm: bộ luật | Báo nhầm: mô hình | Bắt được: bộ luật | Bắt được: mô hình |
|---|---|---|---|---|
| Tất cả | 0,05% | 0,5% | 22% | 91% |
| Từ 5 triệu | 3,0% | 18,5% | 32% | 97% |
| Từ 5 triệu, người nhận mới | 8,3% | **57,4%** | 42% | 98% |

- Bật `model` với ngưỡng này sẽ tăng số lần bắt nhập lại mật khẩu từ 1,8 lên 10,3 trên 1.000 giao dịch, và hơn một nửa khoản
  lớn bình thường gửi người nhận mới sẽ bị hỏi thêm.
- **Nếu giữ đúng mức báo nhầm hiện nay của bộ luật (0,05%), mô hình vẫn bắt được 71% so với 22%.** Trước khi bật `model` nên cân
  nhắc nâng ngưỡng; việc đó cần chọn trên dữ liệu chọn, không phải trên tập kiểm tra.
- Số liệu tập chọn của seed 42 hơi lạc quan, vì ngưỡng và tham số được chọn trên chính tập này.

## Hạn chế

- Dữ liệu là mô phỏng: người viết bộ sinh cũng là người viết bộ luật và chọn feature. Kết quả **không** suy ra được hiệu quả trên
  gian lận thật.
- Nhãn trong mô phỏng có ngay và gần như đầy đủ; thực tế nhãn đến chậm và thiếu. Riêng S4, các khoản *chuyển vào* tài khoản trung
  gian cố ý được gắn nhãn bình thường (như lừa đảo chưa bị báo), nên mô hình cảnh báo chúng thì bị tính là báo nhầm.
- Tài khoản demo và E2E luôn mới tạo, nên mô hình thường chấm chúng rất cao. Trong demo S1, S6 mọi khoản đều HIGH theo mô hình;
  không dùng demo để đánh giá độ chính xác.
- Mã `VERSION` của mô hình tăng thủ công; chưa có quy trình học lại tự động.

## Kiểm chứng

Ngày 25/12/2026: test FDS 36/36; test thực nghiệm 57 qua, 1 bỏ qua (so hai bản `parity_cases.json`, cần thư mục `backend/`, chạy
trong CI); test Payment 42/42; E2E có kịch bản FDS ngừng: 113/113 check.

## Chạy lại

Xem `experiments/README.md`.
