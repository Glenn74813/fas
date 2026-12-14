import { useOfficeUnits } from '../app/offices'
import {
  Box,
  Checkbox,
  Alert,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  IconButton,
  Link,
  MenuItem,
  Stack,
  Tab,
  Table,
  TableBody,
  TableCell,
  TableFooter,
  TableHead,
  TableRow,
  Tabs,
  TextField,
  Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link as RouterLink, useSearchParams } from 'react-router'
import { VoucherFunding } from './PaymentProcessingPage'
import { api } from '../api/client'
import type { AgingRow, Ref, Supplier, Voucher, VoucherPreview } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, formatDateTime, today, useAction } from '../app/components'
import { ACCOUNTS, AccountField, useAccountNames } from '../app/AccountField'
import { useFundNames, useOfficeNames } from '../app/names'
import { DocumentHistory, manilaTime, postedText } from '../app/DocumentHistory'
import { type Page, Pager, SortCell, pageQuery, usePaging } from '../app/paging'
import { PrintButton, PrintDialog } from '../app/PrintDocument'
import { SupportingDocuments } from '../app/SupportingDocuments'
import { useSession } from '../app/session'
import { draftTotals, peso } from './JournalsPage'
import { Bir2307Tab } from './Bir2307'
import { ByFund, FundFilter, ScanField, VoucherBarcode } from './PayablesScan'
import { BillingAge, MatchExceptions, SupplierInvoices } from './SupplierInvoices'
import { RequestOverrideButton } from './BudgetPage'
import { PickField } from '../app/PickField'
import { useReportBy } from '../app/ReportBy'
import { ForeignCurrencyFields, PESOS, foreignBody } from '../app/ForeignCurrencyFields'
import { foreignAmount, rateText } from './ForeignCurrencyPage'

const STATUS_COLOR: Record<string, 'default' | 'info' | 'success' | 'warning' | 'error'> = {
  DRAFT: 'default', PENDING_APPROVAL: 'info', APPROVED: 'success', PAID: 'success', CANCEL_PENDING: 'warning', CANCELLED: 'default', REJECTED: 'error',
}

function StatusChip({ status }: { status: string }) {
  return <Chip size="small" color={STATUS_COLOR[status] ?? 'default'} label={status.replace('_', ' ').toLowerCase()} />
}

/** Groups aging rows into bucket totals, in the order the buckets first appear. */
export function agingTotals(rows: Pick<AgingRow, 'bucket' | 'netAmount'>[]): { bucket: string; total: number }[] {
  const totals = new Map<string, number>()
  for (const r of rows) totals.set(r.bucket, (totals.get(r.bucket) ?? 0) + r.netAmount)
  return [...totals.entries()].map(([bucket, total]) => ({ bucket, total }))
}

export function PayablesPage() {
  const [params, setParams] = useSearchParams()
  const tab = params.get('tab') ?? 'vouchers'
  return (
    <>
      <PageHeader title="Accounts payable"
        actions={<PrintButton type="TAXES_WITHHELD_SCHEDULE" docRef={`${today().slice(0, 4)}-01-01:${today()}`} label="Taxes withheld due to the BIR" title="Schedule of taxes withheld due to the BIR" />}
        subtitle="Disbursement vouchers per fund. Taxes are withheld from the approved tax table and the supplier's tax category; the budget is checked on submission and charged on approval. Invoices for purchase orders are matched with the PO and the accepted deliveries first." />
      <Tabs value={tab} onChange={(_, v) => setParams({ tab: v })} sx={{ mb: 2 }} variant="scrollable" allowScrollButtonsMobile>
        <Tab value="vouchers" label="Vouchers" />
        <Tab value="invoices" label="Supplier invoices" />
        <Tab value="exceptions" label="Match exceptions" />
        <Tab value="billings" label="Billing age" />
        <Tab value="aging" label="Aging" />
        <Tab value="ledger" label="Supplier ledger" />
        <Tab value="byfund" label="By fund" />
        <Tab value="bir2307" label="BIR 2307" />
      </Tabs>
      {tab === 'bir2307' && <Bir2307Tab />}
      {tab === 'vouchers' && <Vouchers openId={params.get('id')} onOpen={(id) => setParams(id ? { id } : {})} />}
      {tab === 'invoices' && <SupplierInvoices openId={params.get('invoice')} onOpen={(id) => setParams(id ? { tab: 'invoices', invoice: id } : { tab: 'invoices' })} />}
      {tab === 'exceptions' && <MatchExceptions onOpen={(id) => setParams({ tab: 'invoices', invoice: id })} />}
      {tab === 'billings' && <BillingAge />}
      {tab === 'aging' && <Aging />}
      {tab === 'ledger' && <SupplierLedger />}
      {tab === 'byfund' && <ByFund />}
    </>
  )
}

