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
