import { Alert, Box, Button, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Stack, Switch, Tab, Table, TableBody, TableCell, TableHead, TableRow, Tabs, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { ArchiveBatch, ArchiveBatchCheck, ArchivedRecord, ArchivedRecordDetail, DisposalCandidate, DisposalRequest, DisposalRequestDetail, PostAuditedYear, RetentionFamily, RetentionSchedule, RetentionSeries } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, formatDateTime, today, useAction } from '../app/components'
import { PickField } from '../app/PickField'
import { PrintButton } from '../app/PrintDocument'
import { useSession } from '../app/session'
import { RetentionTab } from './OperationsRecovery'

const TABS = [
  { id: 'schedule', label: 'Retention schedule' },
  { id: 'archive', label: 'Archive' },
  { id: 'disposal', label: 'Disposal' },
  { id: 'holds', label: 'Records by year and legal holds' },
] as const

export const STATUS_NAMES: Record<string, string> = {
  PENDING_APPROVAL: 'Waiting for approval', APPROVED: 'Approved', REJECTED: 'Disapproved', WITHDRAWN: 'Withdrawn',
  ARCHIVED: 'Archived', RESTORED: 'Back in active use', DISPOSED: 'Disposed of',
}
export const METHOD_NAMES: Record<string, string> = { SHREDDING: 'Shredding', PULPING: 'Pulping', ERASURE: 'Secure erasure (electronic)' }
const STATUS_COLOR: Record<string, 'default' | 'success' | 'warning' | 'error' | 'info'> = {
  PENDING_APPROVAL: 'warning', APPROVED: 'success', REJECTED: 'error', WITHDRAWN: 'default', ARCHIVED: 'info', RESTORED: 'default', DISPOSED: 'default',
}
const peso = (v: number | null | undefined) => (v == null ? '' : v.toLocaleString('en-PH', { minimumFractionDigits: 2, maximumFractionDigits: 2 }))
const statusChip = (s: string) => <Chip size="small" variant="outlined" color={STATUS_COLOR[s] ?? 'default'} label={STATUS_NAMES[s] ?? s} />
const retentionText = (r: { permanent: boolean; retentionYears: number | null }) => (r.permanent ? 'Permanently' : `${r.retentionYears} years`)

function useSchedule() {
  return useQuery({ queryKey: ['ops-retention'], queryFn: () => api<RetentionSchedule>('/api/v1/ops/retention') })
}

/**
 * Records retention (TOR 1.13; RA 9470; NAP General Records Disposition Schedule): the approved schedule per records
 * series, the archive with its checksums, disposal under the National Archives' authority, and legal holds.
 */
export function RecordsRetentionPage() {
  const [params, setParams] = useSearchParams()
  const requested = params.get('tab')
  const tab = TABS.find((t) => t.id === requested)?.id ?? 'schedule'
  return (
    <>
      <PageHeader title="Records retention"
        actions={<PrintButton type="RECORDS_RETENTION_SCHEDULE" docRef={today()} label="Print the retention schedule" title="Records retention schedule" />}
        subtitle="Every kind of record is kept at least ten years, or permanently, under the National Archives' General Records Disposition Schedule. Records past their active period are archived with a checksum; they are disposed of only with the National Archives' authority and a second person's approval, and a record of each remains." />
      <Tabs value={tab} onChange={(_, v: string) => setParams({ tab: v })} sx={{ mb: 2 }}>
        {TABS.map((t) => <Tab key={t.id} value={t.id} label={t.label} />)}
      </Tabs>
      {tab === 'schedule' && <ScheduleTab />}
      {tab === 'archive' && <ArchiveTab />}
      {tab === 'disposal' && <DisposalTab />}
      {tab === 'holds' && <RetentionTab />}
    </>
  )
}

// --- schedule ---

