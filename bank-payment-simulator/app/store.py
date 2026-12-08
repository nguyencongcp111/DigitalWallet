import os
import sqlite3
import threading
from contextlib import contextmanager

_lock = threading.Lock()
_conn: sqlite3.Connection | None = None

SCHEMA = """
CREATE TABLE IF NOT EXISTS bank_accounts (
    bank_code TEXT NOT NULL, account_number TEXT NOT NULL, holder_name TEXT NOT NULL,
    balance INTEGER NOT NULL, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (bank_code, account_number));
CREATE TABLE IF NOT EXISTS links (
    link_reference TEXT PRIMARY KEY, bank_code TEXT NOT NULL, account_number TEXT NOT NULL,
    holder_name TEXT NOT NULL, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE IF NOT EXISTS payments (
    payment_request_id TEXT PRIMARY KEY, bank_code TEXT NOT NULL, account_number TEXT NOT NULL,
    amount INTEGER NOT NULL, description TEXT, status TEXT NOT NULL, reference TEXT,
    failure_code TEXT, reason TEXT, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, refunded_at TEXT);
"""


def connection() -> sqlite3.Connection:
    global _conn
    if _conn is None:
        path = os.getenv("BPS_DB_PATH", "bps.sqlite3")
        _conn = sqlite3.connect(path, check_same_thread=False, isolation_level=None)
        _conn.row_factory = sqlite3.Row
        _conn.executescript(SCHEMA)
    return _conn


@contextmanager
def tx():
    """Serialised write transaction (single-process simulator)."""
    with _lock:
        c = connection()
        c.execute("BEGIN IMMEDIATE")
        try:
            yield c
            c.execute("COMMIT")
        except Exception:
            c.execute("ROLLBACK")
            raise
