"""Rule-based baseline (V1). Each rule adds a weight; the score is clipped to [0, 1].

Isolation Forest / supervised models are planned as experiments (see experiments/README.md);
they must expose the same `score(features) -> (score, reasons)` contract to be swapped in.
"""
from decimal import Decimal

from app.schemas.evaluation import EvaluationRequest

M = Decimal(1_000_000)


def score(f: EvaluationRequest) -> tuple[float, list[str]]:
    hits: list[tuple[str, float]] = []
    total_out = f.amount + f.fee

    if f.transactionType == "TRANSFER":
        if f.amount >= 20 * M:
            hits.append(("LARGE_AMOUNT", 0.35))
        elif f.amount >= 5 * M:
            hits.append(("ELEVATED_AMOUNT", 0.15))
        if f.senderBalance is not None and f.senderBalance > 0 and total_out >= f.senderBalance * Decimal("0.9"):
            hits.append(("BALANCE_DRAIN", 0.25))
        if f.newRecipient:
            hits.append(("NEW_RECIPIENT", 0.15))
            if f.amount >= 5 * M:
                hits.append(("NEW_RECIPIENT_LARGE_AMOUNT", 0.10))
        if f.amountLast24h + f.amount >= 50 * M:
            hits.append(("HIGH_DAILY_VOLUME", 0.20))
        if f.accountAgeDays < 1:
            hits.append(("NEW_ACCOUNT", 0.15))
        if 0 <= f.hourOfDay <= 4:
            hits.append(("UNUSUAL_HOUR", 0.10))
    else:  # DEPOSIT: money enters the system, lower weights
        if f.amount >= 50 * M:
            hits.append(("LARGE_DEPOSIT", 0.30))
        elif f.amount >= 20 * M:
            hits.append(("ELEVATED_DEPOSIT", 0.15))
        if f.accountAgeDays < 1:
            hits.append(("NEW_ACCOUNT", 0.10))
        if 0 <= f.hourOfDay <= 4:
            hits.append(("UNUSUAL_HOUR", 0.05))

    if f.txCountLastHour >= 5:
        hits.append(("HIGH_VELOCITY", 0.25))
    elif f.txCountLastHour >= 3:
        hits.append(("ELEVATED_VELOCITY", 0.10))

    s = min(1.0, round(sum(w for _, w in hits), 4))
    return s, [name for name, _ in hits]
