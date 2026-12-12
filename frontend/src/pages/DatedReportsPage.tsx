import { Alert, Box, Button, Checkbox, FormControlLabel, ListSubheader, MenuItem, Stack, Tab, Table, TableBody, TableCell, TableFooter, TableHead, TableRow, Tabs, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { Ref, UnitNode } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, today } from '../app/components'
import { PickField } from '../app/PickField'
import { CoverageNote, useReportBy } from '../app/ReportBy'
import { DrillAmount, LineComponentsDialog, ledgerLink, type DrillContext } from '../app/Drilldown'
import { Link } from 'react-router'
import type { CoaSegment } from '../app/SegmentFields'
import { peso } from './JournalsPage'
import {
  FREQUENCIES, datedQuery, percent, presets, yearEarlier,
  type DatedDefinition, type DatedFilters, type DatedStatement, type DatedTrialBalance,
} from './datedReports'

const ADDRESS = 'Sun Plaza Building, 571 Shaw Blvd. (corner Princeton St.), Mandaluyong City, 1552 Metro Manila'
const GROUPS: [string, string][] = [['NONE', 'No grouping'], ['FUND', 'Fund'], ['OFFICE', 'Office (cost centre)'], ['AREA', 'Area'], ['REGION', 'Region'], ['BRANCH', 'Branch'], ['SEGMENT', 'Chart segment']]
const FUND_REPORTS: [string, string][] = [['PRIZE', 'Prize Fund utilization'], ['CHARITY', 'Charity Fund utilization'], ['OPERATING', 'Operating Fund utilization']]

const amount = (n: number | null | undefined) => (n === null || n === undefined ? '' : peso(n))
const sided = (n: number) => (n === 0 ? peso(0) : n > 0 ? `${peso(n)} Dr` : `${peso(-n)} Cr`)

/**
 * Financial reports by date (TOR 6.1-6.10): the statements, the fund utilization reports and the trial balance for any
 * dates, in daily to yearly columns side by side, compared with other dates, filtered by fund, office and Report by.
 */
export function DatedReportsPage() {
  const [params, setParams] = useSearchParams()
  const tab = params.get('tab') ?? 'statements'
  return (
    <>
      <Box sx={{ displayPrint: 'none' }}>
        <PageHeader title="Financial reports by date"
          subtitle="Statements, fund utilization and the trial balance for any dates: daily, monthly, quarterly, semi-annual or yearly columns side by side, compared with other dates, by fund, office, region or branch." />
        <Tabs value={tab} onChange={(_, v) => setParams({ tab: v })} sx={{ mb: 2 }}>
          <Tab value="statements" label="Financial statements" />
          <Tab value="funds" label="Fund utilization" />
          <Tab value="tb" label="Trial balance" />
        </Tabs>
      </Box>
      {tab === 'statements' && <StatementsTab />}
      {tab === 'funds' && <FundsTab />}
      {tab === 'tb' && <TrialBalanceTab />}
    </>
  )
}

