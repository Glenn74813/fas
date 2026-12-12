import { Alert, Box, Button, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link as RouterLink } from 'react-router'
import { api } from '../api/client'
import type { PcsoFeed, PcsoFeedFormat, PcsoFeedRecord, PcsoFeedRun, User } from '../api/types'
import { ErrorAlert, ReasonDialog, formatDate, formatDateTime, today, useAction } from '../app/components'
import { ExportMenu } from '../app/ExportMenu'
import { PickField } from '../app/PickField'
import { useSession } from '../app/session'

const BASE = '/api/v1/integration/feeds'
const peso = (v: number | null | undefined) => (v === null || v === undefined ? '—' : `₱${v.toLocaleString('en-PH', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`)
const RUN_STATUS: Record<string, { label: string; color: 'success' | 'warning' | 'error' | 'info' }> = {
  COMPLETED: { label: 'Completed', color: 'success' }, REJECTIONS: { label: 'With rejections', color: 'warning' }, FAILED: { label: 'Failed', color: 'error' }, RUNNING: { label: 'Running', color: 'info' },
}
const RECORD_STATUS: Record<string, { label: string; color: 'success' | 'warning' | 'default' | 'info' }> = {
  POSTED: { label: 'Posted', color: 'success' }, RECORDED: { label: 'Recorded', color: 'info' }, REJECTED: { label: 'Rejected', color: 'warning' }, RESOLVED: { label: 'Closed', color: 'default' },
}
const TRIGGER: Record<string, string> = { SCHEDULED: 'Daily pull', ON_DEMAND: 'Pulled on demand', RETRY: 'Retry' }
const PERMISSION_NAME: Record<string, string> = {
  'ap:dv:create': 'prepare disbursement vouchers', 'imp:job:upload': 'upload files', 'acct:journal:create': 'prepare journal entries',
  'rev:sales:upload': 'upload sales', 'rev:prize:upload': 'upload prizes',
}

/**
 * The connectors to PCSO's own systems (increment 100; TOR 9.1, 27.3.1, 27.3.2): the Charity Sector's CSIS, the HRIS and
 * the lottery sales platform. Each pulls a day's message, checks it, posts what passes through the receiving module and
 * keeps what fails in the rejected queue, with the message's control figures reconciled per run.
 */
