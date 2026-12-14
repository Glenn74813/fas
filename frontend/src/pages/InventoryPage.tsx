import { useOfficeUnits } from '../app/offices'
import {
  Alert,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  MenuItem,
  Stack,
  Switch,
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
import { Link as RouterLink, useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { Iar, InvCategory, InvItem, InvSummary, InvWarehouse, ReceivablePo, Ref, Ris, Rsmi, StockCard } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, today, useAction } from '../app/components'
import { WriteDowns } from './WriteDowns'
import { DocumentHistory, HistoryButton, manilaTime, postedText } from '../app/DocumentHistory'
import { CoaReports, PrintButton } from '../app/PrintDocument'
import { useAccountNames } from '../app/AccountField'
import { useFundNames, useOfficeNames } from '../app/names'
import { useSession } from '../app/session'
import { InventoryAnalysisTab } from './InventoryAnalysis'
import { Counts, Movements } from './InventoryMovements'
import { peso } from './JournalsPage'
import { RequestOverrideButton } from './BudgetPage'
import { PickField } from '../app/PickField'
import { CoverageNote, useReportBy } from '../app/ReportBy'

const STATUS_COLOR: Record<string, 'default' | 'success' | 'warning' | 'error' | 'info'> = {
  DRAFT: 'info', PENDING: 'warning', ACCEPTED: 'success', APPROVED: 'success', ISSUED: 'default', REJECTED: 'error', CANCELLED: 'default',
}

const LEVEL_COLOR: Record<string, 'success' | 'warning' | 'error'> = { OK: 'success', REORDER: 'warning', CRITICAL: 'error' }

/** Quantities shown without trailing zeros (server sends four decimals). */
export const qty = (n: number | null | undefined) => (n === null || n === undefined ? '' : String(Number(n.toFixed(4))))

export function InventoryPage() {
  const [params, setParams] = useSearchParams()
  const tabs = [
    { id: 'items', label: 'Items' },
    { id: 'receiving', label: 'Receiving (IAR)' },
    { id: 'ris', label: 'Requisitions (RIS)' },
    { id: 'movements', label: 'Transfers, adjustments, returns' },
    { id: 'counts', label: 'Physical counts' },
    { id: 'writedowns', label: 'Write-downs' },
    { id: 'reports', label: 'Reports' },
    { id: 'analysis', label: 'Valuation and reconciliation' },
    { id: 'setup', label: 'Categories and warehouses' },
  ]
  const tab = tabs.some((t) => t.id === params.get('tab')) ? params.get('tab')! : 'items'
  return (
    <>
      <PageHeader title="Inventory"
        subtitle="Deliveries against purchase orders are inspected and accepted on an IAR; accepted stock enters the warehouse at the PO price and is issued on approved requisitions at FIFO or weighted-average cost. Transfers, adjustments, physical counts and returns to suppliers are approved before they move stock." />
      <Tabs value={tab} onChange={(_, v) => setParams({ tab: v })} sx={{ mb: 2 }} variant="scrollable">
        {tabs.map((t) => <Tab key={t.id} value={t.id} label={t.label} />)}
      </Tabs>
      {tab === 'items' && <Items />}
      {tab === 'receiving' && <Receiving />}
      {tab === 'ris' && <Requisitions />}
      {tab === 'movements' && <Movements />}
      {tab === 'counts' && <Counts />}
      {tab === 'writedowns' && <WriteDowns />}
      {tab === 'reports' && <Reports />}
      {tab === 'analysis' && <InventoryAnalysisTab />}
      {tab === 'setup' && <Setup />}
    </>
  )
}

function Items() {
  const { can } = useSession()
  const items = useQuery({ queryKey: ['inv-items'], queryFn: () => api<InvItem[]>('/api/v1/inventory/items') })
  const [editing, setEditing] = useState<InvItem | 'new' | null>(null)
  const [replenishing, setReplenishing] = useState(false)
  const [drafted, setDrafted] = useState(false)
  return (
    <>
      <ErrorAlert error={items.error} />
      <Stack direction="row" sx={{ gap: 1, mb: 1 }}>
        {can('inv:item:manage') && <Button variant="contained" onClick={() => setEditing('new')}>New item</Button>}
        {can('proc:pr:create') && <Button onClick={() => setReplenishing(true)} disabled={!(items.data ?? []).some((i) => i.stockLevel !== 'OK')}>Draft purchase request for low stock</Button>}
      </Stack>
      {drafted && <Alert severity="success" sx={{ mb: 1 }}>A draft purchase request was saved. Review, price and submit it under <RouterLink to="/procurement">Procurement</RouterLink>.</Alert>}
      <Table size="small" aria-label="Items">
        <TableHead><TableRow><TableCell>Item code</TableCell><TableCell>Name</TableCell><TableCell>Category</TableCell><TableCell>Costing</TableCell><TableCell align="right">On hand</TableCell><TableCell align="right">Value</TableCell><TableCell align="right">Reorder / critical</TableCell><TableCell>Level</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(items.data ?? []).map((i) => (
            <TableRow key={i.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{i.itemCode}</TableCell><TableCell>{i.name}{!i.active && <Chip size="small" label="inactive" sx={{ ml: 1 }} />}</TableCell>
              <TableCell>{i.categoryCode}</TableCell><TableCell>{i.costingMethod === 'FIFO' ? 'FIFO' : 'weighted average'}</TableCell>
              <TableCell align="right">{qty(i.onHand)} {i.unit}</TableCell><TableCell align="right">{peso(i.value)}</TableCell>
              <TableCell align="right">{qty(i.reorderPoint) || '—'} / {qty(i.criticalLevel) || '—'}</TableCell>
              <TableCell>{i.stocked ? <Chip size="small" color={LEVEL_COLOR[i.stockLevel]} label={i.stockLevel.toLowerCase()} /> : <Chip size="small" variant="outlined" label="not stocked" />}</TableCell>
              <TableCell align="right">{can('inv:item:manage') && <Button size="small" onClick={() => setEditing(i)}>Edit</Button>}</TableCell>
            </TableRow>
          ))}
          {items.data?.length === 0 && <TableRow><TableCell colSpan={9}>No items in the master file.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {editing && <ItemDialog item={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
      {replenishing && <ReplenishDialog items={(items.data ?? []).filter((i) => i.stockLevel !== 'OK' && i.active)} onClose={() => setReplenishing(false)}
        onDrafted={() => { setReplenishing(false); setDrafted(true) }} />}
    </>
  )
}

/** Items at or below their reorder point, with the quantities to request; saved as a draft PR in procurement (MP 11-08). */
function ReplenishDialog({ items, onClose, onDrafted }: { items: InvItem[]; onClose: () => void; onDrafted: () => void }) {
  const warehouses = useQuery({ queryKey: ['warehouses'], queryFn: () => api<InvWarehouse[]>('/api/v1/inventory/warehouses') })
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const cats = useQuery({ queryKey: ['pr-categories'], queryFn: () => api<{ code: string; name: string }[]>('/api/v1/procurement/pr-categories') })
  const [f, setF] = useState({ warehouseId: '', fundCode: '', category: '', purpose: '' })
  const [quantities, setQuantities] = useState<Record<string, string>>({})
  const [costs, setCosts] = useState<Record<string, string>>({})
  const chosen = items.filter((i) => Number(quantities[i.itemCode] || 0) > 0)
  const draft = useAction(() => api('/api/v1/inventory/replenishment', { method: 'POST', body: { ...f, category: f.category || null, purpose: f.purpose || null,
    lines: chosen.map((i) => ({ itemCode: i.itemCode, quantity: quantities[i.itemCode], unitCost: costs[i.itemCode] || null })) } }), [])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Draft purchase request for low stock</DialogTitle>
      <DialogContent>
        <ErrorAlert error={draft.error} />
        <Stack direction="row" sx={{ gap: 2, mt: 1, mb: 2, flexWrap: 'wrap' }}>
          <PickField label="Warehouse" value={f.warehouseId} onChange={(e) => setF({ ...f, warehouseId: e.target.value })} sx={{ minWidth: 240 }}>
            {(warehouses.data ?? []).map((w) => <MenuItem key={w.id} value={w.id}>{w.code} · {w.name}</MenuItem>)}
          </PickField>
          <PickField label="Fund" value={f.fundCode} onChange={(e) => setF({ ...f, fundCode: e.target.value })}>
            {(funds.data ?? []).map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}
          </PickField>
          {(cats.data ?? []).length > 0 && (
            <PickField label="PR category" value={f.category} onChange={(e) => setF({ ...f, category: e.target.value })}>
              {cats.data!.map((c) => <MenuItem key={c.code} value={c.code}>{c.name}</MenuItem>)}
            </PickField>
          )}
          <TextField label="Purpose (optional)" value={f.purpose} onChange={(e) => setF({ ...f, purpose: e.target.value })} sx={{ flex: 1, minWidth: 260 }} />
        </Stack>
        <Table size="small" aria-label="Items to request">
          <TableHead><TableRow><TableCell>Item</TableCell><TableCell align="right">On hand</TableCell><TableCell align="right">Reorder point</TableCell><TableCell>Quantity to request</TableCell><TableCell>Estimated unit cost</TableCell></TableRow></TableHead>
          <TableBody>
            {items.map((i) => (
              <TableRow key={i.itemCode}>
                <TableCell>{i.itemCode} · {i.name}</TableCell><TableCell align="right">{qty(i.onHand)} {i.unit}</TableCell><TableCell align="right">{qty(i.reorderPoint) || '—'}</TableCell>
                <TableCell sx={{ width: 180 }}><TextField value={quantities[i.itemCode] ?? ''} onChange={(e) => setQuantities({ ...quantities, [i.itemCode]: e.target.value })}
                  slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `Quantity of ${i.itemCode}` } }} /></TableCell>
                <TableCell sx={{ width: 180 }}><TextField value={costs[i.itemCode] ?? ''} onChange={(e) => setCosts({ ...costs, [i.itemCode]: e.target.value })}
                  placeholder={i.onHand > 0 ? 'average cost' : 'required'} slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `Unit cost of ${i.itemCode}` } }} /></TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
        <Typography variant="caption" color="text.secondary">Lines without an estimate use the item's average cost in the warehouse; each is charged to its inventory account. The PR is priced and submitted in Procurement.</Typography>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={draft.isPending || !f.warehouseId || !f.fundCode || chosen.length === 0} onClick={() => draft.mutate(undefined, { onSuccess: onDrafted })}>Save draft PR</Button>
      </DialogActions>
    </Dialog>
  )
}

