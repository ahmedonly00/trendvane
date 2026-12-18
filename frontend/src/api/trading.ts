import { useQuery } from '@tanstack/react-query'
import { api } from './client'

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
export const usePositions = (status: 'OPEN' | 'CLOSED') =>
  useQuery({ queryKey: ['positions', status], queryFn: () => api<Position[]>(`/trading/positions?status=${status}`), refetchInterval: 5_000 })
export const useOrders = () => useQuery({ queryKey: ['orders'], queryFn: () => api<Order[]>('/trading/orders'), refetchInterval: 10_000 })
export const useRiskProfile = () => useQuery({ queryKey: ['risk-profile'], queryFn: () => api<RiskLimits>('/trading/risk-profile') })
