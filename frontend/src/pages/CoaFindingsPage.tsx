import { Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Tab, Table, TableBody, TableCell, TableHead, TableRow, Tabs, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import { ErrorAlert, PageHeader, formatDate, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { formatAmount } from './TasksPage'
import { PickField } from '../app/PickField'

interface Recommendation {
  id: string; auditYear: number; reportReference: string; observation: string; recommendation: string; officeCode: string | null; officeName: string | null
  responsible: string | null; targetDate: string | null; status: string; actionTaken: string | null; reason: string | null; statusDate: string | null; overdue: boolean
}
interface Summary { auditYear: number | null; byStatus: Record<string, number>; total: number; overdue: number }
interface Notice {
  id: string; noticeType: string; noticeNo: string; noticeDate: string; receivedOn: string; transactionRef: string; amount: number; reason: string
  personsLiable: string | null; responseDue: string | null; status: string; settledAmount: number; balance: number; closingReference: string | null
  closedOn: string | null; remarks: string | null
}
interface Unit { id: string; code: string; name: string }

export const REC_STATUS: Record<string, string> = {
  NOT_IMPLEMENTED: 'Not implemented', PARTIAL: 'Partially implemented', IMPLEMENTED: 'Fully implemented', NOT_APPLICABLE: 'No longer applicable',
}
const REC_COLOR: Record<string, 'default' | 'success' | 'warning' | 'error'> = { NOT_IMPLEMENTED: 'error', PARTIAL: 'warning', IMPLEMENTED: 'success', NOT_APPLICABLE: 'default' }
const NOTICE_TYPE: Record<string, string> = { SUSPENSION: 'Notice of Suspension', DISALLOWANCE: 'Notice of Disallowance', CHARGE: 'Notice of Charge' }
const NOTICE_STATUS: Record<string, string> = { OPEN: 'Open', APPEALED: 'Appealed', SETTLED: 'Settled', LIFTED: 'Lifted' }
const php = (n: number) => formatAmount(n, 'PHP')

/** COA audit findings: the status of implementation of audit recommendations (AAPSI) and COA notices. */
export function CoaFindingsPage() {
  const [tab, setTab] = useState(0)
  return (
    <>
      <PageHeader title="COA audit findings"
        subtitle="The status of implementation of COA's audit recommendations, and notices of suspension, disallowance and charge with their settlement." />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }}>
        <Tab label="Audit recommendations" />
        <Tab label="Notices" />
      </Tabs>
      {tab === 0 ? <Recommendations /> : <Notices />}
    </>
  )
}

