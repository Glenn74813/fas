import { Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, TextField, Typography } from '@mui/material'
import { type ReactNode, useEffect, useRef, useState } from 'react'
import { api, downloadPost } from '../api/client'
import { ErrorAlert, today as todayIso, useAction } from './components'
import { PickField } from './PickField'
import { useReportBy } from './ReportBy'

interface Printed { documentType: string; ref: string; templateName: string; templateVersion: number; copyNo: number; reprint: boolean; html: string; excel: boolean }

/**
 * The printed document in its approved template, shown in a sandboxed frame (no scripts run in it) with Print. Each
 * opening is a logged copy, so a second opening is marked as a reprint on the paper itself.
 */
export function PrintDialog({ type, docRef, params, title, onClose, children }: { type: string; docRef: string; params?: Record<string, string>; title: string; onClose: () => void; children?: ReactNode }) {
  const print = useAction(() => api<Printed>('/api/v1/documents/print', { method: 'POST', body: { documentType: type, ref: docRef, params: params ?? {} } }), [])
  const frame = useRef<HTMLIFrameElement>(null)
  const started = useRef(false)
  useEffect(() => {
    if (!started.current) {
      started.current = true
      print.mutate(undefined)
    }
  }, [print])
  const p = print.data
  const body = { documentType: type, ref: docRef, params: params ?? {} }
  const excel = useAction(() => downloadPost('/api/v1/documents/export-excel', body, `${type.toLowerCase()}.xlsx`), [])
  // a PDF made on the server (fonts embedded, the template's page size); each download is a logged copy, like Print
  const pdf = useAction(() => downloadPost('/api/v1/documents/print?format=pdf', body, `${type.toLowerCase()}.pdf`), [])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{title}</DialogTitle>
      <DialogContent>
        {children}
        <ErrorAlert error={print.error ?? excel.error ?? pdf.error} />
        {p && (
          <>
            <Stack direction="row" sx={{ gap: 1, alignItems: 'center', mb: 1 }}>
              <Chip size="small" color={p.reprint ? 'warning' : 'success'} label={p.reprint ? `Reprint, copy ${p.copyNo}` : 'Original'} />
              <Typography variant="body2" color="text.secondary">{p.templateName} · template version {p.templateVersion}</Typography>
            </Stack>
            {p.reprint && <Alert severity="info" sx={{ mb: 1 }}>This document was printed before; this copy is marked as a reprint.</Alert>}
            <iframe ref={frame} title="Printed document" srcDoc={`<!doctype html><html><head><meta charset="utf-8"><style>body{margin:12px;background:#fff}@page{size:auto;margin:10mm}</style></head><body>${p.html}</body></html>`}
              sandbox="allow-same-origin allow-modals" style={{ width: '100%', height: '70vh', border: '1px solid #e2e7ef', borderRadius: 8, background: '#fff' }} />
          </>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        <Button disabled={!p} onClick={() => void downloadPost('/api/v1/documents/export', body, `${type.toLowerCase()}.csv`)}>Save as CSV</Button>
        {p?.excel && <Button disabled={excel.isPending} onClick={() => excel.mutate(undefined)}>Save as Excel</Button>}
        <Button disabled={!p || pdf.isPending} onClick={() => pdf.mutate(undefined)} title="A PDF made on the server; it is logged as another copy">Download PDF</Button>
        <Button variant="contained" disabled={!p} onClick={() => frame.current?.contentWindow?.print()}>Print</Button>
      </DialogActions>
    </Dialog>
  )
}

/** A button that opens {@link PrintDialog} for one document. */
export function PrintButton({ type, docRef, params, label, title, size }: { type: string; docRef: string; params?: Record<string, string>; label: string; title?: string; size?: 'small' | 'medium' }) {
  const [open, setOpen] = useState(false)
  return (
    <>
      <Button size={size} onClick={() => setOpen(true)}>{label}</Button>
      {open && <PrintDialog type={type} docRef={docRef} params={params} title={title ?? label} onClose={() => setOpen(false)} />}
    </>
  )
}

/** A COA report printed through its approved template: how its ref is made, and an optional choice it needs. */
export interface CoaReport {
  type: string
  label: string
  /** period → ref "from:to"; asOf → ref is the date; none → no date. */
  dates: 'period' | 'asOf' | 'none'
  /** Fixed options, e.g. { kind: 'PPE' }. */
  params?: Record<string, string>
  /** A value to pick first (an item, a class, an employee); without `param` the picked value is the ref, and the as-of date goes to params.asOf. */
  choose?: { label: string; param?: string; options: { value: string; label: string }[] }
  /** Can be printed for the offices under a sector, region, branch … (TOR 1.2): shows "Report by". */
  byDimension?: boolean
}

/** Pick a COA report, its dates and any choice it needs, then print it in its approved template. */
export function CoaReports({ reports, title = 'Print a COA report' }: { reports: CoaReport[]; title?: string }) {
  const [picked, setPicked] = useState(reports[0]?.label ?? '')
  const today = todayIso()
  const [from, setFrom] = useState(today.slice(0, 4) + '-01-01')
  const [to, setTo] = useState(today)
  const [choice, setChoice] = useState('')
  const [open, setOpen] = useState(false)
  const by = useReportBy(to)
  const r = reports.find((x) => x.label === picked)
  if (!r) return null
  const ref = r.choose && !r.choose.param ? choice : r.dates === 'period' ? `${from}:${to}` : r.dates === 'asOf' ? to : 'today'
  const params: Record<string, string> = { ...(r.params ?? {}) }
  if (r.choose?.param) params[r.choose.param] = choice
  if (r.choose && !r.choose.param && r.dates !== 'none') params.asOf = to
  if (r.byDimension) Object.assign(params, by.params)
  const ready = !r.choose || !!choice
  return (
    <Stack direction="row" sx={{ gap: 1.5, alignItems: 'center', flexWrap: 'wrap', my: 1 }}>
      <PickField size="small" label={title} value={picked} onChange={(e) => { setPicked(e.target.value); setChoice('') }} sx={{ minWidth: 320 }}>
        {reports.map((x) => <MenuItem key={x.label} value={x.label}>{x.label}</MenuItem>)}
      </PickField>
      {r.choose && (
        <PickField size="small" label={r.choose.label} value={choice} onChange={(e) => setChoice(e.target.value)} sx={{ minWidth: 240 }}>
          {r.choose.options.map((o) => <MenuItem key={o.value} value={o.value}>{o.label}</MenuItem>)}
        </PickField>
      )}
      {r.dates === 'period' && <TextField type="date" size="small" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />}
      {r.dates !== 'none' && <TextField type="date" size="small" label={r.dates === 'period' ? 'To' : 'As of'} value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />}
      {r.byDimension && by.field}
      <Button variant="outlined" disabled={!ready} onClick={() => setOpen(true)}>Print</Button>
      {open && <PrintDialog type={r.type} docRef={ref} params={params} title={r.label} onClose={() => setOpen(false)} />}
    </Stack>
  )
}
