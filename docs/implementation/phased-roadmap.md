# Phased roadmap

**Calendar:** today is Mon 14 Dec 2026; the demo is Fri 18 Dec. That gives about 4 build days after approval (Tue to Fri, plus Monday evening if approved early). Effort figures assume one AI-assisted senior engineer (this agent) with the user reviewing.

## What is realistic by Friday
| Phase | By 18 Dec? |
|---|---|
| 0 Discovery | **Done** (this document set) |
| 1 Foundation | **Yes**, complete |
| 2 Core market intelligence | **Yes**, minus SMC zones, M1/W1, WebSocket streaming and equities |
| 3 AI analysis | **Yes**, deterministic engine, LLM explanation with guardrail, history. Not chat, upload or signals. |
| 5 Paper trading | **Yes**, market orders with SL/TP, risk engine, kill switch, idempotency, audit, reconciliation |
| 4 Strategy and backtesting | **Stretch:** one simple rule-strategy backtest, only if Phases 1–3 and 5 are green by Thu night |
| 6 Hardening and demo | **Partial:** tests green, security pass, demo script, Docker run. Not cloud deployment unless a target is provided. |

Phase 5 is deliberately placed **before** Phase 4. Paper trading completes the analysis→action loop, which is the demo story. Backtesting is the most likely item to slip.

---

### Phase 0: Final discovery and technical validation (DONE, Mon 14 Dec)
- **Objective:** an evidence-based plan.
- **Deliverables:** the 12 documents in `docs/implementation` and `docs/architecture`.
- **Definition of done:** user approval at the gate.

### Phase 1: Application foundation (Tue 15 Dec AM, ~0.75 day)
- **Business objective:** secure skeleton everyone can run.
- **Features:** register, login, refresh, logout, password reset, profile, app shell.
- **Backend:**
  - Spring Boot 3, Java 21, Maven wrapper.
  - Modules `shared`, `identity`, `audit`.
  - Global error handler (ApiError).
  - JWT, refresh-token rotation and login rate limit.
  - Actuator, springdoc, JSON logs.
- **Frontend:**
  - Vite/React/TS/Tailwind shell, router, auth pages.
  - Token refresh interceptor, protected layout with responsive nav.
- **Database:** V1 identity, V2 audit.
- **AI:** none.
- **Infra:**
  - `git init`, `.gitignore`, `.env.example`, `docker-compose.yml` (postgres, redis, mailpit, backend, frontend).
  - GitHub Actions CI.
- **Testing:** Testcontainers integration tests for auth flows; Modulith verify; Vitest for the auth store.
- **Dependencies:** JDK 21 decision.
- **Risks:** toolchain setup time.
- **Acceptance:** `docker compose up` gives a working register→login→reload→logout flow; reset email arrives in Mailpit; CI green.
- **Effort:** 6 h.

### Phase 2: Core market intelligence (Tue PM to Wed AM, ~1 day)
- **Business objective:** real prices and charts.
- **Features:** instruments, provider abstraction, OANDA and Binance adapters, candle ingestion and validation, chart with timeframes, indicators, watchlist, data-status badges.
- **Backend:**
  - `instrument`, `marketdata` and `technical` modules.
  - Candle backfill and sync job; quote cache in Redis.
  - Indicators library.
  - Market status endpoint.
- **Frontend:**
  - Chart page (Lightweight Charts, timeframe switcher, EMA/BB overlays, RSI/MACD panes).
  - Instrument search, watchlist, dashboard tiles, attribution.
- **Database:** V3 instruments plus seed, V4 candles, V5 watchlist.
- **Testing:** validator tests, adapter fixture tests, indicator reference tests, watchlist API tests.
- **Dependencies:** OANDA practice token.
- **Risks:** provider rate limits or geo-blocks (mitigated by explicit UNAVAILABLE states).
- **Acceptance:** 13 instruments; EURUSD, XAUUSD and BTCUSD charts across M5–D1 show real data with source and asOf; with tokens removed the UI says "Data unavailable".
- **Effort:** 8 h.

