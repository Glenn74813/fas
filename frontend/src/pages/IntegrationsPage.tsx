import { Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Tab, Table, TableBody, TableCell, TableHead, TableRow, Tabs, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { IntegrationChannel, OutboxDetail, OutboxMessage } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, useAction } from '../app/components'
import { useSession } from '../app/session'

const STATUSES = ['PENDING', 'SENDING', 'DELIVERED', 'HELD', 'DEAD']
const COLOR: Record<string, 'success' | 'warning' | 'error' | 'default' | 'info'> = { DELIVERED: 'success', HELD: 'warning', DEAD: 'error', PENDING: 'info', SENDING: 'info' }

const when = (v: string | null) => (v ? new Date(v).toLocaleString('en-PH') : '—')

/** Outbound integrations (C AD-02): the outbox queue, each message's attempts, and the configured channels. */
export function IntegrationsPage() {
  const [params, setParams] = useSearchParams()
  const [tab, setTab] = useState(0)
  const [status, setStatus] = useState('')
  const open = params.get('message')
  const list = useQuery({ queryKey: ['outbox', status], queryFn: () => api<OutboxMessage[]>(`/api/v1/integration/outbox${status ? `?status=${status}` : ''}`) })
  const channels = useQuery({ queryKey: ['channels'], queryFn: () => api<IntegrationChannel[]>('/api/v1/integration/channels'), enabled: tab === 1 })
  return (
    <>
      <PageHeader title="Integrations"
        subtitle="Messages to other systems leave through the outbox: stored with the change that caused them, delivered with retries, and kept with every attempt. Held and failed messages wait here for an administrator." />
      <Tabs value={tab} onChange={(_, v: number) => setTab(v)} sx={{ mb: 2 }}>
        <Tab label="Outbox" />
        <Tab label="Channels" />
      </Tabs>
      {tab === 0 && (
        <>
          <TextField select size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 180, mb: 2 }}>
            <MenuItem value="">All</MenuItem>
            {STATUSES.map((s) => <MenuItem key={s} value={s}>{s}</MenuItem>)}
          </TextField>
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
      {tab === 1 && (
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
