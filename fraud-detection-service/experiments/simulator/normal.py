"""Legitimate behaviour: users, contacts and the transfers / deposits they plan.

Includes legitimate behaviour that looks suspicious (rent to a new landlord, night purchases, group splits, shops paid
by many people and paying out in the evening, month-end drains, long pauses), so models cannot win on one obvious cue.
"""
from dataclasses import dataclass, field

import numpy as np

HOUR, DAY = 3600.0, 86400.0
MIN_TRANSFER, MAX_TRANSFER = 1_000, 50_000_000
MIN_DEPOSIT, MAX_DEPOSIT = 10_000, 100_000_000


@dataclass(slots=True)
class Event:
    """A planned action. `t` is seconds since the local start of day 1; `frac` replaces `amount` by a balance share."""
    t: float
    type: str
    sender: int
    receiver: int
    amount: int = 0
    frac: float = 0.0
    scenario: str = ""
    min_balance: int = 0
    retried: bool = False
    force: bool = False       # always topped up and completed (payments that feed a mule)


@dataclass
class World:
    persona: np.ndarray
    created: np.ndarray               # seconds, negative = before the period
    contacts: list
    weights: list
    shops: np.ndarray
    amount_factor: np.ndarray
    pace_factor: np.ndarray
    mules: np.ndarray | None = None
    involved: set = field(default_factory=set)  # senders already used by a fraud case
    quiet: dict = field(default_factory=dict)   # user -> [(from, to)] without legitimate activity

    def active(self, user: int, t: float) -> bool:
        return t >= self.created[user]

    def is_quiet(self, user: int, t: float) -> bool:
        return any(a <= t < b for a, b in self.quiet.get(user, ()))


def round_amount(x: float, low: int = MIN_TRANSFER, high: int = MAX_TRANSFER) -> int:
    step = 1_000 if x < 1_000_000 else 10_000
    return int(min(max(round(x / step) * step, low), high))


def build_world(cfg, rng: np.random.Generator) -> World:
    n = cfg.users
    names = list(cfg.personas)
    persona = rng.choice(names, size=n, p=[cfg.personas[p]["share"] for p in names])
    persona[:len(names)] = names                       # every persona exists even in tiny runs
    created = -rng.uniform(30 * DAY, 720 * DAY, n)
    new = rng.random(n) < cfg.new_user_share
    created[new] = rng.uniform(0, (cfg.days - 2) * DAY, new.sum())
    shops = np.flatnonzero(persona == "shop")
    contacts, weights = [], []
    for u in range(n):
        k = min(cfg.personas[persona[u]]["contacts"], n - 1)
        c = rng.choice(n - 1, size=k, replace=False)
        c[c >= u] += 1
        w = 1.0 / np.arange(1, k + 1)
        contacts.append(list(map(int, c)))
        weights.append(w / w.sum())
    lo, hi = 1 - cfg.shift, 1 + cfg.shift
    return World(persona, created, contacts, weights, shops, rng.uniform(lo, hi, n), rng.uniform(lo, hi, n))


def random_hour(rng, night_p: float) -> float:
    if rng.random() < night_p:
        return rng.uniform(0, 5)
    return float(np.clip(rng.normal(rng.choice([9.0, 12.5, 19.5], p=[0.3, 0.3, 0.4]), 1.8), 5, 23.98))


def stranger(rng, world: World, user: int) -> int:
    while True:
        v = int(rng.integers(len(world.persona)))
        if v != user:
            return v


def everyday_recipient(rng, cfg, world: World, user: int, stranger_p: float) -> int:
    x = rng.random()
    if x < stranger_p:
        return stranger(rng, world, user)
    if x < stranger_p + cfg.normal["shop_customer_p"]:
        shop = int(world.shops[int(rng.beta(1, 3) * len(world.shops))])   # some shops are much busier
        if shop != user:
            return shop
    return world.contacts[user][int(rng.choice(len(world.contacts[user]), p=world.weights[user]))]


