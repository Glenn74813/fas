import {
  Alert,
  Button,
  Checkbox,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  IconButton,
  MenuItem,
  Stack,
  Tab,
  Table,
  TableBody,
  TableCell,
  TableFooter,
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
import type { BankAccount, CashRegister, FundTransfer, OrderOfPayment, Receipt, Ref, UnitNode } from '../api/types'
import { ErrorAlert, MaskedNumber, PageHeader, ReasonDialog, formatDate, formatDateTime, readableCode, today, useAction } from '../app/components'
import { CoaReports } from '../app/PrintDocument'
import { SupportingDocuments } from '../app/SupportingDocuments'
import { useSession } from '../app/session'
import { draftTotals, peso } from './JournalsPage'
import { Investments } from './Investments'

const STATUS_COLOR: Record<string, 'default' | 'success' | 'warning' | 'error' | 'info'> = {
  OPEN: 'info', PAID: 'success', CANCELLED: 'default', ISSUED: 'success', CANCEL_PENDING: 'warning',
  ACTIVE: 'success', CLOSED: 'default', PENDING_APPROVAL: 'warning', POSTED: 'success', REJECTED: 'error', WITHDRAWN: 'default',
}

function StatusChip({ status }: { status: string }) {
  return <Chip size="small" color={STATUS_COLOR[status] ?? 'default'} label={readableCode(status)} />
}

export function CashPage() {
  const { can } = useSession()
  const [params, setParams] = useSearchParams()
  const tabs = [
    (can('cash:op:issue') || can('cash:report:read')) && { id: 'orders', label: 'Orders of payment' },
    can('cash:receipt:issue') && { id: 'cashier', label: 'Cashier' },
    (can('cash:deposit:create') || can('cash:report:read')) && { id: 'deposits', label: 'Deposits and register' },
    can('cash:bank:read') && { id: 'banks', label: 'Bank accounts' },
    (can('cash:transfer:request') || can('cash:report:read')) && { id: 'transfers', label: 'Fund transfers' },
    (can('cash:transfer:request') || can('cash:report:read')) && { id: 'investments', label: 'Investments' },
  ].filter(Boolean) as { id: string; label: string }[]
  const tab = tabs.some((t) => t.id === params.get('tab')) ? params.get('tab')! : tabs[0]?.id
  return (
    <>
      <PageHeader title="Cash management"
        subtitle="Orders of payment, collection at the counter, deposits, bank accounts and transfers between them. Every receipt, deposit and transfer posts to the ledger as it happens." />
      <Tabs value={tab ?? false} onChange={(_, v) => setParams({ tab: v })} sx={{ mb: 2 }}>
        {tabs.map((t) => <Tab key={t.id} value={t.id} label={t.label} />)}
      </Tabs>
      {tab === 'orders' && <Orders />}
      {tab === 'cashier' && <Cashier />}
      {tab === 'deposits' && <Deposits />}
      {tab === 'banks' && <BankAccounts />}
      {tab === 'transfers' && <Transfers />}
      {tab === 'investments' && <Investments />}
    </>
  )
}

// --- orders of payment ---

function Orders() {
  const { can } = useSession()
  const [status, setStatus] = useState('')
  const orders = useQuery({ queryKey: ['cash-orders', status], queryFn: () => api<OrderOfPayment[]>(`/api/v1/cash/orders${status ? `?status=${status}` : ''}`) })
  const [creating, setCreating] = useState(false)
  const [cancelling, setCancelling] = useState<OrderOfPayment | null>(null)
  const cancel = useAction((reason: string) => api(`/api/v1/cash/orders/${cancelling!.id}/cancel`, { method: 'POST', body: { reason } }), [['cash-orders']])
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        {can('cash:op:issue') && <Button variant="contained" onClick={() => setCreating(true)}>New order of payment</Button>}
        <TextField select size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">Any</MenuItem><MenuItem value="OPEN">Open</MenuItem><MenuItem value="PAID">Paid</MenuItem><MenuItem value="CANCELLED">Cancelled</MenuItem>
        </TextField>
      </Stack>
      <ErrorAlert error={orders.error} />
      <Table size="small" aria-label="Orders of payment">
        <TableHead><TableRow><TableCell>Number</TableCell><TableCell>Date</TableCell><TableCell>Payor</TableCell><TableCell>Fund</TableCell><TableCell>Charges</TableCell><TableCell align="right">Amount</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(orders.data ?? []).map((o) => (
            <TableRow key={o.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{o.opNo}</TableCell><TableCell>{formatDate(o.opDate)}</TableCell>
              <TableCell>{o.payorName}</TableCell><TableCell>{o.fundCode}</TableCell>
              <TableCell>{o.lines.map((l) => l.nature).join(', ')}</TableCell>
              <TableCell align="right">{peso(o.totalAmount)}</TableCell><TableCell><StatusChip status={o.status} /></TableCell>
              <TableCell align="right">{o.status === 'OPEN' && can('cash:op:issue') && <Button size="small" color="error" onClick={() => setCancelling(o)}>Cancel</Button>}</TableCell>
            </TableRow>
          ))}
          {orders.data?.length === 0 && <TableRow><TableCell colSpan={8}>No orders of payment in the last 30 days.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <OrderDialog onClose={() => setCreating(false)} />}
      {cancelling && (
        <ReasonDialog open title={`Cancel ${cancelling.opNo}`} confirmLabel="Cancel order" danger busy={cancel.isPending} error={cancel.error}
          description="Only unpaid orders can be cancelled. The number stays on record."
          onConfirm={(r) => cancel.mutate(r, { onSuccess: () => setCancelling(null) })} onClose={() => setCancelling(null)} />
      )}
    </>
  )
}

