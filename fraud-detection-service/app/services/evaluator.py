"""Chooses who decides: the rules (`rules`, `shadow`) or the ML model (`model`, transfers only)."""
import logging
from pathlib import Path

from app.core.config import settings
from app.models import rule_based
from app.models.wallet_model import ModelLoadError, WalletModel
from app.schemas.evaluation import EvaluationRequest, EvaluationResponse, ShadowResult

log = logging.getLogger("uvicorn.error")
MODES = ("rules", "shadow", "model")


def classify(score: float) -> str:
    if score >= settings.threshold_high:
        return "HIGH"
    if score >= settings.threshold_medium:
        return "MEDIUM"
    return "LOW"


class Rules:
    name, version = settings.model_name, settings.model_version

    @staticmethod
    def score(req: EvaluationRequest) -> tuple[float, list[str]]:
        return rule_based.score(req)


def _result(scorer, req: EvaluationRequest) -> dict:
    s, reasons = scorer.score(req)
    return {"riskScore": s, "riskLevel": classify(s), "modelName": scorer.name, "modelVersion": scorer.version,
            "reasons": reasons}


class Engine:
    def __init__(self, mode: str, model=None):
        self.mode, self.model = mode, model
        self.decider = model if mode == "model" else Rules

    @property
    def shadow_model(self) -> str | None:
        return f"{self.model.name}:{self.model.version}" if self.mode == "shadow" and self.model else None

    def evaluate(self, req: EvaluationRequest) -> EvaluationResponse:
        ml = self._model_result(req)
        if self.mode == "model" and ml:
            result, shadow = ml, None
        else:
            result, shadow = _result(Rules, req), ml
            if self.mode == "model" and req.transactionType == "TRANSFER":
                result["reasons"] = result["reasons"] + ["MODEL_ERROR"]
        return EvaluationResponse(transactionId=req.transactionId, evaluationStatus="EVALUATED",
                                  shadow=ShadowResult(**shadow) if shadow else None, **result)

    def _model_result(self, req: EvaluationRequest) -> dict | None:
        """None when the model does not apply or fails: scoring must never break an evaluation."""
        if self.model is None or req.transactionType != "TRANSFER":
            return None
        try:
            return _result(self.model, req)
        except Exception:
            log.exception("wallet model failed for transaction %s", req.transactionId)
            return None


def create_engine(mode: str, directory: str | Path) -> Engine:
    if mode not in MODES:
        raise ValueError(f"FDS_MODEL_MODE must be one of {', '.join(MODES)}, got {mode!r}")
    if mode == "rules":
        return Engine(mode)
    try:
        return Engine(mode, WalletModel.load(Path(directory)))
    except ModelLoadError as e:
        if mode == "model":
            raise
        log.warning("shadow scoring is off: %s", e)
        return Engine(mode)


engine = create_engine(settings.model_mode, settings.model_dir)


def evaluate(req: EvaluationRequest) -> EvaluationResponse:
    return engine.evaluate(req)
