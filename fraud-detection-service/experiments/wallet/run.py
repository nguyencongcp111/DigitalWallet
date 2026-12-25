"""Wallet experiments (RQ2, RQ3).

    python -m experiments.wallet.run check | freeze | tune | final | plots [--seeds 42,43] [--small] [--rerun-reason TEXT]

check   single-feature strength on the training window, before freezing the simulator
freeze  record the simulator hash; tune and final refuse to run if it changes
tune    choose parameters, feature set and candidate on the validation window (days 121-150)
final   evaluate once on the test window (days 151-180), on shifted data and on unseen fraud scenarios
plots   redraw the scenario chart from the CSV files, without touching the test window
"""
import argparse
import hashlib
import json
from dataclasses import dataclass, replace
from datetime import datetime, timezone
from pathlib import Path

import matplotlib.pyplot as plt
import numpy as np
import pandas as pd
from sklearn.metrics import precision_recall_curve

from experiments import model_zoo as zoo
from experiments.evaluation import operating_point, paired_bootstrap, pr_auc, recall_at_fpr, threshold_at_fpr
from experiments.features.wallet import F0, F1, TIMEZONE, build_features
from experiments.model_zoo import MODEL_NAMES, Fitted, fit_model, matrix, search
from experiments.simulator import config as sim_config
from experiments.simulator.fraud import SCENARIOS
from experiments.simulator.run import simulate

HERE = Path(__file__).parent
SIMULATOR = HERE.parent / "simulator"
FEATURE_CODE = HERE.parent / "features" / "wallet.py"
FROZEN_FILES = ("config.yaml", "config.py", "normal.py", "fraud.py", "run.py")
TRAIN, VAL, TEST = (31, 120), (121, 150), (151, 180)
FEATURES = {"F0": F0, "F1": F1}
CANDIDATES = tuple(m for m in MODEL_NAMES if m != "rules")
PRIMARY_SEED, SHIFT, MIN_GAIN, DECISION_FPR = 42, 0.3, 0.02, 0.005


class TestSetLocked(RuntimeError):
    __test__ = False


@dataclass(frozen=True)
class Context:
    seeds: tuple = (42, 43, 44, 45, 46)
    cfg: sim_config.SimConfig = None
    n_iter: int = 30
    n_boot: int = 1000
    results: Path = HERE.parent / "results" / "wallet"
    data: Path = Path("datasets/wallet")
    lock: Path = SIMULATOR / "config.lock.json"

    @staticmethod
    def full(**kw) -> "Context":
        return Context(cfg=sim_config.load_config(), **kw)

    @staticmethod
    def small(**kw) -> "Context":
        return Context(**{"seeds": (42, 43), "cfg": replace(sim_config.load_config(), users=300), "n_iter": 2,
                          "n_boot": 30} | kw)


@dataclass(frozen=True)
class Data:
    """Completed transfers of one simulated world, indexed by (seed, tx_id)."""
    frame: pd.DataFrame
    allow_test: bool = False

    def _days(self, window):
        return self.frame[self.frame.day.between(*window)]

    @property
    def train(self):
        return self._days(TRAIN)

    @property
    def val(self):
        return self._days(VAL)

    @property
    def test(self):
        if not self.allow_test:
            raise TestSetLocked("the test window is only readable from `final`")
        return self._days(TEST)


def simulator_hash() -> str:
    h = hashlib.sha256()
    for name in FROZEN_FILES:
        h.update((SIMULATOR / name).read_bytes().replace(b"\r\n", b"\n"))
    return h.hexdigest()


def require_frozen(ctx: Context) -> None:
    if not ctx.lock.exists():
        raise SystemExit(f"{ctx.lock.name} is missing: run `freeze` before training")
    if json.loads(ctx.lock.read_text())["sha256"] != simulator_hash():
        raise SystemExit(f"the simulator changed after {ctx.lock.name} was written: every result must be redone")


