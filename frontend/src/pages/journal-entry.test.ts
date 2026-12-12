import { describe, expect, it } from 'vitest'
import { draftRef, firstOfNextMonth, journalRef, linesWithProblems } from './JournalEntryTools'

describe('journal entry tools (TOR 4.1, 4.4, 4.7)', () => {
  it('names a draft by its ID until it is numbered', () => {
    expect(draftRef('1a2b3c4d-0000-0000-0000-000000000000')).toBe('REF-1A2B3C4D')
    expect(journalRef({ id: '1a2b3c4d-0000', journalNo: null })).toBe('REF-1A2B3C4D')
    expect(journalRef({ id: '1a2b3c4d-0000', journalNo: 'JEV-2026-000001' })).toBe('JEV-2026-000001')
  })

  it('offers the first day of the next month for an accrual', () => {
    expect(firstOfNextMonth('2026-11-30')).toBe('2026-12-01')
    expect(firstOfNextMonth('2026-12-31')).toBe('2027-01-01')
    expect(firstOfNextMonth('')).toBe('')
  })

  it('finds the lines the reasons concern', () => {
    const lines = linesWithProblems([
      { field: 'lines[0].accountCode', code: 'UNKNOWN_ACCOUNT', message: 'x' },
      { field: 'lines[2]', code: 'ONE_SIDE', message: 'y' },
      { field: 'lines', code: 'UNBALANCED', message: 'z' },
      { field: null, code: 'X', message: 'w' },
    ])
    expect([...lines].sort()).toEqual([1, 3])
  })
})
