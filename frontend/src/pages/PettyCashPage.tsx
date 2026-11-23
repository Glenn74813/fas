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
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { api } from '../api/client'
import type { PettyCashFund, PettyCashVoucher, Ref, Supplier, UnitNode } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, readableCode, today, useAction } from '../app/components'
import { CoaReports, PrintButton } from '../app/PrintDocument'
import { ACCOUNTS, AccountField } from '../app/AccountField'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { CashDisbursementReports } from './TreasuryReports'

const STATUS_COLOR: Record<string, 'default' | 'info' | 'success' | 'warning'> = {
  ISSUED: 'info', REPLENISHMENT_PENDING: 'warning', REPLENISHED: 'success', CANCELLED: 'default',
}

export function PettyCashPage() {
  const { can } = useSession()
  const funds = useQuery({ queryKey: ['petty-cash-funds'], queryFn: () => api<PettyCashFund[]>('/api/v1/cash/petty-cash/funds') })
  const [open, setOpen] = useState<PettyCashFund | null>(null)
  const [creating, setCreating] = useState(false)
  return (
    <>
      <PageHeader title="Petty cash"
        subtitle="Imprest funds. The custodian pays small expenses with numbered petty cash vouchers; replenishment submits one disbursement voucher for them, which restores the fund when its check is released."
        actions={can('cash:pcf:manage') && <Button variant="contained" onClick={() => setCreating(true)}>New fund</Button>} />
      <ErrorAlert error={funds.error} />
      <CoaReports reports={[{ type: 'PAID_PETTY_CASH_VOUCHERS', label: 'Report of Paid Petty Cash Vouchers (RPPCV)', dates: 'period',
        choose: { label: 'Petty cash fund', param: 'fund', options: (funds.data ?? []).map((f) => ({ value: f.code, label: `${f.code} · ${f.name}` })) } }]} />
      <Table size="small" aria-label="Petty cash funds">
        <TableHead><TableRow><TableCell>Fund</TableCell><TableCell>Office</TableCell><TableCell>Custodian</TableCell><TableCell align="right">Imprest</TableCell><TableCell align="right">Not yet replenished</TableCell><TableCell align="right">Cash on hand</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(funds.data ?? []).map((f) => (
            <TableRow key={f.id} hover sx={{ cursor: 'pointer' }} onClick={() => setOpen(f)}>
              <TableCell>{f.code} · {f.name} <Chip size="small" label={f.fundCode} sx={{ ml: 1 }} /></TableCell><TableCell>{f.orgUnitCode}</TableCell>
              <TableCell>{f.custodian}{f.mine && <Chip size="small" color="primary" label="you" sx={{ ml: 1 }} />}</TableCell>
              <TableCell align="right">{peso(f.imprestAmount)}</TableCell><TableCell align="right">{peso(f.unreplenished)}</TableCell>
              <TableCell align="right" sx={{ fontWeight: 600 }}>{peso(f.balance)}</TableCell><TableCell align="right"><Button size="small">Open</Button></TableCell>
            </TableRow>
          ))}
          {funds.data?.length === 0 && <TableRow><TableCell colSpan={7}>No petty cash funds.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {open && <FundDialog fund={open} onClose={() => setOpen(null)} />}
      {can('cash:report:read') && <CashDisbursementReports />}
      {creating && <NewFundDialog onClose={() => setCreating(false)} />}
    </>
  )
}