def cache_path(ctx: Context, seed: int, shift: float) -> Path:
    """Named after the simulator and the feature code, so a change to either never reuses old features."""
    code = hashlib.sha256(FEATURE_CODE.read_bytes().replace(b"\r\n", b"\n")).hexdigest()
    return ctx.data / f"features-{simulator_hash()[:10]}-{code[:10]}-u{ctx.cfg.users}-s{seed}-d{shift}.parquet"


def load(ctx: Context, seed: int, shift: float = 0.0, allow_test: bool = False) -> Data:
    path = cache_path(ctx, seed, shift)
    if not path.exists():
        r = simulate(replace(ctx.cfg, shift=shift), seed)
        x = build_features(r.transactions, r.users)
        t = r.transactions.set_index("tx_id").loc[x.index]
        day0 = pd.Timestamp(ctx.cfg.start, tz=TIMEZONE)
        x = x.assign(day=(t.created_at.dt.tz_convert(TIMEZONE) - day0).dt.days + 1, y=t.is_fraud.astype(int),
                     scenario=t.scenario, sender_id=t.sender_id)[(t.status == "COMPLETED").to_numpy()]
        path.parent.mkdir(parents=True, exist_ok=True)
        x.to_parquet(path)
    frame = pd.read_parquet(path)
    frame.index = pd.MultiIndex.from_product([[seed], frame.index], names=["seed", "tx_id"])
    return Data(frame, allow_test)


def without_scenario(frame: pd.DataFrame, scenario: str) -> pd.DataFrame:
    return frame[frame.scenario != scenario]


def choose_feature_set(f0: float, f1: float) -> str:
    return "F1" if round(f1 - f0, 9) >= MIN_GAIN else "F0"


def beats_rules(recall_diff: tuple, seed_diffs: list) -> bool:
    return bool(recall_diff[1] > 0 and all(d > 0 for d in seed_diffs))


def ranking(y, s) -> dict:
    return {"pr_auc": pr_auc(y, s), "recall_at_fpr_0.5%": recall_at_fpr(y, s, 0.005),
            "recall_at_fpr_1%": recall_at_fpr(y, s, 0.01)}


def write(ctx: Context, name: str, rows) -> pd.DataFrame:
    ctx.results.mkdir(parents=True, exist_ok=True)
    df = pd.DataFrame(rows)
    df.to_csv(ctx.results / name, index=False, float_format="%.6g", lineterminator="\n")
    return df


def write_json(path: Path, value) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, indent=2, default=lambda v: v.item()) + "\n", encoding="utf-8", newline="\n")


# ------------------------------------------------------------------------------------------------------------- steps
def check(ctx: Context) -> pd.DataFrame:
    rows = []
    for seed in ctx.seeds:
        train = load(ctx, seed).train
        x = matrix(train, F1)
        for name in x.columns:
            v = x[name].fillna(x[name].median()).to_numpy()
            up, down = pr_auc(train.y, v), pr_auc(train.y, -v)
            rows.append({"seed": seed, "feature": name, "direction": "high" if up >= down else "low",
                         "pr_auc": max(up, down)})
        for scenario, n in train.scenario.value_counts().items():
            print(f"seed {seed} {scenario or 'normal':7s} {n:>8,}")
    df = write(ctx, "separability.csv", rows)
    top = df.groupby("feature").pr_auc.mean().sort_values(ascending=False)
    print(top.round(3).to_string())
    if top.iloc[0] > 0.80:
        print(f"WARNING: {top.index[0]} alone separates fraud (PR-AUC {top.iloc[0]:.2f}): add confounding normal behaviour")
    return df


def freeze(ctx: Context) -> None:
    write_json(ctx.lock, {"sha256": simulator_hash(), "files": list(FROZEN_FILES),
                          "frozen_at": datetime.now(timezone.utc).isoformat(timespec="seconds")})


