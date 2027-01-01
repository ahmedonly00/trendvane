import { useState, type FormEvent } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useLocation } from 'react-router'
import { api, ApiError } from '../api/client'
import { useInstruments, useQuote } from '../api/market'
import {
  useAccount, useOrders, usePositions, useRiskProfile,
  type Order, type OrderTicketPrefill, type OrderType, type Position, type PositionSize, type RiskLimits,
} from '../api/trading'
import { DataBadge } from '../components/DataBadge'
import { Panel, Stat } from '../components/Card'
import { Pager } from '../components/Pager'
import { money, trend } from '../lib/format'
import { FormError } from '../components/FormField'

const LIMIT = { RISK: 'max risk per trade', MAX_LOT: 'max lots', EXPOSURE: 'exposure limit' } as const

const pnlClass = (v: string | null) => (v == null ? 'text-slate-400' : +v >= 0 ? 'text-emerald-300' : 'text-rose-300')

function useInvalidateTrading() {
  const qc = useQueryClient()
  return () => ['account', 'positions', 'orders', 'risk-profile'].forEach((k) => qc.invalidateQueries({ queryKey: [k] }))
}

function OrderTicket({ prefill }: { prefill?: OrderTicketPrefill }) {
  const instruments = useInstruments()
  const [symbol, setSymbol] = useState(prefill?.symbol ?? 'BTCUSD')
  const [side, setSide] = useState<'BUY' | 'SELL'>(prefill?.side ?? 'BUY')
  const [type, setType] = useState<OrderType>('MARKET')
  const [price, setPrice] = useState('')
  const [volume, setVolume] = useState('0.01')
  const [stopLoss, setStopLoss] = useState(prefill?.stopLoss ?? '')
  const [takeProfit, setTakeProfit] = useState(prefill?.takeProfit ?? '')
  // One key per intended order: a retry of the same ticket reuses it, so a network retry never double-fills.
  const [key, setKey] = useState(() => crypto.randomUUID())
  const [result, setResult] = useState<string | null>(null)
  const quote = useQuote(symbol)
  const precision = instruments.data?.find((i) => i.symbol === symbol)?.pricePrecision ?? 5
  const invalidate = useInvalidateTrading()
  const inst = instruments.data?.find((i) => i.symbol === symbol)

  const submit = useMutation({
    mutationFn: () => api<Order>('/trading/orders', {
      method: 'POST',
      headers: { 'Idempotency-Key': key },
      body: {
        symbol, side, type, price: type === 'MARKET' ? null : +price, volume: +volume, stopLoss: +stopLoss,
        takeProfit: takeProfit ? +takeProfit : null,
        analysisId: prefill && prefill.symbol === symbol ? prefill.analysisId : null,
      },
    }),
    onSuccess: (o) => {
      setResult(o.status === 'PENDING'
        ? `${o.side} ${o.type.toLowerCase()} ${o.volume} ${o.symbol} at ${o.price} is waiting. It fills when the ${o.side === 'BUY' ? 'ask' : 'bid'} reaches that price, after the same risk checks.`
        : `Filled ${o.side} ${o.volume} ${o.symbol} at ${o.fillPrice}, commission ${o.commission} USD (simulated).`)
      setKey(crypto.randomUUID())
    },
    // A server answer (e.g. a risk rejection) is final for that key; on a network error the key is kept so a retry can't double-fill.
    onError: (e) => { if (e instanceof ApiError) setKey(crypto.randomUUID()) },
    onSettled: invalidate,
  })
  const size = useMutation({
    mutationFn: () => api<PositionSize>(`/trading/position-size?${new URLSearchParams({ symbol, side, stopLoss, ...(type === 'MARKET' ? {} : { price }) })}`),
    onSuccess: (s) => { if (s.volume) setVolume(s.volume) },
  })
  const edit = <T,>(set: (v: T) => void) => (v: T) => { set(v); setResult(null); submit.reset(); size.reset() }
  const onSubmit = (e: FormEvent) => { e.preventDefault(); setResult(null); submit.mutate() }
  const err = submit.error instanceof ApiError ? submit.error : null
  const isNum = (v: string) => v.trim() !== '' && Number.isFinite(+v)
  const badInput = (stopLoss && !isNum(stopLoss)) || !isNum(volume) || (takeProfit && !isNum(takeProfit)) || (type !== 'MARKET' && price && !isNum(price))
  const market = quote.data?.bid ? (+(side === 'BUY' ? quote.data.ask : quote.data.bid)!).toFixed(precision) : null
  // buy limit and sell stop wait below the market; buy stop and sell limit above it
  const below = (side === 'BUY') === (type === 'LIMIT')

  return (
    <form onSubmit={onSubmit} className="card space-y-3 p-4" aria-label="Order ticket">
      <div className="flex items-center justify-between">
        <h2 className="font-medium text-white">New order</h2>
        {quote.data && <DataBadge status={quote.data.dataStatus} source={quote.data.source} asOf={quote.data.asOf} />}
      </div>
      {prefill && <p className="text-xs text-sky-300">Prefilled from analysis. Review it: the same risk checks apply as for any order.</p>}
      <div className="grid grid-cols-2 gap-3">
        <label className="col-span-2 text-sm">
          <span className="label">Instrument</span>
          <select className="input" value={symbol} onChange={(e) => edit(setSymbol)(e.target.value)}>
            {instruments.data?.map((i) => <option key={i.symbol} value={i.symbol}>{i.symbol}</option>)}
          </select>
        </label>
        <div role="group" aria-label="Side" className="col-span-2 grid grid-cols-2 gap-2">
          {(['BUY', 'SELL'] as const).map((s) => (
            <button type="button" key={s} aria-pressed={side === s} onClick={() => edit(setSide)(s)}
              className={`btn ${side === s ? (s === 'BUY' ? 'bg-emerald-600 text-white' : 'bg-rose-600 text-white') : 'bg-edge text-slate-300'}`}>
              {s} {quote.data?.mid ? (+(s === 'BUY' ? quote.data.ask : quote.data.bid)!).toFixed(precision) : ''}
            </button>
          ))}
        </div>
        <div role="group" aria-label="Order type" className="col-span-2 grid grid-cols-3 gap-2">
          {(['MARKET', 'LIMIT', 'STOP'] as const).map((t) => (
            <button type="button" key={t} aria-pressed={type === t} onClick={() => edit(setType)(t)}
              className={`btn text-xs ${type === t ? 'bg-sky-700 text-white' : 'bg-edge text-slate-300'}`}>
              {t[0] + t.slice(1).toLowerCase()}
            </button>
          ))}
        </div>
        {type !== 'MARKET' && (
          <label className="col-span-2 text-sm"><span className="label">{type === 'LIMIT' ? 'Limit' : 'Stop'} price</span>
            <input className="input" inputMode="decimal" value={price} onChange={(e) => edit(setPrice)(e.target.value)} required
              placeholder={market ? `${below ? 'below' : 'above'} ${market}` : undefined} />
          </label>
        )}
        <label className="text-sm"><span className="label">Volume (lots)</span>
          <input className="input" inputMode="decimal" value={volume} onChange={(e) => edit(setVolume)(e.target.value)} required />
        </label>
        <label className="text-sm"><span className="label">Stop loss</span>
          <input className="input" inputMode="decimal" value={stopLoss} onChange={(e) => edit(setStopLoss)(e.target.value)} required
            placeholder={quote.data?.bid ? `${side === 'BUY' ? 'below' : 'above'} ${(+(side === 'BUY' ? quote.data.ask : quote.data.bid)!).toFixed(precision)}` : undefined} />
        </label>
        <label className="col-span-2 text-sm"><span className="label">Take profit (optional)</span>
          <input className="input" inputMode="decimal" value={takeProfit} onChange={(e) => edit(setTakeProfit)(e.target.value)} />
        </label>
      </div>
      <div className="flex flex-wrap items-center gap-2 text-xs">
        <button type="button" className="btn-ghost text-xs" disabled={!isNum(stopLoss) || size.isPending} onClick={() => size.mutate()}>
          Size for my max risk
        </button>
        {size.data && (size.data.volume
          ? <span className="text-slate-300">
              {size.data.volume} lots risks {size.data.riskUsd} of {size.data.maxRiskUsd} USD allowed
              {size.data.limitedBy !== 'RISK' && ` (capped by your ${size.data.limitedBy === 'MAX_LOT' ? 'max lots' : 'exposure limit'})`}
            </span>
          : <span className="text-amber-300">Even the minimum lot breaks your {LIMIT[size.data.limitedBy]}: change the limit or move the stop.</span>)}
        {size.error instanceof ApiError && <span className="text-rose-300">{size.error.message}</span>}
      </div>
      {inst && (
        <p className="text-xs text-slate-500">
          Lot = {inst.symbol === 'BTCUSD' || inst.symbol === 'ETHUSD' ? '1 coin' : 'standard contract'}. Stop loss is required.
          Commission, charged at the fill: {inst.assetClass === 'CRYPTO' ? '0.1% of the value' : inst.assetClass === 'INDEX' ? 'none' : '7 USD a lot'}.
          {type === 'STOP' && ' A stop fills at the market once reached, which after a jump can be worse than its price.'}
          {type === 'LIMIT' && ' A limit never fills worse than its price.'}
        </p>
      )}
      {quote.data?.marketReopensAt && (
        <p role="status" className="text-xs text-slate-300">
          The {symbol} market is closed for {quote.data.marketClosedFor ?? 'now'}. It reopens {new Date(quote.data.marketReopensAt).toLocaleString(undefined, { weekday: 'long', hour: '2-digit', minute: '2-digit' })} your time.
        </p>
      )}
      {quote.data?.spreadSimulated && <p className="text-xs text-amber-300">Spread is simulated: the data plan gives a last price only, so fills use that price ± a fixed spread.</p>}
      {badInput && <p className="text-xs text-amber-300">Volume, stop loss and take profit must be numbers, e.g. 0.05 or 44000.50.</p>}
      {err && <FormError message={err.message} />}
      {result && <p role="status" className="text-sm text-emerald-300">{result}</p>}
      <button className="btn-primary w-full" disabled={submit.isPending || !!badInput || quote.data?.dataStatus !== 'LIVE'}>
        {quote.data?.dataStatus === 'CLOSED' ? 'Market closed' : quote.data && quote.data.dataStatus !== 'LIVE' ? 'No live price' : submit.isPending ? 'Placing…' : `Place simulated ${side}${type === 'MARKET' ? '' : ' ' + type}`}
      </button>
    </form>
  )
}

