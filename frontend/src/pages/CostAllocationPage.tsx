import { Alert, Autocomplete, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, MenuItem, Stack, Tab, Table, TableBody, TableCell, TableFooter, TableHead, TableRow, Tabs, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { AccountNode, Ref, UnitNode } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

interface TargetView { lineNo: number; orgUnitId: string | null; orgUnitCode: string | null; orgUnitName: string | null; targetAccount: string; targetAccountName: string | null; ratio: number | null }

export interface RuleView {
  id: string; code: string; name: string; fundCode: string; sourceAccount: string; sourceAccountName: string | null; sourceUnitId: string | null
  sourceUnitCode: string | null; basis: string; basisAccount: string | null; basisLabel: string | null; status: string; replacement: boolean
  preparedBy: string | null; preparedAt: string; decidedBy: string | null; decidedAt: string | null; decisionReason: string | null; targets: TargetView[]
}

interface RunLine { lineNo: number; orgUnitId: string | null; orgUnitCode: string | null; targetAccount: string; basisValue: number; sharePercent: number; amount: number }

interface RunView {
  id: string; ruleId: string; ruleCode: string; ruleName: string; basis: string; periodFrom: string; periodTo: string; pool: number; status: string
  journalId: string | null; journalNo: string | null; preparedBy: string | null; preparedAt: string; decidedBy: string | null; decisionReason: string | null; lines: RunLine[]
}

interface Preview { pool: number; lines: RunLine[] }

export const BASIS: Record<string, string> = { RATIO: 'Standard ratio', VARIABLE: 'Variable figures', CRITERIA: 'User-defined criterion' }

const STATUS: Record<string, { label: string; color: 'default' | 'success' | 'warning' | 'error' }> = {
  PENDING: { label: 'Waiting for approval', color: 'warning' },
  APPROVED: { label: 'Approved', color: 'success' },
  POSTED: { label: 'Posted', color: 'success' },
  REJECTED: { label: 'Rejected', color: 'error' },
  SUPERSEDED: { label: 'Superseded', color: 'default' },
  RETIRED: { label: 'Retired', color: 'default' },
}

function StatusChip({ status }: { status: string }) {
  const s = STATUS[status] ?? { label: status.toLowerCase(), color: 'default' as const }
  return <Chip size="small" color={s.color} label={s.label} />
}

/** What a rule's basis means for a target, e.g. "40%" or "by Headcount". */
export function basisText(rule: Pick<RuleView, 'basis' | 'basisAccount' | 'basisLabel'>): string {
  if (rule.basis === 'RATIO') return 'Fixed shares'
  if (rule.basis === 'VARIABLE') return `By ${rule.basisLabel ?? 'figures entered per run'}`
  return `By each target's balance of ${rule.basisAccount}`
}

/** Sum of the ratio shares being typed, in hundredths of a percent so 33.33 + 33.33 + 33.34 is exactly 100. */
export function ratioTotal(ratios: string[]): number {
  return ratios.reduce((s, r) => {
    const m = /^\s*(\d+)(?:\.(\d{0,4}))?\s*$/.exec(r)
    return m ? s + Number(m[1]) * 10000 + Number((m[2] ?? '').padEnd(4, '0')) : s
  }, 0) / 10000
}

/** Cost allocation by standard ratio, variable figures or a user-defined criterion (TOR 1.15, 2.1.15). */
export function CostAllocationPage() {
  const [params, setParams] = useSearchParams()
  const tab = params.get('tab') === 'runs' ? 'runs' : 'rules'
  return (
    <>
      <PageHeader title="Cost allocation"
        subtitle="Rules spread a cost pool (an account at an office, in a fund) over other offices and accounts, by fixed shares, by figures entered for each run (such as headcount), or by each office's balance of a criterion account. Rules and runs are approved by someone other than the preparer; an approved run posts its journal." />
      <Tabs value={tab} onChange={(_, v) => setParams(v === 'rules' ? {} : { tab: v })} sx={{ mb: 2 }}>
        <Tab value="rules" label="Rules" />
        <Tab value="runs" label="Allocation runs" />
      </Tabs>
      {tab === 'rules' ? <RulesView /> : <RunsView />}
    </>
  )
}

function useRules() {
  return useQuery({ queryKey: ['alloc-rules'], queryFn: () => api<RuleView[]>('/api/v1/accounting/cost-allocation/rules') })
}

function RulesView() {
  const { can } = useSession()
  const rules = useRules()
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
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Name</TableCell><TableCell>Cost pool</TableCell><TableCell>Basis</TableCell><TableCell>Targets</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(rules.data ?? []).map((r) => (
            <TableRow key={r.id} hover>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{r.code}</TableCell>
              <TableCell>{r.name}</TableCell>
              <TableCell><span style={{ fontFamily: 'monospace' }}>{r.sourceAccount}</span> {r.sourceAccountName} · {r.sourceUnitCode} · {r.fundCode}</TableCell>
              <TableCell>{BASIS[r.basis] ?? r.basis}<Typography variant="caption" color="text.secondary" component="div">{basisText(r)}</Typography></TableCell>
              <TableCell>{r.targets.map((t) => t.orgUnitCode).join(', ')}</TableCell>
              <TableCell><StatusChip status={r.status} />{r.replacement && <Chip size="small" label="Replacement" sx={{ ml: 1 }} />}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                <Button size="small" onClick={() => setOpen(r)}>View</Button>
                {can('acct:alloc:manage') && r.status === 'APPROVED' && <Button size="small" onClick={() => setEditing(r)}>Replace</Button>}
              </TableCell>
            </TableRow>
          ))}
          {rules.data?.length === 0 && <TableRow><TableCell colSpan={7}><Typography variant="body2" color="text.secondary">No allocation rules yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      {editing && <RuleEditor rule={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
      {open && <RuleDialog rule={open} onClose={() => setOpen(null)} />}
    </>
  )
}

function RuleDialog({ rule, onClose }: { rule: RuleView; onClose: () => void }) {
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{rule.code} · {rule.name}</DialogTitle>
      <DialogContent>
        <Stack direction="row" sx={{ gap: 4, flexWrap: 'wrap', mb: 2 }}>
          <Typography variant="body2"><b>Cost pool</b><br />{rule.sourceAccount} {rule.sourceAccountName} · {rule.sourceUnitCode} · {rule.fundCode}</Typography>
          <Typography variant="body2"><b>Basis</b><br />{BASIS[rule.basis]}: {basisText(rule)}</Typography>
          <Typography variant="body2"><b>Status</b><br /><StatusChip status={rule.status} /></Typography>
          <Typography variant="body2"><b>Proposed by</b><br />{rule.preparedBy} · {formatDate(rule.preparedAt.slice(0, 10))}</Typography>
          {rule.decidedBy && <Typography variant="body2"><b>Decided by</b><br />{rule.decidedBy}{rule.decisionReason ? ` · ${rule.decisionReason}` : ''}</Typography>}
        </Stack>
        <Table size="small" aria-label="Allocation targets">
          <TableHead><TableRow><TableCell>#</TableCell><TableCell>Office</TableCell><TableCell>Charged to account</TableCell>{rule.basis === 'RATIO' && <TableCell align="right">Share</TableCell>}</TableRow></TableHead>
          <TableBody>
            {rule.targets.map((t) => (
              <TableRow key={t.lineNo}>
                <TableCell>{t.lineNo}</TableCell><TableCell>{t.orgUnitCode} {t.orgUnitName}</TableCell>
                <TableCell><span style={{ fontFamily: 'monospace' }}>{t.targetAccount}</span> {t.targetAccountName}</TableCell>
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

interface TargetDraft { orgUnitId: string; targetAccount: string; ratio: string }

function RuleEditor({ rule, onClose }: { rule: RuleView | null; onClose: () => void }) {
  const date = today()
  const accounts = useQuery({ queryKey: ['accounts', date], queryFn: () => api<AccountNode[]>(`/api/v1/accounting/accounts?asOf=${date}`) })
  const units = useQuery({ queryKey: ['org-units', date], queryFn: () => api<UnitNode[]>(`/api/v1/org/units?asOf=${date}`) })
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const postable = (accounts.data ?? []).filter((a) => a.postable && a.active)
  const [form, setForm] = useState({
    code: rule?.code ?? '', name: rule?.name ?? '', fundCode: rule?.fundCode ?? '', sourceAccount: rule?.sourceAccount ?? '', sourceUnitId: rule?.sourceUnitId ?? '',
    basis: rule?.basis ?? 'RATIO', basisAccount: rule?.basisAccount ?? '', basisLabel: rule?.basisLabel ?? '',
  })
  const [targets, setTargets] = useState<TargetDraft[]>(rule
    ? rule.targets.map((t) => ({ orgUnitId: t.orgUnitId ?? '', targetAccount: t.targetAccount, ratio: t.ratio === null ? '' : String(t.ratio) }))
    : [{ orgUnitId: '', targetAccount: '', ratio: '' }, { orgUnitId: '', targetAccount: '', ratio: '' }])
  const save = useAction(() => api<RuleView>('/api/v1/accounting/cost-allocation/rules', {
    method: 'POST',
    body: {
      ...form, basisAccount: form.basis === 'CRITERIA' ? form.basisAccount : null, basisLabel: form.basis === 'VARIABLE' ? form.basisLabel : null,
      targets: targets.map((t) => ({ orgUnitId: t.orgUnitId || null, targetAccount: t.targetAccount, ratio: form.basis === 'RATIO' ? t.ratio || null : null })),
    },
  }), [['alloc-rules'], ['tasks']])
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  const setT = (i: number, p: Partial<TargetDraft>) => setTargets(targets.map((t, j) => (j === i ? { ...t, ...p } : t)))
  const total = ratioTotal(targets.map((t) => t.ratio))
  const accountPicker = (value: string, onChange: (code: string) => void, label: string) => (
    <Autocomplete size="small" options={postable} value={postable.find((a) => a.code === value) ?? null}
      getOptionLabel={(a) => `${a.code} ${a.name}`} isOptionEqualToValue={(a, b) => a.code === b.code}
      onChange={(_, a) => onChange(a?.code ?? '')} renderInput={(p) => <TextField {...p} label={label} sx={{ width: '100%' }} />} sx={{ width: 320, maxWidth: '100%' }} />
  )
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{rule ? `Replace allocation rule ${rule.code}` : 'New allocation rule'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack direction="row" sx={{ gap: 2, mt: 1, mb: 2, flexWrap: 'wrap' }}>
          <TextField label="Code" value={form.code} onChange={(e) => setForm({ ...form, code: e.target.value.toUpperCase() })} disabled={!!rule} required slotProps={{ htmlInput: { maxLength: 30 } }} />
          <TextField label="Name" value={form.name} onChange={set('name')} required sx={{ flex: 1, minWidth: 280 }} slotProps={{ htmlInput: { maxLength: 200 } }} />
          <TextField select label="Fund" value={form.fundCode} onChange={set('fundCode')} required>
            {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
          </TextField>
        </Stack>
        <Typography variant="subtitle2" sx={{ mb: 1 }}>Cost pool</Typography>
        <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
          {accountPicker(form.sourceAccount, (code) => setForm({ ...form, sourceAccount: code }), 'Pool account')}
          <TextField select label="Office holding the pool" value={form.sourceUnitId} onChange={set('sourceUnitId')} sx={{ minWidth: 260 }}>
            {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
          </TextField>
        </Stack>
        <Typography variant="subtitle2" sx={{ mb: 1 }}>Basis</Typography>
        <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
          <TextField select label="Allocate by" value={form.basis} onChange={set('basis')} sx={{ minWidth: 240 }}>
            {Object.entries(BASIS).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
          </TextField>
          {form.basis === 'VARIABLE' && <TextField label="What the figures are" value={form.basisLabel} onChange={set('basisLabel')} helperText="e.g. Headcount, Floor area (sq m)" slotProps={{ htmlInput: { maxLength: 100 } }} />}
          {form.basis === 'CRITERIA' && accountPicker(form.basisAccount, (code) => setForm({ ...form, basisAccount: code }), 'Criterion account')}
        </Stack>
        {form.basis === 'CRITERIA' && <Alert severity="info" sx={{ mb: 2 }}>Each office's share is its balance of the criterion account over the period of the run (for example its salaries).</Alert>}
        {form.basis === 'VARIABLE' && <Alert severity="info" sx={{ mb: 2 }}>The figures are entered for each run, so the shares can change from period to period.</Alert>}
        <Table size="small" aria-label="Targets">
          <TableHead><TableRow><TableCell>#</TableCell><TableCell>Office</TableCell><TableCell>Charged to account</TableCell>{form.basis === 'RATIO' && <TableCell>Share (%)</TableCell>}<TableCell /></TableRow></TableHead>
          <TableBody>
            {targets.map((t, i) => (
              <TableRow key={i}>
                <TableCell>{i + 1}</TableCell>
                <TableCell sx={{ minWidth: 240 }}>
                  <TextField select value={t.orgUnitId} onChange={(e) => setT(i, { orgUnitId: e.target.value })}
                    slotProps={{ select: { SelectDisplayProps: { 'aria-label': `Office of target ${i + 1}` } as object } }}>
                    {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
                  </TextField>
                </TableCell>
                <TableCell sx={{ minWidth: 280 }}>{accountPicker(t.targetAccount, (code) => setT(i, { targetAccount: code }), 'Account')}</TableCell>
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
              <TableCell colSpan={3}><Button size="small" onClick={() => setTargets([...targets, { orgUnitId: '', targetAccount: '', ratio: '' }])}>Add target</Button></TableCell>
              {form.basis === 'RATIO' && <TableCell>{total}% {total === 100 ? <Chip size="small" color="success" label="100%" /> : <Chip size="small" color="warning" label="Must be 100%" />}</TableCell>}
              <TableCell />
            </TableRow>
          </TableFooter>
        </Table>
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
  const [creating, setCreating] = useState(false)
  const [open, setOpen] = useState<RunView | null>(null)
  return (
    <>
      {can('acct:alloc:manage') && (
        <Stack direction="row" sx={{ justifyContent: 'flex-end', mb: 2 }}>
          <Button variant="contained" onClick={() => setCreating(true)}>New allocation run</Button>
        </Stack>
      )}
      <ErrorAlert error={runs.error} />
      <Table size="small" aria-label="Allocation runs">
        <TableHead><TableRow><TableCell>Rule</TableCell><TableCell>Period</TableCell><TableCell align="right">Pool allocated</TableCell><TableCell>Status</TableCell><TableCell>Journal</TableCell><TableCell>Prepared by</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(runs.data ?? []).map((r) => (
            <TableRow key={r.id} hover>
              <TableCell>{r.ruleCode} · {r.ruleName}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(r.periodFrom)} to {formatDate(r.periodTo)}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{peso(r.pool)}</TableCell>
              <TableCell><StatusChip status={r.status} /></TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{r.journalNo ?? ''}</TableCell>
              <TableCell>{r.preparedBy}</TableCell>
              <TableCell align="right"><Button size="small" onClick={() => setOpen(r)}>View</Button></TableCell>
            </TableRow>
          ))}
          {runs.data?.length === 0 && <TableRow><TableCell colSpan={7}><Typography variant="body2" color="text.secondary">No allocation runs yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <RunEditor onClose={() => setCreating(false)} />}
      {open && (
        <Dialog open onClose={() => setOpen(null)} fullWidth maxWidth="md">
          <DialogTitle>{open.ruleCode} · {formatDate(open.periodFrom)} to {formatDate(open.periodTo)}</DialogTitle>
          <DialogContent>
            <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center' }}>
              <StatusChip status={open.status} />
              <Typography variant="body2">{BASIS[open.basis]} · pool {peso(open.pool)}{open.journalNo ? ` · journal ${open.journalNo}` : ''}</Typography>
            </Stack>
            {open.decisionReason && <Alert severity="info" sx={{ mb: 2 }}>{open.decidedBy}: {open.decisionReason}</Alert>}
            <LinesTable lines={open.lines} pool={open.pool} />
          </DialogContent>
          <DialogActions><Button onClick={() => setOpen(null)}>Close</Button></DialogActions>
        </Dialog>
      )}
    </>
  )
}

function LinesTable({ lines, pool, basisLabel }: { lines: RunLine[]; pool: number; basisLabel?: string }) {
  return (
    <Table size="small" aria-label="Allocation">
      <TableHead><TableRow><TableCell>Office</TableCell><TableCell>Charged to account</TableCell><TableCell align="right">{basisLabel ?? 'Basis'}</TableCell><TableCell align="right">Share</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
      <TableBody>
        {lines.map((l) => (
          <TableRow key={l.lineNo}>
            <TableCell>{l.orgUnitCode}</TableCell><TableCell><span style={{ fontFamily: 'monospace' }}>{l.targetAccount}</span></TableCell>
            <TableCell align="right">{new Intl.NumberFormat('en-PH', { maximumFractionDigits: 4 }).format(l.basisValue)}</TableCell>
            <TableCell align="right">{new Intl.NumberFormat('en-PH', { maximumFractionDigits: 4 }).format(l.sharePercent)}%</TableCell>
            <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{peso(l.amount)}</TableCell>
          </TableRow>
        ))}
      </TableBody>
      <TableFooter><TableRow><TableCell colSpan={4}>Total allocated</TableCell><TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{peso(pool)}</TableCell></TableRow></TableFooter>
    </Table>
  )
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
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>New allocation run</DialogTitle>
      <DialogContent>
        <ErrorAlert error={preview.error ?? submit.error} />
        <Stack direction="row" sx={{ gap: 2, mt: 1, mb: 2, flexWrap: 'wrap' }}>
          <TextField select label="Rule" value={ruleId} onChange={(e) => { setRuleId(e.target.value); preview.reset() }} sx={{ minWidth: 320 }}>
            {approved.map((r) => <MenuItem key={r.id} value={r.id}>{r.code} · {r.name}</MenuItem>)}
          </TextField>
          <TextField type="date" label="From" value={from} onChange={(e) => { setFrom(e.target.value); preview.reset() }} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="date" label="To" value={to} onChange={(e) => { setTo(e.target.value); preview.reset() }} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
        {rule && <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>Allocates the net debit of {rule.sourceAccount} {rule.sourceAccountName} at {rule.sourceUnitCode} ({rule.fundCode}) for the period. {BASIS[rule.basis]}: {basisText(rule)}.</Typography>}
        {rule?.basis === 'VARIABLE' && (
          <Table size="small" aria-label="Figures" sx={{ mb: 2 }}>
            <TableHead><TableRow><TableCell>Office</TableCell><TableCell>{rule.basisLabel}</TableCell></TableRow></TableHead>
            <TableBody>
              {rule.targets.map((t) => (
                <TableRow key={t.lineNo}>
                  <TableCell>{t.orgUnitCode} {t.orgUnitName}</TableCell>
                  <TableCell sx={{ width: 200 }}>
                    <TextField value={figures[t.lineNo] ?? ''} onChange={(e) => { setFigures({ ...figures, [t.lineNo]: e.target.value }); preview.reset() }}
                      slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `${rule.basisLabel} of ${t.orgUnitCode}` } }} />
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
        {preview.data && <LinesTable lines={preview.data.lines} pool={preview.data.pool} basisLabel={rule?.basis === 'RATIO' ? 'Share (%)' : rule?.basisLabel ?? (rule ? `Balance of ${rule.basisAccount}` : undefined)} />}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button disabled={!rule || preview.isPending} onClick={() => preview.mutate(undefined)}>Preview</Button>
        <Button variant="contained" disabled={!preview.data || submit.isPending} onClick={() => submit.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}
