from dataclasses import replace
from functools import lru_cache

from pandas.testing import assert_frame_equal

from experiments.simulator.config import load_config
from experiments.simulator.run import simulate

CFG = replace(load_config(), users=200, days=60, fraud_rate=0.0)


@lru_cache
def sim(seed=1):
    return simulate(CFG, seed)


def replay_balances_ok(tx) -> bool:
    """balance_before must equal the balance obtained by replaying COMPLETED rows in order."""
    balance = {}
    for r in tx.itertuples():
        if balance.get(r.sender_id, 0) != r.balance_before or r.balance_before < 0:
            return False
        if r.status != "COMPLETED":
            continue
        if r.type == "DEPOSIT":
            balance[r.sender_id] = r.balance_before + r.amount
        else:
            if r.amount + r.fee > r.balance_before:
                return False
            balance[r.sender_id] = r.balance_before - r.amount - r.fee
            balance[r.receiver_id] = balance.get(r.receiver_id, 0) + r.amount
    return True


def test_same_seed_same_data():
    again = simulate(CFG, 1)
    assert_frame_equal(sim().transactions, again.transactions)
    assert_frame_equal(sim().users, again.users)
    assert not sim().transactions.equals(sim(2).transactions)


def test_balances_never_negative_and_consistent():
    assert replay_balances_ok(sim().transactions)


def test_amounts_follow_wallet_limits():
    tx = sim().transactions
    t, d = tx[tx.type == "TRANSFER"], tx[tx.type == "DEPOSIT"]
    assert t.amount.between(1_000, 50_000_000).all() and d.amount.between(10_000, 100_000_000).all()
    assert (tx.amount % 1 == 0).all()
    assert (t.sender_id != t.receiver_id).all() and (d.sender_id == d.receiver_id).all()


def test_sorted_and_never_before_account_creation():
    tx, users = sim().transactions, sim().users.set_index("account_id")
    assert tx.created_at.is_monotonic_increasing and tx.tx_id.is_unique
    assert (tx.created_at >= tx.sender_id.map(users.created_at)).all()
    assert (tx.created_at >= tx.receiver_id.map(users.created_at)).all()


def test_all_personas_and_hard_negatives_present():
    r = sim()
    t = r.transactions[r.transactions.type == "TRANSFER"]
    assert set(r.users.persona) == {"student", "office", "shop", "light"}
    assert (t.amount >= 5_000_000).any()  # rent / big purchase
    assert ((t.balance_before > 0) & (t.amount / t.balance_before.where(t.balance_before > 0) >= 0.9)).any()
    assert t.created_at.dt.tz_convert("Asia/Ho_Chi_Minh").dt.hour.isin(range(0, 5)).any()
    assert not r.transactions.is_fraud.any() and (r.transactions.scenario == "").all()
