from fastapi import APIRouter, Depends

from app.core.config import settings
from app.security import require_service_token
from app.schemas.evaluation import EvaluationRequest, EvaluationResponse
from app.services import evaluator

router = APIRouter()


@router.get("/health")
def health() -> dict:
    return {"status": "UP"}


@router.get("/api/v1/model", dependencies=[Depends(require_service_token)])
def model_info() -> dict:
    return {
        "mode": evaluator.engine.mode,
        "modelName": evaluator.engine.decider.name,
        "modelVersion": evaluator.engine.decider.version,
        "shadowModel": evaluator.engine.shadow_model,      # null in shadow mode = the model failed to load
        "thresholds": {"MEDIUM": settings.threshold_medium, "HIGH": settings.threshold_high},
    }


@router.post("/api/v1/evaluate", response_model=EvaluationResponse, dependencies=[Depends(require_service_token)])
def evaluate(req: EvaluationRequest) -> EvaluationResponse:
    """Advisory only: FDS never changes balances or transaction status."""
    return evaluator.evaluate(req)
