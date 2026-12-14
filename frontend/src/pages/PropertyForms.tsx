import { useOfficeUnits } from '../app/offices'
import { Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableBody, TableCell, TableFooter, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { AssetClass, Ref } from '../api/types'
import { ErrorAlert, ReasonDialog, formatDate, today, useAction } from '../app/components'
import { CoaReports, PrintButton } from '../app/PrintDocument'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'

type Col = [label: string, key: string, kind?: 'peso' | 'date' | 'num']

/** The TOR 22.9.1 forms: their endpoint, kind filter, whether they take a range or a date, and their columns. */
export const FORMS: Record<string, { label: string; path: string; kind?: string; range: boolean; columns: Col[] }> = {
  RLSDDP: { label: 'RLSDDP · Lost, stolen, damaged or destroyed property', path: 'losses', kind: 'PPE', range: true,
    columns: [['Reported', 'reported', 'date'], ['Property no.', 'propertyNo'], ['Description', 'description'], ['Status', 'status'], ['Custodian', 'custodian'], ['Office', 'orgUnitCode'], ['Cost', 'cost', 'peso'], ['Carrying amount', 'carryingAmount', 'peso'], ['Circumstances', 'circumstances']] },
  RLSDDSP: { label: 'RLSDDSP · Lost, stolen, damaged or destroyed semi-expendable property', path: 'losses', kind: 'SEMI_EXPENDABLE', range: true, columns: [] },
  IIRUP: { label: 'IIRUP · Unserviceable property', path: 'unserviceable', kind: 'PPE', range: false,
    columns: [['Acquired', 'acquired', 'date'], ['Property no.', 'propertyNo'], ['Particulars', 'description'], ['Qty', 'quantity', 'num'], ['Unit cost', 'unitCost', 'peso'], ['Accumulated depreciation', 'accumulatedDepreciation', 'peso'], ['Impairment', 'accumulatedImpairment', 'peso'], ['Carrying amount', 'carryingAmount', 'peso'], ['Remarks', 'remarks'], ['Disposal', 'disposalNo'], ['Mode', 'disposalMode'], ['Proceeds', 'proceeds', 'peso']] },
  IIRUSP: { label: 'IIRUSP · Unserviceable semi-expendable property', path: 'unserviceable', kind: 'SEMI_EXPENDABLE', range: false, columns: [] },
  WMR: { label: 'WMR · Waste material report', path: 'waste-materials', range: true,
    columns: [['Disposal', 'disposalNo'], ['Date', 'disposalDate', 'date'], ['Mode', 'mode'], ['Property no.', 'propertyNo'], ['Item', 'description'], ['Qty', 'quantity', 'num'], ['Unit', 'unit'], ['Cost', 'cost', 'peso'], ['Carrying amount', 'carryingAmount', 'peso'], ['Record of sale', 'proceeds', 'peso']] },
  RSPI: { label: 'RSPI · Semi-expendable property issued', path: 'semi-expendable-issued', range: true,
    columns: [['ICS no.', 'icsNo'], ['Issued', 'issued', 'date'], ['Responsibility center', 'orgUnitCode'], ['Custodian', 'custodian'], ['Property no.', 'propertyNo'], ['Item', 'description'], ['Qty', 'quantity', 'num'], ['Unit', 'unit'], ['Unit cost', 'unitCost', 'peso'], ['Amount', 'amount', 'peso']] },
  RRP: { label: 'RRP · Receipt of returned property', path: 'returned', kind: 'PPE', range: true,
    columns: [['PTR no.', 'ptrNo'], ['Returned', 'returned', 'date'], ['Property no.', 'propertyNo'], ['Item', 'description'], ['Returned by', 'returnedBy'], ['Office', 'orgUnitCode'], ['Cost', 'cost', 'peso'], ['Status after', 'condition'], ['Reason', 'reason']] },
  RRSP: { label: 'RRSP · Receipt of returned semi-expendable property', path: 'returned', kind: 'SEMI_EXPENDABLE', range: true, columns: [] },
}
FORMS.RLSDDSP!.columns = FORMS.RLSDDP!.columns
FORMS.IIRUSP!.columns = FORMS.IIRUP!.columns
FORMS.RRSP!.columns = FORMS.RRP!.columns

/** The query string of a form request. */
export function formQuery(form: { kind?: string; range: boolean }, from: string, to: string): string {
  const q: string[] = []
  if (form.kind) q.push(`kind=${form.kind}`)
  if (form.range) q.push(`from=${from}`, `to=${to}`)
  else q.push(`asOf=${to}`)
  return q.join('&')
}

const show = (v: unknown, kind?: string) => (v === null || v === undefined ? '' : kind === 'peso' ? peso(Number(v)) : kind === 'date' ? formatDate(String(v)) : String(v))

interface FormReport { title: string; rows: Record<string, unknown>[]; totals: { cost: number | null; carryingAmount: number | null; proceeds: number | null } }

export function FormsTab() {
  const [form, setForm] = useState('RLSDDP')
  const [from, setFrom] = useState(today().slice(0, 4) + '-01-01')
  const [to, setTo] = useState(today())
  const f = FORMS[form]
  const report = useQuery({ queryKey: ['fa-form', form, from, to], enabled: !!f,
    queryFn: () => api<FormReport>(`/api/v1/property/forms/${f!.path}?${formQuery(f!, from, to)}`) })
  const classes = useQuery({ queryKey: ['fa-classes'], queryFn: () => api<AssetClass[]>('/api/v1/property/classes') })
  const semi = (classes.data ?? []).filter((c) => c.kind === 'SEMI_EXPENDABLE').map((c) => ({ value: c.code, label: `${c.code} · ${c.name}` }))
  const loss = form === 'RLSDDP' || form === 'RLSDDSP'
  return (
    <>
      <CoaReports reports={[
        { type: 'RLSDDP', label: 'RLSDDP · Lost, stolen, damaged or destroyed property', dates: 'period', params: { kind: 'PPE' } },
        { type: 'RLSDDSP', label: 'RLSDDSP · Lost, stolen, damaged or destroyed semi-expendable property (Annex A.9)', dates: 'period' },
        { type: 'IIRUP', label: 'IIRUP · Unserviceable property', dates: 'asOf', params: { kind: 'PPE' } },
        { type: 'IIRUSP', label: 'IIRUSP · Unserviceable semi-expendable property (Annex A.10)', dates: 'asOf' },
        { type: 'PPE_ROLL_FORWARD', label: 'Schedule of PPE and intangibles: movements for the year', dates: 'asOf' },
        { type: 'WASTE_MATERIALS_REPORT', label: 'WMR · Waste materials report', dates: 'period' },
        { type: 'RSPI', label: 'RSPI · Report of semi-expendable property issued', dates: 'period' },
        { type: 'REGSPI', label: 'RegSPI · Registry of semi-expendable property issued', dates: 'period' },
        { type: 'SEMI_EXPENDABLE_PROPERTY_CARD', label: 'SPC · Semi-expendable property card', dates: 'period', choose: { label: 'Semi-expendable class', param: 'classCode', options: semi } },
        { type: 'SEMI_EXPENDABLE_LEDGER_CARD', label: 'SPLC · Semi-expendable property ledger card', dates: 'period', choose: { label: 'Semi-expendable class', param: 'classCode', options: semi } },
      ]} />
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <PickField size="small" label="Form" value={form} onChange={(e) => setForm(e.target.value)} sx={{ minWidth: 380 }}>
          {Object.entries(FORMS).map(([k, x]) => <MenuItem key={k} value={k}>{x.label}</MenuItem>)}
          <MenuItem value="SPLC">SPLC · Semi-expendable property ledger card</MenuItem>
          <MenuItem value="LEASES">Report on lease of real properties</MenuItem>
        </PickField>
        {(f?.range || form === 'SPLC') && <TextField type="date" size="small" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />}
        <TextField type="date" size="small" label={f?.range || form === 'SPLC' ? 'To' : 'As of'} value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
      </Stack>
      {f && (
        <>
          <ErrorAlert error={report.error} />
          {report.data && <Typography variant="h6">{report.data.title}</Typography>}
          <Table size="small" aria-label="Property form">
            <TableHead><TableRow>{f.columns.map(([label]) => <TableCell key={label}>{label}</TableCell>)}{loss && <TableCell />}</TableRow></TableHead>
            <TableBody>
              {(report.data?.rows ?? []).map((r, k) => <TableRow key={k}>{f.columns.map(([label, key, kind]) => <TableCell key={label} align={kind === 'peso' || kind === 'num' ? 'right' : 'left'}>{show(r[key], kind)}</TableCell>)}
                {loss && <TableCell><PrintButton size="small" type={f.kind === 'SEMI_EXPENDABLE' ? 'RLSDDSP' : 'RLSDDP'} docRef={`${from}:${to}`} params={{ kind: f.kind ?? 'PPE', propertyNo: String(r.propertyNo) }} label="Print form" title={`${form} ${String(r.propertyNo)}`} /></TableCell>}</TableRow>)}
              {report.data?.rows.length === 0 && <TableRow><TableCell colSpan={f.columns.length}>Nothing to report.</TableCell></TableRow>}
            </TableBody>
            {report.data && <TableFooter><TableRow><TableCell colSpan={f.columns.length}>
              {report.data.totals.cost !== null && `Cost ${peso(report.data.totals.cost)}`}
              {report.data.totals.carryingAmount !== null && ` · carrying amount ${peso(report.data.totals.carryingAmount)}`}
              {report.data.totals.proceeds !== null && ` · proceeds ${peso(report.data.totals.proceeds)}`}
            </TableCell></TableRow></TableFooter>}
          </Table>
        </>
      )}
      {form === 'SPLC' && <LedgerCard from={from} to={to} />}
      {form === 'LEASES' && <Leases asOf={to} />}
    </>
  )
}

interface Ledger { classCode: string; className: string; openingQty: number; openingAmount: number; closingQty: number; closingAmount: number
  lines: { date: string; reference: string; propertyNo: string; description: string; receiptQty: number; receiptAmount: number; issueQty: number; issueAmount: number; balanceQty: number; balanceAmount: number; party: string | null }[] }

function LedgerCard({ from, to }: { from: string; to: string }) {
  const classes = useQuery({ queryKey: ['fa-classes'], queryFn: () => api<AssetClass[]>('/api/v1/property/classes') })
  const [cls, setCls] = useState('')
  const card = useQuery({ queryKey: ['fa-splc', cls, from, to], enabled: !!cls, queryFn: () => api<Ledger>(`/api/v1/property/forms/ledger-card?classCode=${encodeURIComponent(cls)}&from=${from}&to=${to}`) })
  return (
    <>
      <PickField size="small" label="Semi-expendable class" value={cls} onChange={(e) => setCls(e.target.value)} sx={{ minWidth: 280, mb: 2 }}>
        {(classes.data ?? []).filter((c) => c.kind === 'SEMI_EXPENDABLE').map((c) => <MenuItem key={c.code} value={c.code}>{c.code} {c.name}</MenuItem>)}
      </PickField>
      <ErrorAlert error={card.error} />
      {card.data && (
        <Table size="small" aria-label="Semi-expendable property ledger card">
          <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Reference</TableCell><TableCell>Property no.</TableCell><TableCell>Item</TableCell><TableCell align="right">Receipt</TableCell><TableCell align="right">Issue</TableCell><TableCell align="right">Balance</TableCell><TableCell>Issued to</TableCell></TableRow></TableHead>
          <TableBody>
            <TableRow><TableCell colSpan={6}>Balance brought forward</TableCell><TableCell align="right">{card.data.openingQty} · {peso(card.data.openingAmount)}</TableCell><TableCell /></TableRow>
            {card.data.lines.map((l, k) => (
              <TableRow key={k}><TableCell>{formatDate(l.date)}</TableCell><TableCell>{l.reference}</TableCell><TableCell>{l.propertyNo}</TableCell><TableCell>{l.description}</TableCell>
                <TableCell align="right">{l.receiptQty ? `${l.receiptQty} · ${peso(l.receiptAmount)}` : ''}</TableCell><TableCell align="right">{l.issueQty ? `${l.issueQty} · ${peso(l.issueAmount)}` : ''}</TableCell>
                <TableCell align="right">{l.balanceQty} · {peso(l.balanceAmount)}</TableCell><TableCell>{l.party}</TableCell></TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </>
  )
}

interface Lease { id: string; role: string; property: string; location: string; areaSqm: number | null; propertyNo: string | null; party: string; contractNo: string; startDate: string; endDate: string
  monthlyRental: number; annualRental: number; deposit: number | null; escalation: string | null; fundCode: string; orgUnitCode: string; status: string; monthsRemaining: number; expiringSoon: boolean; remarks: string | null }

function Leases({ asOf }: { asOf: string }) {
  const { can } = useSession()
  const report = useQuery({ queryKey: ['fa-leases', asOf], queryFn: () => api<{ asLessor: Lease[]; asLessee: Lease[]; monthlyIncome: number; monthlyExpense: number }>(`/api/v1/property/forms/leases?asOf=${asOf}`) })
  const [creating, setCreating] = useState(false)
  const [ending, setEnding] = useState<Lease | null>(null)
  const [measuring, setMeasuring] = useState<Lease | null>(null)
  const terminate = useAction((p: { id: string; reason: string }) => api(`/api/v1/property/forms/leases/${p.id}/terminate`, { method: 'POST', body: { on: asOf, reason: p.reason } }), [['fa-leases']])
  const table = (label: string, rows: Lease[]) => (
    <>
      <Typography variant="subtitle1" sx={{ mt: 2 }}>{label}</Typography>
      <Table size="small" aria-label={label}>
        <TableHead><TableRow><TableCell>Property</TableCell><TableCell>{label.includes('lessor') ? 'Lessee' : 'Lessor'}</TableCell><TableCell>Contract</TableCell><TableCell>Term</TableCell><TableCell align="right">Monthly</TableCell><TableCell align="right">Annual</TableCell><TableCell align="right">Deposit</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {rows.map((l) => (
            <TableRow key={l.id}>
              <TableCell>{l.property}<div style={{ fontSize: 12 }}>{l.location}{l.areaSqm ? ` · ${l.areaSqm} sq m` : ''}{l.propertyNo ? ` · ${l.propertyNo}` : ''}</div></TableCell>
              <TableCell>{l.party}</TableCell><TableCell>{l.contractNo}</TableCell>
              <TableCell>{formatDate(l.startDate)} – {formatDate(l.endDate)} {l.expiringSoon && <Chip size="small" color="warning" label="ending soon" />}</TableCell>
              <TableCell align="right">{peso(l.monthlyRental)}</TableCell><TableCell align="right">{peso(l.annualRental)}</TableCell><TableCell align="right">{l.deposit === null ? '—' : peso(l.deposit)}</TableCell>
              <TableCell align="right">
                {l.role === 'LESSEE' && <Button size="small" onClick={() => setMeasuring(l)}>Right-of-use (PFRS 16)</Button>}
                {can('fa:asset:manage') && <Button size="small" color="error" onClick={() => setEnding(l)}>Terminate</Button>}
              </TableCell>
            </TableRow>
          ))}
          {rows.length === 0 && <TableRow><TableCell colSpan={8}>None in force.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
  return (
    <>
      <ErrorAlert error={report.error ?? terminate.error} />
      {can('fa:asset:manage') && <Button variant="contained" onClick={() => setCreating(true)}>Register lease</Button>}
      {report.data && table('PCSO as lessor', report.data.asLessor)}
      {report.data && table('PCSO as lessee', report.data.asLessee)}
      {report.data && <Alert severity="info" sx={{ mt: 2 }}>Monthly rental income {peso(report.data.monthlyIncome)} · monthly rental expense {peso(report.data.monthlyExpense)}</Alert>}
      {creating && <LeaseDialog onClose={() => setCreating(false)} />}
      {measuring && <LeaseMeasurement lease={measuring} onClose={() => setMeasuring(null)} />}
      {ending && <ReasonDialog open title={`Terminate ${ending.contractNo}`} confirmLabel="Terminate" danger busy={terminate.isPending} error={terminate.error}
        onConfirm={(reason) => terminate.mutate({ id: ending.id, reason }, { onSuccess: () => setEnding(null) })} onClose={() => setEnding(null)} />}
    </>
  )
}

function LeaseDialog({ onClose }: { onClose: () => void }) {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const units = useOfficeUnits() // a branch user picks only their offices (Inc 167)
  const [f, setF] = useState({ role: 'LESSOR', property: '', location: '', areaSqm: '', party: '', contractNo: '', startDate: today(), endDate: today(), monthlyRental: '', deposit: '', escalation: '', fundCode: '', orgUnitId: units.defaultId, remarks: '' })
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const save = useAction(() => api('/api/v1/property/forms/leases', { method: 'POST', body: { ...f, areaSqm: f.areaSqm || null, deposit: f.deposit || null, escalation: f.escalation || null, remarks: f.remarks || null, assetId: null } }), [['fa-leases']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Register lease</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <PickField label="PCSO is the" value={f.role} onChange={set('role')} sx={{ minWidth: 160 }}><MenuItem value="LESSOR">Lessor</MenuItem><MenuItem value="LESSEE">Lessee</MenuItem></PickField>
            <TextField label="Property" value={f.property} onChange={set('property')} sx={{ flex: '1 1 240px' }} />
            <TextField label="Location" value={f.location} onChange={set('location')} sx={{ flex: '1 1 200px' }} />
            <TextField label="Area (sq m)" value={f.areaSqm} onChange={set('areaSqm')} sx={{ width: 120, minWidth: 120 }} />
          </Stack>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <TextField label={f.role === 'LESSOR' ? 'Lessee' : 'Lessor'} value={f.party} onChange={set('party')} sx={{ flex: '1 1 240px' }} />
            <TextField label="Contract no." value={f.contractNo} onChange={set('contractNo')} />
            <TextField type="date" label="Start" value={f.startDate} onChange={set('startDate')} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField type="date" label="End" value={f.endDate} onChange={set('endDate')} slotProps={{ inputLabel: { shrink: true } }} />
          </Stack>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <TextField label="Monthly rental" value={f.monthlyRental} onChange={set('monthlyRental')} />
            <TextField label="Deposit" value={f.deposit} onChange={set('deposit')} />
            <TextField label="Escalation" value={f.escalation} onChange={set('escalation')} sx={{ flex: '1 1 200px' }} />
            <PickField label="Fund" value={f.fundCode} onChange={set('fundCode')} sx={{ minWidth: 150 }}>{(funds.data ?? []).map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}</PickField>
            <PickField label="Office" value={f.orgUnitId} onChange={set('orgUnitId')} sx={{ minWidth: 180 }}>{(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}</PickField>
          </Stack>
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={save.isPending} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Register</Button></DialogActions>
    </Dialog>
  )
}

interface LeaseMonth { no: number; monthEnd: string; opening: number; interest: number; payment: number; closing: number; depreciation: number; posted: boolean }
interface Measurement { id: string; commencement: string; termMonths: number; monthlyPayment: number; annualRate: number; directCosts: number; liability: number; rouAsset: number
  basis: string; status: string; decisionReason: string | null; schedule: LeaseMonth[] }

/** A lease where PCSO is the lessee, measured under PFRS 16, and its month-by-month schedule. */
function LeaseMeasurement({ lease, onClose }: { lease: Lease; onClose: () => void }) {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['lease-measurements', lease.id], queryFn: () => api<Measurement[]>(`/api/v1/property/leases/${lease.id}/measurements`) })
  const [f, setF] = useState({ commencement: lease.startDate, annualRate: '', directCosts: '0', basis: '' })
  const measure = useAction(() => api(`/api/v1/property/leases/${lease.id}/measurements`, { method: 'POST', body: { ...f, annualRate: Number(f.annualRate), directCosts: Number(f.directCosts || 0) } }),
    [['lease-measurements', lease.id]])
  const current = (list.data ?? []).find((m) => m.status === 'APPROVED' || m.status === 'PENDING')
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>Right-of-use asset and lease liability · {lease.contractNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={list.error ?? measure.error} />
        {current ? <>
          <Alert severity={current.status === 'APPROVED' ? 'success' : 'info'} sx={{ mb: 1 }}>
            {current.status === 'APPROVED' ? 'Approved and recognized' : 'Waiting for approval'}: lease liability {peso(current.liability)}, right-of-use asset {peso(current.rouAsset)},
            {' '}{current.termMonths} months at {current.annualRate}% a year ({current.basis}). Each month-end posts the interest and depreciation.
          </Alert>
          <Table size="small" aria-label="Lease schedule">
            <TableHead><TableRow><TableCell>Month</TableCell><TableCell>Month-end</TableCell><TableCell align="right">Liability, start</TableCell><TableCell align="right">Interest</TableCell>
              <TableCell align="right">Rental</TableCell><TableCell align="right">Liability, end</TableCell><TableCell align="right">Depreciation</TableCell><TableCell>Posted</TableCell></TableRow></TableHead>
            <TableBody>
              {current.schedule.map((m) => (
                <TableRow key={m.no}><TableCell>{m.no}</TableCell><TableCell>{formatDate(m.monthEnd)}</TableCell><TableCell align="right">{peso(m.opening)}</TableCell>
                  <TableCell align="right">{peso(m.interest)}</TableCell><TableCell align="right">{peso(m.payment)}</TableCell><TableCell align="right">{peso(m.closing)}</TableCell>
                  <TableCell align="right">{peso(m.depreciation)}</TableCell><TableCell>{m.posted ? 'Yes' : ''}</TableCell></TableRow>
              ))}
            </TableBody>
          </Table>
        </> : can('fa:asset:manage') ? <Stack sx={{ gap: 2, mt: 1 }}>
          <Typography variant="body2" color="text.secondary">The lease liability is the present value of the monthly rentals over the term at the discount rate; the right-of-use asset adds the initial direct costs.</Typography>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <TextField type="date" label="Commencement" value={f.commencement} onChange={(e) => setF({ ...f, commencement: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField label="Discount rate, % a year" value={f.annualRate} onChange={(e) => setF({ ...f, annualRate: e.target.value })} required />
            <TextField label="Initial direct costs" value={f.directCosts} onChange={(e) => setF({ ...f, directCosts: e.target.value })} />
          </Stack>
          <TextField label="How the rate was set (rate implicit in the lease, or PCSO's incremental borrowing rate)" value={f.basis} onChange={(e) => setF({ ...f, basis: e.target.value })} fullWidth required />
        </Stack> : <Typography variant="body2">Not measured yet.</Typography>}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        {!current && can('fa:asset:manage') && <Button variant="contained" disabled={measure.isPending || !f.annualRate || !f.basis.trim()} onClick={() => measure.mutate()}>Submit for approval</Button>}
      </DialogActions>
    </Dialog>
  )
}