function Recommendations() {
  const { can } = useSession()
  const manage = can('coa:findings:manage')
  const [year, setYear] = useState('')
  const q = year ? `?year=${year}` : ''
  const list = useQuery({ queryKey: ['coa-recommendations', year], queryFn: () => api<Recommendation[]>(`/api/v1/coa-findings/recommendations${q}`) })
  const summary = useQuery({ queryKey: ['coa-recommendations', 'summary', year], queryFn: () => api<Summary>(`/api/v1/coa-findings/recommendations/summary${q}`) })
  const units = useQuery({ queryKey: ['org-units'], queryFn: () => api<Unit[]>('/api/v1/org/units'), enabled: manage })
  const empty = { auditYear: String(new Date().getFullYear() - 1), reportReference: '', observation: '', recommendation: '', officeId: '', responsible: '', targetDate: '' }
  const [form, setForm] = useState<typeof empty | null>(null)
  const [statusOf, setStatusOf] = useState<Recommendation | null>(null)
  const [st, setSt] = useState({ status: 'IMPLEMENTED', actionTaken: '', reason: '', date: today() })
  const save = useAction(() => api('/api/v1/coa-findings/recommendations', { method: 'POST', body: { ...form, auditYear: Number(form!.auditYear), officeId: form!.officeId || null, targetDate: form!.targetDate || null } }),
    [['coa-recommendations']])
  const update = useAction(() => api(`/api/v1/coa-findings/recommendations/${statusOf!.id}/status`, { method: 'POST', body: st }), [['coa-recommendations']])
  const years = Array.from(new Set((list.data ?? []).map((r) => r.auditYear)))
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
        <PickField size="small" label="Audit year" value={year} onChange={(e) => setYear(e.target.value)} sx={{ minWidth: 150 }}>
          <MenuItem value="">All years</MenuItem>
          {(year ? [Number(year)] : years).map((y) => <MenuItem key={y} value={String(y)}>CY {y}</MenuItem>)}
        </PickField>
        {summary.data && Object.entries(summary.data.byStatus).map(([k, n]) =>
          <Chip key={k} size="small" color={REC_COLOR[k]} variant="outlined" label={`${REC_STATUS[k]}: ${n}`} />)}
        {summary.data && summary.data.overdue > 0 && <Chip size="small" color="error" label={`Past target date: ${summary.data.overdue}`} />}
        {manage && <Button variant="contained" sx={{ ml: 'auto' }} onClick={() => setForm(empty)}>Add recommendation</Button>}
      </Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Audit recommendations">
        <TableHead><TableRow>
          <TableCell>Year</TableCell><TableCell>Reference</TableCell><TableCell>Observation and recommendation</TableCell><TableCell>Office</TableCell>
          <TableCell>Target</TableCell><TableCell>Status</TableCell><TableCell>Action taken</TableCell><TableCell align="right" />
        </TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((r) => (
            <TableRow key={r.id}>
              <TableCell>{r.auditYear}</TableCell>
              <TableCell sx={{ minWidth: 140 }}>{r.reportReference}</TableCell>
              <TableCell sx={{ minWidth: 300 }}>
                <Typography variant="body2">{r.observation}</Typography>
                <Typography variant="body2" color="text.secondary">Recommendation: {r.recommendation}</Typography>
              </TableCell>
              <TableCell>{r.officeName ?? ''}{r.responsible ? <Typography variant="caption" sx={{ display: 'block' }}>{r.responsible}</Typography> : null}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(r.targetDate)}{r.overdue && <Chip size="small" color="error" label="Past due" sx={{ ml: 1 }} />}</TableCell>
              <TableCell><Chip size="small" color={REC_COLOR[r.status]} label={REC_STATUS[r.status]} /></TableCell>
              <TableCell sx={{ minWidth: 200 }}>
                {r.actionTaken}
                {r.reason && <Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">Reason: {r.reason}</Typography>}
              </TableCell>
              <TableCell align="right">
                {manage && <Button size="small" onClick={() => { update.reset(); setSt({ status: r.status === 'NOT_IMPLEMENTED' ? 'PARTIAL' : r.status, actionTaken: r.actionTaken ?? '', reason: r.reason ?? '', date: today() }); setStatusOf(r) }}>Update status</Button>}
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={8}>No audit recommendations recorded.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {form && (
        <Dialog open onClose={() => setForm(null)} maxWidth="md" fullWidth>
          <DialogTitle>Add audit recommendation</DialogTitle>
          <DialogContent>
            <ErrorAlert error={save.error} />
            <Stack sx={{ gap: 2 }}>
              <Stack direction="row" sx={{ gap: 2 }}>
                <TextField label="Audit year" type="number" required value={form.auditYear} onChange={(e) => setForm({ ...form, auditYear: e.target.value })} sx={{ maxWidth: 160 }} />
                <TextField label="Audit report reference" required placeholder="e.g. AAR 2025, Part II, Obs. 3" value={form.reportReference}
                  onChange={(e) => setForm({ ...form, reportReference: e.target.value })} sx={{ flex: 1 }} />
              </Stack>
              <TextField label="Audit observation" required multiline minRows={2} value={form.observation} onChange={(e) => setForm({ ...form, observation: e.target.value })} />
              <TextField label="Recommendation" required multiline minRows={2} value={form.recommendation} onChange={(e) => setForm({ ...form, recommendation: e.target.value })} />
              <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
                <PickField label="Office" value={form.officeId} onChange={(e) => setForm({ ...form, officeId: e.target.value })} sx={{ minWidth: 260, flex: 1 }}>
                  <MenuItem value="">None</MenuItem>
                  {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.name}</MenuItem>)}
                </PickField>
                <TextField label="Responsible" value={form.responsible} onChange={(e) => setForm({ ...form, responsible: e.target.value })} sx={{ minWidth: 220 }} />
                <TextField type="date" label="Target date" value={form.targetDate} onChange={(e) => setForm({ ...form, targetDate: e.target.value })}
                  slotProps={{ inputLabel: { shrink: true } }} sx={{ maxWidth: 180 }} />
              </Stack>
            </Stack>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setForm(null)}>Close</Button>
            <Button variant="contained" disabled={save.isPending || !form.reportReference.trim() || !form.observation.trim() || !form.recommendation.trim()}
              onClick={() => save.mutate(undefined, { onSuccess: () => setForm(null) })}>Save</Button>
          </DialogActions>
        </Dialog>
      )}
      {statusOf && (
        <Dialog open onClose={() => setStatusOf(null)} maxWidth="sm" fullWidth>
          <DialogTitle>Status of implementation</DialogTitle>
          <DialogContent>
            <ErrorAlert error={update.error} />
            <Typography variant="body2" sx={{ mb: 2 }}>{statusOf.reportReference}: {statusOf.recommendation}</Typography>
            <Stack sx={{ gap: 2 }}>
              <PickField label="Status" value={st.status} onChange={(e) => setSt({ ...st, status: e.target.value })}>
                {Object.entries(REC_STATUS).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
              </PickField>
              <TextField label="Management action taken" multiline minRows={2} required={st.status !== 'NOT_IMPLEMENTED'} value={st.actionTaken}
                onChange={(e) => setSt({ ...st, actionTaken: e.target.value })} />
              {st.status !== 'IMPLEMENTED' && (
                <TextField label="Reason for partial or no implementation" multiline minRows={2} required value={st.reason} onChange={(e) => setSt({ ...st, reason: e.target.value })} />
              )}
              <TextField type="date" label="As of" value={st.date} onChange={(e) => setSt({ ...st, date: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} sx={{ maxWidth: 180 }} />
            </Stack>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setStatusOf(null)}>Close</Button>
            <Button variant="contained" disabled={update.isPending} onClick={() => update.mutate(undefined, { onSuccess: () => setStatusOf(null) })}>Save</Button>
          </DialogActions>
        </Dialog>
      )}
    </>
  )
}

