"""Wallet features, defined exactly as Payment computes them (RiskService.features).

`build_features` uses only rows created strictly before the scored transfer. F1 adds four history features that Payment
can derive from its `transactions` table; they are adopted only if they prove useful.
"""
import numpy as np
import pandas as pd

F0 = ("amount", "fee", "senderBalance", "newRecipient", "txCountLastHour", "amountLast24h", "hourOfDay",
      "accountAgeDays")
F1 = F0 + ("amountToAvg30d", "distinctRecipients24h", "distinctSendersToReceiver24h", "minutesSinceLastDeposit")
TIMEZONE = "Asia/Ho_Chi_Minh"

MINUTE = 60_000_000_000
HOUR, DAY = 60 * MINUTE, 24 * 60 * MINUTE


def _bounds(history: np.ndarray, now: np.ndarray, window: int):
    """Half-open index ranges of `history` with now - window <= t < now (both arrays sorted)."""
    return np.searchsorted(history, now - window, "left"), np.searchsorted(history, now, "left")


def _window_sum(times, values, now, window):
    lo, hi = _bounds(times, now, window)
    total = np.concatenate([[0.0], np.cumsum(values, dtype=float)])
    return total[hi] - total[lo], hi - lo


def _window_distinct(times, keys, now, window):
    lo, hi = _bounds(times, now, window)
    return [len(set(keys[a:b])) for a, b in zip(lo, hi)]


def build_features(tx: pd.DataFrame, users: pd.DataFrame) -> pd.DataFrame:
    tx = tx.assign(ns=tx.created_at.dt.as_unit("ns").astype("int64"))
    is_transfer = tx.type == "TRANSFER"
    t = tx[is_transfer]
    done = t[t.status == "COMPLETED"]
    moved = t[t.status.isin(["COMPLETED", "PROCESSING"])]
    deposits = tx[(tx.type == "DEPOSIT") & (tx.status == "COMPLETED")]

    x = pd.DataFrame(index=pd.Index(t.tx_id, name="tx_id"), columns=list(F1), dtype=float)
    x["amount"], x["fee"], x["senderBalance"] = (t[c].to_numpy(float) for c in ("amount", "fee", "balance_before"))
    x["hourOfDay"] = t.created_at.dt.tz_convert(TIMEZONE).dt.hour.to_numpy(float)
    opened = t.sender_id.map(users.set_index("account_id").created_at)
    x["accountAgeDays"] = ((t.created_at - opened) // pd.Timedelta(days=1)).to_numpy(float)

    first = done.groupby(["sender_id", "receiver_id"]).ns.min()
    known_since = pd.MultiIndex.from_frame(t[["sender_id", "receiver_id"]]).map(first.to_dict())
    x["newRecipient"] = (~(np.asarray(known_since, dtype=float) < t.ns.to_numpy(float))).astype(float)

    empty = tx.iloc[:0]
    groups = {name: dict(list(df.groupby("sender_id"))) for name, df in
              (("all", tx), ("done", done), ("moved", moved), ("deposits", deposits))}
    for sender, rows in t.groupby("sender_id"):
        now, ids = rows.ns.to_numpy(), rows.tx_id.to_numpy()
        lo, hi = _bounds(groups["all"][sender].ns.to_numpy(), now, HOUR)
        x.loc[ids, "txCountLastHour"] = hi - lo
        m = groups["moved"].get(sender, empty)
        x.loc[ids, "amountLast24h"] = _window_sum(m.ns.to_numpy(), m.amount.to_numpy(), now, DAY)[0]
        d = groups["done"].get(sender, empty)
        total, n = _window_sum(d.ns.to_numpy(), d.amount.to_numpy(), now, 30 * DAY)
        with np.errstate(divide="ignore", invalid="ignore"):
            x.loc[ids, "amountToAvg30d"] = np.where(n > 0, rows.amount.to_numpy(float) * n / total, np.nan)
        x.loc[ids, "distinctRecipients24h"] = _window_distinct(d.ns.to_numpy(), d.receiver_id.to_numpy(), now, DAY)
        dep = groups["deposits"].get(sender, empty).ns.to_numpy()
        last = np.searchsorted(dep, now, "left") - 1
        if len(dep):
            x.loc[ids, "minutesSinceLastDeposit"] = np.where(last >= 0, (now - dep[last]) / MINUTE, np.nan)

    received = dict(list(done.groupby("receiver_id")))
    for receiver, rows in t.groupby("receiver_id"):
        h = received.get(receiver, empty)
        x.loc[rows.tx_id.to_numpy(), "distinctSendersToReceiver24h"] = _window_distinct(
            h.ns.to_numpy(), h.sender_id.to_numpy(), rows.ns.to_numpy(), DAY)
    return x
