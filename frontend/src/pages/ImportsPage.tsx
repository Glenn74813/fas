import {
  Alert,
  Button,
  Card,
  CardContent,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  MenuItem,
  Stack,
  Switch,
  Tab,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  Tabs,
  TextField,
  Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api, upload } from '../api/client'
import type { ImportJob, ImportRowView, ImportTypeInfo } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, useAction } from '../app/components'
import { useSession } from '../app/session'
import { StatusChip } from './TasksPage'

export function ImportsPage() {
  const { can } = useSession()
  const [all, setAll] = useState(false)
  const types = useQuery({ queryKey: ['import-types'], queryFn: () => api<ImportTypeInfo[]>('/api/v1/imports/types') })
  const jobs = useQuery({ queryKey: ['imports', all], queryFn: () => api<ImportJob[]>(`/api/v1/imports?all=${all}`) })
  const [open, setOpen] = useState<ImportJob | null>(null)
  return (
    <>
      <PageHeader title="Imports"
        subtitle="Upload from the template, review the validation, submit for approval. Nothing is written until someone else approves; then every row is committed together, or none." />
      {can('imp:job:upload') && (types.data?.length ?? 0) > 0 && <UploadCard types={types.data ?? []} onUploaded={setOpen} />}
      <Stack direction="row" sx={{ alignItems: 'center', justifyContent: 'space-between', mt: 3, mb: 1 }}>
        <Typography variant="h6" component="h3">Upload history</Typography>
        {can('imp:job:read') && <FormControlLabel control={<Switch checked={all} onChange={(e) => setAll(e.target.checked)} />} label="Everyone's uploads" />}
      </Stack>
      <ErrorAlert error={jobs.error} />
      <Table size="small" aria-label="Upload history">
        <TableHead>
          <TableRow><TableCell>Type</TableCell><TableCell>File</TableCell><TableCell>Status</TableCell><TableCell align="right">Rows</TableCell><TableCell align="right">Valid</TableCell><TableCell align="right">Errors</TableCell><TableCell>Uploaded</TableCell><TableCell>Decided by</TableCell><TableCell /></TableRow>
        </TableHead>
        <TableBody>
          {(jobs.data ?? []).map((j) => (
            <TableRow key={j.id} hover>
              <TableCell>{j.typeCode}</TableCell><TableCell>{j.fileName}</TableCell>
              <TableCell><StatusChip status={j.status} /></TableCell>
              <TableCell align="right">{j.totalRows}</TableCell><TableCell align="right">{j.validRows}</TableCell>
              <TableCell align="right">{j.invalidRows + j.duplicateRows}</TableCell>
              <TableCell>{j.uploadedBy}, {new Date(j.uploadedAt).toLocaleString()}</TableCell>
              <TableCell>{j.decidedBy ?? ''}</TableCell>
              <TableCell><Button size="small" onClick={() => setOpen(j)}>Open</Button></TableCell>
            </TableRow>
          ))}
          {jobs.data?.length === 0 && <TableRow><TableCell colSpan={9}>No uploads yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {open && <JobDialog jobId={open.id} onClose={() => setOpen(null)} />}
    </>
  )
}

function UploadCard({ types, onUploaded }: { types: ImportTypeInfo[]; onUploaded: (job: ImportJob) => void }) {
  const [typeCode, setTypeCode] = useState(types[0]?.code ?? '')
  const [file, setFile] = useState<File | null>(null)
  const [declaredRows, setDeclaredRows] = useState('')
  const [declaredTotal, setDeclaredTotal] = useState('')
  const type = types.find((t) => t.code === typeCode)
  const send = useAction(() => {
    const form = new FormData()
    form.append('type', typeCode)
    form.append('file', file as File)
    if (declaredRows) form.append('declaredRows', declaredRows)
    if (declaredTotal) form.append('declaredTotal', declaredTotal)
    return upload<ImportJob>('/api/v1/imports', form)
  }, [['imports']])
  return (
    <Card variant="outlined" sx={{ maxWidth: 900 }}>
      <CardContent>
        <ErrorAlert error={send.error} />
        <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', alignItems: 'center' }}>
          <TextField select label="What are you uploading?" value={typeCode} onChange={(e) => setTypeCode(e.target.value)} sx={{ minWidth: 240 }}>
            {types.map((t) => <MenuItem key={t.code} value={t.code}>{t.name}</MenuItem>)}
          </TextField>
          <Button href={`/api/v1/imports/types/${typeCode}/template.xlsx`}>Excel template</Button>
          <Button href={`/api/v1/imports/types/${typeCode}/template.csv`}>CSV template</Button>
        </Stack>
        {type && (
          <Typography variant="body2" color="text.secondary" sx={{ my: 1 }}>
            Columns: {type.columns.map((c) => `${c.name}${c.required ? '*' : ''}`).join(', ')} (* required)
          </Typography>
        )}
        <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', alignItems: 'center', mt: 1 }}>
          <Button component="label" variant="outlined">
            {file ? file.name : 'Choose .xlsx or .csv'}
            <input hidden type="file" accept=".xlsx,.csv" onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
          </Button>
          <TextField label="Number of rows (control)" type="number" value={declaredRows} onChange={(e) => setDeclaredRows(e.target.value)} sx={{ width: 250, maxWidth: 250 }} />
          {type?.controlTotalColumn && (
            <TextField label={`Total of ${type.controlTotalColumn} (control)`} value={declaredTotal} onChange={(e) => setDeclaredTotal(e.target.value)} sx={{ maxWidth: 230 }} />
          )}
          <Button variant="contained" disabled={!file || send.isPending}
            onClick={() => send.mutate(undefined, { onSuccess: (job) => { setFile(null); onUploaded(job) } })}>
            Upload and validate
          </Button>
        </Stack>
      </CardContent>
    </Card>
  )
}

function JobDialog({ jobId, onClose }: { jobId: string; onClose: () => void }) {
  const job = useQuery({ queryKey: ['imports', 'job', jobId], queryFn: () => api<ImportJob>(`/api/v1/imports/${jobId}`) })
  const [filter, setFilter] = useState<'ALL' | 'INVALID' | 'DUPLICATE' | 'VALID'>('ALL')
  const rows = useQuery({
    queryKey: ['imports', 'rows', jobId, filter],
    queryFn: () => api<ImportRowView[]>(`/api/v1/imports/${jobId}/rows${filter === 'ALL' ? '' : `?status=${filter}`}`),
  })
  const [cancelling, setCancelling] = useState(false)
  const submit = useAction(() => api(`/api/v1/imports/${jobId}/submit`, { method: 'POST' }), [['imports'], ['submissions']])
  const cancel = useAction((reason: string) => api(`/api/v1/imports/${jobId}/cancel`, { method: 'POST', body: { reason } }), [['imports']])
  const j = job.data
  const columns = rows.data?.[0] ? Object.keys(rows.data[0].values) : []
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{j ? `${j.fileName}` : 'Upload'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={job.error ?? submit.error} />
        {j && (
          <>
            <Stack direction="row" sx={{ gap: 2, alignItems: 'center', mb: 2, flexWrap: 'wrap' }}>
              <StatusChip status={j.status} />
              <Typography variant="body2">{j.totalRows} rows · {j.validRows} valid · {j.invalidRows} invalid · {j.duplicateRows} duplicate</Typography>
              {j.computedTotal !== null && <Typography variant="body2">Control total {j.computedTotal}{j.declaredTotal !== null ? ` (declared ${j.declaredTotal})` : ''}</Typography>}
              {j.committedRows !== null && <Typography variant="body2" color="success.main">{j.committedRows} rows committed and reconciled</Typography>}
            </Stack>
            {j.fileErrors.length > 0 && <Alert severity="error" sx={{ mb: 2 }}>{j.fileErrors.map((e) => <div key={e}>{e}</div>)}</Alert>}
            {j.status === 'HAS_ERRORS' && (
              <Alert severity="warning" sx={{ mb: 2 }}>
                Fix the rows below in your file and upload it again; uploads with errors cannot be submitted. <a href={`/api/v1/imports/${jobId}/errors.csv`}>Download the error report</a>.
              </Alert>
            )}
            {j.decisionReason && <Alert severity="info" sx={{ mb: 2 }}>{j.decidedBy ? `${j.decidedBy}: ` : ''}{j.decisionReason}</Alert>}
            <Tabs value={filter} onChange={(_, v) => setFilter(v)} sx={{ mb: 1 }}>
              <Tab value="ALL" label="All rows" /><Tab value="INVALID" label="Invalid" /><Tab value="DUPLICATE" label="Duplicates" /><Tab value="VALID" label="Valid" />
            </Tabs>
            <Table size="small" aria-label="Rows">
              <TableHead>
                <TableRow><TableCell>Row</TableCell><TableCell>Status</TableCell>{columns.map((c) => <TableCell key={c}>{c}</TableCell>)}<TableCell>Problems</TableCell></TableRow>
              </TableHead>
              <TableBody>
                {(rows.data ?? []).slice(0, 500).map((r) => (
                  <TableRow key={r.rowNo}>
                    <TableCell>{r.rowNo}</TableCell><TableCell><StatusChip status={r.status} /></TableCell>
                    {columns.map((c) => <TableCell key={c}>{r.values[c]}</TableCell>)}
                    <TableCell sx={{ color: 'error.main' }}>{r.errors.join('; ')}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
            {(rows.data?.length ?? 0) > 500 && <Typography variant="caption">Showing the first 500 rows; the error report has all of them.</Typography>}
          </>
        )}
      </DialogContent>
      <DialogActions>
        {j && (j.status === 'VALIDATED' || j.status === 'HAS_ERRORS') && <Button color="error" onClick={() => setCancelling(true)}>Discard</Button>}
        <Button onClick={onClose}>Close</Button>
        {j?.status === 'VALIDATED' && (
          <Button variant="contained" disabled={submit.isPending} onClick={() => submit.mutate(undefined)}>Submit for approval</Button>
        )}
      </DialogActions>
      {cancelling && (
        <ReasonDialog open title="Discard this upload" confirmLabel="Discard" danger busy={cancel.isPending} error={cancel.error}
          onClose={() => setCancelling(false)} onConfirm={(reason) => cancel.mutate(reason, { onSuccess: () => { setCancelling(false); onClose() } })} />
      )}
    </Dialog>
  )
}
