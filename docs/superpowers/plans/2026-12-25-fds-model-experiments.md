# FDS Model Experiments Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** So sánh luật, Isolation Forest, Random Forest, XGBoost trên PaySim và dữ liệu ví tự sinh, rồi đưa mô hình tốt nhất vào FDS theo ba chế độ `rules | shadow | model`.

**Architecture:** Mã thực nghiệm nằm trong `fraud-detection-service/experiments/`, chạy offline trong Docker. Phần dùng chung giữa học và chạy thật (vector feature, quy đổi điểm, nạp mô hình) nằm trong `app/models/` để image FDS không phụ thuộc `experiments/`. Payment lưu đầu vào và kết quả chấm vào bảng `risk_evaluations`.

**Tech Stack:** Python 3.12, pandas, scikit-learn, xgboost, FastAPI; Java 21, Spring Boot 3.4, PostgreSQL, Flyway.

**Spec:** `docs/superpowers/specs/2026-12-25-fds-model-experiments-design.md`

## Global Constraints

- Phiên bản ghim: `numpy==2.1.3 pandas==2.2.3 scikit-learn==1.5.2 xgboost-cpu==2.1.3 joblib==1.4.2 matplotlib==3.9.3 pyarrow==18.1.0 PyYAML==6.0.2`. FDS lúc chạy dùng đúng các phiên bản này.
- Không commit dataset, dữ liệu sinh ra, `.env`. Chỉ một file mô hình được commit, dưới 10 MB.
- Chỉ huấn luyện trên `TRANSFER`; `DEPOSIT` luôn dùng luật.
- Múi giờ feature: `Asia/Ho_Chi_Minh`. Ngưỡng của Payment giữ nguyên 0.40 / 0.70.
- 5 seed: `[42, 43, 44, 45, 46]`; seed chính 42. Chia ngày: 1–30 lịch sử, 31–120 học, 121–150 chọn, 151–180 kiểm tra.
- Tập kiểm tra chỉ được đọc khi có cờ `--final`.
- Mã, comment tiếng Anh; báo cáo và thông báo cho người dùng tiếng Việt.
- Commit cục bộ sau mỗi task trên nhánh `feature/fds-experiments`; **không push** khi chưa được yêu cầu. `docs/private/` không được đụng tới hay commit; luôn `git add` theo đường dẫn.

## Review Focus

1. Giao dịch đầu tiên của người dùng (chưa có lịch sử): mọi feature lịch sử là null, vẫn ra điểm hữu hạn trong [0, 1] (Task 8).
2. Số dư bằng 0 hoặc null: không chia cho 0, không NaN lọt vào phản hồi (Task 8).
3. Hai giao dịch cùng dấu thời gian: giao dịch này không được tính là lịch sử của giao dịch kia (Task 3).
4. Số tiền lớn hơn mọi mẫu đã học (50.000.000): điểm vẫn trong [0, 1] (Task 8).
5. File mô hình được tạo bằng phiên bản scikit-learn khác: từ chối nạp với thông báo rõ, không đoán bừa (Task 8).

## File Structure

| Đường dẫn (trong `fraud-detection-service/`) | Trách nhiệm |
|---|---|
| `experiments/compose.yaml`, `experiments/Dockerfile`, `requirements-ml.txt` | Môi trường chạy thực nghiệm |
| `experiments/simulator/{config.yaml,config.py,normal.py,fraud.py,run.py}` | Sinh dữ liệu ví |
| `experiments/features/wallet.py`, `parity_cases.json` | F0/F1 theo định nghĩa của Payment |
| `experiments/evaluation.py`, `experiments/model_zoo.py` | Chỉ số, bootstrap; huấn luyện, chỉnh tham số |
| `experiments/wallet/run.py`, `experiments/paysim/{features.py,run.py}` | Hai bộ thực nghiệm |
| `experiments/export.py`, `experiments/tests/` | Đóng gói mô hình; test của thực nghiệm |
| `app/models/{vector.py,calibration.py,wallet_model.py}` | Dùng chung cho học và chạy thật |

Lệnh chạy thực nghiệm, gọi từ `fraud-detection-service/`, viết tắt là **`ML <cmd>`**:
`docker compose -f experiments/compose.yaml run --rm ml <cmd>`

---

### Task 1: Môi trường thực nghiệm và hành vi bình thường

