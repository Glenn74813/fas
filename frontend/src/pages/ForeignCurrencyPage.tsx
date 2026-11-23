import { Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Tab, Table, TableBody, TableCell, TableFooter, TableHead, TableRow, Tabs, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { Ref } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

export interface Currency { code: string; name: string; minorUnits: number; active: boolean }

export interface RateView {
  id: string; currency: string; rateDate: string; rate: number; source: string; status: string; correction: boolean
  preparedBy: string | null; preparedAt: string; decidedBy: string | null; decidedAt: string | null; decisionReason: string | null
}

interface Balance {
  accountCode: string; accountName: string | null; fundCode: string; orgUnitCode: string | null; subledgerType: string | null; subledgerRef: string | null
  currency: string; foreignBalance: number; carryingPhp: number; closingRate: number | null; rateDate: string | null; revaluedPhp: number | null
  difference: number; excluded: boolean
}

interface Balances {
  asOf: string; rows: Balance[]; totals: { currency: string; foreignBalance: number; carryingPhp: number; revaluedPhp: number; difference: number }[]
  missingRates: string[]; netGain: number; netLoss: number
}

interface Run { journalId: string; journalNo: string; postingDate: string; description: string; totalDebit: number; status: string }

const RATE_STATUS: Record<string, { label: string; color: 'default' | 'success' | 'warning' | 'error' }> = {
  PENDING: { label: 'Waiting for approval', color: 'warning' },
  APPROVED: { label: 'Approved', color: 'success' },
  REJECTED: { label: 'Rejected', color: 'error' },
  SUPERSEDED: { label: 'Superseded', color: 'default' },
}

// amounts, rates and their dates stay on one line
const NOWRAP = { '& .MuiTableCell-alignRight': { whiteSpace: 'nowrap' } }

/** A foreign amount with the currency's code, e.g. "USD 1,250.00". */
export function foreignAmount(amount: number, currency: string, minorUnits = 2): string {
  return `${currency} ${new Intl.NumberFormat('en-PH', { minimumFractionDigits: minorUnits, maximumFractionDigits: Math.max(minorUnits, 4) }).format(amount)}`
}

/** A rate as PHP per unit, without trailing zeros beyond centavos: 56.1 → "56.10", 0.37125 → "0.37125". */
export function rateText(rate: number): string {
  return new Intl.NumberFormat('en-PH', { minimumFractionDigits: 2, maximumFractionDigits: 8 }).format(rate)
}

/** Currencies, exchange rates and foreign-currency balances with their period-end revaluation (TOR 1.14, 2.1.14, 10.1.13). */
export function ForeignCurrencyPage() {
  const [params, setParams] = useSearchParams()
  const tabs = ['rates', 'balances', 'currencies']
  const tab = tabs.includes(params.get('tab') ?? '') ? params.get('tab')! : 'rates'
  return (
    <>
      <PageHeader title="Foreign currency"
        subtitle="Exchange rates are entered with their source and used only after someone else approves them. Entries in a foreign currency keep the foreign amount and the rate; the books stay in pesos. At period end, foreign-currency balances are revalued at the closing rate and the unrealized gain or loss is posted." />
      <Tabs value={tab} onChange={(_, v) => setParams(v === 'rates' ? {} : { tab: v })} sx={{ mb: 2 }}>
        <Tab value="rates" label="Exchange rates" />
        <Tab value="balances" label="Balances and revaluation" />
        <Tab value="currencies" label="Currencies" />
      </Tabs>
      {tab === 'rates' && <RatesView />}
      {tab === 'balances' && <BalancesView />}
      {tab === 'currencies' && <CurrenciesView />}
    </>
  )
}

function useCurrencies() {
  return useQuery({ queryKey: ['fx-currencies'], queryFn: () => api<Currency[]>('/api/v1/accounting/fx/currencies') })
}

function RatesView() {
  const { can } = useSession()
  const currencies = useCurrencies()
  const [currency, setCurrency] = useState('')
  const [entering, setEntering] = useState(false)
  const rates = useQuery({ queryKey: ['fx-rates', currency], queryFn: () => api<RateView[]>(`/api/v1/accounting/fx/rates${currency ? `?currency=${currency}` : ''}`) })
  const foreign = (currencies.data ?? []).filter((c) => c.code !== 'PHP')
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center' }}>
        <TextField select size="small" label="Currency" value={currency} onChange={(e) => setCurrency(e.target.value)} sx={{ minWidth: 220 }}>
          <MenuItem value="">All currencies</MenuItem>
          {foreign.map((c) => <MenuItem key={c.code} value={c.code}>{c.code} · {c.name}</MenuItem>)}
        </TextField>
        <Stack direction="row" sx={{ flex: 1 }} />
        {can('acct:fx:maintain') && <Button variant="contained" onClick={() => setEntering(true)} disabled={foreign.length === 0}>Enter rate</Button>}
      </Stack>
      <ErrorAlert error={rates.error ?? currencies.error} />
      <Table size="small" aria-label="Exchange rates" sx={NOWRAP}>
        <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Currency</TableCell><TableCell align="right">Pesos per unit</TableCell><TableCell>Source</TableCell><TableCell>Status</TableCell><TableCell>Entered by</TableCell><TableCell>Decided by</TableCell></TableRow></TableHead>
        <TableBody>
          {(rates.data ?? []).map((r) => {
            const s = RATE_STATUS[r.status] ?? { label: r.status.toLowerCase(), color: 'default' as const }
            return (
              <TableRow key={r.id} hover>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(r.rateDate)}</TableCell>
                <TableCell>{r.currency}</TableCell>
                <TableCell align="right">₱{rateText(r.rate)}</TableCell>
                <TableCell>{r.source}{r.correction && <Chip size="small" label="Correction" sx={{ ml: 1 }} />}</TableCell>
                <TableCell><Chip size="small" color={s.color} label={s.label} /></TableCell>
                <TableCell>{r.preparedBy}</TableCell>
                <TableCell>{r.decidedBy ?? ''}{r.decisionReason ? ` · ${r.decisionReason}` : ''}</TableCell>
              </TableRow>
            )
          })}
          {rates.data?.length === 0 && <TableRow><TableCell colSpan={7}><Typography variant="body2" color="text.secondary">No exchange rates yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      {entering && <RateDialog currencies={foreign.filter((c) => c.active)} onClose={() => setEntering(false)} />}
    </>
  )
}

