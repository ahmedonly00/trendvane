import { useState, type FormEvent } from 'react'
import { ApiError } from '../api/client'
import { useAnalysisChat, useAskAnalysis } from '../api/analysis'

/** Follow-up questions about one analysis. Answers use only that analysis's stored facts; numbers are checked server-side. */
export function AnalysisChat({ analysisId }: { analysisId: string }) {
  const chat = useAnalysisChat(analysisId)
  const ask = useAskAnalysis(analysisId)
  const [question, setQuestion] = useState('')
  const t = chat.data

  const submit = (e: FormEvent) => {
    e.preventDefault()
    const q = question.trim()
    if (!q || ask.isPending) return
    ask.mutate(q, { onSuccess: () => setQuestion('') })
  }

  if (!t) return null
  if (!t.available && t.messages.length === 0) return null // no model configured: nothing to offer
  return (
    <section className="card space-y-3 p-4" data-testid="analysis-chat">
      <header className="flex items-center justify-between">
        <h3 className="font-medium text-white">Ask about this analysis</h3>
        <span className="text-xs text-slate-500">{t.questionsLeft} questions left</span>
      </header>
      <p className="text-xs text-slate-500">
        Answers use only this analysis's data, not live prices. Any number the AI writes is checked against the analysis.
      </p>
      {t.messages.length > 0 && (
        <ol className="space-y-2" aria-live="polite">
          {t.messages.map((m) => (
            <li key={m.id} className={m.role === 'USER' ? 'text-sm text-slate-300' : 'rounded bg-violet-500/10 p-2 text-sm text-slate-200 ring-1 ring-violet-500/20'}>
              <span className="sr-only">{m.role === 'USER' ? 'You: ' : 'AI: '}</span>
              {m.role === 'USER' ? <span className="text-slate-500">You: </span> : null}
              {m.content}
            </li>
          ))}
        </ol>
      )}
      {t.available && t.questionsLeft > 0 && (
        <form onSubmit={submit} className="flex gap-2">
          <label htmlFor="analysis-question" className="sr-only">Question</label>
          <input id="analysis-question" className="input flex-1" maxLength={500} placeholder="e.g. Why is the stop placed there?"
            value={question} onChange={(e) => setQuestion(e.target.value)} disabled={ask.isPending} />
          <button type="submit" className="btn-primary text-sm" disabled={ask.isPending || !question.trim()}>
            {ask.isPending ? 'Thinking…' : 'Ask'}
          </button>
        </form>
      )}
      {ask.isError && (
        <p role="alert" className="text-sm text-rose-300">{ask.error instanceof ApiError ? ask.error.message : 'Could not get an answer. Try again.'}</p>
      )}
    </section>
  )
}
