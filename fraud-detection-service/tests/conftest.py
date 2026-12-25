import hashlib
import json
import os
import uuid

import joblib
import numpy as np
import pytest
import sklearn
from sklearn.ensemble import RandomForestClassifier
from sklearn.impute import SimpleImputer
from sklearn.pipeline import make_pipeline

os.environ.setdefault("FDS_TOKEN", "test-fds-token-0123456789abcdefghijklmnop")

from app.models.vector import DERIVED  # noqa: E402

FEATURES = ("amount", "senderBalance", "newRecipient", "hourOfDay", "minutesSinceLastDeposit") + DERIVED


def request_payload(**kw):
    return {"transactionId": str(uuid.uuid4()), "transactionType": "TRANSFER", "accountId": str(uuid.uuid4()),
            "amount": 100000, "fee": 0, "senderBalance": 5000000, "newRecipient": False, "txCountLastHour": 0,
            "amountLast24h": 0, "hourOfDay": 10, "accountAgeDays": 100} | kw


@pytest.fixture
def artifact(tmp_path):
    """A small real model in which only `amount` matters."""
    rng = np.random.default_rng(0)
    x = rng.uniform(0, 1, (400, len(FEATURES)))
    x[:, 0] = rng.uniform(1e4, 2e7, 400)
    y = (x[:, 0] > 1e7).astype(int)
    x[:, 1:] = x[0, 1:]                      # constant columns: the trees can only split on amount
    model = make_pipeline(SimpleImputer(strategy="median", keep_empty_features=True),
                          RandomForestClassifier(n_estimators=10, random_state=0)).fit(x, y)
    joblib.dump(model, tmp_path / "wallet-model.joblib")
    write_metadata(tmp_path, medians=[float(v) for v in np.median(x, axis=0)])
    return tmp_path


def write_metadata(directory, **change):
    path = directory / "metadata.json"
    meta = json.loads(path.read_text()) if path.exists() else {
        "name": "wallet-test", "version": "1.0.0", "features": list(FEATURES), "t_medium": 0.2, "t_high": 0.6,
        "sklearn": sklearn.__version__, "xgboost": None,
        "sha256": hashlib.sha256((directory / "wallet-model.joblib").read_bytes()).hexdigest()}
    path.write_text(json.dumps(meta | change))
