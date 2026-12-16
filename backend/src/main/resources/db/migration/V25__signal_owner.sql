-- Personal signals: created when a user records a Kite trade that had no signal. Visible to and
-- tradable by that user only, and never auto-traded. NULL = shared signal (admin, sheet, Instagram).
ALTER TABLE signals ADD COLUMN owner_user_id BIGINT REFERENCES users(id) ON DELETE CASCADE;
CREATE INDEX idx_signals_owner_user_id ON signals(owner_user_id) WHERE owner_user_id IS NOT NULL;
