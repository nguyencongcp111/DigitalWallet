"""BugHunter PoC helpers — DigitalWallet dev stack on localhost ONLY.

Safety:
  * Refuses to run unless the gateway URL is localhost and the Docker context is local.
  * Every account / transaction created is prefixed BUGHUNTER_ and appended to evidence/inventory.jsonl.
  * Database access is read-only (SET default_transaction_read_only = on).
  * Never writes passwords, OTP codes or tokens to evidence files.
Standard library only.
"""
import http.client
import json
import os
import random
import re
import secrets
import string
import subprocess
import threading
import time
import urllib.parse
import uuid
from pathlib import Path

GATEWAY = ("localhost", 8080)
MAILPIT = ("localhost", 8025)
ROOT = Path(__file__).resolve().parents[2]
COMPOSE = ["docker", "compose", "-f", str(ROOT / "infrastructure" / "compose.yaml")]
EVIDENCE = ROOT / "bug-hunting" / "evidence"
EVIDENCE.mkdir(parents=True, exist_ok=True)
RUN = os.environ.get("BH_RUN") or time.strftime("%m%d%H%M%S")
POC = os.environ.get("BH_POC", "adhoc")
PASSWORD = "Bh!" + secrets.token_urlsafe(12)   # per-process test password, never written anywhere


# ------------------------------------------------------------------ safety guard
def guard():
    ctx = subprocess.run(["docker", "context", "show"], capture_output=True, text=True).stdout.strip()
    ep = subprocess.run(["docker", "context", "inspect", ctx, "--format", "{{.Endpoints.docker.Host}}"],
                        capture_output=True, text=True).stdout.strip()
    if not (ep.startswith("npipe://") or ep.startswith("unix://")):
        raise SystemExit(f"ABORT: docker context {ctx} is not local ({ep})")
    if GATEWAY[0] not in ("localhost", "127.0.0.1"):
        raise SystemExit("ABORT: gateway is not localhost")
    s, _ = call("GET", "/actuator/health", base="raw")
    if s != 200:
        raise SystemExit(f"ABORT: gateway health {s}")


# ------------------------------------------------------------------ HTTP
def call(method, path, body=None, token=None, headers=None, base="api", timeout=40):
    host, port = MAILPIT if base == "mailpit" else GATEWAY
    url = {"api": "/api", "mailpit": "/api/v1", "raw": ""}[base] + path
    h = {"Accept": "application/json"}
    if body is not None:
        h["Content-Type"] = "application/json"
    if token:
        h["Authorization"] = "Bearer " + token
    h.update(headers or {})
    conn = http.client.HTTPConnection(host, port, timeout=timeout)
    try:
        conn.request(method, url, body=json.dumps(body) if body is not None else None, headers=h)
        r = conn.getresponse()
        raw = r.read()
        try:
            data = json.loads(raw) if raw else None
        except ValueError:
            data = {"raw": raw.decode(errors="replace")[:300]}
        return r.status, data
    except (TimeoutError, OSError) as e:
        return 0, {"code": "CLIENT_TIMEOUT", "message": str(e)}
    finally:
        conn.close()


def race(funcs):
    """Run callables at the same instant (barrier) and return their results in order."""
    barrier = threading.Barrier(len(funcs))
    out = [None] * len(funcs)

    def run(i, f):
        barrier.wait()
        out[i] = f()

    ts = [threading.Thread(target=run, args=(i, f)) for i, f in enumerate(funcs)]
    [t.start() for t in ts]
    [t.join() for t in ts]
    return out


def key(kind):
    return f"BUGHUNTER-{kind}-{RUN}-{uuid.uuid4().hex[:12]}"


# ------------------------------------------------------------------ inventory / evidence
def record(kind, ident, label, **extra):
    with open(EVIDENCE / "inventory.jsonl", "a", encoding="utf-8") as f:
        f.write(json.dumps({"run": RUN, "poc": POC, "kind": kind, "id": str(ident), "label": label, **extra},
                           ensure_ascii=False) + "\n")


def save(name, data):
    p = EVIDENCE / f"{name}.json"
    p.write_text(json.dumps(data, ensure_ascii=False, indent=2, default=str), encoding="utf-8")
    return p


