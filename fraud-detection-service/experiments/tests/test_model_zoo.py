from types import SimpleNamespace

import numpy as np
import pandas as pd
import pytest

from app.models.vector import DERIVED, to_vector
from experiments.features.wallet import F1
from experiments.model_zoo import MODEL_NAMES, fit_model, matrix, search

rng = np.random.default_rng(0)
N = 1500
y = (rng.random(N) < 0.08).astype(int)
raw = pd.DataFrame({c: rng.uniform(0, 5, N) for c in F1})
raw["amount"] = np.where(y == 1, 2e7, 1e5) * rng.lognormal(0, 0.8, N)
raw["senderBalance"] = raw["amount"] * rng.uniform(1, 9, N)
raw.loc[::7, ["amountToAvg30d", "minutesSinceLastDeposit"]] = np.nan
X = matrix(raw, F1)


def test_matrix_and_serving_vector_agree():
    r = raw.iloc[[0]].copy()
    names = F1 + DERIVED
    for balance in (r.senderBalance.iloc[0], 0.0, np.nan):
        r["senderBalance"] = balance
        req = SimpleNamespace(**{k: None if pd.isna(v) else v for k, v in r.iloc[0].items()})
        np.testing.assert_allclose(to_vector(req, names), matrix(r, F1).iloc[0].to_numpy(), equal_nan=True)


@pytest.mark.parametrize("name", MODEL_NAMES)
def test_models_handle_missing_values_and_are_reproducible(name):
    a, b = fit_model(name, X, y, {}, 1).score(X), fit_model(name, X, y, {}, 1).score(X)
    assert np.isfinite(a).all() and len(a) == N
    np.testing.assert_array_equal(a, b)
    assert a[y == 1].mean() > a[y == 0].mean()


def test_iforest_never_sees_labels():
    np.testing.assert_array_equal(fit_model("iforest", X, y, {}, 1).score(X), fit_model("iforest", X, 1 - y, {}, 1).score(X))


def test_search_returns_best_validation_configuration():
    fitted, trials = search("xgb", X[:1000], y[:1000], X[1000:], y[1000:], seed=1, n_iter=3)
    assert len(trials) == 3 and trials.val_pr_auc.is_monotonic_decreasing
    assert fitted.params == trials.params.iloc[0]
    assert len(search("rules", X[:1000], y[:1000], X[1000:], y[1000:], seed=1, n_iter=3)[1]) == 1
