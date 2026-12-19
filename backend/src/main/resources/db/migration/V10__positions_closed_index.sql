-- Closed-position history is read per account, newest closed first, a page at a time (GET /trading/positions?status=CLOSED).
-- Partial index: open positions already have positions_open. Plain CREATE INDEX briefly blocks writes to positions
-- while it builds; fine at the current size. For a large table, build it CONCURRENTLY outside a transaction instead.
CREATE INDEX positions_account_closed ON positions (account_id, closed_at DESC, id) WHERE status = 'CLOSED';
