# Trading engine design: paper trading first

## 1. Scope and safety posture
- **Only simulated execution** exists in the MVP. There is no broker, MT5 or live code path. The live path is not stubbed; it is absent.
- Every trading API response carries `mode: "SIMULATED"`, and the UI shows a persistent **SIMULATED ACCOUNT** banner.
- AI output never creates orders. An analysis can *prefill* an order ticket; the user submits it, and it goes through the same risk engine as any manual order.
- **Fail-safe rule:** if the quote is missing or stale (older than 30 s for FX/metals/indices, 10 s for crypto), or the account or risk state cannot be loaded, the order is **rejected**, never approximated.

## 2. Order state machine
```mermaid
stateDiagram-v2
  [*] --> NEW
  NEW --> RISK_REJECTED: any risk check fails
  NEW --> APPROVED: all checks pass
  APPROVED --> FILLED: simulated venue fills at bid/ask (+slippage)
  APPROVED --> FAILED: venue error (e.g. quote vanished)
  RISK_REJECTED --> [*]
  FILLED --> [*]
  FAILED --> [*]
```
```mermaid
stateDiagram-v2
  [*] --> OPEN
  OPEN --> CLOSED: STOP_LOSS / TAKE_PROFIT (marking job)
  OPEN --> CLOSED: MANUAL / KILL_SWITCH
```
Every transition writes an `audit_event` with the actor, before and after state, and the reason.

## 3. Order submission (single transaction)
1. Validate the request (schema, instrument enabled, volume step, SL present and on the correct side).
2. **Idempotency:** look up `(user_id, idempotency_key)`. If it exists with the same `request_hash`, return the stored result. If the hash differs, return `409`. The unique constraint also guards concurrent duplicates: catch the violation and return the stored row.
3. Lock the account row (`SELECT … FOR UPDATE`) to serialise orders per account.
4. Load a fresh quote; enforce the staleness rule.
5. `RiskEngine.evaluate(intent, accountSnapshot, quote, openPositions, riskProfile, globalHalt)`.
6. If rejected: persist the order as `RISK_REJECTED` with code, detail and the risk snapshot, then return 422 with that code.
7. If approved: the `SimulatedExecutionVenue` fills BUY at ask + slippage and SELL at bid − slippage. Create the fill and position, and a commission ledger entry if configured.
8. Commit, then audit.

## 4. Risk engine
Checks run in order; the first failure short-circuits, and each failure has a stable code.

| # | Check | Code |
|---|---|---|
| 1 | Global trading halt off | `RISK_TRADING_HALTED` |
| 2 | User kill switch off | `RISK_KILL_SWITCH` |
| 3 | Account ACTIVE and in SIMULATED mode | `RISK_ACCOUNT_INVALID` |
| 4 | Quote fresh, market open | `RISK_STALE_PRICE` / `MARKET_CLOSED` |
| 5 | SL present, on the correct side, and at least 0.1×ATR(14,H1) from entry | `RISK_INVALID_STOP` |
| 6 | TP (if present) on the correct side | `RISK_INVALID_TARGET` |
| 7 | Volume ≥ min lot, ≤ min(max lot of instrument, profile max lot), and on the lot step | `RISK_VOLUME_LIMIT` |
| 8 | Risk = \|entry − SL\| × volume × contractSize × quote→USD ≤ maxRiskPct × equity | `RISK_MAX_RISK_EXCEEDED` |
| 9 | Open positions < max | `RISK_MAX_POSITIONS` |
| 10 | Notional exposure per instrument (existing + new) ≤ maxExposurePct × equity × leverage cap (30:1 FX, 20:1 metals/indices, 2:1 crypto) | `RISK_MAX_EXPOSURE` |
| 11 | Today's realised + unrealised loss (user timezone day) < maxDailyLoss | `RISK_DAILY_LOSS_LIMIT` |
| 12 | Duplicate guard: identical side/symbol/volume within 3 s without a new key | `RISK_DUPLICATE_SUSPECTED` |

