-- Signals a user chose not to auto-trade (/skip in Telegram or Skip on the Signals page).
-- Per user, because signals are shared across users.
CREATE TABLE signal_skips (
    user_id    BIGINT    NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    signal_id  BIGINT    NOT NULL REFERENCES signals(id) ON DELETE CASCADE,
    created_at TIMESTAMP NOT NULL DEFAULT NOW(),
    PRIMARY KEY (user_id, signal_id)
);
