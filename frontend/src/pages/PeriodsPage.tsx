import { Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { FiscalYear, Period, PeriodStatus } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, useAction } from '../app/components'
import { YearEndItems } from './YearEndItems'
import { useSession } from '../app/session'

const LABEL: Record<PeriodStatus, string> = { FUTURE: 'Future', OPEN: 'Open', SOFT_CLOSED: 'Soft-closed', HARD_CLOSED: 'Hard-closed' }
const COLOR: Record<PeriodStatus, 'default' | 'success' | 'warning' | 'error'> = { FUTURE: 'default', OPEN: 'success', SOFT_CLOSED: 'warning', HARD_CLOSED: 'error' }

/** The moves a period manager can make from each status (reopening a hard close goes through approval). */
export function nextMoves(status: PeriodStatus): { to: PeriodStatus | 'REOPEN'; label: string }[] {
  switch (status) {
    case 'FUTURE': return [{ to: 'OPEN', label: 'Open' }]
    case 'OPEN': return [{ to: 'SOFT_CLOSED', label: 'Soft-close' }]
    case 'SOFT_CLOSED': return [{ to: 'OPEN', label: 'Reopen' }, { to: 'HARD_CLOSED', label: 'Hard-close' }]
    case 'HARD_CLOSED': return [{ to: 'REOPEN', label: 'Request reopening' }]
  }
}

export function PeriodsPage() {
  const { can } = useSession()
  const years = useQuery({ queryKey: ['fiscal-years'], queryFn: () => api<FiscalYear[]>('/api/v1/accounting/fiscal-years') })
  const [creating, setCreating] = useState(false)
  const [action, setAction] = useState<{ period: Period; to: PeriodStatus | 'REOPEN'; label: string } | null>(null)
  const [closingYear, setClosingYear] = useState<number | null>(null)
  const closeYear = useAction((reason: string) => api(`/api/v1/accounting/fiscal-years/${closingYear}/year-end-requests`, { method: 'POST', body: { reason } }),
    [['fiscal-years']])
  const act = useAction((reason: string) => action!.to === 'REOPEN'
    ? api(`/api/v1/accounting/periods/${action!.period.id}/reopen-requests`, { method: 'POST', body: { reason } })
    : api(`/api/v1/accounting/periods/${action!.period.id}/status`, { method: 'POST', body: { status: action!.to, reason } }),
  [['fiscal-years']])
  const manage = can('acct:period:manage')
  return (
    <>
      <PageHeader title="Fiscal years and periods"
        subtitle="Twelve monthly periods plus the approved number of adjustment periods. Soft close stops subledger posting; hard close stops all posting and needs an approved request to reopen."
        actions={manage && <Button variant="contained" onClick={() => setCreating(true)}>New fiscal year</Button>} />
      <ErrorAlert error={years.error} />
      {(years.data ?? []).map((y) => (
        <Stack key={y.id} sx={{ mb: 3 }}>
          <Stack direction="row" sx={{ alignItems: 'center', gap: 2 }}>
            <Typography variant="h6" component="h3">FY {y.yearNo} <Typography component="span" variant="body2" color="text.secondary">({formatDate(y.startDate)} – {formatDate(y.endDate)})</Typography></Typography>
            {y.closedAt ? <Chip size="small" color="error" label={`closed ${formatDate(y.closedAt)}`} />
              : manage && <Button size="small" onClick={() => setClosingYear(y.yearNo)}>Year-end closing…</Button>}
          </Stack>
          <Table size="small" aria-label={`Periods of FY ${y.yearNo}`}>
            <TableHead><TableRow><TableCell>#</TableCell><TableCell>Period</TableCell><TableCell>Dates</TableCell><TableCell>Status</TableCell><TableCell align="right" /></TableRow></TableHead>
            <TableBody>
              {y.periods.map((p) => (
                <TableRow key={p.id}>
                  <TableCell>{p.periodNo}</TableCell>
                  <TableCell>{p.name}</TableCell>
                  <TableCell>{formatDate(p.startDate)} – {formatDate(p.endDate)}</TableCell>
                  <TableCell>
                    <Chip size="small" color={COLOR[p.status]} label={LABEL[p.status]} />
                    {p.reopenPending && <Chip size="small" sx={{ ml: 1 }} variant="outlined" label="Reopening requested" />}
                  </TableCell>
                  <TableCell align="right">
                    {manage && !p.reopenPending && nextMoves(p.status).map((m) => (
                      <Button key={m.label} size="small" onClick={() => setAction({ period: p, ...m })}>{m.label}</Button>
                    ))}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </Stack>
      ))}
      {years.data?.length === 0 && <Typography>No fiscal years yet.</Typography>}
      {creating && <NewYearDialog onClose={() => setCreating(false)} />}
      {closingYear && (
        <ReasonDialog open title={`Close fiscal year ${closingYear}`} confirmLabel="Submit for approval" danger busy={closeYear.isPending} error={closeYear.error}
          description="Needs every monthly period hard-closed and an adjustment period open. On approval, income and expense are closed into the approved equity account and the year accepts no more postings."
          onConfirm={(r) => closeYear.mutate(r, { onSuccess: () => setClosingYear(null) })} onClose={() => { closeYear.reset(); setClosingYear(null) }} />
      )}
      {action && (
        <ReasonDialog open title={`${action.label}: ${action.period.name}`} confirmLabel={action.label}
          danger={action.to === 'HARD_CLOSED'} busy={act.isPending} error={act.error}
          description={action.to === 'HARD_CLOSED' ? 'After a hard close nobody can post to this period. Reopening needs an approved request.'
            : action.to === 'REOPEN' ? 'The Controller (or whoever the workflow names) must approve before the period reopens.' : undefined}
          onConfirm={(reason) => act.mutate(reason, { onSuccess: () => setAction(null) })}
          onClose={() => { act.reset(); setAction(null) }} />
      )}
      <YearEndItems />
    </>
  )
}

function NewYearDialog({ onClose }: { onClose: () => void }) {
  const [yearNo, setYearNo] = useState(String(new Date().getFullYear() + 1))
  const [reason, setReason] = useState('')
  const create = useAction(() => api('/api/v1/accounting/fiscal-years', { method: 'POST', body: { yearNo: Number(yearNo), reason } }), [['fiscal-years']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>New fiscal year</DialogTitle>
      <DialogContent>
        <ErrorAlert error={create.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Year" value={yearNo} onChange={(e) => setYearNo(e.target.value)} slotProps={{ htmlInput: { inputMode: 'numeric' } }}
            helperText="Starts 1 January; periods are created as Future" />
          <TextField label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} required />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={create.isPending || !reason.trim()} onClick={() => create.mutate(undefined, { onSuccess: onClose })}>Create</Button>
      </DialogActions>
    </Dialog>
  )
}
