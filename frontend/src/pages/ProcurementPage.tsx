import { useOfficeUnits } from '../app/offices'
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
import { api, upload } from '../api/client'
import { DocumentHistory } from '../app/DocumentHistory'
import { FrameworkAgreements } from './FrameworkAgreements'
import { CnasCertificates } from './CnasCertificates'
import { ProcurementPlans } from './ProcurementPlans'
import type { CanvassSummary, CatalogItem, InvItem, PoBudgetCheck, PrBudgetCheck, ProcFile, PurchaseOrder, PurchaseRequest, Ref, Supplier } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, today, useAction } from '../app/components'
import { ACCOUNTS, AccountField, useAccountNames } from '../app/AccountField'
import { useFundNames, useOfficeNames } from '../app/names'
import { CoaReports } from '../app/PrintDocument'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { RequestOverrideButton } from './BudgetPage'
import { PickField } from '../app/PickField'
import { CatalogItemField } from '../app/lookups'

const STATUS_COLOR: Record<string, 'default' | 'success' | 'warning' | 'error' | 'info'> = {
  DRAFT: 'info', PENDING: 'warning', APPROVED: 'success', COMPLETED: 'default', REJECTED: 'error', CANCELLED: 'default',
  PARTIALLY_SERVED: 'info', SERVED: 'default', CANCEL_PENDING: 'warning',
}

/** How a purchase order's delivery status reads (TOR 24.2.6): "not served" once its expected date passes with nothing delivered. */
export function poStatusLabel(po: Pick<PurchaseOrder, 'status' | 'late' | 'daysLate'>): string {
  if (po.status === 'APPROVED') return po.late ? `not served, ${po.daysLate} days late` : 'open'
  if (po.status === 'PARTIALLY_SERVED') return po.late ? `partially served, ${po.daysLate} days late` : 'partially served'
  return po.status.replace('_', ' ').toLowerCase()
}

/** Line amount as the server computes it: quantity × unit cost, rounded to centavos. */
export function lineAmount(quantity: string, unitCost: string): number {
  return Math.round((Number(quantity) || 0) * (Number(unitCost) || 0) * 100) / 100
}

export function ProcurementPage() {
  const [params, setParams] = useSearchParams()
  const tabs = [
    { id: 'requests', label: 'Purchase requests' },
    { id: 'cnas', label: 'CNAS (PS-DBM)' },
    { id: 'canvass', label: 'Canvass and award' },
    { id: 'orders', label: 'Purchase orders' },
    { id: 'frameworks', label: 'Framework agreements' },
    { id: 'plans', label: 'PPMP and APP' },
    { id: 'reports', label: 'Reports' },
  ]
  const tab = tabs.some((t) => t.id === params.get('tab')) ? params.get('tab')! : 'requests'
  return (
    <>
      <PageHeader title="Procurement"
        subtitle="Purchase requests pre-commit the budget when approved; canvasses rank suppliers' quotations and a person awards each item; purchase orders commit the budget when approved." />
      <Tabs value={tab} onChange={(_, v) => setParams({ tab: v })} sx={{ mb: 2 }}>
        {tabs.map((t) => <Tab key={t.id} value={t.id} label={t.label} />)}
      </Tabs>
      {tab === 'requests' && <Requests />}
      {tab === 'cnas' && <CnasCertificates />}
      {tab === 'canvass' && <Canvass />}
      {tab === 'orders' && <Orders />}
      {tab === 'frameworks' && <FrameworkAgreements />}
      {tab === 'plans' && <ProcurementPlans />}
      {tab === 'reports' && <Reports />}
    </>
  )
}

