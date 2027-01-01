import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from './client'
import type { Paged } from './paged'

/** Must match the backend's Operands.NAMES; the server validates anyway. */
export const OPERANDS = ['close', 'open', 'high', 'low', 'ema20', 'ema50', 'ema200', 'sma20', 'sma50', 'rsi14', 'atr14',
  'macd', 'macdSignal', 'macdHist', 'bbUpper', 'bbMiddle', 'bbLower'] as const
export const OPS = [
  { value: 'gt', label: 'is above' },
  { value: 'lt', label: 'is below' },
  { value: 'crossesAbove', label: 'crosses above' },
  { value: 'crossesBelow', label: 'crosses below' },
] as const
export const STRATEGY_TIMEFRAMES = ['M1', 'M5', 'M15', 'M30', 'H1', 'H4', 'D1', 'W1'] as const

export interface Condition { left: string; op: string; right: string }
export interface StrategyDefinition {
  timeframe: string
  entryLong: Condition[]
  entryShort: Condition[]
  stopLoss: { atrMultiple: number }
  takeProfit: { rMultiple: number } | null
  riskPct: number
}
export interface Strategy { id: string; name: string; definition: StrategyDefinition; createdAt: string }
export interface Costs { spread: number; slippage: number; commissionPerLot: number }
export interface BacktestTrade {
  side: 'BUY' | 'SELL'
  entryTime: string
  entryPrice: string
  exitTime: string
  exitPrice: string
  exitReason: 'STOP_LOSS' | 'TAKE_PROFIT' | 'END_OF_DATA'
  volume: string
  stopLoss: string
  takeProfit: string | null
  pnl: string
  rMultiple: string
}
export interface EquityPoint { time: string; balance: string }
export interface Metrics {
  trades: number
  wins: number
  losses: number
  winRatePct: string | null
  netPnl: string
  returnPct: string
  grossProfit: string
  grossLoss: string
  profitFactor: string | null
  maxDrawdownPct: string
  expectancyR: string | null
  commission: string
  skippedSignals: number
  startingBalance: string
  endingBalance: string
  bars: number
  from: string | null
  to: string | null
  warnings: string[]
}
export interface Backtest {
  id: string
  strategyId: string | null
  strategyName: string
  definition: StrategyDefinition
  symbol: string
  timeframe: string
  costs: Costs
  dataSource: string
  metrics: Metrics
  equity: EquityPoint[]
  trades: BacktestTrade[]
  createdAt: string
}
export interface BacktestSummary {
  id: string
  strategyId: string | null
  strategyName: string
  symbol: string
  timeframe: string
  metrics: Metrics
  createdAt: string
}
export interface Validation { valid: boolean; errors: string[] }

export const useStrategies = () =>
  useQuery({ queryKey: ['strategies'], queryFn: () => api<Paged<Strategy>>('/strategies') })
export const useBacktests = (page = 0) =>
  useQuery({ queryKey: ['backtests', page], queryFn: () => api<Paged<BacktestSummary>>(`/backtests?page=${page}`), placeholderData: keepPreviousData })
export const useBacktest = (id?: string) =>
  useQuery({ queryKey: ['backtest', id], queryFn: () => api<Backtest>(`/backtests/${encodeURIComponent(id!)}`), enabled: !!id })

export function useBacktestMutations() {
  const qc = useQueryClient()
  return {
    validate: useMutation({ mutationFn: (d: StrategyDefinition) => api<Validation>('/strategies/validate', { method: 'POST', body: d }) }),
    save: useMutation({
      mutationFn: (v: { name: string; definition: StrategyDefinition }) => api<Strategy>('/strategies', { method: 'POST', body: v }),
      onSuccess: () => qc.invalidateQueries({ queryKey: ['strategies'] }),
    }),
    remove: useMutation({
      mutationFn: (id: string) => api(`/strategies/${encodeURIComponent(id)}`, { method: 'DELETE' }),
      onSuccess: () => qc.invalidateQueries({ queryKey: ['strategies'] }),
    }),
    run: useMutation({
      mutationFn: (v: { strategyId: string; symbol: string; bars: number; costs: Costs | null }) =>
        api<Backtest>('/backtests', { method: 'POST', body: v }),
      onSuccess: () => qc.invalidateQueries({ queryKey: ['backtests'] }),
    }),
  }
}
