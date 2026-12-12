/**
 * Forms of structured settings (Increment 161), served by GET /api/v1/config/schemas: the editor on Settings is drawn from
 * them, values are checked field by field with plain messages, and two versions are compared field by field.
 * The module's own validator (POST /api/v1/config/check, and again on submission) has the last word.
 */

export type FieldKind = 'TEXT' | 'LONG_TEXT' | 'NUMBER' | 'INTEGER' | 'BOOLEAN' | 'DATE' | 'ENUM' | 'PICK' | 'LIST' | 'TABLE' | 'OBJECT' | 'MAP'
export type Picker = 'ACCOUNT' | 'ACCOUNT_PREFIX' | 'FUND' | 'GAME' | 'OFFICE' | 'OFFICE_TYPE' | 'BANK_ACCOUNT' | 'DOCUMENT_KIND' | 'USER' | 'ROLE'
  | 'SERIES' | 'SUPPLIER' | 'COLLECTION_NATURE' | 'TAX_CODE'

export interface SchemaField {
  name: string
  label: string
  kind: FieldKind
  required: boolean
  min: number | null
  max: number | null
  /** fraction (0.05 = 5%), percent, pesos, days, months, hours or years */
  unit: string | null
  help: string | null
  options: { value: string; label: string }[]
  picker: Picker | null
  fields: SchemaField[]
  item: SchemaField | null
  key: SchemaField | null
  maxLength: number | null
  pattern: string | null
  unique: boolean
}

export interface SettingSchema {
  key: string
  group: string
  title: string
  help: string
  legalBasis: string
  example: string
  root: SchemaField
}

export interface SettingInfo {
  key: string
  group: string
  groupLabel: string
  title: string
  description: string
  valueType: string
  scopeType: string
  legalBasis: string
  proposers: string[]
  approvers: string[]
  hasForm: boolean
}

export interface SettingsCatalog {
  groups: { code: string; label: string }[]
  settings: SettingInfo[]
}

export interface CheckResult {
  ok: boolean
  problems: string[]
  formProblems: string[]
}

export type Json = null | boolean | number | string | Json[] | { [k: string]: Json }
type Obj = { [k: string]: Json }

const isObj = (v: unknown): v is Obj => typeof v === 'object' && v !== null && !Array.isArray(v)
const blank = (v: unknown) => v === undefined || v === null || (typeof v === 'string' && v.trim() === '')

/** A new, empty value of a field: lists and tables start empty, groups with their fields, yes/no fields as no. */
export function emptyValue(f: SchemaField): Json | undefined {
  switch (f.kind) {
    case 'LIST':
    case 'TABLE':
      return []
    case 'MAP':
      return {}
    case 'OBJECT': {
      const o: Obj = {}
      for (const c of f.fields) {
        const v = emptyValue(c)
        if (v !== undefined) o[c.name] = v
      }
      return o
    }
    case 'BOOLEAN':
      return false
    default:
      return undefined
  }
}

/** Parses a stored value; undefined when it is not JSON. */
export function parseJson(text: string): Json | undefined {
  try {
    return JSON.parse(text) as Json
  } catch {
    return undefined
  }
}

/** Drops empty optional fields, so the value written is what the module expects (no "" where a number belongs). */
export function tidy(f: SchemaField, v: Json | undefined): Json | undefined {
  if (v === undefined || v === null) return undefined
  switch (f.kind) {
    case 'OBJECT': {
      if (!isObj(v)) return v
      const o: Obj = {}
      for (const c of f.fields) {
        const t = tidy(c, v[c.name])
        if (t !== undefined) o[c.name] = t
      }
      // fields the form does not know are kept as they were
      for (const [k, x] of Object.entries(v)) if (!(k in o) && !f.fields.some((c) => c.name === k)) o[k] = x
      return o
    }
    case 'TABLE':
      return Array.isArray(v) ? v.map((row) => tidy({ ...f, kind: 'OBJECT' }, row) ?? {}) : v
    case 'LIST':
      return Array.isArray(v) ? v.map((x) => (f.item ? tidy(f.item, x) : x)).filter((x): x is Json => x !== undefined) : v
    case 'MAP': {
      if (!isObj(v)) return v
      const o: Obj = {}
      for (const [k, x] of Object.entries(v)) {
        const t = f.item ? tidy(f.item, x) : x
        if (k.trim() !== '' && t !== undefined) o[k] = t
      }
      return o
    }
    case 'TEXT':
    case 'LONG_TEXT':
    case 'PICK':
    case 'DATE':
    case 'ENUM':
      return typeof v === 'string' && v.trim() === '' ? undefined : v
    default:
      return v
  }
}

