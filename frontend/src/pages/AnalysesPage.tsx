import { Link, useParams } from 'react-router'
import { useAnalyses, useAnalysis } from '../api/analysis'
import { AnalysisPanel } from '../components/AnalysisPanel'

export function AnalysesPage() {
  const list = useAnalyses()
  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-semibold text-white">Analyses</h1>
      {list.isLoading && <p className="text-sm text-slate-400">Loading…</p>}
      {list.data?.length === 0 && (
        <p className="text-sm text-slate-400">No analyses yet. Open <Link className="text-accent underline" to="/markets">Markets</Link> and press Analyse.</p>
      )}
      <div className="card divide-y divide-edge">
        {list.data?.map((a) => (
          <Link key={a.id} to={`/analyses/${a.id}`} className="flex flex-wrap items-center gap-3 px-4 py-3 text-sm hover:bg-edge/40">
            <span className="w-20 font-medium text-white">{a.symbol}</span>
            <span className="w-10 text-slate-400">{a.timeframe}</span>
            <span className={a.status === 'SETUP' ? (a.direction === 'BUY' ? 'text-emerald-300' : 'text-rose-300') : 'text-slate-400'}>
              {a.status === 'SETUP' ? `${a.direction} @ ${a.entry}` : 'No trade'}
            </span>
            <span className="text-xs text-slate-500">{a.interpretationSource === 'LLM' ? 'AI explained' : 'Template'}</span>
            <span className="ml-auto text-xs text-slate-500">{new Date(a.createdAt).toLocaleString()}</span>
          </Link>
        ))}
      </div>
    </div>
  )
}

export function AnalysisDetailPage() {
  const { id = '' } = useParams()
  const a = useAnalysis(id)
  return (
    <div className="space-y-4">
      <Link to="/analyses" className="text-sm text-slate-400 hover:text-slate-200">← All analyses</Link>
      {a.isLoading && <p className="text-sm text-slate-400">Loading…</p>}
      {a.isError && <p className="text-sm text-rose-300">Analysis not found.</p>}
      {a.data && (
        <>
          <p className="text-xs text-slate-500">Created {new Date(a.data.createdAt).toLocaleString()}. Prices are as of the analysis time, not live.</p>
          <div className="@container"><AnalysisPanel a={a.data} /></div>
        </>
      )}
    </div>
  )
}
