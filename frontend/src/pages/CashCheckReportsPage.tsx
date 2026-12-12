import { Alert, Box, Chip, Link, MenuItem, Stack, Table, TableBody, TableCell, TableFooter, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link as RouterLink } from 'react-router'
import { api } from '../api/client'
import type {
  BankAccount, CashDisbursementRecord, CashOnHandBook, CashReceiptsRecord, CashRecordBook, CheckAdaRecord, CheckCancelReport, CheckReleaseReport, CheckSignature, CheckStatusReport,
  CheckTimeMonitor, CollectionTransferBreakdown, PettyCashFundRecord, Ref,
} from '../api/types'
import { ErrorAlert, PageHeader, formatDate, readableCode, today } from '../app/components'
import { manilaTime } from '../app/DocumentHistory'
import { ledgerLink } from '../app/Drilldown'
import { useFundNames, useOfficeNames } from '../app/names'
import { PickField } from '../app/PickField'
import { PrintButton } from '../app/PrintDocument'
import { CoverageNote, useReportBy } from '../app/ReportBy'
import { peso } from './JournalsPage'

// Cash and check reports of TOR 10.1.14 (1)–(14) and the breakdown of transfers of collections (TOR 10.1.15), for any
// period, by bank account, fund and office; the COA forms print from here, and every table exports from the header.

type Params = Record<string, string>
const q = (o: Params) => new URLSearchParams(Object.entries(o).filter(([, v]) => v)).toString()
const yearStart = () => `${today().slice(0, 4)}-01-01`
const hrs = (h: number | null | undefined) => (h === null || h === undefined ? '—' : `${h} h`)
const amt = (v: number | null | undefined) => (v === null || v === undefined ? '' : peso(v))
const signed = (s: CheckSignature[]) => s.map((x) => `${x.role.toLowerCase()}: ${x.signedBy}`).join('; ')

/** Which filters each report takes, and the COA form it prints on (if any). */
interface ReportDef { id: string; label: string; tor: string; period?: boolean; bank?: 'optional' | 'required'; fund?: boolean; by?: boolean; book?: 'pcf' | 'cash'; form?: string }

const REPORTS: ReportDef[] = [
  { id: 'status', label: 'Check status report', tor: '10.1.14(9)', period: true, bank: 'optional', fund: true, by: true },
  { id: 'cancelled', label: 'Spoiled, returned and cancelled checks', tor: '10.1.14(6)', period: true, bank: 'optional', fund: true, by: true },
  { id: 'available', label: 'Checks available for release', tor: '10.1.14(7)', bank: 'optional', fund: true, by: true },
  { id: 'notyet', label: 'Checks not yet available for release', tor: '10.1.14(8)', bank: 'optional', fund: true, by: true },
  { id: 'times', label: 'Check time monitoring per user', tor: '10.1.14(10), (11)', period: true, bank: 'optional', fund: true, by: true },
  { id: 'ckada', label: 'Checks and ADA Disbursements Record (CkADADRec)', tor: '10.1.14(14)', period: true, bank: 'required', form: 'CHECK_DISBURSEMENTS_RECORD' },
  { id: 'crrec', label: 'Cash Receipts and Deposits Record (CRRec)', tor: '10.1.14(11)', period: true, fund: true, by: true, form: 'CASH_RECEIPTS_RECORD' },
  { id: 'cdrec', label: 'Cash Disbursements Record (CDRec) of cash on hand', tor: '10.1.14(13)', period: true, book: 'cash', form: 'CASH_DISBURSEMENTS_RECORD' },
  { id: 'rcdisb', label: 'Report of Cash Disbursements (RCDisb)', tor: '10.1.14(5)', period: true, fund: true, by: true, form: 'REPORT_OF_CASH_DISBURSEMENTS' },
  { id: 'pcfrec', label: 'Petty Cash Fund Record (PCFRec)', tor: '10.1.14(12)', period: true, book: 'pcf', form: 'PETTY_CASH_FUND_RECORD' },
  { id: 'transfers', label: 'Breakdown of fund transfers of collections', tor: '10.1.15', period: true, by: true },
]

