-- Since when a transaction waits for an administrator. Set the first time it gets there; a retry that fails keeps it.
ALTER TABLE transactions ADD COLUMN review_since TIMESTAMPTZ;
UPDATE transactions SET review_since = updated_at WHERE status = 'NEEDS_REVIEW';
