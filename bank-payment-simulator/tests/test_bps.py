import os
import uuid

os.environ["BPS_DB_PATH"] = ":memory:"
os.environ.setdefault("BPS_TOKEN", "test-bps-token-0123456789abcdefghijklmnop")

from fastapi.testclient import TestClient  # noqa: E402

from app.main import app, normalize_name  # noqa: E402

client = TestClient(app, headers={"X-Service-Token": os.environ["BPS_TOKEN"]})


def test_requires_service_token():  # audit BH-17
    anonymous = TestClient(app)
    assert anonymous.get("/health").status_code == 200
    r = anonymous.post("/api/v1/payments", json={"paymentRequestId": str(uuid.uuid4()), "bankCode": "VCB",
                                                 "accountNumber": "123456", "amount": 1})
    assert r.status_code == 401 and r.json()["code"] == "UNAUTHENTICATED"


def link(number, name="Nguyễn Văn Đức"):
    return client.post("/api/v1/account-links", json={"bankCode": "VCB", "accountNumber": number, "holderName": name}).json()


def pay(number, amount, pid=None):
    return client.post("/api/v1/payments", json={
        "paymentRequestId": pid or str(uuid.uuid4()), "bankCode": "VCB", "accountNumber": number, "amount": amount})


def test_normalize_name():
    assert normalize_name("  Nguyễn Văn  Đức ") == "NGUYEN VAN DUC"


def test_link_rules():
    assert link("1234567404")["status"] == "NOT_FOUND"
    assert link("1234567999")["status"] == "REJECTED"
    r = link("1234567001")
    assert r["status"] == "APPROVED" and r["accountHolderName"] == "NGUYEN VAN DUC"
    assert link("1234567001", name="Someone Else")["status"] == "REJECTED"


def test_payment_is_idempotent():
    link("2234567001")
    pid = str(uuid.uuid4())
    first = pay("2234567001", 1_000_000, pid).json()
    again = pay("2234567001", 1_000_000, pid).json()
    assert first["status"] == "SUCCEEDED"
    assert again["reference"] == first["reference"]
    assert client.get("/api/v1/accounts/VCB/2234567001").json()["balance"] == 49_000_000
    assert pay("2234567001", 2_000_000, pid).status_code == 409


def test_insufficient_funds_and_unlinked():
    link("3234567000")
    assert pay("3234567000", 200_000).json()["failureCode"] == "INSUFFICIENT_FUNDS"
    assert pay("9999999123", 1000).json()["failureCode"] == "LINK_NOT_FOUND"


def test_refund_restores_balance():
    link("4234567001")
    pid = str(uuid.uuid4())
    pay("4234567001", 500_000, pid)
    r = client.post(f"/api/v1/payments/{pid}/refund").json()
    assert r["status"] == "REFUNDED"
    assert client.get("/api/v1/accounts/VCB/4234567001").json()["balance"] == 50_000_000
    # refund twice does not double-credit
    client.post(f"/api/v1/payments/{pid}/refund")
    assert client.get("/api/v1/accounts/VCB/4234567001").json()["balance"] == 50_000_000
