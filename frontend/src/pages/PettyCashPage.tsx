import { useOfficeUnits } from '../app/offices'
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
  Tab,
  Tabs,
  TextField,
  ToggleButton,
  ToggleButtonGroup,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { SupportingDocuments } from '../app/SupportingDocuments'
import { api } from '../api/client'
import type { PettyCashFund, PettyCashVoucher, Ref, Supplier } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, readableCode, today, useAction } from '../app/components'
import { CoaReports, PrintButton } from '../app/PrintDocument'
import { ACCOUNTS, AccountField, useAccountNames } from '../app/AccountField'
import { useFundNames, useOfficeNames } from '../app/names'
import { useSession } from '../app/session'
import { HistoryButton, manilaTime, postedText } from '../app/DocumentHistory'
import { peso } from './JournalsPage'
import { CashDisbursementReports } from './TreasuryReports'
import { PickField } from '../app/PickField'
import {
  BalancePanel, KIND_LABEL, LiquidateDialog, MatchingPanel, PcvLookup, PcvMatchDialog, ReceiptLines, ReplenishDialog, ReplenishmentsPanel,
  blankReceipt, receiptsBody, receiptsTotal, type ReceiptLine,
} from './PettyCashMatching'

const STATUS_COLOR: Record<string, 'default' | 'info' | 'success' | 'warning'> = {
  ISSUED: 'info', REPLENISHMENT_PENDING: 'warning', REPLENISHED: 'success', CANCELLED: 'default',
}

export function PettyCashPage() {
  const { can } = useSession()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const funds = useQuery({ queryKey: ['petty-cash-funds'], queryFn: () => api<PettyCashFund[]>('/api/v1/cash/petty-cash/funds') })
  const [open, setOpen] = useState<PettyCashFund | null>(null)
  const [creating, setCreating] = useState(false)
  return (
    <>
      <PageHeader title="Petty cash"
        subtitle="Imprest funds. The custodian pays small expenses with numbered petty cash vouchers, against receipts or as cash advances liquidated later; each receipt is matched to its PCV number. Replenishment submits one disbursement voucher for the matched vouchers, which restores the fund when its check is released."
        actions={can('cash:pcf:manage') && <Button variant="contained" onClick={() => setCreating(true)}>New fund</Button>} />
      <ErrorAlert error={funds.error} />
      <CoaReports reports={[{ type: 'PAID_PETTY_CASH_VOUCHERS', label: 'Report of Paid Petty Cash Vouchers (RPPCV)', dates: 'period',
        choose: { label: 'Petty cash fund', param: 'fund', options: (funds.data ?? []).map((f) => ({ value: f.code, label: `${f.code} · ${f.name}` })) } }]} />
      <PcvLookup />
      <Table size="small" aria-label="Petty cash funds">
        <TableHead><TableRow><TableCell>Fund</TableCell><TableCell>Office</TableCell><TableCell>Custodian</TableCell><TableCell align="right">Imprest</TableCell><TableCell align="right">Advances to liquidate</TableCell><TableCell align="right">Not yet replenished</TableCell><TableCell align="right">Cash on hand</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(funds.data ?? []).map((f) => (
            <TableRow key={f.id} hover sx={{ cursor: 'pointer' }} onClick={() => setOpen(f)}>
              <TableCell>{f.code} · {f.name} <Chip size="small" label={fundName(f.fundCode)} sx={{ ml: 1 }} /></TableCell><TableCell>{officeName(f.orgUnitCode)}</TableCell>
              <TableCell>{f.custodian}{f.mine && <Chip size="small" color="primary" label="you" sx={{ ml: 1 }} />}</TableCell>
              <TableCell align="right">{peso(f.imprestAmount)}</TableCell>
              <TableCell align="right">{peso(f.advancesOut)}{f.overdueAdvances > 0 && <Chip size="small" color="error" label={`${f.overdueAdvances} overdue`} sx={{ ml: 1 }} />}</TableCell>
              <TableCell align="right">{peso(f.unreplenished)}</TableCell>
              <TableCell align="right" sx={{ fontWeight: 600 }}>{peso(f.balance)}{f.replenishmentDue && <Chip size="small" color="warning" label="replenish" sx={{ ml: 1 }} />}</TableCell><TableCell align="right"><Button size="small">Open</Button></TableCell>
            </TableRow>
          ))}
          {funds.data?.length === 0 && <TableRow><TableCell colSpan={8}>No petty cash funds.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {open && <FundDialog fund={open} onClose={() => setOpen(null)} />}
      {can('cash:report:read') && <CashDisbursementReports />}
      {creating && <NewFundDialog onClose={() => setCreating(false)} />}
    </>
  )
}