### Phase 3: AI market analysis (Wed, ~1 day)
- **Business objective:** the core differentiator, honest AI analysis.
- **Features:** analysis request, deterministic engine, setup or NO_TRADE, scenarios, confluence band, LLM explanation, guardrail, template fallback, history, chart overlays of levels.
- **Backend:** `analysis` module, `AnthropicLlmClient`, `DisabledLlmClient`, rate limit, metrics.
- **Frontend:** analysis panel beside the chart; Computed vs AI labels; history list and detail.
- **Database:** V6 analyses.
- **AI:** prompt v1, JSON schema, guardrail, golden-set script.
- **Testing:** engine fixtures, guardrail tests, LLM-stub contract tests.
- **Dependencies:** Phase 2; Anthropic key.
- **Risks:** rule quality (mitigated: NO_TRADE is acceptable); LLM latency (12 s timeout plus fallback).
- **Acceptance:** an analysis completes in ≤15 s; every number in the UI is traceable to facts; a stubbed invented-number output triggers the fallback.
- **Effort:** 8 h.

### Phase 5: Paper trading (Thu, ~1 day)
- **Business objective:** act on analysis safely.
- **Features:** paper account, market orders with SL/TP, positions, history, marking job, risk engine (12 checks), position-size tool, kill switches, idempotency, reconciliation, audit.
- **Backend:** `risk` and `papertrading` modules, admin halt.
- **Frontend:** order ticket (prefill from analysis), positions table with live P&L, history, risk-settings page, kill-switch button, SIMULATED banner.
- **Database:** V7, V8.
- **Testing:** the full matrix in `trading-engine-design.md` §8.
- **Risks:** concurrency bugs (mitigated by row locks plus tests).
- **Acceptance:** analysis → prefilled ticket → risk-checked fill → position auto-closes at SL/TP; a duplicate key gives one order; the kill switch blocks orders.
- **Effort:** 8 h.

### Phase 4: Strategy and backtesting foundation (Fri AM stretch; otherwise next week)
- **Features:** form-based strategy (v0), validation, backtest with costs, metrics, equity curve.
- **Database:** V9.
- **Testing:** hand-computed fixture plus look-ahead guard.
- **Acceptance:** an EMA-cross backtest on EURUSD H1 over 1 year returns metrics and trades in under 5 s.
- **Effort:** 6 h (MVP-stretch); full version with OOS and walk-forward 1–2 weeks.

### Phase 6: Hardening and demonstration (Fri)
- **Tasks:**
  - Full test run.
  - OWASP checks (dependency scan, headers, CORS, rate limits).
  - Cross-tenant tests.
  - UI polish and mobile pass.
  - README and run guide, demo script, `.env.example`.
  - Seed only instruments; no fake market data.
  - Optional deploy if the user provides a VM or PaaS target.
- **Acceptance:** fresh clone → `docker compose up` → scripted demo passes on desktop and mobile widths.
- **Effort:** 4–6 h.

---

## After 18 December (indicative)
| Phase | Scope | Effort |
|---|---|---|
| 2b (wk 1–2) | SMC zones (OB, FVG, liquidity), WebSocket quotes, M1/W1, alerts and notifications, heatmap, follow-up chat, session list, OAuth | 2 wk |
| 4 full (wk 2–4) | Strategy versions, NL→strategy drafting, OOS/walk-forward, confidence calibration from backtests | 2–3 wk |
| Signals (wk 3–5) | Scheduled signals, immutable outcomes, public performance page, email/push | 2 wk |
| Billing (wk 4–6) | Plans, entitlements, quotas, credit metering, Stripe plus mobile money | 2–3 wk |
| MT5 (wk 6–10) | MetaApi demo read-only → demo trading through the same risk engine, reconciliation, 2-week soak | 3–4 wk |
| Later | Screenshot vision, prop-challenge monitor, prompt trading, bots, extension, mobile apps; licensed data (Twelve Data Venture) before any public launch | months |

Through MT5 demo trading this is about 10–12 weeks, consistent with the research estimate scaled for an AI-assisted team.
