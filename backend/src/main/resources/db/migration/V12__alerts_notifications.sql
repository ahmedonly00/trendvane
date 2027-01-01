-- Price alerts and in-app notifications. New tables only: no change to existing data.
CREATE TABLE notifications (
    id          uuid PRIMARY KEY,
    user_id     uuid NOT NULL REFERENCES users (id),
    kind        text NOT NULL,
    title       text NOT NULL,
    body        text NOT NULL,
    link        text,
    created_at  timestamptz NOT NULL DEFAULT now(),
    read_at     timestamptz
);
CREATE INDEX notifications_user_created ON notifications (user_id, created_at DESC);
CREATE INDEX notifications_unread ON notifications (user_id) WHERE read_at IS NULL;

CREATE TABLE price_alerts (
    id               uuid PRIMARY KEY,
    user_id          uuid NOT NULL REFERENCES users (id),
    symbol           text NOT NULL REFERENCES instruments (symbol),
    direction        text NOT NULL CHECK (direction IN ('ABOVE', 'BELOW')),
    price            numeric(20, 10) NOT NULL CHECK (price > 0),
    note             text CHECK (length(note) <= 140),
    status           text NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'TRIGGERED', 'CANCELLED')),
    created_at       timestamptz NOT NULL DEFAULT now(),
    triggered_at     timestamptz,
    triggered_price  numeric(20, 10)
);
CREATE INDEX price_alerts_active ON price_alerts (symbol) WHERE status = 'ACTIVE';   -- the checking job
CREATE INDEX price_alerts_user_created ON price_alerts (user_id, created_at DESC);  -- the Alerts page
