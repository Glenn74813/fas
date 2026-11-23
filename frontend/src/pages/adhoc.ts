import type { AdHocColumn, AdHocDataset, AdHocDefinition, AdHocField, AdHocFilter, AdHocResult } from '../api/types'

// The ad hoc report builder's rules in plain functions (MP-5.6-21). The server checks every one again; these only
// keep the form to choices the server accepts.

export const SUMMARY_LABELS: Record<string, string> = { SUM: 'Total', AVG: 'Average', MIN: 'Lowest', MAX: 'Highest', COUNT: 'Count' }
export const BUCKET_LABELS: Record<string, string> = { DAY: 'Day', MONTH: 'Month', QUARTER: 'Quarter', YEAR: 'Year' }

/** The summaries a field of this kind can take. */
export function summariesFor(kind: AdHocField['kind'] | undefined): string[] {
  if (kind === 'AMOUNT') return ['SUM', 'AVG', 'MIN', 'MAX', 'COUNT']
  if (kind === 'DATE') return ['MIN', 'MAX', 'COUNT']
  return ['COUNT']
}

/** The summary's name for this kind of field (dates are earliest and latest, not lowest and highest). */
export function summaryLabel(aggregate: string, kind: AdHocField['kind'] | undefined): string {
  if (kind === 'DATE' && aggregate === 'MIN') return 'Earliest'
  if (kind === 'DATE' && aggregate === 'MAX') return 'Latest'
  return SUMMARY_LABELS[aggregate] ?? aggregate
}

const OPERATOR_LABELS: Record<string, string> = {
  EQ: 'is', NE: 'is not', IN: 'is one of', NOT_IN: 'is none of', CONTAINS: 'contains', STARTS_WITH: 'starts with',
  BLANK: 'is blank', NOT_BLANK: 'is not blank', ON_OR_AFTER: 'on or after', ON_OR_BEFORE: 'on or before', BETWEEN: 'between',
  GT: 'more than', GTE: 'at least', LT: 'less than', LTE: 'at most',
}
const OPERATOR_ORDER = ['EQ', 'NE', 'IN', 'NOT_IN', 'CONTAINS', 'STARTS_WITH', 'ON_OR_AFTER', 'ON_OR_BEFORE', 'GT', 'GTE', 'LT', 'LTE', 'BETWEEN', 'BLANK', 'NOT_BLANK']

export function operatorLabel(op: string, kind?: AdHocField['kind']): string {
  if (kind === 'DATE' && op === 'EQ') return 'is on'
  return OPERATOR_LABELS[op] ?? op
}

/** A field's operators in a natural order. */
export function operatorsOf(field: AdHocField | undefined): string[] {
  if (!field) return []
  return [...field.operators].sort((a, b) => OPERATOR_ORDER.indexOf(a) - OPERATOR_ORDER.indexOf(b))
}

/** How many values a condition takes: none, one, two (a range) or a list. */
export function valueCount(op: string): 0 | 1 | 2 | 'list' {
  if (op === 'BLANK' || op === 'NOT_BLANK') return 0
  if (op === 'BETWEEN') return 2
  if (op === 'IN' || op === 'NOT_IN') return 'list'
  return 1
}

/** A code such as PENDING_APPROVAL as words: "Pending approval". */
export function humanize(code: string): string {
  const words = code.replace(/_/g, ' ').toLowerCase()
  return words.charAt(0).toUpperCase() + words.slice(1)
}

export function newDefinition(ds: AdHocDataset): AdHocDefinition {
  return { dataset: ds.code, columns: ds.defaultFields.map((field) => ({ field, aggregate: null, bucket: null })), filters: [], sort: [] }
}

export function newFilter(ds: AdHocDataset): AdHocFilter {
  const field = ds.fields.find((f) => f.kind === 'TEXT') ?? ds.fields[0]!
  return { field: field.key, op: operatorsOf(field)[0] ?? 'EQ', values: [''] }
}

/** Whether the report summarises (any column has a summary), so the other columns group it. */
export function isGrouped(def: AdHocDefinition): boolean {
  return def.columns.some((c) => !!c.aggregate)
}

/** Moves a column, keeping the sort on the same column. */
export function moveColumn(def: AdHocDefinition, index: number, delta: number): AdHocDefinition {
  const to = index + delta
  if (to < 0 || to >= def.columns.length) return def
  const columns = [...def.columns]
  const [moved] = columns.splice(index, 1)
  columns.splice(to, 0, moved!)
  const map = (i: number) => (i === index ? to : i === to ? index : i)
  return { ...def, columns, sort: def.sort.map((s) => ({ ...s, column: map(s.column) })) }
}

/** Removes a column and any sort on it; later sorts shift down. */
export function removeColumn(def: AdHocDefinition, index: number): AdHocDefinition {
  return {
    ...def,
    columns: def.columns.filter((_, i) => i !== index),
    sort: def.sort.filter((s) => s.column !== index).map((s) => ({ ...s, column: s.column > index ? s.column - 1 : s.column })),
  }
}

export function setColumn(def: AdHocDefinition, index: number, change: Partial<AdHocColumn>): AdHocDefinition {
  return { ...def, columns: def.columns.map((c, i) => (i === index ? { ...c, ...change } : c)) }
}

