import {
  Alert,
  Box,
  Button,
  Checkbox,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  Link as MuiLink,
  MenuItem,
  Stack,
  Switch,
  Tab,
  Table,
  TableBody,
  TableCell,
  TableFooter,
  TableHead,
  TableRow,
  Tabs,
  TextField,
  Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useRef, useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { api } from '../api/client'
import type {
  SimilarSupplier, Supplier, SupplierChange, SupplierDetails, SupplierGroupList, SupplierReconciliation, SupplierSchedule, SupplierStatusEntry,
  SupplierVersion,
} from '../api/types'
import { ErrorAlert, MaskedNumber, PageHeader, ReasonDialog, formatDate, formatDateTime, today, useAction } from '../app/components'
import { AccountField } from '../app/AccountField'
import { DrillAmount } from '../app/Drilldown'
import { ExportMenu } from '../app/ExportMenu'
import { PrintButton } from '../app/PrintDocument'
import { useSession } from '../app/session'
import { PickField } from '../app/PickField'
import { SuggestField } from '../app/lookups'
import { formatAmount } from './TasksPage'

const TYPES = ['INDIVIDUAL', 'SOLE_PROPRIETOR', 'PARTNERSHIP', 'CORPORATION', 'COOPERATIVE', 'GOVERNMENT', 'FOREIGN', 'OTHER']
const STATUS_COLOR: Record<string, 'success' | 'warning' | 'error' | 'default'> = { ACTIVE: 'success', ON_HOLD: 'warning', BLOCKED: 'error', INACTIVE: 'default' }
const STATUS_LABEL: Record<string, string> = { ACTIVE: 'Active', ON_HOLD: 'On hold', BLOCKED: 'Blocked', INACTIVE: 'Inactive' }
/** The status change a dialog asks for, as the button that opened it says it. */
const STATUS_ACTION: Record<string, string> = { ACTIVE: 'Reactivate', ON_HOLD: 'Put on hold', BLOCKED: 'Block', INACTIVE: 'Deactivate' }
/** What each status allows (TOR 12.5). */
const STATUS_MEANS: Record<string, string> = {
  ACTIVE: 'Every transaction and payment is allowed.',
  ON_HOLD: 'Quotations, orders, invoices and vouchers are still allowed; checks and cash payments are held.',
  BLOCKED: 'No new quotations, orders, invoices, vouchers or payments.',
  INACTIVE: 'No new transactions; its history is kept.',
}
const VAT_LABEL: Record<string, string> = { VAT: 'VAT-registered', NON_VAT: 'Non-VAT', EXEMPT: 'VAT-exempt' }
const CHANGE_KIND: Record<string, string> = { CREATE: 'new record', DETAILS: 'details', BANK_ACCOUNT: 'bank account', STATUS: 'status' }
const CHANGE_STATUS: Record<string, string> = { PENDING_APPROVAL: 'awaiting approval', APPLIED: 'applied', REJECTED: 'disapproved', WITHDRAWN: 'withdrawn' }
const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December']

const peso = (v: number | null | undefined) => (v === null || v === undefined ? '' : formatAmount(v, null))

/** A supplier status in words, e.g. ON_HOLD → "On hold". */
export function supplierStatusLabel(status: string): string {
  return STATUS_LABEL[status] ?? status.replace(/_/g, ' ').toLowerCase()
}

/** TIN shown in the usual 3-3-3-branch grouping; stored as digits only. */
export function formatTin(tin: string | null): string {
  if (!tin) return '—'
  const groups = [tin.slice(0, 3), tin.slice(3, 6), tin.slice(6, 9), tin.slice(9)].filter(Boolean)
  return groups.join('-')
}

function words(code: string | null | undefined): string {
  if (!code) return ''
  const s = code.replace(/_/g, ' ').toLowerCase()
  return s.charAt(0).toUpperCase() + s.slice(1)
}

function useGroups() {
  return useQuery({ queryKey: ['supplier-groups'], queryFn: () => api<SupplierGroupList>('/api/v1/suppliers/account-groups') })
}

export function SuppliersPage() {
  const { can } = useSession()
  const [params, setParams] = useSearchParams()
  const tab = params.get('tab') ?? 'list'
  const change = params.get('change')
  const [creating, setCreating] = useState(false)
  return (
    <>
      <PageHeader title="Suppliers and claimants"
        subtitle="One master for suppliers and for claimants such as prize winners and beneficiaries, shared by procurement, payables and property. New records and every change take effect only after another person approves them, on the date the change states."
        actions={<>
          <PrintButton type="SUPPLIER_MASTER_LIST" docRef="today" params={{}} label="Print master list" title="Supplier Master List" />
          {can('sup:supplier:manage') && <Button variant="contained" onClick={() => setCreating(true)}>New supplier or claimant</Button>}
        </>} />
      <Tabs value={tab} onChange={(_, v: string) => setParams({ tab: v })} sx={{ mb: 2 }} variant="scrollable" allowScrollButtonsMobile>
        <Tab value="list" label="Suppliers and claimants" />
        <Tab value="changes" label="Changes awaiting approval" />
        <Tab value="groups" label="Account groups" />
        {can('ap:dv:read') && <Tab value="reconciliation" label="Subledger reconciliation" />}
      </Tabs>
      {tab === 'list' && <SupplierList />}
      {tab === 'changes' && <PendingChanges onOpen={(id) => setParams({ tab: 'changes', change: id })} />}
      {tab === 'groups' && <GroupsTab />}
      {tab === 'reconciliation' && <ReconciliationTab />}
      {creating && <DetailsDialog onClose={() => setCreating(false)} />}
      {change && <ChangeDialog id={change} onClose={() => { params.delete('change'); setParams(params) }} />}
    </>
  )
}

function SupplierList() {
  const [q, setQ] = useState('')
  const [status, setStatus] = useState('')
  const [group, setGroup] = useState('')
  const groups = useGroups()
  const list = useQuery({ queryKey: ['suppliers', q, status, group],
    queryFn: () => api<Supplier[]>(`/api/v1/suppliers?q=${encodeURIComponent(q)}&status=${status}&group=${group}`) })
  const [open, setOpen] = useState<string | null>(null)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField label="Name, code or TIN" value={q} onChange={(e) => setQ(e.target.value)} />
        <PickField label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">Any</MenuItem>
          {Object.keys(STATUS_COLOR).map((s) => <MenuItem key={s} value={s}>{supplierStatusLabel(s)}</MenuItem>)}
        </PickField>
        <PickField label="Account group" value={group} onChange={(e) => setGroup(e.target.value)} sx={{ minWidth: 200 }}>
          <MenuItem value="">Any</MenuItem>
          {(groups.data?.groups ?? []).map((g) => <MenuItem key={g.code} value={g.code}>{g.name}</MenuItem>)}
        </PickField>
        <Box sx={{ flexGrow: 1 }} />
        <ExportMenu title="Suppliers and claimants" />
      </Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Suppliers">
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Name</TableCell><TableCell>TIN</TableCell><TableCell>Account group</TableCell><TableCell>VAT</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((s) => (
            <TableRow key={s.id} hover sx={{ cursor: 'pointer' }} onClick={() => setOpen(s.code)}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{s.code}</TableCell>
              <TableCell>{s.name}{s.tradeName && <Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{s.tradeName}</Typography>}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{formatTin(s.tin)}</TableCell>
              <TableCell>{s.accountGroupName ?? words(s.accountGroup)}{s.confidential && <Chip size="small" sx={{ ml: 1 }} variant="outlined" label="confidential" />}</TableCell>
              <TableCell>{s.vatStatus && (VAT_LABEL[s.vatStatus] ?? s.vatStatus.toLowerCase())}</TableCell>
              <TableCell>
                <Chip size="small" color={STATUS_COLOR[s.status]} label={supplierStatusLabel(s.status)} />
                {s.changePending && <Chip size="small" sx={{ ml: 1 }} variant="outlined" label="change pending" />}
                {(s.scheduled?.length ?? 0) > 0 && <Chip size="small" sx={{ ml: 1 }} variant="outlined" color="info" label="change scheduled" />}
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={6}>No suppliers match. Bulk loading is under Imports (Suppliers).</TableCell></TableRow>}
        </TableBody>
      </Table>
      {open && <SupplierDialog code={open} onClose={() => setOpen(null)} />}
    </>
  )
}

function PendingChanges({ onOpen }: { onOpen: (id: string) => void }) {
  const pending = useQuery({ queryKey: ['supplier-changes'], queryFn: () => api<SupplierChange[]>('/api/v1/suppliers/changes') })
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
        Each request shows the fields it changes, before and after, and any possible duplicate. The approver decides it under Approvals.
      </Typography>
      <ErrorAlert error={pending.error} />
      <Table size="small" aria-label="Supplier changes awaiting approval">
        <TableHead><TableRow><TableCell>Requested</TableCell><TableCell>Code</TableCell><TableCell>Change</TableCell><TableCell>Takes effect</TableCell><TableCell>By</TableCell><TableCell>Reason</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(pending.data ?? []).map((c) => (
            <TableRow key={c.id} hover>
              <TableCell>{formatDateTime(c.requestedAt)}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{c.supplierCode}</TableCell>
              <TableCell>{CHANGE_KIND[c.kind] ?? words(c.kind)}{c.correction && <Chip size="small" sx={{ ml: 1 }} color="warning" label="correction" />}
                {(c.warnings?.length ?? 0) > 0 && <Chip size="small" sx={{ ml: 1 }} color="warning" variant="outlined" label="check warnings" />}</TableCell>
              <TableCell>{formatDate(c.effectiveFrom)}</TableCell>
              <TableCell>{c.requestedBy}</TableCell>
              <TableCell>{c.reason}</TableCell>
              <TableCell align="right"><Button size="small" onClick={() => onOpen(c.id)}>Review</Button></TableCell>
            </TableRow>
          ))}
          {pending.data?.length === 0 && <TableRow><TableCell colSpan={7}>No supplier change is waiting.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}

function FieldChanges({ change }: { change: SupplierChange }) {
  const fields = change.fields ?? []
  if (fields.length === 0) return null
  return (
    <Table size="small" aria-label="Fields changed">
      <TableHead><TableRow><TableCell>Field</TableCell><TableCell>Before</TableCell><TableCell>After</TableCell></TableRow></TableHead>
      <TableBody>
        {fields.map((f) => (
          <TableRow key={f.field}>
            <TableCell>{f.label}</TableCell>
            <TableCell sx={{ color: 'text.secondary' }}>{f.field === 'tin' ? formatTin(f.before) : f.before ?? '—'}</TableCell>
            <TableCell sx={{ fontWeight: 600 }}>{f.field === 'tin' ? formatTin(f.after) : f.after ?? '—'}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  )
}

/** One change request: what it changes field by field, when it takes effect, who asked and why, and any warning. */
function ChangeDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const c = useQuery({ queryKey: ['supplier-change', id], queryFn: () => api<SupplierChange>(`/api/v1/suppliers/changes/${id}`) })
  const bank = c.data?.payload?.bank
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{c.data ? `${words(CHANGE_KIND[c.data.kind] ?? c.data.kind)} — ${c.data.supplierCode}` : 'Supplier change'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={c.error} />
        {c.data && (
          <Stack sx={{ gap: 1.5 }}>
            <Typography variant="body2">
              Requested {formatDateTime(c.data.requestedAt)}{c.data.requestedBy && ` by ${c.data.requestedBy}`} · {CHANGE_STATUS[c.data.status] ?? words(c.data.status)}
              {c.data.effectiveFrom && ` · takes effect ${formatDate(c.data.effectiveFrom)}`}
            </Typography>
            <Typography variant="body2">Reason: {c.data.reason}</Typography>
            {c.data.correction && <Alert severity="warning">A correction of a recorded error: documents dated from {formatDate(c.data.effectiveFrom)} will show the corrected details.</Alert>}
            {(c.data.warnings ?? []).map((w) => <Alert key={w} severity="warning">{w}</Alert>)}
            <FieldChanges change={c.data} />
            {bank && (
              <Alert severity={bank.deactivateId ? 'info' : 'warning'}>
                {bank.deactivateId ? 'Retires a bank account.' : `New account at ${bank.bankName ?? ''}, number ${bank.accountNumber ?? ''}. Verified: ${bank.verification ?? 'not stated'}. Confirm it with the payee through a contact already on file before approving.`}
              </Alert>
            )}
            {c.data.decidedBy && <Typography variant="body2" color="text.secondary">Decided by {c.data.decidedBy} {formatDateTime(c.data.decidedAt)}{c.data.decisionReason && `: ${c.data.decisionReason}`}</Typography>}
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        {c.data?.status === 'PENDING_APPROVAL' && <Button component={Link} to="/tasks">Go to Approvals</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
    </Dialog>
  )
}

const blankDetails: SupplierDetails = {
  name: '', tradeName: '', supplierType: 'CORPORATION', tin: '', vatStatus: 'VAT', address: '', email: '', phone: '', philgepsNo: '',
  contactPerson: '', fax: '', paymentTermsDays: 30, accountGroup: 'REGULAR', taxCategory: '', reconciliationAccount: '',
}

function DetailsDialog({ supplier, onClose }: { supplier?: Supplier; onClose: () => void }) {
  const [code, setCode] = useState(supplier?.code ?? '')
  const [d, setD] = useState<SupplierDetails>(supplier ? { ...supplier } : blankDetails)
  const [reason, setReason] = useState('')
  const [effectiveFrom, setEffectiveFrom] = useState(today())
  const [correction, setCorrection] = useState(false)
  const set = (k: keyof SupplierDetails) => (e: { target: { value: string } }) => setD({ ...d, [k]: e.target.value })
  const groups = useGroups()
  const group = groups.data?.groups.find((g) => g.code === d.accountGroup)
  const req = (f: string) => (group ? group.requiredFields.includes(f) : true)
  const others = useQuery({ queryKey: ['suppliers', '', '', ''], queryFn: () => api<Supplier[]>('/api/v1/suppliers?q=&status=') })
  const similar = useQuery({
    queryKey: ['supplier-similar', d.name, d.tin, supplier?.code], enabled: (d.name?.length ?? 0) >= 3 || (d.tin?.replace(/\D/g, '').length ?? 0) >= 9,
    queryFn: () => api<SimilarSupplier[]>(`/api/v1/suppliers/similar?name=${encodeURIComponent(d.name ?? '')}&tin=${encodeURIComponent(d.tin ?? '')}&except=${encodeURIComponent(supplier?.code ?? '')}`),
  })
  const save = useAction(() => supplier
    ? api(`/api/v1/suppliers/${supplier.code}/details`, { method: 'POST', body: { details: d, reason, effectiveFrom, correction } })
    : api('/api/v1/suppliers', { method: 'POST', body: { code, details: d, reason } }), [['suppliers'], ['supplier-changes'], ['supplier', supplier?.code]])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{supplier ? `Change ${supplier.code}` : 'New supplier or claimant'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField label="Account group" value={d.accountGroup ?? ''} onChange={set('accountGroup')} required
            helperText={group ? `${group.kind === 'CLAIMANT' ? 'Claimants' : 'Suppliers'}${group.oneTime ? `, one-time (${group.maxVouchers ?? 1} voucher)` : ''}${group.confidential ? ', confidential' : ''}. Required: ${group.requiredFieldLabels.join(', ') || 'name only'}.` : undefined}>
            {(groups.data?.groups ?? []).filter((g) => g.active || g.code === d.accountGroup).map((g) => <MenuItem key={g.code} value={g.code}>{g.name}</MenuItem>)}
          </PickField>
          <TextField label="Code" value={code} onChange={(e) => setCode(e.target.value)} disabled={!!supplier}
            helperText={supplier ? undefined : group?.manualCode === false ? 'Numbered from the group\'s series' : 'Leave blank to take the next number of the group\'s series'} />
          <TextField label="Registered name" value={d.name ?? ''} onChange={set('name')} required />
          <TextField label="Trade name" value={d.tradeName ?? ''} onChange={set('tradeName')} required={req('tradeName')} />
          <PickField label="Type" value={d.supplierType ?? ''} onChange={set('supplierType')}>
            {TYPES.map((t) => <MenuItem key={t} value={t}>{words(t)}</MenuItem>)}
          </PickField>
          <TextField label="TIN and branch code" value={d.tin ?? ''} onChange={set('tin')} required={req('tin') && d.supplierType !== 'FOREIGN'}
            helperText="e.g. 123-456-789-00000 (head office 00000 or 000)" />
          <PickField label="VAT status" value={d.vatStatus ?? ''} onChange={set('vatStatus')}>
            <MenuItem value="VAT">VAT-registered</MenuItem><MenuItem value="NON_VAT">Non-VAT</MenuItem><MenuItem value="EXEMPT">Exempt</MenuItem>
          </PickField>
          {(similar.data?.length ?? 0) > 0 && (
            <Alert severity="warning">Possible duplicate: {similar.data!.map((s) => `${s.code} ${s.name} (${s.why})`).join('; ')}</Alert>
          )}
          <TextField label="Address" value={d.address ?? ''} onChange={set('address')} multiline required={req('address')} />
          <TextField label="Contact person" value={d.contactPerson ?? ''} onChange={set('contactPerson')} required={req('contactPerson')} />
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="Email" value={d.email ?? ''} onChange={set('email')} sx={{ flex: 1 }} required={req('email')} />
            <TextField label="Phone" value={d.phone ?? ''} onChange={set('phone')} sx={{ flex: 1 }} required={req('phone') || req('phoneOrFax')} />
            <TextField label="Fax" value={d.fax ?? ''} onChange={set('fax')} sx={{ flex: 1 }} required={req('fax')} />
          </Stack>
          <TextField label="Payment terms (days)" value={d.paymentTermsDays ?? ''} onChange={(e) => setD({ ...d, paymentTermsDays: e.target.value === '' ? null : Number(e.target.value) })}
            slotProps={{ htmlInput: { inputMode: 'numeric' } }} required={req('paymentTermsDays')} />
          <AccountField label="Control account (blank: the group's)" value={d.reconciliationAccount ?? ''} onChange={(c) => setD({ ...d, reconciliationAccount: c || null })}
            rule={{ types: ['LIABILITY'], control: 'ONLY' }} size="medium" width="100%"
            helperText={group?.reconciliationAccount ? `The group's control account is ${group.reconciliationAccount} ${group.reconciliationAccountName ?? ''}; another one is shown to the approver.` : undefined} />
          <Stack direction="row" sx={{ gap: 2 }}>
            <SuggestField label="Tax category" values={(others.data ?? []).map((x) => x.taxCategory)} value={d.taxCategory ?? ''} onChange={set('taxCategory')} sx={{ flex: 1 }} required={req('taxCategory')} />
            <TextField label="PhilGEPS registration no." value={d.philgepsNo ?? ''} onChange={set('philgepsNo')} sx={{ flex: 1 }} required={req('philgepsNo')} />
          </Stack>
          {supplier && (
            <Stack direction="row" sx={{ gap: 2, alignItems: 'center' }}>
              <TextField label="Takes effect on" type="date" value={effectiveFrom} onChange={(e) => setEffectiveFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }}
                helperText={correction ? 'A correction may be dated back to when the error was recorded' : 'Today or later; earlier documents keep the old details'} />
              <FormControlLabel control={<Checkbox checked={correction} onChange={(e) => setCorrection(e.target.checked)} />} label="Correction of a recorded error" />
            </Stack>
          )}
          <TextField label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} required />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function StatusDialog({ code, status, onClose }: { code: string; status: string; onClose: () => void }) {
  const [reason, setReason] = useState('')
  const [effectiveFrom, setEffectiveFrom] = useState(today())
  const keys = [['supplier', code], ['suppliers'], ['supplier-history', code], ['supplier-changes'], ['supplier-status', code]]
  const save = useAction(() => api(`/api/v1/suppliers/${code}/status`, { method: 'POST', body: { status, reason, effectiveFrom } }), keys)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{STATUS_ACTION[status] ?? supplierStatusLabel(status)} — {code}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Alert severity={status === 'ACTIVE' ? 'info' : 'warning'}>{supplierStatusLabel(status)}: {STATUS_MEANS[status]}</Alert>
          <TextField label="Takes effect on" type="date" value={effectiveFrom} onChange={(e) => setEffectiveFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }}
            helperText="Today or a later date" />
          <TextField label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} required multiline />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" color={status === 'BLOCKED' ? 'error' : 'primary'} disabled={save.isPending || !reason.trim()}
          onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function SupplierDialog({ code, onClose }: { code: string; onClose: () => void }) {
  const { can } = useSession()
  const s = useQuery({ queryKey: ['supplier', code], queryFn: () => api<Supplier>(`/api/v1/suppliers/${code}`) })
  const [tab, setTab] = useState('details')
  const [editing, setEditing] = useState(false)
  const [bank, setBank] = useState(false)
  const [status, setStatus] = useState<string | null>(null)
  const [retire, setRetire] = useState<string | null>(null)
  const content = useRef<HTMLDivElement>(null)
  const keys = [['supplier', code], ['suppliers'], ['supplier-history', code], ['supplier-changes']]
  const retireBank = useAction((reason: string) => api(`/api/v1/suppliers/${code}/bank-accounts`, { method: 'POST', body: { bank: { deactivateId: retire }, reason } }), keys)
  const manage = can('sup:supplier:manage') && s.data && !s.data.changePending
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{s.data ? `${s.data.code} — ${s.data.name}` : code}</DialogTitle>
      <DialogContent ref={content}>
        <ErrorAlert error={s.error} />
        {s.data && (
          <>
            <Stack direction="row" sx={{ gap: 2, mb: 1, alignItems: 'center', flexWrap: 'wrap' }}>
              <Chip size="small" color={STATUS_COLOR[s.data.status]} label={supplierStatusLabel(s.data.status)} />
              <FormControlLabel label="Active" disabled={!manage}
                control={<Switch checked={s.data.status === 'ACTIVE'} onChange={(e) => setStatus(e.target.checked ? 'ACTIVE' : 'INACTIVE')} />} />
              <Typography variant="body2" color="text.secondary">{STATUS_MEANS[s.data.status]}{s.data.statusReason && ` Reason: ${s.data.statusReason}`}</Typography>
            </Stack>
            {s.data.changePending && <Alert severity="info" sx={{ mb: 1 }}>A change is awaiting approval; further changes wait until it is decided.</Alert>}
            {(s.data.scheduled ?? []).map((x) => <Alert key={x.effectiveFrom + x.what} severity="info" sx={{ mb: 1 }}>Scheduled from {formatDate(x.effectiveFrom)}: {x.what}</Alert>)}
            {(s.data.notices ?? []).map((n) => <Alert key={n} severity="warning" sx={{ mb: 1 }}>{n}</Alert>)}
            <Tabs value={tab} onChange={(_, v: string) => setTab(v)} sx={{ mb: 2 }}>
              <Tab value="details" label="Details" />
              <Tab value="schedule" label="Schedule and history of transactions" />
              <Tab value="history" label="Versions and change log" />
            </Tabs>
            {tab === 'details' && <SupplierDetailsTab s={s.data} manage={!!manage} onRetire={setRetire} />}
            {tab === 'schedule' && <ScheduleTab code={code} scope={() => content.current} />}
            {tab === 'history' && <HistoryTab code={code} scope={() => content.current} />}
          </>
        )}
      </DialogContent>
      <DialogActions>
        {manage && <Button onClick={() => setEditing(true)}>Change details</Button>}
        {manage && <Button onClick={() => setBank(true)}>Add bank account</Button>}
        {manage && s.data!.status !== 'ACTIVE' && <Button onClick={() => setStatus('ACTIVE')}>Reactivate</Button>}
        {manage && s.data!.status === 'ACTIVE' && <Button color="warning" onClick={() => setStatus('ON_HOLD')}>Put on hold</Button>}
        {manage && s.data!.status !== 'BLOCKED' && <Button color="error" onClick={() => setStatus('BLOCKED')}>Block</Button>}
        {manage && s.data!.status !== 'INACTIVE' && <Button onClick={() => setStatus('INACTIVE')}>Deactivate</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {editing && s.data && <DetailsDialog supplier={s.data} onClose={() => setEditing(false)} />}
      {bank && <BankDialog code={code} onClose={() => setBank(false)} />}
      {status && <StatusDialog code={code} status={status} onClose={() => setStatus(null)} />}
      {retire && (
        <ReasonDialog open title="Retire bank account" confirmLabel="Submit for approval" busy={retireBank.isPending} error={retireBank.error}
          onConfirm={(r) => retireBank.mutate(r, { onSuccess: () => setRetire(null) })} onClose={() => setRetire(null)} />
      )}
    </Dialog>
  )
}

function SupplierDetailsTab({ s, manage, onRetire }: { s: Supplier; manage: boolean; onRetire: (id: string) => void }) {
  const row = (label: string, value: string | number | null | undefined) => (
    <TableRow><TableCell sx={{ width: 220, color: 'text.secondary' }}>{label}</TableCell><TableCell>{value === null || value === undefined || value === '' ? '—' : value}</TableCell></TableRow>
  )
  return (
    <>
      <Table size="small" aria-label="Supplier details" sx={{ mb: 2 }}>
        <TableBody>
          {row('Account group', `${s.accountGroupName ?? words(s.accountGroup)}${s.partyKind === 'CLAIMANT' ? ' (claimant)' : ''}${s.confidential ? ', confidential' : ''}`)}
          {row('Trade name', s.tradeName)}
          {row('Type', words(s.supplierType))}
          {row('TIN', formatTin(s.tin))}
          {row('VAT status', s.vatStatus ? VAT_LABEL[s.vatStatus] ?? words(s.vatStatus) : null)}
          {row('Tax category', s.taxCategory)}
          {row('Address', s.address)}
          {row('Contact person', s.contactPerson)}
          {row('Email', s.email)}
          {row('Phone / fax', [s.phone, s.fax && `fax ${s.fax}`].filter(Boolean).join(' · '))}
          {row('Payment terms', s.paymentTermsDays === null ? null : `${s.paymentTermsDays} days`)}
          {row('Control account', s.controlAccount ? `${s.controlAccount}${s.controlAccountFromGroup ? ' (the account group\'s)' : ''}` : null)}
          {row('PhilGEPS registration', s.philgepsNo)}
        </TableBody>
      </Table>
      <Typography variant="subtitle2">Bank accounts</Typography>
      <Table size="small" aria-label="Bank accounts">
        <TableHead><TableRow><TableCell>Bank</TableCell><TableCell>Branch</TableCell><TableCell>Account name</TableCell><TableCell>Number</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {s.bankAccounts.map((b) => (
            <TableRow key={b.id} sx={{ opacity: b.active ? 1 : 0.5 }}>
              <TableCell>{b.bankName}</TableCell><TableCell>{b.branch}</TableCell><TableCell>{b.accountName}</TableCell>
              <TableCell><MaskedNumber masked={b.accountNumberMasked} label={`account number at ${b.bankName}`}
                revealUrl={`/api/v1/suppliers/${encodeURIComponent(s.code)}/bank-accounts/${b.id}/reveal`} permission="sup:bank:unmask" /></TableCell>
              <TableCell align="right">{b.active ? (manage && <Button size="small" onClick={() => onRetire(b.id)}>Retire</Button>) : 'retired'}</TableCell>
            </TableRow>
          ))}
          {s.bankAccounts.length === 0 && <TableRow><TableCell colSpan={5}>None.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}

/** TOR 12.10: monthly and year-to-date totals, balance, open items with aging, purchase and payment history. */
function ScheduleTab({ code, scope }: { code: string; scope: () => ParentNode | null }) {
  const [year, setYear] = useState(Number(today().slice(0, 4)))
  const [asOf, setAsOf] = useState(today())
  const [month, setMonth] = useState<number | null>(null)
  const q = useQuery({ queryKey: ['supplier-schedule', code, year, asOf],
    queryFn: () => api<SupplierSchedule>(`/api/v1/suppliers/${encodeURIComponent(code)}/schedule?year=${year}&asOf=${asOf}`) })
  const inMonth = (date: string | null) => month === null || (date !== null && Number(date.slice(5, 7)) === month && Number(date.slice(0, 4)) === year)
  const s = q.data
  const cols: { key: 'purchases' | 'invoices' | 'vouchers' | 'withholding' | 'payments'; label: string }[] = [
    { key: 'purchases', label: 'Purchase orders' }, { key: 'invoices', label: 'Invoices' }, { key: 'vouchers', label: 'Vouchers (gross)' },
    { key: 'withholding', label: 'Taxes withheld' }, { key: 'payments', label: 'Payments (net)' }]
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
        <TextField label="Year" value={year} onChange={(e) => setYear(Number(e.target.value) || year)} slotProps={{ htmlInput: { inputMode: 'numeric' } }} />
        <TextField label="As of" type="date" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        {month !== null && <Chip label={`Showing ${MONTHS[month - 1]} only`} onDelete={() => setMonth(null)} />}
        <Box sx={{ flexGrow: 1 }} />
        <ExportMenu title={`Supplier schedule ${code}`} subtitle={s ? `${s.name}, ${s.year}, as of ${s.asOf}` : undefined} scope={scope} size="small" />
      </Stack>
      <ErrorAlert error={q.error} />
      {s && (
        <>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
            {s.name} · TIN {formatTin(s.tin)} · {s.address} (as registered on {formatDate(s.asOf)}). Click an amount to list that month's documents.
          </Typography>
          {!s.payablesShown && <Alert severity="info" sx={{ mb: 1 }}>Invoices, vouchers and payments are shown to payables staff only.</Alert>}
          <Table size="small" aria-label="Monthly and year-to-date totals">
            <TableHead><TableRow><TableCell>Month</TableCell>{cols.map((c) => <TableCell key={c.key} align="right">{c.label}</TableCell>)}</TableRow></TableHead>
            <TableBody>
              {s.months.map((m) => (
                <TableRow key={m.month} selected={month === m.month}>
                  <TableCell>{MONTHS[m.month - 1]}</TableCell>
                  {cols.map((c) => <TableCell key={c.key} align="right">{m[c.key] === 0 ? peso(0) : <DrillAmount value={m[c.key]} label={`${c.label}, ${MONTHS[m.month - 1]}`} onOpen={() => setMonth(m.month)} />}</TableCell>)}
                </TableRow>
              ))}
            </TableBody>
            <TableFooter>
              <TableRow>
                <TableCell sx={{ fontWeight: 700 }}>Year to date</TableCell>
                {cols.map((c) => <TableCell key={c.key} align="right" sx={{ fontWeight: 700 }}>{peso(s.yearToDate[c.key])}</TableCell>)}
              </TableRow>
            </TableFooter>
          </Table>
          {s.payablesShown && (
            <>
              <Typography variant="subtitle2" sx={{ mt: 2 }}>Balance as of {formatDate(s.asOf)}</Typography>
              <Table size="small" aria-label="Balance and aging">
                <TableHead><TableRow><TableCell>Approved vouchers not yet paid</TableCell><TableCell>Approved invoices not yet vouchered</TableCell><TableCell>Balance</TableCell>
                  {Object.keys(s.aging).map((b) => <TableCell key={b} align="right">{b}</TableCell>)}</TableRow></TableHead>
                <TableBody><TableRow>
                  <TableCell>{peso(s.payableBalance)}</TableCell><TableCell>{peso(s.unvoucheredInvoices)}</TableCell><TableCell sx={{ fontWeight: 700 }}>{peso(s.balance)}</TableCell>
                  {Object.entries(s.aging).map(([b, v]) => <TableCell key={b} align="right">{peso(v)}</TableCell>)}
                </TableRow></TableBody>
              </Table>
              <Typography variant="subtitle2" sx={{ mt: 2 }}>Open invoices and vouchers</Typography>
              <Table size="small" aria-label="Open invoices and vouchers">
                <TableHead><TableRow><TableCell>Document</TableCell><TableCell>Date</TableCell><TableCell>Due</TableCell><TableCell align="right">Days past due</TableCell><TableCell>Age</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
                <TableBody>
                  {s.openItems.map((o) => (
                    <TableRow key={o.kind + o.number}>
                      <TableCell><MuiLink component={Link} to={o.path}>{o.kind} {o.number}</MuiLink></TableCell>
                      <TableCell>{formatDate(o.date)}</TableCell><TableCell>{formatDate(o.dueDate)}</TableCell><TableCell align="right">{o.daysPastDue}</TableCell>
                      <TableCell>{o.bucket}</TableCell><TableCell align="right">{peso(o.amount)}</TableCell>
                    </TableRow>
                  ))}
                  {s.openItems.length === 0 && <TableRow><TableCell colSpan={6}>Nothing is owed to this payee.</TableCell></TableRow>}
                </TableBody>
              </Table>
            </>
          )}
          <Typography variant="subtitle2" sx={{ mt: 2 }}>Purchase history</Typography>
          <Table size="small" aria-label="Purchase history">
            <TableHead><TableRow><TableCell>Document</TableCell><TableCell>Date</TableCell><TableCell>Status</TableCell><TableCell>Reference</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
            <TableBody>
              {s.purchases.filter((p) => inMonth(p.date)).map((p) => (
                <TableRow key={p.kind + p.number}>
                  <TableCell><MuiLink component={Link} to={p.path}>{p.kind} {p.number}</MuiLink></TableCell>
                  <TableCell>{formatDate(p.date)}</TableCell><TableCell>{words(p.status)}</TableCell><TableCell>{p.reference}</TableCell><TableCell align="right">{peso(p.amount)}</TableCell>
                </TableRow>
              ))}
              {s.purchases.filter((p) => inMonth(p.date)).length === 0 && <TableRow><TableCell colSpan={5}>No purchases in this period.</TableCell></TableRow>}
            </TableBody>
          </Table>
          {s.payablesShown && (
            <>
              <Typography variant="subtitle2" sx={{ mt: 2 }}>Payment history</Typography>
              <Table size="small" aria-label="Payment history">
                <TableHead><TableRow><TableCell>Voucher</TableCell><TableCell>Date</TableCell><TableCell align="right">Gross</TableCell><TableCell align="right">Withheld</TableCell><TableCell align="right">Net</TableCell><TableCell>Status</TableCell><TableCell>Paid by</TableCell><TableCell>Check or reference</TableCell><TableCell>Paid on</TableCell></TableRow></TableHead>
                <TableBody>
                  {s.payments.filter((p) => inMonth(p.dvDate) || inMonth(p.paidOn)).map((p) => (
                    <TableRow key={p.dvNo}>
                      <TableCell><MuiLink component={Link} to={p.path}>{p.dvNo}</MuiLink></TableCell><TableCell>{formatDate(p.dvDate)}</TableCell>
                      <TableCell align="right">{peso(p.gross)}</TableCell><TableCell align="right">{peso(p.withholding)}</TableCell><TableCell align="right">{peso(p.net)}</TableCell>
                      <TableCell>{words(p.status)}</TableCell><TableCell>{p.method}</TableCell><TableCell>{p.reference}</TableCell><TableCell>{formatDate(p.paidOn)}</TableCell>
                    </TableRow>
                  ))}
                  {s.payments.length === 0 && <TableRow><TableCell colSpan={9}>No vouchers in this period.</TableCell></TableRow>}
                </TableBody>
              </Table>
            </>
          )}
        </>
      )}
    </>
  )
}

/** TOR 12.7, 12.8, 12.5: versions in force by date, status history and every change request with its fields. */
function HistoryTab({ code, scope }: { code: string; scope: () => ParentNode | null }) {
  const versions = useQuery({ queryKey: ['supplier-versions', code], queryFn: () => api<SupplierVersion[]>(`/api/v1/suppliers/${encodeURIComponent(code)}/versions`) })
  const statuses = useQuery({ queryKey: ['supplier-status', code], queryFn: () => api<SupplierStatusEntry[]>(`/api/v1/suppliers/${encodeURIComponent(code)}/status-history`) })
  const history = useQuery({ queryKey: ['supplier-history', code], queryFn: () => api<SupplierChange[]>(`/api/v1/suppliers/${encodeURIComponent(code)}/changes`) })
  const [open, setOpen] = useState<string | null>(null)
  return (
    <>
      <Stack direction="row" sx={{ mb: 1 }}><Box sx={{ flexGrow: 1 }} /><ExportMenu title={`Supplier history ${code}`} scope={scope} size="small" /></Stack>
      <Typography variant="subtitle2">Versions of the details</Typography>
      <Typography variant="body2" color="text.secondary">Documents and reports of a date use the version in force on it.</Typography>
      <Table size="small" aria-label="Versions">
        <TableHead><TableRow><TableCell>From</TableCell><TableCell>Name</TableCell><TableCell>TIN</TableCell><TableCell>Address</TableCell><TableCell>VAT</TableCell><TableCell>Tax category</TableCell><TableCell>Group</TableCell><TableCell>Approved by</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(versions.data ?? []).map((v) => (
            <TableRow key={v.versionNo} selected={v.inForce}>
              <TableCell>{formatDate(v.effectiveFrom)}</TableCell><TableCell>{v.name}</TableCell><TableCell>{formatTin(v.tin)}</TableCell><TableCell>{v.address}</TableCell>
              <TableCell>{VAT_LABEL[v.vatStatus] ?? words(v.vatStatus)}</TableCell><TableCell>{v.taxCategory}</TableCell><TableCell>{words(v.accountGroup)}</TableCell><TableCell>{v.approvedBy}</TableCell>
              <TableCell>{v.inForce && <Chip size="small" color="success" label="in force" />}{v.scheduled && <Chip size="small" color="info" label="scheduled" />}{v.correction && <Chip size="small" color="warning" label="correction" />}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      <Typography variant="subtitle2" sx={{ mt: 2 }}>Status history</Typography>
      <Table size="small" aria-label="Status history">
        <TableHead><TableRow><TableCell>Approved</TableCell><TableCell>From</TableCell><TableCell>To</TableCell><TableCell>Takes effect</TableCell><TableCell>Approved by</TableCell><TableCell>Reason</TableCell></TableRow></TableHead>
        <TableBody>
          {(statuses.data ?? []).map((h, i) => (
            <TableRow key={i}>
              <TableCell>{formatDateTime(h.changedAt)}</TableCell><TableCell>{h.fromStatus ? supplierStatusLabel(h.fromStatus) : 'New'}</TableCell><TableCell>{supplierStatusLabel(h.toStatus)}</TableCell>
              <TableCell>{formatDate(h.effectiveFrom)}{!h.applied && <Chip size="small" sx={{ ml: 1 }} color="info" label="scheduled" />}</TableCell><TableCell>{h.changedBy}</TableCell><TableCell>{h.reason}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      <Typography variant="subtitle2" sx={{ mt: 2 }}>Change requests</Typography>
      <Table size="small" aria-label="Change requests">
        <TableHead><TableRow><TableCell>Requested</TableCell><TableCell>Change</TableCell><TableCell>Fields</TableCell><TableCell>By</TableCell><TableCell>Reason</TableCell><TableCell>Outcome</TableCell></TableRow></TableHead>
        <TableBody>
          {(history.data ?? []).map((c) => (
            <TableRow key={c.id} hover sx={{ cursor: 'pointer' }} onClick={() => setOpen(c.id)}>
              <TableCell>{formatDateTime(c.requestedAt)}</TableCell><TableCell>{CHANGE_KIND[c.kind] ?? words(c.kind)}</TableCell>
              <TableCell>{(c.fields ?? []).map((f) => f.label).join(', ')}</TableCell><TableCell>{c.requestedBy}</TableCell>
              <TableCell>{c.reason}</TableCell><TableCell>{CHANGE_STATUS[c.status] ?? words(c.status)}{c.decidedBy && ` by ${c.decidedBy}`}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {open && <ChangeDialog id={open} onClose={() => setOpen(null)} />}
    </>
  )
}

function GroupsTab() {
  const { can } = useSession()
  const groups = useGroups()
  return (
    <>
      <Stack direction="row" sx={{ mb: 1, gap: 2, alignItems: 'center' }}>
        <Typography variant="body2" color="text.secondary" sx={{ flex: 1 }}>
          Each group sets the details that must be filled in, the series that numbers its codes, the control account its payables post to,
          how many vouchers a one-time payee may have, and whether its records are confidential.
          {groups.data && !groups.data.configured && ' These are the built-in groups; PCSO\'s own list replaces them once approved.'}
        </Typography>
        {can('cfg:config:propose') && <Button component={Link} to="/configuration" variant="outlined">Change the groups in Configuration</Button>}
        <ExportMenu title="Supplier account groups" />
      </Stack>
      <ErrorAlert error={groups.error} />
      <Table size="small" aria-label="Account groups">
        <TableHead><TableRow><TableCell>Group</TableCell><TableCell>Kind</TableCell><TableCell>Required details</TableCell><TableCell>Codes</TableCell><TableCell>Control account</TableCell><TableCell>Limit</TableCell><TableCell align="right">Records</TableCell></TableRow></TableHead>
        <TableBody>
          {(groups.data?.groups ?? []).map((g) => (
            <TableRow key={g.code} sx={{ opacity: g.active ? 1 : 0.5 }}>
              <TableCell>{g.name}{!g.active && ' (no new records)'}</TableCell>
              <TableCell>{g.kind === 'CLAIMANT' ? 'Claimants' : 'Suppliers'}{g.oneTime && ', one-time'}{g.confidential && ', confidential'}</TableCell>
              <TableCell>Name, type, VAT status{g.requiredFieldLabels.length > 0 && `, ${g.requiredFieldLabels.join(', ').toLowerCase()}`}</TableCell>
              <TableCell>{g.series ? `From the series ${words(g.series).toLowerCase()}` : 'Entered by hand'}{g.series && g.manualCode && ', or entered by hand'}</TableCell>
              <TableCell>{g.reconciliationAccount ? `${g.reconciliationAccount} ${g.reconciliationAccountName ?? ''}` : 'Posting rules default'}</TableCell>
              <TableCell>{g.maxVouchers ? `${g.maxVouchers} voucher${g.maxVouchers > 1 ? 's' : ''}` : '—'}</TableCell>
              <TableCell align="right">{g.records}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </>
  )
}

/** TOR 12.9: each supplier's payables records against the ledger lines posted to it, per control account. */
function ReconciliationTab() {
  const [asOf, setAsOf] = useState(today())
  const q = useQuery({ queryKey: ['supplier-recon', asOf], queryFn: () => api<SupplierReconciliation>(`/api/v1/suppliers/reconciliation?asOf=${asOf}`) })
  const [onlyDifferences, setOnlyDifferences] = useState(false)
  const r = q.data
  const lines = (r?.lines ?? []).filter((l) => !onlyDifferences || l.difference !== 0)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
        <TextField label="As of" type="date" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <FormControlLabel control={<Checkbox checked={onlyDifferences} onChange={(e) => setOnlyDifferences(e.target.checked)} />} label="Only differences" />
        <Box sx={{ flexGrow: 1 }} />
        <ExportMenu title="Supplier subledger reconciliation" subtitle={r ? `As of ${r.asOf}` : undefined} />
      </Stack>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
        Records: approved vouchers not yet paid and approved invoices not yet vouchered. Ledger: the lines posted to the supplier on its control and clearing accounts.
        Postings to those accounts that name no supplier are listed separately. The account-level view of all subsidiary ledgers is under Financial reports.
      </Typography>
      <ErrorAlert error={q.error} />
      {r && <Alert severity={r.agrees ? 'success' : 'warning'} sx={{ mb: 1 }}>{r.agrees ? 'The supplier subledger agrees with the general ledger.' : `Difference of ${peso(r.difference)} to explain.`}</Alert>}
      <Table size="small" aria-label="Supplier subledger reconciliation">
        <TableHead><TableRow><TableCell>Account</TableCell><TableCell>Supplier</TableCell><TableCell align="right">Records</TableCell><TableCell align="right">Ledger</TableCell><TableCell align="right">Difference</TableCell></TableRow></TableHead>
        <TableBody>
          {[...lines, ...(r?.unassigned ?? [])].map((l) => (
            <TableRow key={`${l.accountCode}|${l.supplierCode ?? ''}`} sx={{ bgcolor: l.difference !== 0 ? 'action.selected' : undefined }}>
              <TableCell>{l.accountCode} {l.accountName}</TableCell>
              <TableCell>{l.supplierCode ? `${l.supplierCode} ${l.supplierName}` : l.supplierName}</TableCell>
              <TableCell align="right">{peso(l.records)}</TableCell><TableCell align="right">{peso(l.ledger)}</TableCell>
              <TableCell align="right" sx={{ color: l.difference !== 0 ? 'error.main' : undefined }}>{peso(l.difference)}</TableCell>
            </TableRow>
          ))}
          {r && lines.length + r.unassigned.length === 0 && <TableRow><TableCell colSpan={5}>No balances.</TableCell></TableRow>}
        </TableBody>
        {r && (
          <TableFooter><TableRow>
            <TableCell sx={{ fontWeight: 700 }}>Total</TableCell><TableCell />
            <TableCell align="right" sx={{ fontWeight: 700 }}>{peso(r.records)}</TableCell><TableCell align="right" sx={{ fontWeight: 700 }}>{peso(r.ledger)}</TableCell>
            <TableCell align="right" sx={{ fontWeight: 700 }}>{peso(r.difference)}</TableCell>
          </TableRow></TableFooter>
        )}
      </Table>
    </>
  )
}

function BankDialog({ code, onClose }: { code: string; onClose: () => void }) {
  const [b, setB] = useState({ bankName: '', branch: '', accountName: '', accountNumber: '', verification: '' })
  const [reason, setReason] = useState('')
  const save = useAction(() => api(`/api/v1/suppliers/${code}/bank-accounts`, { method: 'POST', body: { bank: b, reason } }),
    [['supplier', code], ['supplier-history', code], ['supplier-changes']])
  const set = (k: keyof typeof b) => (e: { target: { value: string } }) => setB({ ...b, [k]: e.target.value })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>New bank account — {code}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Bank" value={b.bankName} onChange={set('bankName')} required />
          <TextField label="Branch" value={b.branch} onChange={set('branch')} />
          <TextField label="Account name" value={b.accountName} onChange={set('accountName')} required />
          <TextField label="Account number" value={b.accountNumber} onChange={set('accountNumber')} required autoComplete="off" />
          <TextField label="How it was verified" value={b.verification} onChange={set('verification')} required multiline
            helperText="e.g. bank certificate seen; call-back to the contact already on file" />
          <TextField label="Reason / supporting document" value={reason} onChange={(e) => setReason(e.target.value)} required />
          <Alert severity="warning">Bank detail changes are a common fraud route: the approver should confirm them with the payee through a contact already on file.</Alert>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !reason.trim() || !b.verification.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}
