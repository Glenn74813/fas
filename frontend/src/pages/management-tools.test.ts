import { describe, expect, it } from 'vitest'
import { HELP } from '../app/help'
import { NAV } from '../app/nav'
import { chartPoints, onSide } from './CumulativeBalance'
import { EMPTY_CRITERIA, fromFilters, toDefinition, toFilters } from './transactionInquiry'

describe('transaction inquiry (TOR 7.6)', () => {
  it('applies only the criteria filled in, all together', () => {
    const c = { ...EMPTY_CRITERIA, batch: 'abc', journalNo: 'JEV-1', accountCode: '501', accountTypes: ['EXPENSE'], preparedBy: 'Ben', amountMin: '1,000', amountMax: '5000', documentFrom: '2026-01-01' }
    expect(toFilters(c)).toEqual([
      { field: 'importBatch', op: 'CONTAINS', values: ['abc'] },
      { field: 'journalNo', op: 'CONTAINS', values: ['JEV-1'] },
      { field: 'accountCode', op: 'STARTS_WITH', values: ['501'] },
      { field: 'preparedBy', op: 'CONTAINS', values: ['Ben'] },
      { field: 'accountType', op: 'IN', values: ['EXPENSE'] },
      { field: 'documentDate', op: 'ON_OR_AFTER', values: ['2026-01-01'] },
      { field: 'lineAmount', op: 'BETWEEN', values: ['1000', '5000'] },
    ])
    expect(toFilters(EMPTY_CRITERIA)).toEqual([])
  })

  it('opens a saved query with the same criteria and sets apart what the screen does not offer', () => {
    const c = { ...EMPTY_CRITERIA, approvedBy: 'Carla', fund: 'PRIZE', accountTypes: ['ASSET', 'LIABILITY'], documentFrom: '2026-01-01', documentTo: '2026-03-31', amountMax: '99' }
    const def = toDefinition(c)
    expect(def.dataset).toBe('GL_LINES')
    const back = fromFilters([...def.filters, { field: 'lineNo', op: 'EQ', values: ['1'] }])
    expect(back.criteria).toEqual(c)
    expect(back.other).toHaveLength(1)
  })

  it('is on the menu with its help', () => {
    expect(NAV.find((n) => n.path === '/transaction-inquiry')?.group).toBe('Accounting')
    expect(HELP['/transaction-inquiry']?.tasks.length).toBeGreaterThan(0)
    expect(HELP['/ledgers']?.tasks.some((t) => t.title.startsWith('Cumulative balance'))).toBe(true)
    expect(Object.values(HELP).every((p) => p.tasks.some((t) => t.title.startsWith('Save this screen')))).toBe(true)
  })
})

describe('cumulative balance (TOR 7.5)', () => {
  it('shows balances on their side', () => {
    expect(onSide(1500)).toContain('Dr')
    expect(onSide(-1500)).toContain('Cr')
  })

  it('scales the chart with zero inside it', () => {
    const c = chartPoints([100, -100], 100, 50)
    expect(c.points).toBe('0,0 100,50')
    expect(c.zeroY).toBe(25)
  })
})