# ------------------------------------------------------------------ mail (OTP)
def mail_messages(query):
    _, res = call("GET", "/search?query=" + urllib.parse.quote(query) + "&limit=50", base="mailpit")
    return (res or {}).get("messages") or []


def mail_code(query, min_count=1, timeout=25):
    """Newest 6-digit code in the newest email matching `query`, once at least `min_count` exist."""
    deadline = time.time() + timeout
    while time.time() < deadline:
        msgs = mail_messages(query)
        if len(msgs) >= min_count:
            _, msg = call("GET", "/message/" + msgs[0]["ID"], base="mailpit")
            m = re.search(r"\b(\d{6})\b", (msg or {}).get("Text", ""))
            if m:
                return m.group(1)
        time.sleep(0.5)
    raise RuntimeError("no OTP email for " + query)


def wrong(code):
    return f"{(int(code) + 1 + random.randint(0, 1000)) % 1000000:06d}"


# ------------------------------------------------------------------ users / money
class User:
    def __init__(self, label, email, token, account_id):
        self.label, self.email, self.token, self.account_id = label, email, token, account_id
        self.wallet_id = self.wallet_number = None

    def refresh_wallet(self):
        s, w = call("GET", "/wallets/me", token=self.token)
        self.wallet_id, self.wallet_number = w["walletId"], w["walletNumber"]
        return float(w["balance"])


def register(label, verify=True):
    email = f"bughunter_user_{label.lower()}.{RUN}@example.test"
    s, r = call("POST", "/auth/register", {"fullName": f"BUGHUNTER_USER_{label}", "dob": "1990-01-01",
                                          "email": email, "phoneNumber": "0900000000", "password": PASSWORD})
    if s != 201:
        raise RuntimeError(f"register {label}: {s} {r}")
    u = User(label, email, r["accessToken"], r["account"]["accountId"])
    u.refresh_wallet()
    if verify:   # audit BH-19: an unverified email cannot transact
        call("POST", "/auth/verify-email", {"code": mail_code(email)}, token=u.token)
    record("account", u.account_id, f"BUGHUNTER_USER_{label}", email=email, wallet_id=u.wallet_id,
           wallet_number=u.wallet_number)
    return u


def link_bank(u, bank="VCB"):
    number = "8" + "".join(random.choice(string.digits) for _ in range(10)) + "1"   # never ends in 404/999/000
    s, r = call("POST", "/bank-accounts", {"bankCode": bank, "accountNumber": number}, token=u.token)
    if s not in (200, 201):
        raise RuntimeError(f"link {u.label}: {s} {r}")
    record("linked_bank_account", r["linkedBankAccountId"], f"BUGHUNTER_BANK_{u.label}", bank=bank,
           account_number_masked=r.get("maskedAccountNumber"))
    return r["linkedBankAccountId"]


def wait_final(u, tx_id, timeout=60, until=("COMPLETED", "FAILED", "CANCELLED", "EXPIRED", "PENDING_STEP_UP")):
    deadline = time.time() + timeout
    tx = None
    while time.time() < deadline:
        _, tx = call("GET", f"/transactions/{tx_id}", token=u.token)
        if tx and tx.get("status") in until:
            return tx
        time.sleep(1)
    return tx


def confirm(u, tx, label):
    """OTP (+ simulated step-up if required) until a final status."""
    code = mail_code(tx["transactionId"])
    s, r = call("POST", f"/transactions/{tx['transactionId']}/otp/verify", {"otp": code}, token=u.token)
    t = wait_final(u, tx["transactionId"])
    if t["status"] == "PENDING_STEP_UP":
        call("POST", f"/transactions/{tx['transactionId']}/step-up", {"method": "PASSWORD", "password": PASSWORD},
             token=u.token)   # audit BH-07: password step-up
        t = wait_final(u, tx["transactionId"], until=("COMPLETED", "FAILED", "CANCELLED", "EXPIRED"))
    return t


def create_transfer(u, to_wallet, amount, label, k=None):
    k = k or key("TRANSFER")
    s, r = call("POST", "/transfers", {"receiverWalletNumber": to_wallet, "amount": amount,
                                       "description": label}, token=u.token, headers={"Idempotency-Key": k})
    if s == 201:
        record("transaction", r["transactionId"], label, type="TRANSFER", amount=amount, idempotency_key=k)
    return s, r


