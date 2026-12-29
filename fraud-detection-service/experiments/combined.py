"""Would "HIGH when the rules OR the model say HIGH" beat the model alone? Validation window only.

    python -m experiments.combined scores 42     once per seed (the seeds can run in parallel)
    python -m experiments.combined report

Fixed before the first run: combining can only add alerts, so it is compared with the model alone at a looser threshold
that gives the SAME false positive rate. It is worthwhile when, at that rate, it catches more fraud of kinds missing
from training (mean of the seven scenarios) and loses at most 2 points on known fraud. The extra friction for normal
users is reported, not judged.
"""
import hashlib
import json
import sys

import numpy as np
import pandas as pd

from experiments.evaluation import threshold_at_fpr
from experiments.features.rules import rule_scores
from experiments.model_zoo import fit_model, matrix
from experiments.simulator.fraud import SCENARIOS
from experiments.threshold import FRICTION_GROUP, RULES_HIGH, SPLITS, crossfit_alerts, measure
from experiments.wallet.run import FEATURES, Context, cache_path, load, require_frozen, without_scenario, write

BUDGETS = (0.0001, 0.0002, 0.0005, 0.001)
PACKAGED, MAX_LOSS, SAME = 0.0005, 0.02, "model, same false alarms"


def scores_path(ctx: Context, seed: int):
    decision = (ctx.results / "decision.json").read_text(encoding="utf-8")
    key = {k: json.loads(decision)[k] for k in ("feature_set", "candidate", "params")}
    digest = hashlib.sha256(json.dumps(key, sort_keys=True).encode()).hexdigest()[:10]
    return ctx.data / cache_path(ctx, seed, 0.0).name.replace("features-", f"scores-{digest}-")


def save_scores(ctx: Context, seed: int) -> None:
    """Scores the validation window with the full model and with one model per left-out scenario."""
    require_frozen(ctx)
    decision = json.loads((ctx.results / "decision.json").read_text(encoding="utf-8"))
    names, d = FEATURES[decision["feature_set"]], load(ctx, seed)
    x_val, out = matrix(d.val, names), {"rules": rule_scores(d.val) >= RULES_HIGH}
    for k in (None, *SCENARIOS):
        tr = d.train if k is None else without_scenario(d.train, k)
        out[k or "full"] = fit_model(decision["candidate"], matrix(tr, names), tr.y, decision["params"], seed).score(x_val)
    pd.DataFrame(out).to_parquet(scores_path(ctx, seed))
    print(f"seed {seed} scored", flush=True)


def alerts(y, s, rules, budget: float, model=None, again=None) -> dict:
    """again(fpr) -> alerts of the model alone at that rate; by default one threshold on the given rows."""
    y, s = np.asarray(y), np.asarray(s)
    again = again or (lambda fpr: s >= threshold_at_fpr(y, s, fpr))
    model = again(budget) if model is None else model
    both = rules | model
    return {"rules": rules, "model": model, "combined": both, SAME: again(both[y == 0].mean() + 1e-12)}


def worthwhile(summary: pd.DataFrame) -> bool:
    c, m = summary.loc["combined"], summary.loc[SAME]
    return bool(c.unseen > m.unseen and c.known >= m.known - MAX_LOSS - 1e-12)


def report(ctx: Context) -> pd.DataFrame:
    require_frozen(ctx)
    known, unseen = [], []
    for seed in ctx.seeds:
        v, s = load(ctx, seed).val, pd.read_parquet(scores_path(ctx, seed))
        rules, y = s.rules.to_numpy(), v.y.to_numpy()
        for b in BUDGETS:
            splits = [alerts(y, s.full, rules, b, again=lambda fpr, i=i: crossfit_alerts(y, s.full, v.sender_id, fpr, i))
                      for i in range(SPLITS)]
            for scorer in splits[0]:
                known += measure(v, np.stack([a[scorer] for a in splits]), {"seed": seed, "budget": b, "scorer": scorer})
            for k in SCENARIOS:
                rest, hit = (v.scenario != k).to_numpy(), (v.scenario == k).to_numpy()
                if not hit.any():
                    continue
                again = lambda fpr: s[k].to_numpy() >= threshold_at_fpr(y[rest], s[k].to_numpy()[rest], fpr)
                got = alerts(y, s[k], rules, b, again=again)
                unseen += [{"seed": seed, "budget": b, "scorer": n, "scenario": k, "n": int(hit.sum()),
                            "recall": a[hit].mean(), "fpr": a[y == 0].mean()} for n, a in got.items()]
    table, new = write(ctx, "combined.csv", known), write(ctx, "combined_unseen.csv", unseen)
    for b in BUDGETS:
        t, u = table[table.budget == b], new[new.budget == b]
        of = lambda group, metric: t[t.group == group].groupby("scorer", sort=False)[metric].mean()
        by_kind = u.pivot_table(index="scorer", columns="scenario", values="recall", sort=False)
        summary = pd.DataFrame({"fpr": of("all", "fpr"), "fpr 5M new": of(FRICTION_GROUP, "fpr"),
                                "alerts/1000": of("all", "alerts_per_1000"), "known": of("all", "recall"),
                                "unseen": by_kind.mean(axis=1)}).join(by_kind)
        print(f"\nmodel budget {b}{' (packaged)' if b == PACKAGED else ''}: worthwhile = {worthwhile(summary)}")
        print(summary.round(4).to_string())
    return table


if __name__ == "__main__":
    if sys.argv[1] == "scores":
        save_scores(Context.full(), int(sys.argv[2]))
    else:
        report(Context.full())
