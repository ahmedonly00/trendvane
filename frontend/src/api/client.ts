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

/** Splits complete server-sent events off the front of buf: their data fields, and what is left over. */
export function takeEvents(buf: string): [string[], string] {
  const out: string[] = []
  let i
  while ((i = buf.indexOf('\n\n')) >= 0) {
    const data = buf.slice(0, i).split('\n').filter((l) => l.startsWith('data:')).map((l) => l.slice(5).replace(/^ /, '')).join('\n')
    if (data) out.push(data)
    buf = buf.slice(i + 2)
  }
  return [out, buf]
}

/** Reads a server-sent event stream with the bearer token (EventSource cannot send one); returns when the server ends it. */
export async function readEvents(path: string, onData: (data: string) => void, signal: AbortSignal, retried = false): Promise<void> {
  const res = await fetch(`/api/v1${path}`, {
    headers: { Accept: 'text/event-stream', ...(accessToken ? { Authorization: `Bearer ${accessToken}` } : {}) },
    credentials: 'same-origin',
    signal,
  })
  if (res.status === 401 && !retried) {
    if (await refreshSession()) return readEvents(path, onData, signal, true)
    onSessionLost()
    return
  }
  if (!res.ok || !res.body) throw new Error(`stream failed: ${res.status}`)
  const reader = res.body.pipeThrough(new TextDecoderStream()).getReader()
  let buf = ''
  for (;;) {
    const { value, done } = await reader.read()
    if (done) return
    const [events, rest] = takeEvents(buf + value)
    buf = rest
    events.forEach(onData)
  }
}
