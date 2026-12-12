import { describe, expect, it } from 'vitest'
import { dueState, lguTotals } from './TaxCompliancePage'

describe('BIR filing calendar', () => {
  it('marks returns past due, due within a week, or later', () => {
    expect(dueState('2026-12-10', '2026-12-11', false)).toBe('overdue')
    expect(dueState('2026-12-15', '2026-12-11', false)).toBe('soon')
    expect(dueState('2026-12-18', '2026-12-11', false)).toBe('soon')
    expect(dueState('2027-01-31', '2026-12-11', false)).toBe('later')
  })

  it('does not flag a return with nothing to pay', () => {
    expect(dueState('2026-01-10', '2026-12-11', true)).toBe('none')
  })
})

describe('LGU share totals', () => {
  it('adds each LGU\'s lines across games, largest first', () => {
    const totals = lguTotals([
      { lguName: 'Mandaluyong City', amount: 100.1 }, { lguName: 'Rizal', amount: 40 }, { lguName: 'Mandaluyong City', amount: 50.2 }, { lguName: null, amount: 9 },
    ])
    expect(totals).toEqual([{ lgu: 'Mandaluyong City', total: 150.3 }, { lgu: 'Rizal', total: 40 }])
  })
})
