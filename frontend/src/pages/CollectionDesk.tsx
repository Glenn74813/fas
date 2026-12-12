import {
  Alert,
  Button,
  Checkbox,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Link,
  MenuItem,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableFooter,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type {
  BankAccount,
  CashierSession,
  CollectionSummary as Summary,
  CurrentCashierSession,
  DepositRow,
  ReceiptBankAssignment,
  ReceiptRow,
} from '../api/types'
import { ExportMenu } from '../app/ExportMenu'
import { PickField } from '../app/PickField'
import { PrintButton } from '../app/PrintDocument'
import { CoverageNote, useReportBy } from '../app/ReportBy'
import { ErrorAlert, formatDate, readableCode, today, useAction } from '../app/components'
import { manilaTime } from '../app/DocumentHistory'
import { useFundNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

/** Centavos, so sums of amounts typed or counted stay exact. */
export const cents = (v: string | number | null | undefined): number => {
  const n = typeof v === 'number' ? v : Number(String(v ?? '').replace(/,/g, ''))
  return Number.isFinite(n) ? Math.round(n * 100) : 0
}

/** The change due when the payor hands over {@code tendered} for a cash part of {@code cashPaid}; null when not computable. */
export function changeDue(tendered: string, cashPaid: number): number | null {
  if (!tendered.trim()) return null
  const t = cents(tendered)
  const c = Math.round(cashPaid * 100)
  return t >= c ? (t - c) / 100 : null
}

/** Bills and coins counted: the total of pieces × denomination. */
export function countTotal(pieces: Record<string, string>): number {
  return Object.entries(pieces).reduce((s, [d, p]) => s + cents(d) * (parseInt(p || '0', 10) || 0), 0) / 100
}

const DEFAULT_DENOMINATIONS = [1000, 500, 200, 100, 50, 20, 10, 5, 1, 0.25, 0.05, 0.01]

const denominationLabel = (d: number) => (d >= 1 ? `₱${d.toLocaleString('en-PH')}` : `${Math.round(d * 100)}¢`)

/** Pieces of each peso bill and coin, with the total (the cash count and the deposit slip). */
export function DenominationFields({ denominations, pieces, onChange, label }: {
  denominations?: number[]; pieces: Record<string, string>; onChange: (p: Record<string, string>) => void; label: string
}) {
  const list = denominations ?? DEFAULT_DENOMINATIONS
  return (
    <Table size="small" aria-label={label} sx={{ maxWidth: 420 }}>
      <TableHead><TableRow><TableCell>Bill or coin</TableCell><TableCell>Pieces</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
      <TableBody>
        {list.map((d) => {
          const p = pieces[String(d)] ?? ''
          return (
            <TableRow key={d}>
              <TableCell>{denominationLabel(d)}</TableCell>
              <TableCell><TextField size="small" value={p} onChange={(e) => onChange({ ...pieces, [String(d)]: e.target.value.replace(/\D/g, '') })}
                slotProps={{ htmlInput: { inputMode: 'numeric', 'aria-label': `Pieces of ${denominationLabel(d)}` } }} /></TableCell>
              <TableCell align="right">{p ? peso((cents(d) * (parseInt(p, 10) || 0)) / 100) : ''}</TableCell>
            </TableRow>
          )
        })}
      </TableBody>
      <TableFooter><TableRow><TableCell colSpan={2}>Total</TableCell><TableCell align="right">{peso(countTotal(pieces))}</TableCell></TableRow></TableFooter>
    </Table>
  )
}

export const piecesBody = (pieces: Record<string, string>) =>
  Object.entries(pieces).filter(([, p]) => (parseInt(p || '0', 10) || 0) > 0).map(([d, p]) => ({ denomination: Number(d), pieces: parseInt(p, 10) }))

// --- the cashier's session (TOR 10.2.4) ---

/** The cashier's own session: open it with the change fund, see what is on hand, close it with a cash count. */
export function CashierSessionPanel() {
  const current = useQuery({ queryKey: ['cashier-session'], queryFn: () => api<CurrentCashierSession>('/api/v1/cash/cashier-sessions/current') })
  const [opening, setOpening] = useState(false)
  const [closing, setClosing] = useState(false)
  const [closed, setClosed] = useState<CashierSession | null>(null)
  const s = current.data?.session
  return (
    <Stack sx={{ mb: 2, p: 2, border: 1, borderColor: 'divider', borderRadius: 1, gap: 1 }}>
      <ErrorAlert error={current.error} />
      {closed && (
        <Alert severity={closed.variance && closed.variance !== 0 ? 'warning' : 'success'} onClose={() => setClosed(null)}
          action={<PrintButton type="CASHIER_CASH_COUNT" docRef={closed.id} label="Print the count" title="Cashier's collections and cash count" />}>
          Session closed. Counted {peso(closed.countedCash ?? 0)} against {peso(closed.expectedCash ?? 0)}.
          {closed.variance ? ` ${closed.variance < 0 ? 'Shortage' : 'Overage'} of ${peso(Math.abs(closed.variance))}. ${varianceText(closed)}.` : ' No shortage or overage.'}
        </Alert>
      )}
      {s ? (
        <Stack direction="row" sx={{ gap: 2, alignItems: 'center', flexWrap: 'wrap' }}>
          <Typography variant="subtitle2">Your session of {formatDate(s.sessionDate)}</Typography>
          <Chip size="small" color="success" label={s.openedHow === 'AUTO' ? 'Opened by your first receipt' : `Opened ${manilaTime(s.openedAt)}`} />
          {s.sessionDate < today() && <Chip size="small" color="warning" label="Not closed on its day" />}
          <Typography variant="body2">Change fund {peso(s.openingFloat)} · {s.receiptCount} receipt(s) · cash {peso(s.cashCollected)} · checks {peso(s.checkCollected)}</Typography>
          <Typography variant="body2"><b>Cash on hand {peso(s.cashOnHand)}</b> · checks on hand {s.checksOnHandCount} ({peso(s.checksOnHand)})</Typography>
          <Button variant="outlined" onClick={() => setClosing(true)}>Close and count cash</Button>
          <PrintButton type="CASHIER_CASH_COUNT" docRef={s.id} label="Print collections so far" title="Cashier's collections" />
        </Stack>
      ) : (
        <Stack direction="row" sx={{ gap: 2, alignItems: 'center' }}>
          <Typography variant="body2">No open session. Open one with your change fund, or your first receipt opens one with none.</Typography>
          <Button variant="outlined" onClick={() => setOpening(true)}>Open session</Button>
        </Stack>
      )}
      {opening && <OpenSessionDialog onClose={() => setOpening(false)} />}
      {closing && s && <CloseSessionDialog session={s} denominations={current.data?.denominations} onClose={(c) => { setClosing(false); if (c) setClosed(c) }} />}
    </Stack>
  )
}

function OpenSessionDialog({ onClose }: { onClose: () => void }) {
  const [float, setFloat] = useState('')
  const open = useAction(() => api<CashierSession>('/api/v1/cash/cashier-sessions', { method: 'POST', body: { openingFloat: float || '0' } }), [['cashier-session']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>Open your session</DialogTitle>
      <DialogContent>
        <ErrorAlert error={open.error} />
        <TextField label="Change fund received" value={float} onChange={(e) => setFloat(e.target.value)} sx={{ mt: 1 }}
          helperText="The cash you start with for giving change; it is part of what you count at closing" slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={open.isPending} onClick={() => open.mutate(undefined, { onSuccess: onClose })}>Open</Button></DialogActions>
    </Dialog>
  )
}

function CloseSessionDialog({ session, denominations, onClose }: { session: CashierSession; denominations?: number[]; onClose: (closed?: CashierSession) => void }) {
  const [pieces, setPieces] = useState<Record<string, string>>({})
  const [explanation, setExplanation] = useState('')
  const counted = countTotal(pieces)
  const variance = (cents(counted) - cents(session.cashOnHand)) / 100
  const close = useAction(() => api<CashierSession>(`/api/v1/cash/cashier-sessions/${session.id}/close`, {
    method: 'POST', body: { counts: piecesBody(pieces), explanation: explanation || null },
  }), [['cashier-session'], ['cashier-sessions']])
  return (
    <Dialog open onClose={() => onClose()} fullWidth maxWidth="sm">
      <DialogTitle>Close your session and count the cash</DialogTitle>
      <DialogContent>
        <ErrorAlert error={close.error} />
        <Typography variant="body2" sx={{ mb: 1 }}>
          Count the bills and coins in your drawer. You should hold {peso(session.cashOnHand)}: the change fund of {peso(session.openingFloat)} plus the cash of your
          receipts not yet deposited. Undeposited checks ({session.checksOnHandCount}, {peso(session.checksOnHand)}) are listed on the printout.
        </Typography>
        <DenominationFields denominations={denominations} pieces={pieces} onChange={setPieces} label="Cash count" />
        <Typography variant="body2" sx={{ mt: 1 }} color={variance === 0 ? 'success.main' : 'error.main'}>
          {variance === 0 ? 'The count agrees.' : `${variance < 0 ? 'Short' : 'Over'} by ${peso(Math.abs(variance))}.`}
        </Typography>
        {variance !== 0 && <TextField label="Explanation" value={explanation} onChange={(e) => setExplanation(e.target.value)} required fullWidth multiline sx={{ mt: 1 }}
          slotProps={{ htmlInput: { maxLength: 1000 } }} />}
      </DialogContent>
      <DialogActions>
        <Button onClick={() => onClose()}>Cancel</Button>
        <Button variant="contained" disabled={close.isPending || (variance !== 0 && !explanation.trim())} onClick={() => close.mutate(undefined, { onSuccess: (c) => onClose(c) })}>Close session</Button>
      </DialogActions>
    </Dialog>
  )
}

/** How a count's shortage or overage is accounted for (TOR 10.2.4). */
export function varianceText(s: Pick<CashierSession, 'variance' | 'varianceStatus' | 'varianceJournalNo'>): string {
  const shortage = (s.variance ?? 0) < 0
  switch (s.varianceStatus) {
    case 'PENDING_APPROVAL': return `Waiting for your supervisor's approval to post it ${shortage ? 'as a receivable from the cashier' : 'as an overage'}`
    case 'POSTED': return `${shortage ? 'Charged to the cashier as a receivable' : 'Recorded as an overage'}, journal ${s.varianceJournalNo ?? ''}`.trim()
    case 'REJECTED': return 'Not posted: the supervisor refused it'
    case 'MANUAL': return 'Record it under Dishonored checks and cash counts'
    default: return ''
  }
}

/** All cashiers' sessions of a period, with their counts (report readers). */
export function CashierSessions({ from, to }: { from: string; to: string }) {
  const sessions = useQuery({ queryKey: ['cashier-sessions', from, to], queryFn: () => api<CashierSession[]>(`/api/v1/cash/cashier-sessions?from=${from}&to=${to}`) })
  return (
    <>
      <ErrorAlert error={sessions.error} />
      <Table size="small" aria-label="Cashier sessions">
        <TableHead><TableRow><TableCell>Cashier</TableCell><TableCell>Date</TableCell><TableCell>Status</TableCell><TableCell align="right">Receipts</TableCell>
          <TableCell align="right">Cash collected</TableCell><TableCell align="right">Checks collected</TableCell><TableCell align="right">Should hold</TableCell>
          <TableCell align="right">Counted</TableCell><TableCell align="right">Shortage or overage</TableCell><TableCell>Explanation</TableCell><TableCell>Accounting</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(sessions.data ?? []).map((s) => (
            <TableRow key={s.id}>
              <TableCell>{s.cashierName}</TableCell><TableCell>{formatDate(s.sessionDate)}</TableCell>
              <TableCell><Chip size="small" color={s.status === 'OPEN' ? 'info' : 'default'} label={s.status === 'OPEN' ? 'Open' : 'Closed'} /></TableCell>
              <TableCell align="right">{s.receiptCount}</TableCell><TableCell align="right">{peso(s.cashCollected)}</TableCell><TableCell align="right">{peso(s.checkCollected)}</TableCell>
              <TableCell align="right">{peso(s.cashOnHand)}</TableCell><TableCell align="right">{s.countedCash == null ? '' : peso(s.countedCash)}</TableCell>
              <TableCell align="right" sx={{ color: s.variance ? 'error.main' : undefined }}>{s.variance == null ? '' : s.variance === 0 ? 'None' : `${s.variance < 0 ? 'Short' : 'Over'} ${peso(Math.abs(s.variance))}`}</TableCell>
              <TableCell>{s.explanation ?? ''}</TableCell>
              <TableCell>{s.variance ? varianceText(s) : ''}</TableCell>
              <TableCell><PrintButton size="small" type="CASHIER_CASH_COUNT" docRef={s.id} label="Print" title={`${s.cashierName}, ${formatDate(s.sessionDate)}`} /></TableCell>
            </TableRow>
          ))}
          {sessions.data?.length === 0 && <TableRow><TableCell colSpan={12}>No sessions in this range.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}

// --- receipts and their bank account (TOR 10.2.2) ---

const STATES = [['', 'All'], ['UNDEPOSITED', 'Undeposited'], ['UNASSIGNED', 'Not yet assigned to a bank account'], ['DEPOSITED', 'Deposited'], ['CANCELLED', 'Cancelled or dishonored']]

/** Every cash receipt of a period with the bank account its collection is assigned to; assign or reassign before deposit. */
export function ReceiptsAndBankAccounts({ initialFund, initialDate }: { initialFund?: string; initialDate?: string }) {
  const { can } = useSession()
  const fundName = useFundNames()
  // a scanned receipt opens the receipts of its date (Increment 150)
  const [filter, setFilter] = useState({ from: initialDate ?? today(), to: initialDate ?? today(), fund: initialFund ?? '', state: '', bank: '' })
  const banks = useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') })
  const q = new URLSearchParams({ from: filter.from, to: filter.to, ...(filter.fund && { fund: filter.fund }), ...(filter.state && { state: filter.state }),
    ...(filter.bank && { bankAccountId: filter.bank }) })
  const rows = useQuery({ queryKey: ['cash-receipt-rows', q.toString()], queryFn: () => api<ReceiptRow[]>(`/api/v1/cash/receipts?${q}`) })
  const [selected, setSelected] = useState<Set<string>>(new Set())
  const [assigning, setAssigning] = useState(false)
  const [history, setHistory] = useState<ReceiptRow | null>(null)
  const funds = [...new Set((banks.data ?? []).map((b) => b.fundCode))]
  const chosen = (rows.data ?? []).filter((r) => selected.has(r.id))
  const toggle = (id: string) => setSelected((s) => { const n = new Set(s); if (n.has(id)) n.delete(id); else n.add(id); return n })
  const set = (k: keyof typeof filter) => (e: { target: { value: string } }) => { setFilter({ ...filter, [k]: e.target.value }); setSelected(new Set()) }
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField type="date" label="From" value={filter.from} onChange={set('from')} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="To" value={filter.to} onChange={set('to')} slotProps={{ inputLabel: { shrink: true } }} />
        <PickField label="Fund" value={filter.fund} onChange={set('fund')} sx={{ minWidth: 170 }}>
          <MenuItem value="">All funds</MenuItem>{funds.map((f) => <MenuItem key={f} value={f}>{fundName(f)}</MenuItem>)}
        </PickField>
        <PickField label="Show" value={filter.state} onChange={set('state')} sx={{ minWidth: 220 }}>
          {STATES.map(([v, l]) => <MenuItem key={v} value={v}>{l}</MenuItem>)}
        </PickField>
        <PickField label="Bank account" value={filter.bank} onChange={set('bank')} sx={{ minWidth: 220 }}>
          <MenuItem value="">Any</MenuItem>{(banks.data ?? []).map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName}</MenuItem>)}
        </PickField>
        <ExportMenu title="Cash receipts and their bank accounts" subtitle={`${formatDate(filter.from)} to ${formatDate(filter.to)}`} />
      </Stack>
      <ErrorAlert error={rows.error} />
      {can('cash:deposit:create') && (
        <Stack direction="row" sx={{ gap: 2, mb: 1, alignItems: 'center' }}>
          <Typography variant="body2">{chosen.length} selected · {peso(chosen.reduce((s, r) => s + r.totalAmount, 0))}</Typography>
          <Button variant="outlined" disabled={chosen.length === 0} onClick={() => setAssigning(true)}>Assign to a bank account</Button>
        </Stack>
      )}
      <Table size="small" aria-label="Cash receipts">
        <TableHead><TableRow><TableCell padding="checkbox" /><TableCell>Receipt</TableCell><TableCell>Date</TableCell><TableCell>Payor</TableCell><TableCell>Fund</TableCell>
          <TableCell>Office</TableCell><TableCell>Cashier</TableCell><TableCell align="right">Cash</TableCell><TableCell align="right">Check</TableCell><TableCell align="right">Card or transfer</TableCell><TableCell align="right">Total</TableCell>
          <TableCell align="right">Tendered</TableCell><TableCell align="right">Change</TableCell><TableCell>Status</TableCell><TableCell>Bank account</TableCell><TableCell>Deposit</TableCell></TableRow></TableHead>
        <TableBody>
          {(rows.data ?? []).map((r) => {
            // a receipt paid only by card or bank transfer has nothing to deposit (the bank settles or holds it already)
            const open = r.status === 'ISSUED' && !r.depositNo && r.cash + r.check > 0
            return (
              <TableRow key={r.id}>
                <TableCell padding="checkbox">{open && can('cash:deposit:create') && <Checkbox checked={selected.has(r.id)} onChange={() => toggle(r.id)} slotProps={{ input: { 'aria-label': `Select ${r.receiptNo}` } }} />}</TableCell>
                <TableCell sx={{ fontFamily: 'monospace' }}>{r.receiptNo}</TableCell><TableCell>{formatDate(r.receiptDate)}</TableCell><TableCell>{r.payorName}</TableCell>
                <TableCell>{fundName(r.fundCode)}</TableCell><TableCell>{r.orgUnitCode}</TableCell><TableCell>{r.cashierName}</TableCell>
                <TableCell align="right">{peso(r.cash)}</TableCell><TableCell align="right">{peso(r.check)}</TableCell>
                <TableCell align="right">{peso((r.card ?? 0) + (r.bankTransfer ?? 0))}</TableCell><TableCell align="right">{peso(r.totalAmount)}</TableCell>
                <TableCell align="right">{r.cashTendered == null ? '' : peso(r.cashTendered)}</TableCell><TableCell align="right">{r.changeGiven == null ? '' : peso(r.changeGiven)}</TableCell>
                <TableCell>{readableCode(r.status)}</TableCell>
                <TableCell>{r.bankAccountCode ? `${r.bankAccountCode} · ${r.bankName}` : open ? <Typography variant="caption" color="warning.main">Not yet assigned</Typography> : ''}
                  {r.assignments > 0 && <Link component="button" variant="caption" sx={{ ml: 1 }} onClick={() => setHistory(r)}>History</Link>}</TableCell>
                <TableCell>{r.depositNo ? `${r.depositNo} (${formatDate(r.depositDate)})` : ''}</TableCell>
              </TableRow>
            )
          })}
          {rows.data?.length === 0 && <TableRow><TableCell colSpan={16}>No receipts.</TableCell></TableRow>}
        </TableBody>
        {rows.data && rows.data.length > 0 && (
          <TableFooter><TableRow><TableCell colSpan={7}>Total ({rows.data.length})</TableCell>
            <TableCell align="right">{peso(rows.data.reduce((s, r) => s + r.cash, 0))}</TableCell><TableCell align="right">{peso(rows.data.reduce((s, r) => s + r.check, 0))}</TableCell>
            <TableCell align="right">{peso(rows.data.reduce((s, r) => s + r.totalAmount, 0))}</TableCell><TableCell colSpan={5} /></TableRow></TableFooter>
        )}
      </Table>
      {assigning && <AssignDialog receipts={chosen} banks={banks.data ?? []} onClose={(done) => { setAssigning(false); if (done) setSelected(new Set()) }} />}
      {history && <AssignmentHistory receipt={history} onClose={() => setHistory(null)} />}
    </>
  )
}

function AssignDialog({ receipts, banks, onClose }: { receipts: ReceiptRow[]; banks: BankAccount[]; onClose: (done?: boolean) => void }) {
  const fundName = useFundNames()
  const [bankId, setBankId] = useState('')
  const [reason, setReason] = useState('')
  const funds = new Set(receipts.map((r) => r.fundCode))
  const usable = banks.filter((b) => b.status === 'ACTIVE' && funds.has(b.fundCode) && (b.currency ?? 'PHP') === 'PHP')
  const moving = receipts.some((r) => r.bankAccountId && r.bankAccountId !== bankId)
  const assign = useAction(() => api('/api/v1/cash/receipts/bank-account', { method: 'POST', body: { receiptIds: receipts.map((r) => r.id), bankAccountId: bankId, reason: reason || null } }),
    [['cash-receipt-rows'], ['cash-undeposited']])
  return (
    <Dialog open onClose={() => onClose()} fullWidth maxWidth="sm">
      <DialogTitle>Assign {receipts.length} receipt(s) to a bank account</DialogTitle>
      <DialogContent>
        <ErrorAlert error={assign.error} />
        {funds.size > 1 && <Alert severity="warning" sx={{ mb: 1 }}>The receipts are of more than one fund; choose receipts of one fund.</Alert>}
        <PickField label="Bank account" value={bankId} onChange={(e) => setBankId(e.target.value)} sx={{ mt: 1, minWidth: 320 }}>
          {usable.map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName} {b.accountNumberMasked} ({fundName(b.fundCode)})</MenuItem>)}
        </PickField>
        {moving && <TextField label="Reason for moving them from their bank account" value={reason} onChange={(e) => setReason(e.target.value)} required fullWidth multiline sx={{ mt: 2 }}
          slotProps={{ htmlInput: { maxLength: 1000 } }} />}
      </DialogContent>
      <DialogActions>
        <Button onClick={() => onClose()}>Cancel</Button>
        <Button variant="contained" disabled={assign.isPending || !bankId || funds.size > 1 || (moving && !reason.trim())} onClick={() => assign.mutate(undefined, { onSuccess: () => onClose(true) })}>Assign</Button>
      </DialogActions>
    </Dialog>
  )
}