function OrderRow({ o }: { o: Order }) {
  const invalidate = useInvalidateTrading()
  const cancel = useMutation({ mutationFn: () => api<Order>(`/trading/orders/${o.id}/cancel`, { method: 'POST' }), onSettled: invalidate })
  return (
    <li className="flex flex-wrap items-center gap-3 px-5 py-2.5">
      <span className="text-slate-500">{new Date(o.createdAt).toLocaleString()}</span>
      <span className="text-white">{o.side} {o.type === 'MARKET' ? '' : `${o.type.toLowerCase()} `}{o.volume} {o.symbol}{o.price ? ` @ ${o.price}` : ''}</span>
      {o.status === 'FILLED' && <span className="text-emerald-300">filled @ {o.fillPrice}</span>}
      {o.status === 'PENDING' && <span className="text-sky-300">waiting</span>}
      {o.status === 'CANCELLED' && <span className="text-slate-400">cancelled{o.rejectDetail ? `: ${o.rejectDetail}` : ''}</span>}
      {(o.status === 'RISK_REJECTED' || o.status === 'FAILED') && <span className="text-rose-300">rejected{o.rejectDetail ? `: ${o.rejectDetail}` : ''}</span>}
      {o.source === 'ANALYSIS' && <span className="text-xs text-sky-300">from analysis</span>}
      {o.status === 'PENDING' && (
        <button className="btn-ghost ml-auto text-xs" disabled={cancel.isPending} onClick={() => cancel.mutate()}>Cancel</button>
      )}
      {cancel.error instanceof ApiError && <span role="alert" className="text-xs text-rose-300">{cancel.error.message}</span>}
    </li>
  )
}

