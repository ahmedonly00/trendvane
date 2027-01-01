import { useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import { ApiError } from '../api/client'
import { useInstruments } from '../api/market'
import {
  OPERANDS, OPS, STRATEGY_TIMEFRAMES, useBacktest, useBacktestMutations, useBacktests, useStrategies,
  type Backtest, type Condition, type StrategyDefinition,
} from '../api/backtest'
import { Panel, Stat } from '../components/Card'
import { EquityChart } from '../components/EquityChart'
import { Pager } from '../components/Pager'

const EXAMPLES: Record<string, { name: string; definition: StrategyDefinition }> = {
  'EMA 20/50 cross': {
    name: 'EMA 20/50 cross',
    definition: {
      timeframe: 'H1',
      entryLong: [{ left: 'ema20', op: 'crossesAbove', right: 'ema50' }],
      entryShort: [{ left: 'ema20', op: 'crossesBelow', right: 'ema50' }],
      stopLoss: { atrMultiple: 1.5 }, takeProfit: { rMultiple: 2 }, riskPct: 1,
    },
  },
  'RSI mean reversion': {
    name: 'RSI mean reversion',
    definition: {
      timeframe: 'H4',
      entryLong: [{ left: 'rsi14', op: 'lt', right: '30' }],
      entryShort: [{ left: 'rsi14', op: 'gt', right: '70' }],
      stopLoss: { atrMultiple: 2 }, takeProfit: { rMultiple: 1.5 }, riskPct: 0.5,
    },
  },
}
const isNumber = (v: string) => /^-?\d+(\.\d+)?$/.test(v)
const errorsOf = (e: unknown): string[] =>
  e instanceof ApiError ? ((e.details.errors as string[] | undefined) ?? [e.message]) : e ? ['Something went wrong.'] : []

function ConditionRow({ c, onChange, onRemove }: { c: Condition; onChange: (c: Condition) => void; onRemove: () => void }) {
  const numeric = isNumber(c.right)
  return (
    <div className="flex flex-wrap items-center gap-2" data-testid="condition">
      <select className="input w-auto" aria-label="Left operand" value={c.left} onChange={(e) => onChange({ ...c, left: e.target.value })}>
        {OPERANDS.map((o) => <option key={o}>{o}</option>)}
      </select>
      <select className="input w-auto" aria-label="Comparison" value={c.op} onChange={(e) => onChange({ ...c, op: e.target.value })}>
        {OPS.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
      </select>
      <select className="input w-auto" aria-label="Right operand" value={numeric ? 'number' : c.right}
        onChange={(e) => onChange({ ...c, right: e.target.value === 'number' ? '50' : e.target.value })}>
        {OPERANDS.map((o) => <option key={o}>{o}</option>)}
        <option value="number">a number…</option>
      </select>
      {numeric && <input className="input w-24" inputMode="decimal" aria-label="Number" value={c.right}
        onChange={(e) => onChange({ ...c, right: e.target.value })} />}
      <button type="button" className="btn-ghost px-2 text-xs" aria-label="Remove condition" onClick={onRemove}>✕</button>
    </div>
  )
}

function Conditions({ title, rows, onChange }: { title: string; rows: Condition[]; onChange: (rows: Condition[]) => void }) {
  return (
    <fieldset className="space-y-2">
      <legend className="label">{title} <span className="text-slate-500">(all must hold on a bar's close)</span></legend>
      {rows.map((c, i) => (
        <ConditionRow key={i} c={c} onChange={(n) => onChange(rows.map((r, j) => (j === i ? n : r)))}
          onRemove={() => onChange(rows.filter((_, j) => j !== i))} />
      ))}
      {rows.length < 5 && (
        <button type="button" className="btn-ghost text-xs" onClick={() => onChange([...rows, { left: 'close', op: 'gt', right: 'ema200' }])}>
          + Add condition
        </button>
      )}
    </fieldset>
  )
}

function StrategyForm({ onSaved }: { onSaved: (id: string) => void }) {
  const [name, setName] = useState(EXAMPLES['EMA 20/50 cross'].name)
  const [d, setD] = useState<StrategyDefinition>(EXAMPLES['EMA 20/50 cross'].definition)
  const { validate, save } = useBacktestMutations()
  const reset = () => { validate.reset(); save.reset() }
  const set = (p: Partial<StrategyDefinition>) => { setD({ ...d, ...p }); reset() }
  const errors = [...(validate.data?.errors ?? []), ...errorsOf(save.error)]
  return (
    <Panel title="Strategy">
      <form className="space-y-4 p-5" aria-label="Strategy" onSubmit={(e) => {
        e.preventDefault()
        save.mutate({ name, definition: d }, { onSuccess: (s) => onSaved(s.id) })
      }}>
        <div className="flex flex-wrap gap-2 text-xs">
          <span className="self-center text-slate-400">Start from:</span>
          {Object.keys(EXAMPLES).map((k) => (
            <button type="button" key={k} className="btn-ghost text-xs" onClick={() => { setName(EXAMPLES[k].name); setD(EXAMPLES[k].definition); reset() }}>{k}</button>
          ))}
        </div>
        <div className="grid grid-cols-2 gap-3">
          <label className="text-sm"><span className="label">Name</span>
            <input className="input" value={name} maxLength={80} required onChange={(e) => { setName(e.target.value); reset() }} />
          </label>
          <label className="text-sm"><span className="label">Timeframe</span>
            <select className="input" value={d.timeframe} onChange={(e) => set({ timeframe: e.target.value })}>
              {STRATEGY_TIMEFRAMES.map((t) => <option key={t}>{t}</option>)}
            </select>
          </label>
        </div>
        <Conditions title="Buy when" rows={d.entryLong} onChange={(entryLong) => set({ entryLong })} />
        <Conditions title="Sell when" rows={d.entryShort} onChange={(entryShort) => set({ entryShort })} />
        <div className="grid grid-cols-3 gap-3">
          <label className="text-sm"><span className="label">Stop (× ATR 14)</span>
            <input className="input" inputMode="decimal" value={d.stopLoss.atrMultiple}
              onChange={(e) => set({ stopLoss: { atrMultiple: e.target.value as unknown as number } })} />
          </label>
          <label className="text-sm"><span className="label">Target (× risk)</span>
            <input className="input" inputMode="decimal" placeholder="none" value={d.takeProfit?.rMultiple ?? ''}
              onChange={(e) => set({ takeProfit: e.target.value ? { rMultiple: e.target.value as unknown as number } : null })} />
          </label>
          <label className="text-sm"><span className="label">Risk per trade (%)</span>
            <input className="input" inputMode="decimal" value={d.riskPct} onChange={(e) => set({ riskPct: e.target.value as unknown as number })} />
          </label>
        </div>
        {errors.length > 0 && (
          <ul role="alert" className="list-disc space-y-1 rounded-md border border-red-900 bg-red-950/50 py-2 pl-8 pr-3 text-sm text-red-300">
            {errors.map((e) => <li key={e}>{e}</li>)}
          </ul>
        )}
        {validate.data?.valid && !save.isSuccess && <p role="status" className="text-sm text-emerald-300">The strategy is valid.</p>}
        {save.isSuccess && <p role="status" className="text-sm text-emerald-300">Saved. It is selected for the next run.</p>}
        <div className="flex gap-2">
          <button type="button" className="btn-ghost text-sm" disabled={validate.isPending} onClick={() => validate.mutate(d)}>Check</button>
          <button className="btn-primary text-sm" disabled={save.isPending}>{save.isPending ? 'Saving…' : 'Save strategy'}</button>
        </div>
      </form>
    </Panel>
  )
}

function RunPanel({ strategyId, setStrategyId }: { strategyId: string; setStrategyId: (id: string) => void }) {
  const strategies = useStrategies()
  const instruments = useInstruments()
  const { run, remove } = useBacktestMutations()
  const navigate = useNavigate()
  const [symbol, setSymbol] = useState('BTCUSD')
  const [bars, setBars] = useState('2000')
  const [custom, setCustom] = useState(false)
  const [costs, setCosts] = useState({ spread: '', slippage: '', commissionPerLot: '' })
  const list = strategies.data?.items ?? []
  const current = list.find((s) => s.id === strategyId) ?? list[0]
  return (
    <Panel title="Run a backtest">
      <form className="space-y-4 p-5" aria-label="Run backtest" onSubmit={(e) => {
        e.preventDefault()
        if (!current) return
        run.mutate({
          strategyId: current.id, symbol, bars: Number(bars),
          costs: custom ? { spread: Number(costs.spread), slippage: Number(costs.slippage), commissionPerLot: Number(costs.commissionPerLot) } : null,
        }, { onSuccess: (b) => navigate(`/backtests/${b.id}`) })
      }}>
        {list.length === 0 && <p className="text-sm text-slate-400">Save a strategy first.</p>}
        {current && (
          <div className="grid gap-3 sm:grid-cols-3">
            <label className="text-sm"><span className="label">Strategy</span>
              <select className="input" value={current.id} onChange={(e) => setStrategyId(e.target.value)}>
                {list.map((s) => <option key={s.id} value={s.id}>{s.name} ({s.definition.timeframe})</option>)}
              </select>
            </label>
            <label className="text-sm"><span className="label">Instrument</span>
              <select className="input" value={symbol} onChange={(e) => setSymbol(e.target.value)}>
                {instruments.data?.map((i) => <option key={i.symbol}>{i.symbol}</option>)}
              </select>
            </label>
            <label className="text-sm"><span className="label">Bars (300 to 5000)</span>
              <input className="input" inputMode="numeric" value={bars} onChange={(e) => setBars(e.target.value)} />
            </label>
          </div>
        )}
        <label className="flex items-center gap-2 text-sm text-slate-300">
          <input type="checkbox" checked={custom} onChange={(e) => setCustom(e.target.checked)} />
          Set costs myself (otherwise: typical spread, slippage and commission for the market)
        </label>
        {custom && (
          <div className="grid grid-cols-3 gap-3">
            {(['spread', 'slippage', 'commissionPerLot'] as const).map((k) => (
              <label key={k} className="text-sm"><span className="label">{k === 'commissionPerLot' ? 'Commission per lot (USD)' : `${k[0].toUpperCase()}${k.slice(1)} (price)`}</span>
                <input className="input" inputMode="decimal" required value={costs[k]} onChange={(e) => setCosts({ ...costs, [k]: e.target.value })} />
              </label>
            ))}
          </div>
        )}
        {run.error && <p role="alert" className="text-sm text-rose-300">{errorsOf(run.error).join(' ')}</p>}
        <div className="flex flex-wrap items-center gap-2">
          <button className="btn-primary text-sm" disabled={!current || run.isPending}>{run.isPending ? 'Running…' : 'Run backtest'}</button>
          {current && (
            <button type="button" className="btn-ghost text-xs" disabled={remove.isPending}
              onClick={() => { if (window.confirm(`Delete "${current.name}"? Its past backtests are kept.`)) remove.mutate(current.id) }}>
              Delete this strategy
            </button>
          )}
        </div>
      </form>
    </Panel>
  )
}

const signed = (v: string) => (Number(v) > 0 ? `+${v}` : v)
const tone = (v: string | null) => (v == null ? '' : Number(v) > 0 ? 'text-emerald-300' : Number(v) < 0 ? 'text-rose-300' : '')

function Result({ b }: { b: Backtest }) {
  const m = b.metrics
  const [page, setPage] = useState(0)
  const trades = [...b.trades].reverse() // newest first
  const shown = trades.slice(page * 20, page * 20 + 20)
  return (
    <section className="space-y-4" aria-label="Backtest result" data-testid="backtest-result">
      <div>
        <h2 className="text-lg font-semibold text-white">{b.strategyName} · {b.symbol} {b.timeframe}</h2>
        <p className="text-xs text-slate-400">
          {m.bars.toLocaleString()} bars{m.from && m.to ? ` from ${new Date(m.from).toLocaleDateString()} to ${new Date(m.to).toLocaleDateString()}` : ''} ·
          data {b.dataSource} · spread {b.costs.spread}, slippage {b.costs.slippage}, commission {b.costs.commissionPerLot} USD per lot ·
          simulated, starting from {m.startingBalance} USD
        </p>
      </div>
      {m.warnings.length > 0 && (
        <ul className="space-y-1 rounded-md bg-amber-500/10 px-4 py-2 text-sm text-amber-200 ring-1 ring-amber-500/30">
          {m.warnings.map((w) => <li key={w}>{w}</li>)}
        </ul>
      )}
      <div className="grid grid-cols-2 gap-3 xl:grid-cols-4">
        <Stat label="Net P&L (USD)" value={<span className={tone(m.netPnl)}>{signed(m.netPnl)}</span>} sub={`${signed(m.returnPct)}% return`} />
        <Stat label="Trades" value={m.trades} sub={`${m.wins} won · ${m.losses} lost`} />
        <Stat label="Win rate" value={m.winRatePct == null ? '—' : `${m.winRatePct}%`} sub={`Profit factor ${m.profitFactor ?? '—'}`} />
        <Stat label="Max drawdown" value={`${m.maxDrawdownPct}%`} sub={`Expectancy ${m.expectancyR ?? '—'} R · commission ${m.commission}`} />
      </div>
      <Panel title="Equity (balance after each trade)"><div className="p-3"><EquityChart points={b.equity} /></div></Panel>
      <Panel title={`Trades (${m.trades})`}>
        <div className="overflow-x-auto">
          <table className="w-full min-w-[44rem] whitespace-nowrap text-sm [&_td]:pr-3 [&_th]:pr-3">
            <thead className="text-left text-xs text-slate-500">
              <tr><th className="px-4 py-2">Side</th><th>Entry</th><th>Price</th><th>Exit</th><th>Price</th><th>Reason</th><th>Lots</th><th>P&amp;L</th><th>R</th></tr>
            </thead>
            <tbody className="divide-y divide-edge font-mono">
              {shown.map((t, i) => (
                <tr key={`${t.entryTime}-${i}`}>
                  <td className={`px-4 py-2 font-sans ${t.side === 'BUY' ? 'text-emerald-300' : 'text-rose-300'}`}>{t.side}</td>
                  <td className="font-sans text-slate-400">{new Date(t.entryTime).toLocaleString()}</td><td>{t.entryPrice}</td>
                  <td className="font-sans text-slate-400">{new Date(t.exitTime).toLocaleString()}</td><td>{t.exitPrice}</td>
                  <td className="font-sans text-xs text-slate-400">{t.exitReason.replace(/_/g, ' ').toLowerCase()}</td>
                  <td>{t.volume}</td><td className={tone(t.pnl)}>{signed(t.pnl)}</td><td>{t.rMultiple}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        <Pager data={{ total: trades.length, page, size: 20, items: shown }} onPage={setPage} label="Trades" />
      </Panel>
    </section>
  )
}

function History() {
  const [page, setPage] = useState(0)
  const list = useBacktests(page)
  if (!list.data || list.data.total === 0) return null
  return (
    <Panel title="Past backtests">
      <ul className="divide-y divide-edge text-sm">
        {list.data.items.map((b) => (
          <li key={b.id}>
            <Link to={`/backtests/${b.id}`} className="flex flex-wrap items-center gap-3 px-5 py-2.5 hover:bg-edge/40">
              <span className="font-medium text-white">{b.strategyName}</span>
              <span className="text-slate-400">{b.symbol} {b.timeframe}</span>
              <span className={tone(b.metrics.netPnl)}>{signed(b.metrics.netPnl)} USD</span>
              <span className="text-slate-500">{b.metrics.trades} trades</span>
              <span className="ml-auto text-xs text-slate-500">{new Date(b.createdAt).toLocaleString()}</span>
            </Link>
          </li>
        ))}
      </ul>
      <Pager data={list.data} onPage={setPage} label="Past backtests" />
    </Panel>
  )
}

export function BacktestsPage() {
  const { id } = useParams()
  const [strategyId, setStrategyId] = useState('')
  const stored = useBacktest(id)
  return (
    <div className="space-y-4">
      <div>
        <h1 className="text-2xl font-semibold tracking-tight text-white">Backtests</h1>
        <p className="text-sm text-slate-400">Replay a rule strategy on past candles. Simplified fills; past results do not predict future results.</p>
      </div>
      <div className="grid gap-4 xl:grid-cols-[34rem_1fr]">
        <div className="min-w-0"><StrategyForm onSaved={setStrategyId} /></div>
        <div className="min-w-0 space-y-4">
          <RunPanel strategyId={strategyId} setStrategyId={setStrategyId} />
          {id && stored.isLoading && <p className="text-sm text-slate-400">Loading…</p>}
          {id && stored.isError && <p role="alert" className="text-sm text-rose-300">Backtest not found.</p>}
          {stored.data && <Result b={stored.data} />}
          <History />
        </div>
      </div>
    </div>
  )
}
