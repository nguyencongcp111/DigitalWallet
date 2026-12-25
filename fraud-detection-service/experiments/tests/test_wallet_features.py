import json
from dataclasses import replace
from functools import lru_cache
from pathlib import Path

import numpy as np
import pandas as pd
import pytest
from pandas.testing import assert_frame_equal

from experiments.features.rules import rule_scores
from experiments.features.wallet import F0, F1, build_features
from experiments.simulator.config import load_config
from experiments.simulator.run import simulate

PY_CASES = Path(__file__).parents[1] / "features" / "parity_cases.json"
JAVA_CASES = Path(__file__).parents[3] / "backend/payment-service/src/test/resources/parity_cases.json"
CASES = json.loads(PY_CASES.read_text(encoding="utf-8"))


@lru_cache
def sim():
    r = simulate(replace(load_config(), users=300, days=60), 3)
    return r.transactions, r.users


def frames(case):
    tx = pd.DataFrame([{"tx_id": t["id"], "created_at": t["created_at"], "type": t["type"], "sender_id": t["sender"],
                        "receiver_id": t["receiver"], "amount": t["amount"], "fee": 0, "status": t["status"],
                        "balance_before": t["balance_before"]} for t in case["transactions"]])
    users = pd.DataFrame([{"account_id": u["id"], "created_at": u["created_at"]} for u in case["users"]])
    for df in (tx, users):
        df["created_at"] = pd.to_datetime(df["created_at"], utc=True, format="ISO8601")
    return tx.sort_values(["created_at", "tx_id"]), users


@pytest.mark.parametrize("case", CASES, ids=lambda c: c["name"])
def test_matches_hand_computed_values(case):
    row = build_features(*frames(case)).loc[case["target"]]
    expected = {k: np.nan if v is None else float(v) for k, v in case["expected"].items()}
    assert set(expected) == set(F1)
    assert {k: row[k] for k in F1} == pytest.approx(expected, nan_ok=True)


def test_feature_sets_are_nested_and_one_row_per_transfer():
    tx, users = sim()
    x = build_features(tx, users)
    assert F1[: len(F0)] == F0 and list(x.columns) == list(F1)
    assert list(x.index) == list(tx[tx.type == "TRANSFER"].tx_id)


def test_no_future_leakage():
    tx, users = sim()
    cut = tx.created_at.quantile(0.6)
    past = tx[tx.created_at <= cut]
    x_past = build_features(past, users)
    assert len(x_past) > 1000
    assert_frame_equal(build_features(tx, users).loc[x_past.index], x_past)


@pytest.mark.skipif(not JAVA_CASES.exists(), reason="backend/ not mounted")
def test_java_copy_is_identical():
    norm = lambda p: p.read_bytes().replace(b"\r\n", b"\n")
    assert norm(PY_CASES) == norm(JAVA_CASES)


def test_rule_scores_match_the_running_engine():
    x = pd.DataFrame([dict.fromkeys(F1, 0.0) | {"amount": 25e6, "senderBalance": 26e6, "newRecipient": 1.0,
                                                "hourOfDay": 10, "accountAgeDays": 0},
                      dict.fromkeys(F1, 0.0) | {"amount": 1e5, "senderBalance": np.nan, "hourOfDay": 10,
                                                "accountAgeDays": 50}])
    assert list(rule_scores(x)) == [1.0, 0.0]   # .35 + .25 + .15 + .10 + .15
