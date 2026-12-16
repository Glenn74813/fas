import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { AppReport, PlanRow, PpmpReport } from '../api/types'
import { StaticSession } from '../app/session'
import { ProcurementPlans, planRemarks } from './ProcurementPlans'

// Inc 180 (TOR 24.2.13, 24.3): the PPMP per office and the consolidated APP as of a date, with office and fund filters.

const row = (over: Partial<PlanRow>): PlanRow => ({
  fundCode: 'OPERATING', fundName: 'Operating Fund', officeCode: 'HO', officeName: 'Head Office (demo)', papCode: '100000100001000', itemCode: 'TONER-LJ',
  project: 'Toner cartridge', projectType: 'GOODS', quantitySize: '24 pc', mode: 'Small value procurement', preProcurementConference: false,
  procurementStart: 'Q3', procurementEnd: 'Q3', deliveryPeriod: '15 days', earlyProcurement: false, postingSchedule: 'Q3', bidOpeningSchedule: null,
  awardSchedule: null, contractSchedule: 'Q3', expenseClass: 'MOOE', estimatedBudget: 76800, mooe: 76800, co: 0, supportingDocuments: 'Technical specifications',
  remarks: null, planKind: 'ORIGINAL', revisionNo: 0, approvedOn: '2026-01-05', ...over,
})

const PPMP: PpmpReport = {
  yearNo: 2026, asOf: '2026-12-16', status: 'FINAL', layout: 'GPPB PPMP and APP forms (demo) — replace with the approved GPPB template',
  plans: [{ officeCode: 'HO', officeName: 'Head Office (demo)', fundCode: 'OPERATING', fundName: 'Operating Fund',
    rows: [row({}), row({ itemCode: 'LAPTOP', project: 'Laptop computers', expenseClass: 'CO', mooe: 0, co: 450000, estimatedBudget: 450000, planKind: 'AMENDMENT', revisionNo: 1, approvedOn: '2026-06-01', remarks: 'Quantity raised' })],
    total: 526800 }],
  total: 526800, amendments: 1, supplementals: 0,
}
const APP: AppReport = {
  ...PPMP, plans: undefined as never, rows: PPMP.plans[0]!.rows, funds: [{ fundCode: 'OPERATING', fundName: 'Operating Fund', total: 526800, mooe: 76800, co: 450000 }],
  mooe: 76800, co: 450000,
} as AppReport

describe('PPMP and APP tab', () => {
  afterEach(() => vi.unstubAllGlobals())

  const json = (body: unknown) => new Response(JSON.stringify(body), { headers: { 'Content-Type': 'application/json' } })
  const show = () => {
    const fetch = vi.fn(async (url: string) => {
      if (url.includes('/procurement/app/ppmp')) return json(PPMP)
      if (url.includes('/procurement/app/plan')) return json(APP)
      if (url.includes('/org/funds')) return json([{ code: 'OPERATING', name: 'Operating Fund' }])
      if (url.includes('/org/units')) return json([{ id: 'u1', code: 'HO', name: 'Head Office (demo)', unitType: 'HEAD_OFFICE', parentId: null, validFrom: '2020-01-01', validTo: null }])
      return json([])
    })
    vi.stubGlobal('fetch', fetch)
    render(
      <QueryClientProvider client={new QueryClient()}>
        <StaticSession me={{ id: 'u1', displayName: 'Ella', upn: null, permissions: ['proc:read'], headOffice: true, offices: [] }}>
          <MemoryRouter><ProcurementPlans /></MemoryRouter>
        </StaticSession>
      </QueryClientProvider>,
    )
    return fetch
  }

  it('shows each office\'s PPMP in the GPPB columns, as of the chosen date', async () => {
    const fetch = show()
    const table = await screen.findByRole('table', { name: 'PPMP Head Office (demo) Operating Fund' })
    expect(within(table).getByText('Pre-procurement conference')).toBeInTheDocument()
    expect(within(table).getByText('Toner cartridge')).toBeInTheDocument()
    expect(within(table).getByText('Amendment 1, 2026-06-01: Quantity raised')).toBeInTheDocument()
    expect(screen.getByText(/replace with the approved GPPB template/)).toBeInTheDocument()
    expect(screen.getByText('Final')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Export' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Print the GPPB form' })).toBeInTheDocument()
    expect(fetch.mock.calls.map((c) => String(c[0])).some((u) => u.includes('/api/v1/procurement/app/ppmp?year=') && u.includes('asOf='))).toBe(true)
  })

  it('switches to the consolidated APP with MOOE and CO totals', async () => {
    const fetch = show()
    await screen.findByRole('table', { name: /PPMP/ })
    fireEvent.click(screen.getByRole('button', { name: 'APP (consolidated)' }))
    const table = await screen.findByRole('table', { name: 'Annual procurement plan' })
    expect(within(table).getByText('Total, Operating Fund')).toBeInTheDocument()
    expect(within(table).getByText('Grand total')).toBeInTheDocument()
    expect(within(table).getByText('Contract signing')).toBeInTheDocument()
    expect(fetch.mock.calls.some((c) => String(c[0]).includes('/api/v1/procurement/app/plan?'))).toBe(true)
  })
})

describe('plan remarks', () => {
  it('name the amendment or supplemental a row comes from', () => {
    expect(planRemarks({ planKind: 'ORIGINAL', revisionNo: 0, approvedOn: '2026-01-05', remarks: null })).toBe('')
    expect(planRemarks({ planKind: 'SUPPLEMENTAL', revisionNo: 0, approvedOn: '2026-07-01', remarks: null })).toBe('Supplemental, 2026-07-01')
    expect(planRemarks({ planKind: 'AMENDMENT', revisionNo: 2, approvedOn: '2026-08-01', remarks: 'Cancelled' })).toBe('Amendment 2, 2026-08-01: Cancelled')
  })
})