def plan_user(cfg, rng, world: World, user: int) -> list[Event]:
    p, n = cfg.personas[world.persona[user]], cfg.normal
    first_day = max(0, int(np.ceil(world.created[user] / DAY)))
    amount_f, pace_f = world.amount_factor[user], world.pace_factor[user]
    months = cfg.days / 30
    out: list[Event] = []
    at = lambda day: day * DAY + random_hour(rng, p["night_p"]) * HOUR
    any_day = lambda: int(rng.integers(first_day, cfg.days)) if first_day < cfg.days else None

    # opening balance, then income every ~30 days
    opened = max(world.created[user], 0.0)
    out.append(Event(opened + rng.uniform(60, 6 * HOUR), "DEPOSIT", user, user,
                     round_amount(p["income"] * amount_f * rng.lognormal(-0.3, 0.6), MIN_DEPOSIT, MAX_DEPOSIT)))
    for day in range(int(rng.integers(0, 30)), cfg.days, 30):
        if day >= first_day:
            out.append(Event(at(day), "DEPOSIT", user, user,
                             round_amount(p["income"] * amount_f * rng.lognormal(0, 0.25), MIN_DEPOSIT, MAX_DEPOSIT)))

    # everyday transfers
    for day in range(first_day, cfg.days):
        for _ in range(rng.poisson(p["transfers_per_day"] * pace_f * (1.25 if day % 7 >= 5 else 0.9))):
            amount = p["amount"] * amount_f * rng.lognormal(0, p["sigma"])
            out.append(Event(at(day), "TRANSFER", user, everyday_recipient(rng, cfg, world, user, p["stranger_p"]),
                             round_amount(amount)))

    # rent: a landlord who may change (large amount to someone new)
    if rng.random() < p["rent_p"]:
        landlord, rent = stranger(rng, world, user), p["rent"] * amount_f * rng.lognormal(0, 0.35)
        for day in range(int(rng.integers(0, 30)), cfg.days, 30):
            if rng.random() < 0.10:
                landlord = stranger(rng, world, user)
            if day >= first_day:
                out.append(Event(at(day), "TRANSFER", user, landlord, round_amount(rent)))

    if world.persona[user] in ("office", "shop"):
        for _ in range(rng.poisson(n["big_purchase_per_month"] * months)):
            if (d := any_day()) is not None:
                out.append(Event(at(d), "TRANSFER", user, stranger(rng, world, user),
                                 round_amount(rng.uniform(5e6, 25e6) * amount_f)))
    if world.persona[user] in ("office", "student"):
        for _ in range(rng.poisson(n["group_split_per_month"] * months)):
            if (d := any_day()) is not None:
                t0, share = at(d), rng.uniform(50_000, 400_000) * amount_f
                k = min(int(rng.integers(3, 7)), len(world.contacts[user]))
                for v in rng.choice(world.contacts[user], size=k, replace=False):
                    out.append(Event(t0 + rng.uniform(0, 0.9 * HOUR), "TRANSFER", user, int(v), round_amount(share)))
    if world.persona[user] == "shop":
        supplier = world.contacts[user][0]
        for day in range(first_day, cfg.days):
            if rng.random() < n["shop_payout_p"]:
                out.append(Event(day * DAY + rng.uniform(20, 23.5) * HOUR, "TRANSFER", user, supplier,
                                 frac=rng.uniform(0.5, 0.95)))
    for m in range(int(months)):
        day = m * 30 + int(rng.integers(26, 30))
        if day >= first_day and day < cfg.days and rng.random() < n["month_end_drain_p"]:
            out.append(Event(at(day), "TRANSFER", user, world.contacts[user][min(1, len(world.contacts[user]) - 1)],
                             frac=rng.uniform(0.9, 1.0)))
    if world.persona[user] == "light" and cfg.days >= 100 and rng.random() < n["long_pause_p"]:
        a = rng.uniform(5, cfg.days - 90)
        b = a + rng.uniform(60, 85)
        world.quiet.setdefault(user, []).append((a * DAY, b * DAY))
        out.append(Event(b * DAY + rng.uniform(8, 20) * HOUR, "TRANSFER", user, world.contacts[user][0],
                         frac=rng.uniform(0.2, 0.9)))
    return out


def plan_normal(cfg, rng, world: World) -> list[Event]:
    events = [e for u in range(cfg.users) for e in plan_user(cfg, rng, world, u)]
    end = cfg.days * DAY
    return [e for e in events if e.t < end and world.active(e.sender, e.t)]
