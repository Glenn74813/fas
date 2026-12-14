import { Alert, Autocomplete, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, MenuItem, Stack, Tab, Table, TableBody, TableCell, TableFooter, TableHead, TableRow, Tabs, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link as RouterLink, useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { AccountNode, Ref, UnitNode } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'

interface TargetView {
  lineNo: number; orgUnitId: string | null; orgUnitCode: string | null; orgUnitName: string | null; targetAccount: string; targetAccountName: string | null
  ratio: number | null; dimensionUnitId: string | null; dimensionName: string | null; dimensionType: string | null; fundCode: string
}

interface CriterionView {
  lineNo: number; kind: string; statisticId: string | null; statisticName: string | null; unitLabel: string | null
  accountFrom: string | null; accountFromName: string | null; accountTo: string | null; accountToName: string | null; weight: number
}

export interface RuleView {
  id: string; code: string; name: string; fundCode: string; sourceAccount: string; sourceAccountName: string | null; sourceUnitId: string | null
  sourceUnitCode: string | null; sourceUnitName: string | null; basis: string; basisAccount: string | null; basisAccountName: string | null
  basisAccountTo: string | null; basisAccountToName: string | null; basisLabel: string | null; statisticId: string | null; statisticName: string | null
  statisticUnit: string | null; spreadStatisticId: string | null; spreadStatisticName: string | null; criteria: CriterionView[]
  poolAccounts: { code: string; name: string | null }[]; poolMode: string; poolValue: number | null; interfundReceivable: string | null
  interfundReceivableName: string | null; interfundPayable: string | null; interfundPayableName: string | null; sequenceNo: number | null
  schedule: string | null; scheduleFrom: string | null; nextPeriod: string | null; status: string; replacement: boolean
  preparedBy: string | null; preparedAt: string; decidedBy: string | null; decidedAt: string | null; decisionReason: string | null; targets: TargetView[]
}

interface RunLine {
  lineNo: number; targetNo: number | null; orgUnitId: string | null; orgUnitCode: string | null; orgUnitName: string | null; targetAccount: string
  targetAccountName: string | null; fundCode: string | null; dimensionName: string | null; basisValue: number; basisDetail: string | null; sharePercent: number; amount: number
}

interface SourceLine { lineNo: number; account: string; accountName: string | null; balance: number; amount: number }
interface CarryView { runId: string | null; ruleCode: string; ruleName: string; amount: number }

interface RunView {
  id: string; ruleId: string; ruleCode: string; ruleName: string; basis: string; periodFrom: string; periodTo: string; pool: number; poolBalance: number
  carriedIn: number; status: string; journalId: string | null; journalNo: string | null; preparedBy: string | null; preparedAt: string; decidedBy: string | null
  decisionReason: string | null; stepNo: number | null; scheduled: boolean; reversalPending: boolean; reversalReason: string | null; reversalDate: string | null
  reversalRequestedBy: string | null; reversalJournalNo: string | null; sources: SourceLine[]; carries: CarryView[]; lines: RunLine[]
}

interface Preview { ruleCode: string; ruleName: string; stepNo: number | null; poolBalance: number; carriedIn: number; pool: number; sources: SourceLine[]; carries: CarryView[]; lines: RunLine[] }
interface StepResult { ruleId: string; ruleCode: string; ruleName: string; stepNo: number | null; preview: Preview | null; runId: string | null; skipped: string | null }

interface StatisticView {
  id: string; code: string; name: string; unitLabel: string; description: string | null; status: string; preparedBy: string | null; decidedBy: string | null
  offices: number; latestMonth: string | null
}
interface FigureView { orgUnitId: string | null; orgUnitCode: string | null; orgUnitName: string | null; periodMonth: string; value: number }
interface BatchView {
  id: string; statisticId: string; statisticName: string; unitLabel: string; periodMonth: string; source: string; note: string | null; status: string
  preparedBy: string | null; decidedBy: string | null; decisionReason: string | null; values: FigureView[]
}

interface ReportRow {
  runId: string; ruleCode: string; ruleName: string; basis: string; periodFrom: string; periodTo: string; status: string; journalNo: string | null
  stepNo: number | null; lineNo: number; officeCode: string | null; officeName: string | null; dimensionName: string | null; account: string
  accountName: string | null; fundCode: string | null; basisValue: number; basisDetail: string | null; sharePercent: number; amount: number
}
interface Report { from: string; to: string; rows: ReportRow[]; total: number }

interface Dimension { code: string; name: string }
interface DimensionValue { id: string; code: string; name: string }

export const BASIS: Record<string, string> = {
  RATIO: 'Standard ratio', VARIABLE: 'Variable figures', CRITERIA: 'User-defined criterion (account)', STATISTIC: 'Statistic', WEIGHTED: 'Weighted criteria',
}

export const POOL_MODE: Record<string, string> = { BALANCE: 'The whole balance', FIXED: 'A fixed amount', PERCENT: 'A percentage of the pool' }

const STATUS: Record<string, { label: string; color: 'default' | 'success' | 'warning' | 'error' }> = {
  PENDING: { label: 'Waiting for approval', color: 'warning' },
  APPROVED: { label: 'Approved', color: 'success' },
  POSTED: { label: 'Posted', color: 'success' },
  REJECTED: { label: 'Disapproved', color: 'error' },
  SUPERSEDED: { label: 'Superseded', color: 'default' },
  RETIRED: { label: 'Retired', color: 'default' },
  REVERSED: { label: 'Reversed', color: 'default' },
}

function StatusChip({ status }: { status: string }) {
  const s = (STATUS as Record<string, (typeof STATUS)[string] | undefined>)[status] ?? { label: status.toLowerCase(), color: 'default' as const }
  return <Chip size="small" color={s.color} label={s.label} />
}

const num = (n: number) => new Intl.NumberFormat('en-PH', { maximumFractionDigits: 4 }).format(n)

/** What a rule's basis means for a target, in words and by name, e.g. "By each office's Headcount (persons)". */
export function basisText(rule: Pick<RuleView, 'basis' | 'basisLabel'> & Partial<RuleView>): string {
  if (rule.basis === 'RATIO') return 'Fixed shares'
  if (rule.basis === 'VARIABLE') return `By ${rule.basisLabel ?? 'figures entered per run'}`
  if (rule.basis === 'STATISTIC') return `By each office's ${rule.statisticName ?? 'statistic'}${rule.statisticUnit ? ` (${rule.statisticUnit})` : ''}`
  if (rule.basis === 'WEIGHTED') {
    return `By ${(rule.criteria ?? []).map((c) => `${c.kind === 'STATISTIC' ? c.statisticName ?? 'a statistic' : accountRange(c.accountFromName ?? c.accountFrom, c.accountToName ?? c.accountTo)} ${num(c.weight)}%`).join(' · ')}`
  }
  return `By each office's balance of ${accountRange(rule.basisAccountName ?? rule.basisAccount ?? 'the criterion account', rule.basisAccountToName ?? rule.basisAccountTo ?? null)}`
}

function accountRange(from: string | null, to: string | null): string {
  return to ? `${from ?? ''} to ${to}` : from ?? ''
}

/** How much of the pool a rule allocates, e.g. "80% of the pool". */
export function poolText(rule: Pick<RuleView, 'poolMode' | 'poolValue'>): string {
  if (rule.poolMode === 'FIXED') return `${peso(rule.poolValue ?? 0)} of the pool`
  if (rule.poolMode === 'PERCENT') return `${num(rule.poolValue ?? 0)}% of the pool`
  return 'The whole balance'
}

/** Who a target charges, by name: an office, or every office under a unit of a reporting dimension; the fund when not the rule's. */
export function targetText(t: Pick<TargetView, 'orgUnitName' | 'dimensionName' | 'dimensionType' | 'fundCode'>, ruleFund: string, fundName?: (code: string) => string): string {
  const who = t.dimensionName ? `Offices under ${t.dimensionName}${t.dimensionType ? ` (${t.dimensionType.toLowerCase()})` : ''}` : t.orgUnitName ?? ''
  return t.fundCode && t.fundCode !== ruleFund ? `${who} · ${fundName ? fundName(t.fundCode) : t.fundCode}` : who
}

/** Sum of the ratio shares being typed, in hundredths of a percent so 33.33 + 33.33 + 33.34 is exactly 100. */
export function ratioTotal(ratios: string[]): number {
  return ratios.reduce((s, r) => {
    const m = /^\s*(\d+)(?:\.(\d{0,4}))?\s*$/.exec(r)
    return m ? s + Number(m[1]) * 10000 + Number((m[2] ?? '').padEnd(4, '0')) : s
  }, 0) / 10000
}

/** "April 2026" for a yyyy-mm-dd date. */
export function monthLabel(date: string | null | undefined): string {
  if (!date) return ''
  const [y, m] = date.split('-')
  const names = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December']
  return `${names[Number(m) - 1] ?? ''} ${y ?? ''}`.trim()
}

function useFunds() {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  return (code: string | null | undefined) => (funds.data ?? []).find((f) => f.code === code)?.name ?? code ?? ''
}

const TABS = ['rules', 'runs', 'statistics', 'report'] as const

/** Cost allocation by standard ratio, variable figures, criterion accounts, statistics or weighted criteria (TOR 1.15, 2.1.15). */
export function CostAllocationPage() {
  const [params, setParams] = useSearchParams()
  const tab = (TABS as readonly string[]).includes(params.get('tab') ?? '') ? params.get('tab') as (typeof TABS)[number] : 'rules'
  return (
    <>
      <PageHeader title="Cost allocation"
        subtitle="Rules spread a cost pool (one or more accounts at an office, in a fund) over offices, or over the offices of a sector, department, region or branch, by fixed shares, by figures entered for each run, by account balances, by statistics such as headcount or floor area, or by several weighted criteria. Rules, statistics, figures, runs and reversals are approved by someone other than the preparer; an approved run posts its journal." />
      <Tabs value={tab} onChange={(_, v) => setParams(v === 'rules' ? {} : { tab: v })} sx={{ mb: 2 }}>
        <Tab value="rules" label="Rules" />
        <Tab value="runs" label="Allocation runs" />
        <Tab value="statistics" label="Statistics" />
        <Tab value="report" label="Report" />
      </Tabs>
      {tab === 'rules' && <RulesView />}
      {tab === 'runs' && <RunsView />}
      {tab === 'statistics' && <StatisticsView />}
      {tab === 'report' && <ReportView />}
    </>
  )
}

function useRules() {
  return useQuery({ queryKey: ['alloc-rules'], queryFn: () => api<RuleView[]>('/api/v1/accounting/cost-allocation/rules') })
}

function useStatistics() {
  return useQuery({ queryKey: ['alloc-statistics'], queryFn: () => api<StatisticView[]>('/api/v1/accounting/cost-allocation/statistics') })
}

function RulesView() {
  const { can } = useSession()
  const rules = useRules()
  const fundName = useFunds()
  const [editing, setEditing] = useState<RuleView | 'new' | null>(null)
  const [open, setOpen] = useState<RuleView | null>(null)
  return (
    <>
      {can('acct:alloc:manage') && (
        <Stack direction="row" sx={{ justifyContent: 'flex-end', mb: 2 }}>
          <Button variant="contained" onClick={() => setEditing('new')}>New rule</Button>
        </Stack>
      )}
      <ErrorAlert error={rules.error} />
      <Table size="small" aria-label="Allocation rules">
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Name</TableCell><TableCell>Cost pool</TableCell><TableCell>Basis</TableCell><TableCell>Targets</TableCell><TableCell>Step</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(rules.data ?? []).map((r) => (
            <TableRow key={r.id} hover>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{r.code}</TableCell>
              <TableCell>{r.name}{r.schedule && <Typography variant="caption" color="text.secondary" component="div">Prepared monthly{r.nextPeriod ? `; next: ${monthLabel(r.nextPeriod)}` : ''}</Typography>}</TableCell>
              <TableCell>{r.poolAccounts.map((a) => a.name ?? a.code).join(', ')} · {r.sourceUnitName} · {fundName(r.fundCode)}<Typography variant="caption" color="text.secondary" component="div">{poolText(r)}</Typography></TableCell>
              <TableCell>{BASIS[r.basis] ?? r.basis}<Typography variant="caption" color="text.secondary" component="div">{basisText(r)}</Typography></TableCell>
              <TableCell>{r.targets.map((t) => targetText(t, r.fundCode, fundName)).join('; ')}</TableCell>
              <TableCell>{r.sequenceNo ?? ''}</TableCell>
              <TableCell><StatusChip status={r.status} />{r.replacement && <Chip size="small" label="Replacement" sx={{ ml: 1 }} />}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                <Button size="small" onClick={() => setOpen(r)}>View</Button>
                {can('acct:alloc:manage') && r.status === 'APPROVED' && <Button size="small" onClick={() => setEditing(r)}>Replace</Button>}
              </TableCell>
            </TableRow>
          ))}
          {rules.data?.length === 0 && <TableRow><TableCell colSpan={8}><Typography variant="body2" color="text.secondary">No allocation rules yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      {editing && <RuleEditor rule={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
      {open && <RuleDialog rule={open} onClose={() => setOpen(null)} />}
    </>
  )
}

function RuleDialog({ rule, onClose }: { rule: RuleView; onClose: () => void }) {
  const fundName = useFunds()
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{rule.code} · {rule.name}</DialogTitle>
      <DialogContent>
        <Stack direction="row" sx={{ gap: 4, flexWrap: 'wrap', mb: 2 }}>
          <Typography variant="body2"><b>Cost pool</b><br />{rule.poolAccounts.map((a) => `${a.code} ${a.name ?? ''}`).join(', ')}<br />{rule.sourceUnitName} · {fundName(rule.fundCode)} · {poolText(rule)}</Typography>
          <Typography variant="body2"><b>Basis</b><br />{BASIS[rule.basis]}: {basisText(rule)}</Typography>
          {rule.spreadStatisticName && <Typography variant="body2"><b>Offices of a dimension share by</b><br />{rule.spreadStatisticName}</Typography>}
          {rule.interfundReceivable && <Typography variant="body2"><b>Inter-fund accounts</b><br />{rule.interfundReceivableName} / {rule.interfundPayableName}</Typography>}
          {rule.sequenceNo !== null && <Typography variant="body2"><b>Step-down sequence</b><br />Step {rule.sequenceNo}</Typography>}
          {rule.schedule && <Typography variant="body2"><b>Schedule</b><br />Monthly from {monthLabel(rule.scheduleFrom)}{rule.nextPeriod ? `; next: ${monthLabel(rule.nextPeriod)}` : ''}</Typography>}
          <Typography variant="body2"><b>Status</b><br /><StatusChip status={rule.status} /></Typography>
          <Typography variant="body2"><b>Proposed by</b><br />{rule.preparedBy} · {formatDate(rule.preparedAt.slice(0, 10))}</Typography>
          {rule.decidedBy && <Typography variant="body2"><b>Decided by</b><br />{rule.decidedBy}{rule.decisionReason ? ` · ${rule.decisionReason}` : ''}</Typography>}
        </Stack>
        <Table size="small" aria-label="Allocation targets">
          <TableHead><TableRow><TableCell>#</TableCell><TableCell>Charged</TableCell><TableCell>Account</TableCell>{rule.basis === 'RATIO' && <TableCell align="right">Share</TableCell>}</TableRow></TableHead>
          <TableBody>
            {rule.targets.map((t) => (
              <TableRow key={t.lineNo}>
                <TableCell>{t.lineNo}</TableCell><TableCell>{targetText(t, rule.fundCode, fundName)}</TableCell>
                <TableCell>{t.targetAccount} {t.targetAccountName}</TableCell>
                {rule.basis === 'RATIO' && <TableCell align="right">{t.ratio}%</TableCell>}
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

interface TargetDraft { kind: 'OFFICE' | 'DIMENSION'; orgUnitId: string; dimension: string; dimensionUnitId: string; targetAccount: string; ratio: string; fundCode: string }
interface CriterionDraft { kind: 'STATISTIC' | 'ACCOUNT'; statisticId: string; accountFrom: string; accountTo: string; weight: string }

const blankTarget = (): TargetDraft => ({ kind: 'OFFICE', orgUnitId: '', dimension: '', dimensionUnitId: '', targetAccount: '', ratio: '', fundCode: '' })

function DimensionValuePick({ dimension, value, onChange, index }: { dimension: string; value: string; onChange: (id: string) => void; index: number }) {
  const values = useQuery({ queryKey: ['org-dimension-values', dimension, ''], enabled: !!dimension,
    queryFn: () => api<DimensionValue[]>(`/api/v1/org/dimensions/${dimension}/values`) })
  return (
    <PickField value={value} onChange={(e) => onChange(e.target.value)} sx={{ minWidth: 200 }}
      slotProps={{ select: { SelectDisplayProps: { 'aria-label': `Unit of target ${index + 1}` } as object } }}>
      {(values.data ?? []).map((v) => <MenuItem key={v.id} value={v.id}>{v.name}</MenuItem>)}
    </PickField>
  )
}

function RuleEditor({ rule, onClose }: { rule: RuleView | null; onClose: () => void }) {
  const date = today()
  const accounts = useQuery({ queryKey: ['accounts', date], queryFn: () => api<AccountNode[]>(`/api/v1/accounting/accounts?asOf=${date}`) })
  const units = useQuery({ queryKey: ['org-units', date], queryFn: () => api<UnitNode[]>(`/api/v1/org/units?asOf=${date}`) })
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const dims = useQuery({ queryKey: ['org-dimensions'], queryFn: () => api<Dimension[]>('/api/v1/org/dimensions') })
  const stats = useStatistics()
  const approvedStats = (stats.data ?? []).filter((s) => s.status === 'APPROVED')
  const all = accounts.data ?? []
  const postable = all.filter((a) => a.postable && a.active)
  const dimCode = (name: string | null) => (dims.data ?? []).find((d) => d.name === name)?.code ?? ''
  const [form, setForm] = useState({
    code: rule?.code ?? '', name: rule?.name ?? '', fundCode: rule?.fundCode ?? '', sourceUnitId: rule?.sourceUnitId ?? '',
    basis: rule?.basis ?? 'RATIO', basisAccount: rule?.basisAccount ?? '', basisAccountTo: rule?.basisAccountTo ?? '', basisLabel: rule?.basisLabel ?? '',
    statisticId: rule?.statisticId ?? '', spreadStatisticId: rule?.spreadStatisticId ?? '', poolMode: rule?.poolMode ?? 'BALANCE',
    poolValue: rule?.poolValue === null || rule?.poolValue === undefined ? '' : String(rule.poolValue), interfundReceivable: rule?.interfundReceivable ?? '',
    interfundPayable: rule?.interfundPayable ?? '', sequenceNo: rule?.sequenceNo === null || rule?.sequenceNo === undefined ? '' : String(rule.sequenceNo),
    monthly: !!rule?.schedule, scheduleFrom: (rule?.nextPeriod ?? rule?.scheduleFrom ?? `${date.slice(0, 8)}01`).slice(0, 7),
  })
  const [pool, setPool] = useState<string[]>(rule ? rule.poolAccounts.map((a) => a.code) : [''])
  const [targets, setTargets] = useState<TargetDraft[]>(rule
    ? rule.targets.map((t) => ({ kind: t.dimensionUnitId ? 'DIMENSION' : 'OFFICE', orgUnitId: t.orgUnitId ?? '', dimension: dimCode(t.dimensionType),
      dimensionUnitId: t.dimensionUnitId ?? '', targetAccount: t.targetAccount, ratio: t.ratio === null ? '' : String(t.ratio), fundCode: t.fundCode === rule.fundCode ? '' : t.fundCode }))
    : [blankTarget(), blankTarget()])
  const [criteria, setCriteria] = useState<CriterionDraft[]>(rule?.criteria.length
    ? rule.criteria.map((c) => ({ kind: c.kind as 'STATISTIC' | 'ACCOUNT', statisticId: c.statisticId ?? '', accountFrom: c.accountFrom ?? '', accountTo: c.accountTo ?? '', weight: String(c.weight) }))
    : [{ kind: 'STATISTIC', statisticId: '', accountFrom: '', accountTo: '', weight: '' }, { kind: 'ACCOUNT', statisticId: '', accountFrom: '', accountTo: '', weight: '' }])
  const crossFund = targets.some((t) => t.fundCode && t.fundCode !== form.fundCode)
  const anyDimension = targets.some((t) => t.kind === 'DIMENSION')
  const twoLevel = form.basis === 'RATIO' || form.basis === 'VARIABLE'
  const save = useAction(() => api<RuleView>('/api/v1/accounting/cost-allocation/rules', {
    method: 'POST',
    body: {
      code: form.code, name: form.name, fundCode: form.fundCode, sourceUnitId: form.sourceUnitId || null, basis: form.basis,
      sourceAccount: pool[0] || null, poolAccounts: pool.filter((p) => p),
      basisAccount: form.basis === 'CRITERIA' ? form.basisAccount : null, basisAccountTo: form.basis === 'CRITERIA' && form.basisAccountTo ? form.basisAccountTo : null,
      basisLabel: form.basis === 'VARIABLE' ? form.basisLabel : null, statisticId: form.basis === 'STATISTIC' ? form.statisticId || null : null,
      spreadStatisticId: twoLevel && anyDimension ? form.spreadStatisticId || null : null,
      criteria: form.basis === 'WEIGHTED' ? criteria.map((c) => ({ kind: c.kind, statisticId: c.kind === 'STATISTIC' ? c.statisticId || null : null,
        accountFrom: c.kind === 'ACCOUNT' ? c.accountFrom : null, accountTo: c.kind === 'ACCOUNT' && c.accountTo ? c.accountTo : null, weight: c.weight || null })) : null,
      poolMode: form.poolMode, poolValue: form.poolMode === 'BALANCE' ? null : form.poolValue || null,
      interfundReceivable: crossFund ? form.interfundReceivable || null : null, interfundPayable: crossFund ? form.interfundPayable || null : null,
      sequenceNo: form.sequenceNo ? Number(form.sequenceNo) : null, schedule: form.monthly ? 'MONTHLY' : null, scheduleFrom: form.monthly ? `${form.scheduleFrom}-01` : null,
      targets: targets.map((t) => ({ orgUnitId: t.kind === 'OFFICE' ? t.orgUnitId || null : null, dimensionUnitId: t.kind === 'DIMENSION' ? t.dimensionUnitId || null : null,
        targetAccount: t.targetAccount, ratio: form.basis === 'RATIO' ? t.ratio || null : null, fundCode: t.fundCode || null })),
    },
  }), [['alloc-rules'], ['tasks']])
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  const setT = (i: number, p: Partial<TargetDraft>) => setTargets(targets.map((t, j) => (j === i ? { ...t, ...p } : t)))
  const setC = (i: number, p: Partial<CriterionDraft>) => setCriteria(criteria.map((c, j) => (j === i ? { ...c, ...p } : c)))
  const total = ratioTotal(targets.map((t) => t.ratio))
  const weights = ratioTotal(criteria.map((c) => c.weight))
  const accountPicker = (value: string, onChange: (code: string) => void, label: string, list: AccountNode[] = postable) => (
    <Autocomplete size="small" options={list} value={list.find((a) => a.code === value) ?? null}
      getOptionLabel={(a) => `${a.code} ${a.name}`} isOptionEqualToValue={(a, b) => a.code === b.code}
      onChange={(_, a) => onChange(a?.code ?? '')} renderInput={(p) => <TextField {...p} label={label} sx={{ width: '100%' }} />} sx={{ width: 320, maxWidth: '100%' }} />
  )
  const statPicker = (value: string, onChange: (id: string) => void, label: string) => (
    <PickField label={label} value={value} onChange={(e) => onChange(e.target.value)} sx={{ minWidth: 220 }}>
      {approvedStats.map((s) => <MenuItem key={s.id} value={s.id}>{s.name} ({s.unitLabel})</MenuItem>)}
    </PickField>
  )
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{rule ? `Replace allocation rule ${rule.code}` : 'New allocation rule'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack direction="row" sx={{ gap: 2, mt: 1, mb: 2, flexWrap: 'wrap' }}>
          <TextField label="Code" value={form.code} onChange={(e) => setForm({ ...form, code: e.target.value.toUpperCase() })} disabled={!!rule} required slotProps={{ htmlInput: { maxLength: 30 } }} />
          <TextField label="Name" value={form.name} onChange={set('name')} required sx={{ flex: 1, minWidth: 280 }} slotProps={{ htmlInput: { maxLength: 200 } }} />
          <PickField label="Fund" value={form.fundCode} onChange={set('fundCode')} required>
            {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
          </PickField>
        </Stack>
        <Typography variant="subtitle2" sx={{ mb: 1 }}>Cost pool</Typography>
        <Stack direction="row" sx={{ gap: 2, mb: 1, flexWrap: 'wrap', alignItems: 'center' }}>
          {pool.map((p, i) => (
            <Stack key={i} direction="row" sx={{ alignItems: 'center' }}>
              {accountPicker(p, (code) => setPool(pool.map((x, j) => (j === i ? code : x))), pool.length > 1 ? `Pool account ${i + 1}` : 'Pool account')}
              {pool.length > 1 && <IconButton size="small" aria-label={`Remove pool account ${i + 1}`} onClick={() => setPool(pool.filter((_, j) => j !== i))}>×</IconButton>}
            </Stack>
          ))}
          <Button size="small" onClick={() => setPool([...pool, ''])}>Add pool account</Button>
        </Stack>
        <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
          <PickField label="Office holding the pool" value={form.sourceUnitId} onChange={set('sourceUnitId')} sx={{ minWidth: 260 }}>
            {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.name}</MenuItem>)}
          </PickField>
          <PickField label="Allocate" value={form.poolMode} onChange={set('poolMode')} sx={{ minWidth: 220 }}>
            {Object.entries(POOL_MODE).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
          </PickField>
          {form.poolMode !== 'BALANCE' && <TextField label={form.poolMode === 'FIXED' ? 'Amount (₱)' : 'Percentage (%)'} value={form.poolValue} onChange={set('poolValue')} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />}
        </Stack>
        <Typography variant="subtitle2" sx={{ mb: 1 }}>Basis</Typography>
        <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
          <PickField label="Allocate by" value={form.basis} onChange={set('basis')} sx={{ minWidth: 260 }}>
            {Object.entries(BASIS).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
          </PickField>
          {form.basis === 'VARIABLE' && <TextField label="What the figures are" value={form.basisLabel} onChange={set('basisLabel')} helperText="e.g. Headcount, Floor area (sq m)" slotProps={{ htmlInput: { maxLength: 100 } }} />}
          {form.basis === 'CRITERIA' && accountPicker(form.basisAccount, (code) => setForm({ ...form, basisAccount: code }), form.basisAccountTo ? 'Criterion accounts from' : 'Criterion account', form.basisAccountTo ? all : postable)}
          {form.basis === 'CRITERIA' && accountPicker(form.basisAccountTo, (code) => setForm({ ...form, basisAccountTo: code }), 'To (for a range, optional)', all)}
          {form.basis === 'STATISTIC' && statPicker(form.statisticId, (id) => setForm({ ...form, statisticId: id }), 'Statistic')}
        </Stack>
        {form.basis === 'CRITERIA' && <Alert severity="info" sx={{ mb: 2 }}>Each office's share is its balance of the criterion account (or of every account in the range) over the period of the run, for example its salaries.</Alert>}
        {form.basis === 'VARIABLE' && <Alert severity="info" sx={{ mb: 2 }}>The figures are entered for each run, so the shares can change from period to period.</Alert>}
        {form.basis === 'STATISTIC' && <Alert severity="info" sx={{ mb: 2 }}>Each office's share is its approved figure of the statistic in force at the end of the period (see the Statistics tab).</Alert>}
        {form.basis === 'WEIGHTED' && (
          <Table size="small" aria-label="Criteria" sx={{ mb: 2 }}>
            <TableHead><TableRow><TableCell>Criterion</TableCell><TableCell>Statistic or account</TableCell><TableCell>Weight (%)</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {criteria.map((c, i) => (
                <TableRow key={i}>
                  <TableCell sx={{ width: 180 }}>
                    <PickField value={c.kind} onChange={(e) => setC(i, { kind: e.target.value as CriterionDraft['kind'] })} slotProps={{ select: { SelectDisplayProps: { 'aria-label': `Kind of criterion ${i + 1}` } as object } }}>
                      <MenuItem value="STATISTIC">A statistic</MenuItem><MenuItem value="ACCOUNT">An account balance</MenuItem>
                    </PickField>
                  </TableCell>
                  <TableCell>
                    {c.kind === 'STATISTIC' ? statPicker(c.statisticId, (id) => setC(i, { statisticId: id }), 'Statistic')
                      : <Stack direction="row" sx={{ gap: 1, flexWrap: 'wrap' }}>{accountPicker(c.accountFrom, (code) => setC(i, { accountFrom: code }), c.accountTo ? 'From' : 'Account', c.accountTo ? all : postable)}{accountPicker(c.accountTo, (code) => setC(i, { accountTo: code }), 'To (optional)', all)}</Stack>}
                  </TableCell>
                  <TableCell sx={{ width: 120 }}><TextField value={c.weight} onChange={(e) => setC(i, { weight: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `Weight of criterion ${i + 1}` } }} /></TableCell>
                  <TableCell><IconButton size="small" aria-label={`Remove criterion ${i + 1}`} onClick={() => setCriteria(criteria.filter((_, j) => j !== i))}>×</IconButton></TableCell>
                </TableRow>
              ))}
            </TableBody>
            <TableFooter>
              <TableRow>
                <TableCell colSpan={2}><Button size="small" onClick={() => setCriteria([...criteria, { kind: 'STATISTIC', statisticId: '', accountFrom: '', accountTo: '', weight: '' }])}>Add criterion</Button></TableCell>
                <TableCell>{weights}% {weights === 100 ? <Chip size="small" color="success" label="100%" /> : <Chip size="small" color="warning" label="Must be 100%" />}</TableCell>
                <TableCell />
              </TableRow>
            </TableFooter>
          </Table>
        )}
        <Typography variant="subtitle2" sx={{ mb: 1 }}>Targets</Typography>
        <Table size="small" aria-label="Targets">
          <TableHead><TableRow><TableCell>#</TableCell><TableCell>Charge</TableCell><TableCell>Office or unit</TableCell><TableCell>Account</TableCell><TableCell>Fund</TableCell>{form.basis === 'RATIO' && <TableCell>Share (%)</TableCell>}<TableCell /></TableRow></TableHead>
          <TableBody>
            {targets.map((t, i) => (
              <TableRow key={i}>
                <TableCell>{i + 1}</TableCell>
                <TableCell sx={{ minWidth: 170 }}>
                  <PickField value={t.kind === 'OFFICE' ? 'OFFICE' : t.dimension} onChange={(e) => setT(i, e.target.value === 'OFFICE' ? { kind: 'OFFICE', dimension: '', dimensionUnitId: '' } : { kind: 'DIMENSION', dimension: e.target.value, dimensionUnitId: '', orgUnitId: '' })}
                    slotProps={{ select: { SelectDisplayProps: { 'aria-label': `What target ${i + 1} charges` } as object } }}>
                    <MenuItem value="OFFICE">An office</MenuItem>
                    {(dims.data ?? []).map((d) => <MenuItem key={d.code} value={d.code}>Offices of a {d.name.toLowerCase()}</MenuItem>)}
                  </PickField>
                </TableCell>
                <TableCell sx={{ minWidth: 220 }}>
                  {t.kind === 'OFFICE'
                    ? <PickField value={t.orgUnitId} onChange={(e) => setT(i, { orgUnitId: e.target.value })} slotProps={{ select: { SelectDisplayProps: { 'aria-label': `Office of target ${i + 1}` } as object } }}>
                      {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.name}</MenuItem>)}
                    </PickField>
                    : <DimensionValuePick dimension={t.dimension} value={t.dimensionUnitId} onChange={(id) => setT(i, { dimensionUnitId: id })} index={i} />}
                </TableCell>
                <TableCell sx={{ minWidth: 280 }}>{accountPicker(t.targetAccount, (code) => setT(i, { targetAccount: code }), 'Account')}</TableCell>
                <TableCell sx={{ minWidth: 160 }}>
                  <PickField value={t.fundCode} onChange={(e) => setT(i, { fundCode: e.target.value })} slotProps={{ select: { SelectDisplayProps: { 'aria-label': `Fund of target ${i + 1}` } as object } }}>
                    <MenuItem value="">The rule's fund</MenuItem>
                    {(funds.data ?? []).filter((f) => f.code !== form.fundCode).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
                  </PickField>
                </TableCell>
                {form.basis === 'RATIO' && (
                  <TableCell sx={{ width: 140 }}>
                    <TextField value={t.ratio} onChange={(e) => setT(i, { ratio: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `Share of target ${i + 1}` } }} />
                  </TableCell>
                )}
                <TableCell><IconButton size="small" aria-label={`Remove target ${i + 1}`} onClick={() => setTargets(targets.filter((_, j) => j !== i))}>×</IconButton></TableCell>
              </TableRow>
            ))}
          </TableBody>
          <TableFooter>
            <TableRow>
              <TableCell colSpan={5}><Button size="small" onClick={() => setTargets([...targets, blankTarget()])}>Add target</Button></TableCell>
              {form.basis === 'RATIO' && <TableCell>{total}% {total === 100 ? <Chip size="small" color="success" label="100%" /> : <Chip size="small" color="warning" label="Must be 100%" />}</TableCell>}
              <TableCell />
            </TableRow>
          </TableFooter>
        </Table>
        {twoLevel && anyDimension && (
          <Stack direction="row" sx={{ gap: 2, mt: 2, flexWrap: 'wrap', alignItems: 'center' }}>
            {statPicker(form.spreadStatisticId, (id) => setForm({ ...form, spreadStatisticId: id }), 'Offices of a unit share by')}
            <Typography variant="body2" color="text.secondary">A share given to a sector, department, region or branch is split among its offices by this statistic.</Typography>
          </Stack>
        )}
        {crossFund && (
          <Stack direction="row" sx={{ gap: 2, mt: 2, flexWrap: 'wrap', alignItems: 'center' }}>
            {accountPicker(form.interfundReceivable, (code) => setForm({ ...form, interfundReceivable: code }), 'Due from other funds')}
            {accountPicker(form.interfundPayable, (code) => setForm({ ...form, interfundPayable: code }), 'Due to other funds')}
            <Typography variant="body2" color="text.secondary">The pool's fund lends to each fund charged through these accounts, so every fund balances.</Typography>
          </Stack>
        )}
        <Typography variant="subtitle2" sx={{ mt: 2, mb: 1 }}>Sequence and schedule</Typography>
        <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', alignItems: 'center' }}>
          <TextField label="Step-down sequence" value={form.sequenceNo} onChange={set('sequenceNo')} helperText="Optional: 1 runs first; later steps include what earlier steps charge to their pool" slotProps={{ htmlInput: { inputMode: 'numeric' } }} sx={{ width: 320 }} />
          <PickField label="Prepare runs" value={form.monthly ? 'MONTHLY' : ''} onChange={(e) => setForm({ ...form, monthly: e.target.value === 'MONTHLY' })} sx={{ minWidth: 220 }} disabled={form.basis === 'VARIABLE'}>
            <MenuItem value="">By hand</MenuItem><MenuItem value="MONTHLY">Every month, for approval</MenuItem>
          </PickField>
          {form.monthly && <TextField type="month" label="First month" value={form.scheduleFrom} onChange={set('scheduleFrom')} slotProps={{ inputLabel: { shrink: true } }} />}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !form.code || !form.name.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function RunsView() {
  const { can } = useSession()
  const runs = useQuery({ queryKey: ['alloc-runs'], queryFn: () => api<RunView[]>('/api/v1/accounting/cost-allocation/runs') })
  const [creating, setCreating] = useState<'single' | 'step' | null>(null)
  const [open, setOpen] = useState<RunView | null>(null)
  return (
    <>
      {can('acct:alloc:manage') && (
        <Stack direction="row" sx={{ justifyContent: 'flex-end', gap: 1, mb: 2 }}>
          <Button variant="outlined" onClick={() => setCreating('step')}>Step-down run</Button>
          <Button variant="contained" onClick={() => setCreating('single')}>New allocation run</Button>
        </Stack>
      )}
      <ErrorAlert error={runs.error} />
      <Table size="small" aria-label="Allocation runs">
        <TableHead><TableRow><TableCell>Rule</TableCell><TableCell>Period</TableCell><TableCell align="right">Pool allocated</TableCell><TableCell>Status</TableCell><TableCell>Journal</TableCell><TableCell>Prepared by</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(runs.data ?? []).map((r) => (
            <TableRow key={r.id} hover>
              <TableCell>{r.ruleCode} · {r.ruleName}{(r.stepNo !== null || r.scheduled) && <Typography variant="caption" color="text.secondary" component="div">{[r.stepNo !== null ? `Step ${r.stepNo}` : '', r.scheduled ? 'Prepared by the monthly schedule' : ''].filter(Boolean).join(' · ')}</Typography>}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(r.periodFrom)} to {formatDate(r.periodTo)}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{peso(r.pool)}</TableCell>
              <TableCell><StatusChip status={r.status} />{r.reversalPending && <Chip size="small" color="warning" label="Reversal waiting" sx={{ ml: 1 }} />}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{r.journalNo ?? ''}{r.reversalJournalNo ? ` (reversed by ${r.reversalJournalNo})` : ''}</TableCell>
              <TableCell>{r.preparedBy}</TableCell>
              <TableCell align="right"><Button size="small" onClick={() => setOpen(r)}>View</Button></TableCell>
            </TableRow>
          ))}
          {runs.data?.length === 0 && <TableRow><TableCell colSpan={7}><Typography variant="body2" color="text.secondary">No allocation runs yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating === 'single' && <RunEditor onClose={() => setCreating(null)} />}
      {creating === 'step' && <StepDownEditor onClose={() => setCreating(null)} />}
      {open && <RunDialog run={open} onClose={() => setOpen(null)} />}
    </>
  )
}

function RunDialog({ run, onClose }: { run: RunView; onClose: () => void }) {
  const { can } = useSession()
  const [reversing, setReversing] = useState(false)
  const [reason, setReason] = useState('')
  const [date, setDate] = useState(today())
  const reverse = useAction(() => api<RunView>(`/api/v1/accounting/cost-allocation/runs/${run.id}/reversal`, { method: 'POST', body: { reversalDate: date, reason } }),
    [['alloc-runs'], ['tasks']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{run.ruleCode} · {formatDate(run.periodFrom)} to {formatDate(run.periodTo)}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={reverse.error} />
        <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
          <StatusChip status={run.status} />
          <Typography variant="body2">{BASIS[run.basis]}{run.stepNo !== null ? ` · step ${run.stepNo}` : ''} · pool {peso(run.poolBalance)}, allocated {peso(run.pool)}{run.journalNo ? ` · journal ${run.journalNo}` : ''}</Typography>
        </Stack>
        {run.decisionReason && <Alert severity="info" sx={{ mb: 2 }}>{run.decidedBy}: {run.decisionReason}</Alert>}
        {run.reversalReason && <Alert severity={run.status === 'REVERSED' ? 'info' : 'warning'} sx={{ mb: 2 }}>{run.status === 'REVERSED' ? 'Reversed' : 'Reversal waiting for approval'}{run.reversalJournalNo ? ` by journal ${run.reversalJournalNo}` : ''}, asked by {run.reversalRequestedBy}: {run.reversalReason}</Alert>}
        <SourcesTable sources={run.sources} carries={run.carries} />
        <LinesTable lines={run.lines} pool={run.pool} />
        {reversing && (
          <Stack direction="row" sx={{ gap: 2, mt: 2, flexWrap: 'wrap' }}>
            <TextField type="date" label="Reversal date" value={date} onChange={(e) => setDate(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} required sx={{ flex: 1, minWidth: 320 }} slotProps={{ htmlInput: { maxLength: 500 } }} />
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        {can('acct:alloc:manage') && run.status === 'POSTED' && !run.reversalPending && (reversing
          ? <Button color="warning" variant="contained" disabled={!reason.trim() || reverse.isPending} onClick={() => reverse.mutate(undefined, { onSuccess: onClose })}>Submit reversal for approval</Button>
          : <Button color="warning" onClick={() => setReversing(true)}>Reverse</Button>)}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
    </Dialog>
  )
}

function SourcesTable({ sources, carries }: { sources: SourceLine[]; carries: CarryView[] }) {
  if (sources.length <= 1 && carries.length === 0) return null
  return (
    <>
      <Table size="small" aria-label="Pool accounts" sx={{ mb: 2 }}>
        <TableHead><TableRow><TableCell>Pool account</TableCell><TableCell align="right">Balance for the period</TableCell><TableCell align="right">Credited</TableCell></TableRow></TableHead>
        <TableBody>
          {sources.map((s) => <TableRow key={s.lineNo}><TableCell>{s.account} {s.accountName}</TableCell><TableCell align="right">{peso(s.balance)}</TableCell><TableCell align="right">{peso(s.amount)}</TableCell></TableRow>)}
        </TableBody>
      </Table>
      {carries.length > 0 && <Alert severity="info" sx={{ mb: 2 }}>Includes what earlier steps charge to this pool: {carries.map((c) => `${c.ruleName} ${peso(c.amount)}`).join('; ')}.</Alert>}
    </>
  )
}

function LinesTable({ lines, pool, basisLabel }: { lines: RunLine[]; pool: number; basisLabel?: string }) {
  const fundName = useFunds()
  return (
    <Table size="small" aria-label="Allocation">
      <TableHead><TableRow><TableCell>Office</TableCell><TableCell>Charged to account</TableCell><TableCell>Fund</TableCell><TableCell align="right">{basisLabel ?? 'Basis'}</TableCell><TableCell align="right">Share</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
      <TableBody>
        {lines.map((l) => (
          <TableRow key={l.lineNo}>
            <TableCell>{l.orgUnitName ?? l.orgUnitCode}{l.dimensionName && <Typography variant="caption" color="text.secondary" component="div">Under {l.dimensionName}</Typography>}</TableCell>
            <TableCell>{l.targetAccount} {l.targetAccountName}</TableCell>
            <TableCell>{fundName(l.fundCode)}</TableCell>
            <TableCell align="right">{num(l.basisValue)}{l.basisDetail && <Typography variant="caption" color="text.secondary" component="div" sx={{ maxWidth: 360, ml: 'auto' }}>{l.basisDetail}</Typography>}</TableCell>
            <TableCell align="right">{num(l.sharePercent)}%</TableCell>
            <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{peso(l.amount)}</TableCell>
          </TableRow>
        ))}
      </TableBody>
      <TableFooter><TableRow><TableCell colSpan={5}>Total allocated</TableCell><TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{peso(pool)}</TableCell></TableRow></TableFooter>
    </Table>
  )
}

function basisColumn(rule: RuleView | undefined): string | undefined {
  if (!rule) return undefined
  if (rule.basis === 'RATIO') return 'Share (%)'
  if (rule.basis === 'VARIABLE') return rule.basisLabel ?? undefined
  if (rule.basis === 'STATISTIC') return rule.statisticName ?? undefined
  if (rule.basis === 'WEIGHTED') return 'Weighted share (%)'
  return `Balance of ${rule.basisAccountName ?? rule.basisAccount}`
}

function RunEditor({ onClose }: { onClose: () => void }) {
  const rules = useRules()
  const approved = (rules.data ?? []).filter((r) => r.status === 'APPROVED')
  const now = today()
  const [ruleId, setRuleId] = useState('')
  const [from, setFrom] = useState(`${now.slice(0, 8)}01`)
  const [to, setTo] = useState(now)
  const [figures, setFigures] = useState<Record<number, string>>({})
  const rule = approved.find((r) => r.id === ruleId)
  const body = () => ({ ruleId, periodFrom: from, periodTo: to, figures: rule?.basis === 'VARIABLE' ? rule.targets.map((t) => figures[t.lineNo] || null) : null })
  const preview = useAction(() => api<Preview>('/api/v1/accounting/cost-allocation/preview', { method: 'POST', body: body() }), [])
  const submit = useAction(() => api<RunView>('/api/v1/accounting/cost-allocation/runs', { method: 'POST', body: body() }), [['alloc-runs'], ['tasks']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>New allocation run</DialogTitle>
      <DialogContent>
        <ErrorAlert error={preview.error ?? submit.error} />
        <Stack direction="row" sx={{ gap: 2, mt: 1, mb: 2, flexWrap: 'wrap' }}>
          <PickField label="Rule" value={ruleId} onChange={(e) => { setRuleId(e.target.value); preview.reset() }} sx={{ minWidth: 320 }}>
            {approved.map((r) => <MenuItem key={r.id} value={r.id}>{r.code} · {r.name}</MenuItem>)}
          </PickField>
          <TextField type="date" label="From" value={from} onChange={(e) => { setFrom(e.target.value); preview.reset() }} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="date" label="To" value={to} onChange={(e) => { setTo(e.target.value); preview.reset() }} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
        {rule && <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>Allocates {poolText(rule).toLowerCase()} of {rule.poolAccounts.map((a) => a.name ?? a.code).join(', ')} at {rule.sourceUnitName} for the period. {BASIS[rule.basis]}: {basisText(rule)}.</Typography>}
        {rule?.basis === 'VARIABLE' && (
          <Table size="small" aria-label="Figures" sx={{ mb: 2 }}>
            <TableHead><TableRow><TableCell>Target</TableCell><TableCell>{rule.basisLabel}</TableCell></TableRow></TableHead>
            <TableBody>
              {rule.targets.map((t) => (
                <TableRow key={t.lineNo}>
                  <TableCell>{targetText(t, rule.fundCode)}</TableCell>
                  <TableCell sx={{ width: 200 }}>
                    <TextField value={figures[t.lineNo] ?? ''} onChange={(e) => { setFigures({ ...figures, [t.lineNo]: e.target.value }); preview.reset() }}
                      slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `${rule.basisLabel} of ${t.orgUnitCode ?? t.dimensionName}` } }} />
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
        {preview.data && <SourcesTable sources={preview.data.sources} carries={preview.data.carries} />}
        {preview.data && <LinesTable lines={preview.data.lines} pool={preview.data.pool} basisLabel={basisColumn(rule)} />}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button disabled={!rule || preview.isPending} onClick={() => preview.mutate(undefined)}>Preview</Button>
        <Button variant="contained" disabled={!preview.data || submit.isPending} onClick={() => submit.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function StepDownEditor({ onClose }: { onClose: () => void }) {
  const now = today()
  const [from, setFrom] = useState(`${now.slice(0, 8)}01`)
  const [to, setTo] = useState(now)
  const body = () => ({ periodFrom: from, periodTo: to, ruleIds: null })
  const preview = useAction(() => api<StepResult[]>('/api/v1/accounting/cost-allocation/step-down/preview', { method: 'POST', body: body() }), [])
  const submit = useAction(() => api<StepResult[]>('/api/v1/accounting/cost-allocation/step-down', { method: 'POST', body: body() }), [['alloc-runs'], ['tasks']])
  const steps = submit.data ?? preview.data
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>Step-down run</DialogTitle>
      <DialogContent>
        <ErrorAlert error={preview.error ?? submit.error} />
        <Typography variant="body2" color="text.secondary" sx={{ mt: 1, mb: 2 }}>Allocates every approved rule with a step-down sequence for the period, in sequence order. Each later step's pool includes what the earlier steps charge to it. Each step is a run approved on its own; a later step is approved after the earlier ones.</Typography>
        <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
          <TextField type="date" label="From" value={from} onChange={(e) => { setFrom(e.target.value); preview.reset() }} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="date" label="To" value={to} onChange={(e) => { setTo(e.target.value); preview.reset() }} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
        {submit.data && <Alert severity="success" sx={{ mb: 2 }}>{submit.data.filter((s) => s.runId).length} run(s) sent for approval.</Alert>}
        {(steps ?? []).map((s) => (
          <div key={s.ruleId}>
            <Typography variant="subtitle2" sx={{ mt: 2 }}>Step {s.stepNo}: {s.ruleName}</Typography>
            {s.skipped ? <Alert severity="info">Skipped: {s.skipped}</Alert> : s.preview && (
              <>
                <Typography variant="body2" color="text.secondary">Pool {peso(s.preview.poolBalance)}{s.preview.carriedIn ? ` (of which ${peso(s.preview.carriedIn)} from earlier steps)` : ''}, allocated {peso(s.preview.pool)}</Typography>
                <LinesTable lines={s.preview.lines} pool={s.preview.pool} />
              </>
            )}
          </div>
        ))}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>{submit.data ? 'Close' : 'Cancel'}</Button>
        {!submit.data && <Button disabled={preview.isPending} onClick={() => preview.mutate(undefined)}>Preview</Button>}
        {!submit.data && <Button variant="contained" disabled={!preview.data || submit.isPending} onClick={() => submit.mutate(undefined)}>Submit for approval</Button>}
      </DialogActions>
    </Dialog>
  )
}

function StatisticsView() {
  const { can } = useSession()
  const stats = useStatistics()
  const batches = useQuery({ queryKey: ['alloc-stat-batches'], queryFn: () => api<BatchView[]>('/api/v1/accounting/cost-allocation/statistic-figures') })
  const [creating, setCreating] = useState(false)
  const [figuresOf, setFiguresOf] = useState<StatisticView | null>(null)
  const [entering, setEntering] = useState<StatisticView | null>(null)
  const [batch, setBatch] = useState<BatchView | null>(null)
  return (
    <>
      <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center', gap: 1, mb: 2, flexWrap: 'wrap' }}>
        <Typography variant="body2" color="text.secondary">Statistics are what is counted or measured per office, such as headcount or floor area. Figures apply from their month until a later month's figures are approved. Many offices at once: upload a file under <RouterLink to="/imports">Imports</RouterLink> (Allocation statistics).</Typography>
        {can('acct:alloc:manage') && <Button variant="contained" onClick={() => setCreating(true)}>New statistic</Button>}
      </Stack>
      <ErrorAlert error={stats.error ?? batches.error} />
      <Table size="small" aria-label="Allocation statistics">
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Statistic</TableCell><TableCell>Measured in</TableCell><TableCell align="right">Offices with figures</TableCell><TableCell>Latest month</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(stats.data ?? []).map((s) => (
            <TableRow key={s.id} hover>
              <TableCell>{s.code}</TableCell><TableCell>{s.name}{s.description && <Typography variant="caption" color="text.secondary" component="div">{s.description}</Typography>}</TableCell>
              <TableCell>{s.unitLabel}</TableCell><TableCell align="right">{s.offices}</TableCell><TableCell>{monthLabel(s.latestMonth)}</TableCell>
              <TableCell><StatusChip status={s.status} /></TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                {s.status === 'APPROVED' && <Button size="small" onClick={() => setFiguresOf(s)}>Figures</Button>}
                {s.status === 'APPROVED' && can('acct:alloc:manage') && <Button size="small" onClick={() => setEntering(s)}>Enter figures</Button>}
              </TableCell>
            </TableRow>
          ))}
          {stats.data?.length === 0 && <TableRow><TableCell colSpan={7}><Typography variant="body2" color="text.secondary">No statistics yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      <Typography variant="subtitle2" sx={{ mt: 3, mb: 1 }}>Figures entered and uploaded</Typography>
      <Table size="small" aria-label="Statistic figures">
        <TableHead><TableRow><TableCell>Statistic</TableCell><TableCell>Month</TableCell><TableCell>From</TableCell><TableCell align="right">Offices</TableCell><TableCell>Prepared by</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(batches.data ?? []).map((b) => (
            <TableRow key={b.id} hover>
              <TableCell>{b.statisticName}</TableCell><TableCell>{monthLabel(b.periodMonth)}</TableCell><TableCell>{b.source === 'UPLOAD' ? 'Upload' : 'Entered on screen'}</TableCell>
              <TableCell align="right">{b.values.length}</TableCell><TableCell>{b.preparedBy}</TableCell><TableCell><StatusChip status={b.status} /></TableCell>
              <TableCell align="right"><Button size="small" onClick={() => setBatch(b)}>View</Button></TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {creating && <StatisticEditor onClose={() => setCreating(false)} />}
      {figuresOf && <FiguresDialog statistic={figuresOf} onClose={() => setFiguresOf(null)} />}
      {entering && <FiguresEditor statistic={entering} onClose={() => setEntering(null)} />}
      {batch && (
        <Dialog open onClose={() => setBatch(null)} fullWidth maxWidth="sm">
          <DialogTitle>{batch.statisticName} · {monthLabel(batch.periodMonth)}</DialogTitle>
          <DialogContent>
            <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center' }}><StatusChip status={batch.status} /><Typography variant="body2">{batch.note}</Typography></Stack>
            {batch.decisionReason && <Alert severity="info" sx={{ mb: 2 }}>{batch.decidedBy}: {batch.decisionReason}</Alert>}
            <FigureTable figures={batch.values} unitLabel={batch.unitLabel} />
          </DialogContent>
          <DialogActions><Button onClick={() => setBatch(null)}>Close</Button></DialogActions>
        </Dialog>
      )}
    </>
  )
}

function FigureTable({ figures, unitLabel, showMonth }: { figures: FigureView[]; unitLabel: string; showMonth?: boolean }) {
  return (
    <Table size="small" aria-label="Figures">
      <TableHead><TableRow><TableCell>Office</TableCell>{showMonth && <TableCell>Since</TableCell>}<TableCell align="right">Figure ({unitLabel})</TableCell></TableRow></TableHead>
      <TableBody>
        {figures.map((f) => <TableRow key={`${f.orgUnitId}-${f.periodMonth}`}><TableCell>{f.orgUnitName}</TableCell>{showMonth && <TableCell>{monthLabel(f.periodMonth)}</TableCell>}<TableCell align="right">{num(f.value)}</TableCell></TableRow>)}
        {figures.length === 0 && <TableRow><TableCell colSpan={3}><Typography variant="body2" color="text.secondary">No approved figures.</Typography></TableCell></TableRow>}
      </TableBody>
    </Table>
  )
}

function FiguresDialog({ statistic, onClose }: { statistic: StatisticView; onClose: () => void }) {
  const [asOf, setAsOf] = useState(today())
  const figures = useQuery({ queryKey: ['alloc-stat-figures', statistic.id, asOf],
    queryFn: () => api<FigureView[]>(`/api/v1/accounting/cost-allocation/statistics/${statistic.id}/figures?asOf=${asOf}`) })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{statistic.name}</DialogTitle>
      <DialogContent>
        <TextField type="date" label="In force on" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} sx={{ mt: 1, mb: 2 }} />
        <ErrorAlert error={figures.error} />
        <FigureTable figures={figures.data ?? []} unitLabel={statistic.unitLabel} showMonth />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

function StatisticEditor({ onClose }: { onClose: () => void }) {
  const [form, setForm] = useState({ code: '', name: '', unitLabel: '', description: '' })
  const save = useAction(() => api<StatisticView>('/api/v1/accounting/cost-allocation/statistics', { method: 'POST', body: { ...form, description: form.description || null } }),
    [['alloc-statistics'], ['tasks']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>New statistic</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Code" value={form.code} onChange={(e) => setForm({ ...form, code: e.target.value.toUpperCase() })} required slotProps={{ htmlInput: { maxLength: 30 } }} />
          <TextField label="Name" value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} required helperText="e.g. Headcount, Floor area, Number of transactions" slotProps={{ htmlInput: { maxLength: 200 } }} />
          <TextField label="Measured in" value={form.unitLabel} onChange={(e) => setForm({ ...form, unitLabel: e.target.value })} required helperText="e.g. persons, square metres, transactions" slotProps={{ htmlInput: { maxLength: 50 } }} />
          <TextField label="Description" value={form.description} onChange={(e) => setForm({ ...form, description: e.target.value })} multiline minRows={2} slotProps={{ htmlInput: { maxLength: 500 } }} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !form.code || !form.name.trim() || !form.unitLabel.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function FiguresEditor({ statistic, onClose }: { statistic: StatisticView; onClose: () => void }) {
  const date = today()
  const units = useQuery({ queryKey: ['org-units', date], queryFn: () => api<UnitNode[]>(`/api/v1/org/units?asOf=${date}`) })
  const [month, setMonth] = useState(date.slice(0, 7))
  const [note, setNote] = useState('')
  const [rows, setRows] = useState<{ orgUnitId: string; value: string }[]>([{ orgUnitId: '', value: '' }, { orgUnitId: '', value: '' }])
  const save = useAction(() => api<BatchView>(`/api/v1/accounting/cost-allocation/statistics/${statistic.id}/figures`, {
    method: 'POST', body: { periodMonth: `${month}-01`, note: note || null, values: rows.filter((r) => r.orgUnitId).map((r) => ({ orgUnitId: r.orgUnitId, value: r.value || null })) },
  }), [['alloc-stat-batches'], ['alloc-statistics'], ['tasks']])
  const setR = (i: number, p: Partial<{ orgUnitId: string; value: string }>) => setRows(rows.map((r, j) => (j === i ? { ...r, ...p } : r)))
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{statistic.name}: enter figures</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack direction="row" sx={{ gap: 2, mt: 1, mb: 2, flexWrap: 'wrap' }}>
          <TextField type="month" label="Month" value={month} onChange={(e) => setMonth(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Source of the figures" value={note} onChange={(e) => setNote(e.target.value)} sx={{ flex: 1, minWidth: 280 }} slotProps={{ htmlInput: { maxLength: 500 } }} />
        </Stack>
        <Table size="small" aria-label="Figures to enter">
          <TableHead><TableRow><TableCell>Office</TableCell><TableCell>Figure ({statistic.unitLabel})</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {rows.map((r, i) => (
              <TableRow key={i}>
                <TableCell sx={{ minWidth: 280 }}>
                  <PickField value={r.orgUnitId} onChange={(e) => setR(i, { orgUnitId: e.target.value })} slotProps={{ select: { SelectDisplayProps: { 'aria-label': `Office ${i + 1}` } as object } }}>
                    {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.name}</MenuItem>)}
                  </PickField>
                </TableCell>
                <TableCell sx={{ width: 200 }}><TextField value={r.value} onChange={(e) => setR(i, { value: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `Figure ${i + 1}` } }} /></TableCell>
                <TableCell><IconButton size="small" aria-label={`Remove office ${i + 1}`} onClick={() => setRows(rows.filter((_, j) => j !== i))}>×</IconButton></TableCell>
              </TableRow>
            ))}
          </TableBody>
          <TableFooter><TableRow><TableCell colSpan={3}><Button size="small" onClick={() => setRows([...rows, { orgUnitId: '', value: '' }])}>Add office</Button></TableCell></TableRow></TableFooter>
        </Table>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !rows.some((r) => r.orgUnitId)} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function ReportView() {
  const now = today()
  const rules = useRules()
  const fundName = useFunds()
  const codes = [...new Set((rules.data ?? []).map((r) => r.code))]
  const [from, setFrom] = useState(`${now.slice(0, 4)}-01-01`)
  const [to, setTo] = useState(now)
  const [rule, setRule] = useState('')
  const query = `from=${from}&to=${to}${rule ? `&rule=${encodeURIComponent(rule)}` : ''}`
  const report = useQuery({ queryKey: ['alloc-report', query], queryFn: () => api<Report>(`/api/v1/accounting/cost-allocation/report?${query}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <PickField label="Rule" value={rule} onChange={(e) => setRule(e.target.value)} sx={{ minWidth: 260 }}>
          <MenuItem value="">All rules</MenuItem>
          {codes.map((c) => <MenuItem key={c} value={c}>{c} · {(rules.data ?? []).find((r) => r.code === c)?.name}</MenuItem>)}
        </PickField>
        <Button variant="outlined" href={`/api/v1/accounting/cost-allocation/report/export?${query}&format=csv`}>Export CSV</Button>
        <Button variant="outlined" href={`/api/v1/accounting/cost-allocation/report/export?${query}&format=xlsx`}>Export Excel</Button>
      </Stack>
      <ErrorAlert error={report.error} />
      <Table size="small" aria-label="Allocation report">
        <TableHead><TableRow><TableCell>Rule</TableCell><TableCell>Period</TableCell><TableCell>Status</TableCell><TableCell>Office</TableCell><TableCell>Account</TableCell><TableCell>Fund</TableCell><TableCell>Basis</TableCell><TableCell align="right">Share</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
        <TableBody>
          {(report.data?.rows ?? []).map((r) => (
            <TableRow key={`${r.runId}-${r.lineNo}`}>
              <TableCell>{r.ruleName}{r.stepNo !== null && <Typography variant="caption" color="text.secondary" component="div">Step {r.stepNo}</Typography>}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(r.periodFrom)} to {formatDate(r.periodTo)}</TableCell>
              <TableCell>{r.status}{r.journalNo && <Typography variant="caption" color="text.secondary" component="div">{r.journalNo}</Typography>}</TableCell>
              <TableCell>{r.officeName}{r.dimensionName && <Typography variant="caption" color="text.secondary" component="div">Under {r.dimensionName}</Typography>}</TableCell>
              <TableCell>{r.account} {r.accountName}</TableCell>
              <TableCell>{fundName(r.fundCode)}</TableCell>
              <TableCell>{r.basis}: {num(r.basisValue)}{r.basisDetail && <Typography variant="caption" color="text.secondary" component="div">{r.basisDetail}</Typography>}</TableCell>
              <TableCell align="right">{num(r.sharePercent)}%</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{peso(r.amount)}</TableCell>
            </TableRow>
          ))}
          {report.data?.rows.length === 0 && <TableRow><TableCell colSpan={9}><Typography variant="body2" color="text.secondary">No allocations in the period.</Typography></TableCell></TableRow>}
        </TableBody>
        {report.data && <TableFooter><TableRow><TableCell colSpan={8}>Total allocated (runs not reversed)</TableCell><TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{peso(report.data.total)}</TableCell></TableRow></TableFooter>}
      </Table>
    </>
  )
}