function Vouchers({ openId, onOpen }: { openId: string | null; onOpen: (id: string | null) => void }) {
  const { can } = useSession()
  const fundName = useFundNames()
  const [status, setStatus] = useState('')
  const { paging, setPaging, sortBy, reset } = usePaging('dvDate')
  const page = useQuery({ queryKey: ['vouchers', status, paging], queryFn: () => api<Page<Voucher>>(`/api/v1/ap/vouchers/page?${status ? `status=${status}&` : ''}${pageQuery(paging)}`) })
  const list = { data: page.data?.items, error: page.error }
  const [editing, setEditing] = useState<Voucher | 'new' | null>(null)
  const [transmitting, setTransmitting] = useState(false)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        {can('ap:dv:create') && <Button variant="contained" onClick={() => setEditing('new')}>New voucher</Button>}
        <Button onClick={() => setTransmitting(true)}>Transmittal slip</Button>
        <ScanField />
        <PickField size="small" label="Status" value={status} onChange={(e) => { setStatus(e.target.value); reset() }} sx={{ minWidth: 180 }}>
          <MenuItem value="">Any</MenuItem>
          {Object.keys(STATUS_COLOR).map((s) => <MenuItem key={s} value={s}>{s.replace('_', ' ').toLowerCase()}</MenuItem>)}
        </PickField>
      </Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Disbursement vouchers">
        <TableHead><TableRow>
          <SortCell label="Number" sortKey="dvNo" paging={paging} onSort={sortBy} /><SortCell label="Date" sortKey="dvDate" paging={paging} onSort={sortBy} />
          <SortCell label="Payee" sortKey="payee" paging={paging} onSort={sortBy} /><SortCell label="Fund" sortKey="fund" paging={paging} onSort={sortBy} /><TableCell>Particulars</TableCell>
          <SortCell label="Gross" sortKey="grossAmount" paging={paging} onSort={sortBy} align="right" /><SortCell label="Net" sortKey="netAmount" paging={paging} onSort={sortBy} align="right" />
          <SortCell label="Status" sortKey="status" paging={paging} onSort={sortBy} />
          <TableCell>Approved on</TableCell><TableCell>Posted on</TableCell>
        </TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((v) => (
            <TableRow key={v.id} hover sx={{ cursor: 'pointer' }} onClick={() => onOpen(v.id)}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{v.dvNo ?? '(draft)'}</TableCell><TableCell>{formatDate(v.dvDate)}</TableCell>
              <TableCell>{v.payeeName}</TableCell><TableCell>{fundName(v.fundCode)}</TableCell><TableCell>{v.particulars}</TableCell>
              <TableCell align="right">{peso(v.grossAmount)}{v.foreign?.gross != null && <Typography variant="caption" component="div" color="text.secondary">{foreignAmount(v.foreign.gross, v.foreign.currency)}</Typography>}</TableCell>
              <TableCell align="right">{peso(v.netAmount)}</TableCell>
              <TableCell><StatusChip status={v.status} /></TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{v.approvedAt ? manilaTime(v.approvedAt) : ''}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{postedText(v.journalNo, v.postedAt)}</TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={10}>No vouchers.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Pager page={page.data} paging={paging} onChange={setPaging} />
      {openId && <VoucherDialog id={openId} onClose={() => onOpen(null)} onEdit={(v) => { onOpen(null); setEditing(v) }} />}
      {editing && <VoucherEditor voucher={editing === 'new' ? null : editing} onClose={() => setEditing(null)} onSaved={(v) => { setEditing(null); onOpen(v.id) }} />}
      {transmitting && <TransmittalDialog onClose={() => setTransmitting(false)} />}
    </>
  )
}

/**
 * Choose numbered vouchers and where they go; the slip prints through its approved template (TOR 13.15). The dialog lists
 * vouchers by its own status and pages, and keeps what was ticked while paging, so a slip is not limited to the list behind it.
 */
function TransmittalDialog({ onClose }: { onClose: () => void }) {
  const [status, setStatus] = useState('APPROVED')
  const { paging, setPaging, reset } = usePaging('dvDate', 25)
  const page = useQuery({ queryKey: ['vouchers', 'transmittal', status, paging],
    queryFn: () => api<Page<Voucher>>(`/api/v1/ap/vouchers/page?${status ? `status=${status}&` : ''}${pageQuery(paging)}`) })
  const vouchers = (page.data?.items ?? []).filter((v) => v.dvNo) // a draft never submitted has no number yet
  const [chosen, setChosen] = useState<string[]>([])
  const [to, setTo] = useState('')
  const [purpose, setPurpose] = useState('For payment')
  const [printing, setPrinting] = useState(false)
  const toggle = (id: string) => setChosen(chosen.includes(id) ? chosen.filter((x) => x !== id) : [...chosen, id])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Transmittal slip</DialogTitle>
      <DialogContent>
        <Stack direction="row" sx={{ gap: 2, mt: 1, mb: 2, flexWrap: 'wrap' }}>
          <TextField label="To (receiving office)" value={to} onChange={(e) => setTo(e.target.value)} sx={{ minWidth: 300 }} />
          <TextField label="Purpose" value={purpose} onChange={(e) => setPurpose(e.target.value)} />
          <PickField label="Status" value={status} onChange={(e) => { setStatus(e.target.value); reset() }} sx={{ minWidth: 180 }}>
            <MenuItem value="">Any</MenuItem>
            {Object.keys(STATUS_COLOR).filter((s) => s !== 'DRAFT').map((s) => <MenuItem key={s} value={s}>{s.replace('_', ' ').toLowerCase()}</MenuItem>)}
          </PickField>
        </Stack>
        <ErrorAlert error={page.error} />
        <Table size="small" aria-label="Vouchers to transmit">
          <TableHead><TableRow><TableCell /><TableCell>Number</TableCell><TableCell>Payee</TableCell><TableCell align="right">Net</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
          <TableBody>
            {vouchers.map((v) => (
              <TableRow key={v.id} hover onClick={() => toggle(v.id)} sx={{ cursor: 'pointer' }}>
                <TableCell padding="checkbox"><Checkbox checked={chosen.includes(v.id)} slotProps={{ input: { 'aria-label': `Transmit ${v.dvNo}` } }} /></TableCell>
                <TableCell sx={{ fontFamily: 'monospace' }}>{v.dvNo}</TableCell><TableCell>{v.payeeName}</TableCell>
                <TableCell align="right">{peso(v.netAmount)}</TableCell><TableCell><StatusChip status={v.status} /></TableCell>
              </TableRow>
            ))}
            {page.data && vouchers.length === 0 && <TableRow><TableCell colSpan={5}>No numbered vouchers.</TableCell></TableRow>}
          </TableBody>
        </Table>
        <Pager page={page.data} paging={paging} onChange={setPaging} />
        {chosen.length > 0 && <Typography variant="body2" sx={{ mt: 1 }}>{chosen.length} voucher{chosen.length === 1 ? '' : 's'} chosen</Typography>}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={chosen.length === 0 || !to.trim()} onClick={() => setPrinting(true)}>Print slip</Button>
      </DialogActions>
      {printing && <PrintDialog type="TRANSMITTAL_SLIP" docRef={chosen.join(',')} params={{ to: to.trim(), purpose: purpose.trim() }} title="Transmittal slip" onClose={() => setPrinting(false)} />}
    </Dialog>
  )
}

