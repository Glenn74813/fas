import { describe, expect, it } from 'vitest'
import { alertBody } from './AlertsPage'

const windowed = { code: 'FA_WARRANTY', name: 'Warranties', description: '', defaultDays: 30 }
const noWindow = { code: 'INV_REORDER', name: 'Reorder', description: '', defaultDays: null }

describe('alerts', () => {
  it('sends only the fields the schedule uses', () => {
    expect(alertBody({ sourceCode: 'FA_WARRANTY', withinDays: '45', frequency: 'WEEKLY', weekday: 3, monthDay: 15, active: true }, windowed))
      .toEqual({ sourceCode: 'FA_WARRANTY', withinDays: 45, frequency: 'WEEKLY', weekday: 3, monthDay: null, active: true })
    expect(alertBody({ sourceCode: 'INV_REORDER', withinDays: '45', frequency: 'MONTHLY', weekday: 3, monthDay: 31, active: false }, noWindow))
      .toEqual({ sourceCode: 'INV_REORDER', withinDays: null, frequency: 'MONTHLY', weekday: null, monthDay: 31, active: false })
  })
})
