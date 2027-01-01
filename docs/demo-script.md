# Demo script (about 10 minutes)

**Before the demo**
- `docker compose --profile app up -d --build`. Check http://localhost:8081/actuator/health says UP.
- `.env` has `TWELVEDATA_API_KEY` and `ANTHROPIC_API_KEY`. Without the Anthropic key, step 4 shows "AI unavailable · generated summary" instead.
- Optional: run `cd e2e && npm test` an hour or more before. It uses the same rate budget as the demo (step 3 note).
- Open the app in a fresh browser window at http://localhost:8080.

**The message:** numbers come from code; the AI only explains them. Trading is simulated, and the risk checks cannot be skipped.

| # | Do | Point out |
|---|---|---|
| 1 | **Register** a new account. | You land on the dashboard. The paper account starts at 10,000.00, labelled SIMULATED. |
| 2 | **Markets → BTCUSD.** Switch timeframes; tick MACD and BB. Press **☆ Watch**. | The badge shows LIVE · BINANCE and the data time. Indicators are computed by the server from the bars shown. |
| 3 | **Markets → EURUSD**, then **NAS100**. | EURUSD: LIVE · TWELVEDATA and an amber "simulated spread" (the free plan gives a last price only). NAS100: "No market data". The app shows nothing rather than an estimate. **Pace it:** the free Twelve Data plan allows 8 requests a minute, so leave about a minute between forex/gold instruments. |
| 4 | Back on **BTCUSD H1**, press **Analyse H1**. | Left card, "Computed": the setup or No trade with reasons, the data source and the engine version. Right card, "AI explanation · claude-haiku-5-5": the wording. Every number in it is checked against the computed facts; an explanation with an invented number is retried once, then replaced by the template. Also note the disclaimer. |
| 5 | **Analyses** page; open one. | History is per user, and an analysis is stored exactly as shown. |
| 6 | If step 4 gave a setup: **Paper trade this setup**. Otherwise **Trading**: BUY BTCUSD, stop about 1% below the price, then **Size for my max risk**. | The ticket is prefilled from the analysis, and the same risk checks apply. The size helper shows what the volume risks and which limit capped it. Try a stop on the wrong side first: it is rejected with a reason. |
| 7 | Watch the open position for a few seconds, then **Close**. | Marked every 5 s. P&L includes the spread. The closed trade moves to history and the balance updates. |
| 8 | Set **Max lots per order** to 0.01 in Risk controls, **Save limits**, then try 0.05. | Rejected by the deterministic risk engine. The AI has no way around it. |
| 9 | **Stop everything** (kill switch). Try an order. Turn it off. | Orders are refused while it is on; open positions are closed if they have a fresh price. |
| 10 | Narrow the browser to phone width. | Layout works on mobile; the positions table scrolls sideways. |
| 11 | Optional, as an admin (email in `ADMIN_EMAILS` when the account was registered): **Admin**. Halt all trading, show it on a user's Trading page, then resume. **Run now** on the ledger check. | One switch stops every user's orders. Every balance is checked against its ledger. The feed status shows which data sources are configured. |
| 12 | **Reset paper account** (Trading page, with no open positions). | A fresh 10,000.00 account; the order log is kept. |
| 13 | **Backtests** → "EMA 20/50 cross" → Check → Save → Run on BTCUSD (2000 bars). | Rules only, no AI: entries at the next bar's open with spread, slippage and commission. Net P&L, win rate, drawdown, equity curve and every trade. The warning under 30 trades, and "past results do not predict future results". |
| 14 | On **BTCUSD**, "Set price alert": rises to a level just above the price. Wait up to a minute. | The level is checked every 30 s on live prices; the bell shows the hit, and clicking it opens the market. A level already passed is refused ("already at or above"); forex and gold alerts wait while the market is closed. |
| 15 | **Settings → Notifications**: Turn on for this browser (allow), then **Send a test notification**. Open Mailpit (http://localhost:8025). | The bell has it at once; a browser notification and an email follow within about 10 s. Email and push can each be turned off; signing out turns push off for that browser. |
| 16 | **Trading**: Limit, BUY BTCUSD about 1% below the ask, with a stop below it. Then another Limit just below the ask. | The far one waits in the order log with Cancel; a limit above the ask is refused with a reason. The near one fills when the ask reaches it (checked every 5 s), goes through the same risk checks, charges commission (Comm. column) and the bell says so. |
| 17 | Sign in on a second browser (or a private window), then **Settings → Signed-in devices** on the first. Sign the second one out. | Each device shows its browser, address and last activity. The second browser is sent to the sign-in page on its next click: it does not keep working until its token expires. |
| 18 | Open any analysis and ask under **Ask about this analysis**: "Why is the stop placed there?", then "What is gold at right now?" | The first gets an answer in plain words that uses only numbers from the analysis; the counter drops to 19. The second is declined: the analysis has no live prices or other instruments. |

**Likely questions**
- *Is this real money?* No. Paper account only; no broker is connected.
- *Where do prices come from?* Binance (crypto) and Twelve Data (forex, gold), with the source and time on every chart.
- *Can the AI make up a price?* The code computes every number, and a check rejects any explanation that contains a number not in those facts.
- *Why "No trade" so often?* The rules require trend agreement across timeframes, a key level, RSI in zone and reward:risk ≥ 1.5. Weak evidence means no setup.
- Limits: see [known-limitations.md](known-limitations.md).
