import { describe, expect, it } from 'vitest'
import { formProblems, toForm, toValue } from './WriteOffPolicy'

const POLICY = JSON.stringify({
  basis: 'COA Circular No. 2016-005 (demo)', method: 'ALLOWANCE',
  documentKinds: [{ code: 'SL', name: 'Subsidiary ledger' }, { code: 'DEATH', name: 'Death certificate' }],
  grounds: [{ code: 'DECEASED', name: 'Debtor died', documents: ['SL', 'DEATH'] }],
  types: [{ type: 'AGENT', enabled: true, minAgeYears: 10, minAgeDays: 0, dormantYears: 10, grounds: ['DECEASED'], accounts: [] }],
  bands: [{ upTo: 100000, authority: 'COA Audit Team Leader', external: true, steps: ['AR Supervisor review'] },
    { authority: 'COA Cluster Director', external: true, steps: ['AR Supervisor review', 'General Manager approval'] }],
})

describe('write-off policy form', () => {
  it('shows every kind of debtor, switched off when the policy leaves it out', () => {
    const f = toForm(POLICY)
    expect(f.types.map((t) => t.type)).toEqual(['AGENT', 'EMPLOYEE', 'CUSTOMER', 'OTHER'])
    expect(f.types[1]!.enabled).toBe(false)
    expect(formProblems(f)).toEqual([])
  })

  it('writes back a compact value without the empty limits and agents\' accounts', () => {
    const f = toForm(POLICY)
    f.types[0]!.accounts = ['10301010']
    const v = JSON.parse(toValue(f)) as { bands: { upTo?: number }[]; types: { accounts: string[] }[]; residualLimit?: number }
    expect(v.bands[0]!.upTo).toBe(100000)
    expect(v.bands[1]).not.toHaveProperty('upTo')
    expect(v.types[0]!.accounts).toEqual([])
    expect(v).not.toHaveProperty('residualLimit')
  })

  it('explains in plain words what to correct', () => {
    const f = toForm(POLICY)
    f.basis = ''
    f.bands = [{ upTo: 500, authority: '', external: false, steps: [] }]
    f.types[3] = { ...f.types[3]!, enabled: true }
    const p = formProblems(f)
    expect(p).toContain('Say what the policy is based on (the circular or board resolution).')
    expect(p).toContain('Leave the upper limit of the last band empty, so every amount has an approving authority.')
    expect(p).toContain('Band 1 needs its approving authority.')
    expect(p).toContain('Choose the receivable accounts for other debtors.')
  })
})
