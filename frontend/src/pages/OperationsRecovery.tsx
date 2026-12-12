import { Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { IntegrityRun, LegalHold, RetentionSchedule } from '../api/types'
import { ErrorAlert, ReasonDialog, formatDateTime, useAction } from '../app/components'
import { useSession } from '../app/session'
import { PickField } from '../app/PickField'

/** Recovery checks (MP 19-04): after a restore or an outage, run every module's consistency checks before users carry on. */
export function RecoveryTab() {
  const [run, setRun] = useState<IntegrityRun | null>(null)
  const go = useAction(() => api<IntegrityRun>('/api/v1/ops/integrity-checks', { method: 'POST' }), [])
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        These checks also run every night; problems they find appear under Errors. Run them now after a restore, a failover or an outage.
      </Typography>
      <Button variant="contained" disabled={go.isPending} onClick={() => go.mutate(undefined, { onSuccess: setRun })}>Run the checks now</Button>
      <ErrorAlert error={go.error} />
      {run && (
        <>
          <Alert severity={run.failed ? 'warning' : 'success'} sx={{ my: 2 }}>
            {run.failed ? `${run.failed} of ${run.results.length} checks found something` : `All ${run.results.length} checks passed`} · {formatDateTime(run.at)}
          </Alert>
          <Table size="small" aria-label="Recovery checks">
            <TableHead><TableRow><TableCell>Area</TableCell><TableCell>Check</TableCell><TableCell>Result</TableCell><TableCell>What to do</TableCell></TableRow></TableHead>
            <TableBody>
              {run.results.map((r) => (
                <TableRow key={r.code}>
                  <TableCell>{r.area}</TableCell>
                  <TableCell>{r.description}</TableCell>
                  <TableCell>
                    <Chip size="small" variant="outlined" color={r.passed ? 'success' : 'warning'} label={r.passed ? 'Passed' : r.error ? 'Could not run' : `${r.problems} found`} />
                    {r.examples.length > 0 && <Typography variant="caption" component="div" color="text.secondary">e.g. {r.examples.join('; ')}</Typography>}
                    {r.error && <Typography variant="caption" component="div" color="error">{r.error}</Typography>}
                  </TableCell>
                  <TableCell>{r.passed ? '' : r.remedy}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}

/** Records retention and legal holds (MP 19-06): nothing is deleted; held records are never offloaded. */
export function RetentionTab() {
  const { can } = useSession()
  const schedule = useQuery({ queryKey: ['ops-retention'], queryFn: () => api<RetentionSchedule>('/api/v1/ops/retention') })
  const holds = useQuery({ queryKey: ['ops-holds'], queryFn: () => api<LegalHold[]>('/api/v1/ops/legal-holds') })
  const [placing, setPlacing] = useState(false)
  const [releasing, setReleasing] = useState<LegalHold | null>(null)
  const release = useAction(({ hold, reason }: { hold: LegalHold; reason: string }) =>
    api(`/api/v1/ops/legal-holds/${hold.id}/release`, { method: 'POST', body: { reason } }), [['ops-holds'], ['ops-retention']])
  const s = schedule.data
  const names = new Map((s?.families ?? []).map((f) => [f.family, f.name]))
  return (
    <>
      <ErrorAlert error={schedule.error ?? holds.error} />
      {s && (
        <Alert severity={s.retentionSet ? 'info' : 'warning'} sx={{ mb: 2 }}>
          {s.scheduledSeries} kinds of record follow their own approved rule; the others are kept {s.effectiveYears} years{s.retentionSet ? ' (approved setting)' : ': no general retention period is approved yet, so the legal minimum of 10 years applies'}.
          Nothing is ever deleted: years past retention are archived and, with the National Archives' authority and a second person's approval, disposed of under Records retention, which keeps a record of each.
        </Alert>
      )}
      <Table size="small" aria-label="Retention schedule" sx={{ mb: 3 }}>
        <TableHead><TableRow><TableCell>Records</TableCell><TableCell>Year</TableCell><TableCell align="right">Records</TableCell><TableCell>Kept through</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(s?.families ?? []).flatMap((f) => f.years.map((y, k) => (
            <TableRow key={`${f.family}-${y.year}`}>
              <TableCell>{k === 0 ? f.name : ''}</TableCell>
              <TableCell>{y.year}</TableCell>
              <TableCell align="right">{y.records.toLocaleString('en-PH')}</TableCell>
              <TableCell>{y.keepThrough ?? 'Permanently'}</TableCell>
              <TableCell>{y.held ? <Chip size="small" color="warning" variant="outlined" label="Legal hold" /> : y.eligible ? <Chip size="small" variant="outlined" label="Past retention" /> : 'Kept'}</TableCell>
            </TableRow>
          )))}
        </TableBody>
      </Table>
      <Stack direction="row" sx={{ alignItems: 'center', mb: 1 }}>
        <Typography variant="subtitle1" sx={{ flexGrow: 1 }}>Legal holds</Typography>
        {can('ops:retention:hold') && <Button variant="outlined" onClick={() => setPlacing(true)}>Place a legal hold</Button>}
      </Stack>
      <Table size="small" aria-label="Legal holds">
        <TableHead><TableRow><TableCell>Records</TableCell><TableCell>Reason and authority</TableCell><TableCell>Placed</TableCell><TableCell>Released</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(holds.data ?? []).map((h) => (
            <TableRow key={h.id}>
              <TableCell>{names.get(h.family) ?? h.family}{h.recordRef ? ` · ${h.recordRef}` : ' · all'}</TableCell>
              <TableCell>{h.reason}<Typography variant="caption" component="div" color="text.secondary">{h.authority}</Typography></TableCell>
              <TableCell>{h.placedBy}<Typography variant="caption" component="div" color="text.secondary">{formatDateTime(h.placedAt)}</Typography></TableCell>
              <TableCell>{h.releasedAt ? <>{h.releasedBy}<Typography variant="caption" component="div" color="text.secondary">{formatDateTime(h.releasedAt)} · {h.releaseReason}</Typography></> : 'In force'}</TableCell>
              <TableCell align="right">{!h.releasedAt && can('ops:retention:hold') && <Button size="small" onClick={() => setReleasing(h)}>Release</Button>}</TableCell>
            </TableRow>
          ))}
          {holds.data?.length === 0 && <TableRow><TableCell colSpan={5}>No legal holds.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {placing && <PlaceHold families={s?.families.map((f) => ({ code: f.family, name: f.name })) ?? []} onClose={() => setPlacing(false)} />}
      {releasing && (
        <ReasonDialog open title="Release the legal hold" description="Someone other than the person who placed it releases a hold." confirmLabel="Release"
          busy={release.isPending} error={release.error} onClose={() => { release.reset(); setReleasing(null) }}
          onConfirm={(reason) => release.mutate({ hold: releasing, reason }, { onSuccess: () => setReleasing(null) })} />
      )}
    </>
  )
}

function PlaceHold({ families, onClose }: { families: { code: string; name: string }[]; onClose: () => void }) {
  const [f, setF] = useState({ family: families[0]?.code ?? '', recordRef: '', reason: '', authority: '' })
  const place = useAction(() => api('/api/v1/ops/legal-holds', { method: 'POST', body: { ...f, recordRef: f.recordRef.trim() || null } }), [['ops-holds'], ['ops-retention']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Place a legal hold</DialogTitle>
      <DialogContent>
        <ErrorAlert error={place.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField label="Records" value={f.family} onChange={(e) => setF({ ...f, family: e.target.value })}>
            {families.map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}
          </PickField>
          <TextField label="One record (optional; blank holds them all)" value={f.recordRef} onChange={(e) => setF({ ...f, recordRef: e.target.value })} />
          <TextField label="Reason" value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} multiline required />
          <TextField label="Authority (e.g. COA notice, court order)" value={f.authority} onChange={(e) => setF({ ...f, authority: e.target.value })} required />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!f.family || !f.reason.trim() || !f.authority.trim() || place.isPending} onClick={() => place.mutate(undefined, { onSuccess: onClose })}>Place hold</Button>
      </DialogActions>
    </Dialog>
  )
}
