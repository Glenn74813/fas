import { useOfficeUnits } from '../app/offices'
import {
  Autocomplete,
  Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, MenuItem, Stack, Table, TableBody, TableCell, TableFooter, TableHead,
  TableRow, TextField, Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { AppComparison, BudgetProposal, MultiYearReport, Ref, RevenueReport, UtilizationReport, UtilizationRow } from '../api/types'
import { ErrorAlert, ReasonDialog, useAction } from '../app/components'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'
import { AccountField, ACCOUNTS, useAccountNames } from '../app/AccountField'
import { useFundNames, useOfficeNames } from '../app/names'

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']

/** The TOR 21.6 reports as presets of the one utilization report: its months, grouping and expense classes. */
interface Preset { label: string; cumulative: boolean; groupBy: string[]; classes: string[] | null }

export const PRESETS = {
  monthly: { label: 'Monthly Budget Utilization', cumulative: false, groupBy: ['FUND', 'ACCOUNT'], classes: null },
  cumulative: { label: 'Cumulative Budget Utilization', cumulative: true, groupBy: ['FUND', 'ACCOUNT'], classes: null },
  registry: { label: 'Registry of Budget Utilization (PS, MOOE, CO)', cumulative: true, groupBy: ['FUND', 'CLASS'], classes: ['PS', 'MOOE', 'CO'] },
  monitoring: { label: 'Budget Monitoring per Item (MOOE, CO)', cumulative: true, groupBy: ['FUND', 'CLASS', 'ACCOUNT'], classes: ['MOOE', 'CO'] },
  comparative: { label: 'Comparative report (all funds)', cumulative: true, groupBy: ['CLASS', 'FUND'], classes: null },
  adhoc: { label: 'Ad hoc', cumulative: false, groupBy: ['OFFICE'], classes: null },
} satisfies Record<string, Preset>

/** Query string of a utilization request. */
export function utilizationQuery(year: number, fromMonth: number, toMonth: number, fund: string, groupBy: string[], classes: string[] | null): string {
  const q = [`year=${year}`, `fromMonth=${fromMonth}`, `toMonth=${toMonth}`]
  if (fund) q.push(`fund=${encodeURIComponent(fund)}`)
  groupBy.forEach((g) => q.push(`groupBy=${g}`))
  ;(classes ?? []).forEach((c) => q.push(`classes=${c}`))
  return q.join('&')
}

// --- preparation ---

interface LineDraft { kind: string; fundCode: string; orgUnitId: string; accountCode: string; phasing: string; annualAmount: string; months: string[]; basis: string }

const blankLine = (): LineDraft => ({ kind: 'EXPENSE', fundCode: '', orgUnitId: '', accountCode: '', phasing: 'EVEN', annualAmount: '', months: Array(12).fill(''), basis: '' })

export function ProposalsTab({ year }: { year: number }) {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['budget-proposals', year], queryFn: () => api<BudgetProposal[]>(`/api/v1/budget/proposals?year=${year}`) })
  const [open, setOpen] = useState<string | null>(null)
  const [editing, setEditing] = useState<BudgetProposal | 'new' | null>(null)
  return (
    <>
      <Stack direction="row" sx={{ justifyContent: 'space-between', mb: 1 }}>
        <Typography variant="body2" color="text.secondary">The year's budget is proposed from the planned expenditures and sales per account, office and fund, phased by month, and approved. Approved lines come under budget control.</Typography>
        {can('bud:budget:manage') && <Button variant="contained" onClick={() => setEditing('new')}>New proposal</Button>}
      </Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Budget proposals">
        <TableHead><TableRow><TableCell>Title</TableCell><TableCell>Year</TableCell><TableCell align="right">Expenditures</TableCell><TableCell align="right">Revenue</TableCell><TableCell>Status</TableCell><TableCell>Prepared by</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((p) => (
            <TableRow key={p.id} hover sx={{ cursor: 'pointer' }} onClick={() => setOpen(p.id)}>
              <TableCell>{p.title}</TableCell><TableCell>{p.yearNo}</TableCell><TableCell align="right">{peso(p.expenseTotal)}</TableCell>
              <TableCell align="right">{peso(p.revenueTotal)}</TableCell><TableCell>{p.status.replace('_', ' ').toLowerCase()}</TableCell><TableCell>{p.preparedByName}</TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={6}>No proposals for FY {year}.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {open && <ProposalDialog id={open} onClose={() => setOpen(null)} onEdit={(p) => { setOpen(null); setEditing(p) }} />}
      {editing && <ProposalEditor year={year} proposal={editing === 'new' ? null : editing} onClose={() => setEditing(null)} onSaved={(p) => { setEditing(null); setOpen(p.id) }} />}
    </>
  )
}

function ProposalDialog({ id, onClose, onEdit }: { id: string; onClose: () => void; onEdit: (p: BudgetProposal) => void }) {
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const accountNames = useAccountNames()
  const p = useQuery({ queryKey: ['budget-proposal', id], queryFn: () => api<BudgetProposal>(`/api/v1/budget/proposals/${id}`) })
  const keys = [['budget-proposal', id], ['budget-proposals']]
  const submit = useAction(() => api(`/api/v1/budget/proposals/${id}/submit`, { method: 'POST' }), keys)
  const cancel = useAction((reason: string) => api(`/api/v1/budget/proposals/${id}/cancel`, { method: 'POST', body: { reason } }), keys)
  const [cancelling, setCancelling] = useState(false)
  const d = p.data
  const draft = d?.status === 'DRAFT' && d.mine
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xl">
      <DialogTitle>{d ? `Budget proposal · ${d.title}` : 'Budget proposal'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={p.error ?? submit.error} />
        {d && (
          <>
            <Typography variant="body2" color="text.secondary">FY {d.yearNo} · {d.status.replace('_', ' ').toLowerCase()} · {d.preparedByName}{d.basis ? ` · ${d.basis}` : ''}</Typography>
            {d.decisionReason && <Alert severity="warning" sx={{ my: 1 }}>{d.decisionReason}</Alert>}
            <Table size="small" aria-label="Proposal lines" sx={{ mt: 1 }}>
              <TableHead><TableRow><TableCell>Kind</TableCell><TableCell>Fund · office</TableCell><TableCell>Account</TableCell><TableCell>Phasing</TableCell><TableCell align="right">Annual</TableCell>{MONTHS.map((m) => <TableCell key={m} align="right">{m}</TableCell>)}</TableRow></TableHead>
              <TableBody>
                {d.lines.map((l) => (
                  <TableRow key={l.lineNo}>
                    <TableCell><Chip size="small" label={l.kind.toLowerCase()} color={l.kind === 'REVENUE' ? 'success' : 'default'} /></TableCell>
                    <TableCell>{fundName(l.fundCode)} · {officeName(l.orgUnitCode)}</TableCell><TableCell><span style={{ fontFamily: 'monospace' }}>{l.accountCode}</span> {accountNames.get(l.accountCode) ?? ''}</TableCell><TableCell>{l.phasing.toLowerCase()}</TableCell>
                    <TableCell align="right">{peso(l.annualAmount)}</TableCell>{l.months.map((m, k) => <TableCell key={k} align="right">{peso(m)}</TableCell>)}
                  </TableRow>
                ))}
              </TableBody>
              <TableFooter><TableRow><TableCell colSpan={17}>Expenditures {peso(d.expenseTotal)} · revenue {peso(d.revenueTotal)}</TableCell></TableRow></TableFooter>
            </Table>
          </>
        )}
      </DialogContent>
      <DialogActions>
        {d && draft && <Button onClick={() => onEdit(d)}>Edit</Button>}
        {d && draft && <Button color="error" onClick={() => setCancelling(true)}>Cancel proposal</Button>}
        {d && draft && <Button variant="contained" disabled={submit.isPending} onClick={() => submit.mutate(undefined)}>Submit for approval</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {cancelling && <ReasonDialog open title="Cancel proposal" confirmLabel="Cancel proposal" danger busy={cancel.isPending} error={cancel.error}
        onConfirm={(r) => cancel.mutate(r, { onSuccess: () => setCancelling(false) })} onClose={() => setCancelling(false)} />}
    </Dialog>
  )
}

/** The editor's rows as the API's lines: months only for PERCENT and MONTHLY, the annual amount derived for MONTHLY when blank. */
interface BudgetAccount { code: string; name: string }

/**
 * The account of a proposal line, chosen from the chart: expense accounts for an expenditure line, income accounts for a
 * revenue line (only active, postable accounts that are not control accounts). Typing searches code and name.
 */
function AccountPicker({ value, onChange, options, kind }: { value: string; onChange: (code: string) => void; options: BudgetAccount[]; kind: string }) {
  const selected = options.find((o) => o.code === value) ?? (value ? { code: value, name: '' } : null)
  return (
    <Autocomplete size="small" options={options} value={selected} sx={{ width: 300 }}
      getOptionLabel={(o) => (o.name ? `${o.code} · ${o.name}` : o.code)} isOptionEqualToValue={(a, b) => a.code === b.code}
      onChange={(_, o) => onChange(o?.code ?? '')}
      noOptionsText={kind === 'REVENUE' ? 'No income account in the chart for this year' : 'No expense account in the chart for this year'}
      renderInput={(params) => <TextField {...params} label={kind === 'REVENUE' ? 'Account (income)' : 'Account (expense)'} />} />
  )
}

export function proposalLines(lines: LineDraft[]) {
  return lines.map((l) => ({
    kind: l.kind, fundCode: l.fundCode, orgUnitId: l.orgUnitId || null, accountCode: l.accountCode.trim(), phasing: l.phasing,
    annualAmount: l.annualAmount.trim() ? l.annualAmount.trim() : null,
    months: l.phasing === 'EVEN' ? null : l.months.map((m) => (m.trim() ? m.trim() : '0')),
    basis: l.basis.trim() ? l.basis.trim() : null,
  }))
}

function ProposalEditor({ year, proposal, onClose, onSaved }: { year: number; proposal: BudgetProposal | null; onClose: () => void; onSaved: (p: BudgetProposal) => void }) {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const units = useOfficeUnits() // a branch user picks only their offices (Inc 167)
  const [title, setTitle] = useState(proposal?.title ?? `FY ${year} budget`)
  const [basis, setBasis] = useState(proposal?.basis ?? '')
  const [lines, setLines] = useState<LineDraft[]>(proposal ? proposal.lines.map((l) => ({
    kind: l.kind, fundCode: l.fundCode, orgUnitId: l.orgUnitId ?? '', accountCode: l.accountCode, phasing: l.phasing, annualAmount: String(l.annualAmount),
    months: (l.phasing === 'PERCENT' ? (l.percents ?? []) : l.months).map(String), basis: l.basis ?? '',
  })) : [blankLine()])
  const save = useAction(() => {
    const body = { yearNo: proposal?.yearNo ?? year, title, basis: basis || null, lines: proposalLines(lines) }
    return proposal ? api<BudgetProposal>(`/api/v1/budget/proposals/${proposal.id}`, { method: 'PUT', body }) : api<BudgetProposal>('/api/v1/budget/proposals', { method: 'POST', body })
  }, [['budget-proposals']])
  const setL = (i: number, p: Partial<LineDraft>) => setLines(lines.map((l, j) => (j === i ? { ...l, ...p } : l)))
  const targetYear = proposal?.yearNo ?? year
  const expenseAccounts = useQuery({ queryKey: ['budget-accounts', targetYear, 'EXPENSE'],
    queryFn: () => api<BudgetAccount[]>(`/api/v1/budget/accounts?year=${targetYear}&kind=EXPENSE`) })
  const incomeAccounts = useQuery({ queryKey: ['budget-accounts', targetYear, 'REVENUE'],
    queryFn: () => api<BudgetAccount[]>(`/api/v1/budget/accounts?year=${targetYear}&kind=REVENUE`) })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xl">
      <DialogTitle>{proposal ? 'Edit budget proposal' : `New budget proposal for FY ${year}`}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack direction="row" sx={{ gap: 2, mt: 1, mb: 2, flexWrap: 'wrap' }}>
          <TextField label="Title" value={title} onChange={(e) => setTitle(e.target.value)} sx={{ minWidth: 280 }} />
          <TextField label="Basis (approved sales and expenditure plans)" value={basis} onChange={(e) => setBasis(e.target.value)} sx={{ flex: '1 1 320px' }} />
        </Stack>
        {lines.map((l, i) => (
          <Stack key={i} sx={{ gap: 1, mb: 2, p: 1, border: 1, borderColor: 'divider', borderRadius: 1 }} aria-label={`Budget line ${i + 1}`}>
            <Stack direction="row" sx={{ gap: 1, flexWrap: 'wrap', alignItems: 'center' }}>
              <PickField size="small" label="Kind" value={l.kind} onChange={(e) => setL(i, { kind: e.target.value, accountCode: '' })} sx={{ width: 140 }}>
                <MenuItem value="EXPENSE">Expenditure</MenuItem><MenuItem value="REVENUE">Revenue</MenuItem>
              </PickField>
              <PickField size="small" label="Fund" value={l.fundCode} onChange={(e) => setL(i, { fundCode: e.target.value })} sx={{ width: 190, minWidth: 190 }}>
                {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
              </PickField>
              <PickField size="small" label="Office" value={l.orgUnitId} onChange={(e) => setL(i, { orgUnitId: e.target.value })} sx={{ width: 200 }}>
                {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
              </PickField>
              <AccountPicker value={l.accountCode} onChange={(code) => setL(i, { accountCode: code })}
                options={(l.kind === 'REVENUE' ? incomeAccounts.data : expenseAccounts.data) ?? []} kind={l.kind} />
              <PickField size="small" label="Phasing" value={l.phasing} onChange={(e) => setL(i, { phasing: e.target.value })} sx={{ width: 190, minWidth: 190 }}>
                <MenuItem value="EVEN">Evenly by month</MenuItem><MenuItem value="PERCENT">By percentage</MenuItem><MenuItem value="MONTHLY">By month</MenuItem>
              </PickField>
              <TextField size="small" label="Annual amount" value={l.annualAmount} onChange={(e) => setL(i, { annualAmount: e.target.value })} sx={{ width: 150 }} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
              <TextField size="small" label="Basis" value={l.basis} onChange={(e) => setL(i, { basis: e.target.value })} sx={{ flex: '1 1 160px' }} />
              <IconButton size="small" aria-label={`Remove line ${i + 1}`} onClick={() => setLines(lines.filter((_, j) => j !== i))}>×</IconButton>
            </Stack>
            {l.phasing !== 'EVEN' && (
              <Stack direction="row" sx={{ gap: 0.5, flexWrap: 'wrap' }}>
                {MONTHS.map((m, k) => <TextField key={m} size="small" label={`${m}${l.phasing === 'PERCENT' ? ' %' : ''}`} value={l.months[k]}
                  onChange={(e) => setL(i, { months: l.months.map((x, j) => (j === k ? e.target.value : x)) })} sx={{ width: 96 }} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />)}
              </Stack>
            )}
          </Stack>
        ))}
        <Button size="small" onClick={() => setLines([...lines, blankLine()])}>Add line</Button>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !title.trim()} onClick={() => save.mutate(undefined, { onSuccess: onSaved })}>Save draft</Button>
      </DialogActions>
    </Dialog>
  )
}

// --- reports ---

export function BudgetReportsTab({ year }: { year: number }) {
  const fundName = useFundNames()
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const [kind, setKind] = useState('monthly')
  const [month, setMonth] = useState(new Date().getMonth() + 1)
  const [fromMonth, setFromMonth] = useState(1)
  const [fund, setFund] = useState('')
  const [groupBy, setGroupBy] = useState<string[]>(['OFFICE'])
  const [account, setAccount] = useState('')
  const preset = (PRESETS as Record<string, Preset | undefined>)[kind]
  const from = kind === 'adhoc' ? fromMonth : preset?.cumulative ? 1 : month
  const groups = kind === 'adhoc' ? groupBy : preset?.groupBy ?? []
  const util = useQuery({ queryKey: ['budget-util', year, kind, from, month, fund, groups.join()], enabled: !!preset,
    queryFn: () => api<UtilizationReport>(`/api/v1/budget/reports/utilization?${utilizationQuery(year, from, month, fund, groups, preset?.classes ?? null)}`) })
  const revenue = useQuery({ queryKey: ['budget-revenue', year, month, fund], enabled: kind === 'revenue',
    queryFn: () => api<RevenueReport>(`/api/v1/budget/reports/revenue?year=${year}&fromMonth=${month}&toMonth=${month}${fund ? `&fund=${fund}` : ''}&groupBy=FUND&groupBy=ACCOUNT`) })
  const five = useQuery({ queryKey: ['budget-five', year, fund, account], enabled: kind === 'five',
    queryFn: () => api<MultiYearReport>(`/api/v1/budget/reports/multi-year?year=${year}${fund ? `&fund=${fund}` : ''}${account ? `&account=${encodeURIComponent(account)}` : ''}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <PickField size="small" label="Report" value={kind} onChange={(e) => setKind(e.target.value)} sx={{ minWidth: 320 }}>
          {Object.entries(PRESETS).map(([k, p]) => <MenuItem key={k} value={k}>{p.label}</MenuItem>)}
          <MenuItem value="revenue">Revenue budget against actual</MenuItem>
          <MenuItem value="five">Five years per account</MenuItem>
        </PickField>
        {kind === 'adhoc' && <PickField size="small" label="From month" value={fromMonth} onChange={(e) => setFromMonth(Number(e.target.value))} sx={{ width: 120 }}>
          {MONTHS.map((m, k) => <MenuItem key={m} value={k + 1}>{m}</MenuItem>)}</PickField>}
        {kind !== 'five' && <PickField size="small" label={kind === 'adhoc' || preset?.cumulative ? 'Through month' : 'Month'} value={month} onChange={(e) => setMonth(Number(e.target.value))} sx={{ width: 130 }}>
          {MONTHS.map((m, k) => <MenuItem key={m} value={k + 1}>{m}</MenuItem>)}</PickField>}
        <PickField size="small" label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 150 }}>
          <MenuItem value="">All</MenuItem>
          {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
        </PickField>
        {kind === 'adhoc' && <TextField select size="small" label="Group by" value={groupBy} onChange={(e) => setGroupBy(typeof e.target.value === 'string' ? e.target.value.split(',') : e.target.value)}
          slotProps={{ select: { multiple: true } }} sx={{ minWidth: 220 }}>
          {['FUND', 'OFFICE', 'ACCOUNT', 'CLASS'].map((g) => <MenuItem key={g} value={g}>{g.toLowerCase()}</MenuItem>)}</TextField>}
        {kind === 'five' && <AccountField size="small" label="Account (and the accounts below it)" value={account} onChange={setAccount} rule={ACCOUNTS.report}
          width={340} ariaLabel="Account" />}
        <Button onClick={() => window.print()}>Print</Button>
      </Stack>
      {preset && <UtilizationTable report={util.data} error={util.error} groups={groups} />}
      {kind === 'revenue' && (
        <>
          <ErrorAlert error={revenue.error} />
          <Table size="small" aria-label="Revenue budget">
            <TableHead><TableRow><TableCell>Fund</TableCell><TableCell>Account</TableCell><TableCell align="right">Annual budget</TableCell><TableCell align="right">Month budget</TableCell><TableCell align="right">Month actual</TableCell><TableCell align="right">Variance</TableCell><TableCell align="right">Year to date</TableCell></TableRow></TableHead>
            <TableBody>
              {(revenue.data?.rows ?? []).map((r, k) => <TableRow key={k}><TableCell>{fundName(r.fundCode)}</TableCell><TableCell>{r.accountCode} {r.accountName}</TableCell><TableCell align="right">{peso(r.annualBudget)}</TableCell>
                <TableCell align="right">{peso(r.periodBudget)}</TableCell><TableCell align="right">{peso(r.periodActual)}</TableCell><TableCell align="right">{peso(r.variance)}</TableCell><TableCell align="right">{peso(r.ytdActual)}</TableCell></TableRow>)}
            </TableBody>
          </Table>
        </>
      )}
      {kind === 'five' && (
        <>
          <ErrorAlert error={five.error} />
          <Table size="small" aria-label="Five years per account">
            <TableHead><TableRow><TableCell>Fund</TableCell><TableCell>Account</TableCell>{(five.data?.years ?? []).map((y) => <TableCell key={y} align="right">FY {y} budget / used</TableCell>)}</TableRow></TableHead>
            <TableBody>
              {(five.data?.rows ?? []).map((r, k) => <TableRow key={k}><TableCell>{fundName(r.fundCode)}</TableCell><TableCell>{r.accountCode} {r.accountName}</TableCell>
                {r.years.map((y) => <TableCell key={y.yearNo} align="right">{y.budget === null ? '—' : `${peso(y.budget)} / ${peso(y.utilized ?? 0)}`}</TableCell>)}</TableRow>)}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}

function UtilizationTable({ report, error, groups }: { report: UtilizationReport | undefined; error: unknown; groups: string[] }) {
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const cell = (r: UtilizationRow) => [
    groups.includes('FUND') && <TableCell key="f">{fundName(r.fundCode)}</TableCell>,
    groups.includes('CLASS') && <TableCell key="c">{r.expenseClass}</TableCell>,
    groups.includes('OFFICE') && <TableCell key="o">{officeName(r.orgUnitCode)}</TableCell>,
    groups.includes('ACCOUNT') && <TableCell key="a">{r.accountCode} {r.accountName}</TableCell>,
  ]
  const nums = (r: UtilizationRow) => [r.annualBudget, r.periodBudget, r.periodObligations, r.periodUtilized, r.periodDisbursed, r.ytdUtilized, r.balance]
    .map((v, k) => <TableCell key={k} align="right">{peso(v)}</TableCell>)
  return (
    <>
      <ErrorAlert error={error} />
      {report && !report.classesConfigured && groups.includes('CLASS') && <Alert severity="info" sx={{ mb: 1 }}>The expense classes are not set (Administration › Configuration): accounts show as unclassified.</Alert>}
      <Table size="small" aria-label="Budget utilization">
        <TableHead><TableRow>
          {groups.includes('FUND') && <TableCell>Fund</TableCell>}{groups.includes('CLASS') && <TableCell>Class</TableCell>}
          {groups.includes('OFFICE') && <TableCell>Office</TableCell>}{groups.includes('ACCOUNT') && <TableCell>Account</TableCell>}
          <TableCell align="right">Annual budget</TableCell><TableCell align="right">Allotment</TableCell><TableCell align="right">Obligations</TableCell>
          <TableCell align="right">Utilized</TableCell><TableCell align="right">Disbursed</TableCell><TableCell align="right">Utilized to date</TableCell>
          <TableCell align="right">Balance</TableCell><TableCell align="right">%</TableCell>
        </TableRow></TableHead>
        <TableBody>
          {(report?.rows ?? []).map((r, k) => <TableRow key={k}>{cell(r)}{nums(r)}<TableCell align="right">{r.utilizationRate ?? '—'}</TableCell></TableRow>)}
          {report?.rows.length === 0 && <TableRow><TableCell colSpan={12}>No budget for this selection.</TableCell></TableRow>}
        </TableBody>
        {report && <TableFooter><TableRow><TableCell colSpan={Math.max(groups.length, 1)}>Total</TableCell>{nums(report.total)}<TableCell align="right">{report.total.utilizationRate ?? '—'}</TableCell></TableRow></TableFooter>}
      </Table>
    </>
  )
}

// --- APP ---

export function AppTab({ year }: { year: number }) {
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const [fund, setFund] = useState('')
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const c = useQuery({ queryKey: ['app', year, fund], queryFn: () => api<AppComparison>(`/api/v1/procurement/app/comparison?year=${year}${fund ? `&fund=${fund}` : ''}`) })
  const color: Record<string, 'success' | 'warning' | 'error' | 'default'> = { WITHIN_PLAN: 'success', OVER_PLAN: 'error', NOT_YET_PROCURED: 'default', NOT_IN_PLAN: 'warning' }
  const rows = [...(c.data?.planned ?? []), ...(c.data?.unplanned ?? [])]
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        <PickField size="small" label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 150 }}>
          <MenuItem value="">All</MenuItem>
          {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
        </PickField>
        <Typography variant="body2" color="text.secondary" sx={{ alignSelf: 'center' }}>The plan is uploaded under Imports (Annual procurement plan); actual procurement is what approved purchase orders of the year ordered.</Typography>
      </Stack>
      <ErrorAlert error={c.error} />
      <Table size="small" aria-label="APP against actual procurement">
        <TableHead><TableRow><TableCell>Fund · office</TableCell><TableCell>Item</TableCell><TableCell>Mode · schedule</TableCell><TableCell align="right">Planned qty</TableCell><TableCell align="right">Planned cost</TableCell><TableCell align="right">Ordered qty</TableCell><TableCell align="right">Ordered</TableCell><TableCell align="right">Variance</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {rows.map((r, k) => (
            <TableRow key={k}>
              <TableCell>{fundName(r.fundCode)} · {officeName(r.orgUnitCode)}</TableCell><TableCell>{r.itemCode} {r.description}</TableCell><TableCell>{[r.mode, r.schedule].filter(Boolean).join(' · ')}</TableCell>
              <TableCell align="right">{r.plannedQuantity ?? '—'}</TableCell><TableCell align="right">{r.plannedCost === null ? '—' : peso(r.plannedCost)}</TableCell>
              <TableCell align="right">{r.orderedQuantity}</TableCell><TableCell align="right">{peso(r.orderedAmount)}</TableCell><TableCell align="right">{peso(r.variance)}</TableCell>
              <TableCell><Chip size="small" label={r.status.replace(/_/g, ' ').toLowerCase()} color={color[r.status] ?? 'default'} /></TableCell>
            </TableRow>
          ))}
          {rows.length === 0 && <TableRow><TableCell colSpan={9}>No plan and no purchase orders for FY {year}.</TableCell></TableRow>}
        </TableBody>
        {c.data && <TableFooter><TableRow><TableCell colSpan={9}>Planned {peso(c.data.plannedCost)} · ordered against the plan {peso(c.data.orderedAgainstPlan)} · not in the plan {peso(c.data.orderedUnplanned)}</TableCell></TableRow></TableFooter>}
      </Table>
    </>
  )
}
