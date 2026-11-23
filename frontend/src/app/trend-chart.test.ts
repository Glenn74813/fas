import { describe, expect, it } from 'vitest'
import { compact, monthLabel, niceScale } from './TrendChart'

describe('home page charts', () => {
  it('rounds the axis to a step that gives about four gridlines', () => {
    expect(niceScale(0)).toEqual({ top: 4, step: 1 })
    expect(niceScale(8)).toEqual({ top: 8, step: 2 })
    expect(niceScale(9990)).toEqual({ top: 10000, step: 2500 })
    expect(niceScale(2, true)).toEqual({ top: 2, step: 1 })
    expect(niceScale(1_350_000)).toEqual({ top: 1_500_000, step: 500_000 })
  })

  it('writes axis figures compactly, with the peso sign for amounts', () => {
    expect(compact(0, true)).toBe('₱0')
    expect(compact(1500, true)).toBe('₱1.5K')
    expect(compact(2_300_000, true)).toBe('₱2.3M')
    expect(compact(12, false)).toBe('12')
  })

  it('names months, marking the year at January on the axis', () => {
    expect(monthLabel('2026-03')).toBe('Mar 2026')
    expect(monthLabel('2026-03', true)).toBe('Mar')
    expect(monthLabel('2026-01', true)).toBe("Jan '26")
  })
})