function FundDialog({ fund, onClose }: { fund: PettyCashFund; onClose: () => void }) {
  const accountNames = useAccountNames()
  const list = useQuery({ queryKey: ['pcvs', fund.id], queryFn: () => api<PettyCashVoucher[]>(`/api/v1/cash/petty-cash/funds/${fund.id}/vouchers`) })
  const funds = useQuery({ queryKey: ['petty-cash-funds'], queryFn: () => api<PettyCashFund[]>('/api/v1/cash/petty-cash/funds') })
  const current = (funds.data ?? []).find((f) => f.id === fund.id) ?? fund
  const [issuing, setIssuing] = useState(false)
  const [cancelling, setCancelling] = useState<PettyCashVoucher | null>(null)
  const [dv, setDv] = useState<string | null>(null)
  const [docs, setDocs] = useState<PettyCashVoucher | null>(null)
  const [tab, setTab] = useState(0)
  const [replenishing, setReplenishing] = useState(false)
  const [liquidating, setLiquidating] = useState<PettyCashVoucher | null>(null)
  const [details, setDetails] = useState<string | null>(null)
  const keys = [['pcvs', fund.id], ['petty-cash-funds'], ['pcv-matching', fund.id]]
  const cancel = useAction((reason: string) => api(`/api/v1/cash/petty-cash/vouchers/${cancelling!.id}/cancel`, { method: 'POST', body: { reason } }), keys)
  const waiting = (list.data ?? []).filter((v) => v.status === 'ISSUED' && v.liquidatedOn)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{current.code} · {current.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={list.error} />
        <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>
          <Chip label={`Imprest ${peso(current.imprestAmount)}`} />
          <Chip label={`Not yet replenished ${peso(current.unreplenished)}`} />
          {current.advancesOut > 0 && <Chip color="info" label={`Advances to liquidate ${peso(current.advancesOut)}`} />}
          <Chip color="primary" label={`Cash on hand ${peso(current.balance)}`} />
          {current.replenishmentDue && <Chip color="warning" label="Due for replenishment" />}
          <Chip variant="outlined" label={`GL ${current.glAccountCode}`} />
        </Stack>
        {dv && <Alert severity="success" sx={{ mb: 2 }}>Replenishment voucher submitted for approval. <Link to={`/payables?id=${dv}`}>Open it</Link></Alert>}
        <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 1 }}>
          <Tab label="Vouchers" /><Tab label="Matching by PCV number" /><Tab label="Balance as of a date" /><Tab label="Replenishments" />
        </Tabs>
        {tab === 1 && <MatchingPanel fund={current} />}
        {tab === 2 && <BalancePanel fund={current} />}
        {tab === 3 && <ReplenishmentsPanel fund={current} />}
        {tab === 0 && <Table size="small" aria-label="Petty cash vouchers">
          <TableHead><TableRow><TableCell>PCV</TableCell><TableCell>Date</TableCell><TableCell>Payee</TableCell><TableCell>Purpose</TableCell><TableCell>Account</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Receipts matched</TableCell><TableCell>Status</TableCell><TableCell>Issued on</TableCell><TableCell>Replenished (posted on)</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {(list.data ?? []).map((v) => (
              <TableRow key={v.id}>
                <TableCell sx={{ fontFamily: 'monospace' }}>{v.pcvNo}</TableCell><TableCell>{formatDate(v.pcvDate)}</TableCell><TableCell>{v.payee}</TableCell>
                <TableCell>{v.purpose}<br /><Chip size="small" variant="outlined" label={KIND_LABEL[v.kind] ?? v.kind} /></TableCell><TableCell><span style={{ fontFamily: 'monospace' }}>{v.accountCode}</span> {accountNames.get(v.accountCode) ?? ''}</TableCell><TableCell align="right">{peso(v.amount)}</TableCell>
                <TableCell align="right">{v.expenseTotal == null ? (v.status === 'CANCELLED' ? '' : 'To liquidate') : peso(v.expenseTotal)}
                  {!!v.refundAmount && <><br />returned {peso(v.refundAmount)}</>}{!!v.additionalAmount && <><br />paid above {peso(v.additionalAmount)}</>}</TableCell>
                <TableCell><Chip size="small" color={STATUS_COLOR[v.status] ?? 'default'} label={readableCode(v.status)} /></TableCell>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{v.issuedAt ? manilaTime(v.issuedAt) : ''}</TableCell>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{[v.replenishmentDvNo, postedText(v.journalNo, v.postedAt)].filter(Boolean).join(' · ')}</TableCell>
                <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                  <HistoryButton types={['CASH_PCV']} refs={[v.id, v.pcvNo]} title={`Petty Cash Voucher ${v.pcvNo}`} />
                  <PrintButton type="PETTY_CASH_VOUCHER" docRef={v.id} label="Print" title={`Petty Cash Voucher ${v.pcvNo}`} size="small" />
                  <Button size="small" onClick={() => setDetails(v.pcvNo)}>Match</Button>
                  <Button size="small" onClick={() => setDocs(v)}>Scans</Button>
                  {v.status === 'ISSUED' && v.kind === 'ADVANCE' && !v.liquidatedOn && current.mine && <Button size="small" onClick={() => setLiquidating(v)}>Liquidate</Button>}
                  {v.status === 'ISSUED' && current.mine && <Button size="small" color="error" onClick={() => setCancelling(v)}>Cancel</Button>}
                </TableCell>
              </TableRow>
            ))}
            {list.data?.length === 0 && <TableRow><TableCell colSpan={11}>No vouchers yet.</TableCell></TableRow>}
          </TableBody>
        </Table>}
      </DialogContent>
      <DialogActions>
        {current.mine && <Button onClick={() => setIssuing(true)}>New petty cash voucher</Button>}
        {current.mine && <Button variant="contained" disabled={waiting.length === 0} onClick={() => setReplenishing(true)}>Replenish ({waiting.length})</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {issuing && <PcvDialog fund={current} onClose={() => setIssuing(false)} />}
      {replenishing && <ReplenishDialog fund={current} onClose={() => setReplenishing(false)} onDone={(id) => { setReplenishing(false); setDv(id) }} />}
      {liquidating && <LiquidateDialog fund={current} voucher={liquidating} onClose={() => setLiquidating(null)} />}
      {details && <PcvMatchDialog pcvNo={details} onClose={() => setDetails(null)} />}
      {docs && (
        <Dialog open onClose={() => setDocs(null)} fullWidth maxWidth="md">
          <DialogTitle>Receipts and supporting documents of {docs.pcvNo}</DialogTitle>
          <DialogContent><SupportingDocuments ownerType="PETTY_CASH_VOUCHER" ownerRef={docs.id} suggested={['Official receipt', 'Sales invoice', 'Certification in lieu of receipt']} /></DialogContent>
          <DialogActions><Button onClick={() => setDocs(null)}>Close</Button></DialogActions>
        </Dialog>
      )}
      {cancelling && (
        <ReasonDialog open title={`Cancel ${cancelling.pcvNo}`} confirmLabel="Cancel voucher" danger busy={cancel.isPending} error={cancel.error}
          onConfirm={(r) => cancel.mutate(r, { onSuccess: () => setCancelling(null) })} onClose={() => setCancelling(null)} />
      )}
    </Dialog>
  )
}

