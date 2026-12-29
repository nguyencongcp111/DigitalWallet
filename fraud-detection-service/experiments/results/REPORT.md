# Báo cáo thực nghiệm mô hình phát hiện giao dịch bất thường

Thiết kế: `docs/superpowers/specs/2026-12-25-fds-model-experiments-design.md`. Mọi con số lấy từ các file CSV/JSON được dẫn
bên cạnh, nằm trong `results/wallet/` và `results/paysim/`.

## Tóm tắt

- Trên dữ liệu ví mô phỏng, **Random Forest thắng bộ luật** theo tiêu chí chốt trước: ở mức báo nhầm 0,5%, bắt được 80,2%
  giao dịch gian lận so với 40,5%.
- Lợi thế đó **giảm mạnh với kiểu gian lận chưa từng học**, và ở hai kiểu (S4, S7) bộ luật còn tốt hơn.
- Ngưỡng cảnh báo đã được chọn lại (29/12/2026): ở mức làm phiền tương đương bộ luật, mô hình bắt được 57% so với 19% trên tập
  chọn, nhưng vẫn **bỏ sót gần hết** một số kiểu gian lận chưa từng học.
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

## Chọn ngưỡng HIGH (29/12/2026)

Bản đóng gói đầu tiên (1.0.0) đặt HIGH ở mức báo nhầm 0,5% và hỏi thêm mật khẩu quá nhiều. Bản 1.1.0 dùng **cùng mô hình**, chỉ đổi
ngưỡng HIGH. Quy tắc được commit trước khi chạy (`4053c1a`, `experiments/threshold.py`): trong 7 mức từ 0,05% đến 0,5%, lấy mức cao
nhất mà khoản bình thường từ 5 triệu gửi người nhận mới không bị hỏi nhiều hơn bộ luật. Chỉ dùng tập chọn, trung bình 5 seed; ngưỡng
đặt trên một nửa số tài khoản và đo trên nửa còn lại (`threshold_tradeoff.csv`).

| | Bộ luật | Mô hình, 0,5% (cũ) | Mô hình, 0,1% | **Mô hình, 0,05% (chọn)** |
|---|---|---|---|---|
| Báo nhầm, tất cả | 0,06% | 0,50% | 0,10% | 0,05% |
| Báo nhầm, từ 5 triệu | 3,3% | 19,8% | 4,8% | 2,7% |
| Báo nhầm, từ 5 triệu gửi người nhận mới | 9,0% | 62,8% | 15,5% | **8,6%** |
| Bắt được, tất cả | 19% | 80% | 63% | **57%** |
| Cảnh báo HIGH trên 1.000 giao dịch | 1,9 | 10,4 | 5,2 | 4,3 |

- Ở mức làm phiền tương đương bộ luật, mô hình bắt được **gấp khoảng ba lần**. Đổi lại, nó bỏ sót nhiều hơn so với ngưỡng cũ.
- Bắt được theo seed dao động từ 48% đến 70%; seed 42 (mô hình đóng gói) là seed tốt nhất. Mỗi ngưỡng dựa trên rất ít khoản báo
  nhầm (khoảng 25 trên 48.000), nên mức báo nhầm thật có thể lệch. Ở seed 45, nhóm trên bị hỏi nhiều hơn bộ luật một chút
  (9,0% so với 8,4%).
- 0,05% là mức thấp nhất được thử.

**Kiểu gian lận chưa từng học, ở ngưỡng mới** (`threshold_unseen.csv`, tập chọn, trung bình 5 seed):

| | S1 | S2 | S3 | S4 | S5 | S6 | S7 |
|---|---|---|---|---|---|---|---|
| Bộ luật | 11% | 0% | 2% | **49%** | **30%** | 0% | **34%** |
| Mô hình | 42% | 1% | 3% | 33% | **0%** | 17% | 7% |

Đây là lý do chính để **chưa thay bộ luật bằng mô hình**: gặp kiểu gian lận mới, mô hình ở ngưỡng này kém rõ ở S4, S5, S7. Phương án
kết hợp hai bên được đo ở mục sau.

Tập kiểm tra không được mở lại. Các kết quả RQ2 và RQ3 ở trên vẫn là so sánh tại mức báo nhầm 0,5%, không phải hiệu quả ở ngưỡng
mới. Tham số mô hình đã được chọn trên tập chọn của seed 42, nên số liệu ở mục này vẫn hơi lạc quan.

