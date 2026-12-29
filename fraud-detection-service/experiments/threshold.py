"""Chooses the HIGH threshold of the packaged model on the validation window; the test window is never read.

    python -m experiments.threshold            choose the threshold
    python -m experiments.threshold unseen     then: recall per fraud scenario the model never learned

Rule, fixed before the first run: among BUDGETS take the largest false positive rate at which normal transfers of 5M or
more to a new recipient are stopped no more often than by the rules today (mean of the seeds). Only HIGH asks the user
for the password again, so only HIGH is chosen here. Thresholds are cross-fitted: set on half of the accounts, measured
on the other half.
"""
import json
import sys

import numpy as np
import pandas as pd

from experiments.evaluation import threshold_at_fpr
from experiments.features.rules import rule_scores
from experiments.model_zoo import fit_model, matrix
from experiments.simulator.fraud import SCENARIOS
from experiments.wallet.run import FEATURES, Context, load, require_frozen, without_scenario, write, write_json

BUDGETS = (0.0005, 0.001, 0.0015, 0.002, 0.003, 0.004, 0.005)
RULES_HIGH, SPLITS = 0.70, 5
FRICTION_GROUP = "amount >= 5M, new recipient"
GROUPS = {"all": lambda v: v.amount > 0, "amount >= 5M": lambda v: v.amount >= 5e6,
          FRICTION_GROUP: lambda v: (v.amount >= 5e6) & (v.newRecipient == 1)}


def halves(senders, seed: int) -> np.ndarray:
    """True for the rows of a random half of the accounts."""
    accounts = np.unique(senders)
    return np.isin(senders, np.random.default_rng(seed).permutation(accounts)[:len(accounts) // 2])


def crossfit_alerts(y, s, senders, fpr: float, seed: int) -> np.ndarray:
    y, s, half = np.asarray(y), np.asarray(s), halves(np.asarray(senders), seed)
    alert = np.empty(len(s), dtype=bool)
    for part in (half, ~half):
        alert[part] = s[part] >= threshold_at_fpr(y[~part], s[~part], fpr)
    return alert


def measure(v: pd.DataFrame, alerts: np.ndarray, key: dict) -> list[dict]:
    """alerts: one row per split; rates are averaged over the splits."""
    rate, fraud = alerts.mean(axis=0), (v.y == 1).to_numpy()
    rows = []
    for group, where in GROUPS.items():
        g = where(v).to_numpy()
        rows.append(key | {"group": group, "normal": int((g & ~fraud).sum()), "fraud": int((g & fraud).sum()),
                           "fpr": rate[g & ~fraud].mean(), "recall": rate[g & fraud].mean(),
                           "alerts_per_1000": 1000 * rate[g].mean()})
    for k in SCENARIOS:
        g = (v.scenario == k).to_numpy()
        rows.append(key | {"group": k, "normal": 0, "fraud": int(g.sum()), "recall": rate[g].mean() if g.any() else None})
    return rows


def choose_budget(table: pd.DataFrame) -> float:
    fpr = table[table.group == FRICTION_GROUP].groupby("scorer").fpr.mean()
    allowed = [float(b) for b in fpr.index if b != "rules" and fpr[b] <= fpr["rules"] + 1e-12]
    if not allowed:
        raise SystemExit("every budget stops more normal transfers than the rules: keep the rules")
    return max(allowed)


def main(ctx: Context) -> float:
    require_frozen(ctx)
    decision = json.loads((ctx.results / "decision.json").read_text(encoding="utf-8"))
    names, rows = FEATURES[decision["feature_set"]], []
    for seed in ctx.seeds:
        d = load(ctx, seed)
        v = d.val
        fitted = fit_model(decision["candidate"], matrix(d.train, names), d.train.y, decision["params"], seed)
        s = fitted.score(matrix(v, names))
        rows += measure(v, (rule_scores(v) >= RULES_HIGH)[None], {"seed": seed, "scorer": "rules"})
        for b in BUDGETS:
            alerts = np.stack([crossfit_alerts(v.y, s, v.sender_id, b, i) for i in range(SPLITS)])
            rows += measure(v, alerts, {"seed": seed, "scorer": str(b)})
        print(f"seed {seed} done", flush=True)
    table = write(ctx, "threshold_tradeoff.csv", rows)
    chosen = choose_budget(table)
    write_json(ctx.results / "threshold.json", {"fpr_high": chosen, "group": FRICTION_GROUP, "budgets": list(BUDGETS)})
    for metric in ("fpr", "recall", "alerts_per_1000"):
        print(f"\n{metric}\n", table.pivot_table(index="scorer", columns="group", values=metric, sort=False).round(4).to_string())
    print("\nchosen false positive rate:", chosen)
    return chosen


def unseen(ctx: Context) -> pd.DataFrame:
    """Recall at the chosen false positive rate on each scenario when it is missing from training and from the threshold data."""
    require_frozen(ctx)
    decision = json.loads((ctx.results / "decision.json").read_text(encoding="utf-8"))
    fpr = json.loads((ctx.results / "threshold.json").read_text(encoding="utf-8"))["fpr_high"]
    names, rows = FEATURES[decision["feature_set"]], []
    for seed in ctx.seeds:
        d = load(ctx, seed)
        v = d.val
        rules = rule_scores(v) >= RULES_HIGH
        for k in SCENARIOS:
            tr, known, hit = without_scenario(d.train, k), (v.scenario != k).to_numpy(), (v.scenario == k).to_numpy()
            s = fit_model(decision["candidate"], matrix(tr, names), tr.y, decision["params"], seed).score(matrix(v, names))
            t = threshold_at_fpr(v.y[known], s[known], fpr)
            rows.append({"seed": seed, "scenario": k, "n": int(hit.sum()), "rules": rules[hit].mean() if hit.any() else None,
                         "model": (s[hit] >= t).mean() if hit.any() else None})
    table = write(ctx, "threshold_unseen.csv", rows)
    print(table.groupby("scenario")[["rules", "model"]].mean().round(3).to_string())
    return table


if __name__ == "__main__":
    {"choose": main, "unseen": unseen}[sys.argv[1] if len(sys.argv) > 1 else "choose"](Context.full())
