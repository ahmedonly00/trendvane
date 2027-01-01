import type { DataStatus } from '../api/market'

const STYLE: Record<DataStatus, string> = {
  LIVE: 'bg-emerald-500/15 text-emerald-300 ring-emerald-500/30',
  STALE: 'bg-amber-500/15 text-amber-300 ring-amber-500/30',
  UNAVAILABLE: 'bg-rose-500/15 text-rose-300 ring-rose-500/30',
  CLOSED: 'bg-slate-500/15 text-slate-300 ring-slate-500/30',
}

const LABEL: Partial<Record<DataStatus, string>> = { CLOSED: 'MARKET CLOSED' }

/** Always shows where a number came from; nothing on screen is unlabelled. */
export function DataBadge({ status, source, asOf }: { status: DataStatus; source?: string | null; asOf?: string | null }) {
  const time = asOf ? new Date(asOf).toLocaleTimeString() : null
  return (
    <span
      className={`inline-flex items-center gap-1 rounded px-2 py-0.5 text-xs font-medium ring-1 ${STYLE[status]}`}
      title={time ? `As of ${time}` : undefined}
      data-testid="data-badge"
    >
      {LABEL[status] ?? status}
      {source && source !== 'NONE' && <span className="opacity-70">· {source}</span>}
    </span>
  )
}