function Requests() {
  const { can } = useSession()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const [status, setStatus] = useState('')
  const list = useQuery({ queryKey: ['prs', status], queryFn: () => api<PurchaseRequest[]>(`/api/v1/procurement/requests?status=${status}`) })
  const [editing, setEditing] = useState<PurchaseRequest | 'new' | null>(null)
  const [open, setOpen] = useState<string | null>(null)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        <PickField size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">All</MenuItem>
          {['DRAFT', 'PENDING', 'APPROVED', 'COMPLETED', 'REJECTED', 'CANCELLED'].map((s) => <MenuItem key={s} value={s}>{s.toLowerCase()}</MenuItem>)}
        </PickField>
        {can('proc:pr:create') && <Button variant="contained" onClick={() => setEditing('new')}>New purchase request</Button>}
      </Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Purchase requests">
        <TableHead><TableRow><TableCell>PR no.</TableCell><TableCell>Date</TableCell><TableCell>Office</TableCell><TableCell>Fund</TableCell><TableCell>Purpose</TableCell><TableCell align="right">Estimate</TableCell><TableCell>Status</TableCell><TableCell>POs</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((p) => (
            <TableRow key={p.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{p.prNo ?? '—'}</TableCell><TableCell>{formatDate(p.prDate)}</TableCell><TableCell>{officeName(p.orgUnitCode)}</TableCell>
              <TableCell>{fundName(p.fundCode)}</TableCell><TableCell>{p.purpose}</TableCell><TableCell align="right">{peso(p.total)}</TableCell>
              <TableCell><Chip size="small" color={STATUS_COLOR[p.status] ?? 'default'} label={p.status.toLowerCase()} /></TableCell>
              <TableCell>{p.purchaseOrders.join(', ')}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                {p.status === 'DRAFT' && p.mine && <Button size="small" onClick={() => setEditing(p)}>Edit</Button>}
                <Button size="small" onClick={() => setOpen(p.id)}>Open</Button>
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={9}>No purchase requests.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {editing && <PrEditor pr={editing === 'new' ? null : editing} onClose={(id) => { setEditing(null); if (id) setOpen(id) }} />}
      {open && <PrDialog id={open} onClose={() => setOpen(null)} />}
    </>
  )
}

interface LineDraft { orgUnitId: string; accountCode: string; itemCode: string; description: string; unit: string; quantity: string; unitCost: string }

/** A line given a standard item code takes the item's code and unit, and its name if no description was typed (TOR 22.3.2). */
export function withCatalogItem<T extends { itemCode: string; description: string; unit: string }>(line: T, item: CatalogItem | undefined): T {
  if (!item) return line
  return { ...line, itemCode: item.code, unit: item.unit, description: line.description.trim() ? line.description : item.name }
}

function PrEditor({ pr, onClose }: { pr: PurchaseRequest | null; onClose: (savedId?: string) => void }) {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const units = useOfficeUnits() // a branch user picks only their offices (Inc 167)
  const cats = useQuery({ queryKey: ['pr-categories'], queryFn: () => api<{ code: string; name: string }[]>('/api/v1/procurement/pr-categories') })
  const [h, setH] = useState({ fundCode: pr?.fundCode ?? '', orgUnitId: pr?.orgUnitId ?? units.defaultId, category: pr?.category ?? '', purpose: pr?.purpose ?? '',
    requiredBy: pr?.requiredBy ?? '' })
  const [lines, setLines] = useState<LineDraft[]>(pr ? pr.lines.map((l) => ({ orgUnitId: l.orgUnitId, accountCode: l.accountCode, itemCode: l.itemCode ?? '',
    description: l.description, unit: l.unit, quantity: String(l.quantity), unitCost: String(l.unitCost) }))
    : [{ orgUnitId: '', accountCode: '', itemCode: '', description: '', unit: '', quantity: '', unitCost: '' }])
  const body = { ...h, category: h.category || null, requiredBy: h.requiredBy || null,
    lines: lines.map((l) => ({ ...l, orgUnitId: l.orgUnitId || h.orgUnitId || null, itemCode: l.itemCode || null })) }
  const save = useAction(() => pr ? api<PurchaseRequest>(`/api/v1/procurement/requests/${pr.id}`, { method: 'PUT', body })
    : api<PurchaseRequest>('/api/v1/procurement/requests', { method: 'POST', body }), [['prs']])
  const setLine = (i: number, k: keyof LineDraft, v: string) => setLines(lines.map((l, j) => (j === i ? { ...l, [k]: v } : l)))
  const total = lines.reduce((s, l) => s + lineAmount(l.quantity, l.unitCost), 0)
  return (
    <Dialog open onClose={() => onClose()} fullWidth maxWidth="lg">
      <DialogTitle>{pr ? `Edit ${pr.prNo ?? 'draft'}` : 'New purchase request'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <PickField label="Fund" value={h.fundCode} onChange={(e) => setH({ ...h, fundCode: e.target.value })} sx={{ minWidth: 180 }} required>
              {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
            </PickField>
            <PickField label="Requesting office" value={h.orgUnitId} onChange={(e) => setH({ ...h, orgUnitId: e.target.value })} sx={{ minWidth: 240 }} required>
              {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
            </PickField>
            {(cats.data ?? []).length > 0 && (
              <PickField label="Category" value={h.category} onChange={(e) => setH({ ...h, category: e.target.value })} sx={{ minWidth: 200 }} required>
                {(cats.data ?? []).map((c) => <MenuItem key={c.code} value={c.code}>{c.name}</MenuItem>)}
              </PickField>
            )}
            <TextField type="date" label="Needed by" value={h.requiredBy} onChange={(e) => setH({ ...h, requiredBy: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          </Stack>
          <TextField label="Purpose" value={h.purpose} onChange={(e) => setH({ ...h, purpose: e.target.value })} required multiline />
          <Typography variant="subtitle2">Items (each line may charge a different office's budget)</Typography>
          {lines.map((l, i) => (
            <Stack key={i} direction="row" sx={{ gap: 1, flexWrap: 'wrap' }}>
              <PickField size="small" label="Office charged" value={l.orgUnitId || h.orgUnitId} onChange={(e) => setLine(i, 'orgUnitId', e.target.value)} sx={{ width: 170 }}>
                {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code}</MenuItem>)}
              </PickField>
              <AccountField label="Account" value={l.accountCode} onChange={(c) => setLine(i, 'accountCode', c)} rule={ACCOUNTS.purchase} width={240} />
              <CatalogItemField size="small" label="Item" value={l.itemCode} onChange={(e) => setLine(i, 'itemCode', e.target.value)}
                onPick={(item) => setLines((ls) => ls.map((x, j) => (j === i ? withCatalogItem({ ...x, itemCode: item.code }, item) : x)))}
                sx={{ width: 220 }} helperText={i === 0 ? 'From the item master' : undefined} />
              <TextField size="small" label="Description" value={l.description} onChange={(e) => setLine(i, 'description', e.target.value)} sx={{ flex: 1, minWidth: 200 }} />
              <TextField size="small" label="Unit" value={l.unit} onChange={(e) => setLine(i, 'unit', e.target.value)} sx={{ width: 80 }} />
              <TextField size="small" label="Qty" value={l.quantity} onChange={(e) => setLine(i, 'quantity', e.target.value)} sx={{ width: 80 }} />
              <TextField size="small" label="Est. unit cost" value={l.unitCost} onChange={(e) => setLine(i, 'unitCost', e.target.value)} sx={{ width: 120 }} />
              <Typography variant="body2" sx={{ alignSelf: 'center', width: 110, textAlign: 'right' }}>{peso(lineAmount(l.quantity, l.unitCost))}</Typography>
              <Button size="small" color="error" disabled={lines.length === 1} onClick={() => setLines(lines.filter((_, j) => j !== i))}>Remove</Button>
            </Stack>
          ))}
          <Stack direction="row" sx={{ justifyContent: 'space-between' }}>
            <Button size="small" onClick={() => setLines([...lines, { orgUnitId: '', accountCode: '', itemCode: '', description: '', unit: '', quantity: '', unitCost: '' }])}>Add item</Button>
            <Typography variant="subtitle2">Estimate {peso(total)}</Typography>
          </Stack>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={() => onClose()}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending} onClick={() => save.mutate(undefined, { onSuccess: (p) => onClose(p.id) })}>Save draft</Button>
      </DialogActions>
    </Dialog>
  )
}

function Files({ files, uploadPath, canUpload, keys }: { files: ProcFile[]; uploadPath: string; canUpload: boolean; keys: string[][] }) {
  const add = useAction((f: File) => {
    const form = new FormData()
    form.append('file', f)
    return upload(uploadPath, form)
  }, keys)
  return (
    <Box sx={{ mt: 2 }}>
      <Typography variant="subtitle2">Attachments</Typography>
      <ErrorAlert error={add.error} />
      {files.map((f) => <Typography key={f.id} variant="body2"><a href={`/api/v1/attachments/${f.id}/content`}>{f.fileName}</a> · {formatDate(f.uploadedAt.slice(0, 10))}</Typography>)}
      {files.length === 0 && <Typography variant="body2">None.</Typography>}
      {canUpload && <Button component="label" size="small" disabled={add.isPending}>Attach a file (Word, Excel, PowerPoint, PDF)<input hidden type="file"
        onChange={(e) => { const f = e.target.files?.[0]; if (f) add.mutate(f) }} /></Button>}
    </Box>
  )
}

function PrDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const { can } = useSession()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const accountNames = useAccountNames()
  const pr = useQuery({ queryKey: ['pr', id], queryFn: () => api<PurchaseRequest>(`/api/v1/procurement/requests/${id}`) })
  // Checked again at approval, so an override can still be asked for while the PR awaits approval
  const checking = pr.data?.status === 'DRAFT' || pr.data?.status === 'PENDING'
  const checks = useQuery({ queryKey: ['pr-budget', id], enabled: checking, queryFn: () => api<PrBudgetCheck[]>(`/api/v1/procurement/requests/${id}/budget`) })
  const keys = [['pr', id], ['prs']]
  const [ack, setAck] = useState('')
  const submit = useAction(() => api(`/api/v1/procurement/requests/${id}/submit`, { method: 'POST', body: { budgetAcknowledgement: ack || null } }), keys)
  const [cancelling, setCancelling] = useState(false)
  const cancel = useAction((reason: string) => api(`/api/v1/procurement/requests/${id}/cancel`, { method: 'POST', body: { reason } }), keys)
  const p = pr.data
  // Ending inventory of stock items while preparing and approving the PR (TOR 23.12)
  const stock = useQuery({ queryKey: ['inv-items'], enabled: !!p && p.lines.some((l) => l.itemCode) && can('inv:read'),
    queryFn: () => api<InvItem[]>('/api/v1/inventory/items') })
  const onHand = (code: string | null) => (stock.data ?? []).find((i) => i.itemCode === code)
  const softExceeded = (checks.data ?? []).some((c) => c.exceeds && c.controlMode === 'SOFT')
  const canCancel = p && ((p.status === 'DRAFT' && p.mine) || (p.status === 'APPROVED' && can('proc:pr:approve')))
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{p ? `Purchase request ${p.prNo ?? '(draft)'}` : 'Purchase request'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={pr.error ?? submit.error} />
        {p && (
          <>
            <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>
              <Chip color={STATUS_COLOR[p.status] ?? 'default'} label={p.status.toLowerCase()} />
              <Chip label={`${fundName(p.fundCode)} · ${officeName(p.orgUnitCode)}`} />{p.category && <Chip label={p.category} />}
              {p.requiredBy && <Chip label={`Needed by ${formatDate(p.requiredBy)}`} />}
              {p.decisionReason && <Chip variant="outlined" label={p.decisionReason} />}
            </Stack>
            <Typography variant="body2" sx={{ mb: 1 }}>{p.purpose}</Typography>
            <Table size="small" aria-label="PR lines">
              <TableHead><TableRow><TableCell>#</TableCell><TableCell>Office</TableCell><TableCell>Account</TableCell><TableCell>Item</TableCell><TableCell align="right">Qty</TableCell><TableCell align="right">Est. cost</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Ordered</TableCell><TableCell align="right">Left</TableCell><TableCell align="right">Pre-committed</TableCell><TableCell align="right">On hand</TableCell></TableRow></TableHead>
              <TableBody>
                {p.lines.map((l) => (
                  <TableRow key={l.id}>
                    <TableCell>{l.lineNo}</TableCell><TableCell>{officeName(l.orgUnitCode)}</TableCell><TableCell><span style={{ fontFamily: 'monospace' }}>{l.accountCode}</span> {accountNames.get(l.accountCode ?? '') ?? ''}</TableCell>
                    <TableCell>{l.itemCode ? `${l.itemCode} · ` : ''}{l.description} ({l.unit})</TableCell>
                    <TableCell align="right">{l.quantity}</TableCell><TableCell align="right">{peso(l.unitCost)}</TableCell><TableCell align="right">{peso(l.amount)}</TableCell>
                    <TableCell align="right">{l.orderedQty}</TableCell><TableCell align="right">{l.remaining}</TableCell><TableCell align="right">{peso(l.preCommitted)}</TableCell>
                    <TableCell align="right">{onHand(l.itemCode) ? `${Number(onHand(l.itemCode)!.onHand.toFixed(4))} ${onHand(l.itemCode)!.unit}` : ''}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
            {checking && checks.data && (
              <Box sx={{ mt: 2 }}>
                <Typography variant="subtitle2">Budget</Typography>
                {checks.data.map((c) => (
                  <Typography key={c.lineNo} variant="body2" color={c.exceeds ? 'error' : undefined}>
                    Line {c.lineNo} ({officeName(c.orgUnitCode)} · {c.accountCode} {accountNames.get(c.accountCode ?? '') ?? ''}): {peso(c.amount)}{c.problem ? ` — ${c.problem}` : ` of ${peso(c.available ?? 0)} available (${(c.controlMode ?? '').toLowerCase()} control)`}
                  </Typography>
                ))}
                {checks.data.some((c) => c.exceeds && c.controlMode === 'HARD') && (
                  <>
                    <Alert severity="warning" sx={{ mt: 1 }}>A hard-controlled budget is exceeded: approval will be refused unless a budget override for this PR is approved.</Alert>
                    <RequestOverrideButton kind="pr" id={p.id} />
                  </>
                )}
                {p.status === 'DRAFT' && softExceeded && <TextField size="small" fullWidth sx={{ mt: 1 }} label="Reason for exceeding the budget" value={ack} onChange={(e) => setAck(e.target.value)} />}
              </Box>
            )}
            <Files files={p.attachments} uploadPath={`/api/v1/procurement/requests/${id}/attachments`} canUpload={can('proc:pr:create') || can('proc:canvass:manage')} keys={keys} />
            <DocumentHistory types={['PROC_PR']} refs={[id, p.prNo]} />
          </>
        )}
      </DialogContent>
      <DialogActions>
        {canCancel && <Button color="error" onClick={() => setCancelling(true)}>{p?.status === 'APPROVED' ? 'Cancel what is not ordered…' : 'Cancel draft…'}</Button>}
        {p?.status === 'DRAFT' && p.mine && <Button variant="contained" disabled={submit.isPending || (softExceeded && !ack.trim())} onClick={() => submit.mutate(undefined)}>Submit for approval</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {cancelling && <ReasonDialog open title="Cancel purchase request" confirmLabel="Cancel" danger busy={cancel.isPending} error={cancel.error}
        onConfirm={(r) => cancel.mutate(r, { onSuccess: () => setCancelling(false) })} onClose={() => setCancelling(false)} />}
    </Dialog>
  )
}

function Canvass() {
  const { can } = useSession()
  const prs = useQuery({ queryKey: ['prs', 'APPROVED'], queryFn: () => api<PurchaseRequest[]>('/api/v1/procurement/requests?status=APPROVED') })
  const [prId, setPrId] = useState('')
  const summary = useQuery({ queryKey: ['canvass', prId], enabled: !!prId, queryFn: () => api<CanvassSummary>(`/api/v1/procurement/requests/${prId}/canvass`) })
  const suppliers = useQuery({ queryKey: ['suppliers', '', 'ACTIVE'], queryFn: () => api<Supplier[]>('/api/v1/suppliers?q=&status=ACTIVE') })
  const [quoting, setQuoting] = useState<{ lineId: string; lineNo: number } | null>(null)
  const [awarding, setAwarding] = useState<{ lineId: string; supplierId: string; lowest: boolean; label: string } | null>(null)
  const keys = [['canvass', prId], ['prs']]
  const award = useAction((a: { lineId: string; supplierId: string; reason: string | null }) =>
    api(`/api/v1/procurement/pr-lines/${a.lineId}/award`, { method: 'POST', body: { supplierId: a.supplierId, reason: a.reason } }), keys)
  const manage = can('proc:canvass:manage')
  return (
    <>
      <PickField label="Approved purchase request" value={prId} onChange={(e) => setPrId(e.target.value)} sx={{ minWidth: 420, mb: 2 }}>
        {(prs.data ?? []).map((p) => <MenuItem key={p.id} value={p.id}>{p.prNo} · {p.purpose}</MenuItem>)}
      </PickField>
      <ErrorAlert error={prs.error ?? summary.error ?? award.error} />
      {summary.data && (
        <>
          <Typography variant="subtitle2">Summary of canvass, lowest first</Typography>
          {summary.data.lines.map((l) => (
            <Box key={l.lineId} sx={{ mb: 2, p: 1.5, border: 1, borderColor: 'divider', borderRadius: 1 }}>
              <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center', mb: 1 }}>
                <Typography variant="body2"><b>Line {l.lineNo}</b>: {l.description}, {l.quantity} {l.unit} (estimate {peso(l.estimate)} each; {l.remaining} left to order)</Typography>
                {manage && l.remaining > 0 && <Button size="small" onClick={() => setQuoting({ lineId: l.lineId, lineNo: l.lineNo })}>Record quotation</Button>}
              </Stack>
              <Table size="small">
                <TableHead><TableRow><TableCell>Rank</TableCell><TableCell>Supplier</TableCell><TableCell align="right">Unit price</TableCell><TableCell align="right">Amount</TableCell><TableCell>Delivery</TableCell><TableCell>Remarks</TableCell><TableCell /></TableRow></TableHead>
                <TableBody>
                  {l.quotes.map((q) => (
                    <TableRow key={q.supplierId} selected={q.awarded}>
                      <TableCell>{q.rank}{q.lowest && <Chip size="small" color="success" label="lowest" sx={{ ml: 1 }} />}</TableCell>
                      <TableCell>{q.supplierCode} · {q.supplierName}</TableCell><TableCell align="right">{peso(q.unitPrice)}</TableCell><TableCell align="right">{peso(q.amount)}</TableCell>
                      <TableCell>{q.deliveryDays !== null ? `${q.deliveryDays} days` : ''}</TableCell><TableCell>{q.remarks}</TableCell>
                      <TableCell align="right">{q.awarded ? <Chip size="small" color="primary" label="awarded" /> : manage && l.remaining > 0 &&
                        <Button size="small" disabled={award.isPending} onClick={() => q.lowest
                          ? award.mutate({ lineId: l.lineId, supplierId: q.supplierId, reason: null })
                          : setAwarding({ lineId: l.lineId, supplierId: q.supplierId, lowest: q.lowest, label: `${q.supplierCode} at ${peso(q.unitPrice)}` })}>Award</Button>}</TableCell>
                    </TableRow>
                  ))}
                  {l.quotes.length === 0 && <TableRow><TableCell colSpan={7}>No quotations yet.</TableCell></TableRow>}
                </TableBody>
              </Table>
              {l.awardReason && <Typography variant="body2" sx={{ mt: 1 }}>Award reason: {l.awardReason}</Typography>}
            </Box>
          ))}
        </>
      )}
      {quoting && <QuoteDialog line={quoting} suppliers={suppliers.data ?? []} keys={keys} onClose={() => setQuoting(null)} />}
      {awarding && (
        <ReasonDialog open title={`Award line to ${awarding.label}, which is not the lowest quotation`} confirmLabel="Award" busy={award.isPending} error={award.error}
          onConfirm={(r) => award.mutate({ lineId: awarding.lineId, supplierId: awarding.supplierId, reason: r }, { onSuccess: () => setAwarding(null) })}
          onClose={() => setAwarding(null)} />
      )}
    </>
  )
}

function QuoteDialog({ line, suppliers, keys, onClose }: { line: { lineId: string; lineNo: number }; suppliers: Supplier[]; keys: string[][]; onClose: () => void }) {
  const [f, setF] = useState({ supplierId: '', unitPrice: '', deliveryDays: '', remarks: '' })
  const save = useAction(() => api(`/api/v1/procurement/pr-lines/${line.lineId}/quotations`, { method: 'POST', body: { ...f, deliveryDays: f.deliveryDays ? Number(f.deliveryDays) : null } }), keys)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Quotation for line {line.lineNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField label="Supplier" value={f.supplierId} onChange={(e) => setF({ ...f, supplierId: e.target.value })} required>
            {suppliers.map((s) => <MenuItem key={s.id} value={s.id}>{s.code} {s.name}</MenuItem>)}
          </PickField>
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="Unit price" value={f.unitPrice} onChange={(e) => setF({ ...f, unitPrice: e.target.value })} required sx={{ flex: 1 }} />
            <TextField label="Delivery (days)" value={f.deliveryDays} onChange={(e) => setF({ ...f, deliveryDays: e.target.value })} sx={{ flex: 1 }} />
          </Stack>
          <TextField label="Remarks" value={f.remarks} onChange={(e) => setF({ ...f, remarks: e.target.value })} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.supplierId || !f.unitPrice} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button>
      </DialogActions>
    </Dialog>
  )
}

function Orders() {
  const { can } = useSession()
  const fundName = useFundNames()
  const [status, setStatus] = useState('')
  const list = useQuery({ queryKey: ['pos', status], queryFn: () => api<PurchaseOrder[]>(`/api/v1/procurement/orders?status=${status}`) })
  const [generating, setGenerating] = useState(false)
  const [open, setOpen] = useState<string | null>(null)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        <PickField size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 180 }}>
          <MenuItem value="">All</MenuItem>
          {['DRAFT', 'PENDING', 'APPROVED', 'PARTIALLY_SERVED', 'SERVED', 'CANCEL_PENDING', 'CANCELLED', 'REJECTED'].map((s) => <MenuItem key={s} value={s}>{s.replace('_', ' ').toLowerCase()}</MenuItem>)}
        </PickField>
        {can('proc:po:create') && <Button variant="contained" onClick={() => setGenerating(true)}>Generate from awards…</Button>}
      </Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Purchase orders">
        <TableHead><TableRow><TableCell>PO no.</TableCell><TableCell>Date</TableCell><TableCell>Supplier</TableCell><TableCell>Fund</TableCell><TableCell>Expected</TableCell><TableCell align="right">Amount</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((p) => (
            <TableRow key={p.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{p.poNo ?? '—'}</TableCell><TableCell>{formatDate(p.poDate)}</TableCell><TableCell>{p.supplierCode} · {p.supplierName}</TableCell>
              <TableCell>{fundName(p.fundCode)}</TableCell><TableCell>{formatDate(p.expectedDelivery)}</TableCell><TableCell align="right">{peso(p.totalAmount)}</TableCell>
              <TableCell><Chip size="small" color={p.late ? 'error' : STATUS_COLOR[p.status] ?? 'default'} label={poStatusLabel(p)} /></TableCell>
              <TableCell align="right"><Button size="small" onClick={() => setOpen(p.id)}>Open</Button></TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={8}>No purchase orders.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {generating && <GenerateDialog onClose={() => setGenerating(false)} />}
      {open && <PoDialog id={open} onClose={() => setOpen(null)} />}
    </>
  )
}

function GenerateDialog({ onClose }: { onClose: () => void }) {
  const fundName = useFundNames()
  const prs = useQuery({ queryKey: ['prs', 'APPROVED'], queryFn: () => api<PurchaseRequest[]>('/api/v1/procurement/requests?status=APPROVED') })
  const [chosen, setChosen] = useState<string[]>([])
  const [t, setT] = useState({ expectedDelivery: '', deliveryPlace: '', paymentTerms: '' })
  const gen = useAction(() => api<PurchaseOrder[]>('/api/v1/procurement/orders/generate', { method: 'POST', body: { prIds: chosen, terms: t } }), [['pos']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Generate purchase orders from awarded lines</DialogTitle>
      <DialogContent>
        <ErrorAlert error={gen.error} />
        {gen.data && <Alert severity="success" sx={{ mb: 1 }}>{gen.data.length} draft purchase order(s) created, one per supplier and fund.</Alert>}
        <Typography variant="body2" sx={{ mb: 1 }}>Choose one or more approved PRs, of one fund or several; their awarded lines are consolidated into one draft PO per supplier and fund.</Typography>
        {(prs.data ?? []).map((p) => (
          <Stack key={p.id} direction="row" sx={{ alignItems: 'center' }}>
            <Checkbox checked={chosen.includes(p.id)} onChange={(e) => setChosen(e.target.checked ? [...chosen, p.id] : chosen.filter((x) => x !== p.id))} />
            <Typography variant="body2">{p.prNo} · {fundName(p.fundCode)} · {p.purpose} ({p.lines.filter((l) => l.awardedSupplierId && l.remaining > 0).length} awarded lines to order)</Typography>
          </Stack>
        ))}
        <Stack direction="row" sx={{ gap: 2, mt: 2 }}>
          <TextField type="date" label="Expected delivery" value={t.expectedDelivery} onChange={(e) => setT({ ...t, expectedDelivery: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} required />
          <TextField label="Delivery place" value={t.deliveryPlace} onChange={(e) => setT({ ...t, deliveryPlace: e.target.value })} sx={{ flex: 1 }} />
          <TextField label="Payment terms" value={t.paymentTerms} onChange={(e) => setT({ ...t, paymentTerms: e.target.value })} sx={{ flex: 1 }} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        <Button variant="contained" disabled={gen.isPending || chosen.length === 0 || !t.expectedDelivery} onClick={() => gen.mutate(undefined)}>Generate drafts</Button>
      </DialogActions>
    </Dialog>
  )
}

function PoDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const { can } = useSession()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const accountNames = useAccountNames()
  const po = useQuery({ queryKey: ['po', id], queryFn: () => api<PurchaseOrder>(`/api/v1/procurement/orders/${id}`) })
  const checks = useQuery({ queryKey: ['po-budget', id], enabled: po.data?.status === 'DRAFT', queryFn: () => api<PoBudgetCheck[]>(`/api/v1/procurement/orders/${id}/budget`) })
  const keys = [['po', id], ['pos'], ['prs']]
  const [ack, setAck] = useState('')
  const submit = useAction(() => api(`/api/v1/procurement/orders/${id}/submit`, { method: 'POST', body: { budgetAcknowledgement: ack || null } }), keys)
  const discard = useAction(() => api(`/api/v1/procurement/orders/${id}/discard`, { method: 'POST', body: { reason: 'Discarded draft' } }), keys)
  const [cancelling, setCancelling] = useState(false)
  const cancel = useAction((reason: string) => api(`/api/v1/procurement/orders/${id}/cancel`, { method: 'POST', body: { reason } }), keys)
  const p = po.data
  const softExceeded = (checks.data ?? []).some((c) => c.exceeds && c.controlMode === 'SOFT')
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{p ? `Purchase order ${p.poNo ?? '(draft)'} · ${p.supplierName}` : 'Purchase order'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={po.error ?? submit.error ?? discard.error} />
        {p && (
          <>
            <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>
              <Chip color={p.late ? 'error' : STATUS_COLOR[p.status] ?? 'default'} label={poStatusLabel(p)} />
              <Chip label={`${fundName(p.fundCode)} · ${officeName(p.orgUnitCode)}`} /><Chip label={`Deliver by ${formatDate(p.expectedDelivery)}`} />
              {p.deliveryPlace && <Chip label={p.deliveryPlace} />}{p.paymentTerms && <Chip label={p.paymentTerms} />}
              {p.cancelReason && <Chip variant="outlined" label={`Cancellation: ${p.cancelReason}`} />}
            </Stack>
            <Table size="small" aria-label="PO lines">
              <TableHead><TableRow><TableCell>#</TableCell><TableCell>PR</TableCell><TableCell>Item</TableCell><TableCell align="right">Qty</TableCell><TableCell align="right">Unit price</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Delivered</TableCell></TableRow></TableHead>
              <TableBody>
                {p.lines.map((l) => (
                  <TableRow key={l.lineNo}>
                    <TableCell>{l.lineNo}</TableCell><TableCell>{l.prNo} / {l.prLineNo}</TableCell><TableCell>{l.description} ({l.unit})</TableCell>
                    <TableCell align="right">{l.quantity}</TableCell><TableCell align="right">{peso(l.unitPrice)}</TableCell><TableCell align="right">{peso(l.amount)}</TableCell>
                    <TableCell align="right">{l.deliveredQty}</TableCell>
                  </TableRow>
                ))}
                <TableRow><TableCell colSpan={5} sx={{ fontWeight: 700 }}>Total</TableCell><TableCell align="right" sx={{ fontWeight: 700 }}>{peso(p.totalAmount)}</TableCell><TableCell /></TableRow>
              </TableBody>
            </Table>
            {p.status === 'DRAFT' && checks.data && (
              <Box sx={{ mt: 2 }}>
                <Typography variant="subtitle2">Budget on approval</Typography>
                {checks.data.map((c) => (
                  <Typography key={c.lineNo} variant="body2" color={c.exceeds ? 'error' : undefined}>
                    Line {c.lineNo} ({c.accountCode} {accountNames.get(c.accountCode ?? '') ?? ''}): commits {peso(c.amount)}, releases {peso(c.released)} pre-committed{c.additional > 0 ? `, needs ${peso(c.additional)} more of ${peso(c.available ?? 0)} available` : ''}{c.problem ? ` — ${c.problem}` : ''}
                  </Typography>
                ))}
                {checks.data.some((c) => c.exceeds && c.controlMode === 'HARD') && (
                  <>
                    <Alert severity="warning" sx={{ mt: 1 }}>A hard-controlled budget is exceeded: approval will be refused unless a budget override for this PO is approved.</Alert>
                    <RequestOverrideButton kind="po" id={p.id} />
                  </>
                )}
                {softExceeded && <TextField size="small" fullWidth sx={{ mt: 1 }} label="Reason for exceeding the budget" value={ack} onChange={(e) => setAck(e.target.value)} />}
              </Box>
            )}
            <Files files={p.attachments} uploadPath={`/api/v1/procurement/orders/${id}/attachments`} canUpload={can('proc:po:create')} keys={keys} />
            <DocumentHistory types={['PROC_PO', 'PROC_PO_CANCEL']} refs={[id, p.poNo]} />
          </>
        )}
      </DialogContent>
      <DialogActions>
        {p?.status === 'DRAFT' && p.mine && <Button color="error" disabled={discard.isPending} onClick={() => discard.mutate(undefined)}>Discard draft</Button>}
        {p?.status === 'APPROVED' && can('proc:po:create') && p.lines.every((l) => l.deliveredQty === 0) && <Button color="error" onClick={() => setCancelling(true)}>Request cancellation…</Button>}
        {p && p.status !== 'DRAFT' && <Button onClick={() => window.print()}>Print</Button>}
        {p?.status === 'DRAFT' && p.mine && <Button variant="contained" disabled={submit.isPending || (softExceeded && !ack.trim())} onClick={() => submit.mutate(undefined)}>Submit for approval</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {cancelling && <ReasonDialog open title="Request cancellation of the purchase order" confirmLabel="Submit" danger busy={cancel.isPending} error={cancel.error}
        onConfirm={(r) => cancel.mutate(r, { onSuccess: () => setCancelling(false) })} onClose={() => setCancelling(false)} />}
    </Dialog>
  )
}

function Reports() {
  const [from, setFrom] = useState(today().slice(0, 8) + '01')
  const [to, setTo] = useState(today())
  const reg = useQuery({ queryKey: ['pr-register', from, to], queryFn: () => api<{ category: string; status: string; count: number; total: number }[]>(`/api/v1/procurement/requests/register?from=${from}&to=${to}`) })
  const [item, setItem] = useState('')
  const [query, setQuery] = useState('')
  const lowest = useQuery({ queryKey: ['lowest', query], enabled: !!query, queryFn: () => api<{ supplierCode: string; supplierName: string; unitPrice: number; unit: string; prNo: string }[]>(`/api/v1/procurement/lowest-prices?item=${encodeURIComponent(query)}&top=10`) })
  return (
    <>
      <CoaReports reports={[{ type: 'PO_SUMMARY', label: 'Summary of purchase orders', dates: 'period' }]} />
      <Typography variant="subtitle2">Processed purchase requests by category</Typography>
      <Stack direction="row" sx={{ gap: 2, my: 1 }}>
        <TextField type="date" size="small" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" size="small" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
      </Stack>
      <ErrorAlert error={reg.error ?? lowest.error} />
      <Table size="small" aria-label="PR register" sx={{ mb: 3 }}>
        <TableHead><TableRow><TableCell>Category</TableCell><TableCell>Status</TableCell><TableCell align="right">PRs</TableCell><TableCell align="right">Estimate</TableCell></TableRow></TableHead>
        <TableBody>
          {(reg.data ?? []).map((r, i) => <TableRow key={i}><TableCell>{r.category}</TableCell><TableCell>{r.status.toLowerCase()}</TableCell><TableCell align="right">{r.count}</TableCell><TableCell align="right">{peso(r.total)}</TableCell></TableRow>)}
          {reg.data?.length === 0 && <TableRow><TableCell colSpan={4}>No purchase requests in this period.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Typography variant="subtitle2">Lowest quotations for an item (top 10)</Typography>
      <Stack direction="row" sx={{ gap: 2, my: 1 }}>
        <CatalogItemField size="small" label="Item, or its exact description" value={item} onChange={(e) => setItem(e.target.value)} sx={{ minWidth: 320 }} />
        <Button onClick={() => setQuery(item.trim())} disabled={!item.trim()}>Show</Button>
      </Stack>
      {lowest.data && (
        <Table size="small" aria-label="Lowest quotations">
          <TableHead><TableRow><TableCell>#</TableCell><TableCell>Supplier</TableCell><TableCell align="right">Unit price</TableCell><TableCell>Unit</TableCell><TableCell>PR</TableCell></TableRow></TableHead>
          <TableBody>
            {lowest.data.map((r, i) => <TableRow key={i}><TableCell>{i + 1}</TableCell><TableCell>{r.supplierCode} · {r.supplierName}</TableCell><TableCell align="right">{peso(r.unitPrice)}</TableCell><TableCell>{r.unit}</TableCell><TableCell>{r.prNo}</TableCell></TableRow>)}
            {lowest.data.length === 0 && <TableRow><TableCell colSpan={5}>No quotations for this item.</TableCell></TableRow>}
          </TableBody>
        </Table>
      )}
    </>
  )
}
