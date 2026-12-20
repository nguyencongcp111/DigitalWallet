"""PoC04 — Scenario C + OTP lifecycle.

a) N concurrent verifications with the SAME correct code (x3 rounds)       -> exactly 1 success, 1 posting
b) Re-use a verified OTP on the same transaction                           -> rejected
c) OTP of transaction X used on transaction Y                              -> rejected
d) N concurrent WRONG guesses (x2 rounds) then the correct code            -> <= 5 attempts counted, then locked
e) OTP after the transaction was cancelled                                 -> rejected
f) Email-verification OTP used to confirm a transaction (purpose mix)      -> rejected
g) N concurrent wrong guesses on the email-verification OTP               -> <= 5 attempts, then locked
"""
import os
os.environ.setdefault("BH_POC", "poc04")
import bh

N = 10
bh.guard()
g = bh.register("G04")
h = bh.register("H04")
email_code = bh.mail_code(g.email)                       # registration OTP (EMAIL_VERIFICATION), not used yet
bh.fund(g, 200_000, "BUGHUNTER_DEPOSIT_040")
ev = {}


def new_tx(label):
    s, tx = bh.create_transfer(g, h.wallet_number, 1_000, label)
    assert s == 201, (s, tx)
    return tx["transactionId"]


def verify(t, code):
    return bh.call("POST", f"/transactions/{t}/otp/verify", {"otp": code}, token=g.token)


# a) concurrent correct code
ev["a_concurrent_same_code"] = []
for rnd in range(3):
    t = new_tx(f"BUGHUNTER_TRANSFER_04A{rnd}")
    code = bh.mail_code(t)
    res = bh.race([lambda: verify(t, code)] * N)
    final = bh.wait_final(g, t)
    otp = bh.sql("auth_db", f"SELECT status, attempt_count FROM otp_challenges WHERE reference_id = '{t}'")
    ev["a_concurrent_same_code"].append({"tx": t, "responses": bh.summarize(res), "final": final["status"],
                                         "ledger_entries": bh.postings_for([t]), "otp_challenge": otp})
    print("a)", bh.summarize(res), final["status"], bh.postings_for([t]), otp)

# b) re-use verified OTP
t = ev["a_concurrent_same_code"][0]["tx"]
ev["b_reuse_verified"] = verify(t, bh.mail_code(t))
print("b)", ev["b_reuse_verified"][0], ev["b_reuse_verified"][1].get("code"))

# c) OTP of X on Y
x, y = new_tx("BUGHUNTER_TRANSFER_04C1"), new_tx("BUGHUNTER_TRANSFER_04C2")
cx = bh.mail_code(x)
bh.mail_code(y)
ev["c_cross_transaction"] = verify(y, cx)
print("c)", ev["c_cross_transaction"][0], ev["c_cross_transaction"][1].get("code"))

# d) concurrent wrong guesses
ev["d_concurrent_wrong"] = []
for rnd in range(2):
    t = new_tx(f"BUGHUNTER_TRANSFER_04D{rnd}")
    code = bh.mail_code(t)
    res = bh.race([lambda i=i: verify(t, bh.wrong(code)) for i in range(N)])
    after_correct = verify(t, code)
    otp = bh.sql("auth_db", f"SELECT status, attempt_count, max_attempts FROM otp_challenges WHERE reference_id = '{t}'")
    final = bh.wait_final(g, t)
    ev["d_concurrent_wrong"].append({"tx": t, "responses": bh.summarize(res),
                                     "correct_code_after": (after_correct[0], after_correct[1].get("code")),
                                     "otp_challenge": otp, "final": final["status"], "ledger_entries": bh.postings_for([t])})
    print("d)", bh.summarize(res), "correct after:", after_correct[0], after_correct[1].get("code"), otp, final["status"])

# e) OTP after cancel
t = new_tx("BUGHUNTER_TRANSFER_04E")
code = bh.mail_code(t)
cancel = bh.call("POST", f"/transactions/{t}/cancel", token=g.token)
ev["e_after_cancel"] = {"cancel": cancel[0], "verify": verify(t, code), "ledger_entries": bh.postings_for([t])}
print("e)", cancel[0], ev["e_after_cancel"]["verify"][0], ev["e_after_cancel"]["verify"][1].get("code"))

# f) email OTP used on a transaction
t = new_tx("BUGHUNTER_TRANSFER_04F")
bh.mail_code(t)
ev["f_purpose_mix"] = verify(t, email_code)
print("f)", ev["f_purpose_mix"][0], ev["f_purpose_mix"][1].get("code"))
bh.call("POST", f"/transactions/{t}/cancel", token=g.token)
bh.call("POST", f"/transactions/{y}/cancel", token=g.token)
bh.call("POST", f"/transactions/{x}/cancel", token=g.token)

# g) concurrent wrong guesses on email OTP
res = bh.race([lambda i=i: bh.call("POST", "/auth/verify-email", {"code": bh.wrong(email_code)}, token=g.token)
               for i in range(N)])
correct = bh.call("POST", "/auth/verify-email", {"code": email_code}, token=g.token)
otp = bh.sql("auth_db", f"SELECT status, attempt_count, locked_until IS NOT NULL FROM otp_challenges "
                        f"WHERE reference_id = '{g.account_id}' AND purpose='EMAIL_VERIFICATION' ORDER BY created_at DESC LIMIT 1")
ev["g_email_concurrent_wrong"] = {"responses": bh.summarize(res), "correct_after": (correct[0], correct[1].get("code"),
                                  correct[1].get("emailVerified")), "otp_challenge": otp}
print("g)", bh.summarize(res), "correct after:", correct[0], correct[1].get("code"), otp)
print("evidence:", bh.save("poc04_otp", ev))
