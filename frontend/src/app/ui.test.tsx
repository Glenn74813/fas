import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { toTreeRows } from '../pages/OrgStructurePage'
import { Layout } from './Layout'
import { visibleNav } from './nav'
import { StaticSession } from './session'

describe('navigation', () => {
  it('shows only modules the user has a permission for', () => {
    const can = (p: string) => p === 'org:unit:read'
    expect(visibleNav(can).map((n) => n.label)).toEqual(['Home', 'Approvals', 'My accountability', 'My alerts', 'Organization structure'])
  })

  afterEach(() => vi.unstubAllGlobals())

  it('renders the shell with the signed-in user and the unread count', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ count: 3 }), { headers: { 'Content-Type': 'application/json' } })))
    render(
      <QueryClientProvider client={new QueryClient()}>
        <StaticSession me={{ id: 'u1', displayName: 'Juan Dela Cruz', upn: null, permissions: ['aud:audit:read'] }}>
          <MemoryRouter>
            <Routes><Route element={<Layout />}><Route index element={<p>home</p>} /></Route></Routes>
          </MemoryRouter>
        </StaticSession>
      </QueryClientProvider>,
    )
    expect(await screen.findByLabelText('Notifications, 3 unread')).toBeInTheDocument()
    expect(screen.getByLabelText('Signed-in user')).toHaveTextContent('Juan Dela Cruz')
    expect(screen.getByRole('link', { name: 'Audit log' })).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Configuration' })).not.toBeInTheDocument()
  })
})

describe('org tree', () => {
  it('orders parents before children with depth', () => {
    const unit = (id: string, code: string, parentId: string | null) =>
      ({ id, code, name: code, unitType: 'BRANCH', parentId, validFrom: '2027-01-01', validTo: null })
    const rows = toTreeRows([unit('c', 'CEBU', 'v'), unit('h', 'HO', null), unit('v', 'VIS', 'h'), unit('m', 'MIN', 'h')])
    expect(rows.map((r) => `${r.depth}:${r.code}`)).toEqual(['0:HO', '1:MIN', '1:VIS', '2:CEBU'])
  })
})
