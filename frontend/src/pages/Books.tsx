import { Alert, Box, Button, Checkbox, Chip, FormControlLabel, MenuItem, Stack, Table, TableBody, TableCell, TableFooter, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { alpha } from '@mui/material/styles'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { api } from '../api/client'
import type { AccountTrend, FiscalYear, GeneralJournalReport, PostClosingTrialBalance, Ref, SubledgerDetail, SubledgerSummary, VarianceReport } from '../api/types'
import { ErrorAlert, formatDate, readableCode, today } from '../app/components'
import { PrintButton, PrintDialog } from '../app/PrintDocument'
import { CoverageNote, useReportBy } from '../app/ReportBy'
import { ACCOUNTS, AccountField } from '../app/AccountField'
import { MODULE_NAMES, moduleName, peso } from './JournalsPage'
import { PickField } from '../app/PickField'

// Books and ledgers (MP-5.6-02, 5.6-03, 5.6-05, 5.6-14, 5.6-16): General Journal, subsidiary ledgers, post-closing
// trial balance, account trend and the variance report (MP-5.6-20). All come from posted journals.

const yearStart = () => `${today().slice(0, 4)}-01-01`

/** A book of accounts: its dates, and whether it can be printed for one fund, the offices under a unit, or a control account. */
interface BookOfAccounts {
  type: string
  label: string
  dates: 'period' | 'asOf'
  fund?: boolean
  offices?: boolean
  /** The General Ledger for one account (optional), or the Subsidiary Ledger's control account and subledger. */
  account?: 'optional' | 'subsidiary'
  params?: Record<string, string>
}

/**
 * The books of accounts (TOR 1.16; COA GAM Vol. II; BIR RR 9-2009, RMC 5-2021 Annex B), each in full: printed through its
 * approved template and saved as CSV, and as Excel where the template carries COA's form.
 */
const BOOKS: BookOfAccounts[] = [
  { type: 'BOOK_GENERAL_JOURNAL', label: 'General Journal (every entry)', dates: 'period', fund: true, offices: true },
  { type: 'BOOK_GENERAL_JOURNAL', label: 'General Journal (entries not in the cash journals)', dates: 'period', fund: true, offices: true, params: { others: 'true' } },
  { type: 'BOOK_CASH_RECEIPTS_JOURNAL', label: 'Cash Receipts Journal', dates: 'period', fund: true, offices: true },
  { type: 'BOOK_CASH_DISBURSEMENTS_JOURNAL', label: 'Cash Disbursements Journal', dates: 'period', fund: true, offices: true },
  { type: 'BOOK_CHECK_DISBURSEMENTS_JOURNAL', label: 'Check Disbursements Journal', dates: 'period', fund: true, offices: true },
  { type: 'BOOK_GENERAL_LEDGER', label: 'General Ledger (every account with a balance or entries)', dates: 'period', fund: true, offices: true, account: 'optional' },
  { type: 'BOOK_SUBSIDIARY_LEDGER', label: 'Subsidiary Ledger', dates: 'period', fund: true, offices: true, account: 'subsidiary' },
  { type: 'BOOK_SALES_JOURNAL', label: 'Sales Journal', dates: 'period' },
  { type: 'BOOK_PURCHASE_JOURNAL', label: 'Purchase Journal', dates: 'period' },
  { type: 'BOOK_INVENTORY', label: 'Inventory Book', dates: 'asOf' },
  { type: 'AUDIT_TRAIL', label: 'Audit trail (activity log)', dates: 'period' },
]

/** Pick a book of accounts, its period, fund and offices, then print it or save it as CSV or Excel. */
export function BooksOfAccounts() {
  const [picked, setPicked] = useState(BOOKS[0]!.label)
  const [from, setFrom] = useState(yearStart())
  const [to, setTo] = useState(today())
  const [fund, setFund] = useState('')
  const [account, setAccount] = useState('')
  const [type, setType] = useState('')
  const [open, setOpen] = useState(false)
  const by = useReportBy(to)
  const types = useQuery({ queryKey: ['subledger-types'], queryFn: () => api<string[]>('/api/v1/accounting/reports/subledger-types') })
  const b = BOOKS.find((x) => x.label === picked) ?? BOOKS[0]!
  const params: Record<string, string> = { ...(b.params ?? {}) }
  if (b.fund && fund) params.fund = fund
  if (b.offices) Object.assign(params, by.params)
  if (b.account && account) params.account = account
  if (b.account === 'subsidiary' && type) params.type = type
  const ready = b.account !== 'subsidiary' || !!account || !!type
  return (
    <Box sx={{ mb: 2 }}>
      <Stack direction="row" sx={{ gap: 1.5, alignItems: 'center', flexWrap: 'wrap', my: 1 }}>
        <PickField size="small" label="Print a book of accounts" value={b.label} onChange={(e) => { setPicked(e.target.value); setAccount(''); setType('') }} sx={{ minWidth: 340 }}>
          {BOOKS.map((x) => <MenuItem key={x.label} value={x.label}>{x.label}</MenuItem>)}
        </PickField>
        {b.dates === 'period' && <DateField label="From" value={from} onChange={setFrom} />}
        <DateField label={b.dates === 'period' ? 'To' : 'As of'} value={to} onChange={setTo} />
        {b.fund && <FundField value={fund} onChange={setFund} />}
        {b.account === 'optional' && <AccountField label="One account (optional)" value={account} onChange={setAccount} rule={ACCOUNTS.report} width={300} />}
        {b.account === 'subsidiary' && (
          <>
            <AccountField label="Control account" value={account} onChange={setAccount} rule={ACCOUNTS.control} width={300} />
            <PickField size="small" label="Subledger" value={type} onChange={(e) => setType(e.target.value)} sx={{ minWidth: 170 }}>
              <MenuItem value="">Any</MenuItem>
              {(types.data ?? []).map((t) => <MenuItem key={t} value={t}>{readableCode(t)}</MenuItem>)}
            </PickField>
          </>
        )}
        {b.offices && by.field}
        <Button variant="outlined" disabled={!ready} onClick={() => setOpen(true)}>Print or save</Button>
      </Stack>
      {b.account === 'subsidiary' && !ready && <Typography variant="caption" color="text.secondary">Choose the control account or the subledger.</Typography>}
      {open && <PrintDialog type={b.type} docRef={b.dates === 'period' ? `${from}:${to}` : to} params={params} title={b.label} onClose={() => setOpen(false)} />}
    </Box>
  )
}

function useFunds() {
  return useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') }).data ?? []
}

/** A fund's name for a code (TOR 2.1.10: names, not codes, on screen). */
function useFundName() {
  const funds = useFunds()
  return (code: string | null | undefined) => (code ? funds.find((f) => f.code === code)?.name ?? code : '')
}

function FundField({ value, onChange }: { value: string; onChange: (v: string) => void }) {
  const funds = useFunds()
  return (
    <PickField size="small" label="Fund" value={value} onChange={(e) => onChange(e.target.value)} sx={{ minWidth: 160 }}>
      <MenuItem value="">All funds</MenuItem>
      {funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
    </PickField>
  )
}

function DateField({ label, value, onChange }: { label: string; value: string; onChange: (v: string) => void }) {
  return <TextField type="date" size="small" label={label} value={value} onChange={(e) => onChange(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
}

const query = (o: Record<string, string>) => new URLSearchParams(Object.entries(o).filter(([, v]) => v)).toString()

export function GeneralJournalView() {
  const [f, setF] = useState({ from: yearStart(), to: today(), fund: '', journalType: '', sourceModule: '' })
  const [q, setQ] = useState('')
  const by = useReportBy(f.to)
  const fundName = useFundName()
  const gj = useQuery({ queryKey: ['general-journal', q], enabled: !!q, queryFn: () => api<GeneralJournalReport>(`/api/v1/accounting/reports/general-journal?${q}`) })
  return (
    <>
      <BooksOfAccounts />
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <DateField label="From" value={f.from} onChange={(v) => setF({ ...f, from: v })} />
        <DateField label="To" value={f.to} onChange={(v) => setF({ ...f, to: v })} />
        <FundField value={f.fund} onChange={(v) => setF({ ...f, fund: v })} />
        <PickField size="small" label="Type" value={f.journalType} onChange={(e) => setF({ ...f, journalType: e.target.value })} sx={{ minWidth: 140 }}>
          <MenuItem value="">All</MenuItem>{['MANUAL', 'IMPORTED', 'SYSTEM', 'REVERSAL'].map((t) => <MenuItem key={t} value={t}>{readableCode(t)}</MenuItem>)}
        </PickField>
        <PickField size="small" label="Source module" value={f.sourceModule} onChange={(e) => setF({ ...f, sourceModule: e.target.value })} sx={{ minWidth: 200 }}>
          <MenuItem value="">All modules</MenuItem>
          {Object.entries(MODULE_NAMES).map(([code, name]) => <MenuItem key={code} value={code}>{name}</MenuItem>)}
        </PickField>
        {by.field}
        <Button variant="contained" onClick={() => setQ(query({ ...f, ...by.params }))}>Show</Button>
        {gj.data && <Button onClick={() => window.print()}>Print</Button>}
      </Stack>
      <ErrorAlert error={gj.error} />
      <CoverageNote coverage={gj.data?.coverage} />
      {gj.data?.truncated && <Alert severity="warning" sx={{ mb: 1 }}>Only the first 2,000 journals are shown here; narrow the dates, or print the General Journal above, which holds every entry.</Alert>}
      {gj.data && (
        <Table size="small" aria-label="General journal">
          <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Journal</TableCell><TableCell>Account</TableCell><TableCell>Particulars</TableCell><TableCell>Fund · office</TableCell><TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell></TableRow></TableHead>
          <TableBody>
            {gj.data.entries.flatMap((e) => [
              <TableRow key={e.journalId} sx={{ bgcolor: 'action.hover' }}>
                <TableCell>{formatDate(e.postingDate)}</TableCell>
                <TableCell sx={{ fontFamily: 'monospace' }}><Link to={`/journals?id=${e.journalId}`}>{e.journalNo}</Link></TableCell>
                <TableCell colSpan={5}><b>{e.description}</b> <Typography component="span" variant="caption">· {moduleName(e.sourceModule)}{e.sourceRef ? ` ${e.sourceRef}` : ''}{e.status === 'REVERSED' ? ' · reversed' : ''}</Typography></TableCell>
              </TableRow>,
              ...e.lines.map((l) => (
                <TableRow key={`${e.journalId}-${l.lineNo}`}>
                  <TableCell /><TableCell />
                  <TableCell sx={{ fontFamily: 'monospace', pl: l.credit > 0 ? 4 : 2 }}>{l.accountCode}</TableCell>
                  <TableCell>{l.accountName}{l.subledgerRef ? ` · ${l.subledgerType} ${l.subledgerRef}` : ''}{l.description ? ` · ${l.description}` : ''}</TableCell>
                  <TableCell>{fundName(l.fundCode)} · {l.orgUnitName ?? l.orgUnitCode}</TableCell>
                  <TableCell align="right">{l.debit ? peso(l.debit) : ''}</TableCell><TableCell align="right">{l.credit ? peso(l.credit) : ''}</TableCell>
                </TableRow>
              )),
            ])}
            {gj.data.entries.length === 0 && <TableRow><TableCell colSpan={7}>No posted journals.</TableCell></TableRow>}
          </TableBody>
          <TableFooter><TableRow><TableCell colSpan={5}>{gj.data.entries.length} journal(s)</TableCell><TableCell align="right">{peso(gj.data.totalDebit)}</TableCell><TableCell align="right">{peso(gj.data.totalCredit)}</TableCell></TableRow></TableFooter>
        </Table>
      )}
    </>
  )
}

export function SubsidiaryLedgerView() {
  const types = useQuery({ queryKey: ['subledger-types'], queryFn: () => api<string[]>('/api/v1/accounting/reports/subledger-types') })
  const [f, setF] = useState({ type: '', account: '', from: yearStart(), to: today(), fund: '' })
  const [q, setQ] = useState('')
  const [ref, setRef] = useState<string | null>(null)
  const by = useReportBy(f.to)
  const fundName = useFundName()
  const summary = useQuery({ queryKey: ['subledger', q], enabled: !!q, queryFn: () => api<SubledgerSummary>(`/api/v1/accounting/reports/subsidiary-ledger?${q}`) })
  // what the ledgers on screen were shown for, so the printed book is the same
  const shown = Object.fromEntries(new URLSearchParams(q)) as Record<string, string | undefined>
  const shownParams = Object.fromEntries(Object.entries({ type: shown.type, account: shown.account, fund: shown.fund,
    dimensionUnitId: shown.dimensionUnitId, dimensionAsOf: shown.dimensionAsOf }).filter(([, v]) => v)) as Record<string, string>
  const detail = useQuery({ queryKey: ['subledger-detail', q, ref], enabled: !!q && !!ref,
    queryFn: () => api<SubledgerDetail>(`/api/v1/accounting/reports/subsidiary-ledger/detail?${q}&ref=${encodeURIComponent(ref!)}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <PickField size="small" label="Subledger" value={f.type} onChange={(e) => setF({ ...f, type: e.target.value })} sx={{ minWidth: 180 }}>
          {(types.data ?? []).map((t) => <MenuItem key={t} value={t}>{readableCode(t)}</MenuItem>)}
        </PickField>
        <AccountField label="Control account (optional)" value={f.account} onChange={(code) => setF({ ...f, account: code })} rule={ACCOUNTS.control} width={320} />
        <DateField label="From" value={f.from} onChange={(v) => setF({ ...f, from: v })} />
        <DateField label="To" value={f.to} onChange={(v) => setF({ ...f, to: v })} />
        <FundField value={f.fund} onChange={(v) => setF({ ...f, fund: v })} />
        {by.field}
        <Button variant="contained" disabled={!f.type} onClick={() => { setRef(null); setQ(query({ ...f, ...by.params })) }}>Show</Button>
        {summary.data && (
          <PrintButton label="Print or save the ledgers" title="Subsidiary Ledger" type="BOOK_SUBSIDIARY_LEDGER" docRef={`${shown.from}:${shown.to}`}
            params={shownParams} />
        )}
        {summary.data && ref && (
          <PrintButton label="Print or save this ledger" title={`Subsidiary Ledger · ${ref}`} type="BOOK_SUBSIDIARY_LEDGER" docRef={`${shown.from}:${shown.to}`}
            params={{ ...shownParams, subledgerRef: ref }} />
        )}
      </Stack>
      <ErrorAlert error={types.error ?? summary.error ?? detail.error} />
      <CoverageNote coverage={summary.data?.coverage} />
      {summary.data?.accountCode && <Typography variant="body2" sx={{ mb: 1 }}>Control account {summary.data.accountCode} · {summary.data.accountName}</Typography>}
      {summary.data && (
        <Table size="small" aria-label="Subsidiary ledger">
          <TableHead><TableRow><TableCell>Reference</TableCell><TableCell align="right">Opening</TableCell><TableCell align="right">Debits</TableCell><TableCell align="right">Credits</TableCell><TableCell align="right">Closing</TableCell></TableRow></TableHead>
          <TableBody>
            {summary.data.rows.map((r) => (
              <TableRow key={r.subledgerRef} hover selected={ref === r.subledgerRef} sx={{ cursor: 'pointer' }} onClick={() => setRef(r.subledgerRef)}>
                <TableCell sx={{ fontFamily: 'monospace' }}>{r.subledgerRef}</TableCell><TableCell align="right">{peso(r.opening)}</TableCell>
                <TableCell align="right">{peso(r.debit)}</TableCell><TableCell align="right">{peso(r.credit)}</TableCell><TableCell align="right">{peso(r.closing)}</TableCell>
              </TableRow>
            ))}
            {summary.data.rows.length === 0 && <TableRow><TableCell colSpan={5}>Nothing in the period.</TableCell></TableRow>}
          </TableBody>
          <TableFooter><TableRow><TableCell>Total (equals the control account)</TableCell><TableCell align="right">{peso(summary.data.opening)}</TableCell><TableCell align="right">{peso(summary.data.debit)}</TableCell><TableCell align="right">{peso(summary.data.credit)}</TableCell><TableCell align="right">{peso(summary.data.closing)}</TableCell></TableRow></TableFooter>
        </Table>
      )}
      {detail.data && (
        <Box sx={{ mt: 3 }}>
          <Typography variant="subtitle1">{readableCode(detail.data.subledgerType)} {detail.data.subledgerRef}: opening {peso(detail.data.opening)}, closing {peso(detail.data.closing)}</Typography>
          <Table size="small" aria-label="Subsidiary ledger detail">
            <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Document date</TableCell><TableCell>Journal</TableCell><TableCell>Account</TableCell><TableCell>Particulars</TableCell><TableCell>Fund · office</TableCell><TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell><TableCell align="right">Balance</TableCell></TableRow></TableHead>
            <TableBody>
              {detail.data.lines.map((l, i) => (
                <TableRow key={i}>
                  <TableCell>{formatDate(l.postingDate)}</TableCell><TableCell>{l.documentDate ? formatDate(l.documentDate) : ''}</TableCell>
                  <TableCell sx={{ fontFamily: 'monospace' }}><Link to={`/journals?id=${l.journalId}`}>{l.journalNo}</Link></TableCell>
                  <TableCell><Box component="span" sx={{ fontFamily: 'monospace' }}>{l.accountCode}</Box> {l.accountName}</TableCell><TableCell>{l.description}</TableCell>
                  <TableCell>{fundName(l.fundCode)}{l.orgUnitName || l.orgUnitCode ? ` · ${l.orgUnitName ?? l.orgUnitCode}` : ''}</TableCell>
                  <TableCell align="right">{l.debit ? peso(l.debit) : ''}</TableCell><TableCell align="right">{l.credit ? peso(l.credit) : ''}</TableCell><TableCell align="right">{peso(l.balance)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </Box>
      )}
    </>
  )
}

function useYears() {
  return useQuery({ queryKey: ['fiscal-years'], queryFn: () => api<FiscalYear[]>('/api/v1/accounting/fiscal-years') }).data ?? []
}

export function PostClosingView() {
  const years = useYears().filter((y) => y.closedAt)
  const [year, setYear] = useState('')
  const [fund, setFund] = useState('')
  const by = useReportBy(year ? `${year}-12-31` : undefined)
  const tb = useQuery({ queryKey: ['post-closing', year, fund, by.params], enabled: !!year,
    queryFn: () => api<PostClosingTrialBalance>(`/api/v1/accounting/reports/post-closing-trial-balance?${query({ year, fund, ...by.params })}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <PickField size="small" label="Closed fiscal year" value={year} onChange={(e) => setYear(e.target.value)} sx={{ minWidth: 200 }}>
          {years.map((y) => <MenuItem key={y.id} value={String(y.yearNo)}>{y.yearNo}</MenuItem>)}
        </PickField>
        <FundField value={fund} onChange={setFund} />
        {by.field}
        {tb.data && <Button onClick={() => window.print()}>Print</Button>}
      </Stack>
      {years.length === 0 && <Alert severity="info">No fiscal year has been closed yet.</Alert>}
      <ErrorAlert error={tb.error} />
      <CoverageNote coverage={tb.data?.coverage} />
      {tb.data && (
        <>
          <Alert severity={tb.data.balanced && tb.data.nominalAccountsClosed ? 'success' : 'warning'} sx={{ mb: 2 }}>
            After closing FY {tb.data.yearNo} ({formatDate(tb.data.asOf)}): {tb.data.balanced ? 'in balance' : 'OUT OF BALANCE'}
            {tb.data.nominalAccountsClosed ? '; income and expense are closed.' : '; income or expense remain (an earlier year was not closed).'}
          </Alert>
          <Table size="small" aria-label="Post-closing trial balance">
            <TableHead><TableRow><TableCell>Account</TableCell><TableCell>Title</TableCell><TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell></TableRow></TableHead>
            <TableBody>
              {tb.data.rows.map((r) => (
                <TableRow key={r.accountCode}><TableCell sx={{ fontFamily: 'monospace' }}>{r.accountCode}</TableCell><TableCell>{r.accountName}</TableCell>
                  <TableCell align="right">{r.debit ? peso(r.debit) : ''}</TableCell><TableCell align="right">{r.credit ? peso(r.credit) : ''}</TableCell></TableRow>
              ))}
            </TableBody>
            <TableFooter><TableRow><TableCell colSpan={2}>Totals</TableCell><TableCell align="right">{peso(tb.data.totalDebit)}</TableCell><TableCell align="right">{peso(tb.data.totalCredit)}</TableCell></TableRow></TableFooter>
          </Table>
        </>
      )}
    </>
  )
}

export function AccountTrendView() {
  const years = useYears()
  const [f, setF] = useState({ year: today().slice(0, 4), fund: '', account: '' })
  const [q, setQ] = useState('')
  const [show, setShow] = useState<'closing' | 'activity'>('closing')
  const by = useReportBy(f.year ? `${f.year}-12-31` : undefined)
  const trend = useQuery({ queryKey: ['account-trend', q], enabled: !!q, queryFn: () => api<AccountTrend>(`/api/v1/accounting/reports/account-trend?${q}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <PickField size="small" label="Fiscal year" value={f.year} onChange={(e) => setF({ ...f, year: e.target.value })} sx={{ minWidth: 140 }}>
          {years.map((y) => <MenuItem key={y.id} value={String(y.yearNo)}>{y.yearNo}</MenuItem>)}
        </PickField>
        <FundField value={f.fund} onChange={(v) => setF({ ...f, fund: v })} />
        <AccountField label="Account and below (optional)" value={f.account} onChange={(code) => setF({ ...f, account: code })} rule={ACCOUNTS.report} width={320} />
        <PickField size="small" label="Show" value={show} onChange={(e) => setShow(e.target.value as 'closing' | 'activity')}>
          <MenuItem value="closing">Cumulative balance</MenuItem><MenuItem value="activity">Movement in the period</MenuItem>
        </PickField>
        {by.field}
        <Button variant="contained" onClick={() => setQ(query({ ...f, ...by.params }))}>Show</Button>
      </Stack>
      <ErrorAlert error={trend.error} />
      <CoverageNote coverage={trend.data?.coverage} />
      {trend.data && (
        <Box sx={{ overflowX: 'auto' }}>
          <Table size="small" aria-label="Account trend">
            <TableHead><TableRow><TableCell>Account</TableCell><TableCell align="right">Opening</TableCell>{trend.data.periods.map((p) => <TableCell key={p} align="right">{p}</TableCell>)}</TableRow></TableHead>
            <TableBody>
              {trend.data.rows.map((r) => (
                <TableRow key={r.accountCode}>
                  <TableCell sx={{ whiteSpace: 'nowrap' }}><Box component="span" sx={{ fontFamily: 'monospace' }}>{r.accountCode}</Box> {r.accountName}</TableCell>
                  <TableCell align="right">{peso(r.opening)}</TableCell>
                  {(show === 'closing' ? r.closing : r.activity).map((v, i) => <TableCell key={i} align="right">{peso(v)}</TableCell>)}
                </TableRow>
              ))}
              {trend.data.rows.length === 0 && <TableRow><TableCell colSpan={trend.data.periods.length + 2}>No postings.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </Box>
      )}
    </>
  )
}

const BASES = [{ id: 'PRIOR_YEAR', label: 'Same dates a year earlier' }, { id: 'PRIOR_PERIOD', label: 'The period before' }, { id: 'CUSTOM', label: 'Dates I choose' }]
const typeName = (t: string) => t.charAt(0) + t.slice(1).toLowerCase()

/** Each account this period beside a comparison period, with the change and the user's thresholds (MP-5.6-20). */
export function VarianceView() {
  const month = today().slice(0, 7)
  const [f, setF] = useState({
    from: `${month}-01`, to: today(), basis: 'PRIOR_YEAR', compareFrom: '', compareTo: '', measure: 'ACTIVITY', fund: '', account: '', accountType: '',
    minAmount: '', minPercent: '', onlyFlagged: '',
  })
  const [q, setQ] = useState('')
  const by = useReportBy(f.to)
  const r = useQuery({ queryKey: ['variance', q], enabled: !!q, queryFn: () => api<VarianceReport>(`/api/v1/accounting/reports/variance?${q}`) })
  const pct = (p: number | null) => (p === null ? 'new' : `${p > 0 ? '+' : ''}${p.toFixed(1)}%`)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <DateField label="From" value={f.from} onChange={(v) => setF({ ...f, from: v })} />
        <DateField label="To" value={f.to} onChange={(v) => setF({ ...f, to: v })} />
        <PickField size="small" label="Compare with" value={f.basis} onChange={(e) => setF({ ...f, basis: e.target.value })} sx={{ minWidth: 220 }}>
          {BASES.map((b) => <MenuItem key={b.id} value={b.id}>{b.label}</MenuItem>)}
        </PickField>
        {f.basis === 'CUSTOM' && <>
          <DateField label="Compare from" value={f.compareFrom} onChange={(v) => setF({ ...f, compareFrom: v })} />
          <DateField label="Compare to" value={f.compareTo} onChange={(v) => setF({ ...f, compareTo: v })} />
        </>}
        <PickField size="small" label="Compare" value={f.measure} onChange={(e) => setF({ ...f, measure: e.target.value })} sx={{ minWidth: 200 }}>
          <MenuItem value="ACTIVITY">Movement in each period</MenuItem><MenuItem value="BALANCE">Balance at each period end</MenuItem>
        </PickField>
      </Stack>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <FundField value={f.fund} onChange={(v) => setF({ ...f, fund: v })} />
        <PickField size="small" label="Account type" value={f.accountType} onChange={(e) => setF({ ...f, accountType: e.target.value })} sx={{ minWidth: 160 }}>
          <MenuItem value="">All</MenuItem>{['ASSET', 'LIABILITY', 'EQUITY', 'INCOME', 'EXPENSE'].map((t) => <MenuItem key={t} value={t}>{typeName(t)}</MenuItem>)}
        </PickField>
        <AccountField label="Account and below (optional)" value={f.account} onChange={(code) => setF({ ...f, account: code })} rule={ACCOUNTS.report} width={320} />
        <TextField size="small" label="Flag changes of at least ₱" value={f.minAmount} onChange={(e) => setF({ ...f, minAmount: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
        <TextField size="small" label="and at least %" value={f.minPercent} onChange={(e) => setF({ ...f, minPercent: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
        <FormControlLabel control={<Checkbox checked={!!f.onlyFlagged} onChange={(_, c) => setF({ ...f, onlyFlagged: c ? 'true' : '' })} />} label="Flagged only" />
        {by.field}
        <Button variant="contained" onClick={() => setQ(query({ ...(f.basis === 'CUSTOM' ? f : { ...f, compareFrom: '', compareTo: '' }), ...by.params }))}>Show</Button>
        {r.data && <Button onClick={() => window.print()}>Print</Button>}
      </Stack>
      <ErrorAlert error={r.error} />
      <CoverageNote coverage={r.data?.coverage} />
      {r.data && (
        <>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
            {formatDate(r.data.from)} to {formatDate(r.data.to)} compared with {formatDate(r.data.compareFrom)} to {formatDate(r.data.compareTo)}
            {' '}· {r.data.measure === 'BALANCE' ? 'balances at the period ends' : 'movements in the periods'} · amounts on each account's normal side, so a rise is positive
            {' '}· {r.data.flaggedCount} flagged
          </Typography>
          <Box sx={{ overflowX: 'auto' }}>
            <Table size="small" aria-label="Variance">
              <TableHead><TableRow><TableCell>Account</TableCell><TableCell>Type</TableCell><TableCell align="right">This period</TableCell><TableCell align="right">Comparison</TableCell><TableCell align="right">Change</TableCell><TableCell align="right">Change %</TableCell></TableRow></TableHead>
              <TableBody>
                {r.data.rows.map((x) => (
                  <TableRow key={x.accountCode} sx={x.flagged ? { bgcolor: (t) => alpha(t.palette.warning.main, 0.08) } : undefined}>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}><Box component="span" sx={{ fontFamily: 'monospace' }}>{x.accountCode}</Box> {x.accountName}</TableCell>
                    <TableCell>{typeName(x.accountType)}</TableCell>
                    <TableCell align="right">{peso(x.current)}</TableCell>
                    <TableCell align="right">{peso(x.comparison)}</TableCell>
                    <TableCell align="right" sx={{ color: x.variance < 0 ? 'error.main' : undefined }}>{peso(x.variance)}</TableCell>
                    <TableCell align="right">{pct(x.percent)}{x.flagged && <Chip size="small" color="warning" label="flagged" sx={{ ml: 1 }} />}</TableCell>
                  </TableRow>
                ))}
                {r.data.rows.length === 0 && <TableRow><TableCell colSpan={6}>No postings in either period{f.onlyFlagged ? ' reach the thresholds' : ''}.</TableCell></TableRow>}
              </TableBody>
              <TableFooter>
                {r.data.totals.map((t) => (
                  <TableRow key={t.accountType}>
                    <TableCell colSpan={2}>Total {typeName(t.accountType).toLowerCase()}</TableCell>
                    <TableCell align="right">{peso(t.current)}</TableCell><TableCell align="right">{peso(t.comparison)}</TableCell>
                    <TableCell align="right">{peso(t.variance)}</TableCell><TableCell align="right">{pct(t.percent)}</TableCell>
                  </TableRow>
                ))}
              </TableFooter>
            </Table>
          </Box>
        </>
      )}
    </>
  )
}
