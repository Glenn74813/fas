import { describe, expect, it } from 'vitest'
import { cents, changeDue, countTotal, piecesBody, varianceText } from './CollectionDesk'

describe('the cashier counter (TOR 10.2.1, 10.2.4)', () => {
  it('computes the change on cash tendered, exactly in centavos', () => {
    expect(changeDue('12500', 12350.5)).toBe(149.5)
    expect(changeDue('1,000.10', 999.9)).toBe(0.2)
    expect(changeDue('100', 100)).toBe(0)
    expect(changeDue('90', 100)).toBeNull()
    expect(changeDue('  ', 100)).toBeNull()
  })

  it('adds up bills and coins without rounding errors', () => {
    expect(countTotal({ '1000': '12', '200': '1', '100': '1', '50': '1', '0.25': '2' })).toBe(12350.5)
    expect(countTotal({ '0.05': '3', '0.01': '7' })).toBe(0.22)
    expect(countTotal({ '500': '', '20': 'x' })).toBe(0)
    expect(cents('1,234.565')).toBe(123457)
  })

  it('sends only the denominations with pieces', () => {
    expect(piecesBody({ '1000': '2', '500': '0', '100': '', '0.25': '4' })).toEqual([{ denomination: 1000, pieces: 2 }, { denomination: 0.25, pieces: 4 }])
  })

  it('says how a shortage or overage is accounted for', () => {
    expect(varianceText({ variance: -20, varianceStatus: 'PENDING_APPROVAL', varianceJournalNo: null })).toContain('as a receivable from the cashier')
    expect(varianceText({ variance: 5, varianceStatus: 'POSTED', varianceJournalNo: 'JV-1' })).toBe('Recorded as an overage, journal JV-1')
    expect(varianceText({ variance: 0, varianceStatus: null, varianceJournalNo: null })).toBe('')
  })
})
