# Engineering backlog (MVP, demo 18 Dec 2026)

- **Priority:** P0 = demo-critical; P1 = should; P2 = stretch.
- **Effort:** in hours.
- Every task is a vertical slice or an enabling slice, and is "done" only when its tests pass in CI.

## Critical path
`F-01 → F-02 → F-03 → F-05 → M-01 → M-02 → M-03 → M-05 → A-01 → A-02 → A-04 → T-01 → T-02 → T-03 → T-05 → H-03`

Off the critical path, runnable in parallel slots: F-04 (frontend shell), M-06/M-07 (UI), F-06 (CI), A-05, T-06, H-01/H-02, and the S/B stretch tasks.

## Foundation (Phase 1)
| ID | Module | Description | Pri | Deps | Acceptance criteria | Est | Tests |
|---|---|---|---|---|---|---|---|
| F-01 | infra | `git init`, monorepo layout (`backend/`, `frontend/`), `.gitignore`, `.env.example`, `docker-compose.yml` (postgres 16, redis 7, mailpit) | P0 | JDK decision | `docker compose up postgres redis mailpit` is healthy | 1 | compose healthcheck |
| F-02 | shared | Spring Boot 3 / Java 21 skeleton: Maven wrapper, Actuator, springdoc, JSON logging, ApiError plus GlobalExceptionHandler, Flyway, Modulith verify test | P0 | F-01 | `./mvnw verify` green; `/actuator/health` UP; bad JSON gives the ApiError shape | 1.5 | Modulith verify, error-handler test |
| F-03 | identity | Register, login, refresh rotation with reuse detection, logout, `/me`; V1 and V2 migrations; BCrypt; login rate limit (Redis); audit events | P0 | F-02 | Integration flow passes; a reused refresh token revokes the family; 6th login attempt/min gives 429 | 3 | Testcontainers integration tests |
| F-04 | web | Vite/React/TS/Tailwind/Router/TanStack Query shell; OpenAPI type generation; login, register, forgot, reset pages; refresh interceptor; responsive nav | P0 | F-03 | Register→login→reload keeps the session; logout clears it; 390 px layout usable | 3 | Vitest for auth store; Playwright smoke (P1) |
| F-05 | identity | Password reset via email (Mailpit); token hashed, 30 min, single-use; revokes refresh tokens | P1 | F-03 | Email received; link resets; reuse is rejected | 1 | integration |
| F-06 | ci | GitHub Actions: backend `mvnw verify` (Testcontainers), frontend `typecheck`/`test`/`build`, docker build | P0 | F-02, F-04 | Workflow green on push | 1 | n/a |

## Market intelligence (Phase 2)
| ID | Module | Description | Pri | Deps | Acceptance criteria | Est | Tests |
|---|---|---|---|---|---|---|---|
| M-01 | instrument | V3 instruments plus seed (13); `GET /instruments` | P0 | F-02 | 13 rows with correct pip and contract specs | 0.5 | repository/API test |
| M-02 | marketdata | `MarketDataProvider` port; `OandaProvider` (candles, pricing); `UnavailableProvider`; config via env | P0 | M-01 | EURUSD H1 300 bars fetched; no token gives UNAVAILABLE status (not an exception, not fake data) | 2.5 | adapter tests on recorded JSON |
| M-03 | marketdata | V4 candles; `CandleValidator`; read-through `CandleService` (DB first, then backfill, then upsert); `GET /candles` with source, asOf, dataStatus | P0 | M-02 | Second request served from DB; OHLC/gap violations rejected and logged | 2 | validator unit tests, upsert idempotency |
| M-04 | marketdata | `BinanceProvider` (BTCUSD, ETHUSD klines and ticker); 451/geo-block mapped to UNAVAILABLE | P1 | M-02 | BTC H4 chart loads, or a clear UNAVAILABLE message | 1 | fixture tests |
| M-05 | marketdata | Quote service with Redis TTL; `GET /quote`; `CandleSyncJob` (every minute, watchlisted plus active instruments) | P0 | M-03 | Quote age ≤ 10 s on demo; `/market/status` shows lastSync | 1.5 | job test with fake provider |
| M-06 | technical | Indicators EMA, SMA, RSI, ATR, MACD, Bollinger; swings; S/R clustering; `GET /indicators` | P0 | M-03 | Values match reference fixtures to 1e-8 | 2.5 | unit tests |
| M-07 | web | Chart page: Lightweight Charts, symbol search, timeframes M5–D1, overlays, RSI/MACD panes, live price, data badge, TradingView attribution | P0 | M-05, M-06 | Real data renders under 1 s from cache; switching timeframes works; mobile usable | 3 | component test; manual |
| M-08 | watchlist | V5; `GET/PUT/DELETE /watchlist`; dashboard tiles with price and day change | P0 | M-05 | Add/remove persists; owner isolation | 1.5 | API plus cross-tenant test |