def tune(ctx: Context) -> None:
    require_frozen(ctx)
    d = load(ctx, PRIMARY_SEED)
    trials, params = [], {}
    for fs, names in FEATURES.items():
        x_train, x_val = matrix(d.train, names), matrix(d.val, names)
        for model in MODEL_NAMES:
            best, table = search(model, x_train, d.train.y, x_val, d.val.y, PRIMARY_SEED, ctx.n_iter)
            params[fs, model] = best.params
            trials.append(table.assign(feature_set=fs))
            print(f"{fs} {model:8s} val PR-AUC {table.val_pr_auc.iloc[0]:.4f}", flush=True)
    write(ctx, "tuning.csv", pd.concat(trials))

    rows = []
    for seed in ctx.seeds:
        d = load(ctx, seed)
        for (fs, model), p in params.items():
            fitted = fit_model(model, matrix(d.train, FEATURES[fs]), d.train.y, p, seed)
            rows.append({"seed": seed, "feature_set": fs, "model": model}
                        | ranking(d.val.y, fitted.score(matrix(d.val, FEATURES[fs]))))
    mean = write(ctx, "validation.csv", rows).groupby(["feature_set", "model"]).pr_auc.mean()
    best = {fs: mean[fs].loc[list(CANDIDATES)] for fs in FEATURES}
    chosen = choose_feature_set(best["F0"].max(), best["F1"].max())
    selected = {"feature_set": chosen, "candidate": best[chosen].idxmax(),
                "params": {m: params[chosen, m] for m in MODEL_NAMES}}
    write_json(ctx.results / "selected.json", selected)
    print(mean.round(4).to_string(), "\n", selected)


def final(ctx: Context, rerun_reason: str | None = None) -> None:
    require_frozen(ctx)
    if (ctx.results / "test.csv").exists():
        if not rerun_reason:
            raise SystemExit("the test window was already used: pass --rerun-reason TEXT (it is logged)")
        with open(ctx.results / "reruns.log", "a", encoding="utf-8") as f:
            f.write(f"{datetime.now(timezone.utc).isoformat(timespec='seconds')} {rerun_reason}\n")
    selected = json.loads((ctx.results / "selected.json").read_text())
    names, params, candidate = FEATURES[selected["feature_set"]], selected["params"], selected["candidate"]

    test_rows, drift_rows, known_rows, unseen_rows, seed_diffs, primary = [], [], [], [], [], {}
    for seed in ctx.seeds:
        d = load(ctx, seed, allow_test=True)
        shifted = load(ctx, seed, shift=SHIFT, allow_test=True).test
        test, x_test, x_shift = d.test, matrix(d.test, names), matrix(shifted, names)
        scores = {}
        for model in MODEL_NAMES:
            fitted = fit_model(model, matrix(d.train, names), d.train.y, params[model], seed)
            s_val, s = fitted.score(matrix(d.val, names)), fitted.score(x_test)
            scores[model] = s
            for fpr in (0.005, 0.01):
                thr, key = threshold_at_fpr(d.val.y, s_val, fpr), {"seed": seed, "model": model, "budget": fpr}
                test_rows.append(key | ranking(test.y, s) | operating_point(test.y, s, test.amount, thr))
                s2 = fitted.score(x_shift)
                drift_rows.append(key | ranking(shifted.y, s2) | operating_point(shifted.y, s2, shifted.amount, thr))
            thr = threshold_at_fpr(d.val.y, s_val, DECISION_FPR)
            for k in SCENARIOS:
                known_rows.append({"seed": seed, "model": model, "scenario": k,
                                   "n": int((test.scenario == k).sum()), "recall": float((s[test.scenario == k] >= thr).mean())})
            if model == "rules":
                continue
            for k in SCENARIOS:
                tr, va = without_scenario(d.train, k), without_scenario(d.val, k)
                f = fit_model(model, matrix(tr, names), tr.y, params[model], seed)
                t2 = threshold_at_fpr(va.y, f.score(matrix(va, names)), DECISION_FPR)
                hit = test.scenario == k
                unseen_rows.append({"seed": seed, "model": model, "scenario": k, "n": int(hit.sum()),
                                    "recall": float((f.score(x_test[hit.to_numpy()]) >= t2).mean())})
        seed_diffs.append(recall_at_fpr(test.y, scores[candidate], DECISION_FPR)
                          - recall_at_fpr(test.y, scores["rules"], DECISION_FPR))
        if seed == PRIMARY_SEED:
            primary = {"y": test.y, "groups": test.sender_id, "scores": scores}
        print(f"seed {seed} done", flush=True)

    unseen_rows += [r for r in known_rows if r["model"] == "rules"]     # rules never learn: seen == unseen
    write(ctx, "test.csv", test_rows)
    write(ctx, "drift.csv", drift_rows)
    write(ctx, "scenarios.csv", known_rows)
    write(ctx, "unseen_scenarios.csv", unseen_rows)

    y, groups, scores = primary["y"], primary["groups"], primary["scores"]
    at_budget = lambda y_, s_, w=None: recall_at_fpr(y_, s_, DECISION_FPR, w)
    ci = []
    for model in CANDIDATES:
        for metric, stat in (("pr_auc", pr_auc), ("recall_at_fpr_0.5%", at_budget)):
            diff = paired_bootstrap(y, scores[model], scores["rules"], groups, stat, ctx.n_boot)
            ci.append({"model": model, "metric": metric, "diff_vs_rules": diff[0], "lo": diff[1], "hi": diff[2]})
    write(ctx, "vs_rules_ci.csv", ci)
    row = next(r for r in ci if r["model"] == candidate and r["metric"] != "pr_auc")
    recall_diff = (row["diff_vs_rules"], row["lo"], row["hi"])
    write_json(ctx.results / "decision.json", {
        "feature_set": selected["feature_set"], "candidate": candidate, "params": params[candidate],
        "beats_rules": beats_rules(recall_diff, seed_diffs), "recall_diff": list(recall_diff), "seed_diffs": seed_diffs,
        "latency_p95_ms": None, "adopted": None})
    plot(ctx, y, scores, pd.DataFrame(known_rows), pd.DataFrame(unseen_rows))


