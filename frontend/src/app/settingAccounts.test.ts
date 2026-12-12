import { describe, expect, it } from 'vitest'
import { slotCodes, withSlot } from './settingAccounts'

describe('settings that hold accounts', () => {
  it('reads and writes a single account kept as the whole value', () => {
    const slot = { field: '', kind: 'ACCOUNT' }
    expect(slotCodes('30101010', slot)).toEqual(['30101010'])
    expect(withSlot('30101010', slot, ['30101020'])).toBe('30101020')
  })

  it('reads and writes a list of accounts', () => {
    const slot = { field: '', kind: 'ACCOUNTS' }
    expect(slotCodes('["1", "2"]', slot)).toEqual(['1', '2'])
    expect(withSlot('["1"]', slot, ['1', '3'])).toBe('["1","3"]')
    expect(slotCodes('not json', slot)).toEqual([])
  })

  it('changes the accounts in a JSON setting and keeps its other parts', () => {
    const slot = { field: 'excludedAccounts', kind: 'ACCOUNTS' }
    const value = '{"maxPerVoucher":15000,"excludedAccounts":["50101010"]}'
    expect(slotCodes(value, slot)).toEqual(['50101010'])
    expect(JSON.parse(withSlot(value, slot, ['50101010', '50102010']))).toEqual({ maxPerVoucher: 15000, excludedAccounts: ['50101010', '50102010'] })
    expect(JSON.parse(withSlot('{"dueToHeadOffice":"2"}', { field: 'dueFromBranches', kind: 'ACCOUNT' }, ['1'])))
      .toEqual({ dueToHeadOffice: '2', dueFromBranches: '1' })
  })
})
