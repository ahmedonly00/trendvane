-- Paper-trading realism: limit and stop orders that wait for their price, and commission per fill.
-- Existing rows stay valid: every existing order is MARKET (price NULL), every existing position had no commission.
ALTER TABLE orders DROP CONSTRAINT orders_type_check;
ALTER TABLE orders ADD CONSTRAINT orders_type_check CHECK (type IN ('MARKET', 'LIMIT', 'STOP'));
ALTER TABLE orders DROP CONSTRAINT orders_status_check;
ALTER TABLE orders ADD CONSTRAINT orders_status_check CHECK (status IN ('RISK_REJECTED', 'FILLED', 'FAILED', 'PENDING', 'CANCELLED'));
ALTER TABLE orders ADD COLUMN price numeric(20, 10) CHECK (price > 0);          -- the limit or stop price
ALTER TABLE orders ADD COLUMN resolved_at timestamptz;                         -- when a pending order filled, was refused or cancelled
ALTER TABLE orders ADD CONSTRAINT orders_price_iff_pending_type CHECK ((type = 'MARKET') = (price IS NULL));
CREATE INDEX orders_pending ON orders (symbol) WHERE status = 'PENDING';       -- the trigger job

ALTER TABLE positions ADD COLUMN commission numeric(20, 2) NOT NULL DEFAULT 0; -- round trip, charged when the order filled
