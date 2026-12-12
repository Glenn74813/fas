import { Alert, Button, Checkbox, Chip, FormControlLabel, MenuItem, Stack, Tab, Table, TableBody, TableCell, TableFooter, TableHead, TableRow, Tabs, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { FiscalYear, GeneralLedger, Ref, TrialBalance, UnitNode } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, formatDateTime, readableCode, today } from '../app/components'
import { SubledgerReconciliation } from './SubledgerReconciliation'
import { PostingExceptions } from './PostingExceptions'
import { ACCOUNTS, AccountField } from '../app/AccountField'
import { AccountTrendView, GeneralJournalView, PostClosingView, SubsidiaryLedgerView, VarianceView } from './Books'
import { InterBranchView } from './InterBranch'
import { moduleName, peso } from './JournalsPage'
import { PickField } from '../app/PickField'
import { CoverageNote, useReportBy } from '../app/ReportBy'
import { ledgerLink } from '../app/Drilldown'
import { CumulativeBalanceView } from './CumulativeBalance'

/** Signed debit-positive balance shown on its side. */
export function sided(n: number): string {
  if (n === 0) return peso(0)
  return n > 0 ? `${peso(n)} Dr` : `${peso(-n)} Cr`
}

export function LedgerPage() {
  const [params, setParams] = useSearchParams()
  const tabs = ['tb', 'gl', 'gj', 'sub', 'recon', 'exceptions', 'trend', 'cumulative', 'variance', 'closing', 'branches']
  const tab = tabs.includes(params.get('tab') ?? '') ? params.get('tab')! : 'tb'
  return (
    <>
      <PageHeader title="Ledgers and books" subtitle="Trial balances, the general ledger, the General Journal and subsidiary ledgers from posted journals. Select a journal number to open it." />
      <Tabs value={tab} onChange={(_, v) => setParams(v === 'tb' ? {} : { tab: v })} sx={{ mb: 2 }} variant="scrollable" allowScrollButtonsMobile>
        <Tab value="tb" label="Trial balance" />
        <Tab value="gl" label="General ledger" />
        <Tab value="gj" label="General journal" />
        <Tab value="sub" label="Subsidiary ledgers" />
        <Tab value="recon" label="Subsidiary ledgers vs GL" />
        <Tab value="exceptions" label="Posting exceptions" />
        <Tab value="trend" label="Account trend" />
        <Tab value="cumulative" label="Cumulative balance" />
        <Tab value="variance" label="Variance" />
        <Tab value="closing" label="Post-closing trial balance" />
        <Tab value="branches" label="Branches and consolidation" />
      </Tabs>
      {tab === 'tb' && <TrialBalanceView />}
      {tab === 'gl' && <GeneralLedgerView />}
      {tab === 'gj' && <GeneralJournalView />}
      {tab === 'sub' && <SubsidiaryLedgerView />}
      {tab === 'recon' && <SubledgerReconciliation />}
      {tab === 'exceptions' && <PostingExceptions />}
      {tab === 'trend' && <AccountTrendView />}
      {tab === 'variance' && <VarianceView />}
      {tab === 'closing' && <PostClosingView />}
      {tab === 'branches' && <InterBranchView />}
      {tab === 'cumulative' && <CumulativeBalanceView />}
    </>
  )
}

function useFilters() {
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units') })
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  return { units: units.data ?? [], funds: funds.data ?? [] }
}