interface DocumentCheck { checklistInForce: boolean; claimType: string | null; claimName: string | null; required: string[]; missing: string[]; builtIn?: boolean }
interface ClaimType { code: string; name: string; documents: string[] }

/**
 * The kind of claim and its supporting documents (PD 1445 s.4(6)). Once PCSO lists the kinds of claim, a voucher
 * cannot be submitted or approved until it names its kind and carries every document that kind needs.
 */
function ClaimDocuments({ voucherId, claimType, open }: { voucherId: string; claimType: string | null; open: boolean }) {
  const { can } = useSession()
  const check = useQuery({ queryKey: ['voucher-document-check', voucherId], queryFn: () => api<DocumentCheck>(`/api/v1/ap/vouchers/${voucherId}/document-check`) })
  const types = useQuery({ queryKey: ['claim-types'], queryFn: () => api<ClaimType[]>('/api/v1/ap/claim-types'), enabled: open && can('ap:dv:create') })
  const setType = useAction((code: string) => api(`/api/v1/ap/vouchers/${voucherId}/claim-type`, { method: 'PUT', body: { claimType: code || null } }),
    [['voucher', voucherId], ['voucher-document-check', voucherId]])
  const c = check.data
  return (
    <Box sx={{ mt: 2 }}>
      <ErrorAlert error={setType.error} />
      {c?.checklistInForce && (
        <Stack direction="row" sx={{ gap: 2, alignItems: 'center', flexWrap: 'wrap', mb: 1 }}>
          {open && can('ap:dv:create') ? (
            <PickField size="small" label="Kind of claim" value={claimType ?? ''} onChange={(e) => setType.mutate(e.target.value)} sx={{ minWidth: 280 }}>
              <MenuItem value="">Not chosen</MenuItem>
              {(types.data ?? []).map((t) => <MenuItem key={t.code} value={t.code}>{t.name}</MenuItem>)}
            </PickField>
          ) : <Typography variant="body2">Kind of claim: {c.claimName ?? 'not chosen'}</Typography>}
          {c.claimName && (c.missing.length === 0
            ? <Chip size="small" color="success" label="All required documents filed" />
            : <Chip size="small" color="warning" label={`Missing: ${c.missing.join(', ')}`} />)}
          {!c.claimName && open && <Chip size="small" color="warning" label={c.builtIn ? 'Choose the kind of claim to see the documents it needs (COA Circular 2012-001)' : 'Choose the kind of claim before it can be approved'} />}
        </Stack>
      )}
      <SupportingDocuments ownerType="DISBURSEMENT_VOUCHER" ownerRef={voucherId} suggested={c?.missing ?? []} />
    </Box>
  )
}