export function CashCheckReportsPage() {
  const fundName = useFundNames()
  const banks = useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') }).data ?? []
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') }).data ?? []
  const books = useQuery({ queryKey: ['cash-record-books'], queryFn: () => api<CashRecordBook[]>('/api/v1/cash/records/books') }).data ?? []
  const [id, setId] = useState('status')
  const [from, setFrom] = useState(yearStart())
  const [to, setTo] = useState(today())
  const [bankId, setBankId] = useState('')
  const [fund, setFund] = useState('')
  const [book, setBook] = useState('')
  const by = useReportBy(to)
  const r = REPORTS.find((x) => x.id === id)!
  const bank = banks.find((b) => b.id === bankId)
  const pickedBook = books.find((b) => `${b.kind}:${b.code}:${b.fundCode}` === book)
  const shownBooks = books.filter((b) => (r.book === 'pcf' ? b.kind === 'PETTY_CASH' : b.kind === 'CASH_ON_HAND'))
  const filters: Params = { ...(r.bank && bankId ? { bankAccountId: bankId } : {}), ...(r.fund && fund ? { fund } : {}), ...(r.by ? by.params : {}) }
  const ready = (r.bank !== 'required' || !!bankId) && (!r.book || !!pickedBook)
  // the COA form's parameters, as the document types take them
  const formParams: Params = { ...(r.fund && fund ? { fund } : {}), ...(r.by ? by.params : {}) }
  if (r.id === 'ckada' && bank) formParams.bank = bank.code
  if (r.id === 'pcfrec' && pickedBook) formParams.fund = pickedBook.code
  if (r.id === 'cdrec' && pickedBook) Object.assign(formParams, { book: pickedBook.code, fund: pickedBook.fundCode })
  return (
    <>
      <PageHeader title="Cash and check reports"
        subtitle="The treasury's reports for any period: check status and time monitoring, the checks spoiled, returned or cancelled, the COA cash records, and how collections were transferred to each fund."
        actions={r.form && ready ? <PrintButton type={r.form} docRef={`${from}:${to}`} params={formParams} label="Print COA form" title={r.label} /> : undefined} />
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center', displayPrint: 'none' }}>
        <PickField size="small" label="Report" value={id} onChange={(e) => { setId(e.target.value); setBook('') }} sx={{ minWidth: 360 }}>
          {REPORTS.map((x) => <MenuItem key={x.id} value={x.id}>{x.label}</MenuItem>)}
        </PickField>
        {r.period && <>
          <TextField type="date" size="small" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="date" size="small" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        </>}
        {r.bank && (
          <PickField size="small" label="Bank account" value={bankId} onChange={(e) => setBankId(e.target.value)} sx={{ minWidth: 240 }} required={r.bank === 'required'}>
            {r.bank === 'optional' && <MenuItem value="">All accounts</MenuItem>}
            {banks.map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName}</MenuItem>)}
          </PickField>
        )}
        {r.fund && (
          <PickField size="small" label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 160 }}>
            <MenuItem value="">All funds</MenuItem>{funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
          </PickField>
        )}
        {r.book && (
          <PickField size="small" label={r.book === 'pcf' ? 'Petty cash fund' : 'Cash on hand'} value={book} onChange={(e) => setBook(e.target.value)} sx={{ minWidth: 260 }} required>
            {shownBooks.map((b) => <MenuItem key={`${b.kind}:${b.code}:${b.fundCode}`} value={`${b.kind}:${b.code}:${b.fundCode}`}>{b.name} · {fundName(b.fundCode)}</MenuItem>)}
          </PickField>
        )}
        {r.by && by.field}
      </Stack>
      <Typography variant="caption" color="text.secondary" component="div" sx={{ mb: 1 }}>TOR {r.tor}{r.form ? ' · prints on the COA form (GAM Vol. II)' : ''}</Typography>
      {!ready && <Alert severity="info">Choose the {r.bank === 'required' ? 'bank account' : r.book === 'pcf' ? 'petty cash fund' : 'cash on hand'}.</Alert>}
      {ready && id === 'status' && <StatusView p={{ from, to, ...filters }} />}
      {ready && id === 'cancelled' && <CancelledView p={{ from, to, ...filters }} />}
      {ready && id === 'available' && <ReleaseView path="available-for-release" label="Checks available for release" p={filters} />}
      {ready && id === 'notyet' && <ReleaseView path="not-yet-available-for-release" label="Checks not yet available for release" p={filters} />}
      {ready && id === 'times' && <TimesView p={{ from, to, ...filters }} />}
      {ready && id === 'ckada' && <CkAdaView p={{ bankAccountId: bankId, from, to }} />}
      {ready && id === 'crrec' && <ReceiptsView p={{ from, to, ...filters }} />}
      {ready && id === 'cdrec' && pickedBook && <CashBookView p={{ cashAccount: pickedBook.code, fund: pickedBook.fundCode, from, to }} />}
      {ready && id === 'rcdisb' && <RcDisbView p={{ from, to, ...filters }} />}
      {ready && id === 'pcfrec' && pickedBook && <PettyCashView p={{ pettyCashFund: pickedBook.code, from, to }} />}
      {ready && id === 'transfers' && <TransfersView p={{ from, to, ...(r.by ? by.params : {}) }} />}
    </>
  )
}

