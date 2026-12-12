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
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'
import { PenaltyPanel } from './Penalty'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link as RouterLink } from 'react-router'
import { api } from '../api/client'
import type { BillingAgeRow, MatchExceptionReport, OpenOrder, SupplierInvoice } from '../api/types'
import { ErrorAlert, ReasonDialog, formatDate, today, useAction } from '../app/components'
import { SupportingDocuments } from '../app/SupportingDocuments'
import { useFundNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'
import { useReportBy } from '../app/ReportBy'

const STATUS_COLOR: Record<string, 'default' | 'info' | 'success' | 'warning' | 'error'> = {
  DRAFT: 'default', PENDING_APPROVAL: 'info', APPROVED: 'success', VOUCHERED: 'info', PAID: 'success', REJECTED: 'error', CANCELLED: 'default',
}

const EXCEPTION_LABELS: Record<string, string> = {
  QTY_NOT_RECEIVED: 'Not received',
  PRICE_VARIANCE: 'Price differs from PO',
  TOTAL_MISMATCH: 'Total does not agree',
  DISCOUNT_TOO_LARGE: 'Discount too large',
  SUPPLIER_NOT_ACTIVE: 'Supplier not active',
}

export const exceptionLabel = (code: string) => EXCEPTION_LABELS[code] ?? code

export interface InvoiceLineDraft { poLineId: number; include: boolean; quantity: string; unitPrice: string; discount: string }

/** Pre-fills an invoice from the PO (TOR 13.2): every line with something accepted and not yet invoiced, at the PO price. */
export function invoiceLines(order: Pick<OpenOrder, 'lines'>): InvoiceLineDraft[] {
  return order.lines.map((l) => ({ poLineId: l.poLineId, include: l.open > 0, quantity: l.open > 0 ? String(l.open) : '', unitPrice: String(l.unitPrice), discount: '' }))
}

/** What the drafted lines come to at their invoiced prices, rounded to centavos per line, less their discounts. */
export function linesTotal(lines: InvoiceLineDraft[]): number {
  const cents = lines.filter((l) => l.include)
    .reduce((t, l) => t + Math.round((Number(l.quantity) || 0) * (Number(l.unitPrice) || 0) * 100) - Math.round((Number(l.discount) || 0) * 100), 0)
  return cents / 100
}

function StatusChip({ status }: { status: string }) {
  return <Chip size="small" color={STATUS_COLOR[status] ?? 'default'} label={status.replace('_', ' ').toLowerCase()} />
}

function MatchChip({ match }: { match: string | null }) {
  if (!match) return null
  return <Chip size="small" variant="outlined" color={match === 'MATCHED' ? 'success' : 'error'} label={match === 'MATCHED' ? 'matched' : 'exceptions'} />
}

export function SupplierInvoices({ openId, onOpen }: { openId: string | null; onOpen: (id: string | null) => void }) {
  const { can } = useSession()
  const [status, setStatus] = useState('')
  const list = useQuery({ queryKey: ['ap-invoices', status], queryFn: () => api<SupplierInvoice[]>(`/api/v1/ap/invoices${status ? `?status=${status}` : ''}`) })
  const [picking, setPicking] = useState(false)
  const [editing, setEditing] = useState<{ order: string; invoice: SupplierInvoice | null } | null>(null)
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        Supplier invoices are matched with their purchase order and the accepted deliveries. A matched invoice goes to the Department Manager; its approval
        posts the AP clearing entry, and the voucher is prepared from it without charging the budget again.
      </Typography>
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        {can('ap:invoice:create') && <Button variant="contained" onClick={() => setPicking(true)}>New invoice from a PO</Button>}
        <PickField size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 180 }}>
          <MenuItem value="">Any</MenuItem>
          {Object.keys(STATUS_COLOR).map((s) => <MenuItem key={s} value={s}>{s.replace('_', ' ').toLowerCase()}</MenuItem>)}
        </PickField>
      </Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Supplier invoices">
        <TableHead><TableRow><TableCell>Invoice</TableCell><TableCell>Date</TableCell><TableCell>Supplier</TableCell><TableCell>PO</TableCell><TableCell align="right">Amount</TableCell><TableCell>Match</TableCell><TableCell>Status</TableCell><TableCell>Voucher</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((i) => (
            <TableRow key={i.id} hover sx={{ cursor: 'pointer' }} onClick={() => onOpen(i.id)}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{i.invoiceNo}</TableCell><TableCell>{formatDate(i.invoiceDate)}</TableCell>
              <TableCell>{i.supplierCode} {i.supplierName}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{i.poNo}</TableCell>
              <TableCell align="right">{peso(i.totalAmount || i.statedTotal)}</TableCell><TableCell><MatchChip match={i.matchStatus} /></TableCell>
              <TableCell><StatusChip status={i.status} /></TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{i.dvNo ?? ''}</TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={8}>No supplier invoices.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {picking && <OrderPicker onClose={() => setPicking(false)} onPick={(poId) => { setPicking(false); setEditing({ order: poId, invoice: null }) }} />}
      {editing && <InvoiceEditor poId={editing.order} invoice={editing.invoice} onClose={() => setEditing(null)} onSaved={(i) => { setEditing(null); onOpen(i.id) }} />}
      {openId && <InvoiceDialog id={openId} onClose={() => onOpen(null)} onEdit={(i) => { onOpen(null); setEditing({ order: i.poId, invoice: i }) }} />}
    </>
  )
}

