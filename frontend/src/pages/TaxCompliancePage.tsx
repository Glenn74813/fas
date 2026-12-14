import { useOfficeUnits } from '../app/offices'
import {
  Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Tab, Table, TableBody, TableCell, TableFooter, TableHead,
  TableRow, Tabs, TextField, Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link as RouterLink, useSearchParams } from 'react-router'
import { api } from '../api/client'
import type {
  BirAlphalist, BirFiling, BirReturn, Form2000, Lgu, RemittanceAgency, RemittanceReport, Supplier, TaxComputation, TaxComputationSummary, TaxExemption,
  TaxSetting,
} from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, formatDateTime, today, useAction } from '../app/components'
import { ExportMenu } from '../app/ExportMenu'
import { PickField } from '../app/PickField'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

// BIR returns, documentary stamp tax, LGU shares, tax exemptions and agency remittances (TOR 11.3-11.9).

const TABS = [
  { id: 'calendar', label: 'Filing calendar' },
  { id: 'monthly', label: 'Monthly remittance' },
  { id: 'quarterly', label: 'Quarterly returns' },
  { id: 'annual', label: 'Annual return' },
  { id: 'alphalist', label: 'Alphalist of payees' },
  { id: 'dst', label: 'Documentary stamp tax' },
  { id: 'lgu', label: 'LGU shares' },
  { id: 'lgus', label: 'LGUs and outlets' },
  { id: 'exemptions', label: 'Tax exemptions' },
  { id: 'remittances', label: 'Agency remittances' },
  { id: 'settings', label: 'Tax settings' },
]

const KINDS: Record<string, string> = { E: 'Expanded withholding', F: 'Final withholding', B: 'VAT and percentage tax withheld' }

const STATUS: Record<string, string> = {
  PENDING_APPROVAL: 'Waiting for approval', APPROVED: 'Approved', REJECTED: 'Disapproved', VOUCHERED: 'Vouchers generated', PENDING: 'Waiting for approval',
  REVOKED: 'Revoked',
}

const ROLE: Record<string, string> = { CITY: 'City', MUNICIPALITY: 'Municipality', PROVINCE: 'Province' }

/** Whether a return is overdue, due within a week, or later, on {@code on}. */
export function dueState(dueDate: string, on: string, filedOrNothing: boolean): 'overdue' | 'soon' | 'later' | 'none' {
  if (filedOrNothing) return 'none'
  if (dueDate < on) return 'overdue'
  const week = new Date(on)
  week.setDate(week.getDate() + 7)
  return dueDate <= week.toISOString().slice(0, 10) ? 'soon' : 'later'
}

/** Per LGU, the total of its share lines, largest first. */
export function lguTotals(lines: { lguName: string | null; amount: number }[]): { lgu: string; total: number }[] {
  const m = new Map<string, number>()
  for (const l of lines) if (l.lguName) m.set(l.lguName, (m.get(l.lguName) ?? 0) + l.amount)
  return [...m.entries()].map(([lgu, total]) => ({ lgu, total: Math.round(total * 100) / 100 })).sort((a, b) => b.total - a.total)
}

function lastMonth(): string {
  const d = new Date(today())
  d.setDate(1)
  d.setMonth(d.getMonth() - 1)
  return d.toISOString().slice(0, 7)
}

export function TaxCompliancePage() {
  const [params, setParams] = useSearchParams()
  const tab = TABS.some((t) => t.id === params.get('tab')) ? params.get('tab')! : 'calendar'
  return (
    <>
      <PageHeader title="BIR returns and remittances"
        subtitle="Withholding tax returns and alphalists from the taxes withheld on approved vouchers; documentary stamp tax and LGU shares computed each month, approved, then vouchered; agency remittance reports. Settings not yet approved by PCSO use the defaults from the law, shown under Tax settings."
        actions={<ExportMenu title={`BIR returns and remittances: ${TABS.find((t) => t.id === tab)?.label}`} />} />
      <Tabs value={tab} onChange={(_, v) => setParams({ tab: v })} sx={{ mb: 2 }} variant="scrollable" allowScrollButtonsMobile>
        {TABS.map((t) => <Tab key={t.id} value={t.id} label={t.label} />)}
      </Tabs>
      {tab === 'calendar' && <Calendar onOpen={(p) => setParams(p)} />}
      {tab === 'monthly' && <MonthlyReturn initial={params} />}
      {tab === 'quarterly' && <QuarterlyReturn initial={params} />}
      {tab === 'annual' && <AnnualReturn />}
      {tab === 'alphalist' && <AlphalistTab />}
      {tab === 'dst' && <Computations kind="DST" />}
      {tab === 'lgu' && <Computations kind="LGU" />}
      {tab === 'lgus' && <Lgus />}
      {tab === 'exemptions' && <Exemptions />}
      {tab === 'remittances' && <Remittances />}
      {tab === 'settings' && <Settings />}
    </>
  )
}

function YearField({ year, setYear }: { year: number; setYear: (y: number) => void }) {
  return <TextField type="number" size="small" label="Year" value={year} onChange={(e) => setYear(Number(e.target.value))} sx={{ width: 110 }} />
}

