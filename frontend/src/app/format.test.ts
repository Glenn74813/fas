import { describe, expect, it } from 'vitest'
import { formatDateTime } from './components'

describe('dates and times', () => {
  it('shows an instant in Manila time', () => {
    expect(formatDateTime('2026-10-27T06:05:00Z')).toBe('2026-10-27 14:05')
    expect(formatDateTime('2026-10-27T16:30:00Z')).toBe('2026-10-28 00:30')
    expect(formatDateTime(null)).toBe('—')
  })
})
