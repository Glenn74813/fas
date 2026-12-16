import {
  Alert,
  Box,
  Button,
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
  Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api, upload } from '../api/client'
import type { AgentMasterChange, ProviderFile, ProviderFileLayout } from '../api/types'
import { ErrorAlert, formatDate, formatDateTime, useAction } from '../app/components'
import { PickField } from '../app/PickField'
import { useSession } from '../app/session'
import { StatusChip } from './TasksPage'
import { peso } from './JournalsPage'

const UPLOAD_PERMISSIONS = ['rev:sales:upload', 'ar:remittance:upload', 'ar:agent:manage']

/** Plain words for the kind of an agent master change. */
export function agentChangeKind(kind: AgentMasterChange['kind']): string {
  return { NEW: 'Added', UPDATE: 'Changed', DEACTIVATE: 'Deactivated', REACTIVATE: 'Reactivated' }[kind] ?? kind
}

/** Plain words for where a change stands. */
export function agentChangeStatus(c: Pick<AgentMasterChange, 'status' | 'effectiveDate'>): string {
  switch (c.status) {
    case 'APPLIED': return 'In effect'
    case 'SCHEDULED': return `Takes effect ${formatDate(c.effectiveDate)}`
    case 'SUPERSEDED': return 'Replaced by a later change before its date'
    default: return 'Could not be applied'
  }
}

/**
 * Files from the lottery systems provider / Branch Operations Sector (TOR 25.1.1, 25.1.2): the demo layouts with
 * samples, the upload of the provider's own file, and the files received with the upload each became.
 */
export function ProviderFiles({ onOpenUpload }: { onOpenUpload: (importJobId: string) => void }) {
  const { can } = useSession()
  const layouts = useQuery({ queryKey: ['provider-layouts'], queryFn: () => api<ProviderFileLayout[]>('/api/v1/ar/provider-files/layouts') })
  const received = useQuery({ queryKey: ['provider-files'], queryFn: () => api<ProviderFile[]>('/api/v1/ar/provider-files') })
  const [kind, setKind] = useState('SALES')
  const [file, setFile] = useState<File | null>(null)
  const send = useAction(() => {
    const form = new FormData()
    form.append('file', file as File)
    return upload<ProviderFile>('/api/v1/ar/provider-files', form)
  }, [['provider-files'], ['imports']])
  const layout = layouts.data?.find((l) => l.kind === kind)
  const mayUpload = UPLOAD_PERMISSIONS.some((p) => can(p))
  return (
    <>
      <Typography variant="body2" sx={{ my: 1 }}>
        The lottery systems provider's sales (drawn and advance), remittance and agent master files are loaded here as the provider sends them. The whole file is
        checked first (record lengths, header and trailer, record count and control total, dates, the provider's file numbering); then it becomes an
        ordinary upload that you review and submit, and someone else approves.
      </Typography>
      {mayUpload && (
        <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', alignItems: 'center', mb: 1 }}>
          <Button variant="outlined" component="label">
            {file ? file.name : 'Choose the provider\'s file…'}
            <input hidden type="file" accept=".txt,.dat,.csv" aria-label="Provider file" onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
          </Button>
          <Button variant="contained" disabled={!file || send.isPending} onClick={() => send.mutate(undefined, { onSuccess: () => setFile(null) })}>Load file</Button>
        </Stack>
      )}
      <ErrorAlert error={send.error} />
      {send.data && (
        <Alert severity={send.data.warnings.length > 0 ? 'warning' : 'success'} sx={{ mb: 1 }}
          action={<Button color="inherit" size="small" onClick={() => onOpenUpload(send.data.importJobId)}>Review the upload</Button>}>
          {send.data.kindName} file {send.data.fileSeq} of {send.data.providerCode} loaded: {send.data.recordCount} records, control total {peso(send.data.controlTotal)}.
          {send.data.warnings.map((w) => <div key={w}>{w}</div>)}
        </Alert>
      )}

      <Typography variant="subtitle1" component="h3" sx={{ mt: 2 }}>Files received</Typography>
      <ErrorAlert error={received.error} />
      <Table size="small" aria-label="Provider files received">
        <TableHead><TableRow><TableCell>Received</TableCell><TableCell>Provider</TableCell><TableCell>File</TableCell><TableCell align="right">No.</TableCell><TableCell>Business date</TableCell><TableCell align="right">Records</TableCell><TableCell align="right">Control total</TableCell><TableCell>Upload</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(received.data ?? []).map((f) => (
            <TableRow key={f.id}>
              <TableCell>{formatDateTime(f.uploadedAt)}<Typography variant="caption" component="div" color="text.secondary">{f.uploadedBy}</Typography></TableCell>
              <TableCell>{f.providerCode}</TableCell>
              <TableCell>{f.kindName}<Typography variant="caption" component="div" color="text.secondary">{f.fileName}</Typography>
                {f.warnings.map((w) => <Typography key={w} variant="caption" component="div" color="warning.main">{w}</Typography>)}</TableCell>
              <TableCell align="right">{f.fileSeq}</TableCell><TableCell>{formatDate(f.businessDate)}</TableCell>
              <TableCell align="right">{f.recordCount}</TableCell><TableCell align="right">{peso(f.controlTotal)}</TableCell>
              <TableCell>{f.importStatus && <StatusChip status={f.importStatus} />}</TableCell>
              <TableCell>
                <Button size="small" onClick={() => onOpenUpload(f.importJobId)}>Open upload</Button>
                <Button size="small" href={`/api/v1/ar/provider-files/${f.id}/file`}>Original</Button>
              </TableCell>
            </TableRow>
          ))}
          {received.data?.length === 0 && <TableRow><TableCell colSpan={9}>No provider files yet.</TableCell></TableRow>}
        </TableBody>
      </Table>

      <Typography variant="subtitle1" component="h3" sx={{ mt: 3 }}>File layouts</Typography>
      <ErrorAlert error={layouts.error} />
      <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', alignItems: 'center', my: 1 }}>
        <PickField size="small" label="File" value={kind} onChange={(e) => setKind(e.target.value)} sx={{ minWidth: 260 }}>
          {(layouts.data ?? []).map((l) => <MenuItem key={l.kind} value={l.kind}>{l.name}</MenuItem>)}
        </PickField>
        <Button size="small" href={`/api/v1/ar/provider-files/layouts/${kind}/sample.txt`}>Sample (fixed width)</Button>
        <Button size="small" href={`/api/v1/ar/provider-files/layouts/${kind}/sample.csv`}>Sample (CSV)</Button>
      </Stack>
      {layout && (
        <>
          <Alert severity="info" sx={{ mb: 1 }}>{layout.label}</Alert>
          <Typography variant="body2" sx={{ mb: 1 }}>
            {layout.description}. UTF-8 text without tabs; fixed width (.txt or .dat) or the same fields comma-separated (.csv). Dates yyyyMMdd, amounts in
            whole centavos. One header record first, one trailer last; the trailer's control total is the sum of {layout.controlField}.
          </Typography>
          {layout.records.map((r) => (
            <Box key={r.recordType} sx={{ mb: 2 }}>
              <Typography variant="subtitle2">{r.name}: record {r.recordType}, {r.length} characters</Typography>
              <Table size="small" aria-label={`${r.name} fields`}>
                <TableHead><TableRow><TableCell>Field</TableCell><TableCell align="right">From</TableCell><TableCell align="right">Length</TableCell><TableCell>Type</TableCell><TableCell>Required</TableCell><TableCell>Fills</TableCell><TableCell>Description</TableCell></TableRow></TableHead>
                <TableBody>
                  {r.fields.map((f) => (
                    <TableRow key={f.name}><TableCell>{f.name}</TableCell><TableCell align="right">{f.start}</TableCell><TableCell align="right">{f.length}</TableCell>
                      <TableCell>{f.type}</TableCell><TableCell>{f.required ? 'Yes' : 'No'}</TableCell><TableCell>{f.fillsColumn ?? ''}</TableCell><TableCell>{f.description}</TableCell></TableRow>
                  ))}
                </TableBody>
              </Table>
            </Box>
          ))}
        </>
      )}
    </>
  )
}

