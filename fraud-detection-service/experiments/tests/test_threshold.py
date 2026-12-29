import json

import numpy as np
import pandas as pd
import pytest

from experiments import export, threshold
from experiments.wallet import run


def table(**fpr_by_scorer):
    return pd.DataFrame([{"seed": s, "scorer": name, "group": threshold.FRICTION_GROUP, "fpr": v}
                         for name, values in fpr_by_scorer.items() for s, v in enumerate(values)])


def test_picks_the_largest_budget_that_asks_no_more_than_the_rules():
    t = table(rules=[.08, .10], **{"0.0005": [.02, .04], "0.001": [.10, .08], "0.002": [.07, .20]})
    assert threshold.choose_budget(t) == 0.001      # 0.09 on average, exactly the level of the rules


def test_refuses_when_every_budget_asks_more_than_the_rules():
    with pytest.raises(SystemExit):
        threshold.choose_budget(table(rules=[.01], **{"0.0005": [.02]}))


def test_an_account_never_sets_the_threshold_it_is_measured_with():
    rng = np.random.default_rng(0)
    senders = np.repeat(np.arange(200), 5)
    y, s = (np.arange(1000) % 20 == 0).astype(int), rng.random(1000)
    base = threshold.crossfit_alerts(y, s, senders, 0.05, seed=1)
    moved = s.copy()
    half = threshold.halves(senders, 1)
    moved[half] += 10                                # lifts the threshold taken from this half only
    changed = threshold.crossfit_alerts(y, moved, senders, 0.05, seed=1)
    assert changed[half].all() and not changed[~half].any() and base[~half].any()
    assert all(len(set(half[senders == a])) == 1 for a in range(200))


def test_steps_run_without_opening_the_test_window_and_export_uses_the_choice(tmp_path, monkeypatch):
    ctx = run.Context.small(results=tmp_path / "results", data=tmp_path / "data", lock=tmp_path / "lock.json")
    run.freeze(ctx)
    run.write_json(ctx.results / "decision.json", {
        "feature_set": "F1", "candidate": "rf", "params": {"n_estimators": 15, "min_samples_leaf": 2}})
    monkeypatch.setattr(run.Data, "test", property(lambda self: pytest.fail("test window opened")))
    monkeypatch.setattr(threshold, "choose_budget", lambda t: 0.001)
    assert threshold.main(ctx) == 0.001
    strict = export.export(ctx, tmp_path / "a", commit="abc1234")
    run.write_json(ctx.results / "threshold.json", {"fpr_high": 0.01})
    loose = export.export(ctx, tmp_path / "b", commit="abc1234")
    assert strict["t_high"] > loose["t_high"] and strict["sha256"] == loose["sha256"]
    assert strict["t_medium"] == loose["t_medium"]
    assert json.loads((tmp_path / "a" / "metadata.json").read_text())["fpr_high"] == 0.001


def test_unseen_scenario_is_hidden_from_training_and_from_the_threshold(tmp_path, monkeypatch):
    ctx = run.Context.small(results=tmp_path / "results", data=tmp_path / "data", lock=tmp_path / "lock.json", seeds=(42,))
    run.freeze(ctx)
    run.write_json(ctx.results / "decision.json", {
        "feature_set": "F1", "candidate": "rf", "params": {"n_estimators": 5, "min_samples_leaf": 2}})
    run.write_json(ctx.results / "threshold.json", {"fpr_high": 0.001})
    train, sizes = run.load(ctx, 42).train, []
    monkeypatch.setattr(threshold, "fit_model", lambda m, x, y, p, s: sizes.append(len(x)) or _fit(m, x, y, p, s))
    table = threshold.unseen(ctx)
    assert sizes == [int((train.scenario != k).sum()) for k in threshold.SCENARIOS]
    assert list(table.scenario) == list(threshold.SCENARIOS) and table.model.dropna().between(0, 1).all()


_fit = threshold.fit_model
