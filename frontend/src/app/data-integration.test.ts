import { describe, expect, it } from 'vitest'
import { historyQuery } from '../pages/ImportsPage'
import { HELP } from './help'
import { NAV } from './nav'

describe('upload history filter (TOR 9.2)', () => {
  it('sends only the filters filled in, trimmed, and always whose uploads', () => {
    const q = new URLSearchParams(historyQuery({ type: 'REMITTANCE', uploader: ' ', from: '2026-12-01', to: '', status: '', channel: 'API', text: ' TR-1 ', everyone: true }))
    expect(Object.fromEntries(q)).toEqual({ type: 'REMITTANCE', from: '2026-12-01', channel: 'API', text: 'TR-1', everyone: 'true' })
  })
})

describe('data integration help and menu (TOR 9.1-9.3)', () => {
  it('explains the upload details, history, formats and the integration map', () => {
    const imports = HELP['/imports']?.tasks.map((t) => t.title) ?? []
    expect(imports).toEqual(expect.arrayContaining(['State the details of an upload', 'Find an upload in the history and export it', 'See the required format of an upload']))
    expect(HELP['/integrations']?.tasks.map((t) => t.title)).toContain('Check how the modules and other systems exchange data')
  })

  it('opens Integrations to readers of uploads and of the books, for the integration map', () => {
    expect(NAV.find((n) => n.path === '/integrations')?.anyOf).toEqual(expect.arrayContaining(['intg:outbox:read', 'imp:job:read', 'acct:report:read']))
  })
})