function AssignmentHistory({ receipt, onClose }: { receipt: ReceiptRow; onClose: () => void }) {
  const list = useQuery({ queryKey: ['receipt-assignments', receipt.id], queryFn: () => api<ReceiptBankAssignment[]>(`/api/v1/cash/receipts/${receipt.id}/bank-assignments`) })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Bank account of receipt {receipt.receiptNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={list.error} />
        <Table size="small" aria-label="Bank account assignments">
          <TableHead><TableRow><TableCell>When</TableCell><TableCell>By</TableCell><TableCell>From</TableCell><TableCell>To</TableCell><TableCell>Reason</TableCell></TableRow></TableHead>
          <TableBody>
            {(list.data ?? []).map((a, i) => (
              <TableRow key={i}><TableCell sx={{ whiteSpace: 'nowrap' }}>{manilaTime(a.assignedAt)}</TableCell><TableCell>{a.assignedBy}</TableCell>
                <TableCell>{a.fromBankAccountCode ?? 'First assignment'}</TableCell><TableCell>{a.toBankAccountCode}</TableCell><TableCell>{a.reason ?? ''}</TableCell></TableRow>
            ))}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

// --- deposits (TOR 10.2.6, 10.2.7) ---

/** Deposits of a period: print the slip, record the bank's validation, see which are still in transit. */
export function DepositList() {
  const { can } = useSession()
  const fundName = useFundNames()
  const [filter, setFilter] = useState({ from: today(), to: today(), state: '' })
  const q = new URLSearchParams({ from: filter.from, to: filter.to, ...(filter.state && { state: filter.state }) })
  const rows = useQuery({ queryKey: ['cash-deposit-rows', q.toString()], queryFn: () => api<DepositRow[]>(`/api/v1/cash/deposits?${q}`) })
  const [validating, setValidating] = useState<DepositRow | null>(null)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField type="date" label="From" value={filter.from} onChange={(e) => setFilter({ ...filter, from: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="To" value={filter.to} onChange={(e) => setFilter({ ...filter, to: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        <PickField label="Show" value={filter.state} onChange={(e) => setFilter({ ...filter, state: e.target.value })} sx={{ minWidth: 220 }}>
          <MenuItem value="">All deposits</MenuItem><MenuItem value="IN_TRANSIT">In transit (not yet on a bank statement)</MenuItem>
          <MenuItem value="UNVALIDATED">Bank validation not recorded</MenuItem><MenuItem value="CLEARED">Credited by the bank</MenuItem>
        </PickField>
        <ExportMenu title="Deposits" subtitle={`${formatDate(filter.from)} to ${formatDate(filter.to)}`} />
      </Stack>
      <ErrorAlert error={rows.error} />
      <Table size="small" aria-label="Deposit slips">
        <TableHead><TableRow><TableCell>Deposit slip</TableCell><TableCell>Date</TableCell><TableCell>Bank account</TableCell><TableCell>Fund</TableCell><TableCell align="right">Receipts</TableCell>
          <TableCell align="right">Cash</TableCell><TableCell align="right">Checks</TableCell><TableCell align="right">Total</TableCell><TableCell>Bank validation</TableCell><TableCell>Credited by the bank</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(rows.data ?? []).map((d) => (
            <TableRow key={d.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{d.depositNo}</TableCell><TableCell>{formatDate(d.depositDate)}</TableCell>
              <TableCell>{d.bankAccountCode} · {d.bankName}</TableCell><TableCell>{fundName(d.fundCode)}</TableCell><TableCell align="right">{d.receipts}</TableCell>
              <TableCell align="right">{peso(d.totalCash)}</TableCell><TableCell align="right">{peso(d.totalCheck)}</TableCell><TableCell align="right">{peso(d.totalAmount)}</TableCell>
              <TableCell>{d.validationRef ? `${d.validationRef} (${formatDate(d.validatedOn)})` : ''}</TableCell>
              <TableCell>{d.clearedOn ? formatDate(d.clearedOn) : <Chip size="small" color="warning" label="In transit" />}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                <PrintButton size="small" type="DEPOSIT_SLIP" docRef={d.id} label="Deposit slip" title={`Deposit slip ${d.depositNo}`} />
                {!d.validationRef && can('cash:deposit:create') && <Button size="small" onClick={() => setValidating(d)}>Record validation</Button>}
              </TableCell>
            </TableRow>
          ))}
          {rows.data?.length === 0 && <TableRow><TableCell colSpan={11}>No deposits.</TableCell></TableRow>}
        </TableBody>
        {rows.data && rows.data.length > 0 && (
          <TableFooter><TableRow><TableCell colSpan={5}>Total ({rows.data.length})</TableCell><TableCell align="right">{peso(rows.data.reduce((s, d) => s + d.totalCash, 0))}</TableCell>
            <TableCell align="right">{peso(rows.data.reduce((s, d) => s + d.totalCheck, 0))}</TableCell><TableCell align="right">{peso(rows.data.reduce((s, d) => s + d.totalAmount, 0))}</TableCell><TableCell colSpan={3} /></TableRow></TableFooter>
        )}
      </Table>
      {validating && <ValidateDialog deposit={validating} onClose={() => setValidating(null)} />}
    </>
  )
}

function ValidateDialog({ deposit, onClose }: { deposit: DepositRow; onClose: () => void }) {
  const [ref, setRef] = useState('')
  const [on, setOn] = useState(today())
  const save = useAction(() => api(`/api/v1/cash/deposits/${deposit.id}/validate`, { method: 'POST', body: { validationRef: ref, validatedOn: on } }), [['cash-deposit-rows']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>Bank validation of {deposit.depositNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Validation or transaction reference" value={ref} onChange={(e) => setRef(e.target.value)} required slotProps={{ htmlInput: { maxLength: 60 } }}
            helperText="As machine-printed or stamped by the teller on the slip" />
          <TextField type="date" label="Validated on" value={on} onChange={(e) => setOn(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={save.isPending || !ref.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button></DialogActions>
    </Dialog>
  )
}

// --- summary (TOR 10.2.9) ---

/** Collections and deposits per fund, by nature of collection and by type; a fund opens its receipts. */
export function CollectionSummaryReport({ onOpenFund }: { onOpenFund?: (fund: string, from: string, to: string) => void }) {
  const fundName = useFundNames()
  const [range, setRange] = useState({ from: today().slice(0, 8) + '01', to: today() })
  const by = useReportBy(range.to)
  const summary = useQuery({ queryKey: ['collection-summary', range, by.param], queryFn: () => api<Summary>(`/api/v1/cash/collection-summary?from=${range.from}&to=${range.to}${by.param}`) })
  const s = summary.data
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField type="date" label="From" value={range.from} onChange={(e) => setRange({ ...range, from: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="To" value={range.to} onChange={(e) => setRange({ ...range, to: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        {by.field}
        <ExportMenu title="Summary of collections and deposits" subtitle={`${formatDate(range.from)} to ${formatDate(range.to)}`} />
      </Stack>
      <CoverageNote coverage={s?.coverage} />
      <ErrorAlert error={summary.error} />
      {s && (
        <>
          <Typography variant="subtitle2">Per fund</Typography>
          <Table size="small" aria-label="Collections and deposits per fund" sx={{ mb: 2 }}>
            <TableHead><TableRow><TableCell>Fund</TableCell><TableCell align="right">Receipts</TableCell><TableCell align="right">Cash</TableCell><TableCell align="right">Checks</TableCell>
              <TableCell align="right">Card</TableCell><TableCell align="right">Bank transfer</TableCell>
              <TableCell align="right">Collected</TableCell><TableCell align="right">Deposited</TableCell><TableCell align="right">Undeposited at the end</TableCell>
              <TableCell align="right">Card not yet settled</TableCell></TableRow></TableHead>
            <TableBody>
              {s.funds.map((f) => (
                <TableRow key={f.fundCode}>
                  <TableCell>{onOpenFund ? <Link component="button" onClick={() => onOpenFund(f.fundCode!, range.from, range.to)}>{fundName(f.fundCode)}</Link> : fundName(f.fundCode)}</TableCell>
                  <TableCell align="right">{f.receipts}</TableCell><TableCell align="right">{peso(f.cash)}</TableCell><TableCell align="right">{peso(f.check)}</TableCell>
                  <TableCell align="right">{peso(f.card ?? 0)}</TableCell><TableCell align="right">{peso(f.bankTransfer ?? 0)}</TableCell>
                  <TableCell align="right">{peso(f.collected)}</TableCell><TableCell align="right">{peso(f.deposited)}</TableCell><TableCell align="right">{peso(f.undepositedAtEnd)}</TableCell>
                  <TableCell align="right">{peso(f.cardUnsettledAtEnd ?? 0)}</TableCell>
                </TableRow>
              ))}
              {s.funds.length === 0 && <TableRow><TableCell colSpan={10}>No collections or deposits in this range.</TableCell></TableRow>}
            </TableBody>
            <TableFooter><TableRow><TableCell>Total</TableCell><TableCell align="right">{s.total.receipts}</TableCell><TableCell align="right">{peso(s.total.cash)}</TableCell>
              <TableCell align="right">{peso(s.total.check)}</TableCell><TableCell align="right">{peso(s.total.card ?? 0)}</TableCell><TableCell align="right">{peso(s.total.bankTransfer ?? 0)}</TableCell>
              <TableCell align="right">{peso(s.total.collected)}</TableCell><TableCell align="right">{peso(s.total.deposited)}</TableCell>
              <TableCell align="right">{peso(s.total.undepositedAtEnd)}</TableCell><TableCell align="right">{peso(s.total.cardUnsettledAtEnd ?? 0)}</TableCell></TableRow></TableFooter>
          </Table>
          <Stack direction={{ xs: 'column', lg: 'row' }} sx={{ gap: 3 }}>
            <Stack sx={{ flex: 1 }}>
              <Typography variant="subtitle2">By nature of collection</Typography>
              <Table size="small" aria-label="Collections by nature">
                <TableHead><TableRow><TableCell>Fund</TableCell><TableCell>Nature of collection</TableCell><TableCell align="right">Receipts</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
                <TableBody>{s.natures.map((n) => <TableRow key={n.fundCode + n.nature}><TableCell>{fundName(n.fundCode)}</TableCell><TableCell>{readableCode(n.nature)}</TableCell>
                  <TableCell align="right">{n.receipts}</TableCell><TableCell align="right">{peso(n.amount)}</TableCell></TableRow>)}</TableBody>
              </Table>
            </Stack>
            <Stack sx={{ flex: 1 }}>
              <Typography variant="subtitle2">By type</Typography>
              <Table size="small" aria-label="Collections by type">
                <TableHead><TableRow><TableCell>Fund</TableCell><TableCell>Type</TableCell><TableCell align="right">Payments</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
                <TableBody>{s.types.map((t) => <TableRow key={t.fundCode + t.type}><TableCell>{fundName(t.fundCode)}</TableCell><TableCell>{t.type === 'CASH' ? 'Cash' : t.type === 'CHECK' ? 'Check' : readableCode(t.type)}</TableCell>
                  <TableCell align="right">{t.payments}</TableCell><TableCell align="right">{peso(t.amount)}</TableCell></TableRow>)}</TableBody>
              </Table>
            </Stack>
          </Stack>
          <Typography variant="subtitle2" sx={{ mt: 2 }}>Deposits by bank account</Typography>
          <Table size="small" aria-label="Deposits by bank account" sx={{ mb: 2 }}>
            <TableHead><TableRow><TableCell>Fund</TableCell><TableCell>Bank account</TableCell><TableCell align="right">Deposits</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">In transit at the end</TableCell></TableRow></TableHead>
            <TableBody>{s.banks.map((b) => <TableRow key={b.bankAccountCode}><TableCell>{fundName(b.fundCode)}</TableCell><TableCell>{b.bankAccountCode} · {b.bankName}</TableCell>
              <TableCell align="right">{b.deposits}</TableCell><TableCell align="right">{peso(b.amount)}</TableCell><TableCell align="right">{peso(b.inTransit)}</TableCell></TableRow>)}</TableBody>
          </Table>
          <Typography variant="subtitle2">Cashier sessions</Typography>
          <CashierSessions from={range.from} to={range.to} />
        </>
      )}
    </>
  )
}
