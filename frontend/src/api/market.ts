import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useEffect, useState } from 'react'
import { api, readEvents } from './client'

export type DataStatus = 'LIVE' | 'STALE' | 'UNAVAILABLE' | 'CLOSED'
export const TIMEFRAMES = ['M1', 'M5', 'M15', 'M30', 'H1', 'H4', 'D1', 'W1'] as const
export type Timeframe = (typeof TIMEFRAMES)[number]

export interface Instrument {
  symbol: string
  assetClass: string
  displayName: string
  pricePrecision: number
  provider: string
}
export interface CandleDto { t: number; o: string; h: string; l: string; c: string; v: string | null; complete: boolean }
export interface Series {
  symbol: string
  timeframe: Timeframe
  source: string
  asOf: string | null
  dataStatus: DataStatus
  message: string | null
  candles: CandleDto[]
}
export interface QuoteDto {
  symbol: string
  bid: string | null
  ask: string | null
  mid: string | null
  spread: string | null
  asOf: string | null
  source: string
  dataStatus: DataStatus
  dayChangePct: string | null // decimal string, like prices
  spreadSimulated: boolean // vendor gave a last price only; bid/ask use a fixed spread
  marketReopensAt: string | null // set while dataStatus is CLOSED (weekend or market holiday)
  marketClosedFor: string | null // "the weekend", "New Year's Day"…; set while CLOSED
}
export interface IndicatorsDto {
  symbol: string
  timeframe: Timeframe
  dataStatus: DataStatus
  times: number[]
  series: Record<string, (number | null)[]>
}
export interface WatchItem {
  symbol: string
  displayName: string
  assetClass: string
  pricePrecision: number
  bid: string | null
  ask: string | null
  asOf: string | null
  source: string
}

export const useInstruments = () =>
  useQuery({ queryKey: ['instruments'], queryFn: () => api<Instrument[]>('/instruments'), staleTime: Infinity })

export const useCandles = (symbol: string, tf: Timeframe) =>
  useQuery({
    queryKey: ['candles', symbol, tf],
    queryFn: () => api<Series>(`/instruments/${encodeURIComponent(symbol)}/candles?tf=${tf}&limit=300`),
    refetchInterval: 20_000,
  })

export const useIndicators = (symbol: string, tf: Timeframe) =>
  useQuery({
    queryKey: ['indicators', symbol, tf],
    queryFn: () => api<IndicatorsDto>(`/instruments/${encodeURIComponent(symbol)}/indicators?tf=${tf}&limit=300`),
    refetchInterval: 60_000,
  })

/** Live quote pushed by the server; polls every 5 s while the stream is down (and slowly as a safety net). */
export function useQuote(symbol: string) {
  const qc = useQueryClient()
  const [streaming, setStreaming] = useState(false)
  useEffect(() => {
    if (!symbol) return
    const ctrl = new AbortController()
    void (async () => {
      let wait = 2_000
      while (!ctrl.signal.aborted) {
        try {
          await readEvents(`/stream/quotes?symbols=${encodeURIComponent(symbol)}`, (d) => {
            const q = JSON.parse(d) as QuoteDto
            wait = 2_000 // it worked: the next end is the normal 5-minute one
            setStreaming(true)
            qc.setQueryData(['quote', q.symbol], q)
          }, ctrl.signal)
        } catch {
          /* network error or abort: polling covers the gap */
        }
        setStreaming(false)
        await new Promise((r) => setTimeout(r, wait)) // the server ends each stream after 5 minutes; reconnect
        wait = Math.min(wait * 2, 60_000) // refused or failing (e.g. too many tabs): back off, polling covers it
      }
    })()
    return () => ctrl.abort()
  }, [symbol, qc])
  return useQuery({
    queryKey: ['quote', symbol],
    queryFn: () => api<QuoteDto>(`/instruments/${encodeURIComponent(symbol)}/quote`),
    refetchInterval: streaming ? 30_000 : 5_000,
  })
}

export const useWatchlist = () =>
  useQuery({ queryKey: ['watchlist'], queryFn: () => api<WatchItem[]>('/watchlist'), refetchInterval: 10_000 })