function ScheduleTab() {
  const { can } = useSession()
  const schedule = useSchedule()
  const versions = useQuery({ queryKey: ['ops-retention-series'], queryFn: () => api<RetentionSeries[]>('/api/v1/ops/retention/series') })
  const audited = useQuery({ queryKey: ['ops-post-audited'], queryFn: () => api<PostAuditedYear[]>('/api/v1/ops/retention/post-audited-years') })
  const [proposing, setProposing] = useState<RetentionFamily | null>(null)
  const [history, setHistory] = useState<RetentionFamily | null>(null)
  const [recording, setRecording] = useState(false)
  const [deciding, setDeciding] = useState<{ v: RetentionSeries; action: 'approve' | 'reject' } | null>(null)
  const refresh = [['ops-retention'], ['ops-retention-series']]
  const decide = useAction(({ v, action, reason }: { v: RetentionSeries; action: string; reason: string }) =>
    action === 'approve' ? api(`/api/v1/ops/retention/series/${v.id}/approve`, { method: 'POST', body: { reason } }) : api(`/api/v1/ops/retention/series/${v.id}/reject`, { method: 'POST', body: { reason } }), refresh)
  const withdraw = useAction((v: RetentionSeries) => api(`/api/v1/ops/retention/series/${v.id}/withdraw`, { method: 'POST' }), refresh)
  const pending = (versions.data ?? []).filter((v) => v.status === 'PENDING_APPROVAL')
  return (
    <>
      <ErrorAlert error={schedule.error ?? versions.error ?? withdraw.error} />
      {pending.length > 0 && (
        <>
          <Typography variant="subtitle1" sx={{ mb: 1 }}>Rules waiting for approval</Typography>
          <Table size="small" aria-label="Rules waiting for approval" sx={{ mb: 3 }}>
            <TableHead><TableRow><TableCell>Records</TableCell><TableCell>Rule</TableCell><TableCell>From</TableCell><TableCell>Proposed</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {pending.map((v) => (
                <TableRow key={v.id}>
                  <TableCell>{v.familyName}<Typography variant="caption" component="div" color="text.secondary">{v.seriesTitle}</Typography></TableCell>
                  <TableCell>{retentionText(v)}, {v.trigger}<Typography variant="caption" component="div" color="text.secondary">{v.grdsItem} · {v.legalBasis}</Typography></TableCell>
                  <TableCell>{formatDate(v.effectiveFrom)}</TableCell>
                  <TableCell>{v.proposedBy}<Typography variant="caption" component="div" color="text.secondary">{formatDateTime(v.proposedAt)} · {v.proposalReason}</Typography></TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                    {can('ops:retention:approve') && <Button size="small" onClick={() => setDeciding({ v, action: 'approve' })}>Approve</Button>}
                    {can('ops:retention:approve') && <Button size="small" color="error" onClick={() => setDeciding({ v, action: 'reject' })}>Disapprove</Button>}
                    {can('ops:retention:manage') && <Button size="small" disabled={withdraw.isPending} onClick={() => withdraw.mutate(v)}>Withdraw</Button>}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </>
      )}
      <Table size="small" aria-label="Retention schedule">
        <TableHead>
          <TableRow><TableCell>Records</TableCell><TableCell>Records series and GRDS item</TableCell><TableCell>Kept</TableCell><TableCell>Active years</TableCell><TableCell>Settled when</TableCell><TableCell align="right">Records</TableCell><TableCell align="right">Archived</TableCell><TableCell align="right">Disposed of</TableCell><TableCell /></TableRow>
        </TableHead>
        <TableBody>
          {(schedule.data?.families ?? []).map((f) => (
            <TableRow key={f.family}>
              <TableCell>{f.name}<Typography variant="caption" component="div" color="text.secondary">{f.module}</Typography></TableCell>
              <TableCell>
                {f.rule.scheduled ? <>{f.rule.seriesTitle}<Typography variant="caption" component="div" color="text.secondary">{f.rule.grdsItem} · from {formatDate(f.rule.effectiveFrom)}</Typography></>
                  : <Typography variant="body2" color="text.secondary">No rule of its own yet: the general period applies</Typography>}
              </TableCell>
              <TableCell>{retentionText(f.rule)}<Typography variant="caption" component="div" color="text.secondary">{f.rule.trigger}{f.rule.postAuditRequired ? '; after COA post-audit' : ''}</Typography></TableCell>
              <TableCell>{f.rule.activeYears}</TableCell>
              <TableCell>{f.settledRule}<Typography variant="caption" component="div" color="text.secondary">clock starts: {f.clockRule}</Typography></TableCell>
              <TableCell align="right">{f.records.toLocaleString('en-PH')}</TableCell>
              <TableCell align="right">{f.archived.toLocaleString('en-PH')}</TableCell>
              <TableCell align="right">{f.disposed.toLocaleString('en-PH')}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                <Button size="small" onClick={() => setHistory(f)}>History</Button>
                {can('ops:retention:manage') && <Button size="small" onClick={() => setProposing(f)}>Propose a rule</Button>}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      <Stack direction="row" sx={{ alignItems: 'center', mt: 3, mb: 1 }}>
        <Typography variant="subtitle1" sx={{ flexGrow: 1 }}>Years post-audited by COA</Typography>
        {can('ops:retention:manage') && <Button variant="outlined" onClick={() => setRecording(true)}>Record a post-audited year</Button>}
      </Stack>
      <ErrorAlert error={audited.error} />
      <Table size="small" aria-label="Years post-audited by COA">
        <TableHead><TableRow><TableCell>Year</TableCell><TableCell>COA Annual Audit Report</TableCell><TableCell>Report date</TableCell><TableCell>Recorded</TableCell></TableRow></TableHead>
        <TableBody>
          {(audited.data ?? []).map((y) => (
            <TableRow key={y.year}><TableCell>{y.year}</TableCell><TableCell>{y.aarReference}{y.remarks ? ` · ${y.remarks}` : ''}</TableCell><TableCell>{formatDate(y.aarDate)}</TableCell><TableCell>{y.recordedBy} · {formatDateTime(y.recordedAt)}</TableCell></TableRow>
          ))}
          {audited.data?.length === 0 && <TableRow><TableCell colSpan={4}>No year is recorded as post-audited yet, so no financial record can be disposed of.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {proposing && <ProposeRule family={proposing} onClose={() => setProposing(null)} />}
      {history && <RuleHistory family={history} versions={(versions.data ?? []).filter((v) => v.family === history.family)} onClose={() => setHistory(null)} />}
      {recording && <RecordPostAudit onClose={() => setRecording(false)} />}
      {deciding && (
        <ReasonDialog open title={deciding.action === 'approve' ? 'Approve the retention rule' : 'Disapprove the retention rule'}
          description={`${deciding.v.familyName}: ${retentionText(deciding.v)} from ${formatDate(deciding.v.effectiveFrom)}. Someone other than the proposer decides.`}
          confirmLabel={deciding.action === 'approve' ? 'Approve' : 'Disapprove'} reasonRequired={deciding.action === 'reject'} danger={deciding.action === 'reject'}
          busy={decide.isPending} error={decide.error} onClose={() => { decide.reset(); setDeciding(null) }}
          onConfirm={(reason) => decide.mutate({ v: deciding.v, action: deciding.action, reason }, { onSuccess: () => setDeciding(null) })} />
      )}
    </>
  )
}

function RuleHistory({ family, versions, onClose }: { family: RetentionFamily; versions: RetentionSeries[]; onClose: () => void }) {
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{family.name}: retention rules</DialogTitle>
      <DialogContent>
        <Table size="small" aria-label="Retention rule versions">
          <TableHead><TableRow><TableCell>From</TableCell><TableCell>To</TableCell><TableCell>Rule</TableCell><TableCell>Status</TableCell><TableCell>Proposed / decided</TableCell></TableRow></TableHead>
          <TableBody>
            {versions.map((v) => (
              <TableRow key={v.id}>
                <TableCell>{formatDate(v.effectiveFrom)}</TableCell>
                <TableCell>{v.effectiveTo ? formatDate(v.effectiveTo) : ''}</TableCell>
                <TableCell>{v.seriesTitle}: {retentionText(v)}, {v.trigger}; active {v.activeYears} years<Typography variant="caption" component="div" color="text.secondary">{v.grdsItem} · {v.legalBasis}</Typography></TableCell>
                <TableCell>{statusChip(v.status)}</TableCell>
                <TableCell>{v.proposedBy} · {formatDateTime(v.proposedAt)}{v.decidedBy && <Typography variant="caption" component="div" color="text.secondary">{v.decidedBy} · {formatDateTime(v.decidedAt)}{v.decisionReason ? ` · ${v.decisionReason}` : ''}</Typography>}</TableCell>
              </TableRow>
            ))}
            {versions.length === 0 && <TableRow><TableCell colSpan={5}>No rule of its own yet: the general retention period applies.</TableCell></TableRow>}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

function ProposeRule({ family, onClose }: { family: RetentionFamily; onClose: () => void }) {
  const r = family.rule
  const [f, setF] = useState({
    seriesTitle: r.seriesTitle ?? family.name, grdsItem: r.grdsItem ?? '', retentionYears: String(r.retentionYears ?? 10), permanent: r.permanent,
    activeYears: String(r.activeYears), postAuditRequired: r.postAuditRequired, legalBasis: r.scheduled ? r.legalBasis : 'RA 9470; NAP General Records Disposition Schedule, General Circular No. 5, s. 2023',
    trigger: r.scheduled ? r.trigger : 'ten years after post-audit and final settlement', effectiveFrom: today(), reason: '',
  })
  const propose = useAction(() => api('/api/v1/ops/retention/series', {
    method: 'POST',
    body: { family: family.family, seriesTitle: f.seriesTitle, grdsItem: f.grdsItem, retentionYears: f.permanent ? null : Number(f.retentionYears), permanent: f.permanent,
      activeYears: Number(f.activeYears), postAuditRequired: f.postAuditRequired, legalBasis: f.legalBasis, trigger: f.trigger, effectiveFrom: f.effectiveFrom, reason: f.reason },
  }), [['ops-retention-series']])
  const tooShort = !f.permanent && Number(f.retentionYears) < 10
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Propose a retention rule: {family.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={propose.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Records series" value={f.seriesTitle} onChange={(e) => setF({ ...f, seriesTitle: e.target.value })} required />
          <TextField label="GRDS item" value={f.grdsItem} onChange={(e) => setF({ ...f, grdsItem: e.target.value })} required helperText="The item of the National Archives' General Records Disposition Schedule" />
          <FormControlLabel control={<Switch checked={f.permanent} onChange={(e) => setF({ ...f, permanent: e.target.checked })} />} label="Kept permanently" />
          {!f.permanent && <TextField label="Years kept" type="number" value={f.retentionYears} onChange={(e) => setF({ ...f, retentionYears: e.target.value })} error={tooShort} helperText={tooShort ? 'At least 10 years (TOR 1.13)' : ''} />}
          <TextField label="Years in the active database before archiving" type="number" value={f.activeYears} onChange={(e) => setF({ ...f, activeYears: e.target.value })} />
          <FormControlLabel control={<Switch checked={f.postAuditRequired} onChange={(e) => setF({ ...f, postAuditRequired: e.target.checked })} />} label="Disposed of only after COA's post-audit of the year" />
          <TextField label="When the period starts" value={f.trigger} onChange={(e) => setF({ ...f, trigger: e.target.value })} required />
          <TextField label="Legal basis" value={f.legalBasis} onChange={(e) => setF({ ...f, legalBasis: e.target.value })} required />
          <TextField label="Takes effect on" type="date" value={f.effectiveFrom} onChange={(e) => setF({ ...f, effectiveFrom: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Reason and authority" value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} multiline required />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={tooShort || !f.grdsItem.trim() || !f.reason.trim() || propose.isPending} onClick={() => propose.mutate(undefined, { onSuccess: onClose })}>Propose</Button>
      </DialogActions>
    </Dialog>
  )
}

function RecordPostAudit({ onClose }: { onClose: () => void }) {
  const [f, setF] = useState({ year: String(new Date().getFullYear() - 2), aarReference: '', aarDate: '', remarks: '' })
  const record = useAction(() => api('/api/v1/ops/retention/post-audited-years', { method: 'POST', body: { ...f, year: Number(f.year), remarks: f.remarks.trim() || null } }), [['ops-post-audited']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Record a post-audited year</DialogTitle>
      <DialogContent>
        <ErrorAlert error={record.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Year" type="number" value={f.year} onChange={(e) => setF({ ...f, year: e.target.value })} />
          <TextField label="COA Annual Audit Report" value={f.aarReference} onChange={(e) => setF({ ...f, aarReference: e.target.value })} required />
          <TextField label="Report date" type="date" value={f.aarDate} onChange={(e) => setF({ ...f, aarDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Remarks" value={f.remarks} onChange={(e) => setF({ ...f, remarks: e.target.value })} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!f.aarReference.trim() || !f.aarDate || record.isPending} onClick={() => record.mutate(undefined, { onSuccess: onClose })}>Record</Button>
      </DialogActions>
    </Dialog>
  )
}

// --- archive ---

function FamilyPicker({ value, onChange, label, all }: { value: string; onChange: (v: string) => void; label: string; all?: boolean }) {
  const schedule = useSchedule()
  return (
    <PickField size="small" label={label} value={value} onChange={(e) => onChange(e.target.value)} sx={{ minWidth: 260 }}>
      {all && <MenuItem value="">All</MenuItem>}
      {(schedule.data?.families ?? []).filter((f) => f.itemised).map((f) => <MenuItem key={f.family} value={f.family}>{f.name}</MenuItem>)}
    </PickField>
  )
}

function ArchiveTab() {
  const { can } = useSession()
  const [family, setFamily] = useState('')
  const [q, setQ] = useState({ family: '', number: '', from: '', to: '', party: '', status: '' })
  const [open, setOpen] = useState<string | null>(null)
  const [check, setCheck] = useState<ArchiveBatchCheck | null>(null)
  const batches = useQuery({ queryKey: ['ops-archive-batches'], queryFn: () => api<ArchiveBatch[]>('/api/v1/ops/archive/batches') })
  const query = new URLSearchParams(Object.entries(q).filter(([, v]) => v !== '')).toString()
  const found = useQuery({ queryKey: ['ops-archive-records', query], queryFn: () => api<ArchivedRecord[]>(`/api/v1/ops/archive/records${query ? `?${query}` : ''}`) })
  const run = useAction((f: string) => api<ArchiveBatch>('/api/v1/ops/archive/batches', { method: 'POST', body: { family: f } }), [['ops-archive-batches'], ['ops-archive-records'], ['ops-retention']])
  const verify = useAction((b: ArchiveBatch) => api<ArchiveBatchCheck>(`/api/v1/ops/archive/batches/${b.id}/verify`), [])
  return (
    <>
      {can('ops:retention:manage') && (
        <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center' }}>
          <FamilyPicker label="Records to archive" value={family} onChange={setFamily} />
          <Button variant="contained" disabled={!family || run.isPending} onClick={() => run.mutate(family)}>Archive records past their active period</Button>
        </Stack>
      )}
      <ErrorAlert error={run.error ?? batches.error ?? verify.error} />
      {run.data && <Alert severity="success" sx={{ mb: 2 }}>Batch {run.data.batchNo}: {run.data.records} records copied to the archive with their checksums.</Alert>}
      {check && (
        <Alert severity={check.intact ? 'success' : 'error'} sx={{ mb: 2 }} onClose={() => setCheck(null)}>
          {check.intact ? `Batch ${check.batchNo}: all ${check.records} copies match their checksums and the batch checksum matches.` : `Batch ${check.batchNo} was altered: ${check.altered.join(', ') || 'the batch checksum differs'}.`}
        </Alert>
      )}
      <Typography variant="subtitle1" sx={{ mb: 1 }}>Archive batches</Typography>
      <Table size="small" aria-label="Archive batches" sx={{ mb: 3 }}>
        <TableHead><TableRow><TableCell>Batch</TableCell><TableCell>Records</TableCell><TableCell>Active period ended by</TableCell><TableCell align="right">Count</TableCell><TableCell>Checksum (SHA-256)</TableCell><TableCell>Archived</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(batches.data ?? []).map((b) => (
            <TableRow key={b.id}>
              <TableCell>{b.batchNo}</TableCell><TableCell>{b.familyName}</TableCell><TableCell>{formatDate(b.cutoff)}</TableCell><TableCell align="right">{b.records}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace', fontSize: 11, maxWidth: 220, overflowWrap: 'anywhere' }}>{b.checksum}</TableCell>
              <TableCell>{b.createdBy} · {formatDateTime(b.createdAt)}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                <Button size="small" disabled={verify.isPending} onClick={() => verify.mutate(b, { onSuccess: setCheck })}>Check</Button>
                <PrintButton size="small" type="RECORDS_ARCHIVE_BATCH" docRef={b.id} label="Print list" title={`Archive transfer list ${b.batchNo}`} />
              </TableCell>
            </TableRow>
          ))}
          {batches.data?.length === 0 && <TableRow><TableCell colSpan={7}>Nothing archived yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Typography variant="subtitle1" sx={{ mb: 1 }}>Find archived records</Typography>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <FamilyPicker label="Records" all value={q.family} onChange={(v) => setQ({ ...q, family: v })} />
        <TextField size="small" label="Number" value={q.number} onChange={(e) => setQ({ ...q, number: e.target.value })} />
        <TextField size="small" label="From" type="date" value={q.from} onChange={(e) => setQ({ ...q, from: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField size="small" label="To" type="date" value={q.to} onChange={(e) => setQ({ ...q, to: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField size="small" label="Party" value={q.party} onChange={(e) => setQ({ ...q, party: e.target.value })} />
        <PickField size="small" label="Status" value={q.status} onChange={(e) => setQ({ ...q, status: e.target.value })} sx={{ minWidth: 180 }}>
          <MenuItem value="">All</MenuItem>
          {['ARCHIVED', 'RESTORED', 'DISPOSED'].map((s) => <MenuItem key={s} value={s}>{STATUS_NAMES[s]}</MenuItem>)}
        </PickField>
      </Stack>
      <ErrorAlert error={found.error} />
      <Table size="small" aria-label="Archived records">
        <TableHead><TableRow><TableCell>Number</TableCell><TableCell>Records</TableCell><TableCell>Date</TableCell><TableCell>Party</TableCell><TableCell align="right">Amount</TableCell><TableCell>Batch</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(found.data ?? []).map((r) => (
            <TableRow key={r.id} hover sx={{ cursor: 'pointer' }} onClick={() => setOpen(r.id)}>
              <TableCell>{r.number}</TableCell><TableCell>{r.familyName}</TableCell><TableCell>{formatDate(r.date)}</TableCell><TableCell>{r.party}</TableCell>
              <TableCell align="right">{peso(r.amount)}</TableCell><TableCell>{r.batchNo}</TableCell><TableCell>{statusChip(r.status)}</TableCell>
            </TableRow>
          ))}
          {found.data?.length === 0 && <TableRow><TableCell colSpan={7}>No archived records match.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {open && <ArchivedDialog id={open} onClose={() => setOpen(null)} />}
    </>
  )
}

function ArchivedDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const { can } = useSession()
  const detail = useQuery({ queryKey: ['ops-archive-record', id], queryFn: () => api<ArchivedRecordDetail>(`/api/v1/ops/archive/records/${id}`) })
  const [restoring, setRestoring] = useState(false)
  const restore = useAction((reason: string) => api(`/api/v1/ops/archive/records/${id}/restore`, { method: 'POST', body: { reason } }), [['ops-archive-record', id], ['ops-archive-records'], ['ops-retention']])
  const d = detail.data
  let pretty = d?.content ?? ''
  try { pretty = d?.content ? JSON.stringify(JSON.parse(d.content), null, 2) : '' } catch { /* shown as stored */ }
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{d ? `${d.record.familyName}: ${d.record.number ?? ''}` : 'Archived record'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={detail.error} />
        {d && (
          <>
            <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>
              {statusChip(d.record.status)}
              {d.content != null && <Chip size="small" color={d.copyIntact ? 'success' : 'error'} label={d.copyIntact ? 'Copy matches its checksum' : 'Copy altered'} />}
              {d.liveMatches != null && <Chip size="small" variant="outlined" color={d.liveMatches ? 'success' : 'warning'} label={d.liveMatches ? 'Same as the record in the books' : 'The record in the books changed since archiving'} />}
            </Stack>
            <Table size="small" aria-label="Archived record details">
              <TableBody>
                <TableRow><TableCell>Date</TableCell><TableCell>{formatDate(d.record.date)} · retention counted from {formatDate(d.record.clockDate)}</TableCell></TableRow>
                <TableRow><TableCell>Party and amount</TableCell><TableCell>{d.record.party ?? '—'} · {peso(d.record.amount) || '—'}</TableCell></TableRow>
                <TableRow><TableCell>Batch</TableCell><TableCell>{d.record.batchNo} · archived {formatDateTime(d.record.archivedAt)}</TableCell></TableRow>
                <TableRow><TableCell>Checksum (SHA-256)</TableCell><TableCell sx={{ fontFamily: 'monospace', fontSize: 11, overflowWrap: 'anywhere' }}>{d.record.checksum}</TableCell></TableRow>
                {d.restoredBy && <TableRow><TableCell>Restored</TableCell><TableCell>{d.restoredBy} · {formatDateTime(d.restoredAt)} · {d.restoreReason}</TableCell></TableRow>}
                {d.disposalRequestNo && <TableRow><TableCell>Disposed of</TableCell><TableCell>{formatDateTime(d.record.disposedAt)} · request {d.disposalRequestNo} · National Archives authority {d.napAuthority}</TableCell></TableRow>}
              </TableBody>
            </Table>
            {d.content != null
              ? <Box component="pre" aria-label="Archived copy" sx={{ mt: 2, p: 1, bgcolor: 'action.hover', overflow: 'auto', fontSize: 11, maxHeight: 320 }}>{pretty}</Box>
              : <Alert severity="info" sx={{ mt: 2 }}>The copy was cleared when the record was disposed of; its number, date, amount, checksum and the authority remain.</Alert>}
          </>
        )}
      </DialogContent>
      <DialogActions>
        {d?.record.status === 'ARCHIVED' && can('ops:retention:manage') && <Button onClick={() => setRestoring(true)}>Restore to active use</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {restoring && (
        <ReasonDialog open title="Restore to active use" description="The archived copy is checked first and kept; the record may be archived again later." confirmLabel="Restore"
          busy={restore.isPending} error={restore.error} onClose={() => { restore.reset(); setRestoring(false) }}
          onConfirm={(reason) => restore.mutate(reason, { onSuccess: () => setRestoring(false) })} />
      )}
    </Dialog>
  )
}

// --- disposal ---

function DisposalTab() {
  const { can } = useSession()
  const requests = useQuery({ queryKey: ['ops-disposals'], queryFn: () => api<DisposalRequest[]>('/api/v1/ops/disposals') })
  const [preparing, setPreparing] = useState(false)
  const [open, setOpen] = useState<DisposalRequest | null>(null)
  return (
    <>
      <Stack direction="row" sx={{ alignItems: 'center', mb: 1 }}>
        <Typography variant="body2" color="text.secondary" sx={{ flexGrow: 1 }}>
          Only archived records past their retention period, finally settled, post-audited and under no legal hold may be disposed of, with the National Archives' authority and the approval of someone other than the requester. COA's auditor is told when a disposal is approved.
        </Typography>
        {can('ops:retention:manage') && <Button variant="contained" onClick={() => setPreparing(true)}>Prepare a disposal request</Button>}
      </Stack>
      <ErrorAlert error={requests.error} />
      <Table size="small" aria-label="Disposal requests">
        <TableHead><TableRow><TableCell>Request</TableCell><TableCell>Records</TableCell><TableCell>National Archives authority</TableCell><TableCell>Method</TableCell><TableCell align="right">Count</TableCell><TableCell>Requested</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(requests.data ?? []).map((r) => (
            <TableRow key={r.id} hover sx={{ cursor: 'pointer' }} onClick={() => setOpen(r)}>
              <TableCell>{r.requestNo}</TableCell><TableCell>{r.familyName}</TableCell><TableCell>{r.napAuthorityNo} · {formatDate(r.napAuthorityDate)}</TableCell>
              <TableCell>{METHOD_NAMES[r.method] ?? r.method}</TableCell><TableCell align="right">{r.records}</TableCell><TableCell>{r.requestedBy} · {formatDateTime(r.requestedAt)}</TableCell>
              <TableCell>{statusChip(r.status)}</TableCell>
            </TableRow>
          ))}
          {requests.data?.length === 0 && <TableRow><TableCell colSpan={7}>No disposal requests.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {preparing && <PrepareDisposal onClose={() => setPreparing(false)} />}
      {open && <DisposalDialog request={open} onClose={() => setOpen(null)} />}
    </>
  )
}

function PrepareDisposal({ onClose }: { onClose: () => void }) {
  const [family, setFamily] = useState('')
  const [chosen, setChosen] = useState<string[]>([])
  const [f, setF] = useState({ napAuthorityNo: '', napAuthorityDate: '', method: 'SHREDDING', reason: '' })
  const candidates = useQuery({ queryKey: ['ops-disposal-candidates', family], enabled: !!family,
    queryFn: () => api<DisposalCandidate[]>(`/api/v1/ops/disposals/candidates?family=${encodeURIComponent(family)}`) })
  const submit = useAction(() => api<DisposalRequestDetail>('/api/v1/ops/disposals', { method: 'POST', body: { family, records: chosen, ...f } }),
    [['ops-disposals'], ['ops-disposal-candidates', family]])
  const toggle = (id: string) => setChosen(chosen.includes(id) ? chosen.filter((x) => x !== id) : [...chosen, id])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>Prepare a disposal request</DialogTitle>
      <DialogContent>
        <ErrorAlert error={submit.error ?? candidates.error} />
        <Stack direction="row" sx={{ gap: 2, mt: 1, mb: 2, flexWrap: 'wrap' }}>
          <FamilyPicker label="Records" value={family} onChange={(v) => { setFamily(v); setChosen([]) }} />
          <TextField size="small" label="National Archives authority no." value={f.napAuthorityNo} onChange={(e) => setF({ ...f, napAuthorityNo: e.target.value })} required />
          <TextField size="small" label="Authority date" type="date" value={f.napAuthorityDate} onChange={(e) => setF({ ...f, napAuthorityDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <PickField size="small" label="Method" value={f.method} onChange={(e) => setF({ ...f, method: e.target.value })} sx={{ minWidth: 200 }}>
            {Object.entries(METHOD_NAMES).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
          </PickField>
        </Stack>
        <TextField label="Reason" value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} multiline required fullWidth sx={{ mb: 2 }} />
        {family && (
          <Table size="small" aria-label="Archived records that may be disposed of">
            <TableHead><TableRow><TableCell /><TableCell>Number</TableCell><TableCell>Date</TableCell><TableCell>Party</TableCell><TableCell align="right">Amount</TableCell><TableCell>Kept until</TableCell><TableCell>May be disposed of</TableCell></TableRow></TableHead>
            <TableBody>
              {(candidates.data ?? []).map((c) => (
                <TableRow key={c.archiveId}>
                  <TableCell padding="checkbox"><Checkbox disabled={!c.eligible} checked={chosen.includes(c.archiveId)} onChange={() => toggle(c.archiveId)} slotProps={{ input: { 'aria-label': `Choose ${c.number ?? ''}` } }} /></TableCell>
                  <TableCell>{c.number}</TableCell><TableCell>{formatDate(c.date)}</TableCell><TableCell>{c.party}</TableCell><TableCell align="right">{peso(c.amount)}</TableCell>
                  <TableCell>{c.keepUntil ? formatDate(c.keepUntil) : 'Permanently'}</TableCell>
                  <TableCell>{c.eligible ? 'Yes' : c.keptBecause}</TableCell>
                </TableRow>
              ))}
              {candidates.data?.length === 0 && <TableRow><TableCell colSpan={7}>No archived records of this kind.</TableCell></TableRow>}
            </TableBody>
          </Table>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!family || chosen.length === 0 || !f.napAuthorityNo.trim() || !f.napAuthorityDate || !f.reason.trim() || submit.isPending}
          onClick={() => submit.mutate(undefined, { onSuccess: onClose })}>Submit {chosen.length} record(s) for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function DisposalDialog({ request, onClose }: { request: DisposalRequest; onClose: () => void }) {
  const { can } = useSession()
  const detail = useQuery({ queryKey: ['ops-disposal', request.id], queryFn: () => api<DisposalRequestDetail>(`/api/v1/ops/disposals/${request.id}`) })
  const refresh = [['ops-disposals'], ['ops-disposal', request.id], ['ops-archive-records'], ['ops-retention']]
  const [deciding, setDeciding] = useState<'approve' | 'reject' | null>(null)
  const decide = useAction(({ action, reason }: { action: string; reason: string }) => action === 'approve' ? api(`/api/v1/ops/disposals/${request.id}/approve`, { method: 'POST', body: { reason } }) : api(`/api/v1/ops/disposals/${request.id}/reject`, { method: 'POST', body: { reason } }), refresh)
  const withdraw = useAction(() => api(`/api/v1/ops/disposals/${request.id}/withdraw`, { method: 'POST' }), refresh)
  const r = detail.data?.request ?? request
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>Disposal request {r.requestNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={detail.error ?? withdraw.error} />
        <Typography variant="body2" sx={{ mb: 1 }}>
          {statusChip(r.status)} {r.familyName} · National Archives authority {r.napAuthorityNo} of {formatDate(r.napAuthorityDate)} · {METHOD_NAMES[r.method] ?? r.method} · {r.records} record(s), {peso(r.totalAmount)}
        </Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          Requested by {r.requestedBy}, {formatDateTime(r.requestedAt)}: {r.reason}
          {r.decidedBy && <> · {STATUS_NAMES[r.status]} by {r.decidedBy}, {formatDateTime(r.decidedAt)}{r.decisionReason ? `: ${r.decisionReason}` : ''}</>}
          {r.coaNotifiedAt && <> · COA auditor told {formatDateTime(r.coaNotifiedAt)}</>}
        </Typography>
        <Table size="small" aria-label="Records in the request">
          <TableHead><TableRow><TableCell>Number</TableCell><TableCell>Date</TableCell><TableCell>Party</TableCell><TableCell align="right">Amount</TableCell><TableCell>Checksum (SHA-256)</TableCell><TableCell>Disposed of</TableCell></TableRow></TableHead>
          <TableBody>
            {(detail.data?.items ?? []).map((i) => (
              <TableRow key={i.archiveId}>
                <TableCell>{i.number}</TableCell><TableCell>{formatDate(i.date)}</TableCell><TableCell>{i.party}</TableCell><TableCell align="right">{peso(i.amount)}</TableCell>
                <TableCell sx={{ fontFamily: 'monospace', fontSize: 11, maxWidth: 260, overflowWrap: 'anywhere' }}>{i.checksum}</TableCell>
                <TableCell>{i.disposedAt ? formatDateTime(i.disposedAt) : ''}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions>
        {r.status === 'APPROVED' && <PrintButton type="RECORDS_DISPOSAL_CERTIFICATE" docRef={r.id} label="Print the certificate of disposal" title={`Certificate of disposal ${r.requestNo}`} />}
        {r.status === 'PENDING_APPROVAL' && can('ops:retention:approve') && <Button onClick={() => setDeciding('approve')}>Approve</Button>}
        {r.status === 'PENDING_APPROVAL' && can('ops:retention:approve') && <Button color="error" onClick={() => setDeciding('reject')}>Disapprove</Button>}
        {r.status === 'PENDING_APPROVAL' && can('ops:retention:manage') && <Button disabled={withdraw.isPending} onClick={() => withdraw.mutate(undefined)}>Withdraw</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {deciding && (
        <ReasonDialog open title={deciding === 'approve' ? 'Approve the disposal' : 'Disapprove the disposal request'}
          description={deciding === 'approve' ? 'Each record is checked again. Once approved, the archived copies are cleared and cannot be restored; the tombstone of each record remains and COA\'s auditor is told.' : 'Say why the request is disapproved.'}
          confirmLabel={deciding === 'approve' ? 'Approve the disposal' : 'Disapprove'} reasonRequired={deciding === 'reject'} danger
          busy={decide.isPending} error={decide.error} onClose={() => { decide.reset(); setDeciding(null) }}
          onConfirm={(reason) => decide.mutate({ action: deciding, reason }, { onSuccess: () => setDeciding(null) })} />
      )}
    </Dialog>
  )
}