function RateDialog({ currencies, onClose }: { currencies: Currency[]; onClose: () => void }) {
  const [form, setForm] = useState({ currency: currencies[0]?.code ?? '', rateDate: today(), rate: '', source: '' })
  const save = useAction(() => api<RateView>('/api/v1/accounting/fx/rates', { method: 'POST', body: { ...form, rate: form.rate } }), [['fx-rates'], ['tasks']])
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Enter exchange rate</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField select label="Currency" value={form.currency} onChange={set('currency')}>
            {currencies.map((c) => <MenuItem key={c.code} value={c.code}>{c.code} · {c.name}</MenuItem>)}
          </TextField>
          <TextField type="date" label="Rate date" value={form.rateDate} onChange={set('rateDate')} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label={`Pesos per one ${form.currency}`} value={form.rate} onChange={set('rate')} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
          <TextField label="Source" value={form.source} onChange={set('source')} helperText="Where the rate comes from, e.g. the reference rate PCSO adopts for the day" slotProps={{ htmlInput: { maxLength: 200 } }} />
          <Alert severity="info">The rate is used only after someone else approves it. If an approved rate exists for that date, this becomes its correction.</Alert>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !form.currency || !form.rate || !form.source.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function BalancesView() {
  const { can } = useSession()
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const [asOf, setAsOf] = useState(today())
  const [fund, setFund] = useState('')
  const [confirm, setConfirm] = useState(false)
  const q = `asOf=${asOf}${fund ? `&fund=${fund}` : ''}`
  const balances = useQuery({ queryKey: ['fx-balances', q], queryFn: () => api<Balances>(`/api/v1/accounting/fx/balances?${q}`) })
  const runs = useQuery({ queryKey: ['fx-runs'], queryFn: () => api<Run[]>('/api/v1/accounting/fx/revaluations') })
  const revalue = useAction(() => api<{ journalNo: string; lines: number; netGain: number; netLoss: number }>('/api/v1/accounting/fx/revaluations', {
    method: 'POST', body: { asOf, fundCode: fund || null },
  }), [['fx-balances'], ['fx-runs'], ['journals']])
  const b = balances.data
  const pending = (b?.rows ?? []).some((r) => !r.excluded && r.difference !== 0)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField type="date" size="small" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField select size="small" label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">All</MenuItem>
          {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
        </TextField>
        <Stack direction="row" sx={{ flex: 1 }} />
        <Button onClick={() => window.print()}>Print</Button>
        {can('acct:fx:revalue') && <Button variant="contained" disabled={!pending || (b?.missingRates.length ?? 0) > 0} onClick={() => setConfirm(true)}>Post revaluation</Button>}
      </Stack>
      <ErrorAlert error={balances.error ?? revalue.error} />
      {revalue.data && <Alert severity="success" sx={{ mb: 2 }}>Posted journal {revalue.data.journalNo}: unrealized gain {peso(revalue.data.netGain)}, unrealized loss {peso(revalue.data.netLoss)}.</Alert>}
      {b && b.missingRates.length > 0 && <Alert severity="warning" sx={{ mb: 2 }}>No approved closing rate on or before {formatDate(b.asOf)} for {b.missingRates.join(', ')}. Enter and approve one before revaluing.</Alert>}
      {b && (
        <>
          <Table size="small" aria-label="Foreign-currency balances" sx={NOWRAP}>
            <TableHead><TableRow><TableCell>Account</TableCell><TableCell>Fund · office</TableCell><TableCell>Currency</TableCell><TableCell align="right">Foreign balance</TableCell><TableCell align="right">Carrying amount</TableCell><TableCell align="right">Closing rate</TableCell><TableCell align="right">At closing rate</TableCell><TableCell align="right">Unrealized gain (loss)</TableCell></TableRow></TableHead>
            <TableBody>
              {b.rows.map((r, i) => (
                <TableRow key={i}>
                  <TableCell><span style={{ fontFamily: 'monospace' }}>{r.accountCode}</span> {r.accountName}{r.subledgerRef ? ` · ${r.subledgerRef}` : ''}</TableCell>
                  <TableCell>{r.fundCode} · {r.orgUnitCode}</TableCell>
                  <TableCell>{r.currency}</TableCell>
                  <TableCell align="right">{foreignAmount(r.foreignBalance, r.currency)}</TableCell>
                  <TableCell align="right">{peso(r.carryingPhp)}</TableCell>
                  <TableCell align="right">{r.closingRate === null ? '—' : <>₱{rateText(r.closingRate)}<Typography variant="caption" color="text.secondary" component="div">{formatDate(r.rateDate!)}</Typography></>}</TableCell>
                  <TableCell align="right">{r.revaluedPhp === null ? '—' : peso(r.revaluedPhp)}</TableCell>
                  <TableCell align="right">{r.excluded ? <Chip size="small" label="Not revalued" /> : <span style={{ color: r.difference < 0 ? '#b42318' : undefined }}>{peso(r.difference)}</span>}</TableCell>
                </TableRow>
              ))}
              {b.rows.length === 0 && <TableRow><TableCell colSpan={8}><Typography variant="body2" color="text.secondary">No foreign-currency balances as of {formatDate(b.asOf)}.</Typography></TableCell></TableRow>}
            </TableBody>
            {b.totals.length > 0 && (
              <TableFooter>
                {b.totals.map((t) => (
                  <TableRow key={t.currency}>
                    <TableCell colSpan={3}>Total {t.currency}</TableCell>
                    <TableCell align="right">{foreignAmount(t.foreignBalance, t.currency)}</TableCell>
                    <TableCell align="right">{peso(t.carryingPhp)}</TableCell><TableCell />
                    <TableCell align="right">{peso(t.revaluedPhp)}</TableCell><TableCell align="right">{peso(t.difference)}</TableCell>
                  </TableRow>
                ))}
              </TableFooter>
            )}
          </Table>
          <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
            Net unrealized gain {peso(b.netGain)} · net unrealized loss {peso(b.netLoss)}. A positive difference raises an asset or lowers a liability.
          </Typography>
        </>
      )}
      <Typography variant="h6" sx={{ mt: 3, mb: 1 }}>Revaluations posted</Typography>
      <Table size="small" aria-label="Revaluations posted" sx={NOWRAP}>
        <TableHead><TableRow><TableCell>Journal</TableCell><TableCell>Date</TableCell><TableCell>Description</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
        <TableBody>
          {(runs.data ?? []).map((r) => (
            <TableRow key={r.journalId}><TableCell>{r.journalNo}</TableCell><TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(r.postingDate)}</TableCell><TableCell>{r.description}</TableCell><TableCell align="right">{peso(r.totalDebit)}</TableCell></TableRow>
          ))}
          {runs.data?.length === 0 && <TableRow><TableCell colSpan={4}><Typography variant="body2" color="text.secondary">None yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      {confirm && b && (
        <Dialog open onClose={() => setConfirm(false)}>
          <DialogTitle>Post revaluation as of {formatDate(b.asOf)}?</DialogTitle>
          <DialogContent>
            <Typography>Unrealized gain {peso(b.netGain)} and unrealized loss {peso(b.netLoss)} will be posted to the accounts set in the posting rules for foreign-exchange revaluation.</Typography>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setConfirm(false)}>Cancel</Button>
            <Button variant="contained" disabled={revalue.isPending} onClick={() => revalue.mutate(undefined, { onSettled: () => setConfirm(false) })}>Post</Button>
          </DialogActions>
        </Dialog>
      )}
    </>
  )
}