function FundDialog({ fund, onClose }: { fund: PettyCashFund; onClose: () => void }) {
  const list = useQuery({ queryKey: ['pcvs', fund.id], queryFn: () => api<PettyCashVoucher[]>(`/api/v1/cash/petty-cash/funds/${fund.id}/vouchers`) })
  const funds = useQuery({ queryKey: ['petty-cash-funds'], queryFn: () => api<PettyCashFund[]>('/api/v1/cash/petty-cash/funds') })
  const current = (funds.data ?? []).find((f) => f.id === fund.id) ?? fund
  const [issuing, setIssuing] = useState(false)
  const [cancelling, setCancelling] = useState<PettyCashVoucher | null>(null)
  const [dv, setDv] = useState<string | null>(null)
  const keys = [['pcvs', fund.id], ['petty-cash-funds']]
  const replenish = useAction(() => api<{ dvId: string }>(`/api/v1/cash/petty-cash/funds/${fund.id}/replenish`, { method: 'POST', body: {} }), keys)
  const cancel = useAction((reason: string) => api(`/api/v1/cash/petty-cash/vouchers/${cancelling!.id}/cancel`, { method: 'POST', body: { reason } }), keys)
  const waiting = (list.data ?? []).filter((v) => v.status === 'ISSUED')
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{current.code} · {current.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={list.error ?? replenish.error} />
        <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>
          <Chip label={`Imprest ${peso(current.imprestAmount)}`} />
          <Chip label={`Not yet replenished ${peso(current.unreplenished)}`} />
          <Chip color="primary" label={`Cash on hand ${peso(current.balance)}`} />
          <Chip variant="outlined" label={`GL ${current.glAccountCode}`} />
        </Stack>
        {dv && <Alert severity="success" sx={{ mb: 2 }}>Replenishment voucher submitted for approval. <Link to={`/payables?id=${dv}`}>Open it</Link></Alert>}
        <Table size="small" aria-label="Petty cash vouchers">
          <TableHead><TableRow><TableCell>PCV</TableCell><TableCell>Date</TableCell><TableCell>Payee</TableCell><TableCell>Purpose</TableCell><TableCell>Account</TableCell><TableCell align="right">Amount</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {(list.data ?? []).map((v) => (
              <TableRow key={v.id}>
                <TableCell sx={{ fontFamily: 'monospace' }}>{v.pcvNo}</TableCell><TableCell>{formatDate(v.pcvDate)}</TableCell><TableCell>{v.payee}</TableCell>
                <TableCell>{v.purpose}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{v.accountCode}</TableCell><TableCell align="right">{peso(v.amount)}</TableCell>
                <TableCell><Chip size="small" color={STATUS_COLOR[v.status] ?? 'default'} label={readableCode(v.status)} /></TableCell>
                <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                  <PrintButton type="PETTY_CASH_VOUCHER" docRef={v.id} label="Print" title={`Petty Cash Voucher ${v.pcvNo}`} size="small" />
                  {v.status === 'ISSUED' && current.mine && <Button size="small" color="error" onClick={() => setCancelling(v)}>Cancel</Button>}
                </TableCell>
              </TableRow>
            ))}
            {list.data?.length === 0 && <TableRow><TableCell colSpan={8}>No vouchers yet.</TableCell></TableRow>}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions>
        {current.mine && <Button onClick={() => setIssuing(true)}>New petty cash voucher</Button>}
        {current.mine && <Button variant="contained" disabled={replenish.isPending || waiting.length === 0}
          onClick={() => replenish.mutate(undefined, { onSuccess: (r) => setDv(r.dvId) })}>Replenish ({waiting.length})</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {issuing && <PcvDialog fund={current} onClose={() => setIssuing(false)} />}
      {cancelling && (
        <ReasonDialog open title={`Cancel ${cancelling.pcvNo}`} confirmLabel="Cancel voucher" danger busy={cancel.isPending} error={cancel.error}
          onConfirm={(r) => cancel.mutate(r, { onSuccess: () => setCancelling(null) })} onClose={() => setCancelling(null)} />
      )}
    </Dialog>
  )
}

function PcvDialog({ fund, onClose }: { fund: PettyCashFund; onClose: () => void }) {
  const [f, setF] = useState({ pcvDate: today(), payee: '', purpose: '', accountCode: '', amount: '' })
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const issue = useAction(() => api(`/api/v1/cash/petty-cash/funds/${fund.id}/vouchers`, { method: 'POST', body: f }), [['pcvs', fund.id], ['petty-cash-funds']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>New petty cash voucher</DialogTitle>
      <DialogContent>
        <ErrorAlert error={issue.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField type="date" label="Date" value={f.pcvDate} onChange={set('pcvDate')} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Paid to" value={f.payee} onChange={set('payee')} required />
          <TextField label="Purpose" value={f.purpose} onChange={set('purpose')} required multiline />
          <Stack direction="row" sx={{ gap: 2 }}>
            <AccountField label="Account charged" value={f.accountCode} onChange={(code) => setF({ ...f, accountCode: code })} rule={ACCOUNTS.charge} size="medium" width="100%" required />
            <TextField label="Amount" value={f.amount} onChange={set('amount')} required slotProps={{ htmlInput: { inputMode: 'decimal' } }} sx={{ flex: 1 }}
              helperText={`Cash on hand ${peso(fund.balance)}`} />
          </Stack>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={issue.isPending || !f.payee.trim() || !f.amount} onClick={() => issue.mutate(undefined, { onSuccess: onClose })}>Issue</Button>
      </DialogActions>
    </Dialog>
  )
}

function NewFundDialog({ onClose }: { onClose: () => void }) {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units') })
  const users = useQuery({ queryKey: ['custodians'], queryFn: () => api<{ userId: string; displayName: string }[]>('/api/v1/cash/petty-cash/custodians') })
  const suppliers = useQuery({ queryKey: ['suppliers', '', 'ACTIVE'], queryFn: () => api<Supplier[]>('/api/v1/suppliers?q=&status=ACTIVE') })
  const [f, setF] = useState({ code: '', name: '', fundCode: '', orgUnitId: '', custodianUserId: '', payeeSupplierId: '', glAccountCode: '', imprestAmount: '' })
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const save = useAction(() => api('/api/v1/cash/petty-cash/funds', { method: 'POST', body: f }), [['petty-cash-funds']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>New petty cash fund</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          {users.data?.length === 0 && <Alert severity="warning">Nobody holds the Petty Cash Custodian role yet; request it under Users and access first.</Alert>}
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="Code" value={f.code} onChange={set('code')} required sx={{ flex: 1 }} />
            <TextField label="Name" value={f.name} onChange={set('name')} sx={{ flex: 2 }} />
          </Stack>
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField select label="Fund" value={f.fundCode} onChange={set('fundCode')} required sx={{ flex: 1 }}>
              {(funds.data ?? []).map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}
            </TextField>
            <TextField select label="Office" value={f.orgUnitId} onChange={set('orgUnitId')} required sx={{ flex: 1 }}>
              {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
            </TextField>
          </Stack>
          <TextField select label="Custodian" value={f.custodianUserId} onChange={set('custodianUserId')} required>
            {(users.data ?? []).map((u) => <MenuItem key={u.userId} value={u.userId}>{u.displayName}</MenuItem>)}
          </TextField>
          <TextField select label="Custodian as payee (supplier master)" value={f.payeeSupplierId} onChange={set('payeeSupplierId')} required>
            {(suppliers.data ?? []).map((s) => <MenuItem key={s.id} value={s.id}>{s.code} {s.name}</MenuItem>)}
          </TextField>
          <AccountField label="Petty cash GL account" value={f.glAccountCode} onChange={(code) => setF({ ...f, glAccountCode: code })} rule={ACCOUNTS.asset} size="medium" width="100%" required />
          <TextField label="Imprest amount" value={f.imprestAmount} onChange={set('imprestAmount')} required slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
          <Alert severity="info">Fund the imprest with an ordinary disbursement voucher charged to the petty cash GL account.</Alert>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.code.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Create</Button>
      </DialogActions>
    </Dialog>
  )
}
