import { Link } from 'react-router'
import type { Analysis } from '../api/analysis'
import type { OrderTicketPrefill } from '../api/trading'

const REASON: Record<string, string> = {
  HTF_CONFLICT: 'Higher timeframe disagrees',
  RANGE_NO_EDGE: 'No clear trend',
  RR_BELOW_MIN: 'Reward-to-risk below 1.5',
  STOP_TOO_TIGHT: 'Stop would be too tight',
  STOP_TOO_WIDE: 'Stop would be too wide',
  NOT_AT_LEVEL: 'Price not at a key level',
  MARKET_CLOSED: 'Market closed (weekend or holiday)',
  RSI_OUT_OF_ZONE: 'RSI outside the entry zone',
  VOLATILITY_EXTREME: 'Volatility extreme',
  DATA_STALE: 'Market data is stale',
  QUOTE_STALE: 'Live price is stale',
  INSUFFICIENT_HISTORY: 'Not enough price history',
  NO_STOP_LEVEL: 'No swing level for a stop',
}

function Row({ label, value }: { label: string; value: string | null }) {
  return (
    <div className="flex justify-between gap-4 text-sm">
      <span className="text-slate-400">{label}</span>
      <span className="font-mono text-slate-100">{value ?? '—'}</span>
    </div>
  )
}

const range = (low: string, high: string) => (low === high ? low : `${low} – ${high}`)

/** Nearest support/resistance zones and open price gaps, as computed by the rules. */
function Zones({ a }: { a: Analysis }) {
  const z = a.facts.zones
  const gaps = a.facts.fairValueGaps ?? []
  const blocks = a.facts.orderBlocks ?? []
  if (!z && gaps.length === 0 && blocks.length === 0) return null // analyses made before zones existed
  const rows = [
    ...(z?.resistance ?? []).map((r) => ({ k: `r${r.low}${r.high}`, label: 'Resistance', value: `${range(r.low, r.high)} · ${r.touches}×` })),
    ...(z?.support ?? []).map((r) => ({ k: `s${r.low}${r.high}`, label: 'Support', value: `${range(r.low, r.high)} · ${r.touches}×` })),
    ...blocks.map((b) => ({ k: `b${b.low}${b.high}`, label: b.type === 'BULLISH' ? 'Order block (bullish)' : 'Order block (bearish)', value: range(b.low, b.high) })),
    ...gaps.map((g) => ({ k: `g${g.low}${g.high}`, label: g.type === 'BULLISH' ? 'Open gap (bullish)' : 'Open gap (bearish)', value: range(g.low, g.high) })),
  ]
  return (
    <details className="text-sm" data-testid="zones">
      <summary className="cursor-pointer text-slate-400">Zones, order blocks and open gaps ({rows.length})</summary>
      <div className="mt-2 space-y-1">
        {rows.map((r) => <Row key={r.k} label={r.label} value={r.value} />)}
        <p className="text-xs text-slate-500">Zones span clustered swing prices; × is how many swings formed them. Order blocks are the last opposite candle before a move that broke a swing, until price closes through them. Gaps are price ranges not yet traded back through.</p>
      </div>
    </details>
  )
}

/** Labels which parts are computed by rules and which are the AI's wording. */
export function AnalysisPanel({ a }: { a: Analysis }) {
  const i = a.interpretation
  const prefill: OrderTicketPrefill | null =
    a.status === 'SETUP' && a.direction && a.stopLoss
      ? { symbol: a.symbol, side: a.direction, stopLoss: a.stopLoss, takeProfit: a.takeProfit1, analysisId: a.id }
      : null
  return (
    // two columns only when the parent @container is wide (side panel stays stacked)
    <div className="grid gap-3 @3xl:grid-cols-2" data-testid="analysis-panel">
      <section className="card space-y-3 p-4">
        <header className="flex items-center justify-between">
          <h3 className="font-medium text-white">
            {a.symbol} {a.timeframe} · {a.status === 'SETUP' ? `${a.direction} setup` : 'No trade'}
          </h3>
          <span className="rounded bg-sky-500/15 px-2 py-0.5 text-xs text-sky-300 ring-1 ring-sky-500/30">Computed</span>
        </header>
        {a.status === 'SETUP' ? (
          <div className="space-y-1">
            <Row label="Entry" value={a.entry} />
            <Row label="Stop loss" value={a.stopLoss} />
            <Row label="Target 1" value={a.takeProfit1} />
            <Row label="Target 2" value={a.takeProfit2} />
            <Row label="Reward : risk" value={a.riskReward} />
            <Row label="Rule score" value={`${a.confluenceScore} (${a.facts.setup?.confluenceBand ?? ''})`} />
            <p className="text-xs text-slate-500">Uncalibrated rule score, not a probability.</p>
          </div>
        ) : (
          <ul className="list-disc space-y-1 pl-5 text-sm text-slate-300">
            {(a.facts.noTradeReasons ?? []).map((r) => <li key={r}>{REASON[r] ?? r}</li>)}
          </ul>
        )}
        <Zones a={a} />
        <p className="text-xs text-slate-500">
          Data: {a.dataSource}{a.dataAsOf ? ` · as of ${new Date(a.dataAsOf).toLocaleString()}` : ''} · engine {a.engineVersion}
        </p>
        {prefill && (
          <Link to="/trading" state={prefill} className="btn-primary inline-block text-sm">Paper trade this setup</Link>
        )}
      </section>
      <section className="card space-y-2 p-4">
        <header className="flex items-center justify-between">
          <h3 className="font-medium text-white">Explanation</h3>
          {a.interpretationSource === 'LLM' ? (
            <span className="rounded bg-violet-500/15 px-2 py-0.5 text-xs text-violet-300 ring-1 ring-violet-500/30">AI explanation · {a.model}</span>
          ) : (
            <span className="rounded bg-slate-500/15 px-2 py-0.5 text-xs text-slate-300 ring-1 ring-slate-500/30">AI unavailable · generated summary</span>
          )}
        </header>
        <p className="text-sm text-slate-200">{i.summary}</p>
        <p className="text-sm text-slate-400">{i.trendNarrative}</p>
        <p className="text-sm text-slate-400">{i.setupNarrative}</p>
        <p className="text-sm text-emerald-300/90">▲ {i.bullishScenario}</p>
        <p className="text-sm text-rose-300/90">▼ {i.bearishScenario}</p>
        {i.risks?.length > 0 && <p className="text-xs text-slate-500">Risks: {i.risks.join(' · ')}</p>}
        <p className="text-xs text-slate-500">{a.disclaimer}</p>
      </section>
    </div>
  )
}