**Files:**
- Create: `requirements-ml.txt`, `experiments/Dockerfile`, `experiments/compose.yaml`, `experiments/__init__.py`, `pytest.ini` (`testpaths = tests`)
- Create: `experiments/simulator/{__init__,config,normal,run}.py`, `experiments/simulator/config.yaml`
- Modify: `.github/workflows/fds-ci.yml` (job riêng cài `requirements-ml.txt` + `requirements-dev.txt`, chạy `python -m pytest experiments/tests -q`)
- Test: `experiments/tests/test_simulator_normal.py`

**Interfaces — Produces:**
- `load_config(path: Path | None = None) -> SimConfig` (dataclass; trường `users=2000, days=180, start="2026-01-01", fraud_rate=0.005, personas: dict, fraud: dict, shift: float = 0.0`)
- `simulate(cfg: SimConfig, seed: int) -> SimResult(users: DataFrame, transactions: DataFrame)`
- `users`: `account_id, persona, created_at`
- `transactions` (đã sắp theo `created_at, tx_id`): `tx_id, created_at (UTC), type, sender_id, receiver_id, amount, fee, status, balance_before, is_fraud, scenario`. Với `DEPOSIT`: `sender_id == receiver_id`, `balance_before` là số dư ví nhận.

- [ ] **Step 1: Viết test**

```python
CFG = replace(load_config(), users=200, days=60, fraud_rate=0.0)

def test_same_seed_same_data():
    assert_frame_equal(simulate(CFG, 1).transactions, simulate(CFG, 1).transactions)
    assert not simulate(CFG, 1).transactions.equals(simulate(CFG, 2).transactions)

def test_balances_never_negative_and_consistent():
    tx = simulate(CFG, 1).transactions
    # replay COMPLETED rows: balance_before matches the replayed balance and never drops below 0
    assert replay_balances_ok(tx)

def test_amounts_follow_wallet_limits():
    tx = simulate(CFG, 1).transactions
    t = tx[tx.type == "TRANSFER"]; d = tx[tx.type == "DEPOSIT"]
    assert t.amount.between(1_000, 50_000_000).all() and d.amount.between(10_000, 100_000_000).all()
    assert (tx.amount % 1 == 0).all()

def test_all_personas_and_hard_negatives_present():
    r = simulate(CFG, 1); t = r.transactions[r.transactions.type == "TRANSFER"]
    assert set(r.users.persona) == {"student", "office", "shop", "light"}
    assert ((t.amount >= 5_000_000)).any()                            # rent to someone new
    assert ((t.balance_before > 0) & (t.amount / t.balance_before >= .9)).any()   # month-end drain
    assert t.created_at.dt.tz_convert("Asia/Ho_Chi_Minh").dt.hour.isin(range(0, 5)).any()
```

`replay_balances_ok(tx) -> bool` là helper trong file test.

- [ ] **Step 2:** `ML python -m pytest experiments/tests/test_simulator_normal.py -q` → FAIL (chưa có module).
- [ ] **Step 3: Cài đặt.** Sinh lịch sự kiện theo từng nhóm người dùng, gộp và sắp theo thời gian, rồi duyệt tuần tự để áp số dư; giao dịch chuyển không đủ số dư thì bỏ. Tạo tài khoản rải đều: 70% có trước ngày 1 (tuổi 30–720 ngày), 30% mở trong kỳ. Hành vi gây nhiễu bắt buộc: tiền nhà cho người mới, mua đêm khuya, chia tiền nhóm (3–6 giao dịch trong 1 giờ), cửa hàng nhận nhiều người, rút gần cạn cuối tháng. `run.py --seed N --out datasets/wallet/seed-N/` ghi hai file parquet.
- [ ] **Step 4:** Chạy lại Step 2 → PASS. `cd fraud-detection-service && python -m pytest -q` trong container Python 3.12 với `requirements-dev.txt` → 8 test cũ vẫn PASS.
- [ ] **Step 5:** Commit `Add wallet simulator: normal behaviour and ML environment`.

### Task 2: Bảy kiểu gian lận

**Files:** Create `experiments/simulator/fraud.py`; Modify `normal.py`/`run.py` để trộn sự kiện, `config.yaml`; Test `experiments/tests/test_simulator_fraud.py`

**Interfaces — Consumes:** `SimConfig`, `simulate`. **Produces:** `SCENARIOS = ("S1",…,"S7")`; `simulate` điền `is_fraud`, `scenario`; `shift=0.3` tạo tập lệch phân bố (số tiền và nhịp nhân hệ số trong `[0.7, 1.3]` theo từng người dùng).

- [ ] **Step 1: Viết test** (config `users=600, days=180, fraud_rate=0.005`, seed 1; `t` là các dòng `TRANSFER`)

