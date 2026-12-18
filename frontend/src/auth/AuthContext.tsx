import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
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

  useEffect(() => {
    onUnauthenticated(() => {
      setAccessToken(null)
      setUser(null)
    })
    // Restore the session from the httpOnly refresh cookie on page load.
    refreshSession().then((ok) => {
      if (ok) setUser(sessionUser())
      setReady(true)
    })
  }, [])

  const login = useCallback(async (email: string, password: string) => {
    const res = await api<TokenResponse>('/auth/login', { method: 'POST', body: { email, password } })
    setAccessToken(res.accessToken)
    setUser(res.user)
  }, [])

  const register = useCallback(
    async (email: string, password: string, displayName: string) => {
      await api('/auth/register', { method: 'POST', body: { email, password, displayName } })
      await login(email, password)
    },
    [login],
  )

  const logout = useCallback(async () => {
    try {
      await api('/auth/logout', { method: 'POST' })
    } finally {
      setAccessToken(null)
      setUser(null)
    }
  }, [])

  const value = useMemo(() => ({ user, ready, login, register, logout, setUser }), [user, ready, login, register, logout])
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>
}

export function useAuth() {
  const v = useContext(Ctx)
  if (!v) throw new Error('useAuth must be used inside AuthProvider')
  return v
}
