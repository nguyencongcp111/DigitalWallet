#!/usr/bin/env python3
"""End-to-end test of the running stack (docker compose up) through the API Gateway.

Reads OTP / verification codes from Mailpit. Standard library only.

    python scripts/development/e2e_test.py                 # main scenarios
    python scripts/development/e2e_test.py --fds-outage    # + Conditional Fail-open (stops/starts FDS)
    python scripts/development/e2e_test.py --admin-only    # only the admin console scenario
"""
import argparse
import json
import os
import random
import re
import secrets
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
import uuid

# 127.0.0.1, not localhost: the ports are published on IPv4 only and Windows loses 2 s per request trying ::1 first.
GATEWAY = os.getenv("GATEWAY_URL", "http://127.0.0.1:8080")
MAILPIT = os.getenv("MAILPIT_URL", "http://127.0.0.1:8025")
COMPOSE_DIR = os.path.join(os.path.dirname(__file__), "..", "..", "infrastructure")


def env_value(name):
    """Environment variable, else infrastructure/.env (created by scripts/development/init_env.py)."""
    if os.getenv(name):
        return os.getenv(name)
    try:
        with open(os.path.join(COMPOSE_DIR, ".env"), encoding="utf-8") as f:
            for line in f:
                if line.startswith(name + "="):
                    return line.split("=", 1)[1].strip()
    except FileNotFoundError:
        pass
    sys.exit(f"{name} not found: run python scripts/development/init_env.py first")


INTERNAL_TOKEN = env_value("INTERNAL_TOKEN")
# Password of the throwaway test accounts: random per run (no credential literal in the repo), or E2E_PASSWORD.
TEST_PASSWORD = os.getenv("E2E_PASSWORD") or "E2e-" + secrets.token_urlsafe(16)

passed = 0


def check(cond, msg):
    global passed
    if not cond:
        print(f"  FAIL  {msg}")
        sys.exit(1)
    passed += 1
    print(f"  ok    {msg}")


def call(method, path, body=None, token=None, headers=None, base=GATEWAY):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(base + path, data=data, method=method)
    if data is not None:
        req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    for k, v in (headers or {}).items():
        req.add_header(k, v)
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            raw = r.read()
            return r.status, (json.loads(raw) if raw else None)
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw.decode(errors="replace")}


def mail_code(query, pattern=r"\b(\d{6})\b", timeout=20):
    """Newest 6-digit code from the newest email matching `query`."""
    deadline = time.time() + timeout
    while time.time() < deadline:
        _, res = call("GET", "/api/v1/search?query=" + urllib.request.quote(query), base=MAILPIT)
        msgs = (res or {}).get("messages") or []
        if msgs:
            _, msg = call("GET", "/api/v1/message/" + msgs[0]["ID"], base=MAILPIT)
            m = re.search(pattern, msg.get("Text", ""))
            if m:
                return m.group(1)
        time.sleep(0.5)
    raise RuntimeError("no email for " + query)


def mail_count(query):
    _, res = call("GET", "/api/v1/search?query=" + urllib.request.quote(query), base=MAILPIT)
    return len((res or {}).get("messages") or [])


def wait_mail_count(query, n, timeout=20):
    deadline = time.time() + timeout
    while time.time() < deadline:
        if mail_count(query) >= n:
            return True
        time.sleep(0.5)
    return False


def register(name):
    email = f"e2e.{uuid.uuid4().hex[:10]}@example.test"
    s, r = call("POST", "/api/auth/register", {
        "fullName": name, "dob": "1999-05-20", "email": email, "phoneNumber": "0901234567", "password": TEST_PASSWORD})
    check(s == 201, f"register {name} ({email})")
    return {"email": email, "token": r["accessToken"], "name": name}


def balance(user):
    return float(call("GET", "/api/wallets/me", token=user["token"])[1]["balance"])


def create_and_confirm(user, path, body, otp=True, wrong_first=False):
    key = str(uuid.uuid4())
    s, tx = call("POST", path, body, token=user["token"], headers={"Idempotency-Key": key})
    if s != 201:
        return s, tx, key
    if not otp:
        return s, tx, key
    code = mail_code(tx["transactionId"])
    if wrong_first:
        bad = f"{(int(code) + 1) % 1000000:06d}"
        s2, r2 = call("POST", f"/api/transactions/{tx['transactionId']}/otp/verify", {"otp": bad}, token=user["token"])
        check(s2 == 422 and r2["code"] == "OTP_INVALID", "wrong OTP rejected with remaining attempts")
    s, tx = call("POST", f"/api/transactions/{tx['transactionId']}/otp/verify", {"otp": code}, token=user["token"])
    if s == 200:   # audit BH-08: risk evaluation / execution run in the background; wait for the outcome
        tx = wait_final(user, tx["transactionId"])
    return s, tx, key


def wait_final(user, tx_id, timeout=30,
               until=("COMPLETED", "FAILED", "CANCELLED", "EXPIRED", "PENDING_STEP_UP", "NEEDS_REVIEW")):
    deadline = time.time() + timeout
    while time.time() < deadline:
        _, tx = call("GET", f"/api/transactions/{tx_id}", token=user["token"])
        if tx["status"] in until:
            return tx
        time.sleep(1)
    return tx


def ledger_integrity():
    out = subprocess.run(
        ["docker", "compose", "exec", "-T", "wallet-ledger-service", "wget", "-qO-",
         "--header", f"X-Internal-Token: {INTERNAL_TOKEN}", "http://localhost:8080/internal/ledger/integrity"],
        cwd=COMPOSE_DIR, capture_output=True, text=True, timeout=60)
    return json.loads(out.stdout)


def compose(*args):
    subprocess.run(["docker", "compose", *args], cwd=COMPOSE_DIR, check=True, capture_output=True, timeout=180)


def wait_for_fds(timeout=40):
    """The next scenarios expect scored transfers, so a restarted FDS must answer Payment first."""
    deadline = time.time() + timeout
    while time.time() < deadline:
        out = subprocess.run(["docker", "compose", "exec", "-T", "payment-service", "wget", "-qO-",
                              "http://fraud-detection-service:8000/health"], cwd=COMPOSE_DIR, capture_output=True, timeout=30)
        if out.returncode == 0:
            return
        time.sleep(0.5)
    raise RuntimeError("FDS did not come back")


