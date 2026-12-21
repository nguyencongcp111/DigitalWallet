"""PoC06 — Scenario D: concurrent requests acting on the same transaction.

a) x5: OTP verify (correct code) and cancel fired together          -> one consistent final state; no ledger
                                                                         posting if CANCELLED
b) x2: HIGH-risk transfer in PENDING_STEP_UP; 2x step-up(confirmed) + 1x cancel fired together
                                                                      -> one final state, at most 1 posting
c) cancel / step-up / verify after the transaction is COMPLETED      -> rejected, no extra posting
"""
import os
os.environ.setdefault("BH_POC", "poc06")
import bh

bh.guard()
s1 = bh.register("S06")
r1 = bh.register("R06")
bh.fund(s1, 45_000_000, "BUGHUNTER_DEPOSIT_060")
ev = {"a_verify_vs_cancel": [], "b_stepup_race": []}


def consistent(t, final):
    entries = bh.postings_for([t]).get(t, 0)
    ok = (final == "COMPLETED" and entries > 0) or (final != "COMPLETED" and entries == 0)
    return entries, ok


for rnd in range(5):
    s, tx = bh.create_transfer(s1, r1.wallet_number, 1_000, f"BUGHUNTER_TRANSFER_06A{rnd}")
    t = tx["transactionId"]
    code = bh.mail_code(t)
    res = bh.race([lambda: bh.call("POST", f"/transactions/{t}/otp/verify", {"otp": code}, token=s1.token),
                   lambda: bh.call("POST", f"/transactions/{t}/cancel", token=s1.token)])
    final = bh.wait_final(s1, t)["status"]
    entries, ok = consistent(t, final)
    ev["a_verify_vs_cancel"].append({"tx": t, "verify": (res[0][0], (res[0][1] or {}).get("code")),
                                     "cancel": (res[1][0], (res[1][1] or {}).get("code")), "final": final,
                                     "ledger_entries": entries, "consistent": ok})
    print(f"a) verify={res[0][0]} {(res[0][1] or {}).get('code','')} cancel={res[1][0]} {(res[1][1] or {}).get('code','')} final={final} entries={entries} ok={ok}")

for rnd in range(2):
    s, tx = bh.create_transfer(s1, r1.wallet_number, 20_000_000, f"BUGHUNTER_TRANSFER_06B{rnd}")
    t = tx["transactionId"]
    bh.call("POST", f"/transactions/{t}/otp/verify", {"otp": bh.mail_code(t)}, token=s1.token)
    st = bh.wait_final(s1, t)
    if st["status"] != "PENDING_STEP_UP":
        print("b) not HIGH risk, skipped:", st["status"], st.get("risk"))
        continue
    step = lambda: bh.call("POST", f"/transactions/{t}/step-up", {"method": "PASSWORD", "password": bh.PASSWORD}, token=s1.token)
    res = bh.race([step, step, lambda: bh.call("POST", f"/transactions/{t}/cancel", token=s1.token)])
    final = bh.wait_final(s1, t, until=("COMPLETED", "FAILED", "CANCELLED", "EXPIRED"))["status"]
    entries, ok = consistent(t, final)
    ev["b_stepup_race"].append({"tx": t, "responses": [(r[0], (r[1] or {}).get("code")) for r in res], "final": final,
                                "ledger_entries": entries, "consistent": ok})
    print(f"b) {[(r[0], (r[1] or {}).get('code')) for r in res]} final={final} entries={entries} ok={ok}")

done = next((x["tx"] for x in ev["b_stepup_race"] + ev["a_verify_vs_cancel"] if x["final"] == "COMPLETED"), None)
if done:
    before = bh.postings_for([done])
    c = [bh.call("POST", f"/transactions/{done}/cancel", token=s1.token),
         bh.call("POST", f"/transactions/{done}/step-up", {"method": "PASSWORD", "password": bh.PASSWORD}, token=s1.token),
         bh.call("POST", f"/transactions/{done}/otp/verify", {"otp": "123456"}, token=s1.token)]
    ev["c_after_completed"] = {"tx": done, "responses": [(x[0], (x[1] or {}).get("code")) for x in c],
                               "entries_before": before, "entries_after": bh.postings_for([done])}
    print("c)", ev["c_after_completed"])
ev["ledger"] = bh.ledger_state(s1, r1)
print("ledger:", ev["ledger"])
print("evidence:", bh.save("poc06_state_race", ev))
