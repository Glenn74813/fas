import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError, api, csrfToken, describeError, setNavigator, upload } from './client'

function respond(status: number, body: unknown, headers: Record<string, string> = {}) {
  return new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': status >= 400 ? 'application/problem+json' : 'application/json', ...headers },
  })
}

describe('csrfToken', () => {
  it('reads the XSRF-TOKEN cookie', () => {
    expect(csrfToken('a=1; XSRF-TOKEN=abc%3D%3D; b=2')).toBe('abc==')
    expect(csrfToken('a=1')).toBeNull()
  })
})

describe('api', () => {
  const fetchMock = vi.fn()
  beforeEach(() => {
    vi.stubGlobal('fetch', fetchMock)
    document.cookie = 'XSRF-TOKEN=tok123'
  })
  afterEach(() => {
    vi.unstubAllGlobals()
    fetchMock.mockReset()
  })

  it('sends the CSRF header on state-changing requests only', async () => {
    fetchMock.mockImplementation(async () => respond(200, { ok: true }))
    await api('/api/v1/x', { method: 'POST', body: { a: 1 } })
    await api('/api/v1/x')
    const [, post] = fetchMock.mock.calls[0]!
    const [, get] = fetchMock.mock.calls[1]!
    expect(post.headers['X-XSRF-TOKEN']).toBe('tok123')
    expect(post.credentials).toBe('same-origin')
    expect(get.headers['X-XSRF-TOKEN']).toBeUndefined()
  })

  it('turns problem details into an ApiError with code, violations and correlation ID', async () => {
    fetchMock.mockResolvedValue(respond(422, {
      code: 'SOD-01', detail: 'The person who requested a grant cannot approve it', correlationId: 'corr-1',
      violations: [{ field: 'reason', code: 'REQUIRED', message: 'Enter a reason' }],
    }))
    const error = await api<never>('/api/v1/x', { method: 'POST' }).catch((e: unknown) => e as ApiError)
    expect(error).toBeInstanceOf(ApiError)
    expect(error.code).toBe('SOD-01')
    expect(error.violations).toHaveLength(1)
    expect(describeError(error)).toContain('ref corr-1')
  })

  it('redirects to Entra ID sign-in when the session has ended', async () => {
    const go = vi.fn()
    setNavigator(go)
    fetchMock.mockResolvedValue(new Response(null, { status: 401 }))
    await expect(api('/api/v1/me')).rejects.toBeInstanceOf(ApiError)
    expect(go).toHaveBeenCalledWith('/oauth2/authorization/entra')
  })

  it('uploads multipart with the CSRF header and lets the browser set the content type', async () => {
    fetchMock.mockImplementation(async () => respond(201, { id: 'job-1' }))
    const form = new FormData()
    form.append('type', 'ORG_UNITS')
    await upload('/api/v1/imports', form)
    const [, init] = fetchMock.mock.calls[0]!
    expect(init.headers['X-XSRF-TOKEN']).toBe('tok123')
    expect(init.headers['Content-Type']).toBeUndefined()
    expect(init.body).toBe(form)
  })

  it('copes with non-JSON error bodies', async () => {
    fetchMock.mockResolvedValue(new Response('gateway down', { status: 502, statusText: 'Bad Gateway' }))
    const error = await api<never>('/api/v1/x').catch((e: unknown) => e as ApiError)
    expect(error.code).toBe('HTTP_502')
  })
})
