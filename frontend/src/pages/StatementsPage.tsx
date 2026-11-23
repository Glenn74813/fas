import {
  Alert,
  Button,
  Checkbox,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  IconButton,
  MenuItem,
  Stack,
  Tab,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  Tabs,
  TextField,
  Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { FiscalYear, Ref, StatementColumn, StatementDefinition, StatementLine, StatementLineBasis, StatementLineKind, StatementNote, StatementReport } from '../api/types'
import { ErrorAlert, PageHeader, today, useAction } from '../app/components'
import { ACCOUNTS, AccountsField } from '../app/AccountField'
import { PrintButton } from '../app/PrintDocument'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

/** Parses "1,2, 3" into numbers / codes for the layout editor. */
export function splitList(v: string): string[] {
  return v.split(',').map((s) => s.trim()).filter(Boolean)
}

export function StatementsPage() {
  const { can } = useSession()
  const defs = useQuery({ queryKey: ['statements'], queryFn: () => api<StatementDefinition[]>('/api/v1/reports/statements') })
  const years = useQuery({ queryKey: ['fiscal-years'], queryFn: () => api<FiscalYear[]>('/api/v1/accounting/fiscal-years') })
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const [code, setCode] = useState('')
  const [periodId, setPeriodId] = useState('')
  const [fund, setFund] = useState('')
  const [compare, setCompare] = useState('0')
  const [editing, setEditing] = useState<StatementDefinition | 'new' | null>(null)
  const period = (years.data ?? []).flatMap((y) => y.periods).find((p) => p.id === periodId)
  const report = useQuery({ queryKey: ['statement', code, periodId, fund, compare], enabled: !!code && !!period,
    queryFn: () => api<StatementReport>(`/api/v1/reports/statements/${code}?year=${period!.yearNo}&period=${period!.periodNo}${fund ? `&fund=${fund}` : ''}&compareYears=${compare}`) })
  const columns = report.data?.comparatives ?? []
  const equity = report.data?.columns ?? []
  const [tab, setTab] = useState<'statements' | 'notes'>('statements')
  return (
    <>
      <PageHeader title="Financial statements"
        subtitle="Statements laid out from approved, effective-dated layouts. Layouts follow the formats PCSO and COA prescribe; none is built in."
        actions={can('rpt:statement:manage') && tab === 'statements' && <Button variant="contained" onClick={() => setEditing('new')}>New layout</Button>} />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }}>
        <Tab value="statements" label="Statements" />
        <Tab value="notes" label="Notes to the statements" />
      </Tabs>
      {tab === 'notes' && <NotesTab years={(years.data ?? []).map((y) => y.yearNo)} />}
      {tab === 'statements' && <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <TextField select label="Statement" value={code} onChange={(e) => setCode(e.target.value)} sx={{ minWidth: 260 }}>
          {(defs.data ?? []).map((d) => <MenuItem key={d.code} value={d.code}>{d.name} ({d.code})</MenuItem>)}
        </TextField>
        <TextField select label="Period" value={periodId} onChange={(e) => setPeriodId(e.target.value)} sx={{ minWidth: 220 }}>
          {(years.data ?? []).flatMap((y) => y.periods).map((p) => <MenuItem key={p.id} value={p.id}>{p.name}</MenuItem>)}
        </TextField>
        <TextField select label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">All funds</MenuItem>
          {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
        </TextField>
        <TextField select label="Compare with" value={compare} onChange={(e) => setCompare(e.target.value)} sx={{ minWidth: 180 }}>
          <MenuItem value="0">This year only</MenuItem>
          {[1, 2, 3, 4].map((n) => <MenuItem key={n} value={String(n)}>{n} earlier year{n > 1 ? 's' : ''}</MenuItem>)}
        </TextField>
        {report.data && period && <PrintButton type="FINANCIAL_STATEMENT" docRef={report.data.asOf} params={{ statement: code, ...(fund ? { fund } : {}) }}
          label="Print" title={report.data.name} />}
        {code && can('rpt:statement:manage') && <Button onClick={() => setEditing(defs.data!.find((d) => d.code === code)!)}>New version of layout</Button>}
      </Stack>
      <ErrorAlert error={defs.error ?? report.error} />
      {report.data && (
        <>
          <Typography variant="h6">{report.data.name}</Typography>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
            {report.data.basis === 'BALANCE' ? `As of ${report.data.asOf}` : report.data.basis === 'CASH_FLOW' ? `Cash flows, year to date, ${report.data.periodName}` : `Year to date, ${report.data.periodName}`}
            {report.data.fundCode ? ` · ${report.data.fundCode} fund` : ' · all funds'} · layout from {report.data.layoutEffectiveFrom}
          </Typography>
          {report.data.unmappedAccounts.length > 0 && (
            <Alert severity="warning" sx={{ mb: 2 }}>Accounts with balances that no line includes: {report.data.unmappedAccounts.join(', ')}</Alert>
          )}
          {equity.length > 0 && (
            <Table size="small" aria-label="Statement by component">
              <TableHead><TableRow><TableCell />{equity.map((c) => <TableCell key={c} align="right">{c}</TableCell>)}<TableCell align="right">Total</TableCell></TableRow></TableHead>
              <TableBody>
                {report.data.lines.map((l, i) => (
                  <TableRow key={l.lineNo}>
                    <TableCell sx={{ fontWeight: l.kind === 'ACCOUNTS' ? 400 : 700 }}>{l.label}</TableCell>
                    {equity.map((c, k) => <TableCell key={c} align="right" sx={{ fontWeight: l.kind === 'TOTAL' ? 700 : 400 }}>{report.data!.columnAmounts[i]?.[k] == null ? '' : peso(report.data!.columnAmounts[i]![k]!)}</TableCell>)}
                    <TableCell align="right" sx={{ fontWeight: 700 }}>{l.amount === null ? '' : peso(l.amount)}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          )}
          {equity.length === 0 && <Table size="small" aria-label="Statement">
            {columns.length > 0 && (
              <TableHead><TableRow><TableCell /><TableCell align="right">{period?.yearNo}</TableCell>{columns.map((c) => <TableCell key={c.yearNo} align="right">{c.yearNo}</TableCell>)}</TableRow></TableHead>
            )}
            <TableBody>
              {report.data.lines.map((l, i) => (
                <TableRow key={l.lineNo}>
                  <TableCell sx={{ fontWeight: l.kind === 'ACCOUNTS' ? 400 : 700 }}>{l.label}</TableCell>
                  <TableCell align="right" sx={{ fontWeight: l.kind === 'TOTAL' ? 700 : 400 }}>{l.amount === null ? '' : peso(l.amount)}</TableCell>
                  {columns.map((c) => <TableCell key={c.yearNo} align="right" sx={{ fontWeight: l.kind === 'TOTAL' ? 700 : 400 }}>{c.amounts[i] === null || c.amounts[i] === undefined ? '' : peso(c.amounts[i]!)}</TableCell>)}
                </TableRow>
              ))}
            </TableBody>
          </Table>}
        </>
      )}
      </>}
      {editing && <LayoutDialog definition={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
    </>
  )
}

interface EditLine { lineNo: string; label: string; kind: StatementLineKind; accounts: string; totalOf: string; negate: boolean; basis: StatementLineBasis | ''; column: string }

function toEdit(l: StatementLine): EditLine {
  return { lineNo: String(l.lineNo), label: l.label, kind: l.kind, accounts: (l.accounts ?? []).join(', '), totalOf: (l.totalOf ?? []).join(', '), negate: l.negate,
    basis: l.basis ?? '', column: l.column == null ? '' : String(l.column) }
}

interface EditColumn { label: string; accounts: string }

function LayoutDialog({ definition, onClose }: { definition: StatementDefinition | null; onClose: () => void }) {
  const latest = definition?.versions[0]
  const [code, setCode] = useState(definition?.code ?? '')
  const [name, setName] = useState(definition?.name ?? '')
  const [basis, setBasis] = useState(definition?.basis ?? 'BALANCE')
  const [from, setFrom] = useState(today())
  const [reason, setReason] = useState('')
  const [lines, setLines] = useState<EditLine[]>(latest ? latest.lines.map(toEdit) : [{ lineNo: '10', label: '', kind: 'ACCOUNTS', accounts: '', totalOf: '', negate: false, basis: '', column: '' }])
  const [cols, setCols] = useState<EditColumn[]>((latest?.columns ?? []).map((c: StatementColumn) => ({ label: c.label, accounts: c.accounts.join(', ') })))
  const save = useAction(() => api('/api/v1/reports/statements/layouts', {
    method: 'POST',
    body: {
      code, name, basis, effectiveFrom: from, reason,
      columns: cols.filter((c) => c.label.trim()).map((c) => ({ label: c.label.trim(), accounts: splitList(c.accounts) })),
      lines: lines.map((l) => ({
        lineNo: Number(l.lineNo), label: l.label, kind: l.kind, negate: l.negate, basis: l.kind === 'ACCOUNTS' && l.basis ? l.basis : null,
        column: l.kind === 'ACCOUNTS' && l.column !== '' ? Number(l.column) : null,
        accounts: l.kind === 'ACCOUNTS' ? splitList(l.accounts) : null,
        totalOf: l.kind === 'TOTAL' ? splitList(l.totalOf).map(Number) : null,
      })),
    },
  }), [['statements']])
  const setLine = (i: number, patch: Partial<EditLine>) => setLines(lines.map((l, j) => (j === i ? { ...l, ...patch } : l)))
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xl">
      <DialogTitle>{definition ? `New layout version — ${definition.code}` : 'New statement layout'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
          <TextField label="Code" value={code} onChange={(e) => setCode(e.target.value)} disabled={!!definition} required />
          <TextField label="Name" value={name} onChange={(e) => setName(e.target.value)} disabled={!!definition} sx={{ flex: 1 }} required />
          <TextField select label="Basis" value={basis} onChange={(e) => setBasis(e.target.value as 'BALANCE' | 'ACTIVITY' | 'CASH_FLOW')} disabled={!!definition}>
            <MenuItem value="BALANCE">Balances as of the period end</MenuItem>
            <MenuItem value="ACTIVITY">Year-to-date activity</MenuItem>
            <MenuItem value="CASH_FLOW">Cash flows by counterpart account</MenuItem>
          </TextField>
          <TextField type="date" label="Effective from" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
        {latest && <Chip size="small" sx={{ mb: 1 }} label={`Starting from the ${latest.status.toLowerCase()} layout of ${latest.effectiveFrom}`} />}
        <Table size="small" sx={{ '& td, & th': { px: 0.75 } }}>
          <TableHead><TableRow><TableCell>No.</TableCell><TableCell>Label</TableCell><TableCell>Kind</TableCell><TableCell>Accounts (with sub-accounts)</TableCell><TableCell>Adds lines</TableCell><TableCell>Amount</TableCell>{cols.length > 0 && <TableCell>Column</TableCell>}<TableCell>Show credit as +</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {lines.map((l, i) => (
              <TableRow key={i}>
                <TableCell><TextField size="small" value={l.lineNo} onChange={(e) => setLine(i, { lineNo: e.target.value })} sx={{ width: 72, minWidth: 72 }} aria-label="Line number" /></TableCell>
                <TableCell><TextField size="small" value={l.label} onChange={(e) => setLine(i, { label: e.target.value })} fullWidth multiline maxRows={3} sx={{ minWidth: 260 }} aria-label="Label" /></TableCell>
                <TableCell><TextField select size="small" value={l.kind} onChange={(e) => setLine(i, { kind: e.target.value as StatementLineKind })} aria-label="Kind" sx={{ minWidth: 130 }}>
                  <MenuItem value="HEADER">Header</MenuItem><MenuItem value="ACCOUNTS">Accounts</MenuItem><MenuItem value="TOTAL">Total</MenuItem>
                </TextField></TableCell>
                <TableCell><AccountsField label="" ariaLabel="Accounts" value={l.accounts} disabled={l.kind !== 'ACCOUNTS'} onChange={(codes) => setLine(i, { accounts: codes })} rule={ACCOUNTS.report} width={300} /></TableCell>
                <TableCell><TextField size="small" value={l.totalOf} disabled={l.kind !== 'TOTAL'} onChange={(e) => setLine(i, { totalOf: e.target.value })} placeholder="e.g. 10, 20" aria-label="Adds lines" sx={{ minWidth: 120 }} /></TableCell>
                <TableCell><TextField select size="small" value={l.basis} disabled={l.kind !== 'ACCOUNTS'} onChange={(e) => setLine(i, { basis: e.target.value as StatementLineBasis | '' })} aria-label="Amount basis" sx={{ minWidth: 170 }}>
                  <MenuItem value="">Statement's basis</MenuItem><MenuItem value="OPENING">Opening balance</MenuItem><MenuItem value="ACTIVITY">Year's activity</MenuItem>
                  <MenuItem value="CLOSING">Closing balance</MenuItem><MenuItem value="CASH_FLOW">Cash flow</MenuItem>
                </TextField></TableCell>
                {cols.length > 0 && <TableCell><TextField select size="small" value={l.column} disabled={l.kind !== 'ACCOUNTS'} onChange={(e) => setLine(i, { column: e.target.value })} aria-label="Column" sx={{ minWidth: 150 }}>
                  <MenuItem value="">By account</MenuItem>
                  {cols.map((c, k) => <MenuItem key={k} value={String(k)}>{c.label || `Column ${k + 1}`}</MenuItem>)}
                </TextField></TableCell>}
                <TableCell><Checkbox checked={l.negate} onChange={(_, c) => setLine(i, { negate: c })} slotProps={{ input: { 'aria-label': 'Show credit as positive' } }} /></TableCell>
                <TableCell><IconButton size="small" aria-label={`Remove line ${l.lineNo}`} onClick={() => setLines(lines.filter((_, j) => j !== i))}>×</IconButton></TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
        <Button size="small" onClick={() => setLines([...lines, { lineNo: String((Number(lines.at(-1)?.lineNo) || 0) + 10), label: '', kind: 'ACCOUNTS', accounts: '', totalOf: '', negate: false, basis: '', column: '' }])}>Add line</Button>
        <Typography variant="subtitle2" sx={{ mt: 2 }}>Columns (for the statement of changes in net assets/equity: one per component of equity)</Typography>
        {cols.map((c, k) => (
          <Stack key={k} direction="row" sx={{ gap: 1, my: 0.5, alignItems: 'center' }}>
            <TextField size="small" label={`Column ${k + 1}`} value={c.label} onChange={(e) => setCols(cols.map((x, j) => (j === k ? { ...x, label: e.target.value } : x)))} />
            <AccountsField label="" ariaLabel={`Accounts of column ${k + 1}`} value={c.accounts} onChange={(codes) => setCols(cols.map((x, j) => (j === k ? { ...x, accounts: codes } : x)))}
              rule={ACCOUNTS.report} width={360} />
            <IconButton size="small" aria-label={`Remove column ${k + 1}`} onClick={() => setCols(cols.filter((_, j) => j !== k))}>×</IconButton>
          </Stack>
        ))}
        <Button size="small" onClick={() => setCols([...cols, { label: '', accounts: '' }])}>Add column</Button>
        <TextField label="Authority (e.g. COA circular, PCSO memo)" value={reason} onChange={(e) => setReason(e.target.value)} fullWidth required sx={{ mt: 2 }} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

/** The notes to the financial statements of a year: written, approved by another person, printed with their schedules. */
function NotesTab({ years }: { years: number[] }) {
  const { can } = useSession()
  const [year, setYear] = useState(String(new Date().getFullYear()))
  const notes = useQuery({ queryKey: ['statement-notes', year], queryFn: () => api<StatementNote[]>(`/api/v1/reports/statement-notes?year=${year}`) })
  const schedules = useQuery({ queryKey: ['note-schedules'], queryFn: () => api<{ code: string; title: string }[]>('/api/v1/reports/statement-notes/schedules') })
  const [editing, setEditing] = useState<StatementNote | 'new' | null>(null)
  const approve = useAction((id: string) => api(`/api/v1/reports/statement-notes/${id}/approve`, { method: 'POST' }), [['statement-notes']])
  const remove = useAction((id: string) => api(`/api/v1/reports/statement-notes/${id}`, { method: 'DELETE' }), [['statement-notes']])
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
        <TextField select label="Year" value={year} onChange={(e) => setYear(e.target.value)} sx={{ minWidth: 120 }}>
          {[...new Set([...years, Number(year)])].sort().map((y) => <MenuItem key={y} value={String(y)}>{y}</MenuItem>)}
        </TextField>
        {can('rpt:statement:manage') && <Button variant="contained" onClick={() => setEditing('new')}>Write a note</Button>}
        <PrintButton type="NOTES_TO_FS" docRef={`${year}-12-31`} label="Print the notes" title={`Notes to the financial statements, ${year}`} />
        <PrintButton type="PPE_ROLL_FORWARD" docRef={`${year}-12-31`} label="Print the PPE schedule" title={`Property, plant and equipment schedule, ${year}`} />
      </Stack>
      <ErrorAlert error={notes.error ?? approve.error ?? remove.error} />
      <Table size="small" aria-label="Notes">
        <TableHead><TableRow><TableCell>No.</TableCell><TableCell>Title</TableCell><TableCell>Schedule</TableCell><TableCell>Status</TableCell><TableCell>Written by</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(notes.data ?? []).map((n) => (
            <TableRow key={n.id}>
              <TableCell>{n.noteNo}</TableCell>
              <TableCell>{n.title}</TableCell>
              <TableCell>{n.scheduleCode ? schedules.data?.find((s) => s.code === n.scheduleCode)?.title ?? 'Module schedule' : n.accounts.length ? `${n.accounts.length} account(s)` : ''}</TableCell>
              <TableCell><Chip size="small" color={n.status === 'APPROVED' ? 'success' : 'default'} label={n.status === 'APPROVED' ? `Approved by ${n.approvedBy}` : 'Draft'} /></TableCell>
              <TableCell>{n.preparedBy}</TableCell>
              <TableCell align="right">
                {can('rpt:statement:manage') && <Button size="small" onClick={() => setEditing(n)}>Change</Button>}
                {n.status === 'DRAFT' && !n.mine && can('rpt:statement:approve') && <Button size="small" onClick={() => approve.mutate(n.id)}>Approve</Button>}
                {n.status === 'DRAFT' && can('rpt:statement:manage') && <Button size="small" color="error" onClick={() => remove.mutate(n.id)}>Delete</Button>}
              </TableCell>
            </TableRow>
          ))}
          {notes.data?.length === 0 && <TableRow><TableCell colSpan={6}><Typography variant="body2" color="text.secondary">No notes written for {year} yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      {editing && <NoteDialog year={Number(year)} note={editing === 'new' ? null : editing} next={Math.max(0, ...(notes.data ?? []).map((n) => n.noteNo)) + 1}
        schedules={schedules.data ?? []} onClose={() => setEditing(null)} />}
    </>
  )
}

function NoteDialog({ year, note, next, schedules, onClose }: { year: number; note: StatementNote | null; next: number; schedules: { code: string; title: string }[]; onClose: () => void }) {
  const [noteNo, setNoteNo] = useState(String(note?.noteNo ?? next))
  const [title, setTitle] = useState(note?.title ?? '')
  const [body, setBody] = useState(note?.body ?? '')
  const [accounts, setAccounts] = useState((note?.accounts ?? []).join(', '))
  const [schedule, setSchedule] = useState(note?.scheduleCode ?? '')
  const save = useAction(() => api(note ? `/api/v1/reports/statement-notes/${note.id}` : '/api/v1/reports/statement-notes', {
    method: note ? 'PUT' : 'POST',
    body: { yearNo: year, noteNo: Number(noteNo), title, body, accounts: schedule ? [] : splitList(accounts), scheduleCode: schedule || null },
  }), [['statement-notes']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{note ? `Note ${note.noteNo} of ${year}` : `New note for ${year}`}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        {note?.status === 'APPROVED' && <Alert severity="info" sx={{ mb: 1 }}>Changing an approved note makes it a draft again, to be approved anew.</Alert>}
        <Stack direction="row" sx={{ gap: 2, my: 1 }}>
          <TextField label="No." value={noteNo} onChange={(e) => setNoteNo(e.target.value)} disabled={!!note} sx={{ width: 90 }} />
          <TextField label="Title" value={title} onChange={(e) => setTitle(e.target.value)} fullWidth required />
        </Stack>
        <TextField label="Note (a blank line starts a new paragraph)" value={body} onChange={(e) => setBody(e.target.value)} fullWidth multiline minRows={6} required />
        <TextField select label="Schedule" value={schedule} onChange={(e) => setSchedule(e.target.value)} fullWidth sx={{ mt: 2 }}>
          <MenuItem value="">Balances of chosen accounts, this year and last</MenuItem>
          {schedules.map((s) => <MenuItem key={s.code} value={s.code}>{s.title}</MenuItem>)}
        </TextField>
        {!schedule && <AccountsField label="Accounts to break down (optional)" value={accounts} onChange={setAccounts} rule={ACCOUNTS.report} width={600} />}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !title.trim() || !body.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button>
      </DialogActions>
    </Dialog>
  )
}
