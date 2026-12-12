import { Alert, Box, Button, Chip, FormControlLabel, MenuItem, Stack, Switch, Tab, Table, TableBody, TableCell, TableHead, TableRow, Tabs, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { DeliveryRow, DeliverySummary, SmsUsage } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDateTime, useAction } from '../app/components'
import { ExportMenu } from '../app/ExportMenu'
import { useSession } from '../app/session'

const STATUS: Record<DeliveryRow['status'], string> = {
  PENDING: 'Waiting to be sent', SENDING: 'Sending', SENT: 'Sent', FAILED: 'Failed', CANCELLED: 'Cancelled',
}
const DELIVERY: Record<string, string> = {
  DELIVERED: 'Delivered', UNDELIVERED: 'Not delivered', EXPIRED: 'Expired', REJECTED: 'Refused by the network', UNKNOWN: 'Unknown',
}

/** The status as an administrator reads it: what the gateway reported wins over "sent", and a waiting retry says so. */
export function deliveryLabel(r: Pick<DeliveryRow, 'status' | 'attempts' | 'deliveryStatus'>): string {
  if (r.status === 'SENT' && r.deliveryStatus) return DELIVERY[r.deliveryStatus] ?? 'Sent'
  if (r.status === 'PENDING' && r.attempts > 0) return `Retrying (${r.attempts} failed)`
  return STATUS[r.status]
}

export function peso(value: number | null | undefined): string {
  return value === null || value === undefined ? '—' : new Intl.NumberFormat('en-PH', { style: 'currency', currency: 'PHP' }).format(value)
}

/** Month "2026-11" → "November 2026". */
export function monthName(month: string): string {
  const [y, m] = month.split('-').map(Number)
  return new Date(Date.UTC(y ?? 2000, (m ?? 1) - 1, 1)).toLocaleString('en-PH', { month: 'long', year: 'numeric', timeZone: 'UTC' })
}

/** E-mail and SMS delivery for administrators, and the SMS usage and cost report (TOR 8.1, 8.2). */
export function NotificationDeliveryPage() {
  const [params, setParams] = useSearchParams()
  const tab = params.get('tab') === 'usage' ? 'usage' : 'log'
  return (
    <>
      <PageHeader title="Notification delivery"
        subtitle="Every e-mail and SMS sent from FAS: whether it went, failed or was delivered, and what SMS cost each month." />
      <Tabs value={tab} onChange={(_, v: string) => setParams(v === 'log' ? {} : { tab: v })} sx={{ mb: 2 }}>
        <Tab value="log" label="Delivery log" />
        <Tab value="usage" label="SMS usage and cost" />
      </Tabs>
      {tab === 'log' ? <DeliveryLog /> : <SmsUsageReport />}
    </>
  )
}

