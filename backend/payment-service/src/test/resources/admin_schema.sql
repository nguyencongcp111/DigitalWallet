-- H2 mirror of V4 and V5 (Flyway is off in @DataJpaTest). H2 has no partial index: the row lock is what is tested here.
CREATE TABLE IF NOT EXISTS risk_evaluations (
    evaluation_id UUID PRIMARY KEY, transaction_id UUID NOT NULL, features TEXT NOT NULL, evaluation_status VARCHAR(20) NOT NULL,
    risk_score NUMERIC(5, 4), risk_level VARCHAR(10), model TEXT, reasons TEXT NOT NULL, step_up_required BOOLEAN NOT NULL,
    shadow_score NUMERIC(5, 4), shadow_level VARCHAR(10), shadow_model TEXT, shadow_reasons TEXT,
    created_at TIMESTAMP(6) WITH TIME ZONE DEFAULT now() NOT NULL);
CREATE TABLE IF NOT EXISTS risk_labels (
    label_id UUID PRIMARY KEY, transaction_id UUID NOT NULL, evaluation_id UUID NOT NULL, label VARCHAR(10) NOT NULL,
    blind BOOLEAN NOT NULL, note VARCHAR(500), labelled_by UUID NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE DEFAULT now() NOT NULL);
CREATE TABLE IF NOT EXISTS admin_actions (
    action_id UUID PRIMARY KEY, transaction_id UUID NOT NULL, action VARCHAR(20) NOT NULL, performed_by UUID NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE DEFAULT now() NOT NULL);
