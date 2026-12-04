-- Trade setups imported from a Breakout Desk export (Instagram chart posts).
-- One row per setup; re-importing the same post image + symbol updates the row in place.
-- signal_id links the setup to the signal created from it via "Add to signals".
CREATE TABLE instagram_trades (
    id                 BIGSERIAL PRIMARY KEY,
    symbol             VARCHAR(50)   NOT NULL,
    timeframe          VARCHAR(10),
    chart_date         VARCHAR(10),
    direction          VARCHAR(10),
    entry_level        NUMERIC(18,2),
    stop_loss          NUMERIC(18,2),
    stop_loss_note     VARCHAR(50),
    targets            VARCHAR(500)  NOT NULL DEFAULT '',   -- comma-separated, ascending
    potential_move_pct NUMERIC(10,2),
    notes              TEXT,
    post_shortcode     VARCHAR(64)   NOT NULL,
    post_url           VARCHAR(255),
    post_date_utc      VARCHAR(40),
    image_index        INT           NOT NULL,
    caption            TEXT,
    signal_id          BIGINT        REFERENCES signals(id),
    imported_at        TIMESTAMP     NOT NULL DEFAULT NOW(),
    updated_at         TIMESTAMP     NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_instagram_trade_setup UNIQUE (post_shortcode, image_index, symbol)
);

CREATE INDEX idx_instagram_trades_post_date ON instagram_trades(post_date_utc DESC);
CREATE INDEX idx_instagram_trades_signal ON instagram_trades(signal_id);

ALTER TABLE signals DROP CONSTRAINT signals_source_check;
ALTER TABLE signals ADD CONSTRAINT signals_source_check
    CHECK (source IN ('GOOGLE_SHEET', 'MANUAL', 'INSTAGRAM'));