function useReport<T>(path: string, p: Params) {
  return useQuery({ queryKey: ['cash-check-report', path, p], queryFn: () => api<T>(`${path}?${q(p)}`) })
}

function CheckRef({ bank, no }: { bank: string; no: string }) {
  return <span style={{ fontFamily: 'monospace' }}>{bank} {no}</span>
}

function StatusView({ p }: { p: Params }) {
  const r = useReport<CheckStatusReport>('/api/v1/checks/reports/status', p)
  return (
    <>
      <ErrorAlert error={r.error} />
      <CoverageNote coverage={r.data?.coverage} />
      {r.data && (
        <>
          <Stack direction="row" sx={{ gap: 1, flexWrap: 'wrap', mb: 2 }}>
            {r.data.totals.map((t) => <Chip key={t.category} label={`${t.label}: ${t.checks} · ${peso(t.amount)}`} variant={t.checks ? 'filled' : 'outlined'} />)}
          </Stack>
          <Table size="small" aria-label="Check status report">
            <TableHead><TableRow><TableCell>Check</TableCell><TableCell>Date</TableCell><TableCell>DV no.</TableCell><TableCell>Payee</TableCell><TableCell>Office</TableCell><TableCell align="right">Amount</TableCell><TableCell>Status at period end</TableCell><TableCell>Released</TableCell><TableCell>Negotiated</TableCell><TableCell align="right">Days outstanding</TableCell></TableRow></TableHead>
            <TableBody>
              {r.data.rows.map((x) => (
                <TableRow key={x.checkId}>
                  <TableCell><CheckRef bank={x.bankAccountCode} no={x.checkNo} /></TableCell><TableCell>{formatDate(x.checkDate)}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.dvNo}</TableCell>
                  <TableCell>{x.payee}</TableCell><TableCell>{x.office}</TableCell><TableCell align="right">{peso(x.amount)}</TableCell>
                  <TableCell>{r.data!.totals.find((t) => t.category === x.category)?.label ?? x.category}{x.note ? ` · ${x.note}` : ''}</TableCell>
                  <TableCell>{x.releasedAt ? `${manilaTime(x.releasedAt)}${x.releasedTo ? ` to ${x.releasedTo}` : ''}` : ''}</TableCell><TableCell>{x.clearedOn ? formatDate(x.clearedOn) : ''}</TableCell>
                  <TableCell align="right">{x.daysOutstanding || ''}</TableCell>
                </TableRow>
              ))}
              {r.data.rows.length === 0 && <TableRow><TableCell colSpan={10}>No checks dated in the period.</TableCell></TableRow>}
            </TableBody>
            <TableFooter><TableRow><TableCell colSpan={5}>{r.data.checks} check(s)</TableCell><TableCell align="right">{peso(r.data.amount)}</TableCell><TableCell colSpan={4} /></TableRow></TableFooter>
          </Table>
        </>
      )}
    </>
  )
}