function TrialBalanceView() {
  const years = useQuery({ queryKey: ['fiscal-years'], queryFn: () => api<FiscalYear[]>('/api/v1/accounting/fiscal-years') })
  const { units, funds } = useFilters()
  const [periodId, setPeriodId] = useState('')
  const [fund, setFund] = useState('')
  const [unit, setUnit] = useState('')
  const [below, setBelow] = useState(false)
  const by = useReportBy()
  const query = new URLSearchParams({ periodId, ...(fund && { fund }), ...(unit && { orgUnitId: unit }), ...(unit && below && { includeSubUnits: 'true' }),
    ...by.params }).toString()
  const tb = useQuery({ queryKey: ['trial-balance', query], enabled: !!periodId,
    queryFn: () => api<TrialBalance>(`/api/v1/accounting/reports/trial-balance?${query}`) })
  const periods = (years.data ?? []).flatMap((y) => y.periods)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <PickField label="Period" value={periodId} onChange={(e) => setPeriodId(e.target.value)} sx={{ minWidth: 240 }}>
          {periods.map((p) => <MenuItem key={p.id} value={p.id}>{p.name} ({readableCode(p.status)})</MenuItem>)}
        </PickField>
        <PickField label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">All funds</MenuItem>
          {funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
        </PickField>
        <PickField label="Org unit" value={unit} onChange={(e) => setUnit(e.target.value)} sx={{ minWidth: 220 }}>
          <MenuItem value="">All units</MenuItem>
          {units.map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
        </PickField>
        {unit && <FormControlLabel control={<Checkbox checked={below} onChange={(_, c) => setBelow(c)} />} label="Include offices below (cost centre)" />}
        {by.field}
        {periodId && <Button href={`/api/v1/accounting/reports/trial-balance.csv?${query}`}>Export CSV</Button>}
      </Stack>
      <ErrorAlert error={years.error ?? tb.error} />
      {tb.data && (
        <>
          <CoverageNote coverage={tb.data.coverage} />
          <Alert severity={tb.data.balanced ? 'success' : 'error'} sx={{ mb: 2 }}>
            {tb.data.periodName} ({formatDate(tb.data.startDate)} – {formatDate(tb.data.endDate)}): {tb.data.balanced ? 'in balance' : 'OUT OF BALANCE — report this to the system administrator'}
          </Alert>
          <Table size="small" aria-label="Trial balance">
            <TableHead><TableRow><TableCell>Account</TableCell><TableCell>Title</TableCell><TableCell align="right">Opening</TableCell><TableCell align="right">Debits</TableCell><TableCell align="right">Credits</TableCell><TableCell align="right">Debit balance</TableCell><TableCell align="right">Credit balance</TableCell></TableRow></TableHead>
            <TableBody>
              {tb.data.rows.map((r) => (
                <TableRow key={r.accountCode ?? 'prior'}>
                  <TableCell sx={{ fontFamily: 'monospace' }}>
                    {r.accountCode ? <Link to={ledgerLink(r.accountCode, tb.data.startDate, tb.data.endDate, { fund, orgUnitId: unit || undefined, params: by.params })}>{r.accountCode}</Link> : '—'}
                  </TableCell>
                  <TableCell>{r.accountName}{r.abnormal && <Chip size="small" color="warning" variant="outlined" sx={{ ml: 1 }}
                    label={`Abnormal: ${r.normalBalance === 'DEBIT' ? 'credit' : 'debit'} balance`} />}</TableCell>
                  <TableCell align="right">{sided(r.opening)}</TableCell>
                  <TableCell align="right">{peso(r.periodDebit)}</TableCell>
                  <TableCell align="right">{peso(r.periodCredit)}</TableCell>
                  <TableCell align="right">{r.closing > 0 ? peso(r.closing) : ''}</TableCell>
                  <TableCell align="right">{r.closing < 0 ? peso(-r.closing) : ''}</TableCell>
                </TableRow>
              ))}
              {tb.data.rows.length === 0 && <TableRow><TableCell colSpan={7}>No postings.</TableCell></TableRow>}
            </TableBody>
            <TableFooter>
              <TableRow>
                <TableCell colSpan={3}>Totals</TableCell>
                <TableCell align="right">{peso(tb.data.periodDebit)}</TableCell><TableCell align="right">{peso(tb.data.periodCredit)}</TableCell>
                <TableCell align="right">{peso(tb.data.totalDebit)}</TableCell><TableCell align="right">{peso(tb.data.totalCredit)}</TableCell>
              </TableRow>
            </TableFooter>
          </Table>
        </>
      )}
    </>
  )
}

/** Who and when (TOR 2.1.7). */
function who(name: string | null | undefined, at: string | null | undefined) {
  return <>{name ?? ''}{at && <Typography variant="caption" color="text.secondary" component="div" sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(at)}</Typography>}</>
}

