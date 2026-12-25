-- One row per risk evaluation: the inputs FDS saw, the decision, and what the shadow model would have said.
-- A transaction can have several rows when the reconciler evaluates it again. No names, e-mails or wallet numbers.
CREATE TABLE risk_evaluations (
    evaluation_id     UUID PRIMARY KEY,
    transaction_id    UUID        NOT NULL REFERENCES transactions (transaction_id),
    features          JSONB       NOT NULL,
    evaluation_status VARCHAR(20) NOT NULL CHECK (evaluation_status IN ('EVALUATED', 'NOT_EVALUATED')),
    risk_score        NUMERIC(5, 4),
    risk_level        VARCHAR(10),
    model             TEXT,
    reasons           TEXT        NOT NULL,
    step_up_required  BOOLEAN     NOT NULL,
    shadow_score      NUMERIC(5, 4),
    shadow_level      VARCHAR(10),
    shadow_model      TEXT,
    shadow_reasons    TEXT,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_risk_eval_tx ON risk_evaluations (transaction_id);
CREATE INDEX ix_risk_eval_created ON risk_evaluations (created_at);