function PositionsTable({ rows, open, loading }: { rows?: Position[]; open: boolean; loading?: boolean }) {
  const invalidate = useInvalidateTrading()
  const close = useMutation({
    mutationFn: (id: string) => api<Position>(`/trading/positions/${id}/close`, { method: 'POST' }),
    onSettled: invalidate,
  })
  if (loading) return <p className="px-5 py-6 text-sm text-slate-400">Loading…</p>
  if (!rows) return <p role="alert" className="px-5 py-6 text-sm text-rose-300">Could not load positions.</p>
  if (rows.length === 0) return <p className="px-5 py-6 text-sm text-slate-400">{open ? 'No open positions.' : 'No closed positions yet.'}</p>
  return (
    <div className="overflow-x-auto">
      <table className="w-full min-w-[36rem] whitespace-nowrap text-sm [&_td]:pr-3 [&_th]:pr-3">
        <thead className="text-left text-xs text-slate-500">
          <tr>
            <th className="px-3 py-2">Symbol</th><th>Side</th><th>Lots</th><th>Entry</th><th>SL</th><th>TP</th>
            {open ? <><th>Price</th><th>P&amp;L (USD)</th><th>Comm.</th><th /></> : <><th>Close</th><th>Reason</th><th>P&amp;L (USD)</th><th>Comm.</th></>}
          </tr>
        </thead>
        <tbody className="divide-y divide-edge font-mono">
          {rows.map((p) => (
            <tr key={p.id}>
              <td className="px-3 py-2 font-sans text-white">{p.symbol}</td>
              <td className={p.side === 'BUY' ? 'text-emerald-300' : 'text-rose-300'}>{p.side}</td>
              <td>{p.volume}</td><td>{p.entryPrice}</td><td>{p.stopLoss}</td><td>{p.takeProfit ?? '—'}</td>
              {open ? (
                <>
                  <td>{p.priceStale ? <span className="font-sans text-xs text-amber-300">price stale</span> : p.currentPrice}</td>
                  <td className={pnlClass(p.unrealisedPnl)}>{p.unrealisedPnl ?? '—'}</td>
                  <td className="text-slate-400">{p.commission}</td>
                  <td className="px-2 text-right font-sans">
                    <button className="btn-ghost text-xs" disabled={close.isPending || p.priceStale} onClick={() => close.mutate(p.id)}>Close</button>
                  </td>
                </>
              ) : (
                <><td>{p.closePrice}</td><td className="font-sans text-xs text-slate-400">{p.closeReason}</td>
                  <td className={pnlClass(p.realisedPnl)}>{p.realisedPnl}</td><td className="text-slate-400">{p.commission}</td></>
              )}
            </tr>
          ))}
        </tbody>
      </table>
      {close.error instanceof ApiError && <p role="alert" className="px-3 py-2 text-sm text-rose-300">{close.error.message}</p>}
    </div>
  )
}

