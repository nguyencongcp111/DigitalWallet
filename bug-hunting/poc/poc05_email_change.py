"""PoC05 — Scenario 5: email change while an email-verification OTP is valid.

a) Sequential: OTP for email #1, change to email #2, submit OTP #1                -> rejected
b) Race x6: submit the valid OTP for the current email AND change to a new email at the same instant.
   Bug if the account ends with the NEW email marked verified (it never received a code).
c) Token issued before the email change keeps working; old email can no longer log in.
"""
import os
os.environ.setdefault("BH_POC", "poc05")
import bh

bh.guard()
u = bh.register("U05")
ev = {"race_rounds": []}


def change_email(new):
    return bh.call("PUT", "/auth/me", {"fullName": "BUGHUNTER_USER_U05", "email": new}, token=u.token)


# a) sequential
code1 = bh.mail_code(u.email)
e2 = f"bughunter_user_u05b.{bh.RUN}@example.test"
s, r = change_email(e2)
bh.record("account_email_change", u.account_id, "BUGHUNTER_USER_U05", new_email=e2)
ev["a_sequential"] = {"change": s, "verify_old_code": bh.call("POST", "/auth/verify-email", {"code": code1}, token=u.token)}
print("a)", s, ev["a_sequential"]["verify_old_code"][0], ev["a_sequential"]["verify_old_code"][1].get("code"))

# b) race rounds
current = e2
for rnd in range(6):
    code = bh.mail_code(f'to:"{current}"')
    nxt = f"bughunter_user_u05r{rnd}.{bh.RUN}@example.test"
    res = bh.race([lambda: bh.call("POST", "/auth/verify-email", {"code": code}, token=u.token),
                   lambda: change_email(nxt)])
    bh.record("account_email_change", u.account_id, "BUGHUNTER_USER_U05", new_email=nxt)
    db = bh.sql("auth_db", f"SELECT email, email_verified, email_version FROM accounts WHERE account_id = '{u.account_id}'")[0]
    bug = db[0] == nxt and db[1] == "t"
    ev["race_rounds"].append({"round": rnd, "verify": (res[0][0], (res[0][1] or {}).get("code")),
                              "change": res[1][0], "db_email_is_new": db[0] == nxt, "db_email_verified": db[1],
                              "email_version": db[2], "BUG_new_email_verified_without_code": bug})
    print(f"b) round {rnd}: verify={res[0][0]} {(res[0][1] or {}).get('code','')} change={res[1][0]} "
          f"-> email_is_new={db[0] == nxt} verified={db[1]} version={db[2]} BUG={bug}")
    current = nxt

# c) old token / old email
me = bh.call("GET", "/auth/me", token=u.token)
old_login = bh.call("POST", "/auth/login", {"email": u.email, "password": bh.PASSWORD})
ev["c_token_after_change"] = {"old_token_still_valid": me[0] == 200, "old_email_login": old_login[0]}
print("c)", ev["c_token_after_change"])
print("evidence:", bh.save("poc05_email_change", ev))
