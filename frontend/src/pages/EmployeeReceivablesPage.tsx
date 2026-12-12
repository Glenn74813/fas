import {
  Alert,
  Box,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  MenuItem,
  Stack,
  Switch,
  Tab,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  Tabs,
  TextField,
  Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { api } from '../api/client'
import { HistoryButton, manilaTime, postedText } from '../app/DocumentHistory'
import type { AdvanceSchedule, CashAdvance, EmployeeDebtor, EmployeeLedger, Ref, Supplier, UnitNode } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, readableCode, today, useAction } from '../app/components'
import { PrintButton } from '../app/PrintDocument'
import { SupportingDocuments } from '../app/SupportingDocuments'
import { ACCOUNTS, AccountField } from '../app/AccountField'
import { useOfficeNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'
import { SignInField } from '../app/lookups'

/** Status of a cash advance as people say it. */
export function advanceLabel(a: Pick<CashAdvance, 'status' | 'daysOverdue' | 'liquidationPending'>): string {
  if (a.status === 'UNPAID') return 'voucher not yet paid'
  if (a.status === 'OUTSTANDING') return a.liquidationPending ? 'liquidation awaiting approval' : a.daysOverdue > 0 ? `${a.daysOverdue} days overdue` : 'outstanding'
  return a.status.toLowerCase()
}

export function EmployeeReceivablesPage() {
  const [params, setParams] = useSearchParams()
  const tabs = [{ id: 'advances', label: 'Cash advances' }, { id: 'employees', label: 'Employees' }, { id: 'schedule', label: 'Schedule' },
    { id: 'overdue', label: 'Overdue statements' }]
  const tab = tabs.some((t) => t.id === params.get('tab')) ? params.get('tab')! : 'advances'
  return (
    <>
      <PageHeader title="Employee receivables"
        subtitle="Cash advances to officers and employees: paid through a disbursement voucher, liquidated with supporting receipts and any cash refunded, after approval." />
      <Tabs value={tab} onChange={(_, v) => setParams({ tab: v })} sx={{ mb: 2 }}>
        {tabs.map((t) => <Tab key={t.id} value={t.id} label={t.label} />)}
      </Tabs>
      {tab === 'advances' && <Advances />}
      {tab === 'employees' && <Employees />}
      {tab === 'schedule' && <Schedule />}
      {tab === 'overdue' && <OverdueStatements />}
    </>
  )
}

function Advances() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['cash-advances'], queryFn: () => api<CashAdvance[]>('/api/v1/ar/cash-advances') })
  const [requesting, setRequesting] = useState(false)
  const [liquidating, setLiquidating] = useState<CashAdvance | null>(null)
  const [documents, setDocuments] = useState<CashAdvance | null>(null)
  return (
    <>
      <ErrorAlert error={list.error} />
      {can('ar:employee:manage') && <Button variant="contained" sx={{ mb: 1 }} onClick={() => setRequesting(true)}>New cash advance</Button>}
      <Table size="small" aria-label="Cash advances">
        <TableHead><TableRow><TableCell>No.</TableCell><TableCell>Employee</TableCell><TableCell>Purpose</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Unliquidated</TableCell><TableCell>Liquidate by</TableCell><TableCell>Status</TableCell><TableCell>Voucher approved on</TableCell><TableCell>Posted on</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((a) => (
            <TableRow key={a.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{a.caNo}</TableCell><TableCell>{a.employeeNo} · {a.employeeName}</TableCell><TableCell>{a.purpose}</TableCell>
              <TableCell align="right">{peso(a.amount)}</TableCell><TableCell align="right">{peso(a.unliquidated)}</TableCell><TableCell>{formatDate(a.liquidationDue)}</TableCell>
              <TableCell><Chip size="small" color={a.status === 'LIQUIDATED' ? 'success' : a.daysOverdue > 0 ? 'error' : a.status === 'CANCELLED' ? 'default' : 'warning'} label={advanceLabel(a)} /></TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{a.approvedAt ? `${manilaTime(a.approvedAt)}${a.dvNo ? ` · ${a.dvNo}` : ''}` : ''}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{postedText(a.journalNo, a.postedAt)}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                <HistoryButton types={['AR_CASH_ADVANCE', 'AR_LIQUIDATION']} refs={[a.id, a.caNo]} title={`Cash advance ${a.caNo}`} />
                {a.status === 'UNPAID' && <Button size="small" component={Link} to={`/payables?id=${a.dvId}`}>Voucher</Button>}
                {a.status === 'OUTSTANDING' && !a.liquidationPending && can('ar:employee:manage') && <Button size="small" onClick={() => setLiquidating(a)}>Liquidate…</Button>}
                {(a.status === 'LIQUIDATED' || a.liquidationPending || a.liquidated > 0) && <Button size="small" onClick={() => setDocuments(a)}>Liquidation documents</Button>}
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={10}>No cash advances.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {requesting && <AdvanceDialog onClose={() => setRequesting(false)} />}
      {liquidating && <LiquidationDialog advance={liquidating} onClose={() => setLiquidating(null)} />}
      {documents && <LiquidationDocumentsDialog advance={documents} onClose={() => setDocuments(null)} />}
    </>
  )
}

function AdvanceDialog({ onClose }: { onClose: () => void }) {
  const employees = useQuery({ queryKey: ['ar-employees'], queryFn: () => api<EmployeeDebtor[]>('/api/v1/ar/employees') })
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const [f, setF] = useState({ employeeId: '', fundCode: '', purpose: '', amount: '', liquidationDue: '' })
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const save = useAction(() => api('/api/v1/ar/cash-advances', { method: 'POST', body: f }), [['cash-advances']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>New cash advance</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField label="Employee" value={f.employeeId} onChange={set('employeeId')} required>
            {(employees.data ?? []).filter((e) => e.status === 'ACTIVE').map((e) => <MenuItem key={e.id} value={e.id} disabled={!e.payeeCode}>
              {e.employeeNo} · {e.name}{!e.payeeCode && ' (no payee record)'}</MenuItem>)}
          </PickField>
          <PickField label="Fund" value={f.fundCode} onChange={set('fundCode')} required>
            {(funds.data ?? []).map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}
          </PickField>
          <TextField label="Purpose" value={f.purpose} onChange={set('purpose')} required multiline />
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="Amount" value={f.amount} onChange={set('amount')} required sx={{ flex: 1 }} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
            <TextField type="date" label="Liquidate by" value={f.liquidationDue} onChange={set('liquidationDue')} required sx={{ flex: 1 }} slotProps={{ inputLabel: { shrink: true } }} />
          </Stack>
          <Alert severity="info">A disbursement voucher to the employee is submitted for approval; the advance is outstanding once its check is released.</Alert>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.employeeId || !f.fundCode || !f.amount || !f.liquidationDue}
          onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit</Button>
      </DialogActions>
    </Dialog>
  )
}

interface Line { accountCode: string; description: string; documentRef: string; amount: string }

/** Expenses plus refund, the amount the liquidation accounts for. */
export function liquidationTotal(lines: { amount: string }[], refund: string): number {
  return Math.round((lines.reduce((s, l) => s + (Number(l.amount) || 0), 0) + (Number(refund) || 0)) * 100) / 100
}

function LiquidationDialog({ advance, onClose }: { advance: CashAdvance; onClose: () => void }) {
  const [lines, setLines] = useState<Line[]>([{ accountCode: '', description: '', documentRef: '', amount: '' }])
  const [refund, setRefund] = useState('')
  const [refundReference, setRefundReference] = useState('')
  const [budgetAcknowledgement, setAck] = useState('')
  const total = liquidationTotal(lines, refund)
  const save = useAction(() => api(`/api/v1/ar/cash-advances/${advance.id}/liquidations`, { method: 'POST', body: {
    liquidationDate: today(), lines: lines.filter((l) => l.accountCode || l.amount), refundAmount: refund || '0', refundReference: refundReference || null,
    budgetAcknowledgement: budgetAcknowledgement || null } }), [['cash-advances']])
  const setLine = (i: number, k: keyof Line, v: string) => setLines(lines.map((l, j) => (j === i ? { ...l, [k]: v } : l)))
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Liquidate {advance.caNo} · {advance.employeeName}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Typography variant="body2" sx={{ mb: 2 }}>Unliquidated: {peso(advance.unliquidated)}. This liquidation accounts for {peso(total)}.</Typography>
        <Stack sx={{ gap: 1 }}>
          {lines.map((l, i) => (
            <Stack key={i} direction="row" sx={{ gap: 1 }}>
              <AccountField label="Expense account" value={l.accountCode} onChange={(code) => setLine(i, 'accountCode', code)} rule={ACCOUNTS.expense} width={260} />
              <TextField size="small" label="Description" value={l.description} onChange={(e) => setLine(i, 'description', e.target.value)} sx={{ flex: 1 }} />
              <TextField size="small" label="Receipt / invoice no." required value={l.documentRef} onChange={(e) => setLine(i, 'documentRef', e.target.value)} sx={{ width: 170 }} />
              <TextField size="small" label="Amount" value={l.amount} onChange={(e) => setLine(i, 'amount', e.target.value)} sx={{ width: 130 }} />
            </Stack>
          ))}
          <Button size="small" sx={{ alignSelf: 'flex-start' }} onClick={() => setLines([...lines, { accountCode: '', description: '', documentRef: '', amount: '' }])}>Add expense</Button>
          <Stack direction="row" sx={{ gap: 1 }}>
            <TextField size="small" label="Cash refunded" value={refund} onChange={(e) => setRefund(e.target.value)} sx={{ width: 150 }} />
            <TextField size="small" label="Refund receipt no." value={refundReference} onChange={(e) => setRefundReference(e.target.value)} sx={{ width: 200 }} />
          </Stack>
          <TextField size="small" label="Reason if an expense exceeds a soft-controlled budget" value={budgetAcknowledgement} onChange={(e) => setAck(e.target.value)} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || total <= 0 || total > advance.unliquidated
          || lines.some((l) => (l.accountCode || l.amount) && !l.documentRef.trim())} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>
          Submit for approval
        </Button>
      </DialogActions>
    </Dialog>
  )
}

