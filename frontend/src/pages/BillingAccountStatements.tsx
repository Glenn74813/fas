import { Alert, Button, Checkbox, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { BillingCustomer, UnitNode } from '../api/types'
import { ErrorAlert, formatDate, readableCode, today, useAction } from '../app/components'
import { PickField } from '../app/PickField'
import { PrintButton } from '../app/PrintDocument'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

/** A statement of account (GET /billing/statements), TOR 16.2 and 16.3. */
export interface AccountStatement {
  customerId: string; customerNo: string; customerName: string; customerType: string; internalOffice: string | null; address: string | null; tin: string | null
  from: string; asOf: string; scope: string | null
  openingBalance: number; totalCharges: number; totalCredits: number; closingBalance: number
  activity: { date: string; kind: string; reference: string | null; account: string; description: string; charges: number; credits: number; balance: number }[]
  openBills: { billNo: string; account: string; billDate: string; dueDate: string; particulars: string; total: number; paid: number; balance: number; daysOverdue: number }[]
  aging: { current: number; days1to30: number; days31to60: number; days61to90: number; over90: number; total: number }
  accounts: { customerNo: string; name: string; opening: number; charges: number; credits: number; balance: number; overdue: number }[]
  balance: number; overdue: number; current: number; maxDaysOverdue: number; collectionInstructions: string | null
}

export interface StatementFilter {
  customerId: string; from: string; to: string; departmentId: string; departmentScope?: string; delinquent: boolean; days: string; periodFrom: string; asOf: string; consolidated: boolean
}

/**
 * The request parameters of a selection (the screen and the printed batch use the same ones): one customer (with its
 * accounts) or a range of customer numbers, a department, delinquent only, the period and the statement date.
 */
export function statementParams(mode: string, p: StatementFilter): Record<string, string> {
  const q: Record<string, string> = { asOf: p.asOf }
  if (p.periodFrom) q.from = p.periodFrom
  if (mode === 'customer') {
    q.customerId = p.customerId
    q.consolidated = 'true'
  } else {
    if (p.from) q.customerFrom = p.from
    if (p.to) q.customerTo = p.to
    if (p.consolidated) q.consolidated = 'true'
  }
  if (p.departmentId) q.departmentId = p.departmentId
  if (p.departmentId && p.departmentScope && p.departmentScope !== 'BOTH') q.departmentScope = p.departmentScope
  if (p.delinquent) {
    q.delinquentOnly = 'true'
    q.minDaysOverdue = p.days || '1'
  }
  return q
}

export function statementQuery(mode: string, p: StatementFilter): string {
  return Object.entries(statementParams(mode, p)).map(([k, v]) => `${k}=${encodeURIComponent(v)}`).join('&')
}

function useLookups() {
  const customers = useQuery({ queryKey: ['bill-customers', ''], queryFn: () => api<BillingCustomer[]>('/api/v1/billing/customers') }).data ?? []
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units') }).data ?? []
  return { customers, units }
}

const firstOfMonth = (iso: string) => `${iso.slice(0, 8)}01`

// --- statements of account ---

export function StatementsTab() {
  const { can } = useSession()
  const m = useLookups()
  const [mode, setMode] = useState('customer')
  const [p, setP] = useState<StatementFilter>({ customerId: '', from: '', to: '', departmentId: '', delinquent: false, days: '30', periodFrom: firstOfMonth(today()), asOf: today(), consolidated: false })
  const set = (k: keyof StatementFilter) => (e: { target: { value: string } }) => setP({ ...p, [k]: e.target.value })
  const ready = mode !== 'customer' || !!p.customerId
  const query = statementQuery(mode, p)
  const list = useQuery({ queryKey: ['bill-statements', query], enabled: ready, queryFn: () => api<AccountStatement[]>(`/api/v1/billing/statements?${query}`) })
  const [accounts, setAccounts] = useState(false)
  const [mailing, setMailing] = useState<{ params: Record<string, string>; one: string | null } | null>(null)
  const batchParams = statementParams(mode === 'customer' ? 'range' : mode, p)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 1, flexWrap: 'wrap' }}>
        <PickField size="small" label="Statements for" value={mode} onChange={(e) => setMode(e.target.value)} sx={{ minWidth: 240 }}>
          <MenuItem value="customer">A customer and its accounts</MenuItem>
          <MenuItem value="range">Customers (a range, or all)</MenuItem>
        </PickField>
        {mode === 'customer' && <PickField size="small" label="Customer" value={p.customerId} onChange={set('customerId')} sx={{ minWidth: 260 }}>
          {m.customers.map((c) => <MenuItem key={c.id} value={c.id}>{c.customerNo} {c.name}</MenuItem>)}</PickField>}
        {mode === 'range' && <>
          <PickField size="small" label="From customer" value={p.from} onChange={set('from')} sx={{ minWidth: 220 }}><MenuItem value="">(first)</MenuItem>{m.customers.map((c) => <MenuItem key={c.id} value={c.customerNo}>{c.customerNo} {c.name}</MenuItem>)}</PickField>
          <PickField size="small" label="To customer" value={p.to} onChange={set('to')} sx={{ minWidth: 220 }}><MenuItem value="">(last)</MenuItem>{m.customers.map((c) => <MenuItem key={c.id} value={c.customerNo}>{c.customerNo} {c.name}</MenuItem>)}</PickField>
          <FormControlLabel control={<Checkbox checked={p.consolidated} onChange={(e) => setP({ ...p, consolidated: e.target.checked })} />} label="Consolidate accounts under their customer" />
        </>}
        <PickField size="small" label="Department" value={p.departmentId} onChange={set('departmentId')} sx={{ minWidth: 240 }}>
          <MenuItem value="">Any department</MenuItem>
          {m.units.map((u) => <MenuItem key={u.id} value={u.id}>{u.name}</MenuItem>)}</PickField>
        {p.departmentId && (
          <PickField size="small" label="The department covers" value={p.departmentScope ?? 'BOTH'} onChange={set('departmentScope')} sx={{ minWidth: 280 }}>
            <MenuItem value="BOTH">Its own accounts and the bills it raised</MenuItem>
            <MenuItem value="INTERNAL">Its own accounts (internal customer)</MenuItem>
            <MenuItem value="RAISED">The bills it raised for customers</MenuItem>
          </PickField>
        )}
      </Stack>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField type="date" size="small" label="Period from" value={p.periodFrom} onChange={set('periodFrom')} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" size="small" label="Statement date" value={p.asOf} onChange={set('asOf')} slotProps={{ inputLabel: { shrink: true } }} />
        <FormControlLabel control={<Checkbox checked={p.delinquent} onChange={(e) => setP({ ...p, delinquent: e.target.checked })} />} label="Delinquent only" />
        {p.delinquent && <TextField size="small" label="Overdue at least (days)" value={p.days} onChange={set('days')} sx={{ width: 180, minWidth: 180 }} />}
        {mode === 'range' && !!list.data?.length && <PrintButton type="ACCOUNT_STATEMENT" docRef={`batch@${p.asOf}`} params={batchParams} label={`Print all listed (${list.data.length})`} title="Statements of account" />}
        {!!list.data?.length && (can('bill:bill:create') || can('bill:payment:record')) && (
          <Button onClick={() => setMailing({ params: mode === 'customer' ? statementParams('customer', p) : batchParams, one: mode === 'customer' ? list.data?.[0]?.customerName ?? null : null })}>
            {mode === 'customer' ? 'E-mail this statement' : `E-mail all listed (${list.data.length})`}
          </Button>
        )}
        {can('bill:customer:manage') && <Button onClick={() => setAccounts(true)}>Internal customers and accounts</Button>}
      </Stack>
      <ErrorAlert error={list.error} />
      {list.data?.length === 0 && <Typography>No statements for this selection.</Typography>}
      {(list.data ?? []).map((st) => <StatementView key={st.customerNo} st={st} mode={mode} p={p} />)}
      {accounts && <AccountsDialog onClose={() => setAccounts(false)} />}
      {mailing && <EmailStatementsDialog params={mailing.params} one={mailing.one} onClose={() => setMailing(null)} />}
    </>
  )
}