function RiskPanel() {
  const profile = useRiskProfile()
  const account = useAccount()
  const invalidate = useInvalidateTrading()
  const [draft, setDraft] = useState<RiskLimits | null>(null)
  const limits = draft ?? profile.data
  const save = useMutation({
    mutationFn: (l: RiskLimits) => api<RiskLimits>('/trading/risk-profile', { method: 'PUT', body: l }),
    onSuccess: () => setDraft(null),
    onSettled: invalidate,
  })
  const kill = useMutation({
    mutationFn: (enabled: boolean) => api<{ closed: number; notClosed: string[] }>('/trading/kill-switch', {
      method: 'POST', body: { enabled, closePositions: enabled },
    }),
    onSettled: invalidate,
  })
  if (!limits) return null
  const field = (k: keyof RiskLimits, label: string) => (
    <label className="text-sm" key={k}>
      <span className="label">{label}</span>
      <input className="input" inputMode="decimal" value={String(limits[k])}
        onChange={(e) => setDraft({ ...limits, [k]: e.target.value as unknown as number })} />
    </label>
  )
  const on = !!account.data?.killSwitch
  return (
    <section className="card space-y-3 p-4">
      <h2 className="font-medium text-white">Risk controls</h2>
      <div className={`flex items-center justify-between rounded-md p-3 ${on ? 'bg-rose-950/60 ring-1 ring-rose-700' : 'bg-edge/40'}`}>
        <div>
          <p className="text-sm text-white">Kill switch {on ? 'ON' : 'off'}</p>
          <p className="text-xs text-slate-400">{on ? 'New orders are blocked.' : 'Turning it on closes all positions, cancels waiting orders and blocks new orders.'}</p>
        </div>
        <button className={on ? 'btn-ghost text-sm' : 'btn bg-rose-600 text-sm text-white hover:bg-rose-500'} disabled={kill.isPending}
          onClick={() => kill.mutate(!on)}>{on ? 'Turn off' : 'Stop everything'}</button>
      </div>
      {kill.error instanceof ApiError && <FormError message={kill.error.message} />}
      {kill.data && kill.data.notClosed.length > 0 && (
        <p role="alert" className="text-sm text-amber-300">{kill.data.notClosed.length} position(s) are still open: no fresh price, or their market is closed.</p>
      )}
      <form className="grid grid-cols-2 gap-3" onSubmit={(e) => { e.preventDefault(); save.mutate(limits) }}>
        {field('maxRiskPctPerTrade', 'Max risk per trade (%)')}
        {field('maxDailyLossPct', 'Max daily loss (%)')}
        {field('maxOpenPositions', 'Max open positions')}
        {field('maxLot', 'Max lots per order')}
        {field('maxExposurePctPerInstrument', 'Max exposure per instrument (%)')}
        <div className="flex items-end"><button className="btn-ghost w-full text-sm" disabled={!draft || save.isPending}>Save limits</button></div>
      </form>
      {save.error instanceof ApiError && <FormError message={save.error.message} />}
    </section>
  )
}

