import {
  Alert,
  Button,
  Checkbox,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  FormGroup,
  MenuItem,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'
import { useMutation, useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api, downloadPost } from '../api/client'
import type { BankAccount } from '../api/types'
import { ErrorAlert, ReasonDialog, formatDate, formatDateTime, today, useAction } from '../app/components'
import { useFundNames } from '../app/names'
import { useSession } from '../app/session'
import { PickField } from '../app/PickField'
import { peso } from './JournalsPage'

// --- shapes returned by /api/v1/bank-reconciliation (TOR 18.1–18.4) ---

export interface DailyRun {
  id: string; runDate: string; runKind: string; runBy: string; runAt: string; accountCount: number; outstandingCount: number
  outstandingTotal: number; differenceCount: number; current: boolean; reviewedBy: string | null; reviewedAt: string | null; reviewNote: string | null
}
export interface AccountDay {
  bankAccountId: string; bankAccountCode: string; bankName: string; fundCode: string; currency: string; issuedCount: number; issuedAmount: number
  releasedCount: number; releasedAmount: number; clearedCount: number; clearedAmount: number; outstandingCount: number; outstandingAmount: number
  inTransitAmount: number; statementLines: number; unmatchedLines: number; statementBalance: number | null; statementDate: string | null
  bookBalance: number; adjustedBank: number | null; adjustedBook: number; difference: number | null; expectedFile: boolean; status: string
}
export interface FundTotal {
  fundCode: string; currency: string; accounts: number; notReconciled: number; issuedCount: number; issuedAmount: number; releasedCount: number
  releasedAmount: number; clearedCount: number; clearedAmount: number; outstandingCount: number; outstandingAmount: number
}
interface RunDetail { run: DailyRun; accounts: AccountDay[]; funds: FundTotal[] }
interface OutstandingItem { bankAccountCode: string; fundCode: string; currency: string; checkNo: string; checkDate: string; payeeName: string; amount: number; checkStatus: string; daysOutstanding: number }
export interface ScheduleView {
  id: string; bankAccountId: string; bankAccountCode: string; bankName: string; fundCode: string; fileKind: string; frequency: string
  weekdays: string[]; dayOfMonth: number | null; graceDays: number; effectiveFrom: string; active: boolean; status: string; reason: string
  proposedBy: string; proposedAt: string; decidedBy: string | null; decidedAt: string | null; decisionReason: string | null; description: string
}
interface LateFile { bankAccountId: string; bankAccountCode: string; fileKind: string; expectedFor: string; latestOnHand: string | null }
interface InvestmentLine { id: string; statementDate: string; bankRef: string; holdingReference: string; instrument: string | null; principal: number; accruedInterest: number; interestPaid: number; annualRate: number | null; maturesOn: string | null; status: string; note: string | null }
interface Comparison { bankAccountCode: string; statementDate: string | null; lines: InvestmentLine[]; unreported: { investmentId: string; reference: string; issuer: string; kind: string; faceValue: number; maturesOn: string }[]; agree: number; differ: number; notOnFile: number }
interface FormatInUse { source: string; format: { name: string; delimiter: string; dateFormat: string; header: boolean | null; columns: { field: string; title: string }[] }; fields: Record<string, string> }

export const DAY_STATUS: Record<string, { label: string; color: 'success' | 'error' | 'warning' | 'default' }> = {
  RECONCILED: { label: 'Reconciled', color: 'success' },
  DIFFERENCE: { label: 'Difference', color: 'error' },
  NO_STATEMENT: { label: 'No statement on file', color: 'default' },
  AWAITING_FILE: { label: "Bank's file awaited", color: 'warning' },
  STATEMENT_LATE: { label: "Bank's file late", color: 'error' },
}
const COMPARE_STATUS: Record<string, { label: string; color: 'success' | 'error' | 'warning' }> = {
  AGREES: { label: 'Agrees', color: 'success' },
  DIFFERS: { label: 'Differs', color: 'error' },
  NOT_ON_FILE: { label: 'Not on file', color: 'warning' },
}
export const FILE_KIND: Record<string, string> = { BANK_STATEMENT: 'Bank statement', INVESTMENT_STATEMENT: 'Investment statement' }
const SCHEDULE_STATUS: Record<string, { label: string; color: 'success' | 'warning' | 'error' }> = {
  APPROVED: { label: 'Approved', color: 'success' }, PENDING: { label: 'Waiting for approval', color: 'warning' }, REJECTED: { label: 'Disapproved', color: 'error' },
}
const WEEKDAYS = [['MON', 'Monday'], ['TUE', 'Tuesday'], ['WED', 'Wednesday'], ['THU', 'Thursday'], ['FRI', 'Friday'], ['SAT', 'Saturday'], ['SUN', 'Sunday']] as const

function money(n: number | null | undefined, currency = 'PHP') {
  if (n === null || n === undefined) return ''
  return currency === 'PHP' ? peso(n) : `${currency} ${n.toLocaleString('en-PH', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`
}


/** TOR 18.1, 18.4: the daily reconciliation over every account, its outstanding checks list and its review. */
export function DailyReconciliationTab() {
  const { can } = useSession()
  const fundName = useFundNames()
  const [day, setDay] = useState(today())
  const [fund, setFund] = useState('')
  const [open, setOpen] = useState<string | null>(null)
  const runs = useQuery({ queryKey: ['daily-runs'], queryFn: () => api<DailyRun[]>(`/api/v1/bank-reconciliation/daily-runs`) })
  const run = useAction(() => api<DailyRun>(`/api/v1/bank-reconciliation/daily-runs`, { method: 'POST', body: { date: day } }), [['daily-runs']])
  const selected = open ?? runs.data?.[0]?.id ?? null
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        Every night after midnight FAS reconciles the day just ended over every bank account: checks issued, released to payees and cleared by
        the uploaded statements, the outstanding checks at the end of the day, and the statement balance against the books. Run a day again
        after a late statement is loaded; the latest run of a day is the one that counts.
      </Typography>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
        <TextField type="date" label="Day" value={day} onChange={(e) => setDay(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        {can('brec:recon:match') && <Button variant="contained" disabled={run.isPending} onClick={() => run.mutate(undefined, { onSuccess: (r) => setOpen(r.id) })}>Run the daily reconciliation</Button>}
        <PickField label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 200 }}>
          <MenuItem value="">All funds</MenuItem>
          {['OPERATING', 'PRIZE', 'CHARITY'].map((f) => <MenuItem key={f} value={f}>{fundName(f)}</MenuItem>)}
        </PickField>
      </Stack>
      <ErrorAlert error={runs.error ?? run.error} />
      <Table size="small" aria-label="Daily reconciliations" sx={{ mb: 3 }}>
        <TableHead><TableRow><TableCell>Day</TableCell><TableCell>Run by</TableCell><TableCell>Run at</TableCell><TableCell align="right">Accounts</TableCell><TableCell align="right">Not reconciled</TableCell><TableCell align="right">Outstanding checks</TableCell><TableCell>Reviewed</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(runs.data ?? []).map((r) => (
            <TableRow key={r.id} hover selected={r.id === selected}>
              <TableCell>{formatDate(r.runDate)}</TableCell><TableCell>{r.runBy}</TableCell><TableCell>{formatDateTime(r.runAt)}</TableCell>
              <TableCell align="right">{r.accountCount}</TableCell>
              <TableCell align="right" sx={{ color: r.differenceCount ? 'error.main' : undefined }}>{r.differenceCount}</TableCell>
              <TableCell align="right">{r.outstandingCount} · {peso(r.outstandingTotal)}</TableCell>
              <TableCell>{r.reviewedBy ? <Chip size="small" color="success" label={`By ${r.reviewedBy}`} /> : <Chip size="small" color="warning" label="Not yet" />}</TableCell>
              <TableCell align="right"><Button size="small" onClick={() => setOpen(r.id)}>View</Button></TableCell>
            </TableRow>
          ))}
          {runs.data?.length === 0 && <TableRow><TableCell colSpan={8}>No daily reconciliation in the last month yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {selected && <RunDetailView id={selected} fund={fund} />}
    </>
  )
}