/** The JSON text the form's value is saved as. */
export function toText(f: SchemaField, v: Json | undefined): string {
  return JSON.stringify(tidy(f, v) ?? emptyValue(f) ?? null)
}

const plain = (n: number) => String(Number(n.toFixed(10)))

function name(where: string, f: SchemaField) {
  const label = f.label || f.name
  if (!label) return where || 'The value'
  return where ? `${where}: ${label}` : label
}

/** Field-by-field problems, worded like the server's ("Taxes, row 2: Rate must be at most 1"). Advice: the module's validator decides. */
export function checkValue(f: SchemaField, v: Json | undefined, where = ''): string[] {
  const out: string[] = []
  const n = name(where, f)
  if (blank(v)) {
    if (f.required) out.push(`${n} is required`)
    return out
  }
  switch (f.kind) {
    case 'TEXT': case 'LONG_TEXT': case 'PICK': case 'DATE': {
      if (typeof v !== 'string') { out.push(`${n} must be text`); break }
      if (f.maxLength !== null && v.length > f.maxLength) out.push(`${n} must be at most ${f.maxLength} characters`)
      if (f.pattern && !new RegExp(`^(?:${f.pattern.replace(/^\^/, '').replace(/\$$/, '')})$`).test(v)) out.push(`${n} is not in the expected form`)
      break
    }
    case 'ENUM':
      if (!f.options.some((o) => o.value.toUpperCase() === String(v).toUpperCase())) out.push(`${n} must be one of: ${f.options.map((o) => o.label).join(', ')}`)
      break
    case 'NUMBER': case 'INTEGER': {
      if (typeof v !== 'number' || Number.isNaN(v)) { out.push(`${n} must be a number`); break }
      if (f.kind === 'INTEGER' && !Number.isInteger(v)) out.push(`${n} must be a whole number`)
      if (f.min !== null && v < f.min) out.push(`${n} must be at least ${plain(f.min)}`)
      if (f.max !== null && v > f.max) out.push(`${n} must be at most ${plain(f.max)}`)
      break
    }
    case 'BOOLEAN':
      if (typeof v !== 'boolean') out.push(`${n} must be yes or no`)
      break
    case 'OBJECT':
      if (!isObj(v)) { out.push(`${n} must be a group of fields`); break }
      for (const c of f.fields) out.push(...checkValue(c, v[c.name], !where && !f.label ? '' : n))
      break
    case 'LIST': case 'TABLE': {
      if (!Array.isArray(v)) { out.push(`${n} must be a list`); break }
      if (f.required && v.length === 0) out.push(`${n} needs at least one entry`)
      const seen = new Set<string>()
      v.forEach((e, i) => {
        const row = `${n}, row ${i + 1}`
        if (f.kind === 'LIST' && f.item) {
          out.push(...checkValue({ ...f.item, required: true }, e, row))
          const k = String(e).toUpperCase()
          if (f.item.unique && seen.has(k)) out.push(`${row}: ${String(e)} is listed twice`)
          seen.add(k)
        } else if (isObj(e)) {
          for (const c of f.fields) out.push(...checkValue(c, e[c.name], row))
        } else out.push(`${row} must be a row of fields`)
      })
      if (f.kind === 'TABLE') {
        for (const c of f.fields.filter((c) => c.unique)) {
          const vals = new Set<string>()
          for (const e of v) {
            const x = isObj(e) ? e[c.name] : undefined
            if (blank(x)) continue
            const k = String(x).toUpperCase()
            if (vals.has(k)) out.push(`${name(n, c)}: ${String(x)} appears in more than one row`)
            vals.add(k)
          }
        }
      }
      break
    }
    case 'MAP':
      if (!isObj(v)) { out.push(`${n} must be a table of entries`); break }
      if (f.required && Object.keys(v).length === 0) out.push(`${n} needs at least one entry`)
      for (const [k, x] of Object.entries(v)) {
        const row = `${n}, ${k}`
        if (f.key?.kind === 'ENUM' && !f.key.options.some((o) => o.value.toUpperCase() === k.toUpperCase())) {
          out.push(`${row}: not one of ${f.key.options.map((o) => o.label).join(', ')}`)
        }
        if (f.item) out.push(...checkValue({ ...f.item, required: true }, x, row))
      }
      break
  }
  return out
}

