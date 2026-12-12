import {
  Alert, Button, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, MenuItem, Stack, Tab, Table, TableBody,
  TableCell, TableHead, TableRow, Tabs, TextField, Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { Ref, UnitNode } from '../api/types'
import { ErrorAlert, formatDate, PageHeader, today, useAction } from '../app/components'
import { PickField } from '../app/PickField'
import { useFundNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { CarryoverTable, InstrumentsTab, PropertyMeasureTab } from './PfrsMeasurementTabs'

const MANAGE = 'rpt:statement:manage'
const APPROVE = 'rpt:statement:approve'

/** Year-end measurements PFRS asks for that no other module makes: grants, accrued leave, income tax, and the policies behind them. */
export function PfrsPage() {
  const [tab, setTab] = useState('grants')
  return (
    <>
      <PageHeader title="PFRS year-end"
        subtitle="Government grants (PAS 20), accrued leave (PAS 19), income tax (PAS 12), property measurement (PAS 16, 23, 40, PFRS 5), financial instruments (PFRS 9, 13), and the accounting policies the notes disclose. Each is prepared by one person and posted when another approves it." />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }} variant="scrollable" allowScrollButtonsMobile>
        <Tab value="grants" label="Grants (PAS 20)" />
        <Tab value="leave" label="Accrued leave (PAS 19)" />
        <Tab value="tax" label="Income tax (PAS 12)" />
        <Tab value="property" label="Property measurement" />
        <Tab value="instruments" label="Financial instruments (PFRS 9)" />
        <Tab value="policies" label="Policies" />
      </Tabs>
      {tab === 'grants' && <GrantsTab />}
      {tab === 'leave' && <LeaveTab />}
      {tab === 'tax' && <TaxTab />}
      {tab === 'property' && <PropertyMeasureTab />}
      {tab === 'instruments' && <InstrumentsTab />}
      {tab === 'policies' && <PoliciesTab />}
    </>
  )
}

function useFundsAndUnits() {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') }).data ?? []
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units') }).data ?? []
  return { funds, units }
}

const statusChip = (status: string) => <Chip size="small" color={status === 'APPROVED' ? 'success' : 'default'} label={status === 'APPROVED' ? 'Posted' : 'Waiting for approval'} />

interface Recognition { id: string; recognisedOn: string; amount: number; basis: string; status: string; journalNo: string | null; mine: boolean }
interface Grant {
  id: string; grantor: string; purpose: string; conditions: string; amount: number; receivedOn: string; fundCode: string; status: string
  journalNo: string | null; recognised: number; deferred: number; recognitions: Recognition[]; mine: boolean
}

function GrantsTab() {
  const { can } = useSession()
  const grants = useQuery({ queryKey: ['pfrs-grants'], queryFn: () => api<Grant[]>('/api/v1/reports/pfrs/grants') })
  const [adding, setAdding] = useState(false)
  const [earning, setEarning] = useState<Grant | null>(null)
  const approve = useAction((id: string) => api(`/api/v1/reports/pfrs/grants/${id}/approve`, { method: 'POST' }), [['pfrs-grants']])
  const approveRec = useAction((id: string) => api(`/api/v1/reports/pfrs/grant-recognitions/${id}/approve`, { method: 'POST' }), [['pfrs-grants']])
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2, maxWidth: 900 }}>
        A grant received with conditions is held as deferred income (Deferred Revenue from Grants and Donations) and taken to income (Grants in Cash) only as its
        conditions are met. Grants of property are recorded under Property (PPE) as donations.
      </Typography>
      {can(MANAGE) && <Button variant="contained" sx={{ mb: 2 }} onClick={() => setAdding(true)}>Record a grant received</Button>}
      <ErrorAlert error={grants.error ?? approve.error ?? approveRec.error} />
      <Table size="small" aria-label="Grants">
        <TableHead><TableRow><TableCell>Received</TableCell><TableCell>Grantor and purpose</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Taken to income</TableCell><TableCell align="right">Still deferred</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(grants.data ?? []).map((g) => (
            <TableRow key={g.id} sx={{ verticalAlign: 'top' }}>
              <TableCell>{formatDate(g.receivedOn)}</TableCell>
              <TableCell>
                <b>{g.grantor}</b> · {g.purpose}
                <Typography variant="caption" color="text.secondary" component="div">Conditions: {g.conditions}</Typography>
                {g.recognitions.map((r) => (
                  <Typography key={r.id} variant="caption" component="div">
                    {formatDate(r.recognisedOn)}: {peso(r.amount)} to income · {r.basis} · {r.status === 'APPROVED' ? `posted ${r.journalNo}` : 'waiting for approval'}
                    {r.status === 'PENDING' && !r.mine && can(APPROVE) && <Button size="small" onClick={() => approveRec.mutate(r.id)}>Approve</Button>}
                  </Typography>
                ))}
              </TableCell>
              <TableCell align="right">{peso(g.amount)}</TableCell>
              <TableCell align="right">{peso(g.recognised)}</TableCell>
              <TableCell align="right">{peso(g.deferred)}</TableCell>
              <TableCell>{statusChip(g.status)}</TableCell>
              <TableCell align="right">
                {g.status === 'PENDING' && !g.mine && can(APPROVE) && <Button size="small" onClick={() => approve.mutate(g.id)}>Approve</Button>}
                {g.status === 'APPROVED' && g.deferred > 0 && can(MANAGE) && <Button size="small" onClick={() => setEarning(g)}>Take to income</Button>}
              </TableCell>
            </TableRow>
          ))}
          {grants.data?.length === 0 && <TableRow><TableCell colSpan={7}><Typography variant="body2" color="text.secondary">No grants recorded.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      {adding && <GrantDialog onClose={() => setAdding(false)} />}
      {earning && <RecognitionDialog grant={earning} onClose={() => setEarning(null)} />}
    </>
  )
}