def risk_evaluations(tx_id):
    """Read-only look at what Payment recorded for a transaction."""
    sql = (f"select coalesce(json_agg(r order by created_at), '[]') from risk_evaluations r "
           f"where transaction_id = '{uuid.UUID(tx_id)}'")
    out = subprocess.run(["docker", "compose", "exec", "-T", "-e", "PGOPTIONS=-c default_transaction_read_only=on",
                          "postgres", "psql", "-U", "postgres", "-d", "payment_db", "-At", "-c", sql],
                         cwd=COMPOSE_DIR, capture_output=True, text=True, encoding="utf-8", timeout=60, check=True)
    return json.loads(out.stdout)


def get_text(path, token):
    req = urllib.request.Request(GATEWAY + path, headers={"Authorization": "Bearer " + token})
    with urllib.request.urlopen(req, timeout=30) as r:
        return r.read().decode()


def mark_stuck(tx_id, status="PENDING_OTP"):
    """Puts a transaction of this test into the state left by ten failed automatic attempts (BH-13)."""
    sql = (f"update transactions set status = 'NEEDS_REVIEW', processing_attempts = 10, failure_code = 'RETRIES_EXHAUSTED', "
           f"failure_reason = 'E2E', bank_reference = null where transaction_id = '{uuid.UUID(tx_id)}' and status = '{status}'")
    out = subprocess.run(["docker", "compose", "exec", "-T", "postgres", "psql", "-U", "postgres", "-d", "payment_db", "-At",
                          "-c", sql], cwd=COMPOSE_DIR, capture_output=True, text=True, encoding="utf-8", timeout=60, check=True)
    return out.stdout.strip() == "UPDATE 1"


