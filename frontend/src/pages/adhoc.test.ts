import { describe, expect, it } from 'vitest'
import type { AdHocDataset, AdHocDefinition, AdHocResult } from '../api/types'
import { cleanDefinition, humanize, isGrouped, moveColumn, newDefinition, operatorLabel, operatorsOf, removeColumn, summariesFor, summaryLabel, toggleSort, valueCount } from './adhoc'
import { additiveMeasuresOf, dimensionsOf, pivot, series } from './adhoc'

const ds: AdHocDataset = {
  code: 'GL_LINES', name: 'GL', description: '', periodField: 'postingDate', defaultFields: ['postingDate', 'accountCode', 'debit'],
  fields: [
    { key: 'postingDate', label: 'Posting date', kind: 'DATE', choices: [], operators: ['BETWEEN', 'EQ', 'NOT_BLANK'] },
    { key: 'accountCode', label: 'Account code', kind: 'TEXT', choices: [], operators: ['NOT_IN', 'CONTAINS', 'EQ', 'IN'] },
    { key: 'debit', label: 'Debit', kind: 'AMOUNT', choices: [], operators: ['GT', 'EQ'] },
  ],
}

describe('ad hoc report builder', () => {
  it('starts from the default fields with nothing filtered or sorted', () => {
    const d = newDefinition(ds)
    expect(d.columns.map((c) => c.field)).toEqual(['postingDate', 'accountCode', 'debit'])
    expect(d.filters).toEqual([])
    expect(isGrouped(d)).toBe(false)
  })

  it('offers summaries and conditions that fit the kind of field', () => {
    expect(summariesFor('AMOUNT')).toEqual(['SUM', 'AVG', 'MIN', 'MAX', 'COUNT'])
    expect(summariesFor('TEXT')).toEqual(['COUNT'])
    expect(summaryLabel('MIN', 'DATE')).toBe('Earliest')
    expect(summaryLabel('MIN', 'AMOUNT')).toBe('Lowest')
    expect(operatorsOf(ds.fields[1])).toEqual(['EQ', 'IN', 'NOT_IN', 'CONTAINS'])
    expect(operatorLabel('EQ', 'DATE')).toBe('is on')
    expect(operatorLabel('NOT_IN')).toBe('is none of')
    expect([valueCount('BLANK'), valueCount('EQ'), valueCount('BETWEEN'), valueCount('IN')]).toEqual([0, 1, 2, 'list'])
    expect(humanize('PENDING_APPROVAL')).toBe('Pending approval')
  })

  it('keeps the sort on its column when columns move or go', () => {
    let d: AdHocDefinition = { ...newDefinition(ds), sort: [{ column: 2, direction: 'DESC' }] }
    d = moveColumn(d, 2, -1)
    expect(d.columns.map((c) => c.field)).toEqual(['postingDate', 'debit', 'accountCode'])
    expect(d.sort).toEqual([{ column: 1, direction: 'DESC' }])
    expect(moveColumn(d, 0, -1)).toBe(d)
    expect(removeColumn(d, 0).sort).toEqual([{ column: 0, direction: 'DESC' }])
    expect(removeColumn(d, 1).sort).toEqual([])
  })

  it('toggles a column between ascending and descending', () => {
    const d = newDefinition(ds)
    const once = toggleSort(d, 1)
    expect(once.sort).toEqual([{ column: 1, direction: 'ASC' }])
    expect(toggleSort(once, 1).sort).toEqual([{ column: 1, direction: 'DESC' }])
    expect(toggleSort(toggleSort(once, 1), 0).sort).toEqual([{ column: 0, direction: 'ASC' }])
  })

  it('sends lists split on commas and only the values a condition takes', () => {
    const d = cleanDefinition({
      ...newDefinition(ds),
      columns: [{ field: 'postingDate', aggregate: null, bucket: 'MONTH' }, { field: 'debit', aggregate: 'SUM', bucket: 'MONTH' }, { field: '', aggregate: 'COUNT', bucket: null }],
      filters: [
        { field: 'accountCode', op: 'IN', values: [' 1-01, 1-02 ,', ''] },
        { field: 'debit', op: 'GT', values: [' 100 ', 'stale'] },
        { field: 'postingDate', op: 'NOT_BLANK', values: ['x'] },
      ],
    })
    expect(d.columns).toEqual([{ field: 'postingDate', aggregate: null, bucket: 'MONTH' }, { field: 'debit', aggregate: 'SUM', bucket: null }, { field: null, aggregate: 'COUNT', bucket: null }])
    expect(d.filters.map((f) => f.values)).toEqual([['1-01', '1-02'], ['100'], []])
  })
})


const grouped: AdHocResult = {
  dataset: 'GL_LINES', datasetName: 'GL', from: '2026-01-01', to: '2026-12-31', grouped: true, truncated: false, limit: 5000, totals: null,
  columns: [{ label: 'Fund', kind: 'TEXT', total: false }, { label: 'Month', kind: 'TEXT', total: false },
    { label: 'Total debit', kind: 'AMOUNT', total: true }, { label: 'Average debit', kind: 'AMOUNT', total: false }],
  rows: [['OPERATING', '2026-01', 100, 50], ['OPERATING', '2026-02', 40.1, 40], ['PRIZE', '2026-01', 7, 7], [null, '2026-02', 2.2, 2.2]],
}

describe('pivot and chart', () => {
  it('cross-tabulates one group column across with totals', () => {
    expect(dimensionsOf(grouped)).toEqual([0, 1])
    expect(additiveMeasuresOf(grouped)).toEqual([2]) // averages do not add up
    const p = pivot(grouped, 1, 2)
    expect(p.across).toEqual(['2026-01', '2026-02'])
    expect(p.rowLabels).toEqual([['OPERATING'], ['PRIZE'], ['(blank)']])
    expect(p.cells).toEqual([[100, 40.1], [7, 0], [0, 2.2]])
    expect(p.rowTotals).toEqual([140.1, 7, 2.2])
    expect(p.columnTotals).toEqual([107, 42.3])
    expect(p.total).toBe(149.3)
    expect(p.folded).toBe(false)
  })

  it('folds a long list of values across into Other, and charts the largest first', () => {
    const many = { ...grouped, rows: Array.from({ length: 30 }, (_, i) => ['F', `M${i}`, i + 1, 0] as (string | number | null)[]) }
    const p = pivot(many, 1, 2)
    expect(p.across).toHaveLength(24)
    expect(p.across.at(-1)).toBe('Other')
    expect(p.total).toBe(465)
    expect(series(grouped, 0, 2)).toEqual([{ label: 'OPERATING', value: 140.1 }, { label: 'PRIZE', value: 7 }, { label: '(blank)', value: 2.2 }])
    expect(series(many, 1, 2, 3)).toEqual([{ label: 'M29', value: 30 }, { label: 'M28', value: 29 }, { label: 'Others', value: 406 }])
  })
})
