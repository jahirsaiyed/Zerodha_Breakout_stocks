-- The Zerodha client id each app user connected (from Kite's session response). A Zerodha account
-- can be connected to only one app user, and an app user's connection can't silently switch to a
-- different Zerodha account (Disconnect clears it first).
ALTER TABLE user_configs ADD COLUMN zerodha_user_id VARCHAR(32);
CREATE UNIQUE INDEX uq_user_configs_zerodha_user_id ON user_configs(zerodha_user_id)
    WHERE zerodha_user_id IS NOT NULL;
