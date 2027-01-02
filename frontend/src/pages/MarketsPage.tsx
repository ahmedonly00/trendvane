import { useMemo, useState } from 'react'
import { useQueryClient, useMutation } from '@tanstack/react-query'
import { Link, useNavigate, useParams } from 'react-router'
import { api } from '../api/client'
import { TIMEFRAMES, useCandles, useIndicators, useInstruments, useQuote, useWatchlist, type Timeframe } from '../api/market'
import { DataBadge } from '../components/DataBadge'
import { PriceChart, type ChartLine, type Overlays } from '../components/PriceChart'
import { AnalysisPanel } from '../components/AnalysisPanel'
import { useCreateAnalysis, type Analysis } from '../api/analysis'
import { ApiError } from '../api/client'
import { trend } from '../lib/format'

const GROUPS: [string, string][] = [['FX', 'Forex'], ['METAL', 'Metals'], ['INDEX', 'Indices'], ['CRYPTO', 'Crypto']]
const OVERLAY_LABEL: Record<keyof Overlays, string> = { ema: 'EMA', bb: 'Bollinger', rsi: 'RSI', macd: 'MACD' }

export function MarketsPage() {
  const { symbol = 'BTCUSD' } = useParams()
  const navigate = useNavigate()
  const [tf, setTf] = useState<Timeframe>('H1')
  const [filter, setFilter] = useState('')
  const [overlays, setOverlays] = useState<Overlays>({ ema: true, bb: false, rsi: true, macd: false })
  const instruments = useInstruments()
  const inst = instruments.data?.find((i) => i.symbol === symbol)
  const candles = useCandles(symbol, tf)
  const indicators = useIndicators(symbol, tf)
  const quote = useQuote(symbol)
  const watch = useWatchlist()
  const qc = useQueryClient()
  const watched = !!watch.data?.some((w) => w.symbol === symbol)
  const toggleWatch = useMutation({
    mutationFn: () => api(`/watchlist/${encodeURIComponent(symbol)}`, { method: watched ? 'DELETE' : 'PUT' }),
    onSettled: () => qc.invalidateQueries({ queryKey: ['watchlist'] }),
  })

  const list = useMemo(
    () => (instruments.data ?? []).filter((i) => `${i.symbol} ${i.displayName}`.toLowerCase().includes(filter.toLowerCase())),
    [instruments.data, filter],
  )
  const precision = inst?.pricePrecision ?? 5
  const analyze = useCreateAnalysis()
  const [analysis, setAnalysis] = useState<Analysis | null>(null)
  const shown = analysis && analysis.symbol === symbol && analysis.timeframe === tf ? analysis : null
  const lines = useMemo<ChartLine[]>(() => {
    if (!shown) return []
    const l: ChartLine[] = []
    // nearest support and resistance zone: dashed edges (one line when the zone is a single price)
    for (const [z, color, name] of [[shown.facts.zones?.support[0], '#34d399', 'Support'], [shown.facts.zones?.resistance[0], '#fb7185', 'Resistance']] as const) {
      if (!z) continue
      l.push({ price: +z.low, color, title: name, dashed: true })
      if (z.high !== z.low) l.push({ price: +z.high, color, title: '', dashed: true })
    }
    // nearest order block of each kind: dotted edges
    for (const type of ['BULLISH', 'BEARISH'] as const) {
      const b = shown.facts.orderBlocks?.find((x) => x.type === type)
      if (!b) continue
      const color = type === 'BULLISH' ? '#a3e635' : '#f472b6'
      l.push({ price: +b.low, color, title: type === 'BULLISH' ? 'OB+' : 'OB−', dotted: true }, { price: +b.high, color, title: '', dotted: true })
    }
    if (shown.status !== 'SETUP') return l
    l.push({ price: +shown.entry!, color: '#38bdf8', title: 'Entry' }, { price: +shown.stopLoss!, color: '#f43f5e', title: 'SL' })
    if (shown.takeProfit1) l.push({ price: +shown.takeProfit1, color: '#10b981', title: 'TP1' })
    if (shown.takeProfit2) l.push({ price: +shown.takeProfit2, color: '#10b981', title: 'TP2' })
    return l
  }, [shown])
  const q = quote.data
  const s = candles.data
  const day = trend(q?.dayChangePct)
  const runAnalysis = () => analyze.mutate({ symbol, timeframe: tf }, { onSuccess: setAnalysis })

  return (
    <div className="grid gap-4 lg:grid-cols-[14.5rem_minmax(0,1fr)] xl:grid-cols-[14.5rem_minmax(0,1fr)_22.5rem]">
      {/* market list */}
      <aside className="card hidden self-start p-3 lg:block">
        <input className="input" placeholder="Search markets" aria-label="Search markets" value={filter} onChange={(e) => setFilter(e.target.value)} />
        <nav aria-label="Markets" className="mt-3 space-y-4">
          {GROUPS.map(([cls, label]) => {
            const items = list.filter((i) => i.assetClass === cls)
            if (items.length === 0) return null
            return (
              <div key={cls}>
                <p className="px-2 pb-1 text-xs font-medium text-slate-500">{label}</p>
                <ul className="text-sm">
                  {items.map((i) => (
                    <li key={i.symbol}>
                      <Link to={`/markets/${i.symbol}`} aria-current={i.symbol === symbol ? 'page' : undefined}
                        className={`block rounded-lg px-2 py-1.5 ${i.symbol === symbol ? 'bg-accent/15 text-white ring-1 ring-accent/40' : 'text-slate-300 hover:bg-edge/60'}`}>
                        <span className="font-medium">{i.symbol}</span>
                        <span className="block truncate text-xs text-slate-500">{i.displayName}</span>
                      </Link>
                    </li>
                  ))}
                </ul>
              </div>
            )
          })}
          {list.length === 0 && <p className="px-2 text-sm text-slate-500">No market matches “{filter}”.</p>}
        </nav>
      </aside>

      {instruments.isSuccess && !inst ? (
        <div className="card p-6 text-slate-300">Unknown instrument. <button className="btn-ghost" onClick={() => navigate('/markets')}>Back</button></div>
      ) : (
        <>
          {/* price header, toolbar, chart */}
          <section className="min-w-0 space-y-3">
            <header className="card flex flex-wrap items-center gap-x-6 gap-y-3 p-5">
              <div>
                <div className="flex items-center gap-3">
                  <h1 className="sr-only text-2xl font-semibold tracking-tight text-white lg:not-sr-only">{symbol}</h1>
                  <select className="input w-auto py-1 text-lg font-semibold lg:hidden" aria-label="Market" value={symbol} onChange={(e) => navigate(`/markets/${e.target.value}`)}>
                    {instruments.data?.map((i) => <option key={i.symbol} value={i.symbol}>{i.symbol}</option>)}
                  </select>
                </div>
                <p className="text-sm text-slate-400">{inst?.displayName}</p>
              </div>

              <div data-testid="quote">
                <p className="font-mono text-3xl font-semibold tracking-tight text-white">{q?.mid ? (+q.mid).toFixed(precision) : '—'}</p>
                <p className="flex flex-wrap items-center gap-x-3 text-sm">
                  {q?.dayChangePct != null && <span className={day.cls}>{day.arrow} {+q.dayChangePct >= 0 ? '+' : ''}{q.dayChangePct}% today</span>}
                  {q?.bid && <span className="font-mono text-slate-400">Bid {(+q.bid).toFixed(precision)} · Ask {(+q.ask!).toFixed(precision)}</span>}
                  {q?.spreadSimulated && <span className="text-xs text-amber-300" title="The data plan gives a last price only. Bid and ask use a fixed simulated spread.">simulated spread</span>}
                </p>
              </div>

              <div className="ml-auto flex items-center gap-2">
                {q && <DataBadge status={q.dataStatus} source={q.source} asOf={q.asOf} />}
                <button className="btn-ghost" onClick={() => toggleWatch.mutate()} disabled={toggleWatch.isPending} aria-pressed={watched}>
                  {watched ? '★ Watching' : '☆ Watch'}
                </button>
                <Link className="btn-ghost" to={`/alerts?symbol=${encodeURIComponent(symbol)}`}>🔔 Set price alert</Link>
              </div>
            </header>

            <div className="flex flex-wrap items-center gap-2 text-sm">
              <div role="group" aria-label="Timeframe" className="flex rounded-lg bg-panel p-1 ring-1 ring-edge">
                {TIMEFRAMES.map((t) => (
                  <button key={t} onClick={() => setTf(t)} aria-pressed={t === tf}
                    className={`rounded-md px-3 py-1 ${t === tf ? 'bg-accent font-medium text-black' : 'text-slate-400 hover:text-slate-200'}`}>{t}</button>
                ))}
              </div>
              <div role="group" aria-label="Indicators" className="flex flex-wrap gap-1.5">
                {(Object.keys(overlays) as (keyof Overlays)[]).map((k) => (
                  <button key={k} aria-pressed={overlays[k]} onClick={() => setOverlays({ ...overlays, [k]: !overlays[k] })}
                    className={`rounded-full px-3 py-1 ring-1 ${overlays[k] ? 'bg-accent/15 text-white ring-accent/50' : 'text-slate-400 ring-edge hover:text-slate-200'}`}>
                    {OVERLAY_LABEL[k]}
                  </button>
                ))}
              </div>
              {/* chart bars can differ from the live quote (e.g. delayed); only then show their own badge */}
              {s && (!q || s.dataStatus !== q.dataStatus || s.source !== q.source) && (
                <span className="ml-auto"><DataBadge status={s.dataStatus} source={s.source} asOf={s.asOf} /></span>
              )}
            </div>

            <div className="card relative p-2">
              {candles.isLoading && <p className="p-6 text-sm text-slate-400">Loading market data…</p>}
              {candles.isError && <p className="p-6 text-sm text-rose-300">Could not load market data.</p>}
              {s && s.candles.length === 0 && (
                <p className="p-6 text-sm text-slate-300" data-testid="unavailable">
                  No market data available for {symbol}. {s.message ? s.message + '.' : ''} Nothing is shown rather than an estimate.
                </p>
              )}
              {s && s.candles.length > 0 && (
                <>
                  {s.dataStatus === 'STALE' && <p className="px-2 pb-2 text-xs text-amber-300">{s.message ?? 'Data may be out of date.'}</p>}
                  {s.dataStatus === 'CLOSED' && <p className="px-2 pb-2 text-xs text-slate-400">Market closed{q?.marketClosedFor ? ` for ${q.marketClosedFor}` : ''}. The chart shows the provider's latest prices, which cannot be traded until it reopens.</p>}
                  <PriceChart candles={s.candles} indicators={indicators.data} precision={precision} overlays={overlays} lines={lines} />
                </>
              )}
            </div>
            <p className="text-xs text-slate-500">
              Latest bar may be incomplete. Indicators are computed server-side from the bars shown. Not financial advice.
            </p>
          </section>

          {/* AI analysis: right column on wide screens, under the chart otherwise */}
          <aside className="@container space-y-3 self-start lg:col-start-2 xl:col-start-auto" aria-label="AI analysis">
            <div className="card space-y-3 p-5">
              <div className="flex items-center justify-between">
                <h2 className="font-medium text-white">AI analysis</h2>
                <span className="rounded-full bg-edge px-2.5 py-0.5 text-xs text-slate-300">{symbol} · {tf}</span>
              </div>
              {!shown && <p className="text-sm text-slate-400">Rules find the setup from the chart; the AI explains it in plain language. Results are educational, not advice.</p>}
              <button className="btn-primary w-full" disabled={analyze.isPending} onClick={runAnalysis}>
                {analyze.isPending ? 'Analysing…' : shown ? `Run again on ${tf}` : `Analyse ${symbol} ${tf}`}
              </button>
              {analyze.isError && (
                <p role="alert" className="text-sm text-rose-300">
                  {analyze.error instanceof ApiError ? analyze.error.message : 'Analysis failed.'}
                </p>
              )}
            </div>
            {shown && <AnalysisPanel a={shown} />}
          </aside>
        </>
      )}
    </div>
  )
}
