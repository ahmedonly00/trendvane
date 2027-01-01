import { useState, type FormEvent } from 'react'
import { Link, useSearchParams } from 'react-router'
import { useAlertMutations, useAlerts, type PriceAlert } from '../api/alerts'
import { ApiError } from '../api/client'
import { useInstruments, useQuote } from '../api/market'
import { Panel } from '../components/Card'
import { DataBadge } from '../components/DataBadge'
import { Pager } from '../components/Pager'

function CreateAlert() {
  const [params] = useSearchParams()
  const instruments = useInstruments()
  const [symbol, setSymbol] = useState(params.get('symbol') ?? 'BTCUSD')
  const [direction, setDirection] = useState<'ABOVE' | 'BELOW'>('ABOVE')
  const [price, setPrice] = useState('')
  const [note, setNote] = useState('')
  const quote = useQuote(symbol)
  const { create } = useAlertMutations()
  const precision = instruments.data?.find((i) => i.symbol === symbol)?.pricePrecision ?? 5
  const mid = quote.data?.mid ? (+quote.data.mid).toFixed(precision) : null

  const submit = (e: FormEvent) => {
    e.preventDefault()
    create.mutate({ symbol, direction, price: Number(price), note }, { onSuccess: () => { setPrice(''); setNote('') } })
  }
  return (
    <Panel title="New price alert">
      <form className="space-y-4 p-5" aria-label="New price alert" onSubmit={submit}>
        <div className="grid grid-cols-2 gap-3">
          <label className="text-sm"><span className="label">Instrument</span>
            <select className="input" value={symbol} onChange={(e) => { setSymbol(e.target.value); setPrice(''); create.reset() }}>
              {instruments.data?.map((i) => <option key={i.symbol}>{i.symbol}</option>)}
            </select>
          </label>
          <div className="text-sm">
            <span className="label">Price now</span>
            <p className="flex items-center gap-2 py-2 font-mono text-white">
              {mid ?? '—'} {quote.data && <DataBadge status={quote.data.dataStatus} source={quote.data.source} asOf={quote.data.asOf} />}
            </p>
          </div>
        </div>
        <div className="grid grid-cols-2 gap-3">
          <div role="group" aria-label="When the price" className="grid grid-cols-2 gap-2 self-end">
            {(['ABOVE', 'BELOW'] as const).map((d) => (
              <button type="button" key={d} aria-pressed={direction === d} onClick={() => { setDirection(d); create.reset() }}
                className={`btn text-sm ${direction === d ? 'bg-accent text-white' : 'bg-edge text-slate-300'}`}>
                {d === 'ABOVE' ? 'Rises to' : 'Falls to'}
              </button>
            ))}
          </div>
          <label className="text-sm"><span className="label">Price</span>
            <input className="input" inputMode="decimal" required placeholder={mid ?? ''} value={price}
              onChange={(e) => { setPrice(e.target.value); create.reset() }} />
          </label>
        </div>
        <label className="block text-sm"><span className="label">Note (optional)</span>
          <input className="input" maxLength={140} value={note} onChange={(e) => setNote(e.target.value)} placeholder="e.g. breakout above resistance" />
        </label>
        {create.error && <p role="alert" className="text-sm text-rose-300">{create.error instanceof ApiError ? create.error.message : 'Could not create the alert.'}</p>}
        {create.isSuccess && <p role="status" className="text-sm text-emerald-300">Alert set. You will be notified in the app (🔔) when it is reached.</p>}
        <p className="text-xs text-slate-500">Checked every 30 seconds against live prices while the market is open. Each alert fires once.</p>
        <button className="btn-primary text-sm" disabled={create.isPending}>{create.isPending ? 'Setting…' : 'Set alert'}</button>
      </form>
    </Panel>
  )
}

function AlertList({ status }: { status: 'ACTIVE' | 'HISTORY' }) {
  const [page, setPage] = useState(0)
  const list = useAlerts(status, page)
  const { cancel } = useAlertMutations()
  const rows = list.data?.items ?? []
  const label = (a: PriceAlert) => `${a.direction === 'ABOVE' ? 'rises to' : 'falls to'} ${a.price}`
  return (
    <Panel title={status === 'ACTIVE' ? `Active alerts (${list.data?.total ?? 0})` : 'History'}>
      <ul className="divide-y divide-edge text-sm" data-testid={status === 'ACTIVE' ? 'active-alerts' : 'alert-history'}>
        {list.data?.total === 0 && <li className="px-5 py-6 text-slate-400">{status === 'ACTIVE' ? 'No active alerts.' : 'No triggered or cancelled alerts yet.'}</li>}
        {rows.map((a) => (
          <li key={a.id} className="flex flex-wrap items-center gap-3 px-5 py-2.5">
            <Link className="font-medium text-white hover:underline" to={`/markets/${a.symbol}`}>{a.symbol}</Link>
            <span className="text-slate-300">{label(a)}</span>
            {a.note && <span className="text-xs text-slate-500">“{a.note}”</span>}
            {a.status === 'TRIGGERED' && <span className="text-xs text-emerald-300">reached at {a.triggeredPrice} · {new Date(a.triggeredAt!).toLocaleString()}</span>}
            {a.status === 'CANCELLED' && <span className="text-xs text-slate-500">cancelled</span>}
            {a.status === 'ACTIVE' && (
              <button className="btn-ghost ml-auto text-xs" disabled={cancel.isPending} onClick={() => cancel.mutate(a.id)}>Cancel</button>
            )}
          </li>
        ))}
      </ul>
      <Pager data={list.data} onPage={setPage} label={status === 'ACTIVE' ? 'Active alerts' : 'Alert history'} />
    </Panel>
  )
}

export function AlertsPage() {
  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-semibold tracking-tight text-white">Price alerts</h1>
      <div className="grid gap-4 lg:grid-cols-[28rem_1fr]">
        <div className="min-w-0"><CreateAlert /></div>
        <div className="min-w-0 space-y-4">
          <AlertList status="ACTIVE" />
          <AlertList status="HISTORY" />
        </div>
      </div>
    </div>
  )
}