/** A value as read on screen: choices by their label, yes/no, fractions also as a percentage. */
export function display(f: SchemaField | null | undefined, v: Json | undefined): string {
  if (v === undefined || v === null || v === '') return '—'
  if (!f) return typeof v === 'object' ? JSON.stringify(v) : String(v)
  switch (f.kind) {
    case 'BOOLEAN':
      return v ? 'Yes' : 'No'
    case 'ENUM':
      return f.options.find((o) => o.value === v)?.label ?? String(v)
    case 'NUMBER': case 'INTEGER':
      if (typeof v === 'number' && f.unit === 'fraction') return `${plain(v)} (${plain(v * 100)}%)`
      if (typeof v === 'number' && f.unit === 'percent') return `${plain(v)}%`
      if (typeof v === 'number' && f.unit && f.unit !== 'pesos') return `${plain(v)} ${f.unit}`
      return typeof v === 'number' ? plain(v) : String(v)
    case 'LIST':
      return Array.isArray(v) ? (v.length ? v.map((x) => display(f.item, x)).join(', ') : '(none)') : String(v)
    case 'MAP':
      return isObj(v) ? Object.entries(v).map(([k, x]) => `${display(f.key, k)}: ${display(f.item, x)}`).join('; ') || '(none)' : String(v)
    case 'OBJECT': case 'TABLE':
      return JSON.stringify(v)
    default:
      return String(v)
  }
}

export interface FieldChange {
  field: string
  before: string
  after: string
}

/** The field that names a table's rows (its first distinct field), so rows are matched by it rather than by position. */
function rowKey(f: SchemaField): SchemaField | undefined {
  return f.fields.find((c) => c.unique && ['TEXT', 'PICK', 'ENUM'].includes(c.kind))
}

/** Field-by-field differences between two values of a setting, labelled by field and row ("Taxes › WC158 › Rate"). */
export function diffValues(f: SchemaField, a: Json | undefined, b: Json | undefined, where = ''): FieldChange[] {
  const label = f.label || f.name
  const here = label ? (where ? `${where} › ${label}` : label) : where
  const out: FieldChange[] = []
  if (f.kind === 'OBJECT' && (isObj(a) || isObj(b))) {
    const x = isObj(a) ? a : {}
    const y = isObj(b) ? b : {}
    for (const c of f.fields) out.push(...diffValues(c, x[c.name], y[c.name], here))
    return out
  }
  if (f.kind === 'TABLE' && (Array.isArray(a) || Array.isArray(b))) {
    const x = (Array.isArray(a) ? a : []).filter(isObj)
    const y = (Array.isArray(b) ? b : []).filter(isObj)
    const k = rowKey(f)
    const id = (row: Obj, i: number) => (k && !blank(row[k.name]) ? display(k, row[k.name]) : `row ${i + 1}`)
    const left = new Map(x.map((r, i) => [id(r, i), r]))
    const right = new Map(y.map((r, i) => [id(r, i), r]))
    for (const [rid, r] of left) {
      const other = right.get(rid)
      if (!other) out.push({ field: `${here} › ${rid}`, before: summary(f, r), after: '(removed)' })
      else for (const c of f.fields) out.push(...diffValues(c, r[c.name], other[c.name], `${here} › ${rid}`))
    }
    for (const [rid, r] of right) if (!left.has(rid)) out.push({ field: `${here} › ${rid}`, before: '(not there)', after: summary(f, r) })
    if (out.length === 0 && k && x.map((r, i) => id(r, i)).join() !== y.map((r, i) => id(r, i)).join()) {
      out.push({ field: `${here} (order)`, before: x.map((r, i) => id(r, i)).join(', '), after: y.map((r, i) => id(r, i)).join(', ') })
    }
    return out
  }
  if (f.kind === 'MAP' && (isObj(a) || isObj(b))) {
    const x = isObj(a) ? a : {}
    const y = isObj(b) ? b : {}
    for (const key of [...new Set([...Object.keys(x), ...Object.keys(y)])]) {
      const p = display(f.item, x[key])
      const q = display(f.item, y[key])
      if (p !== q) out.push({ field: `${here} › ${display(f.key, key)}`, before: key in x ? p : '(not there)', after: key in y ? q : '(removed)' })
    }
    return out
  }
  const p = display(f, a)
  const q = display(f, b)
  if (p !== q) out.push({ field: here || 'Value', before: p, after: q })
  return out
}

