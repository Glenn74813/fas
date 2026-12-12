import {
  Alert,
  Box,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  IconButton,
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
import { Link } from 'react-router'
import { api } from '../api/client'
import type {
  PettyCashBalance,
  PettyCashFund,
  PettyCashMatch,
  PettyCashMatchingReport,
  PettyCashReplenishment,
  PettyCashReplenishmentPreview,
  PettyCashVoucher,
} from '../api/types'
import { ErrorAlert, formatDate, today, useAction } from '../app/components'
import { ACCOUNTS, AccountField, useAccountNames } from '../app/AccountField'
import { PickField } from '../app/PickField'
import { peso } from './JournalsPage'

// TOR 17.1 (receipts matched to vouchers by PCV number) and 17.2 (balance as of a date and upon replenishment).

export const RECEIPT_TYPES: Record<string, string> = {
  OFFICIAL_RECEIPT: 'Official receipt',
  SALES_INVOICE: 'Sales invoice',
  CASH_INVOICE: 'Cash invoice',
  CERTIFICATION: 'Certification in lieu of receipt',
  NONE: 'Not recorded (before receipts were kept)',
}

export const KIND_LABEL: Record<string, string> = { EXPENSE: 'Paid against receipts', ADVANCE: 'Cash advance' }

const MATCH: Record<string, { label: string; color: 'default' | 'info' | 'success' | 'warning' | 'error' }> = {
  OPEN_ADVANCE: { label: 'Advance to liquidate', color: 'info' },
  OVERDUE_ADVANCE: { label: 'Liquidation overdue', color: 'error' },
  MATCHED: { label: 'Matched to receipts', color: 'success' },
  IN_REPLENISHMENT: { label: 'In a replenishment', color: 'warning' },
  REPLENISHED: { label: 'Replenished', color: 'success' },
  CANCELLED: { label: 'Cancelled', color: 'default' },
  MISMATCH: { label: 'Does not match', color: 'error' },
}

const REPLENISHMENT_STATUS: Record<string, string> = { PENDING: 'Check not yet released', RELEASED: 'Check released', WITHDRAWN: 'Withdrawn' }

export function MatchChip({ match }: { match: string }) {
  const m = MATCH[match] ?? { label: match, color: 'default' as const }
  return <Chip size="small" color={m.color} label={m.label} />
}

export interface ReceiptLine {
  expenseDate: string
  receiptType: string
  receiptNo: string
  supplierName: string
  supplierTin: string
  particulars: string
  accountCode: string
  amount: string
}

export const blankReceipt = (date: string, account = ''): ReceiptLine => ({
  expenseDate: date, receiptType: 'OFFICIAL_RECEIPT', receiptNo: '', supplierName: '', supplierTin: '', particulars: '', accountCode: account, amount: '',
})

export const receiptsTotal = (lines: ReceiptLine[]) => lines.reduce((t, l) => t + (Number(l.amount) || 0), 0)

export const receiptsBody = (lines: ReceiptLine[]) => lines.map((l) => ({
  ...l, amount: l.amount, receiptNo: l.receiptNo.trim() || null, supplierTin: l.supplierTin.trim() || null,
}))

/** The receipts of one voucher: each with its type and number, supplier, what was bought, account and amount. */
export function ReceiptLines({ lines, onChange }: { lines: ReceiptLine[]; onChange: (l: ReceiptLine[]) => void }) {
  const set = (i: number, k: keyof ReceiptLine, v: string) => onChange(lines.map((l, j) => (j === i ? { ...l, [k]: v } : l)))
  return (
    <Stack sx={{ gap: 1.5 }}>
      {lines.map((l, i) => (
        <Box key={i} sx={{ border: 1, borderColor: 'divider', borderRadius: 1, p: 1.5 }}>
          <Stack direction="row" sx={{ gap: 1, flexWrap: 'wrap', alignItems: 'center' }}>
            <Typography variant="subtitle2" sx={{ minWidth: 80 }}>Receipt {i + 1}</Typography>
            <PickField label="Receipt" value={l.receiptType} onChange={(e) => set(i, 'receiptType', e.target.value)} size="small" sx={{ width: 230 }}>
              {Object.entries(RECEIPT_TYPES).filter(([k]) => k !== 'NONE').map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
            </PickField>
            <TextField label="Receipt number" size="small" value={l.receiptNo} onChange={(e) => set(i, 'receiptNo', e.target.value)}
              required={l.receiptType !== 'CERTIFICATION'} sx={{ width: 160 }} />
            <TextField type="date" label="Date" size="small" value={l.expenseDate} onChange={(e) => set(i, 'expenseDate', e.target.value)}
              slotProps={{ inputLabel: { shrink: true } }} sx={{ width: 160 }} />
            {lines.length > 1 && <IconButton aria-label={`Remove receipt ${i + 1}`} size="small" onClick={() => onChange(lines.filter((_, j) => j !== i))}>✕</IconButton>}
          </Stack>
          <Stack direction="row" sx={{ gap: 1, mt: 1, flexWrap: 'wrap' }}>
            <TextField label="Supplier" size="small" value={l.supplierName} onChange={(e) => set(i, 'supplierName', e.target.value)} required sx={{ flex: 2, minWidth: 180 }} />
            <TextField label="Supplier TIN" size="small" value={l.supplierTin} onChange={(e) => set(i, 'supplierTin', e.target.value)} sx={{ width: 160 }} />
            <TextField label="What was bought" size="small" value={l.particulars} onChange={(e) => set(i, 'particulars', e.target.value)} required sx={{ flex: 2, minWidth: 180 }} />
          </Stack>
          <Stack direction="row" sx={{ gap: 1, mt: 1 }}>
            <AccountField label="Account charged" value={l.accountCode} onChange={(code) => set(i, 'accountCode', code)} rule={ACCOUNTS.charge} width="100%" required />
            <TextField label="Amount" size="small" value={l.amount} onChange={(e) => set(i, 'amount', e.target.value)} required
              slotProps={{ htmlInput: { inputMode: 'decimal' } }} sx={{ width: 160 }} />
          </Stack>
        </Box>
      ))}
      <Box><Button size="small" onClick={() => onChange([...lines, blankReceipt(lines[0]?.expenseDate ?? today(), lines[lines.length - 1]?.accountCode ?? '')])}>Add a receipt</Button></Box>
    </Stack>
  )
}

const receiptsComplete = (lines: ReceiptLine[]) =>
  lines.length > 0 && lines.every((l) => l.supplierName.trim() && l.particulars.trim() && l.accountCode && Number(l.amount) > 0
    && (l.receiptType === 'CERTIFICATION' || l.receiptNo.trim()))

/** Liquidates a cash advance with its receipts: unspent cash comes back to the fund, an overspend is paid from it. */
export function LiquidateDialog({ fund, voucher, onClose }: { fund: PettyCashFund; voucher: PettyCashVoucher; onClose: () => void }) {
  const [date, setDate] = useState(today())
  const [lines, setLines] = useState<ReceiptLine[]>([blankReceipt(today(), voucher.accountCode)])
  const total = receiptsTotal(lines)
  const diff = voucher.amount - total
  const save = useAction(() => api(`/api/v1/cash/petty-cash/vouchers/${voucher.id}/liquidate`, {
    method: 'POST', body: { liquidatedOn: date, receipts: receiptsBody(lines) },
  }), [['pcvs', fund.id], ['petty-cash-funds'], ['pcv-matching', fund.id]])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Liquidate {voucher.pcvNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Typography variant="body2" sx={{ mb: 2 }}>
          Cash advance of {peso(voucher.amount)} to {voucher.payee} on {formatDate(voucher.pcvDate)} for {voucher.purpose}. Record each receipt
          against this PCV number.
        </Typography>
        <TextField type="date" label="Liquidated on" size="small" value={date} onChange={(e) => setDate(e.target.value)}
          slotProps={{ inputLabel: { shrink: true } }} sx={{ mb: 2 }} />
        <ReceiptLines lines={lines} onChange={setLines} />
        <Alert severity={diff === 0 ? 'success' : 'info'} sx={{ mt: 2 }}>
          Receipts {peso(total)} against the advance of {peso(voucher.amount)}:{' '}
          {diff > 0 ? `${peso(diff)} unspent cash is returned to the fund.` : diff < 0 ? `${peso(-diff)} spent above the advance is paid out of the fund.` : 'fully spent.'}
        </Alert>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !receiptsComplete(lines)} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Liquidate</Button>
      </DialogActions>
    </Dialog>
  )
}

/** A voucher found by its PCV number: its receipts, what came back or was paid on top, and its replenishment. */
export function PcvMatchDialog({ pcvNo, onClose }: { pcvNo: string; onClose: () => void }) {
  const accountNames = useAccountNames()
  const q = useQuery({ queryKey: ['pcv-by-number', pcvNo], queryFn: () => api<PettyCashMatch>(`/api/v1/cash/petty-cash/vouchers/by-number?pcvNo=${encodeURIComponent(pcvNo)}`) })
  const m = q.data
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Petty cash voucher {pcvNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={q.error} />
        {m && (
          <>
            <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>
              <MatchChip match={m.match} />
              <Chip size="small" variant="outlined" label={KIND_LABEL[m.kind] ?? m.kind} />
              <Chip size="small" variant="outlined" label={`${m.fundCode} · ${m.fundName}`} />
              <Chip size="small" variant="outlined" label={`${m.documents} scanned document${m.documents === 1 ? '' : 's'}`} />
            </Stack>
            {m.mismatch && <Alert severity="error" sx={{ mb: 2 }}>{m.mismatch}</Alert>}
            <Typography variant="body2">{formatDate(m.pcvDate)} · paid to {m.payee} · {m.purpose}</Typography>
            <Table size="small" aria-label="Voucher figures" sx={{ my: 2, maxWidth: 520 }}>
              <TableBody>
                <TableRow><TableCell>Paid out of the fund</TableCell><TableCell align="right">{peso(m.amount)}</TableCell></TableRow>
                <TableRow><TableCell>Receipts matched</TableCell><TableCell align="right">{peso(m.receiptsTotal)}</TableCell></TableRow>
                {!!m.refundAmount && <TableRow><TableCell>Unspent cash returned ({formatDate(m.liquidatedOn)})</TableCell><TableCell align="right">{peso(m.refundAmount)}</TableCell></TableRow>}
                {!!m.additionalAmount && <TableRow><TableCell>Spent above the advance, paid ({formatDate(m.liquidatedOn)})</TableCell><TableCell align="right">{peso(m.additionalAmount)}</TableCell></TableRow>}
                <TableRow><TableCell>Replenished</TableCell><TableCell align="right">{m.replenishmentDvNo ? `${m.replenishmentDvNo} · ${peso(m.replenishedAmount ?? 0)}${m.replenishedOn ? ` on ${formatDate(m.replenishedOn)}` : ''}` : 'Not yet'}</TableCell></TableRow>
                <TableRow><TableCell>Days open</TableCell><TableCell align="right">{m.daysOpen}</TableCell></TableRow>
              </TableBody>
            </Table>
            <Table size="small" aria-label="Receipts matched to the voucher">
              <TableHead><TableRow><TableCell>Receipt</TableCell><TableCell>Date</TableCell><TableCell>Supplier</TableCell><TableCell>What was bought</TableCell><TableCell>Account</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
              <TableBody>
                {m.receipts.map((r) => (
                  <TableRow key={r.lineNo}>
                    <TableCell>{RECEIPT_TYPES[r.receiptType] ?? r.receiptType}{r.receiptNo ? ` ${r.receiptNo}` : ''}</TableCell><TableCell>{formatDate(r.expenseDate)}</TableCell>
                    <TableCell>{r.supplierName}{r.supplierTin ? ` (TIN ${r.supplierTin})` : ''}</TableCell><TableCell>{r.particulars}</TableCell>
                    <TableCell><span style={{ fontFamily: 'monospace' }}>{r.accountCode}</span> {accountNames.get(r.accountCode) ?? ''}</TableCell><TableCell align="right">{peso(r.amount)}</TableCell>
                  </TableRow>
                ))}
                {m.receipts.length === 0 && <TableRow><TableCell colSpan={6}>No receipts yet: the advance is still to be liquidated.</TableCell></TableRow>}
              </TableBody>
            </Table>
          </>
        )}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

/** Finds a voucher by its PCV number. */
export function PcvLookup() {
  const [no, setNo] = useState('')
  const [open, setOpen] = useState<string | null>(null)
  return (
    <Stack direction="row" sx={{ gap: 1, my: 2, alignItems: 'center' }} component="form" onSubmit={(e) => { e.preventDefault(); if (no.trim()) setOpen(no.trim()) }}>
      <TextField size="small" label="PCV number" value={no} onChange={(e) => setNo(e.target.value)} sx={{ width: 260 }} />
      <Button type="submit" variant="outlined" disabled={!no.trim()}>Find voucher</Button>
      {open && <PcvMatchDialog pcvNo={open} onClose={() => setOpen(null)} />}
    </Stack>
  )
}

/** Every voucher of the fund dated in the period, matched to its receipts and replenishment. */
export function MatchingPanel({ fund }: { fund: PettyCashFund }) {
  const first = today().slice(0, 8) + '01'
  const [from, setFrom] = useState(first)
  const [to, setTo] = useState(today())
  const [open, setOpen] = useState<string | null>(null)
  const q = useQuery({ queryKey: ['pcv-matching', fund.id, from, to], queryFn: () => api<PettyCashMatchingReport>(`/api/v1/cash/petty-cash/funds/${fund.id}/matching?from=${from}&to=${to}`) })
  const r = q.data
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, my: 2 }}>
        <TextField type="date" size="small" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" size="small" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
      </Stack>
      <ErrorAlert error={q.error} />
      {r && (
        <>
          <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>
            <Chip label={`Paid out ${peso(r.paidOut)}`} />
            <Chip label={`Receipts ${peso(r.receipts)}`} />
            <Chip label={`Returned ${peso(r.refunds)}`} />
            <Chip label={`Paid above advances ${peso(r.additional)}`} />
            <Chip color={r.openAdvances ? 'info' : 'default'} label={`Advances to liquidate ${peso(r.openAdvances)}`} />
            {r.overdueAdvances > 0 && <Chip color="error" label={`${r.overdueAdvances} overdue`} />}
            {r.mismatches > 0 && <Chip color="error" label={`${r.mismatches} not matching`} />}
            <Chip variant="outlined" label={r.liquidateWithinDays ? `Advances liquidated within ${r.liquidateWithinDays} days` : 'No deadline set for liquidating advances'} />
          </Stack>
          <Table size="small" aria-label="Vouchers matched to receipts">
            <TableHead><TableRow><TableCell>PCV</TableCell><TableCell>Date</TableCell><TableCell>Kind</TableCell><TableCell>Payee</TableCell><TableCell align="right">Paid out</TableCell><TableCell align="right">Receipts</TableCell><TableCell align="right">Returned / paid above</TableCell><TableCell>Replenishment</TableCell><TableCell>Match</TableCell></TableRow></TableHead>
            <TableBody>
              {r.vouchers.map((v) => (
                <TableRow key={v.id} hover sx={{ cursor: 'pointer' }} onClick={() => setOpen(v.pcvNo)}>
                  <TableCell sx={{ fontFamily: 'monospace' }}>{v.pcvNo}</TableCell><TableCell>{formatDate(v.pcvDate)}</TableCell><TableCell>{KIND_LABEL[v.kind] ?? v.kind}</TableCell>
                  <TableCell>{v.payee}</TableCell><TableCell align="right">{peso(v.amount)}</TableCell><TableCell align="right">{v.receipts.length ? `${peso(v.receiptsTotal)} (${v.receipts.length})` : ''}</TableCell>
                  <TableCell align="right">{v.refundAmount ? peso(v.refundAmount) : v.additionalAmount ? `(${peso(v.additionalAmount)})` : ''}</TableCell>
                  <TableCell>{v.replenishmentDvNo ?? ''}</TableCell><TableCell><MatchChip match={v.match} /></TableCell>
                </TableRow>
              ))}
              {r.vouchers.length === 0 && <TableRow><TableCell colSpan={9}>No vouchers in the period.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
      {open && <PcvMatchDialog pcvNo={open} onClose={() => setOpen(null)} />}
    </>
  )
}

/** The fund's cash on hand per books on any date, and what is out of it. */
export function BalancePanel({ fund }: { fund: PettyCashFund }) {
  const [asOf, setAsOf] = useState(today())
  const q = useQuery({ queryKey: ['pcf-balance', fund.id, asOf], queryFn: () => api<PettyCashBalance>(`/api/v1/cash/petty-cash/funds/${fund.id}/balance?asOf=${asOf}`), enabled: !!asOf })
  const b = q.data
  return (
    <>
      <TextField type="date" size="small" label="Balance as of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} sx={{ my: 2 }} />
      <ErrorAlert error={q.error} />
      {b && (
        <>
          {b.replenishmentDue && <Alert severity="warning" sx={{ mb: 2 }}>The cash on hand is at or below the replenishment point of {peso(b.replenishAt ?? 0)}: replenish the fund.</Alert>}
          {b.overdueAdvances > 0 && <Alert severity="error" sx={{ mb: 2 }}>{b.overdueAdvances} cash advance{b.overdueAdvances === 1 ? ' is' : 's are'} past the days allowed to liquidate.</Alert>}
          <Table size="small" aria-label={`Balance as of ${asOf}`} sx={{ maxWidth: 560 }}>
            <TableBody>
              <TableRow><TableCell>Imprest{b.established ? ` (held from ${formatDate(b.established)})` : ' (fund not yet approved)'}</TableCell><TableCell align="right">{peso(b.imprest)}</TableCell></TableRow>
              <TableRow><TableCell>Less: cash advances not yet liquidated</TableCell><TableCell align="right">{peso(b.advancesOut)}</TableCell></TableRow>
              <TableRow><TableCell>Less: vouchers matched to receipts, not yet replenished</TableCell><TableCell align="right">{peso(b.awaitingReplenishment)}</TableCell></TableRow>
              <TableRow><TableCell sx={{ pl: 4, color: 'text.secondary' }}>of which in a replenishment whose check is not yet released</TableCell><TableCell align="right" sx={{ color: 'text.secondary' }}>{peso(b.inReplenishment)}</TableCell></TableRow>
              <TableRow><TableCell sx={{ fontWeight: 600 }}>Cash on hand per books, {formatDate(b.asOf)}</TableCell><TableCell align="right" sx={{ fontWeight: 600 }}>{peso(b.balance)}</TableCell></TableRow>
              <TableRow><TableCell>Vouchers out of the fund</TableCell><TableCell align="right">{b.vouchersOut}</TableCell></TableRow>
              <TableRow><TableCell>Replenishment point</TableCell><TableCell align="right">{b.replenishAt == null ? 'Not set' : peso(b.replenishAt)}</TableCell></TableRow>
            </TableBody>
          </Table>
          {b.lastReplenishment && (
            <Typography variant="body2" sx={{ mt: 2 }}>
              Latest replenishment on or before this date: {b.lastReplenishment.dvNo ?? ''} requested {formatDate(b.lastReplenishment.requestedOn)}, cash on hand
              {' '}{peso(b.lastReplenishment.balanceBefore)} + {peso(b.lastReplenishment.amount)} = {peso(b.lastReplenishment.balanceAfter)} upon replenishment
              {b.lastReplenishment.releasedOn ? ` (check released ${formatDate(b.lastReplenishment.releasedOn)})` : ' (check not yet released)'}.
            </Typography>
          )}
        </>
      )}
    </>
  )
}

/** Each replenishment with its computation: cash on hand, amount, balance upon replenishment, the count and its difference. */
export function ReplenishmentsPanel({ fund }: { fund: PettyCashFund }) {
  const q = useQuery({ queryKey: ['pcf-replenishments', fund.id], queryFn: () => api<PettyCashReplenishment[]>(`/api/v1/cash/petty-cash/funds/${fund.id}/replenishments`) })
  return (
    <>
      <ErrorAlert error={q.error} />
      <Table size="small" aria-label="Replenishments" sx={{ mt: 2 }}>
        <TableHead><TableRow><TableCell>Requested</TableCell><TableCell>Voucher</TableCell><TableCell align="right">Cash on hand</TableCell><TableCell align="right">Replenishment</TableCell><TableCell align="right">Balance upon replenishment</TableCell><TableCell align="right">Advances out</TableCell><TableCell align="right">Cash counted</TableCell><TableCell align="right">Difference</TableCell><TableCell>Status</TableCell><TableCell align="right">Balance when released</TableCell></TableRow></TableHead>
        <TableBody>
          {(q.data ?? []).map((r) => (
            <TableRow key={r.id}>
              <TableCell>{formatDate(r.requestedOn)}</TableCell><TableCell>{r.dvNo ? <Link to={`/payables?id=${r.dvId}`}>{r.dvNo}</Link> : ''} ({r.voucherCount})</TableCell>
              <TableCell align="right">{peso(r.balanceBefore)}</TableCell><TableCell align="right">{peso(r.amount)}</TableCell><TableCell align="right" sx={{ fontWeight: 600 }}>{peso(r.balanceAfter)}</TableCell>
              <TableCell align="right">{peso(r.advancesOut)}</TableCell><TableCell align="right">{r.cashCounted == null ? 'Not counted' : peso(r.cashCounted)}</TableCell>
              <TableCell align="right" title={r.countNote ?? ''}>{r.countVariance == null ? '' : peso(r.countVariance)}{r.countNote ? ' *' : ''}</TableCell>
              <TableCell>{REPLENISHMENT_STATUS[r.status] ?? r.status}{r.releasedOn ? ` ${formatDate(r.releasedOn)}` : ''}</TableCell>
              <TableCell align="right">{r.balanceReleased == null ? '' : peso(r.balanceReleased)}</TableCell>
            </TableRow>
          ))}
          {q.data?.length === 0 && <TableRow><TableCell colSpan={10}>No replenishments yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {(q.data ?? []).some((r) => r.countNote) && <Typography variant="caption">* Hover over the difference to read the custodian's explanation.</Typography>}
    </>
  )
}

/** Shows what the replenishment would be and takes the custodian's cash count before submitting it. */
export function ReplenishDialog({ fund, onClose, onDone }: { fund: PettyCashFund; onClose: () => void; onDone: (dvId: string) => void }) {
  const accountNames = useAccountNames()
  const q = useQuery({ queryKey: ['pcf-preview', fund.id], queryFn: () => api<PettyCashReplenishmentPreview>(`/api/v1/cash/petty-cash/funds/${fund.id}/replenishment-preview`) })
  const [counted, setCounted] = useState('')
  const [note, setNote] = useState('')
  const p = q.data
  const variance = p && counted !== '' && !Number.isNaN(Number(counted)) ? Number(counted) - p.balanceBefore : null
  const needsNote = variance != null && p != null && Math.abs(variance) > p.countTolerance + 0.0001
  const submit = useAction(() => api<{ dvId: string }>(`/api/v1/cash/petty-cash/funds/${fund.id}/replenish`, {
    method: 'POST', body: { cashCounted: counted === '' ? null : counted, countNote: note.trim() || null },
  }), [['pcvs', fund.id], ['petty-cash-funds'], ['pcf-replenishments', fund.id], ['pcv-matching', fund.id]])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Replenish {fund.code}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={q.error ?? submit.error} />
        {p && (
          <>
            <Table size="small" aria-label="Replenishment computation" sx={{ maxWidth: 560, mb: 2 }}>
              <TableBody>
                <TableRow><TableCell>Imprest</TableCell><TableCell align="right">{peso(p.imprest)}</TableCell></TableRow>
                <TableRow><TableCell>Cash on hand per books today</TableCell><TableCell align="right">{peso(p.balanceBefore)}</TableCell></TableRow>
                <TableRow><TableCell>Add: replenishment of {p.vouchers.length} voucher{p.vouchers.length === 1 ? '' : 's'} matched to receipts</TableCell><TableCell align="right">{peso(p.amount)}</TableCell></TableRow>
                <TableRow><TableCell sx={{ fontWeight: 600 }}>Balance upon replenishment</TableCell><TableCell align="right" sx={{ fontWeight: 600 }}>{peso(p.balanceAfter)}</TableCell></TableRow>
                {p.advancesOut > 0 && <TableRow><TableCell>Cash advances still to be liquidated (not replenished)</TableCell><TableCell align="right">{peso(p.advancesOut)}</TableCell></TableRow>}
              </TableBody>
            </Table>
            {p.advancesNotLiquidated.length > 0 && (
              <Alert severity="info" sx={{ mb: 2 }}>Left out until liquidated: {p.advancesNotLiquidated.map((v) => `${v.pcvNo} (${peso(v.amount)})`).join(', ')}.</Alert>
            )}
            <Typography variant="subtitle2">Charged to</Typography>
            <Table size="small" aria-label="Replenishment by account" sx={{ maxWidth: 560, mb: 2 }}>
              <TableBody>
                {Object.entries(p.byAccount).map(([a, amt]) => (
                  <TableRow key={a}><TableCell><span style={{ fontFamily: 'monospace' }}>{a}</span> {accountNames.get(a) ?? ''}</TableCell><TableCell align="right">{peso(amt)}</TableCell></TableRow>
                ))}
              </TableBody>
            </Table>
            <Stack direction="row" sx={{ gap: 2 }}>
              <TextField label="Cash counted (optional)" size="small" value={counted} onChange={(e) => setCounted(e.target.value)}
                slotProps={{ htmlInput: { inputMode: 'decimal' } }} sx={{ width: 220 }}
                helperText={variance == null ? 'Count the cash on hand' : variance === 0 ? 'Agrees with the books' : `${variance < 0 ? 'Short' : 'Over'} by ${peso(Math.abs(variance))}`} />
              <TextField label="Explanation of the difference" size="small" value={note} onChange={(e) => setNote(e.target.value)} required={needsNote}
                error={needsNote && !note.trim()} sx={{ flex: 1 }} multiline />
            </Stack>
          </>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!p || p.vouchers.length === 0 || submit.isPending || (needsNote && !note.trim())}
          onClick={() => submit.mutate(undefined, { onSuccess: (r) => onDone(r.dvId) })}>Submit replenishment</Button>
      </DialogActions>
    </Dialog>
  )
}
