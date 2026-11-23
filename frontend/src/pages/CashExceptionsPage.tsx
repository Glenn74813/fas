import { Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Tab, Table, TableBody, TableCell, TableHead, TableRow, Tabs, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { Ref, UnitNode } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { formatAmount } from './TasksPage'

interface Dishonored {
  id: string; noticeNo: string; receiptNo: string; payorName: string; checkNo: string; checkBank: string; checkDate: string; bankAccountCode: string
  returnedOn: string; reason: string; amount: number; journalId: string; status: string; redeemedReceiptNo: string | null; redeemedOn: string | null
}
interface Variance {
  id: string; kind: string; officerName: string; fundCode: string; orgUnitCode: string; countDate: string; amount: number; explanation: string
  journalId: string; status: string; restitutionReceiptNo: string | null
}
interface ReceiptRow { id: string; receiptNo: string; payorName: string; receiptDate: string; totalAmount: number; status: string; depositNo: string | null; payments: { method: string; amount: number; checkNo: string | null }[] }
interface Register { receipts: ReceiptRow[] }

const php = (n: number) => formatAmount(n, 'PHP')

/** Dishonored checks (GAM Vol. I ch. 5 §32-34) and collecting officers' cash overages and shortages (§35-36). */
export function CashExceptionsPage() {
  const [tab, setTab] = useState(0)
  return (
    <>
      <PageHeader title="Dishonored checks and cash counts"
        subtitle="Checks the bank returned, with their Notice of Dishonored Checks and redemption, and overages and shortages found on cash counts." />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }}>
        <Tab label="Dishonored checks" />
        <Tab label="Overages and shortages" />
      </Tabs>
      {tab === 0 ? <DishonoredChecks /> : <Variances />}
    </>
  )
}

/** Receipts of the last 90 days, for choosing the receipt of a check or of a payment. */
function useRecentReceipts(enabled: boolean) {
  const to = today()
  const from = new Date(Date.now() - 90 * 86400000).toISOString().slice(0, 10)
  return useQuery({ queryKey: ['cash-register', from, to], enabled,
    queryFn: () => api<Register>(`/api/v1/cash/register?from=${from}&to=${to}`) }).data?.receipts ?? []
}

