"""Seven fraud scenarios, described by behaviour (config.yaml), not by the conditions of the rule engine.

The label sits on the transfers made by the fraudster (or by the deceived victim in S3). In S4 only the money the mule
forwards is labelled: the incoming payments look like unreported scams, as they would in practice.
"""
import numpy as np

from experiments.simulator.normal import DAY, HOUR, Event, World, round_amount

SCENARIOS = ("S1", "S2", "S3", "S4", "S5", "S6", "S7")
WINDOWS = ((30, 120), (120, 150), (150, 178))      # day offsets of the training / validation / test periods
EARLIEST_DAY = {"S7": 66}


def pick(rng, world: World, mask, n=1) -> np.ndarray:
    pool = np.flatnonzero(mask)
    return rng.choice(pool, size=min(n, len(pool)), replace=False) if len(pool) else np.array([], dtype=int)


def hour_of_attack(rng, night_p: float) -> float:
    return (rng.uniform(0, 5) if rng.random() < night_p else rng.uniform(7, 23)) * HOUR


def accomplices(rng, world: World, t: float, victim: int, n: int) -> list[int]:
    """Receiving accounts controlled by fraudsters: opened by then, reused across cases."""
    mask = world.mules & (world.created < t)
    mask[victim] = False
    return list(map(int, pick(rng, world, mask, n)))


def established(world: World, t: float, days: float) -> np.ndarray:
    return (world.created < t - days * DAY) & ~world.mules


def s1_drain_fast(rng, cfg, world, day):
    """Account takeover: a few large transfers to new accounts within the hour."""
    c, t0 = cfg.fraud["S1"], day * DAY + hour_of_attack(rng, cfg.fraud["S1"]["night_p"])
    v = int(pick(rng, world, established(world, t0, 20) & (world.persona != "light"))[0])
    to = accomplices(rng, world, t0, v, int(rng.integers(1, 4)))
    times = np.sort(rng.uniform(0, rng.uniform(5, 60) * 60, int(rng.integers(*c["transfers"]))))
    return [Event(t0 + s, "TRANSFER", v, int(rng.choice(to)), frac=rng.uniform(*c["balance_share"]), scenario="S1",
                  min_balance=c["min_balance"]) for s in times]


def s2_drain_slow(rng, cfg, world, day):
    """Account takeover: small transfers over several days, hidden among normal activity."""
    c, t0 = cfg.fraud["S2"], day * DAY
    v = int(pick(rng, world, established(world, t0, 20) & (world.persona != "light"))[0])
    to = accomplices(rng, world, t0, v, int(rng.integers(1, 3)))
    span = rng.uniform(*c["days"])
    return [Event((day + int(rng.uniform(0, span))) * DAY + hour_of_attack(rng, 0.1), "TRANSFER", v,
                  int(rng.choice(to)), frac=rng.uniform(*c["balance_share"]), scenario="S2",
                  min_balance=c["min_balance"]) for _ in range(int(rng.integers(*c["transfers"])))]


def s3_deceived_victim(rng, cfg, world, day):
    """The owner is tricked into one large payment at a normal hour, topping up if necessary."""
    c, t0 = cfg.fraud["S3"], day * DAY + rng.uniform(8, 21) * HOUR
    v = int(pick(rng, world, established(world, t0, 10))[0])
    amount = round_amount(c["amount"] * world.amount_factor[v] * rng.lognormal(0, c["sigma"]))
    return [Event(t0, "TRANSFER", v, accomplices(rng, world, t0, v, 1)[0], amount, scenario="S3")]


def s4_mule(rng, cfg, world, day):
    """Several people pay an account that forwards the money almost at once."""
    c, t0 = cfg.fraud["S4"], day * DAY + rng.uniform(8, 19) * HOUR
    mule = accomplices(rng, world, t0, 0, 1)[0]
    mask = established(world, t0, 5)
    mask[mule] = False
    payers = pick(rng, world, mask, int(rng.integers(*c["payers"])))
    gather = rng.uniform(1, 3) * HOUR
    out = [Event(t0 + rng.uniform(0, gather), "TRANSFER", int(p), mule,
                 round_amount(rng.uniform(*c["payment"]) * world.amount_factor[p]), force=True) for p in payers]
    t1 = t0 + gather + 960          # after every payer had time to top up
    to = accomplices(rng, world, t1, mule, 2)
    for _ in range(int(rng.integers(*c["transfers"]))):
        t1 += rng.uniform(2, 20) * 60
        out.append(Event(t1, "TRANSFER", mule, int(rng.choice(to)), frac=rng.uniform(*c["balance_share"]), scenario="S4",
                         min_balance=c["min_balance"]))
    return out


