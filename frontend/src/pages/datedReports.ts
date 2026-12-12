// Date-driven financial reports (TOR 6.1, 6.3, 6.5, 6.10): the filters a user picks, turned into the query string of
// /api/v1/reports/dated/..., and the period shortcuts offered on the screen.

export interface DatedColumn { label: string; from: string; to: string; kind: 'PERIOD' | 'TOTAL' | 'COMPARISON' }
export interface DatedLine { lineNo: number; label: string; kind: 'HEADER' | 'ACCOUNTS' | 'TOTAL'; amounts: (number | null)[]; components: (number | null)[] | null }
export interface DatedVariance { label: string; column: number; against: number; amounts: (number | null)[]; percents: (number | null)[] }
export interface DatedElimination { accountCode: string; accountName: string; amounts: number[] }
export interface FundLegalShare {
  fundCode: string; legalShare: number; ceiling: boolean; allocation: number; totalAllocation: number; actualShare: number | null
  legalAmount: number; difference: number; utilization: number; withinCeiling: boolean | null; basis: string; allocationAccounts: string[]
}
export interface DatedStatement {
  code: string; name: string; basis: string; source: 'COA' | 'APPROVED_LAYOUT' | 'DEFAULT_FORMAT'; layoutEffectiveFrom: string | null
  from: string; to: string; frequency: string; fundCode: string | null; fundName: string; coverage: string
  columns: DatedColumn[]; lines: DatedLine[]; variances: DatedVariance[]; unmappedAccounts: string[]
  eliminations: DatedElimination[]; reciprocalDifference: number[]; legal: FundLegalShare | null
  /** The components of equity (SCE matrix) over the whole range; empty for statements without them. */
  components: string[]
}
export interface DatedDefinition { code: string; name: string; basis: string; group: string }
export interface DatedTrialBalanceRow {
  group: string | null; accountCode: string | null; accountName: string; accountType: string; level: number
  opening: number; debit: number; credit: number; closing: number; columns: number[]; abnormal: boolean
}
export interface DatedTrialBalance {
  from: string; to: string; frequency: string; fundCode: string | null; fundName: string; coverage: string; stage: string; level: number
  groupBy: string; columns: DatedColumn[]; rows: DatedTrialBalanceRow[]; groups: { group: string; debit: number; credit: number }[]
  totalDebit: number; totalCredit: number; periodDebit: number; periodCredit: number; balanced: boolean; variances: DatedVariance[]
  eliminations: DatedElimination[]; reciprocalDifference: number[]; maxLevel: number
}

export const FREQUENCIES: [string, string][] = [
  ['NONE', 'One column for the dates'],
  ['DAILY', 'Daily'],
  ['MONTHLY', 'Monthly'],
  ['QUARTERLY', 'Quarterly'],
  ['SEMI_ANNUAL', 'Semi-annual'],
  ['YEARLY', 'Yearly'],
]

export interface DatedFilters {
  from: string
  to: string
  frequency: string
  compare: string[]
  fund: string
  orgUnitId: string
  subUnits: boolean
  eliminate: boolean
  dimension: Record<string, string>
}

/** The query string for the filters; blank comparison dates are left out. */
export function datedQuery(f: DatedFilters, extra: Record<string, string> = {}): string {
  const q = new URLSearchParams({ from: f.from, to: f.to, frequency: f.frequency })
  f.compare.filter((d) => /^\d{4}-\d{2}-\d{2}$/.test(d)).forEach((d) => q.append('compare', d))
  if (f.fund) q.set('fund', f.fund)
  if (f.orgUnitId) {
    q.set('orgUnitId', f.orgUnitId)
    if (f.subUnits) q.set('subUnits', 'true')
  }
  q.set('eliminate', String(f.eliminate))
  Object.entries(f.dimension).forEach(([k, v]) => q.set(k, v))
  Object.entries(extra).forEach(([k, v]) => q.set(k, v))
  return q.toString()
}

function iso(d: Date): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

/** Ranges offered as shortcuts, relative to {@code today} (yyyy-mm-dd). */
export function presets(today: string): { label: string; from: string; to: string }[] {
  const [y, m, d] = today.split('-').map(Number) as [number, number, number]
  const q = Math.floor((m - 1) / 3)
  const half = m <= 6 ? 0 : 1
  return [
    { label: 'Today', from: today, to: today },
    { label: 'This month to date', from: iso(new Date(y, m - 1, 1)), to: today },
    { label: 'Last month', from: iso(new Date(y, m - 2, 1)), to: iso(new Date(y, m - 1, 0)) },
    { label: 'This quarter to date', from: iso(new Date(y, q * 3, 1)), to: today },
    { label: 'This half to date', from: iso(new Date(y, half * 6, 1)), to: today },
    { label: 'This year to date', from: iso(new Date(y, 0, 1)), to: iso(new Date(y, m - 1, d)) },
    { label: 'Last year', from: iso(new Date(y - 1, 0, 1)), to: iso(new Date(y - 1, 11, 31)) },
  ]
}

/** The same date a year earlier (29 February becomes 28 February), the usual comparison. */
export function yearEarlier(date: string): string {
  const [y, m, d] = date.split('-').map(Number) as [number, number, number]
  const last = new Date(y - 1, m, 0).getDate()
  return iso(new Date(y - 1, m - 1, Math.min(d, last)))
}

/** A variance percentage for the screen: '—' when there is nothing to compare with. */
export function percent(p: number | null | undefined): string {
  return p === null || p === undefined ? '—' : `${p.toFixed(2)}%`
}
