import math
import time
from concurrent.futures import ThreadPoolExecutor

import numpy as np
import pytest

from app.models.calibration import Calibrator
from app.models.wallet_model import ModelLoadError, WalletModel
from app.schemas.evaluation import EvaluationRequest
from tests.conftest import request_payload, write_metadata


def req(**kw):
    return EvaluationRequest(**request_payload(**kw))


@pytest.mark.parametrize("medium, high", [(0.02, 0.30), (0.0, 0.0), (0.5, 0.5), (0.9, 1.0), (1.0, 1.0)])
def test_calibrator_is_monotonic_and_hits_payment_thresholds(medium, high):
    c = Calibrator(medium, high)
    assert c.apply(c.t_medium) == pytest.approx(0.40) and c.apply(c.t_high) == pytest.approx(0.70)
    xs = [c.apply(x) for x in np.linspace(-1, 2, 500)]
    assert xs == sorted(xs) and 0 <= min(xs) and max(xs) <= 1


def test_score_just_below_a_threshold_is_not_rounded_up_to_it():
    c = Calibrator(0.02, 0.30)
    assert c.apply(0.30 - 1e-7) < 0.70 and c.apply(0.02 - 1e-9) < 0.40


@pytest.mark.parametrize("change", [{}, {"senderBalance": 0}, {"senderBalance": None}, {"amount": 50_000_000},
                                    {"accountAgeDays": 0, "newRecipient": True}, {"minutesSinceLastDeposit": 3.5}])
def test_score_is_finite_and_bounded(artifact, change):
    s, reasons = WalletModel.load(artifact).score(req(**change))
    assert 0 <= s <= 1 and math.isfinite(s) and len(reasons) <= 3


def test_reasons_name_the_driving_feature(artifact):
    model = WalletModel.load(artifact)
    high, reasons = model.score(req(amount=19_000_000))
    assert high >= 0.70 and reasons == ["ML_AMOUNT"]
    low, reasons = model.score(req(amount=20_000))
    assert low < 0.40 and reasons == []


def test_tampered_file_refused(artifact):
    with open(artifact / "wallet-model.joblib", "ab") as f:
        f.write(b"x")
    with pytest.raises(ModelLoadError, match="sha256"):
        WalletModel.load(artifact)


def test_other_sklearn_version_refused_before_unpickling(artifact, monkeypatch):
    write_metadata(artifact, sklearn="0.1.2")
    monkeypatch.setattr("joblib.load", lambda *_: pytest.fail("must not unpickle"))
    with pytest.raises(ModelLoadError, match=r"0\.1\.2.*1\.5\.2"):
        WalletModel.load(artifact)


def test_missing_artifact_refused(tmp_path):
    with pytest.raises(ModelLoadError, match="metadata.json"):
        WalletModel.load(tmp_path)


def test_concurrent_requests_are_scored_one_at_a_time(artifact):
    """Parallel scoring only makes the threads fight for the interpreter and multiplies the latency."""
    model = WalletModel.load(artifact)
    real, active, peak = model._estimator, [], []

    class Probe:
        def predict_proba(self, batch):
            active.append(1)
            peak.append(len(active))
            time.sleep(0.01)
            active.pop()
            return real.predict_proba(batch)

    model._estimator = Probe()
    with ThreadPoolExecutor(8) as pool:
        list(pool.map(lambda _: model.score(req()), range(16)))
    assert max(peak) == 1
