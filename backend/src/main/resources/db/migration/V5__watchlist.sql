CREATE TABLE watchlist_items (
    user_id    uuid NOT NULL REFERENCES users (id),
    symbol     text NOT NULL REFERENCES instruments (symbol),
    position   int NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, symbol)
);
