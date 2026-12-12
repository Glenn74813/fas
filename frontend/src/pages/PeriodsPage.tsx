import { Alert, Button, Link, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Tab, Table, TableBody, TableCell, TableHead, TableRow, Tabs, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link as RouterLink } from 'react-router'
import { api } from '../api/client'
import type { AdjustedTrialBalance, ClosingChecklist, ClosingChecklistItem, ClosingHistoryEvent, ClosingModule, FiscalYear, Period, PeriodStatus, Ref } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, formatDateTime, useAction } from '../app/components'
import { PickField } from '../app/PickField'
import { ExportMenu } from '../app/ExportMenu'
import { ledgerLink } from '../app/Drilldown'
import { YearEndItems } from './YearEndItems'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

const LABEL: Record<PeriodStatus, string> = { FUTURE: 'Future', OPEN: 'Open', SOFT_CLOSED: 'Soft-closed', HARD_CLOSED: 'Hard-closed' }
const COLOR: Record<PeriodStatus, 'default' | 'success' | 'warning' | 'error'> = { FUTURE: 'default', OPEN: 'success', SOFT_CLOSED: 'warning', HARD_CLOSED: 'error' }

/** The moves a period manager can make from each status (reopening a hard close goes through approval). */
export function nextMoves(status: PeriodStatus): { to: PeriodStatus | 'REOPEN'; label: string }[] {
  switch (status) {
    case 'FUTURE': return [{ to: 'OPEN', label: 'Open' }]
    case 'OPEN': return [{ to: 'SOFT_CLOSED', label: 'Soft-close' }]
    case 'SOFT_CLOSED': return [{ to: 'OPEN', label: 'Reopen' }, { to: 'HARD_CLOSED', label: 'Hard-close' }]
    case 'HARD_CLOSED': return [{ to: 'REOPEN', label: 'Request reopening' }]
  }
}

/** How far a fiscal year is in its closing (TOR 5.1, 5.3). */
export function stageLabel(stage: FiscalYear['stage']): string {
  switch (stage) {
    case 'HARD_CLOSED': return 'Hard-closed'
    case 'CLOSING_ENTRIES_POSTED': return 'Closing entries posted; awaiting hard close'
    default: return 'Open'
  }
}

/** The failed items of a checklist that stop the close until each has an override reason (TOR 5.2). */
export function unmetItems(items: ClosingChecklistItem[]): ClosingChecklistItem[] {
  return items.filter((i) => i.required && i.status === 'FAIL')
}

const CHECK_LABEL: Record<ClosingChecklistItem['status'], string> = { PASS: 'Met', FAIL: 'Not met', NOT_APPLICABLE: 'Not applicable' }
const CHECK_COLOR: Record<ClosingChecklistItem['status'], 'success' | 'error' | 'default'> = { PASS: 'success', FAIL: 'error', NOT_APPLICABLE: 'default' }

export function PeriodsPage() {
  const [tab, setTab] = useState<'periods' | 'worksheet' | 'history'>('periods')
  const years = useQuery({ queryKey: ['fiscal-years'], queryFn: () => api<FiscalYear[]>('/api/v1/accounting/fiscal-years') })
  return (
    <>
      <PageHeader title="Fiscal years and periods"
        subtitle="Twelve monthly periods plus the approved adjustment periods. Closing a period runs its closing checklist; a soft close stops subledger posting (or only one module's), a hard close stops all posting and needs an approved request to reopen."
        actions={<ExportMenu title="Fiscal years and periods" />} />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }}>
        <Tab value="periods" label="Periods" />
        <Tab value="worksheet" label="Year-end worksheet" />
        <Tab value="history" label="Close and reopen history" />
      </Tabs>
      <ErrorAlert error={years.error} />
      {tab === 'periods' && <PeriodsTab years={years.data ?? []} />}
      {tab === 'worksheet' && <WorksheetTab years={years.data ?? []} />}
      {tab === 'history' && <HistoryTab years={years.data ?? []} />}
    </>
  )
}

