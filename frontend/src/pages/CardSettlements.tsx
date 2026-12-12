import { Alert, Button, Checkbox, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { BankAccount, CardPayment, CardSettlement } from '../api/types'
import { ErrorAlert, formatDate, today, useAction } from '../app/components'
import { ExportMenu } from '../app/ExportMenu'
import { PickField } from '../app/PickField'
import { useSession } from '../app/session'
import { useFundNames } from '../app/names'
import { peso } from './JournalsPage'

const BRANDS: Record<string, string> = { VISA: 'Visa', MASTERCARD: 'Mastercard', JCB: 'JCB', AMEX: 'American Express', UNIONPAY: 'UnionPay', BANCNET: 'BancNet', OTHER: 'Other card' }

/**
 * Card payments taken at the counter and the acquiring bank's settlements of them (increment 102, CL-021 demo): a card
 * payment waits in "card payments to be settled" until the bank credits a PCSO account, net of its fee.
 */
export function CardSettlements() {
  const { can } = useSession()
  const fundName = useFundNames()
  const [from, setFrom] = useState(today().slice(0, 8) + '01')
  const [to, setTo] = useState(today())
  const [unsettled, setUnsettled] = useState(true)
  const [selected, setSelected] = useState<Set<string>>(new Set())
  const [settling, setSettling] = useState(false)
  const payments = useQuery({ queryKey: ['card-payments', from, to, unsettled], queryFn: () => api<CardPayment[]>(`/api/v1/cash/card-payments?from=${from}&to=${to}&unsettled=${unsettled}`) })
  const settlements = useQuery({ queryKey: ['card-settlements', from, to], queryFn: () => api<CardSettlement[]>(`/api/v1/cash/card-payments/settlements?from=${from}&to=${to}`) })
  const chosen = (payments.data ?? []).filter((p) => selected.has(p.receiptId))
  const toggle = (id: string) => setSelected((s) => { const n = new Set(s); if (n.has(id)) n.delete(id); else n.add(id); return n })
  return (
    <>
      <Alert severity="info" sx={{ mb: 2 }}>
        Only the card&apos;s brand, its last 4 digits, the terminal and the approval code are kept, never the full card number. A card payment is
        not deposited: it waits as a card payment to be settled until the acquiring bank credits a PCSO account, net of its fee, which is posted
        to bank charges. A bank transfer is in the PCSO account already and needs no deposit slip either.
      </Alert>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
        <TextField size="small" type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField size="small" type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <FormControlLabel control={<Checkbox checked={unsettled} onChange={(e) => setUnsettled(e.target.checked)} />} label="Not yet settled only" />
        {can('cash:deposit:create') && <Button variant="contained" disabled={chosen.length === 0} onClick={() => setSettling(true)}>Record settlement ({chosen.length})</Button>}
        <ExportMenu title="Card payments and settlements" subtitle={`${formatDate(from)} to ${formatDate(to)}`} />
      </Stack>
      <ErrorAlert error={payments.error ?? settlements.error} />
      <Typography variant="subtitle2" sx={{ mb: 1 }}>Card payments</Typography>
      <Table size="small" aria-label="Card payments" sx={{ mb: 3 }}>
        <TableHead><TableRow><TableCell padding="checkbox" /><TableCell>Receipt</TableCell><TableCell>Date</TableCell><TableCell>Payor</TableCell><TableCell>Fund</TableCell>
          <TableCell>Card</TableCell><TableCell>Terminal</TableCell><TableCell>Approval code</TableCell><TableCell align="right">Amount</TableCell><TableCell>Settled</TableCell></TableRow></TableHead>
        <TableBody>
          {(payments.data ?? []).map((p) => (
            <TableRow key={p.receiptId}>
              <TableCell padding="checkbox">{!p.settlementRef && p.receiptStatus === 'ISSUED' && (
                <Checkbox checked={selected.has(p.receiptId)} onChange={() => toggle(p.receiptId)} slotProps={{ input: { 'aria-label': `Select ${p.receiptNo}` } }} />)}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{p.receiptNo}</TableCell><TableCell>{formatDate(p.receiptDate)}</TableCell><TableCell>{p.payorName}</TableCell>
              <TableCell>{fundName(p.fundCode)}</TableCell><TableCell>{BRANDS[p.cardBrand] ?? p.cardBrand} ending {p.cardLast4}</TableCell><TableCell>{p.terminalId}</TableCell>
              <TableCell>{p.approvalCode}</TableCell><TableCell align="right">{peso(p.amount)}</TableCell>
              <TableCell>{p.settlementRef ? `${p.settlementRef}, ${formatDate(p.settledOn)} to ${p.bankAccountCode}` : 'Not yet'}</TableCell>
            </TableRow>
          ))}
          {payments.data?.length === 0 && <TableRow><TableCell colSpan={10}>No card payments in this range.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Typography variant="subtitle2" sx={{ mb: 1 }}>Settlements by the acquiring bank</Typography>
      <Table size="small" aria-label="Card settlements">
        <TableHead><TableRow><TableCell>Bank reference</TableCell><TableCell>Date</TableCell><TableCell>Account credited</TableCell><TableCell>Fund</TableCell><TableCell align="right">Payments</TableCell>
          <TableCell align="right">Gross</TableCell><TableCell align="right">Fee</TableCell><TableCell align="right">Net credited</TableCell><TableCell>Journal</TableCell><TableCell>Recorded by</TableCell></TableRow></TableHead>
        <TableBody>
          {(settlements.data ?? []).map((s) => (
            <TableRow key={s.id}>
              <TableCell>{s.acquirerRef}</TableCell><TableCell>{formatDate(s.settlementDate)}</TableCell><TableCell>{s.bankAccountCode} · {s.bankName}</TableCell>
              <TableCell>{fundName(s.fundCode)}</TableCell><TableCell align="right">{s.payments}</TableCell><TableCell align="right">{peso(s.grossAmount)}</TableCell>
              <TableCell align="right">{peso(s.feeAmount)}</TableCell><TableCell align="right">{peso(s.netAmount)}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{s.journalNo}</TableCell><TableCell>{s.recordedBy}</TableCell>
            </TableRow>
          ))}
          {settlements.data?.length === 0 && <TableRow><TableCell colSpan={10}>No settlements in this range.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {settling && <SettleDialog payments={chosen} onClose={(done) => { setSettling(false); if (done) setSelected(new Set()) }} />}
    </>
  )
}

function SettleDialog({ payments, onClose }: { payments: CardPayment[]; onClose: (done: boolean) => void }) {
  const fund = payments[0]?.fundCode
  const gross = payments.reduce((t, p) => t + p.amount, 0)
  const banks = useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') })
  const [f, setF] = useState({ bankAccountId: '', settlementDate: today(), acquirerRef: '', fee: '' })
  const save = useAction(() => api('/api/v1/cash/card-payments/settlements', {
    method: 'POST', body: { ...f, fee: f.fee.trim() || '0', receiptIds: payments.map((p) => p.receiptId) },
  }), [['card-payments'], ['card-settlements']])
  const net = gross - (Number(f.fee) || 0)
  return (
    <Dialog open onClose={() => onClose(false)} fullWidth maxWidth="sm">
      <DialogTitle>Record the bank&apos;s settlement of {payments.length} card payment{payments.length === 1 ? '' : 's'}</DialogTitle>
      <DialogContent>
        <Stack sx={{ gap: 2, mt: 1 }}>
          <ErrorAlert error={save.error} />
          <PickField label="PCSO account credited" value={f.bankAccountId} onChange={(e) => setF({ ...f, bankAccountId: e.target.value })}>
            {(banks.data ?? []).filter((b) => b.status === 'ACTIVE' && b.fundCode === fund && (b.currency ?? 'PHP') === 'PHP')
              .map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName}</MenuItem>)}
          </PickField>
          <TextField type="date" label="Date credited" value={f.settlementDate} onChange={(e) => setF({ ...f, settlementDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Bank's settlement reference" value={f.acquirerRef} onChange={(e) => setF({ ...f, acquirerRef: e.target.value })} />
          <TextField label="Bank's fee (merchant discount)" value={f.fee} onChange={(e) => setF({ ...f, fee: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
          <Typography variant="body2">Card payments {peso(gross)} less fee = <b>{peso(net)}</b> credited.</Typography>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={() => onClose(false)}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.bankAccountId || !f.acquirerRef.trim()} onClick={() => save.mutate(undefined, { onSuccess: () => onClose(true) })}>Record</Button>
      </DialogActions>
    </Dialog>
  )
}
