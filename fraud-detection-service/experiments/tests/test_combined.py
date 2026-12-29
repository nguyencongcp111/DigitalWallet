import numpy as np
import pandas as pd
import pytest

from experiments import combined
from experiments.wallet import run


def test_combined_alerts_when_either_side_does():
    y = np.array([0] * 1000 + [1] * 4)
    rules = np.zeros(1004, dtype=bool)
    rules[[0, 1000]] = True                                   # one false alarm, one fraud
    s = np.r_[np.linspace(0, .5, 1000), .1, .9, .9, .2]
    got = combined.alerts(y, s, rules, 0.001, s >= 0.5)       # the model adds one false alarm and two frauds
    assert got["combined"].sum() == 5 and (got["combined"] == (rules | (s >= 0.5))).all()
    fpr = {k: a[y == 0].mean() for k, a in got.items()}
    assert fpr["combined"] == pytest.approx(0.002) and fpr["model, same false alarms"] == pytest.approx(0.002)


def summary(known, unseen):
    return pd.DataFrame({"known": known, "unseen": unseen}, index=["combined", "model, same false alarms"])


def test_worthwhile_needs_a_gain_on_unseen_and_no_real_loss_on_known_fraud():
    assert combined.worthwhile(summary([.60, .615], [.30, .20]))
    assert not combined.worthwhile(summary([.60, .63], [.30, .20]))
    assert not combined.worthwhile(summary([.60, .60], [.20, .20]))


def test_runs_on_validation_only(tmp_path, monkeypatch):
    ctx = run.Context.small(results=tmp_path / "results", data=tmp_path / "data", lock=tmp_path / "lock.json", seeds=(42,))
    run.freeze(ctx)
    run.write_json(ctx.results / "decision.json", {
        "feature_set": "F1", "candidate": "rf", "params": {"n_estimators": 5, "min_samples_leaf": 2}})
    monkeypatch.setattr(run.Data, "test", property(lambda self: pytest.fail("test window opened")))
    combined.save_scores(ctx, 42)
    table = combined.report(ctx)
    rates = table[table.group == "all"].set_index(["budget", "scorer"]).recall
    for b in combined.BUDGETS:
        assert rates[b, "combined"] >= max(rates[b, "rules"], rates[b, "model"])
    assert (ctx.results / "combined.csv").exists() and (ctx.results / "combined_unseen.csv").exists()
