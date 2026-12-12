import { Alert, Box, Button, MenuItem, Stack, Tab, Tabs, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useEffect, useState } from 'react'
import { api } from '../api/client'
import type { FiscalYear, Ref, StatementReport } from '../api/types'
import { ErrorAlert, PageHeader, today } from '../app/components'
import { PickField } from '../app/PickField'
import { PrintButton } from '../app/PrintDocument'
import { useReportBy } from '../app/ReportBy'
import { DisclosuresTab } from './DisclosuresTab'
import { StatementTable } from './StatementsPage'

interface CoaStatement {
  code: string
  name: string
  basis: string
}

/** Every statement in COA order, shown one after another as the complete set. */
const ALL = 'ALL'
const ADDRESS = 'Sun Plaza Building, 571 Shaw Blvd. (corner Princeton St.), Mandaluyong City, 1552 Metro Manila'

const LONG = new Intl.DateTimeFormat('en-PH', { month: 'long', day: 'numeric', year: 'numeric' })

/** "2026-12-31" → "December 31, 2026". */
export function longDate(iso: string): string {
  const [y, m, d] = iso.split('-').map(Number)
  return LONG.format(new Date(y!, m! - 1, d!))
}

/**
 * The four statements TOR 6.4 requires of PCSO, laid out on the account groups of the COA chart for government
 * corporations. They need no layout: pick a statement, a period and a fund.
 */
/**
 * The COA statements and their disclosures. Shown as tabs of Financial statements ({@code embedded}); the old address
 * /coa-statements opens those tabs.
 */
export function CoaStatementsPage({ embedded }: { embedded?: 'statements' | 'disclosures' } = {}) {
  const list = useQuery({ queryKey: ['coa-statements'], queryFn: () => api<CoaStatement[]>('/api/v1/reports/coa-statements') })
  const years = useQuery({ queryKey: ['fiscal-years'], queryFn: () => api<FiscalYear[]>('/api/v1/accounting/fiscal-years') })
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const [code, setCode] = useState(ALL)
  const [periodId, setPeriodId] = useState('')
  const [fund, setFund] = useState('')
  const [compare, setCompare] = useState('1')
  const [ownTab, setTab] = useState('statements')
  const tab = embedded ?? ownTab
  // TOR 5.1: the months give the year before its adjustments; an adjustment period gives it after them (closing entries left out)
  const periods = (years.data ?? []).flatMap((y) => y.periods)
  // start on the month we are in, or the latest month there is
  useEffect(() => {
    const months = periods.filter((p) => p.kind === 'REGULAR')
    if (!periodId && months.length > 0) {
      const now = today()
      const current = months.find((p) => p.startDate <= now && now <= p.endDate) ?? months[months.length - 1]!
      setPeriodId(current.id)
    }
  }, [periodId, periods])
  const period = periods.find((p) => p.id === periodId)
  // TOR 1.2, 1.4: the statements of the offices under a sector, region, branch …, as the structure stood at the period end or stands now
  const by = useReportBy(period?.endDate)
  const codes = code === ALL ? (list.data ?? []).map((x) => x.code) : [code]
  const fundName = fund ? (funds.data ?? []).find((f) => f.code === fund)?.name ?? fund : 'All funds'
  return (
    <>
      {!embedded && <Box sx={{ displayPrint: 'none' }}>
      <PageHeader title="COA financial statements"
        subtitle="The statements of financial position (balance sheet), comprehensive income, changes in equity and cash flows, on the account groups of the Revised Chart of Accounts for Government Corporations (COA Circular 2020-002). Nothing to set up: they read the posted journals." />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }}>
        <Tab value="statements" label="Statements" />
        <Tab value="disclosures" label="Disclosures (PAS 10, 24, 37)" />
      </Tabs>
      </Box>}
      {tab === 'disclosures' && <DisclosuresTab years={(years.data ?? []).map((y) => y.yearNo)} />}
      {tab === 'statements' && <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center', displayPrint: 'none' }}>
        <PickField label="Statement" value={code} onChange={(e) => setCode(e.target.value)} sx={{ minWidth: 300 }}>
          <MenuItem value={ALL}>Complete set (all statements)</MenuItem>
          {(list.data ?? []).map((s) => <MenuItem key={s.code} value={s.code}>{s.name}</MenuItem>)}
        </PickField>
        <PickField label="Up to the end of" value={periodId} onChange={(e) => setPeriodId(e.target.value)} sx={{ minWidth: 200 }}>
          {periods.map((p) => <MenuItem key={p.id} value={p.id}>{p.kind === 'ADJUSTMENT' ? `${p.name}, after adjustments` : p.name}</MenuItem>)}
        </PickField>
        <PickField label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 170 }}>
          <MenuItem value="">All funds</MenuItem>
          {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
        </PickField>
        <PickField label="Compare with" value={compare} onChange={(e) => setCompare(e.target.value)} sx={{ minWidth: 180 }}>
          <MenuItem value="0">This year only</MenuItem>
          {[1, 2, 3, 4].map((n) => <MenuItem key={n} value={String(n)}>{n} earlier year{n > 1 ? 's' : ''}</MenuItem>)}
        </PickField>
        {by.field}
        {code === ALL && <Button variant="contained" onClick={() => window.print()}>Print the complete set</Button>}
      </Stack>
      <ErrorAlert error={list.error ?? years.error} />
      {period && codes.map((c, i) => (
        <CoaStatement key={c} code={c} yearNo={period.yearNo} periodNo={period.periodNo} fund={fund} fundName={fundName} compare={compare}
          single={code !== ALL} first={i === 0} dim={by.params} />
      ))}
      {period && codes.length > 0 && (
        <Typography variant="caption" color="text.secondary" component="p" sx={{ mt: 2, displayPrint: 'none' }}>
          Lines follow the account groups of the COA chart. The figures are the posted journals up to the end of {period.name}; a year not yet closed
          shows its income and expenses in the retained earnings. PCSO's own approved layouts are under Financial statements.
        </Typography>
      )}
      </>}
    </>
  )
}

