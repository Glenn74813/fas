import {
  Alert,
  Button,
  Checkbox,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  MenuItem,
  Stack,
  Tab,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  Tabs,
  TextField,
  Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { BankAccount, CashPosition, Check, CheckBooklet, Voucher } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, readableCode, today, useAction } from '../app/components'
import { CoaReports } from '../app/PrintDocument'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { CashDisbursementReports, TreasuryReportsTab } from './TreasuryReports'

const STATUS_COLOR: Record<string, 'default' | 'info' | 'success' | 'warning' | 'error'> = {
  PREPARED: 'default', PARTLY_SIGNED: 'info', AVAILABLE: 'success', RELEASED: 'success', CANCEL_PENDING: 'warning',
  CANCELLED: 'default', STALE_PENDING: 'warning', STALE: 'error',
}

/** The next actions a user may take on a check, given its state and their permissions. */
export function checkActions(c: Pick<Check, 'status' | 'signed1' | 'signed2' | 'preparedByMe'>, can: (p: string) => boolean): string[] {
  const out: string[] = []
  const signable = c.status === 'PREPARED' || c.status === 'PARTLY_SIGNED'
  if (signable && !c.signed1 && !c.preparedByMe && can('chk:check:sign1')) out.push('sign1')
  if (signable && !c.signed2 && !c.preparedByMe && can('chk:check:sign2')) out.push('sign2')
  if (c.status === 'AVAILABLE' && can('chk:check:release')) out.push('release')
  if ((signable || c.status === 'AVAILABLE') && can('chk:check:prepare')) out.push('cancel')
  if (c.status === 'RELEASED' && can('chk:check:prepare')) out.push('stale', 'lost')
  if (c.status === 'STALE' && can('chk:check:prepare')) out.push('replacement')
  return out
}

export function ChecksPage() {
  const { can } = useSession()
  const [params, setParams] = useSearchParams()
  const tab = params.get('tab') ?? 'checks'
  return (
    <>
      <PageHeader title="Checks"
        subtitle="Checks for approved vouchers (or payment in cash by the disbursing officer). A check is never issued without sufficient funds. It needs a countersignature and the principal signature, by two people other than the preparer, before it is released." />
      <Tabs value={tab} onChange={(_, v) => setParams({ tab: v })} sx={{ mb: 2 }}>
        <Tab value="checks" label="Checks" />
        <Tab value="prepare" label="To prepare" />
        <Tab value="position" label="Cash position and booklets" />
        <Tab value="reports" label="Reports" />
      </Tabs>
      {tab === 'checks' && <CheckList />}
      {tab === 'prepare' && <ToPrepare />}
      {tab === 'position' && <Position />}
      {tab === 'reports' && (
        <>
          <CheckForms />
          <TreasuryReportsTab />
          {/* the disbursing officer's cash reports, also on Petty cash for custodians */}
          {can('cash:report:read') && <CashDisbursementReports />}
        </>
      )}
    </>
  )
}

