"""Packages the adopted candidate for the FDS.   python -m experiments.export --commit <git sha>

Retrains on days 31-120 of the primary seed with the parameters in decision.json; thresholds come from validation, at
the false positive rate in threshold.json (see experiments/threshold.py) for HIGH.
"""
import argparse
import hashlib
import io
import json
from pathlib import Path

import joblib
import sklearn
import xgboost

from app.models.calibration import Calibrator
from app.models.wallet_model import METADATA_FILE, MODEL_FILE
from experiments.evaluation import threshold_at_fpr
from experiments.model_zoo import fit_model, matrix
from experiments.wallet.run import FEATURES, PRIMARY_SEED, Context, load, require_frozen, write_json

FPR_MEDIUM = 0.02
VERSION = "1.1.0"


def export(ctx: Context, directory: Path, commit: str) -> dict:
    require_frozen(ctx)
    decision = json.loads((ctx.results / "decision.json").read_text(encoding="utf-8"))
    name, names = decision["candidate"], FEATURES[decision["feature_set"]]
    fpr_high = json.loads((ctx.results / "threshold.json").read_text(encoding="utf-8"))["fpr_high"]
    if name not in ("rf", "xgb"):
        raise SystemExit(f"the FDS only serves classifiers, not {name}")
    d = load(ctx, PRIMARY_SEED)
    x_train = matrix(d.train, names)
    fitted = fit_model(name, x_train, d.train.y, decision["params"], PRIMARY_SEED)
    val = fitted.score(matrix(d.val, names))
    thresholds = Calibrator(threshold_at_fpr(d.val.y, val, FPR_MEDIUM), threshold_at_fpr(d.val.y, val, fpr_high))

    fitted.estimator.steps[-1][1].set_params(n_jobs=1)      # one small batch per request: threads only add latency
    buffer = io.BytesIO()
    joblib.dump(fitted.estimator, buffer, compress=("xz", 6))
    directory.mkdir(parents=True, exist_ok=True)
    (directory / MODEL_FILE).write_bytes(buffer.getvalue())
    metadata = {"name": f"wallet-{name}", "version": VERSION, "features": list(x_train.columns),
                "medians": [float(v) for v in x_train.median()], "t_medium": thresholds.t_medium,
                "t_high": thresholds.t_high, "fpr_medium": FPR_MEDIUM, "fpr_high": fpr_high,
                "sklearn": sklearn.__version__,
                "xgboost": xgboost.__version__ if name == "xgb" else None, "commit": commit,
                "sha256": hashlib.sha256(buffer.getvalue()).hexdigest()}
    write_json(directory / METADATA_FILE, metadata)
    return metadata


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--commit", required=True)
    out = Path("artifacts")
    print(json.dumps(export(Context.full(), out, ap.parse_args().commit), indent=2))
    print(f"{(out / MODEL_FILE).stat().st_size / 1e6:.1f} MB")
