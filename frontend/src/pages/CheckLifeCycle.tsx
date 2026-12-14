// Increment 92 (TOR 15.5, 15.7, 15.8, 15.10, 15.12): the check's life cycle on the Checks page: the monitor and each
// check's timeline, the stale checks as of a date with tagging, the JEVs held for approval, on hand tags and reports of
// checks disbursed, spoiled blank forms, and the paid tags of vouchers.
import {
  Alert, Button, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Tab, Table, TableBody, TableCell,
  TableHead, TableRow, Tabs, TextField, Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { BankAccount } from '../api/types'
import { ErrorAlert, ReasonDialog, formatDate, formatDateTime, today, useAction } from '../app/components'
import { PickField } from '../app/PickField'
import { PrintButton } from '../app/PrintDocument'
import { useFundNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

export interface JevLine {
  lineNo: number; accountCode: string; accountName: string; fundCode: string; orgUnitName: string | null
  debit: number | null; credit: number | null; description: string | null; subledgerRef: string | null
}
export interface Jev {
  id: string; checkId: string; checkNo: string; bankAccountCode: string; payee: string; event: string; status: string; description: string
  total: number; preparedBy: string; preparedAt: string; decidedBy: string | null; decidedAt: string | null; decisionReason: string | null
  postingDate: string | null; journalNo: string | null; lines: JevLine[]
}
interface MonitorRow {
  checkId: string; checkNo: string; bankAccountCode: string; fundCode: string; checkDate: string; dvNo: string; payee: string; amount: number
  stageCode: string; stage: string; since: string; daysInStage: number; daysSincePrepared: number; onHand: boolean; reported: boolean; staleDue: boolean
  overTarget: boolean
}
interface Monitor {
  asOf: string; stalePeriod: string | null; targetHours: number | null
  stages: { stageCode: string; stage: string; checks: number; amount: number; oldestDays: number; averageDays: number }[]; checks: MonitorRow[]
}
interface StaleRow {
  checkId: string; bankAccountCode: string; checkNo: string; checkDate: string; releasedOn: string; dvNo: string; payee: string; amount: number
  staleSince: string | null; daysOutstanding: number; tagging: string; taggedOn: string | null; journalNo: string | null; canTag: boolean
}
interface StaleList {
  asOf: string; stalePeriod: string | null; checks: StaleRow[]; byBankAccount: { bankAccountCode: string; checks: number; amount: number }[]
  total: number; notYetTagged: number
}
interface Timeline {
  checkId: string; checkNo: string; bankAccountCode: string; payee: string; amount: number; checkDate: string; dvNo: string; stage: string; tags: string[]
  events: { at: string | null; what: string; by: string | null; detail: string | null }[]
  stages: { name: string; from: string | null; to: string | null; hours: number | null; open: boolean }[]
  journalVouchers: Jev[]
}
interface DisbursementReport {
  id: string; reportNo: string; bankAccountCode: string; bankName: string; periodFrom: string; periodTo: string; status: string; checkCount: number
  total: number; preparedBy: string; preparedAt: string; decidedBy: string | null; decidedAt: string | null; remarks: string | null; preparedByMe: boolean
  checks: { checkId: string; checkNo: string; checkDate: string; payee: string; amount: number; releasedAt: string; releasedTo: string; dvNo: string }[]
}
interface FormVoid {
  id: string; bankAccountCode: string; checkNo: string; reason: string; status: string; requestedBy: string; requestedAt: string
  decidedBy: string | null; decidedAt: string | null; decisionReason: string | null
}
interface PaidRow {
  dvId: string; dvNo: string; dvDate: string; fundCode: string; payee: string; netAmount: number; paid: boolean; paidOn: string | null
  method: string | null; reference: string | null; taggedBy: string | null; taggedAt: string | null; releasedTo: string | null
  payeeOrNo: string | null; payeeOrDate: string | null; billings: { invoiceNo: string; invoiceDate: string; amount: number }[]
  lifted: string | null
}
interface PaidRegister { from: string; to: string; vouchers: PaidRow[]; paid: number; paidAmount: number; unpaid: number; unpaidAmount: number }

const EVENT_NAME: Record<string, string> = { STALE: 'Stale check', LOST: 'Lost check', CANCELLED: 'Cancelled check', RETURNED: 'Returned check', VOID: 'Void check',
  VOIDED: 'Released check voided' }
const JEV_STATUS: Record<string, string> = { PENDING: 'Held for approval', POSTED: 'Posted', REJECTED: 'Disapproved', RETURNED: 'Returned', WITHDRAWN: 'Withdrawn' }
const REPORT_STATUS: Record<string, string> = { SUBMITTED: 'Submitted to accounting', RECEIVED: 'Received by accounting', RETURNED: 'Returned by accounting' }
const VOID_STATUS: Record<string, string> = { PENDING: 'Awaiting the treasurer', APPROVED: 'Voided', REJECTED: 'Not accepted' }

function useBanks() {
  return useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') })
}

function BankPick({ value, onChange, any = true }: { value: string; onChange: (v: string) => void; any?: boolean }) {
  const banks = useBanks()
  return (
    <PickField size="small" label="Bank account" value={value} onChange={(e) => onChange(e.target.value)} sx={{ minWidth: 240 }}>
      {any && <MenuItem value="">All bank accounts</MenuItem>}
      {(banks.data ?? []).map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName}</MenuItem>)}
    </PickField>
  )
}

export function CheckLifeCycle() {
  const [params, setParams] = useSearchParams()
  const sub = params.get('view') ?? 'monitor'
  const focus = params.get('check')
  return (
    <>
      <Tabs value={sub} onChange={(_, v) => setParams({ tab: 'life-cycle', view: v })} sx={{ mb: 2 }} variant="scrollable">
        <Tab value="monitor" label="Monitor" />
        <Tab value="stale" label="Stale checks" />
        <Tab value="jev" label="Journal entry vouchers" />
        <Tab value="custody" label="On hand and reported" />
        <Tab value="forms" label="Spoiled forms" />
        <Tab value="paid" label="Paid tags" />
        <Tab value="voids" label="Voided after release" />
        <Tab value="outside" label="Paid outside FAS" />
      </Tabs>
      {sub === 'monitor' && <MonitorView />}
      {sub === 'stale' && <StaleView />}
      {sub === 'jev' && <JevView />}
      {sub === 'custody' && <CustodyView />}
      {sub === 'forms' && <FormsView />}
      {sub === 'paid' && <PaidView />}
      {sub === 'voids' && <ReleasedVoidsView />}
      {sub === 'outside' && <OutsidePaymentsView />}
      {focus && <TimelineDialog checkId={focus} onClose={() => setParams({ tab: 'life-cycle', view: sub })} />}
    </>
  )
}

function query(p: Record<string, string | boolean>) {
  const q = Object.entries(p).filter(([, v]) => v !== '' && v !== false).map(([k, v]) => `${k}=${encodeURIComponent(String(v))}`).join('&')
  return q ? `?${q}` : ''
}

