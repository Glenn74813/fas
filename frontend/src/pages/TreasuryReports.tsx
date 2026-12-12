import { Alert, Box, Button, MenuItem, Stack, Table, TableBody, TableCell, TableFooter, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type {
  BankAccount, CashDisbursed, CashDisbursementRecord, CheckDisbursementRecord, ChecksByFund, ChecksDisbursed, FundRequirement,
  PendingCheck, PreparationTimes, Ref, StaleMonitor,
} from '../api/types'
import { ErrorAlert, formatDate, readableCode, today } from '../app/components'
import { peso } from './JournalsPage'
import { useAccountNames } from '../app/AccountField'
import { useFundNames } from '../app/names'
import { PickField } from '../app/PickField'
import { CoverageNote, useReportBy } from '../app/ReportBy'

type Dim = Record<string, string>

// Treasury reports (TOR 10.1.14, 15.1, 15.4, 15.7): check registers, payments, signatures, stale checks, funds and cash.

const monthStart = () => `${today().slice(0, 8)}01`
const hrs = (h: number | null) => (h === null ? '—' : `${h} h`)

function useBanks() {
  return useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') }).data ?? []
}

function useFunds() {
  return useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') }).data ?? []
}

function Dates({ from, to, onFrom, onTo }: { from: string; to: string; onFrom: (v: string) => void; onTo: (v: string) => void }) {
  return (
    <>
      <TextField type="date" size="small" label="From" value={from} onChange={(e) => onFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
      <TextField type="date" size="small" label="To" value={to} onChange={(e) => onTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
    </>
  )
}

const REPORTS = [
  { id: 'ckdr', label: 'Check Disbursement Record' },
  { id: 'disbursed', label: 'Checks disbursed (payment register)' },
  { id: 'pending', label: 'Checks not yet available for release' },
  { id: 'times', label: 'Check preparation time per user' },
  { id: 'stale', label: 'Stale checks' },
  { id: 'fund', label: 'Checks per fund' },
  { id: 'requirement', label: 'Cash requirement' },
]

export function TreasuryReportsTab() {
  const banks = useBanks()
  const funds = useFunds()
  const [report, setReport] = useState('ckdr')
  const [bankId, setBankId] = useState('')
  const [fund, setFund] = useState('')
  const [from, setFrom] = useState(monthStart())
  const [to, setTo] = useState(today())
  const needsBank = report === 'ckdr'
  // TOR 1.2, 1.4: the check reports can be run for the offices under a sector, region, branch … (by the voucher's office)
  const by = useReportBy(to)
  const dim = by.params
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <PickField size="small" label="Report" value={report} onChange={(e) => setReport(e.target.value)} sx={{ minWidth: 300 }}>
          {REPORTS.map((r) => <MenuItem key={r.id} value={r.id}>{r.label}</MenuItem>)}
        </PickField>
        {['ckdr', 'disbursed', 'pending'].includes(report) && (
          <PickField size="small" label="Bank account" value={bankId} onChange={(e) => setBankId(e.target.value)} sx={{ minWidth: 220 }} required={needsBank}>
            {!needsBank && <MenuItem value="">All accounts</MenuItem>}
            {banks.map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName}</MenuItem>)}
          </PickField>
        )}
        {['disbursed', 'requirement'].includes(report) && (
          <PickField size="small" label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 160 }}>
            <MenuItem value="">All funds</MenuItem>{funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
          </PickField>
        )}
        {['ckdr', 'disbursed', 'times', 'fund'].includes(report) && <Dates from={from} to={to} onFrom={setFrom} onTo={setTo} />}
        {report === 'stale' && <TextField type="date" size="small" label="As of" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />}
        {['ckdr', 'disbursed', 'pending', 'stale', 'fund'].includes(report) && by.field}
        <Button onClick={() => window.print()}>Print</Button>
      </Stack>
      {report === 'ckdr' && (bankId ? <CkdrView bankId={bankId} from={from} to={to} dim={dim} /> : <Alert severity="info">Choose the bank account.</Alert>)}
      {report === 'disbursed' && <DisbursedView bankId={bankId} fund={fund} from={from} to={to} dim={dim} />}
      {report === 'pending' && <PendingView bankId={bankId} dim={dim} />}
      {report === 'times' && <TimesView from={from} to={to} />}
      {report === 'stale' && <StaleView asOf={to} dim={dim} />}
      {report === 'fund' && <ByFundView from={from} to={to} dim={dim} />}
      {report === 'requirement' && <RequirementView fund={fund} />}
    </>
  )
}