/** An agent's master file history: every change with its effective date, from uploads and the screen (TOR 25.1.2). */
export function AgentHistoryDialog({ agent, onClose }: { agent: { id: string; agencyCode: string; agencyName: string }; onClose: () => void }) {
  const history = useQuery({ queryKey: ['agent-history', agent.id], queryFn: () => api<AgentMasterChange[]>(`/api/v1/ar/agents/${agent.id}/history`) })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Master file history · {agent.agencyCode} {agent.agencyName}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={history.error} />
        <Table size="small" aria-label="Agent master history">
          <TableHead><TableRow><TableCell>Effective</TableCell><TableCell>Change</TableCell><TableCell>Status</TableCell><TableCell>From</TableCell><TableCell>What changed</TableCell></TableRow></TableHead>
          <TableBody>
            {(history.data ?? []).map((c, i) => (
              <TableRow key={i}>
                <TableCell>{formatDate(c.effectiveDate)}</TableCell><TableCell>{agentChangeKind(c.kind)}</TableCell>
                <TableCell>{agentChangeStatus(c)}{c.problem && <Typography variant="caption" component="div" color="error">{c.problem}</Typography>}</TableCell>
                <TableCell>{c.source === 'UPLOAD' ? 'Master file upload' : 'Screen'}<Typography variant="caption" component="div" color="text.secondary">{formatDateTime(c.recordedAt)}</Typography></TableCell>
                <TableCell>{c.changes.map((f) => <div key={f.field}>{f.label}: {f.before ? `${f.before} → ` : ''}{f.after || '(blank)'}</div>)}</TableCell>
              </TableRow>
            ))}
            {history.data?.length === 0 && <TableRow><TableCell colSpan={5}>No changes recorded since the history began (increment 181); earlier changes are in the audit trail.</TableCell></TableRow>}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}