function MonitorView() {
  const [asOf, setAsOf] = useState(today())
  const [bank, setBank] = useState('')
  const [all, setAll] = useState(false)
  const [timeline, setTimeline] = useState<string | null>(null)
  const q = query({ asOf, bankAccountId: bank, all })
  const m = useQuery({ queryKey: ['check-monitor', q], queryFn: () => api<Monitor>(`/api/v1/checks/life-cycle/monitor${q}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
        <TextField size="small" type="date" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <BankPick value={bank} onChange={setBank} />
        <Stack direction="row" sx={{ alignItems: 'center' }}><Checkbox checked={all} onChange={(e) => setAll(e.target.checked)} />
          <Typography variant="body2">Include checks paid by the bank, stale or cancelled</Typography></Stack>
        <Button size="small" href={`/api/v1/checks/life-cycle/monitor.csv${q}`}>Export (CSV)</Button>
      </Stack>
      <ErrorAlert error={m.error} />
      {m.data && (
        <>
          <Typography variant="body2" sx={{ mb: 1 }}>
            Each check in the stage it was in at the end of {formatDate(m.data.asOf)}. Stale period: {m.data.stalePeriod ?? 'not yet approved'}.
            {m.data.targetHours != null && ` Target from preparation to release: ${m.data.targetHours} hours.`}
          </Typography>
          <Table size="small" aria-label="Checks per stage" sx={{ mb: 2, maxWidth: 800 }}>
            <TableHead><TableRow><TableCell>Stage</TableCell><TableCell align="right">Checks</TableCell><TableCell align="right">Amount</TableCell>
              <TableCell align="right">Oldest (days)</TableCell><TableCell align="right">Average (days)</TableCell></TableRow></TableHead>
            <TableBody>
              {m.data.stages.map((s) => (
                <TableRow key={s.stageCode}><TableCell>{s.stage}</TableCell><TableCell align="right">{s.checks}</TableCell>
                  <TableCell align="right">{peso(s.amount)}</TableCell><TableCell align="right">{s.oldestDays}</TableCell><TableCell align="right">{s.averageDays}</TableCell></TableRow>
              ))}
              {m.data.stages.length === 0 && <TableRow><TableCell colSpan={5}>No checks.</TableCell></TableRow>}
            </TableBody>
          </Table>
          <Table size="small" aria-label="Check monitor">
            <TableHead><TableRow><TableCell>Check</TableCell><TableCell>Bank</TableCell><TableCell>Date</TableCell><TableCell>Voucher</TableCell><TableCell>Payee</TableCell>
              <TableCell align="right">Amount</TableCell><TableCell>Stage</TableCell><TableCell>Since</TableCell><TableCell align="right">Days in stage</TableCell>
              <TableCell>Tags</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {m.data.checks.map((r) => (
                <TableRow key={r.checkId}>
                  <TableCell sx={{ fontFamily: 'monospace' }}>{r.checkNo}</TableCell><TableCell>{r.bankAccountCode}</TableCell><TableCell>{formatDate(r.checkDate)}</TableCell>
                  <TableCell sx={{ fontFamily: 'monospace' }}>{r.dvNo}</TableCell><TableCell>{r.payee}</TableCell><TableCell align="right">{peso(r.amount)}</TableCell>
                  <TableCell>{r.stage}</TableCell><TableCell>{formatDate(r.since)}</TableCell><TableCell align="right">{r.daysInStage}</TableCell>
                  <TableCell>
                    {r.onHand && <Chip size="small" label="On hand" sx={{ mr: 0.5 }} />}
                    {r.reported && <Chip size="small" color="info" label="Reported as disbursed" sx={{ mr: 0.5 }} />}
                    {r.staleDue && <Chip size="small" color="error" label="Stale, not tagged" sx={{ mr: 0.5 }} />}
                    {r.overTarget && <Chip size="small" color="warning" label="Over target" />}
                  </TableCell>
                  <TableCell><Button size="small" onClick={() => setTimeline(r.checkId)}>Timeline</Button></TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </>
      )}
      {timeline && <TimelineDialog checkId={timeline} onClose={() => setTimeline(null)} />}
    </>
  )
}

export function TimelineDialog({ checkId, onClose }: { checkId: string; onClose: () => void }) {
  const t = useQuery({ queryKey: ['check-timeline', checkId], queryFn: () => api<Timeline>(`/api/v1/checks/life-cycle/checks/${checkId}/timeline`) })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Check {t.data?.checkNo ?? ''} from preparation to release</DialogTitle>
      <DialogContent>
        <ErrorAlert error={t.error} />
        {t.data && (
          <>
            <Typography variant="body2" sx={{ mb: 1 }}>
              {t.data.bankAccountCode} · dated {formatDate(t.data.checkDate)} · voucher {t.data.dvNo} · {t.data.payee} · {peso(t.data.amount)} · now: {t.data.stage}
            </Typography>
            <Stack direction="row" sx={{ gap: 0.5, mb: 2 }}>{t.data.tags.map((x) => <Chip key={x} size="small" label={x} />)}</Stack>
            <Typography variant="subtitle2">How long each stage took</Typography>
            <Table size="small" aria-label="Stages" sx={{ mb: 2 }}>
              <TableBody>
                {t.data.stages.map((s) => (
                  <TableRow key={s.name}><TableCell>{s.name}</TableCell><TableCell>{formatDateTime(s.from)}</TableCell>
                    <TableCell>{s.to ? formatDateTime(s.to) : 'still open'}</TableCell>
                    <TableCell align="right">{s.hours == null ? '' : s.hours >= 48 ? `${(s.hours / 24).toFixed(1)} days` : `${s.hours} hours`}</TableCell></TableRow>
                ))}
              </TableBody>
            </Table>
            <Typography variant="subtitle2">Every step</Typography>
            <Table size="small" aria-label="Timeline">
              <TableHead><TableRow><TableCell>When</TableCell><TableCell>What</TableCell><TableCell>By</TableCell><TableCell>Details</TableCell></TableRow></TableHead>
              <TableBody>
                {t.data.events.map((e, i) => (
                  <TableRow key={i}><TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(e.at)}</TableCell><TableCell>{e.what}</TableCell>
                    <TableCell>{e.by ?? ''}</TableCell><TableCell>{e.detail ?? ''}</TableCell></TableRow>
                ))}
              </TableBody>
            </Table>
            {t.data.journalVouchers.map((j) => <JevCard key={j.id} jev={j} />)}
          </>
        )}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

export function JevCard({ jev }: { jev: Jev }) {
  return (
    <div style={{ marginTop: 16 }}>
      <Typography variant="subtitle2">
        Journal Entry Voucher · {EVENT_NAME[jev.event] ?? jev.event} · <Chip size="small" label={JEV_STATUS[jev.status] ?? jev.status}
          color={jev.status === 'POSTED' ? 'success' : jev.status === 'PENDING' ? 'warning' : 'default'} />
        {jev.journalNo && ` · journal ${jev.journalNo} posted ${formatDate(jev.postingDate)}`}
      </Typography>
      <Typography variant="caption" component="div" color="text.secondary">
        {jev.description} · generated by {jev.preparedBy} on {formatDateTime(jev.preparedAt)}
        {jev.decidedBy && ` · ${jev.status === 'POSTED' ? 'approved' : 'decided'} by ${jev.decidedBy} on ${formatDateTime(jev.decidedAt)}`}
        {jev.decisionReason && ` · ${jev.decisionReason}`}
      </Typography>
      <Table size="small" aria-label={`JEV lines of check ${jev.checkNo}`}>
        <TableHead><TableRow><TableCell>Account</TableCell><TableCell>Office</TableCell><TableCell>Payee</TableCell><TableCell align="right">Debit</TableCell>
          <TableCell align="right">Credit</TableCell></TableRow></TableHead>
        <TableBody>
          {jev.lines.map((l) => (
            <TableRow key={l.lineNo}><TableCell>{l.accountCode} · {l.accountName}</TableCell><TableCell>{l.orgUnitName ?? ''}</TableCell>
              <TableCell>{l.subledgerRef ?? ''}</TableCell><TableCell align="right">{l.debit ? peso(l.debit) : ''}</TableCell>
              <TableCell align="right">{l.credit ? peso(l.credit) : ''}</TableCell></TableRow>
          ))}
        </TableBody>
      </Table>
    </div>
  )
}

function StaleView() {
  const { can } = useSession()
  const [asOf, setAsOf] = useState(today())
  const [bank, setBank] = useState('')
  const [picked, setPicked] = useState<string[]>([])
  const [asking, setAsking] = useState(false)
  const [results, setResults] = useState<{ checkNo: string; tagged: boolean; message: string }[] | null>(null)
  const [timeline, setTimeline] = useState<string | null>(null)
  const q = query({ asOf, bankAccountId: bank })
  const l = useQuery({ queryKey: ['stale-list', q], queryFn: () => api<StaleList>(`/api/v1/checks/life-cycle/stale${q}`) })
  const tag = useAction((reason: string) => api<{ checkNo: string; tagged: boolean; message: string }[]>(`/api/v1/checks/life-cycle/stale`, { method: 'POST', body: { checkIds: picked, reason } }),
    [['stale-list'], ['checks'], ['check-jevs']])
  const toggle = (id: string) => setPicked(picked.includes(id) ? picked.filter((x) => x !== id) : [...picked, id])
  const banks = useBanks()
  const staleBank = (banks.data ?? []).find((b) => b.id === bank)?.code
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
        <TextField size="small" type="date" label="Stale as of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <BankPick value={bank} onChange={setBank} />
        <Button size="small" href={`/api/v1/checks/life-cycle/stale.csv${q}`}>Export (CSV)</Button>
        <PrintButton size="small" type="STALE_CHECKS_LIST" docRef={asOf} params={staleBank ? { bank: staleBank } : {}} label="Print (PDF)"
          title={`List of stale checks as of ${formatDate(asOf)}`} />
        {can('chk:check:prepare') && <Button variant="contained" size="small" disabled={picked.length === 0} onClick={() => { tag.reset(); setAsking(true) }}>
          Tag {picked.length} selected as stale</Button>}
      </Stack>
      <ErrorAlert error={l.error} />
      {results && <Alert severity={results.every((r) => r.tagged) ? 'success' : 'warning'} sx={{ mb: 2 }} onClose={() => setResults(null)}>
        {results.map((r) => <div key={r.checkNo}>Check {r.checkNo}: {r.message}</div>)}</Alert>}
      {l.data && (
        <>
          <Typography variant="body2" sx={{ mb: 1 }}>
            Released checks not paid by the bank by {formatDate(l.data.asOf)} whose stale period ({l.data.stalePeriod ?? 'not yet approved'}) had run, as they stood that day.
            Total {peso(l.data.total)}; not yet tagged {peso(l.data.notYetTagged)}. Tagging a check generates its Journal Entry Voucher, which posts only when the tagging is approved.
          </Typography>
          <Table size="small" aria-label="Stale checks">
            <TableHead><TableRow><TableCell padding="checkbox" /><TableCell>Check</TableCell><TableCell>Bank</TableCell><TableCell>Date</TableCell><TableCell>Released</TableCell>
              <TableCell>Voucher</TableCell><TableCell>Payee</TableCell><TableCell align="right">Amount</TableCell><TableCell>Stale since</TableCell>
              <TableCell align="right">Days</TableCell><TableCell>Tagging</TableCell><TableCell>Journal</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {l.data.checks.map((r) => (
                <TableRow key={r.checkId}>
                  <TableCell padding="checkbox">{r.canTag && <Checkbox checked={picked.includes(r.checkId)} onChange={() => toggle(r.checkId)}
                    slotProps={{ input: { 'aria-label': `Select check ${r.checkNo}` } }} />}</TableCell>
                  <TableCell sx={{ fontFamily: 'monospace' }}>{r.checkNo}</TableCell><TableCell>{r.bankAccountCode}</TableCell><TableCell>{formatDate(r.checkDate)}</TableCell>
                  <TableCell>{formatDate(r.releasedOn)}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{r.dvNo}</TableCell><TableCell>{r.payee}</TableCell>
                  <TableCell align="right">{peso(r.amount)}</TableCell><TableCell>{formatDate(r.staleSince)}</TableCell><TableCell align="right">{r.daysOutstanding}</TableCell>
                  <TableCell>{r.tagging}{r.taggedOn && ` (${formatDate(r.taggedOn)})`}</TableCell><TableCell>{r.journalNo ?? ''}</TableCell>
                  <TableCell><Button size="small" onClick={() => setTimeline(r.checkId)}>Timeline</Button></TableCell>
                </TableRow>
              ))}
              {l.data.checks.length === 0 && <TableRow><TableCell colSpan={13}>No stale checks as of this date.</TableCell></TableRow>}
            </TableBody>
          </Table>
          {l.data.byBankAccount.length > 0 && (
            <Typography variant="body2" sx={{ mt: 1 }}>{l.data.byBankAccount.map((b) => `${b.bankAccountCode}: ${b.checks} check(s), ${peso(b.amount)}`).join(' · ')}</Typography>
          )}
        </>
      )}
      {asking && <ReasonDialog open title={`Tag ${picked.length} check(s) as stale`} confirmLabel="Tag stale and submit for approval" danger busy={tag.isPending}
        error={tag.error} description="Each check is tagged on its own: its Journal Entry Voucher (cash in bank against the stale-checks account) is generated now and posts only when the treasurer approves."
        onConfirm={(reason) => tag.mutate(reason, { onSuccess: (r) => { setResults(r); setPicked([]); setAsking(false) } })} onClose={() => setAsking(false)} />}
      {timeline && <TimelineDialog checkId={timeline} onClose={() => setTimeline(null)} />}
    </>
  )
}

function JevView() {
  const [status, setStatus] = useState('PENDING')
  const list = useQuery({ queryKey: ['check-jevs', status], queryFn: () => api<Jev[]>(`/api/v1/checks/life-cycle/journal-vouchers${query({ status })}`) })
  return (
    <>
      <Typography variant="body2" sx={{ mb: 2 }}>
        Journal Entry Vouchers generated when a check is tagged stale or lost, cancelled, returned or void. They post only when the tagging is approved under
        Approvals, by someone other than the person who tagged it; a refusal posts nothing.
      </Typography>
      <PickField size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 220, mb: 2 }}>
        <MenuItem value="">Any</MenuItem>
        {Object.entries(JEV_STATUS).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
      </PickField>
      <ErrorAlert error={list.error} />
      {(list.data ?? []).map((j) => <JevCard key={j.id} jev={j} />)}
      {list.data?.length === 0 && <Typography variant="body2">None.</Typography>}
    </>
  )
}

interface CheckRef { id: string; checkNo: string; bankAccountCode: string; payeeName: string; amount: number; status: string; checkDate: string }

function CustodyView() {
  const { can } = useSession()
  const unreleased = useQuery({ queryKey: ['checks', 'unreleased'], queryFn: async () => (await api<CheckRef[]>('/api/v1/checks'))
    .filter((c) => ['PREPARED', 'PARTLY_SIGNED', 'AVAILABLE'].includes(c.status)) })
  const [picked, setPicked] = useState<string[]>([])
  const [custodian, setCustodian] = useState('')
  const [location, setLocation] = useState('')
  const onHand = useAction(() => api(`/api/v1/checks/life-cycle/on-hand`, { method: 'POST', body: { checkIds: picked, custodian, location } }), [['checks'], ['check-monitor']])
  const [bank, setBank] = useState('')
  const [from, setFrom] = useState(today().slice(0, 8) + '01')
  const [to, setTo] = useState(today())
  const reports = useQuery({ queryKey: ['disbursement-reports'], queryFn: () => api<DisbursementReport[]>(`/api/v1/checks/life-cycle/disbursement-reports`) })
  const create = useAction(() => api(`/api/v1/checks/life-cycle/disbursement-reports`, { method: 'POST', body: { bankAccountId: bank, from, to } }), [['disbursement-reports'], ['check-monitor']])
  const receive = useAction((id: string) => api(`/api/v1/checks/life-cycle/disbursement-reports/${id}/receive`, { method: 'POST', body: {} }), [['disbursement-reports']])
  const [returning, setReturning] = useState<DisbursementReport | null>(null)
  const ret = useAction((reason: string) => api(`/api/v1/checks/life-cycle/disbursement-reports/${returning!.id}/return`, { method: 'POST', body: { reason } }), [['disbursement-reports']])
  const [open, setOpen] = useState<DisbursementReport | null>(null)
  const officer = can('chk:check:release') || can('chk:check:prepare')
  return (
    <>
      <Typography variant="h6">Checks on hand</Typography>
      <Typography variant="body2" sx={{ mb: 1 }}>Tick the checks not yet released that are in your custody (one or many) and tag them on hand.</Typography>
      <ErrorAlert error={unreleased.error ?? onHand.error} />
      {officer && (
        <Stack direction="row" sx={{ gap: 2, mb: 1, alignItems: 'center', flexWrap: 'wrap' }}>
          <TextField size="small" label="Custodian" value={custodian} onChange={(e) => setCustodian(e.target.value)} required />
          <TextField size="small" label="Place (vault, safe)" value={location} onChange={(e) => setLocation(e.target.value)} />
          <Button variant="contained" size="small" disabled={picked.length === 0 || !custodian.trim() || onHand.isPending}
            onClick={() => onHand.mutate(undefined, { onSuccess: () => setPicked([]) })}>Tag {picked.length} on hand</Button>
        </Stack>
      )}
      <Table size="small" aria-label="Checks not yet released" sx={{ mb: 3 }}>
        <TableHead><TableRow><TableCell padding="checkbox" /><TableCell>Check</TableCell><TableCell>Bank</TableCell><TableCell>Date</TableCell><TableCell>Payee</TableCell>
          <TableCell align="right">Amount</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(unreleased.data ?? []).map((c) => (
            <TableRow key={c.id}>
              <TableCell padding="checkbox"><Checkbox checked={picked.includes(c.id)} disabled={!officer}
                onChange={() => setPicked(picked.includes(c.id) ? picked.filter((x) => x !== c.id) : [...picked, c.id])}
                slotProps={{ input: { 'aria-label': `Select check ${c.checkNo}` } }} /></TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{c.checkNo}</TableCell><TableCell>{c.bankAccountCode}</TableCell><TableCell>{formatDate(c.checkDate)}</TableCell>
              <TableCell>{c.payeeName}</TableCell><TableCell align="right">{peso(c.amount)}</TableCell>
              <TableCell>{c.status === 'AVAILABLE' ? 'Available for release' : c.status === 'PARTLY_SIGNED' ? 'Partly signed' : 'Awaiting signatures'}</TableCell>
            </TableRow>
          ))}
          {unreleased.data?.length === 0 && <TableRow><TableCell colSpan={7}>Every check has been released.</TableCell></TableRow>}
        </TableBody>
      </Table>

      <Typography variant="h6">Reports of checks disbursed</Typography>
      <Typography variant="body2" sx={{ mb: 1 }}>
        The disbursing officer reports the checks of a bank account released in a period; they are tagged reported as disbursed. Accounting receives the report,
        or returns it with the reason (its checks can then be reported again). The preparer cannot receive their own report.
      </Typography>
      <ErrorAlert error={reports.error ?? create.error ?? receive.error} />
      {can('chk:check:release') && (
        <Stack direction="row" sx={{ gap: 2, mb: 1, alignItems: 'center', flexWrap: 'wrap' }}>
          <BankPick value={bank} onChange={setBank} any={false} />
          <TextField size="small" type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField size="small" type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <Button variant="contained" size="small" disabled={!bank || create.isPending} onClick={() => create.mutate(undefined)}>Report the released checks</Button>
        </Stack>
      )}
      <Table size="small" aria-label="Reports of checks disbursed">
        <TableHead><TableRow><TableCell>Report</TableCell><TableCell>Bank</TableCell><TableCell>Period</TableCell><TableCell align="right">Checks</TableCell>
          <TableCell align="right">Total</TableCell><TableCell>Status</TableCell><TableCell>Prepared</TableCell><TableCell>Received or returned</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(reports.data ?? []).map((r) => (
            <TableRow key={r.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{r.reportNo}</TableCell><TableCell>{r.bankAccountCode}</TableCell>
              <TableCell>{formatDate(r.periodFrom)} to {formatDate(r.periodTo)}</TableCell><TableCell align="right">{r.checkCount}</TableCell>
              <TableCell align="right">{peso(r.total)}</TableCell><TableCell>{REPORT_STATUS[r.status] ?? r.status}</TableCell>
              <TableCell>{r.preparedBy}, {formatDateTime(r.preparedAt)}</TableCell>
              <TableCell>{r.decidedBy ? `${r.decidedBy}, ${formatDateTime(r.decidedAt)}${r.remarks ? ` (${r.remarks})` : ''}` : ''}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                <Button size="small" onClick={() => setOpen(r)}>Checks</Button>
                <PrintButton size="small" type="CHECKS_DISBURSED_REPORT" docRef={r.id} label="Print (PDF)" title={`Report of checks disbursed ${r.reportNo}`} />
                {r.status === 'SUBMITTED' && !r.preparedByMe && can('chk:disbursed:receive') && <>
                  <Button size="small" onClick={() => receive.mutate(r.id)}>Receive</Button>
                  <Button size="small" color="error" onClick={() => { ret.reset(); setReturning(r) }}>Return</Button></>}
              </TableCell>
            </TableRow>
          ))}
          {reports.data?.length === 0 && <TableRow><TableCell colSpan={9}>No reports yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {returning && <ReasonDialog open title={`Return report ${returning.reportNo}`} confirmLabel="Return" danger busy={ret.isPending} error={ret.error}
        onConfirm={(reason) => ret.mutate(reason, { onSuccess: () => setReturning(null) })} onClose={() => setReturning(null)} />}
      {open && (
        <Dialog open onClose={() => setOpen(null)} fullWidth maxWidth="md">
          <DialogTitle>Report {open.reportNo}: checks reported as disbursed</DialogTitle>
          <DialogContent>
            <Table size="small" aria-label="Checks in the report">
              <TableHead><TableRow><TableCell>Check</TableCell><TableCell>Date</TableCell><TableCell>Voucher</TableCell><TableCell>Payee</TableCell>
                <TableCell align="right">Amount</TableCell><TableCell>Released</TableCell></TableRow></TableHead>
              <TableBody>
                {open.checks.map((c) => (
                  <TableRow key={c.checkId}><TableCell sx={{ fontFamily: 'monospace' }}>{c.checkNo}</TableCell><TableCell>{formatDate(c.checkDate)}</TableCell>
                    <TableCell sx={{ fontFamily: 'monospace' }}>{c.dvNo}</TableCell><TableCell>{c.payee}</TableCell><TableCell align="right">{peso(c.amount)}</TableCell>
                    <TableCell>{formatDateTime(c.releasedAt)} to {c.releasedTo}</TableCell></TableRow>
                ))}
              </TableBody>
            </Table>
          </DialogContent>
          <DialogActions><Button onClick={() => setOpen(null)}>Close</Button></DialogActions>
        </Dialog>
      )}
    </>
  )
}

function FormsView() {
  const { can } = useSession()
  const [bank, setBank] = useState('')
  const [asking, setAsking] = useState(false)
  const list = useQuery({ queryKey: ['form-voids'], queryFn: () => api<FormVoid[]>(`/api/v1/checks/life-cycle/form-voids`) })
  const voidForm = useAction((reason: string) => api(`/api/v1/checks/life-cycle/form-voids`, { method: 'POST', body: { bankAccountId: bank, reason } }), [['form-voids'], ['tasks']])
  return (
    <>
      <Typography variant="body2" sx={{ mb: 2 }}>
        A blank check form spoiled before any check was written on it: its number (the next of the booklet in use) is voided and never used, nothing is posted,
        and the treasurer approves on receiving the spoiled form. A check already prepared is voided from the Checks tab (Cancel, then Void), which reverses its entry.
      </Typography>
      {can('chk:check:prepare') && (
        <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center' }}>
          <BankPick value={bank} onChange={setBank} any={false} />
          <Button variant="contained" size="small" color="warning" disabled={!bank} onClick={() => { voidForm.reset(); setAsking(true) }}>Void the next blank form</Button>
        </Stack>
      )}
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Spoiled check forms">
        <TableHead><TableRow><TableCell>Bank</TableCell><TableCell>Form number</TableCell><TableCell>Reason</TableCell><TableCell>Status</TableCell>
          <TableCell>Voided by</TableCell><TableCell>Decided by</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((f) => (
            <TableRow key={f.id}><TableCell>{f.bankAccountCode}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{f.checkNo}</TableCell><TableCell>{f.reason}</TableCell>
              <TableCell>{VOID_STATUS[f.status] ?? f.status}</TableCell><TableCell>{f.requestedBy}, {formatDateTime(f.requestedAt)}</TableCell>
              <TableCell>{f.decidedBy ? `${f.decidedBy}, ${formatDateTime(f.decidedAt)}` : ''}{f.decisionReason ? ` (${f.decisionReason})` : ''}</TableCell></TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={6}>No spoiled forms.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {asking && <ReasonDialog open title="Void the next blank check form" confirmLabel="Void and submit for approval" danger busy={voidForm.isPending} error={voidForm.error}
        onConfirm={(reason) => voidForm.mutate(reason, { onSuccess: () => setAsking(false) })} onClose={() => setAsking(false)} />}
    </>
  )
}

function PaidView() {
  const fundName = useFundNames()
  const [from, setFrom] = useState(today().slice(0, 8) + '01')
  const [to, setTo] = useState(today())
  const [status, setStatus] = useState('')
  const q = query({ from, to, status })
  const p = useQuery({ queryKey: ['paid-tags', q], queryFn: () => api<PaidRegister>(`/api/v1/checks/life-cycle/paid${q}`) })
  return (
    <>
      <Typography variant="body2" sx={{ mb: 2 }}>
        Each voucher is tagged paid on its own payment: when its check is released (or it is paid in cash), with who tagged it, when, how and the reference;
        each of its billings is paid with it. Approved vouchers not yet paid are listed as unpaid.
      </Typography>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
        <TextField size="small" type="date" label="Paid from" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField size="small" type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <PickField size="small" label="Show" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">Paid and unpaid</MenuItem><MenuItem value="PAID">Paid</MenuItem><MenuItem value="UNPAID">Unpaid</MenuItem>
        </PickField>
        <Button size="small" href={`/api/v1/checks/life-cycle/paid.csv${q}`}>Export (CSV)</Button>
      </Stack>
      <ErrorAlert error={p.error} />
      {p.data && (
        <>
          <Typography variant="body2" sx={{ mb: 1 }}>Paid: {p.data.paid} voucher(s), {peso(p.data.paidAmount)} · unpaid: {p.data.unpaid}, {peso(p.data.unpaidAmount)}</Typography>
          <Table size="small" aria-label="Paid tags">
            <TableHead><TableRow><TableCell>Voucher</TableCell><TableCell>Fund</TableCell><TableCell>Payee</TableCell><TableCell>Billings</TableCell>
              <TableCell align="right">Net</TableCell><TableCell>Paid</TableCell><TableCell>How</TableCell><TableCell>Tagged by</TableCell><TableCell>Received by, receipt</TableCell></TableRow></TableHead>
            <TableBody>
              {p.data.vouchers.map((r) => (
                <TableRow key={r.dvId}>
                  <TableCell sx={{ fontFamily: 'monospace' }}>{r.dvNo}</TableCell><TableCell>{fundName(r.fundCode)}</TableCell><TableCell>{r.payee}</TableCell>
                  <TableCell>{r.billings.map((b) => `${b.invoiceNo} (${formatDate(b.invoiceDate)}) ${peso(b.amount)}`).join('; ')}</TableCell>
                  <TableCell align="right">{peso(r.netAmount)}</TableCell>
                  <TableCell>{r.lifted ? <Chip size="small" color="warning" label={`Paid tag lifted`} title={r.lifted} />
                    : r.paid ? <Chip size="small" color="success" label={`Paid ${formatDate(r.paidOn)}`} /> : <Chip size="small" label="Unpaid" />}
                    {r.lifted && <Typography variant="caption" sx={{ display: 'block' }}>{r.lifted}</Typography>}</TableCell>
                  <TableCell>{r.method ? `${r.method} ${r.reference ?? ''}` : ''}</TableCell>
                  <TableCell>{r.taggedBy ? `${r.taggedBy}, ${formatDateTime(r.taggedAt)}` : ''}</TableCell>
                  <TableCell>{r.releasedTo ?? ''}{r.payeeOrNo && ` · OR ${r.payeeOrNo} (${formatDate(r.payeeOrDate)})`}</TableCell>
                </TableRow>
              ))}
              {p.data.vouchers.length === 0 && <TableRow><TableCell colSpan={9}>No vouchers.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}

/** Release of a check with the receiver's identification (TOR 15.12); used by the Checks tab. */
export function ReleaseWithIdDialog({ check, onClose }: { check: { id: string; checkNo: string; payeeName: string; amount: number }; onClose: () => void }) {
  const [to, setTo] = useState('')
  const [idType, setIdType] = useState('')
  const [idNumber, setIdNumber] = useState('')
  const [authority, setAuthority] = useState('')
  const [orNo, setOrNo] = useState('')
  const [orDate, setOrDate] = useState(today())
  const release = useAction(() => api(`/api/v1/checks/life-cycle/checks/${check.id}/release`, { method: 'POST', body: {
    releasedTo: to, idType, idNumber, authority: authority || null, payeeOrNo: orNo || null, payeeOrDate: orNo ? orDate : null,
  } }), [['checks'], ['vouchers'], ['paid-tags'], ['check-monitor']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Release check {check.checkNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={release.error} />
        <Typography variant="body2" sx={{ mb: 1 }}>{check.payeeName} · {peso(check.amount)}. Releasing tags the check released and its voucher paid.</Typography>
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Received by" value={to} onChange={(e) => setTo(e.target.value)} required />
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="ID presented" placeholder="e.g. UMID, passport" value={idType} onChange={(e) => setIdType(e.target.value)} required fullWidth />
            <TextField label="ID number" value={idNumber} onChange={(e) => setIdNumber(e.target.value)} required fullWidth />
          </Stack>
          <TextField label="Authority of a representative (SPA or letter)" value={authority} onChange={(e) => setAuthority(e.target.value)} />
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="Payee's official receipt no." value={orNo} onChange={(e) => setOrNo(e.target.value)} fullWidth />
            <TextField type="date" label="Receipt date" value={orDate} onChange={(e) => setOrDate(e.target.value)} disabled={!orNo} fullWidth
              slotProps={{ inputLabel: { shrink: true } }} />
          </Stack>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={release.isPending || !to.trim() || !idType.trim() || !idNumber.trim()}
          onClick={() => release.mutate(undefined, { onSuccess: onClose })}>Release</Button>
      </DialogActions>
    </Dialog>
  )
}

// --- increment 110: void after release (TOR 15.10) and payments made outside FAS (TOR 15.5) ---------------------------

interface ReleasedVoid {
  id: string; checkId: string; checkNo: string; bankAccountCode: string; payee: string; amount: number; dvNo: string; source: string
  returnedOn: string; bankRef: string | null; reason: string; status: string; requestedBy: string; requestedAt: string
  decidedBy: string | null; decidedAt: string | null; decisionReason: string | null; journalNo: string | null
}
interface OutsidePayment {
  id: string; dvId: string; dvNo: string; payee: string; fundCode: string; bankAccountCode: string; method: string; methodLabel: string; bankRef: string
  paidOn: string; amount: number; statementLineId: string | null; statementLine: string | null; note: string | null; status: string
  requestedBy: string; requestedAt: string; decidedBy: string | null; decidedAt: string | null; decisionReason: string | null; journalNo: string | null
  // increment 131: a foreign-currency voucher paid in pesos, and how its statement line was linked
  currencyCode?: string | null; foreignAmount?: number | null; fxRate?: number | null; fxRateReason?: string | null; realizedFx?: number | null
  lineLinked?: string | null; lineLinkedBy?: string | null; lineLinkedAt?: string | null
}
interface Suggestion {
  lineId: string; bankAccountCode: string; bankAccountId: string; txnDate: string; reference: string | null; bankRef: string; description: string | null
  amount: number; candidates: { dvId: string; dvNo: string; dvDate: string; payee: string; netAmount: number; score: number; matchedOn: string[]
    currencyCode?: string | null; foreignNet?: number | null }[]
}
interface PaymentToLink {
  paymentId: string; dvNo: string; payee: string; bankAccountCode: string; method: string; methodLabel: string; bankRef: string; paidOn: string
  amount: number; journalNo: string | null
  lines: { lineId: string; txnDate: string; reference: string | null; bankRef: string; description: string | null; amount: number; referenceMatches: boolean }[]
}
interface UnpaidVoucher { id: string; dvNo: string | null; payeeName: string; netAmount: number; fundCode: string; foreign?: { currency: string; net?: number; rate: number } | null }

const LINKED: Record<string, string> = { REQUEST: 'picked when tagged', AUTO: 'linked automatically when the statement arrived', CONFIRMED: 'linked by' }

/** How a tagged payment's statement line was linked, e.g. "linked automatically when the statement arrived". */
export function linkedText(p: Pick<OutsidePayment, 'statementLine' | 'lineLinked' | 'lineLinkedBy'>): string {
  if (!p.statementLine) return 'Tagged by hand; not yet on a statement'
  const how = p.lineLinked ? LINKED[p.lineLinked] ?? '' : ''
  return `${p.statementLine}${how ? ` (${how}${p.lineLinked === 'CONFIRMED' && p.lineLinkedBy ? ` ${p.lineLinkedBy}` : ''})` : ''}`
}

/** A peso payment of a foreign-currency voucher, e.g. "USD 111.00 at 51.00 · exchange loss ₱111.00". */
export function fxText(p: Pick<OutsidePayment, 'currencyCode' | 'foreignAmount' | 'fxRate' | 'realizedFx'>): string {
  if (!p.currencyCode) return ''
  const base = `${p.currencyCode} ${Number(p.foreignAmount ?? 0).toFixed(2)} at ${p.fxRate}`
  if (p.realizedFx == null) return base
  if (Number(p.realizedFx) === 0) return `${base} · no exchange difference`
  return `${base} · exchange ${Number(p.realizedFx) > 0 ? 'gain' : 'loss'} ${peso(Math.abs(Number(p.realizedFx)))}`
}

const DECISION: Record<string, string> = { PENDING: 'Awaiting the treasurer', APPROVED: 'Approved', REJECTED: 'Not approved', RETURNED: 'Returned', WITHDRAWN: 'Withdrawn' }
const METHODS: [string, string][] = [['ADA', 'ADA (advice to debit account)'], ['AUTO_DEBIT', 'Auto-debit'], ['BANK_DEBIT', 'Bank-initiated debit']]

/** Asks for a released check returned uncashed to be voided (approved by another person); its reversing JEV is generated now. */
export function VoidAfterReleaseDialog({ check, onClose }: { check: { id: string; checkNo: string; payeeName: string; amount: number }; onClose: () => void }) {
  const [source, setSource] = useState('CASHIER')
  const [returnedOn, setReturnedOn] = useState(today())
  const [bankRef, setBankRef] = useState('')
  const [reason, setReason] = useState('')
  const ask = useAction(() => api(`/api/v1/checks/life-cycle/checks/${check.id}/void-after-release`, {
    method: 'POST', body: { source, returnedOn, bankRef: bankRef.trim() || null, reason },
  }), [['checks'], ['check-monitor'], ['released-voids'], ['check-jevs'], ['tasks']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Void released check {check.checkNo}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" sx={{ mb: 2 }}>
          For a check that came back uncashed ({check.payeeName}, {peso(check.amount)}). The reversing Journal Entry Voucher is generated now and posts when
          another person approves: the payable is owed again and the voucher goes back to awaiting payment. The check number stays voided. A check the bank
          has paid cannot be voided.
        </Typography>
        <ErrorAlert error={ask.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField size="small" label="How it came back" value={source} onChange={(e) => setSource(e.target.value)}>
            <MenuItem value="CASHIER">Returned to the cashier</MenuItem>
            <MenuItem value="BANK">Reported by the bank as not negotiated</MenuItem>
          </PickField>
          <TextField size="small" type="date" label="Came back on" value={returnedOn} onChange={(e) => setReturnedOn(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          {source === 'BANK' && <TextField size="small" label="Bank's reference" value={bankRef} onChange={(e) => setBankRef(e.target.value)} required />}
          <TextField size="small" label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} required multiline minRows={2} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" color="error" disabled={!reason.trim() || (source === 'BANK' && !bankRef.trim()) || ask.isPending}
          onClick={() => ask.mutate(undefined, { onSuccess: onClose })}>Void and submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function ReleasedVoidsView() {
  const [timeline, setTimeline] = useState<string | null>(null)
  const list = useQuery({ queryKey: ['released-voids'], queryFn: () => api<ReleasedVoid[]>('/api/v1/checks/life-cycle/released-voids') })
  return (
    <>
      <Typography variant="body2" sx={{ mb: 1 }}>
        Released checks that came back uncashed and were voided (from the check's menu on the Checks tab: "Void after release"). Each is approved by the
        treasurer, never by the person who asked; the approval posts the reversing Journal Entry Voucher, puts the payable back and returns the voucher to
        awaiting payment, lifting its paid tag.
      </Typography>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Checks voided after release">
        <TableHead><TableRow><TableCell>Check</TableCell><TableCell>Bank</TableCell><TableCell>Voucher</TableCell><TableCell>Payee</TableCell>
          <TableCell align="right">Amount</TableCell><TableCell>Came back</TableCell><TableCell>Reason</TableCell><TableCell>Status</TableCell><TableCell>Asked</TableCell>
          <TableCell>Decided</TableCell><TableCell>Journal</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((v) => (
            <TableRow key={v.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{v.checkNo}</TableCell><TableCell>{v.bankAccountCode}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{v.dvNo}</TableCell><TableCell>{v.payee}</TableCell><TableCell align="right">{peso(v.amount)}</TableCell>
              <TableCell>{formatDate(v.returnedOn)}, {v.source === 'BANK' ? `reported by the bank (${v.bankRef ?? ''})` : 'returned to the cashier'}</TableCell>
              <TableCell>{v.reason}</TableCell><TableCell>{DECISION[v.status] ?? v.status}</TableCell>
              <TableCell>{v.requestedBy}, {formatDateTime(v.requestedAt)}</TableCell>
              <TableCell>{v.decidedBy ? `${v.decidedBy}, ${formatDateTime(v.decidedAt)}` : ''}{v.decisionReason ? ` (${v.decisionReason})` : ''}</TableCell>
              <TableCell>{v.journalNo ?? ''}</TableCell>
              <TableCell><Button size="small" onClick={() => setTimeline(v.checkId)}>Timeline</Button></TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={12}>No released check has been voided.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {timeline && <TimelineDialog checkId={timeline} onClose={() => setTimeline(null)} />}
    </>
  )
}

function OutsidePaymentsView() {
  const { can } = useSession()
  const tagger = can('chk:check:release') || can('chk:check:prepare')
  const [bank, setBank] = useState('')
  const [from, setFrom] = useState(today().slice(0, 8) + '01')
  const [to, setTo] = useState(today())
  const [confirming, setConfirming] = useState<{ line: Suggestion; dvId: string } | null>(null)
  const [byHand, setByHand] = useState(false)
  const q = query({ bankAccountId: bank, from, to })
  const suggestions = useQuery({ queryKey: ['outside-suggestions', q], enabled: tagger,
    queryFn: () => api<Suggestion[]>(`/api/v1/checks/life-cycle/outside-payments/suggestions${q}`) })
  const list = useQuery({ queryKey: ['outside-payments'], queryFn: () => api<OutsidePayment[]>('/api/v1/checks/life-cycle/outside-payments') })
  const toLink = useQuery({ queryKey: ['outside-to-link'], queryFn: () => api<PaymentToLink[]>('/api/v1/checks/life-cycle/outside-payments/to-link') })
  const linkWindow = useQuery({ queryKey: ['outside-link-window'], queryFn: () => api<{ days: number; placeholder: boolean }>('/api/v1/checks/life-cycle/outside-payments/link-window') })
  const link = useAction(({ paymentId, lineId }: { paymentId: string; lineId: string }) => api(`/api/v1/checks/life-cycle/outside-payments/${paymentId}/link`,
    { method: 'POST', body: { statementLineId: lineId } }), [['outside-payments'], ['outside-to-link'], ['outside-suggestions']])
  return (
    <>
      <Typography variant="body2" sx={{ mb: 1 }}>
        Vouchers paid outside FAS (ADA, auto-debit, a debit the bank initiated) are tagged paid one at a time: by hand with the bank's reference and date,
        or from a debit line of the bank statement, where FAS suggests the vouchers it may pay. Another person approves; the approval posts the payment
        (payable against cash in bank) and tags the voucher paid.
      </Typography>
      {tagger && (
        <>
          <Typography variant="h6">Bank statement debits to match</Typography>
          <Stack direction="row" sx={{ gap: 2, my: 1, alignItems: 'center', flexWrap: 'wrap' }}>
            <BankPick value={bank} onChange={setBank} />
            <TextField size="small" type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField size="small" type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
            <Button variant="outlined" size="small" onClick={() => setByHand(true)}>Tag a payment by hand</Button>
          </Stack>
          <ErrorAlert error={suggestions.error} />
          <Table size="small" aria-label="Bank statement debits" sx={{ mb: 3 }}>
            <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Bank</TableCell><TableCell>Reference</TableCell><TableCell>Narration</TableCell>
              <TableCell align="right">Debit</TableCell><TableCell>Vouchers it may pay</TableCell></TableRow></TableHead>
            <TableBody>
              {(suggestions.data ?? []).map((l) => (
                <TableRow key={l.lineId}>
                  <TableCell>{formatDate(l.txnDate)}</TableCell><TableCell>{l.bankAccountCode}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{l.reference || l.bankRef}</TableCell>
                  <TableCell>{l.description}</TableCell><TableCell align="right">{peso(l.amount)}</TableCell>
                  <TableCell>
                    {l.candidates.length === 0 && <Typography variant="body2" color="text.secondary">No voucher matches</Typography>}
                    {l.candidates.map((c) => (
                      <Stack key={c.dvId} direction="row" sx={{ gap: 1, alignItems: 'center' }}>
                        <Typography variant="body2"><span style={{ fontFamily: 'monospace' }}>{c.dvNo}</span> · {c.payee} · {c.currencyCode ? `${c.currencyCode} ${c.foreignNet} (about ${peso(c.netAmount)})` : peso(c.netAmount)} (same {c.matchedOn.join(', ')})</Typography>
                        <Button size="small" onClick={() => setConfirming({ line: l, dvId: c.dvId })}>Confirm</Button>
                      </Stack>
                    ))}
                  </TableCell>
                </TableRow>
              ))}
              {suggestions.data?.length === 0 && <TableRow><TableCell colSpan={6}>No unmatched debit on the statements of this period.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
      <Typography variant="h6">Statement lines to link to payments tagged by hand</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
        When a statement arrives, a payment tagged by hand is linked to its debit automatically when exactly one line has its amount, its bank reference
        and a date within {linkWindow.data?.days ?? '…'} days{linkWindow.data?.placeholder ? ' (placeholder until the setting is approved)' : ''}. Otherwise the lines
        that fit are listed here for a person to confirm. Linking matches the line to the payment's journal; nothing is posted again.
      </Typography>
      <ErrorAlert error={toLink.error ?? link.error} />
      <Table size="small" aria-label="Statement lines to link" sx={{ mb: 3 }}>
        <TableHead><TableRow><TableCell>Voucher</TableCell><TableCell>Payee</TableCell><TableCell>Tagged as</TableCell><TableCell>Paid on</TableCell>
          <TableCell align="right">Amount</TableCell><TableCell>Statement lines that fit</TableCell></TableRow></TableHead>
        <TableBody>
          {(toLink.data ?? []).map((p) => (
            <TableRow key={p.paymentId}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{p.dvNo}</TableCell><TableCell>{p.payee}</TableCell>
              <TableCell>{p.methodLabel} · {p.bankAccountCode} · {p.bankRef}</TableCell><TableCell>{formatDate(p.paidOn)}</TableCell>
              <TableCell align="right">{peso(p.amount)}</TableCell>
              <TableCell>
                {p.lines.map((l) => (
                  <Stack key={l.lineId} direction="row" sx={{ gap: 1, alignItems: 'center' }}>
                    <Typography variant="body2">{formatDate(l.txnDate)} · {l.reference || l.bankRef} · {l.description}{l.referenceMatches ? ' (same reference)' : ''}</Typography>
                    {tagger && <Button size="small" disabled={link.isPending} onClick={() => link.mutate({ paymentId: p.paymentId, lineId: l.lineId })}>Link</Button>}
                  </Stack>
                ))}
              </TableCell>
            </TableRow>
          ))}
          {toLink.data?.length === 0 && <TableRow><TableCell colSpan={6}>Every payment tagged by hand is linked, or its statement has not arrived.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Typography variant="h6">Payments tagged</Typography>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Payments made outside FAS">
        <TableHead><TableRow><TableCell>Voucher</TableCell><TableCell>Payee</TableCell><TableCell>How</TableCell><TableCell>Bank reference</TableCell><TableCell>Paid on</TableCell>
          <TableCell align="right">Amount</TableCell><TableCell>From the statement</TableCell><TableCell>Status</TableCell><TableCell>Tagged</TableCell><TableCell>Decided</TableCell>
          <TableCell>Journal</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((p) => (
            <TableRow key={p.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{p.dvNo}</TableCell><TableCell>{p.payee}</TableCell><TableCell>{p.methodLabel}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{p.bankAccountCode} · {p.bankRef}</TableCell><TableCell>{formatDate(p.paidOn)}</TableCell>
              <TableCell align="right">{peso(p.amount)}{p.currencyCode && <Typography variant="caption" sx={{ display: 'block' }}>{fxText(p)}</Typography>}</TableCell>
              <TableCell>{linkedText(p)}</TableCell><TableCell>{DECISION[p.status] ?? p.status}</TableCell>
              <TableCell>{p.requestedBy}, {formatDateTime(p.requestedAt)}</TableCell>
              <TableCell>{p.decidedBy ? `${p.decidedBy}, ${formatDateTime(p.decidedAt)}` : ''}{p.decisionReason ? ` (${p.decisionReason})` : ''}</TableCell>
              <TableCell>{p.journalNo ?? ''}</TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={11}>No payment made outside FAS has been tagged.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {confirming && <OutsidePaymentDialog line={confirming.line} dvId={confirming.dvId} onClose={() => setConfirming(null)} />}
      {byHand && <OutsidePaymentDialog onClose={() => setByHand(false)} />}
    </>
  )
}

function OutsidePaymentDialog({ line, dvId, onClose }: { line?: Suggestion; dvId?: string; onClose: () => void }) {
  const vouchers = useQuery({ queryKey: ['vouchers', 'APPROVED'], queryFn: () => api<UnpaidVoucher[]>('/api/v1/ap/vouchers?status=APPROVED') })
  const [dv, setDv] = useState(dvId ?? '')
  const [bank, setBank] = useState(line?.bankAccountId ?? '')
  const [method, setMethod] = useState(line && /AUTO/i.test(line.description ?? '') ? 'AUTO_DEBIT' : 'ADA')
  const [bankRef, setBankRef] = useState(line ? (line.reference || line.bankRef) : '')
  const [paidOn, setPaidOn] = useState(line?.txnDate ?? today())
  const [note, setNote] = useState('')
  const [fxRate, setFxRate] = useState('')
  const [fxRateReason, setFxRateReason] = useState('')
  const tag = useAction(() => api('/api/v1/checks/life-cycle/outside-payments', {
    method: 'POST', body: { dvId: dv, bankAccountId: bank || null, method, bankRef: bankRef.trim() || null, paidOn, statementLineId: line?.lineId ?? null, note: note.trim() || null,
      fxRate: fxRate.trim() ? Number(fxRate) : null, fxRateReason: fxRateReason.trim() || null },
  }), [['outside-payments'], ['outside-suggestions'], ['outside-to-link'], ['vouchers'], ['paid-tags'], ['tasks']])
  const picked = (vouchers.data ?? []).find((v) => v.id === dv)
  const foreign = picked?.foreign ?? null
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{line ? `Confirm the voucher paid by the debit of ${formatDate(line.txnDate)}` : 'Tag a payment made outside FAS'}</DialogTitle>
      <DialogContent>
        {line && <Alert severity="info" sx={{ mb: 2 }}>{line.bankAccountCode}: {line.description} · {peso(line.amount)}</Alert>}
        <ErrorAlert error={vouchers.error ?? tag.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField size="small" label="Voucher paid" value={dv} onChange={(e) => setDv(e.target.value)} disabled={!!dvId}>
            {(vouchers.data ?? []).map((v) => <MenuItem key={v.id} value={v.id}>{v.dvNo} · {v.payeeName} · {peso(v.netAmount)}</MenuItem>)}
          </PickField>
          {!line && <BankPick value={bank} onChange={setBank} any={false} />}
          <PickField size="small" label="How it was paid" value={method} onChange={(e) => setMethod(e.target.value)}>
            {METHODS.map(([k, label]) => <MenuItem key={k} value={k}>{label}</MenuItem>)}
          </PickField>
          <TextField size="small" label="Bank's reference (ADA or debit advice number)" value={bankRef} onChange={(e) => setBankRef(e.target.value)} required />
          <TextField size="small" type="date" label="Paid on" value={paidOn} onChange={(e) => setPaidOn(e.target.value)} disabled={!!line}
            slotProps={{ inputLabel: { shrink: true } }} />
          <TextField size="small" label="Note" value={note} onChange={(e) => setNote(e.target.value)} />
          {foreign && (
            <>
              <Alert severity="info">
                Payable in {foreign.currency}{foreign.net != null ? ` ${foreign.net}` : ''}. The pesos are taken at the day's approved rate, or at the bank's rate
                given here{line ? ' (left blank, the rate the statement debit implies)' : ''}; the approval clears the payable at its booked amount and posts the
                realized exchange gain or loss.
              </Alert>
              <TextField size="small" label={`Bank's rate (pesos per 1 ${foreign.currency}), optional`} value={fxRate} onChange={(e) => setFxRate(e.target.value)}
                inputMode="decimal" />
              {fxRate.trim() && <TextField size="small" label="Where the bank's rate comes from" value={fxRateReason} onChange={(e) => setFxRateReason(e.target.value)} required />}
            </>
          )}
          {picked && !foreign && <Typography variant="body2">The approval posts {peso(picked.netAmount)}: the payable of {picked.payeeName} against the bank account.</Typography>}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!dv || (!line && !bank) || !bankRef.trim() || (!!fxRate.trim() && !fxRateReason.trim()) || tag.isPending}
          onClick={() => tag.mutate(undefined, { onSuccess: onClose })}>Tag paid and submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}