function GrantDialog({ onClose }: { onClose: () => void }) {
  const { funds, units } = useFundsAndUnits()
  const [f, setF] = useState({ grantor: '', purpose: '', conditions: '', amount: '', receivedOn: today(), fundCode: 'OPERATING', orgUnitId: '' })
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const save = useAction(() => api('/api/v1/reports/pfrs/grants', { method: 'POST', body: { ...f, amount: Number(f.amount.replace(/,/g, '')) } }), [['pfrs-grants']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Record a grant received</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, my: 1 }}>
          <TextField label="Grantor or donor" value={f.grantor} onChange={set('grantor')} required />
          <TextField label="Purpose" value={f.purpose} onChange={set('purpose')} required />
          <TextField label="Conditions attached" value={f.conditions} onChange={set('conditions')} multiline minRows={2} required />
          <Stack direction={{ xs: 'column', sm: 'row' }} sx={{ gap: 2 }}>
            <TextField label="Amount received" value={f.amount} onChange={set('amount')} required fullWidth slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
            <TextField type="date" label="Received on" value={f.receivedOn} onChange={set('receivedOn')} fullWidth slotProps={{ inputLabel: { shrink: true } }} />
          </Stack>
          <Stack direction={{ xs: 'column', sm: 'row' }} sx={{ gap: 2 }}>
            <PickField label="Fund" value={f.fundCode} onChange={set('fundCode')} fullWidth>{funds.map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}</PickField>
            <PickField label="Office" value={f.orgUnitId} onChange={set('orgUnitId')} fullWidth>{units.map((u) => <MenuItem key={u.id} value={u.id}>{u.name}</MenuItem>)}</PickField>
          </Stack>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.orgUnitId} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function RecognitionDialog({ grant, onClose }: { grant: Grant; onClose: () => void }) {
  const [amount, setAmount] = useState('')
  const [on, setOn] = useState(today())
  const [basis, setBasis] = useState('')
  const save = useAction(() => api(`/api/v1/reports/pfrs/grants/${grant.id}/recognitions`, { method: 'POST',
    body: { recognisedOn: on, amount: Number(amount.replace(/,/g, '')), basis } }), [['pfrs-grants']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Take part of the grant to income</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Typography variant="body2" sx={{ mb: 1 }}>{grant.grantor}: {peso(grant.deferred)} still deferred. Take to income only what the conditions met so far allow.</Typography>
        <Stack sx={{ gap: 2, my: 1 }}>
          <Stack direction={{ xs: 'column', sm: 'row' }} sx={{ gap: 2 }}>
            <TextField label="Amount" value={amount} onChange={(e) => setAmount(e.target.value)} required fullWidth slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
            <TextField type="date" label="Date" value={on} onChange={(e) => setOn(e.target.value)} fullWidth slotProps={{ inputLabel: { shrink: true } }} />
          </Stack>
          <TextField label="Condition met, and the evidence" value={basis} onChange={(e) => setBasis(e.target.value)} multiline minRows={2} required />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

interface LeavePreview {
  asOf: string; balancesAsOf: string; fundCode: string; required: number; current: number; adjustment: number
  balances: { employeeNo: string; name: string; vacationDays: number; sickDays: number; monthlySalary: number; dailyRate: number; value: number }[]
}
interface Accrual { id: string; asOf: string; fundCode: string; employees: number; required: number; current: number; adjustment: number; status: string; journalNo: string | null; mine: boolean }

function LeaveTab() {
  const { can } = useSession()
  const fundName = useFundNames()
  const { funds, units } = useFundsAndUnits()
  const [fund, setFund] = useState('OPERATING')
  const [asOf, setAsOf] = useState(today())
  const [office, setOffice] = useState('')
  const preview = useQuery({ queryKey: ['pfrs-leave-preview', fund, asOf], queryFn: () => api<LeavePreview>(`/api/v1/reports/pfrs/leave-accruals/preview?fund=${fund}&asOf=${asOf}`) })
  const accruals = useQuery({ queryKey: ['pfrs-leave'], queryFn: () => api<Accrual[]>('/api/v1/reports/pfrs/leave-accruals') })
  const propose = useAction(() => api('/api/v1/reports/pfrs/leave-accruals', { method: 'POST', body: { asOf, fundCode: fund, orgUnitId: office } }),
    [['pfrs-leave'], ['pfrs-leave-preview']])
  const approve = useAction((id: string) => api(`/api/v1/reports/pfrs/leave-accruals/${id}/approve`, { method: 'POST' }), [['pfrs-leave'], ['pfrs-leave-preview']])
  const p = preview.data
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2, maxWidth: 900 }}>
        Unused vacation and sick leave credits are valued as terminal leave would be paid: credits × monthly salary × 0.0481927, the Civil Service Commission's
        constant factor. The liability (Leave Benefits Payable) is brought to that amount against Terminal Leave Benefits.
      </Typography>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <PickField size="small" label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 160 }}>
          {funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
        </PickField>
        <TextField type="date" size="small" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        {can(MANAGE) && <Button href="/imports">Upload leave credits from the HRIS (Imports)</Button>}
      </Stack>
      <ErrorAlert error={preview.error ?? accruals.error ?? approve.error} />
      {p && (
        <>
          <Typography variant="body2" sx={{ mb: 1 }}>Leave credits as of {formatDate(p.balancesAsOf)}, {p.balances.length} employees</Typography>
          <Table size="small" aria-label="Leave credits" sx={{ maxWidth: 1000 }}>
            <TableHead><TableRow><TableCell>Employee</TableCell><TableCell align="right">Vacation</TableCell><TableCell align="right">Sick</TableCell><TableCell align="right">Monthly salary</TableCell><TableCell align="right">Daily rate</TableCell><TableCell align="right">Value</TableCell></TableRow></TableHead>
            <TableBody>
              {p.balances.slice(0, 12).map((b) => (
                <TableRow key={b.employeeNo}>
                  <TableCell>{b.employeeNo} {b.name}</TableCell><TableCell align="right">{b.vacationDays}</TableCell><TableCell align="right">{b.sickDays}</TableCell>
                  <TableCell align="right">{peso(b.monthlySalary)}</TableCell><TableCell align="right">{peso(b.dailyRate)}</TableCell><TableCell align="right">{peso(b.value)}</TableCell>
                </TableRow>
              ))}
              {p.balances.length > 12 && <TableRow><TableCell colSpan={6}><Typography variant="caption">and {p.balances.length - 12} more</Typography></TableCell></TableRow>}
            </TableBody>
          </Table>
          <Typography sx={{ mt: 1 }}>Liability required {peso(p.required)} · in the ledger {peso(p.current)} · adjustment <b>{peso(p.adjustment)}</b></Typography>
          {can(MANAGE) && p.adjustment !== 0 && (
            <Stack direction="row" sx={{ gap: 2, mt: 2, flexWrap: 'wrap', alignItems: 'center' }}>
              <ErrorAlert error={propose.error} />
              <PickField size="small" label="Recorded for office" value={office} onChange={(e) => setOffice(e.target.value)} sx={{ minWidth: 240 }}>
                {units.map((u) => <MenuItem key={u.id} value={u.id}>{u.name}</MenuItem>)}
              </PickField>
              <Button variant="contained" disabled={propose.isPending || !office} onClick={() => propose.mutate(undefined)}>Submit for approval</Button>
            </Stack>
          )}
        </>
      )}
      <Typography variant="subtitle1" sx={{ mt: 3 }}>Accruals</Typography>
      <Table size="small" aria-label="Leave accruals">
        <TableHead><TableRow><TableCell>As of</TableCell><TableCell>Fund</TableCell><TableCell align="right">Employees</TableCell><TableCell align="right">Required</TableCell><TableCell align="right">Adjustment</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(accruals.data ?? []).map((a) => (
            <TableRow key={a.id}>
              <TableCell>{formatDate(a.asOf)}</TableCell><TableCell>{fundName(a.fundCode)}</TableCell><TableCell align="right">{a.employees}</TableCell>
              <TableCell align="right">{peso(a.required)}</TableCell><TableCell align="right">{peso(a.adjustment)}</TableCell>
              <TableCell>{statusChip(a.status)} {a.journalNo}</TableCell>
              <TableCell align="right">{a.status === 'PENDING' && !a.mine && can(APPROVE) && <Button size="small" onClick={() => approve.mutate(a.id)}>Approve</Button>}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </>
  )
}

interface TaxItem { description: string; kind: string; amount: number; closingDifference: number | null }
interface Computation {
  yearNo: number; fundCode: string; accountingIncome: number; grossIncome: number; items: TaxItem[]; taxableIncome: number; rate: number; mcitRate: number
  rateBasis: string | null; regularTax: number; minimumTax: number; currentTax: number; assetRecoverable: boolean; deferredUnrecognised: number
  deferredRequired: number; deferredCurrent: number; deferredAdjustment: number; taxExpense: number
  nolcoApplied: number; netTaxableIncome: number; taxDue: number; mcitCredit: number; newNolco: number; newExcessMcit: number; carryoverAsset: number
  carryoversApplied: { carryoverId: number; kind: string; yearNo: number; expiresYear: number; amount: number }[]
}
interface TaxRun { id: string; status: string; journalNo: string | null; mine: boolean; computation: Computation }

function TaxTab() {
  const { can } = useSession()
  const fundName = useFundNames()
  const runs = useQuery({ queryKey: ['pfrs-tax'], queryFn: () => api<TaxRun[]>('/api/v1/reports/pfrs/income-tax') })
  const [preparing, setPreparing] = useState(false)
  const approve = useAction((id: string) => api(`/api/v1/reports/pfrs/income-tax/${id}/approve`, { method: 'POST' }), [['pfrs-tax']])
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2, maxWidth: 900 }}>
        Income before tax comes from the statement of comprehensive income. The tax due is the higher of the regular rate on taxable income and the minimum
        corporate income tax on gross income. Deferred tax is set on the temporary differences at year end; a deferred tax asset is recognised only when future
        taxable profit is probable. The rates are the approved setting tax.income-tax.
      </Typography>
      {can(MANAGE) && <Button variant="contained" sx={{ mb: 2 }} onClick={() => setPreparing(true)}>Prepare the income tax of a year</Button>}
      <ErrorAlert error={runs.error ?? approve.error} />
      {(runs.data ?? []).map((t) => (
        <Stack key={t.id} sx={{ mb: 3 }}>
          <Stack direction="row" sx={{ gap: 2, alignItems: 'center', mb: 1 }}>
            <Typography variant="subtitle1">{t.computation.yearNo} · {fundName(t.computation.fundCode)}</Typography>
            {statusChip(t.status)} {t.journalNo && <Typography variant="body2">{t.journalNo}</Typography>}
            {t.status === 'PENDING' && !t.mine && can(APPROVE) && <Button size="small" variant="contained" onClick={() => approve.mutate(t.id)}>Approve and post</Button>}
          </Stack>
          <TaxTable c={t.computation} />
        </Stack>
      ))}
      {runs.data?.length === 0 && <Typography variant="body2" color="text.secondary">No income tax prepared yet.</Typography>}
      <CarryoverTable />
      {preparing && <TaxDialog onClose={() => setPreparing(false)} />}
    </>
  )
}

