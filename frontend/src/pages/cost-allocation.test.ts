import { describe, expect, it } from 'vitest'
import { basisText, ratioTotal } from './CostAllocationPage'

describe('cost allocation rule editor', () => {
  it('adds the shares exactly, so thirds written to two decimals reach 100', () => {
    expect(ratioTotal(['33.33', '33.33', '33.34'])).toBe(100)
    expect(ratioTotal(['50', '30', '19'])).toBe(99)
    expect(ratioTotal(['', 'abc', '12.5'])).toBe(12.5)
  })
  it('says in words what each basis shares by', () => {
    expect(basisText({ basis: 'RATIO', basisAccount: null, basisLabel: null })).toBe('Fixed shares')
    expect(basisText({ basis: 'VARIABLE', basisAccount: null, basisLabel: 'Headcount' })).toBe('By Headcount')
    expect(basisText({ basis: 'CRITERIA', basisAccount: '5-01', basisLabel: null })).toBe("By each target's balance of 5-01")
  })
})
