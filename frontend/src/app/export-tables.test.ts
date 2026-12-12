import { describe, expect, it } from 'vitest'
import { changeAgainst, drillQuery, ledgerLink } from './Drilldown'
import { collectSheets, columnKind, parseCell, tableToSheet } from './exportTables'

describe('export of what a screen shows (TOR 7.8)', () => {
  it('reads amounts, credits, percentages and dates as numbers and dates', () => {
    expect(parseCell('1,234.50')).toEqual({ value: 1234.5, kind: 'AMOUNT' })
    expect(parseCell('₱12,000.00')).toEqual({ value: 12000, kind: 'AMOUNT' })
    expect(parseCell('(500.00)')).toEqual({ value: -500, kind: 'AMOUNT' })
    expect(parseCell('2,500.00 Cr')).toEqual({ value: -2500, kind: 'AMOUNT' })
    expect(parseCell('2,500.00 Dr')).toEqual({ value: 2500, kind: 'AMOUNT' })
    expect(parseCell('12.5%')).toEqual({ value: 0.125, kind: 'PERCENT' })
    expect(parseCell('2026-12-31')).toEqual({ value: '2026-12-31', kind: 'DATE' })
    expect(parseCell('12/31/2026')).toEqual({ value: '2026-12-31', kind: 'DATE' })
    expect(parseCell('7')).toEqual({ value: 7, kind: 'NUMBER' })
  })

  it('keeps codes as text so their digits stay', () => {
    expect(parseCell('10101010')).toEqual({ value: '10101010', kind: 'TEXT' })
    expect(parseCell('0012')).toEqual({ value: '0012', kind: 'TEXT' })
    expect(parseCell('101', true)).toEqual({ value: '101', kind: 'TEXT' })
    expect(parseCell('1-01-01-010')).toEqual({ value: '1-01-01-010', kind: 'TEXT' })
    expect(parseCell('JEV-2026-000123')).toEqual({ value: 'JEV-2026-000123', kind: 'TEXT' })
    expect(parseCell('—')).toEqual({ value: null, kind: 'TEXT' })
  })

  it('types a column by most of its cells', () => {
    expect(columnKind([parseCell('1.00'), parseCell('2.00'), parseCell('')])).toBe('AMOUNT')
    expect(columnKind([parseCell('Cash'), parseCell('1.00'), parseCell('Bank')])).toBe('TEXT')
  })

  it('turns a table into a sheet with its header, padded spans and typed cells', () => {
    document.body.innerHTML = `<main><table aria-label="Trial balance"><thead><tr><th>Account</th><th>Title</th><th>Debit</th></tr></thead>
      <tbody><tr><td>10101010</td><td>Cash <button>Edit</button></td><td>1,000.00</td></tr>
      <tr><td colspan="2">Totals</td><td>1,000.00</td></tr></tbody></table></main>`
    const sheet = tableToSheet(document.querySelector('table')!, 'x')
    expect(sheet.name).toBe('Trial balance')
    expect(sheet.columns).toEqual([{ label: 'Account', kind: 'TEXT' }, { label: 'Title', kind: 'TEXT' }, { label: 'Debit', kind: 'AMOUNT' }])
    expect(sheet.rows).toEqual([['10101010', 'Cash', 1000], ['Totals', null, 1000]])
    expect(collectSheets(document, 'Ledgers')).toHaveLength(1)
  })
})

describe('drilldown (TOR 7.2, 7.4, 7.7)', () => {
  it('keeps the report filters on the way down', () => {
    const q = new URLSearchParams(drillQuery({ code: 'COA_SFP', year: 2026, period: 6, fund: 'PRIZE', params: { dimensionUnitId: 'u1', dimensionAsOf: 'REPORT_DATE' } }, 40))
    expect(Object.fromEntries(q)).toEqual({ code: 'COA_SFP', lineNo: '40', year: '2026', period: '6', fund: 'PRIZE', dimensionUnitId: 'u1', dimensionAsOf: 'REPORT_DATE' })
    expect(ledgerLink('10101010', '2026-01-01', '2026-06-30', { fund: 'PRIZE', params: { dimensionUnitId: 'u1' } }))
      .toBe('/ledgers?tab=gl&account=10101010&from=2026-01-01&to=2026-06-30&fund=PRIZE&dimensionUnitId=u1')
  })

  it('works out the change against the year before', () => {
    expect(changeAgainst(1200, 1000)).toEqual({ amount: 200, percent: 20 })
    expect(changeAgainst(-300, -200)).toEqual({ amount: -100, percent: -50 })
    expect(changeAgainst(500, 0)).toEqual({ amount: 500, percent: null })
    expect(changeAgainst(null, 10)).toBeNull()
  })
})
