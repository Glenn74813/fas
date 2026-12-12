import {
  Alert,
  Box,
  Button,
  Checkbox,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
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
import { useMemo, useState } from 'react'
import { useSearchParams } from 'react-router'
import { api, csrfToken } from '../api/client'
import type { BankAccount, Check } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, formatDateTime, readableCode, today, useAction } from '../app/components'
import { PrintButton } from '../app/PrintDocument'
import { useSession } from '../app/session'

// --- what the server sends (increment 93) ---

interface Funds {
  bankAccountId: string; bankAccount: string; accountName: string; fundCode: string; currency: string; bookBalance: number; pendingTransfers: number
  manualRequests: number; earmarked: number; available: number; unreleasedChecks: number; sharedLedgerAccount: boolean
}
interface Refusal {
  id: string; occurredAt: string; stage: string; bankAccount: string; fundCode: string; documentRef: string; currency: string; amount: number
  bookBalance: number; earmarked: number; available: number; user: string; message: string
}
interface Candidate {
  dvId: string; dvNo: string; dvDate: string; payee: string; particulars: string; fundCode: string; amount: number; currency: string
  bankAccount: string | null; bankAccountId: string | null; bankAccountName: string | null; ruleName: string | null; reservedBy: string | null
  reservedUntil: string | null; reservedByMe: boolean; manualRequest: string | null
}
interface AccountTotal { bankAccount: string; bankAccountName: string; count: number; total: number; available: number; shortfall: boolean }
interface Candidates { vouchers: Candidate[]; totals: AccountTotal[]; count: number; total: number; unassigned: number }
interface BatchView {
  id: string; batchNo: string; checkDate: string; selection: string | null; checkCount: number; totalAmount: number; preparedBy: string; preparedAt: string
  replayed: boolean; checks: { checkId: string; checkNo: string; bankAccount: string; dvNo: string; payee: string; amount: number; status: string }[]
}
interface ManualView {
  id: string; requestNo: string; dvNo: string; payee: string; amount: number; bankAccount: string; ruleName: string | null; checkDate: string; ground: string
  reason: string; status: string; requestedBy: string; requestedAt: string; approvals: { level: number; step: string; by: string; at: string }[]
  waitingFor: string | null; decidedBy: string | null; decisionReason: string | null; checkNo: string | null; drawnBy: string | null; requestedByMe: boolean
}
interface QueueItem { checkId: string; checkNo: string; dvNo: string; payee: string; amount: number; checkDate: string; status: string; origin: string; batchNo: string | null; pendingRun: string | null }
interface Stock { bankAccount: string; profile: string | null; checkStock: string | null; offsetTopMm: number; offsetLeftMm: number }
interface Queue { stock: Stock; checks: QueueItem[]; count: number; total: number }
interface RunView {
  id: string; runNo: string; kind: string; bankAccount: string; checkStock: string | null; offsetTopMm: number; offsetLeftMm: number; checkCount: number
  totalAmount: number; printedBy: string; printedAt: string; confirmedBy: string | null; confirmedAt: string | null; spoiledCount: number; printRef: string | null
  items: { checkId: string; checkNo: string; payee: string; amount: number; seq: number; outcome: string | null }[]
}
interface ReprintView { id: string; checkNo: string; bankAccount: string; payee: string; amount: number; reason: string; status: string; requestedBy: string; requestedAt: string; decidedBy: string | null; usedAt: string | null }
interface LogEntry { documentRef: string; checkNo: string; bankAccount: string | null; payee: string | null; copy: string; copyNo: number; printedBy: string; printedAt: string; reprintReason: string | null; reprintApprovedBy: string | null; printRun: string | null }
interface ProfileView {
  id: string; code: string; version: number; name: string; bankName: string; specStatus: string; specReference: string | null; positivePay: boolean
  positivePayLayout: string | null; delivery: string; apiChannel: string | null; sftpHost: string | null; sftpPath: string | null; statementLayout: string | null
  checkStock: string | null; offsetTopMm: number; offsetLeftMm: number; bankAccounts: string[]; effectiveFrom: string; status: string; inForce: boolean
  proposedBy: string; decidedBy: string | null
}
interface FileView {
  id: string; fileNo: string; bankAccount: string; profile: string; demoLayout: boolean; fileName: string; delivery: string; issueCount: number; voidCount: number
  totalAmount: number; generatedBy: string | null; generatedAt: string; status: string; ackReference: string | null; ackNote: string | null
}
interface ExceptionView {
  id: string; bankAccount: string; presentedOn: string; checkNo: string; presentedAmount: number; presentedPayee: string | null; bankReason: string | null
  issuedAmount: number | null; issuedPayee: string | null; checkStatus: string | null; finding: string; suggested: string; decision: string | null
  decisionReason: string | null; recordedBy: string; decidedBy: string | null; recordedByMe: boolean
}
interface RuleView {
  id: string; ruleCode: string; version: number; name: string; priority: number; fundCode: string | null; payeeGroupName: string | null; claimTypeName: string | null
  office: string | null; currency: string | null; minAmount: number | null; maxAmount: number | null; bankAccount: string; bankAccountName: string
  effectiveFrom: string; effectiveTo: string | null; status: string; inForce: boolean; proposedBy: string; decidedBy: string | null
}
interface Options { payeeGroups: { code: string; name: string }[]; claimTypes: { code: string; name: string }[] }

const money = (v: number | null | undefined) => (v === null || v === undefined ? '—' : Number(v).toLocaleString('en-PH', { minimumFractionDigits: 2, maximumFractionDigits: 2 }))
const GROUND_LABEL: Record<string, string> = { EMERGENCY: 'Emergency payment', PRINTER_UNAVAILABLE: 'Check printer unavailable', BANK_REQUIREMENT: "Bank's requirement", OTHER: 'Other ground' }
const FINDING_LABEL: Record<string, string> = {
  MATCHES: 'Matches the issued check', AMOUNT_DIFFERS: 'Amount differs from the issued check', PAYEE_DIFFERS: 'Payee differs from the issued check',
  NOT_ISSUED: 'No such check issued', VOIDED: 'Check was cancelled', NOT_REPORTED: 'Not yet reported to the bank', ALREADY_PAID: 'Already paid', NOT_RELEASED: 'Check not yet released',
}
const STAGE_LABEL: Record<string, string> = {
  PREPARE: 'Check preparation', BATCH: 'Batch preparation', RELEASE: 'Release', MANUAL_REQUEST: 'Manual check request', MANUAL_APPROVAL: 'Manual check approval',
  MANUAL_CHECK: 'Manual check', REPLACEMENT: 'Replacement check',
}

function useBanks() {
  return useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') })
}

function BankPicker({ value, onChange, label = 'Bank account', allowNone }: { value: string; onChange: (v: string) => void; label?: string; allowNone?: string }) {
  const banks = useBanks()
  return (
    <TextField select size="small" label={label} value={value} onChange={(e) => onChange(e.target.value)} sx={{ minWidth: 260 }}>
      {allowNone !== undefined && <MenuItem value="">{allowNone}</MenuItem>}
      {(banks.data ?? []).filter((b) => b.status === 'ACTIVE').map((b) => (
        <MenuItem key={b.id} value={b.id}>{b.code} · {b.accountName}</MenuItem>
      ))}
    </TextField>
  )
}

const TABS = ['batch', 'manual', 'printing', 'positive-pay', 'interfaces', 'rules', 'funds']

