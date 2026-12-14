import { Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Tab, Table, TableBody, TableCell, TableHead, TableRow, Tabs, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, formatDateTime, today, useAction } from '../app/components'
import { PickField } from '../app/PickField'
import { useSession } from '../app/session'

export interface Holiday {
  id: string
  date: string
  name: string
  kind: 'REGULAR' | 'SPECIAL_NON_WORKING' | 'WORK_SUSPENSION'
  authority: string
  status: 'PENDING_APPROVAL' | 'APPROVED' | 'REJECTED' | 'REMOVAL_PENDING' | 'REMOVED'
  proposedBy: string | null
  decidedBy: string | null
  mine?: boolean
  removalReason?: string | null
}

export interface OfficeHours {
  id: string
  effectiveFrom: string
  dayStart: string
  dayEnd: string
  breakStart: string | null
  breakEnd: string | null
  workDays: number[]
  status: 'PENDING_APPROVAL' | 'APPROVED' | 'REJECTED'
  inForce?: boolean
  proposedBy: string | null
  decidedBy: string | null
  mine?: boolean
}

interface DuePreview {
  from: string
  slaHours: number
  dueAt: string
  holidaysSkipped: string[]
}

export const HOLIDAY_KINDS: Record<Holiday['kind'], string> = {
  REGULAR: 'Regular holiday',
  SPECIAL_NON_WORKING: 'Special non-working day',
  WORK_SUSPENSION: 'Work suspension',
}

export const CALENDAR_STATUS: Record<Holiday['status'], string> = {
  PENDING_APPROVAL: 'Waiting for approval',
  APPROVED: 'In the calendar',
  REJECTED: 'Disapproved',
  REMOVAL_PENDING: 'Removal waiting for approval',
  REMOVED: 'Removed',
}

const DAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday']

/** Working days as words: 1..5 is "Monday to Friday". */
export function dayList(days: number[]): string {
  const sorted = [...days].sort((a, b) => a - b)
  const consecutive = sorted.every((d, i) => i === 0 || d === (sorted[i - 1] ?? 0) + 1)
  const first = sorted[0]
  const last = sorted[sorted.length - 1]
  if (sorted.length > 2 && consecutive && first !== undefined && last !== undefined) return `${DAYS[first - 1]} to ${DAYS[last - 1]}`
  return sorted.map((d) => DAYS[d - 1]).join(', ')
}

const hhmm = (t: string | null) => (t ? t.slice(0, 5) : '—')

export function BusinessCalendarPage() {
  const [tab, setTab] = useState(0)
  return (
    <>
      <PageHeader title="Business calendar"
        subtitle="The working hours that approval time limits (SLAs) count: office hours on working days, without weekends, proclaimed holidays and work suspensions. Each change takes effect only after a second person approves it." />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }}>
        <Tab label="Holidays" />
        <Tab label="Office hours" />
        <Tab label="Due time calculator" />
      </Tabs>
      {tab === 0 && <HolidaysTab />}
      {tab === 1 && <OfficeHoursTab />}
      {tab === 2 && <DueTab />}
    </>
  )
}