```python
def test_rate_and_every_scenario_present():
    assert 0.003 <= t.is_fraud.mean() <= 0.007
    assert set(t[t.is_fraud].scenario) == set(SCENARIOS)
    assert (tx[~tx.is_fraud].scenario == "").all() and not tx[tx.type == "DEPOSIT"].is_fraud.any()

def test_every_scenario_in_train_val_and_test_windows():
    for lo, hi in ((31, 120), (121, 150), (151, 180)):
        assert set(t[t.is_fraud & day(t).between(lo, hi)].scenario) == set(SCENARIOS)

def test_evasive_scenarios_mostly_avoid_high_rule_level():
    # S2, S3, S6 are designed to evade: fewer than 30% reach the rule HIGH threshold (0.70)
    assert (rule_scores(t[t.scenario.isin(["S2", "S3", "S6"])]) >= 0.70).mean() < 0.30

def test_mule_and_dormant_behaviour():
    assert mule_receives_from_at_least_3_senders_before_forwarding(tx)   # S4
    assert dormant_gap_days(tx).min() >= 60                              # S7
```

- [ ] **Step 2:** Chạy → FAIL. `rule_scores` dùng feature của Task 3; ở task này đánh dấu test đó `skip(reason="needs Task 3")` và bỏ `skip` trong Task 3.
- [ ] **Step 3: Cài đặt** mỗi kiểu một hàm `s1_drain_fast(rng, cfg, world) -> list[Event]`, … theo bảng 5.1 của spec. Nhãn gắn ở giao dịch chuyển do kẻ gian (hoặc nạn nhân bị lừa ở S3) thực hiện; ở S4 là các khoản tài khoản trung gian chuyển đi. Số chuỗi mỗi kiểu xấp xỉ bằng nhau, chia đều theo ba khoảng thời gian.
- [ ] **Step 4:** PASS (1 test skip). **Step 5:** Commit `Add seven fraud scenarios to the simulator`.

### Task 3: Feature F0/F1 khớp với Payment

**Files:**
- Create: `experiments/features/{__init__,wallet}.py`, `experiments/features/parity_cases.json`, bản sao `backend/payment-service/src/test/resources/parity_cases.json`
- Modify: `RiskService.java` (tách `features(Transaction tx, Instant now)` package-private), `backend/payment-service/pom.xml` (H2, scope test)
- Test: `experiments/tests/test_wallet_features.py`, `backend/payment-service/src/test/java/com/digitalwallet/payment/service/FeatureParityTest.java`

**Interfaces — Produces:** `F0`, `F1: tuple[str, ...]`; `build_features(tx: DataFrame, users: DataFrame) -> DataFrame` (một dòng cho mỗi `TRANSFER`, index `tx_id`):

| Tên | Định nghĩa |
|---|---|
| `amount`, `fee`, `senderBalance` | từ giao dịch; `senderBalance = balance_before` |
| `newRecipient` | chưa có `TRANSFER` `COMPLETED` nào trước đó giữa cặp này |
| `txCountLastHour` | số giao dịch **mọi loại, mọi trạng thái** của người gửi tạo trong 1 giờ, trừ chính nó |
| `amountLast24h` | tổng `TRANSFER` `COMPLETED`/`PROCESSING` của người gửi trong 24 giờ |
| `hourOfDay`, `accountAgeDays` | giờ Việt Nam; số ngày tròn |
| `amountToAvg30d` (F1) | `amount` / trung bình `TRANSFER` `COMPLETED` 30 ngày của người gửi; null nếu chưa có |
| `distinctRecipients24h` (F1) | số người nhận khác nhau của `TRANSFER` `COMPLETED` trong 24 giờ |
| `distinctSendersToReceiver24h` (F1) | số người gửi khác nhau tới người nhận, `TRANSFER` `COMPLETED`, 24 giờ |
| `minutesSinceLastDeposit` (F1) | phút từ `DEPOSIT` `COMPLETED` gần nhất của người gửi; null nếu chưa có |

- [ ] **Step 1: Viết test Python.** `parity_cases.json` có 8 tình huống tính tay `{name, users, transactions, target, expected}`: giao dịch đầu tiên; người nhận cũ; người nhận chỉ có giao dịch `FAILED` trước đó; đúng 60 phút và 60 phút + 1 giây; nạp tiền có trong `txCountLastHour`; `PROCESSING` có trong `amountLast24h`; 23:30 UTC đổi sang giờ Việt Nam; hai giao dịch cùng dấu thời gian.

