import { describe, expect, it } from 'vitest'
import { adhocQuery, agingQuery } from './InventoryAnalysis'

describe('inventory analysis', () => {
  it('sends every grouping and movement type chosen', () => {
    expect(adhocQuery('2026-10-01', '2026-10-26', 'OPERATING', ['ITEM', 'MONTH'], ['RECEIPT']))
      .toBe('from=2026-10-01&to=2026-10-26&fund=OPERATING&groupBy=ITEM&groupBy=MONTH&types=RECEIPT')
    expect(adhocQuery('2026-10-01', '2026-10-26', '', ['WAREHOUSE'], [])).toBe('from=2026-10-01&to=2026-10-26&groupBy=WAREHOUSE')
  })

  it('sends the typed age limits and skips what is not a number', () => {
    expect(agingQuery('2026-10-27', '', '30, 90, x, 365', '120')).toBe('asOf=2026-10-27&buckets=30&buckets=90&buckets=365&nonMovingDays=120')
    expect(agingQuery('2026-10-27', 'PRIZE', '', ' ')).toBe('asOf=2026-10-27&fund=PRIZE')
  })
})