function ItemDialog({ item, onClose }: { item: InvItem | null; onClose: () => void }) {
  const cats = useQuery({ queryKey: ['inv-categories'], queryFn: () => api<InvCategory[]>('/api/v1/inventory/categories') })
  const [f, setF] = useState({ itemCode: item?.itemCode ?? '', name: item?.name ?? '', description: item?.description ?? '', categoryCode: item?.categoryCode ?? '',
    unit: item?.unit ?? '', reorderPoint: item?.reorderPoint?.toString() ?? '', criticalLevel: item?.criticalLevel?.toString() ?? '', active: item?.active ?? true,
    stocked: item?.stocked ?? true, standardCode: item?.standardCode ?? '' })
  const body = { ...f, reorderPoint: f.stocked ? f.reorderPoint || null : null, criticalLevel: f.stocked ? f.criticalLevel || null : null,
    standardCode: f.standardCode.trim() || null }
  const save = useAction(() => item ? api(`/api/v1/inventory/items/${item.id}`, { method: 'PUT', body }) : api('/api/v1/inventory/items', { method: 'POST', body }),
    [['inv-items']])
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{item ? `Edit ${item.itemCode}` : 'New item'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Item code" value={f.itemCode} onChange={set('itemCode')} disabled={!!item} required helperText="As PCSO prescribes; up to 50 characters" />
          <TextField label="Name" value={f.name} onChange={set('name')} required />
          <TextField label="Description" value={f.description} onChange={set('description')} multiline />
          <Stack direction="row" sx={{ gap: 2 }}>
            <PickField label="Category" value={f.categoryCode} onChange={set('categoryCode')} required sx={{ flex: 2 }}>
              {(cats.data ?? []).map((c) => <MenuItem key={c.code} value={c.code}>{c.code} · {c.name}</MenuItem>)}
            </PickField>
            <TextField label="Unit" value={f.unit} onChange={set('unit')} required sx={{ flex: 1 }} />
          </Stack>
          <TextField label="Standard code (optional)" value={f.standardCode} onChange={set('standardCode')}
            helperText="An outside classification PCSO adopts for the item, if any" />
          <FormControlLabel control={<Switch checked={f.stocked} onChange={(e) => setF({ ...f, stocked: e.target.checked })} />}
            label={f.stocked ? 'Kept in stock: deliveries enter the stock card' : 'Not kept in stock (property, services): catalogued for its code only'} />
          {f.stocked && (
            <Stack direction="row" sx={{ gap: 2 }}>
              <TextField label="Reorder point" value={f.reorderPoint} onChange={set('reorderPoint')} sx={{ flex: 1 }} />
              <TextField label="Critical level (safety stock)" value={f.criticalLevel} onChange={set('criticalLevel')} sx={{ flex: 1 }} />
            </Stack>
          )}
          {item && <FormControlLabel control={<Switch checked={f.active} onChange={(e) => setF({ ...f, active: e.target.checked })} />} label="Active" />}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.itemCode.trim() || !f.name.trim() || !f.categoryCode} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button>
      </DialogActions>
    </Dialog>
  )
}

