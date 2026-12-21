import os
import uuid

os.environ.setdefault("FDS_TOKEN", "test-fds-token-0123456789abcdefghijklmnop")

from fastapi.testclient import TestClient  # noqa: E402

from app.main import app  # noqa: E402

client = TestClient(app, headers={"X-Service-Token": os.environ["FDS_TOKEN"]})


def test_requires_service_token():  # audit BH-17
    anonymous = TestClient(app)
    assert anonymous.get("/health").status_code == 200
    assert anonymous.post("/api/v1/evaluate", json=payload()).status_code == 401
    assert anonymous.post("/api/v1/evaluate", json=payload(), headers={"X-Service-Token": "wrong"}).status_code == 401


def payload(**kw):
    base = {
        "transactionId": str(uuid.uuid4()),
        "transactionType": "TRANSFER",
        "accountId": str(uuid.uuid4()),
        "amount": 100000,
        "fee": 0,
        "senderBalance": 5000000,
        "newRecipient": False,
        "txCountLastHour": 0,
        "amountLast24h": 0,
        "hourOfDay": 10,
        "accountAgeDays": 100,
    }
    base.update(kw)
    return base


def test_health():
    assert client.get("/health").json() == {"status": "UP"}


def test_small_known_transfer_is_low():
    r = client.post("/api/v1/evaluate", json=payload()).json()
    assert r["riskLevel"] == "LOW"
    assert r["evaluationStatus"] == "EVALUATED"
    assert r["reasons"] == []


def test_large_transfer_to_new_recipient_from_new_account_is_high():
    r = client.post("/api/v1/evaluate", json=payload(
        amount=20000000, senderBalance=30000000, newRecipient=True, accountAgeDays=0)).json()
    assert r["riskLevel"] == "HIGH"
    assert {"LARGE_AMOUNT", "NEW_RECIPIENT", "NEW_ACCOUNT"} <= set(r["reasons"])


def test_balance_drain_new_recipient_is_medium():
    r = client.post("/api/v1/evaluate", json=payload(
        amount=950000, senderBalance=1000000, newRecipient=True, accountAgeDays=0)).json()
    assert r["riskLevel"] == "MEDIUM"


def test_velocity_raises_score():
    low = client.post("/api/v1/evaluate", json=payload()).json()["riskScore"]
    high = client.post("/api/v1/evaluate", json=payload(txCountLastHour=6)).json()["riskScore"]
    assert high > low


def test_deposit_small_is_low():
    r = client.post("/api/v1/evaluate", json=payload(transactionType="DEPOSIT", amount=500000)).json()
    assert r["riskLevel"] == "LOW"


def test_invalid_amount_rejected():
    assert client.post("/api/v1/evaluate", json=payload(amount=0)).status_code == 422
