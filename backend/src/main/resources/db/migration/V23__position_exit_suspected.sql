-- Holdings reconciler (positions sold directly in Kite): two-check rule state, and a flag
-- for exits recorded at an estimated price (LTP) rather than an actual Kite sell price.
ALTER TABLE positions ADD COLUMN exit_suspected_at    TIMESTAMP;
ALTER TABLE positions ADD COLUMN exit_suspected_qty   INT;
ALTER TABLE positions ADD COLUMN exit_price_estimated BOOLEAN NOT NULL DEFAULT FALSE;
