import { Button, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import { ErrorAlert, PageHeader, formatDateTime, today } from '../app/components'
import { PickField } from '../app/PickField'

interface Option { id: string; name: string }

export interface SlaRow {
  key: string
  label: string
  tasks: number
  decided: number
  open: number
  averageHours: number | null
  medianHours: number | null
  withSla: number
  withinSla: number
  percentWithin: number | null
  breaches: number
  escalated: number
  reminded: number
}

interface Breach {
  documentType: string
  documentRef: string
  summary: string
  stepName: string
  approver: string | null
  office: string | null
  openedAt: string
  dueAt: string
  actedAt: string | null
  hoursLate: number
  open: boolean
}

interface SlaReport {
  from: string
  to: string
  groupBy: string
  rows: SlaRow[]
  total: SlaRow
  breaches: Breach[]
  options: { documentTypes: Option[]; steps: string[]; approvers: Option[]; offices: Option[] }
}

const GROUPS: Record<string, string> = { DOCUMENT_TYPE: 'Document type', STEP: 'Approval level', APPROVER: 'Approver', OFFICE: 'Office' }

/** The query string of the report's filters (blank filters left out). */
export function slaQuery(f: Record<string, string>): string {
  return Object.entries(f).filter(([, v]) => v !== '').map(([k, v]) => `${k}=${encodeURIComponent(v)}`).join('&')
}

const hours = (h: number | null) => (h == null ? '—' : h.toFixed(2))

export function SlaReportPage() {
  const now = today()
  const [filters, setFilters] = useState({ from: `${now.slice(0, 8)}01`, to: now, documentType: '', stepName: '', approverId: '', orgUnitId: '', groupBy: 'DOCUMENT_TYPE' })
  const set = (patch: Partial<typeof filters>) => setFilters({ ...filters, ...patch })
  const q = slaQuery(filters)
  const report = useQuery({ queryKey: ['sla-report', q], enabled: !!filters.from && !!filters.to, queryFn: () => api<SlaReport>(`/api/v1/workflow/reports/sla?${q}`) })
  const opts = report.data?.options
  const row = (r: SlaRow, bold = false) => (
    <TableRow key={r.key || 'total'} sx={bold ? { '& td': { fontWeight: 600 } } : undefined}>
      <TableCell>{r.label}</TableCell>
      <TableCell align="right">{r.tasks}</TableCell><TableCell align="right">{r.decided}</TableCell><TableCell align="right">{r.open}</TableCell>
      <TableCell align="right">{hours(r.averageHours)}</TableCell><TableCell align="right">{hours(r.medianHours)}</TableCell>
      <TableCell align="right">{r.percentWithin == null ? '—' : `${r.percentWithin}%`}</TableCell>
      <TableCell align="right">{r.breaches}</TableCell><TableCell align="right">{r.escalated}</TableCell><TableCell align="right">{r.reminded}</TableCell>
    </TableRow>
  )
  return (
    <>
      <PageHeader title="Approval turnaround and SLA"
        subtitle="How long approvals take, in working hours of the business calendar, and how many were decided within their time limit. A breach is a level decided after its due time, or still open past it."
        actions={
          <Stack direction="row" sx={{ gap: 1 }}>
            <Button variant="outlined" href={`/api/v1/workflow/reports/sla.xlsx?${q}`}>Excel</Button>
            <Button variant="outlined" href={`/api/v1/workflow/reports/sla.csv?${q}`}>CSV</Button>
          </Stack>
        } />
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <TextField type="date" label="From" value={filters.from} onChange={(e) => set({ from: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="To" value={filters.to} onChange={(e) => set({ to: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        <PickField label="Document type" value={filters.documentType} onChange={(e) => set({ documentType: e.target.value })} sx={{ minWidth: 220 }}>
          <MenuItem value="">All</MenuItem>
          {(opts?.documentTypes ?? []).map((o) => <MenuItem key={o.id} value={o.id}>{o.name}</MenuItem>)}
        </PickField>
        <PickField label="Approval level" value={filters.stepName} onChange={(e) => set({ stepName: e.target.value })} sx={{ minWidth: 200 }}>
          <MenuItem value="">All</MenuItem>
          {(opts?.steps ?? []).map((s) => <MenuItem key={s} value={s}>{s}</MenuItem>)}
        </PickField>
        <PickField label="Approver" value={filters.approverId} onChange={(e) => set({ approverId: e.target.value })} sx={{ minWidth: 200 }}>
          <MenuItem value="">All</MenuItem>
          {(opts?.approvers ?? []).map((o) => <MenuItem key={o.id} value={o.id}>{o.name}</MenuItem>)}
        </PickField>
        <PickField label="Office" value={filters.orgUnitId} onChange={(e) => set({ orgUnitId: e.target.value })} sx={{ minWidth: 200 }}>
          <MenuItem value="">All</MenuItem>
          {(opts?.offices ?? []).map((o) => <MenuItem key={o.id} value={o.id}>{o.name}</MenuItem>)}
        </PickField>
        <PickField label="Group by" value={filters.groupBy} onChange={(e) => set({ groupBy: e.target.value })} sx={{ minWidth: 180 }}>
          {Object.entries(GROUPS).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
        </PickField>
      </Stack>
      <ErrorAlert error={report.error} />
      <Table size="small">
        <TableHead>
          <TableRow>
            <TableCell>{GROUPS[filters.groupBy]}</TableCell><TableCell align="right">Levels</TableCell><TableCell align="right">Decided</TableCell><TableCell align="right">Open</TableCell>
            <TableCell align="right">Average hours</TableCell><TableCell align="right">Median hours</TableCell><TableCell align="right">Within SLA</TableCell>
            <TableCell align="right">Breaches</TableCell><TableCell align="right">Escalated</TableCell><TableCell align="right">Reminded</TableCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {(report.data?.rows ?? []).map((r) => row(r))}
          {report.data && report.data.rows.length === 0 && <TableRow><TableCell colSpan={10}>No approvals opened in this period.</TableCell></TableRow>}
          {report.data && report.data.rows.length > 0 && row(report.data.total, true)}
        </TableBody>
      </Table>
      {(report.data?.breaches.length ?? 0) > 0 && (
        <>
          <Typography variant="h6" sx={{ mt: 3, mb: 1 }}>Breaches</Typography>
          <Table size="small">
            <TableHead><TableRow><TableCell>Document</TableCell><TableCell>Summary</TableCell><TableCell>Level</TableCell><TableCell>Approver</TableCell><TableCell>Office</TableCell><TableCell>Opened</TableCell><TableCell>Due</TableCell><TableCell>Decided</TableCell><TableCell align="right">Hours late</TableCell></TableRow></TableHead>
            <TableBody>
              {report.data!.breaches.map((b, i) => (
                <TableRow key={i}>
                  <TableCell>{b.documentType}</TableCell><TableCell>{b.summary}</TableCell><TableCell>{b.stepName}</TableCell>
                  <TableCell>{b.approver ?? ''}</TableCell><TableCell>{b.office ?? ''}</TableCell>
                  <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(b.openedAt)}</TableCell>
                  <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(b.dueAt)}</TableCell>
                  <TableCell sx={{ whiteSpace: 'nowrap' }}>{b.actedAt ? formatDateTime(b.actedAt) : 'Still open'}</TableCell>
                  <TableCell align="right">{b.hoursLate.toFixed(2)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}
