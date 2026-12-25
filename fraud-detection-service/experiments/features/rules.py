"""The rule engine that runs in production, applied to a feature frame."""
from decimal import Decimal
from types import SimpleNamespace

import numpy as np
import pandas as pd

from app.models import rule_based


def rule_scores(x: pd.DataFrame) -> np.ndarray:
    dec = lambda v: Decimal(int(v))
    out = np.empty(len(x))
    for i, r in enumerate(x.itertuples(index=False)):
        out[i], _ = rule_based.score(SimpleNamespace(
            transactionType="TRANSFER", amount=dec(r.amount), fee=dec(r.fee),
            senderBalance=None if np.isnan(r.senderBalance) else dec(r.senderBalance), newRecipient=bool(r.newRecipient),
            txCountLastHour=r.txCountLastHour, amountLast24h=dec(r.amountLast24h), hourOfDay=r.hourOfDay,
            accountAgeDays=r.accountAgeDays))
    return out
