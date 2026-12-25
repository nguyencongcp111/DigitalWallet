import logging
import os
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from app.main import app
from app.models import rule_based
from app.models.wallet_model import ModelLoadError
from app.schemas.evaluation import EvaluationRequest
from app.services import evaluator
from tests.conftest import request_payload

client = TestClient(app, headers={"X-Service-Token": os.environ["FDS_TOKEN"]})


def post(monkeypatch, engine, **kw):
    monkeypatch.setattr(evaluator, "engine", engine)
    response = client.post("/api/v1/evaluate", json=request_payload(**kw))
    assert response.status_code == 200
    return response.json()


def rules(**kw):
    return rule_based.score(EvaluationRequest(**request_payload(**kw)))


BIG = {"amount": 19_000_000, "senderBalance": 90_000_000}      # model HIGH, rules LOW


class Broken:
    name, version = "wallet-test", "1.0.0"

    def score(self, req):
        raise ValueError("boom")


def test_rules_mode_response_is_unchanged(monkeypatch, tmp_path):
    r = post(monkeypatch, evaluator.create_engine("rules", tmp_path), **BIG)
    assert (r["riskScore"], r["reasons"]) == rules(**BIG)
    assert r["riskLevel"] == "LOW" and r["modelName"] == "rule-based-baseline" and r["shadow"] is None


def test_shadow_does_not_change_decision(monkeypatch, artifact):
    engine = evaluator.create_engine("shadow", artifact)
    r = post(monkeypatch, engine, **BIG)
    assert (r["riskScore"], r["reasons"]) == rules(**BIG) and r["riskLevel"] == "LOW"
    assert r["shadow"]["riskLevel"] == "HIGH" and r["shadow"]["modelName"] == "wallet-test"
    assert r["shadow"]["reasons"] == ["ML_AMOUNT"]
    assert post(monkeypatch, engine, transactionType="DEPOSIT")["shadow"] is None


def test_shadow_without_artifact_behaves_like_rules(monkeypatch, tmp_path, caplog):
    with caplog.at_level(logging.WARNING):
        engine = evaluator.create_engine("shadow", tmp_path)
    assert "metadata.json" in caplog.text
    assert post(monkeypatch, engine, **BIG)["shadow"] is None


def test_shadow_scoring_error_is_hidden(monkeypatch):
    r = post(monkeypatch, evaluator.Engine("shadow", Broken()), **BIG)
    assert r["shadow"] is None and (r["riskScore"], r["reasons"]) == rules(**BIG)


def test_model_mode_uses_model_for_transfer_and_rules_for_deposit(monkeypatch, artifact):
    engine = evaluator.create_engine("model", artifact)
    r = post(monkeypatch, engine, **BIG)
    assert r["riskLevel"] == "HIGH" and r["modelName"] == "wallet-test" and r["shadow"] is None
    assert post(monkeypatch, engine, transactionType="DEPOSIT")["modelName"] == "rule-based-baseline"


def test_model_mode_scoring_error_falls_back(monkeypatch):
    r = post(monkeypatch, evaluator.Engine("model", Broken()), **BIG)
    s, reasons = rules(**BIG)
    assert r["riskScore"] == s and r["reasons"] == reasons + ["MODEL_ERROR"]
    assert r["modelName"] == "rule-based-baseline"


def test_model_mode_without_artifact_refuses_to_start(tmp_path):
    with pytest.raises(ModelLoadError):
        evaluator.create_engine("model", tmp_path)


def test_unknown_mode_refuses_to_start(tmp_path):
    with pytest.raises(ValueError, match="FDS_MODEL_MODE"):
        evaluator.create_engine("ml", tmp_path)


def test_model_info_reports_mode_and_active_model(monkeypatch, artifact):
    monkeypatch.setattr(evaluator, "engine", evaluator.create_engine("model", artifact))
    info = client.get("/api/v1/model").json()
    assert info["mode"] == "model" and info["modelName"] == "wallet-test" and info["thresholds"]["HIGH"] == 0.70


def test_model_info_shows_whether_shadow_scoring_is_on(monkeypatch, artifact, tmp_path):
    monkeypatch.setattr(evaluator, "engine", evaluator.create_engine("shadow", artifact))
    assert client.get("/api/v1/model").json()["shadowModel"] == "wallet-test:1.0.0"
    monkeypatch.setattr(evaluator, "engine", evaluator.create_engine("shadow", tmp_path / "missing"))
    assert client.get("/api/v1/model").json()["shadowModel"] is None


def test_committed_artifact_loads_under_the_pinned_versions():
    engine = evaluator.create_engine("model", Path(__file__).parents[1] / "artifacts")
    s, _ = engine.model.score(EvaluationRequest(**request_payload(**BIG)))
    assert 0 <= s <= 1
