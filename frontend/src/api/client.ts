/** Thin fetch wrapper: bearer token in memory, one transparent refresh on 401, typed ApiError. */

export interface ApiErrorBody {
  code: string
  message: string
  details?: Record<string, unknown>
  traceId?: string | null
}

export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly details: Record<string, unknown>
  constructor(status: number, body: ApiErrorBody) {
    super(body.message)
    this.status = status
    this.code = body.code
    this.details = body.details ?? {}
  }
  fieldErrors(): Record<string, string> {
    return (this.details.fields as Record<string, string>) ?? {}
  }
}

let accessToken: string | null = null
let refreshing: Promise<boolean> | null = null
let onSessionLost: () => void = () => {}

export function setAccessToken(token: string | null) {
  accessToken = token
}
export function onUnauthenticated(cb: () => void) {
  onSessionLost = cb
}

export interface TokenResponse {
  accessToken: string
  expiresIn: number
  user: Me
}
export interface Me {
  id: string
  email: string
  displayName: string
  timezone: string
  role: 'USER' | 'ADMIN'
}

/** Single-flight refresh so parallel 401s trigger one rotation (a second would look like token reuse). */
export function refreshSession(): Promise<boolean> {
  refreshing ??= fetch('/api/v1/auth/refresh', { method: 'POST', credentials: 'same-origin' })
    .then(async (r) => {
      if (!r.ok) return false
      const body = (await r.json()) as TokenResponse
      accessToken = body.accessToken
      lastUser = body.user
      return true
    })
    .catch(() => false)
    .finally(() => {
      refreshing = null
    })
  return refreshing
}
let lastUser: Me | null = null
export function sessionUser() {
  return lastUser
}

interface RequestOptions {
  method?: string
  body?: unknown
  headers?: Record<string, string>
}

export async function api<T>(path: string, opts: RequestOptions = {}, retried = false): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json', ...opts.headers }
  if (opts.body !== undefined) headers['Content-Type'] = 'application/json'
  // /auth/* works from the refresh cookie; an expired bearer would make the server reject it with 401 (e.g. logout)
  if (accessToken && !path.startsWith('/auth/')) headers.Authorization = `Bearer ${accessToken}`
  const res = await fetch(`/api/v1${path}`, {
    method: opts.method ?? 'GET',
    headers,
    body: opts.body === undefined ? undefined : JSON.stringify(opts.body),
    credentials: 'same-origin',
  })
  if (res.status === 401 && !retried && !path.startsWith('/auth/')) {
    if (await refreshSession()) return api<T>(path, opts, true)
    onSessionLost()
  }
  if (!res.ok) {
    let body: ApiErrorBody = { code: 'HTTP_' + res.status, message: res.statusText || 'Request failed' }
    try {
      body = await res.json()
    } catch {
      /* non-JSON error body */
    }
    throw new ApiError(res.status, body)
  }
  if (res.status === 204 || res.headers.get('content-length') === '0') return undefined as T
  const text = await res.text()
  return (text ? JSON.parse(text) : undefined) as T
}
