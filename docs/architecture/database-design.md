# Database design (PostgreSQL 16, Flyway)

## Conventions
- Flyway owns the schema (`spring.jpa.hibernate.ddl-auto=validate`). Applied migrations are never edited.
- Keys: UUID (`gen_random_uuid()`); `bigserial` for append-only high-volume tables.
- Prices: `NUMERIC(20,10)`. Money: `NUMERIC(20,4)`. Volume (lots): `NUMERIC(12,4)`. Time: `timestamptz` (UTC).
- Enumerations are `text` columns with `CHECK` constraints, which are easier to evolve than PG enums.
- Financial rows (orders, fills, positions, ledger, audit) are never deleted; `ON DELETE RESTRICT`.
- Every user-owned table has `user_id`, and repositories always filter by it.

## Migrations (MVP)
| File | Contents |
|---|---|
| `V1__identity.sql` | users, refresh_tokens, password_reset_tokens |
| `V2__audit.sql` | audit_event |
| `V3__instruments.sql` | instruments plus seed rows |
| `V4__market_data.sql` | candles |
| `V5__watchlist.sql` | watchlist_items |
| `V6__analysis.sql` | analyses |
| `V7__risk.sql` | risk_profiles, global_settings |
| `V8__paper_trading.sql` | paper_accounts, orders, fills, positions, ledger_entries |
| `V9__strategy_backtest.sql` | strategies, backtests, backtest_trades (stretch) |

## ERD
```mermaid
erDiagram
  USERS ||--o{ REFRESH_TOKENS : has
  USERS ||--o{ PASSWORD_RESET_TOKENS : has
  USERS ||--o{ WATCHLIST_ITEMS : keeps
  INSTRUMENTS ||--o{ WATCHLIST_ITEMS : in
  INSTRUMENTS ||--o{ CANDLES : has
  USERS ||--o{ ANALYSES : requests
  INSTRUMENTS ||--o{ ANALYSES : about
  USERS ||--|| RISK_PROFILES : has
  USERS ||--o{ PAPER_ACCOUNTS : owns
  PAPER_ACCOUNTS ||--o{ ORDERS : places
  ORDERS ||--o{ FILLS : produces
  PAPER_ACCOUNTS ||--o{ POSITIONS : holds
  ORDERS ||--o| POSITIONS : opens
  PAPER_ACCOUNTS ||--o{ LEDGER_ENTRIES : records
  ANALYSES ||--o{ ORDERS : may_source
  USERS ||--o{ STRATEGIES : owns
  STRATEGIES ||--o{ BACKTESTS : tested_by
  BACKTESTS ||--o{ BACKTEST_TRADES : contains
  USERS ||--o{ AUDIT_EVENT : acts
```

## Tables

**users:** `id uuid PK`, `email citext UNIQUE NOT NULL`, `password_hash text NOT NULL`, `display_name text`, `timezone text DEFAULT 'UTC'`, `role text CHECK (role IN ('USER','ADMIN'))`, `status text CHECK (status IN ('ACTIVE','DISABLED'))`, `created_at`, `updated_at`.

**refresh_tokens:** `id uuid PK`, `user_id FK`, `token_hash text UNIQUE`, `family_id uuid`, `expires_at`, `revoked_at`, `replaced_by uuid NULL`, `created_at`. Index `(user_id)`.

**password_reset_tokens:** `id`, `user_id FK`, `token_hash UNIQUE`, `expires_at`, `used_at`.

**audit_event:** `id bigserial PK`, `actor_user_id uuid NULL`, `action text`, `entity text`, `entity_id text`, `data jsonb`, `ip inet NULL`, `created_at`. Indexes `(entity, entity_id, created_at)` and `(actor_user_id, created_at)`. The app role has INSERT and SELECT only.

**instruments:** `symbol text PK` (`EURUSD`), `asset_class CHECK IN ('FX','METAL','INDEX','CRYPTO','STOCK')`, `display_name`, `pip_size numeric`, `price_precision int`, `contract_size numeric` (FX 100000, XAU 100, crypto 1), `min_lot`, `lot_step`, `max_lot`, `quote_currency text`, `provider text`, `provider_symbol text` (`EUR_USD`, `BTCUSDT`), `enabled bool`.
Seed: EURUSD, GBPUSD, USDJPY, AUDUSD, USDCAD, USDCHF, NZDUSD, XAUUSD, US30, NAS100, SPX500, BTCUSD, ETHUSD.

**candles:** PK `(symbol, timeframe, open_time)`; `timeframe CHECK IN ('M1','M5','M15','M30','H1','H4','D1','W1')`; `open, high, low, close numeric(20,10)`, `volume numeric`, `source text`, `complete bool`, `ingested_at`. `CHECK (low <= LEAST(open,close) AND high >= GREATEST(open,close))`. Upsert on conflict. The latest incomplete candle is stored with `complete=false` and is never used for signals or backtests. Partition by month later if volume requires.

