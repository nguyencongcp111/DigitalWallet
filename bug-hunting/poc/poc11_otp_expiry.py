"""PoC11 — expired OTP (TTL 300s) and resend after expiry.
a) wait > TTL, submit the original code      -> OTP_EXPIRED (not counted as success)
b) resend after expiry, old code             -> rejected; new code -> success, exactly one posting
c) attempts already used before expiry are kept after the resend
"""
import os, time
os.environ.setdefault("BH_POC", "poc11")
import bh

bh.guard()
m = bh.register("M11")
n = bh.register("N11")
bh.fund(m, 50_000, "BUGHUNTER_DEPOSIT_110")
s, tx = bh.create_transfer(m, n.wallet_number, 1_000, "BUGHUNTER_TRANSFER_110")
t = tx["transactionId"]
code = bh.mail_code(t)
w = bh.call("POST", f"/transactions/{t}/otp/verify", {"otp": bh.wrong(code)}, token=m.token)
time.sleep(310)
expired = bh.call("POST", f"/transactions/{t}/otp/verify", {"otp": code}, token=m.token)
otp_after_expiry = bh.sql("auth_db", f"SELECT status, attempt_count FROM otp_challenges WHERE reference_id='{t}'")
resend = bh.call("POST", f"/transactions/{t}/otp/resend", token=m.token, headers={"Idempotency-Key": bh.key("RESEND")})
new_code = bh.mail_code(t, min_count=2)
old_again = bh.call("POST", f"/transactions/{t}/otp/verify", {"otp": code}, token=m.token)
ok = bh.call("POST", f"/transactions/{t}/otp/verify", {"otp": new_code}, token=m.token)
final = bh.wait_final(m, t)
ev = {"tx": t, "wrong_before_expiry": (w[0], w[1].get("code")), "after_310s": (expired[0], expired[1].get("code")),
      "otp_after_expiry": otp_after_expiry, "resend": resend[0],
      "old_code_after_resend": (old_again[0], old_again[1].get("code"), old_again[1].get("message")),
      "new_code": ok[0], "final": final["status"], "ledger_entries": bh.postings_for([t]),
      "otp_final": bh.sql("auth_db", f"SELECT status, attempt_count, resend_count FROM otp_challenges WHERE reference_id='{t}'")}
print(ev)
print("evidence:", bh.save("poc11_otp_expiry", ev))
