-- Closing-basis stop-loss exits are tracked until Zerodha confirms the sell, instead of closing the
-- position as soon as the order is placed. A breached position stays ACTIVE with sl_exit_due_at set;
-- the exit service retries every few minutes (and from 09:15 next day if the market is closed).
ALTER TABLE positions ADD COLUMN sl_exit_due_at TIMESTAMP;
ALTER TABLE positions ADD COLUMN sl_exit_order_id VARCHAR(64);
ALTER TABLE positions ADD COLUMN sl_exit_placed_at TIMESTAMP;
ALTER TABLE positions ADD COLUMN sl_exit_attempts INT NOT NULL DEFAULT 0;
ALTER TABLE positions ADD COLUMN sl_exit_alerted BOOLEAN NOT NULL DEFAULT FALSE;
