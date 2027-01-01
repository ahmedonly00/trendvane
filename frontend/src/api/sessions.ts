import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from './client'

export interface SessionInfo {
  id: string
  userAgent: string | null
  ipAddress: string | null
  signedInAt: string
  lastActiveAt: string
  current: boolean
}

export const useSessions = () => useQuery({ queryKey: ['sessions'], queryFn: () => api<SessionInfo[]>('/me/sessions') })

export function useSessionMutations() {
  const qc = useQueryClient()
  const refresh = () => qc.invalidateQueries({ queryKey: ['sessions'] })
  return {
    signOut: useMutation({ mutationFn: (id: string) => api(`/me/sessions/${encodeURIComponent(id)}/sign-out`, { method: 'POST' }), onSettled: refresh }),
    signOutOthers: useMutation({ mutationFn: () => api<{ signedOut: number }>('/me/sessions/sign-out-others', { method: 'POST' }), onSettled: refresh }),
  }
}