export function PcsoFeedsTab() {
  const { can } = useSession()
  const feeds = useQuery({ queryKey: ['pcso-feeds'], queryFn: () => api<PcsoFeed[]>(BASE) })
  const [feed, setFeed] = useState('')
  const [editing, setEditing] = useState<PcsoFeed | null>(null)
  const [pulling, setPulling] = useState<PcsoFeed | null>(null)
  const [formats, setFormats] = useState(false)
  const selected = feed || feeds.data?.[0]?.code || ''
  return (
    <>
      <ErrorAlert error={feeds.error} />
      <Stack direction="row" sx={{ gap: 2, alignItems: 'center', mb: 1 }}>
        <Typography variant="body2" color="text.secondary" sx={{ flex: 1 }}>
          Each feed is pulled once a day after its pull time, or on demand. Records are checked, posted through the receiving module by the feed's
          interface account and approved there as usual; what fails waits in the rejected queue until it is retried or closed with a reason.
        </Typography>
        <Button size="small" onClick={() => setFormats(true)}>Message formats</Button>
        <ExportMenu title="PCSO system feeds" size="small" />
      </Stack>
      <Table size="small" aria-label="PCSO system feeds">
        <TableHead><TableRow><TableCell>Feed</TableCell><TableCell>Source</TableCell><TableCell>Posts to</TableCell><TableCell>Daily pull</TableCell><TableCell>Last business date</TableCell><TableCell>Last run</TableCell><TableCell align="right">Rejected</TableCell><TableCell>Interface account</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(feeds.data ?? []).map((f) => (
            <TableRow key={f.code} selected={f.code === selected} hover onClick={() => setFeed(f.code)} sx={{ cursor: 'pointer' }}>
              <TableCell>{f.name}<Typography variant="caption" component="div" color="text.secondary">{f.systemName}</Typography></TableCell>
              <TableCell>{f.sourceKind === 'SIMULATOR' ? 'Demo simulator' : f.endpointUrl}<Typography variant="caption" component="div" color="text.secondary">{f.messageFormat}</Typography></TableCell>
              <TableCell sx={{ maxWidth: 240 }}>{f.postsTo}</TableCell>
              <TableCell>{f.enabled ? `On, from ${f.pullTime}` : 'Off (on demand only)'}</TableCell>
              <TableCell>{formatDate(f.lastBusinessDate)}</TableCell>
              <TableCell>{f.lastRunStatus ? <Chip size="small" label={RUN_STATUS[f.lastRunStatus]?.label ?? f.lastRunStatus} color={RUN_STATUS[f.lastRunStatus]?.color ?? 'default'} /> : 'Never'}
                {f.lastReconciliation && <Typography variant="caption" component="div" color={f.lastReconciliation === 'AGREES' ? 'text.secondary' : 'error.main'}>{f.lastReconciliation === 'AGREES' ? 'Totals agree' : 'Totals differ'}</Typography>}</TableCell>
              <TableCell align="right">{f.openRejected}{f.openRejected > 0 && <Typography variant="caption" component="div" color="text.secondary">{peso(f.openRejectedAmount)}</Typography>}</TableCell>
              <TableCell>{f.runAsName ?? 'Not set'}
                {f.missingPermissions.length > 0 && <Typography variant="caption" component="div" color="error.main">Cannot {f.missingPermissions.map((p) => PERMISSION_NAME[p] ?? p).join(', ')}</Typography>}</TableCell>
              <TableCell onClick={(e) => e.stopPropagation()} sx={{ whiteSpace: 'nowrap' }}>
                {can('intg:feed:run') && <Button size="small" onClick={() => setPulling(f)}>Pull</Button>}
                {can('intg:feed:manage') && <Button size="small" onClick={() => setEditing(f)}>Settings</Button>}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {feeds.data?.some((f) => f.sourceKind === 'SIMULATOR') && (
        <Alert severity="info" sx={{ mt: 1 }}>
          The demo simulators answer in the published message formats with demo outlets, hospitals and employees. Point a feed to PCSO's endpoint in its
          settings once the system's interface is available; nothing else changes.
        </Alert>
      )}
      {selected && <FeedActivity code={selected} />}
      {editing && <SettingsDialog feed={editing} onClose={() => setEditing(null)} />}
      {pulling && <PullDialog feed={pulling} onClose={() => setPulling(null)} />}
      {formats && <FormatsDialog onClose={() => setFormats(false)} />}
    </>
  )
}

function FeedActivity({ code }: { code: string }) {
  const { can } = useSession()
  const [status, setStatus] = useState('REJECTED')
  const [run, setRun] = useState<string | null>(null)
  const [closing, setClosing] = useState<PcsoFeedRecord | null>(null)
  const [showing, setShowing] = useState<PcsoFeedRecord | null>(null)
  const runs = useQuery({ queryKey: ['pcso-feed-runs', code], queryFn: () => api<PcsoFeedRun[]>(`${BASE}/runs?feed=${code}&limit=60`) })
  const records = useQuery({ queryKey: ['pcso-feed-records', code, status, run],
    queryFn: () => api<PcsoFeedRecord[]>(`${BASE}/records?feed=${code}${status ? `&status=${status}` : ''}${run ? `&run=${run}` : ''}`) })
  const invalidate = [['pcso-feeds'], ['pcso-feed-runs', code], ['pcso-feed-records']]
  const retry = useAction((ids: string[]) => api<PcsoFeedRun>(`${BASE}/${code}/retry`, { method: 'POST', body: { recordIds: ids } }), invalidate)
  const resolve = useAction((a: { id: string; reason: string }) => api(`${BASE}/records/${a.id}/resolve`, { method: 'POST', body: { reason: a.reason } }), invalidate)
  const rejected = (records.data ?? []).filter((r) => r.status === 'REJECTED' || r.targetRefused)
  return (
    <>
      <Typography variant="h6" component="h3" sx={{ mt: 3 }}>Runs</Typography>
      <ErrorAlert error={runs.error} />
      <Table size="small" aria-label="Feed runs">
        <TableHead><TableRow><TableCell>Business date</TableCell><TableCell>Started</TableCell><TableCell>How</TableCell><TableCell align="right">Received</TableCell><TableCell align="right">Posted</TableCell><TableCell align="right">Rejected</TableCell><TableCell align="right">Already received</TableCell><TableCell>Control figures</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(runs.data ?? []).map((r) => (
            <TableRow key={r.id} hover selected={r.id === run} onClick={() => setRun(r.id === run ? null : r.id)} sx={{ cursor: 'pointer' }}>
              <TableCell>{formatDate(r.businessDate)}<Typography variant="caption" component="div" color="text.secondary">{r.messageId}</Typography></TableCell>
              <TableCell>{formatDateTime(r.startedAt)}</TableCell>
              <TableCell>{TRIGGER[r.trigger] ?? r.trigger}<Typography variant="caption" component="div" color="text.secondary">{r.triggeredBy}</Typography></TableCell>
              <TableCell align="right">{r.receivedCount}<Typography variant="caption" component="div" color="text.secondary">{peso(r.receivedTotal)}</Typography></TableCell>
              <TableCell align="right">{r.postedCount}<Typography variant="caption" component="div" color="text.secondary">{peso(r.postedTotal)}</Typography></TableCell>
              <TableCell align="right">{r.rejectedCount}<Typography variant="caption" component="div" color="text.secondary">{peso(r.rejectedTotal)}</Typography></TableCell>
              <TableCell align="right">{r.duplicateCount}</TableCell>
              <TableCell sx={{ maxWidth: 260 }}>{r.reconciliation === 'AGREES' ? 'Agree' : r.reconciliation === 'DIFFERS' ? 'Differ' : '—'}
                {r.reconciliationNote && <Typography variant="caption" component="div" color={r.reconciliation === 'DIFFERS' ? 'error.main' : 'text.secondary'}>{r.reconciliationNote}</Typography>}</TableCell>
              <TableCell><Chip size="small" label={RUN_STATUS[r.status]?.label ?? r.status} color={RUN_STATUS[r.status]?.color ?? 'default'} />
                {r.errorMessage && <Typography variant="caption" component="div" color="error.main" sx={{ maxWidth: 220 }}>{r.errorMessage}</Typography>}</TableCell>
            </TableRow>
          ))}
          {runs.data?.length === 0 && <TableRow><TableCell colSpan={9}>Not pulled yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Stack direction="row" sx={{ gap: 2, alignItems: 'center', mt: 3, mb: 1 }}>
        <Typography variant="h6" component="h3" sx={{ flex: 1 }}>{status === 'REJECTED' ? 'Rejected queue' : 'Records'}{run ? ' of the selected run' : ''}</Typography>
        <TextField select size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ width: 200 }}>
          <MenuItem value="">All</MenuItem>
          {Object.entries(RECORD_STATUS).map(([k, v]) => <MenuItem key={k} value={k}>{v.label}</MenuItem>)}
        </TextField>
        {can('intg:feed:run') && rejected.length > 0 && (
          <Button variant="outlined" size="small" disabled={retry.isPending} onClick={() => retry.mutate(rejected.map((r) => r.id))}>Retry {rejected.length} after correction</Button>
        )}
      </Stack>
      <ErrorAlert error={records.error ?? retry.error} />
      {retry.data && <Alert severity={retry.data.rejectedCount > 0 ? 'warning' : 'success'} sx={{ mb: 1 }}>Retry: {retry.data.postedCount} posted, {retry.data.rejectedCount} still rejected.</Alert>}
      <Table size="small" aria-label="Feed records">
        <TableHead><TableRow><TableCell>Record</TableCell><TableCell>Business date</TableCell><TableCell>Details</TableCell><TableCell align="right">Amount</TableCell><TableCell>Status</TableCell><TableCell>Posted as</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(records.data ?? []).map((r) => (
            <TableRow key={r.id}>
              <TableCell>{r.recordTypeName}<Typography variant="caption" component="div" color="text.secondary">{r.sourceKey}</Typography></TableCell>
              <TableCell>{formatDate(r.businessDate)}</TableCell>
              <TableCell sx={{ maxWidth: 320 }}>{r.summary}
                {r.errors && <Typography variant="caption" component="div" color={r.status === 'REJECTED' ? 'error.main' : 'text.secondary'}>{r.errors}</Typography>}
                {r.resolution && <Typography variant="caption" component="div" color="text.secondary">Closed by {r.resolvedBy}: {r.resolution}</Typography>}</TableCell>
              <TableCell align="right">{peso(r.amount)}</TableCell>
              <TableCell><Chip size="small" label={RECORD_STATUS[r.status]?.label ?? r.status} color={RECORD_STATUS[r.status]?.color ?? 'default'} />
                {r.attempts > 1 && <Typography variant="caption" component="div" color="text.secondary">{r.attempts} attempts</Typography>}</TableCell>
              <TableCell>{r.targetRef ? (r.targetPath ? <RouterLink to={r.targetPath}>{r.targetRef}</RouterLink> : r.targetRef) : '—'}
                {r.targetState && <Typography variant="caption" component="div" color={r.targetRefused ? 'error.main' : 'text.secondary'}>{r.targetState}</Typography>}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>
                <Button size="small" onClick={() => setShowing(r)}>Data</Button>
                {r.status === 'REJECTED' && can('intg:feed:manage') && <Button size="small" onClick={() => setClosing(r)}>Close</Button>}
              </TableCell>
            </TableRow>
          ))}
          {records.data?.length === 0 && <TableRow><TableCell colSpan={7}>{status === 'REJECTED' ? 'Nothing is waiting in the rejected queue.' : 'No records.'}</TableCell></TableRow>}
        </TableBody>
      </Table>
      {closing && (
        <ReasonDialog open title={`Close ${closing.recordTypeName.toLowerCase()} ${closing.sourceKey}`} confirmLabel="Close without posting"
          description="The record is kept with the reason and is not posted. A corrected record from the source system is received as a new record."
          busy={resolve.isPending} error={resolve.error} onClose={() => { resolve.reset(); setClosing(null) }}
          onConfirm={(reason) => resolve.mutate({ id: closing.id, reason }, { onSuccess: () => setClosing(null) })} />
      )}
      {showing && (
        <Dialog open onClose={() => setShowing(null)} maxWidth="sm" fullWidth>
          <DialogTitle>{showing.recordTypeName} {showing.sourceKey}</DialogTitle>
          <DialogContent>
            <Table size="small" aria-label="Record data">
              <TableBody>
                {Object.entries(showing.payload).map(([k, v]) => <TableRow key={k}><TableCell sx={{ color: 'text.secondary' }}>{k}</TableCell><TableCell>{v}</TableCell></TableRow>)}
              </TableBody>
            </Table>
          </DialogContent>
          <DialogActions><Button onClick={() => setShowing(null)}>Close</Button></DialogActions>
        </Dialog>
      )}
    </>
  )
}

