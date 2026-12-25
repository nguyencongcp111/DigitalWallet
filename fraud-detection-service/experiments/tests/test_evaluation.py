import numpy as np
import pytest

from experiments.evaluation import operating_point, paired_bootstrap, pr_auc, recall_at_fpr, threshold_at_fpr

rng = np.random.default_rng(0)
Y = (rng.random(2000) < 0.05).astype(int)
GOOD = Y + rng.normal(0, 0.4, 2000)
NOISE = rng.random(2000)
GROUPS = rng.integers(0, 300, 2000)


def test_recall_at_fpr_known_case():
    y = [0] * 100 + [1] * 10
    s = list(range(100)) + [98.5] * 4 + [200] * 6
    assert recall_at_fpr(y, s, 0.0) == pytest.approx(0.6)
    assert recall_at_fpr(y, s, 0.01) == pytest.approx(1.0)


def test_discrete_scores_interpolate():
    assert recall_at_fpr([0, 0, 1, 1], [0, 1, 0, 1], 0.25) == pytest.approx(0.25)


def test_threshold_keeps_false_positives_within_budget():
    t = threshold_at_fpr(Y, GOOD, 0.01)
    assert ((GOOD >= t) & (Y == 0)).sum() / (Y == 0).sum() <= 0.01
    assert ((GOOD >= t) & (Y == 0)).sum() / (Y == 0).sum() > 0.008


def test_threshold_for_discrete_scores_never_exceeds_budget():
    s = np.array([0.0] * 90 + [0.5] * 10 + [0.5])
    y = np.array([0] * 100 + [1])
    assert threshold_at_fpr(y, s, 0.05) > 0.5     # flagging every 0.5 would be a 10% false positive rate


def test_operating_point_known_case():
    r = operating_point([1, 1, 0, 0], [0.9, 0.1, 0.8, 0.2], [300, 100, 5, 5], 0.5)
    assert r == pytest.approx(dict(recall=0.5, fpr=0.5, precision=0.5, f1=0.5, alerts_per_1000=500, amount_recall=0.75))


def test_operating_point_without_alerts_has_zero_precision():
    r = operating_point([1, 0], [0.1, 0.2], [1, 1], 0.9)
    assert r["precision"] == 0 and r["f1"] == 0


def test_bootstrap_detects_real_and_no_difference():
    assert paired_bootstrap(Y, GOOD, NOISE, GROUPS, pr_auc, n=200)[1] > 0
    assert paired_bootstrap(Y, NOISE, NOISE, GROUPS, pr_auc, n=50) == (0, 0, 0)


def test_bootstrap_is_reproducible():
    stat = lambda y, s, w=None: recall_at_fpr(y, s, 0.05, w)
    assert paired_bootstrap(Y, GOOD, NOISE, GROUPS, stat, 50) == paired_bootstrap(Y, GOOD, NOISE, GROUPS, stat, 50)