function GeneralLedgerView() {
  const [params, setParams] = useSearchParams()
  const { units, funds } = useFilters()
  const [form, setForm] = useState({
    account: params.get('account') ?? '',
    from: params.get('from') ?? `${today().slice(0, 4)}-01-01`,
    to: params.get('to') ?? today(),
    fund: params.get('fund') ?? '',
    orgUnitId: params.get('orgUnitId') ?? '',
  })
  // TOR 7.2: opened from a report, the ledger keeps the report's fund, office and Report by (until another is chosen here)
  const carried: Record<string, string> = Object.fromEntries(['dimensionUnitId', 'dimensionAsOf'].map((k) => [k, params.get(k) ?? '']).filter(([, v]) => v))
  const [query, setQuery] = useState(params.get('account') ? new URLSearchParams([...Object.entries(form).filter(([, v]) => v), ...Object.entries(carried)]).toString() : '')
  // TOR 1.2, 1.4: the ledger of the offices under a sector, region, branch …, as the structure stood on the "to" date or stands now
  const by = useReportBy(form.to)
  const gl = useQuery({ queryKey: ['general-ledger', query], enabled: !!query,
    queryFn: () => api<GeneralLedger>(`/api/v1/accounting/reports/general-ledger?${query}`) })
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  const fundName = (code: string) => funds.find((f) => f.code === code)?.name ?? code
  const run = () => {
    const q = new URLSearchParams([...Object.entries(form).filter(([, v]) => v), ...Object.entries(by.unitId ? by.params : carried)])
    setQuery(q.toString())
    setParams({ tab: 'gl', account: form.account, from: form.from, to: form.to, ...(form.fund ? { fund: form.fund } : {}), ...(form.orgUnitId ? { orgUnitId: form.orgUnitId } : {}), ...(by.unitId ? by.params : carried) })
  }
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <AccountField label="Account" value={form.account} onChange={(code) => setForm({ ...form, account: code })} rule={ACCOUNTS.entry} size="medium" width={320} required />
        <TextField type="date" label="From" value={form.from} onChange={set('from')} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="To" value={form.to} onChange={set('to')} slotProps={{ inputLabel: { shrink: true } }} />
        <PickField label="Fund" value={form.fund} onChange={set('fund')} sx={{ minWidth: 160 }}>
          <MenuItem value="">All funds</MenuItem>
          {funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
        </PickField>
        <PickField label="Org unit" value={form.orgUnitId} onChange={set('orgUnitId')} sx={{ minWidth: 220 }}>
          <MenuItem value="">All units</MenuItem>
          {units.map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
        </PickField>
        {by.field}
        <Button variant="contained" disabled={!form.account.trim()} onClick={run}>Show</Button>
      </Stack>
      <ErrorAlert error={gl.error} />
      {gl.data && (
        <>
          <CoverageNote coverage={gl.data.coverage} />
          <Stack direction="row" sx={{ gap: 1, mb: 1, alignItems: 'center' }}>
            <Chip label={`${gl.data.accountCode} ${gl.data.accountName ?? ''}`} />
            <Chip variant="outlined" label={readableCode(gl.data.accountType)} />
            <Button href={`/api/v1/accounting/reports/general-ledger.csv?${query}`}>Export CSV</Button>
          </Stack>
          {gl.data.truncated && <Alert severity="warning" sx={{ mb: 1 }}>Only the first 20,000 lines are shown; narrow the dates.</Alert>}
          <Table size="small" aria-label="General ledger">
            <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Document date</TableCell><TableCell>Journal</TableCell><TableCell>Particulars</TableCell><TableCell>Fund</TableCell><TableCell>Office</TableCell><TableCell>Source</TableCell><TableCell>Prepared</TableCell><TableCell>Approved</TableCell><TableCell>Posted</TableCell><TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell><TableCell align="right">Balance</TableCell></TableRow></TableHead>
            <TableBody>
              <TableRow><TableCell colSpan={12}>Opening balance</TableCell><TableCell align="right">{sided(gl.data.opening)}</TableCell></TableRow>
              {gl.data.lines.map((l, i) => (
                <TableRow key={i}>
                  <TableCell>{formatDate(l.postingDate)}</TableCell>
                  <TableCell>{l.documentDate ? formatDate(l.documentDate) : ''}</TableCell>
                  <TableCell sx={{ fontFamily: 'monospace' }}><Link to={`/journals?id=${l.journalId}`}>{l.journalNo}</Link></TableCell>
                  <TableCell>{l.description}</TableCell><TableCell>{fundName(l.fundCode)}</TableCell><TableCell>{l.orgUnitName ?? l.orgUnitCode}</TableCell>
                  <TableCell>{moduleName(l.sourceModule)}{l.sourceRef ? ` · ${l.sourceRef}` : ''}</TableCell>
                  <TableCell>{who(l.preparedBy, l.preparedAt)}</TableCell>
                  <TableCell>{who(l.approvedBy, l.approvedAt)}</TableCell>
                  <TableCell sx={{ whiteSpace: 'nowrap' }}>{l.postedAt ? formatDateTime(l.postedAt) : ''}</TableCell>
                  <TableCell align="right">{l.debit ? peso(l.debit) : ''}</TableCell>
                  <TableCell align="right">{l.credit ? peso(l.credit) : ''}</TableCell>
                  <TableCell align="right">{sided(l.balance)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
            <TableFooter>
              <TableRow><TableCell colSpan={10}>Totals / closing</TableCell><TableCell align="right">{peso(gl.data.totalDebit)}</TableCell><TableCell align="right">{peso(gl.data.totalCredit)}</TableCell><TableCell align="right">{sided(gl.data.closing)}</TableCell></TableRow>
            </TableFooter>
          </Table>
        </>
      )}
    </>
  )
}