interface MailResult { customerNo: string; customerName: string; email: string | null; status: string; simulated: boolean; error: string | null; closingBalance: number }

/** E-mails the statements of the selection to the customers' addresses on record; one customer's may go to another address. */
function EmailStatementsDialog({ params, one, onClose }: { params: Record<string, string>; one: string | null; onClose: () => void }) {
  const [to, setTo] = useState('')
  const send = useAction(() => api<{ sent: number; failed: number; skipped: number; results: MailResult[] }>('/api/v1/billing/statements/email', { method: 'POST', body: {
    customerId: params.customerId ?? null, customerFrom: params.customerFrom ?? null, customerTo: params.customerTo ?? null, departmentId: params.departmentId ?? null,
    departmentScope: params.departmentScope ?? null, delinquentOnly: params.delinquentOnly === 'true', minDaysOverdue: params.minDaysOverdue ? Number(params.minDaysOverdue) : null,
    from: params.from ?? null, asOf: params.asOf ?? null, consolidated: params.consolidated === 'true', email: one && to.trim() ? to.trim() : null } }), [['bill-statement-mails']])
  const r = send.data
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{one ? `E-mail the statement of ${one}` : 'E-mail the statements listed'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={send.error} />
        {!r && <>
          <Typography variant="body2" sx={{ mb: 2 }}>Each customer receives its statement for the period, its unpaid bills, the aging and how to pay, at the e-mail address on its customer record. Customers without an address are listed and skipped.</Typography>
          {one && <TextField label="Send to another address (optional)" value={to} onChange={(e) => setTo(e.target.value)} fullWidth slotProps={{ htmlInput: { maxLength: 254 } }} />}
        </>}
        {r && <>
          <Alert severity={r.failed || r.skipped ? 'warning' : 'success'} sx={{ mb: 1 }}>Sent {r.sent} · not sent {r.failed} · no address {r.skipped}</Alert>
          <Table size="small" aria-label="Statements e-mailed">
            <TableHead><TableRow><TableCell>Customer</TableCell><TableCell>E-mail</TableCell><TableCell align="right">Balance</TableCell><TableCell>Result</TableCell></TableRow></TableHead>
            <TableBody>{r.results.map((x) => <TableRow key={x.customerNo}><TableCell>{x.customerNo} {x.customerName}</TableCell><TableCell>{x.email ?? '—'}</TableCell>
              <TableCell align="right">{peso(x.closingBalance)}</TableCell>
              <TableCell>{x.status === 'SENT' ? (x.simulated ? 'Sent (test mail service)' : 'Sent') : x.status === 'SKIPPED' ? x.error : `Not sent: ${x.error ?? ''}`}</TableCell></TableRow>)}</TableBody>
          </Table>
        </>}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>{r ? 'Close' : 'Cancel'}</Button>
        {!r && <Button variant="contained" disabled={send.isPending} onClick={() => send.mutate(undefined)}>Send</Button>}</DialogActions>
    </Dialog>
  )
}

