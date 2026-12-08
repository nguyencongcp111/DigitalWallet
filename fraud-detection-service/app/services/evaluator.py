from app.core.config import settings
from app.models import rule_based
from app.schemas.evaluation import EvaluationRequest, EvaluationResponse


def classify(score: float) -> str:
    if score >= settings.threshold_high:
        return "HIGH"
    if score >= settings.threshold_medium:
        return "MEDIUM"
    return "LOW"


def evaluate(req: EvaluationRequest) -> EvaluationResponse:
    s, reasons = rule_based.score(req)
    return EvaluationResponse(
        transactionId=req.transactionId,
        evaluationStatus="EVALUATED",
        riskScore=s,
        riskLevel=classify(s),
        modelName=settings.model_name,
        modelVersion=settings.model_version,
        reasons=reasons,
    )
