import {
  Alert,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  MenuItem,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { Supplier, SupplierChange, SupplierDetails } from '../api/types'
import { ErrorAlert, MaskedNumber, PageHeader, ReasonDialog, formatDateTime, useAction } from '../app/components'
import { AccountField } from '../app/AccountField'
import { PrintButton } from '../app/PrintDocument'
import { useSession } from '../app/session'

const TYPES = ['INDIVIDUAL', 'SOLE_PROPRIETOR', 'PARTNERSHIP', 'CORPORATION', 'COOPERATIVE', 'GOVERNMENT', 'FOREIGN', 'OTHER']
const STATUS_COLOR: Record<string, 'success' | 'warning' | 'error' | 'default'> = { ACTIVE: 'success', ON_HOLD: 'warning', BLOCKED: 'error', INACTIVE: 'default' }
const STATUS_LABEL: Record<string, string> = { ACTIVE: 'Active', ON_HOLD: 'On hold', BLOCKED: 'Blocked', INACTIVE: 'Inactive' }
/** The status change a dialog asks for, as the button that opened it says it. */
const STATUS_ACTION: Record<string, string> = { ACTIVE: 'Reactivate', ON_HOLD: 'Put on hold', BLOCKED: 'Block', INACTIVE: 'Deactivate' }
const VAT_LABEL: Record<string, string> = { VAT: 'VAT-registered', NON_VAT: 'Non-VAT', EXEMPT: 'VAT-exempt' }
const CHANGE_KIND: Record<string, string> = { CREATE: 'new supplier', DETAILS: 'details', BANK_ACCOUNT: 'bank account', STATUS: 'status' }
const CHANGE_STATUS: Record<string, string> = { PENDING_APPROVAL: 'awaiting approval', APPLIED: 'applied', REJECTED: 'rejected', WITHDRAWN: 'withdrawn' }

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

export function SuppliersPage() {
  const { can } = useSession()
  const [q, setQ] = useState('')
  const [status, setStatus] = useState('')
  const list = useQuery({ queryKey: ['suppliers', q, status], queryFn: () => api<Supplier[]>(`/api/v1/suppliers?q=${encodeURIComponent(q)}&status=${status}`) })
  const pending = useQuery({ queryKey: ['supplier-changes'], queryFn: () => api<SupplierChange[]>('/api/v1/suppliers/changes') })
  const [creating, setCreating] = useState(false)
  const [open, setOpen] = useState<string | null>(null)
  return (
    <>
      <PageHeader title="Suppliers"
        subtitle="Supplier master shared by procurement, payables and property. New suppliers and every change (details, bank accounts, status) take effect after approval by someone else."
        actions={<>
          <PrintButton type="SUPPLIER_MASTER_LIST" docRef="today" params={status ? { status } : {}} label="Print master list" title="Supplier Master List" />
          {can('sup:supplier:manage') && <Button variant="contained" onClick={() => setCreating(true)}>New supplier</Button>}
        </>} />
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        <TextField label="Name, code or TIN" value={q} onChange={(e) => setQ(e.target.value)} sx={{ flex: 1 }} />
        <TextField select label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">Any</MenuItem>
          {Object.keys(STATUS_COLOR).map((s) => <MenuItem key={s} value={s}>{supplierStatusLabel(s)}</MenuItem>)}
        </TextField>
      </Stack>
      {(pending.data?.length ?? 0) > 0 && <Alert severity="info" sx={{ mb: 2 }}>{pending.data!.length} supplier change(s) awaiting approval (see Approvals).</Alert>}
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Suppliers">
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Name</TableCell><TableCell>TIN</TableCell><TableCell>Type</TableCell><TableCell>VAT</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((s) => (
            <TableRow key={s.id} hover sx={{ cursor: 'pointer' }} onClick={() => setOpen(s.code)}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{s.code}</TableCell>
              <TableCell>{s.name}{s.tradeName && <Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{s.tradeName}</Typography>}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{formatTin(s.tin)}</TableCell>
              <TableCell>{s.supplierType?.replace('_', ' ').toLowerCase()}</TableCell><TableCell>{s.vatStatus && (VAT_LABEL[s.vatStatus] ?? s.vatStatus.toLowerCase())}</TableCell>
              <TableCell>
                <Chip size="small" color={STATUS_COLOR[s.status]} label={supplierStatusLabel(s.status)} />
                {s.changePending && <Chip size="small" sx={{ ml: 1 }} variant="outlined" label="change pending" />}
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={6}>No suppliers match. Bulk loading is under Imports (Suppliers).</TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <DetailsDialog onClose={() => setCreating(false)} />}
      {open && <SupplierDialog code={open} onClose={() => setOpen(null)} />}
    </>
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
  const set = (k: keyof SupplierDetails) => (e: { target: { value: string } }) => setD({ ...d, [k]: e.target.value })
  const save = useAction(() => supplier
    ? api(`/api/v1/suppliers/${supplier.code}/details`, { method: 'POST', body: { details: d, reason } })
    : api('/api/v1/suppliers', { method: 'POST', body: { code, details: d, reason } }), [['suppliers'], ['supplier-changes'], ['supplier', supplier?.code]])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{supplier ? `Change ${supplier.code}` : 'New supplier'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Code" value={code} onChange={(e) => setCode(e.target.value)} disabled={!!supplier} required />
          <TextField label="Registered name" value={d.name ?? ''} onChange={set('name')} required />
          <TextField label="Trade name" value={d.tradeName ?? ''} onChange={set('tradeName')} />
          <TextField select label="Type" value={d.supplierType ?? ''} onChange={set('supplierType')}>
            {TYPES.map((t) => <MenuItem key={t} value={t}>{t.replace('_', ' ').toLowerCase()}</MenuItem>)}
          </TextField>
          <TextField label="TIN and branch code" value={d.tin ?? ''} onChange={set('tin')} helperText="e.g. 123-456-789-00000; required unless foreign" />
          <TextField select label="VAT status" value={d.vatStatus ?? ''} onChange={set('vatStatus')}>
            <MenuItem value="VAT">VAT-registered</MenuItem><MenuItem value="NON_VAT">Non-VAT</MenuItem><MenuItem value="EXEMPT">Exempt</MenuItem>
          </TextField>
          <TextField label="Address" value={d.address ?? ''} onChange={set('address')} multiline required />
          <TextField label="Contact person" value={d.contactPerson ?? ''} onChange={set('contactPerson')} required />
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="Email" value={d.email ?? ''} onChange={set('email')} sx={{ flex: 1 }} required />
            <TextField label="Phone" value={d.phone ?? ''} onChange={set('phone')} sx={{ flex: 1 }} />
            <TextField label="Fax" value={d.fax ?? ''} onChange={set('fax')} sx={{ flex: 1 }} />
          </Stack>
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="Payment terms (days)" value={d.paymentTermsDays ?? ''} onChange={(e) => setD({ ...d, paymentTermsDays: e.target.value === '' ? null : Number(e.target.value) })}
              slotProps={{ htmlInput: { inputMode: 'numeric' } }} required sx={{ flex: 1 }} />
            <TextField select label="Account group" value={d.accountGroup ?? ''} onChange={set('accountGroup')} sx={{ flex: 1 }}>
              <MenuItem value="REGULAR">Regular</MenuItem><MenuItem value="ONE_TIME">One-time</MenuItem>
            </TextField>
          </Stack>
          <AccountField label="Reconciliation (control) account" value={d.reconciliationAccount ?? ''} onChange={(code) => setD({ ...d, reconciliationAccount: code || null })}
            rule={{ types: ['LIABILITY'], control: 'ONLY' }} size="medium" width="100%" />
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="Tax category" value={d.taxCategory ?? ''} onChange={set('taxCategory')} sx={{ flex: 1 }} />
            <TextField label="PhilGEPS registration no." value={d.philgepsNo ?? ''} onChange={set('philgepsNo')} sx={{ flex: 1 }} />
          </Stack>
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

function SupplierDialog({ code, onClose }: { code: string; onClose: () => void }) {
  const { can } = useSession()
  const s = useQuery({ queryKey: ['supplier', code], queryFn: () => api<Supplier>(`/api/v1/suppliers/${code}`) })
  const history = useQuery({ queryKey: ['supplier-history', code], queryFn: () => api<SupplierChange[]>(`/api/v1/suppliers/${code}/changes`) })
  const [editing, setEditing] = useState(false)
  const [bank, setBank] = useState(false)
  const [status, setStatus] = useState<string | null>(null)
  const [retire, setRetire] = useState<string | null>(null)
  const keys = [['supplier', code], ['suppliers'], ['supplier-history', code], ['supplier-changes']]
  const changeStatus = useAction((reason: string) => api(`/api/v1/suppliers/${code}/status`, { method: 'POST', body: { status, reason } }), keys)
  const retireBank = useAction((reason: string) => api(`/api/v1/suppliers/${code}/bank-accounts`, { method: 'POST', body: { bank: { deactivateId: retire }, reason } }), keys)
  const manage = can('sup:supplier:manage') && s.data && !s.data.changePending
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{s.data ? `${s.data.code} — ${s.data.name}` : code}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={s.error} />
        {s.data && (
          <>
            <Stack direction="row" sx={{ gap: 3, mb: 2, flexWrap: 'wrap' }}>
              <Typography variant="body2">TIN {formatTin(s.data.tin)}</Typography>
              <Typography variant="body2">{s.data.vatStatus && (VAT_LABEL[s.data.vatStatus] ?? s.data.vatStatus.toLowerCase())}</Typography>
              <Typography variant="body2">{s.data.address}</Typography>
              <Typography variant="body2">{s.data.contactPerson} · {s.data.email} {s.data.phone} {s.data.fax && `fax ${s.data.fax}`}</Typography>
              <Typography variant="body2">{s.data.accountGroup === 'ONE_TIME' ? 'One-time' : 'Regular'} · terms {s.data.paymentTermsDays} days{s.data.taxCategory && ` · tax ${s.data.taxCategory}`}{s.data.reconciliationAccount && ` · GL ${s.data.reconciliationAccount}`}</Typography>
              <Chip size="small" color={STATUS_COLOR[s.data.status]} label={supplierStatusLabel(s.data.status)} />
              {s.data.statusReason && <Typography variant="body2" color="text.secondary">{s.data.statusReason}</Typography>}
            </Stack>
            {s.data.changePending && <Alert severity="info" sx={{ mb: 2 }}>A change is awaiting approval; further changes wait until it is decided.</Alert>}
            <Typography variant="subtitle2">Bank accounts</Typography>
            <Table size="small" sx={{ mb: 2 }}>
              <TableHead><TableRow><TableCell>Bank</TableCell><TableCell>Branch</TableCell><TableCell>Account name</TableCell><TableCell>Number</TableCell><TableCell /></TableRow></TableHead>
              <TableBody>
                {s.data.bankAccounts.map((b) => (
                  <TableRow key={b.id} sx={{ opacity: b.active ? 1 : 0.5 }}>
                    <TableCell>{b.bankName}</TableCell><TableCell>{b.branch}</TableCell><TableCell>{b.accountName}</TableCell>
                    <TableCell><MaskedNumber masked={b.accountNumberMasked} label={`account number at ${b.bankName}`}
                      revealUrl={`/api/v1/suppliers/${encodeURIComponent(s.data.code)}/bank-accounts/${b.id}/reveal`} permission="sup:bank:unmask" /></TableCell>
                    <TableCell align="right">{b.active ? (manage && <Button size="small" onClick={() => setRetire(b.id)}>Retire</Button>) : 'retired'}</TableCell>
                  </TableRow>
                ))}
                {s.data.bankAccounts.length === 0 && <TableRow><TableCell colSpan={5}>None.</TableCell></TableRow>}
              </TableBody>
            </Table>
            <Typography variant="subtitle2">Change history</Typography>
            <Table size="small">
              <TableBody>
                {(history.data ?? []).map((c) => (
                  <TableRow key={c.id}>
                    <TableCell>{formatDateTime(c.requestedAt)}</TableCell><TableCell>{CHANGE_KIND[c.kind] ?? c.kind.replace(/_/g, ' ').toLowerCase()}</TableCell>
                    <TableCell>{c.reason}</TableCell><TableCell>{CHANGE_STATUS[c.status] ?? c.status.replace(/_/g, ' ').toLowerCase()}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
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
      {status && (
        <ReasonDialog open title={`${STATUS_ACTION[status] ?? supplierStatusLabel(status)} supplier ${code}`} confirmLabel="Submit for approval" danger={status === 'BLOCKED'}
          busy={changeStatus.isPending} error={changeStatus.error}
          onConfirm={(r) => changeStatus.mutate(r, { onSuccess: () => setStatus(null) })} onClose={() => setStatus(null)} />
      )}
      {retire && (
        <ReasonDialog open title="Retire bank account" confirmLabel="Submit for approval" busy={retireBank.isPending} error={retireBank.error}
          onConfirm={(r) => retireBank.mutate(r, { onSuccess: () => setRetire(null) })} onClose={() => setRetire(null)} />
      )}
    </Dialog>
  )
}

function BankDialog({ code, onClose }: { code: string; onClose: () => void }) {
  const [b, setB] = useState({ bankName: '', branch: '', accountName: '', accountNumber: '' })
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
          <TextField label="Reason / supporting document" value={reason} onChange={(e) => setReason(e.target.value)} required />
          <Alert severity="warning">Bank detail changes are a common fraud route: the approver should confirm them with the supplier through a known contact.</Alert>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}
