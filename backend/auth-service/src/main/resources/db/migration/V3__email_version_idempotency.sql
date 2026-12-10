-- Review fixes A1/A2/A4 + idempotent OTP issuing (A3).

-- A2/A4: every email change bumps the version; an OTP is only valid for the version it was issued for.
ALTER TABLE accounts ADD COLUMN email_version INTEGER NOT NULL DEFAULT 0;

-- A1: one challenge per business object; a resend replaces the code but keeps attempt_count.
ALTER TABLE otp_challenges
    ADD COLUMN email_version INTEGER     NOT NULL DEFAULT 0,
    ADD COLUMN resend_count  INTEGER     NOT NULL DEFAULT 0 CHECK (resend_count >= 0),
    ADD COLUMN last_sent_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    ADD COLUMN locked_until  TIMESTAMPTZ;           -- email verification: wait after too many wrong codes
UPDATE otp_challenges SET last_sent_at = created_at;

-- A3: callers (Payment Service, web app) retry OTP issuing with the same key without sending a second email.
CREATE TABLE idempotency_records (
    id              UUID PRIMARY KEY,
    caller_service  VARCHAR(50)  NOT NULL,
    account_id      UUID         NOT NULL,
    idempotency_key VARCHAR(200) NOT NULL,
    request_hash    VARCHAR(64)  NOT NULL,
    resource_id     UUID,                              -- otp_id
    status          VARCHAR(20)  NOT NULL CHECK (status IN ('IN_PROGRESS', 'COMPLETED')),
    response_body   TEXT,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at      TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ux_idem_caller_key UNIQUE (caller_service, idempotency_key)
);
CREATE INDEX ix_idem_expires ON idempotency_records (expires_at);
