# Final system architecture (MVP and growth path)

Rationale is in `../implementation/technical-decisions.md`.

## 1. Shape
**One Spring Boot modular monolith, one React SPA, PostgreSQL, Redis.** External providers sit behind ports.
- No Python service this week. The analysis engine is plain Java behind `AnalysisEngine`/`LlmClient` ports, so it can be moved out later.
- No message broker. Background work uses `@Scheduled` jobs with DB state and Redis locks.

```mermaid
flowchart LR
  subgraph Client
    SPA["React + TS SPA (Vite)<br/>Lightweight Charts"]
  end
  subgraph Core["Spring Boot 3 / Java 21: modular monolith (com.mip)"]
    API["REST /api/v1<br/>Spring Security (JWT)"]
    ID[identity]
    INS[instrument]
    MD[marketdata]
    TA[technical<br/>indicators]
    AN[analysis]
    WL[watchlist]
    PT[papertrading]
    RK[risk]
    ST[strategy*]
    BT[backtest*]
    AU[audit]
    AD[admin]
    JOBS["@Scheduled jobs<br/>candle sync · position marking"]
  end
  PG[(PostgreSQL 16<br/>Flyway)]
  RD[(Redis 7<br/>quote cache · rate limits · locks)]
  OANDA[OANDA v20 practice<br/>FX · metals · indices]
  BIN[Binance public data<br/>crypto]
  LLM[LLM API<br/>Claude via LlmClient port]
  MAIL[SMTP<br/>Mailpit in dev]
  SPA -->|HTTPS JSON| API
  API --- ID & INS & MD & TA & AN & WL & PT & RK & ST & BT & AD
  PT --> RK
  AN --> TA --> MD
  BT --> TA
  MD --> OANDA & BIN
  AN --> LLM
  ID --> MAIL
  Core <--> PG
  Core <--> RD
  ID & PT & RK & AD --> AU
  JOBS --> MD & PT
```
`*` = MVP-stretch.

## 2. Module map and dependency rules
Each module is a top-level package under `com.mip`. Its public API lives in the package root; `internal` sub-packages are private. Spring Modulith's `ApplicationModules.verify()` test fails the build on cycles or on access to another module's internals.

```mermaid
flowchart TD
  shared((shared))
  identity --> audit
  watchlist --> instrument
  marketdata --> instrument
  technical --> marketdata
  analysis --> technical
  analysis --> marketdata
  strategy --> technical
  backtest --> strategy
  backtest --> marketdata
  papertrading --> marketdata
  papertrading --> risk
  papertrading --> audit
  risk --> marketdata
  admin --> identity
  admin --> risk
  admin --> marketdata
```
Rules:
1. Only `papertrading.OrderService` creates fills, and only after `risk.RiskEngine.evaluate()` returns `APPROVED`.
2. Analysis output never reaches order creation automatically. The user submits an order, which runs the same risk checks.
3. LLM text never supplies numbers that are used anywhere (see `ai-analysis-design.md`).
4. Money and prices are `BigDecimal` / `NUMERIC`; time is `Instant` / `timestamptz` (UTC).

## 3. Modules

### 3.1 identity (Identity and access, user profile)
- **Responsibility:** registration, login, token refresh/rotation, logout, password reset, profile, roles.
- **Entities:** `User`, `RefreshToken`, `PasswordResetToken`.
- **Services:** `AuthService`, `TokenService` (Nimbus JWT, HS256 key from env), `UserService`, `Mailer` port.
- **Repositories:** `UserRepository`, `RefreshTokenRepository`, `PasswordResetTokenRepository`.
- **APIs:** `/auth/register|login|refresh|logout|password/forgot|password/reset`, `/me`.
- **Events:** `UserRegistered` (audit).
- **External:** SMTP.
- **Security:** BCrypt(12); login rate limit (Redis, 5/min per IP and email); refresh tokens stored hashed, rotated, reuse revokes the family; generic error on bad credentials.
- **Tests:** registration validation, duplicate email, login/refresh rotation/reuse, reset-token expiry, owner isolation.
- **Acceptance:** a user can register, log in, reload the page and stay logged in, log out, and reset a password via an emailed link.

