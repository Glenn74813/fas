import { Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { Ref } from '../api/types'
import { ErrorAlert, formatDate, useAction } from '../app/components'
import { useFundNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'
import { ItemField } from '../app/lookups'

interface WriteDown {
  id: string; itemCode: string; itemName: string; warehouseCode: string; fundCode: string; date: string; quantity: number; costBefore: number
  nrvPerUnit: number; writeDown: number; basis: string; status: string
}
interface Warehouse { id: string; code: string; name: string }

/** Inventory written down to net realizable value (GAM Vol. I ch. 8): the value on hand falls, the quantity does not. */
export function WriteDowns() {
  const { can } = useSession()
  const fundName = useFundNames()
  const list = useQuery({ queryKey: ['inv-write-downs'], queryFn: () => api<WriteDown[]>('/api/v1/inventory/write-downs') })
  const [open, setOpen] = useState(false)
  return (
    <>
      <Stack direction="row" sx={{ mb: 2, gap: 2, alignItems: 'center' }}>
        <Typography variant="body2" color="text.secondary">When stock is worth less than its cost (obsolete, damaged, prices fallen), write it down to its net realizable value.</Typography>
        {can('inv:adjust:create') && <Button variant="contained" sx={{ ml: 'auto' }} onClick={() => setOpen(true)}>Write down</Button>}
      </Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Write-downs">
        <TableHead><TableRow><TableCell>Item</TableCell><TableCell>Warehouse</TableCell><TableCell>Date</TableCell><TableCell align="right">Quantity</TableCell>
          <TableCell align="right">Cost</TableCell><TableCell align="right">NRV a unit</TableCell><TableCell align="right">Write-down</TableCell><TableCell>Basis</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((w) => (
            <TableRow key={w.id}>
              <TableCell>{w.itemCode} · {w.itemName}</TableCell><TableCell>{w.warehouseCode} · {fundName(w.fundCode)}</TableCell><TableCell>{formatDate(w.date)}</TableCell>
              <TableCell align="right">{w.quantity}</TableCell><TableCell align="right">{peso(w.costBefore)}</TableCell><TableCell align="right">{peso(w.nrvPerUnit)}</TableCell>
              <TableCell align="right">{peso(w.writeDown)}</TableCell><TableCell>{w.basis}</TableCell>
              <TableCell><Chip size="small" color={w.status === 'APPROVED' ? 'success' : w.status === 'PENDING' ? 'warning' : 'default'}
                label={w.status === 'APPROVED' ? 'Posted' : w.status === 'PENDING' ? 'Awaiting approval' : w.status === 'REJECTED' ? 'Disapproved' : 'Withdrawn'} /></TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={9}>No write-downs.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {open && <WriteDownDialog onClose={() => setOpen(false)} />}
    </>
  )
}

function WriteDownDialog({ onClose }: { onClose: () => void }) {
  const warehouses = useQuery({ queryKey: ['warehouses'], queryFn: () => api<Warehouse[]>('/api/v1/inventory/warehouses') }).data ?? []
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') }).data ?? []
  const [f, setF] = useState({ itemCode: '', warehouseCode: '', fundCode: 'OPERATING', nrvPerUnit: '', basis: '' })
  const save = useAction(() => api('/api/v1/inventory/write-downs', { method: 'POST', body: { ...f, nrvPerUnit: Number(f.nrvPerUnit) } }), [['inv-write-downs'], ['tasks']])
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Write down to net realizable value</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <ItemField label="Item" value={f.itemCode} onChange={set('itemCode')} required />
          <Stack direction="row" sx={{ gap: 2 }}>
            <PickField label="Warehouse" value={f.warehouseCode} onChange={set('warehouseCode')} sx={{ flex: 1 }} required>
              {warehouses.map((w) => <MenuItem key={w.id} value={w.code}>{w.code} · {w.name}</MenuItem>)}
            </PickField>
            <PickField label="Fund" value={f.fundCode} onChange={set('fundCode')} sx={{ minWidth: 160 }}>
              {funds.map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}
            </PickField>
          </Stack>
          <TextField label="Net realizable value a unit" value={f.nrvPerUnit} onChange={set('nrvPerUnit')} required slotProps={{ htmlInput: { inputMode: 'decimal' } }}
            helperText="The estimated selling price or use value less the costs to complete and sell" />
          <TextField label="Basis" value={f.basis} onChange={set('basis')} required multiline minRows={2} helperText="e.g. the inspection report or current price quotes" />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.itemCode.trim() || !f.warehouseCode || f.nrvPerUnit === '' || !f.basis.trim()}
          onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}