function ResetAccount({ startingBalance, currency = 'USD' }: { startingBalance?: string; currency?: string }) {
  const invalidate = useInvalidateTrading()
  const [confirming, setConfirming] = useState(false)
  const reset = useMutation({
    mutationFn: () => api('/trading/account/reset', { method: 'POST' }),
    onSettled: invalidate,
  })
  return (
    <div className="flex flex-wrap items-center justify-end gap-3 text-sm">
      {reset.isSuccess && <span role="status" className="text-emerald-300">New paper account started.</span>}
      {reset.error instanceof ApiError && <span role="alert" className="text-rose-300">{reset.error.message}</span>}
      {confirming ? (
        <div role="group" aria-label="Confirm reset" className="flex flex-wrap items-center gap-2 rounded-lg bg-edge/60 px-3 py-2">
          <span className="text-slate-200">
            Start over with {startingBalance ? money(startingBalance, currency) : 'a fresh balance'}? Closed positions are cleared; your order log is kept.
          </span>
          <button className="btn bg-rose-600 text-xs text-white hover:bg-rose-500" onClick={() => { setConfirming(false); reset.mutate() }}>Yes, reset</button>
          {/* focus moves here so keyboard users are not dropped when the Reset button disappears; Cancel is the safe default */}
          <button className="btn-ghost text-xs" autoFocus onClick={() => setConfirming(false)}>Cancel</button>
        </div>
      ) : (
        <button className="btn-ghost text-xs" disabled={reset.isPending} onClick={() => { reset.reset(); setConfirming(true) }}>Reset paper account</button>
      )}
    </div>
  )
}