def admin_console():
    """Blind labelling, comparison, retry and ledger check. Labels only the transfer it creates."""
    print("== Admin console: access")
    user, friend = register("Quản Trị Thử"), register("Người Nhận Thử")
    for u in (user, friend):
        s, _ = call("POST", "/api/auth/verify-email", {"code": mail_code(u["email"])}, token=u["token"])
        check(s == 200, f"verify {u['name']}")
    wallet = call("GET", "/api/wallets/me", token=friend["token"])[1]["walletNumber"]
    for path in ("/api/admin/cases", "/api/%61dmin/cases", "/api/admin/ledger/integrity"):
        s, r = call("GET", path, token=user["token"], headers={"X-Account-Role": "ADMIN"})
        check(s == 403 and r["code"] == "FORBIDDEN", f"ordinary user on {path} -> 403, forged role header ignored")
    check(call("GET", "/api/admin/cases")[0] == 401, "no token -> 401")
    s, r = call("POST", "/api/auth/login", {"email": os.getenv("ADMIN_EMAIL", "admin@digital-wallet.local"),
                                             "password": env_value("ADMIN_PASSWORD")})
    check(s == 200 and r["account"]["role"] == "ADMIN", "administrator logs in")
    admin = r["accessToken"]

    print("== Admin console: blind labelling")
    s, bank = call("POST", "/api/bank-accounts", {"bankCode": "VCB", "accountNumber": f"{random.randint(10**8, 10**9 - 1)}001"},
                   token=user["token"])
    s, tx, _ = create_and_confirm(user, "/api/deposits", {"linkedBankAccountId": bank["linkedBankAccountId"], "amount": 25000000})
    check(tx["status"] == "COMPLETED", "deposit 25,000,000")
    deposit = tx["transactionId"]
    s, tx, _ = create_and_confirm(user, "/api/transfers", {"receiverWalletNumber": wallet, "amount": 20000000})
    tid = tx["transactionId"]
    check(tx["status"] == "PENDING_STEP_UP", "20,000,000 to a new recipient waits for step-up (rules HIGH)")
    s, queue = call("GET", "/api/admin/cases", token=admin)
    check(s == 200 and any(c["transactionId"] == tid for c in queue["items"]), "the transfer is in the labelling queue")
    s, case = call("GET", f"/api/admin/cases/{tid}", token=admin)
    seen = json.dumps([queue, case])
    hidden = [w for w in ("score", "level", "reasons", "group", "status", "stepUp", "PENDING", "HIGH", "FDS", "wallet-rf",
                          user["email"], user["name"], friend["name"], wallet) if w in seen]
    check(s == 200 and not hidden, f"nothing about the machine or the people before a label {hidden or ''}")
    check(case["evidence"]["balanceLeftPercent"] == 20.0 and "timesAverage30d" not in case["evidence"],
          "evidence: 20% of the balance left, no average without history")
    s, before = call("GET", "/api/admin/comparison", token=admin)
    answers = []
    threads = [threading.Thread(target=lambda: answers.append(call(
        "POST", f"/api/admin/cases/{tid}/labels", {"label": "FRAUD", "note": "ghi chú E2E"}, token=admin))) for _ in range(2)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    answers.sort(key=lambda x: x[0])
    check([a[0] for a in answers] == [200, 409] and answers[1][1]["code"] == "ALREADY_LABELLED",
          "two labels at the same moment: one stored, one refused")
    reveal = answers[0][1]
    check(reveal["status"] == "PENDING_STEP_UP" and reveal["rules"]["level"] == "HIGH" and reveal["rules"]["verdict"] == "HIT"
          and reveal["model"]["name"], "the label reveals rules, model and status")
    s, r = call("POST", f"/api/admin/cases/{tid}/labels", {"label": "NORMAL", "correction": True}, token=admin)
    check(s == 200 and [x["blind"] for x in r["labels"]] == [True, False], "a correction is kept next to the blind label")
    s, after = call("GET", "/api/admin/comparison?version=" + reveal["model"]["name"], token=admin)
    old = before["labelled"] if before.get("model") == after["model"] else 0
    check(after["labelled"] == old + 1 and after["matrix"], "the comparison counts the blind label once")
    s, r = call("GET", f"/api/admin/cases?state=labelled&label=NORMAL&rules=HIGH&version={reveal['model']['name']}", token=admin)
    check(any(c["transactionId"] == tid for c in r["items"]), "labelled cases can be filtered")
    csv = get_text("/api/admin/labels.csv", admin)
    row = next(line for line in csv.splitlines() if line.startswith(tid))
    check(row.endswith("FRAUD,NORMAL") and "accountId" not in csv and "E2E" not in csv, "CSV has the case, no account, no note")
    call("POST", f"/api/transactions/{tid}/cancel", token=user["token"])

    print("== Admin console: stuck transactions and ledger")
    s, r = call("POST", f"/api/admin/stuck/{tid}/retry", token=admin)
    check(s == 409 and r["code"] == "NOT_STUCK", "only a stuck transaction can be retried")
    s, tx, _ = create_and_confirm(user, "/api/transfers", {"receiverWalletNumber": wallet, "amount": 50000}, otp=False)
    tid = tx["transactionId"]
    check(call("GET", f"/api/admin/stuck/{tid}", token=admin)[0] == 404, "the status of other transactions stays private")
    check(mark_stuck(tid), "a transfer of this test is put in NEEDS_REVIEW")
    s, r = call("GET", "/api/admin/stuck", token=admin)
    first = next((x for x in r if x["transactionId"] == tid), None)
    check(first and first["attempts"] == 10 and first["retries"] == 0, "it is listed as stuck, never retried")
    s, r = call("GET", "/api/admin/summary", token=admin)
    check(s == 200 and r["stuck"] >= 1 and r["labelledCases"] >= 1, "summary counts it, and the labelled case")
    funds = balance(user)
    codes = sorted([call("POST", f"/api/admin/stuck/{tid}/retry", token=admin)[0] for _ in range(2)])
    check(codes == [202, 409], "retry accepted once, the second click is refused")
    tx = wait_final(user, tid)
    check(tx["status"] == "COMPLETED" and balance(user) == funds - 50000, "the retry completes it and money moves once")
    s, r = call("GET", f"/api/admin/stuck/{tid}", token=admin)
    check(s == 200 and r["status"] == "COMPLETED", "the administrator sees the outcome")
    check(mark_stuck(tid, "COMPLETED"), "the same transfer is put back in NEEDS_REVIEW")
    s, r = call("GET", "/api/admin/stuck", token=admin)
    again = next(x for x in r if x["transactionId"] == tid)
    check(again["stuckSince"] == first["stuckSince"] and again["retries"] == 1 and again["lastRetryAt"],
          "a retry that did not settle it keeps the waiting time and is counted")
    funds = balance(user)
    s, _ = call("POST", f"/api/admin/stuck/{tid}/retry", token=admin)
    check(s == 202 and wait_final(user, tid)["status"] == "COMPLETED" and balance(user) == funds,
          "a second retry completes it without moving money again")
    # The bank charged the deposit, its answer was lost, and the owner unlinked the bank account since.
    check(mark_stuck(deposit, "COMPLETED"), "a charged deposit without its bank reference is put in NEEDS_REVIEW")
    s, _ = call("DELETE", f"/api/bank-accounts/{bank['linkedBankAccountId']}", token=user["token"])
    funds = balance(user)
    s, _ = call("POST", f"/api/admin/stuck/{deposit}/retry", token=admin)
    tx = wait_final(user, deposit)
    check(s == 202 and tx["status"] == "COMPLETED" and balance(user) == funds,
          "bank account unlinked: the retry asks the bank, completes, and credits nothing twice")
    s, r = call("GET", "/api/admin/ledger/integrity", token=admin)
    check(s == 200 and r["ok"] and r["checkedAt"], "ledger balanced")
    check(call("GET", "/api/wallets/me", token=admin)[0] == 404, "the administrator has no wallet")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--fds-outage", action="store_true")
    ap.add_argument("--admin-only", action="store_true")
    args = ap.parse_args()

    if args.admin_only:
        admin_console()
        print(f"\nALL {passed} CHECKS PASSED")
        return

    print("== Gateway security")
    s, _ = call("GET", "/api/wallets/me")
    check(s == 401, "no token -> 401")
    s, _ = call("GET", "/api/wallets/me", headers={"X-Account-Id": str(uuid.uuid4())})
    check(s == 401, "spoofed X-Account-Id without token -> 401")
    s, _ = call("GET", "/api/wallets/me", token="not.a.jwt")
    check(s == 401, "invalid token -> 401")

    print("== UC06/UC03 Register, profile, wallet")
    a = register("Nguyễn Văn An")
    b = register("Trần Thị Bình")
    c = register("Lê Văn Cường")
    s, me = call("GET", "/api/auth/me", token=a["token"])
    check(s == 200 and me["emailVerified"] is False and "passwordHash" not in me, "profile without password hash")
    code = mail_code(a["email"])
    s, me = call("POST", "/api/auth/verify-email", {"code": code}, token=a["token"])
    check(s == 200 and me["emailVerified"] is True, "email verified with code from Mailpit")
    s, w = call("GET", "/api/wallets/me", token=a["token"])
    check(s == 200 and len(w["walletNumber"]) == 10 and float(w["balance"]) == 0, "wallet created with 0 balance")
    wallet_a = w["walletNumber"]
    wallet_b = call("GET", "/api/wallets/me", token=b["token"])[1]["walletNumber"]
    wallet_c = call("GET", "/api/wallets/me", token=c["token"])[1]["walletNumber"]
    s, _ = call("POST", "/api/auth/login", {"email": a["email"], "password": "wrong-password"})
    check(s == 401, "wrong password -> 401")

    print("== Notifications + UC11/UC12/UC13 (OTPChallenge, purpose EMAIL_VERIFICATION)")
    s, n = call("GET", "/api/notifications", token=a["token"])
    check(s == 200 and any(x["type"] == "EMAIL_VERIFIED" for x in n["items"])
          and all(x["read"] for x in n["items"] if x["action"] == "VERIFY_EMAIL"),
          "verification resolves the VERIFY_EMAIL notification and adds EMAIL_VERIFIED")
    s, r = call("POST", "/api/auth/verify-email/otp", token=a["token"])
    check(s == 422 and r["code"] == "ALREADY_VERIFIED", "UC12: no OTP for an already verified email")
    s, n = call("GET", "/api/notifications", token=c["token"])
    check(n["unreadCount"] >= 1 and n["items"][0]["action"] == "VERIFY_EMAIL", "new account gets a VERIFY_EMAIL notification")
    s, r = call("POST", "/api/auth/verify-email/otp", token=c["token"])
    check(s == 429 and r["code"] == "RESEND_TOO_SOON", "UC12: resend cooldown right after the default OTP")
    code_c = mail_code(c["email"])
    bad = f"{(int(code_c) + 1) % 1000000:06d}"
    s, r = call("POST", "/api/auth/verify-email", {"code": bad}, token=c["token"])
    check(s == 422 and r["code"] == "OTP_INVALID" and "4" in r["message"], "UC13: wrong code counts an attempt")
    s, me = call("POST", "/api/auth/verify-email", {"code": code_c}, token=c["token"])
    check(s == 200 and me["emailVerified"], "UC13: correct code verifies the email")
    s, r = call("POST", "/api/auth/verify-email", {"code": code_c}, token=c["token"])
    check(s == 200 and r["emailVerified"], "verifying again is a no-op once verified")

    print("== UC10 Edit account information")
    s, r = call("PUT", "/api/auth/me", {"fullName": "", "email": b["email"]}, token=b["token"])
    check(s == 400, "invalid fields rejected")
    for dob, ok in (("1929-12-31", False), ("1930-01-01", True), ("2999-01-01", False)):
        s, r = call("PUT", "/api/auth/me", {"fullName": "Trần Thị Bình", "dob": dob, "email": b["email"]}, token=b["token"])
        check((s == 200) == ok, f"date of birth {dob} {'accepted' if ok else 'rejected'} (1930 .. today)")
    s, r = call("PUT", "/api/auth/me", {"fullName": "Trần Thị Bình", "email": a["email"]}, token=b["token"])
    check(s == 409 and r["code"] == "EMAIL_EXISTS", "email already used by another account -> 409")
    s, r = call("PUT", "/api/auth/me", {"fullName": "Trần Thị Bình", "phoneNumber": "0912345678",
                                         "email": b["email"]}, token=b["token"])
    check(s == 200 and not r["emailChanged"] and r["account"]["phoneNumber"] == "0912345678", "update phone, same email")
    new_email = "new." + b["email"]
    s, r = call("PUT", "/api/auth/me", {"fullName": "Trần Thị Bình", "email": new_email.upper()}, token=b["token"])
    check(s == 200 and r["emailChanged"] and r["account"]["email"] == new_email
          and r["account"]["emailVerified"] is False and r["emailOtp"], "new email -> unverified + OTP sent to it")
    old_token, b["token"] = b["token"], r["accessToken"]
    s, r = call("GET", "/api/wallets/me", token=old_token)
    check(s == 401 and r["code"] == "TOKEN_REVOKED", "email change revokes older tokens; a fresh token is returned (BH-11)")
    s, n = call("GET", "/api/notifications", token=b["token"])
    types = [x["type"] for x in n["items"]]
    check("PROFILE_UPDATED" in types and n["items"][0]["action"] == "VERIFY_EMAIL", "UC10 notifications created")
    s, me = call("POST", "/api/auth/verify-email", {"code": mail_code(new_email)}, token=b["token"])
    check(s == 200 and me["emailVerified"], "new email verified with OTP sent to the new address")
    s, _ = call("POST", "/api/auth/login", {"email": b["email"], "password": TEST_PASSWORD})
    check(s == 401, "old email can no longer log in")
    s, r = call("POST", "/api/auth/login", {"email": new_email, "password": TEST_PASSWORD})
    check(s == 200, "login with the new email")
    b["email"] = new_email

    print("== UC08/UC09 Linked bank accounts (BPS)")
    acct_no = f"{random.randint(10**8, 10**9 - 1)}001"
    s, lba = call("POST", "/api/bank-accounts", {"bankCode": "VCB", "accountNumber": acct_no}, token=a["token"])
    check(s == 201 and lba["accountHolderName"] == "NGUYEN VAN AN" and lba["isDefault"], "link approved by BPS, default")
    s, r = call("POST", "/api/bank-accounts", {"bankCode": "VCB", "accountNumber": acct_no}, token=b["token"])
    check(s == 409 and r["code"] == "ACCOUNT_ALREADY_LINKED", "same bank account cannot be linked to another wallet")
    s, r = call("POST", "/api/bank-accounts", {"bankCode": "VCB", "accountNumber": "123456404"}, token=a["token"])
    check(s == 422 and r["code"] == "BANK_ACCOUNT_NOT_FOUND", "BPS: unknown account rejected")
    s, r = call("POST", "/api/bank-accounts", {"bankCode": "TCB", "accountNumber": "123456999"}, token=a["token"])
    check(s == 422 and r["code"] == "BANK_LINK_REJECTED", "BPS: link rejected")
    s, lst = call("GET", "/api/bank-accounts", token=a["token"])
    check(s == 200 and len(lst) == 1, "list linked accounts")

    print("== UC07 Deposit")
    s, tx, key = create_and_confirm(a, "/api/deposits", {"linkedBankAccountId": lba["linkedBankAccountId"], "amount": 2000000})
    check(s == 200 and tx["status"] == "COMPLETED" and tx["bankReference"], "deposit 2,000,000 completed with bank reference")
    row = risk_evaluations(tx["transactionId"])[-1]
    check(row["evaluation_status"] == "EVALUATED", f"deposit evaluated by FDS ({row['risk_level']})")
    s, again = call("POST", "/api/deposits", {"linkedBankAccountId": lba["linkedBankAccountId"], "amount": 2000000},
                    token=a["token"], headers={"Idempotency-Key": key})
    check(again["transactionId"] == tx["transactionId"], "same Idempotency-Key returns the same transaction")
    s, r = call("POST", "/api/deposits", {"linkedBankAccountId": lba["linkedBankAccountId"], "amount": 3000000},
                token=a["token"], headers={"Idempotency-Key": key})
    check(s == 409, "Idempotency-Key reused with different data -> 409")
    check(balance(a) == 2000000, "balance A = 2,000,000 (no duplicate credit)")

    print("== UC01/UC02 Transfer with OTP")
    s, rec = call("GET", f"/api/transfers/recipient?walletNumber={wallet_b}", token=a["token"])
    check(s == 200 and rec["fullName"] == "TRẦN THỊ BÌNH", "recipient lookup shows name")
    s, r = call("GET", "/api/transfers/recipient?walletNumber=0000000000", token=a["token"])
    check(s == 422 and r["code"] == "RECIPIENT_NOT_FOUND", "unknown wallet number rejected")
    s, r, _ = create_and_confirm(a, "/api/transfers", {"receiverWalletNumber": wallet_a, "amount": 1000}, otp=False)
    check(s == 422 and r["code"] == "SAME_WALLET", "transfer to self rejected")
    s, r, _ = create_and_confirm(a, "/api/transfers", {"receiverWalletNumber": wallet_b, "amount": 5000000}, otp=False)
    check(s == 422 and r["code"] == "INSUFFICIENT_BALANCE", "preliminary balance check")
    s, tx, _ = create_and_confirm(a, "/api/transfers",
                                  {"receiverWalletNumber": wallet_b, "amount": 150000, "description": "Tra tien an trua"},
                                  wrong_first=True)
    check(s == 200 and tx["status"] == "COMPLETED", "transfer 150,000 completed")
    check("risk" not in tx, "the sender does not receive risk details either")
    check(balance(a) == 1850000 and balance(b) == 150000, "balances A=1,850,000 B=150,000")
    t_ab = tx["transactionId"]
    print("== FDS shadow mode: the rules decide, the ML score is only recorded")
    rows = risk_evaluations(t_ab)
    check(len(rows) == 1 and {"amount", "fee", "senderBalance", "newRecipient", "txCountLastHour", "amountLast24h",
                              "hourOfDay", "accountAgeDays", "amountToAvg30d", "distinctRecipients24h",
                              "distinctSendersToReceiver24h", "minutesSinceLastDeposit"} <= set(rows[0]["features"]),
          "one risk evaluation recorded with all model inputs")
    row = rows[0]
    check(row["model"].startswith("rule-based") and row["risk_level"] and row["risk_score"] is not None
          and row["step_up_required"] == tx["stepUpRequired"], "the decision is the one of the rules")
    check(row["shadow_model"] and row["shadow_score"] is not None,
          f"shadow model recorded ({row['shadow_model']}: {row['shadow_score']})")
    s, r = call("POST", f"/api/transactions/{t_ab}/otp/verify", {"otp": "123456"}, token=a["token"])
    check(s == 422 and r["code"] == "INVALID_STATE", "a used transaction cannot be confirmed again")

    print("== Idempotency-Key (Client -> Payment, Payment -> Auth)")
    key = str(uuid.uuid4())
    body = {"receiverWalletNumber": wallet_b, "amount": 3000}
    s1, t1 = call("POST", "/api/transfers", body, token=a["token"], headers={"Idempotency-Key": key})
    s2, t2 = call("POST", "/api/transfers", {**body, "amount": 3000.00}, token=a["token"], headers={"Idempotency-Key": key})
    check(s1 == 201 and s2 == 201 and t1["transactionId"] == t2["transactionId"], "retry with the same key -> same transaction")
    check(t2.get("otp") and t2["otp"]["sentTo"] == t1["otp"]["sentTo"], "replay returns the OTP info again")
    time.sleep(2)
    check(mail_count(t1["transactionId"]) == 1, "replay does not send a second OTP email")
    s, r = call("POST", "/api/transfers", {**body, "amount": 4000}, token=a["token"], headers={"Idempotency-Key": key})
    check(s == 409 and r["code"] == "IDEMPOTENCY_KEY_REUSED", "same key, different payload -> 409")
    s, r = call("POST", "/api/transfers", {"receiverWalletNumber": wallet_a, "amount": 3000}, token=b["token"],
                headers={"Idempotency-Key": key})
    check(s == 201 and r["transactionId"] != t1["transactionId"], "keys are scoped per account")
    call("POST", f"/api/transactions/{r['transactionId']}/cancel", token=b["token"])

    print("== Resend keeps the same challenge and its attempt counter (A1)")
    tid = t1["transactionId"]
    s, r = call("POST", f"/api/transactions/{tid}/otp/resend", token=a["token"])
    check(s == 429 and r["code"] == "RESEND_TOO_SOON", "resend blocked during cooldown")
    old_code = mail_code(tid)
    for _ in range(2):
        bad = f"{(int(old_code) + 7) % 1000000:06d}"
        s, r = call("POST", f"/api/transactions/{tid}/otp/verify", {"otp": bad}, token=a["token"])
    check(r["code"] == "OTP_INVALID" and "3 lần" in r["message"], "2 wrong codes -> 3 attempts left")
    print("     (waiting 61s for the resend cooldown)")
    time.sleep(61)
    rkey = str(uuid.uuid4())
    s, r1 = call("POST", f"/api/transactions/{tid}/otp/resend", token=a["token"], headers={"Idempotency-Key": rkey})
    s2, r2 = call("POST", f"/api/transactions/{tid}/otp/resend", token=a["token"], headers={"Idempotency-Key": rkey})
    check(s == 200 and s2 == 200 and r1["otp"]["expiresAt"] == r2["otp"]["expiresAt"], "retried resend (same key) -> same answer")
    check(wait_mail_count(tid, 2) and (time.sleep(2) or mail_count(tid) == 2), "retried resend sends only one email")
    new_code = mail_code(tid)
    s, r = call("POST", f"/api/transactions/{tid}/otp/verify", {"otp": old_code}, token=a["token"])
    check(s == 422 and r["code"] == "OTP_INVALID" and "2 lần" in r["message"],
          "old code no longer valid and attempts were NOT reset by the resend")
    s, r = call("POST", f"/api/transactions/{tid}/otp/verify", {"otp": new_code}, token=a["token"])
    check(s == 200 and wait_final(a, tid)["status"] == "COMPLETED", "new code completes the transfer")

    print("== OTP attempts limit")
    key = str(uuid.uuid4())
    s, tx = call("POST", "/api/transfers", {"receiverWalletNumber": wallet_b, "amount": 1000}, token=a["token"],
                 headers={"Idempotency-Key": key})
    for _ in range(5):
        s, r = call("POST", f"/api/transactions/{tx['transactionId']}/otp/verify", {"otp": "000000"}, token=a["token"])
    check(r["code"] in ("OTP_ATTEMPTS_EXCEEDED",), "5 wrong OTPs -> transaction failed")
    _, tx = call("GET", f"/api/transactions/{tx['transactionId']}", token=a["token"])
    check(tx["status"] == "FAILED", "status FAILED after OTP lockout")

    print("== UC04/UC05 History & detail")
    s, page = call("GET", "/api/transactions?page=0&size=50", token=b["token"])
    check(s == 200 and any(t["transactionId"] == t_ab and t["direction"] == "IN" for t in page["items"]),
          "receiver sees incoming transfer in history")
    s, d = call("GET", f"/api/transactions/{t_ab}", token=b["token"])
    check(s == 200 and d["sender"]["name"] == "NGUYỄN VĂN AN" and "risk" not in d, "receiver detail (no risk info)")
    s, _ = call("GET", f"/api/transactions/{t_ab}", token=c["token"])
    check(s == 404, "third party cannot see the transaction")

    print("== Concurrency: two transfers racing for the same balance")
    bal = balance(a)
    amt = int(bal * 0.6)
    txs = []
    for _ in range(2):
        s, tx = call("POST", "/api/transfers", {"receiverWalletNumber": wallet_c, "amount": amt}, token=a["token"],
                     headers={"Idempotency-Key": str(uuid.uuid4())})
        txs.append((tx["transactionId"], mail_code(tx["transactionId"])))
    results = {}

    def verify(tid, code):
        results[tid] = call("POST", f"/api/transactions/{tid}/otp/verify", {"otp": code}, token=a["token"])[1]

    threads = [threading.Thread(target=verify, args=t) for t in txs]
    [t.start() for t in threads]
    [t.join() for t in threads]
    statuses = sorted(wait_final(a, tid)["status"] for tid, _ in txs)
    final = [wait_final(a, tid) for tid, _ in txs]
    stepped = [t for t in final if t["status"] == "PENDING_STEP_UP"]
    for t in stepped:  # MEDIUM/HIGH paths may need step-up; confirm them to race at execution
        call("POST", f"/api/transactions/{t['transactionId']}/step-up", {"method": "PASSWORD", "password": TEST_PASSWORD},
             token=a["token"])
    statuses = sorted(wait_final(a, tid)["status"] for tid, _ in txs)
    check(statuses == ["COMPLETED", "FAILED"], f"exactly one succeeds, the other fails at execution ({statuses})")
    check(balance(a) == bal - amt, "no overdraft: balance re-checked atomically")

    print("== UC04 Monthly totals")
    s, months = call("GET", "/api/transactions/summary?months=2", token=a["token"])
    check(s == 200 and len(months) == 2 and months[0]["month"] > months[1]["month"], "two months, newest first")
    done = [t for t in call("GET", "/api/transactions?size=100", token=a["token"])[1]["items"] if t["status"] == "COMPLETED"]
    spent = sum(t["totalAmount"] for t in done if t["direction"] == "OUT")
    received = sum(t["amount"] for t in done if t["direction"] == "IN")
    # A was registered minutes ago, so both months together hold everything even when this runs at midnight.
    check(spent > 0 and sum(m["out"] for m in months) == spent, f"money out matches the history ({spent:,.0f})")
    check(received > 0 and sum(m["in"] for m in months) == received, f"money in matches the history ({received:,.0f})")
    check(call("GET", "/api/transactions/summary?months=0", token=a["token"])[0] == 400, "months=0 rejected")
    check(call("GET", "/api/transactions/summary")[0] == 401, "monthly totals need a token")

    print("== HIGH risk -> step-up (simulated face)")
    s, tx, _ = create_and_confirm(a, "/api/deposits", {"linkedBankAccountId": lba["linkedBankAccountId"], "amount": 30000000})
    check(tx["status"] == "COMPLETED", "deposit 30,000,000")
    d = register("Phạm Thị Dung")
    wallet_d = call("GET", "/api/wallets/me", token=d["token"])[1]["walletNumber"]
    s, tx, _ = create_and_confirm(a, "/api/transfers", {"receiverWalletNumber": wallet_d, "amount": 20000000})
    row = risk_evaluations(tx["transactionId"])[-1]
    check(tx["status"] == "PENDING_STEP_UP" and row["risk_level"] == "HIGH",
          f"20,000,000 to new recipient from new account -> HIGH ({row['reasons']})")
    before = balance(a)
    s, r = call("POST", f"/api/transactions/{tx['transactionId']}/step-up",
                {"method": "SIMULATED_FACE", "confirmed": True}, token=a["token"])
    check(s == 400, "simulated face step-up is no longer accepted (BH-07)")
    s, r = call("POST", f"/api/transactions/{tx['transactionId']}/step-up",
                {"method": "PASSWORD", "password": "wrong-password"}, token=a["token"])
    check(s == 422 and r["code"] == "STEP_UP_FAILED", "step-up with a wrong password is rejected (BH-07)")
    check(wait_final(a, tx["transactionId"])["status"] == "PENDING_STEP_UP", "transaction still waits for step-up")
    s, r = call("POST", f"/api/transactions/{tx['transactionId']}/step-up",
                {"method": "PASSWORD", "password": TEST_PASSWORD}, token=a["token"])
    tx = wait_final(a, tx["transactionId"], until=("COMPLETED", "FAILED", "CANCELLED", "EXPIRED", "NEEDS_REVIEW"))
    check(s == 200 and tx["status"] == "COMPLETED" and tx["stepUpMethod"] == "PASSWORD", "password step-up -> completed")
    check(balance(a) == before - 20000000, "balance debited after step-up")

    if args.fds_outage:
        print("== FDS outage: Conditional Fail-open")
        compose("stop", "fraud-detection-service")
        try:
            # B has little history, so no fallback rule fires for a small amount.
            s, tx, _ = create_and_confirm(b, "/api/transfers", {"receiverWalletNumber": wallet_a, "amount": 10000})
            check(tx["status"] == "COMPLETED", "small transfer proceeds while FDS is down")
            rows = risk_evaluations(tx["transactionId"])
            check(len(rows) == 1 and rows[0]["evaluation_status"] == "NOT_EVALUATED" and rows[0]["shadow_model"] is None,
                  "the outage is recorded as NOT_EVALUATED, without a shadow score")
            s, tx, _ = create_and_confirm(a, "/api/transfers", {"receiverWalletNumber": wallet_b, "amount": 10000000})
            check(tx["status"] == "PENDING_STEP_UP" and "FALLBACK_LARGE_AMOUNT" in risk_evaluations(tx["transactionId"])[-1]["reasons"],
                  "large transfer requires step-up by fallback rule")
            call("POST", f"/api/transactions/{tx['transactionId']}/cancel", token=a["token"])
        finally:
            compose("start", "fraud-detection-service")
            wait_for_fds()

    print("== Email change invalidates pending transaction OTPs (A2/A4)")
    s, tx = call("POST", "/api/transfers", {"receiverWalletNumber": wallet_b, "amount": 5000}, token=a["token"],
                 headers={"Idempotency-Key": str(uuid.uuid4())})
    old_code = mail_code(tx["transactionId"])
    s, me_a = call("GET", "/api/auth/me", token=a["token"])
    new_a = "changed." + a["email"]
    s, r = call("PUT", "/api/auth/me", {"fullName": me_a["fullName"], "email": new_a}, token=a["token"])
    check(s == 200 and r["emailChanged"] and r.get("accessToken"), "A changes email while a transfer waits for OTP")
    a["token"] = r["accessToken"]
    s, r = call("POST", f"/api/transactions/{tx['transactionId']}/otp/verify", {"otp": old_code}, token=a["token"])
    check(s == 422 and r["code"] == "OTP_NOT_FOUND", "code sent to the old email is rejected")
    s, r = call("POST", f"/api/transactions/{tx['transactionId']}/otp/resend", token=a["token"],
                headers={"Idempotency-Key": str(uuid.uuid4())})
    check(s == 422 and r["code"] == "EMAIL_NOT_VERIFIED", "no transaction OTP to an unverified email (BH-19)")
    s, r = call("POST", "/api/auth/verify-email", {"code": mail_code(f'to:"{new_a}" subject:"email"')}, token=a["token"])
    check(s == 200 and r["emailVerified"], f"new email verified ({r})")
    s, r = call("POST", f"/api/transactions/{tx['transactionId']}/otp/resend", token=a["token"],
                headers={"Idempotency-Key": str(uuid.uuid4())})
    check(s == 200 and r["otp"]["sentTo"].endswith(new_a.split("@")[1]) and r["otp"]["sentTo"].startswith("c"),
          "after verification, resend goes to the new email")
    s, r = call("POST", f"/api/transactions/{tx['transactionId']}/otp/verify", {"otp": old_code}, token=a["token"])
    check(s == 422 and r["code"] == "OTP_FROM_OLD_EMAIL", "old-email code is recognised, not counted as a guess (BH-12)")
    s, r = call("POST", f"/api/transactions/{tx['transactionId']}/otp/verify",
                {"otp": mail_code(tx["transactionId"])}, token=a["token"])
    check(s == 200 and wait_final(a, tx["transactionId"])["status"] == "COMPLETED", "new code completes the transfer")

    print("== Audit regression BH-01: daily limit counts pending transfers (atomic)")
    e = register("Hạn Mức Ngày")
    s, r = call("POST", "/api/transfers", {"receiverWalletNumber": wallet_b, "amount": 1000}, token=e["token"],
                headers={"Idempotency-Key": str(uuid.uuid4())})
    check(s == 422 and r["code"] == "EMAIL_NOT_VERIFIED", "unverified email cannot transact (BH-19)")
    s, r = call("POST", "/api/auth/verify-email", {"code": mail_code(e["email"])}, token=e["token"])
    check(s == 200 and r["emailVerified"], "verify email before transacting")
    s, lb = call("POST", "/api/bank-accounts", {"bankCode": "TCB", "accountNumber": "7" + str(random.randint(10**9, 10**10 - 1)) + "1"},
                 token=e["token"])
    s, tx, _ = create_and_confirm(e, "/api/deposits", {"linkedBankAccountId": lb["linkedBankAccountId"], "amount": 50000000})
    check(wait_final(e, tx["transactionId"])["status"] == "COMPLETED", "fund 50,000,000 for the limit test")
    wallet_e_peer = wallet_b
    results = []

    def create_pending():
        results.append(call("POST", "/api/transfers", {"receiverWalletNumber": wallet_e_peer, "amount": 50000000},
                            token=e["token"], headers={"Idempotency-Key": str(uuid.uuid4())}))

    threads = [threading.Thread(target=create_pending) for _ in range(6)]
    [t.start() for t in threads]
    [t.join() for t in threads]
    created = [r for s_, r in results if s_ == 201]
    limited = [r for s_, r in results if s_ == 422 and r.get("code") == "DAILY_LIMIT_EXCEEDED"]
    check(len(created) == 4 and len(limited) == 2,
          f"6 concurrent 50M transfers: 4 reserve the 200M limit, 2 rejected ({len(created)} / {len(limited)})")
    s, r = call("POST", f"/api/transactions/{created[0]['transactionId']}/cancel", token=e["token"])
    s, r = call("POST", "/api/transfers", {"receiverWalletNumber": wallet_e_peer, "amount": 50000000}, token=e["token"],
                headers={"Idempotency-Key": str(uuid.uuid4())})
    check(s == 201, "cancelling a pending transfer frees its part of the limit")
    for t in created[1:] + [r]:
        call("POST", f"/api/transactions/{t['transactionId']}/cancel", token=e["token"])

    print("== Audit regression BH-02: /internal/** cannot be reached without the token (from inside the network)")
    probe = (
        "import urllib.request,urllib.error\n"
        "for u in ['http://auth-service:8080/internal;x=1/accounts/00000000-0000-0000-0000-000000000000',"
        "'http://auth-service:8080/%69nternal/accounts/00000000-0000-0000-0000-000000000000',"
        "'http://wallet-ledger-service:8080/internal;x=1/ledger/integrity',"
        "'http://wallet-ledger-service:8080/%69nternal/ledger/integrity',"
        "'http://wallet-ledger-service:8080//internal/ledger/integrity']:\n"
        "    try: print(urllib.request.urlopen(u, timeout=10).status)\n"
        "    except urllib.error.HTTPError as x: print(x.code)\n")
    out = subprocess.run(["docker", "compose", "exec", "-T", "fraud-detection-service", "python", "-c", probe],
                         cwd=COMPOSE_DIR, capture_output=True, text=True, timeout=60).stdout.split()
    check(out == ["403"] * 5, f"path-parameter / percent-encoded /internal URIs -> 403 ({out})")

    print("== Audit regression BH-06: login throttling is per (email, client IP), not a lock on the account")
    attack = (
        "import json,urllib.request,urllib.error,sys\n"
        "def login(pw):\n"
        "    req=urllib.request.Request('http://api-gateway:8080/api/auth/login',data=json.dumps({'email':sys.argv[1],'password':pw}).encode(),"
        "headers={'Content-Type':'application/json','X-Client-IP':'1.2.3.4','X-Real-IP':'1.2.3.4'})\n"
        "    try: return urllib.request.urlopen(req,timeout=10).status\n"
        "    except urllib.error.HTTPError as x: return x.code\n"
        "print(' '.join(str(login('wrong-password')) for _ in range(6)))\n"
        "print(login(sys.argv[2]))\n")
    out = subprocess.run(["docker", "compose", "exec", "-T", "fraud-detection-service", "python", "-c", attack,
                          e["email"], TEST_PASSWORD], cwd=COMPOSE_DIR, capture_output=True, text=True, timeout=60).stdout.split("\n")
    check(out[0].split()[:2] == ["401", "401"] and out[0].split()[-1] == "429",
          f"attacker (other IP) is slowed down after repeated failures ({out[0]})")
    check(out[1].strip() == "429", "attacker source keeps waiting even with the right password (no oracle)")
    s, _ = call("POST", "/api/auth/login", {"email": e["email"], "password": TEST_PASSWORD})
    check(s == 200, "the owner on another IP can still log in (no account lockout)")

    print("== Audit regression BH-15: step-up method is whitelisted")
    s, r = call("POST", f"/api/transactions/{uuid.uuid4()}/step-up", {"method": "X" * 40, "confirmed": True},
                token=e["token"])
    check(s == 400 and r["code"] == "VALIDATION_ERROR", "unknown / oversized step-up method -> 400")

    print("== Audit regression BH-11: logout and password change revoke tokens")
    f = register("Thu Hồi Phiên")
    s, r = call("POST", "/api/auth/logout", token=f["token"])
    check(s == 200, "logout")
    s, r = call("GET", "/api/wallets/me", token=f["token"])
    check(s == 401 and r["code"] == "TOKEN_REVOKED", "logged-out token is rejected")
    s, r1 = call("POST", "/api/auth/login", {"email": f["email"], "password": TEST_PASSWORD})
    s, r2 = call("POST", "/api/auth/login", {"email": f["email"], "password": TEST_PASSWORD})
    new_password = "E2e-changed-" + uuid.uuid4().hex[:12]
    s, r = call("POST", "/api/auth/me/password", {"currentPassword": TEST_PASSWORD, "newPassword": new_password},
                token=r1["accessToken"])
    check(s == 200 and r.get("accessToken"), "password change returns a fresh token")
    check(call("GET", "/api/wallets/me", token=r2["accessToken"])[0] == 401, "other sessions are revoked by the password change")
    check(call("GET", "/api/wallets/me", token=r["accessToken"])[0] == 200, "the fresh token works")

    print("== Audit regressions BH-09, BH-10, BH-14, BH-17")
    s, r = call("POST", "/api/transfers", {"receiverWalletNumber": wallet_b, "amount": 1000}, token=e["token"])
    check(s == 400 and r["code"] == "VALIDATION_ERROR", "missing Idempotency-Key -> 400, not 401 (BH-09)")
    s, r = call("GET", "/api/wallets/..;/..;/internal/ledger/integrity", token=e["token"])
    check(s == 400 and r["code"] == "INVALID_PATH", "path traversal rejected by the gateway (BH-10)")
    s, tx = call("POST", "/api/deposits", {"linkedBankAccountId": lb["linkedBankAccountId"], "amount": 10000},
                 token=e["token"], headers={"Idempotency-Key": str(uuid.uuid4())})
    code = mail_code(tx["transactionId"])
    call("DELETE", f"/api/bank-accounts/{lb['linkedBankAccountId']}", token=e["token"])
    call("POST", f"/api/transactions/{tx['transactionId']}/otp/verify", {"otp": code}, token=e["token"])
    t = wait_final(e, tx["transactionId"])
    check(t["status"] == "FAILED" and t["failureCode"] == "BANK_ACCOUNT_UNLINKED",
          "deposit from a bank account unlinked before confirmation is not charged (BH-14)")
    probe = (
        "import urllib.request,urllib.error\n"
        "for u in ['http://localhost:8000/api/v1/model','http://bank-payment-simulator:8090/api/v1/banks']:\n"
        "    try: print(urllib.request.urlopen(u, timeout=10).status)\n"
        "    except urllib.error.HTTPError as x: print(x.code)\n")
    out = subprocess.run(["docker", "compose", "exec", "-T", "fraud-detection-service", "python", "-c", probe],
                         cwd=COMPOSE_DIR, capture_output=True, text=True, timeout=60).stdout.split()
    check(out == ["401", "401"], f"FDS and BPS require the service token (BH-17) ({out})")

    admin_console()

    print("== Ledger reconciliation")
    for u in (a, b, c, d, e):
        s, r = call("GET", "/api/wallets/me/reconciliation", token=u["token"])
        check(r["matched"], f"wallet {r['walletNumber']} balance == ledger ({r['balance']})")
    integ = ledger_integrity()
    check(integ["ok"], f"global ledger balanced (debit={integ['totalDebit']} credit={integ['totalCredit']})")

    print(f"\nALL {passed} CHECKS PASSED")


if __name__ == "__main__":
    main()