function Notices() {
  const { can } = useSession()
  const manage = can('coa:findings:manage')
  const list = useQuery({ queryKey: ['coa-notices'], queryFn: () => api<Notice[]>('/api/v1/coa-findings/notices') })
  const empty = { noticeType: 'DISALLOWANCE', noticeNo: '', noticeDate: today(), receivedOn: today(), transactionRef: '', amount: '', reason: '', personsLiable: '', responseDue: '' }
  const [form, setForm] = useState<typeof empty | null>(null)
  const [acting, setActing] = useState<{ notice: Notice; action: string } | null>(null)
  const [act, setAct] = useState({ amount: '', date: today(), reference: '' })
  const save = useAction(() => api('/api/v1/coa-findings/notices', { method: 'POST', body: { ...form, amount: Number(form!.amount), responseDue: form!.responseDue || null } }), [['coa-notices']])
  const run = useAction(() => api(`/api/v1/coa-findings/notices/${acting!.notice.id}/actions`, { method: 'POST',
    body: { action: acting!.action, amount: acting!.action === 'SETTLE' ? Number(act.amount) : null, date: act.date, reference: act.reference } }), [['coa-notices']])
  const set = (k: keyof typeof empty) => (e: { target: { value: string } }) => setForm({ ...form!, [k]: e.target.value })
  const open = (n: Notice) => n.status === 'OPEN' || n.status === 'APPEALED'
  return (
    <>
      {manage && <Stack direction="row" sx={{ mb: 2 }}><Button variant="contained" onClick={() => setForm(empty)}>Record notice</Button></Stack>}
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="COA notices">
        <TableHead><TableRow>
          <TableCell>Notice</TableCell><TableCell>Dated</TableCell><TableCell>Transaction</TableCell><TableCell align="right">Amount</TableCell>
          <TableCell align="right">Settled</TableCell><TableCell>Answer by</TableCell><TableCell>Status</TableCell><TableCell align="right" />
        </TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((n) => (
            <TableRow key={n.id}>
              <TableCell sx={{ minWidth: 180 }}>
                <Typography variant="body2">{n.noticeNo}</Typography>
                <Typography variant="caption" color="text.secondary">{NOTICE_TYPE[n.noticeType]}</Typography>
              </TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(n.noticeDate)}</TableCell>
              <TableCell sx={{ minWidth: 220 }}>
                {n.transactionRef}
                <Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{n.reason}</Typography>
              </TableCell>
              <TableCell align="right">{php(n.amount)}</TableCell>
              <TableCell align="right">{php(n.settledAmount)}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{open(n) ? formatDate(n.responseDue) : ''}</TableCell>
              <TableCell>
                <Chip size="small" label={NOTICE_STATUS[n.status]} color={n.status === 'OPEN' ? 'warning' : n.status === 'APPEALED' ? 'info' : 'success'} />
                {n.closingReference && <Typography variant="caption" sx={{ display: 'block' }}>{n.closingReference}</Typography>}
              </TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                {manage && open(n) && ['SETTLE', 'APPEAL', 'LIFT'].filter((a) => a !== 'APPEAL' || n.status === 'OPEN').map((a) => (
                  <Button key={a} size="small" onClick={() => { run.reset(); setAct({ amount: a === 'SETTLE' ? String(n.balance) : '', date: today(), reference: '' }); setActing({ notice: n, action: a }) }}>
                    {a === 'SETTLE' ? 'Settle' : a === 'APPEAL' ? 'Appeal' : 'Lift'}
                  </Button>
                ))}
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={8}>No notices recorded.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {form && (
        <Dialog open onClose={() => setForm(null)} maxWidth="md" fullWidth>
          <DialogTitle>Record COA notice</DialogTitle>
          <DialogContent>
            <ErrorAlert error={save.error} />
            <Stack sx={{ gap: 2 }}>
              <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
                <PickField label="Notice" value={form.noticeType} onChange={set('noticeType')} sx={{ minWidth: 240 }}>
                  {Object.entries(NOTICE_TYPE).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
                </PickField>
                <TextField label="Notice number" required value={form.noticeNo} onChange={set('noticeNo')} sx={{ minWidth: 200 }} />
                <TextField type="date" label="Dated" value={form.noticeDate} onChange={set('noticeDate')} slotProps={{ inputLabel: { shrink: true } }} sx={{ maxWidth: 170 }} />
                <TextField type="date" label="Received" value={form.receivedOn} onChange={set('receivedOn')} slotProps={{ inputLabel: { shrink: true } }} sx={{ maxWidth: 170 }} />
              </Stack>
              <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
                <TextField label="Transaction concerned" required placeholder="e.g. DV 2025-0123" value={form.transactionRef} onChange={set('transactionRef')} sx={{ flex: 1, minWidth: 260 }} />
                <TextField label="Amount" required type="number" value={form.amount} onChange={set('amount')} sx={{ maxWidth: 200 }} />
              </Stack>
              <TextField label="Reason" required multiline minRows={2} value={form.reason} onChange={set('reason')} />
              <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
                <TextField label="Persons liable" value={form.personsLiable} onChange={set('personsLiable')} sx={{ flex: 1, minWidth: 260 }} />
                <TextField type="date" label="Answer or appeal by" value={form.responseDue} onChange={set('responseDue')} slotProps={{ inputLabel: { shrink: true } }}
                  helperText="Leave blank: 90 days from receipt for a suspension, 6 months otherwise" sx={{ maxWidth: 260 }} />
              </Stack>
            </Stack>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setForm(null)}>Close</Button>
            <Button variant="contained" disabled={save.isPending || !form.noticeNo.trim() || !form.transactionRef.trim() || !form.reason.trim() || !(Number(form.amount) > 0)}
              onClick={() => save.mutate(undefined, { onSuccess: () => setForm(null) })}>Save</Button>
          </DialogActions>
        </Dialog>
      )}
      {acting && (
        <Dialog open onClose={() => setActing(null)} maxWidth="sm" fullWidth>
          <DialogTitle>{acting.action === 'SETTLE' ? 'Record settlement' : acting.action === 'APPEAL' ? 'Record appeal' : 'Record lifting'} · {acting.notice.noticeNo}</DialogTitle>
          <DialogContent>
            <ErrorAlert error={run.error} />
            <Stack sx={{ gap: 2 }}>
              {acting.action === 'SETTLE' && <TextField label="Amount settled" type="number" required value={act.amount} onChange={(e) => setAct({ ...act, amount: e.target.value })}
                helperText={`Left to settle: ${php(acting.notice.balance)}`} />}
              <TextField type="date" label="Date" value={act.date} onChange={(e) => setAct({ ...act, date: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} sx={{ maxWidth: 180 }} />
              <TextField label={acting.action === 'SETTLE' ? 'Official receipt or notice of settlement' : acting.action === 'APPEAL' ? 'Appeal reference' : 'Notice of settlement or decision'}
                required value={act.reference} onChange={(e) => setAct({ ...act, reference: e.target.value })} />
            </Stack>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setActing(null)}>Close</Button>
            <Button variant="contained" disabled={run.isPending || !act.reference.trim()} onClick={() => run.mutate(undefined, { onSuccess: () => setActing(null) })}>Save</Button>
          </DialogActions>
        </Dialog>
      )}
    </>
  )
}
