-- Wallet & Ledger Service schema (owned exclusively by this service).

CREATE TABLE ledger_accounts (
    ledger_account_id UUID PRIMARY KEY,
    account_code      VARCHAR(50)  NOT NULL UNIQUE,
    account_name      VARCHAR(150) NOT NULL,
    account_type      VARCHAR(20)  NOT NULL
        CHECK (account_type IN ('ASSET', 'LIABILITY', 'REVENUE', 'EXPENSE', 'EQUITY')),
    status            VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE wallets (
    wallet_id         UUID PRIMARY KEY,
    account_id        UUID          NOT NULL UNIQUE,          -- Account lives in Auth Service: no physical FK
    ledger_account_id UUID          NOT NULL UNIQUE REFERENCES ledger_accounts (ledger_account_id),
    wallet_number     VARCHAR(20)   NOT NULL UNIQUE,
    balance           NUMERIC(19, 2) NOT NULL DEFAULT 0 CHECK (balance >= 0),
    wallet_status     VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE'
        CHECK (wallet_status IN ('ACTIVE', 'LOCKED', 'CLOSED')),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- One row per financial transaction applied to the ledger. Its primary key is the
-- idempotency guard: the same transaction_id can never be posted twice.
CREATE TABLE ledger_postings (
    transaction_id UUID PRIMARY KEY,                           -- Transaction lives in Payment Service
    posting_type   VARCHAR(20) NOT NULL CHECK (posting_type IN ('TRANSFER', 'DEPOSIT')),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE ledger_entries (
    entry_id          UUID PRIMARY KEY,
    transaction_id    UUID           NOT NULL REFERENCES ledger_postings (transaction_id),
    ledger_account_id UUID           NOT NULL REFERENCES ledger_accounts (ledger_account_id),
    entry_type        VARCHAR(6)     NOT NULL CHECK (entry_type IN ('DEBIT', 'CREDIT')),
    amount            NUMERIC(19, 2) NOT NULL CHECK (amount > 0),
    created_at        TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE INDEX ix_ledger_entries_tx ON ledger_entries (transaction_id);
CREATE INDEX ix_ledger_entries_account ON ledger_entries (ledger_account_id);

-- System ledger accounts (not backed by a wallet).
INSERT INTO ledger_accounts (ledger_account_id, account_code, account_name, account_type) VALUES
    ('00000000-0000-0000-0000-000000000001', 'SYS_BANK_SETTLEMENT', 'Tiền gửi tại ngân hàng mô phỏng (đối ứng nạp tiền)', 'ASSET'),
    ('00000000-0000-0000-0000-000000000002', 'SYS_FEE_REVENUE',     'Doanh thu phí giao dịch',                          'REVENUE');