function DeliveryLog() {
  const { can } = useSession()
  const [channel, setChannel] = useState('')
  const [status, setStatus] = useState('')
  const [problems, setProblems] = useState(false)
  const [from, setFrom] = useState('')
  const [to, setTo] = useState('')
  const [acting, setActing] = useState<{ row: DeliveryRow; action: 'cancel' | 'resend' } | null>(null)
  const query = new URLSearchParams({ limit: '500', problems: String(problems) })
  if (channel) query.set('channel', channel)
  if (status) query.set('status', status)
  if (from) query.set('from', from)
  if (to) query.set('to', to)
  const summary = useQuery({ queryKey: ['delivery-summary'], queryFn: () => api<DeliverySummary>('/api/v1/notifications/delivery/summary') })
  const log = useQuery({ queryKey: ['delivery-log', query.toString()], queryFn: () => api<DeliveryRow[]>(`/api/v1/notifications/delivery?${query.toString()}`) })
  const act = useAction((p: { id: string; action: 'cancel' | 'resend'; reason: string }) =>
    api(p.action === 'cancel' ? `/api/v1/notifications/delivery/${p.id}/cancel` : `/api/v1/notifications/delivery/${p.id}/resend`,
      { method: 'POST', body: { reason: p.reason } }), [['delivery-log'], ['delivery-summary']])
  const s = summary.data
  return (
    <>
      <ErrorAlert error={summary.error ?? log.error} />
      {s && (
        <Stack direction="row" sx={{ gap: 1, flexWrap: 'wrap', mb: 2 }} aria-label="Delivery summary">
          <Chip label={`Waiting: ${s.waiting}`} />
          <Chip color={s.retrying ? 'warning' : 'default'} label={`Retrying: ${s.retrying}`} />
          <Chip color="success" label={`Sent today: ${s.sentToday}`} />
          <Chip color={s.failed ? 'error' : 'default'} label={`Failed: ${s.failed}`} />
          <Chip color={s.undelivered ? 'error' : 'default'} label={`Not delivered: ${s.undelivered}`} />
          <Chip label={`E-mail: ${s.emailChannel}`} variant="outlined" />
          <Chip label={`SMS: ${s.smsChannel}`} variant="outlined" />
        </Stack>
      )}
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField select size="small" label="Channel" value={channel} onChange={(e) => setChannel(e.target.value)} sx={{ minWidth: 140 }}>
          <MenuItem value="">All</MenuItem><MenuItem value="EMAIL">E-mail</MenuItem><MenuItem value="SMS">SMS</MenuItem>
        </TextField>
        <TextField select size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 180 }}>
          <MenuItem value="">All</MenuItem>
          {Object.entries(STATUS).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
        </TextField>
        <TextField size="small" type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField size="small" type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <FormControlLabel control={<Switch checked={problems} onChange={(e) => setProblems(e.target.checked)} />} label="Only problems" />
        <ExportMenu title="Notification delivery log" size="small" />
      </Stack>
      <Table size="small" aria-label="Delivery log">
        <TableHead>
          <TableRow>
            <TableCell>Queued</TableCell><TableCell>To</TableCell><TableCell>Channel</TableCell><TableCell>Notice</TableCell><TableCell>Subject</TableCell>
            <TableCell>Status</TableCell><TableCell>Sent</TableCell><TableCell>Office</TableCell><TableCell>Details</TableCell><TableCell align="right" />
          </TableRow>
        </TableHead>
        <TableBody>
          {(log.data ?? []).map((r) => {
            const problem = r.status === 'FAILED' || (r.deliveryStatus && r.deliveryStatus !== 'DELIVERED' && r.deliveryStatus !== 'UNKNOWN')
            const canResend = can('ntf:delivery:manage') && (r.status === 'FAILED' || r.status === 'CANCELLED' || (r.status === 'SENT' && !!problem))
            const canCancel = can('ntf:delivery:manage') && (r.status === 'PENDING' || r.status === 'FAILED')
            return (
              <TableRow key={r.id} hover>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(r.createdAt)}</TableCell>
                <TableCell>{r.recipient}<Typography variant="caption" color="text.secondary" sx={{ display: 'block' }}>{r.address}</Typography></TableCell>
                <TableCell>{r.channel === 'EMAIL' ? 'E-mail' : 'SMS'}</TableCell>
                <TableCell>{r.kind}</TableCell>
                <TableCell>{r.subject}</TableCell>
                <TableCell><Chip size="small" color={problem ? 'error' : r.status === 'SENT' ? 'success' : r.status === 'CANCELLED' ? 'default' : 'warning'} label={deliveryLabel(r)} /></TableCell>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(r.sentAt)}</TableCell>
                <TableCell>{r.office ?? '—'}</TableCell>
                <TableCell>
                  <Typography variant="caption" sx={{ display: 'block' }}>
                    {[r.provider, r.segments ? `${r.segments} segment${r.segments === 1 ? '' : 's'}` : null, r.cost !== null ? peso(r.cost) : null].filter(Boolean).join(' · ')}
                  </Typography>
                  {(r.lastError ?? r.deliveryDetail ?? r.cancelReason) && (
                    <Typography variant="caption" color="text.secondary" sx={{ display: 'block' }}>{r.lastError ?? r.deliveryDetail ?? r.cancelReason}</Typography>
                  )}
                  {r.status === 'PENDING' && r.nextAttemptAt && <Typography variant="caption" color="text.secondary">Next try {formatDateTime(r.nextAttemptAt)}</Typography>}
                </TableCell>
                <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                  {canResend && <Button size="small" onClick={() => setActing({ row: r, action: 'resend' })}>Send again</Button>}
                  {canCancel && <Button size="small" color="error" onClick={() => setActing({ row: r, action: 'cancel' })}>Cancel</Button>}
                </TableCell>
              </TableRow>
            )
          })}
          {log.data?.length === 0 && <TableRow><TableCell colSpan={10}>No e-mail or SMS matches.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {acting && (
        <ReasonDialog open title={`${acting.action === 'cancel' ? 'Cancel' : 'Send again'}: ${acting.row.subject}`}
          description={acting.action === 'cancel' ? 'The message will not be sent. The notice stays in the recipient\'s bell.' : 'The message is queued again and retried if it fails.'}
          confirmLabel={acting.action === 'cancel' ? 'Cancel message' : 'Send again'} danger={acting.action === 'cancel'}
          busy={act.isPending} error={act.error} onClose={() => { act.reset(); setActing(null) }}
          onConfirm={(reason) => act.mutate({ id: acting.row.id, action: acting.action, reason }, { onSuccess: () => setActing(null) })} />
      )}
    </>
  )
}

