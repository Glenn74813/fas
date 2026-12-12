import { Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { api } from '../api/client'
import type { AlertPreview, AlertSourceView, AlertSubscription } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, today, useAction } from '../app/components'
import { PickField } from '../app/PickField'

export const WEEKDAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday']

interface Form { sourceCode: string; withinDays: string; frequency: 'DAILY' | 'WEEKLY' | 'MONTHLY'; weekday: number; monthDay: number; active: boolean }

/** The request body for a form: the day fields only for the frequency that uses them, the window only if the source has one. */
export function alertBody(f: Form, source: AlertSourceView | undefined) {
  return {
    sourceCode: f.sourceCode,
    withinDays: source?.defaultDays == null || f.withinDays.trim() === '' ? null : Number(f.withinDays),
    frequency: f.frequency,
    weekday: f.frequency === 'WEEKLY' ? f.weekday : null,
    monthDay: f.frequency === 'MONTHLY' ? f.monthDay : null,
    active: f.active,
  }
}

/** Scheduled alerts (TOR 22.2.4): each user chooses what to be told about and how often; notices arrive through the bell. */
export function AlertsPage() {
  const sources = useQuery({ queryKey: ['alert-sources'], queryFn: () => api<AlertSourceView[]>('/api/v1/alerts/sources') })
  const subs = useQuery({ queryKey: ['alert-subscriptions'], queryFn: () => api<AlertSubscription[]>('/api/v1/alerts/subscriptions') })
  const [editing, setEditing] = useState<AlertSubscription | 'new' | null>(null)
  const [preview, setPreview] = useState<{ code: string; days: number | null } | null>(null)

  return (
    <>
      <PageHeader title="My alerts"
        subtitle="Be told on a schedule about things that need attention, such as warranties or leases ending and stock running low. Each alert arrives through the bell, and by e-mail or SMS if you receive those; nothing is sent when nothing matches."
        actions={(sources.data?.length ?? 0) > 0 && <Button variant="contained" onClick={() => setEditing('new')}>New alert</Button>} />
      <ErrorAlert error={sources.error ?? subs.error} />
      {sources.data?.length === 0 && <Alert severity="info">No alerts are offered for your roles.</Alert>}
      <Table size="small" aria-label="My alerts">
        <TableHead><TableRow><TableCell>Alert</TableCell><TableCell>Looking ahead</TableCell><TableCell>When</TableCell><TableCell>Last run</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(subs.data ?? []).map((s) => (
            <TableRow key={s.id}>
              <TableCell>{s.sourceName}</TableCell>
              <TableCell>{s.withinDays == null ? '—' : `${s.withinDays} days`}</TableCell>
              <TableCell>{s.schedule}</TableCell>
              <TableCell>{s.lastRunOn ? `${formatDate(s.lastRunOn)} · ${s.lastCount ?? 0} ${(s.lastCount ?? 0) === 1 ? 'item' : 'items'}` : 'Not yet'}</TableCell>
              <TableCell><Chip size="small" variant="outlined" label={s.active ? 'On' : 'Stopped'} color={s.active ? 'success' : 'default'} /></TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                <Button size="small" onClick={() => setPreview({ code: s.sourceCode, days: s.withinDays })}>See today's list</Button>
                <Button size="small" onClick={() => setEditing(s)}>Change</Button>
              </TableCell>
            </TableRow>
          ))}
          {subs.data?.length === 0 && <TableRow><TableCell colSpan={6}>You have no alerts yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {editing && <AlertDialog sources={sources.data ?? []} current={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
      {preview && <PreviewDialog code={preview.code} days={preview.days} onClose={() => setPreview(null)} />}
    </>
  )
}

function AlertDialog({ sources, current, onClose }: { sources: AlertSourceView[]; current: AlertSubscription | null; onClose: () => void }) {
  const [f, setF] = useState<Form>({
    sourceCode: current?.sourceCode ?? sources[0]?.code ?? '',
    withinDays: String(current?.withinDays ?? sources.find((s) => s.code === (current?.sourceCode ?? sources[0]?.code))?.defaultDays ?? ''),
    frequency: current?.frequency ?? 'WEEKLY', weekday: current?.weekday ?? 1, monthDay: current?.monthDay ?? 1, active: current?.active ?? true,
  })
  const source = sources.find((s) => s.code === f.sourceCode)
  const save = useAction(() => current
    ? api(`/api/v1/alerts/subscriptions/${current.id}`, { method: 'PUT', body: alertBody(f, source) })
    : api('/api/v1/alerts/subscriptions', { method: 'POST', body: alertBody(f, source) }), [['alert-subscriptions']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{current ? 'Change the alert' : 'New alert'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField label="Tell me about" value={f.sourceCode}
            onChange={(e) => setF({ ...f, sourceCode: e.target.value, withinDays: String(sources.find((s) => s.code === e.target.value)?.defaultDays ?? '') })}>
            {sources.map((s) => <MenuItem key={s.code} value={s.code}>{s.name}</MenuItem>)}
          </PickField>
          {source && <Typography variant="body2" color="text.secondary">Lists {source.description}.</Typography>}
          {source?.defaultDays != null && (
            <TextField type="number" label="Days ahead" value={f.withinDays} onChange={(e) => setF({ ...f, withinDays: e.target.value })} sx={{ width: 190 }} />
          )}
          <Stack direction="row" sx={{ gap: 2 }}>
            <PickField label="How often" value={f.frequency} onChange={(e) => setF({ ...f, frequency: e.target.value as Form['frequency'] })} sx={{ width: 190 }}>
              <MenuItem value="DAILY">Every day</MenuItem>
              <MenuItem value="WEEKLY">Every week</MenuItem>
              <MenuItem value="MONTHLY">Every month</MenuItem>
            </PickField>
            {f.frequency === 'WEEKLY' && (
              <PickField label="On" value={f.weekday} onChange={(e) => setF({ ...f, weekday: Number(e.target.value) })} sx={{ width: 190 }}>
                {WEEKDAYS.map((d, i) => <MenuItem key={d} value={i + 1}>{d}</MenuItem>)}
              </PickField>
            )}
            {f.frequency === 'MONTHLY' && (
              <TextField type="number" label="Day of the month" value={f.monthDay} onChange={(e) => setF({ ...f, monthDay: Number(e.target.value) })} sx={{ width: 190 }}
                helperText="29–31: the last day in shorter months" />
            )}
          </Stack>
          {current && (
            <PickField label="Status" value={f.active ? 'on' : 'off'} onChange={(e) => setF({ ...f, active: e.target.value === 'on' })} sx={{ width: 190 }}>
              <MenuItem value="on">On</MenuItem>
              <MenuItem value="off">Stopped</MenuItem>
            </PickField>
          )}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!f.sourceCode || save.isPending} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button>
      </DialogActions>
    </Dialog>
  )
}

/** An alert line "Item: detail (status)" split into its parts, so the list reads as a table. */
function splitLine(text: string): { item: string; detail: string; status: string | null } {
  const colon = text.indexOf(': ')
  const item = colon < 0 ? text : text.slice(0, colon)
  let detail = colon < 0 ? '' : text.slice(colon + 2)
  const status = /\(([^()]*)\)$/.exec(detail)
  if (status) detail = detail.slice(0, status.index).trim()
  return { item, detail, status: status?.[1] ?? null }
}

/** "reorder point 6" reads as "At reorder point (6)"; other statuses are capitalized. */
function statusLabel(status: string): string {
  const reorder = /^reorder point (.+)$/.exec(status)
  return reorder ? `At reorder point (${reorder[1]})` : status.charAt(0).toUpperCase() + status.slice(1)
}

const SEVERE = /critical|expired|overdue|missing|below/i

function PreviewDialog({ code, days, onClose }: { code: string; days: number | null; onClose: () => void }) {
  const preview = useQuery({ queryKey: ['alert-preview', code, days],
    queryFn: () => api<AlertPreview>(`/api/v1/alerts/sources/${code}/preview${days == null ? '' : `?withinDays=${days}`}`) })
  const rows = (preview.data?.items ?? []).map((i) => ({ ...splitLine(i.text), link: i.link }))
  const reorder = code === 'INV_REORDER'
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{preview.data?.sourceName ?? 'Alert'} · Today's list</DialogTitle>
      <DialogContent>
        <ErrorAlert error={preview.error} />
        {preview.data && (preview.data.total === 0 ? <Alert severity="success">Nothing matches today.</Alert> : (
          <>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
              {preview.data.total} {preview.data.total === 1 ? 'item matches' : 'items match'} as of {formatDate(today())}.
            </Typography>
            <Table size="small" aria-label="Matching items">
              <TableHead><TableRow>
                <TableCell>Item</TableCell><TableCell>{reorder ? 'On hand' : 'Details'}</TableCell><TableCell>Status</TableCell><TableCell />
              </TableRow></TableHead>
              <TableBody>
                {rows.map((r, k) => (
                  <TableRow key={k}>
                    <TableCell>{r.item}</TableCell>
                    <TableCell sx={{ whiteSpace: reorder ? 'nowrap' : undefined }}>{reorder ? r.detail.replace(/ on hand$/, '') : r.detail}</TableCell>
                    <TableCell>{r.status && <Chip size="small" label={statusLabel(r.status)}
                      color={SEVERE.test(r.status) ? 'error' : 'warning'} variant="outlined" />}</TableCell>
                    <TableCell align="right">{r.link && <Button size="small" component={Link} to={r.link} onClick={onClose}>Open</Button>}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
            {preview.data.total > preview.data.items.length && <Typography variant="body2" sx={{ mt: 1 }}>… and {preview.data.total - preview.data.items.length} more.</Typography>}
          </>
        ))}
        {reorder && <Alert severity="info" sx={{ mt: 2 }}>Each item's <strong>Reorder point</strong> and <strong>Critical level (safety stock)</strong> are set
          under <strong>Inventory › Items › Edit</strong>.</Alert>}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}
