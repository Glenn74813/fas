import {
  Button, Checkbox, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField,
  Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { Cnas, PurchaseRequest } from '../api/types'
import { ErrorAlert, formatDate, today, useAction } from '../app/components'
import { PrintButton } from '../app/PrintDocument'
import { useSession } from '../app/session'
import { PickField } from '../app/PickField'

/**
 * Certificates of Non-Availability of Stock received from the Procurement Service - DBM: for common-use supplies PCSO
 * asked of PS-DBM by Agency Procurement Request, the certificate that they are out of stock lets PCSO buy them
 * through another mode of procurement (RA 12009 and its IRR).
 */
export function CnasCertificates() {
  const { can } = useSession()
  const [from, setFrom] = useState(`${today().slice(0, 4)}-01-01`)
  const [to, setTo] = useState(today())
  const list = useQuery({ queryKey: ['cnas', from, to], queryFn: () => api<Cnas[]>(`/api/v1/procurement/cnas?from=${from}&to=${to}`) })
  const [adding, setAdding] = useState(false)
  const rows = list.data ?? []
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        Certificates of Non-Availability of Stock from PS-DBM, recorded against the approved purchase request whose common-use items they cover.
      </Typography>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField type="date" size="small" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" size="small" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        {can('proc:canvass:manage') && <Button variant="contained" onClick={() => setAdding(true)}>Record a CNAS</Button>}
      </Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Certificates of non-availability of stock">
        <TableHead><TableRow><TableCell>CNAS no.</TableCell><TableCell>Date</TableCell><TableCell>APR no.</TableCell><TableCell>PR no.</TableCell><TableCell>End-user</TableCell><TableCell>Items</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {rows.map((c) => (
            <TableRow key={c.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{c.cnasNo}</TableCell><TableCell>{formatDate(c.issuedOn)}</TableCell>
              <TableCell>{c.aprNo} of {formatDate(c.aprDate)}</TableCell><TableCell>{c.prNo}</TableCell><TableCell>{c.endUser}</TableCell>
              <TableCell>{c.lines.map((l) => l.description).join('; ')}</TableCell>
              <TableCell><PrintButton size="small" type="CNAS" docRef={c.id} label="Print" title={`CNAS ${c.cnasNo}`} /></TableCell>
            </TableRow>
          ))}
          {list.data && rows.length === 0 && <TableRow><TableCell colSpan={7}>No certificates in the period.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {adding && <CnasDialog onClose={() => setAdding(false)} />}
    </>
  )
}

function CnasDialog({ onClose }: { onClose: () => void }) {
  const prs = useQuery({ queryKey: ['prs', 'APPROVED'], queryFn: () => api<PurchaseRequest[]>('/api/v1/procurement/requests?status=APPROVED') })
  const [prId, setPrId] = useState('')
  const pr = (prs.data ?? []).find((p) => p.id === prId)
  const [f, setF] = useState({ cnasNo: '', issuedOn: today(), aprNo: '', aprDate: today(), certifiedBy: '', remarks: '' })
  const [picked, setPicked] = useState<Record<string, { on: boolean; quantity: string; remarks: string }>>({})
  const lines = (pr?.lines ?? []).filter((l) => picked[l.id]?.on)
  const save = useAction(() => api('/api/v1/procurement/cnas', { method: 'POST', body: { prId, ...f, certifiedBy: f.certifiedBy || null, remarks: f.remarks || null,
    lines: lines.map((l) => ({ prLineId: l.id, quantity: picked[l.id]?.quantity || null, remarks: picked[l.id]?.remarks || null })) } }), [['cnas']])
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const pick = (id: string, p: Partial<{ on: boolean; quantity: string; remarks: string }>) =>
    setPicked({ ...picked, [id]: { on: false, quantity: '', remarks: '', ...picked[id], ...p } })
  return (
    <Dialog open onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>Record a Certificate of Non-Availability of Stock</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error ?? prs.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField label="Purchase request (approved)" value={prId} onChange={(e) => { setPrId(e.target.value); setPicked({}) }} required>
            {(prs.data ?? []).map((p) => <MenuItem key={p.id} value={p.id}>{p.prNo} · {p.purpose}</MenuItem>)}
          </PickField>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <TextField label="CNAS no." value={f.cnasNo} onChange={set('cnasNo')} required />
            <TextField type="date" label="CNAS date" value={f.issuedOn} onChange={set('issuedOn')} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField label="APR no." value={f.aprNo} onChange={set('aprNo')} required />
            <TextField type="date" label="APR date" value={f.aprDate} onChange={set('aprDate')} slotProps={{ inputLabel: { shrink: true } }} />
          </Stack>
          <TextField label="Certified by (PS-DBM officer)" value={f.certifiedBy} onChange={set('certifiedBy')} />
          {pr && (
            <Table size="small" aria-label="Items the certificate covers">
              <TableHead><TableRow><TableCell padding="checkbox" /><TableCell>Item</TableCell><TableCell>Unit</TableCell><TableCell align="right">Requested</TableCell><TableCell>Quantity not available</TableCell><TableCell>Remarks</TableCell></TableRow></TableHead>
              <TableBody>
                {pr.lines.map((l) => (
                  <TableRow key={l.id}>
                    <TableCell padding="checkbox"><Checkbox checked={!!picked[l.id]?.on} onChange={(e) => pick(l.id, { on: e.target.checked })} slotProps={{ input: { 'aria-label': `Item ${l.lineNo}` } }} /></TableCell>
                    <TableCell>{l.itemCode ? `${l.itemCode} · ` : ''}{l.description}</TableCell><TableCell>{l.unit}</TableCell><TableCell align="right">{l.quantity}</TableCell>
                    <TableCell><TextField size="small" value={picked[l.id]?.quantity ?? ''} placeholder={String(l.quantity)} disabled={!picked[l.id]?.on} onChange={(e) => pick(l.id, { quantity: e.target.value })} /></TableCell>
                    <TableCell><TextField size="small" value={picked[l.id]?.remarks ?? ''} placeholder="Not available" disabled={!picked[l.id]?.on} onChange={(e) => pick(l.id, { remarks: e.target.value })} /></TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          )}
          <TextField label="Remarks" value={f.remarks} onChange={set('remarks')} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !prId || !f.cnasNo.trim() || !f.aprNo.trim() || lines.length === 0}
          onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Record</Button>
      </DialogActions>
    </Dialog>
  )
}
