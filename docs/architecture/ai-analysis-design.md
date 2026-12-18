# AI analysis design

## 1. Principle
Code computes, the model explains. Every price, indicator value, level, ratio and score is produced by deterministic, unit-tested Java code from validated market data. The LLM receives those facts and returns structured prose. Any number in its output that is not in the facts invalidates the output. If evidence is weak, the result is **NO_TRADE**, which is a first-class outcome.

This addresses the reference product's documented weakness: a premium "AI analysis" was found generating levels with `Math.random()` (research report §1).

## 2. Pipeline
```mermaid
flowchart LR
  A[Verified market data<br/>candles tf + htf, quote] --> B[Data validation<br/>gaps, staleness, OHLC sanity, min bars]
  B -->|fail| X[NO_TRADE / 422<br/>DATA_STALE or UNAVAILABLE]
  B --> C[Deterministic calculations<br/>EMA, RSI, ATR, MACD, BB,<br/>swings, S/R, structure, volatility]
  C --> D[Setup builder<br/>rules → setup or NO_TRADE + reasons<br/>entry/SL/TP/RR, scenarios]
  D --> E[Context construction<br/>facts JSON, numbers as strings]
  E --> F[LLM interpretation<br/>JSON schema output]
  F --> G[Output validation<br/>schema, numeric guardrail,<br/>banned phrases]
  G -->|fail x2 / LLM down| T[Template interpretation<br/>source=TEMPLATE]
  G --> H[Persist analysis<br/>immutable row]
  T --> H
  H --> I[Frontend<br/>chart overlays + computed vs AI labels]
```

## 3. Deterministic engine (engine version `ta-1.0.0`)
**Inputs:** 300 complete candles on the selected timeframe (tf) and 300 on the higher timeframe (htf): M15→H1, H1→H4, H4→D1, D1→W1 (W1 built from D1).

**Validation (fail produces NO_TRADE with reason):**
- Fewer than 210 bars.
- Last complete candle older than 2× tf (or market closed).
- Any OHLC violation.
- More than 2% missing bars in the session-adjusted window.
- Quote older than 60 s.

**Calculations:** EMA20/50/200, RSI14, ATR14, MACD(12,26,9), Bollinger(20,2) — all on tf and htf.
- **Swings:** fractal pivots with left and right windows of 3.
- **Structure:** labels HH/HL/LH/LL, plus the most recent break of structure (close beyond the last swing).
- **Support and resistance:** cluster swing highs and lows within 0.25×ATR; rank by touches and recency; keep the 3 nearest above and below.
- **Volatility regime:** ATR percentile versus the last 300 bars (LOW below p25, HIGH above p75).

**Bias:**
- **Trend:** BULLISH if close > EMA200 and EMA50 > EMA200 and structure shows HH/HL; BEARISH symmetric; otherwise RANGE.
- **HTF bias:** same rules on htf.

**Setup rules (MVP template "trend pullback"):**
- **Long:**
  - tf and htf both BULLISH.
  - Price within 0.5×ATR of a support level or EMA50.
  - RSI between 40 and 65.
  - Entry = current ask. SL = below the nearest swing low − 0.2×ATR. TP1 = nearest resistance. TP2 = next resistance or 2R.
- **Short:** symmetric.
- **NO_TRADE reasons (any one triggers):**
  - `HTF_CONFLICT`
  - `RANGE_NO_EDGE`
  - `RR_BELOW_MIN` (R:R to TP1 below 1.5)
  - `STOP_TOO_TIGHT` (below 0.5×ATR)
  - `STOP_TOO_WIDE` (above 3×ATR)
  - `NOT_AT_LEVEL`
  - `VOLATILITY_EXTREME`
  - `DATA_STALE`
  - `MARKET_CLOSED`
- **Scenarios** are always produced, even for NO_TRADE:
  - Bullish scenario: "acceptance above R1 → targets R2". Invalidation: S1.
  - Bearish scenario: symmetric.
  - All levels are engine levels.

**Confluence score (0–100):** sum of fixed weights:
- htf aligned: 25
- at level: 20
- RSI in zone: 15
- R:R ≥ 2: 15
- volatility normal: 10
- MACD agrees: 15

