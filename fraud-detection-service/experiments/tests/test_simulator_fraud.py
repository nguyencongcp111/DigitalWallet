from dataclasses import replace
from functools import lru_cache

import numpy as np
import pandas as pd

from experiments.features.rules import rule_scores
from experiments.features.wallet import build_features
from experiments.simulator.config import load_config
from experiments.simulator.fraud import SCENARIOS
from experiments.simulator.normal import build_world
from experiments.simulator.run import simulate

CFG = replace(load_config(), users=600, days=180, fraud_rate=0.005)


@lru_cache
def sim():
    return simulate(CFG, 1)


def transfers():
    tx = sim().transactions
    return tx[tx.type == "TRANSFER"]


def day(t):
    start = pd.Timestamp(CFG.start, tz=CFG.timezone)
    return (t.created_at.dt.tz_convert(CFG.timezone) - start).dt.days + 1


def test_rate_and_every_scenario_present():
    tx, t = sim().transactions, transfers()
    assert 0.003 <= t.is_fraud.mean() <= 0.007
    assert set(t[t.is_fraud].scenario) == set(SCENARIOS)
    assert (tx[~tx.is_fraud].scenario == "").all()
    assert not tx[tx.type == "DEPOSIT"].is_fraud.any()


def test_every_scenario_in_train_val_and_test_windows():
    t = transfers()
    for lo, hi in ((31, 120), (121, 150), (151, 180)):
        assert set(t[t.is_fraud & day(t).between(lo, hi)].scenario) == set(SCENARIOS), (lo, hi)


def test_no_scenario_dominates():
    share = transfers().query("is_fraud").scenario.value_counts(normalize=True)
    assert share.min() >= 0.05 and share.max() <= 0.35


def test_evasive_scenarios_mostly_avoid_high_rule_level():
    r = sim()
    x = build_features(r.transactions, r.users)
    scenario = r.transactions.set_index("tx_id").scenario.loc[x.index]
    evasive = x[scenario.isin(["S2", "S3", "S6"])]
    assert (rule_scores(evasive) >= 0.70).mean() < 0.30


def test_mules_collect_from_several_senders_before_forwarding():
    t = transfers()
    done = t[t.status == "COMPLETED"]
    for mule, out in t[t.scenario == "S4"].groupby("sender_id"):
        first = out.created_at.min()
        window = done[(done.receiver_id == mule) & done.created_at.between(first - pd.Timedelta("5h"), first)]
        assert window.sender_id.nunique() >= 3


def test_dormant_accounts_were_silent_for_60_days():
    tx = sim().transactions
    s7 = tx[tx.scenario == "S7"]
    assert len(s7)
    for user, out in s7.groupby("sender_id"):
        first = out.created_at.min()
        before = tx[(tx.sender_id == user) & (tx.created_at < first)].created_at.max()
        assert (first - before) >= pd.Timedelta("60D")


def test_new_accounts_in_s5_are_young():
    users = sim().users.set_index("account_id").created_at
    s5 = transfers().query("scenario == 'S5'")
    assert ((s5.created_at - s5.sender_id.map(users)) <= pd.Timedelta("8D")).all()


def test_shift_changes_amounts_and_pace_per_user():
    w = build_world(replace(CFG, shift=0.3), np.random.default_rng(1))
    for f in (w.amount_factor, w.pace_factor):
        assert 0.7 <= f.min() < 0.75 and 1.25 < f.max() <= 1.3
    assert (build_world(CFG, np.random.default_rng(1)).amount_factor == 1).all()
