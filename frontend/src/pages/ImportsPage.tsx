import {
  Alert,
  Box,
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
import { Link as RouterLink } from 'react-router'
import { api, upload } from '../api/client'
import type { ImportJob, ImportRowView, ImportTypeInfo, StoredFile, UploadFormat, UploadHistoryPage, UploadRecords } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDateTime, readableCode, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { StatusChip } from './TasksPage'
import { PickField } from '../app/PickField'
import { ProviderFiles } from './ProviderFiles'

const STATUSES: { value: string; label: string }[] = [
  { value: 'VALIDATED', label: 'Validated, not yet submitted' }, { value: 'HAS_ERRORS', label: 'Has errors' }, { value: 'FILE_REJECTED', label: 'File rejected' },
  { value: 'PENDING_APPROVAL', label: 'Awaiting approval' }, { value: 'COMMITTED', label: 'Committed' }, { value: 'REJECTED', label: 'Disapproved or returned' },
  { value: 'CANCELLED', label: 'Discarded' }, { value: 'MISMATCH', label: 'Reconciliation difference' },
]

const channelName = (c: string | null | undefined) => (c === 'API' ? 'API batch' : 'File')

/** The history filter as query parameters (TOR 9.2). */
export function historyQuery(f: { type: string; uploader: string; from: string; to: string; status: string; channel: string; text: string; everyone: boolean }): string {
  const q = new URLSearchParams()
  for (const [k, v] of Object.entries(f)) {
    if (typeof v === 'boolean') q.set(k, String(v))
    else if (v.trim() !== '') q.set(k, v.trim())
  }
  return q.toString()
}

export function ImportsPage() {
  const { can } = useSession()
  const [tab, setTab] = useState<'history' | 'formats' | 'files' | 'provider'>('history')
  const types = useQuery({ queryKey: ['import-types'], queryFn: () => api<ImportTypeInfo[]>('/api/v1/imports/types') })
  const [open, setOpen] = useState<ImportJob | null>(null)
  return (
    <>
      <PageHeader title="Imports"
        subtitle="Upload from the template with the details of the file, review the validation, submit for approval. Nothing is written until someone else approves; then every row is committed together, or none. Every upload stays in the history with its original file." />
      {can('imp:job:upload') && (types.data?.length ?? 0) > 0 && <UploadCard types={types.data ?? []} onUploaded={setOpen} />}
      <Tabs value={tab} onChange={(_, v: 'history' | 'formats' | 'files' | 'provider') => setTab(v)} sx={{ mt: 3, mb: 1 }}>
        <Tab value="history" label="Upload history" />
        <Tab value="formats" label="Required formats" />
        {can('imp:job:read') && <Tab value="files" label="Other uploaded files" />}
        {['rev:sales:upload', 'ar:remittance:upload', 'ar:agent:manage'].some((p) => can(p)) && <Tab value="provider" label="Lottery provider files" />}
      </Tabs>
      {tab === 'history' && (
        <>
          <UploadHistory types={types.data ?? []} onOpen={setOpen} />
          {can('imp:job:read') && <ReconciliationExceptions onOpen={setOpen} />}
        </>
      )}
      {tab === 'formats' && <RequiredFormats types={types.data ?? []} />}
      {tab === 'files' && <OtherFiles />}
      {tab === 'provider' && <ProviderFiles onOpenUpload={(id) => setOpen({ id } as ImportJob)} />}
      {open && <JobDialog jobId={open.id} onClose={() => setOpen(null)} />}
    </>
  )
}

/** Every upload, filtered by type, uploader, dates, status, channel and text, with Excel and CSV export (TOR 9.2). */
function UploadHistory({ types, onOpen }: { types: ImportTypeInfo[]; onOpen: (job: ImportJob) => void }) {
  const { can } = useSession()
  const [f, setF] = useState({ type: '', uploader: '', from: '', to: '', status: '', channel: '', text: '', everyone: false })
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const query = historyQuery(f)
  const jobs = useQuery({ queryKey: ['imports', 'history', query], queryFn: () => api<UploadHistoryPage>(`/api/v1/imports/history?${query}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 1.5, flexWrap: 'wrap', alignItems: 'center', my: 1 }}>
        <PickField size="small" label="Type" value={f.type} onChange={set('type')} sx={{ minWidth: 200 }}>
          <MenuItem value="">All types</MenuItem>
          {types.map((t) => <MenuItem key={t.code} value={t.code}>{t.name}</MenuItem>)}
        </PickField>
        <PickField size="small" label="Status" value={f.status} onChange={set('status')} sx={{ minWidth: 180 }}>
          <MenuItem value="">Any status</MenuItem>
          {STATUSES.map((s) => <MenuItem key={s.value} value={s.value}>{s.label}</MenuItem>)}
        </PickField>
        <PickField size="small" label="Received as" value={f.channel} onChange={set('channel')} sx={{ minWidth: 140 }}>
          <MenuItem value="">File or API</MenuItem><MenuItem value="FILE">File</MenuItem><MenuItem value="API">API batch</MenuItem>
        </PickField>
        <TextField size="small" type="date" label="From" value={f.from} onChange={set('from')} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField size="small" type="date" label="To" value={f.to} onChange={set('to')} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField size="small" label="File, reference or remarks" value={f.text} onChange={set('text')} />
        {f.everyone && <TextField size="small" label="Uploaded by" value={f.uploader} onChange={set('uploader')} />}
        {can('imp:job:read') && <FormControlLabel control={<Switch checked={f.everyone} onChange={(e) => setF({ ...f, everyone: e.target.checked })} />} label="Everyone's uploads" />}
        <Button size="small" href={`/api/v1/imports/history/export.xlsx?${query}`}>Excel</Button>
        <Button size="small" href={`/api/v1/imports/history/export.csv?${query}`}>CSV</Button>
      </Stack>
      <ErrorAlert error={jobs.error} />
      {jobs.data?.truncated && <Alert severity="info" sx={{ mb: 1 }}>Only the newest {jobs.data.total} uploads are shown; narrow the filter to see the others.</Alert>}
      <Table size="small" aria-label="Upload history">
        <TableHead>
          <TableRow><TableCell>Uploaded</TableCell><TableCell>Type</TableCell><TableCell>File</TableCell><TableCell>Reference</TableCell><TableCell>Status</TableCell><TableCell align="right">Rows</TableCell><TableCell align="right">Valid</TableCell><TableCell align="right">Errors</TableCell><TableCell>Decided by</TableCell><TableCell /></TableRow>
        </TableHead>
        <TableBody>
          {(jobs.data?.items ?? []).map((j) => (
            <TableRow key={j.id} hover>
              <TableCell>{j.uploadedBy}, {formatDateTime(j.uploadedAt)}</TableCell>
              <TableCell>{j.typeName ?? readableCode(j.typeCode)}{j.channel === 'API' && <Typography variant="caption" component="div" color="text.secondary">API batch</Typography>}</TableCell>
              <TableCell>{j.fileName}</TableCell>
              <TableCell>{j.reference ?? ''}{j.period && <Typography variant="caption" component="div" color="text.secondary">{j.period}</Typography>}</TableCell>
              <TableCell><StatusChip status={j.status} />{j.reconciliation === 'MISMATCH' && !j.reconResolvedAt && <> <StatusChip status="MISMATCH" /></>}</TableCell>
              <TableCell align="right">{j.totalRows}</TableCell><TableCell align="right">{j.validRows}</TableCell>
              <TableCell align="right">{j.invalidRows + j.duplicateRows}</TableCell>
              <TableCell>{j.decidedBy ?? ''}</TableCell>
              <TableCell><Button size="small" onClick={() => onOpen(j)}>Open</Button></TableCell>
            </TableRow>
          ))}
          {jobs.data?.items.length === 0 && <TableRow><TableCell colSpan={10}>No uploads match.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}

/** The published format of each upload type (TOR 9.3): columns, codes, samples, details and versions. */
function RequiredFormats({ types }: { types: ImportTypeInfo[] }) {
  const [code, setCode] = useState(types[0]?.code ?? '')
  const typeCode = code || types[0]?.code || ''
  const format = useQuery({ queryKey: ['import-format', typeCode], enabled: typeCode !== '', queryFn: () => api<UploadFormat>(`/api/v1/imports/types/${typeCode}/format`) })
  const f = format.data
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', alignItems: 'center', my: 1 }}>
        <PickField size="small" label="Upload type" value={typeCode} onChange={(e) => setCode(e.target.value)} sx={{ minWidth: 260 }}>
          {types.map((t) => <MenuItem key={t.code} value={t.code}>{t.name}</MenuItem>)}
        </PickField>
        <Button size="small" href={`/api/v1/imports/types/${typeCode}/template.xlsx`}>Excel template</Button>
        <Button size="small" href={`/api/v1/imports/types/${typeCode}/template.csv`}>CSV template</Button>
        <Button size="small" href={`/api/v1/imports/types/${typeCode}/sample.csv`}>Sample (CSV)</Button>
      </Stack>
      <ErrorAlert error={format.error} />
      {f && (
        <>
          <Typography variant="body2" sx={{ mb: 1 }}>
            {f.name}: format version {f.version}, in use since {formatDateTime(f.effectiveAt)}. Files: Excel (.xlsx, first sheet) or CSV (UTF-8), header row first.
            {f.financial && f.controlTotalColumn ? ` A money upload: declare the row count and the total of ${f.controlTotalColumn}.` : ' Declare the row count.'}
          </Typography>
          <Table size="small" aria-label="Columns">
            <TableHead><TableRow><TableCell>Column</TableCell><TableCell>Required</TableCell><TableCell>Data type</TableCell><TableCell align="right">Max length</TableCell><TableCell>Codes from</TableCell><TableCell>Description</TableCell></TableRow></TableHead>
            <TableBody>
              {f.columns.map((c) => (
                <TableRow key={c.name}><TableCell>{c.name}</TableCell><TableCell>{c.required ? 'Yes' : 'No'}</TableCell><TableCell>{c.dataType}</TableCell>
                  <TableCell align="right">{c.maxLength}</TableCell><TableCell>{c.codeList ?? ''}</TableCell><TableCell>{c.description}</TableCell></TableRow>
              ))}
            </TableBody>
          </Table>
          <Typography variant="subtitle1" component="h3" sx={{ mt: 2 }}>Details you can state when uploading</Typography>
          <Table size="small" aria-label="Upload details">
            <TableBody>{f.details.map((d) => <TableRow key={d.field}><TableCell sx={{ width: 220 }}>{d.label}</TableCell><TableCell>{d.effect}</TableCell></TableRow>)}</TableBody>
          </Table>
          <Typography variant="subtitle1" component="h3" sx={{ mt: 2 }}>Sample</Typography>
          <Box sx={{ overflowX: 'auto' }}>
            <Table size="small" aria-label="Sample rows">
              <TableHead><TableRow>{f.columns.map((c) => <TableCell key={c.name}>{c.name}</TableCell>)}</TableRow></TableHead>
              <TableBody>{f.sampleRows.map((r, i) => <TableRow key={i}>{f.columns.map((c) => <TableCell key={c.name}>{r[c.name] ?? ''}</TableCell>)}</TableRow>)}</TableBody>
            </Table>
          </Box>
          {f.codeLists.map((l) => (
            <Box key={l.name} sx={{ mt: 2 }}>
              <Typography variant="subtitle1" component="h3">{l.name} ({l.columns.join(', ')})</Typography>
              <Typography variant="body2" color="text.secondary">
                {l.codes.slice(0, 40).map((c) => `${c.code} ${c.name}`).join(' · ')}{l.codes.length > 40 ? ` … and ${l.codes.length - 40} more in the Excel template's Code lists sheet` : ''}
              </Typography>
            </Box>
          ))}
          <Typography variant="subtitle1" component="h3" sx={{ mt: 2 }}>Format versions</Typography>
          <Table size="small" aria-label="Format versions">
            <TableHead><TableRow><TableCell>Version</TableCell><TableCell>In use since</TableCell><TableCell>Changes</TableCell></TableRow></TableHead>
            <TableBody>{f.versions.map((v) => <TableRow key={v.version}><TableCell>{v.version}</TableCell><TableCell>{formatDateTime(v.effectiveAt)}</TableCell><TableCell>{v.changes.join('; ')}</TableCell></TableRow>)}</TableBody>
          </Table>
        </>
      )}
    </>
  )
}