export function CheckPreparationPage() {
  const [params] = useSearchParams()
  const [tab, setTab] = useState(Math.max(0, TABS.indexOf(params.get('tab') ?? '')))
  return (
    <>
      <PageHeader title="Check preparation and banking"
        subtitle="Prepare checks in batches by PCSO's assignment rules, approve manual checks, print in runs, and exchange positive pay and statement files with the banks. A check is never issued without sufficient funds: there is no override." />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} variant="scrollable" sx={{ mb: 2 }}>
        <Tab label="Batch preparation" />
        <Tab label="Manual checks" />
        <Tab label="Printing" />
        <Tab label="Positive pay" />
        <Tab label="Bank interfaces" />
        <Tab label="Assignment rules" />
        <Tab label="Funds available" />
      </Tabs>
      {tab === 0 && <BatchTab />}
      {tab === 1 && <ManualTab />}
      {tab === 2 && <PrintingTab />}
      {tab === 3 && <PositivePayTab />}
      {tab === 4 && <InterfacesTab />}
      {tab === 5 && <RulesTab />}
      {tab === 6 && <FundsTab />}
    </>
  )
}

// --- batch preparation (TOR 15.18, 15.19) ---

function newKey() {
  return `batch-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`
}

function BatchTab() {
  const { can } = useSession()
  const [payee, setPayee] = useState('')
  const [bankId, setBankId] = useState('')
  const [from, setFrom] = useState('')
  const [to, setTo] = useState('')
  const [checkDate, setCheckDate] = useState(today())
  const [selected, setSelected] = useState<string[]>([])
  const [key, setKey] = useState(newKey)
  const [dupReason, setDupReason] = useState('')
  const [done, setDone] = useState<BatchView | null>(null)
  const params = new URLSearchParams()
  if (payee) params.set('payee', payee)
  if (bankId) params.set('bankAccountId', bankId)
  if (from) params.set('from', from)
  if (to) params.set('to', to)
  const list = useQuery({ queryKey: ['check-candidates', params.toString()], queryFn: () => api<Candidates>(`/api/v1/checks/batches/candidates?${params}`) })
  const batches = useQuery({ queryKey: ['check-batches'], queryFn: () => api<BatchView[]>('/api/v1/checks/batches') })
  const reserve = useAction((ids: string[]) => api<{ reserved: string[]; heldByOthers: string[] }>('/api/v1/checks/batches/reservations', { method: 'POST', body: { dvIds: ids } }), [['check-candidates']])
  const release = useAction((ids: string[]) => api('/api/v1/checks/batches/reservations/release', { method: 'POST', body: { dvIds: ids } }), [['check-candidates']])
  const prepare = useAction(() => api<BatchView>('/api/v1/checks/batches', {
    method: 'POST', body: { dvIds: selected, bankAccountId: bankId || null, checkDate, requestKey: key, selection: payee || null, duplicateReason: dupReason || null },
  }), [['check-candidates'], ['check-batches'], ['checks']])
  const rows = list.data?.vouchers ?? []
  const free = rows.filter((r) => !r.reservedBy || r.reservedByMe).filter((r) => !r.manualRequest)
  const chosen = rows.filter((r) => selected.includes(r.dvId))
  const chosenTotal = chosen.reduce((s, r) => s + Number(r.amount), 0)
  const toggle = (id: string) => setSelected((s) => (s.includes(id) ? s.filter((x) => x !== id) : [...s, id]))
  return (
    <Stack spacing={2}>
      <Stack direction="row" spacing={1} sx={{ flexWrap: 'wrap', gap: 1 }}>
        <TextField size="small" label="Payee" value={payee} onChange={(e) => setPayee(e.target.value)} />
        <BankPicker value={bankId} onChange={setBankId} label="Bank account (when no rule assigns one)" allowNone="By the assignment rules" />
        <TextField size="small" type="date" label="Voucher date from" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField size="small" type="date" label="to" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField size="small" type="date" label="Check date" value={checkDate} onChange={(e) => setCheckDate(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
      </Stack>
      <ErrorAlert error={list.error ?? reserve.error ?? release.error ?? prepare.error} />
      {reserve.data && reserve.data.heldByOthers.length > 0 && <Alert severity="warning">Held by another preparer: {reserve.data.heldByOthers.join('; ')}</Alert>}
      {done && <Alert severity="success">{done.replayed ? 'Already prepared as' : 'Prepared'} batch {done.batchNo}: {done.checkCount} checks, {money(done.totalAmount)}</Alert>}
      {(list.data?.totals ?? []).map((t) => (
        <Alert key={t.bankAccount} severity={t.shortfall ? 'error' : 'info'}>
          {t.bankAccount} · {t.bankAccountName}: {t.count} vouchers, {money(t.total)}; funds available {money(t.available)}{t.shortfall ? ' — not enough: these checks cannot all be issued' : ''}
        </Alert>
      ))}
      <Table size="small">
        <TableHead>
          <TableRow>
            <TableCell padding="checkbox">
              <Checkbox checked={free.length > 0 && free.every((r) => selected.includes(r.dvId))} onChange={(e) => setSelected(e.target.checked ? free.map((r) => r.dvId) : [])}
                slotProps={{ input: { 'aria-label': 'Select all' } }} />
            </TableCell>
            <TableCell>Voucher</TableCell><TableCell>Date</TableCell><TableCell>Payee</TableCell><TableCell align="right">Amount</TableCell>
            <TableCell>Bank account</TableCell><TableCell>Held by</TableCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {rows.map((r) => (
            <TableRow key={r.dvId}>
              <TableCell padding="checkbox">
                <Checkbox checked={selected.includes(r.dvId)} disabled={(!!r.reservedBy && !r.reservedByMe) || !!r.manualRequest} onChange={() => toggle(r.dvId)}
                  slotProps={{ input: { 'aria-label': `Select ${r.dvNo}` } }} />
              </TableCell>
              <TableCell>{r.dvNo}</TableCell>
              <TableCell>{formatDate(r.dvDate)}</TableCell>
              <TableCell>{r.payee}<Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{r.particulars}</Typography></TableCell>
              <TableCell align="right">{money(r.amount)}</TableCell>
              <TableCell>{r.bankAccount ? `${r.bankAccount}${r.ruleName ? ` (rule: ${r.ruleName})` : ''}` : 'Chosen by the preparer'}</TableCell>
              <TableCell>{r.manualRequest ? `Manual check ${r.manualRequest}` : r.reservedBy ? `${r.reservedBy}${r.reservedByMe ? ' (you)' : ''} until ${formatDateTime(r.reservedUntil)}` : '—'}</TableCell>
            </TableRow>
          ))}
          {rows.length === 0 && <TableRow><TableCell colSpan={7}>No approved vouchers waiting for a check.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Typography variant="body2">Selected: {chosen.length} vouchers, {money(chosenTotal)}</Typography>
      <TextField size="small" label="Reason, if the system flags a possible duplicate" value={dupReason} onChange={(e) => setDupReason(e.target.value)} />
      {can('chk:check:prepare') && (
        <Stack direction="row" spacing={1}>
          <Button disabled={!selected.length || reserve.isPending} onClick={() => reserve.mutate(selected)}>Hold selected for me</Button>
          <Button disabled={!selected.length || release.isPending} onClick={() => release.mutate(selected)}>Let go of selected</Button>
          <Button variant="contained" disabled={!selected.length || prepare.isPending}
            onClick={() => prepare.mutate(undefined, { onSuccess: (b) => { setDone(b); setSelected([]); setKey(newKey()) } })}>
            Prepare {selected.length || ''} checks
          </Button>
        </Stack>
      )}
      <Typography variant="h6">Batches</Typography>
      <Table size="small">
        <TableHead><TableRow><TableCell>Batch</TableCell><TableCell>Check date</TableCell><TableCell>Selection</TableCell><TableCell align="right">Checks</TableCell><TableCell align="right">Total</TableCell><TableCell>Prepared by</TableCell></TableRow></TableHead>
        <TableBody>
          {(batches.data ?? []).map((b) => (
            <TableRow key={b.id}>
              <TableCell>{b.batchNo}</TableCell><TableCell>{formatDate(b.checkDate)}</TableCell><TableCell>{b.selection ?? '—'}</TableCell>
              <TableCell align="right">{b.checkCount}</TableCell><TableCell align="right">{money(b.totalAmount)}</TableCell>
              <TableCell>{b.preparedBy}, {formatDateTime(b.preparedAt)}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </Stack>
  )
}

// --- manual checks (TOR 15.9) ---

interface PlaceholderLayout { code: string; kind: string; name: string; format: string; layout: string; description: string }
interface ManualLevels { version: number; effectiveFrom: string; placeholder: boolean; levels: { stepNo: number; step: string; fromAmount: number | null }[] }
const CHECK_STOCK_PLACEHOLDER = 'Placeholder layout CS-BLK-01: blank check stock 8 x 3 in, E-13B MICR line 3/16 in from the bottom'

function ManualTab() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['manual-checks'], queryFn: () => api<ManualView[]>('/api/v1/checks/manual') })
  const levels = useQuery({ queryKey: ['manual-check-levels'], queryFn: () => api<ManualLevels>('/api/v1/checks/manual/levels') })
  const vouchers = useQuery({ queryKey: ['check-candidates', ''], queryFn: () => api<Candidates>('/api/v1/checks/batches/candidates') })
  const [open, setOpen] = useState(false)
  const [form, setForm] = useState({ dvId: '', bankAccountId: '', checkDate: today(), ground: 'EMERGENCY', reason: '' })
  const [withdrawing, setWithdrawing] = useState<ManualView | null>(null)
  const request = useAction(() => api('/api/v1/checks/manual', { method: 'POST', body: { ...form, bankAccountId: form.bankAccountId || null } }), [['manual-checks'], ['check-candidates']])
  const draw = useAction((id: string) => api(`/api/v1/checks/manual/${id}/draw`, { method: 'POST', body: {} }), [['manual-checks'], ['checks']])
  const withdraw = useAction((a: { id: string; reason: string }) => api(`/api/v1/checks/manual/${a.id}/withdraw`, { method: 'POST', body: { reason: a.reason } }), [['manual-checks']])
  return (
    <Stack spacing={2}>
      <Typography variant="body2" color="text.secondary">
        A manual check is written by hand for an approved voucher when a printed check cannot be used. It is approved level by level by amount (the treasurer, then the Finance Head and the General Manager for large amounts), its amount is held against the account while it waits, and it is drawn by someone who did not approve it.
      </Typography>
      {levels.data && (
        <Typography variant="body2">
          Approval levels in force (routing version {levels.data.version}, from {formatDate(levels.data.effectiveFrom)}): {levels.data.levels.map((l) => l.fromAmount == null ? l.step : `${l.step} from ${money(l.fromAmount)}`).join('; ')}.
          {levels.data.placeholder && <Chip size="small" color="warning" label="Placeholder until PCSO approves its own bands" sx={{ ml: 1 }} />}
          {' '}They are changed under Workflow routing, approved by another person.
        </Typography>
      )}
      <ErrorAlert error={list.error ?? draw.error} />
      {can('chk:check:prepare') && <Box><Button variant="contained" onClick={() => setOpen(true)}>Request a manual check</Button></Box>}
      <Table size="small">
        <TableHead><TableRow><TableCell>Request</TableCell><TableCell>Voucher</TableCell><TableCell>Payee</TableCell><TableCell align="right">Amount</TableCell><TableCell>Account</TableCell><TableCell>Ground</TableCell><TableCell>Status</TableCell><TableCell>Approvals</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((m) => (
            <TableRow key={m.id}>
              <TableCell>{m.requestNo}<Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{m.requestedBy}, {formatDateTime(m.requestedAt)}</Typography></TableCell>
              <TableCell>{m.dvNo}</TableCell><TableCell>{m.payee}</TableCell><TableCell align="right">{money(m.amount)}</TableCell>
              <TableCell>{m.bankAccount}{m.ruleName ? ` (rule: ${m.ruleName})` : ''}</TableCell>
              <TableCell>{GROUND_LABEL[m.ground] ?? readableCode(m.ground)}<Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{m.reason}</Typography></TableCell>
              <TableCell><Chip size="small" label={m.status === 'DRAWN' ? `Drawn: check ${m.checkNo}` : m.waitingFor ? `Waiting: ${m.waitingFor}` : readableCode(m.status)} /></TableCell>
              <TableCell>{m.approvals.map((a) => `${a.step}: ${a.by}`).join('; ') || '—'}</TableCell>
              <TableCell>
                {m.status === 'APPROVED' && can('chk:check:prepare') && <Button size="small" onClick={() => draw.mutate(m.id)}>Draw the check</Button>}
                {m.status === 'PENDING' && m.requestedByMe && <Button size="small" onClick={() => setWithdrawing(m)}>Withdraw</Button>}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      <Dialog open={open} onClose={() => setOpen(false)} fullWidth maxWidth="sm">
        <DialogTitle>Request a manual check</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <ErrorAlert error={request.error} />
            <TextField select size="small" label="Approved voucher" value={form.dvId} onChange={(e) => setForm({ ...form, dvId: e.target.value })}>
              {(vouchers.data?.vouchers ?? []).filter((v) => !v.manualRequest).map((v) => <MenuItem key={v.dvId} value={v.dvId}>{v.dvNo} · {v.payee} · {money(v.amount)}</MenuItem>)}
            </TextField>
            <BankPicker value={form.bankAccountId} onChange={(v) => setForm({ ...form, bankAccountId: v })} allowNone="By the assignment rules" />
            <TextField size="small" type="date" label="Check date" value={form.checkDate} onChange={(e) => setForm({ ...form, checkDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField select size="small" label="Ground" value={form.ground} onChange={(e) => setForm({ ...form, ground: e.target.value })}>
              {Object.entries(GROUND_LABEL).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
            </TextField>
            <TextField size="small" label="Why a printed check cannot be used" multiline minRows={2} value={form.reason} onChange={(e) => setForm({ ...form, reason: e.target.value })} />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setOpen(false)}>Cancel</Button>
          <Button variant="contained" disabled={!form.dvId || !form.reason || request.isPending} onClick={() => request.mutate(undefined, { onSuccess: () => setOpen(false) })}>Send for approval</Button>
        </DialogActions>
      </Dialog>
      <ReasonDialog open={!!withdrawing} title={`Withdraw ${withdrawing?.requestNo ?? ''}`} confirmLabel="Withdraw" reasonRequired busy={withdraw.isPending} error={withdraw.error}
        onClose={() => setWithdrawing(null)} onConfirm={(reason) => withdrawing && withdraw.mutate({ id: withdrawing.id, reason }, { onSuccess: () => setWithdrawing(null) })} />
    </Stack>
  )
}

// --- printing (TOR 15.19) ---

function PrintingTab() {
  const { can } = useSession()
  const [bankId, setBankId] = useState('')
  const [selected, setSelected] = useState<string[]>([])
  const [run, setRun] = useState<RunView | null>(null)
  const [spoiled, setSpoiled] = useState<string[]>([])
  const [spoilReason, setSpoilReason] = useState('')
  const [reprintFor, setReprintFor] = useState('')
  const queue = useQuery({ queryKey: ['print-queue', bankId], enabled: !!bankId, queryFn: () => api<Queue>(`/api/v1/checks/print-queue?bankAccountId=${bankId}`) })
  const runs = useQuery({ queryKey: ['print-runs'], queryFn: () => api<RunView[]>('/api/v1/checks/print-runs') })
  const reprints = useQuery({ queryKey: ['reprints'], queryFn: () => api<ReprintView[]>('/api/v1/checks/reprints') })
  const log = useQuery({ queryKey: ['print-log'], queryFn: () => api<LogEntry[]>('/api/v1/checks/print-log') })
  const issued = useQuery({ queryKey: ['checks', 'AVAILABLE'], queryFn: () => api<Check[]>('/api/v1/checks?status=AVAILABLE') })
  const start = useAction(() => api<RunView>('/api/v1/checks/print-runs', { method: 'POST', body: { bankAccountId: bankId, checkIds: selected } }), [['print-queue'], ['print-runs']])
  const align = useAction(() => api<RunView>('/api/v1/checks/print-runs/alignment', { method: 'POST', body: { bankAccountId: bankId } }), [['print-runs']])
  const confirm = useAction((id: string) => api<RunView>(`/api/v1/checks/print-runs/${id}/confirm`, { method: 'POST', body: { spoiledCheckIds: spoiled, reason: spoilReason || null } }),
    [['print-queue'], ['print-runs'], ['print-log'], ['checks']])
  const reprint = useAction((a: { checkId: string; reason: string }) => api('/api/v1/checks/reprints', { method: 'POST', body: a }), [['reprints']])
  const rows = queue.data?.checks ?? []
  const stock = queue.data?.stock
  const open = useMemo(() => (runs.data ?? []).filter((r) => !r.confirmedAt), [runs.data])
  return (
    <Stack spacing={2}>
      <Stack direction="row" spacing={1}><BankPicker value={bankId} onChange={(v) => { setBankId(v); setSelected([]) }} /></Stack>
      <ErrorAlert error={queue.error ?? start.error ?? align.error ?? confirm.error} />
      {stock && (
        <Alert severity="info">
          Check stock: {stock.checkStock ?? 'not set in a bank interface profile'}{stock.profile ? ` (${stock.profile})` : ''}; print alignment {stock.offsetTopMm} mm down, {stock.offsetLeftMm} mm right. Set these in the account's bank interface profile.
        </Alert>
      )}
      {bankId && (
        <Table size="small">
          <TableHead>
            <TableRow>
              <TableCell padding="checkbox"><Checkbox checked={rows.length > 0 && rows.every((r) => selected.includes(r.checkId))} onChange={(e) => setSelected(e.target.checked ? rows.filter((r) => !r.pendingRun).map((r) => r.checkId) : [])} slotProps={{ input: { 'aria-label': 'Select all' } }} /></TableCell>
              <TableCell>Check</TableCell><TableCell>Voucher</TableCell><TableCell>Payee</TableCell><TableCell align="right">Amount</TableCell><TableCell>Batch</TableCell><TableCell>In run</TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {rows.map((r) => (
              <TableRow key={r.checkId}>
                <TableCell padding="checkbox"><Checkbox disabled={!!r.pendingRun} checked={selected.includes(r.checkId)} onChange={() => setSelected((s) => (s.includes(r.checkId) ? s.filter((x) => x !== r.checkId) : [...s, r.checkId]))} slotProps={{ input: { 'aria-label': `Select check ${r.checkNo}` } }} /></TableCell>
                <TableCell>{r.checkNo}</TableCell><TableCell>{r.dvNo}</TableCell><TableCell>{r.payee}</TableCell><TableCell align="right">{money(r.amount)}</TableCell>
                <TableCell>{r.batchNo ?? '—'}</TableCell><TableCell>{r.pendingRun ?? '—'}</TableCell>
              </TableRow>
            ))}
            {rows.length === 0 && <TableRow><TableCell colSpan={7}>No checks waiting to be printed on this account.</TableCell></TableRow>}
          </TableBody>
        </Table>
      )}
      {bankId && can('chk:check:prepare') && (
        <Stack direction="row" spacing={1}>
          <Button onClick={() => align.mutate(undefined, { onSuccess: setRun })}>Alignment test</Button>
          <Button variant="contained" disabled={!selected.length} onClick={() => start.mutate(undefined, { onSuccess: (r) => { setRun(r); setSelected([]) } })}>Print {selected.length || ''} checks</Button>
        </Stack>
      )}
      {run && (
        <Alert severity="info" onClose={() => setRun(null)}>
          <Typography variant="subtitle2">Print run {run.runNo}</Typography>
          <Stack direction="row" spacing={1} sx={{ flexWrap: 'wrap', gap: 1, mt: 1 }}>
            {run.printRef && <PrintButton size="small" type="CHECK" docRef={run.printRef} label="Print the alignment sample" />}
            {run.items.map((i) => <PrintButton key={i.checkId} size="small" type="CHECK" docRef={i.checkId} label={`Print check ${i.checkNo}`} />)}
          </Stack>
        </Alert>
      )}
      <Typography variant="h6">Print runs to confirm</Typography>
      {open.length === 0 && <Typography variant="body2">None.</Typography>}
      {open.map((r) => (
        <Box key={r.id} sx={{ border: 1, borderColor: 'divider', borderRadius: 1, p: 1.5 }}>
          <Typography variant="subtitle2">{r.runNo} · {r.bankAccount} · {r.kind === 'ALIGNMENT' ? 'Alignment test' : `${r.checkCount} checks, ${money(r.totalAmount)}`} · {r.printedBy}</Typography>
          {r.items.map((i) => (
            <FormControlLabel key={i.checkId} control={<Checkbox checked={spoiled.includes(i.checkId)} onChange={() => setSpoiled((s) => (s.includes(i.checkId) ? s.filter((x) => x !== i.checkId) : [...s, i.checkId]))} />}
              label={`Check ${i.checkNo} spoiled`} />
          ))}
          {r.items.length > 0 && <TextField size="small" fullWidth label="What happened to the spoiled forms" value={spoilReason} onChange={(e) => setSpoilReason(e.target.value)} sx={{ my: 1 }} />}
          <Button size="small" variant="outlined" onClick={() => confirm.mutate(r.id, { onSuccess: () => { setSpoiled([]); setSpoilReason('') } })}>Confirm the run</Button>
        </Box>
      ))}
      <Typography variant="h6">Reprints</Typography>
      {can('chk:check:prepare') && (
        <Stack direction="row" spacing={1}>
          <TextField select size="small" label="Printed check to reprint" value={reprintFor} onChange={(e) => setReprintFor(e.target.value)} sx={{ minWidth: 260 }}>
            {(issued.data ?? []).map((c) => <MenuItem key={c.id} value={c.id}>{c.checkNo} · {c.payeeName}</MenuItem>)}
          </TextField>
          <ReprintButton disabled={!reprintFor} onConfirm={(reason) => reprint.mutate({ checkId: reprintFor, reason })} busy={reprint.isPending} error={reprint.error} />
        </Stack>
      )}
      <Table size="small">
        <TableHead><TableRow><TableCell>Check</TableCell><TableCell>Reason</TableCell><TableCell>Status</TableCell><TableCell>Requested by</TableCell><TableCell>Approved by</TableCell></TableRow></TableHead>
        <TableBody>
          {(reprints.data ?? []).map((r) => (
            <TableRow key={r.id}><TableCell>{r.checkNo} ({r.bankAccount})</TableCell><TableCell>{r.reason}</TableCell><TableCell>{readableCode(r.status)}</TableCell><TableCell>{r.requestedBy}</TableCell><TableCell>{r.decidedBy ?? '—'}</TableCell></TableRow>
          ))}
        </TableBody>
      </Table>
      <Typography variant="h6">Print log (last 30 days)</Typography>
      <Table size="small">
        <TableHead><TableRow><TableCell>Printed</TableCell><TableCell>Check</TableCell><TableCell>Account</TableCell><TableCell>Copy</TableCell><TableCell>Run</TableCell><TableCell>By</TableCell><TableCell>Reprint approved by</TableCell></TableRow></TableHead>
        <TableBody>
          {(log.data ?? []).map((l, i) => (
            <TableRow key={i}><TableCell>{formatDateTime(l.printedAt)}</TableCell><TableCell>{l.checkNo}</TableCell><TableCell>{l.bankAccount ?? '—'}</TableCell><TableCell>{l.copy}</TableCell><TableCell>{l.printRun ?? '—'}</TableCell><TableCell>{l.printedBy}</TableCell><TableCell>{l.reprintApprovedBy ? `${l.reprintApprovedBy}: ${l.reprintReason}` : '—'}</TableCell></TableRow>
          ))}
        </TableBody>
      </Table>
    </Stack>
  )
}

function ReprintButton({ disabled, onConfirm, busy, error }: { disabled: boolean; onConfirm: (reason: string) => void; busy: boolean; error: unknown }) {
  const [open, setOpen] = useState(false)
  return (
    <>
      <Button disabled={disabled} onClick={() => setOpen(true)}>Ask for a reprint</Button>
      <ReasonDialog open={open} title="Ask for a reprint" description="Another person approves the reprint; it can then be printed once." confirmLabel="Send for approval" reasonRequired busy={busy} error={error}
        onClose={() => setOpen(false)} onConfirm={(reason) => { onConfirm(reason); setOpen(false) }} />
    </>
  )
}

// --- positive pay (TOR 15.14) ---

function PositivePayTab() {
  const { can } = useSession()
  const [bankId, setBankId] = useState('')
  // a file sent to the bank is answered once the outbox delivers it: look again every few seconds meanwhile
  const files = useQuery({ queryKey: ['pp-files'], queryFn: () => api<FileView[]>('/api/v1/checks/positive-pay/files'),
    refetchInterval: (q) => ((q.state.data ?? []).some((f) => f.status === 'SENT') ? 5000 : false) })
  // the simulated bank exists only in the demo and tests (not in production): no answer means it is off
  const simulator = useQuery({ queryKey: ['simulated-bank'], retry: false, queryFn: () => api<{ channel: string; name: string }>('/api/v1/checks/simulated-bank') })
  const present = useAction((kind: string) => api('/api/v1/checks/simulated-bank/presentations', { method: 'POST', body: { bankAccountId: bankId, kind } }), [['pp-exceptions']])
  const exceptions = useQuery({ queryKey: ['pp-exceptions'], queryFn: () => api<ExceptionView[]>('/api/v1/checks/positive-pay/exceptions') })
  const generate = useAction(() => api<FileView | undefined>('/api/v1/checks/positive-pay/files', { method: 'POST', body: { bankAccountId: bankId } }), [['pp-files']])
  const send = useAction((id: string) => api(`/api/v1/checks/positive-pay/files/${id}/send`, { method: 'POST' }), [['pp-files']])
  const ack = useAction((a: { id: string; accepted: boolean; note: string }) => api(`/api/v1/checks/positive-pay/files/${a.id}/acknowledgement`, { method: 'POST', body: { accepted: a.accepted, reference: a.accepted ? a.note : null, note: a.accepted ? null : a.note } }), [['pp-files']])
  const record = useAction((b: unknown) => api('/api/v1/checks/positive-pay/exceptions', { method: 'POST', body: b }), [['pp-exceptions']])
  const decide = useAction((a: { id: string; decision: string; reason: string }) => api(`/api/v1/checks/positive-pay/exceptions/${a.id}/decision`, { method: 'POST', body: { decision: a.decision, reason: a.reason } }), [['pp-exceptions']])
  const [acking, setAcking] = useState<{ id: string; accepted: boolean } | null>(null)
  const [deciding, setDeciding] = useState<{ id: string; decision: string } | null>(null)
  const [presented, setPresented] = useState({ checkNo: '', presentedOn: today(), amount: '', payee: '', bankReason: '' })
  return (
    <Stack spacing={2}>
      <Typography variant="body2" color="text.secondary">
        Each night, and on request, the checks issued and voided since the last file are reported to each account's bank in the layout of its bank interface profile. Files on a demo layout are marked: they are not a bank's specification.
      </Typography>
      <ErrorAlert error={files.error ?? generate.error ?? send.error ?? ack.error ?? record.error ?? decide.error} />
      {can('chk:positive-pay:manage') && (
        <Stack direction="row" spacing={1}>
          <BankPicker value={bankId} onChange={setBankId} />
          <Button variant="contained" disabled={!bankId} onClick={() => generate.mutate()}>Make the file now</Button>
        </Stack>
      )}
      {generate.isSuccess && !generate.data && <Alert severity="info">Nothing new to report for this account.</Alert>}
      <Table size="small">
        <TableHead><TableRow><TableCell>File</TableCell><TableCell>Account</TableCell><TableCell align="right">Issued</TableCell><TableCell align="right">Voided</TableCell><TableCell align="right">Total</TableCell><TableCell>Made</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(files.data ?? []).map((f) => (
            <TableRow key={f.id}>
              <TableCell>{f.fileNo}{f.demoLayout && <Chip size="small" color="warning" label="Placeholder layout" sx={{ ml: 1 }} />}<Typography variant="caption" sx={{ display: 'block' }}>{f.fileName}</Typography></TableCell>
              <TableCell>{f.bankAccount}</TableCell><TableCell align="right">{f.issueCount}</TableCell><TableCell align="right">{f.voidCount}</TableCell><TableCell align="right">{money(f.totalAmount)}</TableCell>
              <TableCell>{f.generatedBy ?? 'Nightly job'}, {formatDateTime(f.generatedAt)}</TableCell>
              <TableCell>{readableCode(f.status)}{f.ackReference ? ` (${f.ackReference})` : ''}{f.ackNote ? ` — ${f.ackNote}` : ''}</TableCell>
              <TableCell>
                <Button size="small" href={`/api/v1/checks/positive-pay/files/${f.id}/content`}>Download</Button>
                {f.status === 'GENERATED' && f.delivery !== 'DOWNLOAD' && can('chk:positive-pay:manage') && <Button size="small" onClick={() => send.mutate(f.id)}>Send to the bank</Button>}
                {(f.status === 'SENT' || f.status === 'DOWNLOADED') && can('chk:positive-pay:manage') && (
                  <>
                    <Button size="small" onClick={() => setAcking({ id: f.id, accepted: true })}>Bank accepted</Button>
                    <Button size="small" onClick={() => setAcking({ id: f.id, accepted: false })}>Bank rejected</Button>
                  </>
                )}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {simulator.data && can('chk:positive-pay:manage') && (
        <Alert severity="warning" icon={false}>
          <Typography variant="subtitle2">Simulated bank (demo)</Typography>
          <Typography variant="body2">
            Not a real bank: in the demo, profiles delivering by API on the channel "{simulator.data.channel.toLowerCase()}" send their files to a simulator that acknowledges them, pays the checks reported and flags checks presented that do not match.
          </Typography>
          <Stack direction="row" spacing={1} sx={{ mt: 1, flexWrap: 'wrap', gap: 1 }}>
            <Button size="small" disabled={!bankId || present.isPending} onClick={() => present.mutate('ALTERED_AMOUNT')}>Present an altered check</Button>
            <Button size="small" disabled={!bankId || present.isPending} onClick={() => present.mutate('UNKNOWN_NUMBER')}>Present an unknown check number</Button>
            <Button size="small" disabled={!bankId || present.isPending} onClick={() => present.mutate('VOIDED_CHECK')}>Present a voided check</Button>
            <Button size="small" disabled={!bankId} href={`/api/v1/checks/simulated-bank/statement?bankAccountId=${bankId}`}>Download the bank's statement</Button>
          </Stack>
          <ErrorAlert error={present.error} />
        </Alert>
      )}
      <Typography variant="h6">Checks the bank flagged</Typography>
      {can('chk:positive-pay:manage') && (
        <Stack direction="row" spacing={1} sx={{ flexWrap: 'wrap', gap: 1 }}>
          <TextField size="small" label="Check number" value={presented.checkNo} onChange={(e) => setPresented({ ...presented, checkNo: e.target.value })} />
          <TextField size="small" type="date" label="Presented on" value={presented.presentedOn} onChange={(e) => setPresented({ ...presented, presentedOn: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField size="small" label="Amount presented" value={presented.amount} onChange={(e) => setPresented({ ...presented, amount: e.target.value })} />
          <TextField size="small" label="Payee presented" value={presented.payee} onChange={(e) => setPresented({ ...presented, payee: e.target.value })} />
          <TextField size="small" label="Bank's reason" value={presented.bankReason} onChange={(e) => setPresented({ ...presented, bankReason: e.target.value })} />
          <Button disabled={!bankId || !presented.checkNo || !presented.amount} onClick={() => record.mutate({ bankAccountId: bankId, checks: [{ ...presented, amount: Number(presented.amount), payee: presented.payee || null, bankReason: presented.bankReason || null }] })}>Record</Button>
        </Stack>
      )}
      <Table size="small">
        <TableHead><TableRow><TableCell>Check</TableCell><TableCell>Account</TableCell><TableCell align="right">Presented</TableCell><TableCell align="right">Issued</TableCell><TableCell>Finding</TableCell><TableCell>Decision</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(exceptions.data ?? []).map((x) => (
            <TableRow key={x.id}>
              <TableCell>{x.checkNo}<Typography variant="caption" sx={{ display: 'block' }}>{formatDate(x.presentedOn)} · {x.bankReason ?? ''}</Typography></TableCell>
              <TableCell>{x.bankAccount}</TableCell><TableCell align="right">{money(x.presentedAmount)}</TableCell><TableCell align="right">{money(x.issuedAmount)}</TableCell>
              <TableCell>{FINDING_LABEL[x.finding] ?? readableCode(x.finding)}; suggested: {x.suggested === 'PAY' ? 'pay' : 'return'}</TableCell>
              <TableCell>{x.decision ? `${x.decision === 'PAY' ? 'Pay' : 'Return'} — ${x.decidedBy}: ${x.decisionReason}` : 'Open'}</TableCell>
              <TableCell>
                {!x.decision && !x.recordedByMe && can('chk:positive-pay:decide') && (
                  <>
                    <Button size="small" onClick={() => setDeciding({ id: x.id, decision: 'PAY' })}>Pay</Button>
                    <Button size="small" color="error" onClick={() => setDeciding({ id: x.id, decision: 'RETURN' })}>Return</Button>
                  </>
                )}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      <ReasonDialog open={!!acking} title={acking?.accepted ? "The bank's acknowledgement" : 'The bank rejected the file'} confirmLabel="Record"
        description={acking?.accepted ? "Enter the bank's acknowledgement reference." : 'Say why; the file\'s checks are reported again in the next file.'}
        reasonRequired busy={ack.isPending} error={ack.error} onClose={() => setAcking(null)}
        onConfirm={(note) => acking && ack.mutate({ ...acking, note }, { onSuccess: () => setAcking(null) })} />
      <ReasonDialog open={!!deciding} title={deciding?.decision === 'PAY' ? 'Tell the bank to pay' : 'Tell the bank to return the check'} confirmLabel="Decide"
        reasonRequired busy={decide.isPending} error={decide.error} onClose={() => setDeciding(null)}
        onConfirm={(reason) => deciding && decide.mutate({ ...deciding, reason }, { onSuccess: () => setDeciding(null) })} />
    </Stack>
  )
}

// --- bank interfaces (TOR 15.14, 15.15) ---

function InterfacesTab() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['bank-interfaces'], queryFn: () => api<ProfileView[]>('/api/v1/checks/bank-interfaces') })
  const demo = useQuery({ queryKey: ['bank-interface-demo'], queryFn: () => api<Record<string, string>>('/api/v1/checks/bank-interfaces/demo-layouts') })
  const placeholders = useQuery({ queryKey: ['bank-interface-placeholders'], queryFn: () => api<PlaceholderLayout[]>('/api/v1/checks/bank-interfaces/placeholder-layouts') })
  const choose = (kind: string, code: string) => {
    const p = (placeholders.data ?? []).find((x) => x.code === code)
    if (!p) return
    if (kind === 'POSITIVE_PAY') setForm((f) => ({ ...f, positivePayLayout: p.layout }))
    else if (kind === 'STATEMENT') setForm((f) => ({ ...f, statementLayout: p.layout }))
  }
  const [open, setOpen] = useState(false)
  const [form, setForm] = useState({
    code: '', name: '', bankName: '', specStatus: 'DEMO', specReference: '', positivePay: true, positivePayLayout: '', fileNamePattern: '', delivery: 'DOWNLOAD',
    apiChannel: '', sftpHost: '', sftpPath: '', statementLayout: '', checkStock: '', offsetTopMm: '0', offsetLeftMm: '0', bankAccountId: '', effectiveFrom: today(), reason: '',
  })
  const [preview, setPreview] = useState<string | null>(null)
  const [stmtBank, setStmtBank] = useState('')
  const [stmtFile, setStmtFile] = useState<File | null>(null)
  const propose = useAction(() => api('/api/v1/checks/bank-interfaces', {
    method: 'POST', body: {
      ...form, bankAccountIds: form.bankAccountId ? [form.bankAccountId] : [], offsetTopMm: Number(form.offsetTopMm), offsetLeftMm: Number(form.offsetLeftMm),
      code: form.code || null, specReference: form.specReference || null, apiChannel: form.apiChannel || null, sftpHost: form.sftpHost || null, sftpPath: form.sftpPath || null,
      fileNamePattern: form.fileNamePattern || null, positivePayLayout: form.positivePayLayout || null, statementLayout: form.statementLayout || null, checkStock: form.checkStock || null,
    },
  }), [['bank-interfaces']])
  const showPreview = useAction(() => api<{ file: string }>('/api/v1/checks/bank-interfaces/preview', { method: 'POST', body: { layout: form.positivePayLayout } }), [])
  const convert = useAction(async () => {
    const f = new FormData()
    f.append('file', stmtFile as File)
    const res = await fetch(`/api/v1/checks/bank-interfaces/statement?bankAccountId=${stmtBank}`, { method: 'POST', body: f, credentials: 'same-origin',
      headers: { 'X-XSRF-TOKEN': csrfToken() ?? '' } })
    if (!res.ok) throw new Error((await res.json().catch(() => ({}))).detail ?? "The statement could not be read with the account's layout")
    const url = URL.createObjectURL(await res.blob())
    const a = document.createElement('a')
    a.href = url
    a.download = 'bank-statement-upload.csv'
    a.click()
    URL.revokeObjectURL(url)
  }, [])
  return (
    <Stack spacing={2}>
      <Typography variant="body2" color="text.secondary">
        A bank interface profile holds, per bank, the positive pay file layout, how it is delivered (download, the bank's API or SFTP through the outbound gateway), the statement layout, and the check stock with its print alignment. Profiles marked "Placeholder layout" use FAS's own complete layouts (positive pay CSV or fixed width, statement CSV or MT940 style, blank check stock with the MICR line), documented field by field; each is replaced by a new version of the profile, approved by another person, once the bank sends its specification.
      </Typography>
      <ErrorAlert error={list.error} />
      {can('chk:interface:manage') && <Box><Button variant="contained" onClick={() => { setForm({ ...form, positivePayLayout: demo.data?.positivePay ?? '', statementLayout: demo.data?.statement ?? '' }); setOpen(true) }}>Propose a profile</Button></Box>}
      <Table size="small">
        <TableHead><TableRow><TableCell>Profile</TableCell><TableCell>Bank</TableCell><TableCell>Specification</TableCell><TableCell>Delivery</TableCell><TableCell>Accounts</TableCell><TableCell>Check stock</TableCell><TableCell>From</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((p) => (
            <TableRow key={p.id}>
              <TableCell>{p.name}<Typography variant="caption" sx={{ display: 'block' }}>{p.code}, version {p.version}</Typography></TableCell>
              <TableCell>{p.bankName}</TableCell>
              <TableCell>{p.specStatus === 'DEMO' ? <Chip size="small" color="warning" label="Placeholder layout" /> : `Bank-approved${p.specReference ? `: ${p.specReference}` : ''}`}</TableCell>
              <TableCell>{p.delivery === 'DOWNLOAD' ? 'Download' : p.delivery === 'API' ? `Bank API (${p.apiChannel})` : `SFTP ${p.sftpHost ?? ''}${p.sftpPath ?? ''}`}</TableCell>
              <TableCell>{p.bankAccounts.join(', ')}</TableCell>
              <TableCell>{p.checkStock ?? '—'} ({p.offsetTopMm} / {p.offsetLeftMm} mm)</TableCell>
              <TableCell>{formatDate(p.effectiveFrom)}</TableCell>
              <TableCell>{p.inForce ? 'In force' : readableCode(p.status)}{p.decidedBy ? ` · ${p.decidedBy}` : ''}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {can('brec:recon:read') && (
        <>
          <Typography variant="h6">Turn a bank statement file into the statement upload</Typography>
          <Stack direction="row" spacing={1} sx={{ alignItems: 'center' }}>
            <BankPicker value={stmtBank} onChange={setStmtBank} />
            <Button component="label">{stmtFile ? stmtFile.name : 'Choose the bank\'s file'}<input hidden type="file" onChange={(e) => setStmtFile(e.target.files?.[0] ?? null)} /></Button>
            <Button variant="outlined" disabled={!stmtBank || !stmtFile} onClick={() => convert.mutate(undefined)}>Convert</Button>
          </Stack>
          <ErrorAlert error={convert.error} />
        </>
      )}
      <Dialog open={open} onClose={() => setOpen(false)} fullWidth maxWidth="md">
        <DialogTitle>Propose a bank interface profile</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <ErrorAlert error={propose.error ?? showPreview.error} />
            <Stack direction="row" spacing={1}>
              <TextField size="small" label="Code (blank for new)" value={form.code} onChange={(e) => setForm({ ...form, code: e.target.value })} />
              <TextField size="small" label="Name" value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} sx={{ flex: 1 }} />
              <TextField size="small" label="Bank" value={form.bankName} onChange={(e) => setForm({ ...form, bankName: e.target.value })} />
            </Stack>
            <Stack direction="row" spacing={1}>
              <TextField select size="small" label="Specification" value={form.specStatus} onChange={(e) => setForm({ ...form, specStatus: e.target.value })}>
                <MenuItem value="DEMO">Placeholder layout (not the bank's)</MenuItem><MenuItem value="BANK_APPROVED">Bank-approved specification</MenuItem>
              </TextField>
              <TextField size="small" label="Bank's specification reference" value={form.specReference} onChange={(e) => setForm({ ...form, specReference: e.target.value })} sx={{ flex: 1 }} />
            </Stack>
            <Stack direction="row" spacing={1}>
              <TextField select size="small" label="Delivery" value={form.delivery} onChange={(e) => setForm({ ...form, delivery: e.target.value })}>
                <MenuItem value="DOWNLOAD">Download and upload to the bank</MenuItem><MenuItem value="API">Bank API</MenuItem><MenuItem value="SFTP">SFTP</MenuItem>
              </TextField>
              {form.delivery === 'API' && <TextField size="small" label="Gateway channel" value={form.apiChannel} onChange={(e) => setForm({ ...form, apiChannel: e.target.value })} />}
              {form.delivery === 'SFTP' && <><TextField size="small" label="SFTP host" value={form.sftpHost} onChange={(e) => setForm({ ...form, sftpHost: e.target.value })} /><TextField size="small" label="Folder" value={form.sftpPath} onChange={(e) => setForm({ ...form, sftpPath: e.target.value })} /></>}
              <BankPicker value={form.bankAccountId} onChange={(v) => setForm({ ...form, bankAccountId: v })} label="Bank account" />
            </Stack>
            <FormControlLabel control={<Checkbox checked={form.positivePay} onChange={(e) => setForm({ ...form, positivePay: e.target.checked })} />} label="Send positive pay files" />
            <Stack direction="row" spacing={1}>
              {(['POSITIVE_PAY', 'STATEMENT'] as const).map((kind) => (
                <TextField key={kind} select size="small" label={kind === 'POSITIVE_PAY' ? 'Start the positive pay layout from' : 'Start the statement layout from'} value="" onChange={(e) => choose(kind, e.target.value)} sx={{ flex: 1 }}>
                  {(placeholders.data ?? []).filter((p) => p.kind === kind).map((p) => <MenuItem key={p.code} value={p.code}>Placeholder layout {p.code}: {p.name}</MenuItem>)}
                </TextField>
              ))}
              <Button size="small" onClick={() => setForm((f) => ({ ...f, checkStock: CHECK_STOCK_PLACEHOLDER }))}>Placeholder check stock</Button>
            </Stack>
            <TextField size="small" label="Positive pay layout" multiline minRows={4} value={form.positivePayLayout} onChange={(e) => setForm({ ...form, positivePayLayout: e.target.value })} slotProps={{ htmlInput: { style: { fontFamily: 'monospace', fontSize: 12 } } }} />
            <Box><Button size="small" disabled={!form.positivePayLayout} onClick={() => showPreview.mutate(undefined, { onSuccess: (r) => setPreview(r.file) })}>Show a sample file</Button></Box>
            {preview && <Box component="pre" sx={{ bgcolor: 'grey.100', p: 1, fontSize: 12, overflow: 'auto' }}>{preview}</Box>}
            <TextField size="small" label="Statement layout" multiline minRows={3} value={form.statementLayout} onChange={(e) => setForm({ ...form, statementLayout: e.target.value })} slotProps={{ htmlInput: { style: { fontFamily: 'monospace', fontSize: 12 } } }} />
            <Stack direction="row" spacing={1}>
              <TextField size="small" label="Check stock" value={form.checkStock} onChange={(e) => setForm({ ...form, checkStock: e.target.value })} sx={{ flex: 1 }} />
              <TextField size="small" label="Move down (mm)" value={form.offsetTopMm} onChange={(e) => setForm({ ...form, offsetTopMm: e.target.value })} />
              <TextField size="small" label="Move right (mm)" value={form.offsetLeftMm} onChange={(e) => setForm({ ...form, offsetLeftMm: e.target.value })} />
              <TextField size="small" type="date" label="From" value={form.effectiveFrom} onChange={(e) => setForm({ ...form, effectiveFrom: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
            </Stack>
            <TextField size="small" label="Reason" value={form.reason} onChange={(e) => setForm({ ...form, reason: e.target.value })} />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setOpen(false)}>Cancel</Button>
          <Button variant="contained" disabled={!form.name || !form.bankName || !form.reason || propose.isPending} onClick={() => propose.mutate(undefined, { onSuccess: () => setOpen(false) })}>Send for approval</Button>
        </DialogActions>
      </Dialog>
    </Stack>
  )
}

// --- assignment rules (TOR 15.11) ---

function RulesTab() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['assignment-rules'], queryFn: () => api<RuleView[]>('/api/v1/checks/assignment-rules') })
  const options = useQuery({ queryKey: ['assignment-rule-options'], queryFn: () => api<Options>('/api/v1/checks/assignment-rules/options') })
  const [open, setOpen] = useState(false)
  const [form, setForm] = useState({ ruleCode: '', name: '', priority: '100', fundCode: '', payeeGroup: '', claimType: '', currency: '', minAmount: '', maxAmount: '', bankAccountId: '', effectiveFrom: today(), effectiveTo: '', reason: '' })
  const propose = useAction(() => api('/api/v1/checks/assignment-rules', {
    method: 'POST', body: {
      ruleCode: form.ruleCode || null, name: form.name, priority: Number(form.priority), fundCode: form.fundCode || null, payeeGroup: form.payeeGroup || null,
      claimType: form.claimType || null, orgUnitId: null, currency: form.currency || null, minAmount: form.minAmount ? Number(form.minAmount) : null,
      maxAmount: form.maxAmount ? Number(form.maxAmount) : null, bankAccountId: form.bankAccountId, effectiveFrom: form.effectiveFrom, effectiveTo: form.effectiveTo || null, reason: form.reason,
    },
  }), [['assignment-rules']])
  const band = (r: RuleView) => (r.minAmount || r.maxAmount ? `${r.minAmount ? `from ${money(r.minAmount)}` : ''}${r.maxAmount ? ` up to ${money(r.maxAmount)}` : ''}` : 'any amount')
  return (
    <Stack spacing={2}>
      <Typography variant="body2" color="text.secondary">
        PCSO's rules for which bank account pays which voucher. The first rule in force that fits (lowest priority number) assigns the account; the preparer cannot use another. Where no rule fits, the preparer chooses.
      </Typography>
      <ErrorAlert error={list.error} />
      {can('chk:rule:manage') && <Box><Button variant="contained" onClick={() => setOpen(true)}>Propose a rule</Button></Box>}
      <Table size="small">
        <TableHead><TableRow><TableCell>Rule</TableCell><TableCell align="right">Priority</TableCell><TableCell>Applies to</TableCell><TableCell>Bank account</TableCell><TableCell>In force</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((r) => (
            <TableRow key={r.id}>
              <TableCell>{r.name}<Typography variant="caption" sx={{ display: 'block' }}>{r.ruleCode}, version {r.version}</Typography></TableCell>
              <TableCell align="right">{r.priority}</TableCell>
              <TableCell>{[r.fundCode ? `${r.fundCode} fund` : 'any fund', r.payeeGroupName, r.claimTypeName, r.office, r.currency, band(r)].filter(Boolean).join(' · ')}</TableCell>
              <TableCell>{r.bankAccount} · {r.bankAccountName}</TableCell>
              <TableCell>{formatDate(r.effectiveFrom)}{r.effectiveTo ? ` to ${formatDate(r.effectiveTo)}` : ''}</TableCell>
              <TableCell>{r.inForce ? 'In force' : readableCode(r.status)}{r.decidedBy ? ` · ${r.decidedBy}` : ''}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      <Dialog open={open} onClose={() => setOpen(false)} fullWidth maxWidth="sm">
        <DialogTitle>Propose an assignment rule</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <ErrorAlert error={propose.error} />
            <TextField size="small" label="Rule to change (code; blank for a new rule)" value={form.ruleCode} onChange={(e) => setForm({ ...form, ruleCode: e.target.value })} />
            <TextField size="small" label="Name" value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} />
            <Stack direction="row" spacing={1}>
              <TextField size="small" label="Priority" value={form.priority} onChange={(e) => setForm({ ...form, priority: e.target.value })} />
              <TextField size="small" label="Fund" value={form.fundCode} onChange={(e) => setForm({ ...form, fundCode: e.target.value })} />
              <TextField size="small" label="Currency" value={form.currency} onChange={(e) => setForm({ ...form, currency: e.target.value })} />
            </Stack>
            <Stack direction="row" spacing={1}>
              <TextField select size="small" label="Payee group" value={form.payeeGroup} onChange={(e) => setForm({ ...form, payeeGroup: e.target.value })} sx={{ flex: 1 }}>
                <MenuItem value="">Any</MenuItem>
                {(options.data?.payeeGroups ?? []).map((o) => <MenuItem key={o.code} value={o.code}>{o.name}</MenuItem>)}
              </TextField>
              <TextField select size="small" label="Kind of claim" value={form.claimType} onChange={(e) => setForm({ ...form, claimType: e.target.value })} sx={{ flex: 1 }}>
                <MenuItem value="">Any</MenuItem>
                {(options.data?.claimTypes ?? []).map((o) => <MenuItem key={o.code} value={o.code}>{o.name}</MenuItem>)}
              </TextField>
            </Stack>
            <Stack direction="row" spacing={1}>
              <TextField size="small" label="From amount" value={form.minAmount} onChange={(e) => setForm({ ...form, minAmount: e.target.value })} />
              <TextField size="small" label="Up to amount" value={form.maxAmount} onChange={(e) => setForm({ ...form, maxAmount: e.target.value })} />
            </Stack>
            <BankPicker value={form.bankAccountId} onChange={(v) => setForm({ ...form, bankAccountId: v })} label="Pay from bank account" />
            <Stack direction="row" spacing={1}>
              <TextField size="small" type="date" label="From" value={form.effectiveFrom} onChange={(e) => setForm({ ...form, effectiveFrom: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
              <TextField size="small" type="date" label="Until" value={form.effectiveTo} onChange={(e) => setForm({ ...form, effectiveTo: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
            </Stack>
            <TextField size="small" label="Reason" value={form.reason} onChange={(e) => setForm({ ...form, reason: e.target.value })} />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setOpen(false)}>Cancel</Button>
          <Button variant="contained" disabled={!form.name || !form.bankAccountId || !form.reason || propose.isPending} onClick={() => propose.mutate(undefined, { onSuccess: () => setOpen(false) })}>Send for approval</Button>
        </DialogActions>
      </Dialog>
    </Stack>
  )
}

// --- funds (TOR 15.13) ---

function FundsTab() {
  const funds = useQuery({ queryKey: ['check-funds'], queryFn: () => api<Funds[]>('/api/v1/checks/funds') })
  const refusals = useQuery({ queryKey: ['check-fund-refusals'], queryFn: () => api<Refusal[]>('/api/v1/checks/funds/refusals') })
  return (
    <Stack spacing={2}>
      <Typography variant="body2" color="text.secondary">
        Funds available = the account's book balance less transfers out waiting for approval and manual checks waiting to be drawn. A check is refused when it does not fit, at preparation, in a batch, at a manual check's approval and at release; there is no override. Every refusal is kept below.
      </Typography>
      <ErrorAlert error={funds.error ?? refusals.error} />
      <Table size="small">
        <TableHead><TableRow><TableCell>Account</TableCell><TableCell align="right">Book balance</TableCell><TableCell align="right">Transfers waiting</TableCell><TableCell align="right">Manual checks waiting</TableCell><TableCell align="right">Available</TableCell><TableCell align="right">Checks not yet released</TableCell></TableRow></TableHead>
        <TableBody>
          {(funds.data ?? []).map((f) => (
            <TableRow key={f.bankAccountId}>
              <TableCell>{f.bankAccount} · {f.accountName}{f.sharedLedgerAccount && <Typography variant="caption" sx={{ display: 'block' }} color="warning.main">Shares its ledger account with another bank account: the balance is the ledger account's</Typography>}</TableCell>
              <TableCell align="right">{money(f.bookBalance)}</TableCell><TableCell align="right">{money(f.pendingTransfers)}</TableCell><TableCell align="right">{money(f.manualRequests)}</TableCell>
              <TableCell align="right"><strong>{money(f.available)}</strong></TableCell><TableCell align="right">{money(f.unreleasedChecks)}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      <Typography variant="h6">Refused for insufficient funds (last 30 days)</Typography>
      <Table size="small">
        <TableHead><TableRow><TableCell>When</TableCell><TableCell>Stage</TableCell><TableCell>Account</TableCell><TableCell>Document</TableCell><TableCell align="right">Needed</TableCell><TableCell align="right">Available</TableCell><TableCell>By</TableCell></TableRow></TableHead>
        <TableBody>
          {(refusals.data ?? []).map((r) => (
            <TableRow key={r.id}>
              <TableCell>{formatDateTime(r.occurredAt)}</TableCell><TableCell>{STAGE_LABEL[r.stage] ?? readableCode(r.stage)}</TableCell><TableCell>{r.bankAccount}</TableCell>
              <TableCell>{r.documentRef}</TableCell><TableCell align="right">{money(r.amount)}</TableCell><TableCell align="right">{money(r.available)}</TableCell><TableCell>{r.user}</TableCell>
            </TableRow>
          ))}
          {(refusals.data ?? []).length === 0 && <TableRow><TableCell colSpan={7}>None.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </Stack>
  )
}