function TaxTable({ c }: { c: Computation }) {
  const row = (label: string, v: number | string, bold = false) => (
    <TableRow><TableCell sx={{ fontWeight: bold ? 700 : 400 }}>{label}</TableCell><TableCell align="right" sx={{ fontWeight: bold ? 700 : 400 }}>{typeof v === 'number' ? peso(v) : v}</TableCell></TableRow>
  )
  return (
    <Table size="small" aria-label={`Income tax ${c.yearNo}`} sx={{ maxWidth: 760 }}>
      <TableBody>
        {row('Income/(loss) before income tax', c.accountingIncome)}
        {c.items.map((i, k) => <TableRow key={k}><TableCell sx={{ pl: 4 }}>{i.kind === 'PERMANENT' ? 'Permanent' : 'Temporary'}: {i.description}</TableCell><TableCell align="right">{peso(i.amount)}</TableCell></TableRow>)}
        {row('Taxable income/(loss)', c.taxableIncome, true)}
        {(c.carryoversApplied ?? []).filter((a) => a.kind === 'NOLCO').map((a) => (
          <TableRow key={`n${a.carryoverId}`}><TableCell sx={{ pl: 4 }}>Less net operating loss of {a.yearNo} (usable to {a.expiresYear})</TableCell><TableCell align="right">{peso(-a.amount)}</TableCell></TableRow>
        ))}
        {(c.nolcoApplied ?? 0) !== 0 && row('Taxable income after NOLCO', c.netTaxableIncome, true)}
        {row(`Regular tax at ${(c.rate * 100).toFixed(2)}%`, c.regularTax)}
        {row(`Minimum corporate income tax at ${(c.mcitRate * 100).toFixed(2)}% of gross income ${peso(c.grossIncome)}`, c.minimumTax)}
        {(c.mcitCredit ?? 0) !== 0 && row('Tax due (the higher)', c.taxDue)}
        {(c.carryoversApplied ?? []).filter((a) => a.kind === 'MCIT').map((a) => (
          <TableRow key={`m${a.carryoverId}`}><TableCell sx={{ pl: 4 }}>Less excess minimum corporate income tax of {a.yearNo}</TableCell><TableCell align="right">{peso(-a.amount)}</TableCell></TableRow>
        ))}
        {row((c.mcitCredit ?? 0) !== 0 ? 'Current tax due' : 'Current tax due (the higher)', c.currentTax, true)}
        {(c.newNolco ?? 0) > 0 && row('Net operating loss carried to the next three years', c.newNolco)}
        {(c.newExcessMcit ?? 0) > 0 && row('Excess minimum corporate income tax carried to the next three years', c.newExcessMcit)}
        {(c.carryoverAsset ?? 0) > 0 && row('Deferred tax on unused tax losses and credits (PAS 12 ¶34)', c.carryoverAsset)}
        {row('Deferred tax required on temporary differences and carry-overs', c.deferredRequired)}
        {c.deferredUnrecognised !== 0 && row('Deferred tax asset not recognised: future taxable profit not probable', c.deferredUnrecognised)}
        {row('Deferred tax already in the ledger', c.deferredCurrent)}
        {row('Deferred tax expense/(benefit)', -c.deferredAdjustment)}
        {row('Income tax expense', c.taxExpense, true)}
      </TableBody>
    </Table>
  )
}

