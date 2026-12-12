import { Alert, Button, Checkbox, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { BillingOptions } from '../api/types'
import { ErrorAlert, formatDate, formatDateTime, readableCode, useAction } from '../app/components'
import { ContentLinesEditor, blankContentLine, linesBody } from './BillingContentTemplates'
import type { ContentLine } from './BillingContentTemplates'
import { peso } from './JournalsPage'

/** A recurring schedule as the server shows it (TOR 16.1). */
export interface RecurringSchedule {
  id: string; customerNo: string; customerName: string; fundCode: string; orgUnitCode: string; particulars: string; frequency: string; nextBillDate: string
  endDate: string | null; dueDays: number; autoFinalize: boolean; status: string; billsRaised: number; amountPerBill: number; narrative: string | null
  collectionInstructions: string | null; lines: ContentLine[]; contentTemplateName: string | null; changes: number
}

const FIELD_NAMES: Record<string, string> = {
  particulars: 'Particulars', narrative: 'Narrative', collectionInstructions: 'Collection instructions', lines: 'Lines', endDate: 'Last bill by',
  dueDays: 'Due in (days)', autoFinalize: 'Finalized at once', status: 'Status',
}

function shown(key: string, v: unknown): string {
  if (v === null || v === undefined || v === '') return '(none)'
  if (key === 'lines' && Array.isArray(v)) return v.map((l: { description?: string; quantity?: number; unitPrice?: number }) => `${l.description} ${l.quantity} × ${peso(Number(l.unitPrice))}`).join('; ')
  if (key === 'status') return readableCode(String(v))
  if (typeof v === 'boolean') return v ? 'Yes' : 'No'
  return String(v)
}

/** Changes a schedule's lines, wording, instructions, end date, due days or finalizing, with the reason (kept before and after). */
export function RecurringEditDialog({ schedule, options, onClose }: { schedule: RecurringSchedule; options: BillingOptions | undefined; onClose: () => void }) {
  const [f, setF] = useState({ particulars: schedule.particulars, narrative: schedule.narrative ?? '', collectionInstructions: schedule.collectionInstructions ?? '',
    endDate: schedule.endDate ?? '', dueDays: String(schedule.dueDays), autoFinalize: schedule.autoFinalize, reason: '' })
  const [lines, setLines] = useState<ContentLine[]>(schedule.lines.length ? schedule.lines : [blankContentLine()])
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const save = useAction(() => api(`/api/v1/billing/recurring/${schedule.id}`, { method: 'PUT', body: { ...f, narrative: f.narrative || null,
    collectionInstructions: f.collectionInstructions || null, endDate: f.endDate || null, dueDays: Number(f.dueDays), lines: linesBody(lines) } }),
  [['bill-recurring'], ['bill-recurring-changes', schedule.id], ['bill-recurring-preview', schedule.id]])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>Change the schedule · {schedule.customerName}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Alert severity="info" sx={{ mb: 2 }}>The change applies from the next bill on {formatDate(schedule.nextBillDate)}; bills already raised are not touched. The schedule before and after is kept with the reason.</Alert>
        <Stack sx={{ gap: 2 }}>
          <TextField label="Particulars" value={f.particulars} onChange={set('particulars')} required slotProps={{ htmlInput: { maxLength: 1000 } }} />
          <TextField label="Narrative (services provided)" value={f.narrative} onChange={set('narrative')} multiline minRows={3} slotProps={{ htmlInput: { maxLength: 20000 } }} />
          <TextField label="Collection instructions" value={f.collectionInstructions} onChange={set('collectionInstructions')} multiline minRows={2} slotProps={{ htmlInput: { maxLength: 4000 } }} />
          <ContentLinesEditor lines={lines} setLines={setLines} options={options} />
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', alignItems: 'center' }}>
            <TextField type="date" label="Last bill by (optional)" value={f.endDate} onChange={set('endDate')} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField label="Due in (days)" value={f.dueDays} onChange={set('dueDays')} sx={{ width: 130, minWidth: 130 }} />
            <FormControlLabel control={<Checkbox checked={f.autoFinalize} onChange={(e) => setF({ ...f, autoFinalize: e.target.checked })} />} label="Finalize at once" />
          </Stack>
          <TextField label="Reason for the change" value={f.reason} onChange={set('reason')} required multiline minRows={2} slotProps={{ htmlInput: { maxLength: 1000 } }} />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={save.isPending || !f.reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save change</Button></DialogActions>
    </Dialog>
  )
}

/** A schedule's next bill dates, the bills it raised and its changes. */
export function RecurringDetailsDialog({ schedule, onClose, onOpenBill }: { schedule: RecurringSchedule; onClose: () => void; onOpenBill?: (billId: string) => void }) {
  const preview = useQuery({ queryKey: ['bill-recurring-preview', schedule.id], queryFn: () => api<{ billDate: string; dueDate: string }[]>(`/api/v1/billing/recurring/${schedule.id}/preview?count=12`) })
  const raised = useQuery({ queryKey: ['bill-recurring-bills', schedule.id], queryFn: () => api<{ id: string; billNo: string | null; status: string; billDate: string; dueDate: string; total: number; balance: number }[]>(`/api/v1/billing/recurring/${schedule.id}/bills`) })
  const changes = useQuery({ queryKey: ['bill-recurring-changes', schedule.id], queryFn: () => api<{ changedAt: string; changedBy: string; reason: string; before: Record<string, unknown>; after: Record<string, unknown> }[]>(`/api/v1/billing/recurring/${schedule.id}/changes`) })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{schedule.particulars} · {schedule.customerName}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={preview.error ?? raised.error ?? changes.error} />
        {schedule.contentTemplateName && <Typography variant="body2" color="text.secondary">Made from the bill template {schedule.contentTemplateName}</Typography>}
        {schedule.narrative && <Typography variant="body2" sx={{ whiteSpace: 'pre-wrap', my: 1 }}>{schedule.narrative}</Typography>}
        {schedule.collectionInstructions && <Typography variant="body2" sx={{ whiteSpace: 'pre-wrap', mb: 1 }}><b>Collection instructions:</b> {schedule.collectionInstructions}</Typography>}
        <Typography variant="subtitle2" sx={{ mt: 1 }}>Next bills</Typography>
        <Typography variant="body2" aria-label="Next bill dates">{(preview.data ?? []).map((d) => `${formatDate(d.billDate)} (due ${formatDate(d.dueDate)})`).join(' · ') || 'None: the schedule has ended.'}</Typography>
        <Typography variant="subtitle2" sx={{ mt: 2 }}>Bills raised</Typography>
        <Table size="small" aria-label="Bills raised">
          <TableHead><TableRow><TableCell>Bill</TableCell><TableCell>Date</TableCell><TableCell>Due</TableCell><TableCell align="right">Total</TableCell><TableCell align="right">Balance</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
          <TableBody>
            {(raised.data ?? []).map((b) => <TableRow key={b.id} hover sx={{ cursor: onOpenBill ? 'pointer' : undefined }} onClick={() => onOpenBill?.(b.id)}>
              <TableCell>{b.billNo ?? '(draft)'}</TableCell><TableCell>{formatDate(b.billDate)}</TableCell><TableCell>{formatDate(b.dueDate)}</TableCell>
              <TableCell align="right">{peso(b.total)}</TableCell><TableCell align="right">{peso(b.balance)}</TableCell><TableCell>{readableCode(b.status)}</TableCell></TableRow>)}
            {raised.data?.length === 0 && <TableRow><TableCell colSpan={6}>No bills raised yet.</TableCell></TableRow>}
          </TableBody>
        </Table>
        <Typography variant="subtitle2" sx={{ mt: 2 }}>Changes</Typography>
        <Table size="small" aria-label="Schedule changes">
          <TableHead><TableRow><TableCell>When</TableCell><TableCell>By</TableCell><TableCell>Reason</TableCell><TableCell>Changed</TableCell></TableRow></TableHead>
          <TableBody>
            {(changes.data ?? []).map((c, i) => <TableRow key={i}><TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(c.changedAt)}</TableCell><TableCell>{c.changedBy}</TableCell><TableCell>{c.reason}</TableCell>
              <TableCell>{Object.keys(c.after).map((k) => <div key={k}><b>{FIELD_NAMES[k] ?? readableCode(k)}:</b> {shown(k, c.before[k])} → {shown(k, c.after[k])}</div>)}</TableCell></TableRow>)}
            {changes.data?.length === 0 && <TableRow><TableCell colSpan={4}>Not changed since it was set up.</TableCell></TableRow>}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

/** An overdue bill's computed penalty and the fees of the approved rule. */
export interface PenaltyProposal {
  billId: string; billNo: string; customerNo: string; customerName: string; dueDate: string; daysLate: number; monthsLate: number; unpaidPrincipal: number
  alreadyBilled: number; computed: number; customerType: string; fees: { code: string; name: string; computed: number; basis: string }[]
}

/** A charge of an earlier penalty bill, to start a resubmission from. */
export interface EarlierCharge { code: string; proposed: number }

/**
 * Raises a penalty bill with the fees chosen; any amount other than the computed needs a reason and another person's
 * approval. With {@code resubmitOf} it replaces that draft (its adjustment waiting, rejected or withdrawn), starting
 * from the amounts set then.
 */
export function PenaltyBillDialog({ proposal, onClose, onRaised, resubmitOf, earlier }: {
  proposal: PenaltyProposal; onClose: () => void; onRaised: (billId: string) => void; resubmitOf?: string; earlier?: EarlierCharge[]
}) {
  const before = (code: string) => earlier?.find((c) => c.code === code)?.proposed
  const [penalty, setPenalty] = useState(String(before('PENALTY') ?? proposal.computed))
  const [chosen, setChosen] = useState<Record<string, string | undefined>>(() =>
    Object.fromEntries(proposal.fees.filter((f) => before(f.code) !== undefined).map((f) => [f.code, String(before(f.code))])))
  const [reason, setReason] = useState('')
  const amount = (s: string) => Number(s.replace(/,/g, ''))
  const charges = [{ name: 'Late-payment penalty', computed: proposal.computed, proposed: amount(penalty) },
    ...proposal.fees.filter((f) => chosen[f.code] !== undefined).map((f) => ({ name: f.name, computed: f.computed, proposed: amount(chosen[f.code]!) }))]
  const adjusted = charges.some((c) => Math.round(c.computed * 100) !== Math.round(c.proposed * 100))
  const total = charges.reduce((s, c) => s + (Number.isFinite(c.proposed) ? c.proposed : 0), 0)
  const raise = useAction(() => api<{ id: string }>(resubmitOf ? `/api/v1/billing/bills/${resubmitOf}/penalty/resubmit` : `/api/v1/billing/bills/${proposal.billId}/penalty`, { method: 'POST', body: {
    amount: penalty, reason: reason.trim() || null, dueDate: null,
    fees: proposal.fees.filter((f) => chosen[f.code] !== undefined).map((f) => ({ code: f.code, amount: chosen[f.code] })) } }),
    [['bill-penalties'], ['bills'], ['bill-charge-adjustments'], ...(resubmitOf ? [['bill', resubmitOf]] : [])])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{resubmitOf ? 'Resubmit the penalty bill' : 'Penalty bill'} on {proposal.billNo} · {proposal.customerName}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={raise.error} />
        {resubmitOf && <Alert severity="info" sx={{ mb: 2 }}>This draft is cancelled and a new penalty bill is raised with the amounts below. If an approval is still waiting, it is withdrawn.</Alert>}
        <Typography variant="body2" sx={{ mb: 2 }}>{proposal.daysLate} days late ({proposal.monthsLate} month(s)) on an unpaid principal of {peso(proposal.unpaidPrincipal)}; penalties already billed {peso(proposal.alreadyBilled)}.</Typography>
        <Table size="small" aria-label="Penalty and fees">
          <TableHead><TableRow><TableCell>Charge</TableCell><TableCell>Basis</TableCell><TableCell align="right">Computed</TableCell><TableCell>To bill</TableCell></TableRow></TableHead>
          <TableBody>
            <TableRow><TableCell>Late-payment penalty</TableCell><TableCell>Approved late-payment rule</TableCell><TableCell align="right">{peso(proposal.computed)}</TableCell>
              <TableCell><TextField size="small" value={penalty} onChange={(e) => setPenalty(e.target.value)} sx={{ width: 140, minWidth: 140 }} slotProps={{ htmlInput: { 'aria-label': 'Penalty to bill', inputMode: 'decimal' } }} /></TableCell></TableRow>
            {proposal.fees.map((f) => <TableRow key={f.code}>
              <TableCell><FormControlLabel control={<Checkbox checked={chosen[f.code] !== undefined} onChange={(e) => setChosen({ ...chosen, [f.code]: e.target.checked ? String(f.computed) : undefined })} />} label={f.name} /></TableCell>
              <TableCell>{f.basis === 'fixed' ? 'Fixed amount' : f.basis}</TableCell><TableCell align="right">{peso(f.computed)}</TableCell>
              <TableCell>{chosen[f.code] !== undefined && <TextField size="small" value={chosen[f.code]} onChange={(e) => setChosen({ ...chosen, [f.code]: e.target.value })} sx={{ width: 140, minWidth: 140 }} slotProps={{ htmlInput: { 'aria-label': `${f.name} to bill`, inputMode: 'decimal' } }} />}</TableCell>
            </TableRow>)}
          </TableBody>
        </Table>
        <Typography sx={{ mt: 1 }}>Total to bill <b>{peso(total)}</b></Typography>
        {adjusted && <Alert severity="warning" sx={{ mt: 1 }}>An amount differs from the computed one: give the reason. The penalty bill is finalized only after a billing supervisor approves the adjustment.</Alert>}
        <TextField label={adjusted ? 'Reason for the adjustment' : 'Reason (optional)'} value={reason} onChange={(e) => setReason(e.target.value)} required={adjusted} fullWidth multiline minRows={2} sx={{ mt: 2 }} slotProps={{ htmlInput: { maxLength: 1000 } }} />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={raise.isPending || total <= 0 || (adjusted && !reason.trim())} onClick={() => raise.mutate(undefined, { onSuccess: (b) => onRaised(b.id) })}>{resubmitOf ? 'Resubmit' : 'Raise penalty bill'}</Button></DialogActions>
    </Dialog>
  )
}
