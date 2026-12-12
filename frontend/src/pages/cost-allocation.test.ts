import { describe, expect, it } from 'vitest'
import { basisText, monthLabel, poolText, ratioTotal, targetText } from './CostAllocationPage'

describe('cost allocation rule editor', () => {
  it('adds the shares exactly, so thirds written to two decimals reach 100', () => {
    expect(ratioTotal(['33.33', '33.33', '33.34'])).toBe(100)
    expect(ratioTotal(['50', '30', '19'])).toBe(99)
    expect(ratioTotal(['', 'abc', '12.5'])).toBe(12.5)
  })
  it('says in words, by name and not by code, what each basis shares by', () => {
    expect(basisText({ basis: 'RATIO', basisLabel: null })).toBe('Fixed shares')
    expect(basisText({ basis: 'VARIABLE', basisLabel: 'Headcount' })).toBe('By Headcount')
    expect(basisText({ basis: 'CRITERIA', basisLabel: null, basisAccount: '50101010', basisAccountName: 'Salaries and wages' }))
      .toBe("By each office's balance of Salaries and wages")
    expect(basisText({ basis: 'CRITERIA', basisLabel: null, basisAccount: '501', basisAccountName: 'Personnel services', basisAccountTo: '502', basisAccountToName: 'MOOE' }))
      .toBe("By each office's balance of Personnel services to MOOE")
    expect(basisText({ basis: 'STATISTIC', basisLabel: null, statisticName: 'Headcount', statisticUnit: 'persons' })).toBe("By each office's Headcount (persons)")
    expect(basisText({
      basis: 'WEIGHTED', basisLabel: null, criteria: [
        { lineNo: 1, kind: 'STATISTIC', statisticId: 's', statisticName: 'Headcount', unitLabel: 'persons', accountFrom: null, accountFromName: null, accountTo: null, accountToName: null, weight: 60 },
        { lineNo: 2, kind: 'ACCOUNT', statisticId: null, statisticName: null, unitLabel: null, accountFrom: '50101010', accountFromName: 'Salaries and wages', accountTo: null, accountToName: null, weight: 40 },
      ],
    })).toBe('By Headcount 60% · Salaries and wages 40%')
  })
  it('says how much of the pool is allocated', () => {
    expect(poolText({ poolMode: 'BALANCE', poolValue: null })).toBe('The whole balance')
    expect(poolText({ poolMode: 'PERCENT', poolValue: 80 })).toBe('80% of the pool')
    expect(poolText({ poolMode: 'FIXED', poolValue: 50000 })).toContain('50,000.00')
  })
  it('names a target by office or by the unit of a dimension, with the fund when another', () => {
    expect(targetText({ orgUnitName: 'Finance Department', dimensionName: null, dimensionType: null, fundCode: 'OPERATING' }, 'OPERATING')).toBe('Finance Department')
    expect(targetText({ orgUnitName: null, dimensionName: 'NCR', dimensionType: 'Region', fundCode: 'CHARITY' }, 'OPERATING', () => 'Charity Fund'))
      .toBe('Offices under NCR (region) · Charity Fund')
  })
  it('names months', () => {
    expect(monthLabel('2026-04-01')).toBe('April 2026')
    expect(monthLabel(null)).toBe('')
  })
})