function PcvDialog({ fund, onClose }: { fund: PettyCashFund; onClose: () => void }) {
  const [f, setF] = useState({ pcvDate: today(), kind: 'EXPENSE', payee: '', purpose: '', accountCode: '', amount: '' })
  const [lines, setLines] = useState<ReceiptLine[]>([blankReceipt(today())])
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const expense = f.kind === 'EXPENSE'
  const total = receiptsTotal(lines)
  const body = () => expense
    ? { pcvDate: f.pcvDate, kind: f.kind, payee: f.payee, purpose: f.purpose, accountCode: lines[0]?.accountCode, amount: total.toFixed(2), expenses: receiptsBody(lines) }
    : { pcvDate: f.pcvDate, kind: f.kind, payee: f.payee, purpose: f.purpose, accountCode: f.accountCode, amount: f.amount }
  const issue = useAction(() => api(`/api/v1/cash/petty-cash/funds/${fund.id}/vouchers`, { method: 'POST', body: body() }),
    [['pcvs', fund.id], ['petty-cash-funds'], ['pcv-matching', fund.id]])
  const ready = f.payee.trim() && f.purpose.trim() && (expense
    ? lines.length > 0 && lines.every((l) => l.supplierName.trim() && l.particulars.trim() && l.accountCode && Number(l.amount) > 0 && (l.receiptType === 'CERTIFICATION' || l.receiptNo.trim()))
    : f.accountCode && Number(f.amount) > 0)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth={expense ? 'md' : 'sm'}>
      <DialogTitle>New petty cash voucher</DialogTitle>
      <DialogContent>
        <ErrorAlert error={issue.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <ToggleButtonGroup exclusive size="small" value={f.kind} onChange={(_, v) => v && setF({ ...f, kind: v })} aria-label="Kind of voucher">
            <ToggleButton value="EXPENSE">Paid against receipts</ToggleButton>
            <ToggleButton value="ADVANCE">Cash advance, liquidated later</ToggleButton>
          </ToggleButtonGroup>
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField type="date" label="Date" value={f.pcvDate} onChange={set('pcvDate')} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField label="Paid to" value={f.payee} onChange={set('payee')} required sx={{ flex: 1 }} />
          </Stack>
          <TextField label="Purpose" value={f.purpose} onChange={set('purpose')} required multiline />
          {expense ? (
            <>
              <ReceiptLines lines={lines} onChange={setLines} />
              <Alert severity="info">Amount of the voucher: {peso(total)}, the total of its receipts. Cash on hand {peso(fund.balance)}.</Alert>
            </>
          ) : (
            <Stack direction="row" sx={{ gap: 2 }}>
              <AccountField label="Account to be charged" value={f.accountCode} onChange={(code) => setF({ ...f, accountCode: code })} rule={ACCOUNTS.charge} size="medium" width="100%" required />
              <TextField label="Amount advanced" value={f.amount} onChange={set('amount')} required slotProps={{ htmlInput: { inputMode: 'decimal' } }} sx={{ flex: 1 }}
                helperText={`Cash on hand ${peso(fund.balance)}`} />
            </Stack>
          )}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={issue.isPending || !ready} onClick={() => issue.mutate(undefined, { onSuccess: onClose })}>Issue</Button>
      </DialogActions>
    </Dialog>
  )
}

