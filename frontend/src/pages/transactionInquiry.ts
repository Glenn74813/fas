// Transaction inquiry (TOR 7.6; increment 82): the criteria of the screen turned into a query over the posted journal
// lines (the ad hoc report records "General ledger: posted journal lines") and back, so a query can be saved and
// opened again. Every criterion left blank is not applied; the others are combined (all must hold).

import type { AdHocDefinition, AdHocFilter } from '../api/types'

export interface InquiryCriteria {
  batch: string
  journalNo: string
  sourceRef: string
  accountCode: string
  accountName: string
  accountTypes: string[]
  fund: string
  office: string
  sourceModule: string
  preparedBy: string
  approvedBy: string
  party: string
  description: string
  documentFrom: string
  documentTo: string
  amountMin: string
  amountMax: string
  status: string
}

export const EMPTY_CRITERIA: InquiryCriteria = {
  batch: '', journalNo: '', sourceRef: '', accountCode: '', accountName: '', accountTypes: [], fund: '', office: '', sourceModule: '',
  preparedBy: '', approvedBy: '', party: '', description: '', documentFrom: '', documentTo: '', amountMin: '', amountMax: '', status: '',
}

export const DATASET = 'GL_LINES'

/** The columns shown, in order; the journal's ID (last) opens the journal and is not shown. */
export const COLUMNS = ['postingDate', 'documentDate', 'journalNo', 'sourceModule', 'sourceRef', 'importBatch', 'accountCode', 'accountName', 'fund',
  'officeName', 'particulars', 'subledgerRef', 'preparedBy', 'approvedBy', 'debit', 'credit', 'journalId'] as const

/** A text criterion: the field and how it is matched. */
const TEXT: [keyof InquiryCriteria, string, string][] = [
  ['batch', 'importBatch', 'CONTAINS'],
  ['journalNo', 'journalNo', 'CONTAINS'],
  ['sourceRef', 'sourceRef', 'CONTAINS'],
  ['accountCode', 'accountCode', 'STARTS_WITH'],
  ['accountName', 'accountName', 'CONTAINS'],
  ['fund', 'fund', 'EQ'],
  ['office', 'officeName', 'CONTAINS'],
  ['sourceModule', 'sourceModule', 'EQ'],
  ['preparedBy', 'preparedBy', 'CONTAINS'],
  ['approvedBy', 'approvedBy', 'CONTAINS'],
  ['party', 'subledgerRef', 'CONTAINS'],
  ['description', 'journalDescription', 'CONTAINS'],
  ['status', 'journalStatus', 'EQ'],
]

export function toFilters(c: InquiryCriteria): AdHocFilter[] {
  const out: AdHocFilter[] = []
  for (const [key, field, op] of TEXT) {
    const v = String(c[key] ?? '').trim()
    if (v) out.push({ field, op, values: [v] })
  }
  if (c.accountTypes.length > 0) out.push({ field: 'accountType', op: 'IN', values: c.accountTypes })
  if (c.documentFrom && c.documentTo) out.push({ field: 'documentDate', op: 'BETWEEN', values: [c.documentFrom, c.documentTo] })
  else if (c.documentFrom) out.push({ field: 'documentDate', op: 'ON_OR_AFTER', values: [c.documentFrom] })
  else if (c.documentTo) out.push({ field: 'documentDate', op: 'ON_OR_BEFORE', values: [c.documentTo] })
  const min = c.amountMin.replace(/,/g, '').trim()
  const max = c.amountMax.replace(/,/g, '').trim()
  if (min && max) out.push({ field: 'lineAmount', op: 'BETWEEN', values: [min, max] })
  else if (min) out.push({ field: 'lineAmount', op: 'GTE', values: [min] })
  else if (max) out.push({ field: 'lineAmount', op: 'LTE', values: [max] })
  return out
}

/** The query sent to the server: the lines matching every criterion, oldest first. */
export function toDefinition(c: InquiryCriteria): AdHocDefinition {
  return {
    dataset: DATASET,
    columns: COLUMNS.map((field) => ({ field, aggregate: null, bucket: null })),
    filters: toFilters(c),
    sort: [{ column: 0, direction: 'ASC' }, { column: 2, direction: 'ASC' }],
  }
}

/** A saved query back into the criteria; filters the screen does not offer are returned apart. */
export function fromFilters(filters: AdHocFilter[]): { criteria: InquiryCriteria; other: AdHocFilter[] } {
  const c: InquiryCriteria = { ...EMPTY_CRITERIA, accountTypes: [] }
  const other: AdHocFilter[] = []
  for (const f of filters) {
    const text = TEXT.find(([, field, op]) => field === f.field && op === f.op)
    if (text) { (c as unknown as Record<string, string>)[text[0]] = f.values[0] ?? ''; continue }
    if (f.field === 'accountType' && f.op === 'IN') { c.accountTypes = [...f.values]; continue }
    if (f.field === 'documentDate') {
      if (f.op === 'BETWEEN') { c.documentFrom = f.values[0] ?? ''; c.documentTo = f.values[1] ?? ''; continue }
      if (f.op === 'ON_OR_AFTER') { c.documentFrom = f.values[0] ?? ''; continue }
      if (f.op === 'ON_OR_BEFORE') { c.documentTo = f.values[0] ?? ''; continue }
    }
    if (f.field === 'lineAmount') {
      if (f.op === 'BETWEEN') { c.amountMin = f.values[0] ?? ''; c.amountMax = f.values[1] ?? ''; continue }
      if (f.op === 'GTE') { c.amountMin = f.values[0] ?? ''; continue }
      if (f.op === 'LTE') { c.amountMax = f.values[0] ?? ''; continue }
    }
    other.push(f)
  }
  return { criteria: c, other }
}

/** How many criteria are set, for the heading of the results. */
export function criteriaCount(c: InquiryCriteria): number {
  return toFilters(c).length
}
