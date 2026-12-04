-- Instagram signals trade automatically by default; a user can switch it off.
ALTER TABLE user_configs
    ADD COLUMN auto_trade_instagram BOOLEAN NOT NULL DEFAULT TRUE;

-- Telegram alert when an active position's price comes within 2% of its stop.
ALTER TABLE user_configs
    ADD COLUMN near_stop_alerts_enabled BOOLEAN NOT NULL DEFAULT TRUE;

-- Price a position was closed at (null for live manual exits and older rows).
ALTER TABLE positions
    ADD COLUMN exit_price NUMERIC(18,2);

-- When the near-stop alert was last sent, so it goes out at most once a day per position.
ALTER TABLE positions
    ADD COLUMN near_stop_alerted_at TIMESTAMP;

-- Zerodha's reason for a rejected or cancelled order.
ALTER TABLE orders
    ADD COLUMN status_message VARCHAR(500);
