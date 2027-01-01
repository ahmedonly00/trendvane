import { useState } from 'react'
import { NavLink, Outlet } from 'react-router'
import { useAuth } from '../auth/AuthContext'
import { NotificationBell } from './NotificationBell'

const NAV = [
  { to: '/', label: 'Dashboard', end: true },
  { to: '/markets', label: 'Markets' },
  { to: '/analyses', label: 'Analyses' },
  { to: '/trading', label: 'Paper trading' },
  { to: '/alerts', label: 'Alerts' },
  { to: '/backtests', label: 'Backtests' },
  { to: '/settings', label: 'Settings' },
]

export function AppLayout() {
  const { user, logout } = useAuth()
  const [open, setOpen] = useState(false)
  const nav = user?.role === 'ADMIN' ? [...NAV, { to: '/admin', label: 'Admin' }] : NAV
  const link = ({ isActive }: { isActive: boolean }) =>
    `block rounded-md px-3 py-2 text-sm ${isActive ? 'bg-edge text-white' : 'text-slate-400 hover:bg-edge/60 hover:text-slate-200'}`

  return (
    <div className="flex min-h-full flex-col">
      <header className="sticky top-0 z-20 border-b border-edge bg-surface/95 backdrop-blur">
        <div className="mx-auto flex h-14 max-w-7xl 2xl:max-w-[110rem] items-center gap-4 px-4">
          <button className="btn-ghost px-2 py-1 md:hidden" aria-label="Toggle navigation" aria-expanded={open} onClick={() => setOpen(!open)}>☰</button>
          <span className="flex items-center gap-2 font-semibold tracking-tight text-white">
            <span aria-hidden className="size-3.5 rounded-full border-[3px] border-white" />Trendvane
          </span>
          <nav className="hidden gap-1 md:flex" aria-label="Main">
            {nav.map((n) => <NavLink key={n.to} to={n.to} end={n.end} className={link}>{n.label}</NavLink>)}
          </nav>
          <div className="ml-auto flex items-center gap-3 text-sm">
            <NotificationBell />
            <span className="hidden text-slate-400 sm:inline">{user?.displayName}</span>
            <button className="btn-ghost px-3 py-1" onClick={logout}>Sign out</button>
          </div>
        </div>
        {open && (
          <nav className="border-t border-edge px-4 py-2 md:hidden" aria-label="Main mobile">
            {nav.map((n) => <NavLink key={n.to} to={n.to} end={n.end} className={link} onClick={() => setOpen(false)}>{n.label}</NavLink>)}
          </nav>
        )}
      </header>
      <main className="mx-auto w-full max-w-7xl 2xl:max-w-[110rem] flex-1 px-4 py-6">
        <Outlet />
      </main>
      <footer className="border-t border-edge px-4 py-3 text-center text-xs text-slate-500">
        Educational analysis and simulated trading only. Not investment advice. Charts by{' '}
        <a className="underline" href="https://www.tradingview.com/" target="_blank" rel="noreferrer">TradingView</a> Lightweight Charts™.
      </footer>
    </div>
  )
}
