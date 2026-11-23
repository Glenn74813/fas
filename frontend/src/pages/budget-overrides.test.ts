import { describe, expect, it } from 'vitest'
import { manilaYear, shortfall, sourceLabel, stageLabel } from './BudgetPage'
import { supplierStatusLabel } from './SuppliersPage'

describe('budget overrides', () => {
  it('asks for what the charge goes beyond the available amount', () => {
    expect(shortfall(1500, 1000)).toBe(500)
    expect(shortfall(1500, -200)).toBe(1500) // an overdrawn line has nothing available
    expect(shortfall(800, 1000)).toBe(0)
    expect(shortfall(100.1, null)).toBe(100.1)
  })

  it('counts an override in the Manila year it was requested', () => {
    expect(manilaYear('2026-12-31T17:00:00Z')).toBe(2027)
    expect(manilaYear('2026-12-31T15:00:00Z')).toBe(2026)
  })

  it('names document types and stages in words', () => {
    expect(sourceLabel('DISBURSEMENT_VOUCHER')).toBe('Voucher')
    expect(sourceLabel('AP_DV')).toBe('Voucher')
    expect(sourceLabel('SOME_NEW_TYPE')).toBe('Some new type')
    expect(stageLabel('PRE_COMMITMENT')).toBe('pre-committed')
    expect(stageLabel(null)).toBe('available')
    expect(supplierStatusLabel('ON_HOLD')).toBe('On hold')
  })
})