const q = (o: Record<string, string>) => new URLSearchParams(Object.entries(o).filter(([, v]) => v)).toString()

function CkdrView({ bankId, from, to, dim }: { bankId: string; from: string; to: string; dim: Dim }) {
  const fundName = useFundNames()
  const r = useQuery({ queryKey: ['ckdr', bankId, from, to, dim], queryFn: () => api<CheckDisbursementRecord>(`/api/v1/checks/reports/disbursement-record?${q({ bankAccountId: bankId, from, to, ...dim })}`) })
  return (
    <>
      <ErrorAlert error={r.error} />
      {r.data && (
        <>
          <CoverageNote coverage={r.data.coverage} />
          <Typography variant="subtitle1">Check Disbursement Record · {r.data.bankAccountCode} {r.data.bankName} · {fundName(r.data.fundCode)} · {formatDate(r.data.from)} – {formatDate(r.data.to)}</Typography>
          <Table size="small" aria-label="Check disbursement record">
            <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Check no.</TableCell><TableCell>DV no.</TableCell><TableCell>Payee</TableCell><TableCell>Nature of payment</TableCell><TableCell>Signatories</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Cumulative</TableCell></TableRow></TableHead>
            <TableBody>
              {r.data.rows.map((x) => (
                <TableRow key={x.checkId} sx={{ opacity: x.status === 'CANCELLED' ? 0.5 : 1 }}>
                  <TableCell>{formatDate(x.checkDate)}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.checkNo}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.dvNo}</TableCell>
                  <TableCell>{x.payee}</TableCell><TableCell>{x.particulars}{x.status === 'CANCELLED' ? ' (cancelled)' : ''}</TableCell><TableCell>{x.signatories}</TableCell>
                  <TableCell align="right">{peso(x.amount)}</TableCell><TableCell align="right">{peso(x.runningTotal)}</TableCell>
                </TableRow>
              ))}
              {r.data.rows.length === 0 && <TableRow><TableCell colSpan={8}>No checks in the period.</TableCell></TableRow>}
            </TableBody>
            <TableFooter><TableRow><TableCell colSpan={6}>{r.data.rows.length} check(s){r.data.cancelled ? `, ${r.data.cancelled} cancelled` : ''}</TableCell><TableCell align="right" colSpan={2}>{peso(r.data.total)}</TableCell></TableRow></TableFooter>
          </Table>
        </>
      )}
    </>
  )
}

function DisbursedView({ bankId, fund, from, to, dim }: { bankId: string; fund: string; from: string; to: string; dim: Dim }) {
  const r = useQuery({ queryKey: ['checks-disbursed', bankId, fund, from, to, dim], queryFn: () => api<ChecksDisbursed>(`/api/v1/checks/reports/disbursed?${q({ bankAccountId: bankId, fund, from, to, ...dim })}`) })
  return (
    <>
      <ErrorAlert error={r.error} />
      <CoverageNote coverage={r.data?.coverage} />
      {r.data && (
        <Table size="small" aria-label="Checks disbursed">
          <TableHead><TableRow><TableCell>Released</TableCell><TableCell>Check</TableCell><TableCell>DV no.</TableCell><TableCell>Payee</TableCell><TableCell>Particulars</TableCell><TableCell align="right">Gross</TableCell><TableCell align="right">Taxes withheld</TableCell><TableCell align="right">Net (check)</TableCell><TableCell>Received by</TableCell></TableRow></TableHead>
          <TableBody>
            {r.data.rows.map((x) => (
              <TableRow key={x.checkId}>
                <TableCell>{formatDate(x.releasedOn)}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.bankAccountCode} {x.checkNo}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.dvNo}</TableCell>
                <TableCell>{x.payee}</TableCell><TableCell>{x.particulars}</TableCell><TableCell align="right">{peso(x.gross)}</TableCell><TableCell align="right">{peso(x.tax)}</TableCell>
                <TableCell align="right">{peso(x.net)}</TableCell><TableCell>{x.releasedTo}</TableCell>
              </TableRow>
            ))}
            {r.data.rows.length === 0 && <TableRow><TableCell colSpan={9}>No checks released in the period.</TableCell></TableRow>}
          </TableBody>
          <TableFooter><TableRow><TableCell colSpan={5}>{r.data.rows.length} payment(s)</TableCell><TableCell align="right">{peso(r.data.gross)}</TableCell><TableCell align="right">{peso(r.data.tax)}</TableCell><TableCell align="right">{peso(r.data.net)}</TableCell><TableCell /></TableRow></TableFooter>
        </Table>
      )}
    </>
  )
}

