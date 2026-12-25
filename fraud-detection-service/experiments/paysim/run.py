"""PaySim experiment (RQ1).   python -m experiments.paysim.run [--sample 1000000]"""
import argparse
from pathlib import Path

import matplotlib.pyplot as plt
import numpy as np
import pandas as pd

from experiments import model_zoo as zoo
from experiments.evaluation import operating_point, paired_bootstrap, pr_auc, recall_at_fpr, threshold_at_fpr
from experiments.paysim.features import SETS, audit, build, reduced_rule, relevant, split_by_step
from experiments.wallet.run import write_json

RESULTS = Path(__file__).parents[1] / "results" / "paysim"
MODELS, SEED, N_ITER, N_BOOT = ("iforest", "rf", "xgb"), 42, 10, 200
SEARCH_ROWS = 250_000


def read(path: Path = Path("datasets/paysim.csv")) -> pd.DataFrame:
    if not path.exists():
        raise SystemExit(f"{path} not found: download PaySim as described in datasets/README.md")
    return pd.read_csv(path)


def thin(df: pd.DataFrame, limit: int) -> pd.DataFrame:
    """Every k-th row in time order: keeps the fraud rate and the time profile."""
    return df if len(df) <= limit else df.iloc[np.linspace(0, len(df) - 1, limit).astype(int)]


def tuned(model: str, x, y, x_val, y_val, search_rows: int, n_iter: int = N_ITER) -> zoo.Fitted:
    """Parameters are searched on a thinned sample; the winner is refitted on every training row."""
    small, labels = thin(x, search_rows), thin(y, search_rows)
    best, _ = zoo.search(model, small, labels, x_val, y_val, SEED, n_iter)
    return zoo.fit_model(model, x, y, best.params, SEED)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--sample", type=int, default=1_000_000)
    limit = ap.parse_args().sample
    df = read()
    RESULTS.mkdir(parents=True, exist_ok=True)
    train, val, test = split_by_step(relevant(df))
    info = audit(df) | {"splits": {n: {"rows": len(d), "fraud": int(d.isFraud.sum()), "fraud_rate": float(d.isFraud.mean())}
                                   for n, d in (("train", train), ("val", val), ("test", test))}}
    write_json(RESULTS / "audit.json", info)
    train = thin(train, limit)
    elevated, large = train.amount.quantile([0.90, 0.99])

    rows = []
    for fs in SETS:
        x_train, x_val, x_test = (build(d, fs) for d in (train, val, test))
        base = reduced_rule(x_test, elevated, large)
        for model in ("rules", *MODELS):
            if model == "rules":
                s_val, s, params = reduced_rule(x_val, elevated, large), base, {}
            else:
                fitted = tuned(model, x_train, train.isFraud, x_val, val.isFraud, SEARCH_ROWS)
                s_val, s, params = fitted.score(x_val), fitted.score(x_test), fitted.params
            diff = paired_bootstrap(test.isFraud, s, base, np.arange(len(test)), pr_auc, N_BOOT)
            rows.append({"feature_set": fs, "model": model, "pr_auc": pr_auc(test.isFraud, s),
                         "pr_auc_vs_rules": diff[0], "lo": diff[1], "hi": diff[2],
                         "recall_at_fpr_0.5%": recall_at_fpr(test.isFraud, s, 0.005)}
                        | operating_point(test.isFraud, s, test.amount, threshold_at_fpr(val.isFraud, s_val, 0.005))
                        | {"params": params})
            print(fs, model, round(rows[-1]["pr_auc"], 4), flush=True)
            pd.DataFrame(rows).to_csv(RESULTS / "results.csv", index=False, float_format="%.6g", lineterminator="\n")

    r = pd.DataFrame(rows).pivot(index="feature_set", columns="model", values="pr_auc")[["rules", *MODELS]]
    ax = r.plot.bar(rot=0, figsize=(7, 4.5), title="PaySim: PR-AUC tăng khi thêm cột số dư")
    ax.set(xlabel="P0: không số dư · P1: số dư trước · P2: thêm số dư sau (lộ nhãn)", ylabel="PR-AUC")
    ax.figure.savefig(RESULTS / "leakage.png", dpi=150, bbox_inches="tight")


if __name__ == "__main__":
    main()
