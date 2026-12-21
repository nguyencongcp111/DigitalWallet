"""Bank Payment Simulator (BPS) - a fake bank partner for the digital wallet.

Deterministic test rules (by account number suffix):
  * ...404 -> account does not exist
  * ...999 -> bank rejects the link request
  * ...000 -> account starts with a low balance (100,000 VND) -> deposits above that fail
  * otherwise the account starts with 50,000,000 VND
The holder name returned is the requested holder name, upper-cased without accents
(as a real bank would display it), which simulates the bank confirming the owner.
"""
import os
import unicodedata
import uuid
from decimal import Decimal

from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.responses import JSONResponse
from pydantic import BaseModel, Field

from app import store
from app.security import require_service_token  # audit BH-17

app = FastAPI(title="Bank Payment Simulator", version="1.0.0")


@app.exception_handler(HTTPException)
async def flat_error(_: Request, exc: HTTPException):
    """Errors as {"code", "message"} like the other services."""
    body = exc.detail if isinstance(exc.detail, dict) else {"code": "ERROR", "message": str(exc.detail)}
    return JSONResponse(status_code=exc.status_code, content=body)

BANKS = {
    "VCB": "Vietcombank (mô phỏng)",
    "TCB": "Techcombank (mô phỏng)",
    "BIDV": "BIDV (mô phỏng)",
    "MB": "MB Bank (mô phỏng)",
    "ACB": "ACB (mô phỏng)",
    "VPB": "VPBank (mô phỏng)",
}
DEFAULT_BALANCE = int(os.getenv("BPS_DEFAULT_BALANCE", "50000000"))
LOW_BALANCE = 100_000


class LinkRequest(BaseModel):
    bankCode: str
    accountNumber: str = Field(pattern=r"^\d{6,20}$")
    holderName: str = Field(min_length=1, max_length=150)


class PaymentRequest(BaseModel):
    paymentRequestId: uuid.UUID
    bankCode: str
    accountNumber: str
    amount: Decimal = Field(gt=0)
    description: str | None = None


class TopUpRequest(BaseModel):
    amount: int = Field(gt=0)


def bank_name_of(code: str) -> str:
    name = BANKS.get(code.upper())
    if name is None:
        raise HTTPException(status_code=400, detail={"code": "UNKNOWN_BANK", "message": "Ngân hàng không được hỗ trợ"})
    return name


def normalize_name(name: str) -> str:
    s = name.replace("đ", "d").replace("Đ", "D")
    s = "".join(c for c in unicodedata.normalize("NFD", s) if unicodedata.category(c) != "Mn")
    return " ".join(s.upper().split())


def payment_view(row) -> dict:
    return {
        "paymentRequestId": row["payment_request_id"],
        "status": row["status"],
        "reference": row["reference"],
        "failureCode": row["failure_code"],
        "reason": row["reason"],
        "amount": row["amount"],
    }


@app.get("/health")
def health():
    return {"status": "UP"}


@app.get("/api/v1/banks", dependencies=[Depends(require_service_token)])
def banks():
    return [{"bankCode": k, "bankName": v} for k, v in BANKS.items()]


@app.post("/api/v1/account-links", dependencies=[Depends(require_service_token)])
def request_link(req: LinkRequest):
    """Bank-side confirmation of a wallet link request (UC09)."""
    code = req.bankCode.upper()
    bank_name = bank_name_of(code)
    if req.accountNumber.endswith("404"):
        return {"status": "NOT_FOUND", "bankName": bank_name, "reason": "Số tài khoản không tồn tại tại ngân hàng"}
    if req.accountNumber.endswith("999"):
        return {"status": "REJECTED", "bankName": bank_name, "reason": "Ngân hàng từ chối yêu cầu liên kết"}
    holder = normalize_name(req.holderName)
    with store.tx() as c:
        row = c.execute("SELECT * FROM bank_accounts WHERE bank_code=? AND account_number=?",
                        (code, req.accountNumber)).fetchone()
        if row is None:
            balance = LOW_BALANCE if req.accountNumber.endswith("000") else DEFAULT_BALANCE
            c.execute("INSERT INTO bank_accounts (bank_code, account_number, holder_name, balance) VALUES (?,?,?,?)",
                      (code, req.accountNumber, holder, balance))
        elif row["holder_name"] != holder:
            return {"status": "REJECTED", "bankName": bank_name,
                    "reason": "Tên chủ tài khoản ngân hàng không khớp với chủ ví"}
        ref = "LNK-" + uuid.uuid4().hex[:12].upper()
        c.execute("INSERT INTO links (link_reference, bank_code, account_number, holder_name) VALUES (?,?,?,?)",
                  (ref, code, req.accountNumber, holder))
    return {"status": "APPROVED", "bankName": bank_name, "accountHolderName": holder, "linkReference": ref}