function OrderDialog({ onClose }: { onClose: () => void }) {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units') })
  const natures = useQuery({ queryKey: ['cash-natures'], queryFn: () => api<string[]>('/api/v1/cash/natures') })
  const [form, setForm] = useState({ fundCode: '', orgUnitId: '', payorName: '', payorAddress: '', payorTin: '', reference: '' })
  const [lines, setLines] = useState([{ nature: '', description: '', amount: '' }])
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  const setLine = (i: number, patch: Partial<(typeof lines)[number]>) => setLines(lines.map((l, j) => (j === i ? { ...l, ...patch } : l)))
  const save = useAction(() => api('/api/v1/cash/orders', { method: 'POST', body: { ...form, lines } }), [['cash-orders']])
  const total = draftTotals(lines.map((l) => ({ debit: l.amount, credit: '' }))).debit
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>New order of payment</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        {natures.data?.length === 0 && <Alert severity="warning" sx={{ mb: 2 }}>No natures of collection yet: Accounting sets each one up as a posting rule for collections (Accounting › Posting rules, event “Collection”, role “Revenue”, with the nature as the subtype).</Alert>}
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField select label="Fund" value={form.fundCode} onChange={set('fundCode')} sx={{ flex: 1 }} required>
              {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
            </TextField>
            <TextField select label="Collecting office" value={form.orgUnitId} onChange={set('orgUnitId')} sx={{ flex: 1 }} required>
              {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
            </TextField>
          </Stack>
          <TextField label="Payor name" value={form.payorName} onChange={set('payorName')} required />
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="Payor address" value={form.payorAddress} onChange={set('payorAddress')} sx={{ flex: 2 }} />
            <TextField label="Payor TIN" value={form.payorTin} onChange={set('payorTin')} sx={{ flex: 1 }} />
          </Stack>
          <TextField label="Reference" value={form.reference} onChange={set('reference')} />
          <Table size="small">
            <TableHead><TableRow><TableCell>Nature of collection</TableCell><TableCell>Particulars</TableCell><TableCell>Amount</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {lines.map((l, i) => (
                <TableRow key={i}>
                  <TableCell><TextField select size="small" value={l.nature} onChange={(e) => setLine(i, { nature: e.target.value })} sx={{ minWidth: 200 }} aria-label="Nature">
                    {(natures.data ?? []).map((n) => <MenuItem key={n} value={n}>{n}</MenuItem>)}
                  </TextField></TableCell>
                  <TableCell><TextField size="small" value={l.description} onChange={(e) => setLine(i, { description: e.target.value })} aria-label="Particulars" fullWidth /></TableCell>
                  <TableCell><TextField size="small" value={l.amount} onChange={(e) => setLine(i, { amount: e.target.value })} aria-label="Amount" slotProps={{ htmlInput: { inputMode: 'decimal' } }} /></TableCell>
                  <TableCell><IconButton size="small" aria-label={`Remove charge ${i + 1}`} onClick={() => setLines(lines.filter((_, j) => j !== i))}>×</IconButton></TableCell>
                </TableRow>
              ))}
            </TableBody>
            <TableFooter><TableRow><TableCell colSpan={2}><Button size="small" onClick={() => setLines([...lines, { nature: '', description: '', amount: '' }])}>Add charge</Button></TableCell><TableCell>{peso(total)}</TableCell><TableCell /></TableRow></TableFooter>
          </Table>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !form.payorName.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Issue</Button>
      </DialogActions>
    </Dialog>
  )
}

// --- cashier ---

interface PaymentLine { method: string; amount: string; checkNo: string; checkBank: string; checkDate: string }

function Cashier() {
  const [opNo, setOpNo] = useState('')
  const [lookup, setLookup] = useState('')
  const order = useQuery({ queryKey: ['cash-order', lookup], enabled: !!lookup, retry: false, queryFn: () => api<OrderOfPayment>(`/api/v1/cash/orders/${encodeURIComponent(lookup)}`) })
  const undeposited = useQuery({ queryKey: ['cash-undeposited'], queryFn: () => api<Receipt[]>('/api/v1/cash/receipts/undeposited') })
  const [payments, setPayments] = useState<PaymentLine[]>([{ method: 'CASH', amount: '', checkNo: '', checkBank: '', checkDate: today() }])
  const [issued, setIssued] = useState<Receipt | null>(null)
  const [cancelling, setCancelling] = useState<Receipt | null>(null)
  const collect = useAction(() => api<Receipt>('/api/v1/cash/receipts', {
    method: 'POST',
    body: { opNo: lookup, payments: payments.map((p) => p.method === 'CASH' ? { method: 'CASH', amount: p.amount } : p) },
  }), [['cash-orders'], ['cash-undeposited'], ['cash-order', lookup]])
  const cancel = useAction((reason: string) => api(`/api/v1/cash/receipts/${cancelling!.id}/cancel`, { method: 'POST', body: { reason } }), [['cash-undeposited']])
  const setPay = (i: number, patch: Partial<PaymentLine>) => setPayments(payments.map((p, j) => (j === i ? { ...p, ...patch } : p)))
  const paid = draftTotals(payments.map((p) => ({ debit: p.amount, credit: '' }))).debit
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        <TextField label="Order of payment number" value={opNo} onChange={(e) => setOpNo(e.target.value)} onKeyDown={(e) => e.key === 'Enter' && setLookup(opNo.trim())} />
        <Button variant="outlined" onClick={() => { setIssued(null); setLookup(opNo.trim()) }}>Find</Button>
      </Stack>
      <ErrorAlert error={order.error ?? collect.error} />
      {issued && <Alert severity="success" sx={{ mb: 2 }}>Receipt {issued.receiptNo} issued to {issued.payorName} for {peso(issued.totalAmount)}.</Alert>}
      {order.data && !issued && (
        <Stack sx={{ mb: 3, p: 2, border: 1, borderColor: 'divider', borderRadius: 1, gap: 1 }}>
          <Typography variant="subtitle1">{order.data.opNo} · {order.data.payorName} · {peso(order.data.totalAmount)} <StatusChip status={order.data.status} /></Typography>
          <Typography variant="body2" color="text.secondary">{order.data.lines.map((l) => `${l.nature} ${peso(l.amount)}`).join(' · ')}</Typography>
          {order.data.status === 'OPEN' && (
            <>
              {payments.map((p, i) => (
                <Stack key={i} direction="row" sx={{ gap: 1, alignItems: 'center', flexWrap: 'wrap' }}>
                  <TextField select size="small" value={p.method} onChange={(e) => setPay(i, { method: e.target.value })} aria-label="Payment method">
                    <MenuItem value="CASH">Cash</MenuItem><MenuItem value="CHECK">Check</MenuItem>
                  </TextField>
                  <TextField size="small" label="Amount" value={p.amount} onChange={(e) => setPay(i, { amount: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
                  {p.method === 'CHECK' && (
                    <>
                      <TextField size="small" label="Check no." value={p.checkNo} onChange={(e) => setPay(i, { checkNo: e.target.value })} />
                      <TextField size="small" label="Bank" value={p.checkBank} onChange={(e) => setPay(i, { checkBank: e.target.value })} />
                      <TextField size="small" type="date" label="Check date" value={p.checkDate} onChange={(e) => setPay(i, { checkDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
                    </>
                  )}
                  <IconButton size="small" aria-label={`Remove payment ${i + 1}`} onClick={() => setPayments(payments.filter((_, j) => j !== i))}>×</IconButton>
                </Stack>
              ))}
              <Stack direction="row" sx={{ gap: 2, alignItems: 'center' }}>
                <Button size="small" onClick={() => setPayments([...payments, { method: 'CHECK', amount: '', checkNo: '', checkBank: '', checkDate: today() }])}>Add payment</Button>
                <Typography variant="body2">Received {peso(paid)} of {peso(order.data.totalAmount)}</Typography>
                <Button variant="contained" disabled={collect.isPending} onClick={() => collect.mutate(undefined, { onSuccess: (r) => { setIssued(r); setPayments([{ method: 'CASH', amount: '', checkNo: '', checkBank: '', checkDate: today() }]) } })}>
                  Issue receipt
                </Button>
              </Stack>
            </>
          )}
        </Stack>
      )}
      <Typography variant="subtitle2" sx={{ mb: 1 }}>Undeposited receipts</Typography>
      <ReceiptTable receipts={undeposited.data ?? []} onCancel={setCancelling} />
      {cancelling && (
        <ReasonDialog open title={`Cancel receipt ${cancelling.receiptNo}`} confirmLabel="Request cancellation" danger busy={cancel.isPending} error={cancel.error}
          description="The Treasurer approves the cancellation. The receipt number stays on record as void and its journal is reversed; the order of payment opens again."
          onConfirm={(r) => cancel.mutate(r, { onSuccess: () => setCancelling(null) })} onClose={() => setCancelling(null)} />
      )}
    </>
  )
}

function ReceiptTable({ receipts, onCancel, select }: { receipts: Receipt[]; onCancel?: (r: Receipt) => void; select?: { selected: Set<string>; toggle: (id: string) => void } }) {
  const [docs, setDocs] = useState<Receipt | null>(null)
  return (
    <>
    {docs && (
      <Dialog open onClose={() => setDocs(null)} fullWidth maxWidth="md">
        <DialogTitle>Receipt {docs.receiptNo} · {docs.payorName}</DialogTitle>
        <DialogContent><SupportingDocuments ownerType="OFFICIAL_RECEIPT" ownerRef={docs.id} /></DialogContent>
        <DialogActions><Button onClick={() => setDocs(null)}>Close</Button></DialogActions>
      </Dialog>
    )}
    <Table size="small" aria-label="Receipts">
      <TableHead><TableRow>{select && <TableCell padding="checkbox" />}<TableCell>Receipt</TableCell><TableCell>Date</TableCell><TableCell>Order</TableCell><TableCell>Payor</TableCell><TableCell>Fund</TableCell><TableCell align="right">Cash</TableCell><TableCell align="right">Check</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
      <TableBody>
        {receipts.map((r) => (
          <TableRow key={r.id}>
            {select && <TableCell padding="checkbox"><Checkbox checked={select.selected.has(r.id)} onChange={() => select.toggle(r.id)} slotProps={{ input: { 'aria-label': `Select ${r.receiptNo}` } }} /></TableCell>}
            <TableCell sx={{ fontFamily: 'monospace' }}>{r.receiptNo}</TableCell><TableCell>{formatDate(r.receiptDate)}</TableCell>
            <TableCell sx={{ fontFamily: 'monospace' }}>{r.opNo}</TableCell><TableCell>{r.payorName}</TableCell><TableCell>{r.fundCode}</TableCell>
            <TableCell align="right">{peso(r.cash)}</TableCell><TableCell align="right">{peso(r.check)}</TableCell>
            <TableCell><StatusChip status={r.status} />{r.depositNo && <Typography variant="caption" sx={{ ml: 1 }}>{r.depositNo}</Typography>}</TableCell>
            <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
              <Button size="small" onClick={() => setDocs(r)}>Documents</Button>
              {onCancel && r.status === 'ISSUED' && !r.depositNo && <Button size="small" color="error" onClick={() => onCancel(r)}>Cancel</Button>}
            </TableCell>
          </TableRow>
        ))}
        {receipts.length === 0 && <TableRow><TableCell colSpan={select ? 10 : 9}>None.</TableCell></TableRow>}
      </TableBody>
    </Table>
    </>
  )
}

// --- deposits and register ---

function Deposits() {
  const { can } = useSession()
  const banks = useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') })
  const [bankId, setBankId] = useState('')
  const bank = (banks.data ?? []).find((b) => b.id === bankId)
  const undeposited = useQuery({ queryKey: ['cash-undeposited', bank?.fundCode], enabled: !!bank,
    queryFn: () => api<Receipt[]>(`/api/v1/cash/receipts/undeposited?fund=${bank!.fundCode}`) })
  const [selected, setSelected] = useState<Set<string>>(new Set())
  const [date, setDate] = useState(today())
  const [range, setRange] = useState({ from: today(), to: today() })
  const register = useQuery({ queryKey: ['cash-register', range], queryFn: () => api<CashRegister>(`/api/v1/cash/register?from=${range.from}&to=${range.to}`) })
  const deposit = useAction(() => api('/api/v1/cash/deposits', { method: 'POST', body: { bankAccountId: bankId, depositDate: date, receiptIds: [...selected] } }),
    [['cash-undeposited'], ['cash-register']])
  const toggle = (id: string) => setSelected((s) => { const n = new Set(s); if (n.has(id)) n.delete(id); else n.add(id); return n })
  const chosen = (undeposited.data ?? []).filter((r) => selected.has(r.id))
  return (
    <>
      <CoaReports reports={[{ type: 'REPORT_OF_COLLECTIONS', label: 'Report of Collections and Deposits (RCD)', dates: 'period' }]} />
      {can('cash:deposit:create') && (
        <Stack sx={{ mb: 3, gap: 2 }}>
          <Typography variant="subtitle2">New deposit</Typography>
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField select label="Bank account" value={bankId} onChange={(e) => { setBankId(e.target.value); setSelected(new Set()) }} sx={{ minWidth: 300 }}>
              {(banks.data ?? []).filter((b) => b.status === 'ACTIVE').map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName} {b.accountNumberMasked} ({b.fundCode})</MenuItem>)}
            </TextField>
            <TextField type="date" label="Deposit date" value={date} onChange={(e) => setDate(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          </Stack>
          <ErrorAlert error={deposit.error} />
          {bank && <ReceiptTable receipts={undeposited.data ?? []} select={{ selected, toggle }} />}
          {bank && (
            <Stack direction="row" sx={{ gap: 2, alignItems: 'center' }}>
              <Typography variant="body2">{chosen.length} receipt(s): cash {peso(chosen.reduce((s, r) => s + r.cash, 0))}, checks {peso(chosen.reduce((s, r) => s + r.check, 0))}</Typography>
              <Button variant="contained" disabled={deposit.isPending || chosen.length === 0} onClick={() => deposit.mutate(undefined, { onSuccess: () => setSelected(new Set()) })}>Record deposit</Button>
            </Stack>
          )}
        </Stack>
      )}
      <Typography variant="subtitle2">Collections and deposits register</Typography>
      <Stack direction="row" sx={{ gap: 2, my: 1 }}>
        <TextField type="date" label="From" value={range.from} onChange={(e) => setRange({ ...range, from: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="To" value={range.to} onChange={(e) => setRange({ ...range, to: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
      </Stack>
      <ErrorAlert error={register.error} />
      {register.data && (
        <>
          <Table size="small" aria-label="Totals by fund" sx={{ mb: 2 }}>
            <TableHead><TableRow><TableCell>Fund</TableCell><TableCell align="right">Cash</TableCell><TableCell align="right">Checks</TableCell><TableCell align="right">Collected</TableCell><TableCell align="right">Deposited</TableCell><TableCell align="right">Undeposited</TableCell></TableRow></TableHead>
            <TableBody>
              {register.data.totalsByFund.map((t) => (
                <TableRow key={t.fundCode}><TableCell>{t.fundCode}</TableCell><TableCell align="right">{peso(t.cash)}</TableCell><TableCell align="right">{peso(t.check)}</TableCell>
                  <TableCell align="right">{peso(t.collected)}</TableCell><TableCell align="right">{peso(t.deposited)}</TableCell><TableCell align="right">{peso(t.undeposited)}</TableCell></TableRow>
              ))}
              {register.data.totalsByFund.length === 0 && <TableRow><TableCell colSpan={6}>No collections in this range.</TableCell></TableRow>}
            </TableBody>
          </Table>
          <ReceiptTable receipts={register.data.receipts} />
          <Typography variant="subtitle2" sx={{ mt: 2 }}>Deposits</Typography>
          <Table size="small" aria-label="Deposits">
            <TableHead><TableRow><TableCell>Deposit slip</TableCell><TableCell>Date</TableCell><TableCell>Bank account</TableCell><TableCell>Fund</TableCell><TableCell>Receipts</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
            <TableBody>
              {register.data.deposits.map((d) => (
                <TableRow key={d.id}><TableCell sx={{ fontFamily: 'monospace' }}>{d.depositNo}</TableCell><TableCell>{formatDate(d.depositDate)}</TableCell><TableCell>{d.bankAccountCode}</TableCell>
                  <TableCell>{d.fundCode}</TableCell><TableCell>{d.receiptNos.join(', ')}</TableCell><TableCell align="right">{peso(d.totalAmount)}</TableCell></TableRow>
              ))}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}

// --- bank accounts ---

function BankAccounts() {
  const { can } = useSession()
  const banks = useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') })
  const [opening, setOpening] = useState(false)
  const [closing, setClosing] = useState<BankAccount | null>(null)
  const close = useAction((reason: string) => api(`/api/v1/cash/bank-accounts/${closing!.code}/close`, { method: 'POST', body: { reason } }), [['bank-accounts'], ['bank-account-requests']])
  // opening and closing requests still awaiting the Treasurer's approval
  const requests = useQuery({ queryKey: ['bank-account-requests'], queryFn: () => api<BankAccountRequest[]>('/api/v1/cash/bank-account-requests') })
  return (
    <>
      {can('cash:bank:manage') && <Button variant="contained" sx={{ mb: 2 }} onClick={() => setOpening(true)}>Open bank account</Button>}
      <ErrorAlert error={banks.error} />
      <Table size="small" aria-label="Bank accounts">
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Bank</TableCell><TableCell>Account</TableCell><TableCell>Type</TableCell><TableCell>Fund</TableCell><TableCell>Office</TableCell><TableCell>GL account</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(banks.data ?? []).map((b) => (
            <TableRow key={b.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{b.code}</TableCell><TableCell>{b.bankName}{b.branch ? `, ${b.branch}` : ''}</TableCell>
              <TableCell>{b.accountName}<div style={{ fontSize: 12 }}><MaskedNumber masked={b.accountNumberMasked} label={`number of ${b.code}`} revealUrl={`/api/v1/cash/bank-accounts/${b.id}/reveal`} permission="cash:bank:unmask" /></div></TableCell>
              <TableCell>{readableCode(b.accountType)}</TableCell><TableCell>{b.fundCode}</TableCell><TableCell>{b.orgUnitCode}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{b.glAccountCode}</TableCell><TableCell><StatusChip status={b.status} /></TableCell>
              <TableCell align="right">{b.status === 'ACTIVE' && can('cash:bank:manage') && <Button size="small" color="error" onClick={() => setClosing(b)}>Close</Button>}</TableCell>
            </TableRow>
          ))}
          {banks.data?.length === 0 && <TableRow><TableCell colSpan={9}>No bank accounts yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {(requests.data?.length ?? 0) > 0 && (
        <>
          <Typography variant="subtitle1" sx={{ mt: 3, mb: 1 }}>Awaiting approval</Typography>
          <Table size="small" aria-label="Bank account requests awaiting approval">
            <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Request</TableCell><TableCell>Reason</TableCell><TableCell>Requested</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
            <TableBody>
              {requests.data!.map((r) => (
                <TableRow key={r.id}>
                  <TableCell sx={{ fontFamily: 'monospace' }}>{r.code}</TableCell><TableCell>{r.kind === 'OPEN' ? 'Open the account' : 'Close the account'}</TableCell>
                  <TableCell>{r.reason}</TableCell><TableCell>{formatDateTime(r.requestedAt)}</TableCell><TableCell><StatusChip status={r.status} /></TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </>
      )}
      <ErrorAlert error={requests.error} />
      {opening && <BankDialog onClose={() => setOpening(false)} />}
      {closing && (
        <ReasonDialog open title={`Close ${closing.code}`} confirmLabel="Request closing" danger busy={close.isPending} error={close.error}
          description="The Treasurer approves the closing. The account and its history stay on record."
          onConfirm={(r) => close.mutate(r, { onSuccess: () => setClosing(null) })} onClose={() => setClosing(null)} />
      )}
    </>
  )
}

/** An opening or closing of a bank account waiting for approval (GET /cash/bank-account-requests). */
interface BankAccountRequest { id: string; code: string; kind: 'OPEN' | 'CLOSE'; status: string; reason: string; requestedAt: string }

function BankDialog({ onClose }: { onClose: () => void }) {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units') })
  const [a, setA] = useState({ code: '', bankName: '', branch: '', accountName: '', accountNumber: '', accountType: 'CURRENT', fundCode: '', orgUnitId: '', glAccountCode: '' })
  const [reason, setReason] = useState('')
  const set = (k: keyof typeof a) => (e: { target: { value: string } }) => setA({ ...a, [k]: e.target.value })
  const save = useAction(() => api('/api/v1/cash/bank-accounts', { method: 'POST', body: { account: a, reason } }), [['bank-accounts'], ['bank-account-requests']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Open bank account</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Code" value={a.code} onChange={set('code')} required helperText="e.g. HO-OPR-01" />
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="Bank" value={a.bankName} onChange={set('bankName')} required sx={{ flex: 1 }} />
            <TextField label="Branch" value={a.branch} onChange={set('branch')} sx={{ flex: 1 }} />
          </Stack>
          <TextField label="Account name" value={a.accountName} onChange={set('accountName')} required />
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="Account number" value={a.accountNumber} onChange={set('accountNumber')} required autoComplete="off" sx={{ flex: 2 }} />
            <TextField select label="Type" value={a.accountType} onChange={set('accountType')} sx={{ flex: 1 }}>
              <MenuItem value="CURRENT">Current</MenuItem><MenuItem value="SAVINGS">Savings</MenuItem>
            </TextField>
          </Stack>
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField select label="Fund" value={a.fundCode} onChange={set('fundCode')} required sx={{ flex: 1 }}>
              {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
            </TextField>
            <TextField select label="Owning office" value={a.orgUnitId} onChange={set('orgUnitId')} required sx={{ flex: 1 }}>
              {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
            </TextField>
          </Stack>
          <TextField label="GL cash-in-bank account" value={a.glAccountCode} onChange={set('glAccountCode')} required helperText="An active detail asset account used only by this bank account" />
          <TextField label="Reason / authority" value={reason} onChange={(e) => setReason(e.target.value)} required />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

// --- fund transfers ---

function Transfers() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['fund-transfers'], queryFn: () => api<FundTransfer[]>('/api/v1/cash/transfers') })
  const [creating, setCreating] = useState(false)
  return (
    <>
      {can('cash:transfer:request') && <Button variant="contained" sx={{ mb: 2 }} onClick={() => setCreating(true)}>Request transfer</Button>}
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Fund transfers">
        <TableHead><TableRow><TableCell>Requested</TableCell><TableCell>Date</TableCell><TableCell>From</TableCell><TableCell>To</TableCell><TableCell align="right">Amount</TableCell><TableCell>Purpose</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((t) => (
            <TableRow key={t.id}>
              <TableCell>{new Date(t.requestedAt).toLocaleDateString()}</TableCell><TableCell>{formatDate(t.transferDate)}</TableCell>
              <TableCell>{t.fromAccount} ({t.fromFund})</TableCell><TableCell>{t.toAccount} ({t.toFund})</TableCell>
              <TableCell align="right">{peso(t.amount)}</TableCell><TableCell>{t.reason}{t.reference && ` · ${t.reference}`}</TableCell>
              <TableCell><StatusChip status={t.status} /></TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={7}>No transfers.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <TransferDialog onClose={() => setCreating(false)} />}
    </>
  )
}

function TransferDialog({ onClose }: { onClose: () => void }) {
  const banks = useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') })
  const [f, setF] = useState({ fromAccountId: '', toAccountId: '', amount: '', transferDate: today(), reference: '', reason: '' })
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const save = useAction(() => api('/api/v1/cash/transfers', { method: 'POST', body: f }), [['fund-transfers']])
  const active = (banks.data ?? []).filter((b) => b.status === 'ACTIVE')
  const from = active.find((b) => b.id === f.fromAccountId)
  const to = active.find((b) => b.id === f.toAccountId)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Request fund transfer</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField select label="From" value={f.fromAccountId} onChange={set('fromAccountId')} required>
            {active.map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName} ({b.fundCode})</MenuItem>)}
          </TextField>
          <TextField select label="To" value={f.toAccountId} onChange={set('toAccountId')} required>
            {active.filter((b) => b.id !== f.fromAccountId).map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName} ({b.fundCode})</MenuItem>)}
          </TextField>
          {from && to && from.fundCode !== to.fundCode && (
            <Alert severity="info">Between funds: each fund's books still balance through the fund transfer posting rules (transfer out in {from.fundCode}, transfer in {to.fundCode}).</Alert>
          )}
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="Amount" value={f.amount} onChange={set('amount')} required slotProps={{ htmlInput: { inputMode: 'decimal' } }} sx={{ flex: 1 }} />
            <TextField type="date" label="Transfer date" value={f.transferDate} onChange={set('transferDate')} slotProps={{ inputLabel: { shrink: true } }} sx={{ flex: 1 }} />
          </Stack>
          <TextField label="Reference (e.g. bank advice no.)" value={f.reference} onChange={set('reference')} />
          <TextField label="Purpose" value={f.reason} onChange={set('reason')} required />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}
