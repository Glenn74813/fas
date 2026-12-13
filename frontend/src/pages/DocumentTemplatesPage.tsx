import { Alert, Button, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useEffect, useState } from 'react'
import { useSearchParams } from 'react-router'
import { api } from '../api/client'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, useAction } from '../app/components'
import { useSession } from '../app/session'
import { RestoreDialog, VersionDiffDialog } from '../app/VersionDiff'
import { VERSION_STATUS } from '../app/versionDiffModel'

interface DocType {
  code: string; name: string; refHint: string; fields: string[]; approvedVersion: number | null; pending: boolean
  inForceFrom: string | null; scheduled: { versionNo: number; effectiveFrom: string }[]
}

interface Version {
  id: string; documentType: string; versionNo: number; name: string; body: string; changeNote: string; status: string
  preparedBy: string | null; preparedAt: string; decidedBy: string | null; decidedAt: string | null; decisionReason: string | null
  excelFileName: string | null; effectiveFrom: string | null; restoredFromVersion: number | null
  retiredBy: string | null; retiredAt: string | null; retireReason: string | null
}

const STATUS = VERSION_STATUS

/** PCSO's printed forms, letters and slips as approved, versioned templates (TOR 1.22). */
export function DocumentTemplatesPage() {
  const types = useQuery({ queryKey: ['doc-types'], queryFn: () => api<DocType[]>('/api/v1/documents/types') })
  const [selected, setSelected] = useState<DocType | null>(null)
  const [params, setParams] = useSearchParams()
  const wanted = params.get('type')
  useEffect(() => {
    const t = wanted ? types.data?.find((x) => x.code === wanted) : undefined
    if (t) setSelected(t)
  }, [wanted, types.data])
  return (
    <>
      <PageHeader title="Document templates"
        subtitle="The forms, letters and slips the system prints. Each is a template in PCSO's format (COA-prescribed forms where they apply); a new version is proposed by one person and approved by another, takes effect on its effective date, and every version stays on record. A document prints with the version in force on its date. Prints are logged, and reprints are marked." />
      <ErrorAlert error={types.error} />
      <Table size="small" aria-label="Document types">
        <TableHead><TableRow><TableCell>Document</TableCell><TableCell>Printed from</TableCell><TableCell>Template in use</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(types.data ?? []).map((t) => (
            <TableRow key={t.code} hover selected={selected?.code === t.code}>
              <TableCell>{t.name}</TableCell>
              <TableCell>{t.refHint}</TableCell>
              <TableCell>
                {t.approvedVersion ? <Chip size="small" color="success" label={`Version ${t.approvedVersion}${t.inForceFrom ? ` since ${formatDate(t.inForceFrom)}` : ''}`} /> : <Chip size="small" label="None yet" />}
                {t.scheduled.map((x) => <Chip key={x.versionNo} size="small" color="info" label={`Version ${x.versionNo} from ${formatDate(x.effectiveFrom)}`} sx={{ ml: 1 }} />)}
                {t.pending && <Chip size="small" color="warning" label="New version waiting" sx={{ ml: 1 }} />}
              </TableCell>
              <TableCell align="right"><Button size="small" onClick={() => setSelected(t)}>Versions</Button></TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {selected && <Versions type={selected} onClose={() => { setSelected(null); if (wanted) setParams({}) }} />}
    </>
  )
}

function Versions({ type, onClose }: { type: DocType; onClose: () => void }) {
  const { can } = useSession()
  const versions = useQuery({ queryKey: ['doc-versions', type.code], queryFn: () => api<Version[]>(`/api/v1/documents/types/${type.code}/versions`) })
  const [editing, setEditing] = useState<{ body: string; name: string } | null>(null)
  const [viewing, setViewing] = useState<Version | null>(null)
  const [picked, setPicked] = useState<string[]>([])
  const [comparing, setComparing] = useState(false)
  const [restoring, setRestoring] = useState<Version | null>(null)
  const [retiring, setRetiring] = useState<Version | null>(null)
  const keys = [['doc-versions', type.code], ['doc-types'], ['tasks']]
  const restore = useAction((p: { id: string; effectiveFrom: string | null; changeNote: string }) => api<Version>(`/api/v1/documents/templates/${p.id}/restore`,
    { method: 'POST', body: { effectiveFrom: p.effectiveFrom, changeNote: p.changeNote } }), keys)
  const retire = useAction((p: { id: string; reason: string }) => api<Version>(`/api/v1/documents/templates/${p.id}/retire`, { method: 'POST', body: { reason: p.reason } }), keys)
  const current = (versions.data ?? []).find((v) => v.status === 'APPROVED')
  const toggle = (id: string) => setPicked(picked.includes(id) ? picked.filter((x) => x !== id) : [...picked.slice(-1), id])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{type.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={versions.error} />
        <ErrorAlert error={restore.error ?? retire.error} />
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>Fields: {type.fields.join(', ')}</Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>Tick two versions and choose <b>Compare</b> to see what changed between them.</Typography>
        <Table size="small" aria-label="Template versions">
          <TableHead><TableRow><TableCell padding="checkbox" /><TableCell>Version</TableCell><TableCell>Name</TableCell><TableCell>What changed</TableCell><TableCell>Status</TableCell><TableCell>Takes effect</TableCell><TableCell>Proposed by</TableCell><TableCell>Decided by</TableCell><TableCell>Excel layout</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {(versions.data ?? []).map((v) => {
              const s = STATUS[v.status] ?? { label: v.status, color: 'default' as const }
              return (
                <TableRow key={v.id}>
                  <TableCell padding="checkbox"><Checkbox size="small" checked={picked.includes(v.id)} onChange={() => toggle(v.id)} slotProps={{ input: { 'aria-label': `Pick version ${v.versionNo} to compare` } }} /></TableCell>
                  <TableCell>{v.versionNo}{v.restoredFromVersion ? <Typography variant="caption" color="text.secondary" component="div">restores {v.restoredFromVersion}</Typography> : null}</TableCell>
                  <TableCell>{v.name}</TableCell><TableCell>{v.changeNote}</TableCell>
                  <TableCell><Chip size="small" color={s.color} label={s.label} />{v.retireReason && <Typography variant="caption" color="text.secondary" component="div">Retired by {v.retiredBy}: {v.retireReason}</Typography>}</TableCell>
                  <TableCell>{v.effectiveFrom ? formatDate(v.effectiveFrom) : v.status === 'PENDING' ? 'On approval' : ''}</TableCell>
                  <TableCell>{v.preparedBy}<Typography variant="caption" color="text.secondary" component="div">{formatDate(v.preparedAt.slice(0, 10))}</Typography></TableCell>
                  <TableCell>{v.decidedBy ?? ''}</TableCell>
                  <TableCell>{v.excelFileName ? <Button size="small" component="a" href={`/api/v1/documents/templates/${v.id}/excel`} download>Download</Button> : '—'}</TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                    <Button size="small" onClick={() => setViewing(v)}>Preview</Button>
                    {can('doc:template:manage') && !type.pending && ['SUPERSEDED', 'RETIRED', 'SCHEDULED'].includes(v.status) && <Button size="small" onClick={() => setRestoring(v)}>Restore</Button>}
                    {can('doc:template:approve') && v.status === 'SCHEDULED' && <Button size="small" color="error" onClick={() => setRetiring(v)}>Retire</Button>}
                  </TableCell>
                </TableRow>
              )
            })}
            {versions.data?.length === 0 && <TableRow><TableCell colSpan={10}><Typography variant="body2" color="text.secondary">No template yet. Propose one in PCSO's format.</Typography></TableCell></TableRow>}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions>
        <Button disabled={picked.length !== 2} onClick={() => setComparing(true)}>Compare</Button>
        <Button onClick={onClose}>Close</Button>
        {can('doc:template:manage') && !type.pending && (
          <Button variant="contained" onClick={() => setEditing({ body: current?.body ?? '', name: current?.name ?? type.name })}>New version</Button>
        )}
      </DialogActions>
      {editing && <Editor type={type} initial={editing} currentExcel={current?.excelFileName ?? null} onClose={() => setEditing(null)} />}
      {comparing && picked.length === 2 && (() => {
        const sorted = [...picked].sort((a, b) => (versions.data?.find((v) => v.id === a)?.versionNo ?? 0) - (versions.data?.find((v) => v.id === b)?.versionNo ?? 0))
        return <VersionDiffDialog url={`/api/v1/documents/templates/compare?left=${sorted[0]}&right=${sorted[1]}`} title={type.name} onClose={() => setComparing(false)} />
      })()}
      {restoring && <RestoreDialog title={`Restore version ${restoring.versionNo} · ${type.name}`} busy={restore.isPending} error={restore.error}
        onClose={() => setRestoring(null)} onConfirm={(x) => restore.mutate({ id: restoring.id, effectiveFrom: x.effectiveFrom, changeNote: x.note }, { onSuccess: () => setRestoring(null) })} />}
      <ReasonDialog open={!!retiring} title={`Retire version ${retiring?.versionNo ?? ''}`} description="The version will not take effect. It stays on record as retired." confirmLabel="Retire" danger
        busy={retire.isPending} error={retire.error} onClose={() => setRetiring(null)} onConfirm={(reason) => retiring && retire.mutate({ id: retiring.id, reason }, { onSuccess: () => setRetiring(null) })} />
      {viewing && <PreviewDialog type={type.code} body={viewing.body} title={`${viewing.name} · version ${viewing.versionNo}`} onClose={() => setViewing(null)} />}
    </Dialog>
  )
}

function PreviewDialog({ type, body, title, onClose }: { type: string; body: string; title: string; onClose: () => void }) {
  const preview = useQuery({ queryKey: ['doc-preview', type, body], queryFn: () => api<{ html: string }>('/api/v1/documents/templates/preview', { method: 'POST', body: { documentType: type, body } }) })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{title}</DialogTitle>
      <DialogContent>
        <Alert severity="info" sx={{ mb: 1 }}>Filled with synthetic sample data, not a real document.</Alert>
        <ErrorAlert error={preview.error} />
        {preview.data && <iframe title="Template preview" sandbox="" srcDoc={`<!doctype html><html><head><meta charset="utf-8"></head><body style="margin:12px;background:#fff">${preview.data.html}</body></html>`}
          style={{ width: '100%', height: '70vh', border: '1px solid #e2e7ef', borderRadius: 8, background: '#fff' }} />}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

/** A file as base64, for the Excel layout sent with a proposal. */
function base64(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(String(reader.result).replace(/^data:[^,]*,/, ''))
    reader.onerror = () => reject(reader.error)
    reader.readAsDataURL(file)
  })
}

function Editor({ type, initial, currentExcel, onClose }: { type: DocType; initial: { body: string; name: string }; currentExcel: string | null; onClose: () => void }) {
  const [form, setForm] = useState({ name: initial.name, body: initial.body, changeNote: '', effectiveFrom: '' })
  // the Excel layout: kept from the version in use (null), removed (''), or a new workbook
  const [excel, setExcel] = useState<{ layout: string | null; fileName: string | null }>({ layout: null, fileName: null })
  const [previewing, setPreviewing] = useState(false)
  const save = useAction(() => api<Version>('/api/v1/documents/templates', { method: 'POST',
    body: { documentType: type.code, ...form, effectiveFrom: form.effectiveFrom || null, excelLayout: excel.layout, excelFileName: excel.fileName } }),
    [['doc-versions', type.code], ['doc-types'], ['tasks']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>New version · {type.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Name" value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} slotProps={{ htmlInput: { maxLength: 200 } }} />
          <TextField label="Template (HTML)" value={form.body} onChange={(e) => setForm({ ...form, body: e.target.value })} multiline minRows={14} maxRows={24}
            helperText="{{field}} shows a value; {{#lines}}…{{/lines}} repeats for each line; {{^x}}…{{/x}} shows when empty. Scripts are not allowed."
            slotProps={{ htmlInput: { style: { fontFamily: 'monospace', fontSize: 12 }, spellCheck: false } }} />
          <TextField label="What changed, and on whose authority" value={form.changeNote} onChange={(e) => setForm({ ...form, changeNote: e.target.value })}
            helperText="e.g. the COA circular or PCSO memo that prescribes the format" slotProps={{ htmlInput: { maxLength: 1000 } }} />
          <TextField type="date" label="Takes effect on" value={form.effectiveFrom} onChange={(e) => setForm({ ...form, effectiveFrom: e.target.value })} sx={{ maxWidth: 260 }}
            helperText="Leave empty to take effect when approved. Documents dated before keep the version in force on their date." slotProps={{ inputLabel: { shrink: true } }} />
          <Stack direction="row" sx={{ gap: 2, alignItems: 'center', flexWrap: 'wrap' }}>
            <Typography variant="body2" sx={{ fontWeight: 600 }}>Excel layout</Typography>
            <Typography variant="body2" color="text.secondary">
              {excel.layout === null ? (currentExcel ? `Keeps the one in use (${currentExcel})` : 'None') : excel.layout === '' ? 'None (removed)' : excel.fileName}
            </Typography>
            <Button size="small" component="label">
              Attach workbook (.xlsx)
              <input hidden type="file" accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                onChange={(e) => { const f = e.target.files?.[0]; if (f) void base64(f).then((layout) => setExcel({ layout, fileName: f.name })) }} />
            </Button>
            {(excel.layout !== '' && (excel.layout !== null || currentExcel)) && <Button size="small" color="error" onClick={() => setExcel({ layout: '', fileName: null })}>Remove</Button>}
          </Stack>
          <Typography variant="caption" color="text.secondary">
            PCSO's own workbook of the report, used for <strong>Save as Excel</strong>: put {'{{field}}'} where a value goes, and {'{{rows.field}}'} on the table's
            one row (it is repeated for each line). Everything else in the workbook is kept as it is.
          </Typography>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button disabled={!form.body.trim()} onClick={() => setPreviewing(true)}>Preview</Button>
        <Button variant="contained" disabled={save.isPending || !form.body.trim() || !form.changeNote.trim() || !form.name.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
      {previewing && <PreviewDialog type={type.code} body={form.body} title="Preview" onClose={() => setPreviewing(false)} />}
    </Dialog>
  )
}