function CancelledView({ p }: { p: Params }) {
  const r = useReport<CheckCancelReport>('/api/v1/checks/reports/spoiled-returned-cancelled', p)
  return (
    <>
      <ErrorAlert error={r.error} />
      <CoverageNote coverage={r.data?.coverage} />
      {r.data && (
        <>
          <Stack direction="row" sx={{ gap: 1, flexWrap: 'wrap', mb: 2 }}>{r.data.totals.map((t) => <Chip key={t.category} label={`${t.label}: ${t.checks} · ${peso(t.amount)}`} />)}</Stack>
          <Table size="small" aria-label="Spoiled, returned and cancelled checks">
            <TableHead><TableRow><TableCell>Kind</TableCell><TableCell>Check</TableCell><TableCell>Date</TableCell><TableCell>DV no.</TableCell><TableCell>Payee</TableCell><TableCell align="right">Amount</TableCell><TableCell>Reason</TableCell><TableCell>Requested by</TableCell><TableCell>Approved by</TableCell></TableRow></TableHead>
            <TableBody>
              {r.data.rows.map((x) => (
                <TableRow key={x.checkId}>
                  <TableCell>{r.data!.totals.find((t) => t.category === x.kind)?.label ?? x.kind}{x.status === 'CANCEL_PENDING' ? ' (awaiting approval)' : ''}</TableCell>
                  <TableCell><CheckRef bank={x.bankAccountCode} no={x.checkNo} /></TableCell><TableCell>{formatDate(x.checkDate)}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.dvNo}</TableCell>
                  <TableCell>{x.payee}</TableCell><TableCell align="right">{peso(x.amount)}</TableCell><TableCell>{x.reason}</TableCell>
                  <TableCell>{x.requestedBy}{x.requestedAt ? `, ${manilaTime(x.requestedAt)}` : ''}</TableCell><TableCell>{x.approvedBy}{x.approvedAt ? `, ${manilaTime(x.approvedAt)}` : ''}</TableCell>
                </TableRow>
              ))}
              {r.data.rows.length === 0 && <TableRow><TableCell colSpan={9}>No check spoiled, returned or cancelled in the period.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}

function ReleaseView({ path, label, p }: { path: string; label: string; p: Params }) {
  const r = useReport<CheckReleaseReport>(`/api/v1/checks/reports/${path}`, p)
  return (
    <>
      <ErrorAlert error={r.error} />
      <CoverageNote coverage={r.data?.coverage} />
      {r.data && (
        <Table size="small" aria-label={label}>
          <TableHead><TableRow><TableCell>Check</TableCell><TableCell>Date</TableCell><TableCell>DV no.</TableCell><TableCell>Payee</TableCell><TableCell>Office</TableCell><TableCell align="right">Amount</TableCell><TableCell>Prepared by</TableCell><TableCell>Signatories (in order)</TableCell><TableCell>{path.startsWith('not') ? 'Waiting for' : 'Available since'}</TableCell><TableCell align="right">Days</TableCell></TableRow></TableHead>
          <TableBody>
            {r.data.rows.map((x) => (
              <TableRow key={x.checkId}>
                <TableCell><CheckRef bank={x.bankAccountCode} no={x.checkNo} /></TableCell><TableCell>{formatDate(x.checkDate)}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.dvNo}</TableCell>
                <TableCell>{x.payee}</TableCell><TableCell>{x.office}</TableCell><TableCell align="right">{peso(x.amount)}</TableCell><TableCell>{x.preparedBy}</TableCell>
                <TableCell>{signed(x.signatures) || '—'}</TableCell><TableCell>{x.reason ?? (x.since ? manilaTime(x.since) : '')}</TableCell><TableCell align="right">{x.daysWaiting}</TableCell>
              </TableRow>
            ))}
            {r.data.rows.length === 0 && <TableRow><TableCell colSpan={10}>None.</TableCell></TableRow>}
          </TableBody>
          <TableFooter><TableRow><TableCell colSpan={5}>{r.data.checks} check(s) as of {formatDate(r.data.asOf)}</TableCell><TableCell align="right">{peso(r.data.amount)}</TableCell><TableCell colSpan={4} /></TableRow></TableFooter>
        </Table>
      )}
    </>
  )
}

function TimesView({ p }: { p: Params }) {
  const r = useReport<CheckTimeMonitor>('/api/v1/checks/reports/time-monitoring', p)
  const d = r.data
  return (
    <>
      <ErrorAlert error={r.error} />
      <CoverageNote coverage={d?.coverage} />
      {d && (
        <>
          {d.targetHours === null
            ? <Alert severity="info" sx={{ mb: 2 }}>No target time is set (Administration › Configuration, setting “Target time for a check”), so no check is measured against one.</Alert>
            : <Typography sx={{ mb: 1 }}>Target: a check released within <b>{d.targetHours} {d.targetBasis === 'WORKING_HOURS' ? 'working hours' : 'hours'}</b> of its voucher’s approval
              {d.targetBasis === 'WORKING_HOURS' ? ', counting office hours on working days only (the approved office hours and holidays)' : ''}. The setting can be changed under Configuration.</Typography>}
          <Typography variant="subtitle2">Per user</Typography>
          <Table size="small" aria-label="Check time per user" sx={{ mb: 2 }}>
            <TableHead><TableRow><TableCell>Prepared by</TableCell><TableCell align="right">Checks</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Approval → check</TableCell><TableCell align="right">Check → signed</TableCell><TableCell align="right">Signed → released</TableCell><TableCell align="right">In all</TableCell><TableCell align="right">Not yet released</TableCell><TableCell align="right">Over target</TableCell><TableCell align="right">Within target</TableCell></TableRow></TableHead>
            <TableBody>
              {[...d.users, { ...d.overall, preparedBy: 'All users' }].map((u) => (
                <TableRow key={u.preparedBy} sx={u.preparedBy === 'All users' ? { '& td': { fontWeight: 600 } } : undefined}>
                  <TableCell>{u.preparedBy}</TableCell><TableCell align="right">{u.checks}</TableCell><TableCell align="right">{peso(u.amount)}</TableCell>
                  <TableCell align="right">{hrs(u.avgHoursToPrepare)}</TableCell><TableCell align="right">{hrs(u.avgHoursToSign)}</TableCell><TableCell align="right">{hrs(u.avgHoursToRelease)}</TableCell>
                  <TableCell align="right">{hrs(u.avgTotalHours)}</TableCell><TableCell align="right">{u.notYetReleased}</TableCell><TableCell align="right">{u.overTarget}</TableCell>
                  <TableCell align="right">{u.percentWithinTarget === null ? '—' : `${u.percentWithinTarget}%`}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          <Typography variant="subtitle2">Each check</Typography>
          <Table size="small" aria-label="Check times">
            <TableHead><TableRow><TableCell>Check</TableCell><TableCell>DV no.</TableCell><TableCell>Payee</TableCell><TableCell>Prepared by</TableCell><TableCell>Voucher approved</TableCell><TableCell>Prepared</TableCell><TableCell>Signatories</TableCell><TableCell>Released</TableCell><TableCell align="right">Hours</TableCell>{d.targetBasis === 'WORKING_HOURS' && <TableCell align="right">Working hours</TableCell>}<TableCell>Target</TableCell></TableRow></TableHead>
            <TableBody>
              {d.checks.map((x) => (
                <TableRow key={x.checkId}>
                  <TableCell><CheckRef bank={x.bankAccountCode} no={x.checkNo} /></TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.dvNo}</TableCell><TableCell>{x.payee}</TableCell><TableCell>{x.preparedBy}</TableCell>
                  <TableCell>{x.voucherApprovedAt ? manilaTime(x.voucherApprovedAt) : ''}</TableCell><TableCell>{manilaTime(x.preparedAt)}</TableCell><TableCell>{signed(x.signatures)}</TableCell>
                  <TableCell>{x.releasedAt ? manilaTime(x.releasedAt) : 'not yet'}</TableCell><TableCell align="right">{hrs(x.totalHours)}</TableCell>
                  {d.targetBasis === 'WORKING_HOURS' && <TableCell align="right">{hrs(x.workingHours)}</TableCell>}
                  <TableCell>{x.withinTarget === null ? '' : x.withinTarget ? 'met' : <b>over</b>}</TableCell>
                </TableRow>
              ))}
              {d.checks.length === 0 && <TableRow><TableCell colSpan={10}>No checks prepared in the period.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}

function CkAdaView({ p }: { p: Params }) {
  const fundName = useFundNames()
  const r = useReport<CheckAdaRecord>('/api/v1/checks/reports/check-ada-record', p)
  const d = r.data
  return (
    <>
      <ErrorAlert error={r.error} />
      {d && (
        <>
          <Typography variant="subtitle1">{d.bankAccountCode} {d.bankName} · {fundName(d.fundCode)} · {formatDate(d.from)} – {formatDate(d.to)}</Typography>
          <Table size="small" aria-label="Checks and ADA disbursements record">
            <TableHead><TableRow><TableCell>Date</TableCell><TableCell>DV / reference</TableCell><TableCell>Check no.</TableCell><TableCell>Released</TableCell><TableCell>Payee</TableCell><TableCell>Nature of payment</TableCell><TableCell>Signatories</TableCell><TableCell align="right">Deposits</TableCell><TableCell align="right">Checks issued</TableCell><TableCell align="right">ADA / transfers out</TableCell><TableCell align="right">Balance</TableCell></TableRow></TableHead>
            <TableBody>
              <TableRow><TableCell>{formatDate(d.from)}</TableCell><TableCell colSpan={9}>Balance brought forward</TableCell><TableCell align="right">{peso(d.opening)}</TableCell></TableRow>
              {d.rows.map((x, i) => (
                <TableRow key={x.checkId ?? `${x.dvNo}-${i}`} sx={{ opacity: x.status === 'CANCELLED' ? 0.5 : 1 }}>
                  <TableCell>{formatDate(x.date)}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.dvNo}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.checkNo}</TableCell>
                  <TableCell>{x.releasedOn ? formatDate(x.releasedOn) : ''}</TableCell><TableCell>{x.payee}</TableCell>
                  <TableCell>{x.status === 'PER_BOOKS'
                    ? <Link component={RouterLink} to={ledgerLink(d.glAccountCode, d.from, d.to, { fund: d.fundCode })}>{x.nature}</Link>
                    : <>{x.nature}{x.status === 'CANCELLED' ? ' (cancelled)' : ''}</>}</TableCell>
                  <TableCell>{x.signatories}</TableCell>
                  <TableCell align="right">{amt(x.deposit)}</TableCell><TableCell align="right">{amt(x.check)}</TableCell><TableCell align="right">{amt(x.ada)}</TableCell><TableCell align="right">{peso(x.balance)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
            <TableFooter><TableRow><TableCell colSpan={7}>Totals; closing balance per books</TableCell><TableCell align="right">{peso(d.deposits)}</TableCell><TableCell align="right">{peso(d.checks)}</TableCell><TableCell align="right">{peso(d.adas)}</TableCell><TableCell align="right">{peso(d.closing)}</TableCell></TableRow></TableFooter>
          </Table>
        </>
      )}
    </>
  )
}

function ReceiptsView({ p }: { p: Params }) {
  const r = useReport<CashReceiptsRecord>('/api/v1/cash/records/cash-receipts', p)
  return (
    <>
      <ErrorAlert error={r.error} />
      <CoverageNote coverage={r.data?.coverage} />
      {r.data?.officers.length === 0 && <Alert severity="info">No receipts or deposits in the period.</Alert>}
      {r.data?.officers.map((o) => (
        <Box key={o.accountableOfficer} sx={{ mb: 3 }}>
          <Typography variant="subtitle1">{o.accountableOfficer}</Typography>
          <Table size="small" aria-label={`Cash receipts record ${o.accountableOfficer}`}>
            <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Receipt / deposit slip</TableCell><TableCell>Payor</TableCell><TableCell>Account</TableCell><TableCell>Nature</TableCell><TableCell align="right">Collection</TableCell><TableCell align="right">Deposit</TableCell><TableCell align="right">Undeposited</TableCell></TableRow></TableHead>
            <TableBody>
              <TableRow><TableCell colSpan={7}>Undeposited at the start</TableCell><TableCell align="right">{peso(o.opening)}</TableCell></TableRow>
              {o.rows.map((x) => (
                <TableRow key={`${x.kind}-${x.id}`} sx={{ opacity: x.status === 'CANCELLED' ? 0.5 : 1 }}>
                  <TableCell>{formatDate(x.date)}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.reference}</TableCell><TableCell>{x.payor}</TableCell>
                  <TableCell sx={{ fontFamily: 'monospace' }}>{x.accountCodes}</TableCell><TableCell>{x.nature}{x.status === 'CANCELLED' ? ' (cancelled)' : ''}</TableCell>
                  <TableCell align="right">{amt(x.collection)}</TableCell><TableCell align="right">{amt(x.deposit)}</TableCell><TableCell align="right">{peso(x.undeposited)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
            <TableFooter><TableRow><TableCell colSpan={5}>Totals</TableCell><TableCell align="right">{peso(o.collected)}</TableCell><TableCell align="right">{peso(o.deposited)}</TableCell><TableCell align="right">{peso(o.closing)}</TableCell></TableRow></TableFooter>
          </Table>
        </Box>
      ))}
    </>
  )
}

function CashBookView({ p }: { p: Params }) {
  const r = useReport<CashOnHandBook>('/api/v1/cash/records/cash-book', p)
  const d = r.data
  return (
    <>
      <ErrorAlert error={r.error} />
      {d && (
        <Table size="small" aria-label="Cash disbursements record">
          <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Reference</TableCell><TableCell>Payee</TableCell><TableCell>Account</TableCell><TableCell>Nature</TableCell><TableCell align="right">Received</TableCell><TableCell align="right">Paid</TableCell><TableCell align="right">Balance</TableCell></TableRow></TableHead>
          <TableBody>
            <TableRow><TableCell colSpan={7}>Balance brought forward</TableCell><TableCell align="right">{peso(d.opening)}</TableCell></TableRow>
            {d.rows.map((x, i) => (
              <TableRow key={x.id ?? i}>
                <TableCell>{formatDate(x.date)}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.reference}</TableCell><TableCell>{x.payee}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.accountCode}</TableCell>
                <TableCell>{x.nature}</TableCell><TableCell align="right">{amt(x.received)}</TableCell><TableCell align="right">{amt(x.paid)}</TableCell><TableCell align="right">{peso(x.balance)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
          <TableFooter><TableRow><TableCell colSpan={5}>Totals</TableCell><TableCell align="right">{peso(d.received)}</TableCell><TableCell align="right">{peso(d.paid)}</TableCell><TableCell align="right">{peso(d.closing)}</TableCell></TableRow></TableFooter>
        </Table>
      )}
    </>
  )
}

/** Report of Cash Disbursements (COA App. 41): the cash vouchers and petty cash vouchers paid in the period, as printed
 *  (cancelled vouchers are left out of the form and its total); the voucher opens the DV, the account its ledger. */
function RcDisbView({ p }: { p: Params }) {
  const r = useReport<CashDisbursementRecord>('/api/v1/cash/reports/cash-disbursement-record', p)
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const d = r.data
  const rows = (d?.rows ?? []).filter((x) => x.status !== 'CANCELLED')
  return (
    <>
      <ErrorAlert error={r.error} />
      <CoverageNote coverage={d?.coverage} />
      {d && (
        <Table size="small" aria-label="Report of cash disbursements">
          <TableHead><TableRow><TableCell>Date</TableCell><TableCell>DV / payroll no.</TableCell><TableCell>Responsibility center</TableCell><TableCell>Payee</TableCell><TableCell>Account</TableCell><TableCell>Nature of payment</TableCell><TableCell>Fund</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
          <TableBody>
            {rows.length === 0 && <TableRow><TableCell colSpan={8}>No cash disbursements in the period.</TableCell></TableRow>}
            {rows.map((x) => (
              <TableRow key={x.id}>
                <TableCell>{formatDate(x.date)}</TableCell>
                <TableCell sx={{ fontFamily: 'monospace' }}>{x.dvId ? <Link component={RouterLink} to={`/payables?id=${x.dvId}`}>{x.reference}</Link> : x.reference}</TableCell>
                <TableCell>{officeName(x.officeCode)}</TableCell>
                <TableCell>{x.payee}</TableCell>
                <TableCell sx={{ fontFamily: 'monospace' }}><Link component={RouterLink} to={ledgerLink(x.accountCode, d.from, d.to, { fund: x.fundCode, params: p })} aria-label={`General ledger of ${x.accountCode}`}>{x.accountCode}</Link></TableCell>
                <TableCell>{x.purpose}{x.source === 'PETTY_CASH' ? <Chip size="small" label="Petty cash" sx={{ ml: 1 }} /> : null}</TableCell>
                <TableCell>{fundName(x.fundCode)}</TableCell>
                <TableCell align="right">{peso(x.amount)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
          <TableFooter><TableRow><TableCell colSpan={7}>Total ({rows.length} {rows.length === 1 ? 'payment' : 'payments'})</TableCell><TableCell align="right">{peso(d.total)}</TableCell></TableRow></TableFooter>
        </Table>
      )}
    </>
  )
}

function PettyCashView({ p }: { p: Params }) {
  const r = useReport<PettyCashFundRecord>('/api/v1/cash/records/petty-cash', p)
  const d = r.data
  return (
    <>
      <ErrorAlert error={r.error} />
      {d && (
        <>
          <Typography variant="subtitle1">{d.fundName} · custodian {d.custodian} · imprest {peso(d.imprest)}</Typography>
          <Table size="small" aria-label="Petty cash fund record" sx={{ mb: 2 }}>
            <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Reference</TableCell><TableCell>Payee</TableCell><TableCell>Nature</TableCell><TableCell>Account</TableCell><TableCell align="right">Cash advance received</TableCell><TableCell align="right">Disbursements</TableCell><TableCell align="right">Balance</TableCell></TableRow></TableHead>
            <TableBody>
              <TableRow><TableCell colSpan={7}>Balance brought forward</TableCell><TableCell align="right">{peso(d.opening)}</TableCell></TableRow>
              {d.rows.map((x, i) => (
                <TableRow key={x.id ?? i} sx={{ opacity: x.status === 'CANCELLED' ? 0.5 : 1 }}>
                  <TableCell>{formatDate(x.date)}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{x.reference}</TableCell><TableCell>{x.payee}</TableCell><TableCell>{x.nature}</TableCell>
                  <TableCell sx={{ fontFamily: 'monospace' }}>{x.accountCode}</TableCell><TableCell align="right">{amt(x.received)}</TableCell><TableCell align="right">{amt(x.paid)}</TableCell><TableCell align="right">{peso(x.balance)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
            <TableFooter><TableRow><TableCell colSpan={5}>Totals</TableCell><TableCell align="right">{peso(d.received)}</TableCell><TableCell align="right">{peso(d.paid)}</TableCell><TableCell align="right">{peso(d.closing)}</TableCell></TableRow></TableFooter>
          </Table>
          <Typography variant="subtitle2">Disbursements by account</Typography>
          <Table size="small" aria-label="Petty cash disbursements by account">
            <TableHead><TableRow><TableCell>Account</TableCell><TableCell align="right">Vouchers</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
            <TableBody>{d.byAccount.map((a) => <TableRow key={a.accountCode}><TableCell sx={{ fontFamily: 'monospace' }}>{a.accountCode}</TableCell><TableCell align="right">{a.vouchers}</TableCell><TableCell align="right">{peso(a.amount)}</TableCell></TableRow>)}</TableBody>
          </Table>
        </>
      )}
    </>
  )
}

function TransfersView({ p }: { p: Params }) {
  const fundName = useFundNames()
  const r = useReport<CollectionTransferBreakdown>('/api/v1/cash/records/collection-transfers', p)
  const d = r.data
  return (
    <>
      <ErrorAlert error={r.error} />
      <CoverageNote coverage={d?.coverage} />
      {d && (
        <>
          <Typography sx={{ mb: 1 }}>
            Shares of sales collections: {Object.entries(d.legalShares).map(([f, s]) => `${fundName(f)} ${Math.round(s * 10000) / 100}%`).join(', ')} ({d.basis}).
            {!d.salesIncluded && ' Sales collections are not available here.'}
          </Typography>
          {(d.gameRatios ?? []).length > 0 && (
            <>
              <Typography variant="subtitle2">Approved ratios per game (sales collections are allocated by these)</Typography>
              <Table size="small" aria-label="Ratios per game" sx={{ mb: 2 }}>
                <TableHead><TableRow><TableCell>Game</TableCell><TableCell>Product line</TableCell>
                  {Object.keys(d.legalShares).map((f) => <TableCell key={f} align="right">{fundName(f)}</TableCell>)}<TableCell>Authority</TableCell></TableRow></TableHead>
                <TableBody>
                  {d.gameRatios!.map((g) => (
                    <TableRow key={g.game}>
                      <TableCell>{g.gameName}</TableCell><TableCell>{g.productLine ? readableCode(g.productLine) : ''}</TableCell>
                      {Object.keys(d.legalShares).map((f) => <TableCell key={f} align="right">{g.fundShares[f] == null ? '' : `${Math.round(g.fundShares[f] * 10000) / 100}%`}</TableCell>)}
                      <TableCell>{g.basis ?? ''}</TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </>
          )}
          <Table size="small" aria-label="Breakdown of fund transfers of collections" sx={{ mb: 3 }}>
            <TableHead><TableRow><TableCell>Collecting account</TableCell><TableCell>Collections</TableCell><TableCell>For fund</TableCell><TableCell align="right">Share</TableCell><TableCell align="right">Share of sales</TableCell><TableCell align="right">Collected</TableCell><TableCell align="right">Transferred</TableCell><TableCell align="right">Awaiting approval</TableCell><TableCell align="right">Still to transfer</TableCell><TableCell>To account</TableCell></TableRow></TableHead>
            <TableBody>
              {d.sources.flatMap((s) => s.lines.map((l, i) => (
                <TableRow key={`${s.account}-${l.kind}-${l.fundCode}`}>
                  <TableCell>{i === 0 ? <>{s.account} · {s.bankName}{s.office ? ` · ${s.office}` : ''}</> : ''}</TableCell>
                  <TableCell>{l.kind === 'SALES' ? 'Sales (allocated)' : 'Other collections'}</TableCell><TableCell>{fundName(l.fundCode)}</TableCell>
                  <TableCell align="right">{l.legalShare === null ? '' : `${Math.round(l.legalShare * 10000) / 100}%`}</TableCell><TableCell align="right">{amt(l.legalAmount)}</TableCell>
                  <TableCell align="right">{peso(l.collected)}</TableCell><TableCell align="right">{peso(l.transferred)}</TableCell><TableCell align="right">{peso(l.pending)}</TableCell>
                  <TableCell align="right">{l.remaining > 0 ? <b>{peso(l.remaining)}</b> : peso(l.remaining)}</TableCell>
                  <TableCell>{l.destinationAccounts ?? (l.suggestedAccount ? `suggested: ${l.suggestedAccount}` : '')}</TableCell>
                </TableRow>
              )))}
              {d.sources.length === 0 && <TableRow><TableCell colSpan={10}>No collections or transfers in the period.</TableCell></TableRow>}
            </TableBody>
            <TableFooter><TableRow><TableCell colSpan={5}>Totals</TableCell><TableCell align="right">{peso(d.salesCollected + d.otherCollected)}</TableCell><TableCell align="right">{peso(d.transferred)}</TableCell><TableCell align="right">{peso(d.pending)}</TableCell><TableCell align="right">{peso(d.remaining)}</TableCell><TableCell /></TableRow></TableFooter>
          </Table>
          <Typography variant="subtitle2">Transfer documents</Typography>
          <Table size="small" aria-label="Transfer documents">
            <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Reference</TableCell><TableCell>Kind</TableCell><TableCell>From</TableCell><TableCell>To</TableCell><TableCell>Fund</TableCell><TableCell align="right">Amount</TableCell><TableCell>Status</TableCell><TableCell>Journal</TableCell></TableRow></TableHead>
            <TableBody>
              {d.transfers.map((t) => (
                <TableRow key={t.id}>
                  <TableCell>{formatDate(t.date)}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{t.reference}</TableCell><TableCell>{t.kind === 'SALES' ? 'Allocated sales collections' : 'Fund transfer'}</TableCell>
                  <TableCell>{t.sourceAccount}</TableCell><TableCell>{t.destinationAccount}</TableCell><TableCell>{fundName(t.fundCode)}</TableCell><TableCell align="right">{peso(t.amount)}</TableCell>
                  <TableCell>{t.status === 'POSTED' ? 'Posted' : 'Awaiting approval'}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{t.journalNo}</TableCell>
                </TableRow>
              ))}
              {d.transfers.length === 0 && <TableRow><TableCell colSpan={9}>No transfers in the period.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}