def plot(ctx: Context, y, scores, known, unseen) -> None:
    fig, ax = plt.subplots(figsize=(6, 4.5))
    for model, s in scores.items():
        p, r, _ = precision_recall_curve(y, s)
        ax.plot(r, p, label=f"{model} ({pr_auc(y, s):.2f})")
    ax.set(xlabel="Recall", ylabel="Precision", title=f"Tập kiểm tra, seed {PRIMARY_SEED}")
    ax.legend()
    fig.savefig(ctx.results / "pr_curve.png", dpi=150, bbox_inches="tight")
    plot_scenarios(ctx, known, unseen)


def plot_scenarios(ctx: Context, known, unseen) -> None:
    fig, axes = plt.subplots(1, 2, figsize=(12, 4), sharey=True)
    for ax, df, title in ((axes[0], known, "Đã học kiểu gian lận này"), (axes[1], unseen, "Chưa từng học")):
        df.pivot_table(index="scenario", columns="model", values="recall")[list(MODEL_NAMES)].plot.bar(ax=ax, rot=0, legend=False)
        ax.set(title=title, ylabel="Recall (báo nhầm 0,5%)", xlabel="")
    fig.legend(*axes[0].get_legend_handles_labels(), loc="lower center", ncols=len(MODEL_NAMES), bbox_to_anchor=(0.5, -0.06))
    fig.savefig(ctx.results / "scenarios.png", dpi=150, bbox_inches="tight")
    plt.close("all")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("step", choices=["check", "freeze", "tune", "final", "plots"])
    ap.add_argument("--seeds")
    ap.add_argument("--small", action="store_true")
    ap.add_argument("--rerun-reason")
    a = ap.parse_args()
    kw = {"seeds": tuple(map(int, a.seeds.split(",")))} if a.seeds else {}
    ctx = Context.small(results=Path("datasets/wallet/small-results"), **kw) if a.small else Context.full(**kw)
    if a.step == "final":
        final(ctx, a.rerun_reason)
    elif a.step == "plots":
        plot_scenarios(ctx, *(pd.read_csv(ctx.results / f) for f in ("scenarios.csv", "unseen_scenarios.csv")))
    else:
        {"check": check, "freeze": freeze, "tune": tune}[a.step](ctx)


if __name__ == "__main__":
    main()
