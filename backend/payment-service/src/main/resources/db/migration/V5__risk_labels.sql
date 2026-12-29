-- Admin console: what a person thinks of a scored transfer. Rows are only added; a correction is a new row.
-- blind = true: the first label, given before the scores were shown. Only those are compared with rules and model.
CREATE TABLE risk_labels (
    label_id       UUID PRIMARY KEY,
    transaction_id UUID        NOT NULL REFERENCES transactions (transaction_id),
    evaluation_id  UUID        NOT NULL REFERENCES risk_evaluations (evaluation_id),
    label          VARCHAR(10) NOT NULL CHECK (label IN ('FRAUD', 'NORMAL', 'UNSURE')),
    blind          BOOLEAN     NOT NULL,
    note           VARCHAR(500),
    labelled_by    UUID        NOT NULL,   -- auth_db account, logical reference
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX ux_risk_labels_blind ON risk_labels (transaction_id) WHERE blind;
CREATE INDEX ix_risk_labels_tx ON risk_labels (transaction_id, created_at);

-- Who asked for a stuck transaction to be tried again, and when.
CREATE TABLE admin_actions (
    action_id      UUID PRIMARY KEY,
    transaction_id UUID        NOT NULL REFERENCES transactions (transaction_id),
    action         VARCHAR(20) NOT NULL CHECK (action IN ('RETRY')),
    performed_by   UUID        NOT NULL,   -- auth_db account, logical reference
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_admin_actions_tx ON admin_actions (transaction_id);