function NewFundDialog({ onClose }: { onClose: () => void }) {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const units = useOfficeUnits() // a branch user picks only their offices (Inc 167)
  const users = useQuery({ queryKey: ['custodians'], queryFn: () => api<{ userId: string; displayName: string }[]>('/api/v1/cash/petty-cash/custodians') })
  const suppliers = useQuery({ queryKey: ['suppliers', '', 'ACTIVE'], queryFn: () => api<Supplier[]>('/api/v1/suppliers?q=&status=ACTIVE') })
  const [f, setF] = useState({ code: '', name: '', fundCode: '', orgUnitId: units.defaultId, custodianUserId: '', payeeSupplierId: '', glAccountCode: '', imprestAmount: '' })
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
            <PickField label="Fund" value={f.fundCode} onChange={set('fundCode')} required sx={{ flex: 1 }}>
              {(funds.data ?? []).map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}
            </PickField>
            <PickField label="Office" value={f.orgUnitId} onChange={set('orgUnitId')} required sx={{ flex: 1 }}>
              {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
            </PickField>
          </Stack>
          <PickField label="Custodian" value={f.custodianUserId} onChange={set('custodianUserId')} required>
            {(users.data ?? []).map((u) => <MenuItem key={u.userId} value={u.userId}>{u.displayName}</MenuItem>)}
          </PickField>
          <PickField label="Custodian as payee (supplier master)" value={f.payeeSupplierId} onChange={set('payeeSupplierId')} required>
            {(suppliers.data ?? []).map((s) => <MenuItem key={s.id} value={s.id}>{s.code} {s.name}</MenuItem>)}
          </PickField>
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