function Employees() {
  const { can } = useSession()
  const officeName = useOfficeNames()
  const list = useQuery({ queryKey: ['ar-employees'], queryFn: () => api<EmployeeDebtor[]>('/api/v1/ar/employees') })
  const [editing, setEditing] = useState<EmployeeDebtor | 'new' | null>(null)
  const [ledger, setLedger] = useState<EmployeeDebtor | null>(null)
  const [bonds, setBonds] = useState<EmployeeDebtor | null>(null)
  return (
    <>
      <Alert severity="info" sx={{ mb: 2 }}>Employees are kept here until the HRIS employee master is connected. Each needs a payee record in the supplier master to receive a cash advance.</Alert>
      <ErrorAlert error={list.error} />
      {can('ar:employee:manage') && <Button variant="contained" sx={{ mb: 1 }} onClick={() => setEditing('new')}>New employee</Button>}
      <Table size="small" aria-label="Employees">
        <TableHead><TableRow><TableCell>Employee</TableCell><TableCell>Office</TableCell><TableCell>Position</TableCell><TableCell>Payee</TableCell><TableCell align="right">Unliquidated</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((e) => (
            <TableRow key={e.id}>
              <TableCell>{e.employeeNo} · {e.name}</TableCell><TableCell>{officeName(e.orgUnitCode)}</TableCell>
              <TableCell>{e.position}{e.employmentType && e.employmentType !== 'PLANTILLA' ? ` (${EMPLOYMENT[e.employmentType] ?? ''})` : ''}</TableCell><TableCell>{e.payeeCode ?? '—'}</TableCell>
              <TableCell align="right">{peso(e.unliquidated)}</TableCell><TableCell>{readableCode(e.status)}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                <Button size="small" onClick={() => setLedger(e)}>Ledger</Button>
                <Button size="small" onClick={() => setBonds(e)}>Bonds</Button>
                <PrintButton size="small" type="OFFICER_CLEARANCE" docRef={e.id} label="Clearance" title={`Clearance of ${e.name}`} />
                {can('ar:employee:manage') && <Button size="small" onClick={() => setEditing(e)}>Edit</Button>}
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={7}>No employees recorded.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {editing && <EmployeeDialog employee={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
      {ledger && <EmployeeLedgerDialog employee={ledger} onClose={() => setLedger(null)} />}
      {bonds && <BondsDialog employee={bonds} onClose={() => setBonds(null)} />}
    </>
  )
}

interface Bond { id: string; bondNo: string; issuer: string; amount: number; validFrom: string; validTo: string; status: string; cancelReason: string | null }

/** The employee's fidelity bonds as an accountable officer (PD 1445 s.101). */
function BondsDialog({ employee, onClose }: { employee: EmployeeDebtor; onClose: () => void }) {
  const { can } = useSession()
  const key = ['employee-bonds', employee.id]
  const list = useQuery({ queryKey: key, queryFn: () => api<Bond[]>(`/api/v1/ar/employees/${employee.id}/bonds`) })
  const empty = { bondNo: '', issuer: '', amount: '', validFrom: today(), validTo: '' }
  const [f, setF] = useState(empty)
  const [cancelling, setCancelling] = useState<Bond | null>(null)
  const add = useAction(() => api(`/api/v1/ar/employees/${employee.id}/bonds`, { method: 'POST', body: { ...f, amount: Number(f.amount) } }), [key])
  const cancel = useAction((reason: string) => api(`/api/v1/ar/bonds/${cancelling!.id}/cancel`, { method: 'POST', body: { reason } }), [key])
  const set = (k: keyof typeof empty) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const now = today()
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Fidelity bonds · {employee.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={list.error ?? add.error} />
        <Table size="small" aria-label="Fidelity bonds" sx={{ mb: 2 }}>
          <TableHead><TableRow><TableCell>Bond</TableCell><TableCell>Issued by</TableCell><TableCell align="right">Amount</TableCell><TableCell>Valid</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {(list.data ?? []).map((b) => (
              <TableRow key={b.id}>
                <TableCell>{b.bondNo}</TableCell><TableCell>{b.issuer}</TableCell><TableCell align="right">{peso(b.amount)}</TableCell>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(b.validFrom)} – {formatDate(b.validTo)}</TableCell>
                <TableCell>
                  <Chip size="small" color={b.status !== 'ACTIVE' ? 'default' : b.validTo < now ? 'error' : 'success'}
                    label={b.status !== 'ACTIVE' ? 'Cancelled' : b.validTo < now ? 'Lapsed' : 'In force'} />
                </TableCell>
                <TableCell align="right">{b.status === 'ACTIVE' && can('ar:employee:manage') && <Button size="small" color="error" onClick={() => setCancelling(b)}>Cancel</Button>}</TableCell>
              </TableRow>
            ))}
            {list.data?.length === 0 && <TableRow><TableCell colSpan={6}>No bond recorded.</TableCell></TableRow>}
          </TableBody>
        </Table>
        {can('ar:employee:manage') && (
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', alignItems: 'center' }}>
            <TextField label="Bond number" value={f.bondNo} onChange={set('bondNo')} sx={{ minWidth: 160 }} />
            <TextField label="Issued by" value={f.issuer} onChange={set('issuer')} sx={{ minWidth: 240, flex: 1 }} />
            <TextField label="Amount" type="number" value={f.amount} onChange={set('amount')} sx={{ maxWidth: 160 }} />
            <TextField type="date" label="From" value={f.validFrom} onChange={set('validFrom')} slotProps={{ inputLabel: { shrink: true } }} sx={{ maxWidth: 170 }} />
            <TextField type="date" label="Until" value={f.validTo} onChange={set('validTo')} slotProps={{ inputLabel: { shrink: true } }} sx={{ maxWidth: 170 }} />
            <Button variant="contained" disabled={add.isPending || !f.bondNo.trim() || !f.issuer.trim() || !(Number(f.amount) > 0) || !f.validTo}
              onClick={() => add.mutate(undefined, { onSuccess: () => setF(empty) })}>Add bond</Button>
          </Stack>
        )}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
      {cancelling && (
        <ReasonDialog open title={`Cancel bond ${cancelling.bondNo}`} confirmLabel="Cancel bond" danger busy={cancel.isPending} error={cancel.error}
          onClose={() => setCancelling(null)} onConfirm={(reason) => cancel.mutate(reason, { onSuccess: () => setCancelling(null) })} />
      )}
    </Dialog>
  )
}

interface LiquidationRow { id: string; caNo: string; liquidationDate: string; expenses: number; refundAmount: number; status: string }

/** The receipts and other documents supporting each liquidation of the advance. */
function LiquidationDocumentsDialog({ advance, onClose }: { advance: CashAdvance; onClose: () => void }) {
  const list = useQuery({ queryKey: ['liquidations', advance.id], queryFn: () => api<LiquidationRow[]>(`/api/v1/ar/cash-advances/${advance.id}/liquidations`) })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Liquidation documents · {advance.caNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={list.error} />
        {(list.data ?? []).map((l) => (
          <Box key={l.id} sx={{ mb: 3 }}>
            <Typography variant="subtitle2">Liquidation of {formatDate(l.liquidationDate)} · expenses {peso(l.expenses)}{l.refundAmount > 0 && ` · refund ${peso(l.refundAmount)}`} · {readableCode(l.status)}
              <PrintButton type="LIQUIDATION_REPORT" docRef={l.id} label="Print Liquidation Report" title={`Liquidation Report ${advance.caNo}`} size="small" /></Typography>
            <SupportingDocuments ownerType="LIQUIDATION" ownerRef={l.id} />
          </Box>
        ))}
        {list.data?.length === 0 && <Typography variant="body2">No liquidation yet.</Typography>}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

/** How an employee is engaged (the employee master's employment type). */
export const EMPLOYMENT: Record<string, string> = { PLANTILLA: 'Plantilla', CONTRACT_OF_SERVICE: 'Contract of service', JOB_ORDER: 'Job order' }

function EmployeeDialog({ employee, onClose }: { employee: EmployeeDebtor | null; onClose: () => void }) {
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units') })
  const suppliers = useQuery({ queryKey: ['suppliers', '', 'ACTIVE'], queryFn: () => api<Supplier[]>('/api/v1/suppliers?q=&status=ACTIVE') })
  const unitId = (units.data ?? []).find((u) => u.code === employee?.orgUnitCode)?.id ?? ''
  const payeeId = (suppliers.data ?? []).find((s) => s.code === employee?.payeeCode)?.id ?? ''
  const [f, setF] = useState<{ employeeNo: string; name: string; orgUnitId: string | null; position: string; email: string; payeeSupplierId: string | null; active: boolean;
    employmentType: string }>({
    employeeNo: employee?.employeeNo ?? '', name: employee?.name ?? '', orgUnitId: null, position: employee?.position ?? '', email: employee?.email ?? '',
    payeeSupplierId: null, active: employee ? employee.status === 'ACTIVE' : true, employmentType: employee?.employmentType ?? 'PLANTILLA' })
  // the FAS sign-in this employee uses, so they can see their own records (TOR 22.3.3); looked up by exact sign-in name only
  const [signIn, setSignIn] = useState<{ userId: string | null; displayName: string | null }>({ userId: employee?.userId ?? null, displayName: employee?.userName ?? null })
  const [upn, setUpn] = useState('')
  const [lookupError, setLookupError] = useState<unknown>(null)
  const findSignIn = async () => {
    setLookupError(null)
    try {
      setSignIn(await api<{ userId: string; displayName: string }>(`/api/v1/ar/employee-sign-in?upn=${encodeURIComponent(upn.trim())}`))
    } catch (e) {
      setLookupError(e)
    }
  }
  const body = { ...f, orgUnitId: f.orgUnitId ?? unitId, payeeSupplierId: (f.payeeSupplierId ?? payeeId) || null, userId: signIn.userId }
  const save = useAction(() => employee ? api(`/api/v1/ar/employees/${employee.id}`, { method: 'PUT', body }) : api('/api/v1/ar/employees', { method: 'POST', body }),
    [['ar-employees']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{employee ? `Edit ${employee.employeeNo}` : 'New employee'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Employee number" value={f.employeeNo} disabled={!!employee} onChange={(e) => setF({ ...f, employeeNo: e.target.value })} required />
          <TextField label="Name" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} required />
          <PickField label="Office" value={f.orgUnitId ?? unitId} onChange={(e) => setF({ ...f, orgUnitId: e.target.value })} required>
            {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
          </PickField>
          <TextField label="Position" value={f.position} onChange={(e) => setF({ ...f, position: e.target.value })} />
          <PickField label="Employment" value={f.employmentType} onChange={(e) => setF({ ...f, employmentType: e.target.value })}
            helperText="Contract-of-service and job-order workers sign a letter of undertaking for the property issued to them">
            {Object.entries(EMPLOYMENT).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
          </PickField>
          <TextField label="Email" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} />
          <PickField label="Payee record (supplier master)" value={f.payeeSupplierId ?? payeeId} onChange={(e) => setF({ ...f, payeeSupplierId: e.target.value })}>
            <MenuItem value="">None</MenuItem>
            {(suppliers.data ?? []).map((s) => <MenuItem key={s.id} value={s.id}>{s.code} {s.name}</MenuItem>)}
          </PickField>
          <ErrorAlert error={lookupError} />
          {signIn.userId ? (
            <Stack direction="row" sx={{ gap: 1, alignItems: 'center' }}>
              <Typography variant="body2">FAS sign-in: {signIn.displayName}</Typography>
              <Button size="small" onClick={() => setSignIn({ userId: null, displayName: null })}>Unlink</Button>
            </Stack>
          ) : (
            <Stack direction="row" sx={{ gap: 1 }}>
              <SignInField size="small" label="FAS sign-in" value={upn} onChange={(e) => setUpn(e.target.value)} sx={{ flex: 1 }}
                helperText="Lets the employee see their own property accountability" />
              <Button onClick={findSignIn} disabled={!upn.trim()}>Find</Button>
            </Stack>
          )}
          {employee && <FormControlLabel control={<Switch checked={f.active} onChange={(e) => setF({ ...f, active: e.target.checked })} />} label="Active" />}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.employeeNo.trim() || !f.name.trim() || !body.orgUnitId} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button>
      </DialogActions>
    </Dialog>
  )
}

function EmployeeLedgerDialog({ employee, onClose }: { employee: EmployeeDebtor; onClose: () => void }) {
  const l = useQuery({ queryKey: ['employee-ledger', employee.id], queryFn: () => api<EmployeeLedger>(`/api/v1/ar/employees/${employee.id}/ledger`) })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Receivable ledger · {employee.employeeNo} {employee.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={l.error} />
        <Table size="small" aria-label="Employee ledger">
          <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Entry</TableCell><TableCell>Reference</TableCell><TableCell align="right">Advanced</TableCell><TableCell align="right">Settled</TableCell><TableCell align="right">Balance</TableCell></TableRow></TableHead>
          <TableBody>
            {(l.data?.entries ?? []).map((e, i) => (
              <TableRow key={i}>
                <TableCell>{formatDate(e.date)}</TableCell><TableCell>{e.description}</TableCell><TableCell>{e.reference}</TableCell>
                <TableCell align="right">{e.debit ? peso(e.debit) : ''}</TableCell><TableCell align="right">{e.credit ? peso(e.credit) : ''}</TableCell><TableCell align="right">{peso(e.balance)}</TableCell>
              </TableRow>
            ))}
            {l.data?.entries.length === 0 && <TableRow><TableCell colSpan={6}>No advances paid yet.</TableCell></TableRow>}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

function Schedule() {
  const officeName = useOfficeNames()
  const [asOf, setAsOf] = useState(today())
  const s = useQuery({ queryKey: ['advance-schedule', asOf], queryFn: () => api<AdvanceSchedule>(`/api/v1/ar/cash-advances/schedule?asOf=${asOf}`) })
  return (
    <>
      <TextField type="date" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} sx={{ mb: 2 }} />
      <ErrorAlert error={s.error} />
      {s.data && (
        <>
          <Stack direction="row" sx={{ gap: 1, mb: 2 }}>
            <Chip label={`Unliquidated ${peso(s.data.totalUnliquidated)}`} color="primary" />
            <Chip label={`Past due ${peso(s.data.totalOverdue)}`} color={s.data.totalOverdue > 0 ? 'error' : 'default'} />
          </Stack>
          <Table size="small" aria-label="Schedule of cash advances">
            <TableHead><TableRow><TableCell>Employee</TableCell><TableCell>Office</TableCell><TableCell>No.</TableCell><TableCell>Granted</TableCell><TableCell>Liquidate by</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Liquidated</TableCell><TableCell align="right">Refunded</TableCell><TableCell align="right">Unliquidated</TableCell><TableCell align="right">Days overdue</TableCell></TableRow></TableHead>
            <TableBody>
              {s.data.rows.map((r) => (
                <TableRow key={r.caNo}>
                  <TableCell>{r.employeeNo} · {r.employeeName}</TableCell><TableCell>{officeName(r.orgUnitCode)}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{r.caNo}</TableCell>
                  <TableCell>{formatDate(r.caDate)}</TableCell><TableCell>{formatDate(r.liquidationDue)}</TableCell><TableCell align="right">{peso(r.amount)}</TableCell>
                  <TableCell align="right">{peso(r.liquidated)}</TableCell><TableCell align="right">{peso(r.refunded)}</TableCell><TableCell align="right">{peso(r.unliquidated)}</TableCell>
                  <TableCell align="right">{r.daysOverdue || ''}</TableCell>
                </TableRow>
              ))}
              {s.data.rows.length === 0 && <TableRow><TableCell colSpan={10}>No unliquidated cash advances.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}

type ScheduleRow = AdvanceSchedule['rows'][number]

/** One employee's account statement of overdue cash advances (GET /ar/cash-advances/overdue-statements). */
interface OverdueStatement {
  employeeNo: string
  employeeName: string
  orgUnitCode: string
  position: string | null
  advances: ScheduleRow[]
  totalUnliquidated: number
  maxDaysOverdue: number
}

/**
 * Account statements of employees whose cash advances are past their liquidation date (TOR 16.2(a)), one per employee,
 * printable to hand to the employee or their office.
 */
function OverdueStatements() {
  const officeName = useOfficeNames()
  const [asOf, setAsOf] = useState(today())
  const [office, setOffice] = useState('')
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units') })
  const s = useQuery({ queryKey: ['overdue-statements', asOf, office], queryFn: () =>
    api<OverdueStatement[]>(`/api/v1/ar/cash-advances/overdue-statements?asOf=${asOf}${office ? `&office=${encodeURIComponent(office)}` : ''}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center', displayPrint: 'none' }}>
        <TextField type="date" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <PickField label="Office" value={office} onChange={(e) => setOffice(e.target.value)} sx={{ minWidth: 220 }}>
          <MenuItem value="">All offices</MenuItem>
          {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.code}>{u.code} {u.name}</MenuItem>)}
        </PickField>
        {!!s.data?.length && <PrintButton type="EMPLOYEE_ADVANCE_STATEMENT" docRef={`batch@${asOf}`} params={office ? { office } : {}} label={`Print all (${s.data.length})`} title="Statements of overdue cash advances" />}
      </Stack>
      <ErrorAlert error={s.error ?? units.error} />
      {s.data?.length === 0 && <Alert severity="success">No employee has an overdue cash advance as of {formatDate(asOf)}.</Alert>}
      {(s.data ?? []).map((st) => (
        <Stack key={st.employeeNo} sx={{ mb: 4, breakInside: 'avoid', pageBreakAfter: 'always' }} aria-label={`Statement of ${st.employeeName}`}>
          <Stack direction="row" sx={{ alignItems: 'center', gap: 2 }}>
            <Typography variant="subtitle1">Statement of overdue cash advances as of {formatDate(asOf)}</Typography>
            <PrintButton size="small" type="EMPLOYEE_ADVANCE_STATEMENT" docRef={`${st.employeeNo}@${asOf}`} label="Print" title={`Overdue cash advances of ${st.employeeName}`} />
          </Stack>
          <Typography variant="body2" sx={{ mb: 1 }}>
            {st.employeeNo} · {st.employeeName}{st.position ? `, ${st.position}` : ''} · {officeName(st.orgUnitCode)}
          </Typography>
          <Table size="small" aria-label={`Overdue cash advances of ${st.employeeName}`}>
            <TableHead><TableRow><TableCell>No.</TableCell><TableCell>Granted</TableCell><TableCell>Liquidate by</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Liquidated</TableCell><TableCell align="right">Refunded</TableCell><TableCell align="right">Unliquidated</TableCell><TableCell align="right">Days overdue</TableCell></TableRow></TableHead>
            <TableBody>
              {st.advances.map((r) => (
                <TableRow key={r.caNo}>
                  <TableCell sx={{ fontFamily: 'monospace' }}>{r.caNo}</TableCell><TableCell>{formatDate(r.caDate)}</TableCell><TableCell>{formatDate(r.liquidationDue)}</TableCell>
                  <TableCell align="right">{peso(r.amount)}</TableCell><TableCell align="right">{peso(r.liquidated)}</TableCell><TableCell align="right">{peso(r.refunded)}</TableCell>
                  <TableCell align="right">{peso(r.unliquidated)}</TableCell><TableCell align="right">{r.daysOverdue}</TableCell>
                </TableRow>
              ))}
              <TableRow>
                <TableCell colSpan={6}><strong>Total unliquidated</strong> (oldest {st.maxDaysOverdue} days past due)</TableCell>
                <TableCell align="right"><strong>{peso(st.totalUnliquidated)}</strong></TableCell><TableCell />
              </TableRow>
            </TableBody>
          </Table>
        </Stack>
      ))}
    </>
  )
}
