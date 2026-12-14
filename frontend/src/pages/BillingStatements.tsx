import { Alert, Button, Checkbox, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { BillingCustomer, BillingOptions, Ref, UnitNode } from '../api/types'
import { ErrorAlert, formatDate, formatDateTime, readableCode, today, useAction } from '../app/components'
import { useSearchParams } from 'react-router'
import { useFundNames, useOfficeNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'
import { TemplatePicker } from './BillingContentTemplates'
import type { ContentTemplate } from './BillingContentTemplates'
import { PenaltyBillDialog, RecurringDetailsDialog, RecurringEditDialog } from './BillingSchedules'
import type { PenaltyProposal, RecurringSchedule } from './BillingSchedules'

function useBillingLookups() {
  const customers = useQuery({ queryKey: ['bill-customers', ''], queryFn: () => api<BillingCustomer[]>('/api/v1/billing/customers') }).data ?? []
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') }).data ?? []
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units') }).data ?? []
  const options = useQuery({ queryKey: ['bill-options'], queryFn: () => api<BillingOptions>('/api/v1/billing/options') }).data
  return { customers, funds, units, options }
}

// --- statements of account: BillingAccountStatements.tsx ---

// --- recurring bills ---

type Recurring = RecurringSchedule

export function RecurringTab({ onOpenBill }: { onOpenBill?: (billId: string) => void } = {}) {
  const { can } = useSession()
  const lookups = useBillingLookups()
  const [editing, setEditing] = useState<Recurring | null>(null)
  const [viewing, setViewing] = useState<Recurring | null>(null)
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const list = useQuery({ queryKey: ['bill-recurring'], queryFn: () => api<Recurring[]>('/api/v1/billing/recurring') })
  const generate = useAction(() => api<{ raised: number; finalized: number; billNos: string[]; problems: string[] }>('/api/v1/billing/recurring/generate', { method: 'POST', body: {} }), [['bill-recurring'], ['bills']])
  const status = useAction((p: { id: string; status: string }) => api(`/api/v1/billing/recurring/${p.id}/status`, { method: 'POST', body: { status: p.status } }), [['bill-recurring']])
  const [creating, setCreating] = useState(false)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        {can('bill:bill:create') && <Button variant="contained" onClick={() => setCreating(true)}>New recurring bill</Button>}
        {can('bill:bill:create') && <Button disabled={generate.isPending} onClick={() => generate.mutate(undefined)}>Raise due bills now</Button>}
      </Stack>
      <ErrorAlert error={list.error ?? generate.error ?? status.error} />
      {generate.data && <Alert severity={generate.data.problems.length ? 'warning' : 'success'} sx={{ mb: 2 }}>
        Raised {generate.data.raised} bill(s), {generate.data.finalized} finalized{generate.data.billNos.length ? `: ${generate.data.billNos.join(', ')}` : ''}.{generate.data.problems.map((x, k) => <div key={k}>{x}</div>)}
      </Alert>}
      <Table size="small" aria-label="Recurring bills">
        <TableHead><TableRow><TableCell>Customer</TableCell><TableCell>Particulars</TableCell><TableCell>Every</TableCell><TableCell align="right">Amount</TableCell><TableCell>Next bill</TableCell><TableCell>Raised</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((r) => (
            <TableRow key={r.id}>
              <TableCell>{r.customerNo} {r.customerName}</TableCell><TableCell>{r.particulars}<div style={{ fontSize: 12 }}>{r.contentTemplateName ? `from template ${r.contentTemplateName} · ` : ''}{r.changes ? `changed ${r.changes} time(s) · ` : ''}{fundName(r.fundCode)} · {officeName(r.orgUnitCode)} · due in {r.dueDays} days{r.autoFinalize ? ' · finalized at once' : ' · as drafts'}</div></TableCell>
              <TableCell>{r.frequency.toLowerCase().replace('_', '-')}</TableCell><TableCell align="right">{peso(r.amountPerBill)}</TableCell>
              <TableCell>{formatDate(r.nextBillDate)}{r.endDate ? ` (until ${formatDate(r.endDate)})` : ''}</TableCell><TableCell>{r.billsRaised}</TableCell><TableCell>{readableCode(r.status)}</TableCell>
              <TableCell align="right"><Button size="small" onClick={() => setViewing(r)}>Details</Button>{can('bill:bill:create') && r.status !== 'ENDED' && <>
                <Button size="small" onClick={() => setEditing(r)}>Change</Button>
                <Button size="small" onClick={() => status.mutate({ id: r.id, status: r.status === 'ACTIVE' ? 'PAUSED' : 'ACTIVE' })}>{r.status === 'ACTIVE' ? 'Pause' : 'Resume'}</Button>
                <Button size="small" color="error" onClick={() => status.mutate({ id: r.id, status: 'ENDED' })}>End</Button></>}</TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={8}>No recurring bills.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <RecurringDialog onClose={() => setCreating(false)} />}
      {editing && <RecurringEditDialog schedule={editing} options={lookups.options} onClose={() => setEditing(null)} />}
      {viewing && <RecurringDetailsDialog schedule={viewing} onClose={() => setViewing(null)} onOpenBill={onOpenBill} />}
    </>
  )
}

function RecurringDialog({ onClose }: { onClose: () => void }) {
  const m = useBillingLookups()
  const [f, setF] = useState({ customerId: '', fundCode: '', orgUnitId: '', particulars: '', narrative: '', revenueCode: '', description: '', quantity: '1', unitPrice: '', taxCode: '',
    frequency: 'MONTHLY', firstBillDate: today(), endDate: '', dueDays: '15', autoFinalize: false, collectionInstructions: '' })
  const [template, setTemplate] = useState<ContentTemplate | null>(null)
  const pick = (t: ContentTemplate | null) => {
    setTemplate(t)
    if (!t) return
    const l = t.lines[0]
    setF({ ...f, customerId: t.customerId ?? f.customerId, fundCode: t.fundCode ?? f.fundCode, orgUnitId: t.orgUnitId ?? f.orgUnitId, particulars: t.particulars,
      narrative: t.narrative ?? '', collectionInstructions: t.collectionInstructions ?? '', dueDays: String(t.dueDays), revenueCode: l?.revenueCode ?? '',
      description: l?.description ?? '', quantity: String(l?.quantity ?? '1'), unitPrice: String(l?.unitPrice ?? ''), taxCode: l?.taxCode ?? '' })
  }
  const several = (template?.lines.length ?? 0) > 1
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const save = useAction(() => api('/api/v1/billing/recurring', { method: 'POST', body: {
    customerId: f.customerId, fundCode: f.fundCode, orgUnitId: f.orgUnitId, particulars: f.particulars, narrative: f.narrative || null,
    collectionInstructions: f.collectionInstructions || null, contentTemplateId: template?.id ?? null,
    lines: several ? null : [{ kind: 'ITEM', component: 'PRINCIPAL', revenueCode: f.revenueCode, description: f.description, quantity: f.quantity, unitPrice: f.unitPrice, discount: null, taxCode: f.taxCode || null }],
    frequency: f.frequency, firstBillDate: f.firstBillDate, endDate: f.endDate || null, dueDays: Number(f.dueDays), autoFinalize: f.autoFinalize } }), [['bill-recurring']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>New recurring bill</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TemplatePicker value={template?.id ?? ''} onPick={pick} />
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <PickField label="Customer" value={f.customerId} onChange={set('customerId')} sx={{ minWidth: 240 }}>{m.customers.map((c) => <MenuItem key={c.id} value={c.id}>{c.customerNo} {c.name}</MenuItem>)}</PickField>
            <PickField label="Fund" value={f.fundCode} onChange={set('fundCode')} sx={{ minWidth: 150 }}>{m.funds.map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}</PickField>
            <PickField label="Billing office" value={f.orgUnitId} onChange={set('orgUnitId')} sx={{ minWidth: 180 }}>{m.units.map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}</PickField>
          </Stack>
          <TextField label="Particulars" value={f.particulars} onChange={set('particulars')} />
          <TextField label="Narrative (services provided)" value={f.narrative} onChange={set('narrative')} multiline minRows={3} slotProps={{ htmlInput: { maxLength: 20000 } }} />
          <TextField label="Collection instructions (optional)" value={f.collectionInstructions} onChange={set('collectionInstructions')} multiline minRows={2} slotProps={{ htmlInput: { maxLength: 4000 } }} />
          {several && <Alert severity="info">The {template!.lines.length} lines of the template {template!.name} are billed; change them later with Change.</Alert>}
          {!several && <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <PickField label="Revenue" value={f.revenueCode} onChange={set('revenueCode')} sx={{ minWidth: 160 }}>{(m.options?.revenueCodes ?? []).map((c) => <MenuItem key={c} value={c}>{readableCode(c)}</MenuItem>)}</PickField>
            <TextField label="Line description" value={f.description} onChange={set('description')} sx={{ flex: '1 1 200px' }} />
            <TextField label="Quantity" value={f.quantity} onChange={set('quantity')} sx={{ width: 100, minWidth: 100 }} />
            <TextField label="Unit price" value={f.unitPrice} onChange={set('unitPrice')} sx={{ width: 140, minWidth: 140 }} />
            <PickField label="Tax" value={f.taxCode} onChange={set('taxCode')} sx={{ minWidth: 140 }}><MenuItem value="">None</MenuItem>{(m.options?.taxes ?? []).map((t) => <MenuItem key={t.code} value={t.code}>{t.name}</MenuItem>)}</PickField>
          </Stack>}
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', alignItems: 'center' }}>
            <PickField label="Every" value={f.frequency} onChange={set('frequency')} sx={{ minWidth: 150 }}>
              {['MONTHLY', 'QUARTERLY', 'SEMI_ANNUAL', 'ANNUAL'].map((x) => <MenuItem key={x} value={x}>{x.toLowerCase().replace('_', '-')}</MenuItem>)}</PickField>
            <TextField type="date" label="First bill" value={f.firstBillDate} onChange={set('firstBillDate')} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField type="date" label="Last bill by (optional)" value={f.endDate} onChange={set('endDate')} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField label="Due in (days)" value={f.dueDays} onChange={set('dueDays')} sx={{ width: 120, minWidth: 120 }} />
            <FormControlLabel control={<Checkbox checked={f.autoFinalize} onChange={(e) => setF({ ...f, autoFinalize: e.target.checked })} />} label="Finalize at once" />
          </Stack>
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={save.isPending} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button></DialogActions>
    </Dialog>
  )
}

// --- late-payment penalties ---

type Proposal = PenaltyProposal

interface ChargeAdjustment { id: string; billId: string; billStatus: string; ofBillNo: string; customerName: string; computed: number; proposed: number; reason: string; status: string; requestedBy: string; requestedAt: string; decidedBy: string | null; decidedAt: string | null; decisionReason: string | null }

export function PenaltiesTab({ onOpen }: { onOpen: (billId: string) => void }) {
  const { can } = useSession()
  const [, setParams] = useSearchParams()
  const [asOf, setAsOf] = useState(today())
  const list = useQuery({ queryKey: ['bill-penalties', asOf], queryFn: () => api<Proposal[]>(`/api/v1/billing/penalties?asOf=${asOf}`) })
  const adjustments = useQuery({ queryKey: ['bill-charge-adjustments'], queryFn: () => api<ChargeAdjustment[]>('/api/v1/billing/charge-adjustments') })
  const [raising, setRaising] = useState<Proposal | null>(null)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
        <TextField type="date" size="small" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <Typography variant="body2" color="text.secondary" sx={{ flex: '1 1 300px' }}>Computed from the approved late-payment rule on the unpaid principal, less penalties already billed; the rule's fees may be billed with it. An amount other than the computed needs a reason and a billing supervisor's approval.</Typography>
        <Button size="small" onClick={() => setParams({ tab: 'notes' })}>Waive or reduce a billed penalty or fee</Button>
      </Stack>
      <ErrorAlert error={list.error ?? adjustments.error} />
      <Table size="small" aria-label="Late-payment penalties">
        <TableHead><TableRow><TableCell>Bill</TableCell><TableCell>Customer</TableCell><TableCell>Due</TableCell><TableCell align="right">Months late</TableCell><TableCell align="right">Unpaid principal</TableCell><TableCell align="right">Already billed</TableCell><TableCell align="right">Computed</TableCell><TableCell>Fees</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((p) => (
            <TableRow key={p.billId}>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{p.billNo}</TableCell><TableCell sx={{ minWidth: 160 }}>{p.customerNo} {p.customerName}{p.customerType === 'INTERNAL' ? ' (internal)' : ''}</TableCell><TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(p.dueDate)}<br />{p.daysLate} days late</TableCell>
              <TableCell align="right">{p.monthsLate}</TableCell><TableCell align="right">{peso(p.unpaidPrincipal)}</TableCell><TableCell align="right">{peso(p.alreadyBilled)}</TableCell><TableCell align="right">{peso(p.computed)}</TableCell>
              <TableCell>{p.fees.map((f) => <div key={f.code} style={{ fontSize: 12 }}>{f.name} {peso(f.computed)}</div>)}</TableCell>
              <TableCell>{can('bill:bill:create') && (p.computed > 0 || p.fees.length > 0) && <Button size="small" onClick={() => setRaising(p)}>Raise penalty bill</Button>}</TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={9}>No overdue bills past their grace period.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {(adjustments.data?.length ?? 0) > 0 && <>
        <Typography variant="subtitle1" sx={{ mt: 3 }}>Adjusted penalties and fees</Typography>
        <Typography variant="body2" color="text.secondary">Approved or disapproved by a billing supervisor from the task list; the penalty bill is finalized once approved.</Typography>
        <Table size="small" aria-label="Adjusted penalties and fees">
          <TableHead><TableRow><TableCell>On bill</TableCell><TableCell>Customer</TableCell><TableCell align="right">Computed</TableCell><TableCell align="right">Billed</TableCell><TableCell>Reason</TableCell><TableCell>Asked by</TableCell><TableCell>Decision</TableCell></TableRow></TableHead>
          <TableBody>
            {adjustments.data!.map((a) => <TableRow key={a.id} hover sx={{ cursor: 'pointer' }} onClick={() => onOpen(a.billId)}>
              <TableCell>{a.ofBillNo}</TableCell><TableCell>{a.customerName}</TableCell><TableCell align="right">{peso(a.computed)}</TableCell><TableCell align="right">{peso(a.proposed)}</TableCell>
              <TableCell>{a.reason}</TableCell><TableCell>{a.requestedBy}<div style={{ fontSize: 12 }}>{formatDateTime(a.requestedAt)}</div></TableCell>
              <TableCell>{a.status === 'PENDING' ? 'Waiting for approval' : `${readableCode(a.status)} by ${a.decidedBy}`}{a.decidedAt && <div style={{ fontSize: 12 }}>{formatDateTime(a.decidedAt)}{a.decisionReason ? ` · ${a.decisionReason}` : ''}</div>}</TableCell>
            </TableRow>)}
          </TableBody>
        </Table>
      </>}
      {raising && <PenaltyBillDialog proposal={raising} onClose={() => setRaising(null)} onRaised={(id) => { setRaising(null); onOpen(id) }} />}
    </>
  )
}
