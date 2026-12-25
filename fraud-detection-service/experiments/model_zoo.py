"""The compared models behind one interface: higher score = more suspicious."""
from dataclasses import dataclass
from typing import Any

import numpy as np
import pandas as pd
from sklearn.ensemble import IsolationForest, RandomForestClassifier
from sklearn.impute import SimpleImputer
from sklearn.pipeline import make_pipeline
from xgboost import XGBClassifier

from app.models.vector import DERIVED
from experiments.evaluation import pr_auc
from experiments.features.rules import rule_scores

MODEL_NAMES = ("rules", "iforest", "rf", "xgb")

SPACES = {
    "rules": {},
    "iforest": {"n_estimators": [200, 400], "max_samples": [256, 1024, 4096, 16384], "max_features": [0.5, 0.75, 1.0]},
    "rf": {"n_estimators": [200, 300], "max_depth": [8, 12, 16, None], "min_samples_leaf": [1, 2, 5, 10, 20],
           "max_features": ["sqrt", 0.5, 0.8]},
    "xgb": {"n_estimators": [200, 400, 700], "max_depth": [3, 4, 6, 8], "learning_rate": [0.03, 0.06, 0.1, 0.2],
            "min_child_weight": [1, 5, 20], "subsample": [0.7, 1.0], "colsample_bytree": [0.6, 0.8, 1.0],
            "reg_lambda": [1.0, 5.0, 20.0]},
}


def matrix(x: pd.DataFrame, names) -> pd.DataFrame:
    """Selected raw features plus the derived ones, in the order the serving vector uses."""
    out = x[list(names)].astype(float).copy()
    balance = x["senderBalance"].astype(float)
    out["amountToBalance"] = x["amount"] / balance.where(balance != 0)
    out["balanceMissing"] = balance.isna().astype(float)
    return out[list(names) + list(DERIVED)]


@dataclass
class Fitted:
    name: str
    params: dict
    estimator: Any = None

    def score(self, x: pd.DataFrame) -> np.ndarray:
        if self.name == "rules":
            return rule_scores(x)
        if self.name == "iforest":
            return -self.estimator.score_samples(x.to_numpy())
        return self.estimator.predict_proba(x.to_numpy())[:, 1]


def fit_model(name: str, x: pd.DataFrame, y, params: dict, seed: int) -> Fitted:
    if name == "rules":
        return Fitted(name, params)
    y = np.asarray(y).astype(int)
    if name == "iforest":
        model = IsolationForest(random_state=seed, n_jobs=-1, **params)
    elif name == "rf":
        model = RandomForestClassifier(random_state=seed, n_jobs=-1, class_weight="balanced_subsample", **params)
    elif name == "xgb":
        weight = (y == 0).sum() / max((y == 1).sum(), 1)
        model = XGBClassifier(random_state=seed, n_jobs=-1, tree_method="hist", scale_pos_weight=weight, **params)
    else:
        raise ValueError(f"unknown model {name}")
    pipeline = make_pipeline(SimpleImputer(strategy="median", keep_empty_features=True), model)
    pipeline.fit(x.to_numpy()) if name == "iforest" else pipeline.fit(x.to_numpy(), y)
    return Fitted(name, params, pipeline)


def search(name: str, x_train, y_train, x_val, y_val, seed: int, n_iter: int = 30) -> tuple[Fitted, pd.DataFrame]:
    """Random search selected by validation PR-AUC; trials are returned best first."""
    rng = np.random.default_rng([seed, MODEL_NAMES.index(name)])
    seen, trials, best = [], [], None
    for _ in range(n_iter * 10):
        params = {k: v[int(rng.integers(len(v)))] for k, v in SPACES[name].items()}
        if params in seen:
            continue
        seen.append(params)
        fitted = fit_model(name, x_train, y_train, params, seed)
        value = pr_auc(y_val, fitted.score(x_val))
        trials.append({"model": name, "val_pr_auc": value, "params": params})
        if best is None or value > best[0]:
            best = (value, fitted)
        if len(seen) == n_iter:
            break
    table = pd.DataFrame(trials).sort_values("val_pr_auc", ascending=False, kind="stable").reset_index(drop=True)
    return best[1], table