**watchlist_items:** PK `(user_id, symbol)`, `position int`, `created_at`.

**analyses:** `id uuid PK`, `user_id FK`, `symbol FK`, `timeframe`, `htf_timeframe`, `status CHECK IN ('SETUP','NO_TRADE','FAILED')`, `direction CHECK IN ('BUY','SELL') NULL`, `entry, stop_loss, take_profit_1, take_profit_2 numeric NULL`, `risk_reward numeric NULL`, `confluence_score int NULL`, `facts jsonb NOT NULL`, `interpretation jsonb`, `interpretation_source CHECK IN ('LLM','TEMPLATE')`, `llm_model text NULL`, `llm_input_tokens int`, `llm_output_tokens int`, `engine_version text`, `data_source text`, `data_as_of timestamptz`, `created_at`. Index `(user_id, created_at DESC)`. Rows are immutable.

**risk_profiles:** `user_id PK FK`, `max_risk_pct_per_trade numeric DEFAULT 1.0`, `max_lot numeric DEFAULT 5`, `max_open_positions int DEFAULT 5`, `max_exposure_pct_per_instrument numeric DEFAULT 10`, `max_daily_loss_pct numeric DEFAULT 5`, `kill_switch bool DEFAULT false`, `updated_at`. CHECKs on ranges (for example risk 0.01–5%).

**global_settings:** `key text PK`, `value jsonb`. Holds `trading_halted`.

**paper_accounts:** `id uuid PK`, `user_id FK`, `name`, `currency text DEFAULT 'USD'`, `starting_balance numeric`, `balance numeric` (realised), `status CHECK IN ('ACTIVE','CLOSED')`, `created_at`, `version bigint` (optimistic lock). MVP allows one active account per user (partial unique index).

**orders:** `id uuid PK`, `account_id FK`, `user_id`, `idempotency_key text`, `request_hash text`, `source CHECK IN ('MANUAL','ANALYSIS','STRATEGY')`, `analysis_id uuid NULL FK`, `symbol FK`, `side CHECK IN ('BUY','SELL')`, `type CHECK IN ('MARKET')` (LIMIT/STOP in P2), `volume numeric > 0`, `requested_price numeric NULL`, `stop_loss numeric NOT NULL`, `take_profit numeric NULL`, `status CHECK IN ('NEW','RISK_REJECTED','APPROVED','FILLED','FAILED','CANCELLED')`, `reject_code text`, `reject_detail text`, `risk_snapshot jsonb`, `created_at`, `updated_at`. **UNIQUE `(user_id, idempotency_key)`.** Index `(account_id, created_at DESC)`.

**fills:** `id`, `order_id FK`, `price`, `volume`, `spread_applied`, `slippage_applied`, `commission numeric`, `filled_at`.

**positions:** `id uuid PK`, `account_id FK`, `open_order_id FK UNIQUE`, `symbol`, `side`, `volume`, `entry_price`, `stop_loss`, `take_profit`, `status CHECK IN ('OPEN','CLOSED')`, `close_price NULL`, `close_reason CHECK IN ('STOP_LOSS','TAKE_PROFIT','MANUAL','KILL_SWITCH') NULL`, `realised_pnl NULL`, `opened_at`, `closed_at`, `version bigint`. Index `(account_id) WHERE status='OPEN'`.

**ledger_entries:** `id bigserial`, `account_id FK`, `type CHECK IN ('DEPOSIT','REALISED_PNL','COMMISSION','RESET')`, `amount numeric` (non-zero CHECK), `position_id NULL`, `created_at`. Invariant: `paper_accounts.balance = SUM(ledger_entries.amount)` (checked by the reconciler).

**strategies (stretch):** `id`, `user_id`, `name`, `definition jsonb`, `definition_hash`, `version int`, `created_at`. Immutable per version.
**backtests (stretch):** `id`, `user_id`, `strategy_id`, `symbol`, `timeframe`, `from`, `to`, `costs jsonb`, `status`, `metrics jsonb`, `equity_curve jsonb`, `data_hash`, `created_at`.
**backtest_trades:** `id`, `backtest_id`, `side`, `entry_time`, `entry_price`, `exit_time`, `exit_price`, `exit_reason`, `pnl`, `r_multiple`.

## Retention
- Candles: indefinitely.
- Analyses, orders, fills, ledger, audit: indefinitely in the MVP (financial-record norms, 5–7 years, confirm with counsel).
- Reset/refresh tokens: purged 30 days after expiry.
