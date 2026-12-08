from decimal import Decimal
from typing import Literal, Optional
from uuid import UUID

from pydantic import BaseModel, Field


class EvaluationRequest(BaseModel):
    """Features computed by Payment Service from its own data (FDS is stateless)."""

    transactionId: UUID
    transactionType: Literal["TRANSFER", "DEPOSIT"]
    accountId: UUID
    amount: Decimal = Field(gt=0)
    fee: Decimal = Decimal(0)
    senderBalance: Optional[Decimal] = None
    newRecipient: bool = False
    txCountLastHour: int = Field(default=0, ge=0)
    amountLast24h: Decimal = Decimal(0)
    hourOfDay: int = Field(default=12, ge=0, le=23)
    accountAgeDays: int = Field(default=365, ge=0)


class EvaluationResponse(BaseModel):
    transactionId: UUID
    evaluationStatus: Literal["EVALUATED", "NOT_EVALUATED"]
    riskScore: float
    riskLevel: Literal["LOW", "MEDIUM", "HIGH"]
    modelName: str
    modelVersion: str
    reasons: list[str]