function DishonoredChecks() {
  const { can } = useSession()
  const record = can('cash:dishonored:record')
  const list = useQuery({ queryKey: ['dishonored-checks'], queryFn: () => api<Dishonored[]>('/api/v1/cash/dishonored-checks') })
  const receipts = useRecentReceipts(record)
  const [form, setForm] = useState<{ receiptId: string; checkNo: string; returnedOn: string; reason: string } | null>(null)
  const [redeeming, setRedeeming] = useState<Dishonored | null>(null)
  const [receiptId, setReceiptId] = useState('')
  const dishonor = useAction(() => api('/api/v1/cash/dishonored-checks', { method: 'POST', body: form }), [['dishonored-checks'], ['cash-register']])
  const redeem = useAction(() => api(`/api/v1/cash/dishonored-checks/${redeeming!.id}/redeem`, { method: 'POST', body: { receiptId } }), [['dishonored-checks']])
  const deposited = receipts.filter((r) => r.status === 'ISSUED' && r.depositNo && r.payments.some((p) => p.method === 'CHECK'))
  const chosen = deposited.find((r) => r.id === form?.receiptId)
  return (
    <>
      {record && <Stack direction="row" sx={{ mb: 2 }}><Button variant="contained" onClick={() => { dishonor.reset(); setForm({ receiptId: '', checkNo: '', returnedOn: today(), reason: '' }) }}>Record dishonored check</Button></Stack>}
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Dishonored checks">
        <TableHead><TableRow>
          <TableCell>Notice</TableCell><TableCell>Check</TableCell><TableCell>Payor</TableCell><TableCell>Receipt cancelled</TableCell><TableCell>Returned</TableCell>
          <TableCell align="right">Amount</TableCell><TableCell>Status</TableCell><TableCell align="right" />
        </TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((d) => (
            <TableRow key={d.id}>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{d.noticeNo}</TableCell>
              <TableCell sx={{ minWidth: 160 }}>{d.checkNo}<Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{d.checkBank} · {formatDate(d.checkDate)}</Typography></TableCell>
              <TableCell>{d.payorName}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{d.receiptNo}</TableCell>
              <TableCell sx={{ minWidth: 160 }}>{formatDate(d.returnedOn)}<Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{d.reason}</Typography></TableCell>
              <TableCell align="right">{php(d.amount)}</TableCell>
              <TableCell>
                <Chip size="small" color={d.status === 'OPEN' ? 'warning' : 'success'} label={d.status === 'OPEN' ? 'Unpaid' : 'Redeemed'} />
                {d.redeemedReceiptNo && <Typography variant="caption" sx={{ display: 'block' }}>{d.redeemedReceiptNo} · {formatDate(d.redeemedOn)}</Typography>}
              </TableCell>
              <TableCell align="right">
                {record && d.status === 'OPEN' && <Button size="small" onClick={() => { redeem.reset(); setReceiptId(''); setRedeeming(d) }}>Redeemed</Button>}
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={8}>No dishonored checks.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {form && (
        <Dialog open onClose={() => setForm(null)} maxWidth="sm" fullWidth>
          <DialogTitle>Record dishonored check</DialogTitle>
          <DialogContent>
            <ErrorAlert error={dishonor.error} />
            <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
              The receipt is cancelled and the amount becomes a receivable from the drawer. A Notice of Dishonored Checks is numbered for the drawer and endorsers.
            </Typography>
            <Stack sx={{ gap: 2 }}>
              <TextField select label="Deposited receipt" required value={form.receiptId} onChange={(e) => setForm({ ...form, receiptId: e.target.value, checkNo: '' })}>
                {deposited.map((r) => <MenuItem key={r.id} value={r.id}>{r.receiptNo} · {r.payorName} · {php(r.totalAmount)}</MenuItem>)}
              </TextField>
              <TextField select label="Check" required value={form.checkNo} onChange={(e) => setForm({ ...form, checkNo: e.target.value })} disabled={!chosen}>
                {(chosen?.payments ?? []).filter((p) => p.method === 'CHECK').map((p) => <MenuItem key={p.checkNo} value={p.checkNo ?? ''}>{p.checkNo} · {php(p.amount)}</MenuItem>)}
              </TextField>
              <TextField type="date" label="Returned by the bank on" value={form.returnedOn} onChange={(e) => setForm({ ...form, returnedOn: e.target.value })}
                slotProps={{ inputLabel: { shrink: true } }} sx={{ maxWidth: 220 }} />
              <TextField label="Bank's reason" required placeholder="e.g. Drawn against insufficient funds" value={form.reason} onChange={(e) => setForm({ ...form, reason: e.target.value })} />
            </Stack>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setForm(null)}>Close</Button>
            <Button variant="contained" disabled={dishonor.isPending || !form.receiptId || !form.checkNo || !form.reason.trim()}
              onClick={() => dishonor.mutate(undefined, { onSuccess: () => setForm(null) })}>Record</Button>
          </DialogActions>
        </Dialog>
      )}
      {redeeming && (
        <Dialog open onClose={() => setRedeeming(null)} maxWidth="sm" fullWidth>
          <DialogTitle>Redemption of check {redeeming.checkNo}</DialogTitle>
          <DialogContent>
            <ErrorAlert error={redeem.error} />
            <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
              Choose the new official receipt for the payment in cash or certified check ({php(redeeming.amount)}).
            </Typography>
            <TextField select fullWidth label="Official receipt" value={receiptId} onChange={(e) => setReceiptId(e.target.value)}>
              {receipts.filter((r) => r.status === 'ISSUED' && r.totalAmount >= redeeming.amount).map((r) =>
                <MenuItem key={r.id} value={r.id}>{r.receiptNo} · {r.payorName} · {php(r.totalAmount)}</MenuItem>)}
            </TextField>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setRedeeming(null)}>Close</Button>
            <Button variant="contained" disabled={redeem.isPending || !receiptId} onClick={() => redeem.mutate(undefined, { onSuccess: () => setRedeeming(null) })}>Save</Button>
          </DialogActions>
        </Dialog>
      )}
    </>
  )
}

