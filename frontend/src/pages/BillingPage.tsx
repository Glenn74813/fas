import {
  Alert,
  Box,
  Button,
  Checkbox,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  IconButton,
  MenuItem,
  Stack,
  Tab,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  Tabs,
  TextField,
  Typography,
} from '@mui/material'
import { PaymentLinks } from './PaymentLinks'
import { GatewayPayments } from './GatewayPayments'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { ForeignCurrencyFields, PESOS, foreignBody } from '../app/ForeignCurrencyFields'
import { foreignAmount, rateText } from './ForeignCurrencyPage'
import { useSearchParams } from 'react-router'
import { api, upload } from '../api/client'
import { DocumentHistory, manilaTime, postedText } from '../app/DocumentHistory'
import type {
  BillingAging, BillingCustomer, EDelivery, BillingLedger, BillingOptions, BillingStatement, BillingTemplate, BillPayment, EDocument, EisSubmission, Ref, UnitNode,
} from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, formatDateTime, readableCode, today, useAction } from '../app/components'
import { useFundNames, useOfficeNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { PenaltiesTab, RecurringTab } from './BillingStatements'
import { PenaltyBillDialog } from './BillingSchedules'
import type { EarlierCharge, PenaltyProposal } from './BillingSchedules'
import { ContentTemplatesTab, TemplatePicker } from './BillingContentTemplates'
import { StatementsTab } from './BillingAccountStatements'
import { NotesTab } from './BillingNotes'
import { PrintButton } from '../app/PrintDocument'
import { BirJson, OnlineCopy } from './OnlineCopy'
import { PickField } from '../app/PickField'
import { useReportBy } from '../app/ReportBy'
import { RestoreDialog, VersionDiffDialog } from '../app/VersionDiff'
import { VERSION_STATUS } from '../app/versionDiffModel'

const STATUS_COLOR: Record<string, 'default' | 'success' | 'warning' | 'error' | 'info'> = {
  DRAFT: 'info', FINALIZED: 'success', SENT: 'success', PARTIALLY_PAID: 'warning', PAID: 'default', CANCEL_PENDING: 'warning', CANCELLED: 'default',
  RECORDED: 'success', VOID_PENDING: 'warning', VOIDED: 'default', ISSUED: 'success', PENDING: 'warning', APPROVED: 'success', REJECTED: 'error', RETIRED: 'default',
  QUEUED: 'info', HELD: 'warning', ACCEPTED: 'success', FAILED: 'error', ACTIVE: 'success', INACTIVE: 'default',
}

function StatusChip({ status }: { status: string }) {
  return <Chip size="small" color={STATUS_COLOR[status] ?? 'default'} label={readableCode(status)} />
}

const METHODS = ['CASH', 'CHECK', 'CREDIT_CARD', 'DEBIT_CARD', 'BANK_TRANSFER', 'DIRECT_DEBIT', 'EFT', 'E_WALLET', 'ONLINE', 'MIXED']
const COMPONENTS = ['PRINCIPAL', 'INTEREST', 'PENALTY']
const FIELDS = ['TIN', 'ADDRESS', 'DUE_DATE', 'DISCOUNT', 'TAX_BREAKDOWN', 'BARCODE', 'PAYMENT_DETAILS', 'REFERENCE']

// --- Code 39 barcode (cashiers scan the document number, TOR 26.1.3) ---

const CODE39: Record<string, string> = {
  '0': 'nnnwwnwnn', '1': 'wnnwnnnnw', '2': 'nnwwnnnnw', '3': 'wnwwnnnnn', '4': 'nnnwwnnnw', '5': 'wnnwwnnnn', '6': 'nnwwwnnnn', '7': 'nnnwnnwnw',
  '8': 'wnnwnnwnn', '9': 'nnwwnnwnn', A: 'wnnnnwnnw', B: 'nnwnnwnnw', C: 'wnwnnwnnn', D: 'nnnnwwnnw', E: 'wnnnwwnnn', F: 'nnwnwwnnn', G: 'nnnnnwwnw',
  H: 'wnnnnwwnn', I: 'nnwnnwwnn', J: 'nnnnwwwnn', K: 'wnnnnnnww', L: 'nnwnnnnww', M: 'wnwnnnnwn', N: 'nnnnwnnww', O: 'wnnnwnnwn', P: 'nnwnwnnwn',
  Q: 'nnnnnnwww', R: 'wnnnnnwwn', S: 'nnwnnnwwn', T: 'nnnnwnwwn', U: 'wwnnnnnnw', V: 'nwwnnnnnw', W: 'wwwnnnnnn', X: 'nwnnwnnnw', Y: 'wwnnwnnnn',
  Z: 'nwwnwnnnn', '-': 'nwnnnnwnw', '.': 'wwnnnnwnn', ' ': 'nwwnnnwnn', '*': 'nwnnwnwnn',
}

/** Bars of a Code 39 barcode as [x, width] in narrow-bar units; null when the text has characters Code 39 cannot carry. */
export function code39(text: string): { bars: [number, number][]; width: number } | null {
  const chars = `*${text.toUpperCase()}*`.split('')
  if (chars.some((c) => !(c in CODE39))) return null
  const bars: [number, number][] = []
  let x = 0
  for (const c of chars) {
    CODE39[c]!.split('').forEach((w, i) => {
      const width = w === 'w' ? 3 : 1
      if (i % 2 === 0) bars.push([x, width])
      x += width
    })
    x += 1 // gap between characters
  }
  return { bars, width: x }
}

function Barcode({ value }: { value: string }) {
  const code = code39(value)
  if (!code) return null
  return (
    <svg viewBox={`0 0 ${code.width} 40`} width={Math.min(code.width * 2, 420)} height={56} role="img" aria-label={`Barcode ${value}`} preserveAspectRatio="none">
      <rect x={0} y={0} width={code.width} height={40} fill="#fff" />
      {code.bars.map(([x, w], i) => <rect key={i} x={x} y={0} width={w} height={40} fill="#000" />)}
    </svg>
  )
}

/** What a drafted line comes to, as the server computes it (centavos per line). */
export function draftLine(qty: string, price: string, discount: string, tax?: { rate: number; inclusive: boolean } | null): { net: number; tax: number; total: number } {
  const gross = Math.round((Number(qty) || 0) * (Number(price) || 0) * 100)
  const amount = gross - Math.round((Number(discount) || 0) * 100)
  if (!tax || tax.rate === 0) return { net: amount / 100, tax: 0, total: amount / 100 }
  if (tax.inclusive) {
    const t = Math.round((amount * tax.rate) / (1 + tax.rate))
    return { net: (amount - t) / 100, tax: t / 100, total: amount / 100 }
  }
  const t = Math.round(amount * tax.rate)
  return { net: amount / 100, tax: t / 100, total: (amount + t) / 100 }
}

export function BillingPage() {
  const [params, setParams] = useSearchParams()
  const tabs = [
    { id: 'bills', label: 'Bills' },
    { id: 'payments', label: 'Payments' },
    { id: 'documents', label: 'E-invoices / e-receipts' },
    { id: 'notes', label: 'Credit and debit notes' },
    { id: 'customers', label: 'Customers' },
    { id: 'aging', label: 'Aging' },
    { id: 'statements', label: 'Statements of account' },
    { id: 'bill-templates', label: 'Bill templates' },
    { id: 'recurring', label: 'Recurring bills' },
    { id: 'penalties', label: 'Late-payment penalties' },
    { id: 'eis', label: 'BIR EIS queue' },
    { id: 'templates', label: 'Templates' },
    { id: 'gateway', label: 'Online payment checks' },
  ]
  const tab = tabs.some((t) => t.id === params.get('tab')) ? params.get('tab')! : 'bills'
  return (
    <>
      <PageHeader title="Billing and e-invoices"
        subtitle="E-bills with taxes from PCSO's table, payments applied to charges by priority, e-invoices and e-acknowledgement receipts with system-controlled numbers, and their reporting to BIR EIS." />
      <Tabs value={tab} onChange={(_, v) => setParams({ tab: v })} sx={{ mb: 2 }} variant="scrollable" allowScrollButtonsMobile>
        {tabs.map((t) => <Tab key={t.id} value={t.id} label={t.label} />)}
      </Tabs>
      {tab === 'bills' && <Bills openId={params.get('id')} onOpen={(id) => setParams(id ? { tab: 'bills', id } : { tab: 'bills' })} />}
      {tab === 'payments' && <Payments />}
      {tab === 'documents' && <Documents />}
      {tab === 'notes' && <NotesTab />}
      {tab === 'customers' && <Customers />}
      {tab === 'aging' && <Aging />}
      {tab === 'statements' && <StatementsTab />}
      {tab === 'bill-templates' && <ContentTemplatesTab onOpenBill={(id) => setParams({ tab: 'bills', id })} />}
      {tab === 'recurring' && <RecurringTab onOpenBill={(id) => setParams({ tab: 'bills', id })} />}
      {tab === 'penalties' && <PenaltiesTab onOpen={(id) => setParams({ tab: 'bills', id })} />}
      {tab === 'eis' && <EisQueue />}
      {tab === 'templates' && <Templates />}
      {tab === 'gateway' && <GatewayPayments />}
    </>
  )
}

function useLookups() {
  const customers = useQuery({ queryKey: ['bill-customers', ''], queryFn: () => api<BillingCustomer[]>('/api/v1/billing/customers') }).data ?? []
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') }).data ?? []
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units') }).data ?? []
  const options = useQuery({ queryKey: ['bill-options'], queryFn: () => api<BillingOptions>('/api/v1/billing/options') }).data
  return { customers: customers.filter((c) => c.status === 'ACTIVE'), funds, units, options }
}

/** The template version a document was issued with (TOR 1.22), or the one in force today for a draft. */
function useTemplate(kind: string, issuedWith?: string | null) {
  const list = useQuery({ queryKey: ['bill-templates'], queryFn: () => api<BillingTemplate[]>('/api/v1/billing/templates') }).data ?? []
  return (issuedWith ? list.find((t) => t.id === issuedWith) : undefined) ?? list.find((t) => t.kind === kind && t.status === 'APPROVED')
}

/** The printable header of a document from its approved template (logo, title, header lines). */
function TemplateHeader({ template, number }: { template: BillingTemplate | undefined; number: string | null }) {
  if (!template) return <Alert severity="warning" sx={{ mb: 2 }}>No approved template for this document yet.</Alert>
  const shown = template.layout.showFields ?? []
  return (
    <Box sx={{ mb: 2 }}>
      <Stack direction="row" sx={{ gap: 2, alignItems: 'center', flexWrap: 'wrap' }}>
        {template.logoId && <img src={`/api/v1/attachments/${template.logoId}/content`} alt="Logo" style={{ height: 56 }} />}
        <Box sx={{ flex: 1 }}>
          <Typography variant="h6">{template.layout.title}</Typography>
          <Typography variant="caption" color="text.secondary" aria-label="Template version">Template version {template.versionNo}</Typography>
          {(template.layout.headerLines ?? []).map((l, i) => <Typography key={i} variant="body2">{l}</Typography>)}
        </Box>
        {number && shown.includes('BARCODE') && <Barcode value={number} />}
      </Stack>
    </Box>
  )
}

function TemplateFooter({ template }: { template: BillingTemplate | undefined }) {
  return <Box sx={{ mt: 2 }}>{(template?.layout.footerLines ?? []).map((l, i) => <Typography key={i} variant="caption" component="div">{l}</Typography>)}</Box>
}

// --- bills ---

function Bills({ openId, onOpen }: { openId: string | null; onOpen: (id: string | null) => void }) {
  const { can } = useSession()
  const [status, setStatus] = useState('')
  const list = useQuery({ queryKey: ['bills', status], queryFn: () => api<BillingStatement[]>(`/api/v1/billing/bills${status ? `?status=${status}` : ''}`) })
  const [creating, setCreating] = useState(false)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        {can('bill:bill:create') && <Button variant="contained" onClick={() => setCreating(true)}>New bill</Button>}
        <PickField size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 180 }}>
          <MenuItem value="">Any</MenuItem>
          {['DRAFT', 'FINALIZED', 'SENT', 'PARTIALLY_PAID', 'PAID', 'CANCEL_PENDING', 'CANCELLED']
          .map((s) => <MenuItem key={s} value={s}>{readableCode(s)}</MenuItem>)}
        </PickField>
      </Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Bills">
        <TableHead><TableRow><TableCell>Number</TableCell><TableCell>Date</TableCell><TableCell>Due</TableCell><TableCell>Customer</TableCell><TableCell>Particulars</TableCell><TableCell align="right">Total</TableCell><TableCell align="right">Balance</TableCell><TableCell>Status</TableCell><TableCell>Finalized on</TableCell><TableCell>Posted on</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((b) => (
            <TableRow key={b.id} hover sx={{ cursor: 'pointer' }} onClick={() => onOpen(b.id)}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{b.billNo ?? '(draft)'}</TableCell><TableCell>{formatDate(b.billDate)}</TableCell><TableCell>{formatDate(b.dueDate)}</TableCell>
              <TableCell>{b.customerNo} · {b.customerName}</TableCell><TableCell>{b.particulars}</TableCell>
              <TableCell align="right">{peso(b.total)}{b.foreign?.total != null && <Typography variant="caption" component="div" color="text.secondary">{foreignAmount(b.foreign.total, b.foreign.currency)}</Typography>}</TableCell>
              <TableCell align="right">{peso(b.balance)}{b.foreign?.balance != null && <Typography variant="caption" component="div" color="text.secondary">{foreignAmount(b.foreign.balance, b.foreign.currency)}</Typography>}</TableCell>
              <TableCell><StatusChip status={b.status} /></TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{b.finalizedAt ? manilaTime(b.finalizedAt) : ''}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{postedText(b.journalNo, b.postedAt)}</TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={10}>No bills.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <BillEditor onClose={() => setCreating(false)} onSaved={(b) => { setCreating(false); onOpen(b.id) }} />}
      {openId && <BillDialog id={openId} onClose={() => onOpen(null)} onOpen={(next) => onOpen(next)} />}
    </>
  )
}

