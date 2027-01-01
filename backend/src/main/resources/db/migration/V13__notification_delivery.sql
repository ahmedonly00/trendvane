-- Email and browser-push delivery of notifications. Notifications that already exist count as delivered, so nothing
-- old is sent when this ships. New tables plus one nullable column: no table rewrite.
ALTER TABLE notifications ADD COLUMN delivered_at timestamptz;
UPDATE notifications SET delivered_at = created_at;
CREATE INDEX notifications_undelivered ON notifications (created_at) WHERE delivered_at IS NULL;   -- the delivery job

-- A missing row means the defaults: email on.
CREATE TABLE notification_settings (
    user_id        uuid PRIMARY KEY REFERENCES users (id),
    email_enabled  boolean NOT NULL,
    updated_at     timestamptz NOT NULL DEFAULT now()
);

-- One row per browser that allowed push. The endpoint identifies the browser; a new sign-in on it takes it over.
CREATE TABLE push_subscriptions (
    id          uuid PRIMARY KEY,
    user_id     uuid NOT NULL REFERENCES users (id),
    endpoint    text NOT NULL UNIQUE CHECK (length(endpoint) <= 2048),
    p256dh      text NOT NULL,
    auth        text NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX push_subscriptions_user ON push_subscriptions (user_id);
