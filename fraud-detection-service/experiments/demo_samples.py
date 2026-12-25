"""Draws the fixed demo sample from the test window (seeded, never hand-picked).   python -m experiments.demo_samples

10 frauds spread over the scenarios and 10 normal transfers of at least 5,000,000 VND, which are easy to mistake for fraud.
"""
import json
import uuid

import numpy as np
import pandas as pd

from experiments.features.wallet import F1
from experiments.simulator.fraud import SCENARIOS
from experiments.wallet.run import PRIMARY_SEED, Context, load, write_json

SAMPLE_SEED = 7
INTEGERS = {"txCountLastHour", "hourOfDay", "accountAgeDays", "distinctRecipients24h", "distinctSendersToReceiver24h"}


def draw(test: pd.DataFrame) -> pd.DataFrame:
    rng = np.random.default_rng(SAMPLE_SEED)
    pick = lambda frame, n: frame.iloc[np.sort(rng.choice(len(frame), n, replace=False))]
    first = [pick(test[test.scenario == s], 1) for s in SCENARIOS]
    used = pd.concat(first)
    rest = pick(test[(test.y == 1) & ~test.index.isin(used.index)], 10 - len(used))
    normal = pick(test[(test.y == 0) & (test.amount >= 5_000_000)], 10)
    return pd.concat([used, rest, normal])


def request(row: pd.Series) -> dict:
    fields = {k: None if pd.isna(row[k]) else int(row[k]) if k in INTEGERS else float(row[k]) for k in F1}
    fields["newRecipient"] = bool(row["newRecipient"])
    return {"transactionId": str(uuid.uuid4()), "accountId": str(uuid.uuid4()), "transactionType": "TRANSFER"} | fields


if __name__ == "__main__":
    ctx = Context.full()
    rows = draw(load(ctx, PRIMARY_SEED, allow_test=True).test)
    out = ctx.results / "demo_samples.json"
    write_json(out, [{"scenario": r.scenario or "bình thường", "fraud": bool(r.y), "request": request(r)}
                     for _, r in rows.iterrows()])
    print(f"{out}: {len(json.loads(out.read_text(encoding='utf-8')))} samples")
