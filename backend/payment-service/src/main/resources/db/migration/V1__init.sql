-- Payment Service schema. Wallet / account ids are references to other services (no physical FK).

CREATE TABLE linked_bank_accounts (
    linked_bank_account_id UUID PRIMARY KEY,
    account_id             UUID         NOT NULL,
    bank_code              VARCHAR(20)  NOT NULL,
    bank_name              VARCHAR(100) NOT NULL,
    account_number         VARCHAR(30)  NOT NULL,
    account_holder_name    VARCHAR(150) NOT NULL,
    status                 VARCHAR(20)  NOT NULL CHECK (status IN ('ACTIVE', 'UNLINKED')),
    is_default             BOOLEAN      NOT NULL DEFAULT FALSE,
    link_reference         VARCHAR(100),             -- reference returned by the Bank Payment Simulator
    linked_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    unlinked_at            TIMESTAMPTZ
);
CREATE INDEX ix_lba_account ON linked_bank_accounts (account_id);
-- A bank account can be actively linked to at most one wallet.
CREATE UNIQUE INDEX ux_lba_active_bank_account ON linked_bank_accounts (bank_code, account_number)
    WHERE status = 'ACTIVE';

CREATE TABLE transactions (
    transaction_id         UUID PRIMARY KEY,
    transaction_type       VARCHAR(20)    NOT NULL CHECK (transaction_type IN ('TRANSFER', 'DEPOSIT')),
    initiator_account_id   UUID           NOT NULL,
    sender_wallet_id       UUID,
    receiver_wallet_id     UUID           NOT NULL,
    linked_bank_account_id UUID REFERENCES linked_bank_accounts (linked_bank_account_id),
    -- display snapshots taken when the transaction is created
    sender_name            VARCHAR(150),
    sender_wallet_number   VARCHAR(20),
    receiver_name          VARCHAR(150),
    receiver_wallet_number VARCHAR(20)    NOT NULL,
    amount                 NUMERIC(19, 2) NOT NULL CHECK (amount > 0),
    fee                    NUMERIC(19, 2) NOT NULL DEFAULT 0 CHECK (fee >= 0),
    description            VARCHAR(255),
    status                 VARCHAR(30)    NOT NULL CHECK (status IN ('PENDING_OTP', 'OTP_VERIFIED', 'PENDING_STEP_UP',
                                                    'PROCESSING', 'COMPLETED', 'FAILED', 'CANCELLED', 'EXPIRED')),
    failure_code           VARCHAR(60),
    failure_reason         VARCHAR(255),
    idempotency_key        VARCHAR(100)   NOT NULL UNIQUE,
    -- risk assessment (FDS)
    evaluation_status      VARCHAR(20) CHECK (evaluation_status IN ('EVALUATED', 'NOT_EVALUATED')),
    risk_score             NUMERIC(5, 4),
    risk_level             VARCHAR(10) CHECK (risk_level IN ('LOW', 'MEDIUM', 'HIGH')),
    risk_reasons           VARCHAR(1000),
    risk_model             VARCHAR(100),
    step_up_required       BOOLEAN        NOT NULL DEFAULT FALSE,
    step_up_method         VARCHAR(30),
    step_up_completed_at   TIMESTAMPTZ,
    -- bank (BPS) reference for deposits
    bank_reference         VARCHAR(100),
    created_at             TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ    NOT NULL DEFAULT now(),
    completed_at           TIMESTAMPTZ,
    CONSTRAINT ck_tx_type_fields CHECK (
        (transaction_type = 'TRANSFER' AND sender_wallet_id IS NOT NULL AND linked_bank_account_id IS NULL)
     OR (transaction_type = 'DEPOSIT'  AND sender_wallet_id IS NULL     AND linked_bank_account_id IS NOT NULL)),
    CONSTRAINT ck_tx_not_self CHECK (sender_wallet_id IS NULL OR sender_wallet_id <> receiver_wallet_id)
);
CREATE INDEX ix_tx_initiator_created ON transactions (initiator_account_id, created_at DESC);
CREATE INDEX ix_tx_receiver_created ON transactions (receiver_wallet_id, created_at DESC);
CREATE INDEX ix_tx_status_updated ON transactions (status, updated_at);
