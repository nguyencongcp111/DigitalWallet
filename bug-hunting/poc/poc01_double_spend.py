"""PoC01 — Scenario A: concurrent transfers spending the same balance (double spending).

A is funded with 1,000,000 VND (deposit through the real flow). A creates 5 transfers of 400,000 VND to B
(total 2,000,000 > balance) — each passes the preliminary balance check at creation. The 5 OTP verifications
are then fired at the same instant (barrier). Repeated for ROUNDS independent rounds.
Expected: at most floor(balance / 400,000) = 2 COMPLETED per round, no negative balance, ledger balanced.
"""
import os
os.environ.setdefault("BH_POC", "poc01")
import bh

ROUNDS, N, AMOUNT, FUND = 3, 5, 400_000, 1_000_000

bh.guard()
evidence = {"rounds": []}
b = bh.register("B01")
for rnd in range(1, ROUNDS + 1):
    a = bh.register(f"A01R{rnd}")
    bh.fund(a, FUND, f"BUGHUNTER_DEPOSIT_01{rnd}")
    before = bh.ledger_state(a, b)
    txs = []
    for i in range(N):
        s, tx = bh.create_transfer(a, b.wallet_number, AMOUNT, f"BUGHUNTER_TRANSFER_01{rnd}{i}")
        assert s == 201, (s, tx)
        txs.append((tx["transactionId"], bh.mail_code(tx["transactionId"])))
    responses = bh.race([lambda t=t, c=c: bh.call("POST", f"/transactions/{t}/otp/verify", {"otp": c}, token=a.token)
                         for t, c in txs])
    finals = {t: bh.wait_final(a, t) for t, _ in txs}
    for t, f in finals.items():                       # HIGH risk -> simulated step-up, then final state
        if f["status"] == "PENDING_STEP_UP":
            bh.call("POST", f"/transactions/{t}/step-up", {"method": "PASSWORD", "password": bh.PASSWORD}, token=a.token)
            finals[t] = bh.wait_final(a, t, until=("COMPLETED", "FAILED", "CANCELLED", "EXPIRED"))
    after = bh.ledger_state(a, b)
    ids = [t for t, _ in txs]
    completed = [t for t in ids if finals[t]["status"] == "COMPLETED"]
    rnd_ev = {
        "round": rnd, "sender_wallet": a.wallet_number, "funded": FUND, "requested_total": N * AMOUNT,
        "verify_responses": bh.summarize(responses),
        "final_status": {t: (finals[t]["status"], finals[t].get("failureCode")) for t in ids},
        "completed": len(completed), "max_allowed": FUND // AMOUNT,
        "ledger_entries_per_tx": bh.postings_for(ids),
        "before": before, "after": after,
    }
    evidence["rounds"].append(rnd_ev)
    print(f"round {rnd}: completed={len(completed)}/{N} (max {FUND // AMOUNT}) "
          f"sender balance {before['wallets'][0]['balance'] if before['wallets'][0]['wallet']==a.wallet_number else '?'} -> "
          f"{[w for w in after['wallets'] if w['wallet']==a.wallet_number][0]} global={after['global']}")
    print("   verify responses:", rnd_ev["verify_responses"])
print("evidence:", bh.save("poc01_double_spend", evidence))
