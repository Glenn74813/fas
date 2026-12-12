import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { JevCard, type Jev } from './CheckLifeCycle'

const jev: Jev = {
  id: 'j1', checkId: 'c1', checkNo: '000123', bankAccountCode: 'HO-DSB-01', payee: 'Demo Supplier', event: 'STALE', status: 'PENDING',
  description: 'Stale check 000123 (HO-DSB-01) · Demo Supplier', total: 2220, preparedBy: 'Pia Check Preparer', preparedAt: '2026-12-11T01:00:00Z',
  decidedBy: null, decidedAt: null, decisionReason: null, postingDate: null, journalNo: null,
  lines: [
    { lineNo: 1, accountCode: '10102020', accountName: 'Cash in Bank', fundCode: 'OPERATING', orgUnitName: 'Head Office', debit: 2220, credit: null, description: null, subledgerRef: null },
    { lineNo: 2, accountCode: '29999050', accountName: 'Other Payables', fundCode: 'OPERATING', orgUnitName: 'Head Office', debit: null, credit: 2220, description: null, subledgerRef: null },
  ],
}

describe('Journal Entry Voucher of a check (TOR 15.8)', () => {
  it('shows a held JEV by name, with its account names and both sides, before it posts', () => {
    render(<JevCard jev={jev} />)
    expect(screen.getByText('Held for approval')).toBeTruthy()
    expect(screen.getByText(/Stale check ·/)).toBeTruthy()
    expect(screen.getByText('10102020 · Cash in Bank')).toBeTruthy()
    expect(screen.getByText('29999050 · Other Payables')).toBeTruthy()
    expect(screen.queryByText('PENDING')).toBeNull() // no raw codes on screen
  })
})

describe('A released check voided after it came back uncashed (TOR 15.10, increment 110)', () => {
  it('names the reversing JEV of a voided released check, not its code', () => {
    render(<JevCard jev={{ ...jev, event: 'VOIDED', description: 'Voided released check (returned uncashed) 000123' }} />)
    expect(screen.getByText(/Released check voided ·/)).toBeTruthy()
    expect(screen.queryByText(/VOIDED/)).toBeNull()
  })
})

describe('increment 131: payments made outside FAS', () => {
  it('says how the statement line was linked and the exchange difference of a foreign voucher', async () => {
    const { linkedText, fxText } = await import('./CheckLifeCycle')
    expect(linkedText({ statementLine: null, lineLinked: null, lineLinkedBy: null })).toBe('Tagged by hand; not yet on a statement')
    expect(linkedText({ statementLine: '2026-12-11 ADA-1', lineLinked: 'AUTO', lineLinkedBy: null }))
      .toBe('2026-12-11 ADA-1 (linked automatically when the statement arrived)')
    expect(linkedText({ statementLine: '2026-12-11 BD-1', lineLinked: 'CONFIRMED', lineLinkedBy: 'Sam Disbursing Officer' }))
      .toBe('2026-12-11 BD-1 (linked by Sam Disbursing Officer)')
    expect(fxText({ currencyCode: null, foreignAmount: null, fxRate: null, realizedFx: null })).toBe('')
    expect(fxText({ currencyCode: 'USD', foreignAmount: 111, fxRate: 51, realizedFx: -111 })).toMatch(/^USD 111\.00 at 51 · exchange loss .*111\.00$/)
    expect(fxText({ currencyCode: 'USD', foreignAmount: 111, fxRate: 50, realizedFx: 0 })).toBe('USD 111.00 at 50 · no exchange difference')
  })

  it('offers the default way of handling a returned check first, keeping the other', async () => {
    const { returnedFirst, CHECK_HISTORY_TYPES } = await import('./ChecksPage')
    expect(returnedFirst(['stale', 'lost', 'voidReleased'], 'VOID_AFTER_RELEASE')).toEqual(['voidReleased', 'stale', 'lost'])
    expect(returnedFirst(['stale', 'lost', 'voidReleased'], 'LOST_STALE_REPLACE')).toEqual(['stale', 'lost', 'voidReleased'])
    expect(returnedFirst(['voidReleased', 'stale', 'lost'], 'LOST_STALE_REPLACE')).toEqual(['stale', 'lost', 'voidReleased'])
    expect(returnedFirst(['stale', 'lost', 'voidReleased'], undefined)).toEqual(['stale', 'lost', 'voidReleased'])
    expect(CHECK_HISTORY_TYPES).toEqual(expect.arrayContaining(['CHK_RELEASED_VOID', 'CHK_CANCEL', 'CHK_STALE', 'CHK_FORM_VOID']))
    expect(CHECK_HISTORY_TYPES.length).toBeLessThanOrEqual(8)
  })
})