function summary(f: SchemaField, row: Obj): string {
  return f.fields.filter((c) => !blank(row[c.name]) && !['TABLE', 'OBJECT'].includes(c.kind)).slice(0, 4)
    .map((c) => `${c.label}: ${display(c, row[c.name])}`).join('; ')
}

/** Differences between two stored values (text); a value that is not JSON is compared as text. */
export function diffTexts(f: SchemaField | undefined, a: string, b: string): FieldChange[] {
  const x = parseJson(a)
  const y = parseJson(b)
  if (!f || x === undefined || y === undefined) return a === b ? [] : [{ field: 'Value', before: a, after: b }]
  return diffValues(f, x, y)
}

/** The Settings group each module page links to ("Settings" beside its title). */
export const SETTINGS_GROUP_OF_PAGE: Record<string, string> = {
  '/journals': 'GL', '/ledgers': 'GL', '/periods': 'GL', '/accounts': 'GL', '/statements': 'GL', '/coa-statements': 'GL', '/financial-reports': 'GL',
  '/pfrs': 'GL', '/recurring-journals': 'GL', '/foreign-currency': 'GL', '/cost-allocation': 'GL', '/property': 'GL', '/posting-rules': 'GL',
  '/receivables': 'AR', '/employee-receivables': 'AR',
  '/payables': 'AP', '/payment-processing': 'AP', '/tax-compliance': 'AP', '/suppliers': 'AP', '/ap-ledger': 'AP', '/payment-requests': 'AP',
  '/expense-schedules': 'AP', '/supplier-confirmations': 'AP', '/procurement': 'AP',
  '/cash': 'CASH', '/checks': 'CASH', '/check-preparation': 'CASH', '/bank-reconciliation': 'CASH', '/petty-cash': 'CASH', '/cash-position': 'CASH',
  '/cash-check-reports': 'CASH', '/cash-exceptions': 'CASH',
  '/billing': 'BILLING',
  '/budget': 'BUDGET', '/inventory': 'BUDGET',
  '/revenue': 'REVENUE',
  '/notifications': 'NOTIFICATIONS', '/notification-delivery': 'NOTIFICATIONS',
  '/integrations': 'INTEGRATIONS', '/imports': 'INTEGRATIONS',
  '/operations': 'SYSTEM', '/numbering': 'SYSTEM', '/records-retention': 'SYSTEM',
}

/** The file a setting is exported to and imported from. */
export interface SettingFile {
  setting: string
  title?: string
  scopeRef?: string
  effectiveFrom?: string
  value: Json
}

export function settingFile(key: string, title: string, value: string, scopeRef = '', effectiveFrom?: string): SettingFile {
  return { setting: key, title, scopeRef, effectiveFrom, value: parseJson(value) ?? value }
}

/** Reads an imported file; refuses one made for another setting. */
export function readSettingFile(text: string, key: string): { value: string; effectiveFrom?: string } {
  const f = parseJson(text)
  if (!isObj(f) || !('value' in f)) throw new Error('This is not a settings file exported from Settings.')
  if (f.setting !== key) throw new Error(`This file holds the setting “${String(f.setting)}”, not this one.`)
  const v = f.value
  return { value: typeof v === 'string' ? v : JSON.stringify(v), effectiveFrom: typeof f.effectiveFrom === 'string' ? f.effectiveFrom : undefined }
}
