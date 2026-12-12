import { describe, expect, it } from 'vitest'
import { datedQuery, percent, presets, yearEarlier } from './datedReports'

describe('date-driven reports', () => {
  it('builds the query with comparisons, office and dimension', () => {
    const q = datedQuery({ from: '2026-01-01', to: '2026-03-31', frequency: 'MONTHLY', compare: ['2025-03-31', ''], fund: 'CHARITY',
      orgUnitId: 'u1', subUnits: true, eliminate: false, dimension: { dimensionUnitId: 'd1', dimensionAsOf: 'CURRENT' } }, { level: '2' })
    const p = new URLSearchParams(q)
    expect(p.getAll('compare')).toEqual(['2025-03-31'])
    expect(p.get('fund')).toBe('CHARITY')
    expect(p.get('subUnits')).toBe('true')
    expect(p.get('eliminate')).toBe('false')
    expect(p.get('dimensionUnitId')).toBe('d1')
    expect(p.get('level')).toBe('2')
  })

  it('offers calendar shortcuts', () => {
    const p = presets('2026-08-15')
    expect(p.find((x) => x.label === 'Last month')).toMatchObject({ from: '2026-07-01', to: '2026-07-31' })
    expect(p.find((x) => x.label === 'This quarter to date')?.from).toBe('2026-07-01')
    expect(p.find((x) => x.label === 'This half to date')?.from).toBe('2026-07-01')
    expect(p.find((x) => x.label === 'Last year')).toMatchObject({ from: '2025-01-01', to: '2025-12-31' })
  })

  it('compares with a year earlier and shows percentages', () => {
    expect(yearEarlier('2028-02-29')).toBe('2027-02-28')
    expect(yearEarlier('2026-12-31')).toBe('2025-12-31')
    expect(percent(null)).toBe('—')
    expect(percent(275)).toBe('275.00%')
  })
})
