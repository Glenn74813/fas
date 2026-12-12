import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ACCOUNTS, AccountField, matchAccount } from './AccountField'

const CHART = [
  { code: '1-01-01-010', name: 'Cash - Collecting Officers', type: 'ASSET', postable: true, controlAccount: false },
  { code: '1-01-01-0100', name: 'Cash - Disbursing Officers', type: 'ASSET', postable: true, controlAccount: false },
  { code: '5-02-01-010', name: 'Travelling Expenses - Local', type: 'EXPENSE', postable: true, controlAccount: false },
  { code: '5-02-99-990', name: 'Other Expenses', type: 'EXPENSE', postable: true, controlAccount: false },
  { code: '5-02-99-991', name: 'Other Expenses', type: 'EXPENSE', postable: true, controlAccount: false },
]

describe('matchAccount (TOR 2.1.10)', () => {
  it('takes an exact code in any letter case, the label, or a name only one account has', () => {
    expect(matchAccount('1-01-01-010', CHART)?.name).toBe('Cash - Collecting Officers')
    expect(matchAccount(' 5-02-01-010 ', CHART)?.code).toBe('5-02-01-010')
    expect(matchAccount('1-01-01-010 · Cash - Collecting Officers', CHART)?.code).toBe('1-01-01-010')
    expect(matchAccount('travelling expenses - local', CHART)?.code).toBe('5-02-01-010')
  })

  it('takes nothing for part of a code or a name two accounts share', () => {
    expect(matchAccount('1-01-01', CHART)).toBeNull()
    expect(matchAccount('Other Expenses', CHART)).toBeNull()
    expect(matchAccount('', CHART)).toBeNull()
  })
})

describe('AccountField', () => {
  afterEach(() => vi.unstubAllGlobals())

  function Harness({ onChange }: { onChange: (code: string) => void }) {
    const [value, setValue] = useState('')
    return (
      <>
        <AccountField label="Account" value={value} rule={ACCOUNTS.entry} onChange={(c) => { setValue(c); onChange(c) }} />
        <button type="button">next</button>
      </>
    )
  }

  it('commits an exact code typed and left with Tab, and shows the account name', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify(CHART), { headers: { 'Content-Type': 'application/json' } })))
    const onChange = vi.fn()
    render(<QueryClientProvider client={new QueryClient()}><Harness onChange={onChange} /></QueryClientProvider>)
    await waitFor(() => expect(fetch).toHaveBeenCalled())
    const input = screen.getByRole('combobox', { name: 'Account' })
    const user = userEvent.setup()
    await user.click(input)
    await screen.findAllByRole('option')
    await user.type(input, '1-01-01-010')
    await user.tab()
    expect(onChange).toHaveBeenLastCalledWith('1-01-01-010')
    await waitFor(() => expect(input).toHaveValue('1-01-01-010 · Cash - Collecting Officers'))
  })

  it('finds the code when the name is typed', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify(CHART), { headers: { 'Content-Type': 'application/json' } })))
    const onChange = vi.fn()
    render(<QueryClientProvider client={new QueryClient()}><Harness onChange={onChange} /></QueryClientProvider>)
    const input = screen.getByRole('combobox', { name: 'Account' })
    const user = userEvent.setup()
    await user.click(input)
    await screen.findAllByRole('option')
    await user.type(input, 'Travelling')
    expect(screen.getAllByRole('option').map((o) => o.textContent)).toEqual(['5-02-01-010 · Travelling Expenses - Local'])
    await user.keyboard('{Enter}')
    expect(onChange).toHaveBeenLastCalledWith('5-02-01-010')
  })
})
