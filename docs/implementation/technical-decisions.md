# Technical decisions (ADR log)

Status: **Proposed**, pending approval at the Phase 0 gate unless marked otherwise.

| # | Decision | Alternatives considered | Rationale |
|---|---|---|---|
| TD-01 | **Spring Boot 3.x modular monolith, Java 21, Maven wrapper** | Microservices; Gradle | The brief prefers a monolith. Maven is the simplest build. Module boundaries are enforced by a Spring Modulith `verify()` test. |
| TD-02 | **No Python service in MVP**; analysis engine in Java behind `AnalysisEngine`/`LlmClient` ports | Python FastAPI service (research recommendation) | A 5-day deadline argues for one language, one deploy and one test stack. The indicators and rules are about 600 lines of testable Java. Revisit for vision, ML calibration or heavy backtests (P2/P3). The 25 Nov blueprint allowed this path. |
| TD-03 | **No message broker**; `@Scheduled` jobs plus DB state plus Redis locks | RabbitMQ (research), Kafka | No fan-out or volume justifies it yet. Add when bot runners need it. |
| TD-04 | **PostgreSQL 16 plus Flyway; JPA for aggregates, JdbcTemplate for candle bulk upserts** | TimescaleDB | Plain PG is enough at MVP scale; partition later. |
| TD-05 | **Redis 7** for the quote cache, rate limits and job locks | Caffeine only | User preference. Needed for correct rate limits and locks with more than one instance. |
| TD-06 | **Auth:** Spring Security OAuth2 Resource Server with self-issued HS256 JWT (15 min) plus rotating hashed refresh token in an httpOnly cookie | Server sessions; Keycloak | Uses built-in Nimbus (no extra library). Refresh-cookie storage avoids XSS token theft. Keycloak is too heavy for the week. |
| TD-07 | **Frontend:** React 19, TypeScript, Vite, React Router, TanStack Query, Tailwind CSS, `lightweight-charts` (Apache-2.0, **attribution to TradingView required**), types generated from OpenAPI | Next.js | SPA behind login, so no SSR needed. |
| TD-08 | **Market data for the demo:** OANDA v20 *practice* API (FX, XAU, index CFDs; real-time; history to 2005) plus Binance public market data (BTC, ETH) | Twelve Data, Finnhub, Massive (Polygon), Alpha Vantage, Tiingo, FMP | Provider study (14 Dec): free tiers of all vendors are **internal or personal use only**. OANDA's licence permits use "within your own organization", which fits an internal demo only. **No public launch on this data.** Finnhub's terms forbid business use on personal plans. |
| TD-09 | **Market data for commercial launch:** Twelve Data *Venture* ($149/mo, or $124/mo billed annually) is the cheapest plan found that explicitly allows display to app users | Massive Business ($999–2,499/mo) | Must confirm in writing with Twelve Data: XAU/USD and index coverage, and non-US price approval. |
| TD-10 | **LLM:** Anthropic Claude via `LlmClient` port; default `claude-haiku-5-5` ($0.10/$0.50 per MTok for prompts up to 100K tokens), optional `claude-sonnet-5-5` ($2/$10); JSON-schema structured output | OpenAI (equivalent prices and structured outputs) | Both are viable. The port makes the provider swappable. Haiku cost for about 2K input and 500 output tokens is roughly $0.0005 per analysis. |
| TD-11 | **Paper trading only**; no broker or live code path exists | MetaApi demo this week | Per the brief. MetaApi demo integration is planned for Phase 3 with a read-only first step. |
| TD-12 | **Honest-data rule:** no fabricated data anywhere. With no provider, the API returns UNAVAILABLE and the UI says so. Synthetic series exist **only** in test fixtures. | Seeded fake candles for demos | The brief requires it, and it is our trust differentiator. |
| TD-13 | **Docker Compose** for local and demo (postgres, redis, mailpit, backend, frontend/nginx); **GitHub Actions** CI | Kubernetes | Cloud-ready containers; Kubernetes is not justified. |
| TD-14 | **Brand Trendvane** (approved 14 Dec 2026; was codename `mip`). Package `com.trendvane`, config prefix `trendvane.`, cookie `tv_refresh`. | none | Renamed while the codebase was small. |
| TD-17 | **The demo is internal only** (confirmed by the owner 14 Dec 2026). Free OANDA practice and Binance public data are licensed for internal/personal use. | Public demo | A public launch needs a data plan with display rights (cheapest seen: Twelve Data Venture, about $149/mo). |
| TD-15 | **Clean-room rule:** implement from observable behaviour and our own designs. Do not reuse the reference product's code, prompts, persona or feature names ("Trish", "Pulse", "PropPass", "Trade Lens"), copy or images. | none | Reference Terms §18 prohibit reverse engineering; avoids IP and passing-off risk. |
| TD-16 | **Observability:** JSON logs with traceId (Micrometer tracing), Actuator plus Prometheus endpoint; Grafana/Loki deferred | Full stack now | Endpoints are ready; dashboards come later. |