```python
@pytest.mark.parametrize("case", CASES, ids=lambda c: c["name"])
def test_matches_hand_computed_values(case):
    assert row(build_features(*frames(case)), case["target"]) == pytest.approx(case["expected"], nan_ok=True)

def test_no_future_leakage():
    # dropping every row after T must not change features at or before T
    assert_frame_equal(build_features(tx, users).loc[ids_until_T], build_features(tx[tx.created_at <= T], users).loc[ids_until_T])

def test_java_copy_is_identical():
    assert PY_CASES.read_bytes().replace(b"\r\n", b"\n") == JAVA_CASES.read_bytes().replace(b"\r\n", b"\n")
```
`test_java_copy_is_identical` skip khi không thấy thư mục `backend/` (trong container); CI chạy trên runner nên có.

Cùng dấu thời gian: lịch sử chỉ gồm giao dịch có `created_at` **nhỏ hơn hẳn**.

- [ ] **Step 2:** FAIL → **Step 3:** cài đặt (cửa sổ theo từng người gửi, không dùng vòng lặp O(n²)); bỏ `skip` ở Task 2. Yêu cầu: 360.000 giao dịch dưới 5 phút. → PASS.
- [ ] **Step 4: Test Java** `FeatureParityTest`: `@DataJpaTest` với H2 (`spring.flyway.enabled=false`, `ddl-auto=create-drop`; đặt giá trị giả 40 ký tự cho `INTERNAL_TOKEN`, `FDS_TOKEN`, `BPS_TOKEN`), chèn giao dịch của từng case bằng `JdbcTemplate`, giả lập `AuthClient`/`WalletClient`, gọi `features(tx, now)`, so với 8 trường **F0** của `expected`.
- [ ] **Step 5:** `mvn -B -q -Dtest=FeatureParityTest test` trong container Maven → 8 case PASS. Nếu truy vấn hiện tại tính cả giao dịch cùng dấu thời gian, sửa Python theo **Payment** và cập nhật case; Payment là chuẩn.
- [ ] **Step 6:** Chạy toàn bộ test Payment → PASS. Commit `Add wallet features with Payment parity tests`.

### Task 4: Chỉ số và mô hình

**Files:** Create `experiments/evaluation.py`, `experiments/model_zoo.py`; Test `experiments/tests/test_evaluation.py`, `test_model_zoo.py`

**Interfaces — Produces:**
- `pr_auc(y, s) -> float`; `recall_at_fpr(y, s, fpr: float) -> float` (nội suy tuyến tính trên ROC, nên dùng được cho điểm rời rạc của luật); `threshold_at_fpr(y, s, fpr) -> float`
- `operating_point(y, s, amount, threshold) -> dict` khoá `recall, fpr, precision, f1, alerts_per_1000, amount_recall`
- `paired_bootstrap(y, a, b, groups, stat, n=1000, seed=0) -> tuple[float, float, float]` (chênh `stat(a) - stat(b)`, cận dưới, cận trên 95%; lấy mẫu lại theo `groups`)
- `MODEL_NAMES = ("rules", "iforest", "rf", "xgb")`; `fit_model(name, X, y, params: dict, seed) -> Fitted`; `Fitted.score(X) -> ndarray` (cao = đáng ngờ); `search(name, Xtr, ytr, Xval, yval, seed, n_iter=30) -> tuple[Fitted, DataFrame]` chọn theo `pr_auc`
- `rule_scores(features: DataFrame) -> ndarray` gọi `app.models.rule_based.score`

- [ ] **Step 1: Viết test**

```python
def test_recall_at_fpr_known_case():
    y = [0]*100 + [1]*10; s = list(range(100)) + [98.5]*4 + [200]*6
    assert recall_at_fpr(y, s, 0.0) == pytest.approx(0.6)
    assert recall_at_fpr(y, s, 0.01) == pytest.approx(1.0)

def test_discrete_scores_interpolate():
    assert recall_at_fpr([0, 0, 1, 1], [0, 1, 0, 1], 0.25) == pytest.approx(0.25)

def test_bootstrap_detects_real_and_no_difference():
    assert paired_bootstrap(y, good, noise, groups, pr_auc)[1] > 0
    d, lo, hi = paired_bootstrap(y, noise, noise, groups, pr_auc); assert d == lo == hi == 0

@pytest.mark.parametrize("name", MODEL_NAMES)
def test_models_handle_missing_values_and_are_reproducible(name): ...
    # X with NaN history features: finite scores; same seed -> identical scores

def test_iforest_never_sees_labels():
    assert_array_equal(fit_model("iforest", X, y, {}, 1).score(X), fit_model("iforest", X, 1 - y, {}, 1).score(X))
```

