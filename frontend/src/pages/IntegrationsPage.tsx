import { Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Tab, Table, TableBody, TableCell, TableHead, TableRow, Tabs, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link as RouterLink, useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { IntegrationChannel, IntegrationMap, OutboxDetail, OutboxMessage } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDateTime, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { PickField } from '../app/PickField'
import { PcsoFeedsTab } from './PcsoFeeds'

const STATUSES = ['PENDING', 'SENDING', 'DELIVERED', 'HELD', 'DEAD']
const COLOR: Record<string, 'success' | 'warning' | 'error' | 'default' | 'info'> = { DELIVERED: 'success', HELD: 'warning', DEAD: 'error', PENDING: 'info', SENDING: 'info' }

const when = (v: string | null) => (v ? new Date(v).toLocaleString('en-PH') : '—')

/**
 * Integrations: the map of how the modules hand data to each other and which other systems the FAS exchanges data with
 * (TOR 9.1, 27.3.1, 27.3.2), then the outbox queue, each message's attempts, and the configured channels (C AD-02).
 */
export function IntegrationsPage() {
  const { can } = useSession()
  const outboxReader = can('intg:outbox:read')
  const [params, setParams] = useSearchParams()
  const [tab, setTab] = useState(params.get('tab') === 'feeds' && can('intg:feed:read') ? 3 : 0)
  const [status, setStatus] = useState('')
  const open = params.get('message')
  const list = useQuery({ queryKey: ['outbox', status], enabled: outboxReader && tab === 1,
    queryFn: () => api<OutboxMessage[]>(`/api/v1/integration/outbox${status ? `?status=${status}` : ''}`) })
  const channels = useQuery({ queryKey: ['channels'], queryFn: () => api<IntegrationChannel[]>('/api/v1/integration/channels'), enabled: outboxReader && tab === 2 })
  return (
    <>
      <PageHeader title="Integrations"
        subtitle="How each module hands its data to the others and which other systems the FAS exchanges data with, each with its last run, errors and agreement with the ledger. Messages to other systems leave through the outbox, delivered with retries and kept with every attempt." />
      <Tabs value={tab} onChange={(_, v: number) => setTab(v)} sx={{ mb: 2 }}>
        <Tab label="Integration map" />
        {outboxReader && <Tab label="Outbox" />}
        {outboxReader && <Tab label="Channels" />}
        {can('intg:feed:read') && <Tab label="PCSO system feeds" value={3} />}
      </Tabs>
      {tab === 0 && <MapTab />}
      {tab === 3 && <PcsoFeedsTab />}
      {tab === 1 && (
        <>
          <PickField size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 180, mb: 2 }}>
            <MenuItem value="">All</MenuItem>
            {STATUSES.map((s) => <MenuItem key={s} value={s}>{s}</MenuItem>)}
          </PickField>
          <ErrorAlert error={list.error} />
          <Table size="small" aria-label="Outbox messages">
            <TableHead>
              <TableRow><TableCell>Created</TableCell><TableCell>Type</TableCell><TableCell>Channel</TableCell><TableCell>Source</TableCell><TableCell>Status</TableCell><TableCell align="right">Attempts</TableCell><TableCell>Last error / next try</TableCell></TableRow>
            </TableHead>
            <TableBody>
              {(list.data ?? []).map((m) => (
                <TableRow key={m.id} hover sx={{ cursor: 'pointer' }} onClick={() => setParams({ message: m.id })}>
                  <TableCell>{when(m.createdAt)}</TableCell>
                  <TableCell>{m.messageType}</TableCell>
                  <TableCell>{m.channel}</TableCell>
                  <TableCell>{m.sourceModule} · {m.sourceRef}</TableCell>
                  <TableCell><Chip size="small" label={m.status} color={COLOR[m.status] ?? 'default'} /></TableCell>
                  <TableCell align="right">{m.attempts}</TableCell>
                  <TableCell sx={{ maxWidth: 360 }}>{m.lastError ?? ''}{m.status === 'PENDING' && m.nextAttemptAt ? ` (next ${when(m.nextAttemptAt)})` : ''}</TableCell>
                </TableRow>
              ))}
              {list.data?.length === 0 && <TableRow><TableCell colSpan={7}>No messages. Nothing leaves the FAS until PCSO approves event subscriptions (intg.event-subscriptions).</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
      {tab === 2 && (
        <>
          <Alert severity="info" sx={{ mb: 2 }}>
            Channels are set per deployment (URL and signing secret from the environment, never in the database or source code). Each message is
            signed with HMAC-SHA256 in <code>X-FAS-Signature</code>.
          </Alert>
          <ErrorAlert error={channels.error} />
          <Table size="small" aria-label="Channels">
            <TableHead><TableRow><TableCell>Channel</TableCell><TableCell>Host</TableCell><TableCell>Usable</TableCell><TableCell>Circuit</TableCell></TableRow></TableHead>
            <TableBody>
              {(channels.data ?? []).map((c) => (
                <TableRow key={c.name}>
                  <TableCell>{c.name}</TableCell>
                  <TableCell>{c.host ?? '—'}</TableCell>
                  <TableCell>{c.configured ? <Chip size="small" color="success" label="Yes" /> : <Chip size="small" color="warning" label={c.problem ?? 'No'} />}</TableCell>
                  <TableCell>{c.circuitOpen ? `Resting until ${when(c.openUntil)}` : c.consecutiveFailures > 0 ? `${c.consecutiveFailures} failure(s) in a row` : 'Closed'}</TableCell>
                </TableRow>
              ))}
              {channels.data?.length === 0 && <TableRow><TableCell colSpan={4}>No channels are configured on this server.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
      {open && <MessageDialog id={open} onClose={() => setParams({})} />}
    </>
  )
}

const FLOW_STATUS: Record<string, { label: string; color: 'success' | 'warning' | 'default' }> = {
  OK: { label: 'Working', color: 'success' }, ATTENTION: { label: 'Needs attention', color: 'warning' }, IDLE: { label: 'Not used yet', color: 'default' },
}
const CONSISTENCY: Record<string, string> = { AGREES: 'Agrees with the ledger', DIFFERS: 'Differs from the ledger', NOT_CHECKED: '—' }
const EXTERNAL_STATE: Record<string, { label: string; color: 'success' | 'info' | 'default' }> = {
  IN_USE: { label: 'In use', color: 'success' }, SIMULATED: { label: 'Demo simulator', color: 'info' }, AWAITING_PCSO: { label: 'Awaiting PCSO', color: 'default' },
}

/** The integration map (TOR 9.1): each flow between the modules and each other system, with its last run, errors and consistency. */
function MapTab() {
  const [asOf, setAsOf] = useState(today())
  const map = useQuery({ queryKey: ['integration-map', asOf], queryFn: () => api<IntegrationMap>(`/api/v1/integration/map?asOf=${asOf}`) })
  const m = map.data
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, alignItems: 'center', flexWrap: 'wrap', mb: 1 }}>
        <TextField size="small" type="date" label="Compare with the ledger as of" value={asOf} onChange={(e) => setAsOf(e.target.value)}
          slotProps={{ inputLabel: { shrink: true }, htmlInput: { max: today() } }} />
        {m && <Typography variant="body2" color="text.secondary">Activity and errors over the last {m.windowDays} days, as of {formatDateTime(m.asOf)}.{m.attention > 0 ? ` ${m.attention} need attention.` : ''}</Typography>}
      </Stack>
      <ErrorAlert error={map.error} />
      <Typography variant="h6" component="h3" sx={{ mt: 1 }}>Between the modules</Typography>
      <Table size="small" aria-label="Flows between the modules">
        <TableHead><TableRow><TableCell>From</TableCell><TableCell>To</TableCell><TableCell>How</TableCell><TableCell>Last run</TableCell><TableCell align="right">Runs</TableCell><TableCell align="right">Errors</TableCell><TableCell>Subsidiary ledger</TableCell><TableCell>State</TableCell></TableRow></TableHead>
        <TableBody>
          {(m?.flows ?? []).map((f) => (
            <TableRow key={f.code}>
              <TableCell><RouterLink to={f.screen}>{f.from}</RouterLink><Typography variant="caption" component="div" color="text.secondary">{f.data}</Typography></TableCell>
              <TableCell>{f.to}</TableCell>
              <TableCell sx={{ maxWidth: 260 }}>{f.mechanism}</TableCell>
              <TableCell>{f.lastRun ? formatDateTime(f.lastRun) : 'Never'}{f.lastRef && <Typography variant="caption" component="div" color="text.secondary">{f.lastRef}</Typography>}</TableCell>
              <TableCell align="right">{f.runs}</TableCell>
              <TableCell align="right" title={f.lastError ?? ''}>{f.errors}{f.lastError && <Typography variant="caption" component="div" color="error.main" sx={{ maxWidth: 220 }}>{f.lastError}</Typography>}</TableCell>
              <TableCell title={f.consistencyNote ?? ''}>{CONSISTENCY[f.consistency] ?? '—'}{f.consistency === 'DIFFERS' && f.difference !== null ? ` by ${f.difference.toLocaleString('en-PH', { minimumFractionDigits: 2 })}` : ''}</TableCell>
              <TableCell><Chip size="small" label={FLOW_STATUS[f.status]?.label ?? f.status} color={FLOW_STATUS[f.status]?.color ?? 'default'} /></TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      <Typography variant="h6" component="h3" sx={{ mt: 3 }}>With other systems</Typography>
      <Table size="small" aria-label="Other systems">
        <TableHead><TableRow><TableCell>System</TableCell><TableCell>Direction</TableCell><TableCell>How</TableCell><TableCell>Last activity</TableCell><TableCell align="right">Runs</TableCell><TableCell align="right">Errors</TableCell><TableCell align="right">Waiting</TableCell><TableCell>State</TableCell></TableRow></TableHead>
        <TableBody>
          {(m?.external ?? []).map((x) => (
            <TableRow key={x.code}>
              <TableCell><RouterLink to={x.screen}>{x.system}</RouterLink><Typography variant="caption" component="div" color="text.secondary">{x.data}</Typography></TableCell>
              <TableCell>{x.direction}</TableCell>
              <TableCell sx={{ maxWidth: 280 }}>{x.method}</TableCell>
              <TableCell>{x.lastActivity ? formatDateTime(x.lastActivity) : 'None yet'}</TableCell>
              <TableCell align="right">{x.runs}</TableCell>
              <TableCell align="right">{x.errors}{x.lastError && <Typography variant="caption" component="div" color="error.main" sx={{ maxWidth: 220 }}>{x.lastError}</Typography>}</TableCell>
              <TableCell align="right">{x.pending}</TableCell>
              <TableCell><Chip size="small" label={EXTERNAL_STATE[x.state]?.label ?? x.state} color={EXTERNAL_STATE[x.state]?.color ?? 'default'} />
                <Typography variant="caption" component="div" color="text.secondary" sx={{ maxWidth: 260 }}>{x.stateNote}</Typography></TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </>
  )
}

function MessageDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const { can } = useSession()
  const detail = useQuery({ queryKey: ['outbox-message', id], queryFn: () => api<OutboxDetail>(`/api/v1/integration/outbox/${id}`) })
  const [releasing, setReleasing] = useState(false)
  const release = useAction((reason: string) => api(`/api/v1/integration/outbox/${id}/release`, { method: 'POST', body: { reason } }), [['outbox'], ['outbox-message', id]])
  const m = detail.data?.message
  return (
    <Dialog open onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>{m ? `${m.messageType} to ${m.channel}` : 'Message'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={detail.error} />
        {m && detail.data && (
          <>
            <Typography variant="body2">Status <Chip size="small" label={m.status} color={COLOR[m.status] ?? 'default'} /> · created {when(m.createdAt)}{m.deliveredAt ? ` · delivered ${when(m.deliveredAt)}` : ''}</Typography>
            <Typography variant="body2" sx={{ mt: 1 }}>Source {m.sourceModule} · {m.sourceRef} · idempotency key <code>{m.idempotencyKey}</code></Typography>
            {m.lastError && <Alert severity={m.status === 'DEAD' ? 'error' : 'warning'} sx={{ mt: 2 }}>{m.lastError}</Alert>}
            <Typography variant="subtitle2" sx={{ mt: 2 }}>Attempts</Typography>
            <Table size="small" aria-label="Attempts">
              <TableHead><TableRow><TableCell>#</TableCell><TableCell>Started</TableCell><TableCell>Outcome</TableCell><TableCell>HTTP</TableCell><TableCell>Detail</TableCell></TableRow></TableHead>
              <TableBody>
                {detail.data.attempts.map((a) => (
                  <TableRow key={a.attemptNo}><TableCell>{a.attemptNo}</TableCell><TableCell>{when(a.startedAt)}</TableCell><TableCell>{a.outcome}</TableCell><TableCell>{a.httpStatus ?? '—'}</TableCell><TableCell>{a.detail}</TableCell></TableRow>
                ))}
                {detail.data.attempts.length === 0 && <TableRow><TableCell colSpan={5}>Not attempted yet.</TableCell></TableRow>}
              </TableBody>
            </Table>
            <Typography variant="subtitle2" sx={{ mt: 2 }}>Payload <Typography component="span" variant="caption">SHA-256 {detail.data.payloadSha256}</Typography></Typography>
            <Box component="pre" sx={{ p: 1, bgcolor: 'action.hover', overflow: 'auto', fontSize: 12 }}>{JSON.stringify(JSON.parse(detail.data.payload), null, 2)}</Box>
          </>
        )}
      </DialogContent>
      <DialogActions>
        {m && (m.status === 'HELD' || m.status === 'DEAD') && can('intg:outbox:admin') && <Button onClick={() => setReleasing(true)}>Release for delivery</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {releasing && (
        <ReasonDialog open title="Release message" confirmLabel="Release" busy={release.isPending} error={release.error}
          onClose={() => { release.reset(); setReleasing(false) }}
          onConfirm={(reason) => release.mutate(reason, { onSuccess: () => setReleasing(false) })} />
      )}
    </Dialog>
  )
}
