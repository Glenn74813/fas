import { describe, expect, it } from 'vitest'
import { categoryLabel } from './RevenueReallocation'

describe('revenue recalculation', () => {
  it('names funds and categories in words, not codes', () => {
    expect(categoryLabel('PRIZE', 'PRIZE')).toBe('Prize')
    expect(categoryLabel('OPERATING', 'PRINTING_COST')).toBe('Operating · Printing cost')
  })
})
