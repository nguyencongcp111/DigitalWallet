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
    # Used by the ML model only; None = unknown or no history.
    amountToAvg30d: Optional[float] = Field(default=None, ge=0, allow_inf_nan=False)
    distinctRecipients24h: Optional[int] = Field(default=None, ge=0)
    distinctSendersToReceiver24h: Optional[int] = Field(default=None, ge=0)
    minutesSinceLastDeposit: Optional[float] = Field(default=None, ge=0, allow_inf_nan=False)


class ShadowResult(BaseModel):
    """What the ML model would have said; never part of the decision."""

    riskScore: float
    riskLevel: Literal["LOW", "MEDIUM", "HIGH"]
    modelName: str
    modelVersion: str
    reasons: list[str]


class EvaluationResponse(BaseModel):
    transactionId: UUID
    evaluationStatus: Literal["EVALUATED", "NOT_EVALUATED"]
    riskScore: float
    riskLevel: Literal["LOW", "MEDIUM", "HIGH"]
    modelName: str
    modelVersion: str
    reasons: list[str]
    shadow: Optional[ShadowResult] = None