def s5_new_account(rng, cfg, world, day):
    """Freshly opened account: deposit, then transfer most of it away."""
    c = cfg.fraud["S5"]
    v_pool = pick(rng, world, (world.created >= day * DAY) & (world.created < (day + 6) * DAY) & ~world.mules)
    if not len(v_pool):
        return []
    v = int(v_pool[0])
    t = world.created[v] + rng.uniform(0.2, 36) * HOUR
    to = accomplices(rng, world, t, v, 2)
    out = []
    for _ in range(int(rng.integers(*c["rounds"]))):
        out.append(Event(t, "DEPOSIT", v, v, round_amount(rng.uniform(*c["deposit"])), scenario="S5"))
        for _ in range(int(rng.integers(1, 3))):
            t += rng.uniform(3, 45) * 60
            out.append(Event(t, "TRANSFER", v, int(rng.choice(to)), frac=rng.uniform(*c["balance_share"]),
                             scenario="S5", min_balance=c["min_balance"]))
        t += rng.uniform(1, 20) * HOUR
    return out


def s6_below_thresholds(rng, cfg, world, day):
    """A large sum split into transfers just under round limits, spread over hours to keep the pace low."""
    c, t0 = cfg.fraud["S6"], day * DAY + rng.uniform(7, 12) * HOUR
    v = int(pick(rng, world, established(world, t0, 10))[0])
    to = accomplices(rng, world, t0, v, int(rng.integers(2, 5)))
    limit = rng.choice(c["limits"])
    n = int(rng.integers(*c["transfers"]))
    times = np.sort(rng.uniform(0, rng.uniform(4, 20) * HOUR, n))
    return [Event(t0 + s, "TRANSFER", v, int(rng.choice(to)), round_amount(limit * rng.uniform(0.86, 0.995)),
                  scenario="S6") for s in times]


def s7_dormant(rng, cfg, world, day):
    """An account silent for 60+ days suddenly sends large amounts."""
    c, t0 = cfg.fraud["S7"], day * DAY + hour_of_attack(rng, 0.2)
    gap = rng.uniform(61, min(day - 1, 100))
    a = t0 - gap * DAY
    mask = (world.created < a - DAY) & ~world.mules
    mask[list(world.quiet.keys() | world.involved)] = False
    v = int(pick(rng, world, mask)[0])
    world.quiet.setdefault(v, []).append((a, t0 + 5 * DAY))
    out = [Event(a - 60, "DEPOSIT", v, v, round_amount(rng.uniform(*c["left_over"])))]
    to = accomplices(rng, world, t0, v, 2)
    for _ in range(int(rng.integers(*c["transfers"]))):
        out.append(Event(t0, "TRANSFER", v, int(rng.choice(to)), frac=rng.uniform(*c["balance_share"]), scenario="S7",
                         min_balance=c["min_balance"]))
        t0 += rng.uniform(5, 600) * 60
    return out


PLANNERS = dict(zip(SCENARIOS, (s1_drain_fast, s2_drain_slow, s3_deceived_victim, s4_mule, s5_new_account,
                                s6_below_thresholds, s7_dormant)))


def plan_fraud(cfg, rng, world: World, normal_transfers: int) -> list[Event]:
    if cfg.fraud_rate <= 0:
        return []
    world.mules = rng.random(cfg.users) < cfg.fraud["mule_share"]
    world.mules[pick(rng, world, world.created < 0, 5)] = True      # some mules exist from the start
    target = cfg.fraud_rate * normal_transfers / len(SCENARIOS)
    events = []
    for name, plan in PLANNERS.items():
        earliest, planned, chain, misses = EARLIEST_DAY.get(name, 6), 0, 0, 0
        while planned < target and misses < 200:
            # the first chains guarantee one case per evaluation window, the rest are uniform over the period
            lo, hi = WINDOWS[chain] if chain < len(WINDOWS) else (earliest, WINDOWS[-1][1])
            new = plan(rng, cfg, world, int(rng.integers(max(lo, earliest), hi)))
            n = sum(e.scenario != "" and e.type == "TRANSFER" for e in new)
            if n == 0:
                misses += 1
                continue
            events += new
            world.involved.update(e.sender for e in new)
            planned, chain = planned + n, chain + 1
    return events
