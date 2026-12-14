import { useOfficeUnits } from '../app/offices'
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
import type { BankAccount, CashRegister, FundTransfer, OrderOfPayment, Receipt, Ref } from '../api/types'
import { OnlineCopy } from './OnlineCopy'
import { PrintButton } from '../app/PrintDocument'
import { ErrorAlert, MaskedNumber, PageHeader, ReasonDialog, formatDate, formatDateTime, readableCode, today, useAction } from '../app/components'
import { CoaReports } from '../app/PrintDocument'
import { SupportingDocuments } from '../app/SupportingDocuments'
import { useSession } from '../app/session'
import { draftTotals, peso } from './JournalsPage'
import { Investments } from './Investments'
import { PickField } from '../app/PickField'
import { HistoryButton, manilaTime, postedText } from '../app/DocumentHistory'
import { CoverageNote, useReportBy } from '../app/ReportBy'
import { ACCOUNTS, AccountField, useAccountNames } from '../app/AccountField'
import { useFundNames, useOfficeNames } from '../app/names'
import type { Currency } from './ForeignCurrencyPage'
import { TransferControls } from './TransferControls'
import { CardSettlements } from './CardSettlements'
import { CashierSessionPanel, CollectionSummaryReport, DenominationFields, DepositList, ReceiptsAndBankAccounts, changeDue, countTotal, piecesBody } from './CollectionDesk'
import { ScanField } from './PayablesScan'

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
    (can('cash:deposit:create') || can('cash:report:read')) && { id: 'receipts', label: 'Receipts and bank accounts' },
    (can('cash:deposit:create') || can('cash:report:read')) && { id: 'deposits', label: 'Deposits and register' },
    (can('cash:deposit:create') || can('cash:report:read')) && { id: 'cards', label: 'Card settlements' },
    can('cash:report:read') && { id: 'summary', label: 'Collection summary' },
    can('cash:bank:read') && { id: 'banks', label: 'Bank accounts' },
    (can('cash:transfer:request') || can('cash:report:read')) && { id: 'transfers', label: 'Fund transfers' },
    (can('cash:transfer:request') || can('cash:report:read')) && { id: 'investments', label: 'Investments' },
    (can('cash:limit:manage') || can('cash:report:read')) && { id: 'transfer-controls', label: 'Transfer controls' },
  ].filter(Boolean) as { id: string; label: string }[]
  const tab = tabs.some((t) => t.id === params.get('tab')) ? params.get('tab')! : tabs[0]?.id
  return (
    <>
      <PageHeader title="Cash management"
        subtitle="Orders of payment, collection at the counter, deposits, bank accounts and transfers between them. Every receipt, deposit and transfer posts to the ledger as it happens."
        actions={<ScanField />} />
      <Tabs value={tab ?? false} onChange={(_, v) => setParams({ tab: v })} sx={{ mb: 2 }}>
        {tabs.map((t) => <Tab key={t.id} value={t.id} label={t.label} />)}
      </Tabs>
      {tab === 'orders' && <Orders />}
      {tab === 'cashier' && <Cashier />}
      {tab === 'receipts' && <ReceiptsAndBankAccounts key={`${params.get('fund') ?? ''}:${params.get('date') ?? ''}`} initialFund={params.get('fund') ?? undefined} initialDate={params.get('date') ?? undefined} />}
      {tab === 'deposits' && <Deposits />}
      {tab === 'cards' && <CardSettlements />}
      {tab === 'summary' && <CollectionSummaryReport onOpenFund={(fund) => setParams({ tab: 'receipts', fund })} />}
      {tab === 'banks' && <BankAccounts />}
      {tab === 'transfers' && <Transfers />}
      {tab === 'investments' && <Investments />}
      {tab === 'transfer-controls' && <TransferControls />}
    </>
  )
}

// --- orders of payment ---

