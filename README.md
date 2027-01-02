# Trendvane

AI-assisted market analysis and **simulated (paper) trading**. Internal demo build, 18 Dec 2026.

Every price, level and indicator comes from deterministic code. The AI (Claude) only explains those numbers, and a guardrail rejects any explanation that contains a number the code did not compute. When the evidence is weak the analysis says **No trade**. Orders go to a paper account only: no broker is connected and no real money moves.

## What it does
| Area | In this build |
|---|---|
| Accounts | Register, log in, refresh, log out, password reset (email via Mailpit in dev), profile and timezone, signed-in devices with sign-out (one or all others, immediate) |
| Markets | BTC and ETH (Binance), 7 forex pairs and gold (Twelve Data). Candles M1–W1, EMA 20/50/200, RSI, ATR, MACD, Bollinger, support and resistance on the chart. Prices are pushed to the page as they change (BTC and ETH in real time from Binance's stream). Every chart shows its source and LIVE / STALE / UNAVAILABLE. |
| Analysis | Trend, higher-timeframe bias, entry / stop / targets / reward:risk, or No trade with reasons. Support and resistance zones, order blocks and open price gaps (fair-value gaps); the nearest zones and order blocks are drawn on the chart. Claude explains the result; without a key a labelled template summary is used. History and detail pages. Follow-up questions on an analysis, answered from that analysis only (every number checked). |
| Paper trading | Market, limit and stop orders with a mandatory stop, commission per fill, stops that fill at the market after a gap, 13 deterministic risk checks, a position-size helper, idempotent orders, stop/target marking every 5 s, manual close, account reset, kill switch, ledger reconciliation |
| Backtests | Rule strategies (indicator conditions, stop in ATR, target in R, risk %) replayed over up to 5,000 recent candles with spread, slippage and commission: net P&L, win rate, profit factor, drawdown, expectancy, equity curve and trade list |
| Alerts and notifications | One-shot price alerts (rises to / falls to), checked every 30 s on fresh prices of open markets; a hit shows in the header bell with a link to the market, and is sent by email and as a browser notification (each switchable in Settings) |
| Admin | Admin page (for `ADMIN_EMAILS` users): trading halt for everyone, ledger check, data-feed health (last success and error per feed, Twelve Data budget, Binance stream), user list |
| Watchlist and dashboard | Last price, day change, recent analyses, account summary |

Not in this build: see [docs/known-limitations.md](docs/known-limitations.md).

## Run it
Needs Docker Desktop.

```bash
cp .env.example .env        # then edit .env (see below)
docker compose --profile app up -d --build
```

| URL | What |
|---|---|
| http://localhost:8080 | The app |
| http://localhost:8025 | Mailpit: catches every email in dev (password resets, alerts) |
| http://localhost:8081/actuator/health | Backend health |

### `.env`
| Key | Needed for | Without it |
|---|---|---|
| `JWT_SECRET` | Login. Any random string of 32+ bytes (`openssl rand -base64 48`) | The backend will not start |
| `TWELVEDATA_API_KEY` | Forex and gold | Those instruments show "No market data" |
| `ANTHROPIC_API_KEY` | AI explanations (model `claude-haiku-5-5`) | Analyses use a template summary, labelled "AI unavailable"; follow-up questions are not offered |
| `ADMIN_EMAILS` | Comma-separated emails that get the ADMIN role when they register (Admin page) | No admins |
| `MAIL_*` | Real email (see **Email** below) | Emails go to Mailpit only |
| `VAPID_PUBLIC_KEY`, `VAPID_PRIVATE_KEY` | Browser notifications (command in `.env.example`) | Settings says browser notifications are not set up |
| `API_DOCS_ENABLED` | `true` serves the API description at `/v3/api-docs` and Swagger UI at `/swagger-ui.html` (backend port 8081). Developer machines only. | Both answer 404 (default) |

Crypto needs no key. Keys live in `.env` only, which git ignores. Never put a key in `.env.example`.

### Email
Any SMTP service works. Two free ones:
- **Brevo** (300 emails a day): create an account, verify the address you will send from (Senders), then SMTP & API → SMTP gives the login and a key. Set `MAIL_HOST=smtp-relay.brevo.com`, `MAIL_PORT=587`, `MAIL_USERNAME=<SMTP login>`, `MAIL_PASSWORD=<SMTP key>`, `MAIL_SMTP_AUTH=true`, `MAIL_STARTTLS=true`, `MAIL_FROM=<the verified address>`.
- **Gmail** (personal testing; about 500 a day): turn on 2-step verification, create an app password, and set `MAIL_HOST=smtp.gmail.com`, `MAIL_PORT=587`, `MAIL_USERNAME` and `MAIL_FROM` to the Gmail address, `MAIL_PASSWORD=<app password>`, `MAIL_SMTP_AUTH=true`, `MAIL_STARTTLS=true`.

Then `docker compose --profile app up -d backend` and use **Settings → Notifications → Send a test notification**.

## Tests
```bash
bash scripts/test-summary.sh                 # backend: unit + integration on real Postgres/Redis (Testcontainers)
cd frontend && npm run lint && npm test && npm run build
cd e2e && npm install && npm test            # browser checks against the running stack
# admin checks run only with an admin login: ADMIN_EMAIL=... ADMIN_PASSWORD=... npm test
```
The browser checks use the installed Microsoft Edge; set `BROWSER_PATH` for another Chromium browser and `BASE_URL` for another address. They use the real data feeds and, with a key, the real Claude API (a fraction of a cent per analysis). The analysis check waits a minute between Twelve Data instruments because the free plan allows 8 requests per minute.

### API contract
`docs/api/openapi.json` describes the backend API; `frontend/src/api/schema.d.ts` is generated from it, and `frontend/src/api/contract.ts` checks the frontend's types against it at compile time.
- Changed the API? `bash scripts/test-summary.sh` rewrites `docs/api/openapi.json` and fails once (`OpenApiContractTest`). Commit the file, then run `cd frontend && npm run api:types` and commit `schema.d.ts`.
- A frontend type that no longer matches the backend fails `tsc`, naming the field.
- The generator lives in `tools/api-types/` with its own lockfile (it needs TypeScript 5; the app uses 7).

CI runs the backend job only when `backend/` or `docs/api/` changed, and the frontend job only for `frontend/` or `docs/api/`; a change to the workflow runs both. Skipped jobs count as passed, so if the change detection itself fails, both jobs run.

## Layout
| Path | Contents |
|---|---|
| `backend/` | Spring Boot 4, Java 21, Spring Modulith modules: identity, instrument, marketdata, technical, analysis, trading, watchlist. Flyway migrations in `src/main/resources/db/migration`. |
| `frontend/` | React 19, TanStack Query, Tailwind, lightweight-charts |
| `e2e/` | Browser checks (playwright-core) |
| `docs/architecture/` | System, API, database, AI-analysis and trading-engine design |
| `docs/implementation/` | Scope, roadmap, technical decisions |
| `docs/demo-script.md` | Step-by-step demo |

## Licences and data
Market data is for internal use under the providers' free terms (Twelve Data Basic; Binance public data). A public launch needs a display licence. This is not financial advice.
