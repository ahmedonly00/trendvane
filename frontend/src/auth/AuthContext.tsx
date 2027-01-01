import { useQueryClient } from '@tanstack/react-query'
import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { disablePush } from '../api/push'
import { api, onUnauthenticated, refreshSession, sessionUser, setAccessToken, type Me, type TokenResponse } from '../api/client'

interface AuthState {
  user: Me | null
  ready: boolean
  login: (email: string, password: string) => Promise<void>
  register: (email: string, password: string, displayName: string) => Promise<void>
  logout: () => Promise<void>
  setUser: (u: Me) => void
}

const Ctx = createContext<AuthState | null>(null)

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<Me | null>(null)
  const [ready, setReady] = useState(false)
  // cached queries belong to whoever was signed in; never show them to the next user
  const qc = useQueryClient()

  useEffect(() => {
    onUnauthenticated(() => {
      setAccessToken(null)
      setUser(null)
      qc.clear()
    })
    // Restore the session from the httpOnly refresh cookie on page load.
    refreshSession().then((ok) => {
      if (ok) setUser(sessionUser())
      setReady(true)
    })
  }, [qc])

  const login = useCallback(async (email: string, password: string) => {
    const res = await api<TokenResponse>('/auth/login', { method: 'POST', body: { email, password } })
    qc.clear()
    setAccessToken(res.accessToken)
    setUser(res.user)
  }, [qc])

  const register = useCallback(
    async (email: string, password: string, displayName: string) => {
      await api('/auth/register', { method: 'POST', body: { email, password, displayName } })
      await login(email, password)
    },
    [login],
  )

  const logout = useCallback(async () => {
    // a shared browser must not keep getting this user's notifications; needs the session, so before logout
    await disablePush().catch(() => {})
    try {
      await api('/auth/logout', { method: 'POST' })
    } catch {
      /* signed out locally anyway; the server session expires on its own */
    } finally {
      setAccessToken(null)
      setUser(null)
      qc.clear()
    }
  }, [qc])

  const value = useMemo(() => ({ user, ready, login, register, logout, setUser }), [user, ready, login, register, logout])
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>
}

export function useAuth() {
  const v = useContext(Ctx)
  if (!v) throw new Error('useAuth must be used inside AuthProvider')
  return v
}
