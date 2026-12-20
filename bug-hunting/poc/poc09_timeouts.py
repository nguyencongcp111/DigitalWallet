"""PoC09 — distributed failures with short `docker compose pause` windows (always unpaused in `finally`).

a) FDS paused while the OTP is verified           -> Conditional Fail-open fallback, transaction outcome
b) Wallet paused while the OTP is verified (95% of balance transfer):
   - Payment times out on the balance lookup (FDS gets senderBalance=null) and on the ledger transfer
   - the wallet processes the queued request after unpause (Wallet changed, Payment did not get the answer)
   - expected: PROCESSING -> reconciler -> COMPLETED, exactly one posting; check whether BALANCE_DRAIN was evaluated
   control: same 95% transfer without the pause
c) BPS paused while a deposit is confirmed         -> PROCESSING, then reconciler; bank charged once
"""
import os, subprocess, threading, time
os.environ.setdefault("BH_POC", "poc09")
import bh

bh.guard()
COMPOSE = bh.COMPOSE


def pause(svc):
    subprocess.run(COMPOSE + ["pause", svc], check=True, capture_output=True)


def unpause(svc):
    subprocess.run(COMPOSE + ["unpause", svc], capture_output=True)


k = bh.register("K09")
l = bh.register("L09")
bank = bh.link_bank(k)
s, tx = bh.create_deposit(k, bank, 3_000_000, "BUGHUNTER_DEPOSIT_090")
bh.confirm(k, tx, "fund")
ev = {}

# control: 95% of balance transfer, FDS reachable
bal = k.refresh_wallet()
s, tx = bh.create_transfer(k, l.wallet_number, int(bal * 0.95 // 1000 * 1000), "BUGHUNTER_TRANSFER_09C")
ctl = bh.confirm(k, tx, "control")
ev["control_95pct"] = {"tx": tx["transactionId"], "status": ctl["status"], "risk": ctl.get("risk")}
print("control:", ctl["status"], ctl.get("risk"))

# refill for the next steps
s, tx = bh.create_deposit(k, bank, 3_000_000, "BUGHUNTER_DEPOSIT_091")
bh.confirm(k, tx, "refill")

# a) FDS paused
s, tx = bh.create_transfer(k, l.wallet_number, 10_000, "BUGHUNTER_TRANSFER_09A")
code = bh.mail_code(tx["transactionId"])
try:
    pause("fraud-detection-service")
    t0 = time.time()
    r = bh.call("POST", f"/transactions/{tx['transactionId']}/otp/verify", {"otp": code}, token=k.token)
    dt = time.time() - t0
finally:
    unpause("fraud-detection-service")
fa = bh.wait_final(k, tx["transactionId"])
ev["a_fds_paused"] = {"tx": tx["transactionId"], "http": r[0], "seconds": round(dt, 1), "final": fa["status"],
                      "risk": fa.get("risk")}
print("a)", ev["a_fds_paused"])

# b) wallet paused during OTP verification (95% of balance)
bal = k.refresh_wallet()
amount = int(bal * 0.95 // 1000 * 1000)
s, tx = bh.create_transfer(k, l.wallet_number, amount, "BUGHUNTER_TRANSFER_09B")
t = tx["transactionId"]
code = bh.mail_code(t)
before = bh.ledger_state(k, l)
result = {}
try:
    pause("wallet-ledger-service")
    th = threading.Thread(target=lambda: result.update(r=bh.call("POST", f"/transactions/{t}/otp/verify", {"otp": code},
                                                                     token=k.token, timeout=60)))
    t0 = time.time()
    th.start()
    time.sleep(24)                     # Payment: balance lookup (10s) + ledger transfer (10s) time out
    status_during = bh.sql("payment_db", f"SELECT status FROM transactions WHERE transaction_id='{t}'")[0][0]
finally:
    unpause("wallet-ledger-service")
th.join()
http_dt = round(time.time() - t0, 1)
right_after = bh.sql("payment_db", f"SELECT status FROM transactions WHERE transaction_id='{t}'")[0][0]
entries_right_after = bh.postings_for([t])
fb = bh.wait_final(k, t, timeout=90, until=("COMPLETED", "FAILED", "CANCELLED", "EXPIRED"))
after = bh.ledger_state(k, l)
ev["b_wallet_paused"] = {"tx": t, "amount": amount, "balance_before": bal, "client_http": result["r"][0],
                         "client_code": (result["r"][1] or {}).get("code"), "client_seconds": http_dt,
                         "payment_status_during_pause": status_during, "payment_status_after_unpause": right_after,
                         "ledger_entries_after_unpause": entries_right_after, "final": fb["status"],
                         "risk": fb.get("risk"), "ledger_entries_final": bh.postings_for([t]),
                         "before": before, "after": after}
print("b)", {k_: v for k_, v in ev["b_wallet_paused"].items() if k_ not in ("before", "after")})
print("   after:", after)

# c) BPS paused during deposit confirmation
s, tx = bh.create_deposit(k, bank, 500_000, "BUGHUNTER_DEPOSIT_09C")
t = tx["transactionId"]
code = bh.mail_code(t)
result = {}
try:
    pause("bank-payment-simulator")
    th = threading.Thread(target=lambda: result.update(r=bh.call("POST", f"/transactions/{t}/otp/verify", {"otp": code},
                                                                     token=k.token, timeout=60)))
    th.start()
    time.sleep(12)                     # BPS charge times out after 8s
    status_during = bh.sql("payment_db", f"SELECT status, bank_reference FROM transactions WHERE transaction_id='{t}'")[0]
finally:
    unpause("bank-payment-simulator")
th.join()
fc = bh.wait_final(k, t, timeout=90, until=("COMPLETED", "FAILED", "CANCELLED", "EXPIRED"))
bps = subprocess.run(COMPOSE + ["exec", "-T", "bank-payment-simulator", "python", "-c",
                                "import sqlite3,os;c=sqlite3.connect(os.getenv('BPS_DB_PATH','bps.sqlite3'));"
                                f"print(c.execute(\"select count(*), group_concat(status) from payments where payment_request_id='{t}'\").fetchone())"],
                     capture_output=True, text=True).stdout.strip()
ev["c_bps_paused"] = {"tx": t, "client_http": result["r"][0], "client_code": (result["r"][1] or {}).get("code"),
                      "status_during_pause": status_during, "final": fc["status"], "failure": fc.get("failureCode"),
                      "bps_payment_rows": bps, "ledger_entries": bh.postings_for([t]), "ledger": bh.ledger_state(k, l)}
print("c)", ev["c_bps_paused"])
print("evidence:", bh.save("poc09_timeouts", ev))
