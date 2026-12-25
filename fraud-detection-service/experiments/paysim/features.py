"""PaySim preparation (RQ1): nested feature sets that expose how much the balance columns give the label away."""
import numpy as np
import pandas as pd

P0 = ("isTransfer", "amount", "hourOfDay")
P1 = P0 + ("oldbalanceOrg", "amountToBalance")                         # balance known before the transaction
P2 = P1 + ("newbalanceOrig", "oldbalanceDest", "newbalanceDest")      # after the fact: leakage, for illustration only
SETS = {"P0": P0, "P1": P1, "P2": P2}


def audit(df: pd.DataFrame) -> dict:
    repeated = lambda c: float(df[c].duplicated(keep=False).mean())
    return {"rows": len(df), "fraud": int(df.isFraud.sum()), "fraud_rate": float(df.isFraud.mean()),
            "steps": [int(df.step.min()), int(df.step.max())],
            "fraud_rate_by_type": {k: float(v) for k, v in df.groupby("type").isFraud.mean().items()},
            "nameOrig_repeat_share": repeated("nameOrig"), "nameDest_repeat_share": repeated("nameDest"),
            "fraud_amount_equals_balance_share": float((df[df.isFraud == 1].amount == df[df.isFraud == 1].oldbalanceOrg).mean())
            if df.isFraud.any() else None}


def relevant(df: pd.DataFrame) -> pd.DataFrame:
    return df[df.type.isin(["TRANSFER", "CASH_OUT"])]


def build(df: pd.DataFrame, feature_set: str) -> pd.DataFrame:
    df = relevant(df)
    x = df[["amount", "oldbalanceOrg", "newbalanceOrig", "oldbalanceDest", "newbalanceDest"]].astype(float)
    x["isTransfer"] = (df.type == "TRANSFER").astype(float)
    x["hourOfDay"] = ((df.step - 1) % 24).astype(float)
    x["amountToBalance"] = x.amount / x.oldbalanceOrg.where(x.oldbalanceOrg > 0)
    return x[list(SETS[feature_set])]


def split_by_step(df: pd.DataFrame):
    """60 / 20 / 20 of the simulated time span."""
    first, last = df.step.min(), df.step.max()
    a, b = (first + (last - first) * q for q in (0.6, 0.8))
    return df[df.step <= a], df[(df.step > a) & (df.step <= b)], df[df.step > b]


def reduced_rule(x: pd.DataFrame, elevated: float, large: float) -> np.ndarray:
    """The wallet rules that PaySim can support, with their production weights (amount, night, balance drain)."""
    s = np.where(x.amount >= large, 0.35, np.where(x.amount >= elevated, 0.15, 0.0)) + 0.10 * (x.hourOfDay <= 4)
    if "amountToBalance" in x:
        s = s + 0.25 * (x.amountToBalance >= 0.9)
    return np.asarray(s, dtype=float)
