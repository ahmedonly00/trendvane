-- Paper trading only: there is no live execution path in this schema or in the code.
CREATE TABLE risk_profiles (
    user_id                         uuid PRIMARY KEY REFERENCES users (id),
    max_risk_pct_per_trade          numeric(5, 2) NOT NULL DEFAULT 1.0 CHECK (max_risk_pct_per_trade BETWEEN 0.01 AND 5),
    max_lot                         numeric(12, 4) NOT NULL DEFAULT 5 CHECK (max_lot > 0),
    max_open_positions              int NOT NULL DEFAULT 5 CHECK (max_open_positions BETWEEN 1 AND 50),
    max_exposure_pct_per_instrument numeric(6, 2) NOT NULL DEFAULT 10 CHECK (max_exposure_pct_per_instrument BETWEEN 1 AND 100),
    max_daily_loss_pct              numeric(5, 2) NOT NULL DEFAULT 5 CHECK (max_daily_loss_pct BETWEEN 0.5 AND 50),
    kill_switch                     boolean NOT NULL DEFAULT false,
    updated_at                      timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE global_settings (
    key   text PRIMARY KEY,
    value jsonb NOT NULL
);
INSERT INTO global_settings VALUES ('trading_halted', 'false');

CREATE TABLE paper_accounts (
    id               uuid PRIMARY KEY,
    user_id          uuid NOT NULL REFERENCES users (id),
    currency         text NOT NULL DEFAULT 'USD',
    starting_balance numeric(20, 2) NOT NULL,
    balance          numeric(20, 2) NOT NULL,
    status           text NOT NULL CHECK (status IN ('ACTIVE', 'FROZEN', 'CLOSED')),
    created_at       timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX one_open_account_per_user ON paper_accounts (user_id) WHERE status <> 'CLOSED';

CREATE TABLE orders (
    id              uuid PRIMARY KEY,
    account_id      uuid NOT NULL REFERENCES paper_accounts (id),
    user_id         uuid NOT NULL REFERENCES users (id),
    idempotency_key text NOT NULL,
    request_hash    text NOT NULL,
    source          text NOT NULL CHECK (source IN ('MANUAL', 'ANALYSIS')),
    analysis_id     uuid REFERENCES analyses (id),
    symbol          text NOT NULL REFERENCES instruments (symbol),
    side            text NOT NULL CHECK (side IN ('BUY', 'SELL')),
    type            text NOT NULL CHECK (type IN ('MARKET')),
    volume          numeric(12, 4) NOT NULL CHECK (volume > 0),
    stop_loss       numeric(20, 10) NOT NULL,
    take_profit     numeric(20, 10),
    status          text NOT NULL CHECK (status IN ('RISK_REJECTED', 'FILLED', 'FAILED')),
    reject_code     text,
    reject_detail   text,
    risk_snapshot   jsonb NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, idempotency_key)
);
CREATE INDEX orders_account_created ON orders (account_id, created_at DESC);

CREATE TABLE fills (
    id             uuid PRIMARY KEY,
    order_id       uuid NOT NULL UNIQUE REFERENCES orders (id),
    price          numeric(20, 10) NOT NULL,
    volume         numeric(12, 4) NOT NULL,
    spread_applied numeric(20, 10) NOT NULL,
    commission     numeric(20, 2) NOT NULL DEFAULT 0,
    filled_at      timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE positions (
    id            uuid PRIMARY KEY,
    account_id    uuid NOT NULL REFERENCES paper_accounts (id),
    open_order_id uuid NOT NULL UNIQUE REFERENCES orders (id),
    symbol        text NOT NULL REFERENCES instruments (symbol),
    side          text NOT NULL CHECK (side IN ('BUY', 'SELL')),
    volume        numeric(12, 4) NOT NULL,
    entry_price   numeric(20, 10) NOT NULL,
    stop_loss     numeric(20, 10) NOT NULL,
    take_profit   numeric(20, 10),
    status        text NOT NULL CHECK (status IN ('OPEN', 'CLOSED')),
    close_price   numeric(20, 10),
    close_reason  text CHECK (close_reason IN ('STOP_LOSS', 'TAKE_PROFIT', 'MANUAL', 'KILL_SWITCH')),
    realised_pnl  numeric(20, 2),
    opened_at     timestamptz NOT NULL DEFAULT now(),
    closed_at     timestamptz,
    CHECK ((status = 'CLOSED') = (close_price IS NOT NULL AND realised_pnl IS NOT NULL AND closed_at IS NOT NULL))
);
CREATE INDEX positions_open ON positions (account_id) WHERE status = 'OPEN';

CREATE TABLE ledger_entries (
    id          bigserial PRIMARY KEY,
    account_id  uuid NOT NULL REFERENCES paper_accounts (id),
    type        text NOT NULL CHECK (type IN ('DEPOSIT', 'REALISED_PNL', 'COMMISSION')),
    amount      numeric(20, 2) NOT NULL CHECK (amount <> 0),
    position_id uuid REFERENCES positions (id),
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ledger_account ON ledger_entries (account_id);
