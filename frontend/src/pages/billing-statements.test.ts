import { describe, expect, it } from 'vitest'
import { statementQuery } from './BillingStatements'

describe('statements of account', () => {
  const p = { customerId: 'c1', from: 'C-1', to: 'C 9', orgUnitId: 'u1', days: '30', asOf: '2026-10-26' }
  it('asks for each selection of TOR 16.2', () => {
    expect(statementQuery('customer', p)).toBe('asOf=2026-10-26&customerId=c1&consolidated=true')
    expect(statementQuery('range', p)).toBe('asOf=2026-10-26&customerFrom=C-1&customerTo=C%209')
    expect(statementQuery('office', p)).toBe('asOf=2026-10-26&orgUnitId=u1')
    expect(statementQuery('delinquent', p)).toBe('asOf=2026-10-26&delinquentOnly=true&minDaysOverdue=30')
  })
})
