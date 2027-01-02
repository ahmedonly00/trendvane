import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from './client'
import type { Paged } from './paged'

export interface Interpretation {
  summary: string
  trendNarrative: string
  setupNarrative: string
  bullishScenario: string
  bearishScenario: string
  risks: string[]
  limitations: string[]
}
export interface Zone { low: string; high: string; touches: string }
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
  facts: Record<string, unknown> & {
    noTradeReasons?: string[]
    setup?: { confluenceBand?: string; confluenceFactors?: string[] }
    zones?: { support: Zone[]; resistance: Zone[] }
    fairValueGaps?: { type: 'BULLISH' | 'BEARISH'; low: string; high: string }[]
    orderBlocks?: { type: 'BULLISH' | 'BEARISH'; low: string; high: string }[]
  }
  interpretation: Interpretation
  interpretationSource: 'LLM' | 'TEMPLATE'
  model: string | null
  engineVersion: string
  dataSource: string
  dataAsOf: string | null
  createdAt: string
  disclaimer: string
}

export const useAnalyses = (symbol?: string, page = 0) =>
  useQuery({
    queryKey: ['analyses', symbol ?? 'all', page],
    queryFn: () => api<Paged<Analysis>>(`/analyses?${new URLSearchParams({ page: String(page), ...(symbol ? { symbol } : {}) })}`),
    placeholderData: keepPreviousData, // keep the current page on screen while the next one loads
  })

export const useAnalysis = (id: string) => useQuery({ queryKey: ['analysis', id], queryFn: () => api<Analysis>(`/analyses/${encodeURIComponent(id)}`) })

export function useCreateAnalysis() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (v: { symbol: string; timeframe: string }) => api<Analysis>('/analyses', { method: 'POST', body: v }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['analyses'] }),
  })
}

export interface ChatMessage {
  id: number
  role: 'USER' | 'ASSISTANT'
  content: string
  model: string | null
  createdAt: string
}
export interface ChatThread {
  available: boolean
  questionsLeft: number
  messages: ChatMessage[]
}

const chatPath = (id: string) => `/analyses/${encodeURIComponent(id)}/messages`

export const useAnalysisChat = (id: string) => useQuery({ queryKey: ['analysis-chat', id], queryFn: () => api<ChatThread>(chatPath(id)) })

export function useAskAnalysis(id: string) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (question: string) => api<ChatThread>(chatPath(id), { method: 'POST', body: { question } }),
    onSuccess: (t) => qc.setQueryData(['analysis-chat', id], t),
  })
}
