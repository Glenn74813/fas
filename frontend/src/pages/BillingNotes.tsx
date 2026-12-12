import { Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import { HistoryButton, manilaTime } from '../app/DocumentHistory'
import type { BillAdjustmentNote, BillingStatement } from '../api/types'
import { ErrorAlert, formatDate, useAction } from '../app/components'
import { CoaReports, PrintButton } from '../app/PrintDocument'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'

const STATUS_COLOR: Record<string, 'default' | 'warning' | 'success' | 'error'> = { PENDING: 'warning', APPROVED: 'success', REJECTED: 'error' }

/**
 * Credit and debit notes on bills (RMC 5-2021 Annex B item 12): a credit note reduces what the customer owes on a bill and
 * reverses its revenue and VAT; a debit note charges more through a new bill. Each is approved by a second person and
 * numbered in its own series, and prints as a supplementary document not valid for claim of input tax.
 */
export function NotesTab() {
  const { can } = useSession()
  const notes = useQuery({ queryKey: ['bill-notes'], queryFn: () => api<BillAdjustmentNote[]>('/api/v1/billing/notes') })
  const [creating, setCreating] = useState(false)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 1, alignItems: 'center', flexWrap: 'wrap' }}>
        {can('bill:bill:create') && <Button variant="contained" onClick={() => setCreating(true)}>New credit or debit note</Button>}
        <CoaReports title="Print a book of accounts (BIR)" reports={[{ type: 'BOOK_SALES_JOURNAL', label: 'Sales Journal', dates: 'period' }]} />
      </Stack>
      <ErrorAlert error={notes.error} />
      <Table size="small" aria-label="Credit and debit notes">
        <TableHead><TableRow><TableCell>Number</TableCell><TableCell>Kind</TableCell><TableCell>Date</TableCell><TableCell>Bill</TableCell><TableCell>Customer</TableCell>
          <TableCell>Reason</TableCell><TableCell align="right">VAT</TableCell><TableCell align="right">Total</TableCell><TableCell>Status</TableCell><TableCell>Decided by</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(notes.data ?? []).map((n) => (
            <TableRow key={n.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{n.noteNo ?? '—'}</TableCell><TableCell>{n.kind === 'CREDIT' ? 'Credit note' : 'Debit note'}</TableCell>
              <TableCell>{formatDate(n.noteDate)}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{n.billNo}{n.debitBillNo ? ` → ${n.debitBillNo}` : ''}</TableCell>
              <TableCell>{n.customerName}</TableCell><TableCell>{n.reason}{n.decisionReason ? ` · ${n.decisionReason}` : ''}</TableCell>
              <TableCell align="right">{peso(n.taxAmount)}</TableCell><TableCell align="right">{peso(n.total)}</TableCell>
              <TableCell><Chip size="small" color={STATUS_COLOR[n.status] ?? 'default'} label={n.status === 'PENDING' ? 'waiting for approval' : n.status.toLowerCase()} /></TableCell>
              <TableCell>{n.approvedBy ?? ''}{n.decidedAt && <Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{manilaTime(n.decidedAt)}</Typography>}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}><HistoryButton types={['BILL_NOTE']} refs={[n.id, n.noteNo]} title={`${n.kind === 'CREDIT' ? 'Credit' : 'Debit'} note ${n.noteNo ?? ''}`} />
                <PrintButton size="small" type="BILL_ADJUSTMENT_NOTE" docRef={n.id} label="Print" title={`${n.kind === 'CREDIT' ? 'Credit' : 'Debit'} note ${n.noteNo ?? ''}`} /></TableCell>
            </TableRow>
          ))}
          {notes.data?.length === 0 && <TableRow><TableCell colSpan={11}>No credit or debit notes yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <NoteDialog onClose={() => setCreating(false)} />}
    </>
  )
}

function NoteDialog({ onClose }: { onClose: () => void }) {
  const bills = useQuery({ queryKey: ['bills', 'all'], queryFn: () => api<BillingStatement[]>('/api/v1/billing/bills') })
  const adjustable = (bills.data ?? []).filter((b) => b.billNo && ['FINALIZED', 'SENT', 'PARTIALLY_PAID', 'PAID'].includes(b.status))
  const [h, setH] = useState({ kind: 'CREDIT', billId: '', amount: '', reason: '' })
  const bill = adjustable.find((b) => b.id === h.billId)
  const save = useAction(() => api('/api/v1/billing/notes', { method: 'POST', body: { ...h, amount: h.amount } }), [['bill-notes'], ['bills']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>New credit or debit note</DialogTitle>
      <DialogContent>
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField label="Kind" value={h.kind} onChange={(e) => setH({ ...h, kind: e.target.value })}>
            <MenuItem value="CREDIT">Credit note · reduces what the customer owes</MenuItem>
            <MenuItem value="DEBIT">Debit note · charges more, on a new bill</MenuItem>
          </PickField>
          <PickField label="Bill" value={h.billId} onChange={(e) => setH({ ...h, billId: e.target.value })}>
            {adjustable.map((b) => <MenuItem key={b.id} value={b.id}>{b.billNo} · {b.customerName} · balance {peso(b.balance)}</MenuItem>)}
          </PickField>
          <TextField label="Amount, including VAT" value={h.amount} onChange={(e) => setH({ ...h, amount: e.target.value })} />
          <TextField label="Reason" value={h.reason} onChange={(e) => setH({ ...h, reason: e.target.value })} multiline minRows={2} />
          {bill && h.kind === 'CREDIT' && <Typography variant="body2" color="text.secondary">At most the bill's open balance, {peso(bill.balance)}.</Typography>}
          <Alert severity="info">The note waits for a billing supervisor's approval; it is numbered and posted when approved.</Alert>
          <ErrorAlert error={save.error} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !h.billId || !h.amount || !h.reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}
