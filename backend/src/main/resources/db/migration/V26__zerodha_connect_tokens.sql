-- One-tap Zerodha connect links sent in the morning Telegram reminders. Only a SHA-256 hash is
-- stored. A link shows the user's TOTP code and starts Kite login once; it never signs into the app.
CREATE TABLE zerodha_connect_tokens (
    id         BIGSERIAL PRIMARY KEY,
    user_id    BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    expires_at TIMESTAMP NOT NULL,
    used_at    TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_zerodha_connect_tokens_expires ON zerodha_connect_tokens(expires_at);
