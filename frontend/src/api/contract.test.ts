// Contract test (J §3): every API call the UI makes must exist, with its method, in the backend's OpenAPI
// description (openapi.json, exported by the backend's OpenApiSpecIT). A renamed, removed or re-verbed endpoint
// fails here instead of in the browser.
import { describe, expect, it } from 'vitest'
import { ENDPOINTS } from './endpoints'

const specText = Object.values(import.meta.glob('./openapi.json', { query: '?raw', import: 'default', eager: true }))[0] as string
const sources = import.meta.glob(['../**/*.{ts,tsx}', '!../**/*.test.{ts,tsx}', '!../test/**'],
  { query: '?raw', import: 'default', eager: true }) as Record<string, string>

const HOLE = '\u0000' // stands for an interpolated ${...}
/** Served by Spring Security's filters, not a controller, so absent from the spec. */
const OUTSIDE_SPEC = new Set(['POST /api/v1/auth/logout'])

export interface Call {
  file: string
  path: string
  method: string | null // null: not the first argument of api(), e.g. a link or a download URL
}

/** Reads a string or template literal starting at `start` (the opening quote); interpolations become HOLE. */
function literal(src: string, start: number): { text: string; end: number } {
  const quote = src[start]
  let text = ''
  let i = start + 1
  while (i < src.length && src[i] !== quote) {
    if (quote === '`' && src[i] === '$' && src[i + 1] === '{') {
      i = skipBraces(src, i + 1)
      text += HOLE
      continue
    }
    if (src[i] === '\\') i++
    text += src[i]
    i++
  }
  return { text, end: i + 1 }
}

/** From an opening brace, returns the index just past its matching close, skipping nested literals. */
function skipBraces(src: string, open: number): number {
  let depth = 0
  let i = open
  while (i < src.length) {
    const c = src[i]!
    if (c === '`' || c === "'" || c === '"') {
      i = literal(src, i).end
      continue
    }
    if (c === '{') depth++
    if (c === '}' && --depth === 0) return i + 1
    i++
  }
  return i
}

/** The text of the call's remaining arguments, up to its closing parenthesis. */
function restOfCall(src: string, from: number): string {
  let depth = 1
  let i = from
  while (i < src.length && depth > 0) {
    const c = src[i]!
    if (c === '`' || c === "'" || c === '"') {
      i = literal(src, i).end
      continue
    }
    if (c === '(' || c === '{' || c === '[') depth++
    if (c === ')' || c === '}' || c === ']') depth--
    i++
  }
  return src.slice(from, i)
}

export function callsIn(file: string, src: string): Call[] {
  const calls: Call[] = []
  const opening = /[`'"]\/api\/v1\//g
  for (let m = opening.exec(src); m; m = opening.exec(src)) {
    const { text, end } = literal(src, m.index)
    let path = text.split('?')[0]!
    // a hole glued to the end of a segment is a query string built conditionally: `/orders${status ? ... : ''}`
    path = path.replace(/([^/\u0000])\u0000+$/, '$1')
    const inApi = /\bapi(<[^()]*>)?\(\s*$/.test(src.slice(Math.max(0, m.index - 200), m.index))
    let method: string | null = null
    if (inApi) {
      method = /method:\s*'(\w+)'/.exec(restOfCall(src, end))?.[1] ?? 'GET'
    }
    calls.push({ file, path, method })
    opening.lastIndex = end
  }
  return calls
}

/** Whether a UI path (with holes) can be a request to a spec path (with {params}). */
export function matches(ui: string, spec: string): boolean {
  const a = ui.replace(/\/$/, '').split('/')
  const b = spec.split('/')
  if (a.length !== b.length) return false
  return a.every((seg, i) => {
    const s = b[i]!
    if (seg === s) return true
    if (seg === HOLE) return true // a variable segment may name a fixed one (`${approve ? 'approve' : 'reject'}`)
    if (/^\{[^}]+\}$/.test(s)) return seg.length > 0
    return false
  })
}

describe('API contract', () => {
  const spec = JSON.parse(specText) as { paths: Record<string, Record<string, unknown>> }
  const calls = Object.entries(sources).flatMap(([file, src]) => callsIn(file, src))

  it('endpoints.ts is generated from the current openapi.json', () => {
    const fromSpec = Object.fromEntries(Object.entries(spec.paths).map(([p, ops]) => [p,
      Object.keys(ops).filter((k) => ['get', 'post', 'put', 'patch', 'delete'].includes(k)).map((k) => k.toUpperCase()).sort()]))
    expect(ENDPOINTS).toEqual(fromSpec)
  })

  it('finds the UI calls', () => {
    expect(calls.length).toBeGreaterThan(200)
    expect(calls.some((c) => c.method === 'POST')).toBe(true)
  })

  it('every call the UI makes is in the spec, with its method', () => {
    const endpoints = ENDPOINTS as Record<string, readonly string[]>
    const missing = calls.filter((c) => !OUTSIDE_SPEC.has(`${c.method} ${c.path}`)).filter((c) => {
      const candidates = Object.keys(endpoints).filter((p) => matches(c.path, p))
      if (candidates.length === 0) return true
      return c.method !== null && !candidates.some((p) => endpoints[p]!.includes(c.method!))
    }).map((c) => `${c.method ?? 'LINK'} ${c.path.replaceAll(HOLE, '${…}')} (${c.file})`)
    expect(missing).toEqual([])
  })

  it('reads paths, holes, query strings and methods', () => {
    const src = "api<X>(`/api/v1/ap/vouchers${status ? `?status=${status}` : ''}`)\n"
      + "api(`/api/v1/ap/vouchers/${id}/submit`, { method: 'POST', body: { a: { b: 1 } } })\n"
      + "const href = `/api/v1/accounting/reports/trial-balance.csv?year=${y}`"
    expect(callsIn('x', src)).toEqual([
      { file: 'x', path: '/api/v1/ap/vouchers', method: 'GET' },
      { file: 'x', path: `/api/v1/ap/vouchers/${HOLE}/submit`, method: 'POST' },
      { file: 'x', path: '/api/v1/accounting/reports/trial-balance.csv', method: null },
    ])
    expect(matches(`/api/v1/ap/vouchers/${HOLE}/submit`, '/api/v1/ap/vouchers/{id}/submit')).toBe(true)
    expect(matches('/api/v1/ap/vouchers/submit', '/api/v1/ap/vouchers/{id}')).toBe(true)
    expect(matches('/api/v1/ap/voucher', '/api/v1/ap/vouchers')).toBe(false)
  })
})
