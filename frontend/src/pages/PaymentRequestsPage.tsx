import { useOfficeUnits } from '../app/offices'
import {
  Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, Link, MenuItem, Stack, Table, TableBody, TableCell, TableFooter, TableHead,
  TableRow, TextField, Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link as RouterLink, useSearchParams } from 'react-router'
import { api, upload } from '../api/client'
import { manilaTime, postedText } from '../app/DocumentHistory'
import type { PaymentRequest, PoSuggestion, PurchaseOrder, Ref, Supplier } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, today, useAction } from '../app/components'
import { ACCOUNTS, AccountField, useAccountNames } from '../app/AccountField'
import { useFundNames, useOfficeNames } from '../app/names'
import { useSession } from '../app/session'
import { draftTotals, peso } from './JournalsPage'
import { PickField } from '../app/PickField'
import { SupportingDocuments } from '../app/SupportingDocuments'

const STATUSES = ['DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'VOUCHERED', 'REJECTED', 'CANCELLED']

interface LineDraft { accountCode: string; description: string; computation: string; amount: string }
interface BillingDraft { invoiceNo: string; invoiceDate: string; amount: string; description: string; receivedDate?: string }

/** A request body from the editor's rows: blank optional text is sent as null. */
export function requestBody(h: { fundCode: string; orgUnitId: string; supplierId: string; requestDate: string; purpose: string; poId: string },
  lines: LineDraft[], billings: BillingDraft[]) {
  const blank = (s: string) => (s.trim() ? s.trim() : null)
  return {
    ...h, poId: blank(h.poId),
    lines: lines.map((l) => ({ accountCode: l.accountCode.trim(), description: blank(l.description), computation: blank(l.computation), amount: l.amount.trim() })),
    billings: billings.filter((b) => b.invoiceNo.trim() || b.amount.trim())
      .map((b) => ({ invoiceNo: b.invoiceNo.trim(), invoiceDate: b.invoiceDate, amount: b.amount.trim(), description: blank(b.description), receivedDate: b.receivedDate || null })),
  }
}

/** Requests for Payment (TOR 13.1, 13.2, 13.5): prepared by an office with its documents, approved, then vouchered by AP. */
export function PaymentRequestsPage() {
  const { can } = useSession()
  const officeName = useOfficeNames()
  const [params, setParams] = useSearchParams()
  const [status, setStatus] = useState('')
  const [editing, setEditing] = useState<PaymentRequest | 'new' | null>(null)
  const list = useQuery({ queryKey: ['rfps', status], queryFn: () => api<PaymentRequest[]>(`/api/v1/ap/payment-requests${status ? `?status=${status}` : ''}`) })
  const open = params.get('id')
  return (
    <>
      <PageHeader title="Payment requests"
        subtitle="An office asks Accounts Payable to pay a payee: the charges with their computed amounts, the supplier's billings and the scanned documents. Once the department approves it, AP prepares the voucher."
        actions={can('ap:rfp:create') && <Button variant="contained" onClick={() => setEditing('new')}>New request</Button>} />
      <PickField size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 200, mb: 2 }}>
        <MenuItem value="">All</MenuItem>
        {STATUSES.map((s) => <MenuItem key={s} value={s}>{s.replace('_', ' ').toLowerCase()}</MenuItem>)}
      </PickField>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Payment requests">
        <TableHead><TableRow><TableCell>Number</TableCell><TableCell>Date</TableCell><TableCell>Office</TableCell><TableCell>Payee</TableCell><TableCell>Purpose</TableCell><TableCell align="right">Amount</TableCell><TableCell>Status</TableCell><TableCell>Approved on</TableCell><TableCell>Voucher</TableCell><TableCell>Posted on</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((r) => (
            <TableRow key={r.id} hover sx={{ cursor: 'pointer' }} onClick={() => setParams({ id: r.id })}>
              <TableCell>{r.rfpNo ?? 'draft'}</TableCell><TableCell>{formatDate(r.requestDate)}</TableCell><TableCell>{officeName(r.orgUnitCode)}</TableCell>
              <TableCell>{r.payeeName}</TableCell><TableCell sx={{ maxWidth: 320 }}>{r.purpose}</TableCell><TableCell align="right">{peso(r.totalAmount)}</TableCell>
              <TableCell>{r.status.replace('_', ' ').toLowerCase()}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{r.decidedAt && r.status !== 'REJECTED' ? manilaTime(r.decidedAt) : ''}</TableCell>
              <TableCell>{r.dvNo ?? (r.dvId ? 'draft' : '')}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{postedText(r.journalNo, r.postedAt)}</TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={10}>No requests.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {open && <RequestDialog id={open} onClose={() => setParams({})} onEdit={(r) => setEditing(r)} />}
      {editing && <RequestEditor request={editing === 'new' ? null : editing} onClose={() => setEditing(null)} onSaved={(r) => { setEditing(null); setParams({ id: r.id }) }} />}
    </>
  )
}

function RequestDialog({ id, onClose, onEdit }: { id: string; onClose: () => void; onEdit: (r: PaymentRequest) => void }) {
  const { can } = useSession()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const accountNames = useAccountNames()
  const r = useQuery({ queryKey: ['rfp', id], queryFn: () => api<PaymentRequest>(`/api/v1/ap/payment-requests/${id}`) })
  const keys = [['rfp', id], ['rfps'], ['vouchers']]
  const submit = useAction(() => api(`/api/v1/ap/payment-requests/${id}/submit`, { method: 'POST' }), keys)
  const voucher = useAction(() => api(`/api/v1/ap/payment-requests/${id}/voucher`, { method: 'POST', body: { dvDate: today() } }), keys)
  const cancel = useAction((reason: string) => api(`/api/v1/ap/payment-requests/${id}/cancel`, { method: 'POST', body: { reason } }), keys)
  const attach = useAction((f: File) => {
    const form = new FormData()
    form.append('file', f)
    return upload(`/api/v1/ap/payment-requests/${id}/attachments`, form)
  }, keys)
  const [cancelling, setCancelling] = useState(false)
  const d = r.data
  const draft = d?.status === 'DRAFT' && d.mine
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{d ? `Request for Payment ${d.rfpNo ?? '(draft)'} · ${d.payeeName}` : 'Request for Payment'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={r.error ?? submit.error ?? voucher.error ?? attach.error} />
        {d && (
          <>
            <Typography variant="body2" color="text.secondary">
              {fundName(d.fundCode)} · {officeName(d.orgUnitCode)} · {formatDate(d.requestDate)} · {d.status.replace('_', ' ').toLowerCase()} · requested by {d.requestedByName}
              {d.poNo && ` · PO ${d.poNo}`}
              {d.dvId && <> · voucher <Link component={RouterLink} to={`/payables?id=${d.dvId}`}>{d.dvNo ?? 'draft'}</Link></>}
            </Typography>
            <Typography sx={{ my: 1 }}>{d.purpose}</Typography>
            {d.decisionReason && <Alert severity="warning" sx={{ mb: 1 }}>{d.decisionReason}</Alert>}
            <Table size="small" aria-label="Charges">
              <TableHead><TableRow><TableCell>Account</TableCell><TableCell>Description</TableCell><TableCell>Computation</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
              <TableBody>
                {d.lines.map((l, k) => <TableRow key={k}><TableCell><span style={{ fontFamily: 'monospace' }}>{l.accountCode}</span> {accountNames.get(l.accountCode) ?? ''}</TableCell><TableCell>{l.description}</TableCell><TableCell>{l.computation}</TableCell><TableCell align="right">{peso(l.amount)}</TableCell></TableRow>)}
              </TableBody>
              <TableFooter><TableRow><TableCell colSpan={3}>Total</TableCell><TableCell align="right">{peso(d.totalAmount)}</TableCell></TableRow></TableFooter>
            </Table>
            <Typography variant="subtitle2" sx={{ mt: 2 }}>Billings</Typography>
            {d.billings.map((b, k) => <Typography key={k} variant="body2">{b.invoiceNo} · {formatDate(b.invoiceDate)} · {peso(b.amount)}{b.description ? ` · ${b.description}` : ''}{b.receivedDate ? ` · received ${formatDate(b.receivedDate)}` : ''}</Typography>)}
            {d.billings.length === 0 && <Typography variant="body2">None yet.</Typography>}
            <Box sx={{ mt: 2 }} aria-label="Supporting documents">
              <Typography variant="subtitle2">Supporting documents</Typography>
              {d.attachments.map((f) => <Typography key={f.id} variant="body2"><a href={`/api/v1/attachments/${f.id}/content`}>{f.fileName}</a></Typography>)}
              {d.attachments.length === 0 && <Typography variant="body2">None yet.</Typography>}
              {draft && <Button component="label" size="small" disabled={attach.isPending}>Attach a scanned document<input hidden type="file" aria-label="Document file"
                onChange={(e) => { const f = e.target.files?.[0]; if (f) attach.mutate(f) }} /></Button>}
            </Box>
            <RequestChecklist requestId={d.id} draft={!!draft} />
          </>
        )}
      </DialogContent>
      <DialogActions>
        {d && draft && <Button onClick={() => onEdit(d)}>Edit</Button>}
        {d && draft && <Button color="error" onClick={() => setCancelling(true)}>Cancel request</Button>}
        {d && draft && <Button variant="contained" disabled={submit.isPending} onClick={() => submit.mutate(undefined)}>Submit for approval</Button>}
        {d && d.status === 'APPROVED' && can('ap:dv:create') && <Button variant="contained" disabled={voucher.isPending} onClick={() => voucher.mutate(undefined)}>Prepare voucher</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {cancelling && (
        <ReasonDialog open title="Cancel request" confirmLabel="Cancel request" danger busy={cancel.isPending} error={cancel.error}
          onConfirm={(reason) => cancel.mutate(reason, { onSuccess: () => setCancelling(false) })} onClose={() => setCancelling(false)} />
      )}
    </Dialog>
  )
}

function RequestEditor({ request, onClose, onSaved }: { request: PaymentRequest | null; onClose: () => void; onSaved: (r: PaymentRequest) => void }) {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const units = useOfficeUnits() // a branch user picks only their offices (Inc 167)
  const suppliers = useQuery({ queryKey: ['suppliers', '', 'ACTIVE'], queryFn: () => api<Supplier[]>('/api/v1/suppliers?q=&status=ACTIVE') })
  const [h, setH] = useState({
    fundCode: request?.fundCode ?? '', orgUnitId: request?.orgUnitId ?? units.defaultId, supplierId: request?.supplierId ?? '',
    requestDate: request?.requestDate ?? today(), purpose: request?.purpose ?? '', poId: request?.poId ?? '',
  })
  const [lines, setLines] = useState<LineDraft[]>(request
    ? request.lines.map((l) => ({ accountCode: l.accountCode, description: l.description ?? '', computation: l.computation ?? '', amount: String(l.amount) }))
    : [{ accountCode: '', description: '', computation: '', amount: '' }])
  const [billings, setBillings] = useState<BillingDraft[]>(request
    ? request.billings.map((b) => ({ invoiceNo: b.invoiceNo, invoiceDate: b.invoiceDate, amount: String(b.amount), description: b.description ?? '', receivedDate: b.receivedDate ?? '' }))
    : [{ invoiceNo: '', invoiceDate: today(), amount: '', description: '' }])
  const set = (k: keyof typeof h) => (e: { target: { value: string } }) => setH({ ...h, [k]: e.target.value })
  // Purchase orders that can be paid against: approved, partly or fully delivered (the list needs procurement read access).
  const pos = useQuery({ queryKey: ['pos', 'payable'], retry: false, queryFn: () => Promise.all(['APPROVED', 'PARTIALLY_SERVED', 'SERVED']
    .map((s) => api<PurchaseOrder[]>(`/api/v1/procurement/orders?status=${s}`))).then((r) => r.flat()) })
  const supplierCode = (suppliers.data ?? []).find((s) => s.id === h.supplierId)?.code
  const poChoices = (pos.data ?? []).filter((p) => !supplierCode || p.supplierCode === supplierCode || p.id === h.poId)
  const fromPo = useAction((poId: string) => api<PoSuggestion>(`/api/v1/ap/payment-requests/from-po/${poId}`), [])
  const startFromPo = () => fromPo.mutate(h.poId, {
    onSuccess: (s) => {
      setH({ ...h, supplierId: s.supplierId, fundCode: s.fundCode })
      setLines(s.lines.map((l) => ({ accountCode: l.accountCode, description: l.description ?? '', computation: l.computation ?? '', amount: String(l.amount) })))
    },
  })
  const save = useAction(() => {
    const body = requestBody(h, lines, billings)
    return request ? api<PaymentRequest>(`/api/v1/ap/payment-requests/${request.id}`, { method: 'PUT', body })
      : api<PaymentRequest>('/api/v1/ap/payment-requests', { method: 'POST', body })
  }, [['rfps'], ...(request ? [['rfp', request.id]] : [])])
  const total = draftTotals(lines.map((l) => ({ debit: l.amount, credit: '' }))).debit
  const setL = (i: number, p: Partial<LineDraft>) => setLines(lines.map((l, j) => (j === i ? { ...l, ...p } : l)))
  const setB = (i: number, p: Partial<BillingDraft>) => setBillings(billings.map((b, j) => (j === i ? { ...b, ...p } : b)))
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{request ? 'Edit request' : 'New Request for Payment'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error ?? fromPo.error} />
        <Stack direction="row" sx={{ gap: 2, mt: 1, flexWrap: 'wrap' }}>
          <PickField label="Fund" value={h.fundCode} onChange={set('fundCode')} sx={{ minWidth: 160 }} required>
            {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
          </PickField>
          <PickField label="Requesting office" value={h.orgUnitId} onChange={set('orgUnitId')} sx={{ minWidth: 200 }} required>
            {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
          </PickField>
          <PickField label="Payee" value={h.supplierId} onChange={set('supplierId')} sx={{ minWidth: 280 }} required>
            {(suppliers.data ?? []).map((s) => <MenuItem key={s.id} value={s.id}>{s.code} {s.name}</MenuItem>)}
          </PickField>
          <TextField type="date" label="Date" value={h.requestDate} onChange={set('requestDate')} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
        <Stack direction="row" sx={{ gap: 2, mt: 2, flexWrap: 'wrap', alignItems: 'center' }}>
          <PickField label="Purchase order (optional)" value={h.poId} onChange={set('poId')} sx={{ minWidth: 320 }}
            helperText={pos.error ? 'Purchase orders cannot be listed with your access.' : 'Only purchase orders with the payee are offered once a payee is chosen.'}>
            <MenuItem value="">None</MenuItem>
            {poChoices.map((p) => <MenuItem key={p.id} value={p.id}>{p.poNo} · {p.supplierName} · {peso(p.totalAmount)}</MenuItem>)}
          </PickField>
          {h.poId && <Button disabled={fromPo.isPending} onClick={startFromPo}>Fill charges from the PO</Button>}
        </Stack>
        <TextField label="Purpose" value={h.purpose} onChange={set('purpose')} fullWidth multiline required sx={{ my: 2 }} />
        <Typography variant="subtitle2">Charges, with how each amount was computed</Typography>
        <Table size="small" aria-label="Charges to request">
          <TableBody>
            {lines.map((l, i) => (
              <TableRow key={i}>
                <TableCell><AccountField label="Account" value={l.accountCode} onChange={(code) => setL(i, { accountCode: code })} rule={ACCOUNTS.charge} width={260} /></TableCell>
                <TableCell><TextField size="small" label="Description" value={l.description} onChange={(e) => setL(i, { description: e.target.value })} /></TableCell>
                <TableCell><TextField size="small" label="Computation" placeholder="e.g. 3 days x 1,500" value={l.computation} onChange={(e) => setL(i, { computation: e.target.value })} /></TableCell>
                <TableCell><TextField size="small" label="Amount" value={l.amount} onChange={(e) => setL(i, { amount: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} /></TableCell>
                <TableCell><IconButton size="small" aria-label={`Remove charge ${i + 1}`} onClick={() => setLines(lines.filter((_, j) => j !== i))}>×</IconButton></TableCell>
              </TableRow>
            ))}
          </TableBody>
          <TableFooter><TableRow><TableCell colSpan={3}><Button size="small" onClick={() => setLines([...lines, { accountCode: '', description: '', computation: '', amount: '' }])}>Add charge</Button></TableCell><TableCell>{peso(total)}</TableCell><TableCell /></TableRow></TableFooter>
        </Table>
        <Typography variant="subtitle2" sx={{ mt: 2 }}>Supplier billings</Typography>
        <Table size="small" aria-label="Billings to request">
          <TableBody>
            {billings.map((b, i) => (
              <TableRow key={i}>
                <TableCell><TextField size="small" label="Invoice / SOA no." value={b.invoiceNo} onChange={(e) => setB(i, { invoiceNo: e.target.value })} /></TableCell>
                <TableCell><TextField size="small" type="date" label="Date" value={b.invoiceDate} onChange={(e) => setB(i, { invoiceDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} /></TableCell>
                <TableCell><TextField size="small" type="date" label="Received" value={b.receivedDate ?? ''} onChange={(e) => setB(i, { receivedDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} helperText="Blank: the request date" /></TableCell>
                <TableCell><TextField size="small" label="Billing amount" value={b.amount} onChange={(e) => setB(i, { amount: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} /></TableCell>
                <TableCell><IconButton size="small" aria-label={`Remove billing ${i + 1}`} onClick={() => setBillings(billings.filter((_, j) => j !== i))}>×</IconButton></TableCell>
              </TableRow>
            ))}
          </TableBody>
          <TableFooter><TableRow><TableCell colSpan={5}><Button size="small" onClick={() => setBillings([...billings, { invoiceNo: '', invoiceDate: today(), amount: '', description: '' }])}>Add billing</Button></TableCell></TableRow></TableFooter>
        </Table>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !h.purpose.trim()} onClick={() => save.mutate(undefined, { onSuccess: onSaved })}>Save draft</Button>
      </DialogActions>
    </Dialog>
  )
}

interface RequestCheck { claimType: string | null; claimName: string | null; builtIn: boolean; required: string[]; missing: string[]; filed: string[]; documents: number; complete: boolean }

/**
 * TOR 13.1: the kind of claim and the documents it needs (the approved list, else COA Circular 2012-001), with
 * the scanned documents filed by kind; the request is submitted only when complete.
 */
function RequestChecklist({ requestId, draft }: { requestId: string; draft: boolean }) {
  const check = useQuery({ queryKey: ['rfp-document-check', requestId], queryFn: () => api<RequestCheck>(`/api/v1/ap/payment-requests/${requestId}/document-check`) })
  const types = useQuery({ queryKey: ['claim-types'], queryFn: () => api<{ code: string; name: string; documents: string[] }[]>('/api/v1/ap/claim-types'), enabled: draft })
  const setType = useAction((code: string) => api(`/api/v1/ap/payment-requests/${requestId}/claim-type`, { method: 'PUT', body: { claimType: code || null } }),
    [['rfp-document-check', requestId]])
  const c = check.data
  return (
    <Box sx={{ mt: 2 }} aria-label="Document checklist">
      <Typography variant="subtitle2">Document checklist</Typography>
      <ErrorAlert error={check.error ?? setType.error} />
      {c && (
        <Stack direction="row" sx={{ gap: 2, alignItems: 'center', flexWrap: 'wrap', my: 1 }}>
          {draft ? (
            <PickField size="small" label="Kind of claim" value={c.claimType ?? ''} onChange={(e) => setType.mutate(e.target.value)} sx={{ minWidth: 280 }}>
              <MenuItem value="">Not chosen</MenuItem>
              {(types.data ?? []).map((t) => <MenuItem key={t.code} value={t.code}>{t.name}</MenuItem>)}
            </PickField>
          ) : <Typography variant="body2">Kind of claim: {c.claimName ?? 'not chosen'}</Typography>}
          {c.claimName && (c.missing.length === 0
            ? <Chip size="small" color="success" label="All required documents filed" />
            : <Chip size="small" color="warning" label={`Missing: ${c.missing.join(', ')}`} />)}
          {c.builtIn && <Typography variant="caption" color="text.secondary">Checklist from COA Circular 2012-001 (no approved list of kinds of claim is in force).</Typography>}
        </Stack>
      )}
      <SupportingDocuments ownerType="PAYMENT_REQUEST" ownerRef={requestId} suggested={c?.missing ?? []} />
    </Box>
  )
}