function StatementView({ st, mode, p }: { st: AccountStatement; mode: string; p: StatementFilter }) {
  const consolidated = st.accounts.length > 0
  // the same figures as on screen: the period, the department and the overdue days chosen
  const params: Record<string, string> = { asOf: st.asOf, from: st.from, consolidated: mode === 'customer' || p.consolidated ? 'true' : 'false' }
  if (p.departmentId) params.departmentId = p.departmentId
  if (p.departmentId && p.departmentScope && p.departmentScope !== 'BOTH') params.departmentScope = p.departmentScope
  if (p.delinquent) params.minDaysOverdue = p.days || '1'
  return (
    <div style={{ marginBottom: 28 }}>
      <Stack direction="row" sx={{ alignItems: 'center', gap: 2 }}>
        <Typography variant="h6">Statement of account · {st.customerName} ({st.customerNo})</Typography>
        <PrintButton size="small" type="ACCOUNT_STATEMENT" docRef={`${st.customerId}@${st.asOf}`} params={params} label="Print this statement" title={`Statement of account · ${st.customerName}`} />
      </Stack>
      <Typography variant="body2" color="text.secondary">
        {readableCode(st.customerType)}{st.internalOffice ? ` · ${st.internalOffice}` : ''}{st.tin ? ` · TIN ${st.tin}` : ''}{st.address ? ` · ${st.address}` : ''} · {formatDate(st.from)} to {formatDate(st.asOf)}{st.scope ? ` · ${st.scope}` : ''}
      </Typography>
      {st.overdue > 0 && <Alert severity="warning" sx={{ my: 1 }}>{peso(st.overdue)} overdue, the oldest by {st.maxDaysOverdue} days.</Alert>}
      <Typography variant="subtitle2" sx={{ mt: 1 }}>Account activity</Typography>
      <Table size="small" aria-label={`Activity ${st.customerNo}`}>
        <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Transaction</TableCell><TableCell>Reference</TableCell>{consolidated && <TableCell>Account</TableCell>}<TableCell>Particulars</TableCell><TableCell align="right">Charges</TableCell><TableCell align="right">Payments and credits</TableCell><TableCell align="right">Balance</TableCell></TableRow></TableHead>
        <TableBody>
          <TableRow><TableCell>{formatDate(st.from)}</TableCell><TableCell colSpan={consolidated ? 6 : 5}><b>Balance brought forward</b></TableCell><TableCell align="right"><b>{peso(st.openingBalance)}</b></TableCell></TableRow>
          {st.activity.map((a, k) => <TableRow key={k}><TableCell>{formatDate(a.date)}</TableCell><TableCell>{a.kind}</TableCell><TableCell>{a.reference}</TableCell>{consolidated && <TableCell>{a.account}</TableCell>}<TableCell>{a.description}</TableCell>
            <TableCell align="right">{a.charges ? peso(a.charges) : ''}</TableCell><TableCell align="right">{a.credits ? peso(a.credits) : ''}</TableCell><TableCell align="right">{peso(a.balance)}</TableCell></TableRow>)}
          {st.activity.length === 0 && <TableRow><TableCell /><TableCell colSpan={consolidated ? 7 : 6}>No transactions in the period.</TableCell></TableRow>}
          <TableRow><TableCell colSpan={consolidated ? 5 : 4}><b>Totals · balance carried forward</b></TableCell><TableCell align="right"><b>{peso(st.totalCharges)}</b></TableCell><TableCell align="right"><b>{peso(st.totalCredits)}</b></TableCell><TableCell align="right"><b>{peso(st.closingBalance)}</b></TableCell></TableRow>
        </TableBody>
      </Table>
      <Typography variant="subtitle2" sx={{ mt: 2 }}>Unpaid bills</Typography>
      <Table size="small" aria-label={`Statement ${st.customerNo}`}>
        <TableHead><TableRow><TableCell>Bill</TableCell>{consolidated && <TableCell>Account</TableCell>}<TableCell>Date</TableCell><TableCell>Due</TableCell><TableCell>Particulars</TableCell><TableCell align="right">Total</TableCell><TableCell align="right">Paid or credited</TableCell><TableCell align="right">Balance</TableCell><TableCell align="right">Days overdue</TableCell></TableRow></TableHead>
        <TableBody>
          {st.openBills.map((b) => <TableRow key={b.billNo}><TableCell>{b.billNo}</TableCell>{consolidated && <TableCell>{b.account}</TableCell>}<TableCell>{formatDate(b.billDate)}</TableCell><TableCell>{formatDate(b.dueDate)}</TableCell>
            <TableCell>{b.particulars}</TableCell><TableCell align="right">{peso(b.total)}</TableCell><TableCell align="right">{peso(b.paid)}</TableCell><TableCell align="right">{peso(b.balance)}</TableCell><TableCell align="right">{b.daysOverdue || ''}</TableCell></TableRow>)}
          {st.openBills.length === 0 && <TableRow><TableCell colSpan={9}>Nothing outstanding.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Typography variant="subtitle2" sx={{ mt: 2 }}>Aging</Typography>
      <Table size="small" aria-label={`Aging ${st.customerNo}`} sx={{ maxWidth: 760 }}>
        <TableHead><TableRow><TableCell align="right">Current</TableCell><TableCell align="right">1–30 days</TableCell><TableCell align="right">31–60 days</TableCell><TableCell align="right">61–90 days</TableCell><TableCell align="right">Over 90 days</TableCell><TableCell align="right">Total due</TableCell></TableRow></TableHead>
        <TableBody><TableRow><TableCell align="right">{peso(st.aging.current)}</TableCell><TableCell align="right">{peso(st.aging.days1to30)}</TableCell><TableCell align="right">{peso(st.aging.days31to60)}</TableCell>
          <TableCell align="right">{peso(st.aging.days61to90)}</TableCell><TableCell align="right">{peso(st.aging.over90)}</TableCell><TableCell align="right"><b>{peso(st.aging.total)}</b></TableCell></TableRow></TableBody>
      </Table>
      {consolidated && <>
        <Typography variant="subtitle2" sx={{ mt: 2 }}>Accounts in this statement</Typography>
        <Table size="small" aria-label={`Accounts ${st.customerNo}`} sx={{ maxWidth: 900 }}>
          <TableHead><TableRow><TableCell>Account</TableCell><TableCell>Name</TableCell><TableCell align="right">Brought forward</TableCell><TableCell align="right">Charges</TableCell><TableCell align="right">Payments and credits</TableCell><TableCell align="right">Balance</TableCell><TableCell align="right">Overdue</TableCell></TableRow></TableHead>
          <TableBody>{st.accounts.map((a) => <TableRow key={a.customerNo}><TableCell>{a.customerNo}</TableCell><TableCell>{a.name}</TableCell><TableCell align="right">{peso(a.opening)}</TableCell><TableCell align="right">{peso(a.charges)}</TableCell>
            <TableCell align="right">{peso(a.credits)}</TableCell><TableCell align="right">{peso(a.balance)}</TableCell><TableCell align="right">{peso(a.overdue)}</TableCell></TableRow>)}</TableBody>
        </Table>
      </>}
      {st.collectionInstructions && <Typography variant="body2" sx={{ mt: 1, whiteSpace: 'pre-wrap' }}><b>How to pay:</b> {st.collectionInstructions}</Typography>}
    </div>
  )
}

function AccountsDialog({ onClose }: { onClose: () => void }) {
  const m = useLookups()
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
          <PickField size="small" label="Office" value={internal.orgUnitId} onChange={(e) => setInternal({ ...internal, orgUnitId: e.target.value })} sx={{ minWidth: 200 }}>
            {m.units.map((u) => <MenuItem key={u.id} value={u.id}>{u.name}</MenuItem>)}</PickField>
          <Button variant="outlined" disabled={create.isPending} onClick={() => create.mutate(undefined)}>Create</Button>
        </Stack>
        <Typography variant="subtitle2" sx={{ mt: 2 }}>An account consolidated under a customer</Typography>
        <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
          <PickField size="small" label="Account" value={group.account} onChange={(e) => setGroup({ ...group, account: e.target.value })} sx={{ minWidth: 240 }}>
            {m.customers.map((c) => <MenuItem key={c.id} value={c.id}>{c.customerNo} {c.name}</MenuItem>)}</PickField>
          <PickField size="small" label="Under customer" value={group.parent} onChange={(e) => setGroup({ ...group, parent: e.target.value })} sx={{ minWidth: 240 }}>
            <MenuItem value="">(none: detach)</MenuItem>
            {m.customers.map((c) => <MenuItem key={c.id} value={c.id}>{c.customerNo} {c.name}</MenuItem>)}</PickField>
          <Button variant="outlined" disabled={link.isPending || !group.account} onClick={() => link.mutate(undefined)}>Save</Button>
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}