## AI analysis (Phase 3)
| ID | Module | Description | Pri | Deps | Acceptance criteria | Est | Tests |
|---|---|---|---|---|---|---|---|
| A-01 | analysis | Deterministic `AnalysisEngine`: validation, bias (tf and htf), structure, volatility, setup builder, NO_TRADE reasons, scenarios, confluence score | P0 | M-06 | Fixture series produce the expected setup or NO_TRADE reasons | 4 | fixture unit tests |
| A-02 | analysis | `LlmClient` port, `AnthropicLlmClient` (JSON schema, timeout), `DisabledLlmClient`; prompt v1; `InterpretationValidator` (schema, numeric guardrail, banned phrases); retry then template fallback | P0 | A-01 | An invented number is rejected and the fallback is used; works with no key | 2.5 | stub contract tests, guardrail tests |
| A-03 | analysis | V6; `POST /analyses` (rate-limited), history and detail; tokens and latency metrics; audit | P0 | A-02 | Analysis persisted immutable; 21st request/hour gives 429; owner-only | 1.5 | integration tests |
| A-04 | web | Analysis panel beside the chart: run, setup card, NO_TRADE reasons, scenarios, Computed vs AI labels, levels drawn on chart, history page | P0 | A-03, M-07 | Every displayed number matches the facts; mobile layout OK | 3 | component test |
| A-05 | analysis | Golden-set script (20 frozen facts → real model → pass-rate report) | P1 | A-02 | Report shows schema and guardrail pass rates | 1 | script |

## Paper trading and risk (Phase 5)
| ID | Module | Description | Pri | Deps | Acceptance criteria | Est | Tests |
|---|---|---|---|---|---|---|---|
| T-01 | risk | V7; `RiskProfile` CRUD; `RiskEngine` with 12 ordered checks and stable codes; position-size maths with FX conversion; `POST /tools/position-size` | P0 | M-05 | Each code is reachable and boundaries are exact | 3 | unit plus property tests |
| T-02 | papertrading | V8; paper account create/current/reset; `OrderService` (idempotency, row lock, risk, simulated venue fill), positions, ledger; audit | P0 | T-01 | Approved order produces a fill and position; rejection persisted with code; same key returns same result; 10 parallel submissions produce 1 order | 4 | integration plus concurrency tests |
| T-03 | papertrading | `PositionMarkingJob` (SL/TP, stale skip, Redis lock); manual close (idempotent) | P0 | T-02 | SL/TP auto-close with correct P&L for BUY/SELL, JPY and XAU | 2 | unit plus integration |
| T-04 | risk/admin | User kill switch (with close-all); admin global halt; `GET /admin/users`, `/admin/providers` | P0 | T-02 | Kill switch closes positions and blocks orders; halt blocks all; audited | 1.5 | integration |
| T-05 | web | Order ticket (prefill from analysis, risk-% sizing), positions with live P&L, order history including rejections, risk settings, kill-switch button, SIMULATED banner | P0 | T-02, T-03, A-04 | End-to-end: analysis → order → position → auto-close visible | 3.5 | component tests; Playwright happy path (P1) |
| T-06 | papertrading | `LedgerReconciler` (5 min plus admin trigger) | P1 | T-02 | Corrupted balance detected and account set read-only | 1 | integration |

## Strategy and backtest (Phase 4, stretch)
| ID | Module | Description | Pri | Deps | Acceptance criteria | Est | Tests |
|---|---|---|---|---|---|---|---|
| S-01 | strategy | V9; strategy v0 schema, validator, save/list | P2 | M-06 | Invalid operand or missing SL rejected with field errors | 1.5 | unit |
| B-01 | backtest | Bar-loop engine (next-open fills, SL-first, costs), metrics, equity; `POST /backtests` | P2 | S-01 | Hand-computed fixture reproduced exactly; 1 year of H1 under 5 s | 3 | fixture plus look-ahead test |
| B-02 | web | Strategy form, backtest run, metrics, equity chart, trade list | P2 | B-01 | Usable on desktop | 2 | component |

## Hardening and demo (Phase 6)
| ID | Module | Description | Pri | Deps | Acceptance criteria | Est | Tests |
|---|---|---|---|---|---|---|---|
| H-01 | security | Cross-tenant test suite; security headers; CORS; dependency scan in CI; secrets audit | P0 | T-05 | User B cannot read or alter user A's resources (404); no secrets in repo or logs | 2 | integration |
| H-02 | web | Polish: empty, loading and error states, data-unavailable states, mobile pass, accessibility basics (labels, contrast, keyboard) | P1 | T-05 | Manual checklist passes at 390 px and 1440 px | 2 | manual plus axe |
| H-03 | docs/demo | README (run guide), `.env.example`, demo script, known-limitations list, docs updated | P0 | all P0 | Fresh clone → compose up → demo script passes | 1.5 | scripted run |
| H-04 | infra | Optional deploy to a provided VM/PaaS (compose plus TLS) | P2 | H-03 | Reachable URL (internal demo only, due to the data licence) | 2 | smoke |

**Totals:** P0 is about 52 h; P1 about 6 h; P2 about 10.5 h. The P0 set fits Tue–Fri tightly, so P1/P2 items are traded off on Thursday night based on status.

## First five implementation tasks (after approval)
1. **F-01:** repository init, compose for infrastructure.
2. **F-02:** Spring Boot skeleton with error handling, Flyway and boundary test.
3. **F-03:** identity vertical slice (register, login, refresh, logout, me) with integration tests.
4. **F-04:** React shell plus auth pages wired to F-03.
5. **M-01 + M-02:** instrument catalogue plus OANDA provider adapter behind the port.
