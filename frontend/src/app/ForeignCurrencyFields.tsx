import { Alert, MenuItem, Stack, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { api } from '../api/client'
import { type Currency, rateText } from '../pages/ForeignCurrencyPage'
import { pesoEquivalent, peso } from '../pages/JournalsPage'
import { PickField } from './PickField'
import { useSession } from './session'

/** What a document keeps of its currency: '' or PHP for pesos; an own rate only with its reason (TOR 1.14). */
export interface ForeignDraft { currency: string; fxRate: string; fxRateReason: string }

export const PESOS: ForeignDraft = { currency: '', fxRate: '', fxRateReason: '' }

/** The request fields for a document: null currency for pesos. */
export function foreignBody(f: ForeignDraft) {
  const foreign = f.currency && f.currency !== 'PHP'
  return {
    currency: foreign ? f.currency : null,
    fxRate: foreign && f.fxRate.trim() ? f.fxRate.trim() : null,
    fxRateReason: foreign && f.fxRate.trim() ? f.fxRateReason.trim() || null : null,
  }
}

/** The rate used: the own rate typed, else the approved one; undefined when neither is known yet. */
export function rateInUse(f: ForeignDraft, approved: number | undefined): number | undefined {
  const own = Number(f.fxRate)
  return f.fxRate.trim() && own > 0 ? own : approved
}

/**
 * Currency of a document and its peso equivalent, live: the approved rate on {@code date} (the latest approved on or
 * before it) unless an own rate is typed, which needs a reason (e.g. the bank's actual rate). Shown only to users who
 * may see rates; a document without a currency is in pesos.
 */
export function ForeignCurrencyFields({ value, onChange, date, amount, label = 'Amounts in', disabled }: {
  value: ForeignDraft
  onChange: (v: ForeignDraft) => void
  date: string
  /** The foreign total typed, for the peso equivalent. */
  amount: string
  label?: string
  disabled?: boolean
}) {
  const { can } = useSession()
  const currencies = useQuery({ queryKey: ['fx-currencies'], enabled: can('acct:fx:read'), queryFn: () => api<Currency[]>('/api/v1/accounting/fx/currencies') })
  const foreign = (currencies.data ?? []).filter((c) => c.code !== 'PHP' && c.active)
  const cur = value.currency && value.currency !== 'PHP' ? value.currency : ''
  const approved = useQuery({
    queryKey: ['fx-effective', cur, date], enabled: !!cur && !!date, retry: false,
    queryFn: () => api<{ rate: number; rateDate: string }>(`/api/v1/accounting/fx/rates/effective?currency=${cur}&date=${date}`),
  })
  if (foreign.length === 0 && !cur) return null
  const rate = rateInUse(value, approved.data?.rate)
  const php = rate && amount ? pesoEquivalent(amount, rate) : ''
  return (
    <Stack direction="row" sx={{ gap: 2, alignItems: 'center', flexWrap: 'wrap', my: 1 }}>
      <PickField label={label} value={cur || 'PHP'} disabled={disabled} sx={{ minWidth: 200 }}
        onChange={(e) => onChange({ ...PESOS, currency: e.target.value === 'PHP' ? '' : e.target.value })}>
        <MenuItem value="PHP">Philippine peso</MenuItem>
        {foreign.map((c) => <MenuItem key={c.code} value={c.code}>{c.name} ({c.code})</MenuItem>)}
      </PickField>
      {cur && (
        <>
          <Typography variant="body2" color="text.secondary">
            {approved.data ? `Approved rate ${rateText(approved.data.rate)} of ${approved.data.rateDate}` : approved.isError ? 'No approved rate on or before this date' : ''}
          </Typography>
          <TextField size="small" label="Own rate (optional)" value={value.fxRate} disabled={disabled} sx={{ width: 160 }}
            onChange={(e) => onChange({ ...value, fxRate: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
          {value.fxRate.trim() && (
            <TextField size="small" label="Reason for the own rate" value={value.fxRateReason} required disabled={disabled} sx={{ minWidth: 260, flex: 1 }}
              onChange={(e) => onChange({ ...value, fxRateReason: e.target.value })} />
          )}
          <Typography variant="body2" aria-label="Peso equivalent"><b>{php ? `= ${peso(Number(php))}` : ''}</b></Typography>
        </>
      )}
      {cur && approved.isError && !value.fxRate.trim() && (
        <Alert severity="warning" sx={{ width: '100%' }}>Have the {cur} rate for this date entered (or uploaded) and approved, or give the bank's own rate with its reason.</Alert>
      )}
    </Stack>
  )
}
