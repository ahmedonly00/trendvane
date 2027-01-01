-- Rule strategies and their backtests (trading-engine-design.md §9). New tables only: no change to existing data.
CREATE TABLE strategies (
    id          uuid PRIMARY KEY,
    user_id     uuid NOT NULL REFERENCES users (id),
    name        text NOT NULL CHECK (length(name) BETWEEN 1 AND 80),
    definition  jsonb NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX strategies_user_created ON strategies (user_id, created_at DESC);

-- A backtest keeps the definition it ran (definition), so later edits or deletes of the strategy do not change it.
CREATE TABLE backtests (
    id            uuid PRIMARY KEY,
    user_id       uuid NOT NULL REFERENCES users (id),
    strategy_id   uuid REFERENCES strategies (id) ON DELETE SET NULL,
    strategy_name text NOT NULL,
    definition    jsonb NOT NULL,
    symbol        text NOT NULL REFERENCES instruments (symbol),
    timeframe     text NOT NULL,
    costs         jsonb NOT NULL,
    data_source   text NOT NULL,
    metrics       jsonb NOT NULL,
    equity        jsonb NOT NULL,
    trades        jsonb NOT NULL,
    created_at    timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX backtests_user_created ON backtests (user_id, created_at DESC);