@app.post("/api/v1/payments", dependencies=[Depends(require_service_token)])
def charge(req: PaymentRequest):
    """Debit the bank account in favour of the wallet. Idempotent on paymentRequestId."""
    pid = str(req.paymentRequestId)
    code = req.bankCode.upper()
    bank_name_of(code)
    if req.amount != req.amount.to_integral_value():
        raise HTTPException(status_code=400, detail={"code": "INVALID_AMOUNT", "message": "Số tiền phải là số nguyên"})
    amount = int(req.amount)
    with store.tx() as c:
        existing = c.execute("SELECT * FROM payments WHERE payment_request_id=?", (pid,)).fetchone()
        if existing is not None:
            if existing["amount"] != amount or existing["account_number"] != req.accountNumber:
                raise HTTPException(status_code=409, detail={"code": "DUPLICATE_REQUEST_MISMATCH",
                                                             "message": "paymentRequestId đã dùng với dữ liệu khác"})
            return payment_view(existing)

        linked = c.execute("SELECT 1 FROM links WHERE bank_code=? AND account_number=?",
                           (code, req.accountNumber)).fetchone()
        acc = c.execute("SELECT * FROM bank_accounts WHERE bank_code=? AND account_number=?",
                        (code, req.accountNumber)).fetchone()
        status, ref, fcode, reason = "SUCCEEDED", None, None, None
        if linked is None or acc is None:
            status, fcode, reason = "FAILED", "LINK_NOT_FOUND", "Tài khoản chưa được liên kết tại ngân hàng"
        elif acc["balance"] < amount:
            status, fcode, reason = "FAILED", "INSUFFICIENT_FUNDS", "Số dư tài khoản ngân hàng không đủ"
        else:
            c.execute("UPDATE bank_accounts SET balance = balance - ? WHERE bank_code=? AND account_number=?",
                      (amount, code, req.accountNumber))
            ref = "BPS-" + uuid.uuid4().hex[:16].upper()
        c.execute("""INSERT INTO payments (payment_request_id, bank_code, account_number, amount, description,
                     status, reference, failure_code, reason) VALUES (?,?,?,?,?,?,?,?,?)""",
                  (pid, code, req.accountNumber, amount, req.description, status, ref, fcode, reason))
        row = c.execute("SELECT * FROM payments WHERE payment_request_id=?", (pid,)).fetchone()
    return payment_view(row)


@app.get("/api/v1/payments/{payment_request_id}", dependencies=[Depends(require_service_token)])
def get_payment(payment_request_id: uuid.UUID):
    row = store.connection().execute("SELECT * FROM payments WHERE payment_request_id=?",
                                     (str(payment_request_id),)).fetchone()
    if row is None:
        raise HTTPException(status_code=404, detail={"code": "PAYMENT_NOT_FOUND", "message": "Không tìm thấy thanh toán"})
    return payment_view(row)


@app.post("/api/v1/payments/{payment_request_id}/refund", dependencies=[Depends(require_service_token)])
def refund(payment_request_id: uuid.UUID):
    pid = str(payment_request_id)
    with store.tx() as c:
        row = c.execute("SELECT * FROM payments WHERE payment_request_id=?", (pid,)).fetchone()
        if row is None:
            raise HTTPException(status_code=404, detail={"code": "PAYMENT_NOT_FOUND", "message": "Không tìm thấy thanh toán"})
        if row["status"] == "SUCCEEDED":
            c.execute("UPDATE bank_accounts SET balance = balance + ? WHERE bank_code=? AND account_number=?",
                      (row["amount"], row["bank_code"], row["account_number"]))
            c.execute("UPDATE payments SET status='REFUNDED', refunded_at=CURRENT_TIMESTAMP WHERE payment_request_id=?",
                      (pid,))
        row = c.execute("SELECT * FROM payments WHERE payment_request_id=?", (pid,)).fetchone()
    return payment_view(row)


# ---- simulator console helpers (development only) -----------------------------------------
@app.get("/api/v1/accounts/{bank_code}/{account_number}", dependencies=[Depends(require_service_token)])
def account(bank_code: str, account_number: str):
    row = store.connection().execute("SELECT * FROM bank_accounts WHERE bank_code=? AND account_number=?",
                                     (bank_code.upper(), account_number)).fetchone()
    if row is None:
        raise HTTPException(status_code=404, detail={"code": "ACCOUNT_NOT_FOUND", "message": "Không tìm thấy tài khoản"})
    return {"bankCode": row["bank_code"], "accountNumber": row["account_number"],
            "holderName": row["holder_name"], "balance": row["balance"]}


@app.post("/api/v1/accounts/{bank_code}/{account_number}/top-up", dependencies=[Depends(require_service_token)])
def top_up(bank_code: str, account_number: str, req: TopUpRequest):
    with store.tx() as c:
        n = c.execute("UPDATE bank_accounts SET balance = balance + ? WHERE bank_code=? AND account_number=?",
                      (req.amount, bank_code.upper(), account_number)).rowcount
    if n == 0:
        raise HTTPException(status_code=404, detail={"code": "ACCOUNT_NOT_FOUND", "message": "Không tìm thấy tài khoản"})
    return account(bank_code, account_number)
