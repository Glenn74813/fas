import { describe, expect, it } from 'vitest'
import { periodBounds } from './ManagementReportsPage'

describe('accomplishment periods', () => {
  it('covers the month, quarter, semester or year containing the month', () => {
    expect(periodBounds('month', '2026-02')).toEqual(['2026-02-01', '2026-02-28'])
    expect(periodBounds('month', '2028-02')).toEqual(['2028-02-01', '2028-02-29'])
    expect(periodBounds('quarter', '2026-05')).toEqual(['2026-04-01', '2026-06-30'])
    expect(periodBounds('half', '2026-10')).toEqual(['2026-07-01', '2026-12-31'])
    expect(periodBounds('year', '2026-10')).toEqual(['2026-01-01', '2026-12-31'])
  })
})
