import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError, describeError } from '../api/client'
import type { Me, MyOffice, UnitNode } from '../api/types'
import { ErrorAlert } from './components'
import { Layout } from './Layout'
import { defaultOffice, isBranchUser, officeLabel, scopeUnits } from './offices'
import { StaticSession } from './session'

// Inc 167: the header names where the user works, pickers offer a branch user only their offices, and a 404 says
// the record may be outside the user's offices.

const unit = (id: string, parentId: string | null, unitType = 'BRANCH'): UnitNode =>
  ({ id, code: id.toUpperCase(), name: `${id} office`, unitType, parentId, validFrom: '2027-01-01', validTo: null })
const UNITS = [unit('ho', null, 'HEAD_OFFICE'), unit('vis', 'ho', 'REGION'), unit('cebu', 'vis'), unit('cebu-sat', 'cebu', 'SATELLITE'), unit('davao', 'ho')]
const office = (id: string, includeDescendants = false, fundCode: string | null = null): MyOffice =>
  ({ id, code: id.toUpperCase(), name: id === 'cebu' ? 'Cebu Branch (demo)' : `${id} office`, fundCode, includeDescendants })

describe('office label', () => {
  it('says Head office for an unscoped grant', () => {
    expect(officeLabel({ headOffice: true, offices: [office('cebu')] })?.label).toBe('Head office')
  })

  it('names a branch user\'s office, or the first and how many more', () => {
    expect(officeLabel({ headOffice: false, offices: [office('cebu')] })?.label).toBe('Cebu Branch (demo)')
    const several = officeLabel({ headOffice: false, offices: [office('cebu'), office('davao'), office('vis', false, 'GF')] })
    expect(several?.label).toBe('Cebu Branch (demo) +2')
    expect(several?.title).toBe('Cebu Branch (demo), davao office, vis office (fund GF)')
  })

  it('counts a unit granted for two funds once, and shows nothing without grants', () => {
    expect(officeLabel({ headOffice: false, offices: [office('cebu', false, 'GF'), office('cebu', false, 'PCSF')] })?.label).toBe('Cebu Branch (demo)')
    expect(officeLabel({ headOffice: false, offices: [] })).toBeNull()
  })
})

describe('office pickers', () => {
  it('offer head office every office and no default', () => {
    const where = { headOffice: true, offices: [] }
    expect(isBranchUser(where)).toBe(false)
    expect(scopeUnits(UNITS, where)).toHaveLength(UNITS.length)
    expect(defaultOffice(where)).toBeNull()
  })

  it('offer a branch user only their office, and default to it', () => {
    const where = { headOffice: false, offices: [office('cebu')] }
    expect(scopeUnits(UNITS, where).map((u) => u.id)).toEqual(['cebu'])
    expect(defaultOffice(where)?.id).toBe('cebu')
  })

  it('include the offices below when the grant does', () => {
    const where = { headOffice: false, offices: [office('vis'), office('vis', true, 'GF')] }
    expect(scopeUnits(UNITS, where).map((u) => u.id)).toEqual(['vis', 'cebu', 'cebu-sat'])
    expect(defaultOffice(where)?.id).toBe('vis')
  })

  it('leave the choice open for several offices', () => {
    const where = { headOffice: false, offices: [office('cebu'), office('davao')] }
    expect(scopeUnits(UNITS, where).map((u) => u.id)).toEqual(['cebu', 'davao'])
    expect(defaultOffice(where)).toBeNull()
  })
})

describe('header', () => {
  afterEach(() => vi.unstubAllGlobals())

  const renderAs = (me: Me) => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ count: 0 }), { headers: { 'Content-Type': 'application/json' } })))
    render(
      <QueryClientProvider client={new QueryClient()}>
        <StaticSession me={me}>
          <MemoryRouter>
            <Routes><Route element={<Layout />}><Route index element={<p>home</p>} /></Route></Routes>
          </MemoryRouter>
        </StaticSession>
      </QueryClientProvider>,
    )
  }

  it('shows the branch beside the user', () => {
    renderAs({ id: 'u1', displayName: 'Cebu Branch Cashier', upn: null, permissions: [], headOffice: false, offices: [office('cebu')] })
    expect(screen.getByLabelText('Your office')).toHaveTextContent('Cebu Branch (demo)')
    expect(screen.getByLabelText('Working office')).toHaveTextContent('Cebu Branch (demo)')
  })

  it('shows Head office for an unscoped user', () => {
    renderAs({ id: 'u2', displayName: 'Carla', upn: null, permissions: [], headOffice: true, offices: [] })
    expect(screen.getByLabelText('Your office')).toHaveTextContent('Head office')
  })
})

describe('not found', () => {
  it('says the record may be outside the user\'s offices', () => {
    const error = new ApiError(404, 'NOT_FOUND', 'Voucher not found', [], 'c-9')
    expect(describeError(error)).toBe('Not found, or outside your offices. Voucher not found (ref c-9)')
    render(<ErrorAlert error={error} />)
    expect(screen.getByRole('alert')).toHaveTextContent('Not found, or outside your offices.')
    expect(screen.getByRole('alert')).toHaveTextContent('Check the link')
  })

  it('leaves other errors as they were', () => {
    expect(describeError(new ApiError(409, 'CONFLICT', 'Already posted', [], null))).toBe('Already posted')
  })
})
