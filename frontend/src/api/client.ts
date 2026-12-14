// Central API client (MP §3.2). The browser holds only the HttpOnly session cookie; the server is authoritative
// for every permission and calculation, so this layer never decides anything — it transports and reports.

export interface Violation {
  field: string | null
  code: string
  message: string
}

/** An RFC 9457 Problem Details response from the backend. */
export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly violations: Violation[]
  readonly correlationId: string | null

  constructor(status: number, code: string, message: string, violations: Violation[], correlationId: string | null) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.violations = violations
    this.correlationId = correlationId
  }
}

const SIGN_IN_PATH = '/oauth2/authorization/entra'
const MUTATING = new Set(['POST', 'PUT', 'PATCH', 'DELETE'])

/** Reads the CSRF token Spring Security exposes in the XSRF-TOKEN cookie. */
export function csrfToken(cookies: string = document.cookie): string | null {
  for (const part of cookies.split(';')) {
    const [name, ...rest] = part.trim().split('=')
    if (name === 'XSRF-TOKEN') return decodeURIComponent(rest.join('='))
  }
  return null
}

export type Navigate = (url: string) => void
let navigate: Navigate = (url) => window.location.assign(url)

/** Test hook: replace the browser navigation used for the sign-in redirect. */
export function setNavigator(fn: Navigate): void {
  navigate = fn
}

export async function api<T>(path: string, init: { method?: string; body?: unknown; signal?: AbortSignal } = {}): Promise<T> {
  const method = (init.method ?? 'GET').toUpperCase()
  const headers: Record<string, string> = { Accept: 'application/json' }
  if (init.body !== undefined) headers['Content-Type'] = 'application/json'
  if (MUTATING.has(method)) {
    const token = csrfToken()
    if (token) headers['X-XSRF-TOKEN'] = token
  }

  const response = await fetch(path, {
    method,
    headers,
    credentials: 'same-origin',
    body: init.body === undefined ? undefined : JSON.stringify(init.body),
    signal: init.signal,
  })

  if (response.status === 401) {
    navigate(SIGN_IN_PATH)
    throw new ApiError(401, 'UNAUTHENTICATED', 'Your session has ended. Signing you in again…', [], null)
  }
  if (!response.ok) {
    throw await toApiError(response)
  }
  if (response.status === 204) return undefined as T
  const type = response.headers.get('Content-Type') ?? ''
  return (type.includes('json') ? await response.json() : await response.text()) as T
}

async function toApiError(response: Response): Promise<ApiError> {
  const correlation = response.headers.get('X-Correlation-Id')
  try {
    const body = await response.json()
    return new ApiError(
      response.status,
      typeof body.code === 'string' ? body.code : `HTTP_${response.status}`,
      typeof body.detail === 'string' ? body.detail : response.statusText,
      Array.isArray(body.violations) ? body.violations : [],
      typeof body.correlationId === 'string' ? body.correlationId : correlation,
    )
  } catch {
    return new ApiError(response.status, `HTTP_${response.status}`, response.statusText || 'Request failed', [], correlation)
  }
}

/** Multipart upload (files). Same CSRF, error and sign-in handling as {@link api}; the browser sets the boundary. */
export async function upload<T>(path: string, form: FormData): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json' }
  const token = csrfToken()
  if (token) headers['X-XSRF-TOKEN'] = token
  const response = await fetch(path, { method: 'POST', headers, credentials: 'same-origin', body: form })
  if (response.status === 401) {
    navigate(SIGN_IN_PATH)
    throw new ApiError(401, 'UNAUTHENTICATED', 'Your session has ended. Signing you in again…', [], null)
  }
  if (!response.ok) throw await toApiError(response)
  return (await response.json()) as T
}

/**
 * Posts JSON and saves the file the server returns (e.g. a CSV export) under the name in its Content-Disposition.
 * Same CSRF, error and sign-in handling as {@link api}.
 */
export async function downloadPost(path: string, body: unknown, fallbackName: string): Promise<void> {
  const headers: Record<string, string> = { 'Content-Type': 'application/json' }
  const token = csrfToken()
  if (token) headers['X-XSRF-TOKEN'] = token
  const response = await fetch(path, { method: 'POST', headers, credentials: 'same-origin', body: JSON.stringify(body) })
  if (response.status === 401) {
    navigate(SIGN_IN_PATH)
    throw new ApiError(401, 'UNAUTHENTICATED', 'Your session has ended. Signing you in again…', [], null)
  }
  if (!response.ok) throw await toApiError(response)
  const blob = await response.blob()
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = fileName(response.headers.get('Content-Disposition')) ?? fallbackName
  document.body.appendChild(link)
  link.click()
  link.remove()
  URL.revokeObjectURL(url)
}

/** The file name in a Content-Disposition header, if any. */
export function fileName(disposition: string | null): string | null {
  const m = disposition ? /filename\*?=(?:UTF-8'')?"?([^";]+)"?/i.exec(disposition) : null
  return m ? decodeURIComponent(m[1]!) : null
}

/** What a 404 says: the server never tells a missing record from one outside the user's offices. */
export const NOT_FOUND_MESSAGE = 'Not found, or outside your offices.'

/** Human-readable message for an error, including the correlation ID users quote to the helpdesk. */
export function describeError(error: unknown): string {
  if (error instanceof ApiError) {
    const ref = error.correlationId ? ` (ref ${error.correlationId})` : ''
    // The server answers 404 both for a record that does not exist and for one in another office (Inc 167).
    if (error.status === 404) return `${NOT_FOUND_MESSAGE} ${error.message}${ref}`
    return `${error.message}${ref}`
  }
  return error instanceof Error ? error.message : String(error)
}
