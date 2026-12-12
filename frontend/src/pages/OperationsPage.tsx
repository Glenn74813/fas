import { Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Stack, Switch, Tab, Table, TableBody, TableCell, TableHead, TableRow, Tabs, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { OpsCounts, OpsErrorDetail, OpsErrorRow, OpsTransactionRow, SecurityEvent } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, useAction } from '../app/components'
import { useSession } from '../app/session'
import { RecoveryTab, RetentionTab } from './OperationsRecovery'
import { PickField } from '../app/PickField'

const TABS = ['errors', 'transactions', 'security', 'recovery', 'retention'] as const
const SEVERITY: Record<string, 'error' | 'warning' | 'default'> = { CRITICAL: 'error', ERROR: 'error', WARNING: 'warning' }
const STATUS: Record<string, 'error' | 'warning' | 'success' | 'default' | 'info'> = { OPEN: 'error', ACKNOWLEDGED: 'warning', RESOLVED: 'success', SUCCESS: 'success', REJECTED: 'warning', FAILED: 'error' }

const when = (v: string | null) => (v ? new Date(v).toLocaleString('en-PH') : '—')

/** Builds a query string from the filled-in filters only. */
export function query(params: Record<string, string | number | boolean | undefined>): string {
  const q = Object.entries(params).filter(([, v]) => v !== undefined && v !== '').map(([k, v]) => `${k}=${encodeURIComponent(String(v))}`)
  return q.length ? `?${q.join('&')}` : ''
}

/** The error and transaction logs and the security events (TOR 27.4, 27.5.4-27.5.6; MP-16.1-05). */
export function OperationsPage() {
  const { can } = useSession()
  const [params, setParams] = useSearchParams()
  const canLogs = can('ops:log:read')
  const visible = TABS.filter((t) => (t === 'security' ? canLogs || can('iam:security:alert') : t === 'retention' ? can('ops:retention:read') : canLogs))
  const requested = params.get('tab') as (typeof TABS)[number] | null
  const tab = requested && visible.includes(requested) ? requested : visible[0]
  return (
    <>
      <PageHeader title="Operations"
        subtitle="Errors, every state-changing transaction and the security events, each with its correlation ID. Errors and security patterns alert the administrators." />
      <Tabs value={tab ?? false} onChange={(_, v: string) => setParams({ tab: v })} sx={{ mb: 2 }}>
        {visible.includes('errors') && <Tab value="errors" label="Errors" />}
        {visible.includes('transactions') && <Tab value="transactions" label="Transactions" />}
        {visible.includes('security') && <Tab value="security" label="Security events" />}
        {visible.includes('recovery') && <Tab value="recovery" label="Recovery checks" />}
        {visible.includes('retention') && <Tab value="retention" label="Retention and legal holds" />}
      </Tabs>
      {tab === 'errors' && <ErrorsTab />}
      {tab === 'transactions' && <TransactionsTab />}
      {tab === 'security' && <SecurityTab />}
      {tab === 'recovery' && <RecoveryTab />}
      {tab === 'retention' && <RetentionTab />}
    </>
  )
}