function TaxDialog({ onClose }: { onClose: () => void }) {
  const { funds, units } = useFundsAndUnits()
  const [year, setYear] = useState(String(new Date().getFullYear()))
  const [fund, setFund] = useState('OPERATING')
  const [office, setOffice] = useState('')
  const [recoverable, setRecoverable] = useState(false)
  const [items, setItems] = useState<{ description: string; kind: string; amount: string; closing: string }[]>([])
  const body = () => ({ yearNo: Number(year), fundCode: fund, orgUnitId: office || null, assetRecoverable: recoverable,
    items: items.filter((i) => i.description.trim()).map((i) => ({ description: i.description, kind: i.kind, amount: Number(i.amount.replace(/,/g, '') || 0),
      closingDifference: i.kind === 'TEMPORARY' && i.closing ? Number(i.closing.replace(/,/g, '')) : null })) })
  const preview = useAction(() => api<Computation>('/api/v1/reports/pfrs/income-tax/preview', { method: 'POST', body: body() }), [])
  const save = useAction(() => api('/api/v1/reports/pfrs/income-tax', { method: 'POST', body: body() }), [['pfrs-tax']])
  const setItem = (k: number, field: string, v: string) => setItems(items.map((x, i) => (i === k ? { ...x, [field]: v } : x)))
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Prepare the income tax</DialogTitle>
      <DialogContent>
        <ErrorAlert error={preview.error ?? save.error} />
        <Stack direction={{ xs: 'column', sm: 'row' }} sx={{ gap: 2, my: 1 }}>
          <TextField label="Year" value={year} onChange={(e) => setYear(e.target.value)} sx={{ width: 110 }} />
          <PickField label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 160 }}>{funds.map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}</PickField>
          <PickField label="Office" value={office} onChange={(e) => setOffice(e.target.value)} sx={{ minWidth: 220 }}>{units.map((u) => <MenuItem key={u.id} value={u.id}>{u.name}</MenuItem>)}</PickField>
        </Stack>
        <Typography variant="subtitle2" sx={{ mt: 2 }}>Reconciling items (added to income before tax; a negative amount deducts)</Typography>
        {items.map((it, k) => (
          <Stack key={k} direction={{ xs: 'column', sm: 'row' }} sx={{ gap: 1, my: 1 }}>
            <TextField size="small" label="Description" value={it.description} onChange={(e) => setItem(k, 'description', e.target.value)} sx={{ flex: 2 }} />
            <PickField size="small" label="Kind" value={it.kind} onChange={(e) => setItem(k, 'kind', e.target.value)} sx={{ minWidth: 130 }}>
              <MenuItem value="PERMANENT">Permanent</MenuItem><MenuItem value="TEMPORARY">Temporary</MenuItem>
            </PickField>
            <TextField size="small" label="Amount" value={it.amount} onChange={(e) => setItem(k, 'amount', e.target.value)} sx={{ width: 140 }} />
            {it.kind === 'TEMPORARY' && <TextField size="small" label="Difference at year end" value={it.closing} onChange={(e) => setItem(k, 'closing', e.target.value)} sx={{ width: 170 }} />}
            <IconButton aria-label="Remove the item" onClick={() => setItems(items.filter((_, i) => i !== k))}>×</IconButton>
          </Stack>
        ))}
        <Button size="small" onClick={() => setItems([...items, { description: '', kind: 'PERMANENT', amount: '', closing: '' }])}>Add an item</Button>
        <FormControlLabel sx={{ display: 'block', mt: 1 }} control={<Checkbox checked={recoverable} onChange={(e) => setRecoverable(e.target.checked)} />}
          label="Future taxable profit is probable, so a deferred tax asset may be recognised (PAS 12 ¶24)" />
        <Button sx={{ mt: 1 }} onClick={() => preview.mutate(undefined)}>Compute</Button>
        {preview.data && <TaxTable c={preview.data} />}
        {preview.data?.rateBasis && <Alert severity="info" sx={{ mt: 1 }}>Rates: {preview.data.rateBasis}</Alert>}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !office} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