interface DraftLine { kind: string; component: string; revenueCode: string; description: string; quantity: string; unitPrice: string; discount: string; taxCode: string }
const blankLine = (): DraftLine => ({ kind: 'ITEM', component: 'PRINCIPAL', revenueCode: '', description: '', quantity: '1', unitPrice: '', discount: '', taxCode: '' })

function LineEditor({ lines, setLines, options, currency }: { lines: DraftLine[]; setLines: (l: DraftLine[]) => void; options: BillingOptions | undefined; currency?: string }) {
  const money = (n: number) => (currency ? foreignAmount(n, currency) : peso(n))
  const set = (i: number, p: Partial<DraftLine>) => setLines(lines.map((l, j) => (j === i ? { ...l, ...p } : l)))
  const totals = lines.map((l) => draftLine(l.quantity, l.unitPrice, l.discount, options?.taxes.find((t) => t.code === l.taxCode)))
  return (
    <>
      <Table size="small" aria-label="Bill lines" sx={{ '& td': { px: 0.75 } }}>
        <TableBody>
          {lines.map((l, i) => (
            <TableRow key={i}>
              <TableCell sx={{ minWidth: 280 }}>
                <TextField size="small" label="Description" value={l.description} onChange={(e) => set(i, { description: e.target.value })} fullWidth />
                <Stack direction="row" sx={{ gap: 1, mt: 1 }}>
                  <PickField size="small" label="Kind" value={l.kind} onChange={(e) => set(i, { kind: e.target.value })} sx={{ flex: 1, minWidth: 110 }}>
                    <MenuItem value="ITEM">item</MenuItem><MenuItem value="SHIPPING">shipping</MenuItem>
                  </PickField>
                  <PickField size="small" label="Charge" value={l.component} onChange={(e) => set(i, { component: e.target.value })} sx={{ flex: 1, minWidth: 120 }}>
                    {COMPONENTS.map((c) => <MenuItem key={c} value={c}>{readableCode(c)}</MenuItem>)}
                  </PickField>
                </Stack>
              </TableCell>
              <TableCell>
                <PickField size="small" label="Revenue" value={l.revenueCode} onChange={(e) => set(i, { revenueCode: e.target.value })} sx={{ minWidth: 140 }}>
                  {(options?.revenueCodes ?? []).map((c) => <MenuItem key={c} value={c}>{c}</MenuItem>)}
                </PickField>
              </TableCell>
              <TableCell><TextField size="small" label="Qty" value={l.quantity} onChange={(e) => set(i, { quantity: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} sx={{ width: 90, minWidth: 90 }} /></TableCell>
              <TableCell><TextField size="small" label="Price" value={l.unitPrice} onChange={(e) => set(i, { unitPrice: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} sx={{ width: 130, minWidth: 130 }} /></TableCell>
              <TableCell><TextField size="small" label="Discount" value={l.discount} onChange={(e) => set(i, { discount: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} sx={{ width: 120, minWidth: 120 }} /></TableCell>
              <TableCell>
                <PickField size="small" label="Tax" value={l.taxCode} onChange={(e) => set(i, { taxCode: e.target.value })} sx={{ minWidth: 130 }}>
                  <MenuItem value="">none</MenuItem>
                  {(options?.taxes ?? []).map((t) => <MenuItem key={t.code} value={t.code}>{t.name}</MenuItem>)}
                </PickField>
              </TableCell>
              <TableCell align="right">{money(totals[i]?.total ?? 0)}</TableCell>
              <TableCell><IconButton size="small" aria-label={`Remove line ${i + 1}`} onClick={() => setLines(lines.filter((_, j) => j !== i))}>×</IconButton></TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      <Stack direction="row" sx={{ gap: 2, mt: 1, alignItems: 'center' }}>
        <Button size="small" onClick={() => setLines([...lines, blankLine()])}>Add line</Button>
        <Typography>Tax {money(totals.reduce((s, t) => s + t.tax, 0))} · total <b>{money(totals.reduce((s, t) => s + t.total, 0))}</b></Typography>
      </Stack>
    </>
  )
}

const toInput = (l: DraftLine) => ({ ...l, quantity: l.quantity, unitPrice: l.unitPrice, discount: l.discount || null, taxCode: l.taxCode || null })

function BillEditor({ onClose, onSaved }: { onClose: () => void; onSaved: (b: BillingStatement) => void }) {
  const m = useLookups()
  const [h, setH] = useState({ customerId: '', fundCode: '', orgUnitId: '', billDate: today(), dueDate: today(), particulars: '', narrative: '', collectionInstructions: '' })
  const [lines, setLines] = useState<DraftLine[]>([blankLine()])
  const [fx, setFx] = useState(PESOS)
  const set = (k: keyof typeof h) => (e: { target: { value: string } }) => setH({ ...h, [k]: e.target.value })
  const save = useAction(() => api<BillingStatement>('/api/v1/billing/bills', { method: 'POST', body: { ...h, narrative: h.narrative.trim() || null, collectionInstructions: h.collectionInstructions.trim() || null, lines: lines.map(toInput), ...foreignBody(fx) } }), [['bills']])
  const billTotal = lines.map((l) => draftLine(l.quantity, l.unitPrice, l.discount, m.options?.taxes.find((t) => t.code === l.taxCode))).reduce((s, t) => s + t.total, 0)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>New billing statement</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        {/* TOR 16.1: start from a saved bill template (fills the form; the bill keeps the link) */}
        <TemplatePicker sx={{ mt: 1 }} value={(h as { contentTemplateId?: string }).contentTemplateId ?? ''} onPick={(t) => {
          if (!t) { setH({ ...h, contentTemplateId: undefined } as typeof h); return }
          const due = new Date(`${h.billDate}T00:00:00Z`); due.setUTCDate(due.getUTCDate() + t.dueDays)
          setH({ ...h, customerId: t.customerId ?? h.customerId, fundCode: t.fundCode ?? h.fundCode, orgUnitId: t.orgUnitId ?? h.orgUnitId, dueDate: due.toISOString().slice(0, 10),
            particulars: t.particulars, narrative: t.narrative ?? '', collectionInstructions: t.collectionInstructions ?? '', contentTemplateId: t.id } as typeof h)
          setLines(t.lines.map((l) => ({ kind: l.kind, component: l.component, revenueCode: l.revenueCode, description: l.description, quantity: String(l.quantity),
            unitPrice: String(l.unitPrice), discount: l.discount === null ? '' : String(l.discount), taxCode: l.taxCode ?? '' })))
        }} />
        <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
          <PickField label="Customer" value={h.customerId} onChange={set('customerId')} sx={{ minWidth: 260 }} required>
            {m.customers.map((c) => <MenuItem key={c.id} value={c.id}>{c.customerNo} · {c.name}</MenuItem>)}
          </PickField>
          <PickField label="Fund" value={h.fundCode} onChange={set('fundCode')} sx={{ minWidth: 150 }} required>
            {m.funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
          </PickField>
          <PickField label="Billing office" value={h.orgUnitId} onChange={set('orgUnitId')} sx={{ minWidth: 180 }} required>
            {m.units.map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
          </PickField>
          <TextField type="date" label="Bill date" value={h.billDate} onChange={set('billDate')} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="date" label="Due" value={h.dueDate} onChange={set('dueDate')} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
        <TextField label="Particulars" value={h.particulars} onChange={set('particulars')} fullWidth required sx={{ my: 1 }} />
        <ForeignCurrencyFields value={fx} onChange={setFx} date={h.billDate} amount={billTotal ? billTotal.toFixed(2) : ''} label="Billed in" />
        <LineEditor lines={lines} setLines={setLines} options={m.options} currency={fx.currency || undefined} />
        <TextField label="Narrative (services provided)" value={h.narrative} onChange={set('narrative')} fullWidth multiline minRows={3} sx={{ mt: 2 }}
          helperText={`Describe the services at length; paragraphs are kept on the printed bill (${h.narrative.length.toLocaleString()} of 20,000 characters)`}
          slotProps={{ htmlInput: { maxLength: 20000 } }} />
        <TextField label="How to pay (collection instructions)" value={h.collectionInstructions} onChange={set('collectionInstructions')} fullWidth multiline minRows={2} sx={{ mt: 2 }}
          helperText="Where and how to pay, the contact person and terms. Leave empty to use the customer's instructions, or PCSO's default" slotProps={{ htmlInput: { maxLength: 4000 } }} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !h.customerId || !h.particulars.trim()} onClick={() => save.mutate(undefined, { onSuccess: onSaved })}>Save draft</Button>
      </DialogActions>
    </Dialog>
  )
}

const REVISED_FIELD: Record<string, string | undefined> = { particulars: 'Particulars', narrative: 'Narrative', collectionInstructions: 'How to pay' }

function BillDialog({ id, onClose, onOpen }: { id: string; onClose: () => void; onOpen?: (id: string) => void }) {
  const { can } = useSession()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const bill = useQuery({ queryKey: ['bill', id], queryFn: () => api<BillingStatement>(`/api/v1/billing/bills/${id}`) })
  const template = useTemplate('BILL', bill.data?.templateId)
  const keys = [['bill', id], ['bills']]
  const finalize = useAction(() => api(`/api/v1/billing/bills/${id}/finalize`, { method: 'POST', body: {} }), keys)
  const send = useAction((to: string) => api(`/api/v1/billing/bills/${id}/send`, { method: 'POST', body: { to: to.trim() || null } }), [...keys, ['bill-delivery', 'BILL', id]])
  const [sending, setSending] = useState(false)
  const [sendTo, setSendTo] = useState('')
  const cancel = useAction((reason: string) => api(`/api/v1/billing/bills/${id}/cancel`, { method: 'POST', body: { reason } }), keys)
  const [cancelling, setCancelling] = useState(false)
  const [correcting, setCorrecting] = useState(false)
  const [narrative, setNarrative] = useState<string | null>(null)
  const correct = useAction((reason: string) => api<BillingStatement>(`/api/v1/billing/bills/${id}/correct`, { method: 'POST', body: { reason } }), keys)
  const saveNarrative = useAction((text: string) => api(`/api/v1/billing/bills/${id}/narrative`, { method: 'PUT', body: { narrative: text } }), keys)
  const [instructions, setInstructions] = useState<string | null>(null)
  const saveInstructions = useAction((text: string) => api(`/api/v1/billing/bills/${id}/collection-instructions`, { method: 'PUT', body: { collectionInstructions: text } }), keys)
  const [revising, setRevising] = useState<{ particulars: string; narrative: string; collectionInstructions: string; reason: string } | null>(null)
  const revise = useAction((r: { particulars: string; narrative: string; collectionInstructions: string; reason: string }) =>
    api(`/api/v1/billing/bills/${id}/revise`, { method: 'POST', body: r }), [...keys, ['bill-revisions', id]])
  const revisions = useQuery({ queryKey: ['bill-revisions', id], enabled: (bill.data?.revisionNo ?? 0) > 0,
    queryFn: () => api<{ revisionNo: number; reason: string; revisedBy: string; revisedAt: string; before: Record<string, string>; after: Record<string, string> }[]>(`/api/v1/billing/bills/${id}/revisions`) })
  const history = useQuery({ queryKey: ['bill-history', id], enabled: !!bill.data?.billNo,
    queryFn: () => api<{ id: string; billNo: string | null; status: string; billDate: string; total: number; relation: string; cancelReason: string | null }[]>(`/api/v1/billing/bills/${id}/history`) })
  const b = bill.data
  const shown = template?.layout.showFields ?? []
  // a penalty bill whose adjustment is not approved can be changed and resubmitted (CL-114)
  const canResubmit = b?.status === 'DRAFT' && ['PENDING', 'REJECTED', 'WITHDRAWN'].includes(b.chargeAdjustmentStatus ?? '') && can('bill:bill:create')
  const [resubmitting, setResubmitting] = useState(false)
  const resubmitProposal = useQuery({ queryKey: ['bill-resubmit', id], enabled: resubmitting,
    queryFn: () => api<PenaltyProposal>(`/api/v1/billing/bills/${id}/penalty/resubmit`) })
  const earlier = useQuery({ queryKey: ['bill-charge-adjustment', id], enabled: resubmitting,
    queryFn: () => api<{ charges: EarlierCharge[] }>(`/api/v1/billing/bills/${id}/charge-adjustment`) })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{b ? `Bill ${b.billNo ?? '(draft)'}` : 'Bill'} {b && <StatusChip status={b.status} />}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={bill.error ?? finalize.error ?? saveNarrative.error ?? saveInstructions.error} />
        {b?.chargeAdjustmentStatus === 'PENDING' && <Alert severity="info" sx={{ mb: 1 }}>A penalty or fee on this bill differs from the computed amount; the bill can be finalized once the Billing Supervisor approves the adjustment.</Alert>}
        {b?.chargeAdjustmentStatus === 'REJECTED' && <Alert severity="warning" sx={{ mb: 1 }}>The adjustment of the penalty or fee on this bill was disapproved. Click <b>Change and resubmit</b> to bill other amounts; this draft is then cancelled.</Alert>}
        {b?.chargeAdjustmentStatus === 'WITHDRAWN' && <Alert severity="warning" sx={{ mb: 1 }}>The approval of the penalty or fee on this bill was withdrawn. Click <b>Change and resubmit</b> to bill it again.</Alert>}
        {canResubmit && <Button size="small" variant="outlined" sx={{ mb: 1 }} onClick={() => setResubmitting(true)}>Change and resubmit</Button>}
        <ErrorAlert error={resubmitting ? (resubmitProposal.error ?? earlier.error) : null} />
        {resubmitting && resubmitProposal.data && earlier.data && (
          <PenaltyBillDialog proposal={resubmitProposal.data} resubmitOf={id} earlier={earlier.data.charges} onClose={() => setResubmitting(false)}
            onRaised={(next) => { setResubmitting(false); if (onOpen) onOpen(next) }} />
        )}
        {correct.data && <Alert severity="success" sx={{ mb: 1 }}>Correction drafted; it can be finalized once this bill's cancellation is approved.</Alert>}
        {b && (
          <>
            <TemplateHeader template={template} number={b.billNo} />
            <Typography><b>{b.customerName}</b> ({b.customerNo}){shown.includes('TIN') && b.customerTin ? ` · TIN ${b.customerTin}` : ''}</Typography>
            {shown.includes('ADDRESS') && b.customerAddress && <Typography variant="body2">{b.customerAddress}</Typography>}
            <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>Billed {formatDate(b.billDate)} · due {formatDate(b.dueDate)} · {fundName(b.fundCode)} · {officeName(b.orgUnitCode)}{b.sourceModule ? ` · from ${b.sourceModule} ${b.sourceRef}` : ''}</Typography>
            <Typography sx={{ mb: 1 }}>{b.particulars}</Typography>
            {b.foreign && (
              <Alert severity="info" sx={{ mb: 1 }} aria-label="Foreign currency">
                Billed in {b.foreign.currency}: total {foreignAmount(b.foreign.total ?? 0, b.foreign.currency)}, paid {foreignAmount(b.foreign.paid ?? 0, b.foreign.currency)},
                balance {foreignAmount(b.foreign.balance ?? 0, b.foreign.currency)}, booked at {rateText(b.foreign.rate)}{b.foreign.rateReason ? ` (own rate: ${b.foreign.rateReason})` : ` (approved rate of ${formatDate(b.foreign.rateDate)})`}.
                The amounts below are in pesos, as the BIR requires; payments in {b.foreign.currency} post the realized exchange difference.
              </Alert>
            )}
            {b.replacesBillNo && <Typography variant="body2" color="text.secondary">Replaces bill {b.replacesBillNo}</Typography>}
            {b.penaltyOfBillNo && <Typography variant="body2" color="text.secondary">Penalty on bill {b.penaltyOfBillNo}</Typography>}
            {narrative === null && b.narrative && <Typography variant="body2" sx={{ whiteSpace: 'pre-wrap', mb: 1 }} aria-label="Narrative">{b.narrative}</Typography>}
            {narrative !== null && <TextField label="Narrative (services provided)" value={narrative} onChange={(e) => setNarrative(e.target.value)} multiline minRows={4} fullWidth sx={{ mb: 1 }}
              slotProps={{ htmlInput: { maxLength: 20000 } }} />}
            {instructions === null && b.collectionInstructions && (
              <Alert severity="info" icon={false} sx={{ mb: 1 }} aria-label="How to pay">
                <Typography variant="caption" color="text.secondary" component="div">How to pay{b.collectionInstructionsSource === 'CUSTOMER' ? " (the customer's instructions)" : b.collectionInstructionsSource === 'DEFAULT' ? " (PCSO's default)" : ''}</Typography>
                <Typography variant="body2" sx={{ whiteSpace: 'pre-wrap' }}>{b.collectionInstructions}</Typography>
              </Alert>
            )}
            {instructions !== null && <TextField label="How to pay (collection instructions)" value={instructions} onChange={(e) => setInstructions(e.target.value)} multiline minRows={3} fullWidth sx={{ mb: 1 }}
              helperText="Leave empty to use the customer's instructions, or PCSO's default" slotProps={{ htmlInput: { maxLength: 4000 } }} />}
            {b.contentTemplateName && <Typography variant="body2" color="text.secondary">Made from the saved template “{b.contentTemplateName}”</Typography>}
            <Table size="small">
              <TableHead><TableRow><TableCell>Description</TableCell><TableCell align="right">Qty</TableCell><TableCell align="right">Price</TableCell><TableCell align="right">Discount</TableCell><TableCell>Tax</TableCell><TableCell align="right">Tax amount</TableCell><TableCell align="right">Total</TableCell><TableCell align="right">Paid</TableCell></TableRow></TableHead>
              <TableBody>
                {b.lines.map((l) => (
                  <TableRow key={l.lineNo}>
                    <TableCell>{l.description}{l.kind === 'SHIPPING' ? ' (shipping)' : ''}{l.component !== 'PRINCIPAL' ? ` · ${l.component.toLowerCase()}` : ''}</TableCell>
                    <TableCell align="right">{l.quantity}</TableCell><TableCell align="right">{peso(l.unitPrice)}</TableCell><TableCell align="right">{l.discount ? peso(l.discount) : ''}</TableCell>
                    <TableCell>{l.taxCode ?? ''}</TableCell><TableCell align="right">{peso(l.taxAmount)}</TableCell><TableCell align="right">{peso(l.total)}</TableCell><TableCell align="right">{peso(l.paid)}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
            <Typography sx={{ mt: 1 }}>Net {peso(b.netTotal)}{b.discountTotal ? ` · discount ${peso(b.discountTotal)}` : ''} · tax {peso(b.taxTotal)} · <b>total {peso(b.total)}</b> · paid {peso(b.paid)} · balance <b>{peso(b.balance)}</b></Typography>
            {b.billNo && <DeliveryPanel docType="BILL" docId={b.id} who="customer" canSend={false} />}
            {b.cancelReason && <Alert severity="warning" sx={{ mt: 1 }}>{b.cancelReason}</Alert>}
            <TemplateFooter template={template} />
            {b.billNo && <PaymentLinks billId={b.id} payable={b.balance > 0 && ['FINALIZED', 'SENT', 'PARTIALLY_PAID'].includes(b.status)} />}
            {(history.data?.length ?? 0) > 1 && (
              <Table size="small" aria-label="Bill history" sx={{ mt: 1 }}>
                <TableBody>{history.data!.map((h) => <TableRow key={h.id}><TableCell>{h.relation === 'THIS' ? 'This bill' : h.relation === 'REPLACED' ? 'Replaced' : 'Replaced by'}</TableCell>
                  <TableCell>{h.billNo ?? '(draft)'}</TableCell><TableCell>{formatDate(h.billDate)}</TableCell><TableCell>{readableCode(h.status)}</TableCell><TableCell align="right">{peso(h.total)}</TableCell><TableCell>{h.cancelReason}</TableCell></TableRow>)}</TableBody>
              </Table>
            )}
            {(revisions.data?.length ?? 0) > 0 && (
              <>
                <Typography variant="subtitle2" sx={{ mt: 2 }}>Revisions of the wording</Typography>
                <Table size="small" aria-label="Bill revisions">
                  <TableHead><TableRow><TableCell>No.</TableCell><TableCell>When</TableCell><TableCell>By</TableCell><TableCell>Reason</TableCell><TableCell>What changed</TableCell></TableRow></TableHead>
                  <TableBody>{revisions.data!.map((r) => (
                    <TableRow key={r.revisionNo}><TableCell>{r.revisionNo}</TableCell><TableCell sx={{ whiteSpace: 'nowrap' }}>{manilaTime(r.revisedAt)}</TableCell><TableCell>{r.revisedBy}</TableCell><TableCell>{r.reason}</TableCell>
                      <TableCell>{Object.keys(r.after).filter((k) => r.after[k] !== r.before[k]).map((k) => REVISED_FIELD[k] ?? k).join(', ')}</TableCell></TableRow>))}</TableBody>
                </Table>
              </>
            )}
            <DocumentHistory types={['BILL_STATEMENT', 'BILL_CANCEL']} refs={[b.id, b.billNo]} />
          </>
        )}
      </DialogContent>
      <DialogActions>
        {b?.status === 'DRAFT' && b.mine && narrative === null && <Button onClick={() => setNarrative(b.narrative ?? '')}>Edit narrative</Button>}
        {b?.status === 'DRAFT' && b.mine && narrative !== null && <Button disabled={saveNarrative.isPending} onClick={() => saveNarrative.mutate(narrative, { onSuccess: () => setNarrative(null) })}>Save narrative</Button>}
        {b?.status === 'DRAFT' && b.mine && instructions === null && <Button onClick={() => setInstructions(b.collectionInstructionsSource === 'BILL' ? (b.collectionInstructions ?? '') : '')}>Edit how to pay</Button>}
        {b?.status === 'DRAFT' && b.mine && instructions !== null && <Button disabled={saveInstructions.isPending} onClick={() => saveInstructions.mutate(instructions, { onSuccess: () => setInstructions(null) })}>Save how to pay</Button>}
        {b?.billNo && ['FINALIZED', 'SENT', 'PARTIALLY_PAID', 'PAID'].includes(b.status) && can('bill:bill:create') && (
          <Button onClick={() => { revise.reset(); setRevising({ particulars: b.particulars, narrative: b.narrative ?? '', collectionInstructions: b.collectionInstructions ?? '', reason: '' }) }}>Revise wording</Button>
        )}
        {b && ['FINALIZED', 'SENT'].includes(b.status) && b.paid === 0 && can('bill:bill:create') && <Button onClick={() => setCorrecting(true)}>Correct</Button>}
        {b?.status === 'DRAFT' && b.mine && <Button variant="contained" disabled={finalize.isPending} onClick={() => finalize.mutate(undefined)}>Finalize</Button>}
        {b && ['FINALIZED', 'SENT'].includes(b.status) && can('bill:bill:create') && <Button disabled={send.isPending} onClick={() => { send.reset(); setSendTo(''); setSending(true) }}>Send to customer</Button>}
        {b && ['DRAFT', 'FINALIZED', 'SENT'].includes(b.status) && can('bill:bill:create') && <Button color="error" onClick={() => setCancelling(true)}>{b.status === 'DRAFT' ? 'Cancel draft' : 'Request cancellation'}</Button>}
        {b && b.status !== 'CANCEL_PENDING' && <PrintButton type="BILLING_STATEMENT" docRef={b.id} label={b.billNo ? 'Print' : 'Print draft'} title={`Bill ${b.billNo ?? '(draft)'}`} />}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {revising && b && (
        <Dialog open onClose={() => setRevising(null)} fullWidth maxWidth="md">
          <DialogTitle>Revise the wording of bill {b.billNo}</DialogTitle>
          <DialogContent>
            <ErrorAlert error={revise.error} />
            <Typography variant="body2" sx={{ mb: 2 }}>
              Corrects the particulars, the narrative or the collection instructions. The amounts, dates and customer stay; to change those, use Correct (a replacement bill).
              The revision is kept with its reason, and the bill's next print is marked as a revised copy.
            </Typography>
            <TextField label="Particulars" value={revising.particulars} onChange={(e) => setRevising({ ...revising, particulars: e.target.value })} fullWidth sx={{ mb: 2 }} slotProps={{ htmlInput: { maxLength: 1000 } }} />
            <TextField label="Narrative (services provided)" value={revising.narrative} onChange={(e) => setRevising({ ...revising, narrative: e.target.value })} fullWidth multiline minRows={4} sx={{ mb: 2 }} slotProps={{ htmlInput: { maxLength: 20000 } }} />
            <TextField label="How to pay (collection instructions)" value={revising.collectionInstructions} onChange={(e) => setRevising({ ...revising, collectionInstructions: e.target.value })} fullWidth multiline minRows={2} sx={{ mb: 2 }} slotProps={{ htmlInput: { maxLength: 4000 } }} />
            <TextField label="Reason for the revision" value={revising.reason} onChange={(e) => setRevising({ ...revising, reason: e.target.value })} fullWidth required slotProps={{ htmlInput: { maxLength: 1000 } }} />
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setRevising(null)}>Cancel</Button>
            <Button variant="contained" disabled={revise.isPending || !revising.reason.trim()} onClick={() => revise.mutate(revising, { onSuccess: () => setRevising(null) })}>Save revision</Button>
          </DialogActions>
        </Dialog>
      )}
      {sending && b && (
        <Dialog open onClose={() => setSending(false)} fullWidth maxWidth="sm">
          <DialogTitle>Send bill {b.billNo} to the customer</DialogTitle>
          <DialogContent>
            <ErrorAlert error={send.error} />
            <Typography variant="body2" sx={{ mb: 2 }}>
              E-mails the customer a private link to the bill: it opens without an account, can be printed, and gives the data in the BIR's format. Leave the address empty to use the customer's e-mail address on file.
            </Typography>
            <TextField label="E-mail address (optional)" value={sendTo} onChange={(e) => setSendTo(e.target.value)} fullWidth autoFocus
              slotProps={{ htmlInput: { maxLength: 200 } }} />
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setSending(false)}>Cancel</Button>
            <Button variant="contained" disabled={send.isPending} onClick={() => send.mutate(sendTo, { onSuccess: () => setSending(false) })}>Send</Button>
          </DialogActions>
        </Dialog>
      )}
      {correcting && (
        <ReasonDialog open title="Correct bill" confirmLabel="Draft correction" busy={correct.isPending} error={correct.error}
          description="The bill's cancellation is requested and a corrected draft with the same lines is prepared; finalize it once the cancellation is approved."
          onConfirm={(r) => correct.mutate(r, { onSuccess: () => setCorrecting(false) })} onClose={() => setCorrecting(false)} />
      )}
      {cancelling && (
        <ReasonDialog open title={b?.status === 'DRAFT' ? 'Cancel draft' : 'Request cancellation'} confirmLabel={b?.status === 'DRAFT' ? 'Cancel draft' : 'Request cancellation'}
          danger busy={cancel.isPending} error={cancel.error}
          description={b?.status === 'DRAFT'
            ? 'The draft is cancelled at once. It has no number and no accounting entry, so nothing is reversed.'
            : 'The cancellation goes for approval. Once approved, the bill\'s entry is reversed and its number stays on record.'}
          onConfirm={(r) => cancel.mutate(r, { onSuccess: () => setCancelling(false) })} onClose={() => setCancelling(false)} />
      )}
    </Dialog>
  )
}

// --- payments ---

function Payments() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['bill-payments'], queryFn: () => api<BillPayment[]>('/api/v1/billing/payments') })
  const [recording, setRecording] = useState(false)
  const [selling, setSelling] = useState(false)
  const [voiding, setVoiding] = useState<BillPayment | null>(null)
  const voidIt = useAction((p: { id: string; reason: string }) => api(`/api/v1/billing/payments/${p.id}/void`, { method: 'POST', body: { reason: p.reason } }), [['bill-payments']])
  return (
    <>
      {can('bill:payment:record') && (
        <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
          <Button variant="contained" onClick={() => setRecording(true)}>Record payment</Button>
          <Button onClick={() => setSelling(true)}>Cash sale</Button>
        </Stack>
      )}
      <ErrorAlert error={list.error ?? voidIt.error} />
      <Table size="small" aria-label="Payments">
        <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Customer</TableCell><TableCell>Method / reference</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Advance</TableCell><TableCell>Paid</TableCell><TableCell>Document</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((p) => (
            <TableRow key={p.id}>
              <TableCell>{formatDate(p.date)}</TableCell><TableCell>{p.customerNo} · {p.customerName}</TableCell>
              <TableCell>{readableCode(p.method)}{p.referenceNo ? ` · ${p.referenceNo}` : ''}</TableCell>
              <TableCell align="right">{peso(p.amount)}{p.currency && p.foreignAmount != null && (
                <Typography variant="caption" component="div" color="text.secondary">
                  {foreignAmount(p.foreignAmount, p.currency)} at {rateText(p.fxRate ?? 0)}{p.realizedFx ? ` · ${p.realizedFx > 0 ? 'gain' : 'loss'} ${peso(Math.abs(p.realizedFx))}` : ''}
                </Typography>)}</TableCell>
              <TableCell align="right">{p.unapplied ? peso(p.unapplied) : ''}</TableCell>
              <TableCell>{p.applications.filter((a) => a.billNo).map((a) => `${a.billNo} ${a.component?.toLowerCase()} ${peso(a.amount)}`).join('; ')}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{p.documentNo}</TableCell><TableCell><StatusChip status={p.status} /></TableCell>
              <TableCell>{p.status === 'RECORDED' && can('bill:payment:record') && <Button size="small" color="error" onClick={() => setVoiding(p)}>Void…</Button>}</TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={9}>No payments.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {recording && <PaymentDialog onClose={() => setRecording(false)} />}
      {selling && <CashSaleDialog onClose={() => setSelling(false)} />}
      {voiding && (
        <ReasonDialog open title={`Void ${voiding.documentNo}`} confirmLabel="Request void" danger busy={voidIt.isPending} error={voidIt.error}
          description="With approval, the payment's entry is reversed, its charges are open again and its e-document keeps its number as voided."
          onConfirm={(r) => voidIt.mutate({ id: voiding.id, reason: r }, { onSuccess: () => setVoiding(null) })} onClose={() => setVoiding(null)} />
      )}
    </>
  )
}

function PaymentDialog({ onClose }: { onClose: () => void }) {
  const m = useLookups()
  const [h, setH] = useState({ customerId: '', date: today(), method: 'CASH', referenceNo: '', amount: '', fundCode: '', orgUnitId: '', documentKind: 'E_RECEIPT' })
  const [priority, setPriority] = useState<string[]>(['PENALTY', 'INTEREST', 'PRINCIPAL'])
  const [billIds, setBillIds] = useState<string[]>([])
  const [fx, setFx] = useState(PESOS)
  const open = useQuery({ queryKey: ['bills', 'open', h.customerId], enabled: !!h.customerId,
    queryFn: () => api<BillingStatement[]>(`/api/v1/billing/bills?customerId=${h.customerId}`) }).data?.filter((b) => ['FINALIZED', 'SENT', 'PARTIALLY_PAID'].includes(b.status)) ?? []
  const set = (k: keyof typeof h) => (e: { target: { value: string } }) => setH({ ...h, [k]: e.target.value })
  const save = useAction(() => api('/api/v1/billing/payments', { method: 'POST', body: { ...h, referenceNo: h.referenceNo || null, billIds, priority, ...foreignBody(fx) } }), [['bill-payments'], ['bills']])
  const move = (i: number, d: number) => { const p = [...priority]; const [x] = p.splice(i, 1); p.splice(i + d, 0, x!); setPriority(p) }
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Record a payment</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
          <PickField label="Customer" value={h.customerId} onChange={(e) => { setH({ ...h, customerId: e.target.value }); setBillIds([]) }} sx={{ minWidth: 260 }} required>
            {m.customers.map((c) => <MenuItem key={c.id} value={c.id}>{c.customerNo} · {c.name}</MenuItem>)}
          </PickField>
          <PickField label="Method" value={h.method} onChange={set('method')} sx={{ minWidth: 160 }}>
            {METHODS.map((x) => <MenuItem key={x} value={x}>{readableCode(x)}</MenuItem>)}
          </PickField>
          <TextField label="Reference no." value={h.referenceNo} onChange={set('referenceNo')} helperText={h.method === 'CASH' ? 'optional' : 'check, card or transfer reference'} />
          <TextField label="Amount" value={h.amount} onChange={set('amount')} slotProps={{ htmlInput: { inputMode: 'decimal' } }} required />
          <TextField type="date" label="Date" value={h.date} onChange={set('date')} slotProps={{ inputLabel: { shrink: true } }} />
          <PickField label="Fund" value={h.fundCode} onChange={set('fundCode')} sx={{ minWidth: 150 }} required>
            {m.funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
          </PickField>
          <PickField label="Collecting office" value={h.orgUnitId} onChange={set('orgUnitId')} sx={{ minWidth: 180 }} required>
            {m.units.map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
          </PickField>
          <PickField label="Document" value={h.documentKind} onChange={set('documentKind')} sx={{ minWidth: 200 }}>
            <MenuItem value="E_RECEIPT">e-acknowledgement receipt</MenuItem><MenuItem value="E_INVOICE">e-invoice</MenuItem>
          </PickField>
        </Stack>
        <ForeignCurrencyFields value={fx} onChange={(v) => { setFx(v); setBillIds([]) }} date={h.date} amount={h.amount} label="Received in" />
        {h.customerId && (
          <>
            <Typography variant="subtitle2" sx={{ mt: 1 }}>Bills paid</Typography>
            {open.filter((b) => (b.foreign?.currency ?? '') === (fx.currency || '')).map((b) => (
              <FormControlLabel key={b.id} control={<Checkbox checked={billIds.includes(b.id)} onChange={(e) => setBillIds(e.target.checked ? [...billIds, b.id] : billIds.filter((x) => x !== b.id))} />}
                label={`${b.billNo} · due ${formatDate(b.dueDate)} · balance ${b.foreign ? foreignAmount(b.foreign.balance ?? 0, b.foreign.currency) : peso(b.balance)}`} />
            ))}
            {open.length === 0 && <Typography variant="body2">No open bills: the payment is kept as an advance.</Typography>}
          </>
        )}
        <Typography variant="subtitle2" sx={{ mt: 2 }}>Charges are settled in this order</Typography>
        <Stack direction="row" sx={{ gap: 1, alignItems: 'center' }}>
          {priority.map((p, i) => (
            <Chip key={p} label={`${i + 1}. ${readableCode(p)}`} onDelete={i < priority.length - 1 ? () => move(i, 1) : undefined} deleteIcon={<span aria-label={`Move ${p} later`}>→</span>} />
          ))}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !h.customerId || !h.amount} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Record and issue</Button>
      </DialogActions>
    </Dialog>
  )
}

function CashSaleDialog({ onClose }: { onClose: () => void }) {
  const m = useLookups()
  const [h, setH] = useState({ customerId: '', date: today(), method: 'CASH', referenceNo: '', fundCode: '', orgUnitId: '', particulars: '' })
  const [lines, setLines] = useState<DraftLine[]>([blankLine()])
  const set = (k: keyof typeof h) => (e: { target: { value: string } }) => setH({ ...h, [k]: e.target.value })
  const save = useAction(() => api('/api/v1/billing/cash-sales', { method: 'POST', body: { ...h, referenceNo: h.referenceNo || null, lines: lines.map(toInput) } }),
    [['bill-payments'], ['bills']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>Cash sale with e-invoice</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
          <PickField label="Customer" value={h.customerId} onChange={set('customerId')} sx={{ minWidth: 260 }} required>
            {m.customers.map((c) => <MenuItem key={c.id} value={c.id}>{c.customerNo} · {c.name}</MenuItem>)}
          </PickField>
          <PickField label="Method" value={h.method} onChange={set('method')} sx={{ minWidth: 160 }}>
            {METHODS.map((x) => <MenuItem key={x} value={x}>{readableCode(x)}</MenuItem>)}
          </PickField>
          <TextField label="Reference no." value={h.referenceNo} onChange={set('referenceNo')} />
          <PickField label="Fund" value={h.fundCode} onChange={set('fundCode')} sx={{ minWidth: 150 }} required>
            {m.funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
          </PickField>
          <PickField label="Office" value={h.orgUnitId} onChange={set('orgUnitId')} sx={{ minWidth: 180 }} required>
            {m.units.map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
          </PickField>
        </Stack>
        <TextField label="Particulars" value={h.particulars} onChange={set('particulars')} fullWidth required sx={{ my: 1 }} />
        <LineEditor lines={lines} setLines={setLines} options={m.options} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !h.customerId || !h.particulars.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Collect and issue e-invoice</Button>
      </DialogActions>
    </Dialog>
  )
}

// --- e-documents ---

function Documents() {
  const list = useQuery({ queryKey: ['bill-documents'], queryFn: () => api<EDocument[]>('/api/v1/billing/documents') })
  const [open, setOpen] = useState<EDocument | null>(null)
  return (
    <>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="E-invoices and e-receipts">
        <TableHead><TableRow><TableCell>Number</TableCell><TableCell>Kind</TableCell><TableCell>Date</TableCell><TableCell>Customer</TableCell><TableCell>Bills</TableCell><TableCell align="right">Total</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((d) => (
            <TableRow key={d.id} hover sx={{ cursor: 'pointer' }} onClick={() => setOpen(d)}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{d.docNo}</TableCell><TableCell>{d.kind === 'E_INVOICE' ? 'e-invoice' : 'e-receipt'}</TableCell><TableCell>{formatDate(d.issueDate)}</TableCell>
              <TableCell>{d.customerNo} · {d.customerName}</TableCell><TableCell>{d.billNos.join(', ')}</TableCell><TableCell align="right">{peso(d.total)}</TableCell><TableCell><StatusChip status={d.status} /></TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={7}>None yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {open && <DocumentDialog doc={open} onClose={() => setOpen(null)} />}
    </>
  )
}

/** The buyer's online copy of an e-bill, e-invoice or e-receipt (RMC 98-2026). */
function DeliveryPanel({ docType, docId, who, canSend }: { docType: string; docId: string; who: string; canSend: boolean }) {
  const key = ['bill-delivery', docType, docId]
  const copy = useQuery({ queryKey: key, retry: false, queryFn: () => api<EDelivery>(`/api/v1/billing/deliveries/${docType}/${docId}`) })
  const send = useAction((to: string) => api<EDelivery>(`/api/v1/billing/deliveries/${docType}/${docId}/send`, { method: 'POST', body: { to: to || null } }), [key, ['bill-deliveries']])
  const d = copy.data
  return <OnlineCopy who={who} canSend={canSend} busy={send.isPending} error={send.error} onSend={(to, done) => send.mutate(to, { onSuccess: done })}
    copy={d && { url: d.url, email: d.email, status: d.status, error: d.lastError, sentAt: d.sentAt, viewCount: d.viewCount, simulated: d.simulated, cancelled: d.cancelled }} />
}

function DocumentDialog({ doc, onClose }: { doc: EDocument; onClose: () => void }) {
  const { can } = useSession()
  const template = useTemplate(doc.kind, doc.templateId)
  const shown = template?.layout.showFields ?? []
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{doc.kind === 'E_INVOICE' ? 'E-invoice' : 'E-acknowledgement receipt'} {doc.docNo} <StatusChip status={doc.status} /></DialogTitle>
      <DialogContent>
        <TemplateHeader template={template} number={doc.docNo} />
        {doc.status === 'VOIDED' && <Alert severity="warning" sx={{ mb: 1 }}>Voided: {doc.voidReason}</Alert>}
        <Typography><b>{doc.customerName}</b> ({doc.customerNo}){shown.includes('TIN') && doc.customerTin ? ` · TIN ${doc.customerTin}` : ''}</Typography>
        {shown.includes('ADDRESS') && doc.customerAddress && <Typography variant="body2">{doc.customerAddress}</Typography>}
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>Issued {formatDate(doc.issueDate)} · paid by {doc.method.replace(/_/g, ' ').toLowerCase()}{doc.referenceNo ? ` · ref ${doc.referenceNo}` : ''}{doc.billNos.length ? ` · for ${doc.billNos.join(', ')}` : ''}</Typography>
        <Table size="small">
          <TableBody>{doc.lines.map((l, i) => <TableRow key={i}><TableCell>{l.billNo ? `${l.billNo} · ` : ''}{l.description}{l.component ? ` (${l.component.toLowerCase()})` : ''}</TableCell><TableCell align="right">{peso(l.amount)}</TableCell></TableRow>)}</TableBody>
        </Table>
        <Typography sx={{ mt: 1 }}>{shown.includes('TAX_BREAKDOWN') ? `Tax ${peso(doc.taxTotal)} · ` : ''}<b>Total {peso(doc.total)}</b></Typography>
        {doc.foreignNote && <Typography variant="body2" color="text.secondary" aria-label="Foreign currency">{doc.foreignNote}</Typography>}
        <TemplateFooter template={template} />
        <DeliveryPanel docType={doc.kind} docId={doc.id} who="buyer" canSend={can('bill:payment:record') || can('bill:bill:create')} />
      </DialogContent>
      <DialogActions><PrintButton type="BIR_INVOICE" docRef={doc.id} label="Print (BIR format)" title={`${doc.kind === 'E_INVOICE' ? 'Invoice' : 'Acknowledgment receipt'} ${doc.docNo}`} /><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

// --- customers ---

function Customers() {
  const { can } = useSession()
  const [q, setQ] = useState('')
  const list = useQuery({ queryKey: ['bill-customers', q], queryFn: () => api<BillingCustomer[]>(`/api/v1/billing/customers?q=${encodeURIComponent(q)}`) })
  const [editing, setEditing] = useState<BillingCustomer | 'new' | null>(null)
  const [ledger, setLedger] = useState<string | null>(null)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        <TextField size="small" label="Name, number, TIN, phone or address" value={q} onChange={(e) => setQ(e.target.value)} sx={{ minWidth: 320 }} />
        {can('bill:customer:manage') && <Button variant="contained" onClick={() => setEditing('new')}>New customer</Button>}
      </Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Customers">
        <TableHead><TableRow><TableCell>Number</TableCell><TableCell>Name</TableCell><TableCell>TIN</TableCell><TableCell>Phone</TableCell><TableCell>Address</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((c) => (
            <TableRow key={c.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{c.customerNo}</TableCell><TableCell>{c.name}</TableCell><TableCell>{c.tin}</TableCell><TableCell>{c.phone}</TableCell><TableCell>{c.address}</TableCell>
              <TableCell><StatusChip status={c.status} /></TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}><Button size="small" onClick={() => setLedger(c.id)}>Ledger</Button><PrintButton size="small" type="CUSTOMER_CONFIRMATION" docRef={c.id} params={{ asOf: today() }} label="Confirmation letter" title={`Confirmation letter, ${c.name}`} />{can('bill:customer:manage') && <Button size="small" onClick={() => setEditing(c)}>Edit</Button>}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {editing && <CustomerDialog customer={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
      {ledger && <LedgerDialog id={ledger} onClose={() => setLedger(null)} />}
    </>
  )
}

function CustomerDialog({ customer, onClose }: { customer: BillingCustomer | null; onClose: () => void }) {
  const [h, setH] = useState({ customerNo: customer?.customerNo ?? '', name: customer?.name ?? '', tin: customer?.tin ?? '', address: customer?.address ?? '',
    email: customer?.email ?? '', phone: customer?.phone ?? '', customerType: customer?.customerType ?? 'CORPORATION', active: customer ? customer.status === 'ACTIVE' : true,
    collectionInstructions: customer?.collectionInstructions ?? '' })
  const set = (k: keyof typeof h) => (e: { target: { value: string } }) => setH({ ...h, [k]: e.target.value })
  const save = useAction(() => customer ? api(`/api/v1/billing/customers/${customer.id}`, { method: 'PUT', body: h }) : api('/api/v1/billing/customers', { method: 'POST', body: h }), [['bill-customers']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{customer ? `Customer ${customer.customerNo}` : 'New customer'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          {!customer && <TextField label="Customer no." value={h.customerNo} onChange={set('customerNo')} required />}
          <TextField label="Name" value={h.name} onChange={set('name')} required />
          <PickField label="Type" value={h.customerType} onChange={set('customerType')}>
            <MenuItem value="INDIVIDUAL">Individual</MenuItem><MenuItem value="CORPORATION">Corporation</MenuItem><MenuItem value="GOVERNMENT">Government</MenuItem>
            {customer?.customerType === 'INTERNAL' && <MenuItem value="INTERNAL">Internal (PCSO office)</MenuItem>}
          </PickField>
          <TextField label="TIN" value={h.tin} onChange={set('tin')} />
          <TextField label="Address" value={h.address} onChange={set('address')} />
          <TextField label="E-mail" value={h.email} onChange={set('email')} />
          <TextField label="Telephone" value={h.phone} onChange={set('phone')} />
          <TextField label="How this customer pays (collection instructions)" value={h.collectionInstructions} onChange={set('collectionInstructions')} multiline minRows={2}
            helperText="Printed on this customer's bills that give none of their own; empty uses PCSO's default" slotProps={{ htmlInput: { maxLength: 4000 } }} />
          <FormControlLabel control={<Checkbox checked={h.active} onChange={(e) => setH({ ...h, active: e.target.checked })} />} label="Active" />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={save.isPending || !h.name.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button></DialogActions>
    </Dialog>
  )
}

function LedgerDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const ledger = useQuery({ queryKey: ['bill-ledger', id], queryFn: () => api<BillingLedger>(`/api/v1/billing/customers/${id}/ledger`) })
  const l = ledger.data
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{l ? `${l.customer.customerNo} · ${l.customer.name}` : 'Customer'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={ledger.error} />
        {l && (
          <>
            <Typography sx={{ mb: 1 }}>Balance <b>{peso(l.balance)}</b>{l.advances ? ` · advances ${peso(l.advances)}` : ''}</Typography>
            <Typography variant="subtitle2">Bills</Typography>
            <Table size="small" sx={{ mb: 2 }}><TableBody>{l.bills.map((b) => <TableRow key={b.id}><TableCell sx={{ fontFamily: 'monospace' }}>{b.billNo ?? '(draft)'}</TableCell><TableCell>{formatDate(b.billDate)}</TableCell><TableCell>{b.particulars}</TableCell><TableCell align="right">{peso(b.total)}</TableCell><TableCell align="right">{peso(b.balance)}</TableCell><TableCell><StatusChip status={b.status} /></TableCell></TableRow>)}</TableBody></Table>
            <Typography variant="subtitle2">Receipts and invoices</Typography>
            <Table size="small"><TableBody>{l.documents.map((d) => <TableRow key={d.id}><TableCell sx={{ fontFamily: 'monospace' }}>{d.docNo}</TableCell><TableCell>{formatDate(d.issueDate)}</TableCell><TableCell>{d.billNos.join(', ')}</TableCell><TableCell align="right">{peso(d.total)}</TableCell><TableCell><StatusChip status={d.status} /></TableCell></TableRow>)}</TableBody></Table>
          </>
        )}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

// --- aging, EIS, templates ---

function Aging() {
  const [asOf, setAsOf] = useState(today())
  const by = useReportBy()
  const aging = useQuery({ queryKey: ['bill-aging', asOf, by.unitId], queryFn: () => api<BillingAging>(`/api/v1/billing/reports/aging?asOf=${asOf}${by.param}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <TextField type="date" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        {by.field}
      </Stack>
      <ErrorAlert error={aging.error} />
      <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>{Object.entries(aging.data?.totals ?? {}).map(([k, v]) => <Chip key={k} label={`${k}: ${peso(v)}`} />)}</Stack>
      <Table size="small" aria-label="Aging of unpaid bills">
        <TableHead><TableRow><TableCell>Bill</TableCell><TableCell>Customer</TableCell><TableCell>Due</TableCell><TableCell align="right">Days past due</TableCell><TableCell>Bucket</TableCell><TableCell align="right">Balance</TableCell></TableRow></TableHead>
        <TableBody>
          {(aging.data?.rows ?? []).map((r) => <TableRow key={r.billNo}><TableCell sx={{ fontFamily: 'monospace' }}>{r.billNo}</TableCell><TableCell>{r.customerNo} · {r.customerName}</TableCell><TableCell>{formatDate(r.dueDate)}</TableCell><TableCell align="right">{r.daysPastDue}</TableCell><TableCell>{r.bucket}</TableCell><TableCell align="right">{peso(r.balance)}</TableCell></TableRow>)}
          {aging.data?.rows.length === 0 && <TableRow><TableCell colSpan={6}>Nothing unpaid.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}

const DOC_TYPES: Record<string, string> = { BILL: 'E-bill', E_INVOICE: 'E-invoice', E_RECEIPT: 'E-receipt', CASH_RCPT: 'Cashier receipt' }

function EisQueue() {
  const { can } = useSession()
  const [status, setStatus] = useState('')
  const list = useQuery({ queryKey: ['bill-eis', status], queryFn: () => api<EisSubmission[]>(`/api/v1/billing/eis${status ? `?status=${status}` : ''}`) })
  const release = useAction((id: string) => api(`/api/v1/billing/eis/${id}/release`, { method: 'POST', body: {} }), [['bill-eis']])
  const [payload, setPayload] = useState<EisSubmission | null>(null)
  return (
    <>
      <Alert severity="info" sx={{ mb: 2 }}>Every e-bill, e-invoice, e-receipt and cashier receipt is kept here in the BIR's e-invoice format (EIS JSON format 2.1: one document per VATable, zero-rated or VAT-exempt part, each with its EIS unique ID) and sent through the BIR's EIS API, signed and encrypted. The connection uses the certificate number, application keys and key pair the BIR issues on certification; until they are set, documents are held here with the reason. Receipts for bills already invoiced stay here as supplementary documents.</Alert>
      <PickField size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 180, mb: 2 }}>
        <MenuItem value="">Any</MenuItem>{['QUEUED', 'HELD', 'SENT', 'ACCEPTED', 'REJECTED', 'FAILED'].map((s) => <MenuItem key={s} value={s}>{s === 'SENT' ? 'Sent, awaiting the BIR' : readableCode(s)}</MenuItem>)}
      </PickField>
      <ErrorAlert error={list.error ?? release.error} />
      <Table size="small" aria-label="BIR EIS submissions">
        <TableHead><TableRow><TableCell>Document</TableCell><TableCell>Event</TableCell><TableCell>Status</TableCell><TableCell>EIS unique ID</TableCell><TableCell align="right">Attempts</TableCell><TableCell>Next attempt</TableCell><TableCell>Acknowledgement / error</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((s) => (
            <TableRow key={s.id}>
              <TableCell>{DOC_TYPES[s.docType] ?? readableCode(s.docType)} <Box component="span" sx={{ fontFamily: 'monospace' }}>{s.docNo}</Box></TableCell><TableCell>{s.event === 'CANCEL' ? 'Cancellation' : 'Issue'}</TableCell><TableCell><StatusChip status={s.status} /></TableCell>
              <TableCell sx={{ fontFamily: 'monospace', fontSize: 12 }}>{(s.eisUniqueIds ?? '').split(',').map((x) => <div key={x}>{x}</div>)}</TableCell>
              <TableCell align="right">{s.attempts}</TableCell><TableCell>{s.nextAttemptAt ? formatDateTime(s.nextAttemptAt) : ''}</TableCell>
              <TableCell>{s.ackRef ?? s.lastError}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                {['HELD', 'FAILED'].includes(s.status) && can('bill:eis:admin') && <Button size="small" disabled={release.isPending} onClick={() => release.mutate(s.id)}>Release</Button>}
                <Button size="small" onClick={() => setPayload(s)}>BIR format</Button>
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={8}>Nothing in the queue.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {payload && (
        <Dialog open onClose={() => setPayload(null)} fullWidth maxWidth="md">
          <DialogTitle>{DOC_TYPES[payload.docType] ?? readableCode(payload.docType)} {payload.docNo} · {payload.event === 'CANCEL' ? 'cancellation' : 'issue'} · BIR e-invoice format</DialogTitle>
          <DialogContent>
            {payload.submitId && <Typography variant="body2" sx={{ mb: 1 }}>Transmitted under submit ID <b>{payload.submitId}</b>{payload.ackRef ? `, acknowledged ${payload.ackRef}` : ''}.</Typography>}
            <BirJson text={payload.birJson} />
          </DialogContent>
          <DialogActions><Button onClick={() => setPayload(null)}>Close</Button></DialogActions>
        </Dialog>
      )}
    </>
  )
}

function Templates() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['bill-templates'], queryFn: () => api<BillingTemplate[]>('/api/v1/billing/templates') })
  const [h, setH] = useState({ kind: 'BILL', name: '', title: '', header: '', footer: '', effectiveFrom: '', changeNote: '' })
  const [fields, setFields] = useState<string[]>(['TIN', 'ADDRESS', 'BARCODE'])
  const keys = [['bill-templates'], ['tasks']]
  const save = useAction(() => api('/api/v1/billing/templates', { method: 'POST', body: { kind: h.kind, name: h.name, layout: { title: h.title,
    headerLines: h.header.split('\n').filter((x) => x.trim()), footerLines: h.footer.split('\n').filter((x) => x.trim()), showFields: fields },
    effectiveFrom: h.effectiveFrom || null, changeNote: h.changeNote } }), keys)
  const logo = useAction((p: { id: string; form: FormData }) => upload(`/api/v1/billing/templates/${p.id}/logo`, p.form), keys)
  const restore = useAction((p: { id: string; effectiveFrom: string | null; changeNote: string }) => api(`/api/v1/billing/templates/${p.id}/restore`,
    { method: 'POST', body: { effectiveFrom: p.effectiveFrom, changeNote: p.changeNote } }), keys)
  const retire = useAction((p: { id: string; reason: string }) => api(`/api/v1/billing/templates/${p.id}/retire`, { method: 'POST', body: { reason: p.reason } }), keys)
  const [picked, setPicked] = useState<string[]>([])
  const [comparing, setComparing] = useState(false)
  const [restoring, setRestoring] = useState<BillingTemplate | null>(null)
  const [retiring, setRetiring] = useState<BillingTemplate | null>(null)
  const rows = list.data ?? []
  const pickedRows = picked.map((id) => rows.find((t) => t.id === id)).filter((t): t is BillingTemplate => !!t).sort((a, b) => a.versionNo - b.versionNo)
  const sameKind = pickedRows.length === 2 && pickedRows[0]!.kind === pickedRows[1]!.kind
  const kindName = (k: string) => k === 'BILL' ? 'Bill' : k === 'E_INVOICE' ? 'E-invoice' : k === 'E_RECEIPT' ? 'E-acknowledgement receipt' : readableCode(k)
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        Templates carry the logo and the information COA, BIR and PCSO require. Each kind has numbered versions: a version is approved by a second person and
        takes effect on its date, and a bill or e-document is issued with the version in force on its date and keeps it. Every version stays on record;
        an earlier one is brought back with <b>Restore</b>, which is approved like a new version.
      </Typography>
      {can('bill:template:manage') && (
        <Box sx={{ mb: 3 }}>
          <ErrorAlert error={save.error ?? logo.error} />
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', mb: 1 }}>
            <PickField size="small" label="For" value={h.kind} onChange={(e) => setH({ ...h, kind: e.target.value })} sx={{ minWidth: 200 }}>
              <MenuItem value="BILL">Bills</MenuItem><MenuItem value="E_INVOICE">E-invoices</MenuItem><MenuItem value="E_RECEIPT">E-acknowledgement receipts</MenuItem>
            </PickField>
            <TextField size="small" label="Template name" value={h.name} onChange={(e) => setH({ ...h, name: e.target.value })} />
            <TextField size="small" label="Title printed" value={h.title} onChange={(e) => setH({ ...h, title: e.target.value })} sx={{ minWidth: 280 }} />
            <TextField size="small" type="date" label="Takes effect on" value={h.effectiveFrom} onChange={(e) => setH({ ...h, effectiveFrom: e.target.value })}
              helperText="Empty: when approved" slotProps={{ inputLabel: { shrink: true } }} />
          </Stack>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <TextField size="small" label="Header lines" value={h.header} onChange={(e) => setH({ ...h, header: e.target.value })} multiline minRows={3} sx={{ minWidth: 320 }} />
            <TextField size="small" label="Footer lines" value={h.footer} onChange={(e) => setH({ ...h, footer: e.target.value })} multiline minRows={3} sx={{ minWidth: 320 }} />
          </Stack>
          <Stack direction="row" sx={{ flexWrap: 'wrap' }}>
            {FIELDS.map((f) => <FormControlLabel key={f} control={<Checkbox checked={fields.includes(f)} onChange={(e) => setFields(e.target.checked ? [...fields, f] : fields.filter((x) => x !== f))} />} label={readableCode(f)} />)}
          </Stack>
          <TextField size="small" label="What changed, and on whose authority" value={h.changeNote} onChange={(e) => setH({ ...h, changeNote: e.target.value })} fullWidth sx={{ mb: 1 }}
            slotProps={{ htmlInput: { maxLength: 1000 } }} />
          <Button variant="contained" disabled={save.isPending || !h.name.trim() || !h.title.trim() || !h.changeNote.trim()} onClick={() => save.mutate(undefined)}>Submit for approval</Button>
        </Box>
      )}
      <ErrorAlert error={restore.error ?? retire.error} />
      <Stack direction="row" sx={{ gap: 2, alignItems: 'center', mb: 1 }}>
        <Typography variant="body2" color="text.secondary">Tick two versions of the same kind to compare them.</Typography>
        <Button size="small" variant="outlined" disabled={!sameKind} onClick={() => setComparing(true)}>Compare</Button>
      </Stack>
      <Table size="small" aria-label="Templates">
        <TableHead><TableRow><TableCell padding="checkbox" /><TableCell>For</TableCell><TableCell>Version</TableCell><TableCell>Name</TableCell><TableCell>Title</TableCell><TableCell>What changed</TableCell><TableCell>Logo</TableCell><TableCell>Status</TableCell><TableCell>Takes effect</TableCell><TableCell>Proposed / decided by</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {rows.map((t) => {
            const st = VERSION_STATUS[t.status] ?? { label: readableCode(t.status), color: 'default' as const }
            return (
              <TableRow key={t.id}>
                <TableCell padding="checkbox"><Checkbox size="small" checked={picked.includes(t.id)} onChange={() => setPicked(picked.includes(t.id) ? picked.filter((x) => x !== t.id) : [...picked.slice(-1), t.id])}
                  slotProps={{ input: { 'aria-label': `Pick ${kindName(t.kind)} version ${t.versionNo} to compare` } }} /></TableCell>
                <TableCell>{kindName(t.kind)}</TableCell>
                <TableCell>{t.versionNo}{t.restoredFromVersion ? <Typography variant="caption" color="text.secondary" component="div">restores {t.restoredFromVersion}</Typography> : null}</TableCell>
                <TableCell>{t.name}</TableCell><TableCell>{t.layout.title}</TableCell><TableCell>{t.changeNote ?? ''}</TableCell><TableCell>{t.logoId ? 'yes' : ''}</TableCell>
                <TableCell><Chip size="small" color={st.color} label={st.label} />{t.retireReason && <Typography variant="caption" color="text.secondary" component="div">Retired by {t.retiredBy}: {t.retireReason}</Typography>}</TableCell>
                <TableCell>{t.effectiveFrom ? formatDate(t.effectiveFrom) : t.status === 'PENDING' ? 'On approval' : ''}</TableCell>
                <TableCell>{t.requestedBy}{t.decidedBy ? ` / ${t.decidedBy}` : ''}</TableCell>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>
                  {t.status === 'PENDING' && t.mine && (
                    <Button size="small" component="label">Logo…<input hidden type="file" accept="image/*" onChange={(e) => { const f = e.target.files?.[0]; if (f) { const fd = new FormData(); fd.append('file', f); logo.mutate({ id: t.id, form: fd }) } }} /></Button>
                  )}
                  {can('bill:template:manage') && ['SUPERSEDED', 'RETIRED', 'SCHEDULED'].includes(t.status) && <Button size="small" onClick={() => setRestoring(t)}>Restore</Button>}
                  {can('bill:template:approve') && t.status === 'SCHEDULED' && <Button size="small" color="error" onClick={() => setRetiring(t)}>Retire</Button>}
                </TableCell>
              </TableRow>
            )
          })}
        </TableBody>
      </Table>
      {comparing && sameKind && <VersionDiffDialog url={`/api/v1/billing/templates/compare?left=${pickedRows[0]!.id}&right=${pickedRows[1]!.id}`} title={`${kindName(pickedRows[0]!.kind)} template`} onClose={() => setComparing(false)} />}
      {restoring && <RestoreDialog title={`Restore ${kindName(restoring.kind)} template version ${restoring.versionNo}`} busy={restore.isPending} error={restore.error}
        onClose={() => setRestoring(null)} onConfirm={(x) => restore.mutate({ id: restoring.id, effectiveFrom: x.effectiveFrom, changeNote: x.note }, { onSuccess: () => setRestoring(null) })} />}
      <ReasonDialog open={!!retiring} title={`Retire version ${retiring?.versionNo ?? ''}`} description="The version will not take effect. It stays on record as retired." confirmLabel="Retire" danger
        busy={retire.isPending} error={retire.error} onClose={() => setRetiring(null)} onConfirm={(reason) => retiring && retire.mutate({ id: retiring.id, reason }, { onSuccess: () => setRetiring(null) })} />
    </>
  )
}
