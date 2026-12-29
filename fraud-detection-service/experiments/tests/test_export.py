import json

import numpy as np
import pandas as pd
import pytest

from app.models.wallet_model import WalletModel
from app.schemas.evaluation import EvaluationRequest
from experiments import export
from experiments.features.wallet import F1
from experiments.model_zoo import matrix
from experiments.wallet import run


def test_exported_model_serves_the_scores_it_was_trained_for(tmp_path):
    ctx = run.Context.small(results=tmp_path / "results", data=tmp_path / "data", lock=tmp_path / "lock.json")
    run.freeze(ctx)
    run.write_json(ctx.results / "decision.json", {
        "feature_set": "F1", "candidate": "rf", "params": {"n_estimators": 15, "min_samples_leaf": 2}})
    run.write_json(ctx.results / "threshold.json", {"fpr_high": 0.005})
    export.export(ctx, tmp_path / "artifacts", commit="abc1234")
    meta = json.loads((tmp_path / "artifacts" / "metadata.json").read_text())
    assert meta["name"] == "wallet-rf" and meta["commit"] == "abc1234" and 0 < meta["t_medium"] < meta["t_high"]
    assert np.isfinite(meta["medians"]).all()

    model, val = WalletModel.load(tmp_path / "artifacts"), run.load(ctx, 42).val
    sample = pd.concat([val[val.y == 1].head(5), val.head(20)])
    raw = model._estimator.predict_proba(matrix(sample, F1).to_numpy())[:, 1]
    for (_, row), expected in zip(sample.iterrows(), raw):
        fields = {k: None if pd.isna(row[k]) else row[k] for k in F1}
        got, _ = model.score(EvaluationRequest(transactionId="00000000-0000-0000-0000-000000000001", transactionType="TRANSFER",
                                               accountId="00000000-0000-0000-0000-000000000002", **fields))
        assert got == pytest.approx(model._calibrator.apply(expected), abs=2e-4)
