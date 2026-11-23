import { Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Paper, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { ApiKeyView, IssuedKey, SystemClient } from '../api/types'
import { ErrorAlert, ReasonDialog, formatDate, formatDateTime, today, useAction } from '../app/components'

/** In {@code days} days from {@code from} (YYYY-MM-DD). */
export function plusDays(from: string, days: number): string {
  const d = new Date(`${from}T00:00:00Z`)
  d.setUTCDate(d.getUTCDate() + days)
  return d.toISOString().slice(0, 10)
}

export function keyState(k: ApiKeyView): { label: string; color: 'success' | 'default' | 'warning' } {
  if (k.status === 'REVOKED') return { label: 'Revoked', color: 'default' }
  if (k.expired) return { label: 'Expired', color: 'warning' }
  return { label: 'Active', color: 'success' }
}

/**
 * System clients (other systems calling the FAS API) and their keys (TOR 27.3.3). Roles are given to a client like to a
 * person, through Request access; a key is shown once when issued and is kept only as a hash.
 */
export function SystemClients() {
  const clients = useQuery({ queryKey: ['iam-clients'], queryFn: () => api<SystemClient[]>('/api/v1/iam/clients') })
  const [adding, setAdding] = useState(false)
  const [issueFor, setIssueFor] = useState<SystemClient | null>(null)
  const [issued, setIssued] = useState<IssuedKey | null>(null)
  const [revoking, setRevoking] = useState<ApiKeyView | null>(null)
  const revoke = useAction(({ key, reason }: { key: ApiKeyView; reason: string }) =>
    api(`/api/v1/iam/clients/keys/${key.id}/revoke`, { method: 'POST', body: { reason } }), [['iam-clients']])

  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        Another system calls the FAS API with a key in the <code>X-API-Key</code> header, or, if it is registered with its Entra service principal,
        with an access token Entra ID issues to it (OAuth 2.0 client credentials). It can do only what its roles allow; give it roles under Request
        access. To rotate a key, issue a new one, switch the system over, then revoke the old key.
      </Typography>
      <Button variant="contained" sx={{ mb: 2 }} onClick={() => setAdding(true)}>Register a system client</Button>
      <ErrorAlert error={clients.error} />
      <Stack sx={{ gap: 2 }}>
        {(clients.data ?? []).map((c) => (
          <Paper key={c.id} variant="outlined" sx={{ p: 2 }}>
            <Stack direction="row" sx={{ alignItems: 'center', gap: 1, mb: 1 }}>
              <Typography variant="subtitle1" sx={{ flexGrow: 1 }}>{c.name}</Typography>
              {c.status !== 'ACTIVE' && <Chip size="small" label="Disabled" />}
              <Button size="small" variant="outlined" disabled={c.status !== 'ACTIVE'} onClick={() => setIssueFor(c)}>Issue a key</Button>
            </Stack>
            <Table size="small" aria-label={`Keys of ${c.name}`}>
              <TableHead><TableRow><TableCell>Key</TableCell><TableCell>Begins with</TableCell><TableCell>Status</TableCell><TableCell>Issued</TableCell>
                <TableCell>Expires</TableCell><TableCell>Last used</TableCell><TableCell /></TableRow></TableHead>
              <TableBody>
                {c.keys.map((k) => {
                  const s = keyState(k)
                  return (
                    <TableRow key={k.id}>
                      <TableCell>{k.name}</TableCell>
                      <TableCell sx={{ fontFamily: 'monospace' }}>{k.prefix}…</TableCell>
                      <TableCell><Chip size="small" variant="outlined" label={s.label} color={s.color} />{k.revokeReason && <Typography variant="caption" component="div" color="text.secondary">{k.revokeReason}</Typography>}</TableCell>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(k.createdAt)}</TableCell>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(k.expiresAt)}</TableCell>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{k.lastUsedAt ? formatDateTime(k.lastUsedAt) : 'Never'}</TableCell>
                      <TableCell align="right">{k.status === 'ACTIVE' && <Button size="small" color="error" onClick={() => setRevoking(k)}>Revoke</Button>}</TableCell>
                    </TableRow>
                  )
                })}
                {c.keys.length === 0 && <TableRow><TableCell colSpan={7}>No keys yet.</TableCell></TableRow>}
              </TableBody>
            </Table>
          </Paper>
        ))}
        {clients.data?.length === 0 && <Typography>No system clients are registered.</Typography>}
      </Stack>
      {adding && <RegisterDialog onClose={() => setAdding(false)} />}
      {issueFor && <IssueDialog client={issueFor} onClose={() => setIssueFor(null)} onIssued={(k) => { setIssueFor(null); setIssued(k) }} />}
      {issued && <ShownOnceDialog issued={issued} onClose={() => setIssued(null)} />}
      {revoking && (
        <ReasonDialog open title={`Revoke the key ${revoking.name}`} description="Calls with this key are refused at once. This cannot be undone."
          confirmLabel="Revoke" danger busy={revoke.isPending} error={revoke.error}
          onClose={() => { revoke.reset(); setRevoking(null) }}
          onConfirm={(reason) => revoke.mutate({ key: revoking, reason }, { onSuccess: () => setRevoking(null) })} />
      )}
    </>
  )
}

