import {
  Alert,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  IconButton,
  MenuItem,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  ToggleButton,
  ToggleButtonGroup,
  Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { Iar, InvItem, InvWarehouse, PhysicalCount, Ref, Returnable, StockDoc } from '../api/types'
import { ErrorAlert, ReasonDialog, formatDate, formatDateTime, today, useAction } from '../app/components'
import { PrintButton } from '../app/PrintDocument'
import { useFundNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'

const STATUS_COLOR: Record<string, 'default' | 'success' | 'warning' | 'error' | 'info'> = {
  DRAFT: 'info', OPEN: 'info', PENDING: 'warning', APPROVED: 'success', REJECTED: 'error', CANCELLED: 'default',
}

const TYPES = [
  { id: 'TRANSFER', label: 'Transfers', create: 'inv:transfer:create' },
  { id: 'ADJUSTMENT', label: 'Adjustments', create: 'inv:adjust:create' },
  { id: 'RETURN', label: 'Purchase returns', create: 'inv:return:create' },
] as const

const qty = (n: number | null | undefined) => (n === null || n === undefined ? '' : String(Number(n.toFixed(4))))

/** A signed adjustment quantity as the user means it: "+3" found, "-2" lost. */
export function signedQty(direction: 'ADD' | 'REMOVE', value: string): number | null {
  const n = Number(value)
  if (!value.trim() || !Number.isFinite(n) || n <= 0) return null
  return direction === 'ADD' ? n : -n
}

/** Count sheet lines the team still has to count. */
export function uncountedItems(lines: Pick<PhysicalCount['lines'][number], 'itemCode' | 'countedQty'>[]): string[] {
  return lines.filter((l) => l.countedQty === null).map((l) => l.itemCode)
}

export function Movements() {
  const { can } = useSession()
  const [type, setType] = useState<(typeof TYPES)[number]['id']>('TRANSFER')
  const list = useQuery({ queryKey: ['stock-docs', type], queryFn: () => api<StockDoc[]>(`/api/v1/inventory/documents?type=${type}`) })
  const keys = [['stock-docs'], ['inv-items'], ['iars']]
  const submit = useAction((id: string) => api(`/api/v1/inventory/documents/${id}/submit`, { method: 'POST', body: {} }), keys)
  const [creating, setCreating] = useState(false)
  const [open, setOpen] = useState<StockDoc | null>(null)
  const [cancelling, setCancelling] = useState<StockDoc | null>(null)
  const cancel = useAction((p: { id: string; reason: string }) => api(`/api/v1/inventory/documents/${p.id}/cancel`, { method: 'POST', body: { reason: p.reason } }), keys)
  const t = TYPES.find((x) => x.id === type)!
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <ToggleButtonGroup size="small" exclusive value={type} onChange={(_, v) => v && setType(v)} aria-label="Movement type">
          {TYPES.map((x) => <ToggleButton key={x.id} value={x.id}>{x.label}</ToggleButton>)}
        </ToggleButtonGroup>
        {can(t.create) && <Button variant="contained" onClick={() => setCreating(true)}>New {t.label.toLowerCase().replace(/s$/, '')}</Button>}
      </Stack>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        {type === 'TRANSFER' && 'Stock moves between warehouses at its cost; FIFO layers keep their receipt dates. Between offices the GL moves the value too.'}
        {type === 'ADJUSTMENT' && 'Losses and damage leave at cost; findings and corrections enter at the stated or average cost. Physical counts produce adjustments as well.'}
        {type === 'RETURN' && 'Accepted goods not yet invoiced go back to the supplier: they leave stock, the goods-received entry is reversed and the PO line awaits a replacement.'}
      </Typography>
      <ErrorAlert error={list.error ?? submit.error} />
      <Table size="small" aria-label={t.label}>
        <TableHead><TableRow><TableCell>Number</TableCell><TableCell>Date</TableCell><TableCell>Warehouse</TableCell><TableCell>{type === 'RETURN' ? 'IAR / supplier' : type === 'TRANSFER' ? 'To' : 'From'}</TableCell><TableCell>Reason</TableCell><TableCell align="right">Value</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((d) => (
            <TableRow key={d.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{d.docNo ?? '—'}</TableCell><TableCell>{formatDate(d.date)}</TableCell><TableCell>{d.warehouseCode}</TableCell>
              <TableCell>{type === 'RETURN' ? `${d.iarNo} · ${d.supplierName}` : type === 'TRANSFER' ? d.toWarehouseCode : d.countNo ? `count ${d.countNo}` : ''}</TableCell>
              <TableCell>{d.reason}</TableCell>
              <TableCell align="right">{d.status === 'APPROVED' ? peso(d.lines.reduce((s, l) => s + Math.abs(l.amount ?? 0), 0)) : ''}</TableCell>
              <TableCell><Chip size="small" color={STATUS_COLOR[d.status] ?? 'default'} label={d.status.toLowerCase()} /></TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                {d.status === 'DRAFT' && d.mine && <Button size="small" disabled={submit.isPending} onClick={() => submit.mutate(d.id)}>Submit</Button>}
                {d.status === 'DRAFT' && d.mine && <Button size="small" color="error" onClick={() => setCancelling(d)}>Cancel</Button>}
                <Button size="small" onClick={() => setOpen(d)}>Open</Button>
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={8}>None yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && type === 'TRANSFER' && <TransferDialog onClose={() => setCreating(false)} />}
      {creating && type === 'ADJUSTMENT' && <AdjustmentDialog onClose={() => setCreating(false)} />}
      {creating && type === 'RETURN' && <ReturnDialog onClose={() => setCreating(false)} />}
      {open && <DocView doc={open} onClose={() => setOpen(null)} />}
      {cancelling && (
        <ReasonDialog open title="Cancel draft" confirmLabel="Cancel draft" danger busy={cancel.isPending} error={cancel.error}
          onConfirm={(r) => cancel.mutate({ id: cancelling.id, reason: r }, { onSuccess: () => setCancelling(null) })} onClose={() => setCancelling(null)} />
      )}
    </>
  )
}

function useMasters() {
  const warehouses = useQuery({ queryKey: ['warehouses'], queryFn: () => api<InvWarehouse[]>('/api/v1/inventory/warehouses') })
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const items = useQuery({ queryKey: ['inv-items'], queryFn: () => api<InvItem[]>('/api/v1/inventory/items') })
  return { warehouses: (warehouses.data ?? []).filter((w) => w.active), funds: funds.data ?? [], items: (items.data ?? []).filter((i) => i.active) }
}

interface ItemLine { itemCode: string; quantity: string; direction: 'ADD' | 'REMOVE'; unitCost: string }

function ItemLines({ lines, setLines, items, adjust }: { lines: ItemLine[]; setLines: (l: ItemLine[]) => void; items: InvItem[]; adjust?: boolean }) {
  const set = (i: number, p: Partial<ItemLine>) => setLines(lines.map((l, j) => (j === i ? { ...l, ...p } : l)))
  return (
    <Table size="small">
      <TableBody>
        {lines.map((l, i) => (
          <TableRow key={i}>
            <TableCell>
              <PickField size="small" label="Item" value={l.itemCode} onChange={(e) => set(i, { itemCode: e.target.value })} sx={{ minWidth: 260 }}>
                {items.map((it) => <MenuItem key={it.id} value={it.itemCode}>{it.itemCode} · {it.name}</MenuItem>)}
              </PickField>
            </TableCell>
            {adjust && (
              <TableCell>
                <PickField size="small" label="Change" value={l.direction} onChange={(e) => set(i, { direction: e.target.value as ItemLine['direction'] })} sx={{ minWidth: 150 }}>
                  <MenuItem value="REMOVE">Remove (lost, damaged)</MenuItem>
                  <MenuItem value="ADD">Add (found, correction)</MenuItem>
                </PickField>
              </TableCell>
            )}
            <TableCell><TextField size="small" label="Quantity" value={l.quantity} onChange={(e) => set(i, { quantity: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} sx={{ width: 120 }} /></TableCell>
            {adjust && l.direction === 'ADD' && (
              <TableCell><TextField size="small" label="Unit cost (blank = average)" value={l.unitCost} onChange={(e) => set(i, { unitCost: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} sx={{ width: 200 }} /></TableCell>
            )}
            <TableCell><IconButton size="small" aria-label={`Remove line ${i + 1}`} onClick={() => setLines(lines.filter((_, j) => j !== i))}>×</IconButton></TableCell>
          </TableRow>
        ))}
        <TableRow><TableCell colSpan={4}><Button size="small" onClick={() => setLines([...lines, { itemCode: '', quantity: '', direction: 'REMOVE', unitCost: '' }])}>Add line</Button></TableCell></TableRow>
      </TableBody>
    </Table>
  )
}

function TransferDialog({ onClose }: { onClose: () => void }) {
  const m = useMasters()
  const [h, setH] = useState({ fromWarehouseId: '', toWarehouseId: '', fundCode: '', date: today(), reason: '' })
  const [lines, setLines] = useState<ItemLine[]>([{ itemCode: '', quantity: '', direction: 'REMOVE', unitCost: '' }])
  const save = useAction(() => api('/api/v1/inventory/transfers', { method: 'POST', body: { ...h, lines: lines.map((l) => ({ itemCode: l.itemCode, quantity: l.quantity })) } }),
    [['stock-docs']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>New transfer between warehouses</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
          <PickField label="From" value={h.fromWarehouseId} onChange={(e) => setH({ ...h, fromWarehouseId: e.target.value })} sx={{ minWidth: 200 }} required>
            {m.warehouses.map((w) => <MenuItem key={w.id} value={w.id}>{w.code} · {w.name}</MenuItem>)}
          </PickField>
          <PickField label="To" value={h.toWarehouseId} onChange={(e) => setH({ ...h, toWarehouseId: e.target.value })} sx={{ minWidth: 200 }} required>
            {m.warehouses.filter((w) => w.id !== h.fromWarehouseId).map((w) => <MenuItem key={w.id} value={w.id}>{w.code} · {w.name}</MenuItem>)}
          </PickField>
          <PickField label="Fund" value={h.fundCode} onChange={(e) => setH({ ...h, fundCode: e.target.value })} sx={{ minWidth: 150 }} required>
            {m.funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
          </PickField>
          <TextField type="date" label="Date" value={h.date} onChange={(e) => setH({ ...h, date: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
        <TextField label="Purpose" value={h.reason} onChange={(e) => setH({ ...h, reason: e.target.value })} fullWidth required sx={{ my: 1 }} />
        <ItemLines lines={lines} setLines={setLines} items={m.items} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !h.reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save draft</Button>
      </DialogActions>
    </Dialog>
  )
}

function AdjustmentDialog({ onClose }: { onClose: () => void }) {
  const m = useMasters()
  const [h, setH] = useState({ warehouseId: '', fundCode: '', date: today(), reason: '' })
  const [lines, setLines] = useState<ItemLine[]>([{ itemCode: '', quantity: '', direction: 'REMOVE', unitCost: '' }])
  const save = useAction(() => api('/api/v1/inventory/adjustments', { method: 'POST', body: { ...h,
    lines: lines.map((l) => ({ itemCode: l.itemCode, quantity: signedQty(l.direction, l.quantity), unitCost: l.direction === 'ADD' && l.unitCost ? l.unitCost : null })) } }),
  [['stock-docs']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>New stock adjustment</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
          <PickField label="Warehouse" value={h.warehouseId} onChange={(e) => setH({ ...h, warehouseId: e.target.value })} sx={{ minWidth: 220 }} required>
            {m.warehouses.map((w) => <MenuItem key={w.id} value={w.id}>{w.code} · {w.name}</MenuItem>)}
          </PickField>
          <PickField label="Fund" value={h.fundCode} onChange={(e) => setH({ ...h, fundCode: e.target.value })} sx={{ minWidth: 150 }} required>
            {m.funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
          </PickField>
          <TextField type="date" label="Date" value={h.date} onChange={(e) => setH({ ...h, date: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
        <TextField label="Reason (e.g. damaged in storage, found during housekeeping)" value={h.reason} onChange={(e) => setH({ ...h, reason: e.target.value })} fullWidth required sx={{ my: 1 }} />
        <ItemLines lines={lines} setLines={setLines} items={m.items} adjust />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !h.reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save draft</Button>
      </DialogActions>
    </Dialog>
  )
}

function ReturnDialog({ onClose }: { onClose: () => void }) {
  const iars = useQuery({ queryKey: ['iars', 'ACCEPTED'], queryFn: () => api<Iar[]>('/api/v1/inventory/iars?status=ACCEPTED') })
  const [iarId, setIarId] = useState('')
  const returnable = useQuery({ queryKey: ['returnable', iarId], enabled: !!iarId, queryFn: () => api<Returnable>(`/api/v1/inventory/iars/${iarId}/returnable`) })
  const [h, setH] = useState({ date: today(), reason: '' })
  const [quantities, setQuantities] = useState<Record<number, string>>({})
  const save = useAction(() => api('/api/v1/inventory/returns', { method: 'POST', body: { iarId, ...h,
    lines: Object.entries(quantities).filter(([, q]) => Number(q) > 0).map(([n, q]) => ({ iarLineNo: Number(n), quantity: q })) } }), [['stock-docs']])
  const r = returnable.data
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Return goods to the supplier</DialogTitle>
      <DialogContent>
        <ErrorAlert error={iars.error ?? returnable.error ?? save.error} />
        <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
          <PickField label="Accepted delivery (IAR)" value={iarId} onChange={(e) => { setIarId(e.target.value); setQuantities({}) }} sx={{ minWidth: 320 }} required>
            {(iars.data ?? []).map((i) => <MenuItem key={i.id} value={i.id}>{i.iarNo} · PO {i.poNo} · {i.supplierCode} · DR {i.drNo}</MenuItem>)}
          </PickField>
          <TextField type="date" label="Date" value={h.date} onChange={(e) => setH({ ...h, date: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
        <TextField label="Reason (e.g. defective, wrong specification)" value={h.reason} onChange={(e) => setH({ ...h, reason: e.target.value })} fullWidth required sx={{ my: 1 }} />
        {r && (
          <Table size="small" aria-label="Returnable lines">
            <TableHead><TableRow><TableCell>#</TableCell><TableCell>Item</TableCell><TableCell align="right">Accepted</TableCell><TableCell align="right">Returned</TableCell><TableCell align="right">Unit cost</TableCell><TableCell>Return</TableCell></TableRow></TableHead>
            <TableBody>
              {r.lines.map((l) => (
                <TableRow key={l.iarLineNo}>
                  <TableCell>{l.iarLineNo}</TableCell><TableCell>{l.itemCode ? `${l.itemCode} · ` : ''}{l.description}</TableCell>
                  <TableCell align="right">{qty(l.accepted)} {l.unit}</TableCell><TableCell align="right">{qty(l.returned)}</TableCell><TableCell align="right">{peso(l.unitCost)}</TableCell>
                  <TableCell><TextField size="small" value={quantities[l.iarLineNo] ?? ''} disabled={l.returnable <= 0} onChange={(e) => setQuantities({ ...quantities, [l.iarLineNo]: e.target.value })}
                    slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `Return quantity, line ${l.iarLineNo}` } }} sx={{ width: 120, minWidth: 120 }} helperText={`up to ${qty(l.returnable)}`} /></TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
        <Alert severity="info" sx={{ mt: 2 }}>Only goods not yet invoiced can be returned here; the return is refused on submission if the supplier's invoice for them was already matched.</Alert>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !iarId || !h.reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save draft</Button>
      </DialogActions>
    </Dialog>
  )
}

function DocView({ doc, onClose }: { doc: StockDoc; onClose: () => void }) {
  const fundName = useFundNames()
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{doc.type === 'TRANSFER' ? 'Transfer' : doc.type === 'ADJUSTMENT' ? 'Stock adjustment' : 'Purchase return'} {doc.docNo ?? '(draft)'}</DialogTitle>
      <DialogContent>
        <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>
          <Chip color={STATUS_COLOR[doc.status] ?? 'default'} label={doc.status.toLowerCase()} /><Chip label={fundName(doc.fundCode)} />
          <Chip label={doc.toWarehouseCode ? `${doc.warehouseCode} → ${doc.toWarehouseCode}` : doc.warehouseCode} /><Chip label={formatDate(doc.date)} />
          {doc.iarNo && <Chip label={`IAR ${doc.iarNo} · PO ${doc.poNo}`} />}{doc.supplierName && <Chip label={doc.supplierName} />}
        </Stack>
        <Typography sx={{ mb: 1 }}>{doc.reason}</Typography>
        <Table size="small">
          <TableHead><TableRow><TableCell>#</TableCell><TableCell>Item</TableCell><TableCell align="right">Quantity</TableCell><TableCell align="right">Unit cost</TableCell><TableCell align="right">Value</TableCell>{doc.type === 'RETURN' && <TableCell align="right">Cost out of stock</TableCell>}</TableRow></TableHead>
          <TableBody>
            {doc.lines.map((l) => (
              <TableRow key={l.lineNo}>
                <TableCell>{l.lineNo}</TableCell><TableCell>{l.itemCode ? `${l.itemCode} · ` : ''}{l.description}</TableCell>
                <TableCell align="right">{l.quantity > 0 && doc.type === 'ADJUSTMENT' ? '+' : ''}{qty(l.quantity)} {l.unit ?? ''}</TableCell>
                <TableCell align="right">{l.unitCost === null ? '' : peso(l.unitCost)}</TableCell><TableCell align="right">{l.amount === null ? '' : peso(l.amount)}</TableCell>
                {doc.type === 'RETURN' && <TableCell align="right">{l.costOut === null ? '—' : peso(l.costOut)}</TableCell>}
              </TableRow>
            ))}
          </TableBody>
        </Table>
        {doc.decisionReason && <Typography variant="body2" sx={{ mt: 2 }}>Decision: {doc.decisionReason}</Typography>}
      </DialogContent>
      <DialogActions>{doc.status !== 'DRAFT' && <Button onClick={() => window.print()}>Print</Button>}<Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

export function Counts() {
  const { can } = useSession()
  const fundName = useFundNames()
  const list = useQuery({ queryKey: ['counts'], queryFn: () => api<PhysicalCount[]>('/api/v1/inventory/counts') })
  const [opening, setOpening] = useState(false)
  const [openId, setOpenId] = useState<string | null>(null)
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        Opening a count records what the system holds in a warehouse for a fund; enter what was counted (0 for what was not found). Approval posts the
        differences as one adjustment. If stock of a counted item moves after the count opens, the count cannot be approved.
      </Typography>
      {can('inv:adjust:create') && <Button variant="contained" sx={{ mb: 2 }} onClick={() => setOpening(true)}>Open a count</Button>}
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Physical counts">
        <TableHead><TableRow><TableCell>Number</TableCell><TableCell>Date</TableCell><TableCell>Warehouse</TableCell><TableCell>Fund</TableCell><TableCell align="right">Shortage</TableCell><TableCell align="right">Overage</TableCell><TableCell>Adjustment</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((c) => (
            <TableRow key={c.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{c.countNo ?? '—'}</TableCell><TableCell>{formatDate(c.countDate)}</TableCell><TableCell>{c.warehouseCode}</TableCell>
              <TableCell>{fundName(c.fundCode)}</TableCell><TableCell align="right">{peso(c.shortageValue)}</TableCell><TableCell align="right">{peso(c.overageValue)}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{c.adjustmentNo ?? ''}</TableCell>
              <TableCell><Chip size="small" color={STATUS_COLOR[c.status] ?? 'default'} label={c.status.toLowerCase()} /></TableCell>
              <TableCell align="right"><Button size="small" onClick={() => setOpenId(c.id)}>{c.status === 'OPEN' && c.mine ? 'Count' : 'Open'}</Button></TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={9}>No counts yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {opening && <OpenCountDialog onClose={() => setOpening(false)} onOpened={(id) => { setOpening(false); setOpenId(id) }} />}
      {openId && <CountSheet id={openId} onClose={() => setOpenId(null)} />}
    </>
  )
}

function OpenCountDialog({ onClose, onOpened }: { onClose: () => void; onOpened: (id: string) => void }) {
  const m = useMasters()
  const [h, setH] = useState({ warehouseId: '', fundCode: '', countDate: today(), remarks: '' })
  const save = useAction(() => api<PhysicalCount>('/api/v1/inventory/counts', { method: 'POST', body: { ...h, remarks: h.remarks || null } }), [['counts']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Open a physical count</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField label="Warehouse" value={h.warehouseId} onChange={(e) => setH({ ...h, warehouseId: e.target.value })} required>
            {m.warehouses.map((w) => <MenuItem key={w.id} value={w.id}>{w.code} · {w.name}</MenuItem>)}
          </PickField>
          <PickField label="Fund" value={h.fundCode} onChange={(e) => setH({ ...h, fundCode: e.target.value })} required>
            {m.funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
          </PickField>
          <TextField type="date" label="Count date" value={h.countDate} onChange={(e) => setH({ ...h, countDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Remarks (count team, scope)" value={h.remarks} onChange={(e) => setH({ ...h, remarks: e.target.value })} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !h.warehouseId || !h.fundCode} onClick={() => save.mutate(undefined, { onSuccess: (c) => onOpened(c.id) })}>Open count</Button>
      </DialogActions>
    </Dialog>
  )
}

function CountSheet({ id, onClose }: { id: string; onClose: () => void }) {
  const fundName = useFundNames()
  const m = useMasters()
  const count = useQuery({ queryKey: ['count', id], queryFn: () => api<PhysicalCount>(`/api/v1/inventory/counts/${id}`) })
  const keys = [['count', id], ['counts']]
  const [entries, setEntries] = useState<Record<string, { countedQty: string; unitCost: string; remarks: string }>>({})
  const [extra, setExtra] = useState('')
  const record = useAction(() => api(`/api/v1/inventory/counts/${id}/entries`, { method: 'PUT', body: { entries: Object.entries(entries).map(([itemCode, e]) => ({
    itemCode, countedQty: e.countedQty === '' ? null : e.countedQty, unitCost: e.unitCost === '' ? null : e.unitCost, remarks: e.remarks || null })) } }), keys)
  const submit = useAction(() => api(`/api/v1/inventory/counts/${id}/submit`, { method: 'POST', body: {} }), keys)
  const [cancelling, setCancelling] = useState(false)
  const cancel = useAction((reason: string) => api(`/api/v1/inventory/counts/${id}/cancel`, { method: 'POST', body: { reason } }), keys)
  const c = count.data
  const editable = c?.status === 'OPEN' && c.mine
  const entry = (code: string) => entries[code] ?? { countedQty: '', unitCost: '', remarks: '' }
  const setEntry = (code: string, p: Partial<{ countedQty: string; unitCost: string; remarks: string }>) => setEntries({ ...entries, [code]: { ...entry(code), ...p } })
  const missing = c ? uncountedItems(c.lines).filter((code) => !entries[code]?.countedQty) : []
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>Physical count {c?.countNo ?? ''} · {c?.warehouseCode} · {fundName(c?.fundCode)}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={count.error ?? record.error ?? submit.error} />
        {c && (
          <>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>Opened {formatDateTime(c.openedAt)} · count date {formatDate(c.countDate)}{c.remarks ? ` · ${c.remarks}` : ''}</Typography>
            {c.decisionReason && <Alert severity="warning" sx={{ mb: 1 }}>{c.decisionReason}</Alert>}
            <Table size="small" aria-label="Count sheet">
              <TableHead><TableRow><TableCell>Item</TableCell><TableCell align="right">System</TableCell><TableCell>Counted</TableCell><TableCell align="right">Difference</TableCell><TableCell align="right">Unit cost</TableCell><TableCell align="right">Value</TableCell><TableCell>Remarks</TableCell></TableRow></TableHead>
              <TableBody>
                {c.lines.map((l) => (
                  <TableRow key={l.itemCode}>
                    <TableCell>{l.itemCode} · {l.itemName}</TableCell><TableCell align="right">{qty(l.systemQty)} {l.unit}</TableCell>
                    <TableCell>{editable
                      ? <TextField size="small" value={entry(l.itemCode).countedQty || (l.countedQty === null ? '' : qty(l.countedQty))} onChange={(e) => setEntry(l.itemCode, { countedQty: e.target.value })}
                          slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `Counted, ${l.itemCode}` } }} sx={{ width: 100 }} />
                      : qty(l.countedQty)}</TableCell>
                    <TableCell align="right">{l.variance === null ? '' : `${l.variance > 0 ? '+' : ''}${qty(l.variance)}`}</TableCell>
                    <TableCell align="right">{l.unitCost === null ? '' : peso(l.unitCost)}</TableCell>
                    <TableCell align="right" style={{ color: (l.varianceValue ?? 0) < 0 ? 'var(--mui-palette-error-main)' : undefined }}>{l.varianceValue === null ? '' : peso(l.varianceValue)}</TableCell>
                    <TableCell>{editable
                      ? <TextField size="small" value={entry(l.itemCode).remarks || (l.remarks ?? '')} onChange={(e) => setEntry(l.itemCode, { remarks: e.target.value })} slotProps={{ htmlInput: { 'aria-label': `Remarks, ${l.itemCode}` } }} />
                      : l.remarks}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
            {editable && (
              <Stack direction="row" sx={{ gap: 2, mt: 2, flexWrap: 'wrap', alignItems: 'center' }}>
                <PickField size="small" label="Found an item not on the sheet" value={extra} onChange={(e) => setExtra(e.target.value)} sx={{ minWidth: 280 }}>
                  {m.items.filter((i) => !c.lines.some((l) => l.itemCode === i.itemCode)).map((i) => <MenuItem key={i.id} value={i.itemCode}>{i.itemCode} · {i.name}</MenuItem>)}
                </PickField>
                {extra && <TextField size="small" label="Counted" value={entry(extra).countedQty} onChange={(e) => setEntry(extra, { countedQty: e.target.value })} sx={{ width: 110 }} />}
                {extra && <TextField size="small" label="Unit cost" value={entry(extra).unitCost} onChange={(e) => setEntry(extra, { unitCost: e.target.value })} sx={{ width: 130 }} />}
              </Stack>
            )}
            <Typography sx={{ mt: 2 }}>Shortage {peso(c.shortageValue)} · overage {peso(c.overageValue)}{c.adjustmentNo ? ` · posted as ${c.adjustmentNo}` : ''}</Typography>
            {editable && missing.length > 0 && <Alert severity="info" sx={{ mt: 1 }}>Still to count: {missing.join(', ')}</Alert>}
          </>
        )}
      </DialogContent>
      <DialogActions>
        {editable && <Button color="error" onClick={() => setCancelling(true)}>Cancel count…</Button>}
        {editable && <Button disabled={record.isPending || Object.keys(entries).length === 0} onClick={() => record.mutate(undefined, { onSuccess: () => { setEntries({}); setExtra('') } })}>Save counts</Button>}
        {editable && <Button variant="contained" disabled={submit.isPending || Object.keys(entries).length > 0 || (c?.uncounted ?? 0) > 0} onClick={() => submit.mutate(undefined)}>Submit for approval</Button>}
        {c && <PrintButton type="RPCI" docRef={c.id} label={c.status === 'OPEN' ? 'Print count sheet (RPCI)' : 'Print RPCI'} title={`Report on the Physical Count of Inventories ${c.countNo ?? ''}`} />}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {cancelling && <ReasonDialog open title={`Cancel physical count ${c?.countNo ?? ''}`} confirmLabel="Cancel count" danger reasonRequired={false} busy={cancel.isPending} error={cancel.error}
        description="The count is set aside and nothing is adjusted; its number, if it has one, is voided. Open a new count to count again."
        onConfirm={(r) => cancel.mutate(r, { onSuccess: () => { setCancelling(false); onClose() } })} onClose={() => setCancelling(false)} />}
    </Dialog>
  )
}