/** The filters every tab shares: dates, frequency, comparisons, fund, office and Report by. */
function useDatedFilters(options: { fund: boolean; eliminateDefault: boolean }) {
  const now = today()
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units') })
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const [from, setFrom] = useState(`${now.slice(0, 4)}-01-01`)
  const [to, setTo] = useState(now)
  const [frequency, setFrequency] = useState('NONE')
  const [compare, setCompare] = useState<string[]>([])
  const [fund, setFund] = useState('')
  const [orgUnitId, setOrgUnitId] = useState('')
  const [subUnits, setSubUnits] = useState(true)
  const [eliminate, setEliminate] = useState(options.eliminateDefault)
  const by = useReportBy(to)
  const filters: DatedFilters = { from, to, frequency, compare, fund: options.fund ? fund : '', orgUnitId, subUnits, eliminate, dimension: by.params }
  const fields = (
    <Stack sx={{ gap: 2, mb: 2, displayPrint: 'none' }}>
      <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <PickField label="Dates" value="" onChange={(e) => { const p = presets(now).find((x) => x.label === e.target.value); if (p) { setFrom(p.from); setTo(p.to) } }}
          sx={{ minWidth: 190 }}>
          {presets(now).map((p) => <MenuItem key={p.label} value={p.label}>{p.label}</MenuItem>)}
        </PickField>
        <TextField type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="To (as of)" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <PickField label="Columns" value={frequency} onChange={(e) => setFrequency(e.target.value)} sx={{ minWidth: 220 }}>
          {FREQUENCIES.map(([v, l]) => <MenuItem key={v} value={v}>{l}</MenuItem>)}
        </PickField>
        {compare.map((d, i) => (
          <TextField key={i} type="date" label={`Compare as of (${i + 1})`} value={d} slotProps={{ inputLabel: { shrink: true } }}
            onChange={(e) => setCompare(compare.map((x, k) => (k === i ? e.target.value : x)))} />
        ))}
        {compare.length < 4 && <Button onClick={() => setCompare([...compare, yearEarlier(compare[compare.length - 1] ?? to)])}>Add a comparison date</Button>}
        {compare.length > 0 && <Button color="inherit" onClick={() => setCompare(compare.slice(0, -1))}>Remove a comparison</Button>}
      </Stack>
      <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        {options.fund && (
          <PickField label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 170 }}>
            <MenuItem value="">All funds</MenuItem>
            {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
          </PickField>
        )}
        <PickField label="Office (department or unit)" value={orgUnitId} onChange={(e) => setOrgUnitId(e.target.value)} sx={{ minWidth: 240 }}>
          <MenuItem value="">All offices</MenuItem>
          {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.name}</MenuItem>)}
        </PickField>
        {orgUnitId && <FormControlLabel control={<Checkbox checked={subUnits} onChange={(_, c) => setSubUnits(c)} />} label="With the offices below it" />}
        {by.field}
        {!orgUnitId && !by.unitId && (
          <FormControlLabel control={<Checkbox checked={eliminate} onChange={(_, c) => setEliminate(c)} />}
            label="Consolidated: offset the head office and branch reciprocal accounts" />
        )}
      </Stack>
    </Stack>
  )
  return { filters, fields, fundName: (code: string | null) => (code ? (funds.data ?? []).find((f) => f.code === code)?.name ?? code : 'All funds') }
}

function StatementsTab() {
  const list = useQuery({ queryKey: ['dated-statements'], queryFn: () => api<DatedDefinition[]>('/api/v1/reports/dated/statements') })
  const [code, setCode] = useState('COA_SFP')
  const f = useDatedFilters({ fund: true, eliminateDefault: true })
  const groups = [...new Set((list.data ?? []).map((d) => d.group))]
  const query = datedQuery(f.filters)
  const r = useQuery({ queryKey: ['dated-statement', code, query], enabled: !!code,
    queryFn: () => api<DatedStatement>(`/api/v1/reports/dated/statements/${code}?${query}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, displayPrint: 'none' }}>
        <PickField label="Statement" value={code} onChange={(e) => setCode(e.target.value)} sx={{ minWidth: 380 }}>
          {groups.flatMap((g) => [<ListSubheader key={g}>{g}</ListSubheader>,
            ...(list.data ?? []).filter((d) => d.group === g).map((d) => <MenuItem key={d.code} value={d.code}>{d.name}</MenuItem>)])}
        </PickField>
      </Stack>
      {f.fields}
      <ErrorAlert error={list.error ?? r.error} />
      {r.data && <StatementView r={r.data} drill={drillOf(f.filters, r.data.fundCode)} />}
    </>
  )
}

function FundsTab() {
  const [fund, setFund] = useState('PRIZE')
  const f = useDatedFilters({ fund: false, eliminateDefault: false })
  const query = datedQuery(f.filters)
  const r = useQuery({ queryKey: ['fund-utilization', fund, query],
    queryFn: () => api<DatedStatement>(`/api/v1/reports/dated/fund-utilization/${fund}?${query}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, displayPrint: 'none' }}>
        <PickField label="Report" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 300 }}>
          {FUND_REPORTS.map(([v, l]) => <MenuItem key={v} value={v}>{l}</MenuItem>)}
        </PickField>
      </Stack>
      {f.fields}
      <ErrorAlert error={r.error} />
      {r.data && <StatementView r={r.data} drill={drillOf(f.filters, null)} />}
    </>
  )
}