function SmsUsageReport() {
  const [year, setYear] = useState(new Date().getFullYear())
  const usage = useQuery({ queryKey: ['sms-usage', year], queryFn: () => api<SmsUsage>(`/api/v1/notifications/sms-usage?year=${year}`) })
  const u = usage.data
  return (
    <>
      <ErrorAlert error={usage.error} />
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center' }}>
        <TextField size="small" type="number" label="Year" value={year} onChange={(e) => setYear(Number(e.target.value))} sx={{ width: 120 }} />
        <ExportMenu title={`SMS usage and cost ${year}`} size="small" />
      </Stack>
      {u && (
        <>
          {u.simulated && <Alert severity="info" sx={{ mb: 2 }}>This server sends SMS through a simulator: nothing reaches a phone and nothing is billed.</Alert>}
          {u.costPerSegment === null && <Alert severity="warning" sx={{ mb: 2 }}>No price per SMS part is set (Configuration, notifications.sms.cost-per-segment), so costs show as zero. Set the contracted price there.</Alert>}
          {u.alerts.map((a) => <Alert key={a} severity="warning" sx={{ mb: 1 }}>{a}</Alert>)}
          <Box component="dl" sx={{ display: 'grid', gridTemplateColumns: 'max-content 1fr', columnGap: 2, rowGap: 0.5, mb: 2, '& dt': { color: 'text.secondary' }, '& dd': { m: 0 } }}>
            <dt>Provider</dt><dd>{u.providerName ?? 'Not recorded yet'}</dd>
            <dt>Gateway</dt><dd>{u.gateway}</dd>
            <dt>Price per SMS part</dt><dd>{peso(u.costPerSegment)} per 160-character part (70 with accented or non-Latin letters)</dd>
            <dt>Monthly budget</dt><dd>{u.monthlyBudget === null ? 'None set' : `${peso(u.monthlyBudget)}; alert at ${u.alertPercent}% and when used up`}</dd>
            <dt>Monthly quota</dt><dd>{u.monthlyQuota === null ? 'None set' : `${u.monthlyQuota.toLocaleString('en-PH')} segments; alert at ${u.alertPercent}%${u.stopAtQuota ? '; SMS stop at the quota' : ''}`}</dd>
            <dt>This year</dt><dd>{u.yearMessages.toLocaleString('en-PH')} SMS, {u.yearSegments.toLocaleString('en-PH')} segments, {peso(u.yearCost)}</dd>
            <dt>Projected for the year</dt><dd>{peso(u.projectedAnnualCost)} (the average month so far, times twelve)</dd>
          </Box>
          <Typography variant="h6" component="h3">By month</Typography>
          <Table size="small" aria-label="SMS by month" sx={{ mb: 3 }}>
            <TableHead>
              <TableRow><TableCell>Month</TableCell><TableCell align="right">SMS sent</TableCell><TableCell align="right">Segments</TableCell><TableCell align="right">Not sent</TableCell><TableCell align="right">Cost</TableCell><TableCell align="right">Of the quota</TableCell><TableCell align="right">Of the budget</TableCell></TableRow>
            </TableHead>
            <TableBody>
              {u.months.map((m) => (
                <TableRow key={m.month}>
                  <TableCell>{monthName(m.month)}</TableCell>
                  <TableCell align="right">{m.messages}</TableCell>
                  <TableCell align="right">{m.segments}</TableCell>
                  <TableCell align="right">{m.failed}</TableCell>
                  <TableCell align="right">{peso(m.cost)}</TableCell>
                  <TableCell align="right">{m.percentOfQuota === null ? '—' : `${m.percentOfQuota}%`}</TableCell>
                  <TableCell align="right" sx={m.percentOfBudget !== null && m.percentOfBudget >= u.alertPercent ? { color: 'warning.dark', fontWeight: 600 } : undefined}>
                    {m.percentOfBudget === null ? '—' : `${m.percentOfBudget}% of ${peso(m.budget)}`}</TableCell>
                </TableRow>
              ))}
              {u.months.length === 0 && <TableRow><TableCell colSpan={7}>No SMS in {u.year}.</TableCell></TableRow>}
            </TableBody>
          </Table>
          <Typography variant="h6" component="h3">By month, provider and office</Typography>
          <Table size="small" aria-label="SMS by office">
            <TableHead>
              <TableRow><TableCell>Month</TableCell><TableCell>Provider</TableCell><TableCell>Office</TableCell><TableCell align="right">SMS</TableCell><TableCell align="right">Segments</TableCell><TableCell align="right">Delivered</TableCell><TableCell align="right">Not delivered</TableCell><TableCell align="right">Cost</TableCell></TableRow>
            </TableHead>
            <TableBody>
              {u.rows.map((r) => (
                <TableRow key={`${r.month}|${r.provider}|${r.office}`}>
                  <TableCell>{monthName(r.month)}</TableCell><TableCell>{r.provider}</TableCell><TableCell>{r.office}</TableCell>
                  <TableCell align="right">{r.messages}</TableCell><TableCell align="right">{r.segments}</TableCell>
                  <TableCell align="right">{r.delivered}</TableCell><TableCell align="right">{r.notDelivered}</TableCell><TableCell align="right">{peso(r.cost)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}