The score is shown as LOW (below 50), MODERATE (50–69) or HIGH (70 and above) with the text **"Uncalibrated rule score — not a probability."** Calibration from backtested hit rates is Phase 2.

## 4. LLM contract
- **Port:** `LlmClient.interpret(FactsJson) → InterpretationJson`.
- **Adapter:** `AnthropicLlmClient` (model configurable, default `claude-haiku-5-5` for cost; `claude-sonnet-5-5` optional), temperature 0.2, `max_tokens` 800, 12 s timeout, structured output with a JSON schema.
- **`DisabledLlmClient`:** used when no key is configured. It produces the TEMPLATE source directly.
- **System prompt** (server-side, versioned `prompt-v1`):
  > You explain a market analysis that software has already computed. Use only the numbers in FACTS, copied exactly as written. Never compute, round, estimate or add any price, percentage, probability or level. If status is NO_TRADE, explain the reasons and do not suggest an entry. Never promise profit or certainty. Plain English for a retail trader. Return JSON matching the schema.
- **Output schema** (additionalProperties false):
  ```json
  { "summary": "string ≤ 400 chars",
    "trendNarrative": "string",
    "setupNarrative": "string",
    "bullishScenario": "string", "bearishScenario": "string",
    "risks": ["string"], "limitations": ["string"] }
  ```

**Validation:**
1. Schema validation (Jackson plus explicit checks).
2. **Numeric guardrail:** extract every number with regex `-?\d+(?:[.,]\d+)?`. Normalise thousands separators. Each must equal a number string present in FACTS (exact match after normalisation), or be a small integer ≤ 10 used as an ordinal or count. Otherwise the output is rejected.
3. Banned phrases (`guarantee`, `sure`, `risk-free`, `certain to`, `100%`) are rejected.
4. On rejection, retry once with the error appended. If that fails, use the TEMPLATE interpretation built from the facts.

## 5. Persisted analysis (API shape)
```json
{
  "id": "…", "symbol": "XAUUSD", "timeframe": "H1", "htfTimeframe": "H4",
  "status": "SETUP", "dataSource": "OANDA_PRACTICE", "dataAsOf": "2026-12-16T09:00:00Z",
  "engineVersion": "ta-1.0.0", "promptVersion": "prompt-v1",
  "setup": {"direction": "BUY", "entry": "2651.40", "stopLoss": "2639.20",
            "takeProfit1": "2658.20", "takeProfit2": "2671.00", "riskReward": "1.56",
            "confluence": {"score": 70, "band": "HIGH", "factors": ["HTF_ALIGNED","AT_SUPPORT","RSI_ZONE"]}},
  "noTradeReasons": [],
  "facts": {"trend": {...}, "indicators": {...}, "levels": {...}, "volatility": {...}, "structure": {...}},
  "interpretation": {...}, "interpretationSource": "LLM", "model": "claude-haiku-5-5",
  "disclaimer": "Educational analysis, not investment advice."
}
```
The UI labels each block **Computed** (setup, facts, chart overlays) or **AI explanation** (interpretation). When the source is TEMPLATE it shows "AI unavailable — generated summary".

## 6. Cost, safety and observability
- One LLM call per analysis.
- Per-user rate limit of 20/hour; global daily budget guard in config (`ai.daily-token-budget`).
- Tokens and latency are logged per analysis.
- Only engine facts are sent to the LLM; no user free text or personal data in the MVP, which removes the prompt-injection surface.
- The API key is in env only, never sent to the client.
- **Metrics:** `analysis_duration`, `llm_failures_total{reason}`, `guardrail_rejections_total`.

## 7. Tests
- Engine fixtures (synthetic uptrend, downtrend, range, gap/stale series) assert bias, levels and NO_TRADE reasons.
- Indicator values are checked against reference values.
- Guardrail unit tests: an invented price is rejected; a copied price passes; banned phrases are rejected.
- `LlmClient` is contract-tested with a stub that returns bad JSON, invented numbers, and timeouts, each leading to the TEMPLATE fallback.
- A golden set of 20 frozen fact files, run against the real model on demand (not in CI), with schema-pass and guardrail-pass rates recorded.