### 3.2 instrument
- **Responsibility:** catalogue of tradable instruments and their specs.
- **Entities:** `Instrument(symbol, assetClass, displayName, pipSize, pricePrecision, contractSize, minLot, lotStep, maxLot, providerCode, providerSymbol, enabled)`.
- **Service:** `InstrumentService`.
- **APIs:** `GET /instruments`.
- **Security:** read-only for users; admin may enable or disable.
- **Tests:** seed integrity.
- **Acceptance:** about 12 seeded instruments are listed with correct pip sizes.

### 3.3 marketdata (ingestion and storage)
- **Responsibility:** fetch, validate, store and serve candles and latest quotes; expose data provenance and status.
- **Entities:** `Candle(instrument, timeframe, openTime, o, h, l, c, volume, source, complete)`; `DataSourceStatus`.
- **Services:** `CandleService` (read-through: DB, then provider backfill), `CandleSyncJob`, `QuoteService` (Redis TTL cache), `CandleValidator`.
- **Port:** `MarketDataProvider { candles(..), latestQuote(..), supports(instrument) }`. Adapters: `OandaProvider`, `BinanceProvider`, `UnavailableProvider` (returns an explicit UNAVAILABLE status, never invented data).
- **APIs:** `GET /instruments/{symbol}/candles`, `GET /instruments/{symbol}/quote`, `GET /market/status`.
- **External:** OANDA v20 (token), Binance public REST.
- **Security:** provider keys only in env; provider errors are mapped to `503 MARKET_DATA_UNAVAILABLE`.
- **Tests:** validator (OHLC sanity, monotonic time, gaps, duplicates); adapters against recorded JSON fixtures; upsert idempotency.
- **Acceptance:** H1 candles for EURUSD, XAUUSD and BTCUSD load in under 1 s from cache; every response carries `source` and `asOf`; with no provider configured, the UI shows "Data unavailable" rather than a chart.

### 3.4 technical (indicators)
- **Responsibility:** pure functions over a candle series.
- **Services:** `Indicators.ema/sma/rsi/atr/macd/bollinger`, `Swings.detect`, `Levels.supportResistance`.
- **APIs:** `GET /instruments/{symbol}/indicators?tf=&set=`.
- **Tests:** values against hand-calculated and reference fixtures, edge cases (short series).
- **Acceptance:** indicator values match the reference fixtures to 1e-8.

### 3.5 analysis (AI market analysis)
- **Responsibility:** the pipeline from verified data to persisted analysis (see `ai-analysis-design.md`).
- **Entities:** `Analysis(id, user, instrument, timeframe, htfTimeframe, status, setup JSONB, facts JSONB, interpretation JSONB, interpretationSource[LLM|TEMPLATE], model, engineVersion, dataAsOf, dataSource, createdAt)`.
- **Services:** `AnalysisService`, `AnalysisEngine` (deterministic), `ContextBuilder`, `LlmClient` port (`AnthropicLlmClient`, `DisabledLlmClient`), `InterpretationValidator`.
- **APIs:** `POST /analyses`, `GET /analyses`, `GET /analyses/{id}`.
- **Events:** `AnalysisCompleted` (for audit/metrics).
- **External:** LLM API.
- **Security:** per-user rate limit (for example 20/hour); owner-only reads; the prompt is server-side only; user free text is not accepted in the MVP.
- **Tests:** engine fixtures (uptrend, downtrend and range produce the expected bias and NO_TRADE behaviour); guardrail rejects invented numbers; schema rejection falls back to template; stale data produces NO_TRADE.
- **Acceptance:** an analysis returns within 15 s; every number shown is traceable to `facts`/`setup`; the LLM-off mode still works, clearly labelled.

### 3.6 watchlist
- **Entities:** `WatchlistItem(user, instrument, position)`.
- **APIs:** `GET/POST/DELETE /watchlist`.
- **Acceptance:** a user adds and removes instruments, which persist and show live price and day change.