def create_deposit(u, bank_id, amount, label, k=None):
    k = k or key("DEPOSIT")
    s, r = call("POST", "/deposits", {"linkedBankAccountId": bank_id, "amount": amount, "description": label},
                token=u.token, headers={"Idempotency-Key": k})
    if s == 201:
        record("transaction", r["transactionId"], label, type="DEPOSIT", amount=amount, idempotency_key=k)
    return s, r


def fund(u, amount, label):
    """Legitimate business flow: link a simulated bank account and deposit (with OTP / step-up)."""
    bank = link_bank(u)
    s, tx = create_deposit(u, bank, amount, label)
    if s != 201:
        raise RuntimeError(f"deposit {label}: {s} {tx}")
    t = confirm(u, tx, label)
    if t["status"] != "COMPLETED":
        raise RuntimeError(f"deposit {label} ended {t['status']} {t.get('failureCode')}")
    return t


# ------------------------------------------------------------------ read-only SQL
def sql(db, query):
    q = "SET default_transaction_read_only = on; " + query
    out = subprocess.run(COMPOSE + ["exec", "-T", "postgres", "psql", "-U", "postgres", "-d", db, "-At", "-F", "|",
                                    "-c", q], capture_output=True, text=True, encoding="utf-8")
    if out.returncode != 0:
        raise RuntimeError(out.stderr)
    return [line.split("|") for line in out.stdout.splitlines() if line and line != "SET"]


def ledger_state(*users):
    """Wallet balance vs ledger-derived balance for the given users + global integrity counters."""
    ids = ",".join(f"'{u.wallet_id}'" for u in users)
    rows = sql("wallet_db", f"""
        SELECT w.wallet_number, w.balance,
               (SELECT coalesce(sum(CASE WHEN e.entry_type='CREDIT' THEN e.amount ELSE -e.amount END),0)
                  FROM ledger_entries e WHERE e.ledger_account_id = w.ledger_account_id)
        FROM wallets w WHERE w.wallet_id IN ({ids})""")
    glob = sql("wallet_db", """
        SELECT (SELECT coalesce(sum(amount),0) FROM ledger_entries WHERE entry_type='DEBIT'),
               (SELECT coalesce(sum(amount),0) FROM ledger_entries WHERE entry_type='CREDIT'),
               (SELECT count(*) FROM wallets w WHERE w.balance <> (SELECT coalesce(sum(CASE WHEN e.entry_type='CREDIT'
                    THEN e.amount ELSE -e.amount END),0) FROM ledger_entries e WHERE e.ledger_account_id=w.ledger_account_id)),
               (SELECT count(*) FROM (SELECT transaction_id FROM ledger_entries GROUP BY 1 HAVING
                    sum(CASE WHEN entry_type='DEBIT' THEN amount ELSE 0 END) <>
                    sum(CASE WHEN entry_type='CREDIT' THEN amount ELSE 0 END)) t),
               (SELECT count(*) FROM wallets WHERE balance < 0)""")[0]
    return {"wallets": [{"wallet": r[0], "balance": r[1], "ledger_balance": r[2], "matched": r[1] == r[2]}
                        for r in rows],
            "global": {"total_debit": glob[0], "total_credit": glob[1], "wallets_out_of_balance": glob[2],
                       "unbalanced_transactions": glob[3], "negative_wallets": glob[4]}}


def postings_for(tx_ids):
    if not tx_ids:
        return {}
    ids = ",".join(f"'{t}'" for t in tx_ids)
    rows = sql("wallet_db", f"SELECT transaction_id, count(*) FROM ledger_entries WHERE transaction_id IN ({ids}) GROUP BY 1")
    return {r[0]: int(r[1]) for r in rows}


def tx_rows(tx_ids):
    ids = ",".join(f"'{t}'" for t in tx_ids)
    rows = sql("payment_db", f"SELECT transaction_id, status, amount, failure_code FROM transactions WHERE transaction_id IN ({ids})")
    return {r[0]: {"status": r[1], "amount": r[2], "failure_code": r[3]} for r in rows}


def summarize(results):
    """[(status, body)] -> {"201": n, "422 OTP_INVALID": n, ...}"""
    c = {}
    for s, b in results:
        k = f"{s} {(b or {}).get('code', '')}".strip()
        c[k] = c.get(k, 0) + 1
    return c
