import { describe, expect, it } from 'vitest'
import type { ImportRowView } from '../api/types'
import { changeText } from './ImportsPage'
import { agentChangeKind, agentChangeStatus } from './ProviderFiles'

const row = (values: Record<string, string>, before: Record<string, string> | null, change: ImportRowView['change']): ImportRowView =>
  ({ rowNo: 1, status: 'VALID', values, errors: [], change, before })

describe('agent master file preview (TOR 25.1.2)', () => {
  it('names a deactivation and its effective date instead of a bare status change', () => {
    const text = changeText(row({ agency_code: 'AG1', status: 'INACTIVE', effective_date: '2026-12-20' }, { agency_code: 'AG1', status: 'ACTIVE' }, 'UPDATE'))
    expect(text).toBe('Deactivate from 2026-12-20')
  })

  it('names a reactivation with the other fields that change', () => {
    const text = changeText(row({ agency_name: 'New name', status: 'ACTIVE', effective_date: '' }, { agency_name: 'Old', status: 'INACTIVE' }, 'UPDATE'))
    expect(text).toBe('Reactivate: agency_name Old → New name')
  })

  it('keeps ordinary updates and new agencies as before', () => {
    expect(changeText(row({ agency_name: 'B' }, { agency_name: 'A' }, 'UPDATE'))).toBe('Update: agency_name A → B')
    expect(changeText(row({ agency_name: 'B' }, null, 'NEW'))).toBe('New')
  })

  it('describes history entries in plain words', () => {
    expect(agentChangeKind('DEACTIVATE')).toBe('Deactivated')
    expect(agentChangeStatus({ status: 'APPLIED', effectiveDate: '2026-12-16' })).toBe('In effect')
    expect(agentChangeStatus({ status: 'SCHEDULED', effectiveDate: '2026-12-20' })).toMatch(/^Takes effect /)
  })
})
