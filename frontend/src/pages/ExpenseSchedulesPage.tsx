import { useOfficeUnits } from '../app/offices'
import { Alert, Button, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableBody, TableCell, TableFooter, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { Ref, ScheduleDetail, ScheduleReport, ScheduleRow, Supplier, Voucher } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, today, useAction } from '../app/components'
import { ACCOUNTS, AccountField, useAccountNames } from '../app/AccountField'
import { useFundNames, useOfficeNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'

const month = (d: string | null) => (d ? new Date(`${d}T00:00:00`).toLocaleDateString('en-PH', { year: 'numeric', month: 'short' }) : '—')

/** Schedules of prepaid and accrued expenses (TOR 13.8(3)). */
export function ExpenseSchedulesPage() {
  const { can } = useSession()
  const [asOf, setAsOf] = useState(today())
  const [fund, setFund] = useState('')
  const [creating, setCreating] = useState(false)
  const [open, setOpen] = useState<string | null>(null)
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const report = useQuery({ queryKey: ['schedules', asOf, fund], queryFn: () => api<ScheduleReport>(`/api/v1/ap/expense-schedules?asOf=${asOf}${fund ? `&fund=${fund}` : ''}`) })
  const post = useAction(() => api<{ posted: number; amount: number; waiting: string[] }>('/api/v1/ap/expense-schedules/post-due', { method: 'POST', body: { asOf } }), [['schedules']])
  return (
    <>
      <PageHeader title="Prepaid and accrued expenses"
        subtitle="Amounts paid in advance are expensed month by month; expenses incurred but not yet billed are recognized month by month and settled by the vouchers that pay them. Each month posts once it has ended."
        actions={can('ap:schedule:manage') && <>
          <Button onClick={() => post.mutate(undefined)} disabled={post.isPending}>Post ended months</Button>
          <Button variant="contained" onClick={() => setCreating(true)}>New schedule</Button>
        </>} />
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        <TextField type="date" size="small" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <PickField size="small" label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">All</MenuItem>
          {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
        </PickField>
      </Stack>
      <ErrorAlert error={report.error ?? post.error} />
      {post.data && <Alert severity={post.data.waiting.length ? 'warning' : 'success'} sx={{ mb: 2 }}>
        Posted {post.data.posted} month(s), {peso(post.data.amount)}.{post.data.waiting.map((w, k) => <div key={k}>{w}</div>)}
      </Alert>}
      {report.data && (
        <>
          <Section title="Schedule of prepaid expenses" label="Prepaid expenses" rows={report.data.prepaid} total={report.data.unexpiredPrepaid} balanceLabel="Unexpired" onOpen={setOpen} />
          <Section title="Schedule of accrued expenses" label="Accrued expenses" rows={report.data.accrued} total={report.data.accruedUnpaid} balanceLabel="Unpaid" onOpen={setOpen} />
        </>
      )}
      {creating && <ScheduleEditor onClose={() => setCreating(false)} />}
      {open && <ScheduleDialog id={open} onClose={() => setOpen(null)} />}
    </>
  )
}

function Section({ title, label, rows, total, balanceLabel, onOpen }: { title: string; label: string; rows: ScheduleRow[]; total: number; balanceLabel: string; onOpen: (id: string) => void }) {
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const accountNames = useAccountNames()
  return (
    <>
      <Typography variant="h6" sx={{ mt: 2 }}>{title}</Typography>
      <Table size="small" aria-label={label}>
        <TableHead><TableRow><TableCell>Description</TableCell><TableCell>Fund · office</TableCell><TableCell>Accounts</TableCell><TableCell>Months</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Recognized</TableCell><TableCell align="right">Settled</TableCell><TableCell align="right">{balanceLabel}</TableCell><TableCell>Next</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {rows.map((r) => (
            <TableRow key={r.id} hover sx={{ cursor: 'pointer' }} onClick={() => onOpen(r.id)}>
              <TableCell>{r.description}{r.reference ? ` · ${r.reference}` : ''}{r.supplierName ? <div style={{ fontSize: 12 }}>{r.supplierName}</div> : null}</TableCell>
              <TableCell>{fundName(r.fundCode)} · {officeName(r.orgUnitCode)}</TableCell><TableCell sx={{ fontSize: 12 }}><span style={{ fontFamily: 'monospace' }}>{r.balanceAccount}</span> {accountNames.get(r.balanceAccount) ?? ''} / <span style={{ fontFamily: 'monospace' }}>{r.expenseAccount}</span> {accountNames.get(r.expenseAccount) ?? ''}</TableCell>
              <TableCell>{month(r.startMonth)} · {r.months}</TableCell><TableCell align="right">{peso(r.totalAmount)}</TableCell><TableCell align="right">{peso(r.recognized)}</TableCell>
              <TableCell align="right">{r.kind === 'ACCRUED' ? peso(r.settled) : '—'}</TableCell><TableCell align="right">{peso(r.balance)}</TableCell>
              <TableCell>{month(r.nextPeriod)}</TableCell><TableCell>{r.status.replace('_', ' ').toLowerCase()}</TableCell>
            </TableRow>
          ))}
          {rows.length === 0 && <TableRow><TableCell colSpan={10}>None.</TableCell></TableRow>}
        </TableBody>
        <TableFooter><TableRow><TableCell colSpan={7}>Total</TableCell><TableCell align="right">{peso(total)}</TableCell><TableCell colSpan={2} /></TableRow></TableFooter>
      </Table>
    </>
  )
}

function ScheduleEditor({ onClose }: { onClose: () => void }) {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const units = useOfficeUnits() // a branch user picks only their offices (Inc 167)
  const suppliers = useQuery({ queryKey: ['suppliers', '', 'ACTIVE'], queryFn: () => api<Supplier[]>('/api/v1/suppliers?q=&status=ACTIVE') })
  const [f, setF] = useState({ kind: 'PREPAID', fundCode: '', orgUnitId: units.defaultId, supplierId: '', description: '', reference: '', balanceAccount: '', expenseAccount: '', totalAmount: '', startMonth: today().slice(0, 8) + '01', months: '12' })
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const save = useAction(() => api('/api/v1/ap/expense-schedules', { method: 'POST', body: { ...f, months: Number(f.months), reference: f.reference || null, supplierId: f.supplierId || null } }), [['schedules']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>New schedule</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <PickField label="Kind" value={f.kind} onChange={set('kind')} sx={{ minWidth: 160 }}>
              <MenuItem value="PREPAID">Prepaid</MenuItem><MenuItem value="ACCRUED">Accrued</MenuItem>
            </PickField>
            <PickField label="Fund" value={f.fundCode} onChange={set('fundCode')} sx={{ minWidth: 160 }}>
              {(funds.data ?? []).map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}
            </PickField>
            <PickField label="Office charged" value={f.orgUnitId} onChange={set('orgUnitId')} sx={{ minWidth: 200 }}>
              {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
            </PickField>
            <PickField label="Supplier (optional)" value={f.supplierId} onChange={set('supplierId')} sx={{ minWidth: 260 }}>
              <MenuItem value="">None</MenuItem>
              {(suppliers.data ?? []).map((x) => <MenuItem key={x.id} value={x.id}>{x.code} · {x.name}</MenuItem>)}
            </PickField>
          </Stack>
          <TextField label="Description" value={f.description} onChange={set('description')} />
          <TextField label="Reference (contract, policy, voucher)" value={f.reference} onChange={set('reference')} />
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <AccountField label={f.kind === 'PREPAID' ? 'Prepaid asset account' : 'Accrued liability account'} value={f.balanceAccount} size="medium" width={300}
              onChange={(code) => setF({ ...f, balanceAccount: code })} rule={f.kind === 'PREPAID' ? ACCOUNTS.asset : { types: ['LIABILITY'], control: 'EXCLUDE' }} />
            <AccountField label="Expense account" value={f.expenseAccount} onChange={(code) => setF({ ...f, expenseAccount: code })} rule={ACCOUNTS.expense} size="medium" width={300} />
            <TextField label="Total amount" value={f.totalAmount} onChange={set('totalAmount')} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
            <TextField type="date" label="First month" value={f.startMonth} onChange={set('startMonth')} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField label="Months" value={f.months} onChange={set('months')} slotProps={{ htmlInput: { inputMode: 'numeric' } }} sx={{ width: 100, minWidth: 100 }} />
          </Stack>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function ScheduleDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const { can } = useSession()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const accountNames = useAccountNames()
  const s = useQuery({ queryKey: ['schedule', id], queryFn: () => api<ScheduleDetail>(`/api/v1/ap/expense-schedules/${id}`) })
  const vouchers = useQuery({ queryKey: ['vouchers', 'settle'], enabled: s.data?.kind === 'ACCRUED' && can('ap:dv:read'),
    queryFn: async () => [...await api<Voucher[]>('/api/v1/ap/vouchers?status=APPROVED'), ...await api<Voucher[]>('/api/v1/ap/vouchers?status=PAID')] })
  const [dvId, setDvId] = useState('')
  const [amount, setAmount] = useState('')
  const settle = useAction(() => api(`/api/v1/ap/expense-schedules/${id}/settlements`, { method: 'POST', body: { dvId, amount } }), [['schedule', id], ['schedules']])
  const d = s.data
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{d ? `${d.kind === 'PREPAID' ? 'Prepaid' : 'Accrued'} · ${d.description}` : 'Schedule'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={s.error ?? settle.error} />
        {d && (
          <>
            <Typography variant="body2" color="text.secondary">{fundName(d.fundCode)} · {officeName(d.orgUnitCode)} · {d.balanceAccount} {accountNames.get(d.balanceAccount) ?? ''} / {d.expenseAccount} {accountNames.get(d.expenseAccount) ?? ''} · {d.status.replace('_', ' ').toLowerCase()}
              {d.decisionReason ? ` · ${d.decisionReason}` : ''}</Typography>
            <Typography sx={{ my: 1 }}>{peso(d.totalAmount)} over {d.months} month(s) · recognized {peso(d.recognized)}{d.kind === 'ACCRUED' ? ` · settled ${peso(d.settled)}` : ''} · balance <b>{peso(d.balance)}</b></Typography>
            <Table size="small" aria-label="Months">
              <TableHead><TableRow><TableCell>#</TableCell><TableCell>Month</TableCell><TableCell align="right">Amount</TableCell><TableCell>Entry</TableCell></TableRow></TableHead>
              <TableBody>
                {d.lines.map((l) => <TableRow key={l.periodNo}><TableCell>{l.periodNo}</TableCell><TableCell>{month(l.period)}</TableCell><TableCell align="right">{peso(l.amount)}</TableCell><TableCell>{l.journalId ? 'posted' : 'not yet'}</TableCell></TableRow>)}
              </TableBody>
            </Table>
            {d.kind === 'ACCRUED' && can('ap:schedule:manage') && (d.status === 'ACTIVE' || d.status === 'COMPLETED') && (
              <Stack direction="row" sx={{ gap: 2, mt: 2, flexWrap: 'wrap' }}>
                <PickField size="small" label="Voucher that pays it" value={dvId} onChange={(e) => setDvId(e.target.value)} sx={{ minWidth: 280 }}>
                  {(vouchers.data ?? []).map((v) => <MenuItem key={v.id} value={v.id}>{v.dvNo} · {v.payeeName} · {peso(v.grossAmount)} · {formatDate(v.dvDate)}</MenuItem>)}
                </PickField>
                <TextField size="small" label="Amount settled" value={amount} onChange={(e) => setAmount(e.target.value)} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
                <Button variant="outlined" disabled={settle.isPending || !dvId} onClick={() => settle.mutate(undefined)}>Record settlement</Button>
              </Stack>
            )}
          </>
        )}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}
