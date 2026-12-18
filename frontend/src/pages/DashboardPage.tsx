import type { ReactNode } from 'react'
import { Link } from 'react-router'
import { useAuth } from '../auth/AuthContext'
import { useWatchlist } from '../api/market'
import { useAnalyses } from '../api/analysis'
import { useAccount, usePositions } from '../api/trading'
import { DataBadge } from '../components/DataBadge'
import { money, pct, returnPct, trend } from '../lib/format'

function greeting() {
  const h = new Date().getHours()
  return h < 12 ? 'Good morning' : h < 18 ? 'Good afternoon' : 'Good evening'
}

function Stat({ label, value, sub, hero }: { label: string; value: ReactNode; sub?: ReactNode; hero?: boolean }) {
  return (
    <div className={`rounded-2xl p-5 ${hero ? 'bg-linear-to-br from-violet-600 to-violet-900 text-white' : 'card'}`}>
      <p className={`text-sm ${hero ? 'text-violet-100' : 'text-slate-400'}`}>{label}</p>
      <p className="mt-2 font-mono text-2xl font-semibold tracking-tight text-white">{value}</p>
      {sub && <p className={`mt-1 text-sm ${hero ? 'text-violet-100' : 'text-slate-400'}`}>{sub}</p>}
    </div>
  )
}

function Panel({ title, action, children }: { title: string; action?: ReactNode; children: ReactNode }) {
  return (
    <section className="card p-0">
      <div className="flex items-center justify-between border-b border-edge px-5 py-3">
        <h2 className="font-medium text-white">{title}</h2>
        {action}
      </div>
      {children}
    </section>
  )
}

const seeAll = (to: string) => <Link to={to} className="text-sm text-accent hover:underline">See all</Link>
const empty = (children: ReactNode) => <p className="px-5 py-6 text-sm text-slate-400">{children}</p>

export function DashboardPage() {
  const { user } = useAuth()
  const watch = useWatchlist()
  const account = useAccount()
  const positions = usePositions('OPEN')
  const analyses = useAnalyses()

  const a = account.data
  const now = a ? (a.equity ?? a.balance) : null
  const ret = a && now ? returnPct(a.startingBalance, now) : null
  const pnl = trend(a?.unrealisedPnl)

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-2">
        <div>
          <p className="text-sm text-slate-400">{greeting()},</p>
          <h1 className="text-2xl font-semibold tracking-tight text-white">{user?.displayName}</h1>
        </div>
        <span className="rounded-full bg-edge px-3 py-1 text-xs text-slate-300">Simulated account · no real money</span>
      </div>

      {account.isError && <p role="alert" className="text-sm text-rose-300">Could not load your paper-trading account.</p>}
      <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <Stat hero label="Equity" value={a && now ? money(now, a.currency) : '—'}
          sub={a ? <>Balance {money(a.balance, a.currency)}{a.priceStale && ' · prices stale'}</> : undefined} />
        <Stat label="Unrealised P&L"
          value={a?.unrealisedPnl != null ? <span className={pnl.cls}>{pnl.arrow} {money(a.unrealisedPnl, a.currency, true)}</span> : '—'}
          sub="On open positions" />
        <Stat label="Total return"
          value={ret != null ? <span className={trend(ret).cls}>{trend(ret).arrow} {pct(ret)}</span> : '—'}
          sub={a ? `Since start (${money(a.startingBalance, a.currency)})` : undefined} />
        <Stat label="Open positions" value={a ? a.openPositions : '—'}
          sub={<Link to="/trading" className="text-accent hover:underline">Open paper trading</Link>} />
      </div>

      <div className="grid gap-6 lg:grid-cols-3">
        <div className="lg:col-span-2">
          <Panel title="Watchlist" action={seeAll('/markets')}>
            {watch.isLoading && empty('Loading…')}
            {watch.data?.length === 0 && empty(<>Your watchlist is empty. Open <Link className="text-accent underline" to="/markets">Markets</Link> and press ☆ Watch.</>)}
            <ul className="divide-y divide-edge">
              {watch.data?.map((w) => (
                <li key={w.symbol}>
                  <Link to={`/markets/${w.symbol}`} className="flex items-center gap-4 px-5 py-3 hover:bg-edge/40">
                    <span className="flex size-9 shrink-0 items-center justify-center rounded-full bg-accent/15 text-xs font-semibold text-accent">
                      {w.symbol.slice(0, 2)}
                    </span>
                    <span className="min-w-0 flex-1">
                      <span className="block font-medium text-white">{w.symbol}</span>
                      <span className="block truncate text-xs text-slate-500">{w.displayName}</span>
                    </span>
                    <span className="font-mono text-slate-100">{w.bid ? (+w.bid).toFixed(w.pricePrecision) : '—'}</span>
                    <DataBadge status={w.bid ? 'LIVE' : 'UNAVAILABLE'} source={w.source} asOf={w.asOf} />
                  </Link>
                </li>
              ))}
            </ul>
          </Panel>
        </div>

        <div className="space-y-6">
          <Panel title="Latest AI analyses" action={seeAll('/analyses')}>
            {analyses.data?.length === 0 && empty(<>No analyses yet. Pick a market and press Analyse.</>)}
            <ul className="divide-y divide-edge">
              {analyses.data?.slice(0, 4).map((x) => (
                <li key={x.id}>
                  <Link to={`/analyses/${x.id}`} className="flex items-center gap-3 px-5 py-3 text-sm hover:bg-edge/40">
                    <span className="flex-1">
                      <span className="font-medium text-white">{x.symbol}</span>
                      <span className="ml-2 text-slate-500">{x.timeframe}</span>
                    </span>
                    {x.status === 'SETUP' && x.direction
                      ? <span className={x.direction === 'BUY' ? 'text-emerald-400' : 'text-rose-400'}>{x.direction === 'BUY' ? '▲ Buy' : '▼ Sell'} setup</span>
                      : <span className="text-slate-400">No trade</span>}
                  </Link>
                </li>
              ))}
            </ul>
          </Panel>

          <Panel title="Open positions" action={seeAll('/trading')}>
            {positions.data?.length === 0 && empty('No open positions.')}
            <ul className="divide-y divide-edge">
              {positions.data?.slice(0, 5).map((p) => {
                const t = trend(p.unrealisedPnl)
                return (
                  <li key={p.id} className="flex items-center gap-3 px-5 py-3 text-sm">
                    <span className="flex-1 font-medium text-white">{p.symbol} <span className="text-slate-500">{p.side} {p.volume}</span></span>
                    <span className={`font-mono ${t.cls}`}>{p.unrealisedPnl != null && a ? `${t.arrow} ${money(p.unrealisedPnl, a.currency, true)}` : '—'}</span>
                  </li>
                )
              })}
            </ul>
          </Panel>
        </div>
      </div>
    </div>
  )
}