- [ ] **Step 2:** FAIL → **Step 3:** cài đặt. Điền giá trị thiếu bằng trung vị tập học trong pipeline. RF: `class_weight="balanced_subsample"`; XGBoost: `scale_pos_weight`. Isolation Forest học trên toàn bộ dữ liệu học, bỏ nhãn. → PASS.
- [ ] **Step 4:** Commit `Add evaluation metrics and model zoo`.

### Task 5: Chương trình thực nghiệm dữ liệu ví

**Files:** Create `experiments/wallet/{__init__,run}.py`; Test `experiments/tests/test_wallet_run.py`

**Interfaces — Produces:**
- `python -m experiments.wallet.run check | freeze | tune | final [--seeds 42,…] [--small]`
- `experiments/simulator/config.lock.json` (sha256 của `config.yaml`, `config.py`, `normal.py`, `fraud.py`)
- `experiments/results/wallet/`: `separability.csv, tuning.csv, validation.csv, test.csv, drift.csv, unseen_scenarios.csv, latency.csv, decision.json, *.png`
- `decision.json`: `{"feature_set", "candidate", "params", "beats_rules": bool, "recall_diff": [d, lo, hi], "seed_diffs": [...], "latency_p95_ms": null, "adopted": null}`

- [ ] **Step 1: Viết test** (với `--small`: 300 người dùng, 180 ngày, 2 seed, `n_iter=2`)

```python
def test_final_refused_without_freeze_or_after_config_change(): ...   # SystemExit, message names config.lock.json
def test_tune_never_touches_test_window(): ...                         # rows of day >= 151 passed to any fit/score raise
def test_final_twice_is_refused(): ...                                 # results exist -> SystemExit unless --rerun-reason TEXT, reason is logged
def test_feature_set_rule():
    assert choose_feature_set(f0=0.60, f1=0.619) == "F0"
    assert choose_feature_set(f0=0.60, f1=0.620) == "F1"
def test_beats_rules_needs_ci_and_all_seeds():
    assert beats_rules((0.1, 0.02, 0.2), [0.1, 0.1]) is True
    assert beats_rules((0.1, -0.01, 0.2), [0.1, 0.1]) is False
    assert beats_rules((0.1, 0.02, 0.2), [0.1, -0.1]) is False
def test_unseen_run_removes_scenario_from_training(): ...              # no row of S_k in train or validation
```

- [ ] **Step 2:** FAIL → **Step 3:** cài đặt:
  - `check`: PR-AUC của từng feature đơn lẻ; cảnh báo khi feature nào đạt > 0,80.
  - `tune`: `search` trên seed 42 cho F0 và F1; với 5 seed giữ tham số đã chọn. Bộ feature chọn theo mức tăng PR-AUC trung bình của ứng viên tốt nhất ≥ 0,02. Ứng viên là mô hình **không phải luật** có PR-AUC trung bình cao nhất trên tập chọn.
  - `final`: tập kiểm tra, tập lệch ±30%, và bảy lần bỏ từng kiểu gian lận (tham số giữ nguyên, 5 seed). Tiêu chí thắng: ở báo nhầm 0,5%, `paired_bootstrap` theo tài khoản trên seed 42 có cận dưới > 0 **và** chênh Recall > 0 ở cả 5 seed.
  - Ngưỡng vận hành lấy từ tập chọn; bảng ghi cả tỉ lệ báo nhầm thực tế trên tập kiểm tra.
- [ ] **Step 4:** PASS. Commit `Add wallet experiment runner with frozen config guard`.

### Task 6: Chạy thực nghiệm dữ liệu ví

**Files:** Create `experiments/results/wallet/*`, `experiments/simulator/config.lock.json`; có thể sửa `experiments/simulator/config.yaml` **trước** khi đóng băng.

- [ ] **Step 1:** Sinh 5 seed, chạy `check`. Feature nào đơn lẻ đạt PR-AUC > 0,80 thì thêm trường hợp bình thường gây nhiễu, chạy lại; ghi mỗi lần chỉnh và lý do vào `results/wallet/NOTES.md`.
- [ ] **Step 2:** `freeze`, commit riêng `Freeze simulator configuration` (đây là bằng chứng cấu hình có trước huấn luyện).
- [ ] **Step 3:** `tune`, commit kết quả tập chọn.
- [ ] **Step 4:** `final` đúng một lần. Kiểm tra: `test.csv` có đủ 4 mô hình × 5 seed; `unseen_scenarios.csv` đủ 7 kiểu; `decision.json` điền `beats_rules`.
- [ ] **Step 5:** Commit `Add wallet experiment results`. **Dừng, báo kết quả cho người dùng**, kể cả khi luật thắng, trước khi làm tiếp.

