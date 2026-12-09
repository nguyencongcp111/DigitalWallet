-- Update 9/12/2026: OTPChallenge (Auth Service owns OTP creation/verification) + in-app notifications.

CREATE TABLE otp_challenges (
    otp_id         UUID PRIMARY KEY,
    account_id     UUID         NOT NULL REFERENCES accounts (account_id),
    purpose        VARCHAR(40)  NOT NULL
        CHECK (purpose IN ('TRANSFER_CONFIRMATION', 'DEPOSIT_CONFIRMATION', 'EMAIL_VERIFICATION')),
    recipient      VARCHAR(255) NOT NULL,              -- email the code was sent to
    code_hash      VARCHAR(64)  NOT NULL,              -- SHA-256(pepper | otp_id | code); never the code itself
    reference_type VARCHAR(30)  NOT NULL CHECK (reference_type IN ('TRANSACTION', 'ACCOUNT')),
    reference_id   VARCHAR(100) NOT NULL,              -- logical reference, not a cross-service FK
    status         VARCHAR(20)  NOT NULL CHECK (status IN ('AVAILABLE', 'USED', 'EXPIRED', 'INVALIDATED')),
    attempt_count  INTEGER      NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    max_attempts   INTEGER      NOT NULL CHECK (max_attempts > 0),
    expires_at     TIMESTAMPTZ  NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    used_at        TIMESTAMPTZ
);
CREATE INDEX ix_otp_lookup ON otp_challenges (account_id, purpose, reference_type, reference_id, created_at DESC);
-- At most one usable code per business object at a time.
CREATE UNIQUE INDEX ux_otp_one_available ON otp_challenges (purpose, reference_type, reference_id)
    WHERE status = 'AVAILABLE';

CREATE TABLE notifications (
    notification_id UUID PRIMARY KEY,
    account_id      UUID         NOT NULL REFERENCES accounts (account_id),
    type            VARCHAR(40)  NOT NULL,
    title           VARCHAR(150) NOT NULL,
    message         VARCHAR(500) NOT NULL,
    action          VARCHAR(40),                      -- e.g. VERIFY_EMAIL: what clicking it opens
    read_at         TIMESTAMPTZ,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_notifications_account ON notifications (account_id, created_at DESC);