function RunDetailView({ id, fund }: { id: string; fund: string }) {
  const { can } = useSession()
  const fundName = useFundNames()
  const detail = useQuery({ queryKey: ['daily-run', id, fund], queryFn: () => api<RunDetail>(`/api/v1/bank-reconciliation/daily-runs/${id}${fund ? `?fund=${fund}` : ''}`) })
  const [reviewing, setReviewing] = useState(false)
  const [listFor, setListFor] = useState<AccountDay | null>(null)
  const review = useAction((note: string) => api(`/api/v1/bank-reconciliation/daily-runs/${id}/review`, { method: 'POST', body: { note: note || null } }), [['daily-runs'], ['daily-run']])
  const download = useMutation({ mutationFn: (bankAccountId: string | null) => downloadPost(`/api/v1/bank-reconciliation/daily-runs/${id}/outstanding/download`, { bankAccountId }, 'outstanding-checks.csv') })
  const d = detail.data
  if (!d) return <ErrorAlert error={detail.error} />
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, alignItems: 'center', mb: 1, flexWrap: 'wrap' }}>
        <Typography variant="subtitle1">Daily reconciliation of {formatDate(d.run.runDate)}</Typography>
        {!d.run.current && <Chip size="small" label="Replaced by a later run" />}
        <Button size="small" onClick={() => download.mutate(null)}>Download outstanding checks (all accounts)</Button>
        {d.run.current && !d.run.reviewedAt && can('brec:recon:review') && <Button size="small" variant="contained" onClick={() => setReviewing(true)}>Mark reviewed</Button>}
      </Stack>
      {d.run.reviewNote && <Alert severity="info" sx={{ mb: 2 }}>Reviewed by {d.run.reviewedBy}: {d.run.reviewNote}</Alert>}
      <ErrorAlert error={download.error} />
      <Typography variant="subtitle2">By fund</Typography>
      <Table size="small" aria-label="Totals by fund" sx={{ mb: 2 }}>
        <TableHead><TableRow><TableCell>Fund</TableCell><TableCell align="right">Accounts</TableCell><TableCell align="right">Not reconciled</TableCell><TableCell align="right">Checks issued</TableCell><TableCell align="right">Checks disbursed</TableCell><TableCell align="right">Checks cleared</TableCell><TableCell align="right">Outstanding</TableCell></TableRow></TableHead>
        <TableBody>
          {d.funds.map((f) => (
            <TableRow key={f.fundCode + f.currency}>
              <TableCell>{fundName(f.fundCode)}{f.currency !== 'PHP' ? ` (${f.currency})` : ''}</TableCell><TableCell align="right">{f.accounts}</TableCell>
              <TableCell align="right" sx={{ color: f.notReconciled ? 'error.main' : undefined }}>{f.notReconciled}</TableCell>
              <TableCell align="right">{f.issuedCount} · {money(f.issuedAmount, f.currency)}</TableCell>
              <TableCell align="right">{f.releasedCount} · {money(f.releasedAmount, f.currency)}</TableCell>
              <TableCell align="right">{f.clearedCount} · {money(f.clearedAmount, f.currency)}</TableCell>
              <TableCell align="right">{f.outstandingCount} · {money(f.outstandingAmount, f.currency)}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      <Typography variant="subtitle2">By bank account</Typography>
      <Table size="small" aria-label="Daily reconciliation by account">
        <TableHead><TableRow><TableCell>Account</TableCell><TableCell>Fund</TableCell><TableCell align="right">Issued</TableCell><TableCell align="right">Disbursed</TableCell><TableCell align="right">Cleared</TableCell><TableCell align="right">Outstanding</TableCell><TableCell align="right">Per bank</TableCell><TableCell align="right">Per books</TableCell><TableCell align="right">Difference</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {d.accounts.map((a) => {
            const s = DAY_STATUS[a.status] ?? { label: a.status, color: 'default' as const }
            return (
              <TableRow key={a.bankAccountId}>
                <TableCell>{a.bankAccountCode}<Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{a.bankName}</Typography></TableCell>
                <TableCell>{fundName(a.fundCode)}</TableCell>
                <TableCell align="right">{a.issuedCount} · {money(a.issuedAmount, a.currency)}</TableCell>
                <TableCell align="right">{a.releasedCount} · {money(a.releasedAmount, a.currency)}</TableCell>
                <TableCell align="right">{a.clearedCount} · {money(a.clearedAmount, a.currency)}</TableCell>
                <TableCell align="right">{a.outstandingCount} · {money(a.outstandingAmount, a.currency)}</TableCell>
                <TableCell align="right">{a.statementBalance === null ? '—' : money(a.statementBalance, a.currency)}{a.statementDate && <Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">as of {formatDate(a.statementDate)}</Typography>}</TableCell>
                <TableCell align="right">{money(a.bookBalance, a.currency)}</TableCell>
                <TableCell align="right" sx={{ color: a.difference ? 'error.main' : undefined }}>{a.difference === null ? '' : money(a.difference, a.currency)}</TableCell>
                <TableCell><Chip size="small" color={s.color} label={s.label} /></TableCell>
                <TableCell align="right">{a.outstandingCount > 0 && <Button size="small" onClick={() => setListFor(a)}>Outstanding list</Button>}</TableCell>
              </TableRow>
            )
          })}
          {d.accounts.length === 0 && <TableRow><TableCell colSpan={11}>No account of this fund.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {listFor && <OutstandingDialog runId={id} account={listFor} onDownload={() => download.mutate(listFor.bankAccountId)} onClose={() => setListFor(null)} />}
      <ReasonDialog open={reviewing} title={`Mark the reconciliation of ${formatDate(d.run.runDate)} reviewed?`} confirmLabel="Mark reviewed"
        reasonRequired={d.run.differenceCount > 0} busy={review.isPending} error={review.error}
        description={d.run.differenceCount > 0 ? `${d.run.differenceCount} account(s) are not reconciled: say what is being done about them.` : 'Every account reconciles.'}
        onConfirm={(note) => review.mutate(note, { onSuccess: () => setReviewing(false) })} onClose={() => { setReviewing(false); review.reset() }} />
    </>
  )
}

function OutstandingDialog({ runId, account, onDownload, onClose }: { runId: string; account: AccountDay; onDownload: () => void; onClose: () => void }) {
  const items = useQuery({ queryKey: ['daily-outstanding', runId, account.bankAccountId], queryFn: () => api<OutstandingItem[]>(`/api/v1/bank-reconciliation/daily-runs/${runId}/outstanding?bankAccountId=${account.bankAccountId}`) })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Outstanding checks of {account.bankAccountCode}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={items.error} />
        <Table size="small" aria-label="Outstanding checks">
          <TableHead><TableRow><TableCell>Check no.</TableCell><TableCell>Date</TableCell><TableCell>Payee</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Days outstanding</TableCell></TableRow></TableHead>
          <TableBody>
            {(items.data ?? []).map((i) => (
              <TableRow key={i.checkNo}><TableCell sx={{ fontFamily: 'monospace' }}>{i.checkNo}</TableCell><TableCell>{formatDate(i.checkDate)}</TableCell><TableCell>{i.payeeName}</TableCell><TableCell align="right">{money(i.amount, i.currency)}</TableCell><TableCell align="right">{i.daysOutstanding}</TableCell></TableRow>
            ))}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions><Button onClick={onDownload}>Download</Button><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

/** TOR 18.2: the bank's report of the placements held, compared with the investments on file. */
export function InvestmentStatementsTab({ bankId, asOf }: { bankId: string; asOf: string }) {
  const c = useQuery({ queryKey: ['investment-statement', bankId, asOf], enabled: !!bankId, queryFn: () => api<Comparison>(`/api/v1/bank-reconciliation/investment-statements?bankAccountId=${bankId}&asOf=${asOf}`) })
  if (!bankId) return <Typography variant="body2" color="text.secondary">Choose the bank account the placements are held through.</Typography>
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        Investment statements are uploaded under Imports (Investment account statement) and loaded only after a checker approves them. Each
        placement the bank reports is compared with the investment on file: principal against face value, rate and maturity.
      </Typography>
      <ErrorAlert error={c.error} />
      {c.data && !c.data.statementDate && <Alert severity="info" sx={{ mb: 2 }}>No investment statement of this account on or before {formatDate(asOf)}.</Alert>}
      {c.data?.statementDate && (
        <>
          <Stack direction="row" sx={{ gap: 1, mb: 1, alignItems: 'center' }}>
            <Typography variant="subtitle2">Statement as of {formatDate(c.data.statementDate)}</Typography>
            <Chip size="small" color="success" label={`${c.data.agree} agree`} />
            {c.data.differ > 0 && <Chip size="small" color="error" label={`${c.data.differ} differ`} />}
            {c.data.notOnFile > 0 && <Chip size="small" color="warning" label={`${c.data.notOnFile} not on file`} />}
          </Stack>
          <Table size="small" aria-label="Investment statement">
            <TableHead><TableRow><TableCell>Placement</TableCell><TableCell>Instrument</TableCell><TableCell align="right">Principal</TableCell><TableCell align="right">Accrued interest</TableCell><TableCell align="right">Rate</TableCell><TableCell>Matures</TableCell><TableCell>Comparison</TableCell></TableRow></TableHead>
            <TableBody>
              {c.data.lines.map((l) => {
                const s = COMPARE_STATUS[l.status] ?? { label: l.status, color: 'warning' as const }
                return (
                  <TableRow key={l.id}>
                    <TableCell sx={{ fontFamily: 'monospace' }}>{l.holdingReference}</TableCell><TableCell>{l.instrument}</TableCell>
                    <TableCell align="right">{peso(l.principal)}</TableCell><TableCell align="right">{peso(l.accruedInterest)}</TableCell>
                    <TableCell align="right">{l.annualRate === null ? '' : `${l.annualRate}%`}</TableCell><TableCell>{formatDate(l.maturesOn)}</TableCell>
                    <TableCell><Chip size="small" color={s.color} label={s.label} />{l.note && <Typography variant="caption" sx={{ display: 'block' }}>{l.note}</Typography>}</TableCell>
                  </TableRow>
                )
              })}
            </TableBody>
          </Table>
        </>
      )}
      {c.data && c.data.unreported.length > 0 && (
        <>
          <Typography variant="subtitle2" sx={{ mt: 2 }}>On file but not reported by the bank</Typography>
          <Table size="small" aria-label="Placements not reported">
            <TableBody>
              {c.data.unreported.map((u) => (
                <TableRow key={u.investmentId}><TableCell sx={{ fontFamily: 'monospace' }}>{u.reference}</TableCell><TableCell>{u.issuer}</TableCell><TableCell align="right">{peso(u.faceValue)}</TableCell><TableCell>matures {formatDate(u.maturesOn)}</TableCell></TableRow>
              ))}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}

/** TOR 18.2: when each bank sends its files, and which are late. */
export function SchedulesTab({ banks }: { banks: BankAccount[] }) {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['brec-schedules'], queryFn: () => api<ScheduleView[]>(`/api/v1/bank-reconciliation/schedules`) })
  const late = useQuery({ queryKey: ['brec-late'], queryFn: () => api<LateFile[]>(`/api/v1/bank-reconciliation/schedules/late`) })
  const [proposing, setProposing] = useState(false)
  const [deciding, setDeciding] = useState<{ s: ScheduleView; approve: boolean } | null>(null)
  const decide = useAction((reason: string) => api(`/api/v1/bank-reconciliation/schedules/${deciding!.s.id}/decision`, { method: 'POST', body: { approve: deciding!.approve, reason: reason || null } }),
    [['brec-schedules'], ['brec-late']])
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center' }}>
        <Typography variant="body2" color="text.secondary" sx={{ flex: 1 }}>
          When each bank sends its statement files: every working day, on chosen weekdays, or monthly. A file not received by the end of the
          grace period is flagged in the daily reconciliation and as an alert. One person proposes a schedule and another approves it.
        </Typography>
        {can('brec:recon:match') && <Button variant="contained" onClick={() => setProposing(true)}>Propose a schedule</Button>}
      </Stack>
      <ErrorAlert error={list.error ?? late.error} />
      {(late.data ?? []).length > 0 && (
        <Alert severity="warning" sx={{ mb: 2 }}>
          {late.data!.map((l) => <div key={l.bankAccountCode + l.fileKind}>{l.bankAccountCode}: the {FILE_KIND[l.fileKind]?.toLowerCase()} of {formatDate(l.expectedFor)} has not been received{l.latestOnHand ? ` (latest on hand: ${formatDate(l.latestOnHand)})` : ''}.</div>)}
        </Alert>
      )}
      <Table size="small" aria-label="Statement schedules">
        <TableHead><TableRow><TableCell>Account</TableCell><TableCell>File</TableCell><TableCell>Schedule</TableCell><TableCell>From</TableCell><TableCell>Status</TableCell><TableCell>Proposed by</TableCell><TableCell>Approved by</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((s) => {
            const st = SCHEDULE_STATUS[s.status] ?? { label: s.status, color: 'warning' as const }
            return (
              <TableRow key={s.id}>
                <TableCell>{s.bankAccountCode}<Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{s.bankName}</Typography></TableCell>
                <TableCell>{FILE_KIND[s.fileKind] ?? s.fileKind}</TableCell>
                <TableCell>{s.description}<Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{s.reason}</Typography></TableCell>
                <TableCell>{formatDate(s.effectiveFrom)}</TableCell>
                <TableCell><Chip size="small" color={st.color} label={st.label} /></TableCell>
                <TableCell>{s.proposedBy}</TableCell><TableCell>{s.decidedBy ?? ''}</TableCell>
                <TableCell align="right">
                  {s.status === 'PENDING' && can('brec:recon:review') && <>
                    <Button size="small" onClick={() => setDeciding({ s, approve: true })}>Approve</Button>
                    <Button size="small" color="error" onClick={() => setDeciding({ s, approve: false })}>Disapprove</Button>
                  </>}
                </TableCell>
              </TableRow>
            )
          })}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={8}>No schedule yet: no file is expected, so none is flagged as late.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {proposing && <ProposeSchedule banks={banks} onClose={() => setProposing(false)} />}
      <ReasonDialog open={!!deciding} title={deciding?.approve ? 'Approve this schedule?' : 'Disapprove this schedule?'} confirmLabel={deciding?.approve ? 'Approve' : 'Disapprove'}
        danger={!deciding?.approve} reasonRequired={!deciding?.approve} busy={decide.isPending} error={decide.error}
        description={deciding ? `${deciding.s.bankAccountCode}, ${FILE_KIND[deciding.s.fileKind]?.toLowerCase()}: ${deciding.s.description}.` : undefined}
        onConfirm={(r) => decide.mutate(r, { onSuccess: () => setDeciding(null) })} onClose={() => { setDeciding(null); decide.reset() }} />
    </>
  )
}

function ProposeSchedule({ banks, onClose }: { banks: BankAccount[]; onClose: () => void }) {
  const [bankId, setBankId] = useState('')
  const [kind, setKind] = useState('BANK_STATEMENT')
  const [frequency, setFrequency] = useState('DAILY')
  const [days, setDays] = useState<string[]>([])
  const [dom, setDom] = useState('31')
  const [grace, setGrace] = useState('1')
  const [from, setFrom] = useState(today())
  const [reason, setReason] = useState('')
  const propose = useAction(() => api(`/api/v1/bank-reconciliation/schedules`, { method: 'POST', body: {
    bankAccountId: bankId, fileKind: kind, frequency, weekdays: frequency === 'WEEKLY' ? days : null, dayOfMonth: frequency === 'MONTHLY' ? Number(dom) : null,
    graceDays: Number(grace), effectiveFrom: from, active: true, reason,
  } }), [['brec-schedules']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Propose a statement schedule</DialogTitle>
      <DialogContent>
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField label="Bank account" value={bankId} onChange={(e) => setBankId(e.target.value)}>
            {banks.map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName}</MenuItem>)}
          </PickField>
          <TextField select label="File" value={kind} onChange={(e) => setKind(e.target.value)}>
            {Object.entries(FILE_KIND).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
          </TextField>
          <TextField select label="How often" value={frequency} onChange={(e) => setFrequency(e.target.value)}>
            <MenuItem value="DAILY">Every working day</MenuItem><MenuItem value="WEEKLY">On chosen weekdays</MenuItem><MenuItem value="MONTHLY">Monthly on a day</MenuItem>
          </TextField>
          {frequency === 'WEEKLY' && (
            <FormGroup row>
              {WEEKDAYS.map(([k, v]) => <FormControlLabel key={k} label={v} control={<Checkbox checked={days.includes(k)} onChange={(e) => setDays(e.target.checked ? [...days, k] : days.filter((x) => x !== k))} />} />)}
            </FormGroup>
          )}
          {frequency === 'MONTHLY' && <TextField type="number" label="Day of the month" value={dom} onChange={(e) => setDom(e.target.value)} helperText="A shorter month uses its last day" />}
          <TextField type="number" label="Grace (working days)" value={grace} onChange={(e) => setGrace(e.target.value)} helperText="The file is late after this many working days" />
          <TextField type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} required multiline minRows={2} slotProps={{ htmlInput: { maxLength: 1000 } }} />
          {propose.data !== undefined && <Alert severity="success">The schedule is waiting for approval by someone else.</Alert>}
          <ErrorAlert error={propose.error} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>{propose.data !== undefined ? 'Close' : 'Cancel'}</Button>
        {propose.data === undefined && <Button variant="contained" disabled={propose.isPending || !bankId || !reason.trim() || (frequency === 'WEEKLY' && days.length === 0)} onClick={() => propose.mutate(undefined)}>Propose</Button>}
      </DialogActions>
    </Dialog>
  )
}

/** TOR 18.3: bank transactions of several accounts in PCSO's format. */
export function DownloadTab({ banks }: { banks: BankAccount[] }) {
  const fundName = useFundNames()
  const format = useQuery({ queryKey: ['brec-download-format'], queryFn: () => api<FormatInUse>(`/api/v1/bank-reconciliation/transactions/format`) })
  const [chosen, setChosen] = useState<string[]>([])
  const [from, setFrom] = useState(today().slice(0, 8) + '01')
  const [to, setTo] = useState(today())
  const download = useMutation({ mutationFn: () => downloadPost(`/api/v1/bank-reconciliation/transactions/download`, { bankAccountIds: chosen, from, to }, 'bank-transactions.csv') })
  const f = format.data
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        Downloads the uploaded bank transactions of the accounts chosen, one file, in PCSO's required format. Account numbers appear as their
        last four digits only. Each download is recorded in the audit trail.
      </Typography>
      <ErrorAlert error={format.error ?? download.error} />
      {f && (
        <Alert severity={f.source === 'APPROVED' ? 'info' : 'warning'} sx={{ mb: 2 }}>
          {f.source === 'APPROVED' ? `Format in use: ${f.format.name}.` : "PCSO's format is not approved yet; the built-in FAS layout is used. Propose it under Administration > Settings (Download format of bank transactions)."}
          {' '}Columns: {f.format.columns.map((c) => c.title).join(', ')}.
        </Alert>
      )}
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <TextField type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <Button onClick={() => setChosen(chosen.length === banks.length ? [] : banks.map((b) => b.id))}>{chosen.length === banks.length ? 'Clear all' : 'Choose all accounts'}</Button>
        <Button variant="contained" disabled={chosen.length === 0 || download.isPending} onClick={() => download.mutate()}>Download {chosen.length || ''} account{chosen.length === 1 ? '' : 's'}</Button>
      </Stack>
      <FormGroup aria-label="Bank accounts to download">
        {banks.map((b) => (
          <FormControlLabel key={b.id} label={`${b.code} · ${b.bankName} (${fundName(b.fundCode)})`}
            control={<Checkbox checked={chosen.includes(b.id)} onChange={(e) => setChosen(e.target.checked ? [...chosen, b.id] : chosen.filter((x) => x !== b.id))} />} />
        ))}
      </FormGroup>
    </>
  )
}