function Orders() {
  const { can } = useSession()
  const fundName = useFundNames()
  const [status, setStatus] = useState('')
  const orders = useQuery({ queryKey: ['cash-orders', status], queryFn: () => api<OrderOfPayment[]>(`/api/v1/cash/orders${status ? `?status=${status}` : ''}`) })
  const [creating, setCreating] = useState(false)
  const [cancelling, setCancelling] = useState<OrderOfPayment | null>(null)
  const cancel = useAction((reason: string) => api(`/api/v1/cash/orders/${cancelling!.id}/cancel`, { method: 'POST', body: { reason } }), [['cash-orders']])
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        {can('cash:op:issue') && <Button variant="contained" onClick={() => setCreating(true)}>New order of payment</Button>}
        <PickField size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">Any</MenuItem><MenuItem value="OPEN">Open</MenuItem><MenuItem value="PAID">Paid</MenuItem><MenuItem value="CANCELLED">Cancelled</MenuItem>
        </PickField>
      </Stack>
      <ErrorAlert error={orders.error} />
      <Table size="small" aria-label="Orders of payment">
        <TableHead><TableRow><TableCell>Number</TableCell><TableCell>Date</TableCell><TableCell>Payor</TableCell><TableCell>Fund</TableCell><TableCell>Charges</TableCell><TableCell align="right">Amount</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(orders.data ?? []).map((o) => (
            <TableRow key={o.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{o.opNo}</TableCell><TableCell>{formatDate(o.opDate)}</TableCell>
              <TableCell>{o.payorName}</TableCell><TableCell>{fundName(o.fundCode)}</TableCell>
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
  const units = useOfficeUnits() // a branch user picks only their offices (Inc 167)
  const natures = useQuery({ queryKey: ['cash-natures'], queryFn: () => api<string[]>('/api/v1/cash/natures') })
  const [form, setForm] = useState({ fundCode: '', orgUnitId: units.defaultId, payorName: '', payorAddress: '', payorTin: '', payorEmail: '', reference: '' })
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
            <PickField label="Fund" value={form.fundCode} onChange={set('fundCode')} sx={{ flex: 1 }} required>
              {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
            </PickField>
            <PickField label="Collecting office" value={form.orgUnitId} onChange={set('orgUnitId')} sx={{ flex: 1 }} required>
              {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
            </PickField>
          </Stack>
          <TextField label="Payor name" value={form.payorName} onChange={set('payorName')} required />
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="Payor address" value={form.payorAddress} onChange={set('payorAddress')} sx={{ flex: 2 }} />
            <TextField label="Payor TIN" value={form.payorTin} onChange={set('payorTin')} sx={{ flex: 1 }} />
          </Stack>
          <TextField label="Payor e-mail address" value={form.payorEmail} onChange={set('payorEmail')} helperText="The receipt is e-mailed here as an electronic invoice (optional)" slotProps={{ htmlInput: { maxLength: 254 } }} />
          <TextField label="Reference" value={form.reference} onChange={set('reference')} />
          <Table size="small">
            <TableHead><TableRow><TableCell>Nature of collection</TableCell><TableCell>Particulars</TableCell><TableCell>Amount</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {lines.map((l, i) => (
                <TableRow key={i}>
                  <TableCell><PickField size="small" value={l.nature} onChange={(e) => setLine(i, { nature: e.target.value })} sx={{ minWidth: 200 }} aria-label="Nature">
                    {(natures.data ?? []).map((n) => <MenuItem key={n} value={n}>{n}</MenuItem>)}
                  </PickField></TableCell>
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

interface PaymentLine {
  method: string; amount: string; checkNo: string; checkBank: string; checkDate: string
  cardBrand: string; cardLast4: string; terminalId: string; approvalCode: string; transferBank: string; transferRef: string; transferDate: string; creditedAccountId: string
}
const NO_OTHER = { cardBrand: 'VISA', cardLast4: '', terminalId: '', approvalCode: '', transferBank: '', transferRef: '', transferDate: today(), creditedAccountId: '' }
const CARD_BRANDS: [string, string][] = [['VISA', 'Visa'], ['MASTERCARD', 'Mastercard'], ['JCB', 'JCB'], ['AMEX', 'American Express'], ['UNIONPAY', 'UnionPay'], ['BANCNET', 'BancNet'], ['OTHER', 'Other']]

/** The fields of one payment the server takes for its method (increment 102: card and bank transfer beside cash and check). */
function paymentBody(p: PaymentLine) {
  switch (p.method) {
    case 'CASH': return { method: 'CASH', amount: p.amount }
    case 'CHECK': return { method: 'CHECK', amount: p.amount, checkNo: p.checkNo, checkBank: p.checkBank, checkDate: p.checkDate }
    case 'CARD': return { method: 'CARD', amount: p.amount, cardBrand: p.cardBrand, cardLast4: p.cardLast4, terminalId: p.terminalId, approvalCode: p.approvalCode }
    default: return { method: 'BANK_TRANSFER', amount: p.amount, transferBank: p.transferBank, transferRef: p.transferRef, transferDate: p.transferDate, creditedAccountId: p.creditedAccountId || null }
  }
}

function Cashier() {
  const [opNo, setOpNo] = useState('')
  const [lookup, setLookup] = useState('')
  const order = useQuery({ queryKey: ['cash-order', lookup], enabled: !!lookup, retry: false, queryFn: () => api<OrderOfPayment>(`/api/v1/cash/orders/${encodeURIComponent(lookup)}`) })
  const undeposited = useQuery({ queryKey: ['cash-undeposited'], queryFn: () => api<Receipt[]>('/api/v1/cash/receipts/undeposited') })
  const [payments, setPayments] = useState<PaymentLine[]>([{ method: 'CASH', amount: '', checkNo: '', checkBank: '', checkDate: today(), ...NO_OTHER }])
  const banks = useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') })
  const [issued, setIssued] = useState<Receipt | null>(null)
  const [cancelling, setCancelling] = useState<Receipt | null>(null)
  const [tendered, setTendered] = useState('')
  const collect = useAction(() => api<Receipt>('/api/v1/cash/receipts', {
    method: 'POST',
    body: { opNo: lookup, payments: payments.map(paymentBody), cashTendered: tendered.trim() || null },
  }), [['cash-orders'], ['cash-undeposited'], ['cash-order', lookup], ['cashier-session']])
  const cancel = useAction((reason: string) => api(`/api/v1/cash/receipts/${cancelling!.id}/cancel`, { method: 'POST', body: { reason } }), [['cash-undeposited']])
  const setPay = (i: number, patch: Partial<PaymentLine>) => setPayments(payments.map((p, j) => (j === i ? { ...p, ...patch } : p)))
  const paid = draftTotals(payments.map((p) => ({ debit: p.amount, credit: '' }))).debit
  const cashPart = draftTotals(payments.filter((p) => p.method === 'CASH').map((p) => ({ debit: p.amount, credit: '' }))).debit
  const change = changeDue(tendered, cashPart)
  return (
    <>
      <CashierSessionPanel />
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        <TextField label="Order of payment number" value={opNo} onChange={(e) => setOpNo(e.target.value)} onKeyDown={(e) => e.key === 'Enter' && setLookup(opNo.trim())} />
        <Button variant="outlined" onClick={() => { setIssued(null); setLookup(opNo.trim()) }}>Find</Button>
      </Stack>
      <ErrorAlert error={order.error ?? collect.error} />
      {issued && <Alert severity="success" sx={{ mb: 2 }} action={<PrintButton type="CASH_RECEIPT_BIR" docRef={issued.id} label="Print (BIR format)" title={`Receipt ${issued.receiptNo}`} />}>Receipt {issued.receiptNo} issued to {issued.payorName} for {peso(issued.totalAmount)}.{issued.online?.email ? ` It is being e-mailed to ${issued.online.email}.` : ''}</Alert>}
      {order.data && !issued && (
        <Stack sx={{ mb: 3, p: 2, border: 1, borderColor: 'divider', borderRadius: 1, gap: 1 }}>
          <Typography variant="subtitle1">{order.data.opNo} · {order.data.payorName} · {peso(order.data.totalAmount)} <StatusChip status={order.data.status} /></Typography>
          <Typography variant="body2" color="text.secondary">{order.data.lines.map((l) => `${l.nature} ${peso(l.amount)}`).join(' · ')}</Typography>
          {order.data.status === 'OPEN' && (
            <>
              {payments.map((p, i) => (
                <Stack key={i} direction="row" sx={{ gap: 1, alignItems: 'center', flexWrap: 'wrap' }}>
                  <PickField size="small" value={p.method} onChange={(e) => setPay(i, { method: e.target.value })} aria-label="Payment method">
                    <MenuItem value="CASH">Cash</MenuItem><MenuItem value="CHECK">Check</MenuItem>
                    <MenuItem value="CARD">Card</MenuItem><MenuItem value="BANK_TRANSFER">Bank transfer</MenuItem>
                  </PickField>
                  <TextField size="small" label="Amount" value={p.amount} onChange={(e) => setPay(i, { amount: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
                  {p.method === 'CHECK' && (
                    <>
                      <TextField size="small" label="Check no." value={p.checkNo} onChange={(e) => setPay(i, { checkNo: e.target.value })} />
                      <TextField size="small" label="Bank" value={p.checkBank} onChange={(e) => setPay(i, { checkBank: e.target.value })} />
                      <TextField size="small" type="date" label="Check date" value={p.checkDate} onChange={(e) => setPay(i, { checkDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
                    </>
                  )}
                  {p.method === 'CARD' && (
                    <>
                      <PickField size="small" label="Card" value={p.cardBrand} onChange={(e) => setPay(i, { cardBrand: e.target.value })} sx={{ minWidth: 140 }}>
                        {CARD_BRANDS.map(([v, l]) => <MenuItem key={v} value={v}>{l}</MenuItem>)}
                      </PickField>
                      <TextField size="small" label="Last 4 digits" value={p.cardLast4} sx={{ maxWidth: 120 }}
                        onChange={(e) => setPay(i, { cardLast4: e.target.value.replace(/\D/g, '').slice(0, 4) })}
                        helperText="Never the full card number" slotProps={{ htmlInput: { inputMode: 'numeric', maxLength: 4 } }} />
                      <TextField size="small" label="Terminal ID" value={p.terminalId} onChange={(e) => setPay(i, { terminalId: e.target.value })} />
                      <TextField size="small" label="Approval code" value={p.approvalCode} onChange={(e) => setPay(i, { approvalCode: e.target.value })} />
                    </>
                  )}
                  {p.method === 'BANK_TRANSFER' && (
                    <>
                      <TextField size="small" label="From bank or e-wallet" value={p.transferBank} onChange={(e) => setPay(i, { transferBank: e.target.value })} />
                      <TextField size="small" label="Reference no." value={p.transferRef} onChange={(e) => setPay(i, { transferRef: e.target.value })} />
                      <TextField size="small" type="date" label="Transfer date" value={p.transferDate} onChange={(e) => setPay(i, { transferDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
                      <PickField size="small" label="PCSO account credited" value={p.creditedAccountId} onChange={(e) => setPay(i, { creditedAccountId: e.target.value })} sx={{ minWidth: 220 }}>
                        {(banks.data ?? []).filter((b) => b.status === 'ACTIVE' && b.fundCode === order.data!.fundCode && (b.currency ?? 'PHP') === 'PHP')
                          .map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName}</MenuItem>)}
                      </PickField>
                    </>
                  )}
                  <IconButton size="small" aria-label={`Remove payment ${i + 1}`} onClick={() => setPayments(payments.filter((_, j) => j !== i))}>×</IconButton>
                </Stack>
              ))}
              <Stack direction="row" sx={{ gap: 2, alignItems: 'center' }}>
                <Button size="small" onClick={() => setPayments([...payments, { method: 'CHECK', amount: '', checkNo: '', checkBank: '', checkDate: today(), ...NO_OTHER }])}>Add payment</Button>
                <Typography variant="body2">Received {peso(paid)} of {peso(order.data.totalAmount)}</Typography>
                {cashPart > 0 && <TextField size="small" label="Cash tendered" value={tendered} onChange={(e) => setTendered(e.target.value)} sx={{ maxWidth: 160 }}
                  helperText={tendered.trim() ? (change == null ? 'Less than the cash due' : `Change ${peso(change)}`) : 'When change is due'} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />}
                <Button variant="contained" disabled={collect.isPending} onClick={() => collect.mutate(undefined, { onSuccess: (r) => { setIssued(r); setTendered(''); setPayments([{ method: 'CASH', amount: '', checkNo: '', checkBank: '', checkDate: today(), ...NO_OTHER }]) } })}>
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
  const fundName = useFundNames()
  const [docs, setDocs] = useState<Receipt | null>(null)
  const [online, setOnline] = useState<string | null>(null)
  return (
    <>
    {online && <ReceiptOnlineDialog id={online} onClose={() => setOnline(null)} />}
    {docs && (
      <Dialog open onClose={() => setDocs(null)} fullWidth maxWidth="md">
        <DialogTitle>Receipt {docs.receiptNo} · {docs.payorName}</DialogTitle>
        <DialogContent><SupportingDocuments ownerType="OFFICIAL_RECEIPT" ownerRef={docs.id} /></DialogContent>
        <DialogActions><Button onClick={() => setDocs(null)}>Close</Button></DialogActions>
      </Dialog>
    )}
    <Table size="small" aria-label="Receipts">
      <TableHead><TableRow>{select && <TableCell padding="checkbox" />}<TableCell>Receipt</TableCell><TableCell>Date</TableCell><TableCell>Order</TableCell><TableCell>Payor</TableCell><TableCell>Fund</TableCell><TableCell align="right">Cash</TableCell><TableCell align="right">Check</TableCell><TableCell align="right">Card or transfer</TableCell><TableCell>Status</TableCell><TableCell>Issued on</TableCell><TableCell>Posted on</TableCell><TableCell /></TableRow></TableHead>
      <TableBody>
        {receipts.map((r) => (
          <TableRow key={r.id}>
            {select && <TableCell padding="checkbox"><Checkbox checked={select.selected.has(r.id)} onChange={() => select.toggle(r.id)} slotProps={{ input: { 'aria-label': `Select ${r.receiptNo}` } }} /></TableCell>}
            <TableCell sx={{ fontFamily: 'monospace' }}>{r.receiptNo}</TableCell><TableCell>{formatDate(r.receiptDate)}</TableCell>
            <TableCell sx={{ fontFamily: 'monospace' }}>{r.opNo}</TableCell><TableCell>{r.payorName}</TableCell><TableCell>{fundName(r.fundCode)}</TableCell>
            <TableCell align="right">{peso(r.cash)}</TableCell><TableCell align="right">{peso(r.check)}</TableCell>
            <TableCell align="right">{peso((r.card ?? 0) + (r.bankTransfer ?? 0))}</TableCell>
            <TableCell><StatusChip status={r.status} />{r.depositNo && <Typography variant="caption" sx={{ ml: 1 }}>{r.depositNo}</Typography>}</TableCell>
            <TableCell sx={{ whiteSpace: 'nowrap' }}>{r.issuedAt ? manilaTime(r.issuedAt) : ''}</TableCell>
            <TableCell sx={{ whiteSpace: 'nowrap' }}>{postedText(r.journalNo, r.postedAt)}</TableCell>
            <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
              <HistoryButton types={['CASH_RECEIPT', 'CASH_RECEIPT_CANCEL']} refs={[r.id, r.receiptNo]} title={`Receipt ${r.receiptNo}`} />
              <PrintButton size="small" type="CASH_RECEIPT_BIR" docRef={r.id} label="Print" title={`Receipt ${r.receiptNo}`} />
              <Button size="small" onClick={() => setOnline(r.id)}>E-invoice</Button>
              <Button size="small" onClick={() => setDocs(r)}>Documents</Button>
              {onCancel && r.status === 'ISSUED' && !r.depositNo && <Button size="small" color="error" onClick={() => onCancel(r)}>Cancel</Button>}
            </TableCell>
          </TableRow>
        ))}
        {receipts.length === 0 && <TableRow><TableCell colSpan={select ? 12 : 11}>None.</TableCell></TableRow>}
      </TableBody>
    </Table>
    </>
  )
}

/** The receipt as an e-invoice (RMC 98-2026): the payor's online copy, the e-mail that carried it, and where the BIR has it. */
function ReceiptOnlineDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const { can } = useSession()
  const receipt = useQuery({ queryKey: ['cash-receipt', id], queryFn: () => api<Receipt>(`/api/v1/cash/receipts/${id}`) })
  const send = useAction((email: string) => api<Receipt>(`/api/v1/cash/receipts/${id}/send`, { method: 'POST', body: { email: email || null } }), [['cash-receipt', id]])
  const r = receipt.data
  const o = r?.online
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Receipt {r?.receiptNo} as an e-invoice</DialogTitle>
      <DialogContent>
        <ErrorAlert error={receipt.error} />
        {r && !o && <Typography variant="body2">This receipt was issued before receipts became electronic invoices.</Typography>}
        {o && (
          <>
            <Typography variant="body2">BIR EIS: <b>{o.birStatus === 'SENT' ? 'Sent, awaiting the BIR' : readableCode(o.birStatus)}</b>{o.eisUniqueIds ? ` · EIS unique ID ${o.eisUniqueIds.replace(/,/g, ', ')}` : ''}</Typography>
            {o.birMessage && <Typography variant="body2" color="text.secondary">{o.birMessage}</Typography>}
            <OnlineCopy who="payor" canSend={can('cash:receipt:issue')} busy={send.isPending} error={send.error} onSend={(to, done) => send.mutate(to, { onSuccess: done })}
              copy={{ url: o.url, email: o.email, status: o.emailStatus, error: o.emailError, sentAt: o.sentAt, viewCount: o.viewCount, cancelled: r?.status === 'CANCELLED' }} />
          </>
        )}
      </DialogContent>
      <DialogActions>{r && <PrintButton type="CASH_RECEIPT_BIR" docRef={r.id} label="Print (BIR format)" title={`Receipt ${r.receiptNo}`} />}<Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

// --- deposits and register ---

function Deposits() {
  const { can } = useSession()
  const fundName = useFundNames()
  const banks = useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') })
  const [bankId, setBankId] = useState('')
  const bank = (banks.data ?? []).find((b) => b.id === bankId)
  const undeposited = useQuery({ queryKey: ['cash-undeposited', bank?.fundCode], enabled: !!bank,
    queryFn: () => api<Receipt[]>(`/api/v1/cash/receipts/undeposited?fund=${bank!.fundCode}`) })
  const [selected, setSelected] = useState<Set<string>>(new Set())
  const [pieces, setPieces] = useState<Record<string, string>>({})
  const [recorded, setRecorded] = useState<{ id: string; depositNo: string } | null>(null)
  const [date, setDate] = useState(today())
  const [range, setRange] = useState({ from: today(), to: today() })
  // TOR 1.2, 1.4: the register of the offices under a sector, region, branch … (receipts by the collecting office, deposits by the bank account's)
  const by = useReportBy(range.to)
  const register = useQuery({ queryKey: ['cash-register', range, by.param], queryFn: () => api<CashRegister>(`/api/v1/cash/register?from=${range.from}&to=${range.to}${by.param}`) })
  const deposit = useAction(() => api<{ id: string; depositNo: string }>('/api/v1/cash/deposits', { method: 'POST', body: { bankAccountId: bankId, depositDate: date, receiptIds: [...selected],
    denominations: piecesBody(pieces) } }), [['cash-undeposited'], ['cash-register'], ['cash-deposit-rows'], ['cash-receipt-rows'], ['cashier-session']])
  const toggle = (id: string) => setSelected((s) => { const n = new Set(s); if (n.has(id)) n.delete(id); else n.add(id); return n })
  const chosen = (undeposited.data ?? []).filter((r) => selected.has(r.id))
  return (
    <>
      <CoaReports reports={[{ type: 'REPORT_OF_COLLECTIONS', label: 'Report of Collections and Deposits (RCD)', dates: 'period', byDimension: true }]} />
      {can('cash:deposit:create') && (
        <Stack sx={{ mb: 3, gap: 2 }}>
          <Typography variant="subtitle2">New deposit</Typography>
          <Stack direction="row" sx={{ gap: 2 }}>
            <PickField label="Bank account" value={bankId} onChange={(e) => { setBankId(e.target.value); setSelected(new Set()) }} sx={{ minWidth: 300 }}>
              {(banks.data ?? []).filter((b) => b.status === 'ACTIVE').map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName} {b.accountNumberMasked} ({fundName(b.fundCode)})</MenuItem>)}
            </PickField>
            <TextField type="date" label="Deposit date" value={date} onChange={(e) => setDate(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          </Stack>
          <ErrorAlert error={deposit.error} />
          {recorded && <Alert severity="success" onClose={() => setRecorded(null)} action={<PrintButton type="DEPOSIT_SLIP" docRef={recorded.id} label="Print deposit slip" title={`Deposit slip ${recorded.depositNo}`} />}>
            Deposit {recorded.depositNo} recorded. Print the slip for the bank, then record the bank's validation under Deposit slips below.</Alert>}
          {bank && <ReceiptTable receipts={undeposited.data ?? []} select={{ selected, toggle }} />}
          {bank && chosen.some((r) => r.cash > 0) && (
            <Stack sx={{ gap: 1 }}>
              <Typography variant="body2">Bills and coins for the slip (optional; they must add up to the cash of {peso(chosen.reduce((s, r) => s + r.cash, 0))}, now {peso(countTotal(pieces))})</Typography>
              <DenominationFields pieces={pieces} onChange={setPieces} label="Cash deposited by bill and coin" />
            </Stack>
          )}
          {bank && (
            <Stack direction="row" sx={{ gap: 2, alignItems: 'center' }}>
              <Typography variant="body2">{chosen.length} receipt(s): cash {peso(chosen.reduce((s, r) => s + r.cash, 0))}, checks {peso(chosen.reduce((s, r) => s + r.check, 0))}</Typography>
              <Button variant="contained" disabled={deposit.isPending || chosen.length === 0} onClick={() => deposit.mutate(undefined, { onSuccess: (d) => { setSelected(new Set()); setPieces({}); setRecorded(d) } })}>Record deposit</Button>
            </Stack>
          )}
        </Stack>
      )}
      <Typography variant="subtitle2">Deposit slips</Typography>
      <DepositList />
      <Typography variant="subtitle2" sx={{ mt: 3 }}>Collections and deposits register</Typography>
      <Stack direction="row" sx={{ gap: 2, my: 1 }}>
        <TextField type="date" label="From" value={range.from} onChange={(e) => setRange({ ...range, from: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="To" value={range.to} onChange={(e) => setRange({ ...range, to: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        {by.field}
      </Stack>
      <CoverageNote coverage={register.data?.coverage} />
      <ErrorAlert error={register.error} />
      {register.data && (
        <>
          <Table size="small" aria-label="Totals by fund" sx={{ mb: 2 }}>
            <TableHead><TableRow><TableCell>Fund</TableCell><TableCell align="right">Cash</TableCell><TableCell align="right">Checks</TableCell><TableCell align="right">Collected</TableCell><TableCell align="right">Deposited</TableCell><TableCell align="right">Undeposited</TableCell></TableRow></TableHead>
            <TableBody>
              {register.data.totalsByFund.map((t) => (
                <TableRow key={t.fundCode}><TableCell>{fundName(t.fundCode)}</TableCell><TableCell align="right">{peso(t.cash)}</TableCell><TableCell align="right">{peso(t.check)}</TableCell>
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
                  <TableCell>{fundName(d.fundCode)}</TableCell><TableCell>{d.receiptNos.join(', ')}</TableCell><TableCell align="right">{peso(d.totalAmount)}</TableCell></TableRow>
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
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const accountNames = useAccountNames()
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
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Bank</TableCell><TableCell>Account</TableCell><TableCell>Type</TableCell><TableCell>Currency</TableCell><TableCell>Fund</TableCell><TableCell>Office</TableCell><TableCell>GL account</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(banks.data ?? []).map((b) => (
            <TableRow key={b.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{b.code}</TableCell><TableCell>{b.bankName}{b.branch ? `, ${b.branch}` : ''}</TableCell>
              <TableCell>{b.accountName}<div style={{ fontSize: 12 }}><MaskedNumber masked={b.accountNumberMasked} label={`number of ${b.code}`} revealUrl={`/api/v1/cash/bank-accounts/${b.id}/reveal`} permission="cash:bank:unmask" /></div></TableCell>
              <TableCell>{readableCode(b.accountType)}</TableCell><TableCell>{b.currency ?? 'PHP'}</TableCell><TableCell>{fundName(b.fundCode)}</TableCell><TableCell>{officeName(b.orgUnitCode)}</TableCell>
              <TableCell><span style={{ fontFamily: 'monospace' }}>{b.glAccountCode}</span> {accountNames.get(b.glAccountCode) ?? ''}</TableCell><TableCell><StatusChip status={b.status} /></TableCell>
              <TableCell align="right">{b.status === 'ACTIVE' && can('cash:bank:manage') && <Button size="small" color="error" onClick={() => setClosing(b)}>Close</Button>}</TableCell>
            </TableRow>
          ))}
          {banks.data?.length === 0 && <TableRow><TableCell colSpan={10}>No bank accounts yet.</TableCell></TableRow>}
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
  const units = useOfficeUnits() // a branch user picks only their offices (Inc 167)
  const [a, setA] = useState({ code: '', bankName: '', branch: '', accountName: '', accountNumber: '', accountType: 'CURRENT', fundCode: '', orgUnitId: units.defaultId, glAccountCode: '', currency: 'PHP' })
  const [reason, setReason] = useState('')
  const { can } = useSession()
  const currencies = useQuery({ queryKey: ['fx-currencies'], enabled: can('acct:fx:read'), queryFn: () => api<Currency[]>('/api/v1/accounting/fx/currencies') })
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
            <PickField label="Type" value={a.accountType} onChange={set('accountType')} sx={{ flex: 1 }}>
              <MenuItem value="CURRENT">Current</MenuItem><MenuItem value="SAVINGS">Savings</MenuItem>
            </PickField>
            <PickField label="Currency" value={a.currency} onChange={set('currency')} sx={{ flex: 1 }}>
              <MenuItem value="PHP">Philippine peso</MenuItem>
              {(currencies.data ?? []).filter((c) => c.code !== 'PHP' && c.active).map((c) => <MenuItem key={c.code} value={c.code}>{c.name} ({c.code})</MenuItem>)}
            </PickField>
          </Stack>
          {a.currency !== 'PHP' && <Alert severity="info">A {a.currency} account: its GL account (e.g. 10103020 Cash in Bank-Foreign Currency) keeps the {a.currency} balance with the peso amount, checks drawn on it are in {a.currency}, and it is revalued at period end. Fund transfers and deposits of collections stay in pesos.</Alert>}
          <Stack direction="row" sx={{ gap: 2 }}>
            <PickField label="Fund" value={a.fundCode} onChange={set('fundCode')} required sx={{ flex: 1 }}>
              {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
            </PickField>
            <PickField label="Owning office" value={a.orgUnitId} onChange={set('orgUnitId')} required sx={{ flex: 1 }}>
              {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
            </PickField>
          </Stack>
          <AccountField label="GL cash-in-bank account" value={a.glAccountCode} onChange={(code) => set('glAccountCode')({ target: { value: code } })} rule={ACCOUNTS.asset} required size="medium" width="100%" helperText="An active detail asset account used only by this bank account" />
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
        <TableHead><TableRow><TableCell>Requested</TableCell><TableCell>Date</TableCell><TableCell>From</TableCell><TableCell>To</TableCell><TableCell align="right">Amount</TableCell><TableCell>Purpose</TableCell><TableCell>Status</TableCell><TableCell>Approved on</TableCell><TableCell>Posted on</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((t) => (
            <TableRow key={t.id}>
              <TableCell>{new Date(t.requestedAt).toLocaleDateString()}</TableCell><TableCell>{formatDate(t.transferDate)}</TableCell>
              <TableCell>{t.fromAccount} ({t.fromFund})</TableCell><TableCell>{t.toAccount} ({t.toFund})</TableCell>
              <TableCell align="right">{peso(t.amount)}</TableCell><TableCell>{t.reason}{t.reference && ` · ${t.reference}`}</TableCell>
              <TableCell><StatusChip status={t.status} /></TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{t.decidedAt ? manilaTime(t.decidedAt) : ''}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{postedText(t.journalNo, t.postedAt)}</TableCell>
              <TableCell align="right"><HistoryButton types={['CASH_FUND_TRANSFER']} refs={[t.id]} title={`Transfer from ${t.fromAccount} to ${t.toAccount}`} /></TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={10}>No transfers.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <TransferDialog onClose={() => setCreating(false)} />}
    </>
  )
}

function TransferDialog({ onClose }: { onClose: () => void }) {
  const fundName = useFundNames()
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
          <PickField label="From" value={f.fromAccountId} onChange={set('fromAccountId')} required>
            {active.map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName} ({fundName(b.fundCode)})</MenuItem>)}
          </PickField>
          <PickField label="To" value={f.toAccountId} onChange={set('toAccountId')} required>
            {active.filter((b) => b.id !== f.fromAccountId).map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName} ({fundName(b.fundCode)})</MenuItem>)}
          </PickField>
          {from && to && from.fundCode !== to.fundCode && (
            <Alert severity="info">Between funds: each fund's books still balance through the fund transfer posting rules (transfer out in {fundName(from.fundCode)}, transfer in {fundName(to.fundCode)}).</Alert>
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