function PendingView({ bankId, dim }: { bankId: string; dim: Dim }) {
  const r = useQuery({ queryKey: ['checks-pending', bankId, dim], queryFn: () => api<PendingCheck[]>(`/api/v1/checks/reports/not-yet-available?${q({ bankAccountId: bankId, ...dim })}`) })
  return (
    <>
      <ErrorAlert error={r.error} />
      <Table size="small" aria-label="Checks not yet available for release">
        <TableHead><TableRow><TableCell>Check</TableCell><TableCell>Date</TableCell><TableCell>DV no.</TableCell><TableCell>Payee</TableCell><TableCell align="right">Amount</TableCell><TableCell>Waiting for</TableCell><TableCell align="right">Days</TableCell><TableCell>Prepared by</TableCell></TableRow></TableHead>
        <TableBody>
          {(r.data ?? []).map((x) => (
            <TableRow key={x.checkId}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{x.bankAccountCode} {x.checkNo}</TableCell><TableCell>{formatDate(x.checkDate)}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.dvNo}</TableCell>
              <TableCell>{x.payee}</TableCell><TableCell align="right">{peso(x.amount)}</TableCell><TableCell>{x.waitingFor}</TableCell><TableCell align="right">{x.daysSincePrepared}</TableCell><TableCell>{x.preparedBy}</TableCell>
            </TableRow>
          ))}
          {r.data?.length === 0 && <TableRow><TableCell colSpan={8}>Every prepared check is signed.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}

function TimesView({ from, to }: { from: string; to: string }) {
  const r = useQuery({ queryKey: ['check-times', from, to], queryFn: () => api<PreparationTimes>(`/api/v1/checks/reports/preparation-times?${q({ from, to })}`) })
  return (
    <>
      <ErrorAlert error={r.error} />
      <Table size="small" aria-label="Check preparation time per user">
        <TableHead><TableRow><TableCell>Prepared by</TableCell><TableCell align="right">Checks</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Voucher approval → check</TableCell><TableCell align="right">Check → signed</TableCell><TableCell align="right">Signed → released</TableCell><TableCell align="right">Not yet released</TableCell></TableRow></TableHead>
        <TableBody>
          {(r.data?.rows ?? []).map((x) => (
            <TableRow key={x.preparedBy}>
              <TableCell>{x.preparedBy}</TableCell><TableCell align="right">{x.checks}</TableCell><TableCell align="right">{peso(x.amount)}</TableCell>
              <TableCell align="right">{hrs(x.avgHoursApprovalToPreparation)}</TableCell><TableCell align="right">{hrs(x.avgHoursPreparationToAvailable)}</TableCell>
              <TableCell align="right">{hrs(x.avgHoursAvailableToRelease)}</TableCell><TableCell align="right">{x.notYetReleased}</TableCell>
            </TableRow>
          ))}
          {r.data?.rows.length === 0 && <TableRow><TableCell colSpan={7}>No checks prepared in the period.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Typography variant="caption" color="text.secondary">Average hours per check.</Typography>
    </>
  )
}

function StaleTable({ label, rows }: { label: string; rows: StaleMonitor['due'] }) {
  return (
    <Table size="small" aria-label={label} sx={{ mb: 2 }}>
      <TableHead><TableRow><TableCell>Check</TableCell><TableCell>Date</TableCell><TableCell>Payee</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Days outstanding</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
      <TableBody>
        {rows.map((x) => (
          <TableRow key={x.checkId}><TableCell sx={{ fontFamily: 'monospace' }}>{x.bankAccountCode} {x.checkNo}</TableCell><TableCell>{formatDate(x.checkDate)}</TableCell>
            <TableCell>{x.payee}</TableCell><TableCell align="right">{peso(x.amount)}</TableCell><TableCell align="right">{x.daysOutstanding}</TableCell><TableCell>{readableCode(x.status)}</TableCell></TableRow>
        ))}
        {rows.length === 0 && <TableRow><TableCell colSpan={6}>None.</TableCell></TableRow>}
      </TableBody>
    </Table>
  )
}

function StaleView({ asOf, dim }: { asOf: string; dim: Dim }) {
  const r = useQuery({ queryKey: ['checks-stale', asOf, dim], queryFn: () => api<StaleMonitor>(`/api/v1/checks/reports/stale?${q({ asOf, ...dim })}`) })
  return (
    <>
      <ErrorAlert error={r.error} />
      <CoverageNote coverage={r.data?.coverage} />
      {r.data && (
        <>
          {r.data.staleAfterDays === null
            ? <Alert severity="warning" sx={{ mb: 2 }}>The stale period (the number of days after which a released check is stale, set in Administration › Configuration) has not been approved, so no check is due.</Alert>
            : <Typography sx={{ mb: 1 }}>Released checks not presented after {r.data.staleAfterDays} days, as of {formatDate(r.data.asOf)}: tag them stale from the check list.</Typography>}
          <Typography variant="subtitle2">Due for stale tagging</Typography>
          <StaleTable label="Checks due for stale tagging" rows={r.data.due} />
          <Typography variant="subtitle2">Tagged or awaiting approval as stale</Typography>
          <StaleTable label="Stale checks" rows={r.data.tagged} />
        </>
      )}
    </>
  )
}

function ByFundView({ from, to, dim }: { from: string; to: string; dim: Dim }) {
  const fundName = useFundNames()
  const r = useQuery({ queryKey: ['checks-by-fund', from, to, dim], queryFn: () => api<ChecksByFund[]>(`/api/v1/checks/reports/by-fund?${q({ from, to, ...dim })}`) })
  return (
    <>
      <ErrorAlert error={r.error} />
      <Table size="small" aria-label="Checks per fund">
        <TableHead><TableRow><TableCell>Fund</TableCell><TableCell align="right">Issued</TableCell><TableCell align="right">Released</TableCell><TableCell align="right">Cancelled</TableCell><TableCell align="right">Stale</TableCell><TableCell align="right">Outstanding at period end</TableCell></TableRow></TableHead>
        <TableBody>
          {(r.data ?? []).map((x) => (
            <TableRow key={x.fundCode}>
              <TableCell>{fundName(x.fundCode)}</TableCell><TableCell align="right">{x.prepared} · {peso(x.preparedAmount)}</TableCell><TableCell align="right">{x.released} · {peso(x.releasedAmount)}</TableCell>
              <TableCell align="right">{x.cancelled} · {peso(x.cancelledAmount)}</TableCell><TableCell align="right">{x.stale} · {peso(x.staleAmount)}</TableCell><TableCell align="right">{x.outstanding} · {peso(x.outstandingAmount)}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </>
  )
}

function RequirementView({ fund }: { fund: string }) {
  const fundName = useFundNames()
  const r = useQuery({ queryKey: ['cash-requirement', fund], queryFn: () => api<FundRequirement[]>(`/api/v1/checks/reports/cash-requirement?${q({ fund })}`) })
  return (
    <>
      <ErrorAlert error={r.error} />
      {(r.data ?? []).map((f) => (
        <Box key={f.fundCode} sx={{ mb: 3 }}>
          <Alert severity={f.shortfall > 0 ? 'warning' : 'success'} sx={{ mb: 1 }}>
            {fundName(f.fundCode)}: {peso(f.required)} required for approved vouchers without a check; bank book balance {peso(f.bankBalance)}{f.shortfall > 0 ? `; short by ${peso(f.shortfall)}` : ''}.
          </Alert>
          <Table size="small" aria-label={`Cash requirement ${f.fundCode}`}>
            <TableHead><TableRow><TableCell>DV no.</TableCell><TableCell>Date</TableCell><TableCell>Payee</TableCell><TableCell>Particulars</TableCell><TableCell align="right">Net payable</TableCell><TableCell align="right">Days waiting</TableCell><TableCell>Check</TableCell></TableRow></TableHead>
            <TableBody>
              {f.vouchers.map((v) => (
                <TableRow key={v.dvId}><TableCell sx={{ fontFamily: 'monospace' }}>{v.dvNo}</TableCell><TableCell>{formatDate(v.dvDate)}</TableCell><TableCell>{v.payee}</TableCell>
                  <TableCell>{v.particulars}</TableCell><TableCell align="right">{peso(v.net)}</TableCell><TableCell align="right">{v.daysWaiting}</TableCell><TableCell>{v.checkPrepared ? 'prepared' : '—'}</TableCell></TableRow>
              ))}
              {f.vouchers.length === 0 && <TableRow><TableCell colSpan={7}>No approved voucher awaiting payment.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </Box>
      ))}
    </>
  )
}

/** Cash Disbursement Record and Report of Cash Disbursed: petty cash and vouchers paid in cash (TOR 10.1.14(5), (13)). */
export function CashDisbursementReports() {
  const fundName = useFundNames()
  const accountNames = useAccountNames()
  const [from, setFrom] = useState(monthStart())
  const [to, setTo] = useState(today())
  const by = useReportBy(to)
  const dim = by.params
  const record = useQuery({ queryKey: ['cash-disbursement-record', from, to, dim], queryFn: () => api<CashDisbursementRecord>(`/api/v1/cash/reports/cash-disbursement-record?${q({ from, to, ...dim })}`) })
  const summary = useQuery({ queryKey: ['cash-disbursed', from, to, dim], queryFn: () => api<CashDisbursed>(`/api/v1/cash/reports/cash-disbursed?${q({ from, to, ...dim })}`) })
  return (
    <Box sx={{ mt: 4 }}>
      <Typography variant="h6">Cash disbursements</Typography>
      <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}><Dates from={from} to={to} onFrom={setFrom} onTo={setTo} />{by.field}<Button onClick={() => window.print()}>Print</Button></Stack>
      <ErrorAlert error={record.error ?? summary.error} />
      <CoverageNote coverage={record.data?.coverage} />
      <Typography variant="subtitle2">Cash Disbursement Record</Typography>
      <Table size="small" aria-label="Cash disbursement record" sx={{ mb: 2 }}>
        <TableHead><TableRow><TableCell>Paid from</TableCell><TableCell>Date</TableCell><TableCell>PCV / DV no.</TableCell><TableCell>Payee</TableCell><TableCell>Purpose</TableCell><TableCell>Account</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Cumulative</TableCell></TableRow></TableHead>
        <TableBody>
          {(record.data?.rows ?? []).map((x) => (
            <TableRow key={x.id} sx={{ opacity: x.status === 'CANCELLED' ? 0.5 : 1 }}>
              <TableCell>{x.source === 'VOUCHER' ? `Cash on hand ${x.book}` : `Petty cash ${x.book}`}</TableCell><TableCell>{formatDate(x.date)}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.reference}</TableCell><TableCell>{x.payee}</TableCell>
              <TableCell>{x.purpose}{x.status === 'CANCELLED' ? ' (cancelled)' : ''}</TableCell><TableCell><span style={{ fontFamily: 'monospace' }}>{x.accountCode}</span> {accountNames.get(x.accountCode) ?? ''}</TableCell>
              <TableCell align="right">{peso(x.amount)}</TableCell><TableCell align="right">{peso(x.runningTotal)}</TableCell>
            </TableRow>
          ))}
          {record.data?.rows.length === 0 && <TableRow><TableCell colSpan={8}>No cash paid out in the period.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Typography variant="subtitle2">Report of Cash Disbursed</Typography>
      <Table size="small" aria-label="Report of cash disbursed">
        <TableHead><TableRow><TableCell>Paid from</TableCell><TableCell>Account</TableCell><TableCell align="right">Vouchers</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
        <TableBody>
          {(summary.data?.rows ?? []).map((x) => (
            <TableRow key={x.source + x.book + x.accountCode}><TableCell>{x.source === 'VOUCHER' ? 'Vouchers paid in cash' : `Petty cash ${x.book}`} · {fundName(x.fundCode)}</TableCell><TableCell><span style={{ fontFamily: 'monospace' }}>{x.accountCode}</span> {accountNames.get(x.accountCode) ?? ''}</TableCell><TableCell align="right">{x.vouchers}</TableCell><TableCell align="right">{peso(x.amount)}</TableCell></TableRow>
          ))}
        </TableBody>
        {summary.data && <TableFooter><TableRow><TableCell colSpan={3}>Total</TableCell><TableCell align="right">{peso(summary.data.total)}</TableCell></TableRow></TableFooter>}
      </Table>
    </Box>
  )
}