function CheckList() {
  const { can } = useSession()
  const [status, setStatus] = useState('')
  const list = useQuery({ queryKey: ['checks', status], queryFn: () => api<Check[]>(`/api/v1/checks${status ? `?status=${status}` : ''}`) })
  const [releasing, setReleasing] = useState<Check | null>(null)
  const [reasonFor, setReasonFor] = useState<{ check: Check; kind: 'cancel' | 'stale' | 'lost' | 'replacement' } | null>(null)
  const keys = [['checks'], ['vouchers']]
  const sign = useAction(({ id, level }: { id: string; level: number }) => api(`/api/v1/checks/${id}/sign/${level}`, { method: 'POST' }), keys)
  const withReason = useAction((reason: string) => api(`/api/v1/checks/${reasonFor!.check.id}/${reasonFor!.kind}`, { method: 'POST', body: { reason } }), keys)
  return (
    <>
      <TextField select size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 180, mb: 2 }}>
        <MenuItem value="">Any</MenuItem>
        {Object.keys(STATUS_COLOR).map((s) => <MenuItem key={s} value={s}>{readableCode(s)}</MenuItem>)}
      </TextField>
      <ErrorAlert error={list.error ?? sign.error} />
      <Table size="small" aria-label="Checks">
        <TableHead><TableRow><TableCell>Check</TableCell><TableCell>Bank</TableCell><TableCell>Date</TableCell><TableCell>Voucher</TableCell><TableCell>Payee</TableCell><TableCell align="right">Amount</TableCell><TableCell>Signatures</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((c) => (
            <TableRow key={c.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{c.checkNo}</TableCell><TableCell>{c.bankAccountCode}</TableCell><TableCell>{formatDate(c.checkDate)}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{c.dvNo}</TableCell><TableCell>{c.payeeName}</TableCell><TableCell align="right">{peso(c.amount)}</TableCell>
              <TableCell>{c.signed1 ? '✓' : '—'} / {c.signed2 ? '✓' : '—'}</TableCell>
              <TableCell><Chip size="small" color={STATUS_COLOR[c.status] ?? 'default'} label={readableCode(c.status)} />
                {c.releasedTo && <div style={{ fontSize: 12, opacity: 0.7 }}>to {c.releasedTo}</div>}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                {checkActions(c, can).map((a) => {
                  switch (a) {
                    case 'sign1': return <Button key={a} size="small" onClick={() => sign.mutate({ id: c.id, level: 1 })}>Countersign</Button>
                    case 'sign2': return <Button key={a} size="small" onClick={() => sign.mutate({ id: c.id, level: 2 })}>Sign (principal)</Button>
                    case 'release': return <Button key={a} size="small" variant="contained" onClick={() => setReleasing(c)}>Release</Button>
                    case 'cancel': return <Button key={a} size="small" color="error" onClick={() => setReasonFor({ check: c, kind: 'cancel' })}>Cancel</Button>
                    case 'lost': return <Button key={a} size="small" color="warning" onClick={() => setReasonFor({ check: c, kind: 'lost' })}>Report lost</Button>
                    case 'replacement': return <Button key={a} size="small" onClick={() => setReasonFor({ check: c, kind: 'replacement' })}>Issue replacement</Button>
                    default: return <Button key={a} size="small" color="warning" onClick={() => setReasonFor({ check: c, kind: 'stale' })}>Tag stale</Button>
                  }
                })}
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={9}>No checks.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {releasing && <ReleaseDialog check={releasing} onClose={() => setReleasing(null)} />}
      {reasonFor && (
        <ReasonDialog open title={`${{ cancel: 'Cancel', stale: 'Tag stale', lost: 'Report lost', replacement: 'Replace' }[reasonFor.kind]}: check ${reasonFor.check.checkNo}`}
          confirmLabel={reasonFor.kind === 'replacement' ? 'Prepare the replacement' : 'Submit for approval'} danger={reasonFor.kind !== 'replacement'} busy={withReason.isPending}
          error={withReason.error}
          description={{
            cancel: 'On approval the check is cancelled and its entry reversed; the voucher can then be paid with a new check.',
            stale: 'On approval the amount returns to the bank balance against the stale-checks account.',
            lost: 'Once the bank confirms the stop-payment order: on approval the amount returns to the bank balance against the stale-checks account, and a replacement can be issued.',
            replacement: 'A new check from the same bank account to the same payee and amount, paying the stale-checks account. It is signed and released like any check.',
          }[reasonFor.kind]}
          onConfirm={(r) => withReason.mutate(r, { onSuccess: () => setReasonFor(null) })} onClose={() => setReasonFor(null)} />
      )}
    </>
  )
}

function ReleaseDialog({ check, onClose }: { check: Check; onClose: () => void }) {
  const [to, setTo] = useState('')
  const release = useAction(() => api(`/api/v1/checks/${check.id}/release`, { method: 'POST', body: { releasedTo: to } }), [['checks'], ['vouchers']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>Release check {check.checkNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={release.error} />
        <TextField label="Received by" value={to} onChange={(e) => setTo(e.target.value)} fullWidth required sx={{ mt: 1 }}
          helperText={`${check.payeeName} · ${peso(check.amount)}`} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={release.isPending || !to.trim()} onClick={() => release.mutate(undefined, { onSuccess: onClose })}>Release</Button>
      </DialogActions>
    </Dialog>
  )
}

/** The COA check forms: the Report of Checks Issued of a bank account, and the accountability for the check booklets. */
function CheckForms() {
  const banks = useBanks()
  return (
    <CoaReports reports={[
      { type: 'REPORT_OF_CHECKS_ISSUED', label: 'Report of Checks Issued (RCI)', dates: 'period',
        choose: { label: 'Bank account', param: 'bank', options: (banks.data ?? []).map((b) => ({ value: b.code, label: `${b.code} · ${b.bankName}` })) } },
      { type: 'ACCOUNTABLE_FORMS', label: 'Report of Accountability for Accountable Forms (RAAF)', dates: 'period' },
    ]} />
  )
}

function useBanks() {
  return useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') })
}

function ToPrepare() {
  const { can } = useSession()
  const vouchers = useQuery({ queryKey: ['vouchers', 'APPROVED'], queryFn: () => api<Voucher[]>('/api/v1/ap/vouchers?status=APPROVED') })
  const checks = useQuery({ queryKey: ['checks', ''], queryFn: () => api<Check[]>('/api/v1/checks') })
  const banks = useBanks()
  const [pick, setPick] = useState<Voucher | null>(null)
  const [selected, setSelected] = useState<string[]>([])
  const [cashPay, setCashPay] = useState<Voucher | null>(null)
  const [receivedBy, setReceivedBy] = useState('')
  const payCash = useAction(() => api('/api/v1/cash/payments', { method: 'POST', body: { dvId: cashPay!.id, paymentDate: cashDate, receivedBy } }), [['checks'], ['vouchers']])
  // the vouchers of the open batch, kept as they were when it opened: once paid they leave the list above
  const [batching, setBatching] = useState<Voucher[] | null>(null)
  const batch = useAction(() => api<Check[]>('/api/v1/checks/batch', { method: 'POST', body: { bankAccountId: bankId, checkDate: batchDate, dvIds: batching!.map((v) => v.id) } }),
    [['checks'], ['vouchers']])
  const [bankId, setBankId] = useState('')
  // each dialog has its own date, so a date changed in one does not carry over to another
  const [checkDate, setCheckDate] = useState(today())
  const [batchDate, setBatchDate] = useState(today())
  const [cashDate, setCashDate] = useState(today())
  const prepare = useAction(() => api('/api/v1/checks', { method: 'POST', body: { dvId: pick!.id, bankAccountId: bankId, checkDate } }), [['checks'], ['vouchers']])
  const live = new Set((checks.data ?? []).filter((c) => c.status !== 'CANCELLED').map((c) => c.dvId))
  const waiting = (vouchers.data ?? []).filter((v) => !live.has(v.id))
  const chosen = waiting.filter((v) => selected.includes(v.id))
  const toggle = (v: Voucher) => setSelected(selected.includes(v.id) ? selected.filter((x) => x !== v.id) : [...selected, v.id])
  return (
    <>
      <ErrorAlert error={vouchers.error} />
      {can('chk:check:prepare') && (
        <Stack direction="row" sx={{ gap: 2, mb: 1, alignItems: 'center' }}>
          <Button variant="outlined" disabled={chosen.length < 2 || new Set(chosen.map((v) => v.fundCode)).size > 1}
            onClick={() => { batch.reset(); setBatchDate(today()); setBatching(chosen) }}>Prepare checks for {chosen.length} selected</Button>
          {new Set(chosen.map((v) => v.fundCode)).size > 1 && <Typography variant="body2" color="error">A batch is paid from one bank account: choose vouchers of one fund.</Typography>}
        </Stack>
      )}
      <Table size="small" aria-label="Vouchers awaiting a check">
        <TableHead><TableRow><TableCell padding="checkbox" /><TableCell>Voucher</TableCell><TableCell>Date</TableCell><TableCell>Payee</TableCell><TableCell>Fund</TableCell><TableCell align="right">Net payable</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {waiting.map((v) => (
            <TableRow key={v.id}>
              <TableCell padding="checkbox"><Checkbox checked={selected.includes(v.id)} onChange={() => toggle(v)} slotProps={{ input: { 'aria-label': `Select ${v.dvNo}` } }} /></TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{v.dvNo}</TableCell><TableCell>{formatDate(v.dvDate)}</TableCell><TableCell>{v.payeeName}</TableCell>
              <TableCell>{v.fundCode}</TableCell><TableCell align="right">{peso(v.netAmount)}</TableCell>
              <TableCell align="right">
                {can('chk:check:prepare') && <Button size="small" variant="contained" onClick={() => { prepare.reset(); setCheckDate(today()); setPick(v) }}>Prepare check</Button>}
                {can('cash:payment:disburse') && <Button size="small" sx={{ ml: 1 }} onClick={() => { payCash.reset(); setReceivedBy(''); setCashDate(today()); setCashPay(v) }}>Pay in cash</Button>}
              </TableCell>
            </TableRow>
          ))}
          {waiting.length === 0 && <TableRow><TableCell colSpan={7}>No approved vouchers waiting for a check.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {batching && (
        <Dialog open onClose={() => setBatching(null)} fullWidth maxWidth="sm">
          <DialogTitle>Prepare {batching.length} checks</DialogTitle>
          <DialogContent>
            <ErrorAlert error={batch.error} />
            {batch.data ? (
              <Alert severity="success">Prepared checks {batch.data.map((c) => c.checkNo).join(', ')}. They now need their signatures.</Alert>
            ) : (
              <Stack sx={{ gap: 2, mt: 1 }}>
                <TextField select label="Bank account" value={bankId} onChange={(e) => setBankId(e.target.value)} required>
                  {(banks.data ?? []).filter((b) => b.status === 'ACTIVE' && b.fundCode === batching[0]?.fundCode).map((b) => (
                    <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName} {b.accountNumberMasked}</MenuItem>
                  ))}
                </TextField>
                <TextField type="date" label="Check date" value={batchDate} onChange={(e) => setBatchDate(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
                <Alert severity="info">{batching.map((v) => v.dvNo).join(', ')}: {peso(batching.reduce((t, v) => t + v.netAmount, 0))} in all, numbered consecutively in this order. If one cannot be paid, none is prepared.</Alert>
              </Stack>
            )}
          </DialogContent>
          <DialogActions>
            <Button onClick={() => { setBatching(null); if (batch.data) setSelected([]) }}>Close</Button>
            {!batch.data && <Button variant="contained" disabled={batch.isPending || !bankId} onClick={() => batch.mutate(undefined)}>Prepare</Button>}
          </DialogActions>
        </Dialog>
      )}
      {cashPay && (
        <Dialog open onClose={() => setCashPay(null)} fullWidth maxWidth="sm">
          <DialogTitle>Pay {cashPay.dvNo} in cash</DialogTitle>
          <DialogContent>
            <ErrorAlert error={payCash.error} />
            <Stack sx={{ gap: 2, mt: 1 }}>
              <Alert severity="info">{cashPay.payeeName} · {peso(cashPay.netAmount)} from the fund's cash on hand. The voucher is then paid and cannot also be paid by check.</Alert>
              <TextField type="date" label="Payment date" value={cashDate} onChange={(e) => setCashDate(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
              <TextField label="Received by" value={receivedBy} onChange={(e) => setReceivedBy(e.target.value)} required />
            </Stack>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setCashPay(null)}>Cancel</Button>
            <Button variant="contained" disabled={payCash.isPending || !receivedBy.trim()} onClick={() => payCash.mutate(undefined, { onSuccess: () => setCashPay(null) })}>Pay</Button>
          </DialogActions>
        </Dialog>
      )}
      {pick && (
        <Dialog open onClose={() => setPick(null)} fullWidth maxWidth="sm">
          <DialogTitle>Prepare check for {pick.dvNo}</DialogTitle>
          <DialogContent>
            <ErrorAlert error={prepare.error} />
            <Stack sx={{ gap: 2, mt: 1 }}>
              <TextField select label="Bank account" value={bankId} onChange={(e) => setBankId(e.target.value)} required>
                {(banks.data ?? []).filter((b) => b.status === 'ACTIVE' && b.fundCode === pick.fundCode).map((b) => (
                  <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName} {b.accountNumberMasked}</MenuItem>
                ))}
              </TextField>
              <TextField type="date" label="Check date" value={checkDate} onChange={(e) => setCheckDate(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
              <Alert severity="info">{pick.payeeName} · {peso(pick.netAmount)}. The next number of the account's booklet is used; the check is refused if the book balance does not cover it.</Alert>
            </Stack>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setPick(null)}>Cancel</Button>
            <Button variant="contained" disabled={prepare.isPending || !bankId} onClick={() => prepare.mutate(undefined, { onSuccess: () => setPick(null) })}>Prepare</Button>
          </DialogActions>
        </Dialog>
      )}
    </>
  )
}

function Position() {
  const { can } = useSession()
  const banks = useBanks()
  const [bankId, setBankId] = useState('')
  const position = useQuery({ queryKey: ['cash-position', bankId], enabled: !!bankId, queryFn: () => api<CashPosition>(`/api/v1/checks/position?bankAccountId=${bankId}`) })
  const booklets = useQuery({ queryKey: ['booklets', bankId], enabled: !!bankId, queryFn: () => api<CheckBooklet[]>(`/api/v1/checks/booklets?bankAccountId=${bankId}`) })
  const [range, setRange] = useState({ first: '', last: '', digits: '6' })
  const [payFrom, setPayFrom] = useState(`${today().slice(0, 4)}-01-01`)
  const [payTo, setPayTo] = useState(today())
  const register = useAction(() => api('/api/v1/checks/booklets', {
    method: 'POST', body: { bankAccountId: bankId, firstNo: Number(range.first), lastNo: Number(range.last), digits: Number(range.digits) },
  }), [['booklets', bankId]])
  return (
    <>
      <TextField select label="Bank account" value={bankId} onChange={(e) => setBankId(e.target.value)} sx={{ minWidth: 320, mb: 2 }}>
        {(banks.data ?? []).map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName} ({b.fundCode})</MenuItem>)}
      </TextField>
      <ErrorAlert error={position.error ?? booklets.error} />
      {position.data && (
        <Stack direction="row" sx={{ gap: 2, mb: 3, flexWrap: 'wrap' }}>
          <Chip color="primary" label={`Book balance ${peso(position.data.bookBalance)}`} />
          <Chip label={`Checks not yet released ${peso(position.data.unreleased)}`} />
          <Chip label={`Released, not yet stale ${peso(position.data.releasedOutstanding)}`} />
        </Stack>
      )}
      {position.data && can('chk:check:prepare') && (
        <Stack direction="row" sx={{ gap: 2, mb: 3, flexWrap: 'wrap', alignItems: 'center' }}>
          <Typography variant="body2">Positive Pay file of checks dated</Typography>
          <TextField type="date" size="small" label="From" value={payFrom} onChange={(e) => setPayFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="date" size="small" label="To" value={payTo} onChange={(e) => setPayTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <Button size="small" variant="outlined" disabled={!payFrom || !payTo || payFrom > payTo}
            href={`/api/v1/checks/positive-pay.csv?bankAccountId=${bankId}&from=${payFrom}&to=${payTo}`}>Positive Pay file (generic CSV)</Button>
        </Stack>
      )}
      {bankId && (
        <>
          <Table size="small" aria-label="Check booklets" sx={{ mb: 2 }}>
            <TableHead><TableRow><TableCell>From</TableCell><TableCell>To</TableCell><TableCell>Next</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
            <TableBody>
              {(booklets.data ?? []).map((b) => <TableRow key={b.id}><TableCell>{b.firstNo}</TableCell><TableCell>{b.lastNo}</TableCell><TableCell>{b.nextNo}</TableCell><TableCell>{readableCode(b.status)}</TableCell></TableRow>)}
              {booklets.data?.length === 0 && <TableRow><TableCell colSpan={4}>No booklets registered.</TableCell></TableRow>}
            </TableBody>
          </Table>
          {can('chk:check:prepare') && (
            <Stack direction="row" sx={{ gap: 1, alignItems: 'center' }}>
              <ErrorAlert error={register.error} />
              <TextField size="small" label="First no." value={range.first} onChange={(e) => setRange({ ...range, first: e.target.value })} />
              <TextField size="small" label="Last no." value={range.last} onChange={(e) => setRange({ ...range, last: e.target.value })} />
              <TextField size="small" label="Digits" value={range.digits} onChange={(e) => setRange({ ...range, digits: e.target.value })} sx={{ width: 90 }} />
              <Button variant="outlined" disabled={register.isPending || !range.first || !range.last} onClick={() => register.mutate(undefined, { onSuccess: () => setRange({ first: '', last: '', digits: range.digits }) })}>Register booklet</Button>
            </Stack>
          )}
        </>
      )}
    </>
  )
}