### Task 7: Thực nghiệm PaySim

**Files:** Create `experiments/paysim/{__init__,features,run}.py`, `experiments/results/paysim/*`; Test `experiments/tests/test_paysim.py`; Modify `datasets/README.md`

**Interfaces — Consumes:** `evaluation`, `model_zoo.search`. **Produces:** `audit(df) -> dict`; `build(df, feature_set: "P0"|"P1"|"P2") -> DataFrame`; `split_by_step(df) -> (train, val, test)`; `reduced_rule(X) -> ndarray`; `python -m experiments.paysim.run [--sample N]`.

- [ ] **Step 1: Viết test** trên khung 30 dòng tự tạo đúng cột PaySim

```python
def test_only_transfer_and_cash_out_and_no_identifiers():
    X = build(df, "P2")
    assert not {"nameOrig", "nameDest", "isFlaggedFraud", "isFraud"} & set(X.columns)
def test_feature_sets_are_nested():
    assert set(build(df, "P0")) < set(build(df, "P1")) < set(build(df, "P2"))
    assert "newbalanceOrig" not in build(df, "P1")
def test_split_is_by_time():
    tr, va, te = split_by_step(df); assert tr.step.max() < va.step.min() and va.step.max() < te.step.min()
def test_audit_reports_sender_repetition():
    assert audit(df)["nameOrig_repeat_share"] == pytest.approx(expected)
def test_missing_file_message(): ...    # SystemExit naming datasets/paysim.csv and datasets/README.md
```

- [ ] **Step 2:** FAIL → **Step 3:** cài đặt; tập học lấy mẫu tối đa 1.000.000 dòng theo thời gian, luôn đánh giá trên toàn bộ phần kiểm tra; mỗi bộ P0/P1/P2 ghi PR-AUC kèm khoảng tin cậy bootstrap theo giao dịch. → PASS, commit.
- [ ] **Step 4:** Người dùng đặt `datasets/paysim.csv`. Chưa có file thì **bỏ qua step này, báo rõ, làm tiếp Task 8**.
- [ ] **Step 5:** Chạy, ghi `audit.json`, `results.csv`, hình P0 → P1 → P2; commit `Add PaySim experiment results`.

### Task 8: Mô hình chạy được trong FDS

**Files:** Create `app/models/{vector,calibration,wallet_model}.py`, `experiments/export.py`; Modify `requirements.txt`, `Dockerfile` (`COPY artifacts ./artifacts`), `.gitignore`, `app/schemas/evaluation.py`; Test `tests/test_wallet_model.py`

**Interfaces — Produces:**
- `to_vector(req: EvaluationRequest, names: Sequence[str]) -> list[float]` (null → `nan`); thêm hai feature suy ra `amountToBalance` (0 hoặc null ⇒ `nan`) và `balanceMissing`
- `Calibrator(t_medium: float, t_high: float).apply(raw: float) -> float`: tăng đơn điệu, từng đoạn, trong [0, 1]
- `WalletModel.load(directory: Path) -> WalletModel`; `.score(req) -> tuple[float, list[str]]`; `.name`, `.version`
- `ModelLoadError(RuntimeError)`
- `python -m experiments.export` đọc `decision.json`, học lại trên ngày 31–120 của seed 42, ghi `artifacts/wallet-model.joblib` và `artifacts/metadata.json` (`name, version, features, medians, t_medium, t_high, sklearn, xgboost, commit, sha256`)

`experiments/` import `to_vector`/tên feature từ `app` để học và chạy dùng cùng một mã. `EvaluationRequest` nhận thêm bốn trường F1 tuỳ chọn, mặc định `None`.

- [ ] **Step 1: Viết test** (mô hình giả nhỏ tạo trong fixture, không cần file thật)

```python
def test_calibrator_hits_payment_thresholds():
    c = Calibrator(0.02, 0.30)
    assert c.apply(0.02) == pytest.approx(0.40) and c.apply(0.30) == pytest.approx(0.70)
    xs = [c.apply(x) for x in np.linspace(-1, 2, 500)]
    assert xs == sorted(xs) and 0 <= min(xs) and max(xs) <= 1

@pytest.mark.parametrize("change", [{}, {"senderBalance": 0}, {"senderBalance": None}, {"amount": 50_000_000},
                                    {"accountAgeDays": 0, "newRecipient": True}])
def test_score_is_finite_and_bounded(model, change):
    s, reasons = model.score(EvaluationRequest(**payload(**change)))
    assert 0 <= s <= 1 and math.isfinite(s) and len(reasons) <= 3

def test_reasons_name_the_driving_feature(model): ...   # model depending only on amount -> reasons == ["ML_AMOUNT"]
def test_tampered_file_refused(): ...                    # sha256 mismatch -> ModelLoadError
def test_other_sklearn_version_refused(): ...            # metadata version differs -> ModelLoadError naming both versions
```