function Variances() {
  const { can } = useSession()
  const record = can('cash:variance:record')
  const list = useQuery({ queryKey: ['cash-variances'], queryFn: () => api<Variance[]>('/api/v1/cash/cash-variances') })
  const officers = useQuery({ queryKey: ['collecting-officers'], queryFn: () => api<{ id: string; name: string }[]>('/api/v1/cash/collecting-officers'), enabled: record })
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds'), enabled: record })
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units'), enabled: record })
  const receipts = useRecentReceipts(record)
  const empty = { kind: 'SHORTAGE', officerId: '', fundCode: '', orgUnitId: '', countDate: today(), amount: '', explanation: '' }
  const [form, setForm] = useState<typeof empty | null>(null)
  const [restituting, setRestituting] = useState<Variance | null>(null)
  const [receiptId, setReceiptId] = useState('')
  const save = useAction(() => api('/api/v1/cash/cash-variances', { method: 'POST', body: { ...form, amount: Number(form!.amount) } }), [['cash-variances']])
  const restitute = useAction(() => api(`/api/v1/cash/cash-variances/${restituting!.id}/restitute`, { method: 'POST', body: { receiptId } }), [['cash-variances']])
  const set = (k: keyof typeof empty) => (e: { target: { value: string } }) => setForm({ ...form!, [k]: e.target.value })
  return (
    <>
      {record && <Stack direction="row" sx={{ mb: 2 }}><Button variant="contained" onClick={() => { save.reset(); setForm(empty) }}>Record cash count result</Button></Stack>}
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Cash overages and shortages">
        <TableHead><TableRow>
          <TableCell>Count date</TableCell><TableCell>Collecting officer</TableCell><TableCell>Found</TableCell><TableCell align="right">Amount</TableCell>
          <TableCell>Explanation</TableCell><TableCell>Status</TableCell><TableCell align="right" />
        </TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((v) => (
            <TableRow key={v.id}>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(v.countDate)}</TableCell>
              <TableCell>{v.officerName}</TableCell>
              <TableCell><Chip size="small" color={v.kind === 'SHORTAGE' ? 'error' : 'info'} label={v.kind === 'SHORTAGE' ? 'Shortage' : 'Overage'} /></TableCell>
              <TableCell align="right">{php(v.amount)}</TableCell>
              <TableCell sx={{ minWidth: 240 }}>{v.explanation}</TableCell>
              <TableCell>
                {v.kind === 'OVERAGE' ? 'Taken up as income' : v.status === 'RESTITUTED' ? <>Restituted<Typography variant="caption" sx={{ display: 'block' }}>{v.restitutionReceiptNo}</Typography></> : 'Due from the officer'}
              </TableCell>
              <TableCell align="right">
                {record && v.kind === 'SHORTAGE' && v.status === 'RECORDED' && <Button size="small" onClick={() => { restitute.reset(); setReceiptId(''); setRestituting(v) }}>Restituted</Button>}
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={7}>No overages or shortages recorded.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {form && (
        <Dialog open onClose={() => setForm(null)} maxWidth="sm" fullWidth>
          <DialogTitle>Record cash count result</DialogTitle>
          <DialogContent>
            <ErrorAlert error={save.error} />
            <Stack sx={{ gap: 2 }}>
              <TextField select label="Found" value={form.kind} onChange={set('kind')}>
                <MenuItem value="SHORTAGE">Shortage: a receivable from the officer until restituted</MenuItem>
                <MenuItem value="OVERAGE">Overage: forfeited and taken up as income</MenuItem>
              </TextField>
              <TextField select label="Collecting officer" required value={form.officerId} onChange={set('officerId')}>
                {(officers.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.name}</MenuItem>)}
              </TextField>
              <Stack direction="row" sx={{ gap: 2 }}>
                <TextField select label="Fund" required value={form.fundCode} onChange={set('fundCode')} sx={{ minWidth: 180 }}>
                  {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
                </TextField>
                <TextField select label="Office" required value={form.orgUnitId} onChange={set('orgUnitId')} sx={{ flex: 1 }}>
                  {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.name}</MenuItem>)}
                </TextField>
              </Stack>
              <Stack direction="row" sx={{ gap: 2 }}>
                <TextField type="date" label="Count date" value={form.countDate} onChange={set('countDate')} slotProps={{ inputLabel: { shrink: true } }} sx={{ maxWidth: 180 }} />
                <TextField label="Amount" type="number" required value={form.amount} onChange={set('amount')} sx={{ maxWidth: 200 }} />
              </Stack>
              <TextField label="Explanation" required multiline minRows={2} value={form.explanation} onChange={set('explanation')} />
            </Stack>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setForm(null)}>Close</Button>
            <Button variant="contained" disabled={save.isPending || !form.officerId || !form.fundCode || !form.orgUnitId || !(Number(form.amount) > 0) || !form.explanation.trim()}
              onClick={() => save.mutate(undefined, { onSuccess: () => setForm(null) })}>Record</Button>
          </DialogActions>
        </Dialog>
      )}
      {restituting && (
        <Dialog open onClose={() => setRestituting(null)} maxWidth="sm" fullWidth>
          <DialogTitle>Restitution by {restituting.officerName}</DialogTitle>
          <DialogContent>
            <ErrorAlert error={restitute.error} />
            <TextField select fullWidth label="Official receipt" value={receiptId} onChange={(e) => setReceiptId(e.target.value)} sx={{ mt: 1 }}>
              {receipts.filter((r) => r.status === 'ISSUED' && r.totalAmount >= restituting.amount).map((r) =>
                <MenuItem key={r.id} value={r.id}>{r.receiptNo} · {r.payorName} · {php(r.totalAmount)}</MenuItem>)}
            </TextField>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setRestituting(null)}>Close</Button>
            <Button variant="contained" disabled={restitute.isPending || !receiptId} onClick={() => restitute.mutate(undefined, { onSuccess: () => setRestituting(null) })}>Save</Button>
          </DialogActions>
        </Dialog>
      )}
    </>
  )
}
