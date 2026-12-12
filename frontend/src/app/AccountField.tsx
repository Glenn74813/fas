import { Autocomplete, TextField } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'

/** Which accounts a field takes: account types (none: all), detail accounts only, and control accounts excluded, only, or either. */
export interface AccountRule {
  types?: string[]
  detail?: boolean
  control?: 'ANY' | 'EXCLUDE' | 'ONLY'
}

export interface AccountOption {
  code: string
  name: string
  type: string
  postable: boolean
  controlAccount: boolean
}

/** The usual fields' rules, so each form asks for the same thing. */
export const ACCOUNTS = {
  /** An expense charged directly (petty cash, schedules, liquidations). */
  expense: { types: ['EXPENSE'], control: 'EXCLUDE' },
  /** What a purchase is charged to: an expense, or an asset for property and stock. */
  purchase: { types: ['EXPENSE', 'ASSET'], control: 'EXCLUDE' },
  /** A charge on a voucher or payment request: any detail account except a control account. */
  charge: { control: 'EXCLUDE' },
  /** A journal line: any detail account (control accounts need the subledger reference and permission). */
  entry: {},
  /** A cash or bank account. */
  asset: { types: ['ASSET'], control: 'EXCLUDE' },
  /** A control account kept by a subsidiary ledger. */
  control: { control: 'ONLY' },
  /** Any account, summary accounts too, for reports. */
  report: { detail: false },
} satisfies Record<string, AccountRule>

/** The query string for a rule (and a date for the chart as it stands then). */
export function accountQuery(rule: AccountRule, asOf?: string): string {
  const parts = [...(rule.types ?? []).map((t) => `types=${t}`), `detail=${rule.detail ?? true}`, `control=${rule.control ?? 'ANY'}`]
  if (asOf) parts.push(`asOf=${asOf}`)
  return parts.join('&')
}

export function accountLabel(o: { code: string; name: string }): string {
  return o.name ? `${o.code} · ${o.name}` : o.code
}

/**
 * The account typed in full (TOR 2.1.10): its exact code (any letter case), its "code · name" label, or its exact name
 * when only one account has it. Null when the text does not name exactly one account.
 */
export function matchAccount<T extends { code: string; name: string }>(text: string, options: readonly T[]): T | null {
  const t = text.trim().toUpperCase()
  if (!t) return null
  const byCode = options.find((o) => o.code.toUpperCase() === t || accountLabel(o).toUpperCase() === t)
  if (byCode) return byCode
  const byName = options.filter((o) => o.name.trim().toUpperCase() === t)
  return byName.length === 1 ? byName[0]! : null
}

function useAccounts(rule: AccountRule, asOf?: string) {
  const q = accountQuery(rule, asOf)
  return useQuery({ queryKey: ['account-options', q], queryFn: () => api<AccountOption[]>(`/api/v1/accounting/account-options?${q}`), staleTime: 60_000 })
}

/** Account names by code (the whole chart, summary accounts too), for showing codes kept in settings and reports. */
export function useAccountNames(enabled = true): Map<string, string> {
  const q = accountQuery(ACCOUNTS.report)
  const accounts = useQuery({ queryKey: ['account-options', q], enabled, staleTime: 60_000,
    queryFn: () => api<AccountOption[]>(`/api/v1/accounting/account-options?${q}`) })
  return new Map((accounts.data ?? []).map((a) => [a.code, a.name]))
}

/**
 * A searchable account field: the accounts that fit the field, by code and name. A code already on a record that the
 * list no longer offers (e.g. since closed) still shows, so editing never loses it; the server checks it on save.
 * Typing a full code (or a name only one account has) and leaving the field with Tab takes that account and shows its
 * name; Enter takes the highlighted one (TOR 2.1.10).
 */
export function AccountField({ value, onChange, rule, label = 'Account', asOf, width = 260, size = 'small', required, helperText, ariaLabel, disabled }: {
  value: string
  onChange: (code: string) => void
  rule: AccountRule
  label?: string
  asOf?: string
  width?: number | string
  size?: 'small' | 'medium'
  required?: boolean
  helperText?: string
  ariaLabel?: string
  disabled?: boolean
}) {
  const accounts = useAccounts(rule, asOf)
  const options = accounts.data ?? []
  const selected = options.find((o) => o.code === value) ?? (value ? { code: value, name: '', type: '', postable: true, controlAccount: false } : null)
  const [typed, setTyped] = useState('')
  const commitTyped = () => {
    const match = matchAccount(typed, options)
    if (match && match.code !== value) onChange(match.code)
  }
  return (
    <Autocomplete size={size} options={options} value={selected} sx={{ width }} disabled={disabled} loading={accounts.isLoading}
      autoHighlight getOptionLabel={accountLabel} isOptionEqualToValue={(a, b) => a.code === b.code}
      onChange={(_, o) => onChange(o?.code ?? '')} noOptionsText="No account in the chart fits this field"
      onInputChange={(_, v, reason) => setTyped(reason === 'input' ? v : '')}
      onBlur={commitTyped}
      renderInput={(params) => (
        <TextField {...params} label={label} required={required} helperText={helperText}
          slotProps={{ ...params.slotProps, htmlInput: { ...params.slotProps.htmlInput, ...(ariaLabel ? { 'aria-label': ariaLabel } : {}) } }} />
      )} />
  )
}

/** Several accounts at once (e.g. a statement line made of accounts), kept as "code, code". */
export function AccountsField({ value, onChange, rule, label = 'Accounts', asOf, width = 320, disabled, ariaLabel }: {
  value: string
  onChange: (codes: string) => void
  rule: AccountRule
  label?: string
  asOf?: string
  width?: number | string
  disabled?: boolean
  ariaLabel?: string
}) {
  const accounts = useAccounts(rule, asOf)
  const options = accounts.data ?? []
  const codes = value.split(',').map((c) => c.trim()).filter(Boolean)
  const selected = codes.map((c) => options.find((o) => o.code === c) ?? { code: c, name: '', type: '', postable: true, controlAccount: false })
  return (
    <Autocomplete multiple size="small" options={options} value={selected} sx={{ width }} disabled={disabled}
      getOptionLabel={accountLabel} isOptionEqualToValue={(a, b) => a.code === b.code} filterSelectedOptions
      onChange={(_, os) => onChange(os.map((o) => o.code).join(', '))}
      renderInput={(params) => (
        <TextField {...params} label={label} slotProps={{ ...params.slotProps, htmlInput: { ...params.slotProps.htmlInput, ...(ariaLabel ? { 'aria-label': ariaLabel } : {}) } }} />
      )} />
  )
}