function ErrorsTab() {
  const [severity, setSeverity] = useState('')
  const [status, setStatus] = useState('OPEN')
  const [open, setOpen] = useState<string | null>(null)
  const counts = useQuery({ queryKey: ['ops-summary'], queryFn: () => api<OpsCounts>('/api/v1/ops/summary') })
  const list = useQuery({ queryKey: ['ops-errors', severity, status], queryFn: () => api<OpsErrorRow[]>(`/api/v1/ops/errors${query({ severity, status, size: 200 })}`) })
  return (
    <>
      {counts.data && (
        <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }} aria-label="Today">
          <Chip color={counts.data.openErrors ? 'error' : 'success'} label={`${counts.data.openErrors} unresolved error(s)`} />
          {counts.data.criticalOpen > 0 && <Chip color="error" variant="outlined" label={`${counts.data.criticalOpen} critical`} />}
          <Chip label={`${counts.data.transactionsToday} transaction(s) today`} />
          <Chip color={counts.data.failedToday ? 'error' : 'default'} variant="outlined" label={`${counts.data.failedToday} failed`} />
          <Chip variant="outlined" label={`${counts.data.rejectedToday} rejected`} />
        </Stack>
      )}
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        <PickField size="small" label="Severity" value={severity} onChange={(e) => setSeverity(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">All</MenuItem>
          {['CRITICAL', 'ERROR', 'WARNING'].map((s) => <MenuItem key={s} value={s}>{s}</MenuItem>)}
        </PickField>
        <PickField size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">All</MenuItem>
          {['OPEN', 'ACKNOWLEDGED', 'RESOLVED'].map((s) => <MenuItem key={s} value={s}>{s}</MenuItem>)}
        </PickField>
      </Stack>
      <ErrorAlert error={counts.error ?? list.error} />
      <Table size="small" aria-label="Error log">
        <TableHead>
          <TableRow><TableCell>When</TableCell><TableCell>Severity</TableCell><TableCell>Code</TableCell><TableCell>Source</TableCell><TableCell>Message</TableCell><TableCell>User</TableCell><TableCell>Status</TableCell></TableRow>
        </TableHead>
        <TableBody>
          {(list.data ?? []).map((e) => (
            <TableRow key={e.id} hover sx={{ cursor: 'pointer' }} onClick={() => setOpen(e.id)}>
              <TableCell>{when(e.occurredAt)}</TableCell>
              <TableCell><Chip size="small" label={e.severity} color={SEVERITY[e.severity] ?? 'default'} /></TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{e.code}</TableCell>
              <TableCell>{e.source}</TableCell>
              <TableCell sx={{ maxWidth: 380 }}>{e.message}</TableCell>
              <TableCell>{e.userName ?? '—'}</TableCell>
              <TableCell><Chip size="small" label={e.status} color={STATUS[e.status] ?? 'default'} /></TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={7}>No errors match.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {open && <ErrorDialog id={open} onClose={() => setOpen(null)} />}
    </>
  )
}

function ErrorDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const { can } = useSession()
  const detail = useQuery({ queryKey: ['ops-error', id], queryFn: () => api<OpsErrorDetail>(`/api/v1/ops/errors/${id}`) })
  const refresh = [['ops-errors'], ['ops-summary'], ['ops-error', id]]
  const acknowledge = useAction(() => api(`/api/v1/ops/errors/${id}/acknowledge`, { method: 'POST' }), refresh)
  const resolve = useAction((resolution: string) => api(`/api/v1/ops/errors/${id}/resolve`, { method: 'POST', body: { resolution } }), refresh)
  const [resolving, setResolving] = useState(false)
  const d = detail.data
  const e = d?.error
  return (
    <Dialog open onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>{e ? `${e.code} in ${e.source}` : 'Error'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={detail.error ?? acknowledge.error} />
        {e && d && (
          <>
            <Typography variant="body2"><Chip size="small" label={e.severity} color={SEVERITY[e.severity] ?? 'default'} /> <Chip size="small" label={e.status} color={STATUS[e.status] ?? 'default'} /> · {when(e.occurredAt)}</Typography>
            <Alert severity="error" sx={{ my: 2 }}>{e.message}</Alert>
            <Table size="small" aria-label="Error details">
              <TableBody>
                <TableRow><TableCell>Affected</TableCell><TableCell>{e.resource ?? '—'}</TableCell></TableRow>
                <TableRow><TableCell>Type</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{e.type ?? '—'}</TableCell></TableRow>
                <TableRow><TableCell>Action taken</TableCell><TableCell>{e.actionTaken}</TableCell></TableRow>
                <TableRow><TableCell>User / session</TableCell><TableCell>{e.userName ?? '—'} · {e.clientIp ?? '—'} · session {d.sessionRef ?? '—'}</TableCell></TableRow>
                <TableRow><TableCell>Correlation ID</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{e.correlationId ?? '—'}</TableCell></TableRow>
                <TableRow><TableCell>Environment</TableCell><TableCell>{d.environment}</TableCell></TableRow>
                {e.handledAt && <TableRow><TableCell>Handled</TableCell><TableCell>{e.handledByName} · {when(e.handledAt)}{e.resolution ? ` · ${e.resolution}` : ''}</TableCell></TableRow>}
              </TableBody>
            </Table>
            {d.stackTrace && (
              <>
                <Typography variant="subtitle2" sx={{ mt: 2 }}>Stack trace</Typography>
                <Box component="pre" aria-label="Stack trace" sx={{ p: 1, bgcolor: 'action.hover', overflow: 'auto', fontSize: 11, maxHeight: 300 }}>{d.stackTrace}</Box>
              </>
            )}
          </>
        )}
      </DialogContent>
      <DialogActions>
        {e && can('ops:error:manage') && e.status === 'OPEN' && <Button disabled={acknowledge.isPending} onClick={() => acknowledge.mutate(undefined)}>Acknowledge</Button>}
        {e && can('ops:error:manage') && e.status !== 'RESOLVED' && <Button onClick={() => setResolving(true)}>Resolve</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {resolving && (
        <ReasonDialog open title="Resolve error" description="Say what was done, for the record." confirmLabel="Resolve" reasonRequired busy={resolve.isPending} error={resolve.error}
          onClose={() => { resolve.reset(); setResolving(false) }}
          onConfirm={(r) => resolve.mutate(r, { onSuccess: () => setResolving(false) })} />
      )}
    </Dialog>
  )
}

function TransactionsTab() {
  const [status, setStatus] = useState('')
  const [transactionId, setTransactionId] = useState('')
  const [path, setPath] = useState('')
  const list = useQuery({
    queryKey: ['ops-transactions', status, transactionId, path],
    queryFn: () => api<OpsTransactionRow[]>(`/api/v1/ops/transactions${query({ status, transactionId: transactionId.trim(), path: path.trim(), size: 200 })}`),
  })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <PickField size="small" label="Outcome" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">All</MenuItem>
          {['SUCCESS', 'REJECTED', 'FAILED'].map((s) => <MenuItem key={s} value={s}>{s}</MenuItem>)}
        </PickField>
        <TextField size="small" label="Transaction ID" value={transactionId} onChange={(e) => setTransactionId(e.target.value)} sx={{ minWidth: 300 }} />
        <TextField size="small" label="Path contains" value={path} onChange={(e) => setPath(e.target.value)} />
      </Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Transaction log">
        <TableHead>
          <TableRow><TableCell>When</TableCell><TableCell>User</TableCell><TableCell>Call</TableCell><TableCell>Operation</TableCell><TableCell>Outcome</TableCell><TableCell align="right">ms</TableCell><TableCell align="right">Bytes in / out</TableCell><TableCell>Transaction ID</TableCell></TableRow>
        </TableHead>
        <TableBody>
          {(list.data ?? []).map((t) => (
            <TableRow key={t.id}>
              <TableCell>{when(t.startedAt)}</TableCell>
              <TableCell>{t.userName ?? '—'}<div style={{ fontSize: 11, opacity: 0.7 }}>{t.clientIp}</div></TableCell>
              <TableCell sx={{ fontFamily: 'monospace', fontSize: 12 }}>{t.method} {t.path}</TableCell>
              <TableCell>{t.operation ?? '—'}</TableCell>
              <TableCell><Chip size="small" label={`${t.httpStatus} ${t.status}`} color={STATUS[t.status] ?? 'default'} />{t.errorCode ? <div style={{ fontSize: 11 }}>{t.errorCode}</div> : null}</TableCell>
              <TableCell align="right">{t.durationMs}</TableCell>
              <TableCell align="right">{t.requestBytes} / {t.responseBytes}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace', fontSize: 11 }}>{t.transactionId}</TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={8}>No transactions match.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}

function SecurityTab() {
  const [days, setDays] = useState(7)
  const [alertsOnly, setAlertsOnly] = useState(false)
  const list = useQuery({ queryKey: ['ops-security', days, alertsOnly], queryFn: () => api<SecurityEvent[]>(`/api/v1/ops/security-events${query({ days, alertsOnly })}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center' }}>
        <PickField size="small" label="Period" value={days} onChange={(e) => setDays(Number(e.target.value))} sx={{ minWidth: 160 }}>
          {[1, 7, 30, 90].map((d) => <MenuItem key={d} value={d}>Last {d} day{d > 1 ? 's' : ''}</MenuItem>)}
        </PickField>
        <FormControlLabel control={<Switch checked={alertsOnly} onChange={(e) => setAlertsOnly(e.target.checked)} />} label="Alerts only" />
      </Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Security events">
        <TableHead>
          <TableRow><TableCell>When</TableCell><TableCell>Event</TableCell><TableCell>Who / from</TableCell><TableCell>Detail</TableCell><TableCell>Correlation ID</TableCell></TableRow>
        </TableHead>
        <TableBody>
          {(list.data ?? []).map((e) => (
            <TableRow key={e.seq} sx={e.alert ? { bgcolor: 'error.light', '& td': { color: 'error.contrastText' } } : undefined}>
              <TableCell>{when(e.occurredAt)}</TableCell>
              <TableCell>{e.action}{e.alert ? ' ⚑' : ''}</TableCell>
              <TableCell>{e.actorName ?? '—'} · {e.clientIp ?? '—'}</TableCell>
              <TableCell sx={{ maxWidth: 420 }}>{e.reason}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace', fontSize: 11 }}>{e.correlationId}</TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={5}>No security events in this period.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}