function KindField({ kind, setKind, withBusiness = true }: { kind: string; setKind: (k: string) => void; withBusiness?: boolean }) {
  return (
    <PickField size="small" label="Taxes" value={kind} onChange={(e) => setKind(e.target.value)} sx={{ minWidth: 260 }}>
      {Object.entries(KINDS).filter(([k]) => withBusiness || k !== 'B').map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
    </PickField>
  )
}

function Calendar({ onOpen }: { onOpen: (p: Record<string, string>) => void }) {
  const [year, setYear] = useState(Number(today().slice(0, 4)))
  const rows = useQuery({ queryKey: ['bir-calendar', year], queryFn: () => api<BirFiling[]>(`/api/v1/ap/bir-returns/calendar?year=${year}`) })
  const open = (f: BirFiling) => {
    if (f.kind === 'DST') onOpen({ tab: 'dst' })
    else if (f.quarter) onOpen({ tab: 'quarterly', year: String(f.year), quarter: String(f.quarter), kind: f.kind })
    else if (f.month) onOpen({ tab: 'monthly', year: String(f.year), month: String(f.month), kind: f.kind })
    else onOpen({ tab: 'annual' })
  }
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}><YearField year={year} setYear={setYear} /></Stack>
      <ErrorAlert error={rows.error} />
      <Table size="small" aria-label="BIR filing calendar">
        <TableHead><TableRow><TableCell>Due</TableCell><TableCell>BIR form</TableCell><TableCell>Period</TableCell><TableCell align="right">Tax</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(rows.data ?? []).map((f) => {
            const state = dueState(f.dueDate, today(), !f.tax)
            return (
              <TableRow key={`${f.form}-${f.period}`} hover sx={{ cursor: 'pointer' }} onClick={() => open(f)}>
                <TableCell>{formatDate(f.dueDate)}</TableCell><TableCell>{f.form}</TableCell><TableCell>{f.period}</TableCell>
                <TableCell align="right">{f.tax == null ? 'not computed' : peso(f.tax)}</TableCell>
                <TableCell>{state === 'overdue' && <Chip size="small" color="error" label="past due" />}{state === 'soon' && <Chip size="small" color="warning" label="due this week" />}</TableCell>
              </TableRow>
            )
          })}
        </TableBody>
      </Table>
    </>
  )
}

function ReturnView({ r }: { r: BirReturn }) {
  const months = Object.keys(r.rows[0]?.taxByMonth ?? {})
  return (
    <Box>
      <Typography variant="h6">BIR Form {r.form}: {r.title}</Typography>
      <Typography variant="body2" sx={{ mb: 1 }}>
        Period {formatDate(r.from)} to {formatDate(r.to)} · due {formatDate(r.dueDate)} · withholding agent {r.withholdingAgent ?? '(not set)'} {r.tin ? `· TIN ${r.tin}` : ''} {r.rdo ? `· RDO ${r.rdo}` : ''}
      </Typography>
      {r.notes.map((n) => <Alert key={n} severity="info" sx={{ mb: 1 }}>{n}</Alert>)}
      <Table size="small" aria-label={`BIR Form ${r.form}`}>
        <TableHead><TableRow><TableCell>ATC</TableCell><TableCell>Nature of income payment</TableCell><TableCell align="right">Rate</TableCell>
          {months.length > 1 && months.map((m) => <TableCell key={m} align="right">Tax, month {m}</TableCell>)}
          <TableCell align="right">Tax base</TableCell><TableCell align="right">Tax withheld</TableCell></TableRow></TableHead>
        <TableBody>
          {r.rows.map((x) => (
            <TableRow key={x.atc}><TableCell>{x.atc}</TableCell><TableCell>{x.description}</TableCell><TableCell align="right">{x.rate == null ? '' : `${x.rate * 100}%`}</TableCell>
              {months.length > 1 && months.map((m) => <TableCell key={m} align="right">{peso(x.taxByMonth[m] ?? 0)}</TableCell>)}
              <TableCell align="right">{peso(x.base)}</TableCell><TableCell align="right">{peso(x.tax)}</TableCell></TableRow>
          ))}
          {r.rows.length === 0 && <TableRow><TableCell colSpan={6}>No tax of this kind was withheld in the period.</TableCell></TableRow>}
        </TableBody>
        <TableFooter>
          <TableRow><TableCell colSpan={3 + (months.length > 1 ? months.length : 0)}>Total</TableCell><TableCell align="right">{peso(r.totalBase)}</TableCell><TableCell align="right">{peso(r.totalTax)}</TableCell></TableRow>
          {r.remitted !== 0 && <TableRow><TableCell colSpan={4 + (months.length > 1 ? months.length : 0)}>Less: remitted on the monthly forms</TableCell><TableCell align="right">{peso(r.remitted)}</TableCell></TableRow>}
          {r.remitted !== 0 && <TableRow><TableCell colSpan={4 + (months.length > 1 ? months.length : 0)}>Tax still due</TableCell><TableCell align="right">{peso(r.stillDue)}</TableCell></TableRow>}
        </TableFooter>
      </Table>
    </Box>
  )
}

