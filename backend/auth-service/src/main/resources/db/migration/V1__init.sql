-- Auth Service schema.
CREATE TABLE accounts (
    account_id     UUID PRIMARY KEY,
    full_name      VARCHAR(150) NOT NULL,
    dob            DATE,
    email          VARCHAR(255) NOT NULL UNIQUE,   -- stored lower-case
    phone_number   VARCHAR(20),
    password_hash  VARCHAR(100) NOT NULL,          -- BCrypt hash only
    account_status VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE'
        CHECK (account_status IN ('ACTIVE', 'INACTIVE', 'LOCKED')),
    email_verified BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