function CurrenciesView() {
  const { can } = useSession()
  const currencies = useCurrencies()
  const [form, setForm] = useState({ code: '', name: '', minorUnits: '2' })
  const add = useAction(() => api<Currency>('/api/v1/accounting/fx/currencies', { method: 'POST', body: { ...form, minorUnits: Number(form.minorUnits) } }), [['fx-currencies']])
  const toggle = useAction((c: Currency) => api<Currency>(`/api/v1/accounting/fx/currencies/${c.code}/${c.active ? 'deactivate' : 'activate'}`, { method: 'POST' }), [['fx-currencies']])
  return (
    <>
      <ErrorAlert error={currencies.error ?? add.error ?? toggle.error} />
      {can('acct:fx:maintain') && (
        <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
          <TextField size="small" label="Code" value={form.code} onChange={(e) => setForm({ ...form, code: e.target.value.toUpperCase() })} sx={{ width: 110, minWidth: 110 }} slotProps={{ htmlInput: { maxLength: 3 } }} helperText="ISO 4217" />
          <TextField size="small" label="Name" value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} sx={{ width: 260 }} helperText=" " />
          <TextField size="small" select label="Decimal places" value={form.minorUnits} onChange={(e) => setForm({ ...form, minorUnits: e.target.value })} sx={{ width: 150, minWidth: 150 }} helperText=" ">
            {['0', '2', '3'].map((m) => <MenuItem key={m} value={m}>{m}</MenuItem>)}
          </TextField>
          <Button variant="contained" sx={{ mb: 2.5 }} disabled={add.isPending || form.code.length !== 3 || !form.name.trim()}
            onClick={() => add.mutate(undefined, { onSuccess: () => setForm({ code: '', name: '', minorUnits: '2' }) })}>Add currency</Button>
        </Stack>
      )}
      <Table size="small" aria-label="Currencies">
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Name</TableCell><TableCell>Decimal places</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(currencies.data ?? []).map((c) => (
            <TableRow key={c.code}>
              <TableCell>{c.code}</TableCell><TableCell>{c.name}{c.code === 'PHP' && <Chip size="small" label="Functional currency" sx={{ ml: 1 }} />}</TableCell>
              <TableCell>{c.minorUnits}</TableCell>
              <TableCell><Chip size="small" color={c.active ? 'success' : 'default'} label={c.active ? 'Active' : 'Inactive'} /></TableCell>
              <TableCell align="right">{can('acct:fx:maintain') && c.code !== 'PHP' && <Button size="small" onClick={() => toggle.mutate(c)}>{c.active ? 'Deactivate' : 'Activate'}</Button>}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </>
  )
}