function MonthlyReturn({ initial }: { initial: URLSearchParams }) {
  const [year, setYear] = useState(Number(initial.get('year') ?? today().slice(0, 4)))
  const [month, setMonth] = useState(Number(initial.get('month') ?? lastMonth().slice(5, 7)))
  const [kind, setKind] = useState(initial.get('kind') ?? 'E')
  const r = useQuery({ queryKey: ['bir-monthly', year, month, kind], queryFn: () => api<BirReturn>(`/api/v1/ap/bir-returns/monthly?year=${year}&month=${month}&kind=${kind}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <KindField kind={kind} setKind={setKind} /><YearField year={year} setYear={setYear} />
        <PickField size="small" label="Month" value={month} onChange={(e) => setMonth(Number(e.target.value))}>
          {Array.from({ length: 12 }, (_, i) => i + 1).map((m) => <MenuItem key={m} value={m}>{new Date(2000, m - 1, 1).toLocaleString('en', { month: 'long' })}</MenuItem>)}
        </PickField>
      </Stack>
      <ErrorAlert error={r.error} />
      {r.data && <ReturnView r={r.data} />}
    </>
  )
}

function QuarterlyReturn({ initial }: { initial: URLSearchParams }) {
  const [year, setYear] = useState(Number(initial.get('year') ?? today().slice(0, 4)))
  const [quarter, setQuarter] = useState(Number(initial.get('quarter') ?? Math.floor((Number(today().slice(5, 7)) - 1) / 3) + 1))
  const [kind, setKind] = useState(initial.get('kind') === 'F' ? 'F' : 'E')
  const r = useQuery({ queryKey: ['bir-quarterly', year, quarter, kind], queryFn: () => api<BirReturn>(`/api/v1/ap/bir-returns/quarterly?year=${year}&quarter=${quarter}&kind=${kind}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <KindField kind={kind} setKind={setKind} withBusiness={false} /><YearField year={year} setYear={setYear} />
        <PickField size="small" label="Quarter" value={quarter} onChange={(e) => setQuarter(Number(e.target.value))}>
          {[1, 2, 3, 4].map((q) => <MenuItem key={q} value={q}>Q{q}</MenuItem>)}
        </PickField>
        <AlphalistDownload year={year} quarter={quarter} kind={kind} />
      </Stack>
      <ErrorAlert error={r.error} />
      {r.data && <ReturnView r={r.data} />}
    </>
  )
}

function AnnualReturn() {
  const [year, setYear] = useState(Number(today().slice(0, 4)) - 1)
  const r = useQuery({ queryKey: ['bir-annual', year], queryFn: () => api<BirReturn>(`/api/v1/ap/bir-returns/annual?year=${year}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}><YearField year={year} setYear={setYear} /><AlphalistDownload year={year} kind="E" /></Stack>
      <ErrorAlert error={r.error} />
      {r.data && <ReturnView r={r.data} />}
    </>
  )
}

/** The alphalist file for eFPS/eBIRForms; only for holders of the confidential-data right, and each download is logged. */
function AlphalistDownload({ year, quarter, kind }: { year: number; quarter?: number; kind: string }) {
  const { can } = useSession()
  if (!can('ap:tax:confidential')) return null
  const q = quarter ? `&quarter=${quarter}` : ''
  return (
    <Stack direction="row" sx={{ gap: 1, alignItems: 'center' }}>
      <Button size="small" variant="outlined" href={`/api/v1/ap/bir-returns/alphalist/file?year=${year}${q}&kind=${kind}&format=dat`}>Alphalist DAT file</Button>
      <Button size="small" href={`/api/v1/ap/bir-returns/alphalist/file?year=${year}${q}&kind=${kind}&format=csv`}>CSV</Button>
    </Stack>
  )
}

function AlphalistTab() {
  const [year, setYear] = useState(Number(today().slice(0, 4)))
  const [quarter, setQuarter] = useState<number | ''>(Math.floor((Number(today().slice(5, 7)) - 1) / 3) + 1)
  const [kind, setKind] = useState('E')
  const r = useQuery({ queryKey: ['bir-alphalist', year, quarter, kind], queryFn: () => api<BirAlphalist>(`/api/v1/ap/bir-returns/alphalist?year=${year}${quarter ? `&quarter=${quarter}` : ''}&kind=${kind}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <KindField kind={kind} setKind={setKind} withBusiness={false} /><YearField year={year} setYear={setYear} />
        <PickField size="small" label="Period" value={quarter} onChange={(e) => setQuarter(e.target.value === '' ? '' : Number(e.target.value))}>
          <MenuItem value="">Whole year (1604-E)</MenuItem>
          {[1, 2, 3, 4].map((q) => <MenuItem key={q} value={q}>Q{q} (quarterly alphalist)</MenuItem>)}
        </PickField>
        <AlphalistDownload year={year} quarter={quarter || undefined} kind={kind} />
      </Stack>
      <ErrorAlert error={r.error} />
      {r.data?.tinsMasked && <Alert severity="info" sx={{ mb: 1 }}>Payees' TINs are partly hidden. Only holders of the confidential tax data right see them in full or download the alphalist file.</Alert>}
      <Table size="small" aria-label="Alphalist of payees">
        <TableHead><TableRow><TableCell>No.</TableCell><TableCell>TIN</TableCell><TableCell>Branch</TableCell><TableCell>Payee</TableCell><TableCell>ATC</TableCell><TableCell align="right">Rate</TableCell><TableCell align="right">Income payment</TableCell><TableCell align="right">Tax withheld</TableCell></TableRow></TableHead>
        <TableBody>
          {(r.data?.rows ?? []).map((x) => (
            <TableRow key={x.seq}><TableCell>{x.seq}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.tin}</TableCell><TableCell>{x.branch}</TableCell><TableCell>{x.payee}</TableCell>
              <TableCell>{x.atc}</TableCell><TableCell align="right">{x.rate == null ? '' : `${x.rate * 100}%`}</TableCell><TableCell align="right">{peso(x.base)}</TableCell><TableCell align="right">{peso(x.tax)}</TableCell></TableRow>
          ))}
          {r.data?.rows.length === 0 && <TableRow><TableCell colSpan={8}>No payees in the period.</TableCell></TableRow>}
        </TableBody>
        {r.data && <TableFooter><TableRow><TableCell colSpan={6}>Total</TableCell><TableCell align="right">{peso(r.data.totalBase)}</TableCell><TableCell align="right">{peso(r.data.totalTax)}</TableCell></TableRow></TableFooter>}
      </Table>
    </>
  )
}

function Computations({ kind }: { kind: 'DST' | 'LGU' }) {
  const { can } = useSession()
  const [month, setMonth] = useState(lastMonth())
  const [open, setOpen] = useState<string | null>(null)
  const list = useQuery({ queryKey: ['tax-computations', kind], queryFn: () => api<TaxComputationSummary[]>(`/api/v1/ap/tax-computations?kind=${kind}`) })
  const preview = useQuery({ queryKey: ['tax-computation-preview', kind, month], enabled: /^\d{4}-\d{2}$/.test(month),
    queryFn: () => api<TaxComputation>(`/api/v1/ap/tax-computations/preview?kind=${kind}&month=${month}`) })
  const prepare = useAction(() => api<TaxComputation>('/api/v1/ap/tax-computations', { method: 'POST', body: { kind, month } }), [['tax-computations', kind]])
  return (
    <>
      <Typography variant="body2" sx={{ mb: 2 }}>
        {kind === 'DST'
          ? 'Documentary stamp tax on each month\'s retail receipts (ticket sales of each game): the receipts give the tickets sold at the ticket price, and each ticket bears the tax per NIRC Sec. 190. Prepared after the month, approved by another person, then one voucher to BIR is generated; BIR Form 2000 is due within five days after the month.'
          : 'The LGUs\' shares of the Charity Fund for the month: each outlet\'s Charity Fund share goes to its city or municipality and province at the approved rates. Prepared after the month, approved by another person, then one voucher per LGU is generated, charged to the Charity Fund.'}
      </Typography>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center' }}>
        <TextField type="month" size="small" label="Month" value={month} onChange={(e) => setMonth(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        {can('ap:tax:prepare') && <Button variant="contained" disabled={prepare.isPending || !preview.data || preview.data.amount === 0} onClick={() => prepare.mutate(undefined, { onSuccess: (c) => setOpen(c.id) })}>Prepare for approval</Button>}
      </Stack>
      <ErrorAlert error={prepare.error ?? preview.error} />
      {preview.data && <ComputationBody c={preview.data} />}
      <Typography variant="h6" sx={{ mt: 3 }}>Prepared computations</Typography>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label={kind === 'DST' ? 'Documentary stamp tax computations' : 'LGU share computations'}>
        <TableHead><TableRow><TableCell>Month</TableCell><TableCell>Status</TableCell><TableCell align="right">Receipts</TableCell><TableCell align="right">{kind === 'DST' ? 'Tax' : 'Shares'}</TableCell>{kind === 'DST' && <TableCell>Due</TableCell>}<TableCell>Prepared by</TableCell><TableCell align="right">Vouchers</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((c) => (
            <TableRow key={c.id} hover sx={{ cursor: 'pointer' }} onClick={() => setOpen(c.id)}>
              <TableCell>{c.month}</TableCell><TableCell>{STATUS[c.status] ?? c.status}</TableCell><TableCell align="right">{peso(c.receipts)}</TableCell><TableCell align="right">{peso(c.amount)}</TableCell>
              {kind === 'DST' && <TableCell>{formatDate(c.dueDate)}</TableCell>}<TableCell>{c.preparedBy} · {formatDateTime(c.preparedAt)}</TableCell><TableCell align="right">{c.vouchers}</TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={7}>None prepared yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {open && <ComputationDialog id={open} onClose={() => setOpen(null)} />}
    </>
  )
}

function ComputationBody({ c }: { c: TaxComputation }) {
  const dst = c.kind === 'DST'
  return (
    <Box>
      <Alert severity={c.legalDefault ? 'warning' : 'info'} sx={{ mb: 1 }}>{c.legalDefault ? 'Default from the law (no approved version was in force): ' : ''}{c.basis}</Alert>
      {c.notes.map((n) => <Alert key={n} severity="warning" sx={{ mb: 1 }}>{n}</Alert>)}
      <Table size="small" aria-label={dst ? 'Documentary stamp tax by game' : 'LGU shares by LGU and game'}>
        <TableHead><TableRow>
          {!dst && <><TableCell>LGU</TableCell><TableCell>As</TableCell><TableCell>Province</TableCell></>}
          <TableCell>Game</TableCell><TableCell align="right">Receipts</TableCell>
          {dst ? <><TableCell align="right">Ticket price</TableCell><TableCell align="right">Tickets</TableCell><TableCell align="right">Tax per ticket</TableCell></>
            : <><TableCell align="right">Charity Fund share</TableCell><TableCell align="right">Rate</TableCell></>}
          <TableCell align="right">{dst ? 'Tax' : 'Share'}</TableCell><TableCell>Voucher</TableCell>
        </TableRow></TableHead>
        <TableBody>
          {c.lines.map((l) => (
            <TableRow key={l.lineNo}>
              {!dst && <><TableCell>{l.lguName}</TableCell><TableCell>{ROLE[l.role ?? ''] ?? l.role}</TableCell><TableCell>{l.province ?? ''}</TableCell></>}
              <TableCell>{l.gameName ?? l.gameCode}</TableCell><TableCell align="right">{peso(l.receipts)}</TableCell>
              {dst ? <><TableCell align="right">{l.ticketPrice == null ? 'not set' : peso(l.ticketPrice)}</TableCell><TableCell align="right">{l.base.toLocaleString()}</TableCell><TableCell align="right">{peso(l.rate)}</TableCell></>
                : <><TableCell align="right">{peso(l.base)}</TableCell><TableCell align="right">{`${Math.round(l.rate * 10000) / 100}%`}</TableCell></>}
              <TableCell align="right">{peso(l.amount)}</TableCell>
              <TableCell>{l.voucherId ? <RouterLink to={`/payables?id=${l.voucherId}`}>{l.dvNo ?? 'draft voucher'}</RouterLink> : ''}</TableCell>
            </TableRow>
          ))}
          {c.lines.length === 0 && <TableRow><TableCell colSpan={9}>Nothing for the month.</TableCell></TableRow>}
        </TableBody>
        <TableFooter><TableRow><TableCell colSpan={dst ? 4 : 6}>Total{dst && c.dueDate ? `, due ${formatDate(c.dueDate)}` : ''}</TableCell><TableCell colSpan={dst ? 1 : 1} /><TableCell align="right">{peso(c.amount)}</TableCell><TableCell /></TableRow></TableFooter>
      </Table>
      {!dst && c.lines.length > 0 && (
        <Stack direction="row" sx={{ gap: 1, mt: 1, flexWrap: 'wrap' }}>{lguTotals(c.lines).map((t) => <Chip key={t.lgu} label={`${t.lgu}: ${peso(t.total)}`} />)}</Stack>
      )}
    </Box>
  )
}

function ComputationDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const { can } = useSession()
  const c = useQuery({ queryKey: ['tax-computation', id], queryFn: () => api<TaxComputation>(`/api/v1/ap/tax-computations/${id}`) })
  const units = useOfficeUnits() // a branch user picks only their offices (Inc 167)
  const [unit, setUnit] = useState(units.defaultId)
  const [rejecting, setRejecting] = useState(false)
  const [form, setForm] = useState(false)
  const keys = [['tax-computation', id], ['tax-computations']]
  const decide = useAction((b: { approve: boolean; reason?: string }) => api(`/api/v1/ap/tax-computations/${id}/decision`, { method: 'POST', body: b }), keys)
  const generate = useAction(() => api(`/api/v1/ap/tax-computations/${id}/vouchers`, { method: 'POST', body: { orgUnitId: unit } }), keys)
  const d = c.data
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{d ? `${d.kind === 'DST' ? 'Documentary stamp tax' : 'LGU shares'} for ${d.month} · ${STATUS[d.status ?? ''] ?? d.status}` : 'Computation'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={c.error ?? decide.error ?? generate.error} />
        {d && <>
          <Typography variant="body2" sx={{ mb: 1 }}>Prepared by {d.preparedBy} on {formatDateTime(d.preparedAt)}{d.decidedBy ? ` · decided by ${d.decidedBy} on ${formatDateTime(d.decidedAt)}` : ''}{d.decisionReason ? ` · ${d.decisionReason}` : ''}</Typography>
          <ComputationBody c={d} />
          {d.status === 'APPROVED' && can('ap:dv:create') && (
            <Stack direction="row" sx={{ gap: 2, mt: 2, alignItems: 'center' }}>
              <PickField size="small" label="Office of the vouchers" value={unit} onChange={(e) => setUnit(e.target.value)} sx={{ minWidth: 260 }}>
                {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.name}</MenuItem>)}
              </PickField>
              <Button variant="contained" disabled={!unit || generate.isPending} onClick={() => generate.mutate(undefined)}>Generate vouchers</Button>
            </Stack>
          )}
        </>}
        {form && d && <Form2000Dialog id={id} onClose={() => setForm(false)} />}
      </DialogContent>
      <DialogActions>
        {d?.kind === 'DST' && <Button onClick={() => setForm(true)}>BIR Form 2000</Button>}
        {d?.status === 'PENDING_APPROVAL' && can('ap:tax:approve') && !d.preparedByMe && <>
          <Button color="error" onClick={() => setRejecting(true)}>Disapprove</Button>
          <Button variant="contained" disabled={decide.isPending} onClick={() => decide.mutate({ approve: true })}>Approve</Button>
        </>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      <ReasonDialog open={rejecting} title="Disapprove the computation" confirmLabel="Disapprove" danger busy={decide.isPending} error={decide.error}
        onConfirm={(reason) => decide.mutate({ approve: false, reason }, { onSuccess: () => setRejecting(false) })} onClose={() => setRejecting(false)} />
    </Dialog>
  )
}

function Form2000Dialog({ id, onClose }: { id: string; onClose: () => void }) {
  const f = useQuery({ queryKey: ['form-2000', id], queryFn: () => api<Form2000>(`/api/v1/ap/tax-computations/${id}/form-2000`) })
  const d = f.data
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>BIR Form 2000 · Documentary Stamp Tax Declaration/Return</DialogTitle>
      <DialogContent id="form-2000">
        <ErrorAlert error={f.error} />
        {d && <>
          <Typography variant="body2">For the month of {d.month} · TIN {d.tin ?? '(not set)'} · RDO {d.rdo ?? '(not set)'}</Typography>
          <Typography variant="body2">Taxpayer {d.taxpayer ?? '(not set)'} · {d.address ?? ''}</Typography>
          <Typography variant="body2" sx={{ mb: 1 }}>Legal basis {d.legalBasis} · due {formatDate(d.dueDate)}{d.dvNo ? ` · paid through voucher ${d.dvNo}` : ''}</Typography>
          <Table size="small" aria-label="Schedule of documentary stamp tax">
            <TableHead><TableRow><TableCell>Taxable document</TableCell><TableCell align="right">Tickets</TableCell><TableCell align="right">Tax per ticket</TableCell><TableCell align="right">Tax due</TableCell></TableRow></TableHead>
            <TableBody>{d.lines.map((l) => <TableRow key={l.lineNo}><TableCell>Tickets of {l.gameName ?? l.gameCode}</TableCell><TableCell align="right">{l.base.toLocaleString()}</TableCell><TableCell align="right">{peso(l.rate)}</TableCell><TableCell align="right">{peso(l.amount)}</TableCell></TableRow>)}</TableBody>
            <TableFooter><TableRow><TableCell colSpan={3}>Total tax due (taxable base {peso(d.taxableBase)})</TableCell><TableCell align="right">{peso(d.taxDue)}</TableCell></TableRow></TableFooter>
          </Table>
        </>}
      </DialogContent>
      <DialogActions>
        <ExportMenu title="BIR Form 2000" size="small" scope={() => document.getElementById('form-2000')} />
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
    </Dialog>
  )
}

function Lgus() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['lgus'], queryFn: () => api<Lgu[]>('/api/v1/ap/lgus') })
  const suppliers = useQuery({ queryKey: ['suppliers', '', ''], queryFn: () => api<Supplier[]>('/api/v1/suppliers?q=&status=') })
  const [edit, setEdit] = useState<Lgu | 'new' | null>(null)
  const [assign, setAssign] = useState<Lgu | null>(null)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>{can('ap:tax:prepare') && <Button variant="contained" onClick={() => setEdit('new')}>Add LGU</Button>}</Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Local government units">
        <TableHead><TableRow><TableCell>LGU</TableCell><TableCell>Type</TableCell><TableCell>Province</TableCell><TableCell>Region</TableCell><TableCell>Paid to</TableCell><TableCell>Outlets</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((l) => (
            <TableRow key={l.id}><TableCell>{l.name}</TableCell><TableCell>{ROLE[l.type]}</TableCell><TableCell>{l.province ?? ''}</TableCell><TableCell>{l.region ?? ''}</TableCell>
              <TableCell>{l.payee ?? <Chip size="small" color="warning" label="no payee" />}</TableCell><TableCell>{l.agents.join(', ')}</TableCell>
              <TableCell align="right">{can('ap:tax:prepare') && <><Button size="small" onClick={() => setEdit(l)}>Change</Button>{l.type !== 'PROVINCE' && <Button size="small" onClick={() => setAssign(l)}>Outlets</Button>}</>}</TableCell></TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={7}>No LGUs yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {edit && <LguDialog lgu={edit === 'new' ? null : edit} provinces={(list.data ?? []).filter((l) => l.type === 'PROVINCE')} suppliers={suppliers.data ?? []} onClose={() => setEdit(null)} />}
      {assign && <AgentsDialog lgu={assign} onClose={() => setAssign(null)} />}
    </>
  )
}

function LguDialog({ lgu, provinces, suppliers, onClose }: { lgu: Lgu | null; provinces: Lgu[]; suppliers: Supplier[]; onClose: () => void }) {
  const [f, setF] = useState({ code: lgu?.code ?? '', name: lgu?.name ?? '', type: lgu?.type ?? 'CITY', provinceId: lgu?.provinceId ?? '', region: lgu?.region ?? '', supplierId: lgu?.supplierId ?? '' })
  const save = useAction(() => api(lgu ? `/api/v1/ap/lgus/${lgu.id}` : '/api/v1/ap/lgus', { method: lgu ? 'PUT' : 'POST',
    body: { ...f, provinceId: f.provinceId || null, supplierId: f.supplierId || null, region: f.region || null } }), [['lgus']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{lgu ? `Change ${lgu.name}` : 'Add an LGU'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Code (e.g. PSGC)" value={f.code} disabled={!!lgu} onChange={(e) => setF({ ...f, code: e.target.value })} />
          <TextField label="Name" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} />
          <PickField label="Type" value={f.type} onChange={(e) => setF({ ...f, type: e.target.value as Lgu['type'] })}>
            {Object.entries(ROLE).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
          </PickField>
          {f.type !== 'PROVINCE' && <PickField label="Province" value={f.provinceId} onChange={(e) => setF({ ...f, provinceId: e.target.value })}>
            <MenuItem value="">(none: independent city)</MenuItem>{provinces.map((p) => <MenuItem key={p.id} value={p.id}>{p.name}</MenuItem>)}
          </PickField>}
          <TextField label="Region" value={f.region} onChange={(e) => setF({ ...f, region: e.target.value })} />
          <PickField label="Paid to (supplier)" value={f.supplierId} onChange={(e) => setF({ ...f, supplierId: e.target.value })}>
            <MenuItem value="">(not yet)</MenuItem>{suppliers.map((s) => <MenuItem key={s.id} value={s.id}>{s.name}</MenuItem>)}
          </PickField>
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={save.isPending} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button></DialogActions>
    </Dialog>
  )
}

function AgentsDialog({ lgu, onClose }: { lgu: Lgu; onClose: () => void }) {
  const [codes, setCodes] = useState(lgu.agents.join(', '))
  const save = useAction(() => api(`/api/v1/ap/lgus/${lgu.id}/agents`, { method: 'POST', body: { agentCodes: codes.split(/[\s,]+/).filter(Boolean) } }), [['lgus']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Outlets selling in {lgu.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Typography variant="body2" sx={{ mb: 2 }}>The agents' codes, separated by commas. An outlet belongs to one city or municipality; listing it here moves it from any other.</Typography>
        <TextField label="Agent codes" value={codes} onChange={(e) => setCodes(e.target.value)} multiline minRows={2} fullWidth />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={save.isPending} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button></DialogActions>
    </Dialog>
  )
}

function Exemptions() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['tax-exemptions'], queryFn: () => api<TaxExemption[]>('/api/v1/ap/tax-exemptions') })
  const suppliers = useQuery({ queryKey: ['suppliers', '', ''], queryFn: () => api<Supplier[]>('/api/v1/suppliers?q=&status=') })
  const [adding, setAdding] = useState(false)
  const [deciding, setDeciding] = useState<{ e: TaxExemption; decision: 'REJECT' | 'REVOKE' } | null>(null)
  const decide = useAction((b: { id: string; decision: string; reason?: string }) => api(`/api/v1/ap/tax-exemptions/${b.id}/decision`, { method: 'POST', body: b }), [['tax-exemptions']])
  return (
    <>
      <Typography variant="body2" sx={{ mb: 2 }}>A supplier's certificate of exemption from withholding. Once approved by another person, vouchers dated within its validity withhold none of the taxes it covers and name the certificate.</Typography>
      <Stack direction="row" sx={{ mb: 2 }}>{can('ap:tax:prepare') && <Button variant="contained" onClick={() => setAdding(true)}>Record an exemption</Button>}</Stack>
      <ErrorAlert error={list.error ?? decide.error} />
      <Table size="small" aria-label="Tax exemptions">
        <TableHead><TableRow><TableCell>Supplier</TableCell><TableCell>Certificate</TableCell><TableCell>Legal basis</TableCell><TableCell>Taxes covered</TableCell><TableCell>Valid</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((e) => (
            <TableRow key={e.id}><TableCell>{e.supplierName}</TableCell><TableCell>{e.certificateNo} · {e.issuedBy}</TableCell><TableCell>{e.legalBasis}</TableCell>
              <TableCell>{e.taxCodes.length ? e.taxCodes.join(', ') : 'All withholding taxes'}</TableCell><TableCell>{formatDate(e.validFrom)} to {e.validTo ? formatDate(e.validTo) : 'until revoked'}</TableCell>
              <TableCell>{STATUS[e.status] ?? e.status}{e.decidedBy ? ` · ${e.decidedBy}` : ''}</TableCell>
              <TableCell align="right">{can('ap:tax:approve') && !e.recordedByMe && e.status === 'PENDING' && <>
                <Button size="small" onClick={() => decide.mutate({ id: e.id, decision: 'APPROVE' })}>Approve</Button>
                <Button size="small" color="error" onClick={() => setDeciding({ e, decision: 'REJECT' })}>Disapprove</Button></>}
                {can('ap:tax:approve') && !e.recordedByMe && e.status === 'APPROVED' && <Button size="small" color="error" onClick={() => setDeciding({ e, decision: 'REVOKE' })}>Revoke</Button>}</TableCell></TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={7}>No exemptions recorded.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {adding && <ExemptionDialog suppliers={suppliers.data ?? []} onClose={() => setAdding(false)} />}
      <ReasonDialog open={!!deciding} title={deciding?.decision === 'REVOKE' ? 'Revoke the exemption' : 'Disapprove the exemption'} confirmLabel={deciding?.decision === 'REVOKE' ? 'Revoke' : 'Disapprove'} danger
        busy={decide.isPending} error={decide.error} onClose={() => setDeciding(null)}
        onConfirm={(reason) => deciding && decide.mutate({ id: deciding.e.id, decision: deciding.decision, reason }, { onSuccess: () => setDeciding(null) })} />
    </>
  )
}

function ExemptionDialog({ suppliers, onClose }: { suppliers: Supplier[]; onClose: () => void }) {
  const [f, setF] = useState({ supplierId: '', certificateNo: '', issuedBy: 'Bureau of Internal Revenue', legalBasis: '', taxCodes: '', validFrom: today(), validTo: '' })
  const save = useAction(() => api('/api/v1/ap/tax-exemptions', { method: 'POST', body: { ...f, taxCodes: f.taxCodes.split(/[\s,]+/).filter(Boolean), validTo: f.validTo || null } }), [['tax-exemptions']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Record a tax exemption</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField label="Supplier" value={f.supplierId} onChange={(e) => setF({ ...f, supplierId: e.target.value })}>{suppliers.map((s) => <MenuItem key={s.id} value={s.id}>{s.name}</MenuItem>)}</PickField>
          <TextField label="Certificate number" value={f.certificateNo} onChange={(e) => setF({ ...f, certificateNo: e.target.value })} />
          <TextField label="Issued by" value={f.issuedBy} onChange={(e) => setF({ ...f, issuedBy: e.target.value })} />
          <TextField label="Legal basis" value={f.legalBasis} onChange={(e) => setF({ ...f, legalBasis: e.target.value })} helperText="e.g. NIRC Sec. 30, RA 11534 (CREATE) registration, tax treaty" />
          <TextField label="Tax codes covered" value={f.taxCodes} onChange={(e) => setF({ ...f, taxCodes: e.target.value })} helperText="Leave empty for every withholding tax" />
          <TextField type="date" label="Valid from" value={f.validFrom} onChange={(e) => setF({ ...f, validFrom: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="date" label="Valid to" value={f.validTo} onChange={(e) => setF({ ...f, validTo: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={save.isPending} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Record for approval</Button></DialogActions>
    </Dialog>
  )
}

const COLUMN_LABELS: Record<string, string> = { tin: 'TIN', idNo: 'Member or ID number', payee: 'Payee', dvNo: 'Voucher', journalNo: 'Journal', date: 'Date', description: 'Description', fund: 'Fund', amount: 'Amount' }

function Remittances() {
  const { can } = useSession()
  const agencies = useQuery({ queryKey: ['remittance-agencies'], queryFn: () => api<RemittanceAgency[]>('/api/v1/ap/remittances/agencies') })
  const [agency, setAgency] = useState('BIR')
  const [month, setMonth] = useState(lastMonth())
  const r = useQuery({ queryKey: ['remittance', agency, month], enabled: /^\d{4}-\d{2}$/.test(month),
    queryFn: () => api<RemittanceReport>(`/api/v1/ap/remittances/report?agency=${agency}&month=${month}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
        <PickField size="small" label="Agency" value={agency} onChange={(e) => setAgency(e.target.value)} sx={{ minWidth: 300 }}>
          {(agencies.data ?? []).map((a) => <MenuItem key={a.code} value={a.code}>{a.name}</MenuItem>)}
        </PickField>
        <TextField type="month" size="small" label="Month" value={month} onChange={(e) => setMonth(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        {can('ap:tax:confidential') && <Button size="small" variant="outlined" href={`/api/v1/ap/remittances/file?agency=${agency}&month=${month}`}>Agency file (CSV)</Button>}
      </Stack>
      <ErrorAlert error={agencies.error ?? r.error} />
      {r.data && <>
        <Typography variant="body2" sx={{ mb: 1 }}>{r.data.agencyName} · {r.data.basis} · due {formatDate(r.data.dueDate)}</Typography>
        {r.data.notes.map((n) => <Alert key={n} severity="info" sx={{ mb: 1 }}>{n}</Alert>)}
        {r.data.masked && <Alert severity="info" sx={{ mb: 1 }}>TINs and member numbers are partly hidden. Only holders of the confidential tax data right see them in full or download the agency file.</Alert>}
        <Table size="small" aria-label={`Remittance report for ${r.data.agencyName}`}>
          <TableHead><TableRow>{r.data.columns.map((c) => <TableCell key={c} align={c === 'amount' ? 'right' : 'left'}>{COLUMN_LABELS[c] ?? c}</TableCell>)}</TableRow></TableHead>
          <TableBody>
            {r.data.rows.map((row, i) => <TableRow key={i}>{r.data!.columns.map((c) => <TableCell key={c} align={c === 'amount' ? 'right' : 'left'}>{c === 'amount' ? peso(row.amount) : c === 'date' ? formatDate(row.values[c]) : row.values[c]}</TableCell>)}</TableRow>)}
            {r.data.rows.length === 0 && <TableRow><TableCell colSpan={r.data.columns.length}>Nothing was withheld for this agency in the month.</TableCell></TableRow>}
          </TableBody>
        </Table>
        <Table size="small" aria-label="Remittance summary" sx={{ mt: 2, maxWidth: 520 }}>
          <TableBody>
            <TableRow><TableCell>Balance at the start of the month</TableCell><TableCell align="right">{peso(r.data.openingBalance)}</TableCell></TableRow>
            <TableRow><TableCell>Withheld in the month</TableCell><TableCell align="right">{peso(r.data.withheld)}</TableCell></TableRow>
            <TableRow><TableCell>Remitted in the month</TableCell><TableCell align="right">{peso(r.data.remitted)}</TableCell></TableRow>
            <TableRow><TableCell>Still to remit</TableCell><TableCell align="right">{peso(r.data.closingBalance)}</TableCell></TableRow>
          </TableBody>
        </Table>
      </>}
    </>
  )
}

function Settings() {
  const s = useQuery({ queryKey: ['tax-settings'], queryFn: () => api<TaxSetting[]>('/api/v1/ap/tax-settings') })
  return (
    <>
      <Typography variant="body2" sx={{ mb: 2 }}>Each setting shown is the approved version in force. To change one, propose a new version under Settings with the date it takes effect; another person approves it. A setting with no approved version would fall back to the default from the law.</Typography>
      <ErrorAlert error={s.error} />
      {(s.data ?? []).map((x) => (
        <Box key={x.key} sx={{ mb: 3 }}>
          <Typography variant="h6">{x.title}</Typography>
          <Alert severity={x.legalDefault ? 'warning' : 'success'} sx={{ mb: 1 }}>{x.legalDefault ? 'Built-in default: ' : `Approved version in force from ${formatDate(x.effectiveFrom)}. `}{x.basis}</Alert>
          <TextField label="Value in force" value={x.value} multiline fullWidth minRows={2} maxRows={8} slotProps={{ htmlInput: { readOnly: true, style: { fontFamily: 'monospace', fontSize: 12 } } }} />
        </Box>
      ))}
    </>
  )
}