function VoucherDialog({ id, onClose, onEdit }: { id: string; onClose: () => void; onEdit: (v: Voucher) => void }) {
  const { can } = useSession()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const accountNames = useAccountNames()
  const voucher = useQuery({ queryKey: ['voucher', id], queryFn: () => api<Voucher>(`/api/v1/ap/vouchers/${id}`) })
  const v = voucher.data
  const draft = v?.status === 'DRAFT'
  const pending = v?.status === 'PENDING_APPROVAL'
  const preview = useQuery({ queryKey: ['voucher-preview', id], enabled: !!draft || pending, queryFn: () => api<VoucherPreview>(`/api/v1/ap/vouchers/${id}/preview`) })
  const [ack, setAck] = useState('')
  const [cancelling, setCancelling] = useState(false)
  const keys = [['voucher', id], ['vouchers'], ['voucher-preview', id]]
  const submit = useAction(() => api(`/api/v1/ap/vouchers/${id}/submit`, { method: 'POST', body: { budgetAcknowledgement: ack || null } }), keys)
  const cancel = useAction((reason: string) => api(`/api/v1/ap/vouchers/${id}/cancel`, { method: 'POST', body: { reason } }), keys)
  const softExceeded = (preview.data?.budget ?? []).some((b) => b.exceeds && b.controlMode === 'SOFT')
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{v ? `${v.dvNo ?? 'Draft voucher'} · ${v.payeeName}` : 'Voucher'} {v && <StatusChip status={v.status} />}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={voucher.error ?? preview.error ?? submit.error} />
        {v && (
          <>
            {v.dvNo && <VoucherBarcode dvNo={v.dvNo} />}
            <Typography sx={{ mb: 1 }}>{v.particulars}</Typography>
            <Typography variant="body2" color="text.secondary">{fundName(v.fundCode)} · {officeName(v.orgUnitCode)} · supplier {v.supplierCode}</Typography>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }} aria-label="Voucher dates">
              Voucher date {formatDate(v.dvDate)} · prepared {formatDateTime(v.preparedAt)}
              {v.approvedAt && ` · approved ${formatDateTime(v.approvedAt)}`}{v.paidAt && ` · paid ${formatDateTime(v.paidAt)}`}
            </Typography>
            {v.decisionReason && <Alert severity="warning" sx={{ mb: 2 }}>{v.decisionReason}</Alert>}
            {v.foreign && (
              <Alert severity="info" sx={{ mb: 2 }} aria-label="Foreign currency">
                Billed in {v.foreign.currency}: {foreignAmount(v.foreign.gross ?? 0, v.foreign.currency)} gross, {foreignAmount(v.foreign.net ?? 0, v.foreign.currency)} payable,
                booked at {rateText(v.foreign.rate)} {v.foreign.rateReason ? `(own rate: ${v.foreign.rateReason})` : `(approved rate of ${formatDate(v.foreign.rateDate)})`}.
                The peso amounts below are what is posted; the check pays the {v.foreign.currency} amount at the rate on its date, and any difference is a realized exchange gain or loss.
              </Alert>
            )}
            {v.invoiceId && (
              <Alert severity="info" sx={{ mb: 2 }}>
                Pays a matched supplier invoice (<Link component={RouterLink} to={`/payables?tab=invoices&invoice=${v.invoiceId}`}>open the match</Link>). Its lines clear the AP clearing account; the budget was charged when the goods were accepted and is not charged again.
              </Alert>
            )}
            <Typography variant="subtitle2">Billings</Typography>
            <Table size="small" sx={{ mb: 2 }}>
              <TableHead><TableRow><TableCell>Invoice</TableCell><TableCell>Date</TableCell><TableCell>Description</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
              <TableBody>{v.billings.map((b, i) => <TableRow key={i}><TableCell>{b.invoiceNo}</TableCell><TableCell>{formatDate(b.invoiceDate)}</TableCell><TableCell>{b.description}</TableCell><TableCell align="right">{peso(b.amount)}</TableCell></TableRow>)}</TableBody>
            </Table>
            <Typography variant="subtitle2">Charged to</Typography>
            <Table size="small" sx={{ mb: 2 }}>
              <TableBody>{v.lines.map((l) => <TableRow key={l.lineNo}><TableCell><span style={{ fontFamily: 'monospace' }}>{l.accountCode}</span> {accountNames.get(l.accountCode) ?? ''}</TableCell><TableCell>{l.description}</TableCell><TableCell align="right">{peso(l.amount)}</TableCell></TableRow>)}</TableBody>
            </Table>
            {(draft ? preview.data?.taxes : v.taxes)?.map((t) => (
              <Typography key={t.taxCode} variant="body2">Withholding {t.taxCode} {t.description}: {(t.rate * 100).toFixed(2)}% of {peso(t.baseAmount)} = {peso(t.amount)}</Typography>
            ))}
            <Typography variant="subtitle1" sx={{ mt: 1 }}>
              Gross {peso(v.grossAmount)} · tax {peso(draft ? preview.data?.taxAmount ?? 0 : v.taxAmount)} · <b>net {peso(draft ? preview.data?.netAmount ?? v.grossAmount : v.netAmount)}</b>
            </Typography>
            {(draft || pending) && preview.data && (
              <>
                <Typography variant="subtitle2" sx={{ mt: 2 }}>Budget check</Typography>
                {preview.data.budget.map((b) => (
                  <Typography key={b.lineNo} variant="body2" color={b.exceeds ? 'error' : 'text.secondary'}>
                    Line {b.lineNo} {b.accountCode} {accountNames.get(b.accountCode ?? '') ?? ''}: {peso(b.amount)}{b.problem ? ` — ${b.problem}` : b.controlMode === 'EXEMPT' ? ' — not budget-controlled' : b.controlMode === 'CHARGED_AT_RECEIPT' ? ' — charged to the budget when the goods were accepted' : ` of ${peso(b.available ?? 0)} available${b.controlMode ? ` (${b.controlMode.toLowerCase()} control)` : ''}`}
                  </Typography>
                ))}
                {draft && softExceeded && <TextField label="Reason for exceeding the budget (soft control)" value={ack} onChange={(e) => setAck(e.target.value)} fullWidth sx={{ mt: 1 }} />}
                {(preview.data.budget ?? []).some((b) => b.exceeds && b.controlMode === 'HARD') && (
                  <>
                    <Alert severity="warning" sx={{ mt: 1 }}>
                      The budget is hard-controlled and short: approval will be refused unless a budget override for this voucher is approved.
                      {!v.dvNo && ' The voucher gets its number when submitted; submit it, then request the override.'}
                    </Alert>
                    {v.dvNo && <RequestOverrideButton kind="voucher" id={v.id} />}
                  </>
                )}
              </>
            )}
            <ClaimDocuments voucherId={v.id} claimType={v.claimType ?? null} open={draft || pending} />
            <VoucherFunding voucherId={v.id} />
            <DocumentHistory types={['AP_DV', 'AP_DV_CANCEL']} refs={[v.id, v.dvNo]} />
          </>
        )}
      </DialogContent>
      <DialogActions>
        {v && draft && v.preparedByMe && !v.invoiceId && <Button onClick={() => onEdit(v)}>Edit</Button>}
        {v && draft && v.preparedByMe && <Button variant="contained" disabled={submit.isPending} onClick={() => submit.mutate(undefined)}>Submit for approval</Button>}
        {v && draft && v.preparedByMe && <Button color="error" onClick={() => setCancelling(true)}>Cancel draft</Button>}
        {/* Any preparer may ask to cancel an approved, unpaid voucher (it still goes through approval), so one who leaves strands none. */}
        {v && v.status === 'APPROVED' && can('ap:dv:create') && <Button color="error" onClick={() => setCancelling(true)}>Request cancellation</Button>}
        {v && <PrintButton type="DISBURSEMENT_VOUCHER" docRef={v.id} label="Print DV" title={`Disbursement Voucher ${v.dvNo ?? ''}`} />}
        {v && ['APPROVED', 'PAID'].includes(v.status) && <PrintButton type="DV_WITH_CHECK" docRef={`dv:${v.id}`} label="Print DV with check" title={`Disbursement Voucher ${v.dvNo ?? ''} with its check`} />}
        {v && ['APPROVED', 'PAID', 'CANCEL_PENDING'].includes(v.status) && v.taxes.some((t) => t.amount > 0) &&
          <PrintButton type="BIR_2307" docRef={`dv:${v.id}`} label="BIR 2307 for this voucher" title={`BIR Form 2307 for voucher ${v.dvNo ?? ''}`} />}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {cancelling && (
        <ReasonDialog open title="Cancel voucher" confirmLabel={draft ? 'Cancel draft' : 'Request cancellation'} danger busy={cancel.isPending} error={cancel.error}
          description={draft ? undefined : 'An approved voucher is cancelled only with approval; its entries are reversed and its budget released.'}
          onConfirm={(r) => cancel.mutate(r, { onSuccess: () => setCancelling(false) })} onClose={() => setCancelling(false)} />
      )}
    </Dialog>
  )
}