/** One statement with the agency's heading; in the complete set each starts on a new printed page. */
function CoaStatement({ code, yearNo, periodNo, fund, fundName, compare, single, first, dim }: {
  code: string; yearNo: number; periodNo: number; fund: string; fundName: string; compare: string; single: boolean; first: boolean; dim: Record<string, string>
}) {
  const dimQ = new URLSearchParams(dim).toString()
  const report = useQuery({ queryKey: ['coa-statement', code, yearNo, periodNo, fund, compare, dimQ],
    queryFn: () => api<StatementReport>(`/api/v1/reports/coa-statements/${code}?year=${yearNo}&period=${periodNo}${fund ? `&fund=${fund}` : ''}&compareYears=${compare}${dimQ ? `&${dimQ}` : ''}`) })
  const r = report.data
  if (report.error) {
    return <ErrorAlert error={report.error} />
  }
  if (!r) {
    return null
  }
  const asOf = longDate(r.asOf)
  return (
    <Box sx={{ mb: 5, '@media print': { ...(first ? {} : { breakBefore: 'page' }), '& td, & th': { py: 0.4 } } }}>
      <Stack sx={{ alignItems: 'center', textAlign: 'center', mb: 2 }}>
        <Typography sx={{ fontWeight: 700 }}>PHILIPPINE CHARITY SWEEPSTAKES OFFICE</Typography>
        <Typography variant="caption">{ADDRESS}</Typography>
        <Typography variant="h6" component="h2" sx={{ mt: 1 }}>{r.name.toUpperCase()}</Typography>
        <Typography variant="body2">{code === 'COA_SFP' ? `As at ${asOf}` : `For the period January 1 to ${asOf}`}</Typography>
        <Typography variant="caption" color="text.secondary">({fundName}, in Philippine Peso)</Typography>
        {r.coverage && <Typography variant="caption" color="text.secondary">{r.coverage}</Typography>}
        {single && (
          <Box sx={{ mt: 1, displayPrint: 'none' }}>
            <PrintButton type="FINANCIAL_STATEMENT" docRef={r.asOf} params={{ statement: code, ...(fund ? { fund } : {}), ...dim }} label="Print" title={r.name} />
          </Box>
        )}
      </Stack>
      {r.unmappedAccounts.length > 0 && (
        <Alert severity="warning" sx={{ mb: 2, displayPrint: 'none' }}>Accounts with amounts that no line of this statement takes: {r.unmappedAccounts.join(', ')}</Alert>
      )}
      <StatementTable report={r} yearNo={yearNo} drill={{ year: yearNo, period: periodNo, fund: fund || undefined, params: dim }} />
    </Box>
  )
}
