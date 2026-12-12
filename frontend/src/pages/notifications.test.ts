import { describe, expect, it } from 'vitest'
import { HELP } from '../app/help'
import { NAV } from '../app/nav'
import type { KindChoice } from '../api/types'
import { deliveryLabel, monthName, peso } from './NotificationDeliveryPage'
import { changedChoices, timeField } from './NotificationSettingsPage'

const kind = (category: string, email: boolean, sms: boolean, mandatory = false, smsAvailable = true): KindChoice => ({
  category, label: category, description: '', approval: true,
  email: { enabled: email, mandatory, available: true }, sms: { enabled: sms, mandatory: false, available: smsAvailable },
})

describe('notification settings (TOR 8.1)', () => {
  it('sends only what changed, never a mandatory e-mail or an SMS that is not offered', () => {
    const saved = [kind('TASK_PENDING', true, true, true), kind('TASK_REMINDER', true, false), kind('OTHER', true, false, false, false)]
    const now = [kind('TASK_PENDING', false, false, true), kind('TASK_REMINDER', false, true), kind('OTHER', true, true, false, false)]
    expect(changedChoices(saved, now)).toEqual([
      { category: 'TASK_PENDING', channel: 'SMS', enabled: false },
      { category: 'TASK_REMINDER', channel: 'EMAIL', enabled: false },
      { category: 'TASK_REMINDER', channel: 'SMS', enabled: true },
    ])
    expect(timeField('21:00:00')).toBe('21:00')
    expect(timeField(null)).toBe('')
  })
})

describe('notification delivery (TOR 8.1, 8.2)', () => {
  it('reads statuses as words, with the delivery report winning over sent', () => {
    expect(deliveryLabel({ status: 'SENT', attempts: 0, deliveryStatus: 'UNDELIVERED' })).toBe('Not delivered')
    expect(deliveryLabel({ status: 'SENT', attempts: 0, deliveryStatus: null })).toBe('Sent')
    expect(deliveryLabel({ status: 'PENDING', attempts: 2, deliveryStatus: null })).toBe('Retrying (2 failed)')
    expect(deliveryLabel({ status: 'CANCELLED', attempts: 0, deliveryStatus: null })).toBe('Cancelled')
    expect(monthName('2026-11')).toBe('November 2026')
    expect(peso(null)).toBe('—')
    expect(peso(12.5)).toContain('12.50')
  })

  it('is in the Administration menu with help, and the user pages have help too', () => {
    expect(NAV.find((n) => n.path === '/notification-delivery')).toMatchObject({ group: 'Administration', anyOf: ['ntf:delivery:read'] })
    expect(NAV.some((n) => n.path.startsWith('/notifications'))).toBe(false) // notices are reached from the bell only
    for (const path of ['/notification-delivery', '/notifications', '/notifications/settings']) expect(HELP[path]).toBeDefined()
  })
})
