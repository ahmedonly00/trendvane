import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from './client'

export interface Interpretation {
  summary: string
  trendNarrative: string
  setupNarrative: string
  bullishScenario: string
  bearishScenario: string
  risks: string[]
  limitations: string[]
}
export interface Analysis {
  id: string
  symbol: string
  timeframe: string
  htfTimeframe: string
  status: 'SETUP' | 'NO_TRADE'
  direction: 'BUY' | 'SELL' | null
  entry: string | null
  stopLoss: string | null
  takeProfit1: string | null
  takeProfit2: string | null
  riskReward: string | null
  confluenceScore: number | null
  facts: Record<string, unknown> & { noTradeReasons?: string[]; setup?: { confluenceBand?: string; confluenceFactors?: string[] } }
  interpretation: Interpretation
  interpretationSource: 'LLM' | 'TEMPLATE'
  model: string | null
  engineVersion: string
  dataSource: string
  dataAsOf: string | null
  createdAt: string
  disclaimer: string
}

export const useAnalyses = (symbol?: string) =>
  useQuery({
    queryKey: ['analyses', symbol ?? 'all'],
    queryFn: () => api<Analysis[]>(`/analyses${symbol ? `?symbol=${encodeURIComponent(symbol)}` : ''}`),
  })

export const useAnalysis = (id: string) => useQuery({ queryKey: ['analysis', id], queryFn: () => api<Analysis>(`/analyses/${encodeURIComponent(id)}`) })

export function useCreateAnalysis() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (v: { symbol: string; timeframe: string }) => api<Analysis>('/analyses', { method: 'POST', body: v }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['analyses'] }),
  })
}
