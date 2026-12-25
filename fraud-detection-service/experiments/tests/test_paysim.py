import numpy as np
import pandas as pd
import pytest

from experiments.paysim import run
from experiments.paysim.features import audit, build, reduced_rule, split_by_step

rng = np.random.default_rng(0)
N = 30
df = pd.DataFrame({
    "step": np.linspace(1, 740, N).astype(int), "type": (["TRANSFER", "CASH_OUT", "PAYMENT"] * N)[:N],
    "amount": rng.uniform(1e3, 1e6, N), "nameOrig": ["C1", "C1"] + [f"C{i}" for i in range(2, N)],
    "oldbalanceOrg": np.where(np.arange(N) % 5 == 0, 0, 5e5), "newbalanceOrig": rng.uniform(0, 1e5, N),
    "nameDest": [f"C{i % 4}" for i in range(N)], "oldbalanceDest": rng.uniform(0, 1e5, N),
    "newbalanceDest": rng.uniform(0, 1e5, N), "isFraud": 0, "isFlaggedFraud": 0})


def test_only_transfer_and_cash_out_and_no_identifiers():
    x = build(df, "P2")
    assert len(x) == 20
    assert not {"nameOrig", "nameDest", "isFlaggedFraud", "isFraud", "step"} & set(x.columns)


def test_feature_sets_are_nested():
    p0, p1, p2 = (set(build(df, s).columns) for s in ("P0", "P1", "P2"))
    assert p0 < p1 < p2
    assert not {"newbalanceOrig", "oldbalanceDest", "newbalanceDest"} & p1


def test_zero_balance_gives_missing_ratio_not_infinity():
    x = build(df, "P1")
    assert np.isfinite(x.drop(columns="amountToBalance")).all().all()
    assert not np.isinf(x.amountToBalance).any() and x.amountToBalance.isna().any()


def test_split_is_by_time():
    tr, va, te = split_by_step(df)
    assert tr.step.max() < va.step.min() and va.step.max() < te.step.min()
    assert len(tr) + len(va) + len(te) == len(df)


def test_audit_reports_sender_repetition_and_fraud_by_type():
    a = audit(df)
    assert a["rows"] == N and a["nameOrig_repeat_share"] == pytest.approx(2 / N)
    assert a["nameDest_repeat_share"] == 1.0
    assert a["fraud_rate_by_type"] == {"CASH_OUT": 0, "PAYMENT": 0, "TRANSFER": 0}


def test_reduced_rule_uses_only_available_columns():
    assert reduced_rule(build(df, "P0"), 5e5, 9e5).max() <= 0.45      # amount .35 + night .10
    x = build(df, "P1").iloc[[0]].assign(amount=1e6, hourOfDay=2, amountToBalance=1.0)
    assert reduced_rule(x, 5e5, 9e5)[0] == pytest.approx(0.70)


def test_missing_file_message(tmp_path):
    with pytest.raises(SystemExit, match=r"paysim\.csv.*README\.md"):
        run.read(tmp_path / "paysim.csv")


def test_search_uses_a_thinned_sample_and_the_winner_is_refitted_on_all_training_rows(monkeypatch):
    n = 400
    x = pd.DataFrame({"a": rng.uniform(0, 1, n)})
    y = pd.Series((x.a > 0.8).astype(int))
    sizes = []
    original = run.zoo.fit_model
    monkeypatch.setattr(run.zoo, "fit_model", lambda m, xt, yt, p, s: (sizes.append(len(xt)), original(m, xt, yt, p, s))[1])
    fitted = run.tuned("xgb", x, y, x, y, search_rows=100, n_iter=2)
    assert sizes == [100, 100, 400] and fitted.params