## Kết hợp bộ luật và mô hình (29/12/2026)

Phương án: HIGH khi bộ luật **hoặc** mô hình báo HIGH. Kết hợp chỉ có thể thêm cảnh báo, nên nó được so với mô hình chạy một mình ở
ngưỡng nới ra cho **báo nhầm bằng nhau**. Tiêu chí commit trước khi chạy (`bbe4a96`, `experiments/combined.py`): đáng dùng khi bắt
được nhiều hơn ở gian lận chưa từng học và kém không quá 2 điểm ở gian lận đã học. Chỉ dùng tập chọn, trung bình 5 seed
(`combined.csv`, `combined_unseen.csv`); mô hình ở ngưỡng đang đóng gói (0,05%).

| | Bộ luật | Mô hình | **Kết hợp** | Mô hình, báo nhầm bằng kết hợp |
|---|---|---|---|---|
| Báo nhầm, tất cả | 0,06% | 0,05% | 0,10% | 0,10% |
| Báo nhầm, từ 5 triệu gửi người nhận mới | 9,0% | 8,6% | 14,8% | 15,3% |
| Cảnh báo HIGH trên 1.000 giao dịch | 1,9 | 4,3 | 4,9 | 5,2 |
| Bắt được, gian lận đã học | 19% | 57% | 58,6% | **63,3%** |
| Bắt được, gian lận chưa học (trung bình 7 kiểu) | 18% | 15% | **30,8%** | 20,9% |

- **Không đạt tiêu chí** ở cả bốn mức đã thử (0,01%; 0,02%; 0,05%; 0,1%): luôn thắng ở gian lận chưa học, nhưng kém 4,7 điểm ở
  gian lận đã học. Mức 0,1% trượt sát nút (kém 2,1 điểm). Ở mức đang
  đóng gói, cả hai chiều này đúng ở cả 5 seed.
- Kết hợp giống một khoản bảo hiểm: thêm khoảng 10 điểm với gian lận mới, đổi lấy gần 5 điểm với gian lận quen thuộc. Phần được
  thêm nằm ở S4 (75% so với 46%), S5 (30% so với 4%) và S7 (39% so với 9%); ở S1, S2, S3, S6 mô hình nới ngưỡng tốt hơn.
- Khoản lớn bình thường gửi người nhận mới bị hỏi nhiều hơn hiện nay: 14,8% so với 9,0%.
- Bộ luật và bộ mô phỏng do cùng một người viết, nên lợi thế của bộ luật ở kiểu gian lận "mới" có thể cao hơn thực tế.
- Hệ thống giữ `shadow`; phương án kết hợp chưa được cài vào FDS.

## Hạn chế

- Dữ liệu là mô phỏng: người viết bộ sinh cũng là người viết bộ luật và chọn feature. Kết quả **không** suy ra được hiệu quả trên
  gian lận thật.
- Nhãn trong mô phỏng có ngay và gần như đầy đủ; thực tế nhãn đến chậm và thiếu. Riêng S4, các khoản *chuyển vào* tài khoản trung
  gian cố ý được gắn nhãn bình thường (như lừa đảo chưa bị báo), nên mô hình cảnh báo chúng thì bị tính là báo nhầm.
- Tài khoản demo và E2E luôn mới tạo, nên mô hình thường chấm chúng rất cao. Trong demo S1, S6 (bản 1.1.0) mô hình xếp HIGH 6/8 khoản;
  không dùng demo để đánh giá độ chính xác.
- Mã `VERSION` của mô hình tăng thủ công; chưa có quy trình học lại tự động.

## Kiểm chứng

Ngày 25/12/2026: test FDS 36/36; test thực nghiệm 57 qua, 1 bỏ qua (so hai bản `parity_cases.json`, cần thư mục `backend/`, chạy
trong CI); test Payment 42/42; E2E có kịch bản FDS ngừng: 113/113 check.

Ngày 29/12/2026, sau khi đổi ngưỡng: test FDS 36/36; test thực nghiệm 65 qua, 1 bỏ qua; E2E có kịch bản FDS ngừng: 113/113.
Không chạy lại test Payment vì mã Java không đổi. Độ trễ không đo lại vì file mô hình không đổi.

## Chạy lại

Xem `experiments/README.md`.
