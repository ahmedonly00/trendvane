export interface AdminUser {
  email: string
  displayName: string
  role: string
  createdAt: string
  balance: string | null
  openPositions: number
  accountStatus: string | null
}

export interface AdminUsers {
  total: number
  page: number
  size: number
  users: AdminUser[]
}

export interface ProviderHealth {
  id: string
  configured: boolean
  lastSuccess: string | null
  lastError: string | null
  lastErrorMessage: string | null
  details: Record<string, unknown>
}
export interface Providers {
  providers: ProviderHealth[]
  binanceStream: 'CONNECTED' | 'RECONNECTING' | 'OFF'
}