function OrderPicker({ onClose, onPick }: { onClose: () => void; onPick: (poId: string) => void }) {
  const fundName = useFundNames()
  const orders = useQuery({ queryKey: ['ap-invoiceable'], queryFn: () => api<OpenOrder[]>('/api/v1/ap/invoiceable-orders') })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Purchase orders with deliveries to invoice</DialogTitle>
      <DialogContent>
        <ErrorAlert error={orders.error} />
        <Table size="small" aria-label="Purchase orders to invoice">
          <TableHead><TableRow><TableCell>PO</TableCell><TableCell>Date</TableCell><TableCell>Supplier</TableCell><TableCell>Fund</TableCell><TableCell align="right">Accepted, not invoiced</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {(orders.data ?? []).map((o) => (
              <TableRow key={o.poId}>
                <TableCell sx={{ fontFamily: 'monospace' }}>{o.poNo}</TableCell><TableCell>{formatDate(o.poDate)}</TableCell><TableCell>{o.supplierCode} {o.supplierName}</TableCell>
                <TableCell>{fundName(o.fundCode)}</TableCell><TableCell align="right">{peso(o.openAmount)}</TableCell>
                <TableCell><Button size="small" onClick={() => onPick(o.poId)}>Enter invoice</Button></TableCell>
              </TableRow>
            ))}
            {orders.data?.length === 0 && <TableRow><TableCell colSpan={6}>No accepted deliveries are waiting for an invoice.</TableCell></TableRow>}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

function InvoiceEditor({ poId, invoice, onClose, onSaved }: { poId: string; invoice: SupplierInvoice | null; onClose: () => void; onSaved: (i: SupplierInvoice) => void }) {
  const order = useQuery({ queryKey: ['ap-invoiceable', poId], queryFn: () => api<OpenOrder>(`/api/v1/ap/invoiceable-orders/${poId}`) })
  const [h, setH] = useState({
    invoiceNo: invoice?.invoiceNo ?? '', invoiceDate: invoice?.invoiceDate ?? today(), receivedDate: invoice?.receivedDate ?? today(),
    statedTotal: invoice ? String(invoice.statedTotal) : '', remarks: invoice?.remarks ?? '',
  })
  const [lines, setLines] = useState<InvoiceLineDraft[] | null>(null)
  const o = order.data
  // editing keeps the invoice's own lines; a new invoice starts from what is open on the PO
  const drafted = lines ?? (o ? (invoice
    ? o.lines.map((l) => {
      const mine = invoice.lines.find((x) => x.poLineId === l.poLineId)
      return { poLineId: l.poLineId, include: !!mine, quantity: mine ? String(mine.quantity) : '', unitPrice: String(mine?.unitPrice ?? l.unitPrice),
        discount: mine && mine.discount ? String(mine.discount) : '' }
    })
    : invoiceLines(o)) : [])
  const setL = (i: number, p: Partial<InvoiceLineDraft>) => setLines(drafted.map((l, j) => (j === i ? { ...l, ...p } : l)))
  const set = (k: keyof typeof h) => (e: { target: { value: string } }) => setH({ ...h, [k]: e.target.value })
  const save = useAction(() => {
    const body = { poId, ...h, remarks: h.remarks || null, lines: drafted.filter((l) => l.include).map((l) => ({ poLineId: l.poLineId, quantity: l.quantity, unitPrice: l.unitPrice, discount: l.discount || null })) }
    return invoice ? api<SupplierInvoice>(`/api/v1/ap/invoices/${invoice.id}`, { method: 'PUT', body }) : api<SupplierInvoice>('/api/v1/ap/invoices', { method: 'POST', body })
  }, [['ap-invoices'], ['ap-invoiceable']])
  const total = linesTotal(drafted)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{invoice ? `Edit invoice ${invoice.invoiceNo}` : 'New supplier invoice'}{o && ` · PO ${o.poNo} · ${o.supplierCode} ${o.supplierName}`}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={order.error ?? save.error} />
        <Stack direction="row" sx={{ gap: 2, mt: 1, flexWrap: 'wrap' }}>
          <TextField label="Supplier's invoice no." value={h.invoiceNo} onChange={set('invoiceNo')} required />
          <TextField type="date" label="Invoice date" value={h.invoiceDate} onChange={set('invoiceDate')} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="date" label="Received by PCSO" value={h.receivedDate} onChange={set('receivedDate')} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Total stated on the invoice" value={h.statedTotal} onChange={set('statedTotal')} slotProps={{ htmlInput: { inputMode: 'decimal' } }} required />
        </Stack>
        <TextField label="Remarks" value={h.remarks} onChange={set('remarks')} fullWidth sx={{ my: 2 }} />
        <Typography variant="subtitle2">Invoiced lines</Typography>
        <Table size="small" aria-label="Invoiced lines">
          <TableHead><TableRow><TableCell /><TableCell>PO line</TableCell><TableCell align="right">Ordered</TableCell><TableCell align="right">Accepted</TableCell><TableCell align="right">Invoiced before</TableCell><TableCell align="right">PO price</TableCell><TableCell>Quantity</TableCell><TableCell>Unit price</TableCell><TableCell>Discount</TableCell></TableRow></TableHead>
          <TableBody>
            {o && drafted.map((l, i) => {
              const pl = o.lines[i]
              if (!pl) return null
              return (
                <TableRow key={l.poLineId}>
                  <TableCell padding="checkbox"><Checkbox checked={l.include} onChange={(e) => setL(i, { include: e.target.checked })} slotProps={{ input: { 'aria-label': `Invoice line ${pl.lineNo}` } }} /></TableCell>
                  <TableCell>{pl.lineNo}. {pl.description}</TableCell>
                  <TableCell align="right">{pl.ordered} {pl.unit}</TableCell><TableCell align="right">{pl.accepted}</TableCell><TableCell align="right">{pl.invoiced}</TableCell>
                  <TableCell align="right">{peso(pl.unitPrice)}</TableCell>
                  <TableCell><TextField size="small" value={l.quantity} disabled={!l.include} onChange={(e) => setL(i, { quantity: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `Quantity, line ${pl.lineNo}` } }} sx={{ width: 110 }} /></TableCell>
                  <TableCell><TextField size="small" value={l.unitPrice} disabled={!l.include} onChange={(e) => setL(i, { unitPrice: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `Unit price, line ${pl.lineNo}` } }} sx={{ width: 130 }} /></TableCell>
                  <TableCell><TextField size="small" value={l.discount} disabled={!l.include} onChange={(e) => setL(i, { discount: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `Discount, line ${pl.lineNo}` } }} sx={{ width: 110 }} /></TableCell>
                </TableRow>
              )
            })}
          </TableBody>
        </Table>
        <Typography sx={{ mt: 1 }}>Lines total {peso(total)}</Typography>
        {h.statedTotal !== '' && Math.abs(total - Number(h.statedTotal)) >= 0.005 && (
          <Alert severity="info" sx={{ mt: 1 }}>The stated total ({peso(Number(h.statedTotal))}) differs from the lines; the match will report it unless the approved tolerance allows it.</Alert>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !h.invoiceNo.trim()} onClick={() => save.mutate(undefined, { onSuccess: onSaved })}>Save and match</Button>
      </DialogActions>
    </Dialog>
  )
}

function InvoiceDialog({ id, onClose, onEdit }: { id: string; onClose: () => void; onEdit: (i: SupplierInvoice) => void }) {
  const { can } = useSession()
  const fundName = useFundNames()
  const invoice = useQuery({ queryKey: ['ap-invoice', id], queryFn: () => api<SupplierInvoice>(`/api/v1/ap/invoices/${id}`) })
  const i = invoice.data
  const keys = [['ap-invoice', id], ['ap-invoices'], ['ap-invoiceable'], ['vouchers']]
  const [ack, setAck] = useState('')
  const [voucher, setVoucher] = useState({ dvDate: today(), particulars: '' })
  const [preparing, setPreparing] = useState(false)
  const [cancelling, setCancelling] = useState(false)
  const rematch = useAction(() => api(`/api/v1/ap/invoices/${id}/match`, { method: 'POST' }), keys)
  const submit = useAction(() => api(`/api/v1/ap/invoices/${id}/submit`, { method: 'POST', body: { budgetAcknowledgement: ack || null } }), keys)
  const cancel = useAction((reason: string) => api(`/api/v1/ap/invoices/${id}/cancel`, { method: 'POST', body: { reason } }), keys)
  const prepare = useAction(() => api(`/api/v1/ap/invoices/${id}/voucher`, { method: 'POST', body: { dvDate: voucher.dvDate, particulars: voucher.particulars || null } }), keys)
  const draft = i?.status === 'DRAFT'
  const priceUp = (i?.lines ?? []).some((l) => l.variance > 0)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{i ? `Invoice ${i.invoiceNo} · ${i.supplierCode} ${i.supplierName}` : 'Invoice'} {i && <StatusChip status={i.status} />} {i && <MatchChip match={i.matchStatus} />}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={invoice.error ?? rematch.error ?? submit.error ?? prepare.error} />
        {i && (
          <>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
              PO {i.poNo} · {fundName(i.fundCode)} · invoice date {formatDate(i.invoiceDate)} · received {formatDate(i.receivedDate)} · stated total {peso(i.statedTotal)}
              {i.dvNo && <> · voucher <Link component={RouterLink} to={`/payables?id=${i.dvId}`}>{i.dvNo}</Link></>}
            </Typography>
            {i.decisionReason && <Alert severity="warning" sx={{ mb: 2 }}>{i.decisionReason}</Alert>}
            {i.exceptions.length > 0 && (
              <Alert severity="error" sx={{ mb: 2 }}>
                <b>Does not match:</b>
                {i.exceptions.map((x, k) => <div key={k}>{exceptionLabel(x.code)} — {x.message}</div>)}
              </Alert>
            )}
            <Table size="small" aria-label="Matched lines">
              <TableHead><TableRow><TableCell>Line</TableCell><TableCell align="right">Quantity</TableCell><TableCell align="right">Invoiced price</TableCell><TableCell align="right">PO price</TableCell><TableCell>Deliveries matched</TableCell><TableCell align="right">Received value</TableCell><TableCell align="right">Variance</TableCell><TableCell align="right">Discount</TableCell><TableCell align="right">Payable</TableCell></TableRow></TableHead>
              <TableBody>
                {i.lines.map((l) => (
                  <TableRow key={l.lineNo}>
                    <TableCell>{l.lineNo}. {l.description}</TableCell><TableCell align="right">{l.quantity}</TableCell>
                    <TableCell align="right">{peso(l.unitPrice)}</TableCell><TableCell align="right">{peso(l.poUnitPrice)}</TableCell>
                    <TableCell>{l.receipts.map((r) => `${r.iarNo} (DR ${r.drNo}) × ${r.quantity}`).join('; ') || '—'}</TableCell>
                    <TableCell align="right">{peso(l.receiptAmount)}</TableCell><TableCell align="right">{l.variance ? peso(l.variance) : '—'}</TableCell>
                    <TableCell align="right">{l.discount ? peso(l.discount) : '—'}</TableCell><TableCell align="right">{peso(l.payable)}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
            <Typography variant="subtitle1" sx={{ mt: 1 }}>Received {peso(i.receiptAmount)} · <b>payable {peso(i.totalAmount)}</b></Typography>
            {['APPROVED', 'VOUCHERED', 'PAID'].includes(i.status) && <PenaltyPanel invoiceId={i.id} editable={i.status === 'APPROVED'} />}
            {draft && i.preparedByMe && i.matchStatus === 'MATCHED' && priceUp && (
              <TextField label="Reason if the price increase exceeds a soft-controlled budget" value={ack} onChange={(e) => setAck(e.target.value)} fullWidth sx={{ mt: 2 }} />
            )}
            {i.status === 'APPROVED' && preparing && (
              <Stack direction="row" sx={{ gap: 2, mt: 2, flexWrap: 'wrap' }}>
                <TextField type="date" label="Voucher date" value={voucher.dvDate} onChange={(e) => setVoucher({ ...voucher, dvDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
                <TextField label="Particulars (optional)" value={voucher.particulars} onChange={(e) => setVoucher({ ...voucher, particulars: e.target.value })} sx={{ flex: '1 1 240px', minWidth: 0 }} />
              </Stack>
            )}
            <SupportingDocuments ownerType="SUPPLIER_INVOICE" ownerRef={i.id} />
          </>
        )}
      </DialogContent>
      <DialogActions>
        {i && draft && i.preparedByMe && <Button onClick={() => onEdit(i)}>Edit</Button>}
        {i && draft && i.preparedByMe && <Button disabled={rematch.isPending} onClick={() => rematch.mutate(undefined)}>Match again</Button>}
        {i && draft && i.preparedByMe && <Button variant="contained" disabled={submit.isPending || i.matchStatus !== 'MATCHED'} onClick={() => submit.mutate(undefined)}>Submit to the Department Manager</Button>}
        {i && draft && i.preparedByMe && <Button color="error" onClick={() => setCancelling(true)}>Cancel draft</Button>}
        {i && i.status === 'APPROVED' && can('ap:dv:create') && !preparing && <Button variant="contained" onClick={() => setPreparing(true)}>Prepare voucher</Button>}
        {i && i.status === 'APPROVED' && preparing && <Button variant="contained" disabled={prepare.isPending} onClick={() => prepare.mutate(undefined, { onSuccess: () => setPreparing(false) })}>Submit voucher</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {cancelling && (
        <ReasonDialog open title="Cancel invoice" confirmLabel="Cancel draft" danger busy={cancel.isPending} error={cancel.error}
          onConfirm={(r) => cancel.mutate(r, { onSuccess: () => setCancelling(false) })} onClose={() => setCancelling(false)} />
      )}
    </Dialog>
  )
}

export function MatchExceptions({ onOpen }: { onOpen: (id: string) => void }) {
  const [asOf, setAsOf] = useState(today())
  const report = useQuery({ queryKey: ['ap-match-exceptions', asOf], queryFn: () => api<MatchExceptionReport>(`/api/v1/ap/reports/match-exceptions?asOf=${asOf}`) })
  const r = report.data
  return (
    <>
      <TextField type="date" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} sx={{ mb: 2 }} />
      <ErrorAlert error={report.error} />
      <Typography variant="subtitle1">Invoices that do not match</Typography>
      <Table size="small" aria-label="Unmatched invoices" sx={{ mb: 3 }}>
        <TableHead><TableRow><TableCell>Invoice</TableCell><TableCell>Supplier</TableCell><TableCell>PO</TableCell><TableCell>Received</TableCell><TableCell align="right">Days</TableCell><TableCell align="right">Stated total</TableCell><TableCell>Exceptions</TableCell></TableRow></TableHead>
        <TableBody>
          {(r?.unmatchedInvoices ?? []).map((x) => (
            <TableRow key={x.invoiceId} hover sx={{ cursor: 'pointer' }} onClick={() => onOpen(x.invoiceId)}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{x.invoiceNo}</TableCell><TableCell>{x.supplierCode} {x.supplierName}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.poNo}</TableCell>
              <TableCell>{formatDate(x.receivedDate)}</TableCell><TableCell align="right">{x.days}</TableCell><TableCell align="right">{peso(x.statedTotal)}</TableCell>
              <TableCell>{x.exceptions.map((e) => e.message).join('; ')}</TableCell>
            </TableRow>
          ))}
          {r?.unmatchedInvoices.length === 0 && <TableRow><TableCell colSpan={7}>None.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Typography variant="subtitle1">Received and not invoiced</Typography>
      <Table size="small" aria-label="Received and not invoiced">
        <TableHead><TableRow><TableCell>PO</TableCell><TableCell>Supplier</TableCell><TableCell>IAR</TableCell><TableCell>DR</TableCell><TableCell>Delivered</TableCell><TableCell align="right">Days</TableCell><TableCell>Item</TableCell><TableCell align="right">Quantity</TableCell><TableCell align="right">Value</TableCell></TableRow></TableHead>
        <TableBody>
          {(r?.receivedNotInvoiced ?? []).map((x, k) => (
            <TableRow key={k}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{x.poNo}</TableCell><TableCell>{x.supplierCode} {x.supplierName}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.iarNo}</TableCell>
              <TableCell>{x.drNo}</TableCell><TableCell>{formatDate(x.deliveryDate)}</TableCell><TableCell align="right">{x.days}</TableCell><TableCell>{x.description}</TableCell>
              <TableCell align="right">{x.quantity}</TableCell><TableCell align="right">{peso(x.amount)}</TableCell>
            </TableRow>
          ))}
          {r?.receivedNotInvoiced.length === 0 && <TableRow><TableCell colSpan={9}>None.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}

export function BillingAge() {
  const [asOf, setAsOf] = useState(today())
  const by = useReportBy()
  const rows = useQuery({ queryKey: ['ap-billing-age', asOf, by.unitId], queryFn: () => api<BillingAgeRow[]>(`/api/v1/ap/reports/billing-age?asOf=${asOf}${by.param}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <TextField type="date" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        {by.field}
      </Stack>
      <ErrorAlert error={rows.error} />
      <Table size="small" aria-label="Supplier billings by age">
        <TableHead><TableRow><TableCell>Invoice</TableCell><TableCell>Supplier</TableCell><TableCell>PO</TableCell><TableCell>Invoice date</TableCell><TableCell>Received</TableCell><TableCell align="right">Days</TableCell><TableCell>Status</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
        <TableBody>
          {(rows.data ?? []).map((r) => (
            <TableRow key={`${r.supplierCode}-${r.invoiceNo}`}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{r.invoiceNo}</TableCell><TableCell>{r.supplierCode} {r.supplierName}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{r.poNo}</TableCell>
              <TableCell>{formatDate(r.invoiceDate)}</TableCell><TableCell>{formatDate(r.receivedDate)}</TableCell><TableCell align="right">{r.days}</TableCell>
              <TableCell><StatusChip status={r.status} /> <MatchChip match={r.matchStatus} /></TableCell><TableCell align="right">{peso(r.amount)}</TableCell>
            </TableRow>
          ))}
          {rows.data?.length === 0 && <TableRow><TableCell colSpan={8}>No unpaid billings.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}