interface Point { stream: string; point: string; pointText: string; basis: string }

function PoliciesTab() {
  const points = useQuery({ queryKey: ['pfrs-revenue'], queryFn: () => api<Point[]>('/api/v1/reports/pfrs/revenue-recognition') })
  return (
    <>
      <Typography variant="subtitle1">Revenue recognition by stream (PFRS 15)</Typography>
      <ErrorAlert error={points.error} />
      <Table size="small" aria-label="Revenue recognition" sx={{ mb: 3 }}>
        <TableHead><TableRow><TableCell>Revenue stream</TableCell><TableCell>Recognised</TableCell><TableCell>Basis</TableCell></TableRow></TableHead>
        <TableBody>
          {(points.data ?? []).map((p) => <TableRow key={p.stream}><TableCell>{p.stream}</TableCell><TableCell>{p.pointText}</TableCell><TableCell>{p.basis}</TableCell></TableRow>)}
          {points.data?.length === 0 && <TableRow><TableCell colSpan={3}><Typography variant="body2" color="text.secondary">Not set yet: Configuration, rev.recognition-points.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      <Typography variant="body2" color="text.secondary" sx={{ maxWidth: 900 }}>
        Useful lives and residual values are set on each property class (Property (PPE), classes), with depreciation from the month of acquisition when acquired
        on or before the 15th, else the next month. Both print in the accounting-policies note: under Financial statements, Notes to the statements, attach the
        schedules "Revenue recognition by stream" and "Property classes: useful lives and residual values".
      </Typography>
    </>
  )
}