function PullDialog({ feed, onClose }: { feed: PcsoFeed; onClose: () => void }) {
  const yesterday = new Date(Date.now() - 86_400_000).toISOString().slice(0, 10)
  const [from, setFrom] = useState(yesterday)
  const [to, setTo] = useState(yesterday)
  const pull = useAction(() => api<PcsoFeedRun[]>(`${BASE}/${feed.code}/pull`, { method: 'POST', body: { from, to } }),
    [['pcso-feeds'], ['pcso-feed-runs', feed.code], ['pcso-feed-records'], ['integration-map']])
  return (
    <Dialog open onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>Pull {feed.name}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" sx={{ mb: 2 }}>One message per business date (at most 31). Records already received are skipped, so pulling a date again is safe.</Typography>
        <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
          <TextField size="small" type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true }, htmlInput: { max: today() } }} />
          <TextField size="small" type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true }, htmlInput: { max: today() } }} />
        </Stack>
        <ErrorAlert error={pull.error} />
        {pull.data && (
          <Table size="small" aria-label="Pull result">
            <TableHead><TableRow><TableCell>Business date</TableCell><TableCell align="right">Received</TableCell><TableCell align="right">Posted</TableCell><TableCell align="right">Rejected</TableCell><TableCell align="right">Already received</TableCell><TableCell>Control figures</TableCell></TableRow></TableHead>
            <TableBody>
              {pull.data.map((r) => (
                <TableRow key={r.id}><TableCell>{formatDate(r.businessDate)}</TableCell><TableCell align="right">{r.receivedCount}</TableCell><TableCell align="right">{r.postedCount}</TableCell>
                  <TableCell align="right">{r.rejectedCount}</TableCell><TableCell align="right">{r.duplicateCount}</TableCell>
                  <TableCell>{r.status === 'FAILED' ? r.errorMessage : r.reconciliationNote}</TableCell></TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        <Button variant="contained" disabled={pull.isPending || !from || !to} onClick={() => pull.mutate(undefined)}>Pull</Button>
      </DialogActions>
    </Dialog>
  )
}

function SettingsDialog({ feed, onClose }: { feed: PcsoFeed; onClose: () => void }) {
  const { can } = useSession()
  const users = useQuery({ queryKey: ['users'], queryFn: () => api<User[]>('/api/v1/iam/users'), enabled: can('iam:user:read') })
  const [enabled, setEnabled] = useState(feed.enabled)
  const [sourceKind, setSourceKind] = useState(feed.sourceKind)
  const [endpointUrl, setEndpointUrl] = useState(feed.endpointUrl ?? '')
  const [messageFormat, setMessageFormat] = useState(feed.messageFormat)
  const [pullTime, setPullTime] = useState(feed.pullTime)
  const [lookbackDays, setLookbackDays] = useState(feed.lookbackDays)
  const [runAs, setRunAs] = useState(feed.runAsUserId ?? '')
  const [reason, setReason] = useState('')
  const save = useAction(() => api<PcsoFeed>(`${BASE}/${feed.code}`, { method: 'PUT', body: {
    enabled, sourceKind, endpointUrl: sourceKind === 'HTTP' ? endpointUrl : null, messageFormat, pullTime, lookbackDays, runAsUserId: runAs || null, reason,
  } }), [['pcso-feeds'], ['integration-map']])
  const people = (users.data ?? []).filter((u) => u.status === 'ACTIVE').map((u) => ({ value: u.id, label: u.displayName ?? u.upn ?? u.email ?? 'User' }))
  if (feed.runAsUserId && !people.some((p) => p.value === feed.runAsUserId)) people.unshift({ value: feed.runAsUserId, label: feed.runAsName ?? 'Current account' })
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>{feed.name}: settings</DialogTitle>
      <DialogContent>
        <Stack sx={{ gap: 2, mt: 1 }}>
          <FormControlLabel control={<Checkbox checked={enabled} onChange={(e) => setEnabled(e.target.checked)} />} label="Pull every day" />
          <TextField select size="small" label="Source" value={sourceKind} onChange={(e) => setSourceKind(e.target.value as PcsoFeed['sourceKind'])}>
            {feed.simulatorAvailable && <MenuItem value="SIMULATOR">Demo simulator</MenuItem>}
            <MenuItem value="HTTP">PCSO endpoint (HTTPS)</MenuItem>
          </TextField>
          {sourceKind === 'HTTP' && <TextField size="small" label="Endpoint address" value={endpointUrl} onChange={(e) => setEndpointUrl(e.target.value)}
            helperText="The key is set per deployment (fas.integration.feeds.<feed>.api-key), never here." />}
          <TextField select size="small" label="Message format" value={messageFormat} onChange={(e) => setMessageFormat(e.target.value as PcsoFeed['messageFormat'])}>
            <MenuItem value="JSON">JSON</MenuItem><MenuItem value="CSV">CSV</MenuItem>
          </TextField>
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField size="small" type="time" label="Pull from" value={pullTime} onChange={(e) => setPullTime(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField size="small" type="number" label="Catch up at most (days)" value={lookbackDays} onChange={(e) => setLookbackDays(Number(e.target.value))} />
          </Stack>
          <PickField size="small" label="Interface account (posts the records)" value={runAs} onChange={(e) => setRunAs(e.target.value)} options={people}
            helperText="Its roles decide what it may post; approvals stay with people." />
          <TextField size="small" label="Reason" required value={reason} onChange={(e) => setReason(e.target.value)} multiline />
          <ErrorAlert error={save.error} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button>
      </DialogActions>
    </Dialog>
  )
}

function FormatsDialog({ onClose }: { onClose: () => void }) {
  const formats = useQuery({ queryKey: ['pcso-feed-formats'], queryFn: () => api<PcsoFeedFormat[]>(`${BASE}/formats`) })
  const yesterday = new Date(Date.now() - 86_400_000).toISOString().slice(0, 10)
  return (
    <Dialog open onClose={onClose} maxWidth="lg" fullWidth>
      <DialogTitle>Message formats</DialogTitle>
      <DialogContent>
        <Typography variant="body2" sx={{ mb: 2 }}>
          A message carries its ID, the system, the business date, the record count and the control total, then the records. In CSV the header lines start
          with # and the records follow under a header row. Download an example to see the layout.
        </Typography>
        <ErrorAlert error={formats.error} />
        {(formats.data ?? []).map((f) => (
          <Box key={f.feed} sx={{ mb: 3 }}>
            <Stack direction="row" sx={{ gap: 1, alignItems: 'center' }}>
              <Typography variant="h6" component="h3" sx={{ flex: 1 }}>{f.system}</Typography>
              <Button size="small" component="a" href={`${BASE}/${f.feed}/example?date=${yesterday}&format=JSON`}>Example JSON</Button>
              <Button size="small" component="a" href={`${BASE}/${f.feed}/example?date=${yesterday}&format=CSV`}>Example CSV</Button>
            </Stack>
            <Typography variant="body2" color="text.secondary">{f.direction} · {f.frequency} · {f.postsTo}</Typography>
            {f.records.map((r) => (
              <Box key={r.type} sx={{ mt: 1 }}>
                <Typography variant="subtitle2">{r.name}</Typography>
                <Typography variant="body2" color="text.secondary">{r.description}</Typography>
                <Table size="small" aria-label={`${f.system} ${r.name}`}>
                  <TableHead><TableRow><TableCell>Field</TableCell><TableCell>Kind</TableCell><TableCell>Required</TableCell><TableCell>Meaning</TableCell></TableRow></TableHead>
                  <TableBody>
                    {r.fields.map((x) => (
                      <TableRow key={x.name}><TableCell><code>{x.name}</code></TableCell><TableCell>{x.kind === 'AMOUNT' ? 'Amount' : x.kind === 'DATE' ? 'Date' : x.kind === 'CODE' ? 'Code' : 'Text'}{x.maxLength > 0 ? ` (up to ${x.maxLength})` : ''}</TableCell>
                        <TableCell>{x.required ? 'Yes' : 'No'}</TableCell><TableCell>{x.description}</TableCell></TableRow>
                    ))}
                  </TableBody>
                </Table>
              </Box>
            ))}
          </Box>
        ))}
      </DialogContent>
      <DialogActions><ExportMenu title="PCSO feed message formats" size="small" scope={() => document.querySelector('[role="dialog"]')} /><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}
