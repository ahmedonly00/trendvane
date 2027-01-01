import { afterEach, describe, expect, it, vi } from 'vitest'
import { api, ApiError, setAccessToken, takeEvents } from './client'

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

afterEach(() => {
  vi.restoreAllMocks()
  setAccessToken(null)
})

describe('api client', () => {
  it('refreshes once on 401 and retries with the new token', async () => {
    setAccessToken('old')
    const fetchMock = vi.spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(json(401, { code: 'UNAUTHENTICATED', message: 'x' }))
      .mockResolvedValueOnce(json(200, { accessToken: 'new', expiresIn: 900, user: { id: '1' } }))
      .mockResolvedValueOnce(json(200, { ok: true }))
    await expect(api('/me')).resolves.toEqual({ ok: true })
    expect(fetchMock).toHaveBeenCalledTimes(3)
    const retryHeaders = fetchMock.mock.calls[2][1]!.headers as Record<string, string>
    expect(retryHeaders.Authorization).toBe('Bearer new')
  })

  it('shares one refresh between parallel 401s', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (url) => {
      if (String(url).endsWith('/auth/refresh')) return json(200, { accessToken: 't', expiresIn: 900, user: {} })
      return fetchMock.mock.calls.filter((c) => String(c[0]) === String(url)).length === 1
        ? json(401, { code: 'UNAUTHENTICATED', message: 'x' })
        : json(200, {})
    })
    await Promise.all([api('/a'), api('/b')])
    expect(fetchMock.mock.calls.filter((c) => String(c[0]).endsWith('/auth/refresh'))).toHaveLength(1)
  })

  it('throws ApiError with code and field errors', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      json(400, { code: 'VALIDATION_FAILED', message: 'bad', details: { fields: { email: 'invalid' } } }),
    )
    const err = await api<never>('/auth/register', { method: 'POST', body: {} }).catch((e: unknown) => e as ApiError)
    expect(err).toBeInstanceOf(ApiError)
    expect(err.code).toBe('VALIDATION_FAILED')
    expect(err.fieldErrors()).toEqual({ email: 'invalid' })
  })

  it('sends no bearer to /auth/ calls, so an expired token cannot block logout', async () => {
    setAccessToken('expired')
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async () => new Response(null, { status: 204 }))
    await api('/auth/logout', { method: 'POST' })
    await api('/me')
    const auth = (i: number) => (fetchMock.mock.calls[i][1]!.headers as Record<string, string>).Authorization
    expect(auth(0)).toBeUndefined()
    expect(auth(1)).toBe('Bearer expired')
  })
})

describe('takeEvents', () => {
  it('returns complete events and keeps a partial one for the next chunk', () => {
    const [events, rest] = takeEvents('event:quote\ndata:{"a":1}\n\nevent:quote\ndata: {"b":2}\n\nevent:quote\ndata:{"c"')
    expect(events).toEqual(['{"a":1}', '{"b":2}'])
    expect(rest).toBe('event:quote\ndata:{"c"')
    expect(takeEvents(rest + ':3}\n\n')[0]).toEqual(['{"c":3}'])
  })
})