/** Supporting documents, procurement papers, images and other files stored in the system, with who uploaded them and when. */
function OtherFiles() {
  const [from, setFrom] = useState('')
  const [to, setTo] = useState(today())
  const [text, setText] = useState('')
  const q = new URLSearchParams({ ...(from ? { from } : {}), ...(to ? { to } : {}), ...(text.trim() ? { text: text.trim() } : {}) }).toString()
  const files = useQuery({ queryKey: ['imports', 'other-files', q], queryFn: () => api<StoredFile[]>(`/api/v1/imports/other-files?${q}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 1.5, flexWrap: 'wrap', alignItems: 'center', my: 1 }}>
        <TextField size="small" type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField size="small" type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField size="small" label="File name" value={text} onChange={(e) => setText(e.target.value)} />
      </Stack>
      <ErrorAlert error={files.error} />
      <Table size="small" aria-label="Other uploaded files">
        <TableHead><TableRow><TableCell>Uploaded</TableCell><TableCell>Attached to</TableCell><TableCell>File</TableCell><TableCell align="right">Size (KB)</TableCell><TableCell>SHA-256</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(files.data ?? []).map((x) => (
            <TableRow key={x.id}>
              <TableCell>{x.uploadedBy ?? ''}, {formatDateTime(x.uploadedAt)}</TableCell><TableCell>{x.attachedTo}</TableCell><TableCell>{x.fileName}</TableCell>
              <TableCell align="right">{Math.max(1, Math.round(x.sizeBytes / 1024))}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace', fontSize: 11, maxWidth: 160, overflow: 'hidden', textOverflow: 'ellipsis' }} title={x.sha256}>{x.sha256}</TableCell>
              <TableCell><Button size="small" href={`/api/v1/attachments/${x.id}/content`}>Download</Button></TableCell>
            </TableRow>
          ))}
          {files.data?.length === 0 && <TableRow><TableCell colSpan={6}>No files match.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}

function UploadCard({ types, onUploaded }: { types: ImportTypeInfo[]; onUploaded: (job: ImportJob) => void }) {
  const [typeCode, setTypeCode] = useState(types[0]?.code ?? '')
  const [file, setFile] = useState<File | null>(null)
  const [declaredRows, setDeclaredRows] = useState('')
  const [declaredTotal, setDeclaredTotal] = useState('')
  const [declaredHash, setDeclaredHash] = useState('')
  // TOR 9.3: the details of the file, kept with the upload; the fund and office fill blank cells and must agree with the rest
  const [reference, setReference] = useState('')
  const [period, setPeriod] = useState('')
  const [fundCode, setFundCode] = useState('')
  const [officeCode, setOfficeCode] = useState('')
  const [remarks, setRemarks] = useState('')
  const type = types.find((t) => t.code === typeCode)
  const format = useQuery({ queryKey: ['import-format', typeCode], enabled: typeCode !== '', queryFn: () => api<UploadFormat>(`/api/v1/imports/types/${typeCode}/format`) })
  const controlsGiven = declaredRows !== '' && (!type?.financial || declaredTotal !== '')
  const send = useAction(() => {
    const form = new FormData()
    form.append('type', typeCode)
    form.append('file', file as File)
    if (declaredRows) form.append('declaredRows', declaredRows)
    if (declaredTotal) form.append('declaredTotal', declaredTotal)
    if (declaredHash) form.append('declaredHash', declaredHash)
    for (const [k, v] of Object.entries({ reference, period, fundCode, officeCode, remarks })) if (v.trim()) form.append(k, v.trim())
    return upload<ImportJob>('/api/v1/imports', form)
  }, [['imports']])
  return (
    <Card variant="outlined" sx={{ maxWidth: 900 }}>
      <CardContent>
        <ErrorAlert error={send.error} />
        <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', alignItems: 'center' }}>
          <PickField label="What are you uploading?" value={typeCode} onChange={(e) => setTypeCode(e.target.value)} sx={{ minWidth: 240 }}>
            {types.map((t) => <MenuItem key={t.code} value={t.code}>{t.name}</MenuItem>)}
          </PickField>
          <Button href={`/api/v1/imports/types/${typeCode}/template.xlsx`}>Excel template</Button>
          <Button href={`/api/v1/imports/types/${typeCode}/template.csv`}>CSV template</Button>
        </Stack>
        {type && (
          <Typography variant="body2" color="text.secondary" sx={{ my: 1 }}>
            Columns: {type.columns.map((c) => `${c.name}${c.required ? '*' : ''}`).join(', ')} (* required){format.data ? `. Format version ${format.data.version}; see Required formats for data types, codes and a sample.` : ''}
          </Typography>
        )}
        <Typography variant="subtitle2" sx={{ mt: 1 }}>Details of this upload (optional)</Typography>
        <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', alignItems: 'center', mt: 1 }}>
          <TextField size="small" label="Your reference" value={reference} onChange={(e) => setReference(e.target.value)} slotProps={{ htmlInput: { maxLength: 60 } }}
            helperText="e.g. transmittal or batch number" />
          <TextField size="small" type="month" label="Period covered" value={period} onChange={(e) => setPeriod(e.target.value)} slotProps={{ inputLabel: { shrink: true } }}
            helperText={type?.periodColumn ? `Every ${type.periodColumn} must fall in it` : 'Kept with the upload'} />
          <PickField size="small" label="Fund" value={fundCode} onChange={(e) => setFundCode(e.target.value)} sx={{ minWidth: 180 }}>
            <MenuItem value="">Not stated</MenuItem>
            {(format.data?.funds ?? []).map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}
          </PickField>
          <PickField size="small" label="Office" value={officeCode} onChange={(e) => setOfficeCode(e.target.value)} sx={{ minWidth: 220 }}>
            <MenuItem value="">Not stated</MenuItem>
            {(format.data?.offices ?? []).map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}
          </PickField>
          <TextField size="small" label="Remarks" value={remarks} onChange={(e) => setRemarks(e.target.value)} sx={{ minWidth: 280 }} slotProps={{ htmlInput: { maxLength: 1000 } }} />
        </Stack>
        <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', alignItems: 'center', mt: 1 }}>
          <Button component="label" variant="outlined">
            {file ? file.name : 'Choose .xlsx or .csv'}
            <input hidden type="file" accept=".xlsx,.csv" onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
          </Button>
          <TextField label="Number of rows (control)" required type="number" value={declaredRows} onChange={(e) => setDeclaredRows(e.target.value)} sx={{ width: 250, maxWidth: 250 }} />
          {type?.controlTotalColumn && (
            <TextField label={`Total of ${type.controlTotalColumn} (control)`} required={type.financial} value={declaredTotal} onChange={(e) => setDeclaredTotal(e.target.value)} sx={{ maxWidth: 230 }} />
          )}
          <TextField label="Hash total (optional)" value={declaredHash} onChange={(e) => setDeclaredHash(e.target.value)} sx={{ maxWidth: 200 }}
            helperText="Sum of the digits of the key fields, from the Control totals sheet" />
          <Button variant="contained" disabled={!file || !controlsGiven || send.isPending}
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
  const format = useQuery({ queryKey: ['import-format', job.data?.typeCode], enabled: !!job.data, queryFn: () => api<UploadFormat>(`/api/v1/imports/types/${job.data?.typeCode}/format`) })
  const [filter, setFilter] = useState<'ALL' | 'INVALID' | 'DUPLICATE' | 'VALID'>('ALL')
  const rows = useQuery({
    queryKey: ['imports', 'rows', jobId, filter],
    queryFn: () => api<ImportRowView[]>(`/api/v1/imports/${jobId}/rows${filter === 'ALL' ? '' : `?status=${filter}`}`),
  })
  const records = useQuery({ queryKey: ['imports', 'records', jobId], queryFn: () => api<UploadRecords>(`/api/v1/imports/${jobId}/records`) })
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
              {j.hashTotal !== null && <Typography variant="body2">Hash total {j.hashTotal}{j.declaredHash !== null ? ` (declared ${j.declaredHash})` : ''}</Typography>}
              {j.committedRows !== null && <Typography variant="body2" color="success.main">{j.committedRows} rows committed</Typography>}
            </Stack>
            <Typography variant="body2" sx={{ mb: 1 }}>
              {j.typeName ?? readableCode(j.typeCode)} · {channelName(j.channel)} · uploaded by {j.uploadedBy}, {formatDateTime(j.uploadedAt)}
              {j.formatVersion ? ` · format version ${j.formatVersion}` : ''}
              {j.attachmentId && <> · <a href={`/api/v1/attachments/${j.attachmentId}/content`}>Download the original file</a></>}
            </Typography>
            {j.fileSha256 && <Typography variant="caption" color="text.secondary" component="div" sx={{ mb: 1 }}>SHA-256 {j.fileSha256}</Typography>}
            {(j.reference || j.period || j.fundCode || j.officeCode || j.remarks) && (
              <Alert severity="info" icon={false} sx={{ mb: 2 }}>
                {j.reference && <div>Reference: {j.reference}</div>}
                {j.period && <div>Period covered: {j.period}</div>}
                {j.fundCode && <div>Fund: {format.data?.funds.find((x) => x.code === j.fundCode)?.name ?? j.fundCode}</div>}
                {j.officeCode && <div>Office: {format.data?.offices.find((x) => x.code === j.officeCode)?.name ?? j.officeCode}</div>}
                {j.remarks && <div>Remarks: {j.remarks}</div>}
              </Alert>
            )}
            {j.status === 'COMMITTED' && records.data && (
              <>
                <Typography variant="subtitle2">Records written ({records.data.records.length}{records.data.truncated ? '+' : ''})</Typography>
                {records.data.note && <Typography variant="body2" color="text.secondary">{records.data.note}</Typography>}
                {records.data.records.length > 0 && (
                  <Table size="small" aria-label="Records written" sx={{ mb: 2 }}>
                    <TableBody>
                      {records.data.records.slice(0, 50).map((r, i) => (
                        <TableRow key={i}>
                          <TableCell>{r.kind}</TableCell>
                          <TableCell><RouterLink to={r.path}>{r.reference}</RouterLink></TableCell>
                          <TableCell>{r.description ?? ''}</TableCell>
                          <TableCell align="right">{r.amount !== null ? r.amount.toLocaleString('en-PH', { minimumFractionDigits: 2 }) : ''}</TableCell>
                        </TableRow>
                      ))}
                    </TableBody>
                  </Table>
                )}
              </>
            )}
            {j.reconciliation === 'MATCHED' && (
              <Alert severity="success" sx={{ mb: 2 }}>
                Reconciled after commit: {j.reconciledRows} rows{j.reconciledTotal !== null ? `, total ${j.reconciledTotal}` : ''} read back, as declared.
              </Alert>
            )}
            {j.reconciliation === 'MISMATCH' && (
              <Alert severity={j.reconResolvedAt ? 'info' : 'error'} sx={{ mb: 2 }}>
                Reconciliation difference: {j.reconciliationNote}
                {j.reconResolvedAt && <div>Resolved by {j.reconResolvedBy}, {new Date(j.reconResolvedAt).toLocaleString()}: {j.reconResolution}</div>}
              </Alert>
            )}
            {j.reconciliation === 'NOT_AVAILABLE' && <Alert severity="info" sx={{ mb: 2 }}>This kind of upload cannot be read back for reconciliation.</Alert>}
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
                <TableRow><TableCell>Row</TableCell><TableCell>Status</TableCell>{columns.map((c) => <TableCell key={c}>{c}</TableCell>)}<TableCell>Change</TableCell><TableCell>Problems</TableCell></TableRow>
              </TableHead>
              <TableBody>
                {(rows.data ?? []).slice(0, 500).map((r) => (
                  <TableRow key={r.rowNo}>
                    <TableCell>{r.rowNo}</TableCell><TableCell><StatusChip status={r.status} /></TableCell>
                    {columns.map((c) => (
                      <TableCell key={c}>
                        {r.values[c]}
                        {r.names?.[c] && <Typography variant="caption" color="text.secondary" component="div">{r.names[c]}</Typography>}
                      </TableCell>
                    ))}
                    <TableCell>{changeText(r)}</TableCell>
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

/** What an update changes: each field's value before and after (TOR 1.19). */
export function changeText(r: ImportRowView): string {
  const from = r.values.effective_date ? ` from ${r.values.effective_date}` : ''
  if (r.change === 'NEW') return 'New' + from
  if (r.change !== 'UPDATE' || !r.before) return ''
  const before = r.before
  // a status that goes from active to inactive (or back) is named as such (agent master file, TOR 25.1.2)
  const was = (before.status ?? '').toUpperCase()
  const now = (r.values.status ?? '').toUpperCase()
  const verb = was === 'ACTIVE' && now === 'INACTIVE' ? 'Deactivate' : was === 'INACTIVE' && now === 'ACTIVE' ? 'Reactivate' : 'Update'
  const changed = Object.keys(r.values).filter((k) => k !== 'status' || verb === 'Update').filter((k) => k !== 'effective_date')
    .filter((k) => (before[k] ?? '') !== (r.values[k] ?? '') && (r.values[k] ?? '') !== '')
  return (changed.length === 0 ? verb : `${verb}: ` + changed.map((k) => `${k} ${before[k] || '(blank)'} → ${r.values[k]}`).join('; ')) + from
}

function ReconciliationExceptions({ onOpen }: { onOpen: (job: ImportJob) => void }) {
  const list = useQuery({ queryKey: ['imports', 'reconciliation-exceptions'], queryFn: () => api<ImportJob[]>('/api/v1/imports/reconciliation-exceptions') })
  const [resolving, setResolving] = useState<ImportJob | null>(null)
  const resolve = useAction((reason: string) => api(`/api/v1/imports/${resolving?.id}/reconciliation/resolve`, { method: 'POST', body: { reason } }), [['imports']])
  const open = (list.data ?? []).filter((j) => !j.reconResolvedAt)
  if (!list.data || list.data.length === 0) return null
  return (
    <>
      <Typography variant="h6" component="h3" sx={{ mt: 3, mb: 1 }}>Reconciliation exceptions ({open.length} open)</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
        Uploads whose records, read back after commit, did not agree with the declared row count or control total.
      </Typography>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Reconciliation exceptions">
        <TableHead>
          <TableRow><TableCell>Type</TableCell><TableCell>File</TableCell><TableCell>Difference</TableCell><TableCell>Found</TableCell><TableCell>Resolution</TableCell><TableCell /></TableRow>
        </TableHead>
        <TableBody>
          {list.data.map((j) => (
            <TableRow key={j.id}>
              <TableCell>{j.typeName ?? j.typeCode}</TableCell><TableCell>{j.fileName}</TableCell><TableCell>{j.reconciliationNote}</TableCell>
              <TableCell>{j.reconciledAt ? new Date(j.reconciledAt).toLocaleString() : ''}</TableCell>
              <TableCell>{j.reconResolvedAt ? `${j.reconResolvedBy}: ${j.reconResolution}` : 'Open'}</TableCell>
              <TableCell>
                <Button size="small" onClick={() => onOpen(j)}>Open</Button>
                {!j.reconResolvedAt && <Button size="small" onClick={() => setResolving(j)}>Resolve</Button>}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {resolving && (
        <ReasonDialog open title="Resolve the reconciliation difference" confirmLabel="Resolve" busy={resolve.isPending} error={resolve.error}
          onClose={() => setResolving(null)} onConfirm={(reason) => resolve.mutate(reason, { onSuccess: () => setResolving(null) })} />
      )}
    </>
  )
}