## Environment prerequisites (decision needed)
- **JDK 21 is not installed** (the machine has OpenJDK 17). Options:
  - (a) Install Temurin 21: `winget install EclipseAdoptium.Temurin.21.JDK`. **Recommended** for IDE and test speed.
  - (b) Build and test only inside Docker (`eclipse-temurin:21`). This works but makes the feedback loop slower.
- **Secrets needed for the demo:**
  - OANDA practice account API token (free registration).
  - Anthropic API key (minimum $5 credit).
  - Without them, the system runs but shows UNAVAILABLE data and TEMPLATE interpretations, by design.
- **Binance is geo-restricted** from some regions (US and others; the full list is unverified). If blocked, crypto shows as UNAVAILABLE, and Coinbase is the fallback adapter (it has no H4, so H4 is built from H1).

## Implementation deviations (recorded 14 Dec 2026, Phase 2)
| Planned | As built | Why / when to revisit |
|---|---|---|
| `CandleSyncJob` polling every minute (M-05) | **Read-through only.** A request refreshes from the provider when the Redis key `md:sync:{SYM}:{TF}` has expired (20 s for ≤ M30, 60 s otherwise). | One code path, and nothing calls the provider when nobody is looking. Revisit in Phase 5: the paper-trading marking job needs quotes without a viewer, and it will call `MarketDataService.quote()` on a schedule. |
| `/market/status` shows lastSync | Shows only which providers are configured | Covered by the per-response `dataStatus`, `source` and `asOf`. |
| OANDA quote via `/pricing` (needs an account id) | Bid and ask from the latest S5 candle (`price=BA`) | No account id is needed; the latency is acceptable for analysis. Quotes older than 2 minutes are labelled STALE. |
| Instruments as a JPA entity | Loaded once at startup with JdbcTemplate | The catalogue is static seed data (V3). Restart after changing it. |
| Quote age ≤ 10 s | Redis quote cache TTL 3 s; the UI polls every 5 s | Meets the target. |

### Forex via Twelve Data (recorded 17 Dec 2026)
| Area | As built | Why / when to revisit |
|---|---|---|
| Provider | The 7 FX pairs (V8) and gold (V9) use Twelve Data (`TWELVEDATA_API_KEY`). The 3 indices stay on the unconfigured OANDA adapter, so they show UNAVAILABLE. | The available OANDA account (MT5) has no v20 API. Checked against the live API on 18 Dec 2026: XAU/USD works on the free plan; SPX needs Pro, NDX needs Grow, DJI is not a valid symbol. |
| Bid/ask | The plan gives a last price only. Bid/ask = last ± half a fixed spread (FX 1 pip, gold 0.30; indices 2 points if enabled later). Quotes carry `spreadSimulated=true`; the UI shows "simulated spread" and the risk snapshot records it. | Before comparing paper results with real fills: a bid/ask plan or broker feed. |
| Rate limits | A shared Redis budget of 8 requests/minute and 800/day. Over budget, the app shows STALE/UNAVAILABLE and never calls the vendor. Quotes cached 20 s, candles 60 s (≤ M30) or 5 min. | One viewer on one or two pairs fits. Several pairs at once, or paper positions marked all day, will hit the daily limit: upgrade the plan for wider use. |
| Quote age | Twelve Data stamps prices to the minute (`last_quote_at`), and quotes are cached 20 s. The stale-price limit for Twelve Data instruments is 90 s in the risk engine and in analysis (crypto 10 s, others 30 s). | When a bid/ask feed with second-level timestamps replaces it. |
| Licence | Free plan: personal/internal use only, consistent with TD-17 (internal demo). | Public launch needs a display licence. |

### Phase 3 and 5 shortcuts (recorded 17 Dec 2026)
| Area | Shortcut | Upgrade when |
|---|---|---|
| Paper fills | Fill at ask (BUY) or bid (SELL); zero slippage and zero commission | Before any user compares paper results with a broker's. |
| SL/TP marking | Every 5 s; fills exactly at the SL/TP level, so a price gap through a stop is not modelled | Add gap fills (fill at the marked price if beyond the level) before showing performance stats. |
| Daily loss | The day starts at midnight in the user's timezone (`users.timezone`) | Fine for the MVP. |
| D1 analysis | Uses D1 as its own higher timeframe (no W1 data) | When weekly candles are added. |
| LLM cost | Per-user limit of 20 analyses/hour; tokens are logged, but there is no global token budget or metrics | Before public launch. |
| Data quality | Checks for stale bars and stale quotes only; no missing-bar percentage check | When the Twelve Data feed (with market gaps) is added. |
| Explanations | Without `ANTHROPIC_API_KEY`, every analysis uses the TEMPLATE summary, labelled "AI unavailable · generated summary". Key supplied and verified on 18 Dec 2026 (browser check: BTCUSD, EURUSD, XAUUSD explained by `claude-haiku-5-5`, every number traced to the facts). | Done. |