### 3.7 risk
- **Responsibility:** deterministic pre-trade checks; limits; kill switches.
- **Entities:** `RiskProfile(user, maxRiskPctPerTrade, maxLot, maxOpenPositions, maxExposurePctPerInstrument, maxDailyLossPct, killSwitch)`; `GlobalSetting(tradingHalted)`; `RiskDecision`.
- **Service:** `RiskEngine.evaluate(OrderIntent, AccountSnapshot, Quote) → RiskDecision`.
- **APIs:** `GET/PUT /risk-profile`, `POST /risk-profile/kill-switch`, `POST /tools/position-size`.
- **Tests:** one test per rejection reason; property tests on sizing maths.
- **Acceptance:** each rule blocks with a specific code; nothing reaches a fill when any check fails or the price is stale.

### 3.8 papertrading
- **Responsibility:** simulated accounts, orders, fills, positions, history, marking, reconciliation.
- **Entities:** `PaperAccount`, `Order` (state machine), `Position`, `Fill`, `LedgerEntry`.
- **Services:** `OrderService`, `SimulatedExecutionVenue` (fills at bid/ask from the quote plus configured slippage), `PositionMarkingJob`, `LedgerReconciler`.
- **APIs:** see `api-design.md` §Trading.
- **Events:** order state transitions (audit).
- **Security:** `Idempotency-Key` required; owner checks; every response carries `"mode":"SIMULATED"`.
- **Tests:** see `trading-engine-design.md` §8.
- **Acceptance:** see the trading design.

### 3.9 strategy, backtest (MVP-stretch)
Form-based rules, validation, bar-loop simulation with costs and metrics. See `trading-engine-design.md` §9.

### 3.10 audit
- Append-only `audit_event(actor, action, entity, entityId, data JSONB, ip, at)`.
- `AuditService.record()` is called by identity, risk, papertrading and admin.
- The table has no update or delete API.

### 3.11 admin
- **APIs:** `GET /admin/users`, `POST /admin/trading-halt`, `GET /admin/providers`.
- **Security:** role `ADMIN`; every action is audited.

### Later modules (not built this week)
- **billing (P2):** plans, entitlements, usage counters.
- **notification (P2):** alerts, email.
- **signal (P2):** scheduled analysis plus outcome tracking.
- **broker (P3):** `BrokerGateway` port plus a MetaApi adapter, demo/read-only first.
- **bot (P3+).**

## 4. Request flow: analyse, then paper trade
```mermaid
sequenceDiagram
  participant U as User (SPA)
  participant A as analysis
  participant M as marketdata
  participant T as technical
  participant L as LlmClient
  participant P as papertrading
  participant R as risk
  U->>A: POST /analyses {symbol, tf}
  A->>M: candles(tf, 300) + candles(htf, 300) + quote
  M-->>A: validated series (source, asOf) or UNAVAILABLE
  A->>T: indicators, swings, levels
  A->>A: setup builder → setup | NO_TRADE (+reasons)
  A->>L: facts JSON (numbers only from engine)
  L-->>A: interpretation JSON
  A->>A: schema + numeric guardrail (fallback: template)
  A-->>U: analysis (persisted)
  U->>P: POST /paper/orders (Idempotency-Key, from analysis levels)
  P->>R: evaluate(intent, account, fresh quote)
  R-->>P: APPROVED | REJECTED(code)
  P-->>U: order FILLED → position OPEN (SIMULATED)
```

## 5. Deployment
- **Local and demo:** `docker compose up` starts `postgres`, `redis`, `mailpit`, `backend`, and `frontend` (nginx serving the built SPA and proxying `/api`).
- **CI:** GitHub Actions builds and tests the backend (Testcontainers) and the frontend (typecheck, test, build), then builds the images.
- **Cloud-ready:** stateless backend container plus managed Postgres and Redis. Configuration comes only from env vars. Logs are JSON to stdout with trace IDs. Actuator health, info and Prometheus endpoints are exposed.
- **Region:** host outside the US if the Binance public API is used (it is geo-restricted).