- [ ] **Step 2:** FAIL → **Step 3:** cài đặt. Kiểm tra mã băm và phiên bản **trước** khi gọi `joblib.load`. Lý do: thay lần lượt từng feature bằng trung vị, chấm một lô, lấy tối đa 3 feature làm điểm giảm nhiều nhất và lớn hơn 0; tên dạng `ML_<TÊN_FEATURE>`. `t_high`, `t_medium` là ngưỡng thô ở báo nhầm 0,5% và 2% trên tập chọn; nếu bằng nhau thì tăng `t_high` lên số thực kế tiếp.
- [ ] **Step 4:** PASS. Chạy export thật; thêm `!fraud-detection-service/artifacts/wallet-model.joblib` vào `.gitignore`; kiểm tra file < 10 MB (vượt thì giảm số cây và ghi vào `NOTES.md`, chấm lại trên tập chọn). `requirements.txt` chỉ thêm `xgboost-cpu` khi ứng viên là `xgb`.
- [ ] **Step 5:** Commit `Package the wallet model for the FDS`.

### Task 9: Ba chế độ của FDS

**Files:** Modify `app/core/config.py`, `app/services/evaluator.py`, `app/schemas/evaluation.py`; Test `tests/test_modes.py`

**Interfaces — Consumes:** `WalletModel`. **Produces:** `FDS_MODEL_MODE` ∈ `rules|shadow|model` (mặc định `rules`); `FDS_MODEL_DIR` (mặc định `/srv/artifacts`); trường phản hồi `shadow: {riskScore, riskLevel, modelName, modelVersion, reasons} | None`.

- [ ] **Step 1: Viết test**

```python
def test_rules_mode_response_is_unchanged(): ...            # same score/level/reasons as before, shadow is None
def test_shadow_does_not_change_decision(): ...             # decision == rules; shadow filled for TRANSFER, None for DEPOSIT
def test_shadow_without_artifact_behaves_like_rules(): ...  # starts, logs a warning, shadow None
def test_shadow_scoring_error_is_hidden(): ...              # model.score raises -> 200, shadow None
def test_model_mode_uses_model_for_transfer_and_rules_for_deposit(): ...
def test_model_mode_scoring_error_falls_back(): ...         # rules result + reason "MODEL_ERROR"
def test_model_mode_without_artifact_refuses_to_start(): ...
def test_unknown_mode_refuses_to_start(): ...
```

- [ ] **Step 2:** FAIL → **Step 3:** cài đặt; nạp mô hình một lần lúc khởi động → PASS cùng toàn bộ test FDS cũ.
- [ ] **Step 4:** Commit `Add rules, shadow and model modes to the FDS`.

### Task 10: Payment lưu kết quả chấm

**Files:** Create `backend/payment-service/src/main/resources/db/migration/V4__risk_evaluations.sql`, `.../service/RiskEvaluationRecorder.java`; Modify `FdsClient.java`, `RiskService.java`; Test `RiskEvaluationRecorderTest.java`, `RiskServiceTest.java`

**Interfaces — Produces:** `FdsClient.Shadow(BigDecimal riskScore, String riskLevel, String modelName, String modelVersion, List<String> reasons)`, trường `shadow` ở cuối `EvaluationResponse`; `RiskEvaluationRecorder.record(EvaluationRequest features, RiskAssessment decision, Shadow shadow)`.

Bảng `risk_evaluations`: `evaluation_id UUID PK, transaction_id UUID NOT NULL REFERENCES transactions, features JSONB NOT NULL, evaluation_status, risk_score, risk_level, model, reasons, step_up_required, shadow_score, shadow_level, shadow_model, shadow_reasons, created_at`; index `(transaction_id)`, `(created_at)`. Một giao dịch có thể có nhiều dòng khi reconciler chấm lại.

