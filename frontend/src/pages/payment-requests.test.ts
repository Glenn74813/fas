import { describe, expect, it } from 'vitest'
import { requestBody } from './PaymentRequestsPage'

describe('request for payment body', () => {
  it('trims, sends blank text as null and drops empty billing rows', () => {
    const body = requestBody({ fundCode: 'OPERATING', orgUnitId: 'u', supplierId: 's', requestDate: '2026-10-26', purpose: 'Venue', poId: '' },
      [{ accountCode: ' 5-01 ', description: '', computation: '3 days x 1,500', amount: '4500.00 ' }],
      [{ invoiceNo: 'SOA-1', invoiceDate: '2026-10-26', amount: '4500.00', description: '' }, { invoiceNo: '', invoiceDate: '2026-10-26', amount: '', description: '' }])
    expect(body.poId).toBeNull()
    expect(body.lines).toEqual([{ accountCode: '5-01', description: null, computation: '3 days x 1,500', amount: '4500.00' }])
    expect(body.billings).toHaveLength(1)
  })
})
