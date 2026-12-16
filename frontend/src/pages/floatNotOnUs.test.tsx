import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { Me } from '../api/types'
import { StaticSession } from '../app/session'
import { clearingLabel, drillRows, FloatNotOnUsTab, type FloatGroup, type FloatReport, type FloatTransaction } from './FloatNotOnUs'

// Increment 183 (TOR 25.1.10): the float and Not-on-Us tab on the Accounts receivable screen.

const tx = (n: number, over: Partial<FloatTransaction>): FloatTransaction => ({
  id: `t${n}`, bankRef: `DEMO-FL-0${n}`, remittanceDate: '2026-12-15', bankAccountCode: 'NCR-COL-01', depositoryBank: 'Demo Bank', agencyCode: 'AG-0201',
  agencyName: 'Demo Float Outlet Alpha', areaCode: 'NCR', areaName: 'NCR Area', branchCode: 'NCR-01', branchName: 'NCR Branch', paymentMode: 'CHECK',
  channelName: 'Check deposited at the depository bank', instrument: 'CHECK', draweeBank: 'Island Demo Bank', checkNo: '1100873', notOnUs: true,
  onUsBasis: 'Drawn on Island Demo Bank', clearingDays: 1, confirm: true, availableOn: '2026-12-16', clearing: 'IN_FLOAT', clearedOn: null, daysInFloat: 1,
  ageing: '0–1 day', amount: 5850, remittanceStatus: 'APPLIED', clearingRecord: 'PENDING', returnReason: null, note: null, groupKey: 'CHECK', ...over,
})

const TX = [
  tx(1, {}),
  tx(2, { notOnUs: false, draweeBank: 'Demo Bank', onUsBasis: 'Drawn on Demo Bank', clearing: 'OVERDUE', daysInFloat: 2, ageing: '2 days', amount: 8100 }),
  tx(3, { clearing: 'RETURNED', clearedOn: '2026-12-14', ageing: null, amount: 6300, returnReason: 'Drawn against insufficient funds' }),
  tx(4, { paymentMode: 'INSTAPAY', channelName: 'InstaPay transfer from another bank', instrument: 'EPAY', draweeBank: null, clearing: 'CLEARED',
    clearedOn: '2026-12-15', ageing: null, amount: 10800, groupKey: 'INSTAPAY' }),
]

const group = (key: string, label: string, rows: FloatTransaction[]): FloatGroup => {
  const sum = (p: (t: FloatTransaction) => boolean) => rows.filter(p).reduce((s, t) => s + t.amount, 0)
  return {
    key, label, count: rows.length, amount: sum(() => true), onUsCount: rows.filter((t) => !t.notOnUs).length, onUs: sum((t) => !t.notOnUs),
    notOnUsCount: rows.filter((t) => t.notOnUs).length, notOnUs: sum((t) => t.notOnUs), floatCount: rows.filter((t) => t.ageing !== null).length,
    inFloat: sum((t) => t.clearing === 'IN_FLOAT'), overdue: sum((t) => t.clearing === 'OVERDUE'), cleared: sum((t) => t.clearing === 'CLEARED'),
    returnedCount: rows.filter((t) => t.clearing === 'RETURNED').length, returned: sum((t) => t.clearing === 'RETURNED'),
    notOnUsInFloat: sum((t) => t.notOnUs && t.ageing !== null), ageing: [sum((t) => t.ageing === '0–1 day'), sum((t) => t.ageing === '2 days'), 0, 0],
    maxDaysInFloat: 2,
  }
}