function PeriodsTab({ years }: { years: FiscalYear[] }) {
  const { can } = useSession()
  const [creating, setCreating] = useState(false)
  const [action, setAction] = useState<{ period: Period; to: PeriodStatus | 'REOPEN'; label: string } | null>(null)
  const [modules, setModules] = useState<Period | null>(null)
  const [purpose, setPurpose] = useState<Period | null>(null)
  const [closingYear, setClosingYear] = useState<number | null>(null)
  const [addingTo, setAddingTo] = useState<number | null>(null)
  const closeYear = useAction((reason: string) => api(`/api/v1/accounting/fiscal-years/${closingYear}/year-end-requests`, { method: 'POST', body: { reason } }),
    [['fiscal-years']])
  const addPeriods = useAction((reason: string) => api(`/api/v1/accounting/fiscal-years/${addingTo}/adjustment-periods`, { method: 'POST', body: { reason } }),
    [['fiscal-years']])
  const simple = useAction((reason: string) => action!.to === 'REOPEN'
    ? api(`/api/v1/accounting/periods/${action!.period.id}/reopen-requests`, { method: 'POST', body: { reason } })
    : api(`/api/v1/accounting/periods/${action!.period.id}/close`, { method: 'POST', body: { status: action!.to, reason } }),
  [['fiscal-years']])
  const manage = can('acct:period:manage')
  const closing = action && (action.to === 'SOFT_CLOSED' || action.to === 'HARD_CLOSED')
  return (
    <>
      {manage && <Button variant="contained" sx={{ mb: 2 }} onClick={() => setCreating(true)}>New fiscal year</Button>}
      {years.filter((y) => y.stage !== 'HARD_CLOSED').length > 1 && (
        <Alert severity="info" sx={{ mb: 2 }}>More than one fiscal year is open: post to the new year while the earlier one waits for its adjustments and hard close.</Alert>
      )}
      {years.map((y) => (
        <Stack key={y.id} sx={{ mb: 3 }}>
          <Stack direction="row" sx={{ alignItems: 'center', gap: 2, flexWrap: 'wrap' }}>
            <Typography variant="h6" component="h3">FY {y.yearNo} <Typography component="span" variant="body2" color="text.secondary">({formatDate(y.startDate)} – {formatDate(y.endDate)})</Typography></Typography>
            <Chip size="small" color={y.stage === 'HARD_CLOSED' ? 'error' : y.stage === 'CLOSING_ENTRIES_POSTED' ? 'warning' : 'success'} label={stageLabel(y.stage)} />
            {y.closedAt && <Typography variant="body2" color="text.secondary">closing entries {formatDate(y.closedAt)}</Typography>}
            {manage && !y.closedAt && <Button size="small" onClick={() => setClosingYear(y.yearNo)}>Year-end closing…</Button>}
            {manage && y.stage !== 'HARD_CLOSED' && <Button size="small" onClick={() => setAddingTo(y.yearNo)}>Add adjustment periods…</Button>}
          </Stack>
          <Table size="small" aria-label={`Periods of FY ${y.yearNo}`}>
            <TableHead><TableRow><TableCell>#</TableCell><TableCell>Period</TableCell><TableCell>Purpose or closed modules</TableCell><TableCell>Dates</TableCell><TableCell>Status</TableCell><TableCell align="right" /></TableRow></TableHead>
            <TableBody>
              {y.periods.map((p) => (
                <TableRow key={p.id}>
                  <TableCell>{p.periodNo}</TableCell>
                  <TableCell>{p.name}</TableCell>
                  <TableCell>
                    {p.purpose && <Typography variant="body2">{p.purpose}</Typography>}
                    {(p.closedModules ?? []).map((m) => <Chip key={m} size="small" variant="outlined" sx={{ mr: 0.5, mb: 0.5 }} label={`${m}: closed`} />)}
                  </TableCell>
                  <TableCell>{formatDate(p.startDate)} – {formatDate(p.endDate)}</TableCell>
                  <TableCell>
                    <Chip size="small" color={COLOR[p.status]} label={LABEL[p.status]} />
                    {p.reopenPending && <Chip size="small" sx={{ ml: 1 }} variant="outlined" label="Reopening requested" />}
                  </TableCell>
                  <TableCell align="right">
                    {manage && !p.reopenPending && nextMoves(p.status).map((m) => (
                      <Button key={m.label} size="small" onClick={() => setAction({ period: p, ...m })}>{m.label}</Button>
                    ))}
                    {manage && p.kind === 'REGULAR' && p.status === 'OPEN' && <Button size="small" onClick={() => setModules(p)}>Modules…</Button>}
                    {manage && p.kind === 'ADJUSTMENT' && p.status !== 'HARD_CLOSED' && <Button size="small" onClick={() => setPurpose(p)}>Purpose…</Button>}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </Stack>
      ))}
      {years.length === 0 && <Typography>No fiscal years yet.</Typography>}
      {creating && <NewYearDialog onClose={() => setCreating(false)} />}
      {closingYear && (
        <ReasonDialog open title={`Close fiscal year ${closingYear}`} confirmLabel="Submit for approval" danger busy={closeYear.isPending} error={closeYear.error}
          description="Needs every monthly period hard-closed and an adjustment period open. On approval, income and expense are closed into the approved equity account. Late and COA audit adjustments can still post to adjustment periods that are not hard-closed; each is closed again automatically."
          onConfirm={(r) => closeYear.mutate(r, { onSuccess: () => setClosingYear(null) })} onClose={() => { closeYear.reset(); setClosingYear(null) }} />
      )}
      {addingTo && (
        <ReasonDialog open title={`Add adjustment periods to FY ${addingTo}`} confirmLabel="Add" busy={addPeriods.isPending} error={addPeriods.error}
          description="Adds adjustment periods up to the number now approved in the setting on adjustment periods (System settings). Have a larger number approved first."
          onConfirm={(r) => addPeriods.mutate(r, { onSuccess: () => setAddingTo(null) })} onClose={() => { addPeriods.reset(); setAddingTo(null) }} />
      )}
      {action && closing && <ChecklistDialog period={action.period} target={action.to as PeriodStatus} label={action.label} onClose={() => setAction(null)} />}
      {action && !closing && (
        <ReasonDialog open title={`${action.label}: ${action.period.name}`} confirmLabel={action.label}
          busy={simple.isPending} error={simple.error}
          description={action.to === 'REOPEN' ? 'The Controller (or whoever the workflow names) must approve before the period reopens.' : undefined}
          onConfirm={(reason) => simple.mutate(reason, { onSuccess: () => setAction(null) })}
          onClose={() => { simple.reset(); setAction(null) }} />
      )}
      {modules && <ModulesDialog period={modules} onClose={() => setModules(null)} />}
      {purpose && <PurposeDialog period={purpose} onClose={() => setPurpose(null)} />}
      <YearEndItems />
    </>
  )
}

/** The closing checklist shown before a soft or hard close, with an override reason for each item not met (TOR 5.2). */
function ChecklistDialog({ period, target, label, onClose }: { period: Period; target: PeriodStatus; label: string; onClose: () => void }) {
  const list = useQuery({ queryKey: ['period-checklist', period.id, target],
    queryFn: () => api<ClosingChecklist>(`/api/v1/accounting/periods/${period.id}/checklist?status=${target}`) })
  const [reason, setReason] = useState('')
  const [overrides, setOverrides] = useState<Record<string, string>>({})
  const close = useAction(() => api(`/api/v1/accounting/periods/${period.id}/close`, { method: 'POST', body: { status: target, reason, overrides } }),
    [['fiscal-years'], ['closing-history']])
  const unmet = unmetItems(list.data?.items ?? [])
  const missing = unmet.filter((i) => !(overrides[i.code] ?? '').trim())
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{label}: {period.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={list.error ?? close.error} />
        <Typography variant="body2" sx={{ mb: 1 }}>
          {target === 'HARD_CLOSED' ? 'After a hard close nobody can post to this period; reopening needs an approved request.'
            : 'After a soft close only manual adjustments approved by someone allowed to post to a soft-closed period go in.'}
        </Typography>
        <Table size="small" aria-label="Closing checklist">
          <TableHead><TableRow><TableCell>Check</TableCell><TableCell>Result</TableCell><TableCell>Found</TableCell></TableRow></TableHead>
          <TableBody>
            {(list.data?.items ?? []).map((i) => (
              <TableRow key={i.code}>
                <TableCell>{i.name}{!i.required && <Typography variant="caption" color="text.secondary" component="div">For information at this close</Typography>}</TableCell>
                <TableCell><Chip size="small" color={CHECK_COLOR[i.status]} label={CHECK_LABEL[i.status]} /></TableCell>
                <TableCell>
                  <Typography variant="body2">{i.detail ?? ''}</Typography>
                  {i.required && i.status === 'FAIL' && i.overridable && list.data?.canOverride && (
                    <TextField size="small" fullWidth sx={{ mt: 1 }} label="Close anyway because…" value={overrides[i.code] ?? ''}
                      onChange={(e) => setOverrides({ ...overrides, [i.code]: e.target.value })} slotProps={{ htmlInput: { maxLength: 1000 } }} />
                  )}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
        {unmet.length > 0 && !list.data?.canOverride && (
          <Alert severity="warning" sx={{ mt: 2 }}>Some items are not met. Resolve them, or ask someone allowed to override the closing checklist.</Alert>
        )}
        <TextField sx={{ mt: 2 }} fullWidth multiline minRows={2} label="Reason" required value={reason} onChange={(e) => setReason(e.target.value)}
          slotProps={{ htmlInput: { maxLength: 1000 } }} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" color={target === 'HARD_CLOSED' ? 'error' : 'primary'}
          disabled={close.isPending || !list.data || !reason.trim() || missing.length > 0}
          onClick={() => close.mutate(undefined, { onSuccess: onClose })}>{label}</Button>
      </DialogActions>
    </Dialog>
  )
}

/** Soft close by module: one subledger closed for the month while the ledger stays open (TOR 5.2). */
function ModulesDialog({ period, onClose }: { period: Period; onClose: () => void }) {
  const options = useQuery({ queryKey: ['closing-modules'], queryFn: () => api<ClosingModule[]>('/api/v1/accounting/closing/modules') })
  const [module, setModule] = useState('')
  const [reason, setReason] = useState('')
  const closed = new Set(period.closedModules ?? [])
  const run = useAction((v: { code: string; reopen: boolean }) => v.reopen
    ? api(`/api/v1/accounting/periods/${period.id}/module-closes/${v.code}/reopen`, { method: 'POST', body: { reason } })
    : api(`/api/v1/accounting/periods/${period.id}/module-closes`, { method: 'POST', body: { module: v.code, reason } }), [['fiscal-years']])
  const done = { onSuccess: onClose }
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Modules closed for {period.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={run.error} />
        <Typography variant="body2" sx={{ mb: 2 }}>A closed module can no longer post its documents to this month; general-ledger adjustments still can.</Typography>
        {(options.data ?? []).filter((m) => closed.has(m.name)).map((m) => (
          <Stack key={m.code} direction="row" sx={{ alignItems: 'center', gap: 1, mb: 1 }}>
            <Typography sx={{ flexGrow: 1 }}>{m.name}</Typography>
            <Button size="small" disabled={!reason.trim() || run.isPending} onClick={() => run.mutate({ code: m.code, reopen: true }, done)}>Reopen</Button>
          </Stack>
        ))}
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField label="Module to close" value={module} onChange={(e) => setModule(e.target.value)}>
            {(options.data ?? []).filter((m) => !closed.has(m.name)).map((m) => <MenuItem key={m.code} value={m.code}>{m.name}</MenuItem>)}
          </PickField>
          <TextField label="Reason" required multiline minRows={2} value={reason} onChange={(e) => setReason(e.target.value)} slotProps={{ htmlInput: { maxLength: 1000 } }} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!module || !reason.trim() || run.isPending} onClick={() => run.mutate({ code: module, reopen: false }, done)}>Close module</Button>
      </DialogActions>
    </Dialog>
  )
}

function PurposeDialog({ period, onClose }: { period: Period; onClose: () => void }) {
  const [purpose, setPurpose] = useState(period.purpose ?? '')
  const [reason, setReason] = useState('')
  const save = useAction(() => api(`/api/v1/accounting/periods/${period.id}/purpose`, { method: 'PUT', body: { purpose, reason } }), [['fiscal-years']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Purpose of {period.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Purpose" value={purpose} onChange={(e) => setPurpose(e.target.value)} helperText="e.g. COA audit adjustments after the Annual Audit Report"
            slotProps={{ htmlInput: { maxLength: 200 } }} />
          <TextField label="Reason" required value={reason} onChange={(e) => setReason(e.target.value)} slotProps={{ htmlInput: { maxLength: 1000 } }} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!reason.trim() || save.isPending} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button>
      </DialogActions>
    </Dialog>
  )
}

function YearPick({ years, value, onChange }: { years: FiscalYear[]; value: string; onChange: (v: string) => void }) {
  return (
    <PickField label="Fiscal year" value={value} onChange={(e) => onChange(e.target.value)} sx={{ minWidth: 160 }}>
      {years.map((y) => <MenuItem key={y.id} value={String(y.yearNo)}>FY {y.yearNo}</MenuItem>)}
    </PickField>
  )
}

/** The year before and after its adjustment periods, the closing entries and the balances carried forward (TOR 5.1). */
function WorksheetTab({ years }: { years: FiscalYear[] }) {
  const [year, setYear] = useState('')
  const [fund, setFund] = useState('')
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const shown = year || String(years.find((y) => y.stage !== 'HARD_CLOSED' && y.closedAt)?.yearNo ?? years[0]?.yearNo ?? '')
  const q = fund ? `?fund=${fund}` : ''
  const sheet = useQuery({ queryKey: ['adjusted-tb', shown, fund], enabled: !!shown,
    queryFn: () => api<AdjustedTrialBalance>(`/api/v1/accounting/fiscal-years/${shown}/adjusted-trial-balance${q}`) })
  const w = sheet.data
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
        <YearPick years={years} value={shown} onChange={setYear} />
        <PickField label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 200 }}>
          <MenuItem value="">All funds</MenuItem>
          {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
        </PickField>
        {shown && <Button href={`/api/v1/accounting/fiscal-years/${shown}/adjusted-trial-balance.csv${q}`}>Export CSV</Button>}
      </Stack>
      <ErrorAlert error={sheet.error} />
      {w && (
        <>
          <Typography variant="body2" sx={{ mb: 1 }}>
            Debit amounts are positive, credit amounts negative. {w.closingEntriesPosted ? 'The closing entries are posted.' : 'The closing entries are not posted yet.'}
            {' '}{w.balanced ? 'Every column is in balance.' : 'A column is out of balance.'}
          </Typography>
          <Table size="small" aria-label="Year-end worksheet">
            <TableHead>
              <TableRow>
                <TableCell>Account</TableCell>
                <TableCell align="right">Before adjustments</TableCell>
                {w.columns.map((c) => <TableCell key={c.periodNo} align="right">{c.name}{c.purpose && <Typography variant="caption" component="div" color="text.secondary">{c.purpose}</Typography>}</TableCell>)}
                <TableCell align="right">After adjustments</TableCell>
                <TableCell align="right">Closing entries</TableCell>
                <TableCell align="right">After closing</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {w.rows.map((r) => (
                <TableRow key={r.accountCode ?? r.accountName}>
                  <TableCell>{r.accountCode
                    ? <Link component={RouterLink} to={ledgerLink(r.accountCode, `${w.yearNo}-01-01`, `${w.yearNo}-12-31`, { fund: w.fundCode })}>{r.accountCode} {r.accountName ?? ''}</Link>
                    : r.accountName}</TableCell>
                  <TableCell align="right">{peso(r.unadjusted)}</TableCell>
                  {r.adjustments.map((a, i) => <TableCell key={i} align="right">{a === 0 ? '' : peso(a)}</TableCell>)}
                  <TableCell align="right">{peso(r.adjusted)}</TableCell>
                  <TableCell align="right">{r.closing === 0 ? '' : peso(r.closing)}</TableCell>
                  <TableCell align="right">{peso(r.postClosing)}</TableCell>
                </TableRow>
              ))}
              <TableRow>
                <TableCell><strong>Debits / credits</strong></TableCell>
                <TableCell align="right">{peso(w.unadjustedDebit)} / {peso(w.unadjustedCredit)}</TableCell>
                {w.columns.map((c) => <TableCell key={c.periodNo} />)}
                <TableCell align="right">{peso(w.adjustedDebit)} / {peso(w.adjustedCredit)}</TableCell>
                <TableCell />
                <TableCell align="right">{peso(w.postClosingDebit)} / {peso(w.postClosingCredit)}</TableCell>
              </TableRow>
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}

function HistoryTab({ years }: { years: FiscalYear[] }) {
  const [year, setYear] = useState('')
  const shown = year || String(years[0]?.yearNo ?? '')
  const history = useQuery({ queryKey: ['closing-history', shown], enabled: !!shown,
    queryFn: () => api<ClosingHistoryEvent[]>(`/api/v1/accounting/fiscal-years/${shown}/closing-history`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center' }}>
        <YearPick years={years} value={shown} onChange={setYear} />
        {shown && <Button href={`/api/v1/accounting/fiscal-years/${shown}/closing-history.csv`}>Export CSV</Button>}
      </Stack>
      <ErrorAlert error={history.error} />
      <Table size="small" aria-label="Close and reopen history">
        <TableHead><TableRow><TableCell>When</TableCell><TableCell>Period</TableCell><TableCell>What happened</TableCell><TableCell>By</TableCell><TableCell>Reason</TableCell><TableCell>Detail</TableCell></TableRow></TableHead>
        <TableBody>
          {(history.data ?? []).map((e, i) => (
            <TableRow key={i}>
              <TableCell>{formatDateTime(e.at)}</TableCell>
              <TableCell>{e.periodName}</TableCell>
              <TableCell>{e.event}</TableCell>
              <TableCell>{e.by ?? ''}</TableCell>
              <TableCell>{e.reason ?? ''}</TableCell>
              <TableCell>{e.detail ?? ''}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {history.data?.length === 0 && <Typography sx={{ mt: 1 }}>Nothing recorded for this year yet.</Typography>}
    </>
  )
}

function NewYearDialog({ onClose }: { onClose: () => void }) {
  const [yearNo, setYearNo] = useState(String(new Date().getFullYear() + 1))
  const [reason, setReason] = useState('')
  const create = useAction(() => api('/api/v1/accounting/fiscal-years', { method: 'POST', body: { yearNo: Number(yearNo), reason } }), [['fiscal-years']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>New fiscal year</DialogTitle>
      <DialogContent>
        <ErrorAlert error={create.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Year" value={yearNo} onChange={(e) => setYearNo(e.target.value)} slotProps={{ htmlInput: { inputMode: 'numeric' } }}
            helperText="Starts 1 January; periods are created as Future. It can be opened while the previous year still awaits its hard close." />
          <TextField label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} required />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={create.isPending || !reason.trim()} onClick={() => create.mutate(undefined, { onSuccess: onClose })}>Create</Button>
      </DialogActions>
    </Dialog>
  )
}