/** The agency's heading, as COA prints statements. */
function Heading({ name, from, to, fundName, coverage, balance }: { name: string; from: string; to: string; fundName: string; coverage: string; balance: boolean }) {
  return (
    <Stack sx={{ alignItems: 'center', textAlign: 'center', mb: 2 }}>
      <Typography sx={{ fontWeight: 700 }}>PHILIPPINE CHARITY SWEEPSTAKES OFFICE</Typography>
      <Typography variant="caption">{ADDRESS}</Typography>
      <Typography variant="h6" component="h2" sx={{ mt: 1 }}>{name.toUpperCase()}</Typography>
      <Typography variant="body2">{balance ? `As at ${formatDate(to)}` : `For the period ${formatDate(from)} to ${formatDate(to)}`}</Typography>
      <Typography variant="caption" color="text.secondary">({fundName}, in Philippine Peso)</Typography>
      {coverage && <Typography variant="caption" color="text.secondary">{coverage}</Typography>}
    </Stack>
  )
}

/** The report's filters a drilldown keeps (TOR 7.7): fund, office and Report by; the dates come from the column. */
function drillOf(f: DatedFilters, fund: string | null): Omit<DrillContext, 'code' | 'from' | 'to'> {
  return { fund: fund ?? undefined, orgUnitId: f.orgUnitId || undefined, params: f.dimension, eliminate: f.eliminate }
}

