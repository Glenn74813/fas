import { Alert, Button, Checkbox, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { BillingCustomer, BillingOptions, Ref, UnitNode } from '../api/types'
import { ErrorAlert, formatDate, readableCode, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

interface Statement {
  customerNo: string; customerName: string; customerType: string; address: string | null; tin: string | null; asOf: string
  openBills: { billNo: string; account: string; billDate: string; dueDate: string; particulars: string; total: number; paid: number; balance: number; daysOverdue: number }[]
  recentPayments: { date: string; method: string; reference: string | null; amount: number; account: string }[]
  accounts: { customerNo: string; name: string; balance: number }[]
  balance: number; overdue: number; current: number; maxDaysOverdue: number
}

/** The statement request for each selection: one customer (with its accounts), a range of numbers, an office, or delinquent accounts. */
export function statementQuery(mode: string, p: { customerId: string; from: string; to: string; orgUnitId: string; days: string; asOf: string }): string {
  const q = [`asOf=${p.asOf}`]
  if (mode === 'customer') q.push(`customerId=${p.customerId}`, 'consolidated=true')
  if (mode === 'range') q.push(`customerFrom=${encodeURIComponent(p.from)}`, `customerTo=${encodeURIComponent(p.to)}`)
  if (mode === 'office') q.push(`orgUnitId=${p.orgUnitId}`)
  if (mode === 'delinquent') q.push('delinquentOnly=true', `minDaysOverdue=${p.days || '1'}`)
  return q.join('&')
}

function useBillingLookups() {
  const customers = useQuery({ queryKey: ['bill-customers', ''], queryFn: () => api<BillingCustomer[]>('/api/v1/billing/customers') }).data ?? []
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') }).data ?? []
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units') }).data ?? []
  const options = useQuery({ queryKey: ['bill-options'], queryFn: () => api<BillingOptions>('/api/v1/billing/options') }).data
  return { customers, funds, units, options }
}

// --- statements of account ---

export function StatementsTab() {
  const { can } = useSession()
  const m = useBillingLookups()
  const [mode, setMode] = useState('customer')
  const [p, setP] = useState({ customerId: '', from: '', to: '', orgUnitId: '', days: '30', asOf: today() })
  const set = (k: keyof typeof p) => (e: { target: { value: string } }) => setP({ ...p, [k]: e.target.value })
  const ready = (mode !== 'customer' || p.customerId) && (mode !== 'office' || p.orgUnitId)
  const list = useQuery({ queryKey: ['bill-statements', mode, p], enabled: !!ready, queryFn: () => api<Statement[]>(`/api/v1/billing/statements?${statementQuery(mode, p)}`) })
  const [accounts, setAccounts] = useState(false)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <TextField select size="small" label="Statements for" value={mode} onChange={(e) => setMode(e.target.value)} sx={{ minWidth: 240 }}>
          <MenuItem value="customer">A customer and its accounts</MenuItem>
          <MenuItem value="range">A range of customers</MenuItem>
          <MenuItem value="office">Customers of an office</MenuItem>
          <MenuItem value="delinquent">Delinquent accounts</MenuItem>
        </TextField>
        {mode === 'customer' && <TextField select size="small" label="Customer" value={p.customerId} onChange={set('customerId')} sx={{ minWidth: 260 }}>
          {m.customers.map((c) => <MenuItem key={c.id} value={c.id}>{c.customerNo} {c.name}</MenuItem>)}</TextField>}
        {mode === 'range' && <><TextField size="small" label="From customer no." value={p.from} onChange={set('from')} /><TextField size="small" label="To customer no." value={p.to} onChange={set('to')} /></>}
        {mode === 'office' && <TextField select size="small" label="Office" value={p.orgUnitId} onChange={set('orgUnitId')} sx={{ minWidth: 220 }}>
          {m.units.map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}</TextField>}
        {mode === 'delinquent' && <TextField size="small" label="Overdue at least (days)" value={p.days} onChange={set('days')} sx={{ width: 180, minWidth: 180 }} />}
        <TextField type="date" size="small" label="As of" value={p.asOf} onChange={set('asOf')} slotProps={{ inputLabel: { shrink: true } }} />
        <Button onClick={() => window.print()}>Print</Button>
        {can('bill:customer:manage') && <Button onClick={() => setAccounts(true)}>Internal customers and accounts</Button>}
      </Stack>
      <ErrorAlert error={list.error} />
      {list.data?.length === 0 && <Typography>No statements for this selection.</Typography>}
      {(list.data ?? []).map((st) => (
        <div key={st.customerNo} style={{ marginBottom: 24, breakInside: 'avoid' }}>
          <Typography variant="h6">Statement of account · {st.customerName} ({st.customerNo})</Typography>
          <Typography variant="body2" color="text.secondary">{st.customerType.toLowerCase()}{st.tin ? ` · TIN ${st.tin}` : ''}{st.address ? ` · ${st.address}` : ''} · as of {formatDate(st.asOf)}</Typography>
          <Table size="small" aria-label={`Statement ${st.customerNo}`}>
            <TableHead><TableRow><TableCell>Bill</TableCell><TableCell>Account</TableCell><TableCell>Date</TableCell><TableCell>Due</TableCell><TableCell>Particulars</TableCell><TableCell align="right">Total</TableCell><TableCell align="right">Paid</TableCell><TableCell align="right">Balance</TableCell><TableCell align="right">Days overdue</TableCell></TableRow></TableHead>
            <TableBody>
              {st.openBills.map((b) => <TableRow key={b.billNo}><TableCell>{b.billNo}</TableCell><TableCell>{b.account}</TableCell><TableCell>{formatDate(b.billDate)}</TableCell><TableCell>{formatDate(b.dueDate)}</TableCell>
                <TableCell>{b.particulars}</TableCell><TableCell align="right">{peso(b.total)}</TableCell><TableCell align="right">{peso(b.paid)}</TableCell><TableCell align="right">{peso(b.balance)}</TableCell><TableCell align="right">{b.daysOverdue || ''}</TableCell></TableRow>)}
              {st.openBills.length === 0 && <TableRow><TableCell colSpan={9}>Nothing outstanding.</TableCell></TableRow>}
            </TableBody>
          </Table>
          {st.accounts.length > 0 && <Typography variant="body2" sx={{ mt: 1 }}>By account: {st.accounts.map((a) => `${a.customerNo} ${peso(a.balance)}`).join(' · ')}</Typography>}
          {st.recentPayments.length > 0 && <Typography variant="body2">Payments in the last 90 days: {st.recentPayments.map((x) => `${formatDate(x.date)} ${peso(x.amount)}`).join(' · ')}</Typography>}
          <Typography sx={{ mt: 1 }}>Balance <b>{peso(st.balance)}</b> · overdue {peso(st.overdue)} · current {peso(st.current)}</Typography>
        </div>
      ))}
      {accounts && <AccountsDialog onClose={() => setAccounts(false)} />}
    </>
  )
}

function AccountsDialog({ onClose }: { onClose: () => void }) {
  const m = useBillingLookups()
  const [internal, setInternal] = useState({ customerNo: '', name: '', orgUnitId: '' })
  const [group, setGroup] = useState({ account: '', parent: '' })
  const keys = [['bill-customers'], ['bill-statements']]
  const create = useAction(() => api('/api/v1/billing/customers/internal', { method: 'POST', body: { ...internal, name: internal.name || null } }), keys)
  const link = useAction(() => api(`/api/v1/billing/customers/${group.account}/parent`, { method: 'PUT', body: { parentId: group.parent || null } }), keys)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Internal customers and accounts</DialogTitle>
      <DialogContent>
        <ErrorAlert error={create.error ?? link.error} />
        {create.isSuccess && <Alert severity="success" sx={{ mb: 1 }}>Internal customer created.</Alert>}
        {link.isSuccess && <Alert severity="success" sx={{ mb: 1 }}>Account grouping saved.</Alert>}
        <Typography variant="subtitle2" sx={{ mt: 1 }}>A PCSO office billed as a customer</Typography>
        <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
          <TextField size="small" label="Customer no." value={internal.customerNo} onChange={(e) => setInternal({ ...internal, customerNo: e.target.value })} />
          <TextField size="small" label="Name (optional)" value={internal.name} onChange={(e) => setInternal({ ...internal, name: e.target.value })} />
          <TextField select size="small" label="Office" value={internal.orgUnitId} onChange={(e) => setInternal({ ...internal, orgUnitId: e.target.value })} sx={{ minWidth: 200 }}>
            {m.units.map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}</TextField>
          <Button variant="outlined" disabled={create.isPending} onClick={() => create.mutate(undefined)}>Create</Button>
        </Stack>
        <Typography variant="subtitle2" sx={{ mt: 2 }}>An account consolidated under a customer</Typography>
        <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
          <TextField select size="small" label="Account" value={group.account} onChange={(e) => setGroup({ ...group, account: e.target.value })} sx={{ minWidth: 240 }}>
            {m.customers.map((c) => <MenuItem key={c.id} value={c.id}>{c.customerNo} {c.name}</MenuItem>)}</TextField>
          <TextField select size="small" label="Under customer" value={group.parent} onChange={(e) => setGroup({ ...group, parent: e.target.value })} sx={{ minWidth: 240 }}>
            <MenuItem value="">(none: detach)</MenuItem>
            {m.customers.map((c) => <MenuItem key={c.id} value={c.id}>{c.customerNo} {c.name}</MenuItem>)}</TextField>
          <Button variant="outlined" disabled={link.isPending || !group.account} onClick={() => link.mutate(undefined)}>Save</Button>
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

// --- recurring bills ---

interface Recurring { id: string; customerNo: string; customerName: string; fundCode: string; orgUnitCode: string; particulars: string; frequency: string; nextBillDate: string; endDate: string | null; dueDays: number; autoFinalize: boolean; status: string; billsRaised: number; amountPerBill: number }

export function RecurringTab() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['bill-recurring'], queryFn: () => api<Recurring[]>('/api/v1/billing/recurring') })
  const generate = useAction(() => api<{ raised: number; finalized: number; billNos: string[]; problems: string[] }>('/api/v1/billing/recurring/generate', { method: 'POST', body: {} }), [['bill-recurring'], ['bills']])
  const status = useAction((p: { id: string; status: string }) => api(`/api/v1/billing/recurring/${p.id}/status`, { method: 'POST', body: { status: p.status } }), [['bill-recurring']])
  const [creating, setCreating] = useState(false)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        {can('bill:bill:create') && <Button variant="contained" onClick={() => setCreating(true)}>New recurring bill</Button>}
        {can('bill:bill:create') && <Button disabled={generate.isPending} onClick={() => generate.mutate(undefined)}>Raise due bills now</Button>}
      </Stack>
      <ErrorAlert error={list.error ?? generate.error ?? status.error} />
      {generate.data && <Alert severity={generate.data.problems.length ? 'warning' : 'success'} sx={{ mb: 2 }}>
        Raised {generate.data.raised} bill(s), {generate.data.finalized} finalized{generate.data.billNos.length ? `: ${generate.data.billNos.join(', ')}` : ''}.{generate.data.problems.map((x, k) => <div key={k}>{x}</div>)}
      </Alert>}
      <Table size="small" aria-label="Recurring bills">
        <TableHead><TableRow><TableCell>Customer</TableCell><TableCell>Particulars</TableCell><TableCell>Every</TableCell><TableCell align="right">Amount</TableCell><TableCell>Next bill</TableCell><TableCell>Raised</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((r) => (
            <TableRow key={r.id}>
              <TableCell>{r.customerNo} {r.customerName}</TableCell><TableCell>{r.particulars}<div style={{ fontSize: 12 }}>{r.fundCode} · {r.orgUnitCode} · due in {r.dueDays} days{r.autoFinalize ? ' · finalized at once' : ' · as drafts'}</div></TableCell>
              <TableCell>{r.frequency.toLowerCase().replace('_', '-')}</TableCell><TableCell align="right">{peso(r.amountPerBill)}</TableCell>
              <TableCell>{formatDate(r.nextBillDate)}{r.endDate ? ` (until ${formatDate(r.endDate)})` : ''}</TableCell><TableCell>{r.billsRaised}</TableCell><TableCell>{readableCode(r.status)}</TableCell>
              <TableCell align="right">{can('bill:bill:create') && r.status !== 'ENDED' && <>
                <Button size="small" onClick={() => status.mutate({ id: r.id, status: r.status === 'ACTIVE' ? 'PAUSED' : 'ACTIVE' })}>{r.status === 'ACTIVE' ? 'Pause' : 'Resume'}</Button>
                <Button size="small" color="error" onClick={() => status.mutate({ id: r.id, status: 'ENDED' })}>End</Button></>}</TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={8}>No recurring bills.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <RecurringDialog onClose={() => setCreating(false)} />}
    </>
  )
}

