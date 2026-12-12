import { Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Paper, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { FrameworkAgreement, PurchaseRequest, Supplier } from '../api/types'
import { ErrorAlert, ReasonDialog, formatDate, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'
import { CatalogItemField } from '../app/lookups'

export const FRAMEWORK_STATUS: Record<FrameworkAgreement['status'], string> = {
  DRAFT: 'Draft', PENDING: 'Waiting for approval', ACTIVE: 'Approved', REJECTED: 'Not approved', TERMINATED: 'Ended early',
}

/** Request lines an agreement item can be called off for: approved, with quantity left, same item code (if the item has one) and unit. */
export function callableLines(prs: PurchaseRequest[], item: { itemCode: string | null; unit: string }) {
  return prs.filter((p) => p.status === 'APPROVED').flatMap((p) => p.lines.filter((l) => l.remaining > 0
    && (item.itemCode == null || l.itemCode === item.itemCode) && l.unit.toLowerCase() === item.unit.toLowerCase()).map((l) => ({ pr: p, line: l })))
}

/** Framework agreements and their call-offs (MP 12.2-05). */
export function FrameworkAgreements() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['frameworks'], queryFn: () => api<FrameworkAgreement[]>('/api/v1/procurement/framework-agreements') })
  const [open, setOpen] = useState<string | null>(null)
  const [creating, setCreating] = useState(false)
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        An agreement awarded to a supplier fixes its prices for a period, up to a ceiling. Once approved, approved request lines are awarded against it by call-off, without a new canvass.
      </Typography>
      {can('proc:canvass:manage') && <Button variant="contained" sx={{ mb: 2 }} onClick={() => setCreating(true)}>Record an agreement</Button>}
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Framework agreements">
        <TableHead><TableRow><TableCell>Reference</TableCell><TableCell>Title</TableCell><TableCell>Supplier</TableCell><TableCell>Period</TableCell>
          <TableCell align="right">Ceiling</TableCell><TableCell align="right">Called off</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((a) => (
            <TableRow key={a.id} hover onClick={() => setOpen(a.id)} sx={{ cursor: 'pointer' }}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{a.reference}</TableCell><TableCell>{a.title}</TableCell><TableCell>{a.supplierName}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(a.startDate)} to {formatDate(a.endDate)}</TableCell>
              <TableCell align="right">{peso(a.ceiling)}</TableCell><TableCell align="right">{peso(a.calledOff)}</TableCell>
              <TableCell><Chip size="small" variant="outlined" label={a.inForce ? 'In force' : FRAMEWORK_STATUS[a.status]} color={a.inForce ? 'success' : 'default'} /></TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={7}>No framework agreements.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <NewAgreement onClose={() => setCreating(false)} />}
      {open && <AgreementDialog id={open} onClose={() => setOpen(null)} />}
    </>
  )
}

interface ItemDraft { itemCode: string; description: string; unit: string; unitPrice: string; maxQuantity: string }