export function TradingPage() {
  const prefill = useLocation().state as OrderTicketPrefill | undefined
  const account = useAccount()
  const [openPage, setOpenPage] = useState(0)
  const [closedPage, setClosedPage] = useState(0)
  const [ordersPage, setOrdersPage] = useState(0)
  const open = usePositions('OPEN', openPage)
  const closed = usePositions('CLOSED', closedPage)
  const orders = useOrders(ordersPage)
  const a = account.data
  const pnl = trend(a?.unrealisedPnl)
  return (
    <div className="space-y-4">
      <div role="note" className="rounded-md bg-amber-500/15 px-4 py-2 text-center text-sm font-medium tracking-wide text-amber-200 ring-1 ring-amber-500/40">
        SIMULATED ACCOUNT · paper trading with virtual funds · no real orders are sent
      </div>
      {a?.tradingHalted && <p role="alert" className="rounded-md bg-rose-950 px-4 py-2 text-sm text-rose-200">Trading is halted platform-wide by an administrator.</p>}
      {a && a.status !== 'ACTIVE' && <p role="alert" className="rounded-md bg-rose-950 px-4 py-2 text-sm text-rose-200">Account is {a.status}: a ledger check failed. Orders are blocked until it is reviewed.</p>}
      <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <Stat hero label="Equity" value={a?.equity ? money(a.equity, a.currency) : a?.priceStale ? 'price stale' : '—'}
          sub={a ? `Balance ${money(a.balance, a.currency)}` : undefined} />
        <Stat label="Unrealised P&L"
          value={a?.unrealisedPnl != null ? <span className={pnl.cls}>{pnl.arrow} {money(a.unrealisedPnl, a.currency, true)}</span> : '—'}
          sub="On open positions" />
        <Stat label="Starting balance" value={a ? money(a.startingBalance, a.currency) : '—'} sub="Virtual funds" />
        <Stat label="Open positions" value={a ? a.openPositions : '—'} />
      </div>
      <ResetAccount startingBalance={a?.startingBalance} currency={a?.currency} />
      {/* phones: ticket, then positions, then risk controls; desktop: ticket and risk on the left, positions on the right */}
      <div className="grid gap-4 lg:grid-cols-[22.5rem_1fr] lg:grid-rows-[auto_1fr]">
        <div className="lg:col-start-1"><OrderTicket key={prefill?.analysisId ?? 'manual'} prefill={prefill} /></div>
        <div className="min-w-0 space-y-4 lg:col-start-2 lg:row-span-2 lg:row-start-1">
          <Panel title="Open positions">
            <PositionsTable rows={open.data?.items} loading={open.isLoading} open />
            <Pager data={open.data} onPage={setOpenPage} label="Open positions" />
          </Panel>
          <Panel title="Closed positions">
            <PositionsTable rows={closed.data?.items} loading={closed.isLoading} open={false} />
            <Pager data={closed.data} onPage={setClosedPage} label="Closed positions" />
          </Panel>
          <Panel title="Order log">
            <ul className="divide-y divide-edge text-sm" data-testid="order-log">
              {orders.data?.items.map((o) => <OrderRow key={o.id} o={o} />)}
              {orders.isLoading && <li className="px-5 py-6 text-slate-400">Loading…</li>}
              {orders.data?.total === 0 && <li className="px-5 py-6 text-slate-400">No orders yet.</li>}
            </ul>
            <Pager data={orders.data} onPage={setOrdersPage} label="Order log" />
          </Panel>
        </div>
        <div className="self-start lg:col-start-1"><RiskPanel /></div>
      </div>
    </div>
  )
}
