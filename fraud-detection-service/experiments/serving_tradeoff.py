"""Step-up load of the packaged model against the rules at their production thresholds (validation window, seed 42).

    python -m experiments.serving_tradeoff
"""
from pathlib import Path

import pandas as pd

from app.models.wallet_model import WalletModel
from experiments.evaluation import recall_at_fpr
from experiments.features.rules import rule_scores
from experiments.features.wallet import F1
from experiments.model_zoo import matrix
from experiments.wallet.run import PRIMARY_SEED, Context, load, write

RULES_HIGH = 0.70
GROUPS = {"all": lambda v: v.amount > 0, "amount >= 5M": lambda v: v.amount >= 5e6,
          "amount >= 5M, new recipient": lambda v: (v.amount >= 5e6) & (v.newRecipient == 1)}


def main() -> pd.DataFrame:
    ctx = Context.full()
    model, v = WalletModel.load(Path("artifacts")), load(ctx, PRIMARY_SEED).val
    raw = model._estimator.predict_proba(matrix(v, F1).to_numpy())[:, 1]
    rules = rule_scores(v)
    high = {"rules": rules >= RULES_HIGH, "model": raw >= model._calibrator.t_high}
    rows = []
    for group, where in GROUPS.items():
        mask = where(v).to_numpy()
        fraud = (v.y == 1).to_numpy()
        for name, alert in high.items():
            rows.append({"group": group, "scorer": name, "normal": int((mask & ~fraud).sum()), "fraud": int((mask & fraud).sum()),
                         "fpr": alert[mask & ~fraud].mean(), "recall": alert[mask & fraud].mean(),
                         "alerts_per_1000": 1000 * alert[mask].mean()})
    today = rows[0]["fpr"]
    rows.append({"group": "all", "scorer": "model at the false positive rate of the rules today", "normal": rows[0]["normal"],
                 "fraud": rows[0]["fraud"], "fpr": today, "recall": recall_at_fpr(v.y, raw, today)})
    return write(ctx, "serving_tradeoff.csv", rows)


if __name__ == "__main__":
    print(main().round(4).to_string())