function NewAgreement({ onClose }: { onClose: () => void }) {
  const suppliers = useQuery({ queryKey: ['suppliers', '', 'ACTIVE'], queryFn: () => api<Supplier[]>('/api/v1/suppliers?q=&status=ACTIVE') })
  const [h, setH] = useState({ reference: '', title: '', supplierId: '', startDate: today(), endDate: '', ceiling: '' })
  const [items, setItems] = useState<ItemDraft[]>([{ itemCode: '', description: '', unit: '', unitPrice: '', maxQuantity: '' }])
  const save = useAction(() => api('/api/v1/procurement/framework-agreements', { method: 'POST', body: { ...h, ceiling: h.ceiling || null, endDate: h.endDate || null,
    items: items.map((i) => ({ itemCode: i.itemCode || null, description: i.description, unit: i.unit, unitPrice: i.unitPrice || null, maxQuantity: i.maxQuantity || null })) } }),
  [['frameworks']])
  const setI = (k: number, f: keyof ItemDraft, v: string) => setItems(items.map((x, j) => (j === k ? { ...x, [f]: v } : x)))
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Record a framework agreement</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <TextField size="small" label="Contract or award reference" value={h.reference} onChange={(e) => setH({ ...h, reference: e.target.value })} sx={{ width: 270 }} />
            <TextField size="small" label="Title" value={h.title} onChange={(e) => setH({ ...h, title: e.target.value })} sx={{ flex: 1, minWidth: 240 }} />
          </Stack>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <PickField size="small" label="Supplier" value={h.supplierId} onChange={(e) => setH({ ...h, supplierId: e.target.value })} sx={{ width: 260 }}>
              {(suppliers.data ?? []).map((s) => <MenuItem key={s.id} value={s.id}>{s.code} · {s.name}</MenuItem>)}
            </PickField>
            <TextField size="small" type="date" label="From" value={h.startDate} onChange={(e) => setH({ ...h, startDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} sx={{ width: 170 }} />
            <TextField size="small" type="date" label="To" value={h.endDate} onChange={(e) => setH({ ...h, endDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} sx={{ width: 170 }} />
            <TextField size="small" label="Ceiling" value={h.ceiling} onChange={(e) => setH({ ...h, ceiling: e.target.value })} sx={{ width: 160 }} />
          </Stack>
          <Typography variant="subtitle2">Items and agreed prices</Typography>
          {items.map((i, k) => (
            <Stack key={k} direction="row" sx={{ gap: 1, flexWrap: 'wrap' }}>
              <CatalogItemField size="small" label="Item" value={i.itemCode} onChange={(e) => setI(k, 'itemCode', e.target.value)} sx={{ width: 220 }} />
              <TextField size="small" label="Description" value={i.description} onChange={(e) => setI(k, 'description', e.target.value)} sx={{ flex: 1, minWidth: 200 }} />
              <TextField size="small" label="Unit" value={i.unit} onChange={(e) => setI(k, 'unit', e.target.value)} sx={{ width: 90 }} />
              <TextField size="small" label="Unit price" value={i.unitPrice} onChange={(e) => setI(k, 'unitPrice', e.target.value)} sx={{ width: 120 }} />
              <TextField size="small" label="Max quantity" value={i.maxQuantity} onChange={(e) => setI(k, 'maxQuantity', e.target.value)} sx={{ width: 120 }} />
              <Button size="small" color="error" disabled={items.length === 1} onClick={() => setItems(items.filter((_, j) => j !== k))}>Remove</Button>
            </Stack>
          ))}
          <Stack direction="row"><Button size="small" onClick={() => setItems([...items, { itemCode: '', description: '', unit: '', unitPrice: '', maxQuantity: '' }])}>Add item</Button></Stack>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save draft</Button>
      </DialogActions>
    </Dialog>
  )
}

function AgreementDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const { can } = useSession()
  const a = useQuery({ queryKey: ['framework', id], queryFn: () => api<FrameworkAgreement>(`/api/v1/procurement/framework-agreements/${id}`) })
  const prs = useQuery({ queryKey: ['prs', 'APPROVED'], enabled: !!a.data?.inForce, queryFn: () => api<PurchaseRequest[]>('/api/v1/procurement/requests?status=APPROVED') })
  const submit = useAction(() => api(`/api/v1/procurement/framework-agreements/${id}/submit`, { method: 'POST' }), [['framework', id], ['frameworks']])
  const terminate = useAction((reason: string) => api(`/api/v1/procurement/framework-agreements/${id}/terminate`, { method: 'POST', body: { reason } }),
    [['framework', id], ['frameworks']])
  const callOff = useAction((b: { itemId: string; prLineId: string }) => api(`/api/v1/procurement/framework-agreements/${id}/call-offs`, { method: 'POST', body: b }),
    [['framework', id], ['frameworks'], ['prs']])
  const [ending, setEnding] = useState(false)
  const [picked, setPicked] = useState<Record<string, string>>({})
  const f = a.data
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{f ? `${f.reference} · ${f.title}` : 'Framework agreement'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={a.error ?? submit.error ?? callOff.error} />
        {f && (
          <>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
              {f.supplierCode} · {f.supplierName} · {formatDate(f.startDate)} to {formatDate(f.endDate)} · ceiling {peso(f.ceiling)}, called off {peso(f.calledOff)}, {peso(f.remaining)} left
            </Typography>
            {!f.inForce && <Alert severity="info" sx={{ mb: 2 }}>{FRAMEWORK_STATUS[f.status]}{f.decisionReason ? `: ${f.decisionReason}` : ''}. Call-offs are made only while an approved agreement is in its period.</Alert>}
            <Paper variant="outlined" sx={{ mb: 2 }}>
              <Table size="small" aria-label="Agreement items">
                <TableHead><TableRow><TableCell>Item</TableCell><TableCell>Unit</TableCell><TableCell align="right">Agreed price</TableCell><TableCell align="right">Called off / maximum</TableCell>
                  {f.inForce && can('proc:canvass:manage') && <TableCell>Call off for a request line</TableCell>}</TableRow></TableHead>
                <TableBody>
                  {f.items.map((i) => {
                    const lines = callableLines(prs.data ?? [], i)
                    return (
                      <TableRow key={i.id}>
                        <TableCell>{i.itemCode ? `${i.itemCode} · ` : ''}{i.description}</TableCell><TableCell>{i.unit}</TableCell>
                        <TableCell align="right">{peso(i.unitPrice)}</TableCell><TableCell align="right">{i.calledQuantity}{i.maxQuantity != null ? ` / ${i.maxQuantity}` : ''}</TableCell>
                        {f.inForce && can('proc:canvass:manage') && (
                          <TableCell>
                            <Stack direction="row" sx={{ gap: 1 }}>
                              <PickField size="small" label="Request line" value={picked[i.id] ?? ''} onChange={(e) => setPicked({ ...picked, [i.id]: e.target.value })} sx={{ width: 240 }}>
                                {lines.map(({ pr, line }) => <MenuItem key={line.id} value={line.id}>{pr.prNo} line {line.lineNo} · {line.remaining} {line.unit}</MenuItem>)}
                                {lines.length === 0 && <MenuItem value="" disabled>No approved line matches</MenuItem>}
                              </PickField>
                              <Button size="small" variant="outlined" disabled={!picked[i.id] || callOff.isPending}
                                onClick={() => callOff.mutate({ itemId: i.id, prLineId: picked[i.id]! }, { onSuccess: () => setPicked({ ...picked, [i.id]: '' }) })}>Call off</Button>
                            </Stack>
                          </TableCell>
                        )}
                      </TableRow>
                    )
                  })}
                </TableBody>
              </Table>
            </Paper>
            <Typography variant="subtitle2" sx={{ mb: 1 }}>Call-offs</Typography>
            <Table size="small" aria-label="Call-offs">
              <TableHead><TableRow><TableCell>Request</TableCell><TableCell>Item</TableCell><TableCell align="right">Quantity</TableCell><TableCell align="right">Amount</TableCell><TableCell>Date</TableCell></TableRow></TableHead>
              <TableBody>
                {f.callOffs.map((c, k) => <TableRow key={k}><TableCell>{c.prNo} line {c.prLineNo}</TableCell><TableCell>{c.itemLineNo}</TableCell>
                  <TableCell align="right">{c.quantity}</TableCell><TableCell align="right">{peso(c.amount)}</TableCell><TableCell>{formatDate(c.at)}</TableCell></TableRow>)}
                {f.callOffs.length === 0 && <TableRow><TableCell colSpan={5}>None yet. A called-off line is awarded to the supplier; make its purchase order on the Purchase orders tab with "Generate from awards…".</TableCell></TableRow>}
              </TableBody>
            </Table>
          </>
        )}
      </DialogContent>
      <DialogActions>
        {f?.status === 'DRAFT' && f.preparedByMe && <Button variant="contained" disabled={submit.isPending} onClick={() => submit.mutate(undefined)}>Submit for approval</Button>}
        {f?.status === 'ACTIVE' && can('proc:canvass:manage') && <Button color="error" onClick={() => setEnding(true)}>End early</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {ending && <ReasonDialog open title="End the agreement early" confirmLabel="End" danger busy={terminate.isPending} error={terminate.error}
        onClose={() => setEnding(false)} onConfirm={(r) => terminate.mutate(r, { onSuccess: () => setEnding(false) })} />}
    </Dialog>
  )
}
