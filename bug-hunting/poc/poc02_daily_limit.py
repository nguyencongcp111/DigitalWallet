"""PoC02 — H1: daily transfer limit (200,000,000 VND) bypass with pending transactions.

C is funded with 5 x 50,000,000 = 250,000,000 VND (5 linked simulated bank accounts, real deposit flow).
C then CREATES 5 transfers of 50,000,000 (total 250,000,000) to D before confirming any of them, and finally
confirms them one by one (OTP + simulated step-up when the FDS asks for it).
Expected (business rule): total transferred today by C <= 200,000,000 (creation of the 5th rejected, or one fails
at confirmation). Bug if all 5 complete.
"""
import os
os.environ.setdefault("BH_POC", "poc02")
import bh

N, AMOUNT, DAILY_MAX = 5, 50_000_000, 200_000_000

bh.guard()
c = bh.register("C02")
d = bh.register("D02")
for i in range(N):
    bh.fund(c, AMOUNT, f"BUGHUNTER_DEPOSIT_02{i}")
before = bh.ledger_state(c, d)
created, rejected = [], []
for i in range(N):
    s, tx = bh.create_transfer(c, d.wallet_number, AMOUNT, f"BUGHUNTER_TRANSFER_02{i}")
    (created if s == 201 else rejected).append((s, tx if s != 201 else tx["transactionId"]))
finals = {}
for _, t in created:
    finals[t] = bh.confirm(c, {"transactionId": t}, "confirm")
after = bh.ledger_state(c, d)
ids = [t for _, t in created]
total_completed = sum(AMOUNT for t in ids if finals[t]["status"] == "COMPLETED")
ev = {
    "daily_limit": DAILY_MAX, "created": len(created), "rejected_at_creation": rejected,
    "final_status": {t: (finals[t]["status"], finals[t].get("failureCode"),
                         (finals[t].get("risk") or {}).get("riskLevel")) for t in ids},
    "total_completed_today": total_completed, "ledger_entries_per_tx": bh.postings_for(ids),
    "before": before, "after": after,
}
print(f"created={len(created)} rejected={len(rejected)} completed_total={total_completed:,} (limit {DAILY_MAX:,})")
print("final:", ev["final_status"])
print("after:", after)
print("evidence:", bh.save("poc02_daily_limit", ev))
