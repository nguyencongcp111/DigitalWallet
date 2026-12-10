-- Review A3: idempotency is tracked in its own table, scoped per account, with a hash of the request.

CREATE TABLE idempotency_records (
    id              UUID PRIMARY KEY,
    account_id      UUID         NOT NULL,          -- owner of the request
    idempotency_key VARCHAR(100) NOT NULL,          -- key supplied by the client
    request_hash    VARCHAR(64)  NOT NULL,          -- SHA-256 of the normalized request
    resource_id     UUID,                           -- transaction created by the request
    status          VARCHAR(20)  NOT NULL CHECK (status IN ('IN_PROGRESS', 'COMPLETED')),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at      TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ux_idem_account_key UNIQUE (account_id, idempotency_key)
);
CREATE INDEX ix_idem_expires ON idempotency_records (expires_at);

-- Existing transactions keep answering replays until their records expire.
INSERT INTO idempotency_records (id, account_id, idempotency_key, request_hash, resource_id, status, created_at, expires_at)
SELECT gen_random_uuid(), initiator_account_id, idempotency_key, 'legacy', transaction_id, 'COMPLETED',
       created_at, created_at + INTERVAL '24 hours'
FROM transactions;

-- The key is no longer globally unique (it is unique per account, in idempotency_records).
ALTER TABLE transactions DROP CONSTRAINT IF EXISTS transactions_idempotency_key_key;

-- Payment -> Auth: the key used to issue the first OTP, so a retried request never sends a second email.
ALTER TABLE transactions
    ADD COLUMN otp_request_key UUID,
    ADD COLUMN otp_sent_at     TIMESTAMPTZ;
UPDATE transactions SET otp_request_key = gen_random_uuid(), otp_sent_at = created_at;
ALTER TABLE transactions ALTER COLUMN otp_request_key SET NOT NULL;
