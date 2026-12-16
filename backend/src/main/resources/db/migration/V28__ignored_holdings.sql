-- Holdings a user keeps outside the app (e.g. long-term investments): the 09:20 unmanaged-holdings
-- scan doesn't alert on them.
CREATE TABLE ignored_holdings (
    user_id    BIGINT      NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    symbol     VARCHAR(40) NOT NULL,
    created_at TIMESTAMP   NOT NULL DEFAULT NOW(),
    PRIMARY KEY (user_id, symbol)
);
