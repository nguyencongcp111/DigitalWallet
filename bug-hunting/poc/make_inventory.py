"""Builds 05-test-data-inventory.md from evidence/inventory.jsonl + current (read-only) DB status."""
import collections, json, os
os.environ.setdefault("BH_POC", "inventory")
import bh

rows = [json.loads(l) for l in open(bh.EVIDENCE / "inventory.jsonl", encoding="utf-8")]
tx_ids = [r["id"] for r in rows if r["kind"] == "transaction"]
status = bh.tx_rows(tx_ids) if tx_ids else {}
accounts = [r for r in rows if r["kind"] == "account"]
acc_db = {r[0]: r[1:] for r in bh.sql("auth_db", "SELECT account_id, email, email_verified FROM accounts WHERE full_name LIKE 'BUGHUNTER%'")}
wallets = {r[0]: r[1:] for r in bh.sql("wallet_db", "SELECT wallet_id, wallet_number, balance FROM wallets WHERE wallet_id IN (%s)"
                                       % ",".join(f"'{a['wallet_id']}'" for a in accounts))}
out = ["# 05 — Test Data Inventory (BUGHUNTER)", "",
       "Mọi dữ liệu do audit tạo ra trên stack dev local. **Không tự động xoá.** Không chứa mật khẩu / OTP / token.",
       "Nguồn: `evidence/inventory.jsonl` (ghi khi tạo) + trạng thái hiện tại đọc chỉ-đọc từ database.", "",
       f"Tổng: {len(accounts)} tài khoản, {sum(1 for r in rows if r['kind']=='linked_bank_account')} tài khoản ngân hàng liên kết, "
       f"{len(tx_ids)} giao dịch, {sum(1 for r in rows if r['kind']=='ledger_posting_without_payment_tx')} posting ledger không có giao dịch Payment.", "",
       "## Cách nhận diện để dọn dẹp", "",
       "- `auth_db.accounts`: `full_name LIKE 'BUGHUNTER%'` (email `bughunter_user_*@example.test`, có thể đã đổi email — xem bảng đổi email).",
       "- `payment_db.transactions`: `initiator_account_id` thuộc các tài khoản trên; `idempotency_key LIKE 'BUGHUNTER-%'`; mô tả `BUGHUNTER_%`.",
       "- `payment_db.linked_bank_accounts`, `idempotency_records`; `auth_db.otp_challenges`, `notifications`, `idempotency_records` theo `account_id`.",
       "- `wallet_db.wallets` theo `account_id`; `ledger_entries` / `ledger_postings` theo `transaction_id` của giao dịch BUGHUNTER và posting ở mục cuối.",
       "- BPS (SQLite): `links` / `bank_accounts` / `payments` theo số tài khoản bắt đầu bằng `8` và kết thúc bằng `1` do PoC tạo, `payment_request_id` = id giao dịch nạp.",
       "- Mailpit: email gửi tới `bughunter_user_*@example.test`.",
       "- **Lưu ý:** ví nhận tiền của tài khoản BUGHUNTER có liên kết sổ cái với ví gửi; xoá từng phần sẽ làm lệch ledger — nên dọn bằng cách khôi phục snapshot / dựng lại volume dev, hoặc xoá đồng bộ theo `transaction_id`.", "",
       "## Tài khoản", "", "| PoC | Nhãn | account_id | Email hiện tại | Email đã xác minh | Ví | Số dư hiện tại |", "|---|---|---|---|---|---|---|"]
for a in accounts:
    db = acc_db.get(a["id"], ["?", "?"])
    w = wallets.get(a["wallet_id"], ["?", "?"])
    out.append(f"| {a['poc']} | {a['label']} | `{a['id']}` | {db[0]} | {db[1]} | {w[0]} | {w[1]} |")
out += ["", "## Đổi email (PoC05)", "", "| account_id | Email mới |", "|---|---|"]
out += [f"| `{r['id']}` | {r['new_email']} |" for r in rows if r["kind"] == "account_email_change"]
out += ["", "## Tài khoản ngân hàng liên kết (mô phỏng)", "", "| PoC | linkedBankAccountId | Ngân hàng | Số TK (che) |", "|---|---|---|---|"]
out += [f"| {r['poc']} | `{r['id']}` | {r['bank']} | {r.get('account_number_masked')} |" for r in rows if r["kind"] == "linked_bank_account"]
out += ["", "## Giao dịch", "", "| PoC | Nhãn | transaction_id | Loại | Số tiền | Trạng thái hiện tại | failure_code |", "|---|---|---|---|---|---|---|"]
seen = set()
for r in rows:
    if r["kind"] != "transaction" or r["id"] in seen:
        continue
    seen.add(r["id"])
    st = status.get(r["id"], {})
    out.append(f"| {r['poc']} | {r['label']} | `{r['id']}` | {r.get('type','')} | {r.get('amount','')} | {st.get('status','?')} | {st.get('failure_code') or ''} |")
out += ["", "## Posting ledger không có giao dịch Payment (PoC08 — BH-02)", "", "| transaction_id (ledger) | wallet_id | Số tiền |", "|---|---|---|"]
out += [f"| `{r['id']}` | `{r['wallet_id']}` | {r['amount']} |" for r in rows if r["kind"] == "ledger_posting_without_payment_tx"]
counts = collections.Counter(s["status"] for s in status.values())
out += ["", f"Tổng hợp trạng thái giao dịch BUGHUNTER: {dict(counts)}. Giao dịch `PENDING_OTP` còn lại sẽ được reconciler chuyển `EXPIRED` sau 15 phút."]
(bh.ROOT / "bug-hunting" / "05-test-data-inventory.md").write_text("\n".join(out) + "\n", encoding="utf-8")
print("written", dict(counts))
