"""Numeric feature vector for the ML models: the single definition shared by training (experiments/) and serving."""
from collections.abc import Sequence

NAN = float("nan")
DERIVED = ("amountToBalance", "balanceMissing")


def derived(amount: float, balance: float | None) -> dict[str, float]:
    """Ratio is undefined (NaN, imputed by the model) when the balance is unknown or zero."""
    return {"amountToBalance": amount / balance if balance else NAN, "balanceMissing": float(balance is None)}


def to_vector(req, names: Sequence[str]) -> list[float]:
    balance = None if req.senderBalance is None else float(req.senderBalance)
    extra = derived(float(req.amount), balance)
    out = []
    for name in names:
        value = extra[name] if name in extra else getattr(req, name)
        out.append(NAN if value is None else float(value))
    return out
