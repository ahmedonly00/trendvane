import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from './client'
import type { Paged } from './paged'

export interface PriceAlert {
  id: string
  symbol: string
  direction: 'ABOVE' | 'BELOW'
  price: string
  note: string | null
  status: 'ACTIVE' | 'TRIGGERED' | 'CANCELLED'
  createdAt: string
  triggeredAt: string | null
  triggeredPrice: string | null
}
export interface AppNotification {
  id: string
  kind: string
  title: string
  body: string
  link: string | null
  createdAt: string
  readAt: string | null
}
export interface Inbox { total: number; page: number; size: number; unread: number; items: AppNotification[] }

export const useAlerts = (status: 'ACTIVE' | 'HISTORY', page = 0) =>
  useQuery({
    queryKey: ['alerts', status, page], queryFn: () => api<Paged<PriceAlert>>(`/alerts?status=${status}&page=${page}`),
    placeholderData: keepPreviousData, refetchInterval: 30_000, // the checking job runs every 30 s
  })

export function useAlertMutations() {
  const qc = useQueryClient()
  const refresh = () => qc.invalidateQueries({ queryKey: ['alerts'] })
  return {
    create: useMutation({
      mutationFn: (v: { symbol: string; direction: 'ABOVE' | 'BELOW'; price: number; note: string }) =>
        api<PriceAlert>('/alerts', { method: 'POST', body: v }),
      onSuccess: refresh,
    }),
    cancel: useMutation({ mutationFn: (id: string) => api<PriceAlert>(`/alerts/${encodeURIComponent(id)}/cancel`, { method: 'POST' }), onSuccess: refresh }),
  }
}

export const useInbox = () => useQuery({ queryKey: ['notifications'], queryFn: () => api<Inbox>('/notifications'), refetchInterval: 30_000 })

export function useInboxMutations() {
  const qc = useQueryClient()
  const refresh = () => qc.invalidateQueries({ queryKey: ['notifications'] })
  return {
    read: useMutation({ mutationFn: (id: string) => api(`/notifications/${encodeURIComponent(id)}/read`, { method: 'POST' }), onSuccess: refresh }),
    readAll: useMutation({ mutationFn: () => api('/notifications/read-all', { method: 'POST' }), onSuccess: refresh }),
  }
}
