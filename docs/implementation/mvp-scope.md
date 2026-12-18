# MVP scope (target demo: Friday 18 Dec 2026)

**Phase key:** **MVP** = ships by 18 Dec. **MVP-stretch** = attempted on Fri only if MVP is green. **P2** = Phase 2 (next 2–4 weeks). **P3** = Phase 3 (1–3 months). **Future** = later.
**Ref** = the reference product's evidence level (see `reference-product-validation.md`): V = verified, S = strongly indicated, U = unknown or not observed, "–" = not applicable.

## Product promise for the demo
A trader signs up, picks instruments into a watchlist, opens a real-data candlestick chart with indicators, and runs an AI analysis. In that analysis, every price comes from deterministic code; the AI only explains it, and the result says NO_TRADE when the evidence is weak. The trader can then place the suggested trade on a **clearly labelled simulated (paper) account**, protected by deterministic risk checks, and watch the position mark-to-market until SL or TP closes it.

## A. User management
| Feature | Ref | Phase | Notes |
|---|---|---|---|
| Registration (email/password) | V | **MVP** | BCrypt, validation, duplicate check |
| Login / logout / refresh | V | **MVP** | Short-lived JWT access token plus rotating refresh token in an httpOnly cookie |
| Password recovery | V | **MVP** | Token emailed; Mailpit in dev |
| Profile (name, timezone) | V | **MVP** | `GET/PATCH /me` |
| Authorization (USER, ADMIN; owner checks) | – | **MVP** | Every user-owned query filters by user id |
| Google / Apple sign-in | V | P2 | Needs developer accounts |
| Sessions list, logout-all, login alerts, TOTP 2FA | V | P2 | |
| Subscription management | V | P2 (entitlements) / P3 (payments) | No payments this week |

## B. Dashboard
| Feature | Ref | Phase | Notes |
|---|---|---|---|
| Watchlist with last price and day change | U | **MVP** | |
| Recent analyses | U | **MVP** | |
| Paper account overview (balance, equity, open P&L) | U | **MVP** | |
| Data-source status badge (LIVE / DELAYED / SIMULATED / UNAVAILABLE) | – | **MVP** | Honesty requirement |
| Notifications centre | U | P2 | |
| Market heatmap / currency strength | S | P2 | |

## C. Market intelligence
| Feature | Ref | Phase | Notes |
|---|---|---|---|
| Instrument catalogue (FX majors, XAUUSD, 2–3 indices, BTC, ETH) | V | **MVP** | Seeded by Flyway; stocks are P2 (need a separate provider) |
| Provider abstraction plus OANDA practice adapter (FX, metals, indices) | – | **MVP** | Internal-demo licence only |
| Binance public adapter (crypto) | – | **MVP** | Geo-restricted from some regions; see technical decisions |
| Historical candles M5, M15, H1, H4, D1 (stored, validated) | V | **MVP** | M1 and W1 are P2 |
| Candlestick chart, timeframe switch | V | **MVP** | Lightweight Charts with attribution |
| Indicators: EMA 20/50/200, RSI 14, ATR 14, MACD, Bollinger | S | **MVP** | Computed server-side and unit-tested |
| Support/resistance, swing structure, volatility regime | S | **MVP** | Part of the analysis engine; overlays drawn on the chart |
| Near-real-time price (polling 5–10 s) | V | **MVP** | WebSocket streaming is P2 |
| Order blocks, FVG, liquidity sweeps (SMC) | S | P2 | Needs labelled fixtures |
| Equities via licensed provider | – | P2 | |

## D. AI market analysis
| Feature | Ref | Phase | Notes |
|---|---|---|---|
| Instrument and timeframe selection | V | **MVP** | |
| Deterministic technical summary and higher-timeframe bias | S | **MVP** | |
| Setup builder: entry / SL / TP / R:R, or NO_TRADE with reasons | V (claimed) | **MVP** | Levels come from code only |
| Bullish and bearish scenarios with invalidation levels | – | **MVP** | Both built from computed levels |
| LLM interpretation (structured JSON, schema-validated, numeric guardrail) | V (claimed) | **MVP** | Falls back to template text if the LLM is unavailable; labelled as such |
| Evidence and limitations section, data timestamp, engine version | – | **MVP** | |
| Confidence: rule-based confluence score shown as a band, **labelled uncalibrated** | V (claimed) | **MVP** | Calibrated from backtests in P2 |
| Analysis history and detail | U | **MVP** | |
| Follow-up chat grounded in the analysis | V | P2 | |
| Chart screenshot upload (vision → symbol/timeframe → deterministic engine) | S | P2 | |
| Scheduled signals with immutable outcome tracking | V | P2 | |
| News/economic-calendar analysis | S | P3 | |

## E. Strategy management
| Feature | Ref | Phase | Notes |
|---|---|---|---|
| Form-based rule strategy (indicator comparator value; long/short; SL/TP in ATR or R) | S | **MVP-stretch** | |
| Validation (known indicators, ranges, SL required) | – | **MVP-stretch** | |
| Versioning (immutable versions) | U | P2 | |
| Natural language → strategy draft (LLM) → validated form | S | P2 | |
| Execution rules for bots | V | P3 | |

## F. Backtesting
| Feature | Ref | Phase | Notes |
|---|---|---|---|
| Bar-loop simulation on stored candles, next-bar-open fills, pessimistic SL/TP | S | **MVP-stretch** | |
| Spread, slippage, commission (on by default) | – | **MVP-stretch** | |
| Metrics (net, win rate, profit factor, max DD, expectancy), equity curve, trade list | S | **MVP-stretch** | |
| Out-of-sample split, walk-forward, Monte Carlo | – | P2 | |

## G. Trading
| Feature | Ref | Phase | Notes |
|---|---|---|---|
| Paper account (explicit SIMULATED mode, starting balance, reset) | U | **MVP** | |
| Market orders with mandatory SL, optional TP; from analysis or manual | V | **MVP** | |
| Positions, mark-to-market, auto-close on SL/TP, manual close | V | **MVP** | |
| Trade history | V | **MVP** | |
| Deterministic risk engine (max risk %, max lot, max open positions, max exposure, daily loss, SL validity, stale-price refusal) | – | **MVP** | |
| Idempotency-Key, duplicate prevention, order state machine, audit log | – | **MVP** | |
| User kill switch plus admin global kill switch | – | **MVP** | |
| Limit/stop pending orders, modify SL/TP | V | P2 | |
| Reconciliation (internal ledger vs positions) | – | P2 (simple), P3 (broker) | |
| MT5 via MetaApi (demo, read-only first) | V | P3 | Not this week |
| Live execution | V | Future | After legal review and a demo soak |

## H. Additional
| Feature | Ref | Phase |
|---|---|---|
| Position-size calculator | S | **MVP** (reuses risk maths) |
| Settings (profile, risk limits) | V | **MVP** |
| Minimal admin (user list, global kill switch, provider health) | – | **MVP** |
| Price alerts, in-app/email notifications | V | P2 |
| Plans, entitlements, quotas, AI-usage metering | V | P2 |
| Payments (card plus mobile money) | V | P3 |
| Prop-challenge monitor | S | P3 |
| Prompt trading (preview → confirm) | S | P3 |
| Cloud bots | V | P3+ |
| Chrome extension, Android/iOS apps, voice, referrals with payouts | V | Future |
| EA marketplace | not live in the reference | Out of scope |

## Explicitly out of scope this week
Live brokerage, MT5, payments, signals, screenshot upload, OAuth, mobile apps, extension, voice, referrals.
