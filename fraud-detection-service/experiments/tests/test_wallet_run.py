import json

import pandas as pd
import pytest

from experiments.simulator.fraud import SCENARIOS
from experiments.wallet import run


@pytest.fixture(scope="module")
def ctx(tmp_path_factory):
    for space in run.zoo.SPACES.values():        # small forests: these tests check the protocol, not the scores
        if "n_estimators" in space:
            pytest.MonkeyPatch().setitem(space, "n_estimators", [15])
    d = tmp_path_factory.mktemp("wallet")
    return run.Context.small(results=d / "results", data=d / "data", lock=d / "config.lock.json")


@pytest.fixture(scope="module")
def tuned(ctx):
    """Runs freeze + tune once, recording every frame handed to a model."""
    seen = []
    original_fit, original_score = run.fit_model, run.Fitted.score
    mp = pytest.MonkeyPatch()
    mp.setattr(run.zoo, "fit_model", lambda n, x, y, p, s: (seen.append(x.index), original_fit(n, x, y, p, s))[1])
    mp.setattr(run, "fit_model", run.zoo.fit_model)
    mp.setattr(run.Fitted, "score", lambda self, x: (seen.append(x.index), original_score(self, x))[1])
    with pytest.raises(SystemExit, match="config.lock.json"):
        run.tune(ctx)
    assert not seen
    run.freeze(ctx)
    run.tune(ctx)
    mp.undo()
    return seen


def test_tune_never_touches_test_window(ctx, tuned):
    days = {seed: run.load(ctx, seed).frame.day for seed in ctx.seeds}
    last = max(d.max() for d in days.values())
    assert last >= 151 and tuned
    # index is (seed, tx_id): look the day up for every row any model has seen
    for index in tuned:
        seed = index.get_level_values("seed")[0]
        assert days[seed].loc[index].between(31, 150).all()


def test_test_split_is_locked_outside_final(ctx):
    with pytest.raises(run.TestSetLocked):
        run.load(ctx, 42).test


def test_config_change_after_freeze_is_refused(ctx, tuned, monkeypatch):
    monkeypatch.setattr(run, "simulator_hash", lambda: "changed")
    for step in (run.tune, run.final):
        with pytest.raises(SystemExit, match="config.lock.json"):
            step(ctx)


def test_final_runs_once_and_writes_every_table(ctx, tuned):
    run.final(ctx)
    test = pd.read_csv(ctx.results / "test.csv")
    assert set(test.model) == {"rules", "iforest", "rf", "xgb"} and set(test.seed) == set(ctx.seeds)
    unseen = pd.read_csv(ctx.results / "unseen_scenarios.csv")
    assert set(unseen.scenario) == set(SCENARIOS)
    decision = json.loads((ctx.results / "decision.json").read_text())
    assert decision["feature_set"] in ("F0", "F1") and decision["candidate"] in ("iforest", "rf", "xgb")
    assert isinstance(decision["beats_rules"], bool) and decision["adopted"] is None
    for name in ("validation.csv", "drift.csv", "tuning.csv", "scenarios.csv", "pr_curve.png"):
        assert (ctx.results / name).exists(), name
    with pytest.raises(SystemExit, match="--rerun-reason"):
        run.final(ctx)
    run.final(ctx, rerun_reason="fixed a plot")
    assert "fixed a plot" in (ctx.results / "reruns.log").read_text()


def test_unseen_run_removes_scenario_from_training(ctx, tuned):
    d = run.load(ctx, 42)
    train, val = run.without_scenario(d.train, "S3"), run.without_scenario(d.val, "S3")
    assert "S3" in set(d.train.scenario) and "S3" not in set(train.scenario) | set(val.scenario)
    assert len(train) == len(d.train) - (d.train.scenario == "S3").sum()


def test_feature_set_rule():
    assert run.choose_feature_set(f0=0.60, f1=0.619) == "F0"
    assert run.choose_feature_set(f0=0.60, f1=0.620) == "F1"


def test_beats_rules_needs_ci_and_all_seeds():
    assert run.beats_rules((0.1, 0.02, 0.2), [0.1, 0.1]) is True
    assert run.beats_rules((0.1, -0.01, 0.2), [0.1, 0.1]) is False
    assert run.beats_rules((0.1, 0.02, 0.2), [0.1, -0.1]) is False


def test_check_reports_single_feature_strength(ctx):
    run.check(ctx)
    s = pd.read_csv(ctx.results / "separability.csv")
    assert {"feature", "direction", "pr_auc"} <= set(s.columns) and s.pr_auc.between(0, 1).all()


def test_feature_code_change_invalidates_the_cache(ctx, monkeypatch, tmp_path):
    before = run.cache_path(ctx, 42, 0.0)
    changed = tmp_path / "wallet.py"
    changed.write_text("# different feature code")
    monkeypatch.setattr(run, "FEATURE_CODE", changed)
    assert run.cache_path(ctx, 42, 0.0) != before