- [ ] **Step 1:** `git fetch`, kiểm tra `main` chưa có payment `V4`; có rồi thì dùng số kế tiếp.
- [ ] **Step 2: Viết test:** `recordsFeaturesAndDecision`, `recordsFallbackWhenFdsIsDown` (trạng thái `NOT_EVALUATED`), `recorderFailureDoesNotAffectAssessment` (recorder ném lỗi, `assess` vẫn trả kết quả), `shadowNeverChangesTheDecision` (luật `LOW`, shadow `HIGH` ⇒ `stepUpRequired == false`), `featuresContainNoPersonalData` (JSON không có khoá chứa `name`, `email`, `walletNumber`).
- [ ] **Step 3:** FAIL → cài đặt bằng `JdbcTemplate` (không thêm entity để test H2 của Task 3 không vướng JSONB) → PASS; toàn bộ test Payment PASS. Sửa mọi chỗ gọi constructor `EvaluationResponse` trong test cũ.
- [ ] **Step 4: Chỉ khi `decision.json` ghi `"feature_set": "F1"`:** thêm bốn trường F1 vào `EvaluationRequest`, truy vấn tương ứng trong `TransactionRepository`, và mở rộng `FeatureParityTest` sang đủ F1. Nếu là F0 thì ghi "bỏ qua, F0 được chọn" và làm tiếp.
- [ ] **Step 5:** Commit `Record risk evaluations in Payment`.

### Task 11: Tích hợp, độ trễ và demo

**Files:** Modify `infrastructure/compose.yaml` (`FDS_MODEL_MODE: ${FDS_MODEL_MODE:-shadow}`), `.env.example`, `scripts/development/e2e_test.py`; Create `scripts/development/fds_demo.py`

- [ ] **Step 1:** Thêm vào E2E: sau một giao dịch chuyển tiền, `risk_evaluations` (đọc chỉ-đọc qua `docker compose exec postgres`) có đúng một dòng với `features` đủ 8 trường F0 và `shadow_model` khác null; quyết định trùng với bộ luật; giao dịch khi FDS ngừng có dòng `NOT_EVALUATED`.
- [ ] **Step 2:** Build lại stack; `python scripts/development/e2e_test.py --fds-outage` → `ALL … CHECKS PASSED`, không check cũ nào bị bỏ.
- [ ] **Step 3: Đo độ trễ:** `fds_demo.py latency` gửi 1.000 lời gọi tuần tự tới `/api/v1/evaluate` từ trong mạng Docker, ở chế độ `rules` và `model`; ghi p50/p95/p99 vào `latency.csv` và `latency_p95_ms` của `decision.json`. `adopted = beats_rules and latency_p95_ms < 100`.
- [ ] **Step 4: Demo:** `fds_demo.py compare` gửi 20 mẫu tập kiểm tra (10 gian lận trải các kiểu, 10 bình thường dễ nhầm, lấy bằng seed cố định, không chọn tay), in bảng luật so với mô hình. `fds_demo.py live` chạy S1 và S6 qua API thật bằng tài khoản `demo.*@example.test`.
- [ ] **Step 5:** Nếu `adopted` là `false`, mặc định vẫn là `shadow`. Nếu là `true`, **hỏi người dùng** trước khi đổi mặc định sang `model`. Commit `Wire FDS shadow mode, latency check and demo`.

### Task 12: Báo cáo và tài liệu

**Files:** Create `experiments/results/REPORT.md`, `docs/overview/update/Update_<ngày hoàn thành>.md`; Modify `README.md`, `CLAUDE.md`, `experiments/README.md`

- [ ] **Step 1:** `REPORT.md` trả lời RQ1–RQ4 theo thứ tự; mỗi con số dẫn tới file CSV nguồn. Bắt buộc có: tiêu chí thắng đã chốt trước, mã commit đóng băng, kết quả từng kiểu gian lận chưa từng học, tập lệch phân bố, hạn chế (dữ liệu mô phỏng, tài khoản demo luôn mới), và các kết quả **bất lợi**.
- [ ] **Step 2:** Cập nhật bảng quyết định của README, mục "Chưa làm trong V1", `CLAUDE.md` (chế độ FDS, cách chạy thực nghiệm, không sửa cấu hình đã đóng băng), và "Cập nhật Class Diagram cần thực hiện" (`RiskEvaluation`).
- [ ] **Step 3:** Chạy lại toàn bộ: test FDS, test thực nghiệm, test Java của Payment, E2E. Ghi số thật vào báo cáo.
- [ ] **Step 4:** Commit `Document FDS experiment results`.

---

**Phụ thuộc:** 1 → 2 → 3 → 4 → 5 → 6 → 8 → 9 → 10 → 11 → 12. Task 7 chỉ cần Task 4, làm lúc nào cũng được trước Task 12.
**Cắt được khi thiếu thời gian:** Task 7 còn P0 và P2 với `rf`, `xgb`; Task 11 bỏ demo `live`; dừng ở `shadow`.
