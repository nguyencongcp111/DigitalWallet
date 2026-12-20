"""PoC03 — Scenario B: duplicate Idempotency-Key.

Round x3: E fires N identical POST /transfers (same key, same payload) at the same instant.
Expected: exactly 1 transaction row for (account, key), 1 OTP email, other requests = same tx (201) or 409 IN_PROGRESS.
Then: confirm the single tx and replay the same key afterwards (no new debit); same key + different payload (409);
key with an amount written differently (2000 vs 2000.00 -> same request).
"""
import os
os.environ.setdefault("BH_POC", "poc03")
import bh

N, AMOUNT = 10, 2_000

bh.guard()
e = bh.register("E03")
f = bh.register("F03")
bh.fund(e, 100_000, "BUGHUNTER_DEPOSIT_030")
ev = {"rounds": []}
for rnd in range(1, 4):
    k = bh.key("TRANSFER")
    body = {"receiverWalletNumber": f.wallet_number, "amount": AMOUNT, "description": f"BUGHUNTER_TRANSFER_03{rnd}"}
    res = bh.race([lambda: bh.call("POST", "/transfers", body, token=e.token, headers={"Idempotency-Key": k})] * N)
    tx_ids = sorted({r["transactionId"] for s, r in res if s == 201})
    for t in tx_ids:
        bh.record("transaction", t, body["description"], type="TRANSFER", amount=AMOUNT, idempotency_key=k)
    rows = bh.sql("payment_db", f"SELECT transaction_id, status FROM transactions WHERE idempotency_key = '{k}'")
    rec = bh.sql("payment_db", f"SELECT status, resource_id FROM idempotency_records WHERE idempotency_key = '{k}'")
    emails = {t: len(bh.mail_messages(t)) for t in tx_ids}
    ev["rounds"].append({"round": rnd, "responses": bh.summarize(res), "distinct_tx_ids_in_responses": tx_ids,
                         "db_transactions_for_key": rows, "idempotency_records": rec, "otp_emails_per_tx": emails})
    print(f"round {rnd}: responses={bh.summarize(res)} db_rows={len(rows)} emails={emails}")

# confirm round-1 tx, then replay the same key and payload
k1_tx = ev["rounds"][0]["distinct_tx_ids_in_responses"][0]
k1 = bh.sql("payment_db", f"SELECT idempotency_key FROM transactions WHERE transaction_id = '{k1_tx}'")[0][0]
final = bh.confirm(e, {"transactionId": k1_tx}, "confirm")
before = bh.ledger_state(e, f)
replay = [bh.call("POST", "/transfers", {"receiverWalletNumber": f.wallet_number, "amount": AMOUNT,
                                          "description": "BUGHUNTER_TRANSFER_031"}, token=e.token,
                  headers={"Idempotency-Key": k1}) for _ in range(3)]
scale = bh.call("POST", "/transfers", {"receiverWalletNumber": f.wallet_number, "amount": "2000.00",
                                        "description": "BUGHUNTER_TRANSFER_031"}, token=e.token,
                headers={"Idempotency-Key": k1})
diff = bh.call("POST", "/transfers", {"receiverWalletNumber": f.wallet_number, "amount": 3000,
                                       "description": "BUGHUNTER_TRANSFER_031"}, token=e.token,
               headers={"Idempotency-Key": k1})
after = bh.ledger_state(e, f)
ev["after_completion"] = {
    "first_tx_final": final["status"], "replay_same_payload": [(s, r.get("transactionId"), r.get("status")) for s, r in replay],
    "replay_amount_as_2000_00": (scale[0], scale[1].get("transactionId") or scale[1].get("code")),
    "same_key_different_amount": (diff[0], diff[1].get("code")),
    "ledger_entries_for_tx": bh.postings_for([k1_tx]), "before": before, "after": after,
}
print("after completion:", ev["after_completion"]["replay_same_payload"], ev["after_completion"]["replay_amount_as_2000_00"],
      ev["after_completion"]["same_key_different_amount"], "entries:", ev["after_completion"]["ledger_entries_for_tx"],
      "balances equal before/after replay:", before["wallets"] == after["wallets"])
print("evidence:", bh.save("poc03_idempotency", ev))
