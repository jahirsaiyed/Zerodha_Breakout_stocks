-- Nightly job copies new Instagram setups into signals for users who switch this on. Off by default.
ALTER TABLE user_configs
    ADD COLUMN auto_add_instagram_signals BOOLEAN NOT NULL DEFAULT FALSE;
