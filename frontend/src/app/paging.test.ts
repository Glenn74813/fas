import { describe, expect, it } from 'vitest'
import { nextSort, pageQuery } from './paging'

describe('paged lists', () => {
  const p = { page: 3, size: 50, sort: 'postingDate', direction: 'desc' as const }
  it('flips the direction on the same column and starts another ascending, both from the first page', () => {
    expect(nextSort(p, 'postingDate')).toEqual({ page: 0, size: 50, sort: 'postingDate', direction: 'asc' })
    expect(nextSort({ ...p, direction: 'asc' }, 'postingDate').direction).toBe('desc')
    expect(nextSort(p, 'amount')).toEqual({ page: 0, size: 50, sort: 'amount', direction: 'asc' })
  })
  it('asks the server for the page, size and sort', () => {
    expect(pageQuery(p)).toBe('page=3&size=50&sort=postingDate&direction=desc')
  })
})