**Sizing helper:** `volume = floor_to_step(riskPct × equity / (|entry − SL| × contractSize × quoteToUsd))`. Quote→USD conversion uses the live quote of the conversion pair. If that quote is unavailable, the order is rejected.

## 5. Position marking job
- Runs every 5 s (`@Scheduled`) with a Redis lock so only one instance acts.
- For each open position, it loads the cached quote:
  - BUY: SL hit if bid ≤ SL; TP hit if bid ≥ TP.
  - SELL: uses ask, symmetrically.
- Closes at the SL/TP level (MVP assumption, documented in the UI; gap-through handling is P2), books realised P&L to the ledger, and audits.
- If quotes for the instrument are stale, it skips the instrument, marks the position "price stale" in the UI, and does not close.

## 6. Kill switch
- **User:** `POST /risk-profile/kill-switch` sets the flag. With `closePositions=true`, it closes all open positions at current prices (reason `KILL_SWITCH`). New orders are then refused with `RISK_KILL_SWITCH` until the user disables it.
- **Admin:** a global `trading_halted` flag refuses all orders platform-wide.
- Both are audited, and both are visible on every trading screen.

## 7. Reconciliation (MVP)
`LedgerReconciler` runs every 5 minutes and on demand (admin). For each account it checks:
- `balance == SUM(ledger)`;
- every FILLED open order has exactly one position;
- no position is OPEN on a CLOSED account.

A mismatch raises an error log and metric and sets the account to read-only until an admin resolves it. Broker reconciliation (MetaApi deals versus local state) is P3.

## 8. Tests (MVP acceptance)
- One test per risk rejection code; the boundary values pass or fail exactly.
- **Idempotency:** the same key and body produce the same response with one order row. The same key with another body returns 409. Ten parallel submissions with the same key produce one order.
- **Concurrency:** two different keys submitted simultaneously each pass risk against the serialised account state, so max-positions cannot be exceeded.
- A stale quote leads to rejection, never a fill. A missing conversion quote leads to rejection.
- Marking: SL and TP hits close at the level; the P&L sign is correct for BUY and SELL; JPY pairs and XAU contract-size cases are covered.
- The kill switch closes everything and blocks new orders.
- The reconciler detects a deliberately corrupted balance.
- Ownership: user B gets 404 on user A's positions.

## 9. Strategy and backtest (MVP-stretch)
- **Strategy definition (v0):**
  ```json
  {"timeframe": "H1",
   "entryLong": [{"left": "ema20", "op": "crossesAbove", "right": "ema50"}],
   "entryShort": [...],
   "stopLoss": {"atrMultiple": 1.5},
   "takeProfit": {"rMultiple": 2},
   "riskPct": 1}
  ```
  Allowed operands are known indicators or constants. Operators: `gt`, `lt`, `crossesAbove`, `crossesBelow`. At most 5 conditions per side.
- **Engine:**
  - Uses complete bars only. A signal on the close of bar *i* fills at the **open of bar i+1** ± half spread ± slippage.
  - SL and TP are checked intrabar. If both are touched in the same bar, **SL is assumed first**.
  - One position at a time; commission per lot.
- **Output:** trades, equity curve, net P&L, win rate, profit factor, max drawdown %, expectancy (R), and trade count. A warning is shown if there are fewer than 30 trades.
- **Tests:** a hand-computed fixture strategy on a 50-bar series reproduces the exact trades; a look-ahead guard test checks that entry never uses bar *i+1* data.

## 10. Later: MT5 (Phase 3)
- `BrokerGateway` port with a MetaApi adapter: demo accounts only, read-only (investor password) first.
- The password is passed once to MetaApi and never stored or logged; only the provider account id is kept.
- Live execution requires a legal review, a 2-week demo soak, 2FA, and explicit per-account opt-in.