function RecurringDialog({ onClose }: { onClose: () => void }) {
  const m = useBillingLookups()
  const [f, setF] = useState({ customerId: '', fundCode: '', orgUnitId: '', particulars: '', narrative: '', revenueCode: '', description: '', quantity: '1', unitPrice: '', taxCode: '',
    frequency: 'MONTHLY', firstBillDate: today(), endDate: '', dueDays: '15', autoFinalize: false })
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const save = useAction(() => api('/api/v1/billing/recurring', { method: 'POST', body: {
    customerId: f.customerId, fundCode: f.fundCode, orgUnitId: f.orgUnitId, particulars: f.particulars, narrative: f.narrative || null,
    lines: [{ kind: 'ITEM', component: 'PRINCIPAL', revenueCode: f.revenueCode, description: f.description, quantity: f.quantity, unitPrice: f.unitPrice, discount: null, taxCode: f.taxCode || null }],
    frequency: f.frequency, firstBillDate: f.firstBillDate, endDate: f.endDate || null, dueDays: Number(f.dueDays), autoFinalize: f.autoFinalize } }), [['bill-recurring']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>New recurring bill</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <TextField select label="Customer" value={f.customerId} onChange={set('customerId')} sx={{ minWidth: 240 }}>{m.customers.map((c) => <MenuItem key={c.id} value={c.id}>{c.customerNo} {c.name}</MenuItem>)}</TextField>
            <TextField select label="Fund" value={f.fundCode} onChange={set('fundCode')} sx={{ minWidth: 150 }}>{m.funds.map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}</TextField>
            <TextField select label="Billing office" value={f.orgUnitId} onChange={set('orgUnitId')} sx={{ minWidth: 180 }}>{m.units.map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}</TextField>
          </Stack>
          <TextField label="Particulars" value={f.particulars} onChange={set('particulars')} />
          <TextField label="Narrative (services provided)" value={f.narrative} onChange={set('narrative')} multiline minRows={3} />
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <TextField select label="Revenue" value={f.revenueCode} onChange={set('revenueCode')} sx={{ minWidth: 160 }}>{(m.options?.revenueCodes ?? []).map((c) => <MenuItem key={c} value={c}>{c}</MenuItem>)}</TextField>
            <TextField label="Line description" value={f.description} onChange={set('description')} sx={{ flex: '1 1 200px' }} />
            <TextField label="Quantity" value={f.quantity} onChange={set('quantity')} sx={{ width: 100, minWidth: 100 }} />
            <TextField label="Unit price" value={f.unitPrice} onChange={set('unitPrice')} sx={{ width: 140, minWidth: 140 }} />
            <TextField select label="Tax" value={f.taxCode} onChange={set('taxCode')} sx={{ minWidth: 140 }}><MenuItem value="">None</MenuItem>{(m.options?.taxes ?? []).map((t) => <MenuItem key={t.code} value={t.code}>{t.name}</MenuItem>)}</TextField>
          </Stack>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', alignItems: 'center' }}>
            <TextField select label="Every" value={f.frequency} onChange={set('frequency')} sx={{ minWidth: 150 }}>
              {['MONTHLY', 'QUARTERLY', 'SEMI_ANNUAL', 'ANNUAL'].map((x) => <MenuItem key={x} value={x}>{x.toLowerCase().replace('_', '-')}</MenuItem>)}</TextField>
            <TextField type="date" label="First bill" value={f.firstBillDate} onChange={set('firstBillDate')} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField type="date" label="Last bill by (optional)" value={f.endDate} onChange={set('endDate')} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField label="Due in (days)" value={f.dueDays} onChange={set('dueDays')} sx={{ width: 120, minWidth: 120 }} />
            <FormControlLabel control={<Checkbox checked={f.autoFinalize} onChange={(e) => setF({ ...f, autoFinalize: e.target.checked })} />} label="Finalize at once" />
          </Stack>
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={save.isPending} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button></DialogActions>
    </Dialog>
  )
}

// --- late-payment penalties ---

interface Proposal { billId: string; billNo: string; customerNo: string; customerName: string; dueDate: string; daysLate: number; monthsLate: number; unpaidPrincipal: number; alreadyBilled: number; computed: number }

export function PenaltiesTab({ onOpen }: { onOpen: (billId: string) => void }) {
  const { can } = useSession()
  const [asOf, setAsOf] = useState(today())
  const list = useQuery({ queryKey: ['bill-penalties', asOf], queryFn: () => api<Proposal[]>(`/api/v1/billing/penalties?asOf=${asOf}`) })
  const [amounts, setAmounts] = useState<Record<string, string>>({})
  const [reasons, setReasons] = useState<Record<string, string>>({})
  const raise = useAction((p: Proposal) => api<{ id: string }>(`/api/v1/billing/bills/${p.billId}/penalty`, { method: 'POST',
    body: { amount: amounts[p.billId] || String(p.computed), reason: reasons[p.billId] || null, dueDate: null } }), [['bill-penalties'], ['bills']])
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center' }}>
        <TextField type="date" size="small" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <Typography variant="body2" color="text.secondary">Computed from the approved late-payment rule on the unpaid principal, less penalties already billed. Adjust the amount with a reason.</Typography>
      </Stack>
      <ErrorAlert error={list.error ?? raise.error} />
      <Table size="small" aria-label="Late-payment penalties">
        <TableHead><TableRow><TableCell>Bill</TableCell><TableCell>Customer</TableCell><TableCell>Due</TableCell><TableCell align="right">Months late</TableCell><TableCell align="right">Unpaid principal</TableCell><TableCell align="right">Already billed</TableCell><TableCell align="right">Computed</TableCell><TableCell>Penalty</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((p) => (
            <TableRow key={p.billId}>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{p.billNo}</TableCell><TableCell sx={{ minWidth: 160 }}>{p.customerNo} {p.customerName}</TableCell><TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(p.dueDate)}<br />{p.daysLate} days late</TableCell>
              <TableCell align="right">{p.monthsLate}</TableCell><TableCell align="right">{peso(p.unpaidPrincipal)}</TableCell><TableCell align="right">{peso(p.alreadyBilled)}</TableCell><TableCell align="right">{peso(p.computed)}</TableCell>
              <TableCell><Stack sx={{ gap: 1 }}>
                <TextField size="small" label="Amount" value={amounts[p.billId] ?? ''} placeholder={String(p.computed)} onChange={(e) => setAmounts({ ...amounts, [p.billId]: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} sx={{ width: 200, minWidth: 200 }} />
                <TextField size="small" label="Reason if adjusted" value={reasons[p.billId] ?? ''} onChange={(e) => setReasons({ ...reasons, [p.billId]: e.target.value })} sx={{ width: 200, minWidth: 200 }} />
              </Stack></TableCell>
              <TableCell>{can('bill:bill:create') && p.computed > 0 && <Button size="small" disabled={raise.isPending} onClick={() => raise.mutate(p, { onSuccess: (b) => onOpen(b.id) })}>Raise penalty bill</Button>}</TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={9}>No overdue bills past their grace period.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}
