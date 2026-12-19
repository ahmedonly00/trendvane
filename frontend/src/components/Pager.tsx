import type { Paged } from '../api/paged'

/** "21–40 of 73" with Newer / Older buttons; hidden when everything fits on the first page. */
export function Pager({ data, onPage, label }: { data?: Paged<unknown>; onPage: (page: number) => void; label: string }) {
  if (!data || (data.total <= data.size && data.page === 0)) return null
  const from = data.page * data.size
  const last = from + data.items.length
  return (
    <nav aria-label={`${label} pages`} className="flex items-center justify-between gap-3 px-4 py-2 text-xs text-slate-400">
      <span>{data.items.length > 0 ? `${from + 1}–${last} of ${data.total}` : `None on this page · ${data.total} in total`}</span>
      <div className="flex gap-2">
        <button type="button" className="btn-ghost text-xs" disabled={data.page === 0} onClick={() => onPage(data.page - 1)}>Newer</button>
        <button type="button" className="btn-ghost text-xs" disabled={last >= data.total} onClick={() => onPage(data.page + 1)}>Older</button>
      </div>
    </nav>
  )
}
