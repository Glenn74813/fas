import { Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Tab, Table, TableBody, TableCell, TableFooter, TableHead, TableRow, Tabs, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { Ref } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, formatDateTime, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'

/** {@code pendingChange}: ADD, ACTIVATE or DEACTIVATE while a change waits for approval (TOR 2.1.14). */
export interface Currency { code: string; name: string; minorUnits: number; active: boolean; pendingChange?: string | null }

interface CurrencyChange {
  id: string; currency: string; changeType: string; name: string | null; minorUnits: number | null; reason: string; status: string
  requestedBy: string; requestedAt: string; decidedBy: string | null; decidedAt: string | null; decisionReason: string | null; mine: boolean
}

export interface RateView {
  id: string; currency: string; rateDate: string; rate: number; source: string; status: string; correction: boolean
  preparedBy: string | null; preparedAt: string; decidedBy: string | null; decidedAt: string | null; decisionReason: string | null
  rateType?: string; previousRate?: number | null; variancePct?: number | null; varianceNote?: string | null
}

/** The approved foreign-exchange settings in force (TOR 2.1.14). */
interface FxSettingsView {
  asOf: string; sources: string[]; rateTypes: Record<string, string>; warnPercent: number | null; refusePercent: number | null; revaluationAutoReverse: boolean
}

const RATE_TYPE: Record<string, string> = { TRANSACTION: 'Transaction (spot) rate', AVERAGE: 'Average rate', CLOSING: 'Closing rate' }
const USE_NAME: Record<string, string> = { TRANSACTIONS: 'Documents and journals', REVALUATION: 'Period-end revaluation' }
const CHANGE_NAME: Record<string, string> = { ADD: 'Add', ACTIVATE: 'Activate', DEACTIVATE: 'Deactivate' }
const CHANGE_STATUS: Record<string, { label: string; color: 'default' | 'success' | 'warning' | 'error' }> = {
  PENDING: { label: 'Waiting for approval', color: 'warning' },
  APPLIED: { label: 'Approved', color: 'success' },
  REJECTED: { label: 'Disapproved', color: 'error' },
  CANCELLED: { label: 'Withdrawn', color: 'default' },
}
const RUN_STATUS: Record<string, { label: string; color: 'default' | 'success' | 'warning' | 'error' }> = {
  PENDING: { label: 'Waiting for approval', color: 'warning' },
  POSTED: { label: 'Posted', color: 'success' },
  REJECTED: { label: 'Disapproved', color: 'error' },
  CANCELLED: { label: 'Withdrawn', color: 'default' },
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

/** A revaluation run (TOR 2.1.14, 2.1.16): prepared, approved by someone else, then posted. */
interface Run {
  id: string; asOf: string; fundCode: string | null; description: string; status: string; netGain: number; netLoss: number; lines: number
  journalId: string | null; journalNo: string | null; autoReverseOn: string | null; reversalJournalNo: string | null
  preparedBy: string | null; preparedAt: string; decidedBy: string | null; decidedAt: string | null; decisionReason: string | null; preparedByMe: boolean
}

interface PlannedLine { accountCode: string; fundCode: string; debit: number | null; credit: number | null; memo: string; currency: string | null }

interface Preview { asOf: string; lines: PlannedLine[]; netGain: number; netLoss: number; autoReverseOn: string | null }

const RATE_STATUS: Record<string, { label: string; color: 'default' | 'success' | 'warning' | 'error' }> = {
  PENDING: { label: 'Waiting for approval', color: 'warning' },
  APPROVED: { label: 'Approved', color: 'success' },
  REJECTED: { label: 'Disapproved', color: 'error' },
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
  const tabs = ['rates', 'balances', 'currencies', 'settings']
  const tab = tabs.includes(params.get('tab') ?? '') ? params.get('tab')! : 'rates'
  return (
    <>
      <PageHeader title="Foreign currency"
        subtitle="Exchange rates are entered with their source and type and used only after someone else approves them; currencies are added or withdrawn the same way. Entries in a foreign currency keep the foreign amount and the rate; the books stay in pesos. At period end, foreign-currency balances are revalued at the closing rate: the revaluation is prepared, approved by someone else and then posted." />
      <Tabs value={tab} onChange={(_, v) => setParams(v === 'rates' ? {} : { tab: v })} sx={{ mb: 2 }}>
        <Tab value="rates" label="Exchange rates" />
        <Tab value="balances" label="Balances and revaluation" />
        <Tab value="currencies" label="Currencies" />
        <Tab value="settings" label="Settings in force" />
      </Tabs>
      {tab === 'rates' && <RatesView />}
      {tab === 'balances' && <BalancesView />}
      {tab === 'currencies' && <CurrenciesView />}
      {tab === 'settings' && <SettingsView />}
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
        <PickField size="small" label="Currency" value={currency} onChange={(e) => setCurrency(e.target.value)} sx={{ minWidth: 220 }}>
          <MenuItem value="">All currencies</MenuItem>
          {foreign.map((c) => <MenuItem key={c.code} value={c.code}>{c.code} · {c.name}</MenuItem>)}
        </PickField>
        <Stack direction="row" sx={{ flex: 1 }} />
        {can('acct:fx:maintain') && <Button variant="contained" onClick={() => setEntering(true)} disabled={foreign.length === 0}>Enter rate</Button>}
      </Stack>
      <ErrorAlert error={rates.error ?? currencies.error} />
      <Table size="small" aria-label="Exchange rates" sx={NOWRAP}>
        <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Currency</TableCell><TableCell>Type</TableCell><TableCell align="right">Pesos per unit</TableCell><TableCell align="right">Change from previous</TableCell><TableCell>Source</TableCell><TableCell>Status</TableCell><TableCell>Entered by</TableCell><TableCell>Decided by</TableCell></TableRow></TableHead>
        <TableBody>
          {(rates.data ?? []).map((r) => {
            const s = RATE_STATUS[r.status] ?? { label: r.status.toLowerCase(), color: 'default' as const }
            return (
              <TableRow key={r.id} hover>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(r.rateDate)}</TableCell>
                <TableCell>{r.currency}</TableCell>
                <TableCell>{RATE_TYPE[r.rateType ?? 'TRANSACTION']}</TableCell>
                <TableCell align="right">₱{rateText(r.rate)}</TableCell>
                <TableCell align="right">{r.variancePct == null ? '' : `${r.variancePct > 0 ? '+' : ''}${r.variancePct.toFixed(2)}%`}
                  {r.varianceNote && <Chip size="small" color="warning" label="Above tolerance" title={r.varianceNote} sx={{ ml: 1 }} />}</TableCell>
                <TableCell>{r.source}{r.correction && <Chip size="small" label="Correction" sx={{ ml: 1 }} />}</TableCell>
                <TableCell><Chip size="small" color={s.color} label={s.label} /></TableCell>
                <TableCell>{r.preparedBy}</TableCell>
                <TableCell>{r.decidedBy ?? ''}{r.decisionReason ? ` · ${r.decisionReason}` : ''}</TableCell>
              </TableRow>
            )
          })}
          {rates.data?.length === 0 && <TableRow><TableCell colSpan={9}><Typography variant="body2" color="text.secondary">No exchange rates yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      {entering && <RateDialog currencies={foreign.filter((c) => c.active)} onClose={() => setEntering(false)} />}
    </>
  )
}

function RateDialog({ currencies, onClose }: { currencies: Currency[]; onClose: () => void }) {
  const [form, setForm] = useState({ currency: currencies[0]?.code ?? '', rateDate: today(), rate: '', source: '', rateType: 'TRANSACTION' })
  const settings = useQuery({ queryKey: ['fx-settings', form.rateDate], queryFn: () => api<FxSettingsView>(`/api/v1/accounting/fx/settings?date=${form.rateDate}`), enabled: !!form.rateDate })
  const sources = settings.data?.sources ?? []
  const save = useAction(() => api<RateView>('/api/v1/accounting/fx/rates', { method: 'POST', body: { ...form, rate: form.rate } }), [['fx-rates'], ['tasks']])
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Enter exchange rate</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField label="Currency" value={form.currency} onChange={set('currency')}>
            {currencies.map((c) => <MenuItem key={c.code} value={c.code}>{c.code} · {c.name}</MenuItem>)}
          </PickField>
          <TextField type="date" label="Rate date" value={form.rateDate} onChange={set('rateDate')} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label={`Pesos per one ${form.currency}`} value={form.rate} onChange={set('rate')} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
          <PickField label="Rate type" value={form.rateType} onChange={set('rateType')}>
            {Object.entries(RATE_TYPE).map(([code, name]) => <MenuItem key={code} value={code}>{name}</MenuItem>)}
          </PickField>
          {sources.length > 0 ? (
            <PickField label="Source" value={form.source} onChange={set('source')} helperText="The approved rate sources">
              {sources.map((s) => <MenuItem key={s} value={s}>{s}</MenuItem>)}
            </PickField>
          ) : (
            <TextField label="Source" value={form.source} onChange={set('source')} helperText="Where the rate comes from, e.g. the reference rate PCSO adopts for the day" slotProps={{ htmlInput: { maxLength: 200 } }} />
          )}
          <Alert severity="info">
            The rate is used only after someone else approves it. If an approved rate of the same type exists for that date, this becomes its correction.
            {settings.data?.refusePercent != null && ` A rate more than ${settings.data.refusePercent}% away from the previous approved rate is refused`}
            {settings.data?.warnPercent != null && `${settings.data?.refusePercent != null ? ';' : ' A rate'} more than ${settings.data.warnPercent}% away is marked for the approver`}
            {(settings.data?.refusePercent != null || settings.data?.warnPercent != null) && '.'}
          </Alert>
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
  const [preview, setPreview] = useState<Preview | null>(null)
  const q = `asOf=${asOf}${fund ? `&fund=${fund}` : ''}`
  const balances = useQuery({ queryKey: ['fx-balances', q], queryFn: () => api<Balances>(`/api/v1/accounting/fx/balances?${q}`) })
  const runs = useQuery({ queryKey: ['fx-runs'], queryFn: () => api<Run[]>('/api/v1/accounting/fx/revaluations') })
  const previewing = useAction(() => api<Preview>('/api/v1/accounting/fx/revaluations/preview', { method: 'POST', body: { asOf, fundCode: fund || null } }), [])
  const revalue = useAction(() => api<Run>('/api/v1/accounting/fx/revaluations', {
    method: 'POST', body: { asOf, fundCode: fund || null },
  }), [['fx-balances'], ['fx-runs'], ['journals'], ['tasks']])
  const b = balances.data
  const pending = (b?.rows ?? []).some((r) => !r.excluded && r.difference !== 0)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField type="date" size="small" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <PickField size="small" label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">All</MenuItem>
          {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
        </PickField>
        <Stack direction="row" sx={{ flex: 1 }} />
        <Button onClick={() => window.print()}>Print</Button>
        {can('acct:fx:revalue') && <Button variant="contained" disabled={!pending || (b?.missingRates.length ?? 0) > 0 || previewing.isPending}
          onClick={() => previewing.mutate(undefined, { onSuccess: (p) => setPreview(p) })}>Prepare revaluation…</Button>}
      </Stack>
      <ErrorAlert error={balances.error ?? revalue.error ?? previewing.error} />
      {revalue.data && <Alert severity="success" sx={{ mb: 2 }}>The revaluation as of {formatDate(revalue.data.asOf)} is waiting for approval by someone else; it is posted when approved.</Alert>}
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
      <Typography variant="h6" sx={{ mt: 3, mb: 1 }}>Revaluations</Typography>
      <Table size="small" aria-label="Revaluations" sx={NOWRAP}>
        <TableHead><TableRow><TableCell>As of</TableCell><TableCell>Description</TableCell><TableCell align="right">Gain</TableCell><TableCell align="right">Loss</TableCell><TableCell>Status</TableCell><TableCell>Prepared by</TableCell><TableCell>Approved by</TableCell><TableCell>Journal</TableCell><TableCell>Reversed on</TableCell></TableRow></TableHead>
        <TableBody>
          {(runs.data ?? []).map((r) => {
            const s = RUN_STATUS[r.status] ?? { label: r.status.toLowerCase(), color: 'default' as const }
            return (
              <TableRow key={r.id}>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(r.asOf)}</TableCell><TableCell>{r.description}{r.fundCode ? ` · ${r.fundCode}` : ''}</TableCell>
                <TableCell align="right">{peso(r.netGain)}</TableCell><TableCell align="right">{peso(r.netLoss)}</TableCell>
                <TableCell><Chip size="small" color={s.color} label={s.label} /></TableCell>
                <TableCell>{r.preparedBy ?? ''}</TableCell>
                <TableCell>{r.decidedBy ? `${r.decidedBy}${r.decidedAt ? ` · ${formatDateTime(r.decidedAt)}` : ''}` : ''}{r.decisionReason && r.status !== 'POSTED' ? ` · ${r.decisionReason}` : ''}</TableCell>
                <TableCell>{r.journalNo ?? ''}</TableCell>
                <TableCell>{r.autoReverseOn ? `${formatDate(r.autoReverseOn)}${r.reversalJournalNo ? ` (${r.reversalJournalNo})` : ''}` : ''}</TableCell>
              </TableRow>
            )
          })}
          {runs.data?.length === 0 && <TableRow><TableCell colSpan={9}><Typography variant="body2" color="text.secondary">None yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      {preview && (
        <Dialog open onClose={() => setPreview(null)} fullWidth maxWidth="md">
          <DialogTitle>Prepare the revaluation as of {formatDate(preview.asOf)}</DialogTitle>
          <DialogContent>
            <Table size="small" aria-label="Revaluation lines" sx={NOWRAP}>
              <TableHead><TableRow><TableCell>Account</TableCell><TableCell>Fund</TableCell><TableCell>Particulars</TableCell><TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell></TableRow></TableHead>
              <TableBody>
                {preview.lines.map((l, i) => (
                  <TableRow key={i}><TableCell sx={{ fontFamily: 'monospace' }}>{l.accountCode}</TableCell><TableCell>{l.fundCode}</TableCell><TableCell>{l.memo}</TableCell>
                    <TableCell align="right">{l.debit ? peso(l.debit) : ''}</TableCell><TableCell align="right">{l.credit ? peso(l.credit) : ''}</TableCell></TableRow>
                ))}
              </TableBody>
            </Table>
            <Typography sx={{ mt: 2 }}>Unrealized gain {peso(preview.netGain)} · unrealized loss {peso(preview.netLoss)}.</Typography>
            <Alert severity="info" sx={{ mt: 2 }}>
              Nothing is posted now: the revaluation waits for approval by someone else and is posted on that approval.
              {preview.autoReverseOn ? ` As the approved setting requires, it is reversed on ${formatDate(preview.autoReverseOn)}, the first day of the next period.` : ''}
            </Alert>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setPreview(null)}>Cancel</Button>
            <Button variant="contained" disabled={revalue.isPending} onClick={() => revalue.mutate(undefined, { onSettled: () => setPreview(null) })}>Send for approval</Button>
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
  const changes = useQuery({ queryKey: ['fx-currency-changes'], queryFn: () => api<CurrencyChange[]>('/api/v1/accounting/fx/currency-changes') })
  const keys = [['fx-currencies'], ['fx-currency-changes'], ['tasks']]
  const add = useAction(() => api<CurrencyChange>('/api/v1/accounting/fx/currencies', { method: 'POST', body: { ...form, minorUnits: Number(form.minorUnits) } }), keys)
  const [toggling, setToggling] = useState<Currency | null>(null)
  const toggle = useAction((v: { c: Currency; reason: string }) => api<CurrencyChange>(`/api/v1/accounting/fx/currencies/${v.c.code}/${v.c.active ? 'deactivate' : 'activate'}`,
    { method: 'POST', body: { reason: v.reason } }), keys)
  return (
    <>
      <ErrorAlert error={currencies.error ?? add.error ?? toggle.error} />
      {can('acct:fx:maintain') && (
        <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
          <TextField size="small" label="Code" value={form.code} onChange={(e) => setForm({ ...form, code: e.target.value.toUpperCase() })} sx={{ width: 110, minWidth: 110 }} slotProps={{ htmlInput: { maxLength: 3 } }} helperText="ISO 4217" />
          <TextField size="small" label="Name" value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} sx={{ width: 260 }} helperText="Added once someone else approves" />
          <PickField size="small" label="Decimal places" value={form.minorUnits} onChange={(e) => setForm({ ...form, minorUnits: e.target.value })} sx={{ width: 150, minWidth: 150 }} helperText=" ">
            {['0', '2', '3'].map((m) => <MenuItem key={m} value={m}>{m}</MenuItem>)}
          </PickField>
          <Button variant="contained" sx={{ mb: 2.5 }} disabled={add.isPending || form.code.length !== 3 || !form.name.trim()}
            onClick={() => add.mutate(undefined, { onSuccess: () => setForm({ code: '', name: '', minorUnits: '2' }) })}>Request currency</Button>
        </Stack>
      )}
      <Table size="small" aria-label="Currencies">
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Name</TableCell><TableCell>Decimal places</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(currencies.data ?? []).map((c) => (
            <TableRow key={c.code}>
              <TableCell>{c.code}</TableCell><TableCell>{c.name}{c.code === 'PHP' && <Chip size="small" label="Functional currency" sx={{ ml: 1 }} />}</TableCell>
              <TableCell>{c.minorUnits}</TableCell>
              <TableCell><Chip size="small" color={c.active ? 'success' : 'default'} label={c.active ? 'Active' : 'Inactive'} />
                {c.pendingChange && <Chip size="small" color="warning" sx={{ ml: 1 }} label={`${CHANGE_NAME[c.pendingChange] ?? ''}: waiting for approval`} />}</TableCell>
              <TableCell align="right">{can('acct:fx:maintain') && c.code !== 'PHP' && !c.pendingChange && <Button size="small" onClick={() => setToggling(c)}>{c.active ? 'Deactivate…' : 'Activate…'}</Button>}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      <Typography variant="h6" sx={{ mt: 3, mb: 1 }}>Currency changes</Typography>
      <Table size="small" aria-label="Currency changes">
        <TableHead><TableRow><TableCell>Requested</TableCell><TableCell>Currency</TableCell><TableCell>Change</TableCell><TableCell>Reason</TableCell><TableCell>Status</TableCell><TableCell>Decided by</TableCell></TableRow></TableHead>
        <TableBody>
          {(changes.data ?? []).map((x) => {
            const s = CHANGE_STATUS[x.status] ?? { label: x.status.toLowerCase(), color: 'default' as const }
            return (
              <TableRow key={x.id}>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{x.requestedBy} · {formatDateTime(x.requestedAt)}</TableCell>
                <TableCell>{x.currency}{x.name ? ` · ${x.name}` : ''}</TableCell>
                <TableCell>{CHANGE_NAME[x.changeType] ?? ''}</TableCell>
                <TableCell>{x.reason}</TableCell>
                <TableCell><Chip size="small" color={s.color} label={s.label} /></TableCell>
                <TableCell>{x.decidedBy ?? ''}{x.decisionReason ? ` · ${x.decisionReason}` : ''}</TableCell>
              </TableRow>
            )
          })}
          {changes.data?.length === 0 && <TableRow><TableCell colSpan={6}><Typography variant="body2" color="text.secondary">None yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      <ReasonDialog open={!!toggling} title={toggling ? `${toggling.active ? 'Deactivate' : 'Activate'} ${toggling.code}?` : ''} reasonRequired
        confirmLabel="Send for approval" busy={toggle.isPending} error={toggle.error}
        description="The change takes effect once someone else approves it."
        onConfirm={(reason) => toggling && toggle.mutate({ c: toggling, reason }, { onSuccess: () => setToggling(null) })}
        onClose={() => { setToggling(null); toggle.reset() }} />
    </>
  )
}

/** The approved foreign-exchange settings in force on a date (TOR 2.1.14); they are changed under Settings like any setting. */
function SettingsView() {
  const [date, setDate] = useState(today())
  const settings = useQuery({ queryKey: ['fx-settings', date], queryFn: () => api<FxSettingsView>(`/api/v1/accounting/fx/settings?date=${date}`) })
  const s = settings.data
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        <TextField type="date" size="small" label="In force on" value={date} onChange={(e) => setDate(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
      </Stack>
      <ErrorAlert error={settings.error} />
      {s && (
        <Table size="small" aria-label="Foreign-exchange settings">
          <TableBody>
            <TableRow><TableCell sx={{ width: 300 }}>Allowed rate sources</TableCell><TableCell>{s.sources.length ? s.sources.join(' · ') : 'Any source (none set)'}</TableCell></TableRow>
            {Object.entries(USE_NAME).map(([use, name]) => (
              <TableRow key={use}><TableCell>Rate type for {name.toLowerCase()}</TableCell><TableCell>{s.rateTypes[use] ? RATE_TYPE[s.rateTypes[use]] : 'The latest approved rate of any type'}</TableCell></TableRow>
            ))}
            <TableRow><TableCell>Change from the previous rate marked for the approver</TableCell><TableCell>{s.warnPercent != null ? `Above ${s.warnPercent}%` : 'Not set'}</TableCell></TableRow>
            <TableRow><TableCell>Change from the previous rate refused</TableCell><TableCell>{s.refusePercent != null ? `Above ${s.refusePercent}%` : 'Not set (uploads refuse a change above 20%)'}</TableCell></TableRow>
            <TableRow><TableCell>Revaluation reversed on the first day of the next period</TableCell><TableCell>{s.revaluationAutoReverse ? 'Yes' : 'No'}</TableCell></TableRow>
          </TableBody>
        </Table>
      )}
      <Typography variant="body2" color="text.secondary" sx={{ mt: 2 }}>
        These are approved settings: change them under Settings (the foreign-exchange rate sources, rate types, rate tolerance and revaluation reversal), effective from a date and approved by someone else.
      </Typography>
    </>
  )
}
