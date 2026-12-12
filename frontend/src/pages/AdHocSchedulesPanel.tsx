import { Button, Chip, MenuItem, Paper, Stack, Table, TableBody, TableCell, TableHead, TableRow, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { SavedAdHocReport } from '../api/types'
import { ErrorAlert, formatDate, formatDateTime, useAction } from '../app/components'
import { PickField } from '../app/PickField'

interface Schedule {
  id: string; reportId: string; reportName: string; frequency: string; dateRange: string; nextRunOn: string; active: boolean
  lastRunAt: string | null; lastError: string | null
}
interface Output { id: string; runAt: string; from: string; to: string; fileName: string; rows: number; truncated: boolean }

export const SCHEDULE_FREQUENCIES: Record<string, string> = {
  DAILY: 'Daily', WEEKLY: 'Weekly (Mondays)', MONTHLY: 'Monthly (1st day)', QUARTERLY: 'Quarterly', SEMI_ANNUAL: 'Semi-annually', YEARLY: 'Yearly',
}
export const SCHEDULE_RANGES: Record<string, string> = {
  PREVIOUS_DAY: 'The day before', PREVIOUS_WEEK: 'The week before', PREVIOUS_MONTH: 'The month before', PREVIOUS_QUARTER: 'The quarter before',
  PREVIOUS_HALF: 'The half-year before', PREVIOUS_YEAR: 'The year before', MONTH_TO_DATE: 'This month to date', YEAR_TO_DATE: 'This year to date',
}

/**
 * Scheduled ad hoc reports (TOR 6.2, 6.11): a saved report runs on its own as the user, its CSV is kept here, and the
 * user is told through the bell.
 */
export function AdHocSchedulesPanel({ reports }: { reports: SavedAdHocReport[] }) {
  const schedules = useQuery({ queryKey: ['adhoc-schedules'], queryFn: () => api<Schedule[]>('/api/v1/reports/adhoc/schedules') })
  const [reportId, setReportId] = useState('')
  const [frequency, setFrequency] = useState('MONTHLY')
  const [dateRange, setDateRange] = useState('PREVIOUS_MONTH')
  const [open, setOpen] = useState('')
  const create = useAction(() => api<Schedule>('/api/v1/reports/adhoc/schedules', { method: 'POST', body: { reportId, frequency, dateRange } }), [['adhoc-schedules']])
  const cancel = useAction((id: string) => api<void>(`/api/v1/reports/adhoc/schedules/${id}/cancel`, { method: 'POST' }), [['adhoc-schedules']])
  const run = useAction((id: string) => api<Output>(`/api/v1/reports/adhoc/schedules/${id}/run`, { method: 'POST' }), [['adhoc-schedules'], ['adhoc-outputs']])
  return (
    <Paper variant="outlined" sx={{ p: 2, mb: 2 }}>
      <Typography variant="subtitle2">Scheduled reports</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
        A saved report runs on its own for the dates you choose; you are told through the bell and can download each run here.
      </Typography>
      <ErrorAlert error={schedules.error ?? create.error ?? cancel.error ?? run.error} />
      <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', alignItems: 'center', mb: 1 }}>
        <PickField size="small" label="Saved report" value={reportId} onChange={(e) => setReportId(e.target.value)} sx={{ minWidth: 260 }}>
          {reports.map((r) => <MenuItem key={r.id} value={r.id}>{r.name}</MenuItem>)}
        </PickField>
        <PickField size="small" label="Runs" value={frequency} onChange={(e) => setFrequency(e.target.value)} sx={{ minWidth: 180 }}>
          {Object.entries(SCHEDULE_FREQUENCIES).map(([v, l]) => <MenuItem key={v} value={v}>{l}</MenuItem>)}
        </PickField>
        <PickField size="small" label="Covering" value={dateRange} onChange={(e) => setDateRange(e.target.value)} sx={{ minWidth: 200 }}>
          {Object.entries(SCHEDULE_RANGES).map(([v, l]) => <MenuItem key={v} value={v}>{l}</MenuItem>)}
        </PickField>
        <Button variant="contained" disabled={!reportId || create.isPending} onClick={() => create.mutate(undefined)}>Schedule</Button>
      </Stack>
      {(schedules.data ?? []).length > 0 && (
        <Table size="small" aria-label="Scheduled reports">
          <TableHead><TableRow><TableCell>Report</TableCell><TableCell>Runs</TableCell><TableCell>Covering</TableCell><TableCell>Next run</TableCell><TableCell>Last run</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {(schedules.data ?? []).map((s) => (
              <TableRow key={s.id}>
                <TableCell>{s.reportName} {!s.active && <Chip size="small" label="cancelled" sx={{ ml: 1 }} />}</TableCell>
                <TableCell>{SCHEDULE_FREQUENCIES[s.frequency] ?? s.frequency}</TableCell>
                <TableCell>{SCHEDULE_RANGES[s.dateRange] ?? s.dateRange}</TableCell>
                <TableCell>{s.active ? formatDate(s.nextRunOn) : ''}</TableCell>
                <TableCell>{s.lastRunAt ? formatDateTime(s.lastRunAt) : ''}{s.lastError && <Typography variant="caption" color="error" component="div">{s.lastError}</Typography>}</TableCell>
                <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                  <Button size="small" onClick={() => setOpen(open === s.id ? '' : s.id)}>Runs</Button>
                  {s.active && <Button size="small" onClick={() => run.mutate(s.id)}>Run now</Button>}
                  {s.active && <Button size="small" color="inherit" onClick={() => cancel.mutate(s.id)}>Cancel</Button>}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
      {open && <Outputs scheduleId={open} />}
    </Paper>
  )
}

function Outputs({ scheduleId }: { scheduleId: string }) {
  const outputs = useQuery({ queryKey: ['adhoc-outputs', scheduleId], queryFn: () => api<Output[]>(`/api/v1/reports/adhoc/schedules/${scheduleId}/outputs`) })
  return (
    <>
      <ErrorAlert error={outputs.error} />
      <Table size="small" aria-label="Report runs" sx={{ mt: 1 }}>
        <TableHead><TableRow><TableCell>Ran</TableCell><TableCell>Dates</TableCell><TableCell align="right">Rows</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(outputs.data ?? []).map((o) => (
            <TableRow key={o.id}>
              <TableCell>{formatDateTime(o.runAt)}</TableCell>
              <TableCell>{formatDate(o.from)} to {formatDate(o.to)}</TableCell>
              <TableCell align="right">{o.rows}{o.truncated ? ' (cut at the export limit)' : ''}</TableCell>
              <TableCell align="right"><Button size="small" href={`/api/v1/reports/adhoc/outputs/${o.id}`}>Download CSV</Button></TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </>
  )
}
