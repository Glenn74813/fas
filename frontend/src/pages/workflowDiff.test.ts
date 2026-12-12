import { describe, expect, it } from 'vitest'
import type { WorkflowVersion } from '../api/types'
import { compareVersions } from './workflowDiff'

const version = (no: number, steps: WorkflowVersion['steps']): WorkflowVersion => ({
  id: `v${no}`, versionNo: no, effectiveFrom: '2027-01-01', status: 'APPROVED', inForce: false, proposalReason: 'x', decisionReason: null,
  proposedBy: null, decidedBy: null, steps,
})

describe('routing version comparison', () => {
  const one = { stepNo: 1, name: 'Division chief', approverPermission: 'ap:dv:approve', minAmount: null, fundCode: null, slaHours: 16, escalationPermission: null }
  it('marks the changed fields and the added level', () => {
    const left = version(1, [one])
    const right = version(2, [{ ...one, slaHours: 8, reminderPercent: 75 },
      { stepNo: 2, name: 'Finance head', approverPermission: 'wf:level:finance-head', minAmount: 500000, fundCode: null, slaHours: 16, escalationPermission: null,
        tiers: [{ tierNo: 1, afterHours: 24, action: 'REASSIGN', targetPermission: 'wf:level:agm', targetUserId: null, repeatHours: null }] }])
    const rows = compareVersions(left, right, (c) => (c === 'wf:level:agm' ? 'AGM' : c))
    expect(rows).toHaveLength(2)
    expect(rows[0]!.changed).toEqual([false, false, false, false, true, false, true, false])
    expect(rows[0]!.right?.[6]).toBe('at 75% of the SLA')
    expect(rows[1]!.left).toBeNull()
    expect(rows[1]!.right?.[2]).toBe('500,000.00')
    expect(rows[1]!.right?.[7]).toBe('1: after 24 h reassign to AGM')
    expect(rows[1]!.changed.every(Boolean)).toBe(true)
  })
})

describe('business calendar and SLA report helpers', () => {
  it('words the working days and builds the report query', async () => {
    const { dayList } = await import('./BusinessCalendarPage')
    const { slaQuery } = await import('./SlaReportPage')
    expect(dayList([1, 2, 3, 4, 5])).toBe('Monday to Friday')
    expect(dayList([1, 3])).toBe('Monday, Wednesday')
    expect(slaQuery({ from: '2026-12-01', to: '2026-12-10', documentType: '', groupBy: 'STEP' })).toBe('from=2026-12-01&to=2026-12-10&groupBy=STEP')
  })
})
