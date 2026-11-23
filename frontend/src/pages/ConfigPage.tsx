import {
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  MenuItem,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  Typography,
  Link,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link as RouterLink } from 'react-router'
import { api } from '../api/client'
import type { ConfigKey, ConfigVersion } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, today, useAction } from '../app/components'
import { useSession } from '../app/session'

const VALUE_TYPES = ['STRING', 'INTEGER', 'DECIMAL', 'BOOLEAN', 'DATE', 'JSON']
const SCOPE_TYPES = ['GLOBAL', 'ORG_UNIT', 'FUND']

export function ConfigPage() {
  const { can } = useSession()
  const keys = useQuery({ queryKey: ['config-keys'], queryFn: () => api<ConfigKey[]>('/api/v1/config/keys') })
  const pending = useQuery({ queryKey: ['config-pending'], queryFn: () => api<ConfigVersion[]>('/api/v1/config/versions') })
  const [proposeFor, setProposeFor] = useState<ConfigKey | null>(null)
  const [historyFor, setHistoryFor] = useState<ConfigKey | null>(null)
  const [defining, setDefining] = useState(false)

  return (
    <>
      <PageHeader title="Configuration"
        subtitle="PCSO rules (rates, thresholds, formats) are settings with effective dates. Each change is proposed by one person and approved by another."
        actions={can('cfg:config:define') && <Button variant="outlined" onClick={() => setDefining(true)}>Define setting</Button>} />

      <Typography variant="h6" component="h3" sx={{ mt: 1 }}>Waiting for approval</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
        Decided under <Link component={RouterLink} to="/tasks">Approvals</Link> by someone other than the proposer.
      </Typography>
      <ErrorAlert error={pending.error} />
      <Table size="small" aria-label="Pending configuration changes" sx={{ mb: 4 }}>
        <TableHead>
          <TableRow><TableCell>Setting</TableCell><TableCell>Scope</TableCell><TableCell>Value</TableCell><TableCell>Effective from</TableCell><TableCell>Reason</TableCell></TableRow>
        </TableHead>
        <TableBody>
          {(pending.data ?? []).map((v) => (
            <TableRow key={v.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{v.key}</TableCell>
              <TableCell>{v.scopeRef || 'global'}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace', wordBreak: 'break-all', minWidth: 240 }}>{v.value}</TableCell>
              <TableCell>{formatDate(v.effectiveFrom)}</TableCell>
              <TableCell>{v.proposalReason}</TableCell>
            </TableRow>
          ))}
          {pending.data?.length === 0 && <TableRow><TableCell colSpan={5}>Nothing is waiting.</TableCell></TableRow>}
        </TableBody>
      </Table>

      <Typography variant="h6" component="h3">Settings</Typography>
      <ErrorAlert error={keys.error} />
      <Table size="small" aria-label="Configuration settings">
        <TableHead>
          <TableRow><TableCell>Key</TableCell><TableCell>Description</TableCell><TableCell>Type</TableCell><TableCell>Scope</TableCell><TableCell align="right" /></TableRow>
        </TableHead>
        <TableBody>
          {(keys.data ?? []).map((k) => (
            <TableRow key={k.key}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{k.key}</TableCell>
              <TableCell>{k.description}</TableCell>
              <TableCell>{k.valueType}</TableCell>
              <TableCell>{k.scopeType}</TableCell>
              <TableCell align="right">
                <Button size="small" onClick={() => setHistoryFor(k)}>History</Button>
                {can('cfg:config:propose') && <Button size="small" onClick={() => setProposeFor(k)}>Propose value</Button>}
              </TableCell>
            </TableRow>
          ))}
          {keys.data?.length === 0 && (
            <TableRow><TableCell colSpan={5}>No settings are defined yet. PCSO-approved values are entered here; none are pre-loaded.</TableCell></TableRow>
          )}
        </TableBody>
      </Table>

      {proposeFor && <ProposeDialog configKey={proposeFor} onClose={() => setProposeFor(null)} />}
      {historyFor && <HistoryDialog configKey={historyFor} onClose={() => setHistoryFor(null)} />}
      {defining && <DefineDialog onClose={() => setDefining(false)} />}
    </>
  )
}

function ProposeDialog({ configKey, onClose }: { configKey: ConfigKey; onClose: () => void }) {
  const [form, setForm] = useState({ scopeRef: '', value: '', effectiveFrom: today(), reason: '' })
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  const propose = useAction(() => api('/api/v1/config/versions', { method: 'POST', body: { key: configKey.key, ...form } }),
    [['config-pending']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Propose a value for {configKey.key}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={propose.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Typography variant="body2" color="text.secondary">{configKey.description} · {configKey.valueType}</Typography>
          {configKey.scopeType !== 'GLOBAL' && (
            <TextField label={configKey.scopeType === 'FUND' ? 'Fund code' : 'Org unit ID'} value={form.scopeRef} onChange={set('scopeRef')} required />
          )}
          <TextField label="Value" value={form.value} onChange={set('value')} required
            multiline={configKey.valueType === 'JSON'} minRows={configKey.valueType === 'JSON' ? 4 : 1} />
          <TextField type="date" label="Effective from" value={form.effectiveFrom} onChange={set('effectiveFrom')}
            slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Reason and authority (e.g. Board Resolution no.)" value={form.reason} onChange={set('reason')} required multiline minRows={2} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={propose.isPending || !form.value || !form.reason.trim()}
          onClick={() => propose.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function HistoryDialog({ configKey, onClose }: { configKey: ConfigKey; onClose: () => void }) {
  const history = useQuery({ queryKey: ['config-history', configKey.key],
    queryFn: () => api<ConfigVersion[]>(`/api/v1/config/versions?key=${encodeURIComponent(configKey.key)}`) })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>History of {configKey.key}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={history.error} />
        <Table size="small">
          <TableHead>
            <TableRow><TableCell>Status</TableCell><TableCell>Scope</TableCell><TableCell>Value</TableCell><TableCell>From</TableCell><TableCell>To</TableCell><TableCell>Reason</TableCell></TableRow>
          </TableHead>
          <TableBody>
            {(history.data ?? []).map((v) => (
              <TableRow key={v.id}>
                <TableCell><Chip size="small" label={v.status} color={v.status === 'APPROVED' ? 'success' : 'default'} /></TableCell>
                <TableCell>{v.scopeRef || 'global'}</TableCell>
                <TableCell sx={{ fontFamily: 'monospace', wordBreak: 'break-all', minWidth: 240 }}>{v.value}</TableCell>
                <TableCell>{formatDate(v.effectiveFrom)}</TableCell><TableCell>{formatDate(v.effectiveTo)}</TableCell>
                <TableCell>{v.proposalReason}{v.decisionReason ? ` · ${v.decisionReason}` : ''}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

function DefineDialog({ onClose }: { onClose: () => void }) {
  const [form, setForm] = useState({ key: '', description: '', valueType: 'DECIMAL', scopeType: 'GLOBAL' })
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  const define = useAction(() => api('/api/v1/config/keys', { method: 'POST', body: form }), [['config-keys']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Define a setting</DialogTitle>
      <DialogContent>
        <ErrorAlert error={define.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Key" value={form.key} onChange={set('key')} helperText="Dotted lower-case name, e.g. tax.ewt.goods.rate" required />
          <TextField label="What it controls" value={form.description} onChange={set('description')} required />
          <TextField select label="Value type" value={form.valueType} onChange={set('valueType')}>
            {VALUE_TYPES.map((t) => <MenuItem key={t} value={t}>{t}</MenuItem>)}
          </TextField>
          <TextField select label="Applies per" value={form.scopeType} onChange={set('scopeType')}>
            {SCOPE_TYPES.map((t) => <MenuItem key={t} value={t}>{t}</MenuItem>)}
          </TextField>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={define.isPending || !form.key || !form.description}
          onClick={() => define.mutate(undefined, { onSuccess: onClose })}>Define</Button>
      </DialogActions>
    </Dialog>
  )
}