function RegisterDialog({ onClose }: { onClose: () => void }) {
  const [name, setName] = useState('')
  const [sp, setSp] = useState('')
  const register = useAction(() => api('/api/v1/iam/clients', { method: 'POST', body: { name, servicePrincipalId: sp.trim() || null } }), [['iam-clients'], ['users']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Register a system client</DialogTitle>
      <DialogContent>
        <ErrorAlert error={register.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Name" value={name} onChange={(e) => setName(e.target.value)} required placeholder="e.g. HRIS payroll interface" />
          <TextField label="Entra service principal object ID (optional)" value={sp} onChange={(e) => setSp(e.target.value)} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!name.trim() || register.isPending} onClick={() => register.mutate(undefined, { onSuccess: onClose })}>Register</Button>
      </DialogActions>
    </Dialog>
  )
}

function IssueDialog({ client, onClose, onIssued }: { client: SystemClient; onClose: () => void; onIssued: (k: IssuedKey) => void }) {
  const [name, setName] = useState('')
  const [expiresOn, setExpiresOn] = useState(plusDays(today(), 90))
  const issue = useAction(() => api<IssuedKey>(`/api/v1/iam/clients/${client.id}/keys`, { method: 'POST', body: { name, expiresOn } }), [['iam-clients']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Issue a key for {client.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={issue.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Key name" value={name} onChange={(e) => setName(e.target.value)} required placeholder="e.g. production server" />
          <TextField type="date" label="Expires on" value={expiresOn} onChange={(e) => setExpiresOn(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} sx={{ width: 190 }} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!name.trim() || issue.isPending} onClick={() => issue.mutate(undefined, { onSuccess: onIssued })}>Issue</Button>
      </DialogActions>
    </Dialog>
  )
}

function ShownOnceDialog({ issued, onClose }: { issued: IssuedKey; onClose: () => void }) {
  const [copied, setCopied] = useState(false)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Key issued: {issued.view.name}</DialogTitle>
      <DialogContent>
        <Alert severity="warning" sx={{ mb: 2 }}>Copy the key now and give it to the system's administrator securely. It is not stored and cannot be shown again.</Alert>
        <Box component="code" aria-label="New API key" sx={{ display: 'block', p: 1.5, bgcolor: 'grey.100', borderRadius: 1, wordBreak: 'break-all', fontSize: 14 }}>{issued.key}</Box>
        <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>Expires {formatDate(issued.view.expiresAt)}.</Typography>
      </DialogContent>
      <DialogActions>
        <Button onClick={() => { void navigator.clipboard?.writeText(issued.key).then(() => setCopied(true)) }}>{copied ? 'Copied' : 'Copy'}</Button>
        <Button variant="contained" onClick={onClose}>Done</Button>
      </DialogActions>
    </Dialog>
  )
}
