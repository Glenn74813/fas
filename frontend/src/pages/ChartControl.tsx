import {
  Alert,
  Button,
  Checkbox,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  MenuItem,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import { AccountField, ACCOUNTS } from '../app/AccountField'
import { ErrorAlert, formatDate, formatDateTime, today, useAction } from '../app/components'
import { PickField } from '../app/PickField'
import type { CoaSegment, CoaSegmentValue } from '../app/SegmentFields'
import { useSession } from '../app/session'

// Chart of accounts control (TOR 3.1-3.7): segments and value lists, rules, the ledger by segment, versions,
// deletion with approval and the change log.

export interface SegmentRule {
  id: string
  accountCode: string
  accountName: string | null
  segmentCode: string
  segmentName: string
  ruleType: 'REQUIRED' | 'FORBIDDEN' | 'RESTRICTED'
  appliesTo: 'ENTERED' | 'ALL'
  values: string[]
  validFrom: string
  validTo: string | null
  reason: string
  requestedBy: string | null
  approvedBy: string | null
  approvedAt: string | null
}

export interface SegmentChange {
  id: string
  target: 'SEGMENT' | 'VALUE' | 'RULE'
  action: 'CREATE' | 'CHANGE' | 'END'
  subject: string
  status: string
  reason: string
  requestedBy: string | null
  requestedAt: string
  decidedBy: string | null
  decidedAt: string | null
  decisionReason: string | null
  proposed: Record<string, unknown> | null
  before: Record<string, unknown> | null
}

interface SegmentBalance { valueCode: string; valueName: string; accountCode: string; accountName: string | null; debit: number; credit: number; net: number }
interface SegmentReport { segmentCode: string; segmentName: string; rows: SegmentBalance[]; totalDebit: number; totalCredit: number; namesAsOf: string }
interface ChartDifference { code: string; kind: string; nameBefore: string | null; nameAfter: string | null; parentBefore: string | null; parentAfter: string | null; details: string[] }
interface ScheduledChange { code: string; name: string; effectiveFrom: string; reason: string; newAccount: boolean }
interface DeletedAccount { code: string; type: string; name: string | null; requestedBy: string; approvedBy: string; deletedAt: string; reason: string }
export interface ChangeLogEntry {
  id: string; kind: string; status: string; reason: string; requestedBy: string; requestedAt: string
  decidedBy: string | null; decidedAt: string | null; decisionReason: string | null
}

export const RULE_LABELS: Record<string, string> = { REQUIRED: 'Required', FORBIDDEN: 'Not allowed', RESTRICTED: 'Only the listed values' }
export const APPLIES_LABELS: Record<string, string> = { ENTERED: 'Manual and uploaded journals', ALL: 'All journals, module postings too' }
const TARGET_LABELS: Record<string, string> = { SEGMENT: 'Segment', VALUE: 'Segment value', RULE: 'Account-segment rule' }
const ACTION_LABELS: Record<string, string> = { CREATE: 'New', CHANGE: 'Change', END: 'End' }
const STATUS_LABELS: Record<string, string> = { PENDING_APPROVAL: 'Awaiting approval', APPLIED: 'Approved and applied', REJECTED: 'Disapproved', WITHDRAWN: 'Withdrawn' }
export const DIFF_LABELS: Record<string, string> = { ADDED: 'Added', REMOVED: 'Removed', RENAMED: 'Retitled', MOVED: 'Moved', CHANGED: 'Changed' }
const KIND_LABELS: Record<string, string> = { CREATE: 'New account', CHANGE: 'Change', DELETE: 'Deletion' }

const peso = (n: number) => n.toLocaleString('en-PH', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
const KEYS = [['coa-segments'], ['coa-segment-values'], ['coa-segment-rules'], ['coa-segment-changes'], ['my-submissions']]

/** Segments, their values and the account-segment rules, with the requests awaiting approval (TOR 3.1, 3.6). */
export function SegmentsPanel() {
  const { can } = useSession()
  const manage = can('acct:segment:manage')
  const segments = useQuery({ queryKey: ['coa-segments'], queryFn: () => api<CoaSegment[]>('/api/v1/accounting/coa/segments') })
  const rules = useQuery({ queryKey: ['coa-segment-rules'], queryFn: () => api<SegmentRule[]>('/api/v1/accounting/coa/segment-rules') })
  const [allChanges, setAllChanges] = useState(false)
  const changes = useQuery({ queryKey: ['coa-segment-changes', allChanges], queryFn: () => api<SegmentChange[]>(`/api/v1/accounting/coa/segment-changes?all=${allChanges}`) })
  const [editing, setEditing] = useState<CoaSegment | 'new' | null>(null)
  const [valuesOf, setValuesOf] = useState<CoaSegment | null>(null)
  const [newRule, setNewRule] = useState(false)
  const [ending, setEnding] = useState<SegmentRule | null>(null)
  const end = useAction((v: { id: string; lastDay: string; reason: string }) => api(`/api/v1/accounting/coa/segment-rules/${v.id}/end`, {
    method: 'POST', body: { lastDay: v.lastDay, reason: v.reason },
  }), KEYS)
  const [endDay, setEndDay] = useState(today())
  const [endReason, setEndReason] = useState('')
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        Every journal line carries the fund, the office and the account. The segments below are added by the chart administrator, in their order,
        each with its own list of values. Every new or changed segment, value or rule takes effect only after another person approves it.
      </Typography>
      <ErrorAlert error={segments.error ?? rules.error ?? changes.error} />
      <Stack direction="row" sx={{ gap: 1, mb: 1, alignItems: 'center' }}>
        <Typography variant="h6" sx={{ flex: 1 }}>Segments</Typography>
        {manage && <Button variant="outlined" onClick={() => setEditing('new')}>New segment</Button>}
      </Stack>
      <Table size="small" aria-label="Segments">
        <TableHead><TableRow><TableCell>Order</TableCell><TableCell>Segment</TableCell><TableCell>Value length</TableCell><TableCell>Required on entry</TableCell><TableCell>In force</TableCell><TableCell>Values</TableCell><TableCell>Approved by</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(segments.data ?? []).map((s) => (
            <TableRow key={s.code}>
              <TableCell>{s.seq}</TableCell>
              <TableCell>{s.name} <Typography variant="caption" color="text.secondary">({s.code})</Typography>{s.description && <Typography variant="caption" component="div" color="text.secondary">{s.description}</Typography>}</TableCell>
              <TableCell>{s.minLength === s.maxLength ? s.minLength : `${s.minLength}–${s.maxLength}`} characters</TableCell>
              <TableCell>{s.required ? 'Yes' : 'No'}</TableCell>
              <TableCell>{formatDate(s.validFrom)} – {s.validTo ? formatDate(s.validTo) : 'open'}</TableCell>
              <TableCell>{s.valueCount}</TableCell>
              <TableCell>{s.approvedBy}{s.approvedAt && <Typography variant="caption" component="div" color="text.secondary">{formatDateTime(s.approvedAt)}</Typography>}</TableCell>
              <TableCell align="right">
                <Button size="small" onClick={() => setValuesOf(s)}>Values</Button>
                {manage && <Button size="small" onClick={() => setEditing(s)}>Change</Button>}
              </TableCell>
            </TableRow>
          ))}
          {segments.data?.length === 0 && <TableRow><TableCell colSpan={8}>No segments yet: journal lines carry the fund, the office and the account only.</TableCell></TableRow>}
        </TableBody>
      </Table>

      <Stack direction="row" sx={{ gap: 1, mt: 3, mb: 1, alignItems: 'center' }}>
        <Typography variant="h6" sx={{ flex: 1 }}>Account-segment rules</Typography>
        {manage && (segments.data?.length ?? 0) > 0 && <Button variant="outlined" onClick={() => setNewRule(true)}>New rule</Button>}
      </Stack>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
        A rule on an account covers every account below it; the rule nearest the account decides.
      </Typography>
      <Table size="small" aria-label="Account-segment rules">
        <TableHead><TableRow><TableCell>Account</TableCell><TableCell>Segment</TableCell><TableCell>Rule</TableCell><TableCell>Binds</TableCell><TableCell>In force</TableCell><TableCell>Reason</TableCell><TableCell>Approved by</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(rules.data ?? []).map((r) => (
            <TableRow key={r.id}>
              <TableCell><span style={{ fontFamily: 'monospace' }}>{r.accountCode}</span> {r.accountName}</TableCell>
              <TableCell>{r.segmentName}</TableCell>
              <TableCell>{RULE_LABELS[r.ruleType] ?? r.ruleType}{r.values.length > 0 && `: ${r.values.join(', ')}`}</TableCell>
              <TableCell>{APPLIES_LABELS[r.appliesTo] ?? r.appliesTo}</TableCell>
              <TableCell>{formatDate(r.validFrom)} – {r.validTo ? formatDate(r.validTo) : 'open'}</TableCell>
              <TableCell>{r.reason}</TableCell>
              <TableCell>{r.approvedBy}</TableCell>
              <TableCell align="right">{manage && !r.validTo && <Button size="small" onClick={() => setEnding(r)}>End</Button>}</TableCell>
            </TableRow>
          ))}
          {rules.data?.length === 0 && <TableRow><TableCell colSpan={8}>No rules: any value on a segment's list may be used with any account.</TableCell></TableRow>}
        </TableBody>
      </Table>

      <Stack direction="row" sx={{ gap: 1, mt: 3, mb: 1, alignItems: 'center' }}>
        <Typography variant="h6" sx={{ flex: 1 }}>{allChanges ? 'Every request (audit log)' : 'Requests awaiting approval'}</Typography>
        <FormControlLabel control={<Checkbox checked={allChanges} onChange={(_, c) => setAllChanges(c)} />} label="Show every request" />
      </Stack>
      <ChangesTable changes={changes.data ?? []} />

      {editing && <SegmentDialog segment={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
      {valuesOf && <ValuesDialog segment={valuesOf} manage={manage} onClose={() => setValuesOf(null)} />}
      {newRule && <RuleDialog segments={segments.data ?? []} onClose={() => setNewRule(false)} />}
      {ending && (
        <Dialog open onClose={() => setEnding(null)} fullWidth maxWidth="sm">
          <DialogTitle>End rule: {ending.accountCode} · {ending.segmentName}</DialogTitle>
          <DialogContent>
            <ErrorAlert error={end.error} />
            <Stack sx={{ gap: 2, mt: 1 }}>
              <TextField type="date" label="Last day in force" value={endDay} onChange={(e) => setEndDay(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
              <TextField label="Reason / authority" value={endReason} onChange={(e) => setEndReason(e.target.value)} required multiline />
            </Stack>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setEnding(null)}>Cancel</Button>
            <Button variant="contained" disabled={!endReason.trim() || end.isPending}
              onClick={() => end.mutate({ id: ending.id, lastDay: endDay, reason: endReason }, { onSuccess: () => setEnding(null) })}>Submit for approval</Button>
          </DialogActions>
        </Dialog>
      )}
    </>
  )
}

function ChangesTable({ changes }: { changes: SegmentChange[] }) {
  return (
    <Table size="small" aria-label="Segment requests">
      <TableHead><TableRow><TableCell>Request</TableCell><TableCell>Subject</TableCell><TableCell>Before → after</TableCell><TableCell>Reason</TableCell><TableCell>Requested</TableCell><TableCell>Decision</TableCell></TableRow></TableHead>
      <TableBody>
        {changes.map((c) => (
          <TableRow key={c.id}>
            <TableCell>{ACTION_LABELS[c.action] ?? c.action} {(TARGET_LABELS[c.target] ?? c.target).toLowerCase()}</TableCell>
            <TableCell>{c.subject.replace('/', ' · ')}</TableCell>
            <TableCell sx={{ maxWidth: 360 }}><Typography variant="caption">{describe(c)}</Typography></TableCell>
            <TableCell>{c.reason}</TableCell>
            <TableCell>{c.requestedBy}<Typography variant="caption" component="div" color="text.secondary">{formatDateTime(c.requestedAt)}</Typography></TableCell>
            <TableCell>{STATUS_LABELS[c.status] ?? c.status}{c.decidedBy && ` · ${c.decidedBy}`}{c.decidedAt && <Typography variant="caption" component="div" color="text.secondary">{formatDateTime(c.decidedAt)}</Typography>}</TableCell>
          </TableRow>
        ))}
        {changes.length === 0 && <TableRow><TableCell colSpan={6}>Nothing awaiting approval.</TableCell></TableRow>}
      </TableBody>
    </Table>
  )
}

/** What a request changes, field by field, in words. */
export function describe(c: Pick<SegmentChange, 'proposed' | 'before'>): string {
  const after = c.proposed ?? {}
  const before = c.before ?? {}
  const names: Record<string, string> = {
    name: 'title', description: 'description', seq: 'order', minLength: 'shortest value', maxLength: 'longest value', required: 'required on entry',
    validFrom: 'from', validTo: 'until', parentCode: 'parent', ruleType: 'rule', appliesTo: 'binds', values: 'values', accountCode: 'account',
  }
  const show = (v: unknown) => (v === null || v === undefined || v === '' ? '—' : Array.isArray(v) ? v.join(', ') : typeof v === 'boolean' ? (v ? 'yes' : 'no')
    : String(RULE_LABELS[String(v)] ?? APPLIES_LABELS[String(v)] ?? v))
  return Object.entries(after)
    .filter(([k, v]) => names[k] && v !== null && v !== undefined && show(v) !== show(before[k]))
    .map(([k, v]) => (k in before ? `${names[k]}: ${show(before[k])} → ${show(v)}` : `${names[k]}: ${show(v)}`))
    .join('; ')
}

function SegmentDialog({ segment, onClose }: { segment: CoaSegment | null; onClose: () => void }) {
  const [f, setF] = useState({
    code: segment?.code ?? '', name: segment?.name ?? '', description: segment?.description ?? '', seq: segment ? String(segment.seq) : '',
    minLength: String(segment?.minLength ?? 1), maxLength: String(segment?.maxLength ?? 10), required: segment?.required ?? false,
    validFrom: segment?.validFrom ?? today(), validTo: segment?.validTo ?? '', reason: '',
  })
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const save = useAction(() => api('/api/v1/accounting/coa/segments', {
    method: 'POST',
    body: {
      code: f.code, name: f.name || null, description: f.description || null, seq: f.seq ? Number(f.seq) : null,
      minLength: Number(f.minLength), maxLength: Number(f.maxLength), required: f.required,
      validFrom: segment ? null : f.validFrom, validTo: f.validTo && f.validTo !== segment?.validTo ? f.validTo : null, reason: f.reason,
    },
  }), KEYS)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{segment ? `Change segment ${segment.name}` : 'New segment'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Code" value={f.code} onChange={set('code')} required disabled={!!segment} helperText="e.g. PAP or GAME; letters, digits and '_'" />
          <TextField label="Title" value={f.name} onChange={set('name')} required slotProps={{ htmlInput: { maxLength: 200 } }} />
          <TextField label="Description" value={f.description} onChange={set('description')} multiline slotProps={{ htmlInput: { maxLength: 1000 } }} />
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="Order" value={f.seq} onChange={set('seq')} type="number" helperText="Position after fund, office and account" />
            <TextField label="Shortest value" value={f.minLength} onChange={set('minLength')} type="number" />
            <TextField label="Longest value" value={f.maxLength} onChange={set('maxLength')} type="number" />
          </Stack>
          <FormControlLabel control={<Checkbox checked={f.required} onChange={(_, c) => setF({ ...f, required: c })} />} label="Required on every line of manual and uploaded journals" />
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField type="date" label="In force from" value={f.validFrom} onChange={set('validFrom')} disabled={!!segment} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField type="date" label="Until (optional)" value={f.validTo} onChange={set('validTo')} slotProps={{ inputLabel: { shrink: true } }} />
          </Stack>
          <TextField label="Reason / authority" value={f.reason} onChange={set('reason')} required multiline />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function ValuesDialog({ segment, manage, onClose }: { segment: CoaSegment; manage: boolean; onClose: () => void }) {
  const values = useQuery({ queryKey: ['coa-segment-values', segment.code, 'all'], queryFn: () => api<CoaSegmentValue[]>(`/api/v1/accounting/coa/segments/${encodeURIComponent(segment.code)}/values`) })
  const [editing, setEditing] = useState<CoaSegmentValue | 'new' | null>(null)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Values of {segment.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={values.error} />
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
          Only these values can be entered, uploaded or posted for {segment.name}, each while it is in force.
        </Typography>
        <Table size="small" aria-label="Segment values">
          <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Title</TableCell><TableCell>Under</TableCell><TableCell>In force</TableCell><TableCell>Approved by</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {(values.data ?? []).map((v) => (
              <TableRow key={v.code}>
                <TableCell sx={{ fontFamily: 'monospace' }}>{v.code}</TableCell>
                <TableCell>{v.name}{v.description && <Typography variant="caption" component="div" color="text.secondary">{v.description}</Typography>}</TableCell>
                <TableCell>{v.parentCode ?? '—'}</TableCell>
                <TableCell>{formatDate(v.validFrom)} – {v.validTo ? formatDate(v.validTo) : 'open'}</TableCell>
                <TableCell>{v.approvedBy}</TableCell>
                <TableCell align="right">{manage && <Button size="small" onClick={() => setEditing(v)}>Change</Button>}</TableCell>
              </TableRow>
            ))}
            {values.data?.length === 0 && <TableRow><TableCell colSpan={6}>No values yet.</TableCell></TableRow>}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions>
        {manage && <Button onClick={() => setEditing('new')}>New value</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {editing && <ValueDialog segment={segment} value={editing === 'new' ? null : editing} others={values.data ?? []} onClose={() => setEditing(null)} />}
    </Dialog>
  )
}

function ValueDialog({ segment, value, others, onClose }: { segment: CoaSegment; value: CoaSegmentValue | null; others: CoaSegmentValue[]; onClose: () => void }) {
  const [f, setF] = useState({
    code: value?.code ?? '', name: value?.name ?? '', description: value?.description ?? '', parentCode: value?.parentCode ?? '',
    validFrom: value?.validFrom ?? today(), validTo: value?.validTo ?? '', reason: '',
  })
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const save = useAction(() => api('/api/v1/accounting/coa/segment-values', {
    method: 'POST',
    body: {
      segmentCode: segment.code, code: f.code, name: value && f.name === value.name ? null : f.name || null,
      description: value && f.description === (value.description ?? '') ? null : f.description || null,
      parentCode: f.parentCode || null, validFrom: value ? null : f.validFrom, validTo: f.validTo && f.validTo !== value?.validTo ? f.validTo : null, reason: f.reason,
    },
  }), KEYS)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{value ? `Change ${segment.name} value ${value.code}` : `New ${segment.name} value`}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Code" value={f.code} onChange={set('code')} required disabled={!!value}
            helperText={`${segment.minLength === segment.maxLength ? segment.minLength : `${segment.minLength}–${segment.maxLength}`} characters: letters, digits, '.', '-', '_'`} />
          <TextField label="Title" value={f.name} onChange={set('name')} required slotProps={{ htmlInput: { maxLength: 200 } }} />
          <TextField label="Description" value={f.description} onChange={set('description')} multiline slotProps={{ htmlInput: { maxLength: 1000 } }} />
          <PickField label="Under (summary value)" value={f.parentCode} onChange={set('parentCode')}>
            <MenuItem value="">— none —</MenuItem>
            {others.filter((o) => o.code !== f.code).map((o) => <MenuItem key={o.code} value={o.code}>{o.code} · {o.name}</MenuItem>)}
          </PickField>
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField type="date" label="In force from" value={f.validFrom} onChange={set('validFrom')} disabled={!!value} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField type="date" label="Last day (to end it)" value={f.validTo} onChange={set('validTo')} slotProps={{ inputLabel: { shrink: true } }} />
          </Stack>
          <TextField label="Reason / authority" value={f.reason} onChange={set('reason')} required multiline />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function RuleDialog({ segments, onClose }: { segments: CoaSegment[]; onClose: () => void }) {
  const [f, setF] = useState({ accountCode: '', segmentCode: segments[0]?.code ?? '', ruleType: 'REQUIRED', appliesTo: 'ENTERED', values: [] as string[], validFrom: today(), reason: '' })
  const values = useQuery({
    queryKey: ['coa-segment-values', f.segmentCode, 'all'], enabled: !!f.segmentCode,
    queryFn: () => api<CoaSegmentValue[]>(`/api/v1/accounting/coa/segments/${encodeURIComponent(f.segmentCode)}/values`),
  })
  const save = useAction(() => api('/api/v1/accounting/coa/segment-rules', {
    method: 'POST', body: { ...f, values: f.ruleType === 'RESTRICTED' ? f.values : [] },
  }), KEYS)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>New account-segment rule</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <AccountField label="Account (covers the accounts below it)" value={f.accountCode} onChange={(c) => setF({ ...f, accountCode: c })} rule={ACCOUNTS.report} width="100%" required />
          <PickField label="Segment" value={f.segmentCode} onChange={(e) => setF({ ...f, segmentCode: e.target.value, values: [] })}>
            {segments.map((s) => <MenuItem key={s.code} value={s.code}>{s.name}</MenuItem>)}
          </PickField>
          <PickField label="Rule" value={f.ruleType} onChange={(e) => setF({ ...f, ruleType: e.target.value })}>
            {Object.entries(RULE_LABELS).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
          </PickField>
          {f.ruleType === 'RESTRICTED' && (
            <Stack>
              <Typography variant="caption" color="text.secondary">Values the account may take</Typography>
              {(values.data ?? []).map((v) => (
                <FormControlLabel key={v.code} label={`${v.code} · ${v.name}`} control={<Checkbox checked={f.values.includes(v.code)}
                  onChange={(_, c) => setF({ ...f, values: c ? [...f.values, v.code] : f.values.filter((x) => x !== v.code) })} />} />
              ))}
            </Stack>
          )}
          <PickField label="Binds" value={f.appliesTo} onChange={(e) => setF({ ...f, appliesTo: e.target.value })}>
            {Object.entries(APPLIES_LABELS).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
          </PickField>
          <TextField type="date" label="In force from" value={f.validFrom} onChange={(e) => setF({ ...f, validFrom: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Reason / authority" value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} required multiline />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.reason.trim() || !f.accountCode} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

/** Posted amounts by segment value and account (TOR 3.1), with titles as of the report date or today. */
export function SegmentReportPanel() {
  const segments = useQuery({ queryKey: ['coa-segments'], queryFn: () => api<CoaSegment[]>('/api/v1/accounting/coa/segments') })
  const year = today().slice(0, 4)
  const [q, setQ] = useState({ segment: '', from: `${year}-01-01`, to: today(), namesAsOf: 'REPORT_DATE' })
  const segment = q.segment || segments.data?.[0]?.code || ''
  const query = `from=${q.from}&to=${q.to}&namesAsOf=${q.namesAsOf}`
  const report = useQuery({
    queryKey: ['coa-segment-report', segment, query], enabled: !!segment,
    queryFn: () => api<SegmentReport>(`/api/v1/accounting/coa/segments/${encodeURIComponent(segment)}/report?${query}`),
  })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <PickField label="Segment" value={segment} onChange={(e) => setQ({ ...q, segment: e.target.value })} sx={{ minWidth: 220 }}>
          {(segments.data ?? []).map((s) => <MenuItem key={s.code} value={s.code}>{s.name}</MenuItem>)}
        </PickField>
        <TextField type="date" label="From" value={q.from} onChange={(e) => setQ({ ...q, from: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="To" value={q.to} onChange={(e) => setQ({ ...q, to: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        <PickField label="Account titles" value={q.namesAsOf} onChange={(e) => setQ({ ...q, namesAsOf: e.target.value })} sx={{ minWidth: 240 }}>
          <MenuItem value="REPORT_DATE">As they stood at the report date</MenuItem>
          <MenuItem value="CURRENT">As they stand today</MenuItem>
        </PickField>
        {segment && <Button href={`/api/v1/accounting/coa/segments/${encodeURIComponent(segment)}/report.csv?${query}`}>Export CSV</Button>}
      </Stack>
      <ErrorAlert error={segments.error ?? report.error} />
      {segments.data?.length === 0 && <Alert severity="info">No segments are defined yet.</Alert>}
      {report.data && (
        <Table size="small" aria-label="Ledger by segment">
          <TableHead><TableRow><TableCell>{report.data.segmentName}</TableCell><TableCell>Account</TableCell><TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell><TableCell align="right">Net</TableCell></TableRow></TableHead>
          <TableBody>
            {report.data.rows.map((r) => (
              <TableRow key={`${r.valueCode}/${r.accountCode}`}>
                <TableCell>{r.valueCode} · {r.valueName}</TableCell>
                <TableCell><span style={{ fontFamily: 'monospace' }}>{r.accountCode}</span> {r.accountName}</TableCell>
                <TableCell align="right">{peso(r.debit)}</TableCell><TableCell align="right">{peso(r.credit)}</TableCell><TableCell align="right">{peso(r.net)}</TableCell>
              </TableRow>
            ))}
            {report.data.rows.length === 0 && <TableRow><TableCell colSpan={5}>No posted lines carry this segment in the period.</TableCell></TableRow>}
            <TableRow><TableCell colSpan={2}>Totals</TableCell><TableCell align="right">{peso(report.data.totalDebit)}</TableCell><TableCell align="right">{peso(report.data.totalCredit)}</TableCell><TableCell align="right">{peso(report.data.totalDebit - report.data.totalCredit)}</TableCell></TableRow>
          </TableBody>
        </Table>
      )}
    </>
  )
}

/** The chart on two dates side by side, scheduled changes and deleted accounts (TOR 3.4, 3.7). */
export function VersionsPanel() {
  const [from, setFrom] = useState(`${Number(today().slice(0, 4)) - 1}-12-31`)
  const [to, setTo] = useState(today())
  const diff = useQuery({ queryKey: ['accounts-compare', from, to], queryFn: () => api<ChartDifference[]>(`/api/v1/accounting/accounts-compare?from=${from}&to=${to}`) })
  const scheduled = useQuery({ queryKey: ['accounts-scheduled'], queryFn: () => api<ScheduledChange[]>('/api/v1/accounting/accounts-scheduled') })
  const deleted = useQuery({ queryKey: ['accounts-deleted'], queryFn: () => api<DeletedAccount[]>('/api/v1/accounting/accounts-deleted') })
  return (
    <>
      <Typography variant="h6">Compare the chart between two dates</Typography>
      <Stack direction="row" sx={{ gap: 2, my: 2 }}>
        <TextField type="date" label="Chart as of" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="Compared with the chart as of" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
      </Stack>
      <ErrorAlert error={diff.error ?? scheduled.error ?? deleted.error} />
      <Table size="small" aria-label="Chart differences">
        <TableHead><TableRow><TableCell>Account</TableCell><TableCell>Difference</TableCell><TableCell>Title then</TableCell><TableCell>Title now</TableCell><TableCell>Details</TableCell></TableRow></TableHead>
        <TableBody>
          {(diff.data ?? []).map((d) => (
            <TableRow key={d.code}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{d.code}</TableCell>
              <TableCell>{DIFF_LABELS[d.kind] ?? d.kind}</TableCell>
              <TableCell>{d.nameBefore ?? '—'}</TableCell><TableCell>{d.nameAfter ?? '—'}</TableCell>
              <TableCell>{d.details.join('; ')}</TableCell>
            </TableRow>
          ))}
          {diff.data?.length === 0 && <TableRow><TableCell colSpan={5}>The chart is the same on both dates.</TableCell></TableRow>}
        </TableBody>
      </Table>

      <Typography variant="h6" sx={{ mt: 3 }}>Scheduled changes (approved, in force from a later date)</Typography>
      <Table size="small" aria-label="Scheduled changes">
        <TableHead><TableRow><TableCell>From</TableCell><TableCell>Account</TableCell><TableCell>Title from that date</TableCell><TableCell>Reason</TableCell></TableRow></TableHead>
        <TableBody>
          {(scheduled.data ?? []).map((s) => (
            <TableRow key={`${s.code}/${s.effectiveFrom}`}>
              <TableCell>{formatDate(s.effectiveFrom)}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{s.code}{s.newAccount && ' (new)'}</TableCell>
              <TableCell>{s.name}</TableCell><TableCell>{s.reason}</TableCell>
            </TableRow>
          ))}
          {scheduled.data?.length === 0 && <TableRow><TableCell colSpan={4}>No changes are scheduled.</TableCell></TableRow>}
        </TableBody>
      </Table>

      <Typography variant="h6" sx={{ mt: 3 }}>Deleted accounts</Typography>
      <Table size="small" aria-label="Deleted accounts">
        <TableHead><TableRow><TableCell>Account</TableCell><TableCell>Reason</TableCell><TableCell>Requested by</TableCell><TableCell>Approved by</TableCell><TableCell>Deleted</TableCell></TableRow></TableHead>
        <TableBody>
          {(deleted.data ?? []).map((d) => (
            <TableRow key={`${d.code}/${d.deletedAt}`}>
              <TableCell><span style={{ fontFamily: 'monospace' }}>{d.code}</span> {d.name}</TableCell>
              <TableCell>{d.reason}</TableCell><TableCell>{d.requestedBy}</TableCell><TableCell>{d.approvedBy}</TableCell><TableCell>{formatDateTime(d.deletedAt)}</TableCell>
            </TableRow>
          ))}
          {deleted.data?.length === 0 && <TableRow><TableCell colSpan={5}>No account has been deleted.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}

/** Requests about one account: who asked, who decided and when (the chart's audit log). */
export function ChangeLog({ code }: { code: string }) {
  const log = useQuery({ queryKey: ['account-change-log', code], queryFn: () => api<ChangeLogEntry[]>(`/api/v1/accounting/accounts/${encodeURIComponent(code)}/change-log`) })
  return (
    <>
      <Typography variant="subtitle2" sx={{ mt: 2 }}>Requests and approvals</Typography>
      <ErrorAlert error={log.error} />
      <Table size="small" aria-label="Requests and approvals">
        <TableHead><TableRow><TableCell>Request</TableCell><TableCell>Reason</TableCell><TableCell>Requested</TableCell><TableCell>Decision</TableCell></TableRow></TableHead>
        <TableBody>
          {(log.data ?? []).map((e) => (
            <TableRow key={e.id}>
              <TableCell>{KIND_LABELS[e.kind] ?? e.kind}</TableCell><TableCell>{e.reason}</TableCell>
              <TableCell>{e.requestedBy}<Typography variant="caption" component="div" color="text.secondary">{formatDateTime(e.requestedAt)}</Typography></TableCell>
              <TableCell>{STATUS_LABELS[e.status] ?? e.status}{e.decidedBy && ` · ${e.decidedBy}`}{e.decidedAt && <Typography variant="caption" component="div" color="text.secondary">{formatDateTime(e.decidedAt)}</Typography>}</TableCell>
            </TableRow>
          ))}
          {log.data?.length === 0 && <TableRow><TableCell colSpan={4}>Loaded with the chart (upload or initial load); see the versions above.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}

/** Asks to delete an account created in error: only while nothing uses it, approved by another person (TOR 3.5). */
export function DeleteAccountDialog({ code, name, onClose }: { code: string; name: string; onClose: () => void }) {
  const check = useQuery({ queryKey: ['account-deletion-check', code], queryFn: () => api<{ deletable: boolean; blockers: string[] }>(`/api/v1/accounting/accounts/${encodeURIComponent(code)}/deletion-check`) })
  const [reason, setReason] = useState('')
  const del = useAction(() => api(`/api/v1/accounting/accounts/${encodeURIComponent(code)}/deletion`, { method: 'POST', body: { reason } }),
    [['accounts'], ['account-changes'], ['my-submissions']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Delete account {code} · {name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={check.error ?? del.error} />
        {check.data && !check.data.deletable && (
          <Alert severity="warning" sx={{ mb: 2 }}>
            This account cannot be deleted; deactivate it instead (its history stays):
            <ul style={{ margin: '4px 0 0', paddingLeft: 20 }}>{check.data.blockers.map((b) => <li key={b}>{b}</li>)}</ul>
          </Alert>
        )}
        {check.data?.deletable && (
          <>
            <Typography variant="body2" sx={{ mb: 2 }}>
              The account has never been used. The deletion goes to the Controller for approval; a copy of the account and its versions is kept.
            </Typography>
            <TextField label="Reason / authority" value={reason} onChange={(e) => setReason(e.target.value)} required multiline fullWidth />
          </>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button color="error" variant="contained" disabled={!check.data?.deletable || !reason.trim() || del.isPending}
          onClick={() => del.mutate(undefined, { onSuccess: onClose })}>Submit deletion for approval</Button>
      </DialogActions>
    </Dialog>
  )
}
