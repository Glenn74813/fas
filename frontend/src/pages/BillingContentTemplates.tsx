import { Alert, Button, Checkbox, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { BillingCustomer, BillingOptions, Ref, UnitNode } from '../api/types'
import { ErrorAlert, ReasonDialog, formatDateTime, readableCode, today, useAction } from '../app/components'
import { useFundNames, useOfficeNames } from '../app/names'
import { useSession } from '../app/session'
import { PickField } from '../app/PickField'
import { peso } from './JournalsPage'

/** A bill line as the server keeps it in templates and schedules. */
export interface ContentLine { kind: string; component: string; revenueCode: string; description: string; quantity: number | string; unitPrice: number | string; discount: number | string | null; taxCode: string | null }

/** A saved bill template (TOR 16.1): the content of a bill issued again and again. */
export interface ContentTemplate {
  id: string; name: string; description: string | null; customerId: string | null; customerNo: string | null; customerName: string | null
  fundCode: string | null; orgUnitId: string | null; orgUnitCode: string | null; particulars: string; narrative: string | null; collectionInstructions: string | null
  lines: ContentLine[]; dueDays: number; amount: number; status: string; timesUsed: number; createdBy: string; createdAt: string
  updatedBy: string | null; updatedAt: string | null; recurringSchedules: number
}

export function useContentTemplates(includeRetired = false) {
  return useQuery({ queryKey: ['bill-content-templates', includeRetired], queryFn: () => api<ContentTemplate[]>(`/api/v1/billing/content-templates?includeRetired=${includeRetired}`) })
}

function useLookups() {
  const customers = useQuery({ queryKey: ['bill-customers', ''], queryFn: () => api<BillingCustomer[]>('/api/v1/billing/customers') }).data ?? []
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') }).data ?? []
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units') }).data ?? []
  const options = useQuery({ queryKey: ['bill-options'], queryFn: () => api<BillingOptions>('/api/v1/billing/options') }).data
  return { customers: customers.filter((c) => c.status === 'ACTIVE'), funds, units, options }
}

/** "Start from a saved template": picks an active template for the bill or schedule form. */
export function TemplatePicker({ value, onPick, sx }: { value: string; onPick: (t: ContentTemplate | null) => void; sx?: object }) {
  const list = useContentTemplates().data ?? []
  if (list.length === 0) return null
  return (
    <PickField size="small" label="Start from a saved template" value={value} onChange={(e) => onPick(list.find((t) => t.id === e.target.value) ?? null)} sx={{ minWidth: 280, ...sx }}>
      <MenuItem value="">(none)</MenuItem>
      {list.map((t) => <MenuItem key={t.id} value={t.id}>{t.name} · {peso(t.amount)}</MenuItem>)}
    </PickField>
  )
}

/** Lines editor for templates and schedules: revenue, description, quantity, unit price, tax. */
export function ContentLinesEditor({ lines, setLines, options }: { lines: ContentLine[]; setLines: (l: ContentLine[]) => void; options: BillingOptions | undefined }) {
  const set = (i: number, p: Partial<ContentLine>) => setLines(lines.map((l, j) => (j === i ? { ...l, ...p } : l)))
  return (
    <>
      <Table size="small" aria-label="Lines">
        <TableHead><TableRow><TableCell>Revenue</TableCell><TableCell>Description</TableCell><TableCell>Quantity</TableCell><TableCell>Unit price</TableCell><TableCell>Tax</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {lines.map((l, i) => (
            <TableRow key={i}>
              <TableCell><PickField size="small" label="Revenue" value={l.revenueCode} onChange={(e) => set(i, { revenueCode: e.target.value })} sx={{ minWidth: 150 }}>
                {(options?.revenueCodes ?? []).map((c) => <MenuItem key={c} value={c}>{readableCode(c)}</MenuItem>)}</PickField></TableCell>
              <TableCell><TextField size="small" label="Description" value={l.description} onChange={(e) => set(i, { description: e.target.value })} fullWidth /></TableCell>
              <TableCell><TextField size="small" value={String(l.quantity)} onChange={(e) => set(i, { quantity: e.target.value })} sx={{ width: 80, minWidth: 80 }} slotProps={{ htmlInput: { 'aria-label': 'Quantity', inputMode: 'decimal' } }} /></TableCell>
              <TableCell><TextField size="small" value={String(l.unitPrice)} onChange={(e) => set(i, { unitPrice: e.target.value })} sx={{ width: 120, minWidth: 120 }} slotProps={{ htmlInput: { 'aria-label': 'Unit price', inputMode: 'decimal' } }} /></TableCell>
              <TableCell><PickField size="small" label="Tax" value={l.taxCode ?? ''} onChange={(e) => set(i, { taxCode: e.target.value || null })} sx={{ minWidth: 130 }}>
                <MenuItem value="">None</MenuItem>{(options?.taxes ?? []).map((t) => <MenuItem key={t.code} value={t.code}>{t.name}</MenuItem>)}</PickField></TableCell>
              <TableCell>{lines.length > 1 && <IconButton size="small" aria-label="Remove line" onClick={() => setLines(lines.filter((_, j) => j !== i))}>×</IconButton>}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      <Button size="small" onClick={() => setLines([...lines, blankContentLine()])}>Add line</Button>
    </>
  )
}

export const blankContentLine = (): ContentLine => ({ kind: 'ITEM', component: 'PRINCIPAL', revenueCode: '', description: '', quantity: '1', unitPrice: '', discount: null, taxCode: null })

export const linesBody = (lines: ContentLine[]) => lines.map((l) => ({ ...l, quantity: String(l.quantity), unitPrice: String(l.unitPrice), discount: l.discount === null || l.discount === '' ? null : String(l.discount), taxCode: l.taxCode || null }))

// --- the "Bill templates" tab ---

export function ContentTemplatesTab({ onOpenBill }: { onOpenBill: (billId: string) => void }) {
  const { can } = useSession()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const [retired, setRetired] = useState(false)
  const list = useContentTemplates(retired)
  const [editing, setEditing] = useState<ContentTemplate | 'new' | null>(null)
  const [retiring, setRetiring] = useState<ContentTemplate | null>(null)
  const [billing, setBilling] = useState<ContentTemplate | null>(null)
  const retire = useAction((p: { id: string; reason: string }) => api(`/api/v1/billing/content-templates/${p.id}/retire`, { method: 'POST', body: { reason: p.reason } }), [['bill-content-templates']])
  const manage = can('bill:bill:create')
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
        {manage && <Button variant="contained" onClick={() => setEditing('new')}>New bill template</Button>}
        <FormControlLabel control={<Checkbox checked={retired} onChange={(e) => setRetired(e.target.checked)} />} label="Show retired templates" />
        <Typography variant="body2" color="text.secondary">Saved content of bills issued again and again: one-time bills and recurring schedules start from them. The print layout is under Templates.</Typography>
      </Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Bill templates">
        <TableHead><TableRow><TableCell>Template</TableCell><TableCell>Customer</TableCell><TableCell>Particulars</TableCell><TableCell align="right">Amount</TableCell><TableCell>Used</TableCell><TableCell>Kept by</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((t) => (
            <TableRow key={t.id}>
              <TableCell>{t.name}{t.description && <div style={{ fontSize: 12 }}>{t.description}</div>}</TableCell>
              <TableCell>{t.customerName ? `${t.customerNo} ${t.customerName}` : 'Any customer'}</TableCell>
              <TableCell>{t.particulars}<div style={{ fontSize: 12 }}>{[t.fundCode && fundName(t.fundCode), t.orgUnitCode && officeName(t.orgUnitCode), `due in ${t.dueDays} days`].filter(Boolean).join(' · ')}</div></TableCell>
              <TableCell align="right">{peso(t.amount)}</TableCell>
              <TableCell>{t.timesUsed} bill(s){t.recurringSchedules ? `, ${t.recurringSchedules} schedule(s)` : ''}</TableCell>
              <TableCell>{t.updatedBy ?? t.createdBy}<div style={{ fontSize: 12 }}>{formatDateTime(t.updatedAt ?? t.createdAt)}</div></TableCell>
              <TableCell>{readableCode(t.status)}</TableCell>
              <TableCell align="right">{manage && t.status === 'ACTIVE' && <>
                <Button size="small" onClick={() => setBilling(t)}>Make a bill</Button>
                <Button size="small" onClick={() => setEditing(t)}>Edit</Button>
                <Button size="small" color="error" onClick={() => { retire.reset(); setRetiring(t) }}>Retire</Button></>}</TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={8}>No bill templates.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {editing && <ContentTemplateDialog template={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
      {billing && <MakeBillDialog template={billing} onClose={() => setBilling(null)} onMade={(id) => { setBilling(null); onOpenBill(id) }} />}
      <ReasonDialog open={!!retiring} title={`Retire ${retiring?.name ?? ''}`} description="No new bills or schedules start from a retired template; those already made from it keep the link."
        confirmLabel="Retire" danger busy={retire.isPending} error={retire.error} onClose={() => setRetiring(null)}
        onConfirm={(reason) => retiring && retire.mutate({ id: retiring.id, reason }, { onSuccess: () => setRetiring(null) })} />
    </>
  )
}

function ContentTemplateDialog({ template, onClose }: { template: ContentTemplate | null; onClose: () => void }) {
  const m = useLookups()
  const [f, setF] = useState({
    name: template?.name ?? '', description: template?.description ?? '', customerId: template?.customerId ?? '', fundCode: template?.fundCode ?? '',
    orgUnitId: template?.orgUnitId ?? '', particulars: template?.particulars ?? '', narrative: template?.narrative ?? '',
    collectionInstructions: template?.collectionInstructions ?? '', dueDays: String(template?.dueDays ?? 30),
  })
  const [lines, setLines] = useState<ContentLine[]>(template?.lines.length ? template.lines : [blankContentLine()])
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const body = () => ({ ...f, description: f.description || null, customerId: f.customerId || null, fundCode: f.fundCode || null, orgUnitId: f.orgUnitId || null,
    narrative: f.narrative || null, collectionInstructions: f.collectionInstructions || null, dueDays: Number(f.dueDays), lines: linesBody(lines) })
  const save = useAction(() => (template ? api(`/api/v1/billing/content-templates/${template.id}`, { method: 'PUT', body: body() })
    : api('/api/v1/billing/content-templates', { method: 'POST', body: body() })), [['bill-content-templates']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{template ? `Edit ${template.name}` : 'New bill template'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <TextField label="Template name" value={f.name} onChange={set('name')} required sx={{ flex: '1 1 260px' }} slotProps={{ htmlInput: { maxLength: 200 } }} />
            <TextField label="Description (optional)" value={f.description} onChange={set('description')} sx={{ flex: '2 1 320px' }} slotProps={{ htmlInput: { maxLength: 1000 } }} />
          </Stack>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <PickField label="Customer (optional)" value={f.customerId} onChange={set('customerId')} sx={{ minWidth: 260 }}>
              <MenuItem value="">Any customer</MenuItem>{m.customers.map((c) => <MenuItem key={c.id} value={c.id}>{c.customerNo} {c.name}</MenuItem>)}</PickField>
            <PickField label="Fund" value={f.fundCode} onChange={set('fundCode')} sx={{ minWidth: 160 }}>
              <MenuItem value="">Chosen on the bill</MenuItem>{m.funds.map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}</PickField>
            <PickField label="Billing office" value={f.orgUnitId} onChange={set('orgUnitId')} sx={{ minWidth: 200 }}>
              <MenuItem value="">Chosen on the bill</MenuItem>{m.units.map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}</PickField>
            <TextField label="Due in (days)" value={f.dueDays} onChange={set('dueDays')} sx={{ width: 130, minWidth: 130 }} />
          </Stack>
          <TextField label="Particulars" value={f.particulars} onChange={set('particulars')} required slotProps={{ htmlInput: { maxLength: 1000 } }} />
          <TextField label="Narrative (services provided)" value={f.narrative} onChange={set('narrative')} multiline minRows={3} slotProps={{ htmlInput: { maxLength: 20000 } }} />
          <TextField label="Collection instructions (optional)" value={f.collectionInstructions} onChange={set('collectionInstructions')} multiline minRows={2}
            helperText="Where and how to pay; left empty, the customer's or PCSO's default prints" slotProps={{ htmlInput: { maxLength: 4000 } }} />
          <ContentLinesEditor lines={lines} setLines={setLines} options={m.options} />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={save.isPending || !f.name.trim() || !f.particulars.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button></DialogActions>
    </Dialog>
  )
}

function MakeBillDialog({ template, onClose, onMade }: { template: ContentTemplate; onClose: () => void; onMade: (billId: string) => void }) {
  const m = useLookups()
  const [f, setF] = useState({ billDate: today(), customerId: template.customerId ?? '', fundCode: template.fundCode ?? '', orgUnitId: template.orgUnitId ?? '' })
  const make = useAction(() => api<{ id: string }>(`/api/v1/billing/content-templates/${template.id}/bill`, { method: 'POST',
    body: { billDate: f.billDate, customerId: f.customerId || null, fundCode: f.fundCode || null, orgUnitId: f.orgUnitId || null } }), [['bills'], ['bill-content-templates']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Bill from {template.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={make.error} />
        <Alert severity="info" sx={{ mb: 2 }}>A draft bill of {peso(template.amount)} is made with the template's particulars, narrative, instructions and lines; review it and finalize.</Alert>
        <Stack sx={{ gap: 2 }}>
          <TextField type="date" label="Bill date" value={f.billDate} onChange={(e) => setF({ ...f, billDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <PickField label="Customer" value={f.customerId} onChange={(e) => setF({ ...f, customerId: e.target.value })}>{m.customers.map((c) => <MenuItem key={c.id} value={c.id}>{c.customerNo} {c.name}</MenuItem>)}</PickField>
          {!template.fundCode && <PickField label="Fund" value={f.fundCode} onChange={(e) => setF({ ...f, fundCode: e.target.value })}>{m.funds.map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}</PickField>}
          {!template.orgUnitId && <PickField label="Billing office" value={f.orgUnitId} onChange={(e) => setF({ ...f, orgUnitId: e.target.value })}>{m.units.map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}</PickField>}
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={make.isPending || !f.customerId} onClick={() => make.mutate(undefined, { onSuccess: (b) => onMade(b.id) })}>Make draft bill</Button></DialogActions>
    </Dialog>
  )
}
