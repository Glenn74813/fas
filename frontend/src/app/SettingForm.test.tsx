import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen } from '@testing-library/react'
import { useState } from 'react'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { SettingForm } from './SettingForm'
import { StaticSession } from './session'
import type { Json, SchemaField } from './settingSchema'

const f = (name: string, label: string, kind: SchemaField['kind'], extra: Partial<SchemaField> = {}): SchemaField => ({
  name, label, kind, required: false, min: null, max: null, unit: null, help: null, options: [], picker: null, fields: [], item: null, key: null,
  maxLength: null, pattern: null, unique: false, ...extra,
})

const bands = f('', '', 'OBJECT', {
  fields: [
    f('method', 'Charged to', 'ENUM', { required: true, options: [{ value: 'ALLOWANCE', label: 'Allowance for impairment' }, { value: 'DIRECT', label: 'Directly to expense' }] }),
    f('bands', 'Amount bands', 'TABLE', { fields: [f('authority', 'Approving authority', 'TEXT', { required: true }), f('upTo', 'Up to', 'NUMBER', { unit: 'pesos' }), f('external', 'Decided by COA', 'BOOLEAN')] }),
    f('order', 'Order', 'LIST', { item: f('', 'Charge', 'TEXT') }),
  ],
})

let last: Json | undefined
function Harness({ initial }: { initial: Json }) {
  const [v, setV] = useState<Json | undefined>(initial)
  return <SettingForm field={bands} value={v} onChange={(x) => { last = x; setV(x) }} />
}

function renderForm(initial: Json) {
  vi.stubGlobal('fetch', vi.fn(async () => new Response('[]', { headers: { 'Content-Type': 'application/json' } })))
  return render(
    <QueryClientProvider client={new QueryClient()}>
      <StaticSession me={{ id: 'u1', displayName: 'Maker', upn: null, permissions: ['cfg:config:propose'] }}>
        <MemoryRouter><Harness initial={initial} /></MemoryRouter>
      </StaticSession>
    </QueryClientProvider>,
  )
}

describe('setting form editor', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('edits table cells and adds, moves and removes rows', () => {
    renderForm({ method: 'ALLOWANCE', bands: [{ authority: 'Audit Team Leader', upTo: 100000 }], order: [] })
    expect(screen.getByRole('table', { name: 'Amount bands' })).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText('Up to, Amount bands row 1'), { target: { value: '250000' } })
    expect(last).toEqual({ method: 'ALLOWANCE', bands: [{ authority: 'Audit Team Leader', upTo: 250000 }], order: [] })

    fireEvent.click(screen.getByRole('button', { name: 'Add row to Amount bands' }))
    fireEvent.change(screen.getByLabelText('Approving authority, Amount bands row 2'), { target: { value: 'Regional Director' } })
    fireEvent.click(screen.getByLabelText('Decided by COA, Amount bands row 2'))
    expect((last as { bands: unknown[] }).bands).toEqual([{ authority: 'Audit Team Leader', upTo: 250000 }, { external: true, authority: 'Regional Director' }])

    fireEvent.click(screen.getByRole('button', { name: 'Move Amount bands row 2 up' }))
    expect((last as { bands: { authority: string }[] }).bands.map((b) => b.authority)).toEqual(['Regional Director', 'Audit Team Leader'])
    fireEvent.click(screen.getByRole('button', { name: 'Remove Amount bands row 1' }))
    expect((last as { bands: { authority: string }[] }).bands.map((b) => b.authority)).toEqual(['Audit Team Leader'])
  })

  it('edits lists entry by entry', () => {
    renderForm({ method: 'DIRECT', bands: [], order: ['PENALTY', 'PRINCIPAL'] })
    fireEvent.click(screen.getByRole('button', { name: 'Move Order entry 2 up' }))
    expect((last as { order: string[] }).order).toEqual(['PRINCIPAL', 'PENALTY'])
    fireEvent.click(screen.getByRole('button', { name: 'Add to Order' }))
    fireEvent.change(screen.getByLabelText('Charge, Order entry 3'), { target: { value: 'INTEREST' } })
    expect((last as { order: string[] }).order).toEqual(['PRINCIPAL', 'PENALTY', 'INTEREST'])
    expect(screen.getByText('No rows yet.')).toBeInTheDocument()
  })
})
