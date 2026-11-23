import { describe, expect, it } from 'vitest'
import { query } from './OperationsPage'

describe('operations filters', () => {
  it('sends only the filters that are filled in, encoded', () => {
    expect(query({ status: '', severity: 'ERROR', size: 200 })).toBe('?severity=ERROR&size=200')
    expect(query({ path: '/api/v1/ap & x', alertsOnly: false })).toBe('?path=%2Fapi%2Fv1%2Fap%20%26%20x&alertsOnly=false')
    expect(query({ transactionId: undefined })).toBe('')
  })
})