function Receiving() {
  const { can } = useSession()
  const fundName = useFundNames()
  const pos = useQuery({ queryKey: ['receivable-pos'], queryFn: () => api<ReceivablePo[]>('/api/v1/inventory/receivable-pos') })
  const iars = useQuery({ queryKey: ['iars'], queryFn: () => api<Iar[]>('/api/v1/inventory/iars') })
  const keys = [['iars'], ['receivable-pos'], ['inv-items']]
  const submit = useAction((id: string) => api(`/api/v1/inventory/iars/${id}/submit`, { method: 'POST', body: {} }), keys)
  const [receiving, setReceiving] = useState<ReceivablePo | null>(null)
  const [open, setOpen] = useState<Iar | null>(null)
  const [cancelling, setCancelling] = useState<Iar | null>(null)
  const cancel = useAction((a: { id: string; reason: string }) => api(`/api/v1/inventory/iars/${a.id}/cancel`, { method: 'POST', body: { reason: a.reason } }), keys)
  return (
    <>
      <ErrorAlert error={pos.error ?? iars.error ?? submit.error} />
      <Typography variant="subtitle2">Purchase orders awaiting delivery</Typography>
      <Table size="small" aria-label="POs awaiting delivery" sx={{ mb: 3 }}>
        <TableHead><TableRow><TableCell>PO</TableCell><TableCell>Supplier</TableCell><TableCell>Fund</TableCell><TableCell>Expected</TableCell><TableCell>Lines left to receive</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(pos.data ?? []).map((p) => (
            <TableRow key={p.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{p.poNo}</TableCell><TableCell>{p.supplierCode} · {p.supplierName}</TableCell><TableCell>{fundName(p.fundCode)}</TableCell>
              <TableCell>{formatDate(p.expectedDelivery)}</TableCell>
              <TableCell>{p.lines.filter((l) => l.receivable > 0).map((l) => `${l.description}: ${qty(l.receivable)} ${l.unit}`).join('; ') || 'awaiting acceptance'}</TableCell>
              <TableCell align="right">{can('inv:iar:create') && p.lines.some((l) => l.receivable > 0) && <Button size="small" onClick={() => setReceiving(p)}>Record delivery…</Button>}</TableCell>
            </TableRow>
          ))}
          {pos.data?.length === 0 && <TableRow><TableCell colSpan={6}>No approved purchase order awaits delivery.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Typography variant="subtitle2">Inspection and Acceptance Reports</Typography>
      <Table size="small" aria-label="IARs">
        <TableHead><TableRow><TableCell>IAR</TableCell><TableCell>PO</TableCell><TableCell>Supplier</TableCell><TableCell>DR / SI</TableCell><TableCell>Delivered</TableCell><TableCell>Warehouse</TableCell><TableCell align="right">Accepted value</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(iars.data ?? []).map((i) => (
            <TableRow key={i.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{i.iarNo ?? '—'}</TableCell><TableCell>{i.poNo}</TableCell><TableCell>{i.supplierCode}</TableCell>
              <TableCell>{i.drNo}{i.siNo ? ` / ${i.siNo}` : ''}</TableCell><TableCell>{formatDate(i.deliveryDate)}</TableCell><TableCell>{i.warehouseCode}</TableCell>
              <TableCell align="right">{peso(i.acceptedAmount)}</TableCell>
              <TableCell><Chip size="small" color={STATUS_COLOR[i.status] ?? 'default'} label={i.status.toLowerCase()} /></TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                {i.status === 'DRAFT' && i.mine && <Button size="small" disabled={submit.isPending} onClick={() => submit.mutate(i.id)}>Submit for acceptance</Button>}
                {i.status === 'DRAFT' && i.mine && <Button size="small" color="error" onClick={() => setCancelling(i)}>Cancel draft…</Button>}
                <Button size="small" onClick={() => setOpen(i)}>Open</Button>
              </TableCell>
            </TableRow>
          ))}
          {iars.data?.length === 0 && <TableRow><TableCell colSpan={9}>No IARs yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {receiving && <IarDialog po={receiving} onClose={() => setReceiving(null)} />}
      {open && <IarView iar={open} onClose={() => setOpen(null)} />}
      {cancelling && <ReasonDialog open title={`Cancel draft IAR for ${cancelling.poNo} (DR ${cancelling.drNo})`} confirmLabel="Cancel draft" danger reasonRequired={false}
        description="The draft is set aside; nothing has been received into stock yet." busy={cancel.isPending} error={cancel.error}
        onConfirm={(r) => cancel.mutate({ id: cancelling.id, reason: r }, { onSuccess: () => setCancelling(null) })} onClose={() => setCancelling(null)} />}
    </>
  )
}

function IarDialog({ po, onClose }: { po: ReceivablePo; onClose: () => void }) {
  const warehouses = useQuery({ queryKey: ['warehouses'], queryFn: () => api<InvWarehouse[]>('/api/v1/inventory/warehouses') })
  const open = po.lines.filter((l) => l.receivable > 0)
  const [h, setH] = useState({ warehouseId: '', deliveryDate: today(), drNo: '', siNo: '', inspectionRemarks: '' })
  const [lines, setLines] = useState(open.map((l) => ({ poLineId: l.lineId, qtyDelivered: String(qty(l.receivable)), qtyAccepted: String(qty(l.receivable)), batchNo: '', expiryDate: '' })))
  const save = useAction(() => api('/api/v1/inventory/iars', { method: 'POST', body: { poId: po.id, ...h,
    lines: lines.filter((l) => Number(l.qtyDelivered) > 0).map((l) => ({ ...l, expiryDate: l.expiryDate || null, batchNo: l.batchNo || null })) } }), [['iars'], ['receivable-pos']])
  const setLine = (i: number, k: string, v: string) => setLines(lines.map((l, j) => (j === i ? { ...l, [k]: v } : l)))
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>Delivery on PO {po.poNo} · {po.supplierName}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
          <PickField label="Warehouse" value={h.warehouseId} onChange={(e) => setH({ ...h, warehouseId: e.target.value })} sx={{ minWidth: 220 }} required>
            {(warehouses.data ?? []).filter((w) => w.active).map((w) => <MenuItem key={w.id} value={w.id}>{w.code} · {w.name}</MenuItem>)}
          </PickField>
          <TextField type="date" label="Delivered" value={h.deliveryDate} onChange={(e) => setH({ ...h, deliveryDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Delivery receipt no." value={h.drNo} onChange={(e) => setH({ ...h, drNo: e.target.value })} required />
          <TextField label="Sales invoice no." value={h.siNo} onChange={(e) => setH({ ...h, siNo: e.target.value })} />
        </Stack>
        <Table size="small">
          <TableHead><TableRow><TableCell>PO line</TableCell><TableCell>Item</TableCell><TableCell align="right">Left</TableCell><TableCell>Delivered</TableCell><TableCell>Accepted after inspection</TableCell><TableCell>Batch</TableCell><TableCell>Expiry</TableCell></TableRow></TableHead>
          <TableBody>
            {open.map((l, i) => (
              <TableRow key={l.lineId}>
                <TableCell>{l.lineNo}</TableCell><TableCell>{l.itemCode ? `${l.itemCode} · ` : ''}{l.description}{!l.stockItem && <Chip size="small" label="non-stock" sx={{ ml: 1 }} />}</TableCell>
                <TableCell align="right">{qty(l.receivable)} {l.unit}</TableCell>
                <TableCell><TextField size="small" value={lines[i]?.qtyDelivered ?? ''} onChange={(e) => setLine(i, 'qtyDelivered', e.target.value)} slotProps={{ htmlInput: { inputMode: 'decimal' } }} sx={{ width: 110, minWidth: 110 }} /></TableCell>
                <TableCell><TextField size="small" value={lines[i]?.qtyAccepted ?? ''} onChange={(e) => setLine(i, 'qtyAccepted', e.target.value)} slotProps={{ htmlInput: { inputMode: 'decimal' } }} sx={{ width: 110, minWidth: 110 }} /></TableCell>
                <TableCell><TextField size="small" value={lines[i]?.batchNo ?? ''} onChange={(e) => setLine(i, 'batchNo', e.target.value)} sx={{ width: 130, minWidth: 130 }} /></TableCell>
                <TableCell><TextField size="small" type="date" value={lines[i]?.expiryDate ?? ''} onChange={(e) => setLine(i, 'expiryDate', e.target.value)} /></TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
        <TextField label="Inspection remarks" value={h.inspectionRemarks} onChange={(e) => setH({ ...h, inspectionRemarks: e.target.value })} fullWidth multiline sx={{ mt: 2 }} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !h.warehouseId || !h.drNo.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save IAR draft</Button>
      </DialogActions>
    </Dialog>
  )
}

function IarView({ iar, onClose }: { iar: Iar; onClose: () => void }) {
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>Inspection and Acceptance Report {iar.iarNo ?? '(draft)'}</DialogTitle>
      <DialogContent>
        <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>
          <Chip color={STATUS_COLOR[iar.status] ?? 'default'} label={iar.status.toLowerCase()} /><Chip label={`PO ${iar.poNo}`} /><Chip label={`${iar.supplierCode} · ${iar.supplierName}`} />
          <Chip label={`DR ${iar.drNo}`} />{iar.siNo && <Chip label={`SI ${iar.siNo}`} />}<Chip label={`Delivered ${formatDate(iar.deliveryDate)}`} /><Chip label={iar.warehouseCode} />
        </Stack>
        <Table size="small">
          <TableHead><TableRow><TableCell>#</TableCell><TableCell>Item</TableCell><TableCell align="right">Delivered</TableCell><TableCell align="right">Accepted</TableCell><TableCell align="right">Unit cost</TableCell><TableCell align="right">Amount</TableCell><TableCell>Batch / expiry</TableCell></TableRow></TableHead>
          <TableBody>
            {iar.lines.map((l) => (
              <TableRow key={l.lineNo}>
                <TableCell>{l.lineNo}</TableCell><TableCell>{l.itemCode ? `${l.itemCode} · ` : ''}{l.description}</TableCell><TableCell align="right">{qty(l.qtyDelivered)} {l.unit}</TableCell>
                <TableCell align="right">{qty(l.qtyAccepted)}</TableCell><TableCell align="right">{peso(l.unitCost)}</TableCell><TableCell align="right">{peso(l.amount)}</TableCell>
                <TableCell>{[l.batchNo, l.expiryDate && formatDate(l.expiryDate)].filter(Boolean).join(' / ')}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
        {iar.inspectionRemarks && <Typography variant="body2" sx={{ mt: 2 }}>Inspection: {iar.inspectionRemarks}</Typography>}
        {iar.decisionReason && <Typography variant="body2">Decision: {iar.decisionReason}</Typography>}
        <DocumentHistory types={['INV_IAR']} refs={[iar.id, iar.iarNo]} />
      </DialogContent>
      <DialogActions>{iar.status !== 'DRAFT' && <PrintButton type="INSPECTION_ACCEPTANCE_REPORT" docRef={iar.id} label="Print IAR" title={`Inspection and Acceptance Report ${iar.iarNo ?? ''}`} />}<Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

function Requisitions() {
  const { can } = useSession()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const list = useQuery({ queryKey: ['ris'], queryFn: () => api<Ris[]>('/api/v1/inventory/ris') })
  const keys = [['ris'], ['inv-items']]
  const [submitting, setSubmitting] = useState<Ris | null>(null)
  const [creating, setCreating] = useState(false)
  const [issuing, setIssuing] = useState<Ris | null>(null)
  const [cancelling, setCancelling] = useState<Ris | null>(null)
  const cancel = useAction((reason: string) => api(`/api/v1/inventory/ris/${cancelling!.id}/cancel`, { method: 'POST', body: { reason } }), keys)
  return (
    <>
      <ErrorAlert error={list.error} />
      {can('inv:ris:create') && <Button variant="contained" sx={{ mb: 1 }} onClick={() => setCreating(true)}>New requisition</Button>}
      <Table size="small" aria-label="Requisitions">
        <TableHead><TableRow><TableCell>RIS</TableCell><TableCell>Date</TableCell><TableCell>Office</TableCell><TableCell>Warehouse</TableCell><TableCell>Fund</TableCell><TableCell>Items</TableCell><TableCell>Status</TableCell><TableCell>Approved on</TableCell><TableCell>Posted on</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((r) => (
            <TableRow key={r.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{r.risNo ?? '—'}</TableCell><TableCell>{formatDate(r.risDate)}</TableCell><TableCell>{officeName(r.orgUnitCode)}</TableCell>
              <TableCell>{r.warehouseCode}</TableCell><TableCell>{fundName(r.fundCode)}</TableCell>
              <TableCell>{r.lines.map((l) => `${l.itemCode} × ${qty(r.status === 'ISSUED' ? l.issued : l.requested)}`).join(', ')}</TableCell>
              <TableCell><Chip size="small" color={STATUS_COLOR[r.status] ?? 'default'} label={r.status.toLowerCase()} /></TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{r.approvedAt ? manilaTime(r.approvedAt) : ''}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{postedText(r.journalNo, r.postedAt)}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                <HistoryButton types={['INV_RIS']} refs={[r.id, r.risNo]} title={`Requisition ${r.risNo ?? '(draft)'}`} />
                {r.status !== 'DRAFT' && <PrintButton size="small" type="REQUISITION_ISSUE_SLIP" docRef={r.id} label="Print RIS" title={`Requisition and Issue Slip ${r.risNo ?? ''}`} />}
                {r.status === 'DRAFT' && r.mine && <Button size="small" onClick={() => setSubmitting(r)}>Submit…</Button>}
                {r.status === 'APPROVED' && can('inv:issue') && !r.mine && <Button size="small" onClick={() => setIssuing(r)}>Issue…</Button>}
                {((r.status === 'DRAFT' && r.mine) || (r.status === 'APPROVED' && can('inv:issue'))) && <Button size="small" color="error" onClick={() => setCancelling(r)}>Cancel</Button>}
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={10}>No requisitions.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <RisDialog onClose={() => setCreating(false)} />}
      {submitting && <SubmitRisDialog ris={submitting} onClose={() => setSubmitting(null)} />}
      <Availability />
      {issuing && <IssueDialog ris={issuing} onClose={() => setIssuing(null)} />}
      {cancelling && <ReasonDialog open title={`Cancel ${cancelling.risNo ?? 'requisition'}`} confirmLabel="Cancel" danger busy={cancel.isPending} error={cancel.error}
        onConfirm={(r) => cancel.mutate(r, { onSuccess: () => setCancelling(null) })} onClose={() => setCancelling(null)} />}
    </>
  )
}

interface BudgetLine { accountCode: string; estimate: number; available: number; controlMode: string; exceeds: boolean }

/** Submission, with the item-level budget check when the fund is budget-controlled (MP 11-10). */
function SubmitRisDialog({ ris, onClose }: { ris: Ris; onClose: () => void }) {
  const accountNames = useAccountNames()
  const check = useQuery({ queryKey: ['ris-budget', ris.id], queryFn: () => api<BudgetLine[]>(`/api/v1/inventory/ris/${ris.id}/budget`) })
  const [ack, setAck] = useState('')
  const submit = useAction(() => api(`/api/v1/inventory/ris/${ris.id}/submit`, { method: 'POST', body: { budgetAcknowledgement: ack || null } }), [['ris'], ['inv-items']])
  const lines = check.data ?? []
  const soft = lines.some((l) => l.exceeds && l.controlMode === 'SOFT')
  const hard = lines.some((l) => l.exceeds && l.controlMode === 'HARD')
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Submit {ris.lines.map((l) => l.itemCode).join(', ')} for approval</DialogTitle>
      <DialogContent>
        <ErrorAlert error={check.error ?? submit.error} />
        {check.data && lines.length === 0 && <Typography variant="body2">The fund's requisitions are not checked against the budget item by item.</Typography>}
        {lines.length > 0 && (
          <>
            <Typography variant="body2" sx={{ mb: 1 }}>The estimated cost (at average cost) is held against the office's budget until the items are issued.</Typography>
            <Table size="small" aria-label="Budget check">
              <TableHead><TableRow><TableCell>Expense account</TableCell><TableCell align="right">Estimate</TableCell><TableCell align="right">Available</TableCell><TableCell /></TableRow></TableHead>
              <TableBody>
                {lines.map((l) => (
                  <TableRow key={l.accountCode}><TableCell><span style={{ fontFamily: 'monospace' }}>{l.accountCode}</span> {accountNames.get(l.accountCode) ?? ''}</TableCell><TableCell align="right">{peso(l.estimate)}</TableCell>
                    <TableCell align="right">{peso(l.available)}</TableCell><TableCell>{l.exceeds ? <Chip size="small" color={l.controlMode === 'HARD' ? 'error' : 'warning'} label="Over budget" /> : <Chip size="small" color="success" label="Within budget" />}</TableCell></TableRow>
                ))}
              </TableBody>
            </Table>
            {hard && (
              <>
                <Alert severity="error" sx={{ mt: 2 }}>The budget is hard-controlled and short: submission is refused unless a budget override for this requisition is approved.</Alert>
                <RequestOverrideButton kind="ris" id={ris.id} />
              </>
            )}
            {soft && <TextField label="Reason to proceed over budget" value={ack} onChange={(e) => setAck(e.target.value)} required multiline minRows={2} sx={{ mt: 2, width: '100%' }} />}
          </>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={submit.isPending || !check.data || (soft && !ack.trim())} onClick={() => submit.mutate(undefined, { onSuccess: onClose })}>Submit</Button>
      </DialogActions>
    </Dialog>
  )
}

interface StockAvailability { itemCode: string; itemName: string; unit: string; onHand: number; reserved: number; available: number }

/** Stock on hand, held for approved requisitions not yet issued, and free (MP 11-08). */
function Availability() {
  const warehouses = useQuery({ queryKey: ['warehouses'], queryFn: () => api<InvWarehouse[]>('/api/v1/inventory/warehouses') })
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const [wh, setWh] = useState('')
  const [fund, setFund] = useState('')
  const rows = useQuery({ queryKey: ['inv-availability', wh, fund], enabled: !!wh && !!fund,
    queryFn: () => api<StockAvailability[]>(`/api/v1/inventory/availability?warehouseId=${wh}&fund=${fund}`) })
  return (
    <>
      <Typography variant="subtitle2" sx={{ mt: 3, mb: 1 }}>Stock held for approved requisitions</Typography>
      <Stack direction="row" sx={{ gap: 2, mb: 1, flexWrap: 'wrap' }}>
        <PickField size="small" label="Warehouse" value={wh} onChange={(e) => setWh(e.target.value)} sx={{ minWidth: 240 }}>
          {(warehouses.data ?? []).map((w) => <MenuItem key={w.id} value={w.id}>{w.code} · {w.name}</MenuItem>)}
        </PickField>
        <PickField size="small" label="Fund" value={fund} onChange={(e) => setFund(e.target.value)}>
          {(funds.data ?? []).map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}
        </PickField>
      </Stack>
      <ErrorAlert error={rows.error} />
      {rows.data && (
        <Table size="small" aria-label="Stock availability">
          <TableHead><TableRow><TableCell>Item</TableCell><TableCell align="right">On hand</TableCell><TableCell align="right">Held for approved RIS</TableCell><TableCell align="right">Free</TableCell></TableRow></TableHead>
          <TableBody>
            {rows.data.map((r) => (
              <TableRow key={r.itemCode}><TableCell>{r.itemCode} · {r.itemName}</TableCell><TableCell align="right">{qty(r.onHand)} {r.unit}</TableCell>
                <TableCell align="right">{qty(r.reserved)}</TableCell><TableCell align="right" sx={{ color: r.available < 0 ? 'error.main' : undefined }}>{qty(r.available)}</TableCell></TableRow>
            ))}
            {rows.data.length === 0 && <TableRow><TableCell colSpan={4}>No stock in this warehouse and fund.</TableCell></TableRow>}
          </TableBody>
        </Table>
      )}
    </>
  )
}

function RisDialog({ onClose }: { onClose: () => void }) {
  const units = useOfficeUnits() // a branch user picks only their offices (Inc 167)
  const warehouses = useQuery({ queryKey: ['warehouses'], queryFn: () => api<InvWarehouse[]>('/api/v1/inventory/warehouses') })
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const items = useQuery({ queryKey: ['inv-items'], queryFn: () => api<InvItem[]>('/api/v1/inventory/items') })
  const [h, setH] = useState({ orgUnitId: units.defaultId, warehouseId: '', fundCode: '', purpose: '' })
  const [lines, setLines] = useState([{ itemCode: '', quantity: '' }])
  const save = useAction(() => api('/api/v1/inventory/ris', { method: 'POST', body: { ...h, lines: lines.filter((l) => l.itemCode) } }), [['ris']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>New requisition and issue slip</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Stack direction="row" sx={{ gap: 2 }}>
            <PickField label="Requesting office" value={h.orgUnitId} onChange={(e) => setH({ ...h, orgUnitId: e.target.value })} sx={{ flex: 1 }} required>
              {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
            </PickField>
            <PickField label="From warehouse" value={h.warehouseId} onChange={(e) => setH({ ...h, warehouseId: e.target.value })} sx={{ flex: 1 }} required>
              {(warehouses.data ?? []).filter((w) => w.active).map((w) => <MenuItem key={w.id} value={w.id}>{w.code} · {w.name}</MenuItem>)}
            </PickField>
            <PickField label="Fund" value={h.fundCode} onChange={(e) => setH({ ...h, fundCode: e.target.value })} sx={{ flex: 1 }} required>
              {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
            </PickField>
          </Stack>
          <TextField label="Purpose" value={h.purpose} onChange={(e) => setH({ ...h, purpose: e.target.value })} required />
          {lines.map((l, i) => {
            const it = (items.data ?? []).find((x) => x.itemCode === l.itemCode)
            return (
              <Stack key={i} direction="row" sx={{ gap: 1, alignItems: 'center' }}>
                <PickField size="small" label="Item" value={l.itemCode} onChange={(e) => setLines(lines.map((x, j) => (j === i ? { ...x, itemCode: e.target.value } : x)))} sx={{ flex: 1 }}>
                  {(items.data ?? []).filter((x) => x.active).map((x) => <MenuItem key={x.itemCode} value={x.itemCode}>{x.itemCode} · {x.name}</MenuItem>)}
                </PickField>
                <TextField size="small" label="Quantity" value={l.quantity} onChange={(e) => setLines(lines.map((x, j) => (j === i ? { ...x, quantity: e.target.value } : x)))} sx={{ width: 120 }} />
                <Typography variant="body2" sx={{ width: 160 }}>{it ? `${qty(it.onHand)} ${it.unit} on hand` : ''}</Typography>
              </Stack>
            )
          })}
          <Button size="small" sx={{ alignSelf: 'flex-start' }} onClick={() => setLines([...lines, { itemCode: '', quantity: '' }])}>Add item</Button>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !h.orgUnitId || !h.warehouseId || !h.fundCode || !h.purpose.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save draft</Button>
      </DialogActions>
    </Dialog>
  )
}

function IssueDialog({ ris, onClose }: { ris: Ris; onClose: () => void }) {
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const [q, setQ] = useState<Record<string, string>>(Object.fromEntries(ris.lines.map((l) => [l.itemCode, String(qty(Math.min(l.requested, l.onHand)))])))
  const issue = useAction(() => api(`/api/v1/inventory/ris/${ris.id}/issue`, { method: 'POST', body: { quantities: Object.fromEntries(Object.entries(q).map(([k, v]) => [k, v || '0'])) } }),
    [['ris'], ['inv-items']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Issue {ris.risNo} to {officeName(ris.orgUnitCode)}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={issue.error} />
        <Table size="small">
          <TableHead><TableRow><TableCell>Item</TableCell><TableCell align="right">Approved</TableCell><TableCell align="right">On hand ({ris.warehouseCode}, {fundName(ris.fundCode)})</TableCell><TableCell>Issue</TableCell></TableRow></TableHead>
          <TableBody>
            {ris.lines.map((l) => (
              <TableRow key={l.lineNo}>
                <TableCell>{l.itemCode} · {l.itemName}</TableCell><TableCell align="right">{qty(l.requested)} {l.unit}</TableCell><TableCell align="right">{qty(l.onHand)}</TableCell>
                <TableCell><TextField size="small" value={q[l.itemCode]} onChange={(e) => setQ({ ...q, [l.itemCode]: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} sx={{ width: 120, minWidth: 120 }} /></TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
        <Alert severity="info" sx={{ mt: 2 }}>Each item is issued at its category's cost (FIFO or weighted average) and charged to the requesting office.</Alert>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={issue.isPending} onClick={() => issue.mutate(undefined, { onSuccess: onClose })}>Issue</Button>
      </DialogActions>
    </Dialog>
  )
}

function Reports() {
  const fundName = useFundNames()
  const items = useQuery({ queryKey: ['inv-items'], queryFn: () => api<InvItem[]>('/api/v1/inventory/items') })
  const [itemCode, setItemCode] = useState('')
  const [asOf, setAsOf] = useState(today())
  const card = useQuery({ queryKey: ['stock-card', itemCode, asOf], enabled: !!itemCode, queryFn: () => api<StockCard>(`/api/v1/inventory/stock-card?itemCode=${encodeURIComponent(itemCode)}&asOf=${asOf}`) })
  // TOR 1.2, 1.4: the summary by the warehouses' offices, the RSMI by the requesting offices, under a sector, region, branch …
  const by = useReportBy(asOf)
  const summary = useQuery({ queryKey: ['inv-summary', asOf, by.param], queryFn: () => api<InvSummary>(`/api/v1/inventory/summary?asOf=${asOf}${by.param}`) })
  const [from, setFrom] = useState(today().slice(0, 8) + '01')
  const rsmi = useQuery({ queryKey: ['rsmi', from, asOf, by.param], queryFn: () => api<Rsmi>(`/api/v1/inventory/rsmi?from=${from}&to=${asOf}${by.param}`) })
  const itemOptions = (items.data ?? []).map((i) => ({ value: i.itemCode, label: `${i.itemCode} · ${i.name}` }))
  return (
    <>
      <CoaReports reports={[
        { type: 'RSMI', label: 'RSMI · Report of supplies and materials issued', dates: 'period', byDimension: true },
        { type: 'STOCK_CARD', label: 'Stock card', dates: 'asOf', choose: { label: 'Item', options: itemOptions } },
        { type: 'SUPPLIES_LEDGER_CARD', label: 'Supplies ledger card', dates: 'asOf', choose: { label: 'Item', options: itemOptions } },
        { type: 'ITEM_MASTER_LIST', label: 'Item master list', dates: 'asOf' },
        { type: 'AVAILABLE_SUPPLIES', label: 'Available and commonly-used supplies', dates: 'period' },
        { type: 'REORDERING_POINT', label: 'Reordering point', dates: 'asOf' },
        { type: 'STOCK_MOVEMENTS', label: 'Stock card movements', dates: 'period' },
        { type: 'IAR_MONITORING', label: 'IAR monitoring', dates: 'period' },
        { type: 'RIS_MONITORING', label: 'RIS monitoring', dates: 'period' },
        { type: 'INVENTORY_COUNTS', label: 'Physical counts of inventories', dates: 'period' },
        { type: 'BOOK_INVENTORY', label: 'Inventory Book (BIR book of accounts)', dates: 'asOf' },
      ]} />
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        <TextField type="date" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        {by.field}
      </Stack>
      <ErrorAlert error={card.error ?? summary.error ?? rsmi.error} />
      <CoverageNote coverage={summary.data?.coverage} />
      <Typography variant="subtitle2">Inventory summary (weighted-average cost)</Typography>
      <Table size="small" aria-label="Inventory summary" sx={{ mb: 3 }}>
        <TableHead><TableRow><TableCell>Item</TableCell><TableCell>Warehouse</TableCell><TableCell>Fund</TableCell><TableCell align="right">Quantity</TableCell><TableCell align="right">Unit cost</TableCell><TableCell align="right">Total cost</TableCell><TableCell>Last supplier / SI / DR</TableCell></TableRow></TableHead>
        <TableBody>
          {(summary.data?.rows ?? []).map((r, i) => (
            <TableRow key={i}>
              <TableCell>{r.itemCode} · {r.itemName}</TableCell><TableCell>{r.warehouseCode}</TableCell><TableCell>{fundName(r.fundCode)}</TableCell>
              <TableCell align="right">{qty(r.quantity)} {r.unit}</TableCell><TableCell align="right">{peso(r.averageCost)}</TableCell><TableCell align="right">{peso(r.totalCost)}</TableCell>
              <TableCell>{[r.lastSupplier, r.lastSiNo, r.lastDrNo].filter(Boolean).join(' / ')}</TableCell>
            </TableRow>
          ))}
          <TableRow><TableCell colSpan={5} sx={{ fontWeight: 700 }}>Total</TableCell><TableCell align="right" sx={{ fontWeight: 700 }}>{peso(summary.data?.totalCost ?? 0)}</TableCell><TableCell /></TableRow>
        </TableBody>
      </Table>
      <Typography variant="subtitle2">Stock card</Typography>
      <PickField size="small" label="Item" value={itemCode} onChange={(e) => setItemCode(e.target.value)} sx={{ minWidth: 300, my: 1 }}>
        {(items.data ?? []).map((i) => <MenuItem key={i.itemCode} value={i.itemCode}>{i.itemCode} · {i.name}</MenuItem>)}
      </PickField>
      {card.data && (
        <Table size="small" aria-label="Stock card" sx={{ mb: 3 }}>
          <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Reference</TableCell><TableCell>Office / supplier</TableCell><TableCell>DR / SI</TableCell><TableCell>Batch / expiry</TableCell><TableCell align="right">In</TableCell><TableCell align="right">Out</TableCell><TableCell align="right">Unit cost</TableCell><TableCell align="right">Balance</TableCell><TableCell align="right">Balance cost</TableCell></TableRow></TableHead>
          <TableBody>
            {card.data.lines.map((l, i) => (
              <TableRow key={i}>
                <TableCell>{formatDate(l.date)}</TableCell><TableCell>{l.docNo}{l.poNo ? ` (PO ${l.poNo})` : ''} · {l.warehouseCode} · {fundName(l.fundCode)}</TableCell>
                <TableCell>{l.type === 'ISSUE' ? l.office : l.supplier}</TableCell><TableCell>{[l.drNo, l.siNo].filter(Boolean).join(' / ')}</TableCell>
                <TableCell>{[l.batchNo, l.expiryDate && formatDate(l.expiryDate)].filter(Boolean).join(' / ')}</TableCell>
                <TableCell align="right">{l.qtyIn !== null ? `${qty(l.qtyIn)} (${peso(l.costIn ?? 0)})` : ''}</TableCell>
                <TableCell align="right">{l.qtyOut !== null ? `${qty(l.qtyOut)} (${peso(l.costOut ?? 0)})` : ''}</TableCell>
                <TableCell align="right">{peso(l.unitCost)}</TableCell><TableCell align="right">{qty(l.balanceQty)}</TableCell><TableCell align="right">{peso(l.balanceCost)}</TableCell>
              </TableRow>
            ))}
            {card.data.lines.length === 0 && <TableRow><TableCell colSpan={10}>No movements.</TableCell></TableRow>}
          </TableBody>
        </Table>
      )}
      <Typography variant="subtitle2">Supplies and materials issued (RSMI)</Typography>
      <TextField type="date" size="small" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} sx={{ my: 1 }} />
      <Table size="small" aria-label="RSMI">
        <TableHead><TableRow><TableCell>Date</TableCell><TableCell>RIS</TableCell><TableCell>Office</TableCell><TableCell>Item</TableCell><TableCell align="right">Quantity</TableCell><TableCell align="right">Unit cost</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
        <TableBody>
          {(rsmi.data?.rows ?? []).map((r, i) => (
            <TableRow key={i}><TableCell>{formatDate(r.date)}</TableCell><TableCell>{r.risNo}</TableCell><TableCell>{r.office}</TableCell><TableCell>{r.itemCode} · {r.itemName}</TableCell>
              <TableCell align="right">{qty(r.quantity)} {r.unit}</TableCell><TableCell align="right">{peso(r.unitCost)}</TableCell><TableCell align="right">{peso(r.amount)}</TableCell></TableRow>
          ))}
          <TableRow><TableCell colSpan={6} sx={{ fontWeight: 700 }}>Total</TableCell><TableCell align="right" sx={{ fontWeight: 700 }}>{peso(rsmi.data?.total ?? 0)}</TableCell></TableRow>
        </TableBody>
      </Table>
    </>
  )
}

function Setup() {
  const { can } = useSession()
  const officeName = useOfficeNames()
  const cats = useQuery({ queryKey: ['inv-categories'], queryFn: () => api<InvCategory[]>('/api/v1/inventory/categories') })
  const whs = useQuery({ queryKey: ['warehouses'], queryFn: () => api<InvWarehouse[]>('/api/v1/inventory/warehouses') })
  const units = useOfficeUnits() // a branch user picks only their offices (Inc 167)
  const [cat, setCat] = useState({ code: '', name: '', costingMethod: 'WEIGHTED_AVERAGE' })
  const addCat = useAction(() => api('/api/v1/inventory/categories', { method: 'POST', body: cat }), [['inv-categories']])
  const [changing, setChanging] = useState<InvCategory | null>(null)
  const change = useAction((reason: string) => api(`/api/v1/inventory/categories/${changing!.id}/costing-method`, { method: 'POST',
    body: { costingMethod: changing!.costingMethod === 'FIFO' ? 'WEIGHTED_AVERAGE' : 'FIFO', reason } }), [['inv-categories']])
  const [wh, setWh] = useState({ code: '', name: '', orgUnitId: units.defaultId, parentCode: '' })
  const addWh = useAction(() => api('/api/v1/inventory/warehouses', { method: 'POST', body: { ...wh, parentCode: wh.parentCode || null } }), [['warehouses']])
  const manage = can('inv:item:manage')
  return (
    <>
      <ErrorAlert error={cats.error ?? whs.error ?? addCat.error ?? addWh.error} />
      <Typography variant="subtitle2">Categories and costing methods</Typography>
      <Table size="small" sx={{ mb: 1 }}>
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Name</TableCell><TableCell>Costing method</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(cats.data ?? []).map((c) => (
            <TableRow key={c.id}>
              <TableCell>{c.code}</TableCell><TableCell>{c.name}</TableCell>
              <TableCell>{c.costingMethod === 'FIFO' ? 'FIFO' : 'weighted average'}{c.pendingMethod && <Chip size="small" color="warning" label={`change to ${c.pendingMethod.toLowerCase()} awaiting approval`} sx={{ ml: 1 }} />}</TableCell>
              <TableCell align="right">{manage && !c.pendingMethod && <Button size="small" onClick={() => setChanging(c)}>Change method…</Button>}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {manage && (
        <Stack direction="row" sx={{ gap: 1, mb: 3 }}>
          <TextField size="small" label="Code" value={cat.code} onChange={(e) => setCat({ ...cat, code: e.target.value })} />
          <TextField size="small" label="Name" value={cat.name} onChange={(e) => setCat({ ...cat, name: e.target.value })} />
          <PickField size="small" label="Costing" value={cat.costingMethod} onChange={(e) => setCat({ ...cat, costingMethod: e.target.value })} sx={{ minWidth: 180 }}>
            <MenuItem value="WEIGHTED_AVERAGE">Weighted average</MenuItem><MenuItem value="FIFO">FIFO</MenuItem>
          </PickField>
          <Button disabled={addCat.isPending || !cat.code || !cat.name} onClick={() => addCat.mutate(undefined, { onSuccess: () => setCat({ code: '', name: '', costingMethod: 'WEIGHTED_AVERAGE' }) })}>Add category</Button>
        </Stack>
      )}
      <Typography variant="subtitle2">Warehouses</Typography>
      <Table size="small" sx={{ mb: 1 }}>
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Name</TableCell><TableCell>Office</TableCell><TableCell>Under</TableCell></TableRow></TableHead>
        <TableBody>
          {(whs.data ?? []).map((w) => <TableRow key={w.id}><TableCell>{w.code}</TableCell><TableCell>{w.name}</TableCell><TableCell>{officeName(w.orgUnitCode)}</TableCell><TableCell>{w.parentCode ?? '—'}</TableCell></TableRow>)}
        </TableBody>
      </Table>
      {manage && (
        <Stack direction="row" sx={{ gap: 1 }}>
          <TextField size="small" label="Code" value={wh.code} onChange={(e) => setWh({ ...wh, code: e.target.value })} />
          <TextField size="small" label="Name" value={wh.name} onChange={(e) => setWh({ ...wh, name: e.target.value })} />
          <PickField size="small" label="Office" value={wh.orgUnitId} onChange={(e) => setWh({ ...wh, orgUnitId: e.target.value })} sx={{ minWidth: 180 }}>
            {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code}</MenuItem>)}
          </PickField>
          <PickField size="small" label="Under" value={wh.parentCode} onChange={(e) => setWh({ ...wh, parentCode: e.target.value })} sx={{ minWidth: 140 }}>
            <MenuItem value="">—</MenuItem>{(whs.data ?? []).map((w) => <MenuItem key={w.code} value={w.code}>{w.code}</MenuItem>)}
          </PickField>
          <Button disabled={addWh.isPending || !wh.code || !wh.name || !wh.orgUnitId} onClick={() => addWh.mutate(undefined, { onSuccess: () => setWh({ code: '', name: '', orgUnitId: units.defaultId, parentCode: '' }) })}>Add warehouse</Button>
        </Stack>
      )}
      {changing && <ReasonDialog open title={`Change ${changing.code} to ${changing.costingMethod === 'FIFO' ? 'weighted average' : 'FIFO'}`} confirmLabel="Submit for approval"
        busy={change.isPending} error={change.error} onConfirm={(r) => change.mutate(r, { onSuccess: () => setChanging(null) })} onClose={() => setChanging(null)} />}
    </>
  )
}
