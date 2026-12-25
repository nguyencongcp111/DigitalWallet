"""Replay planned events in time order, applying balances, and write the resulting transactions.

python -m experiments.simulator.run --seed 42 [--out datasets/wallet/seed-42] [--shift 0.3]
"""
import argparse
import heapq
from dataclasses import dataclass, replace
from itertools import count
from pathlib import Path

import numpy as np
import pandas as pd

from experiments.simulator import fraud, normal
from experiments.simulator.config import SimConfig, load_config

COLUMNS = ["created_at", "type", "sender_id", "receiver_id", "amount", "fee", "status", "balance_before", "is_fraud",
           "scenario"]


@dataclass(frozen=True)
class SimResult:
    users: pd.DataFrame
    transactions: pd.DataFrame


def _replay(cfg: SimConfig, rng, world, events) -> list[tuple]:
    order = count()
    heap = [(e.t, next(order), e) for e in events]
    heapq.heapify(heap)
    balance = np.zeros(cfg.users, dtype=np.int64)
    statuses, probs = zip(*cfg.normal["not_completed"].items())
    p_not_completed, end, rows = sum(probs), cfg.days * normal.DAY, []

    while heap:
        t, _, e = heapq.heappop(heap)
        is_fraud = e.scenario != "" and e.type == "TRANSFER"
        planned = e.scenario != "" or e.force
        if t >= end or not world.active(e.receiver, t) or (not planned and world.is_quiet(e.sender, t)):
            continue
        have = int(balance[e.sender])
        if e.type == "DEPOSIT":
            balance[e.sender] += e.amount
            rows.append((t, e.type, e.sender, e.receiver, e.amount, 0, "COMPLETED", have, False, ""))
            continue
        amount = normal.round_amount(have * e.frac) if e.frac else e.amount
        if have < e.min_balance:
            continue
        if amount > have:
            if e.frac:
                amount = have // 1_000 * 1_000
                if amount < normal.MIN_TRANSFER:
                    continue
            elif not e.retried and (planned or rng.random() < cfg.normal["topup_p"]):
                # top up first, transfer a few minutes later
                need = normal.round_amount((amount - have) * rng.uniform(1.0, 1.6) + 50_000, normal.MIN_DEPOSIT,
                                           normal.MAX_DEPOSIT)
                heapq.heappush(heap, (t, next(order), normal.Event(t, "DEPOSIT", e.sender, e.sender, need, force=True)))
                later = t + rng.uniform(60, 900)
                e.t, e.retried = later, True
                heapq.heappush(heap, (later, next(order), e))
                continue
            else:
                continue
        status = "COMPLETED"
        if not planned and rng.random() < p_not_completed:
            status = str(rng.choice(statuses, p=np.array(probs) / p_not_completed))
        rows.append((t, e.type, e.sender, e.receiver, amount, 0, status, have, is_fraud, e.scenario))
        if status == "COMPLETED":
            balance[e.sender] -= amount
            balance[e.receiver] += amount
    return rows


def simulate(cfg: SimConfig, seed: int) -> SimResult:
    rng = np.random.default_rng(seed)
    world = normal.build_world(cfg, rng)
    events = normal.plan_normal(cfg, rng, world)
    n_transfers = sum(e.type == "TRANSFER" for e in events)
    events += fraud.plan_fraud(cfg, np.random.default_rng([seed, 1]), world, n_transfers)
    rows = _replay(cfg, rng, world, events)

    start = pd.Timestamp(cfg.start, tz=cfg.timezone).tz_convert("UTC")
    to_ts = lambda s: start + pd.to_timedelta(np.round(np.asarray(s, dtype=float), 3), unit="s").round("ms")
    tx = pd.DataFrame(rows, columns=COLUMNS)
    tx["created_at"] = to_ts(tx["created_at"])
    tx.insert(0, "tx_id", np.arange(len(tx)))
    users = pd.DataFrame({"account_id": np.arange(cfg.users), "persona": world.persona,
                          "created_at": to_ts(np.floor(world.created))})
    return SimResult(users, tx)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--seed", type=int, required=True)
    ap.add_argument("--out", type=Path)
    ap.add_argument("--shift", type=float, default=0.0)
    args = ap.parse_args()
    out = args.out or Path("datasets/wallet") / f"seed-{args.seed}"
    out.mkdir(parents=True, exist_ok=True)
    r = simulate(replace(load_config(), shift=args.shift), args.seed)
    r.users.to_parquet(out / "users.parquet")
    r.transactions.to_parquet(out / "transactions.parquet")
    t = r.transactions[r.transactions.type == "TRANSFER"]
    print(f"{out}: {len(r.transactions):,} transactions, {len(t):,} transfers, fraud {t.is_fraud.mean():.3%}")


if __name__ == "__main__":
    main()
