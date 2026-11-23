import {
  Alert,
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
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { ContinuityReport, NumberSeries } from '../api/types'
import { ErrorAlert, PageHeader, useAction } from '../app/components'
import { useSession } from '../app/session'

export function NumberingPage() {
  const { can } = useSession()
  const series = useQuery({ queryKey: ['number-series'], queryFn: () => api<NumberSeries[]>('/api/v1/numbering/series') })
  const [creating, setCreating] = useState(false)
  const [continuityOf, setContinuityOf] = useState<NumberSeries | null>(null)
  return (
    <>
      <PageHeader title="Document numbering"
        subtitle="Official number series. Formats are settings approved under Configuration (numbering.<code>.format); numbers are never reused and voided numbers stay on record."
        actions={can('cfg:numbering:manage') && <Button variant="contained" onClick={() => setCreating(true)}>New series</Button>} />
      <ErrorAlert error={series.error} />
      <Table size="small" aria-label="Number series">
        <TableHead>
          <TableRow><TableCell>Code</TableCell><TableCell>Name</TableCell><TableCell>Kept per</TableCell><TableCell>Resets</TableCell><TableCell>Approved format</TableCell><TableCell align="right" /></TableRow>
        </TableHead>
        <TableBody>
          {(series.data ?? []).map((s) => (
            <TableRow key={s.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{s.code}</TableCell>
              <TableCell>{s.name}</TableCell>
              <TableCell>{s.scopeDimensions.length ? s.scopeDimensions.join(', ') : 'whole series'}</TableCell>
              <TableCell>{s.resetPolicy === 'YEARLY' ? 'Yearly' : 'Never'}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>
                {s.currentFormat ?? <Chip size="small" color="warning" label="Not approved yet" />}
              </TableCell>
              <TableCell align="right"><Button size="small" onClick={() => setContinuityOf(s)}>Continuity</Button></TableCell>
            </TableRow>
          ))}
          {series.data?.length === 0 && <TableRow><TableCell colSpan={6}>No series yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <CreateSeriesDialog onClose={() => setCreating(false)} />}
      {continuityOf && <ContinuityDialog series={continuityOf} onClose={() => setContinuityOf(null)} />}
    </>
  )
}

function CreateSeriesDialog({ onClose }: { onClose: () => void }) {
  const [form, setForm] = useState({ code: '', name: '', documentType: '', scopeDimensions: '', resetPolicy: 'YEARLY' })
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  const create = useAction(() => api('/api/v1/numbering/series', {
    method: 'POST',
    body: { ...form, scopeDimensions: form.scopeDimensions.split(',').map((d) => d.trim()).filter(Boolean) },
  }), [['number-series'], ['config-keys']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>New number series</DialogTitle>
      <DialogContent>
        <ErrorAlert error={create.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Code" value={form.code} onChange={set('code')} required helperText="e.g. DV for disbursement vouchers" />
          <TextField label="Name" value={form.name} onChange={set('name')} required />
          <TextField label="Document type" value={form.documentType} onChange={set('documentType')} required />
          <TextField label="Kept separately per (comma-separated)" value={form.scopeDimensions} onChange={set('scopeDimensions')}
            helperText="e.g. FUND for a separate series per fund (TOR 11.2). Leave empty for one series." />
          <TextField select label="Restart numbering" value={form.resetPolicy} onChange={set('resetPolicy')}>
            <MenuItem value="YEARLY">Every calendar year</MenuItem>
            <MenuItem value="NEVER">Never</MenuItem>
          </TextField>
          <Alert severity="info">After creating the series, propose its format under Configuration and have it approved before first use.</Alert>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={create.isPending} onClick={() => create.mutate(undefined, { onSuccess: onClose })}>Create</Button>
      </DialogActions>
    </Dialog>
  )
}

function ContinuityDialog({ series, onClose }: { series: NumberSeries; onClose: () => void }) {
  const [scopeKey, setScopeKey] = useState('')
  const report = useQuery({
    queryKey: ['continuity', series.code, scopeKey],
    queryFn: () => api<ContinuityReport>(`/api/v1/numbering/series/${series.code}/continuity?scopeKey=${encodeURIComponent(scopeKey)}`),
  })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Sequence continuity — {series.code}</DialogTitle>
      <DialogContent>
        <TextField label="Scope key" value={scopeKey} onChange={(e) => setScopeKey(e.target.value)} sx={{ my: 1 }}
          helperText="e.g. FUND=CHARITY;YYYY=2027 (empty for a series without scope)" />
        <ErrorAlert error={report.error} />
        {report.data && (
          <>
            <Alert severity={report.data.missing.length ? 'error' : 'success'} sx={{ mb: 2 }}>
              {report.data.issued} issued, {report.data.voided} voided
              {report.data.missing.length ? `, MISSING: ${report.data.missing.join(', ')}` : ', no gaps'}
            </Alert>
            <Table size="small">
              <TableHead><TableRow><TableCell>#</TableCell><TableCell>Number</TableCell><TableCell>Status</TableCell><TableCell>Date</TableCell><TableCell>Void reason</TableCell></TableRow></TableHead>
              <TableBody>
                {report.data.rows.map((r) => (
                  <TableRow key={r.id}>
                    <TableCell>{r.sequence}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{r.number}</TableCell>
                    <TableCell>{r.status}</TableCell><TableCell>{r.businessDate}</TableCell><TableCell>{r.voidReason ?? ''}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </>
        )}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}
