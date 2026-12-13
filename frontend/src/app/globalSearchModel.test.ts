import { describe, expect, it } from 'vitest'
import { searchAll } from './globalSearchModel'
import { NAV } from './nav'
import type { SettingInfo } from './settingSchema'

const writeOff = { key: 'ar.writeoff-policy', group: 'AR', groupLabel: 'AR and write-offs', title: 'Write-off policy for receivables',
  description: 'When a receivable may be written off', legalBasis: 'COA Circular No. 2016-005' } as SettingInfo

describe('header search', () => {
  it('finds a screen by the start of its name, first', () => {
    const hits = searchAll('journal', NAV)
    expect(hits[0]).toMatchObject({ kind: 'Screens', label: 'Journal entries', to: '/journals' })
  })

  it('finds a tab inside a screen and opens that tab', () => {
    const hits = searchAll('trial balance', NAV)
    expect(hits[0]).toMatchObject({ kind: 'Screens', label: 'Trial balance', detail: 'Ledgers · Accounting', to: '/ledgers?tab=tb' })
  })

  it('offers only the screens given (those the user may open)', () => {
    const only = NAV.filter((n) => n.path === '/')
    expect(searchAll('journal', only).filter((h) => h.kind === 'Screens')).toHaveLength(0)
  })

  it('finds settings and opens them on Configuration filtered to that setting', () => {
    const hit = searchAll('write-off', [], [writeOff])[0]
    expect(hit?.kind).toBe('Settings')
    expect(hit?.to).toBe('/configuration?group=AR&q=Write-off%20policy%20for%20receivables')
  })

  it('needs every word and returns nothing for an empty box', () => {
    expect(searchAll('', NAV)).toEqual([])
    expect(searchAll('journal zzzz', NAV)).toEqual([])
  })
})
