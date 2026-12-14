import {
  Alert, Box, Button, Checkbox, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, Link as MuiLink, MenuItem, Stack, Tab, Table, TableBody, TableCell,
  FormControlLabel, TableFooter, TableHead, TableRow, Tabs, TextField, Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { Fragment, useState } from 'react'
import { useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { BankAccount, Ref } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, formatDateTime, today, useAction } from '../app/components'
import { ExportMenu } from '../app/ExportMenu'
import { useFundNames } from '../app/names'
import { PickField } from '../app/PickField'
import { CoverageNote, useReportBy } from '../app/ReportBy'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

// Cash position and funds (TOR 15.1-15.4, 15.6, 15.16): the cash balance report as of a date, the cash requirement of
// vouchers due, the sources and application of each fund, the checks per fund, and the multi-year cash-flow forecast.

interface Count { checks: number; amount: number }
interface Roll {
  beginning: number; deposits: number; transfersIn: number; issued: Count; cancelled: Count; voided: Count; stale: Count; transfersOut: number
  otherEntries: number; ending: number; unreleased: Count; outstanding: Count
}
interface AccountRow extends Roll {
  bankAccountId: string; bankAccountCode: string; bankName: string; accountName: string; fundCode: string; office: string; group: string | null
  glAccountCode: string; sharedWith: string[]
}
interface Totals extends Roll { key: string; label: string; accounts: number }
interface CashBalance { from: string; asOf: string; fundCode: string | null; groupBy: string; coverage: string; accounts: AccountRow[]; funds: Totals[]; groups: Totals[]; total: Totals; notes: string[] }
interface CheckLine { checkId: string; category: string; bankAccountCode: string; fundCode: string; checkNo: string; checkDate: string; movedOn: string | null; dvNo: string; payee: string; voucherOffice: string; amount: number; statusAsOf: string; note: string | null }
interface CheckList { category: string; label: string; from: string; asOf: string; coverage: string; checks: CheckLine[]; total: Count }
interface ReqItem { dvId: string; dvNo: string; dvDate: string; payee: string; particulars: string; office: string; fundingSource: string | null; dueDate: string; daysToDue: number; bucket: string; amount: number; inProcess: boolean; paymentRef: string | null }
interface ReqBucket { code: string; label: string; vouchers: number; amount: number; cumulative: number; cashAfter: number; obligations: number; obligationAmount: number }
interface Obligation { poId: string; poNo: string | null; poDate: string; supplier: string; office: string; expectedDelivery: string; dueDate: string; daysToDue: number; bucket: string; ordered: number; vouchered: number; amount: number }
interface FundReq { fundCode: string; cashAvailable: number; bankAccounts: string[]; buckets: ReqBucket[]; required: number; requiredThrough: number; shortfallThrough: number; firstShortBucket: string | null; inProcess: number; items: ReqItem[]; obligations: Obligation[]; obligationsTotal: number }
interface SettingInForce { key: string; label: string; value: string; effectiveFrom: string | null; versionId: string | null; placeholder: boolean }
interface Requirement { asOf: string; through: string; fundCode: string | null; coverage: string; funds: FundReq[]; required: number; requiredThrough: number; cashAvailable: number; settings: SettingInForce[]; obligationsCounted: boolean }
interface SaLine { accountCode: string; accountName: string; nature: string; amount: number }
interface FundStatement { fundCode: string; fundName: string; beginning: number; sources: SaLine[]; totalSources: number; applications: SaLine[]; totalApplications: number; netChange: number; ending: number; unexplained: number }
interface CashBasis { key: string; accounts: string[]; includeBankAccounts: boolean; placeholder: boolean; effectiveFrom: string | null; versionId: string | null }
interface SourcesApplication { from: string; to: string; coverage: string; cashAccounts: string[]; funds: FundStatement[]; cashBasis: CashBasis }
interface Sums { issued: number; issuedAmount: number; takenBack: number; takenBackAmount: number; issuedNet: number; released: number; releasedAmount: number; outstanding: number; outstandingAmount: number }
interface ConLine { checkId: string; fundCode: string; bankAccountCode: string; checkNo: string; checkDate: string; releasedOn: string | null; dvNo: string; payee: string; office: string; amount: number; issued: boolean; released: boolean; takenBack: boolean; status: string }
interface Consolidation { from: string; to: string; coverage: string; total: Sums; funds: { fundCode: string; fundName: string; sums: Sums; bankAccounts: { bankAccountCode: string; bankName: string; sums: Sums; checks: ConLine[] }[] }[] }
interface Period { no: number; from: string; to: string; label: string; opening: number; documentReceipts: number; assumedReceipts: number; documentPayments: number; assumedPayments: number; receipts: number; payments: number; closing: number }
interface FundForecast { fundCode: string; opening: number; periods: Period[]; years: { year: number; receipts: number; payments: number; net: number; closing: number }[]; firstShortfall: string | null; lowestClosing: number; assumptions: { direction: string; category: string; year: number; amount: number }[] }
interface Forecast { asOf: string; granularity: string; years: number; horizon: string; fundCode: string | null; scenario: { id: string; name: string; kind: string; placeholder: boolean; byDefault: boolean; defaultFrom: string | null } | null; funds: FundForecast[]; notes: string[] }
interface Assumption { lineNo?: number; fundCode: string; direction: string; category: string; basis: string | null; annualAmount: number; growthPct: number; fromYear: number; toYear: number }
interface Scenario { id: string; name: string; kind: string; description: string | null; receiptsPct: number; receiptDelayDays: number; paymentDelayDays: number; status: string; preparedBy: string; preparedAt: string; submittedAt: string | null; decidedBy: string | null; decidedAt: string | null; decisionReason: string | null; mine: boolean; assumptions: Assumption[]; placeholder: boolean; defaultScenario: boolean; defaultFrom: string | null }
interface Baseline { id: string; name: string; scenarioName: string | null; fundCode: string | null; granularity: string; asOf: string; savedBy: string; savedAt: string; periods: number }
interface VarianceRow { no: number; from: string; to: string; label: string; status: string; forecastReceipts: number; actualReceipts: number | null; receiptsVariance: number | null; receiptsVariancePct: number | null; forecastPayments: number; actualPayments: number | null; paymentsVariance: number | null; paymentsVariancePct: number | null; forecastClosing: number; actualClosing: number | null; closingVariance: number | null }
interface Variance { baseline: Baseline; asOf: string; funds: { fundCode: string; periods: VarianceRow[]; forecastReceipts: number; actualReceipts: number; forecastPayments: number; actualPayments: number }[] }

const q = (o: Record<string, string>) => new URLSearchParams(Object.entries(o).filter(([, v]) => v)).toString()
const monthStart = () => `${today().slice(0, 8)}01`
const n = (v: number | null | undefined) => (v === null || v === undefined ? '—' : peso(v))
const pct = (v: number | null | undefined) => (v === null || v === undefined ? '—' : `${v}%`)
const STATUS: Record<string, string> = { DRAFT: 'Draft', PENDING_APPROVAL: 'Awaiting approval', APPROVED: 'Approved', REJECTED: 'Disapproved', RETIRED: 'Retired' }
const KIND: Record<string, string> = { BASE: 'Base case', OPTIMISTIC: 'Optimistic', PESSIMISTIC: 'Pessimistic', OTHER: 'Other' }
const SPAN: Record<string, string> = { MONTH: 'Month', QUARTER: 'Quarter', YEAR: 'Year' }
const VSTATUS: Record<string, string> = { ACTUAL: 'Ended', TO_DATE: 'Running (to date)', FUTURE: 'Not yet' }
const DIMENSIONS = [
  { code: '', label: 'Fund only' }, { code: 'SECTOR', label: 'Sector' }, { code: 'DEPARTMENT', label: 'Department' }, { code: 'DIVISION', label: 'Division' },
  { code: 'AREA', label: 'Area' }, { code: 'REGION', label: 'Region' }, { code: 'BRANCH', label: 'Branch' },
]

function useFunds() {
  return useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') }).data ?? []
}

function useBanks() {
  return useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') }).data ?? []
}

function DateField({ label, value, onChange }: { label: string; value: string; onChange: (v: string) => void }) {
  return <TextField type="date" size="small" label={label} value={value} onChange={(e) => onChange(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
}

function FundField({ value, onChange }: { value: string; onChange: (v: string) => void }) {
  const funds = useFunds()
  return (
    <PickField size="small" label="Fund" value={value} onChange={(e) => onChange(e.target.value)} sx={{ minWidth: 170 }}>
      <MenuItem value="">All funds</MenuItem>{funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
    </PickField>
  )
}

export function CashPositionPage() {
  const [params, setParams] = useSearchParams()
  const tab = params.get('tab') ?? 'balance'
  return (
    <>
      <PageHeader title="Cash position and forecast" subtitle="Cash balance as of any date per bank account and fund, cash requirement of vouchers due, sources and application of each fund, checks per fund, and the cash-flow forecast over months, quarters and years." />
      <Tabs value={tab} onChange={(_, v) => setParams({ tab: v })} sx={{ mb: 2, displayPrint: 'none' }} variant="scrollable">
        <Tab value="balance" label="Cash balance" />
        <Tab value="requirement" label="Cash requirement" />
        <Tab value="sources" label="Sources and application of funds" />
        <Tab value="checks" label="Checks per fund" />
        <Tab value="forecast" label="Forecast" />
      </Tabs>
      {tab === 'balance' && <BalanceTab />}
      {tab === 'requirement' && <RequirementTab />}
      {tab === 'sources' && <SourcesTab />}
      {tab === 'checks' && <ConsolidatedTab />}
      {tab === 'forecast' && <ForecastTab />}
    </>
  )
}

// --- cash balance (TOR 15.3, 15.6) ---------------------------------------------------------------------------------

type Drill = { category: string; bankAccountId: string; fund: string; title: string }

function CountCell({ c, onClick }: { c: Count; onClick?: () => void }) {
  if (!c.checks) return <TableCell align="right">{peso(c.amount)}</TableCell>
  return (
    <TableCell align="right">
      {onClick ? <MuiLink component="button" onClick={onClick} title="Show the checks">{peso(c.amount)}</MuiLink> : peso(c.amount)}
      <Typography variant="caption" color="text.secondary" component="div">{c.checks} check{c.checks === 1 ? '' : 's'}</Typography>
    </TableCell>
  )
}

const ROLL_HEAD = ['Beginning balance', 'Deposits', 'Transfers in', 'Checks issued / prepared', 'Cancelled checks', 'Void checks (after issue)', 'Stale checks', 'Transfers out', 'Other entries per books', 'Ending balance', 'Unreleased checks', 'Outstanding checks']

function RollCells({ r, drill }: { r: Roll; drill?: (category: string) => void }) {
  const d = (c: string) => (drill ? () => drill(c) : undefined)
  return (
    <>
      <TableCell align="right">{peso(r.beginning)}</TableCell><TableCell align="right">{peso(r.deposits)}</TableCell><TableCell align="right">{peso(r.transfersIn)}</TableCell>
      <CountCell c={r.issued} onClick={d('ISSUED')} /><CountCell c={r.cancelled} onClick={d('CANCELLED')} /><CountCell c={r.voided} onClick={d('VOID')} />
      <CountCell c={r.stale} onClick={d('STALE')} /><TableCell align="right">{peso(r.transfersOut)}</TableCell><TableCell align="right">{peso(r.otherEntries)}</TableCell>
      <TableCell align="right"><strong>{peso(r.ending)}</strong></TableCell><CountCell c={r.unreleased} onClick={d('UNRELEASED')} /><CountCell c={r.outstanding} onClick={d('OUTSTANDING')} />
    </>
  )
}

function BalanceTab() {
  const fundName = useFundNames()
  const banks = useBanks()
  const [from, setFrom] = useState(monthStart())
  const [asOf, setAsOf] = useState(today())
  const [fund, setFund] = useState('')
  const [bankId, setBankId] = useState('')
  const [groupBy, setGroupBy] = useState('')
  const [drill, setDrill] = useState<Drill | null>(null)
  const by = useReportBy(asOf)
  const r = useQuery({ queryKey: ['cash-balance', from, asOf, fund, bankId, groupBy, by.params],
    queryFn: () => api<CashBalance>(`/api/v1/checks/cash-position/balance?${q({ from, asOf, fund, bankAccountId: bankId, groupBy, ...by.params })}`) })
  const title = `Cash balance report as of ${formatDate(asOf)}`
  const subtitle = `${formatDate(from)} to ${formatDate(asOf)}${fund ? ` · ${fundName(fund)}` : ' · all funds'}${r.data?.coverage ? ` · ${r.data.coverage}` : ''}`
  const open = (category: string, bankAccountId: string, f: string, label: string) => setDrill({ category, bankAccountId, fund: f, title: label })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center', displayPrint: 'none' }}>
        <DateField label="Beginning date" value={from} onChange={setFrom} />
        <DateField label="As of" value={asOf} onChange={setAsOf} />
        <FundField value={fund} onChange={setFund} />
        <PickField size="small" label="Bank account" value={bankId} onChange={(e) => setBankId(e.target.value)} sx={{ minWidth: 220 }}>
          <MenuItem value="">All accounts</MenuItem>{banks.map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName}</MenuItem>)}
        </PickField>
        <PickField size="small" label="Group accounts by" value={groupBy} onChange={(e) => setGroupBy(e.target.value)} sx={{ minWidth: 170 }}>
          {DIMENSIONS.map((d) => <MenuItem key={d.code} value={d.code}>{d.label}</MenuItem>)}
        </PickField>
        {by.field}
        <ExportMenu title={title} subtitle={subtitle} />
      </Stack>
      <ErrorAlert error={r.error} />
      {r.data && (
        <>
          <Typography variant="h6">{title}</Typography>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>{subtitle}. Balances per books; bank accounts under the office that holds them. Click an amount to see its checks.</Typography>
          <CoverageNote coverage={r.data.coverage} />
          <Typography variant="subtitle2" sx={{ mt: 1 }}>Per fund (source of funds)</Typography>
          <Box sx={{ overflowX: 'auto' }}>
            <Table size="small" aria-label="Cash balance per fund">
              <TableHead><TableRow><TableCell>Fund</TableCell>{ROLL_HEAD.map((h) => <TableCell key={h} align="right">{h}</TableCell>)}</TableRow></TableHead>
              <TableBody>
                {r.data.funds.map((f) => <TableRow key={f.key}><TableCell>{fundName(f.key)}</TableCell><RollCells r={f} drill={(c) => open(c, bankId, f.key, fundName(f.key))} /></TableRow>)}
                {r.data.funds.length === 0 && <TableRow><TableCell colSpan={13}>No bank account in the report.</TableCell></TableRow>}
              </TableBody>
              {r.data.funds.length > 1 && <TableFooter><TableRow><TableCell>All funds</TableCell><RollCells r={r.data.total} /></TableRow></TableFooter>}
            </Table>
          </Box>
          {r.data.groups.length > 0 && (
            <>
              <Typography variant="subtitle2" sx={{ mt: 2 }}>Per {DIMENSIONS.find((d) => d.code === r.data.groupBy)?.label.toLowerCase()}</Typography>
              <Box sx={{ overflowX: 'auto' }}>
                <Table size="small" aria-label="Cash balance per group">
                  <TableHead><TableRow><TableCell>{DIMENSIONS.find((d) => d.code === r.data.groupBy)?.label}</TableCell>{ROLL_HEAD.map((h) => <TableCell key={h} align="right">{h}</TableCell>)}</TableRow></TableHead>
                  <TableBody>{r.data.groups.map((g) => <TableRow key={g.key}><TableCell>{g.label}</TableCell><RollCells r={g} /></TableRow>)}</TableBody>
                </Table>
              </Box>
            </>
          )}
          <Typography variant="subtitle2" sx={{ mt: 2 }}>Per bank account</Typography>
          <Box sx={{ overflowX: 'auto' }}>
            <Table size="small" aria-label="Cash balance per bank account">
              <TableHead><TableRow><TableCell>Bank account</TableCell><TableCell>Fund</TableCell><TableCell>Office</TableCell>{r.data.groupBy && <TableCell>{DIMENSIONS.find((d) => d.code === r.data.groupBy)?.label}</TableCell>}{ROLL_HEAD.map((h) => <TableCell key={h} align="right">{h}</TableCell>)}</TableRow></TableHead>
              <TableBody>
                {r.data.accounts.map((a) => (
                  <TableRow key={a.bankAccountId}>
                    <TableCell>{a.bankAccountCode} · {a.bankName}</TableCell><TableCell>{fundName(a.fundCode)}</TableCell><TableCell>{a.office}</TableCell>
                    {r.data.groupBy && <TableCell>{a.group}</TableCell>}
                    <RollCells r={a} drill={(c) => open(c, a.bankAccountId, '', `${a.bankAccountCode} · ${a.bankName}`)} />
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </Box>
          {r.data.notes.map((x) => <Alert key={x} severity="info" sx={{ mt: 1 }}>{x}</Alert>)}
        </>
      )}
      {drill && <ChecksDialog drill={drill} from={from} asOf={asOf} dim={by.params} onClose={() => setDrill(null)} />}
    </>
  )
}

function ChecksDialog({ drill, from, asOf, dim, onClose }: { drill: Drill; from: string; asOf: string; dim: Record<string, string>; onClose: () => void }) {
  const r = useQuery({ queryKey: ['cash-balance-checks', drill, from, asOf, dim],
    queryFn: () => api<CheckList>(`/api/v1/checks/cash-position/balance/checks?${q({ category: drill.category, from, asOf, fund: drill.fund, bankAccountId: drill.bankAccountId, ...dim })}`) })
  const title = `${r.data?.label ?? 'Checks'} · ${drill.title}`
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{title}</DialogTitle>
      <DialogContent id="cash-balance-checks">
        <ErrorAlert error={r.error} />
        {r.data && (
          <Table size="small" aria-label={title}>
            <TableHead><TableRow><TableCell>Bank account</TableCell><TableCell>Check no.</TableCell><TableCell>Check date</TableCell><TableCell>Date of this entry</TableCell><TableCell>DV no.</TableCell><TableCell>Payee</TableCell><TableCell>Voucher's office</TableCell><TableCell>Status at the date</TableCell><TableCell>Reason</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
            <TableBody>
              {r.data.checks.map((c) => (
                <TableRow key={c.checkId + c.category}><TableCell>{c.bankAccountCode}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{c.checkNo}</TableCell><TableCell>{formatDate(c.checkDate)}</TableCell>
                  <TableCell>{formatDate(c.movedOn)}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{c.dvNo}</TableCell><TableCell>{c.payee}</TableCell><TableCell>{c.voucherOffice}</TableCell>
                  <TableCell>{c.statusAsOf}</TableCell><TableCell>{c.note}</TableCell><TableCell align="right">{peso(c.amount)}</TableCell></TableRow>
              ))}
              {r.data.checks.length === 0 && <TableRow><TableCell colSpan={10}>No checks.</TableCell></TableRow>}
            </TableBody>
            <TableFooter><TableRow><TableCell colSpan={9}>{r.data.total.checks} check(s)</TableCell><TableCell align="right">{peso(r.data.total.amount)}</TableCell></TableRow></TableFooter>
          </Table>
        )}
      </DialogContent>
      <DialogActions><ExportMenu title={title} scope={() => document.getElementById('cash-balance-checks')} /><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

// --- cash requirement (TOR 15.1) -----------------------------------------------------------------------------------

/** The approved settings a report runs on, each marked placeholder until PCSO's own value is approved (Configuration). */
function SettingsInForce({ settings }: { settings: SettingInForce[] }) {
  const anyPlaceholder = settings.some((x) => x.placeholder)
  return (
    <Alert severity={anyPlaceholder ? 'info' : 'success'} sx={{ mb: 2 }} aria-label="Rules in force">
      <Typography variant="subtitle2">Rules in force</Typography>
      {settings.map((x) => (
        <Typography key={x.key} variant="body2">
          {x.label}: {x.value} — {x.placeholder ? <strong>placeholder (no approved value)</strong> : `approved, effective ${formatDate(x.effectiveFrom ?? '')}`}
        </Typography>
      ))}
      {anyPlaceholder && <Typography variant="body2" sx={{ mt: 0.5 }}>A placeholder is replaced by proposing PCSO's value under Administration &gt; Configuration; another person approves it, effective from a date.</Typography>}
    </Alert>
  )
}

function RequirementTab() {
  const fundName = useFundNames()
  const [fund, setFund] = useState('')
  const [through, setThrough] = useState(() => { const d = new Date(`${today()}T00:00:00Z`); d.setUTCDate(d.getUTCDate() + 30); return d.toISOString().slice(0, 10) })
  const by = useReportBy(today())
  const r = useQuery({ queryKey: ['cash-requirement-due', fund, through, by.params],
    queryFn: () => api<Requirement>(`/api/v1/checks/cash-position/requirement?${q({ fund, through, ...by.params })}`) })
  const title = `Cash requirement of vouchers due for payment as of ${formatDate(today())}`
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center', displayPrint: 'none' }}>
        <FundField value={fund} onChange={setFund} />
        <DateField label="Required through" value={through} onChange={setThrough} />
        {by.field}
        <ExportMenu title={title} subtitle={`Through ${formatDate(through)}`} />
      </Stack>
      <ErrorAlert error={r.error} />
      {r.data && (
        <>
          <Typography variant="h6">{title}</Typography>
          <CoverageNote coverage={r.data.coverage} />
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
            Approved vouchers not yet paid, each due by the due-date rule in force, against the book balance of the fund's open bank accounts{r.data.obligationsCounted ? ', with approved purchase orders not yet vouchered counted separately' : ''}. Vouchers whose check is prepared or cash is being paid are listed apart: their payment has already been taken from the book balance.
          </Typography>
          <SettingsInForce settings={r.data.settings} />
          {r.data.funds.map((f) => (
            <Box key={f.fundCode} sx={{ mb: 4 }}>
              <Alert severity={f.shortfallThrough > 0 ? 'warning' : 'success'} sx={{ mb: 1 }}>
                {fundName(f.fundCode)}: {peso(f.requiredThrough)} due through {formatDate(r.data.through)} ({peso(f.required)} in all) against cash of {peso(f.cashAvailable)}
                {f.shortfallThrough > 0 ? `; short by ${peso(f.shortfallThrough)}` : ''}{f.firstShortBucket ? `. Cash runs short from "${f.buckets.find((b) => b.code === f.firstShortBucket)?.label}".` : '.'}
              </Alert>
              <Table size="small" aria-label={`Due buckets ${fundName(f.fundCode)}`} sx={{ mb: 1 }}>
                <TableHead><TableRow><TableCell>Due</TableCell><TableCell align="right">Vouchers</TableCell>{r.data.obligationsCounted && <TableCell align="right">Obligations not yet vouchered</TableCell>}<TableCell align="right">Amount</TableCell><TableCell align="right">Cumulative</TableCell><TableCell align="right">Cash left after</TableCell></TableRow></TableHead>
                <TableBody>
                  {f.buckets.map((b) => (
                    <TableRow key={b.code}><TableCell>{b.label}</TableCell><TableCell align="right">{b.vouchers}</TableCell>{r.data.obligationsCounted && <TableCell align="right">{b.obligations ? `${b.obligations} · ${peso(b.obligationAmount)}` : '—'}</TableCell>}<TableCell align="right">{peso(b.amount)}</TableCell>
                      <TableCell align="right">{peso(b.cumulative)}</TableCell><TableCell align="right" sx={{ color: b.cashAfter < 0 ? 'error.main' : undefined }}>{peso(b.cashAfter)}</TableCell></TableRow>
                  ))}
                </TableBody>
                <TableFooter><TableRow><TableCell>Bank accounts: {f.bankAccounts.join(', ') || 'none'}</TableCell><TableCell colSpan={r.data.obligationsCounted ? 3 : 2} align="right">Payments under way: {peso(f.inProcess)}</TableCell><TableCell align="right">{peso(f.required)}</TableCell><TableCell align="right">{peso(f.cashAvailable - f.required)}</TableCell></TableRow></TableFooter>
              </Table>
              <Table size="small" aria-label={`Vouchers due ${fundName(f.fundCode)}`}>
                <TableHead><TableRow><TableCell>DV no.</TableCell><TableCell>Payee</TableCell><TableCell>Particulars</TableCell><TableCell>Office</TableCell><TableCell>Funding source</TableCell><TableCell>Due date</TableCell><TableCell align="right">Days</TableCell><TableCell>Due</TableCell><TableCell align="right">Net payable</TableCell><TableCell>Payment</TableCell></TableRow></TableHead>
                <TableBody>
                  {f.items.map((i) => (
                    <TableRow key={i.dvId} sx={{ opacity: i.inProcess ? 0.6 : 1 }}>
                      <TableCell sx={{ fontFamily: 'monospace' }}>{i.dvNo}</TableCell><TableCell>{i.payee}</TableCell><TableCell>{i.particulars}</TableCell><TableCell>{i.office}</TableCell>
                      <TableCell>{i.fundingSource ?? fundName(f.fundCode)}</TableCell><TableCell>{formatDate(i.dueDate)}</TableCell>
                      <TableCell align="right">{i.daysToDue < 0 ? `${-i.daysToDue} overdue` : i.daysToDue}</TableCell><TableCell>{f.buckets.find((b) => b.code === i.bucket)?.label}</TableCell>
                      <TableCell align="right">{peso(i.amount)}</TableCell><TableCell>{i.inProcess ? `Under way ${i.paymentRef ?? ''}` : 'To pay'}</TableCell>
                    </TableRow>
                  ))}
                  {f.items.length === 0 && <TableRow><TableCell colSpan={10}>No approved voucher awaiting payment.</TableCell></TableRow>}
                </TableBody>
              </Table>
              {r.data.obligationsCounted && (
                <>
                  <Typography variant="subtitle2" sx={{ mt: 2 }}>Approved obligations not yet vouchered (purchase orders): {peso(f.obligationsTotal)}</Typography>
                  <Table size="small" aria-label={`Obligations not yet vouchered ${fundName(f.fundCode)}`}>
                    <TableHead><TableRow><TableCell>PO no.</TableCell><TableCell>Supplier</TableCell><TableCell>Office</TableCell><TableCell>Expected delivery</TableCell><TableCell>Due date</TableCell><TableCell>Due</TableCell><TableCell align="right">Ordered</TableCell><TableCell align="right">Vouchered</TableCell><TableCell align="right">Not yet vouchered</TableCell></TableRow></TableHead>
                    <TableBody>
                      {f.obligations.map((o) => (
                        <TableRow key={o.poId}>
                          <TableCell sx={{ fontFamily: 'monospace' }}>{o.poNo ?? '(no number yet)'}</TableCell><TableCell>{o.supplier}</TableCell><TableCell>{o.office}</TableCell>
                          <TableCell>{formatDate(o.expectedDelivery)}</TableCell><TableCell>{formatDate(o.dueDate)}</TableCell><TableCell>{f.buckets.find((b) => b.code === o.bucket)?.label}</TableCell>
                          <TableCell align="right">{peso(o.ordered)}</TableCell><TableCell align="right">{peso(o.vouchered)}</TableCell><TableCell align="right">{peso(o.amount)}</TableCell>
                        </TableRow>
                      ))}
                      {f.obligations.length === 0 && <TableRow><TableCell colSpan={9}>No approved purchase order awaiting a voucher.</TableCell></TableRow>}
                    </TableBody>
                  </Table>
                </>
              )}
            </Box>
          ))}
        </>
      )}
    </>
  )
}

// --- sources and application of funds (TOR 15.2) -------------------------------------------------------------------

function SaTable({ label, lines, total }: { label: string; lines: SaLine[]; total: number }) {
  return (
    <Table size="small" aria-label={label} sx={{ mb: 1 }}>
      <TableHead><TableRow><TableCell>{label}</TableCell><TableCell>Kind</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
      <TableBody>
        {lines.map((l) => <TableRow key={l.accountCode}><TableCell>{l.accountName}</TableCell><TableCell>{l.nature}</TableCell><TableCell align="right">{peso(l.amount)}</TableCell></TableRow>)}
        {lines.length === 0 && <TableRow><TableCell colSpan={3}>None in the period.</TableCell></TableRow>}
      </TableBody>
      <TableFooter><TableRow><TableCell colSpan={2}>Total {label.toLowerCase()}</TableCell><TableCell align="right">{peso(total)}</TableCell></TableRow></TableFooter>
    </Table>
  )
}

function SourcesTab() {
  const [from, setFrom] = useState(monthStart())
  const [to, setTo] = useState(today())
  const [fund, setFund] = useState('')
  const by = useReportBy(to)
  const r = useQuery({ queryKey: ['sources-application', from, to, fund, by.params],
    queryFn: () => api<SourcesApplication>(`/api/v1/checks/cash-position/sources-application?${q({ from, to, fund, ...by.params })}`) })
  const title = 'Statement of sources and application of funds'
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center', displayPrint: 'none' }}>
        <DateField label="From" value={from} onChange={setFrom} /><DateField label="To" value={to} onChange={setTo} /><FundField value={fund} onChange={setFund} />{by.field}
        <ExportMenu title={title} subtitle={`${formatDate(from)} to ${formatDate(to)}`} />
      </Stack>
      <ErrorAlert error={r.error} />
      {r.data && (
        <>
          <Typography variant="h6">{title} · {formatDate(r.data.from)} to {formatDate(r.data.to)}</Typography>
          <CoverageNote coverage={r.data.coverage} />
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>From the posted journals: where each fund's cash came from and what it was applied to. Movements between the fund's own cash accounts are not counted.</Typography>
          <SettingsInForce settings={[{ key: r.data.cashBasis.key, label: 'Accounts counted as cash', placeholder: r.data.cashBasis.placeholder, effectiveFrom: r.data.cashBasis.effectiveFrom, versionId: r.data.cashBasis.versionId,
            value: `${r.data.cashBasis.accounts.length ? `${r.data.cashBasis.accounts.join(', ')} and the accounts under them` : 'no account group'}${r.data.cashBasis.includeBankAccounts ? ', plus every bank account\'s cash account' : ''} (${r.data.cashAccounts.length} accounts)` }]} />
          {r.data.funds.map((f) => (
            <Box key={f.fundCode} sx={{ mb: 4 }}>
              <Typography variant="subtitle1">{f.fundName}</Typography>
              <Table size="small" aria-label={`${f.fundName} summary`} sx={{ mb: 1, maxWidth: 600 }}>
                <TableBody>
                  <TableRow><TableCell>Cash at the beginning</TableCell><TableCell align="right">{peso(f.beginning)}</TableCell></TableRow>
                  <TableRow><TableCell>Add: sources</TableCell><TableCell align="right">{peso(f.totalSources)}</TableCell></TableRow>
                  <TableRow><TableCell>Less: applications</TableCell><TableCell align="right">{peso(f.totalApplications)}</TableCell></TableRow>
                  <TableRow><TableCell><strong>Cash at the end</strong></TableCell><TableCell align="right"><strong>{peso(f.ending)}</strong></TableCell></TableRow>
                </TableBody>
              </Table>
              {f.unexplained !== 0 && <Alert severity="warning" sx={{ mb: 1 }}>{peso(f.unexplained)} of the change in cash is not explained by the sources and applications (entries between cash accounts of different funds).</Alert>}
              <SaTable label="Sources" lines={f.sources} total={f.totalSources} />
              <SaTable label="Applications" lines={f.applications} total={f.totalApplications} />
            </Box>
          ))}
        </>
      )}
    </>
  )
}

// --- checks per fund (TOR 15.4) ------------------------------------------------------------------------------------

function SumCells({ s }: { s: Sums }) {
  return (
    <>
      <TableCell align="right">{s.issued} · {peso(s.issuedAmount)}</TableCell><TableCell align="right">{s.takenBack} · {peso(s.takenBackAmount)}</TableCell>
      <TableCell align="right">{peso(s.issuedNet)}</TableCell><TableCell align="right">{s.released} · {peso(s.releasedAmount)}</TableCell>
      <TableCell align="right">{s.outstanding} · {peso(s.outstandingAmount)}</TableCell>
    </>
  )
}

function ConsolidatedTab() {
  const [from, setFrom] = useState(monthStart())
  const [to, setTo] = useState(today())
  const [fund, setFund] = useState('')
  const [open, setOpen] = useState<string | null>(null)
  const by = useReportBy(to)
  const r = useQuery({ queryKey: ['checks-consolidated', from, to, fund, by.params],
    queryFn: () => api<Consolidation>(`/api/v1/checks/cash-position/consolidated-checks?${q({ from, to, fund, ...by.params })}`) })
  const title = 'Issued and released checks consolidated per fund'
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center', displayPrint: 'none' }}>
        <DateField label="From" value={from} onChange={setFrom} /><DateField label="To" value={to} onChange={setTo} /><FundField value={fund} onChange={setFund} />{by.field}
        <ExportMenu title={title} subtitle={`${formatDate(from)} to ${formatDate(to)}`} />
      </Stack>
      <ErrorAlert error={r.error} />
      {r.data && (
        <>
          <Typography variant="h6">{title} · {formatDate(r.data.from)} to {formatDate(r.data.to)}</Typography>
          <CoverageNote coverage={r.data.coverage} />
          <Table size="small" aria-label={title}>
            <TableHead><TableRow><TableCell>Fund / bank account</TableCell><TableCell align="right">Issued</TableCell><TableCell align="right">Taken back</TableCell><TableCell align="right">Issued, net</TableCell><TableCell align="right">Released</TableCell><TableCell align="right">Outstanding at the end</TableCell></TableRow></TableHead>
            <TableBody>
              {r.data.funds.map((f) => (
                <Fragment key={f.fundCode}>
                  <TableRow sx={{ bgcolor: 'action.hover' }}><TableCell><strong>{f.fundName}</strong></TableCell><SumCells s={f.sums} /></TableRow>
                  {f.bankAccounts.map((b) => {
                    const key = f.fundCode + b.bankAccountCode
                    return (
                      <Fragment key={key}>
                        <TableRow>
                          <TableCell sx={{ pl: 4 }}><MuiLink component="button" onClick={() => setOpen(open === key ? null : key)}>{b.bankAccountCode} · {b.bankName}</MuiLink></TableCell>
                          <SumCells s={b.sums} />
                        </TableRow>
                        {open === key && (
                          <TableRow><TableCell colSpan={6}>
                            <Table size="small" aria-label={`Checks ${b.bankAccountCode}`}>
                              <TableHead><TableRow><TableCell>Check no.</TableCell><TableCell>Check date</TableCell><TableCell>Released</TableCell><TableCell>DV no.</TableCell><TableCell>Payee</TableCell><TableCell>Office</TableCell><TableCell>In the period</TableCell><TableCell>Status</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
                              <TableBody>
                                {b.checks.map((c) => (
                                  <TableRow key={c.checkId}><TableCell sx={{ fontFamily: 'monospace' }}>{c.checkNo}</TableCell><TableCell>{formatDate(c.checkDate)}</TableCell><TableCell>{formatDate(c.releasedOn)}</TableCell>
                                    <TableCell sx={{ fontFamily: 'monospace' }}>{c.dvNo}</TableCell><TableCell>{c.payee}</TableCell><TableCell>{c.office}</TableCell>
                                    <TableCell>{[c.issued && 'issued', c.takenBack && 'taken back', c.released && 'released'].filter(Boolean).join(', ')}</TableCell><TableCell>{c.status}</TableCell>
                                    <TableCell align="right">{peso(c.amount)}</TableCell></TableRow>
                                ))}
                              </TableBody>
                            </Table>
                          </TableCell></TableRow>
                        )}
                      </Fragment>
                    )
                  })}
                </Fragment>
              ))}
              {r.data.funds.length === 0 && <TableRow><TableCell colSpan={6}>No checks issued or released in the period.</TableCell></TableRow>}
            </TableBody>
            <TableFooter><TableRow><TableCell>All funds</TableCell><SumCells s={r.data.total} /></TableRow></TableFooter>
          </Table>
          <Typography variant="caption" color="text.secondary">Click a bank account to list its checks. Taken back: issued in the period and cancelled, spoiled or returned.</Typography>
        </>
      )}
    </>
  )
}

// --- forecast (TOR 15.16) ------------------------------------------------------------------------------------------

function ForecastTab() {
  const fundName = useFundNames()
  const { can } = useSession()
  const [fund, setFund] = useState('')
  const [span, setSpan] = useState('QUARTER')
  const [years, setYears] = useState('3')
  // DEFAULT: the approved default scenario in force (a placeholder until PCSO approves its own); '': open documents only
  const [scenarioId, setScenarioId] = useState('DEFAULT')
  const scenarios = useQuery({ queryKey: ['forecast-scenarios'], queryFn: () => api<Scenario[]>('/api/v1/reports/cash-forecast/scenarios') })
  const chosen: Record<string, string> = scenarioId === 'DEFAULT' ? { useDefault: 'true' } : { scenarioId }
  const r = useQuery({ queryKey: ['forecast-multi', fund, span, years, scenarioId],
    queryFn: () => api<Forecast>(`/api/v1/reports/cash-forecast/multi-year?${q({ fund, granularity: span, years, ...chosen })}`) })
  const [baselineName, setBaselineName] = useState('')
  const save = useAction(() => api<Baseline>('/api/v1/reports/cash-forecast/baselines', { method: 'POST', body: { name: baselineName, fund: fund || null, granularity: span, years: Number(years), scenarioId: r.data?.scenario?.id ?? null } }), [['forecast-baselines']])
  const title = `Cash-flow forecast by ${(SPAN[span] ?? span).toLowerCase()}, ${years} year(s)`
  const approved = (scenarios.data ?? []).filter((s) => s.status === 'APPROVED')
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center', displayPrint: 'none' }}>
        <FundField value={fund} onChange={setFund} />
        <PickField size="small" label="By" value={span} onChange={(e) => setSpan(e.target.value)} sx={{ minWidth: 120 }}>
          {Object.entries(SPAN).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
        </PickField>
        <PickField size="small" label="Years" value={years} onChange={(e) => setYears(e.target.value)} sx={{ minWidth: 100 }}>
          {['1', '2', '3', '4', '5'].map((y) => <MenuItem key={y} value={y}>{y}</MenuItem>)}
        </PickField>
        <PickField size="small" label="Scenario" value={scenarioId} onChange={(e) => setScenarioId(e.target.value)} sx={{ minWidth: 240 }}>
          <MenuItem value="DEFAULT">Default scenario in force</MenuItem>
          <MenuItem value="">Open documents only</MenuItem>{approved.map((s) => <MenuItem key={s.id} value={s.id}>{s.name} ({KIND[s.kind]}){s.placeholder ? ' · placeholder' : ''}</MenuItem>)}
        </PickField>
        <ExportMenu title={title} subtitle={r.data?.scenario ? `Scenario: ${r.data.scenario.name}${r.data.scenario.placeholder ? ' (placeholder)' : ''}` : 'Open documents only'} />
      </Stack>
      <ErrorAlert error={r.error} />
      {r.data && (
        <>
          <Typography variant="h6">{title}{r.data.fundCode ? ` · ${fundName(r.data.fundCode)}` : ''} · to {formatDate(r.data.horizon)}</Typography>
          {r.data.scenario && (
            <Alert severity={r.data.scenario.placeholder ? 'info' : 'success'} sx={{ my: 1 }}>
              Scenario: {r.data.scenario.name}{r.data.scenario.byDefault ? ` — the default scenario in force${r.data.scenario.defaultFrom ? ` since ${formatDate(r.data.scenario.defaultFrom)}` : ''}` : ''}.
              {r.data.scenario.placeholder && <> <strong>Placeholder assumptions</strong>: PCSO replaces them by preparing its own scenario marked as the default from a date, approved by another person.</>}
            </Alert>
          )}
          {r.data.notes.filter((x) => !x.startsWith('PLACEHOLDER')).map((x) => <Typography key={x} variant="body2" color="text.secondary">{x}</Typography>)}
          {r.data.funds.map((f) => (
            <Box key={f.fundCode} sx={{ my: 3 }}>
              <Alert severity={f.firstShortfall ? 'warning' : 'success'} sx={{ mb: 1 }}>
                {fundName(f.fundCode)}: opening cash {peso(f.opening)}; lowest expected {peso(f.lowestClosing)}{f.firstShortfall ? `; cash runs short from ${formatDate(f.firstShortfall)}` : ''}.
              </Alert>
              <Box sx={{ overflowX: 'auto' }}>
                <Table size="small" aria-label={`Forecast ${fundName(f.fundCode)}`}>
                  <TableHead><TableRow><TableCell>Period</TableCell><TableCell align="right">Opening</TableCell><TableCell align="right">Receipts: documents</TableCell><TableCell align="right">Receipts: assumptions</TableCell><TableCell align="right">Payments: documents</TableCell><TableCell align="right">Payments: assumptions</TableCell><TableCell align="right">Closing</TableCell></TableRow></TableHead>
                  <TableBody>
                    {f.periods.map((p) => (
                      <TableRow key={p.no}><TableCell>{p.label}</TableCell><TableCell align="right">{peso(p.opening)}</TableCell><TableCell align="right">{peso(p.documentReceipts)}</TableCell>
                        <TableCell align="right">{peso(p.assumedReceipts)}</TableCell><TableCell align="right">{peso(p.documentPayments)}</TableCell><TableCell align="right">{peso(p.assumedPayments)}</TableCell>
                        <TableCell align="right" sx={{ color: p.closing < 0 ? 'error.main' : undefined }}>{peso(p.closing)}</TableCell></TableRow>
                    ))}
                  </TableBody>
                </Table>
              </Box>
              <Table size="small" aria-label={`Forecast per year ${fundName(f.fundCode)}`} sx={{ mt: 1, maxWidth: 700 }}>
                <TableHead><TableRow><TableCell>Year</TableCell><TableCell align="right">Receipts</TableCell><TableCell align="right">Payments</TableCell><TableCell align="right">Net</TableCell><TableCell align="right">Closing</TableCell></TableRow></TableHead>
                <TableBody>{f.years.map((y) => <TableRow key={y.year}><TableCell>{y.year}</TableCell><TableCell align="right">{peso(y.receipts)}</TableCell><TableCell align="right">{peso(y.payments)}</TableCell><TableCell align="right">{peso(y.net)}</TableCell><TableCell align="right">{peso(y.closing)}</TableCell></TableRow>)}</TableBody>
              </Table>
            </Box>
          ))}
        </>
      )}
      {can('rpt:forecast:prepare') && (
        <Stack direction="row" sx={{ gap: 2, my: 2, alignItems: 'center', displayPrint: 'none' }}>
          <TextField size="small" label="Baseline name" value={baselineName} onChange={(e) => setBaselineName(e.target.value)} sx={{ minWidth: 320 }} slotProps={{ htmlInput: { maxLength: 120 } }} />
          <Button variant="outlined" disabled={!baselineName.trim() || save.isPending} onClick={() => save.mutate(undefined, { onSuccess: () => setBaselineName('') })}>Save this forecast as a baseline</Button>
          <ErrorAlert error={save.error} />
        </Stack>
      )}
      <Baselines />
      <Scenarios scenarios={scenarios.data ?? []} />
    </>
  )
}

function Baselines() {
  const fundName = useFundNames()
  const list = useQuery({ queryKey: ['forecast-baselines'], queryFn: () => api<Baseline[]>('/api/v1/reports/cash-forecast/baselines') })
  const [id, setId] = useState('')
  const v = useQuery({ queryKey: ['forecast-variance', id], enabled: !!id, queryFn: () => api<Variance>(`/api/v1/reports/cash-forecast/baselines/${id}/variance`) })
  return (
    <Box sx={{ mt: 4 }}>
      <Typography variant="h6">Actual versus forecast</Typography>
      <ErrorAlert error={list.error ?? v.error} />
      <PickField size="small" label="Baseline" value={id} onChange={(e) => setId(e.target.value)} sx={{ minWidth: 420, my: 1, displayPrint: 'none' }}>
        {(list.data ?? []).map((b) => <MenuItem key={b.id} value={b.id}>{b.name} · {SPAN[b.granularity]} · saved {formatDateTime(b.savedAt)} by {b.savedBy}</MenuItem>)}
      </PickField>
      {v.data && v.data.funds.map((f) => (
        <Box key={f.fundCode} sx={{ mb: 3, overflowX: 'auto' }}>
          <Typography variant="subtitle2">{fundName(f.fundCode)} · baseline "{v.data.baseline.name}"{v.data.baseline.scenarioName ? ` (scenario ${v.data.baseline.scenarioName})` : ''}, run {formatDate(v.data.baseline.asOf)}</Typography>
          <Table size="small" aria-label={`Actual versus forecast ${fundName(f.fundCode)}`}>
            <TableHead><TableRow><TableCell>Period</TableCell><TableCell>Status</TableCell><TableCell align="right">Receipts forecast</TableCell><TableCell align="right">Receipts actual</TableCell><TableCell align="right">Variance</TableCell><TableCell align="right">%</TableCell><TableCell align="right">Payments forecast</TableCell><TableCell align="right">Payments actual</TableCell><TableCell align="right">Variance</TableCell><TableCell align="right">%</TableCell><TableCell align="right">Closing forecast</TableCell><TableCell align="right">Closing actual</TableCell><TableCell align="right">Variance</TableCell></TableRow></TableHead>
            <TableBody>
              {f.periods.map((p) => (
                <TableRow key={p.no}><TableCell>{p.label}</TableCell><TableCell>{VSTATUS[p.status]}</TableCell>
                  <TableCell align="right">{n(p.forecastReceipts)}</TableCell><TableCell align="right">{n(p.actualReceipts)}</TableCell><TableCell align="right">{n(p.receiptsVariance)}</TableCell><TableCell align="right">{pct(p.receiptsVariancePct)}</TableCell>
                  <TableCell align="right">{n(p.forecastPayments)}</TableCell><TableCell align="right">{n(p.actualPayments)}</TableCell><TableCell align="right">{n(p.paymentsVariance)}</TableCell><TableCell align="right">{pct(p.paymentsVariancePct)}</TableCell>
                  <TableCell align="right">{n(p.forecastClosing)}</TableCell><TableCell align="right">{n(p.actualClosing)}</TableCell><TableCell align="right">{n(p.closingVariance)}</TableCell></TableRow>
              ))}
            </TableBody>
            <TableFooter><TableRow><TableCell colSpan={2}>Periods begun</TableCell><TableCell align="right">{peso(f.forecastReceipts)}</TableCell><TableCell align="right">{peso(f.actualReceipts)}</TableCell><TableCell align="right">{peso(f.actualReceipts - f.forecastReceipts)}</TableCell><TableCell /><TableCell align="right">{peso(f.forecastPayments)}</TableCell><TableCell align="right">{peso(f.actualPayments)}</TableCell><TableCell align="right">{peso(f.actualPayments - f.forecastPayments)}</TableCell><TableCell colSpan={4} /></TableRow></TableFooter>
          </Table>
        </Box>
      ))}
    </Box>
  )
}

const emptyAssumption = (): Assumption => ({ fundCode: 'OPERATING', direction: 'IN', category: '', basis: '', annualAmount: 0, growthPct: 0, fromYear: new Date().getFullYear() + 1, toYear: new Date().getFullYear() + 3 })

function Scenarios({ scenarios }: { scenarios: Scenario[] }) {
  const fundName = useFundNames()
  const funds = useFunds()
  const { can } = useSession()
  const [edit, setEdit] = useState<{ id: string | null; name: string; kind: string; description: string; receiptsPct: string; receiptDelayDays: string; paymentDelayDays: string; assumptions: Assumption[]; placeholder: boolean; defaultScenario: boolean; defaultFrom: string } | null>(null)
  const [decide, setDecide] = useState<{ id: string; action: 'approve' | 'reject' | 'retire' } | null>(null)
  const keys = [['forecast-scenarios'], ['forecast-multi']]
  const saveScenario = useAction(() => {
    const body = { name: edit!.name, kind: edit!.kind, description: edit!.description, receiptsPct: Number(edit!.receiptsPct), receiptDelayDays: Number(edit!.receiptDelayDays), paymentDelayDays: Number(edit!.paymentDelayDays), placeholder: edit!.placeholder, defaultScenario: edit!.defaultScenario, defaultFrom: edit!.defaultScenario ? edit!.defaultFrom : null, assumptions: edit!.assumptions.map((a) => ({ ...a, annualAmount: Number(a.annualAmount), growthPct: Number(a.growthPct), fromYear: Number(a.fromYear), toYear: Number(a.toYear) })) }
    return edit!.id ? api<Scenario>(`/api/v1/reports/cash-forecast/scenarios/${edit!.id}`, { method: 'PUT', body }) : api<Scenario>('/api/v1/reports/cash-forecast/scenarios', { method: 'POST', body })
  }, keys)
  const submit = useAction((id: string) => api<Scenario>(`/api/v1/reports/cash-forecast/scenarios/${id}/submit`, { method: 'POST' }), keys)
  const decision = useAction(({ id, action, reason }: { id: string; action: string; reason: string }) => api<Scenario>(`/api/v1/reports/cash-forecast/scenarios/${id}/${action}`, { method: 'POST', body: { reason } }), keys)
  const setA = (i: number, k: keyof Assumption, v: string) => setEdit({ ...edit!, assumptions: edit!.assumptions.map((a, j) => (j === i ? { ...a, [k]: v } : a)) })
  return (
    <Box sx={{ mt: 4, displayPrint: 'none' }}>
      <Stack direction="row" sx={{ alignItems: 'center', gap: 2 }}>
        <Typography variant="h6">Scenarios and assumptions</Typography>
        {can('rpt:forecast:prepare') && <Button variant="outlined" size="small" onClick={() => setEdit({ id: null, name: '', kind: 'BASE', description: '', receiptsPct: '100', receiptDelayDays: '0', paymentDelayDays: '0', assumptions: [emptyAssumption()], placeholder: false, defaultScenario: false, defaultFrom: today() })}>New scenario</Button>}
      </Stack>
      <ErrorAlert error={submit.error ?? decision.error} />
      <Table size="small" aria-label="Forecast scenarios">
        <TableHead><TableRow><TableCell>Scenario</TableCell><TableCell>Case</TableCell><TableCell>Open documents</TableCell><TableCell>Assumptions</TableCell><TableCell>Status</TableCell><TableCell>Prepared</TableCell><TableCell>Decided</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {scenarios.map((s) => (
            <TableRow key={s.id}>
              <TableCell>{s.name}{s.description && <Typography variant="caption" component="div" color="text.secondary">{s.description}</Typography>}
                {(s.placeholder || s.defaultScenario) && <Typography variant="caption" component="div">{[s.placeholder ? 'Placeholder' : null, s.defaultScenario ? `Default from ${formatDate(s.defaultFrom ?? '')}` : null].filter(Boolean).join(' · ')}</Typography>}
              </TableCell>
              <TableCell>{KIND[s.kind]}</TableCell>
              <TableCell>{s.receiptsPct}% of receipts collected, {s.receiptDelayDays} days late; payments {s.paymentDelayDays} days late</TableCell>
              <TableCell>{s.assumptions.map((a) => <div key={a.lineNo}>{fundName(a.fundCode)} · {a.direction === 'IN' ? 'receipt' : 'payment'} · {a.category}: {peso(a.annualAmount)} a year{Number(a.growthPct) ? `, ${a.growthPct}% a year` : ''}, {a.fromYear}–{a.toYear}</div>)}</TableCell>
              <TableCell>{STATUS[s.status]}{s.decisionReason && <Typography variant="caption" component="div">{s.decisionReason}</Typography>}</TableCell>
              <TableCell>{s.preparedBy}<Typography variant="caption" component="div">{formatDateTime(s.preparedAt)}</Typography></TableCell>
              <TableCell>{s.decidedBy}{s.decidedAt && <Typography variant="caption" component="div">{formatDateTime(s.decidedAt)}</Typography>}</TableCell>
              <TableCell>
                {can('rpt:forecast:prepare') && (s.status === 'DRAFT' || s.status === 'REJECTED') && <Button size="small" onClick={() => setEdit({ id: s.id, name: s.name, kind: s.kind, description: s.description ?? '', receiptsPct: String(s.receiptsPct), receiptDelayDays: String(s.receiptDelayDays), paymentDelayDays: String(s.paymentDelayDays), assumptions: s.assumptions, placeholder: s.placeholder, defaultScenario: s.defaultScenario, defaultFrom: s.defaultFrom ?? today() })}>Change</Button>}
                {can('rpt:forecast:prepare') && s.status === 'DRAFT' && <Button size="small" onClick={() => submit.mutate(s.id)}>Submit</Button>}
                {can('rpt:forecast:approve') && !s.mine && s.status === 'PENDING_APPROVAL' && <><Button size="small" onClick={() => setDecide({ id: s.id, action: 'approve' })}>Approve</Button><Button size="small" color="error" onClick={() => setDecide({ id: s.id, action: 'reject' })}>Disapprove</Button></>}
                {can('rpt:forecast:approve') && !s.mine && s.status === 'APPROVED' && <Button size="small" onClick={() => setDecide({ id: s.id, action: 'retire' })}>Retire</Button>}
              </TableCell>
            </TableRow>
          ))}
          {scenarios.length === 0 && <TableRow><TableCell colSpan={8}>No scenario yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {edit && (
        <Dialog open onClose={() => setEdit(null)} fullWidth maxWidth="lg">
          <DialogTitle>{edit.id ? 'Change scenario' : 'New scenario'}</DialogTitle>
          <DialogContent>
            <ErrorAlert error={saveScenario.error} />
            <Stack direction="row" sx={{ gap: 2, mt: 1, flexWrap: 'wrap' }}>
              <TextField size="small" label="Name" value={edit.name} onChange={(e) => setEdit({ ...edit, name: e.target.value })} required sx={{ minWidth: 300 }} />
              <PickField size="small" label="Case" value={edit.kind} onChange={(e) => setEdit({ ...edit, kind: e.target.value })} sx={{ minWidth: 160 }}>
                {Object.entries(KIND).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
              </PickField>
              <TextField size="small" label="Open receipts collected (%)" type="number" value={edit.receiptsPct} onChange={(e) => setEdit({ ...edit, receiptsPct: e.target.value })} />
              <TextField size="small" label="Receipts late by (days)" type="number" value={edit.receiptDelayDays} onChange={(e) => setEdit({ ...edit, receiptDelayDays: e.target.value })} />
              <TextField size="small" label="Payments late by (days)" type="number" value={edit.paymentDelayDays} onChange={(e) => setEdit({ ...edit, paymentDelayDays: e.target.value })} />
            </Stack>
            <Stack direction="row" sx={{ gap: 2, mt: 2, flexWrap: 'wrap', alignItems: 'center' }}>
              <FormControlLabel control={<Checkbox checked={edit.defaultScenario} onChange={(e) => setEdit({ ...edit, defaultScenario: e.target.checked })} />} label="Default scenario of the forecast once approved" />
              {edit.defaultScenario && <DateField label="Default from" value={edit.defaultFrom} onChange={(v) => setEdit({ ...edit, defaultFrom: v })} />}
              <FormControlLabel control={<Checkbox checked={edit.placeholder} onChange={(e) => setEdit({ ...edit, placeholder: e.target.checked })} />} label="Placeholder assumptions (not yet confirmed by PCSO)" />
            </Stack>
            <TextField size="small" label="Basis of the assumptions" value={edit.description} onChange={(e) => setEdit({ ...edit, description: e.target.value })} fullWidth multiline sx={{ my: 2 }} />
            <Table size="small" aria-label="Assumptions">
              <TableHead><TableRow><TableCell>Fund</TableCell><TableCell>Receipt or payment</TableCell><TableCell>What</TableCell><TableCell>Basis</TableCell><TableCell>Yearly amount</TableCell><TableCell>Yearly change (%)</TableCell><TableCell>From year</TableCell><TableCell>To year</TableCell><TableCell /></TableRow></TableHead>
              <TableBody>
                {edit.assumptions.map((a, i) => (
                  <TableRow key={i}>
                    <TableCell><PickField size="small" label="Fund" value={a.fundCode} onChange={(e) => setA(i, 'fundCode', e.target.value)}>{funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}</PickField></TableCell>
                    <TableCell><PickField size="small" label="Kind" value={a.direction} onChange={(e) => setA(i, 'direction', e.target.value)}><MenuItem value="IN">Receipt</MenuItem><MenuItem value="OUT">Payment</MenuItem></PickField></TableCell>
                    <TableCell><TextField size="small" value={a.category} onChange={(e) => setA(i, 'category', e.target.value)} slotProps={{ htmlInput: { maxLength: 120, 'aria-label': 'What' } }} /></TableCell>
                    <TableCell><TextField size="small" value={a.basis ?? ''} onChange={(e) => setA(i, 'basis', e.target.value)} slotProps={{ htmlInput: { maxLength: 500, 'aria-label': 'Basis' } }} /></TableCell>
                    <TableCell><TextField size="small" type="number" value={a.annualAmount} onChange={(e) => setA(i, 'annualAmount', e.target.value)} slotProps={{ htmlInput: { 'aria-label': 'Yearly amount' } }} /></TableCell>
                    <TableCell><TextField size="small" type="number" value={a.growthPct} onChange={(e) => setA(i, 'growthPct', e.target.value)} slotProps={{ htmlInput: { 'aria-label': 'Yearly change' } }} sx={{ width: 100 }} /></TableCell>
                    <TableCell><TextField size="small" type="number" value={a.fromYear} onChange={(e) => setA(i, 'fromYear', e.target.value)} slotProps={{ htmlInput: { 'aria-label': 'From year' } }} sx={{ width: 100 }} /></TableCell>
                    <TableCell><TextField size="small" type="number" value={a.toYear} onChange={(e) => setA(i, 'toYear', e.target.value)} slotProps={{ htmlInput: { 'aria-label': 'To year' } }} sx={{ width: 100 }} /></TableCell>
                    <TableCell><IconButton aria-label="Remove assumption" onClick={() => setEdit({ ...edit, assumptions: edit.assumptions.filter((_, j) => j !== i) })}>×</IconButton></TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
            <Button size="small" onClick={() => setEdit({ ...edit, assumptions: [...edit.assumptions, emptyAssumption()] })}>Add assumption</Button>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setEdit(null)}>Cancel</Button>
            <Button variant="contained" disabled={!edit.name.trim() || saveScenario.isPending} onClick={() => saveScenario.mutate(undefined, { onSuccess: () => setEdit(null) })}>Save as draft</Button>
          </DialogActions>
        </Dialog>
      )}
      {decide && (
        <ReasonDialog open title={decide.action === 'approve' ? 'Approve scenario' : decide.action === 'reject' ? 'Disapprove scenario' : 'Retire scenario'}
          description={decide.action === 'approve' ? 'Once approved, the scenario can be used by the forecast and is no longer changed.' : undefined}
          confirmLabel={decide.action === 'approve' ? 'Approve' : decide.action === 'reject' ? 'Disapprove' : 'Retire'} reasonRequired={decide.action !== 'approve'}
          danger={decide.action !== 'approve'} busy={decision.isPending} error={decision.error}
          onConfirm={(reason) => decision.mutate({ id: decide.id, action: decide.action, reason }, { onSuccess: () => setDecide(null) })} onClose={() => setDecide(null)} />
      )}
    </Box>
  )
}