/** Sorting by a column: ascending first, then descending, then ascending again. One sort at a time. */
export function toggleSort(def: AdHocDefinition, column: number): AdHocDefinition {
  const current = def.sort[0]
  const direction = current && current.column === column && current.direction === 'ASC' ? 'DESC' : 'ASC'
  return { ...def, sort: [{ column, direction }] }
}

/** The definition as sent: list values split on commas, blanks dropped, everything trimmed. */
export function cleanDefinition(def: AdHocDefinition): AdHocDefinition {
  return {
    ...def,
    columns: def.columns.map((c) => ({ field: c.field || null, aggregate: c.aggregate || null, bucket: c.aggregate ? null : c.bucket || null })),
    filters: def.filters.map((f) => {
      const n = valueCount(f.op)
      const values = n === 'list' ? f.values.flatMap((v) => v.split(',')).map((v) => v.trim()).filter(Boolean)
        : n === 0 ? [] : f.values.slice(0, n).map((v) => v.trim())
      return { ...f, values }
    }),
  }
}

// --- pivot and chart views of a summarised result (TOR 22.2.2) ---

type Cell = string | number | null

/** The columns a grouped result is grouped by (not summed), and those that can be added up across groups. */
export function dimensionsOf(result: AdHocResult): number[] {
  return result.columns.map((c, i) => (c.kind === 'AMOUNT' || c.kind === 'COUNT' ? -1 : i)).filter((i) => i >= 0)
}

export function additiveMeasuresOf(result: AdHocResult): number[] {
  return result.columns.map((c, i) => ((c.kind === 'AMOUNT' || c.kind === 'COUNT') && c.total ? i : -1)).filter((i) => i >= 0)
}

export interface Pivot {
  rowLabels: string[][]
  across: string[]
  cells: number[][]
  rowTotals: number[]
  columnTotals: number[]
  total: number
  /** More than {@link PIVOT_MAX_COLUMNS} values across: the rest are added under "Other". */
  folded: boolean
}

export const PIVOT_MAX_COLUMNS = 24

const label = (v: Cell) => (v === null || v === undefined || v === '' ? '(blank)' : String(v))

/** Cross-tabulates a grouped result: one group column goes across, the others stay down, the measure fills the cells. */
export function pivot(result: AdHocResult, acrossColumn: number, measure: number): Pivot {
  const down = dimensionsOf(result).filter((i) => i !== acrossColumn)
  const totals = new Map<string, number>()
  for (const r of result.rows) totals.set(label(r[acrossColumn] ?? null), (totals.get(label(r[acrossColumn] ?? null)) ?? 0) + Number(r[measure] ?? 0))
  let across = [...totals.keys()].sort((a, b) => a.localeCompare(b, 'en', { numeric: true }))
  const folded = across.length > PIVOT_MAX_COLUMNS
  if (folded) {
    const keep = new Set([...totals.entries()].sort((a, b) => Math.abs(b[1]) - Math.abs(a[1])).slice(0, PIVOT_MAX_COLUMNS - 1).map((e) => e[0]))
    across = [...across.filter((a) => keep.has(a)), 'Other']
  }
  const col = (v: Cell) => { const l = label(v); const i = across.indexOf(l); return i >= 0 ? i : across.length - 1 }
  const rowIndex = new Map<string, number>()
  const rowLabels: string[][] = []
  const cells: number[][] = []
  for (const r of result.rows) {
    const key = down.map((i) => label(r[i] ?? null))
    const k = JSON.stringify(key)
    let ri = rowIndex.get(k)
    if (ri === undefined) {
      ri = rowLabels.length
      rowIndex.set(k, ri)
      rowLabels.push(key)
      cells.push(across.map(() => 0))
    }
    cells[ri]![col(r[acrossColumn] ?? null)]! += Number(r[measure] ?? 0)
  }
  const round = (n: number) => Math.round(n * 100) / 100
  const rowTotals = cells.map((c) => round(c.reduce((a, b) => a + b, 0)))
  const columnTotals = across.map((_, j) => round(cells.reduce((a, c) => a + c[j]!, 0)))
  return { rowLabels, across, cells: cells.map((c) => c.map(round)), rowTotals, columnTotals, total: round(rowTotals.reduce((a, b) => a + b, 0)), folded }
}

/** The measure added up per value of one group column, largest first; past {@code top} values the rest become "Others". */
export function series(result: AdHocResult, by: number, measure: number, top = 12): { label: string; value: number }[] {
  const sums = new Map<string, number>()
  for (const r of result.rows) sums.set(label(r[by] ?? null), (sums.get(label(r[by] ?? null)) ?? 0) + Number(r[measure] ?? 0))
  const sorted = [...sums.entries()].map(([l, v]) => ({ label: l, value: Math.round(v * 100) / 100 })).sort((a, b) => b.value - a.value)
  if (sorted.length <= top) return sorted
  const rest = sorted.slice(top - 1).reduce((a, b) => a + b.value, 0)
  return [...sorted.slice(0, top - 1), { label: 'Others', value: Math.round(rest * 100) / 100 }]
}