function HolidaysTab() {
  const { can } = useSession()
  const [year, setYear] = useState(Number(today().slice(0, 4)))
  const list = useQuery({ queryKey: ['holidays', year], queryFn: () => api<Holiday[]>(`/api/v1/workflow/calendar/holidays?year=${year}`) })
  const [adding, setAdding] = useState(false)
  const [acting, setActing] = useState<{ h: Holiday; action: 'approve' | 'reject' | 'remove' } | null>(null)
  const act = useAction(({ id, action, reason }: { id: string; action: string; reason: string }) =>
    api(`/api/v1/workflow/calendar/holidays/${id}/${action}`, { method: 'POST', body: action === 'approve' ? { comment: reason } : { reason } }), [['holidays']])
  const pending = (h: Holiday) => h.status === 'PENDING_APPROVAL' || h.status === 'REMOVAL_PENDING'
  return (
    <>
      <ErrorAlert error={list.error} />
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center' }}>
        <PickField label="Year" value={String(year)} onChange={(e) => setYear(Number(e.target.value))} sx={{ width: 140 }}>
          {[year - 1, year, year + 1, year + 2].map((y) => <MenuItem key={y} value={String(y)}>{y}</MenuItem>)}
        </PickField>
        {can('wf:calendar:manage') && <Button variant="contained" onClick={() => setAdding(true)}>Add a holiday</Button>}
      </Stack>
      <Table size="small">
        <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Holiday</TableCell><TableCell>Kind</TableCell><TableCell>Authority</TableCell><TableCell>Status</TableCell><TableCell>Proposed by</TableCell><TableCell>Decided by</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((h) => (
            <TableRow key={h.id}>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(h.date)}</TableCell>
              <TableCell>{h.name}</TableCell>
              <TableCell>{HOLIDAY_KINDS[h.kind] ?? h.kind}</TableCell>
              <TableCell>{h.authority}</TableCell>
              <TableCell><Chip size="small" label={CALENDAR_STATUS[h.status] ?? h.status} color={h.status === 'APPROVED' ? 'success' : pending(h) ? 'warning' : 'default'} /></TableCell>
              <TableCell>{h.proposedBy ?? ''}</TableCell>
              <TableCell>{h.decidedBy ?? ''}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>
                {pending(h) && can('wf:calendar:approve') && !h.mine && (
                  <>
                    <Button size="small" onClick={() => setActing({ h, action: 'approve' })}>Approve</Button>
                    <Button size="small" color="error" onClick={() => setActing({ h, action: 'reject' })}>Disapprove</Button>
                  </>
                )}
                {h.status === 'APPROVED' && can('wf:calendar:manage') && (
                  <Button size="small" onClick={() => setActing({ h, action: 'remove' })}>Remove</Button>
                )}
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={8}>No holidays recorded for {year}.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {adding && <HolidayDialog onClose={() => setAdding(false)} />}
      {acting && (
        <ReasonDialog open title={`${acting.action === 'approve' ? 'Approve' : acting.action === 'reject' ? 'Disapprove' : 'Remove'} ${acting.h.name} (${formatDate(acting.h.date)})`}
          description={acting.action === 'remove' ? 'The removal takes effect after a second person approves it.' : undefined}
          confirmLabel={acting.action === 'approve' ? 'Approve' : acting.action === 'reject' ? 'Disapprove' : 'Request removal'}
          danger={acting.action !== 'approve'} reasonRequired={acting.action !== 'approve'} busy={act.isPending} error={act.error}
          onClose={() => { act.reset(); setActing(null) }}
          onConfirm={(reason) => act.mutate({ id: acting.h.id, action: acting.action, reason }, { onSuccess: () => setActing(null) })} />
      )}
    </>
  )
}

function HolidayDialog({ onClose }: { onClose: () => void }) {
  const [date, setDate] = useState('')
  const [name, setName] = useState('')
  const [kind, setKind] = useState<Holiday['kind']>('REGULAR')
  const [authority, setAuthority] = useState('')
  const [reason, setReason] = useState('')
  const save = useAction(() => api('/api/v1/workflow/calendar/holidays', { method: 'POST', body: { date, name, kind, authority, reason } }), [['holidays']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Add a holiday</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField type="date" label="Date" required value={date} onChange={(e) => setDate(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Name" required value={name} onChange={(e) => setName(e.target.value)} />
          <PickField label="Kind" value={kind} onChange={(e) => setKind(e.target.value as Holiday['kind'])}>
            {Object.entries(HOLIDAY_KINDS).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
          </PickField>
          <TextField label="Proclamation or memorandum circular" required value={authority} onChange={(e) => setAuthority(e.target.value)} />
          <TextField label="Reason" required value={reason} onChange={(e) => setReason(e.target.value)} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !date || !name.trim() || !authority.trim() || !reason.trim()}
          onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function OfficeHoursTab() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['office-hours'], queryFn: () => api<OfficeHours[]>('/api/v1/workflow/calendar/office-hours') })
  const [adding, setAdding] = useState(false)
  const [acting, setActing] = useState<{ o: OfficeHours; approve: boolean } | null>(null)
  const act = useAction(({ id, approve, reason }: { id: string; approve: boolean; reason: string }) =>
    api(`/api/v1/workflow/calendar/office-hours/${id}/${approve ? 'approve' : 'reject'}`, { method: 'POST', body: approve ? { comment: reason } : { reason } }), [['office-hours']])
  return (
    <>
      <ErrorAlert error={list.error} />
      {can('wf:calendar:manage') && <Button variant="contained" sx={{ mb: 2 }} onClick={() => setAdding(true)}>Propose new office hours</Button>}
      <Table size="small">
        <TableHead><TableRow><TableCell>Effective from</TableCell><TableCell>Hours</TableCell><TableCell>Break</TableCell><TableCell>Working days</TableCell><TableCell>Status</TableCell><TableCell>Proposed by</TableCell><TableCell>Decided by</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((o) => (
            <TableRow key={o.id}>
              <TableCell>{formatDate(o.effectiveFrom)}</TableCell>
              <TableCell>{hhmm(o.dayStart)} to {hhmm(o.dayEnd)}</TableCell>
              <TableCell>{o.breakStart ? `${hhmm(o.breakStart)} to ${hhmm(o.breakEnd)}` : 'None'}</TableCell>
              <TableCell>{dayList(o.workDays)}</TableCell>
              <TableCell><Chip size="small" label={o.inForce ? 'In force' : o.status === 'PENDING_APPROVAL' ? 'Waiting for approval' : o.status === 'APPROVED' ? 'Approved' : 'Disapproved'}
                color={o.inForce ? 'success' : o.status === 'PENDING_APPROVAL' ? 'warning' : 'default'} /></TableCell>
              <TableCell>{o.proposedBy ?? 'Set up with the system'}</TableCell>
              <TableCell>{o.decidedBy ?? ''}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>
                {o.status === 'PENDING_APPROVAL' && can('wf:calendar:approve') && !o.mine && (
                  <>
                    <Button size="small" onClick={() => setActing({ o, approve: true })}>Approve</Button>
                    <Button size="small" color="error" onClick={() => setActing({ o, approve: false })}>Disapprove</Button>
                  </>
                )}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {adding && <OfficeHoursDialog onClose={() => setAdding(false)} />}
      {acting && (
        <ReasonDialog open title={`${acting.approve ? 'Approve' : 'Disapprove'} office hours from ${formatDate(acting.o.effectiveFrom)}`}
          confirmLabel={acting.approve ? 'Approve' : 'Disapprove'} danger={!acting.approve} reasonRequired={!acting.approve} busy={act.isPending} error={act.error}
          onClose={() => { act.reset(); setActing(null) }}
          onConfirm={(reason) => act.mutate({ id: acting.o.id, approve: acting.approve, reason }, { onSuccess: () => setActing(null) })} />
      )}
    </>
  )
}

function OfficeHoursDialog({ onClose }: { onClose: () => void }) {
  const [effectiveFrom, setEffectiveFrom] = useState(today())
  const [dayStart, setDayStart] = useState('08:00')
  const [dayEnd, setDayEnd] = useState('17:00')
  const [breakStart, setBreakStart] = useState('12:00')
  const [breakEnd, setBreakEnd] = useState('13:00')
  const [workDays, setWorkDays] = useState<number[]>([1, 2, 3, 4, 5])
  const [reason, setReason] = useState('')
  const save = useAction(() => api('/api/v1/workflow/calendar/office-hours', {
    method: 'POST', body: { effectiveFrom, dayStart, dayEnd, breakStart: breakStart || null, breakEnd: breakEnd || null, workDays, reason },
  }), [['office-hours']])
  const toggle = (d: number) => setWorkDays(workDays.includes(d) ? workDays.filter((x) => x !== d) : [...workDays, d])
  const time = (label: string, value: string, set: (v: string) => void) => (
    <TextField type="time" label={label} value={value} onChange={(e) => set(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
  )
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Propose new office hours</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField type="date" label="Effective from" value={effectiveFrom} onChange={(e) => setEffectiveFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <Stack direction="row" sx={{ gap: 2 }}>{time('Office opens', dayStart, setDayStart)}{time('Office closes', dayEnd, setDayEnd)}</Stack>
          <Stack direction="row" sx={{ gap: 2 }}>{time('Break starts', breakStart, setBreakStart)}{time('Break ends', breakEnd, setBreakEnd)}</Stack>
          <Stack direction="row" sx={{ gap: 1, flexWrap: 'wrap' }}>
            {DAYS.map((d, i) => (
              <Chip key={d} label={d} color={workDays.includes(i + 1) ? 'primary' : 'default'} onClick={() => toggle(i + 1)} />
            ))}
          </Stack>
          <TextField label="Reason and authority" required value={reason} onChange={(e) => setReason(e.target.value)} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !reason.trim() || workDays.length === 0} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>
          Submit for approval
        </Button>
      </DialogActions>
    </Dialog>
  )
}

function DueTab() {
  const [from, setFrom] = useState(`${today()}T08:00`)
  const [hours, setHours] = useState('8')
  const preview = useQuery({
    queryKey: ['due-preview', from, hours],
    enabled: !!from && Number(hours) > 0,
    queryFn: () => api<DuePreview>(`/api/v1/workflow/calendar/due?from=${encodeURIComponent(new Date(`${from}:00+08:00`).toISOString())}&slaHours=${Number(hours)}`),
  })
  return (
    <Stack sx={{ gap: 2, maxWidth: 560 }}>
      <Typography variant="body2">When would an approval level opened at a given time fall due, with its SLA in working hours?</Typography>
      <Stack direction="row" sx={{ gap: 2 }}>
        <TextField type="datetime-local" label="Opened at" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="number" label="SLA (working hours)" value={hours} onChange={(e) => setHours(e.target.value)} sx={{ maxWidth: 180 }} />
      </Stack>
      <ErrorAlert error={preview.error} />
      {preview.data && (
        <Alert severity="info">
          Due {formatDateTime(preview.data.dueAt)}.
          {preview.data.holidaysSkipped.length > 0 && ` Holidays skipped: ${preview.data.holidaysSkipped.map(formatDate).join(', ')}.`}
        </Alert>
      )}
    </Stack>
  )
}
