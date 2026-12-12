import { describe, expect, it } from 'vitest'
import { statementParams, statementQuery } from './BillingAccountStatements'

describe('statements of account', () => {
  const p = { customerId: 'c1', from: 'C-1', to: 'C 9', departmentId: '', delinquent: false, days: '30', periodFrom: '2026-10-01', asOf: '2026-10-26', consolidated: false }
  it('asks for each selection of TOR 16.2 and 16.3', () => {
    expect(statementQuery('customer', p)).toBe('asOf=2026-10-26&from=2026-10-01&customerId=c1&consolidated=true')
    expect(statementQuery('range', p)).toBe('asOf=2026-10-26&from=2026-10-01&customerFrom=C-1&customerTo=C%209')
    expect(statementQuery('range', { ...p, departmentId: 'u1', consolidated: true })).toBe(
      'asOf=2026-10-26&from=2026-10-01&customerFrom=C-1&customerTo=C%209&consolidated=true&departmentId=u1')
    expect(statementQuery('range', { ...p, from: '', to: '', delinquent: true })).toBe('asOf=2026-10-26&from=2026-10-01&delinquentOnly=true&minDaysOverdue=30')
  })
  it('prints a batch with the same filters', () => {
    expect(statementParams('range', { ...p, departmentId: 'u1' })).toEqual({ asOf: '2026-10-26', from: '2026-10-01', customerFrom: 'C-1', customerTo: 'C 9', departmentId: 'u1' })
  })
})
