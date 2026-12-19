import type { ReactNode } from 'react'

export function Stat({ label, value, sub, hero }: { label: string; value: ReactNode; sub?: ReactNode; hero?: boolean }) {
  return (
    <div className={`rounded-2xl p-5 ${hero ? 'bg-linear-to-br from-violet-600 to-violet-900 text-white' : 'card'}`}>
      <p className={`text-sm ${hero ? 'text-violet-100' : 'text-slate-400'}`}>{label}</p>
      <p className="mt-2 font-mono text-2xl font-semibold tracking-tight text-white">{value}</p>
      {sub && <p className={`mt-1 text-sm ${hero ? 'text-violet-100' : 'text-slate-400'}`}>{sub}</p>}
    </div>
  )
}

export function Panel({ title, action, children }: { title: string; action?: ReactNode; children: ReactNode }) {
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
