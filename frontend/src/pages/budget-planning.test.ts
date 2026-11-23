import { describe, expect, it } from 'vitest'
import { PRESETS, proposalLines, utilizationQuery } from './BudgetPlanning'

describe('budget planning', () => {
  it('builds the utilization query of each TOR 21.6 report', () => {
    const r = PRESETS.registry
    expect(utilizationQuery(2026, 1, 5, 'OPERATING', r.groupBy, r.classes))
      .toBe('year=2026&fromMonth=1&toMonth=5&fund=OPERATING&groupBy=FUND&groupBy=CLASS&classes=PS&classes=MOOE&classes=CO')
    expect(utilizationQuery(2026, 4, 4, '', PRESETS.monthly.groupBy, null)).toBe('year=2026&fromMonth=4&toMonth=4&groupBy=FUND&groupBy=ACCOUNT')
  })

  it('sends months only when phased by percentage or month', () => {
    const base = { kind: 'EXPENSE', fundCode: 'OPERATING', orgUnitId: 'u', accountCode: ' 5-01 ', annualAmount: '1200', basis: '' }
    const [even, pct] = proposalLines([{ ...base, phasing: 'EVEN', months: Array(12).fill('') }, { ...base, phasing: 'PERCENT', months: ['100', ...Array(11).fill('')] }])
    expect(even!.months).toBeNull()
    expect(even!.accountCode).toBe('5-01')
    expect(pct!.months).toEqual(['100', ...Array(11).fill('0')])
  })
})
