# Known limitations (MVP, 18 Dec 2026)

This is an internal demo. Use these points to set expectations; the decision log in `implementation/technical-decisions.md` explains each one.

## Not built
| Item | Status |
|---|---|
| Walk-forward, out-of-sample tests, strategy versions, natural-language strategy drafting | Not started (Phase 4 full). Calibrating the analysis score from backtests needs them. |

Paper account reset, the position-size helper and the admin page were added on 18 Dec 2026. A reset keeps the order log; closed positions start over with the new account. The size helper suggests the largest volume that passes the risk-per-trade, max-lot and exposure checks; the order still goes through every risk check.

## Market data
- **Indices (US30, NAS100, SPX500)** show "No market data". They need a paid Twelve Data plan (SPX: Pro, NDX: Grow) or a broker feed.
- **Forex and gold spreads are simulated**: the free plan gives a last price only, so bid/ask = price ± a fixed spread (FX 1 pip, gold 0.30). This is labelled on screen.
- **Rate limits**: Twelve Data free plan, 8 requests/minute and 800/day, shared by all users. Over the limit the app shows stale or unavailable data; it never estimates. Our counter is a rolling 60-second window shared by all instances, so a burst across a minute boundary stays within the plan. Open forex or gold paper positions use part of the daily budget all day.
- **Market hours (our own rule)**: forex, gold and indices trade in trading days of 17:00 to 17:00 New York time. The weekend (Friday 17:00 to Sunday 17:00; 22:00 UTC in winter, 21:00 in summer) and the holidays in `trendvane.market.holidays` (Christmas Day and New Year's Day through 2030) are closed, even though Twelve Data keeps quoting. While closed, prices show MARKET CLOSED with the reason, analyses say No trade, and new orders, manual closes, stop/target fills and kill-switch closes wait for the open. **Not modelled:** Good Friday and other US exchange holidays for indices and gold, early closes (24 and 31 Dec), and the indices' daily breaks. Add dates to `trendvane.market.holidays` as needed.
- **Timestamps**: Twelve Data prices are stamped to the minute, so their staleness limit is 90 s (crypto 10 s).
- BTC and ETH prices stream from Binance (top of book, cached for 3 s; if the stream drops, quotes fall back to the REST call and it reconnects). Forex and gold are still polled from Twelve Data every 20 s: streaming them needs a paid plan. The server pushes price changes to the open page once a second (at most 3 streams per user, 10 instruments each, 5 minutes per connection before a reconnect). Each push runs on its own virtual thread and a tick waits at most 0.5 s, so a client that stops reading delays only itself; it is dropped after 30 s stuck; the page polls every 5 s while its stream is down. Data checks cover stale bars and quotes, not gaps.
- Binance public data is geo-restricted in some regions.
- **Licence**: free-plan data is for personal or internal use. A public launch needs a display licence.

## Backtests
- Up to **5,000 recent bars** per run (about 10 months of H1 forex, 7 of crypto): one Twelve Data request, or five Binance pages. Stored history grows as it is fetched.
- One position at a time, market entries at the next bar's open, stop assumed first when a bar touches both levels, a gap through the stop fills at the open. No partial fills, no pending orders, no trading-hours filter inside the replay.
- Costs are fixed per run (defaults per asset class, or set by the user); no variable spreads or financing (swap) costs.
- Drawdown is measured on closed trades, not bar by bar.
- Strategies cannot be edited; save a new one. Deleting a strategy keeps its past backtests.
- A result with fewer than 30 trades carries a warning; none of it predicts future results.

## Price alerts and notifications
- Each notification is shown under the bell and, as the user chooses, sent by email and browser push within about 10 s. Delivery is at most once: a backend crash in the middle of sending loses those emails and pushes (the bell keeps them). Notifications more than 30 minutes old when sent (the backend was down) stay in-app only.
- Email goes through whatever SMTP service `.env` names; free plans have daily caps (Brevo 300, Gmail about 500), shared by all users. Emails are plain text. Accounts' email addresses are not verified, so a mistyped address receives that account's alerts until the user turns email off.
- Browser push works in Chrome, Edge, Firefox and Safari (macOS, and iOS 16.4+ once the site is added to the home screen), only over HTTPS or on localhost. The server only sends to those browsers' own push services. A browser keeps push until its user turns it off or signs out, up to 10 browsers per user.
- Alerts are checked every 30 s against the mid price of a fresh quote (at most 2 minutes old), only while the market is open. A level touched and left between two checks is missed; closed markets and stale prices never fire.
- One-shot: an alert fires once, then moves to history. Up to 50 active alerts per user.
- Forex and gold checks share the Twelve Data budget (8 requests a minute) with charts and paper trading; when it is used up, checks wait for the next round.

## Analysis
- The rule score is **uncalibrated**: a rule count, not a probability. Calibrating it needs a backtester.
- Daily (D1) analyses use W1 as their higher timeframe; W1 analyses use W1 as their own.
- Explanations come from `claude-haiku-5-5`. Without `ANTHROPIC_API_KEY`, or if a reply fails the number check twice, a labelled template is used.
- Each user can run 20 analyses per hour. There is no global token budget or cost dashboard.
- Zones span the clustered swing prices (a single swing is a zone of zero height). Fair-value gaps are three-bar gaps in the last 100 bars at least 0.1 ATR tall, trimmed as price trades back in; the nearest 4 are kept. Order blocks follow one fixed rule (other tools define them differently): the last opposite-colour candle before the move whose close first broke a confirmed swing in the last 100 bars, spanning that candle's low to high, until a later close goes through it; the nearest 4 are kept. Zones, gaps and order blocks do not change the setup rules.
- Follow-up questions see only the stored analysis, never live prices: an answer about an old analysis describes the market as it was then. Up to 20 questions per analysis and 30 per user per hour. An answer with a number not in the analysis is retried once, then refused ("Try rephrasing"); nothing is saved. Two questions sent at the same moment can take an analysis to 21.

## Paper trading
- Fills at the live bid or ask (or the simulated spread where the plan has a last price only). No extra random slippage: the price moving between checks is the slippage. Commission is charged in full at the fill: 7 USD a lot for forex and gold, 0.1% of the value for crypto, none for indices (the backtester's defaults), and counts towards risk per trade and the daily loss limit.
- Stops and targets are checked every 5 s. A stop fills at the current price, so a jump through it fills worse than the stop; a target fills at its level, never better.
- Limit and stop orders wait for their price (checked every 5 s) and are good until cancelled; at most 20 per account. When reached they go through every risk check again with the market as it is then, and a refusal is final (the user is told). Orders cannot be edited (cancel and place again). The kill switch and an account reset cancel them. No partial fills, stop-limit, trailing stops or expiry times.
- The daily loss limit resets at midnight in the user's timezone.
- **No live trading and no broker connection** (MT5 via MetaApi is planned for later, demo account first).

## Accounts and operations
- Email and password only: no Google/Apple sign-in, 2FA or billing.
- Settings lists each signed-in browser (named from its User-Agent, with its IP address and times) and can sign any of them out, or all but this one. Signing out, a password change or reset take effect at once: access tokens carry their session id and a signed-out session's tokens are refused (checked in Redis on every request, so a Redis outage also stops signed-in requests). The browser and address of old sign-ins stay in the database with their refresh tokens; nothing deletes them yet.
- Emails go to Mailpit in dev; set `MAIL_*` in `.env` for a real provider (README, Email).
- Single-machine Docker Compose; no deployment, backups or monitoring set up.
- Stored candles are deleted nightly (03:30 UTC) past 7 days for M1, 30 for M5, 90 for M15, 180 for M30 and 400 for H1, each more than a 5000-bar backtest needs; H4, D1 and W1 are kept. Older bars are fetched again if needed. `TRENDVANE_MARKET_RETENTIONENABLED=false` turns it off.
- CI scans dependencies on every change: `npm audit` for the frontend, and for the backend Maven writes the resolved dependency tree (about 170 packages) as a CycloneDX SBOM that OSV-Scanner checks. Both are report-only until a baseline is triaged.
- Provider health on the Admin page is the last success and last error per feed plus the Twelve Data budget used; there is no alerting when a feed fails.
