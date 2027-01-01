import { useState } from 'react'
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, ApiError } from '../api/client'
import { useAuth } from '../auth/AuthContext'
import type { AdminUsers, ProviderHealth, Providers } from '../api/admin'

export function AdminPage() {
  const { user } = useAuth()
  const qc = useQueryClient()
  const isAdmin = user?.role === 'ADMIN'
  const halt = useQuery({ queryKey: ['admin', 'halt'], queryFn: () => api<{ halted: boolean }>('/admin/trading-halt'), enabled: isAdmin })
  const providers = useQuery({ queryKey: ['admin', 'providers'], queryFn: () => api<Providers>('/admin/providers'), enabled: isAdmin, refetchInterval: 30_000 })
  const [page, setPage] = useState(0)
  const users = useQuery({
    queryKey: ['admin', 'users', page], queryFn: () => api<AdminUsers>(`/admin/users?page=${page}`),
    enabled: isAdmin, placeholderData: keepPreviousData,
  })
  const shown = users.data?.users ?? []
  const first = users.data ? users.data.page * users.data.size : 0
  const hasNext = !!users.data && first + shown.length < users.data.total
  const setHalt = useMutation({
    mutationFn: (halted: boolean) => api<{ halted: boolean }>('/admin/trading-halt', { method: 'PUT', body: { halted } }),
    onSettled: () => qc.invalidateQueries({ queryKey: ['admin'] }),
  })
  const reconcile = useMutation({
    mutationFn: () => api<{ problems: string[] }>('/admin/reconcile', { method: 'POST' }),
    onSettled: () => qc.invalidateQueries({ queryKey: ['admin', 'users'] }),
  })

  if (!isAdmin) return <p className="text-sm text-slate-400">Admins only.</p>
  const halted = !!halt.data?.halted
  const err = [setHalt.error, reconcile.error].find((e) => e instanceof ApiError)

  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-semibold text-white">Admin</h1>
      {err && <p role="alert" className="text-sm text-rose-300">{err.message}</p>}
      <div className="grid gap-4 md:grid-cols-3">
        <section className={`card space-y-2 p-4 ${halted ? 'ring-1 ring-rose-700' : ''}`}>
          <h2 className="font-medium text-white">Trading halt</h2>
          <p className="text-sm text-slate-400">{halted ? 'ON: every user\'s orders are refused.' : 'Off: users can place paper orders.'}</p>
          <button className={halted ? 'btn-ghost text-sm' : 'btn bg-rose-600 text-sm text-white hover:bg-rose-500'}
            disabled={!halt.data || setHalt.isPending} onClick={() => setHalt.mutate(!halted)}>
            {halted ? 'Resume trading' : 'Halt all trading'}
          </button>
        </section>
        <section className="card space-y-2 p-4">
          <h2 className="font-medium text-white">Ledger check</h2>
          <p className="text-sm text-slate-400">Checks every balance against its ledger; a mismatch freezes that account. Also runs every 5 minutes.</p>
          <button className="btn-ghost text-sm" disabled={reconcile.isPending} onClick={() => reconcile.mutate()}>Run now</button>
          {reconcile.data && (reconcile.data.problems.length === 0
            ? <p role="status" className="text-sm text-emerald-300">All accounts match their ledgers.</p>
            : <ul role="alert" className="list-disc pl-5 text-sm text-rose-300">{reconcile.data.problems.map((p) => <li key={p}>{p}</li>)}</ul>)}
        </section>
        <section className="card space-y-2 p-4">
          <h2 className="font-medium text-white">Market data providers</h2>
          <ul className="space-y-2 text-sm" data-testid="provider-health">
            {(providers.data?.providers ?? []).map((p) => <ProviderRow key={p.id} p={p} />)}
          </ul>
          {providers.data && <p className="text-xs text-slate-500">Binance live stream: {providers.data.binanceStream.toLowerCase()}</p>}
        </section>
      </div>
      <section className="card">
        <div className="flex items-center justify-between px-4 pt-3">
          <h2 className="font-medium text-white">Users ({users.data?.total ?? '…'})</h2>
          {users.data && users.data.total > users.data.size && (
            <div className="flex items-center gap-2 text-sm text-slate-400">
              <span>{first + 1}–{first + shown.length} of {users.data.total}</span>
              <button className="btn-ghost text-sm" disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</button>
              <button className="btn-ghost text-sm" disabled={!hasNext} onClick={() => setPage(page + 1)}>Next</button>
            </div>
          )}
        </div>
        <div className="overflow-x-auto">
          <table className="w-full min-w-[40rem] whitespace-nowrap text-sm [&_td]:pr-3 [&_th]:pr-3">
            <thead className="text-left text-xs text-slate-500">
              <tr><th className="px-4 py-2">Email</th><th>Name</th><th>Role</th><th>Joined</th><th>Balance (USD)</th><th>Open</th><th>Account</th></tr>
            </thead>
            <tbody className="divide-y divide-edge">
              {shown.map((u) => (
                <tr key={u.email}>
                  <td className="px-4 py-2 text-white">{u.email}</td><td className="text-slate-300">{u.displayName}</td>
                  <td className="text-slate-400">{u.role}</td><td className="text-slate-400">{new Date(u.createdAt).toLocaleDateString()}</td>
                  <td className="font-mono">{u.balance ?? '—'}</td><td className="font-mono">{u.openPositions}</td>
                  <td className={u.accountStatus === 'FROZEN' ? 'text-rose-300' : 'text-slate-400'}>{u.accountStatus ?? 'none yet'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  )
}

const ago = (iso: string | null) => (iso ? new Date(iso).toLocaleString() : 'never')

/** Healthy when the last call succeeded after the last failure. */
function ProviderRow({ p }: { p: ProviderHealth }) {
  const failing = !!p.lastError && (!p.lastSuccess || Date.parse(p.lastError) > Date.parse(p.lastSuccess))
  const state = !p.configured ? ['not configured', 'text-slate-500'] : failing ? ['failing', 'text-rose-300'] : p.lastSuccess ? ['ok', 'text-emerald-300'] : ['no calls yet', 'text-slate-400']
  const d = p.details as { requestsLastMinute?: number; perMinuteLimit?: number; requestsToday?: number; perDayLimit?: number }
  return (
    <li>
      <div className="flex justify-between">
        <span className="text-slate-300">{p.id}</span>
        <span className={state[1]}>{state[0]}</span>
      </div>
      {p.configured && (
        <p className="text-xs text-slate-500">
          Last success {ago(p.lastSuccess)}
          {p.lastError && <> · last error {ago(p.lastError)}: {p.lastErrorMessage}</>}
          {d.perMinuteLimit !== undefined && <> · {d.requestsLastMinute}/{d.perMinuteLimit} requests this minute, {d.requestsToday}/{d.perDayLimit} today</>}
        </p>
      )}
    </li>
  )
}