interface Billing { invoiceNo: string; invoiceDate: string; amount: string; description: string }
interface Charge { accountCode: string; description: string; amount: string }

function VoucherEditor({ voucher, onClose, onSaved }: { voucher: Voucher | null; onClose: () => void; onSaved: (v: Voucher) => void }) {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const units = useOfficeUnits() // a branch user picks only their offices (Inc 167)
  const suppliers = useQuery({ queryKey: ['suppliers', '', 'ACTIVE'], queryFn: () => api<Supplier[]>('/api/v1/suppliers?q=&status=ACTIVE') })
  const [h, setH] = useState({
    fundCode: voucher?.fundCode ?? '', orgUnitId: voucher?.orgUnitId ?? units.defaultId, supplierId: voucher?.supplierId ?? '',
    dvDate: voucher?.dvDate ?? today(), particulars: voucher?.particulars ?? '',
  })
  const [fx, setFx] = useState(voucher?.foreign
    ? { currency: voucher.foreign.currency, fxRate: voucher.foreign.rateReason ? String(voucher.foreign.rate) : '', fxRateReason: voucher.foreign.rateReason ?? '' }
    : PESOS)
  const fb = voucher?.foreign?.billingAmounts
  const fl = voucher?.foreign?.lineAmounts
  const [billings, setBillings] = useState<Billing[]>(voucher
    ? voucher.billings.map((b, i) => ({ invoiceNo: b.invoiceNo, invoiceDate: b.invoiceDate, amount: String(fb?.[i] ?? b.amount), description: b.description ?? '' }))
    : [{ invoiceNo: '', invoiceDate: today(), amount: '', description: '' }])
  const [charges, setCharges] = useState<Charge[]>(voucher
    ? voucher.lines.map((l, i) => ({ accountCode: l.accountCode, description: l.description ?? '', amount: String(fl?.[i] ?? l.amount) }))
    : [{ accountCode: '', description: '', amount: '' }])
  const set = (k: keyof typeof h) => (e: { target: { value: string } }) => setH({ ...h, [k]: e.target.value })
  const save = useAction(() => {
    const body = { ...h, billings, lines: charges, ...foreignBody(fx) }
    return voucher ? api<Voucher>(`/api/v1/ap/vouchers/${voucher.id}`, { method: 'PUT', body }) : api<Voucher>('/api/v1/ap/vouchers', { method: 'POST', body })
  }, [['vouchers']])
  const billed = draftTotals(billings.map((b) => ({ debit: b.amount, credit: '' }))).debit
  const charged = draftTotals(charges.map((c) => ({ debit: c.amount, credit: '' }))).debit
  const money = (n: number) => (fx.currency ? foreignAmount(n, fx.currency) : peso(n))
  const setB = (i: number, p: Partial<Billing>) => setBillings(billings.map((b, j) => (j === i ? { ...b, ...p } : b)))
  const setC = (i: number, p: Partial<Charge>) => setCharges(charges.map((c, j) => (j === i ? { ...c, ...p } : c)))
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{voucher ? 'Edit draft voucher' : 'New disbursement voucher'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack direction="row" sx={{ gap: 2, mt: 1, flexWrap: 'wrap' }}>
          <PickField label="Fund" value={h.fundCode} onChange={set('fundCode')} sx={{ minWidth: 160 }} required>
            {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
          </PickField>
          <PickField label="Office charged" value={h.orgUnitId} onChange={set('orgUnitId')} sx={{ minWidth: 200 }} required>
            {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
          </PickField>
          <PickField label="Payee (supplier)" value={h.supplierId} onChange={set('supplierId')} sx={{ minWidth: 280 }} required>
            {(suppliers.data ?? []).map((s) => <MenuItem key={s.id} value={s.id}>{s.code} {s.name}</MenuItem>)}
          </PickField>
          <TextField type="date" label="Voucher date" value={h.dvDate} onChange={set('dvDate')} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
        <TextField label="Particulars" value={h.particulars} onChange={set('particulars')} fullWidth multiline required sx={{ mt: 2 }} />
        <ForeignCurrencyFields value={fx} onChange={setFx} date={h.dvDate} amount={billed ? billed.toFixed(2) : ''} label="Billed in" disabled={!!voucher?.invoiceId} />
        <Typography variant="subtitle2" sx={{ mt: 1 }}>Billings (supplier invoices){fx.currency ? ` in ${fx.currency}` : ''}</Typography>
        <Table size="small">
          <TableBody>
            {billings.map((b, i) => (
              <TableRow key={i}>
                <TableCell><TextField size="small" label="Invoice no." value={b.invoiceNo} onChange={(e) => setB(i, { invoiceNo: e.target.value })} /></TableCell>
                <TableCell><TextField size="small" type="date" label="Date" value={b.invoiceDate} onChange={(e) => setB(i, { invoiceDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} /></TableCell>
                <TableCell><TextField size="small" label="Description" value={b.description} onChange={(e) => setB(i, { description: e.target.value })} /></TableCell>
                <TableCell><TextField size="small" label="Amount" value={b.amount} onChange={(e) => setB(i, { amount: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} /></TableCell>
                <TableCell><IconButton size="small" aria-label={`Remove billing ${i + 1}`} onClick={() => setBillings(billings.filter((_, j) => j !== i))}>×</IconButton></TableCell>
              </TableRow>
            ))}
          </TableBody>
          <TableFooter><TableRow><TableCell colSpan={3}><Button size="small" onClick={() => setBillings([...billings, { invoiceNo: '', invoiceDate: today(), amount: '', description: '' }])}>Add billing</Button></TableCell><TableCell>{money(billed)}</TableCell><TableCell /></TableRow></TableFooter>
        </Table>
        <Typography variant="subtitle2" sx={{ mt: 2 }}>Charged to (accounts)</Typography>
        <Table size="small">
          <TableBody>
            {charges.map((c, i) => (
              <TableRow key={i}>
                <TableCell><AccountField label="Account" value={c.accountCode} onChange={(code) => setC(i, { accountCode: code })} rule={ACCOUNTS.charge} width={260} /></TableCell>
                <TableCell><TextField size="small" label="Description" value={c.description} onChange={(e) => setC(i, { description: e.target.value })} fullWidth /></TableCell>
                <TableCell><TextField size="small" label="Amount" value={c.amount} onChange={(e) => setC(i, { amount: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} /></TableCell>
                <TableCell><IconButton size="small" aria-label={`Remove charge ${i + 1}`} onClick={() => setCharges(charges.filter((_, j) => j !== i))}>×</IconButton></TableCell>
              </TableRow>
            ))}
          </TableBody>
          <TableFooter><TableRow><TableCell colSpan={2}><Button size="small" onClick={() => setCharges([...charges, { accountCode: '', description: '', amount: '' }])}>Add charge</Button></TableCell><TableCell>{money(charged)}</TableCell><TableCell /></TableRow></TableFooter>
        </Table>
        {billed !== charged && <Alert severity="warning" sx={{ mt: 1 }}>Billings ({money(billed)}) and charges ({money(charged)}) must be equal.</Alert>}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !h.particulars.trim()} onClick={() => save.mutate(undefined, { onSuccess: onSaved })}>Save draft</Button>
      </DialogActions>
    </Dialog>
  )
}

function Aging() {
  const fundName = useFundNames()
  const [asOf, setAsOf] = useState(today())
  const by = useReportBy()
  const [fund, setFund] = useState('')
  const all = useQuery({ queryKey: ['ap-aging', asOf, by.unitId], queryFn: () => api<AgingRow[]>(`/api/v1/ap/reports/aging?asOf=${asOf}${by.param}`) })
  const rows = { ...all, data: all.data?.filter((r) => !fund || r.fundCode === fund) }
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <TextField type="date" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        {by.field}
        <FundFilter value={fund} onChange={setFund} />
      </Stack>
      <ErrorAlert error={rows.error} />
      <Stack direction="row" sx={{ gap: 1, mb: 2 }}>{agingTotals(rows.data ?? []).map((t) => <Chip key={t.bucket} label={`${t.bucket} days: ${peso(t.total)}`} />)}</Stack>
      <Table size="small" aria-label="Accounts payable aging">
        <TableHead><TableRow><TableCell>Supplier</TableCell><TableCell>Voucher</TableCell><TableCell>Date</TableCell><TableCell>Fund</TableCell><TableCell align="right">Days</TableCell><TableCell>Bucket</TableCell><TableCell align="right">Unpaid</TableCell></TableRow></TableHead>
        <TableBody>
          {(rows.data ?? []).map((r) => (
            <TableRow key={r.dvNo}><TableCell>{r.supplierCode} {r.payeeName}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{r.dvNo}</TableCell><TableCell>{formatDate(r.dvDate)}</TableCell>
              <TableCell>{fundName(r.fundCode)}</TableCell><TableCell align="right">{r.days}</TableCell><TableCell>{r.bucket}</TableCell><TableCell align="right">{peso(r.netAmount)}</TableCell></TableRow>
          ))}
          {rows.data?.length === 0 && <TableRow><TableCell colSpan={7}>Nothing unpaid.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}

function SupplierLedger() {
  const suppliers = useQuery({ queryKey: ['suppliers', '', ''], queryFn: () => api<Supplier[]>('/api/v1/suppliers?q=&status=') })
  const [supplierId, setSupplierId] = useState('')
  const [asOf, setAsOf] = useState(today())
  const [fund, setFund] = useState('')
  const all = useQuery({ queryKey: ['ap-ledger', supplierId], enabled: !!supplierId,
    queryFn: () => api<{ dvNo: string; dvDate: string; particulars: string; status: string; grossAmount: number; taxAmount: number; netAmount: number; paidAt: string | null; fundCode: string }[]>(`/api/v1/ap/reports/supplier-ledger?supplierId=${supplierId}`) })
  const rows = { ...all, data: all.data?.filter((r) => !fund || r.fundCode === fund) }
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
        <PickField label="Supplier" value={supplierId} onChange={(e) => setSupplierId(e.target.value)} sx={{ minWidth: 320 }}>
          {(suppliers.data ?? []).map((s) => <MenuItem key={s.id} value={s.id}>{s.code} {s.name}</MenuItem>)}
        </PickField>
        {supplierId && <>
          <TextField type="date" label="Balance as of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <PrintButton type="SUPPLIER_CONFIRMATION" docRef={supplierId} params={{ asOf }} label="Confirmation letter" title="Supplier confirmation letter" />
          <FundFilter value={fund} onChange={setFund} />
        </>}
      </Stack>
      <ErrorAlert error={rows.error} />
      {rows.data && (
        <Table size="small" aria-label="Supplier subsidiary ledger">
          <TableHead><TableRow><TableCell>Voucher</TableCell><TableCell>Date</TableCell><TableCell>Particulars</TableCell><TableCell>Status</TableCell><TableCell align="right">Gross</TableCell><TableCell align="right">Withheld</TableCell><TableCell align="right">Net</TableCell><TableCell>Paid</TableCell></TableRow></TableHead>
          <TableBody>
            {rows.data.map((r) => (
              <TableRow key={r.dvNo}><TableCell sx={{ fontFamily: 'monospace' }}>{r.dvNo}</TableCell><TableCell>{formatDate(r.dvDate)}</TableCell><TableCell>{r.particulars}</TableCell>
                <TableCell><StatusChip status={r.status} /></TableCell><TableCell align="right">{peso(r.grossAmount)}</TableCell><TableCell align="right">{peso(r.taxAmount)}</TableCell>
                <TableCell align="right">{peso(r.netAmount)}</TableCell><TableCell>{r.paidAt ? formatDate(r.paidAt) : '—'}</TableCell></TableRow>
            ))}
            {rows.data.length === 0 && <TableRow><TableCell colSpan={8}>No vouchers for this supplier.</TableCell></TableRow>}
          </TableBody>
        </Table>
      )}
    </>
  )
}