const REPORT: FloatReport = {
  from: '2026-12-10', to: '2026-12-16', asOf: '2026-12-16', groupBy: 'CHANNEL',
  definitions: {
    basis: 'Demo definitions (PCSO to confirm, CL-028)', placeholder: true, versionId: null, effectiveFrom: null, checkClearingDays: 1, onUsCheckClearingDays: 0,
    channels: [{ paymentMode: 'CHECK', name: 'Check deposited at the depository bank', instrument: 'CHECK', onUs: 'DRAWEE', clearingDays: 1, confirm: true },
      { paymentMode: 'INSTAPAY', name: 'InstaPay transfer from another bank', instrument: 'EPAY', onUs: 'OTHER_BANK', clearingDays: 0, confirm: false }],
    ageingLabels: ['0–1 day', '2 days', '3–5 days', 'Over 5 days'],
  },
  groups: [group('CHECK', 'Check deposited at the depository bank', TX.slice(0, 3)), group('INSTAPAY', 'InstaPay transfer from another bank', TX.slice(3))],
  total: group('TOTAL', 'Total', TX),
  transactions: TX,
}

const me: Me = { id: 'u1', displayName: 'Wes AR Accountant', upn: null, permissions: ['ar:agent:read', 'ar:remittance:upload'], headOffice: true, offices: [] }

function renderTab() {
  const urls: string[] = []
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    urls.push(String(url))
    const body = String(url).includes('/float-report') ? REPORT : []
    return new Response(JSON.stringify(body), { headers: { 'Content-Type': 'application/json' } })
  }))
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <StaticSession me={me}><MemoryRouter><FloatNotOnUsTab /></MemoryRouter></StaticSession>
    </QueryClientProvider>,
  )
  return urls
}

afterEach(() => vi.unstubAllGlobals())

describe('float and Not-on-Us report (increment 183)', () => {
  it('summarises by channel with totals and ageing, says the definitions are a demo, and shows no raw codes', async () => {
    const urls = renderTab()
    const table = await screen.findByRole('table', { name: 'Float and Not-on-Us summary' })
    expect(within(table).getByText('Check deposited at the depository bank')).toBeTruthy()
    expect(within(table).getByText('Float 0–1 day')).toBeTruthy()
    expect(within(table).getByText('Total')).toBeTruthy()
    expect(screen.getByText(/demo definitions \(placeholder\)/)).toBeTruthy()
    expect(screen.getByText(/Returned .*\(1\)/)).toBeTruthy()
    expect(screen.queryByText('IN_FLOAT')).toBeNull()
    expect(screen.queryByText('NOT_ON_US')).toBeNull()
    expect(urls.some((u) => u.includes('/api/v1/ar/float-report?') && u.includes('groupBy=CHANNEL'))).toBe(true)
  })

  it('drills from an amount down to its remittances, with the bank advice action', async () => {
    renderTab()
    await screen.findByRole('table', { name: 'Float and Not-on-Us summary' })
    fireEvent.click(screen.getByRole('button', { name: 'Show what makes up Returned of Check deposited at the depository bank' }))
    const dialog = await screen.findByRole('dialog')
    const list = within(dialog).getByRole('table', { name: 'Remittances' })
    expect(within(list).getByText('DEMO-FL-03')).toBeTruthy()
    expect(within(list).queryByText('DEMO-FL-01')).toBeNull()
    expect(within(list).getByText('Drawn against insufficient funds')).toBeTruthy()
    expect(within(dialog).getByRole('button', { name: 'Bank advice…' })).toBeTruthy()
  })

  it('picks the rows of a part and words the clearing status', () => {
    expect(drillRows(TX, 'CHECK', 'notOnUs', REPORT.definitions.ageingLabels).map((t) => t.bankRef)).toEqual(['DEMO-FL-01', 'DEMO-FL-03'])
    expect(drillRows(TX, null, 'ageing:1', REPORT.definitions.ageingLabels).map((t) => t.bankRef)).toEqual(['DEMO-FL-02'])
    expect(drillRows(TX, null, 'float', REPORT.definitions.ageingLabels)).toHaveLength(1)
    expect(clearingLabel(TX[1]!)).toMatch(/^In float, past its clearing date/)
    expect(clearingLabel(TX[3]!)).toMatch(/^Cleared /)
  })
})
