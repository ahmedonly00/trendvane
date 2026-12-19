import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { api } from './client'
import type { Paged } from './paged'

export interface Account {
  id: string
  currency: string
  startingBalance: string
  balance: string
  equity: string | null
  unrealisedPnl: string | null
  openPositions: number
  priceStale: boolean
  status: string
  killSwitch: boolean
  tradingHalted: boolean
  mode: 'SIMULATED'
}
export interface Position {
  id: string
  symbol: string
  side: 'BUY' | 'SELL'
  volume: string
  entryPrice: string
  stopLoss: string
  takeProfit: string | null
  status: 'OPEN' | 'CLOSED'
  currentPrice: string | null
  unrealisedPnl: string | null
  priceStale: boolean
  closePrice: string | null
  closeReason: string | null
  realisedPnl: string | null
  openedAt: string
  closedAt: string | null
}
export interface Order {
  id: string
  symbol: string
  side: string
  volume: string
  stopLoss: string
  takeProfit: string | null
  status: 'FILLED' | 'RISK_REJECTED' | 'FAILED'
  rejectCode: string | null
  rejectDetail: string | null
  fillPrice: string | null
  source: string
  createdAt: string
}
export interface PositionSize {
  entry: string
  stopDistance: string
  riskPerLotUsd: string
  maxRiskUsd: string
  volume: string | null
  riskUsd: string | null
  limitedBy: 'RISK' | 'MAX_LOT' | 'EXPOSURE'
}

export interface RiskLimits {
  maxRiskPctPerTrade: number
  maxLot: number
  maxOpenPositions: number
  maxExposurePctPerInstrument: number
  maxDailyLossPct: number
  killSwitch?: boolean
}
export interface OrderTicketPrefill {
  symbol: string
  side: 'BUY' | 'SELL'
  stopLoss: string
  takeProfit: string | null
  analysisId: string
}

export const useAccount = () => useQuery({ queryKey: ['account'], queryFn: () => api<Account>('/trading/account'), refetchInterval: 5_000 })
export const usePositions = (status: 'OPEN' | 'CLOSED', page = 0) =>
  useQuery({
    queryKey: ['positions', status, page], queryFn: () => api<Paged<Position>>(`/trading/positions?status=${status}&page=${page}`),
    refetchInterval: 5_000, placeholderData: keepPreviousData,
  })
export const useOrders = (page = 0) =>
  useQuery({
    queryKey: ['orders', page], queryFn: () => api<Paged<Order>>(`/trading/orders?page=${page}`),
    refetchInterval: 10_000, placeholderData: keepPreviousData,
  })
export const useRiskProfile = () => useQuery({ queryKey: ['risk-profile'], queryFn: () => api<RiskLimits>('/trading/risk-profile') })