/** A statement by date; each amount opens the accounts (or lines) that make it up for that column's dates. */
function StatementView({ r, drill }: { r: DatedStatement; drill: Omit<DrillContext, 'code' | 'from' | 'to'> }) {
  const bold = (kind: string) => (kind === 'ACCOUNTS' ? 400 : 700)
  const [open, setOpen] = useState<{ lineNo: number; column: number } | null>(null)
  const cell = (l: DatedStatement['lines'][number], a: number | null, i: number) => {
    if (l.kind === 'HEADER' || a === null || a === undefined) return ''
    const c = r.columns[i]
    if (!c) return amount(a)
    return <DrillAmount value={a} label={`${l.label}, ${c.label}`} bold={l.kind === 'TOTAL'} onOpen={() => setOpen({ lineNo: l.lineNo, column: i })} />
  }
  const column = open ? r.columns[open.column] : undefined
  return (
    <Box>
      <Heading name={r.name} from={r.from} to={r.to} fundName={r.fundName} coverage={r.coverage} balance={r.basis === 'BALANCE'} />
      {r.eliminations.length > 0 && (
        <Typography variant="caption" color="text.secondary" component="div" sx={{ mb: 1, displayPrint: 'none' }}>
          Opening an amount shows the accounts as booked and, for a reciprocal account, its elimination entry, so the parts add up to the consolidated amount; the eliminations are also listed below the statement.
        </Typography>
      )}
      {r.source === 'DEFAULT_FORMAT' && (
        <Alert severity="info" sx={{ mb: 1, displayPrint: 'none' }}>
          The default format, built on PCSO's charter and the COA chart of accounts. An approved layout with this report's name replaces it (Financial statements, Propose a layout).
        </Alert>
      )}
      {r.unmappedAccounts.length > 0 && <Alert severity="warning" sx={{ mb: 1, displayPrint: 'none' }}>Accounts with amounts that no line takes: {r.unmappedAccounts.join(', ')}</Alert>}
      <Table size="small" aria-label={r.name}>
        <TableHead>
          <TableRow>
            <TableCell />
            {r.columns.map((c, i) => <TableCell key={i} align="right" sx={{ fontWeight: 700 }}>{c.label}</TableCell>)}
            {r.variances.flatMap((v, i) => [
              <TableCell key={`v${i}`} align="right" sx={{ fontWeight: 700 }}>Variance against {r.columns[v.against]?.label}</TableCell>,
              <TableCell key={`p${i}`} align="right" sx={{ fontWeight: 700 }}>%</TableCell>])}
          </TableRow>
        </TableHead>
        <TableBody>
          {r.lines.map((l, n) => (
            <TableRow key={l.lineNo}>
              <TableCell sx={{ fontWeight: bold(l.kind), pl: l.kind === 'ACCOUNTS' ? 4 : 2 }}>{l.label}</TableCell>
              {l.amounts.map((a, i) => <TableCell key={i} align="right" sx={{ fontWeight: bold(l.kind) }}>{cell(l, a, i)}</TableCell>)}
              {r.variances.flatMap((v, i) => [
                <TableCell key={`v${i}`} align="right">{l.kind === 'HEADER' ? '' : amount(v.amounts[n])}</TableCell>,
                <TableCell key={`p${i}`} align="right">{l.kind === 'HEADER' ? '' : percent(v.percents[n])}</TableCell>])}
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {r.components?.length > 0 && <Components r={r} />}
      {r.eliminations.length > 0 && <Eliminations r={r} />}
      {r.legal && (
        <Alert severity={r.legal.withinCeiling === false ? 'warning' : 'info'} sx={{ mt: 2 }}>
          <b>Share of the net receipts:</b> {r.fundName ?? r.legal.fundCode} received {peso(r.legal.allocation)} of {peso(r.legal.totalAllocation)}
          {r.legal.actualShare !== null ? ` (${(r.legal.actualShare * 100).toFixed(2)}%)` : ''}; the law sets {(r.legal.legalShare * 100).toFixed(2)}% ({peso(r.legal.legalAmount)}),
          a difference of {peso(r.legal.difference)}.
          {r.legal.ceiling && ` Utilization ${peso(r.legal.utilization)} is ${r.legal.withinCeiling ? 'within' : 'over'} the limit.`} Basis: {r.legal.basis}.
        </Alert>
      )}
      {open && column && (
        <LineComponentsDialog context={{ ...drill, code: r.code, from: column.from, to: column.to }} lineNo={open.lineNo} onClose={() => setOpen(null)} />
      )}
    </Box>
  )
}

/** The components of equity side by side, as the COA statement of changes in equity, for the report's whole dates. */
function Components({ r }: { r: DatedStatement }) {
  return (
    <Box sx={{ mt: 2 }}>
      <Typography variant="subtitle2">By component of equity, {formatDate(r.from)} to {formatDate(r.to)}</Typography>
      <Table size="small" aria-label="Components of equity">
        <TableHead>
          <TableRow>
            <TableCell />
            {r.components.map((c) => <TableCell key={c} align="right" sx={{ fontWeight: 700 }}>{c}</TableCell>)}
            <TableCell align="right" sx={{ fontWeight: 700 }}>Total</TableCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {r.lines.map((l) => (
            <TableRow key={l.lineNo}>
              <TableCell sx={{ fontWeight: l.kind === 'ACCOUNTS' ? 400 : 700, pl: l.kind === 'ACCOUNTS' ? 4 : 2 }}>{l.label}</TableCell>
              {r.components.map((c, i) => <TableCell key={c} align="right">{l.components ? amount(l.components[i]) : ''}</TableCell>)}
              <TableCell align="right" sx={{ fontWeight: 700 }}>{l.components ? amount(l.components.reduce<number>((a, b) => a + (b ?? 0), 0)) : ''}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </Box>
  )
}

function Eliminations({ r }: { r: { columns: { label: string }[]; eliminations: DatedStatement['eliminations']; reciprocalDifference: number[] } }) {
  return (
    <Box sx={{ mt: 2 }}>
      <Typography variant="subtitle2">Consolidation: reciprocal accounts offset (elimination entries)</Typography>
      <Table size="small" aria-label="Eliminations">
        <TableHead><TableRow><TableCell>Account</TableCell>{r.columns.map((c, i) => <TableCell key={i} align="right">{c.label}</TableCell>)}</TableRow></TableHead>
        <TableBody>
          {r.eliminations.map((e) => (
            <TableRow key={e.accountCode}>
              <TableCell>{e.accountName}</TableCell>
              {e.amounts.map((a, i) => <TableCell key={i} align="right">{sided(a)}</TableCell>)}
            </TableRow>
          ))}
        </TableBody>
        <TableFooter>
          <TableRow>
            <TableCell>Reciprocal difference not yet reconciled</TableCell>
            {r.reciprocalDifference.map((a, i) => <TableCell key={i} align="right">{sided(a)}</TableCell>)}
          </TableRow>
        </TableFooter>
      </Table>
    </Box>
  )
}

function TrialBalanceTab() {
  const f = useDatedFilters({ fund: true, eliminateDefault: false })
  const [level, setLevel] = useState('0')
  const [groupBy, setGroupBy] = useState('NONE')
  const [preClosing, setPreClosing] = useState(false)
  const [segment, setSegment] = useState('')
  const segments = useQuery({ queryKey: ['coa-segments'], retry: false, enabled: groupBy === 'SEGMENT',
    queryFn: () => api<CoaSegment[]>('/api/v1/accounting/coa/segments') })
  const query = datedQuery(f.filters, { level, groupBy, preClosing: String(preClosing), ...(groupBy === 'SEGMENT' ? { segment } : {}) })
  const tb = useQuery({ queryKey: ['dated-tb', query], enabled: groupBy !== 'SEGMENT' || !!segment, queryFn: () => api<DatedTrialBalance>(`/api/v1/reports/dated/trial-balance?${query}`) })
  const r = tb.data
  const levels = Array.from({ length: Math.max(1, r?.maxLevel ?? 5) }, (_, i) => i + 1)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center', displayPrint: 'none' }}>
        <PickField label="Level" value={level} onChange={(e) => setLevel(e.target.value)} sx={{ minWidth: 220 }}>
          <MenuItem value="0">Posting accounts</MenuItem>
          {levels.map((n) => <MenuItem key={n} value={String(n)}>Chart level {n}{n === 1 ? ' (account classes)' : ''}</MenuItem>)}
        </PickField>
        <PickField label="Group by" value={groupBy} onChange={(e) => setGroupBy(e.target.value)} sx={{ minWidth: 200 }}>
          {GROUPS.map(([v, l]) => <MenuItem key={v} value={v}>{l}</MenuItem>)}
        </PickField>
        {groupBy === 'SEGMENT' && (
          <PickField label="Segment" value={segment} onChange={(e) => setSegment(e.target.value)} sx={{ minWidth: 220 }}>
            {(segments.data ?? []).map((s) => <MenuItem key={s.code} value={s.code}>{s.name}</MenuItem>)}
          </PickField>
        )}
        <FormControlLabel control={<Checkbox checked={preClosing} onChange={(_, c) => setPreClosing(c)} />} label="Pre-closing (leave out the closing entries)" />
      </Stack>
      {f.fields}
      <ErrorAlert error={tb.error} />
      {r && (
        <Box>
          <Heading name={preClosing ? 'Pre-closing trial balance' : 'Trial balance'} from={r.from} to={r.to} fundName={f.fundName(r.fundCode)} coverage={r.coverage} balance={false} />
          <Stack direction="row" sx={{ gap: 1, mb: 1, justifyContent: 'space-between', displayPrint: 'none' }}>
            <CoverageNote coverage={r.coverage} />
          </Stack>
          <Alert severity={r.balanced ? 'success' : 'error'} sx={{ mb: 1 }}>{r.balanced ? 'In balance' : 'Out of balance: report this to the system administrator'}</Alert>
          <Table size="small" aria-label="Trial balance by date">
            <TableHead>
              <TableRow>
                {r.groupBy !== 'NONE' && <TableCell>{r.groupBy === 'SEGMENT' ? (segments.data ?? []).find((s) => s.code === segment)?.name ?? 'Segment value' : GROUPS.find(([v]) => v === r.groupBy)?.[1]}</TableCell>}
                <TableCell>Account</TableCell>
                <TableCell align="right">Opening</TableCell><TableCell align="right">Debits</TableCell><TableCell align="right">Credits</TableCell>
                <TableCell align="right">Closing</TableCell>
                {r.columns.length > 1 && r.columns.map((c, i) => <TableCell key={i} align="right">{c.label}</TableCell>)}
                {r.variances.flatMap((v, i) => [<TableCell key={`v${i}`} align="right">Variance against {r.columns[v.against]?.label}</TableCell>, <TableCell key={`p${i}`} align="right">%</TableCell>])}
              </TableRow>
            </TableHead>
            <TableBody>
              {r.rows.map((row, n) => (
                <TableRow key={`${row.group}-${row.accountCode}-${n}`} sx={row.abnormal ? { bgcolor: 'warning.light' } : undefined}>
                  {r.groupBy !== 'NONE' && <TableCell>{row.group}</TableCell>}
                  <TableCell>{row.accountCode && r.level === 0
                    ? <Link to={ledgerLink(row.accountCode, r.from, r.to, { fund: r.fundCode, orgUnitId: f.filters.orgUnitId || undefined, params: f.filters.dimension })}
                        title="General ledger of the account for these dates">{`${row.accountCode} ${row.accountName}`}</Link>
                    : row.accountCode ? `${row.accountCode} ${row.accountName}` : row.accountName}</TableCell>
                  <TableCell align="right">{sided(row.opening)}</TableCell>
                  <TableCell align="right">{peso(row.debit)}</TableCell>
                  <TableCell align="right">{peso(row.credit)}</TableCell>
                  <TableCell align="right">{sided(row.closing)}</TableCell>
                  {r.columns.length > 1 && row.columns.map((c, i) => <TableCell key={i} align="right">{sided(c)}</TableCell>)}
                  {r.variances.flatMap((v, i) => [<TableCell key={`v${i}`} align="right">{amount(v.amounts[n])}</TableCell>, <TableCell key={`p${i}`} align="right">{percent(v.percents[n])}</TableCell>])}
                </TableRow>
              ))}
            </TableBody>
            <TableFooter>
              <TableRow>
                {r.groupBy !== 'NONE' && <TableCell />}
                <TableCell>Total</TableCell><TableCell />
                <TableCell align="right">{peso(r.periodDebit)}</TableCell><TableCell align="right">{peso(r.periodCredit)}</TableCell>
                <TableCell align="right">{peso(r.totalDebit)} Dr / {peso(r.totalCredit)} Cr</TableCell>
              </TableRow>
            </TableFooter>
          </Table>
          {r.groups.length > 0 && (
            <Typography variant="body2" sx={{ mt: 1 }}>
              {r.groups.map((g) => `${g.group}: ${peso(g.debit)} Dr / ${peso(g.credit)} Cr`).join(' · ')}
            </Typography>
          )}
          {r.eliminations.length > 0 && <Eliminations r={r} />}
        </Box>
      )}
    </>
  )
}
