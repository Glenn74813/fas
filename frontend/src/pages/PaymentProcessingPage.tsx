import {
  Alert, Button, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Link, MenuItem, Stack, Tab, Table, TableBody, TableCell,
  TableFooter, TableHead, TableRow, Tabs, TextField, Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link as RouterLink, useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { PurchaseOrder, Ref, Voucher } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, formatDateTime, readableCode, today, useAction } from '../app/components'
import { ledgerLink } from '../app/Drilldown'
import { useFundNames } from '../app/names'
import { PickField } from '../app/PickField'
import { PrintButton } from '../app/PrintDocument'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

// Processing of payments (TOR 13, increment 89): the payment register, supplier billings tracked until paid, the sources
// and application of funds, late-delivery penalties with time extensions, transmittal slips, the processed petty cash
// fund schedule and unmatched invoice data by reason.

interface SourceRow { fundCode: string; fundingSource: string | null; allotmentClass: string | null; budgetYear: number | null; budgetOfficeCode: string | null; budgetOfficeName: string | null; budgetAccountCode: string | null; budgetAccountName: string | null; vouchers: number; amount: number }
interface ApplicationRow { fundCode: string; kind: string; accountCode: string | null; accountName: string | null; vouchers: number; amount: number }
interface FundTotal { fundCode: string; sources: number; charges: number; withheld: number; penalties: number; toPayees: number }
interface UseVoucher { dvId: string; dvNo: string | null; dvDate: string; status: string; fundCode: string; payee: string; obligationNo: string | null; fundingSource: string | null; gross: number; tax: number; penalty: number; net: number }
interface SourcesAndUses { from: string; to: string; sources: SourceRow[]; applications: ApplicationRow[]; totals: FundTotal[]; vouchers: UseVoucher[]; withoutObligationNo: number }
interface BillingRow { source: string; documentId: string | null; documentNo: string | null; invoiceNo: string; invoiceDate: string; receivedDate: string | null; supplierCode: string; supplierName: string; fundCode: string; amount: number; stage: string; days: number; bucket: string }
interface BillingTracking { asOf: string; buckets: { label: string; count: number; amount: number }[]; rows: BillingRow[]; total: number }
interface PaymentRow { dvId: string; paidOn: string; dvNo: string; dvDate: string; fundCode: string; officeCode: string; supplierCode: string; payee: string; particulars: string; method: string | null; bankAccountCode: string | null; checkNo: string | null; obligationNo: string | null; invoices: string | null; gross: number; tax: number; penalty: number; net: number }
interface PaymentRegister { rows: PaymentRow[]; gross: number; tax: number; penalty: number; net: number }
interface Extension { id: string; poId: string; poNo: string | null; supplierName: string; expectedDelivery: string | null; kind: string; days: number; reference: string | null; reason: string; status: string; recordedBy: string; recordedAt: string; decidedBy: string | null; decidedAt: string | null; decisionReason: string | null; mine: boolean }
interface PenaltyRow { invoiceId: string; invoiceNo: string; poNo: string | null; supplierName: string; fundCode: string; computed: number; finalAmount: number | null; reason: string | null; status: string; preparedBy: string; preparedAt: string; decidedBy: string | null; decidedAt: string | null; dvNo: string | null }
interface AccruingRow { poId: string; poNo: string | null; supplierName: string; fundCode: string; dueDate: string; extensionDays: number; lineNo: number; description: string; undeliveredValue: number; daysLate: number; accruing: number }
interface ContractRow { poId: string; poNo: string | null; supplierName: string; contractPrice: number; approved: number; accruing: number; threshold: number; rescissionReached: boolean }
interface PenaltyReport { asOf: string; basis: string; ratePerDay: number; maxRatio: number; rescissionRatio: number; penalties: PenaltyRow[]; accruing: AccruingRow[]; contracts: ContractRow[]; approvedTotal: number; accruingTotal: number }
interface TransmittalItem { no: number; dvId: string; dvNo: string | null; dvDate: string; fundCode: string; payee: string; particulars: string; amount: number; attachments: number; remarks: string | null }
interface Transmittal { id: string; transmittalNo: string; slipDate: string; fromOffice: string; toOffice: string; purpose: string | null; remarks: string | null; status: string; preparedBy: string; preparedAt: string; receivedBy: string | null; receivedAt: string | null; items: TransmittalItem[]; count: number; attachments: number; total: number }
interface PcvRow { pcvId: string; pcvNo: string; pcvDate: string; payee: string; purpose: string; accountCode: string; amount: number; status: string; documents: number }
interface Replenishment { fundCode: string; fundName: string; dvId: string; dvNo: string | null; dvDate: string; dvStatus: string; paidOn: string | null; vouchers: PcvRow[]; byAccount: { accountCode: string; vouchers: number; amount: number }[]; total: number }
interface PcfSchedule { replenishments: Replenishment[]; pending: { fundCode: string; fundName: string; vouchers: PcvRow[]; total: number }[]; processed: number; awaiting: number }
interface ExceptionSummary { asOf: string; byReason: { code: string; invoices: number; lines: number }[]; unmatchedInvoices: number; receiptsNotInvoiced: number }

const monthStart = () => `${today().slice(0, 8)}01`
const dvLink = (id: string, no: string | null) => <Link component={RouterLink} to={`/payables?id=${id}`}>{no ?? 'Draft voucher'}</Link>
const dateField = (label: string, value: string, set: (v: string) => void) =>
  <TextField type="date" size="small" label={label} value={value} onChange={(e) => set(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />

function useFunds() {
  return useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') }).data ?? []
}

function FundPick({ value, onChange }: { value: string; onChange: (v: string) => void }) {
  const funds = useFunds()
  return (
    <PickField size="small" label="Fund" value={value} onChange={(e) => onChange(e.target.value)} sx={{ minWidth: 160 }}>
      <MenuItem value="">All funds</MenuItem>
      {funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
    </PickField>
  )
}

export function PaymentProcessingPage() {
  const [params, setParams] = useSearchParams()
  const tab = params.get('tab') ?? 'register'
  return (
    <>
      <PageHeader title="Processing of payments"
        subtitle="Payments made, supplier billings until they are paid, where each payment's money came from and what it paid for, late-delivery penalties, transmittal slips and the petty cash fund's processed vouchers." />
      <Tabs value={tab} onChange={(_, v) => setParams({ tab: v })} sx={{ mb: 2 }} variant="scrollable" allowScrollButtonsMobile>
        <Tab value="register" label="Payment register" />
        <Tab value="billings" label="Billings tracking" />
        <Tab value="sources" label="Sources and application of funds" />
        <Tab value="penalties" label="Penalties and extensions" />
        <Tab value="transmittals" label="Transmittal slips" />
        <Tab value="pettycash" label="Petty cash processed" />
        <Tab value="exceptions" label="Unmatched data by reason" />
      </Tabs>
      {tab === 'register' && <Register />}
      {tab === 'billings' && <Billings />}
      {tab === 'sources' && <Sources />}
      {tab === 'penalties' && <Penalties />}
      {tab === 'transmittals' && <Transmittals />}
      {tab === 'pettycash' && <PettyCashProcessed />}
      {tab === 'exceptions' && <ExceptionsByReason />}
    </>
  )
}

/** TOR 13.16: every voucher paid in the period, by any method. */
function Register() {
  const fundName = useFundNames()
  const [from, setFrom] = useState(monthStart())
  const [to, setTo] = useState(today())
  const [fund, setFund] = useState('')
  const [method, setMethod] = useState('')
  const q = new URLSearchParams({ from, to })
  if (fund) q.set('fund', fund)
  if (method) q.set('method', method)
  const r = useQuery({ queryKey: ['payment-register', q.toString()], queryFn: () => api<PaymentRegister>(`/api/v1/ap/processing/payment-register?${q.toString()}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        {dateField('Paid from', from, setFrom)}{dateField('Paid to', to, setTo)}
        <FundPick value={fund} onChange={setFund} />
        <PickField size="small" label="Method" value={method} onChange={(e) => setMethod(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">All methods</MenuItem>
          {['CHECK', 'CASH', 'ADA', 'BANK_TRANSFER'].map((m) => <MenuItem key={m} value={m}>{readableCode(m)}</MenuItem>)}
        </PickField>
      </Stack>
      <ErrorAlert error={r.error} />
      {r.data && (
        <Table size="small" aria-label="Payment register">
          <TableHead><TableRow><TableCell>Paid</TableCell><TableCell>DV</TableCell><TableCell>Fund</TableCell><TableCell>Payee</TableCell><TableCell>Invoices</TableCell>
            <TableCell>Method</TableCell><TableCell>Check / reference</TableCell><TableCell>BURS</TableCell><TableCell align="right">Gross</TableCell><TableCell align="right">Taxes</TableCell>
            <TableCell align="right">Penalty</TableCell><TableCell align="right">Net paid</TableCell></TableRow></TableHead>
          <TableBody>
            {r.data.rows.map((p) => (
              <TableRow key={p.dvId}>
                <TableCell>{formatDate(p.paidOn)}</TableCell><TableCell>{dvLink(p.dvId, p.dvNo)}</TableCell><TableCell>{fundName(p.fundCode)}</TableCell>
                <TableCell>{p.payee}</TableCell><TableCell>{p.invoices ?? '—'}</TableCell><TableCell>{readableCode(p.method)}</TableCell>
                <TableCell>{p.checkNo ?? '—'}{p.bankAccountCode ? ` · ${p.bankAccountCode}` : ''}</TableCell><TableCell>{p.obligationNo ?? '—'}</TableCell>
                <TableCell align="right">{peso(p.gross)}</TableCell><TableCell align="right">{peso(p.tax)}</TableCell><TableCell align="right">{peso(p.penalty)}</TableCell>
                <TableCell align="right">{peso(p.net)}</TableCell>
              </TableRow>
            ))}
            {r.data.rows.length === 0 && <TableRow><TableCell colSpan={12}>No payments in the period.</TableCell></TableRow>}
          </TableBody>
          <TableFooter><TableRow><TableCell colSpan={8}>Total, {r.data.rows.length} payment(s)</TableCell><TableCell align="right">{peso(r.data.gross)}</TableCell>
            <TableCell align="right">{peso(r.data.tax)}</TableCell><TableCell align="right">{peso(r.data.penalty)}</TableCell><TableCell align="right">{peso(r.data.net)}</TableCell></TableRow></TableFooter>
        </Table>
      )}
    </>
  )
}

/** TOR 13.12: billings received and not yet paid, aged from the date received. */
function Billings() {
  const fundName = useFundNames()
  const [asOf, setAsOf] = useState(today())
  const [fund, setFund] = useState('')
  const [bucket, setBucket] = useState<string | null>(null)
  const r = useQuery({ queryKey: ['billing-tracking', asOf, fund], queryFn: () => api<BillingTracking>(`/api/v1/ap/processing/billings?asOf=${asOf}${fund ? `&fund=${fund}` : ''}`) })
  const rows = (r.data?.rows ?? []).filter((b) => !bucket || b.bucket === bucket)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>{dateField('As of', asOf, setAsOf)}<FundPick value={fund} onChange={setFund} /></Stack>
      <ErrorAlert error={r.error} />
      {r.data && (
        <>
          <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }} aria-label="Age buckets">
            {r.data.buckets.map((b) => (
              <Chip key={b.label} label={`${b.label}: ${b.count} · ${peso(b.amount)}`} color={bucket === b.label ? 'primary' : 'default'}
                onClick={() => setBucket(bucket === b.label ? null : b.label)} />
            ))}
          </Stack>
          <Table size="small" aria-label="Billings tracking">
            <TableHead><TableRow><TableCell>Received</TableCell><TableCell>Invoice</TableCell><TableCell>Supplier</TableCell><TableCell>Fund</TableCell><TableCell>Where it is</TableCell>
              <TableCell>Document</TableCell><TableCell align="right">Days</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
            <TableBody>
              {rows.map((b, i) => (
                <TableRow key={i}>
                  <TableCell>{formatDate(b.receivedDate)}</TableCell><TableCell>{b.invoiceNo} · {formatDate(b.invoiceDate)}</TableCell><TableCell>{b.supplierName}</TableCell>
                  <TableCell>{fundName(b.fundCode)}</TableCell><TableCell>{b.stage}</TableCell>
                  <TableCell>{b.documentId && b.source === 'Disbursement voucher' ? dvLink(b.documentId, b.documentNo)
                    : b.documentId && b.source === 'Supplier invoice' ? <Link component={RouterLink} to={`/payables?tab=invoices&invoice=${b.documentId}`}>{b.documentNo ?? b.invoiceNo}</Link>
                      : b.documentId ? <Link component={RouterLink} to={`/payment-requests?id=${b.documentId}`}>{b.documentNo ?? 'Request for payment'}</Link> : '—'}</TableCell>
                  <TableCell align="right">{b.days}</TableCell><TableCell align="right">{peso(b.amount)}</TableCell>
                </TableRow>
              ))}
              {rows.length === 0 && <TableRow><TableCell colSpan={8}>No unpaid billings.</TableCell></TableRow>}
            </TableBody>
            <TableFooter><TableRow><TableCell colSpan={7}>Total</TableCell><TableCell align="right">{peso(rows.reduce((s, b) => s + b.amount, 0))}</TableCell></TableRow></TableFooter>
          </Table>
        </>
      )}
    </>
  )
}

/** TOR 13.6: where each payment's money came from (fund, BURS, funding source, budget line) and what it paid for. */
function Sources() {
  const fundName = useFundNames()
  const [from, setFrom] = useState(monthStart())
  const [to, setTo] = useState(today())
  const [fund, setFund] = useState('')
  const r = useQuery({ queryKey: ['sources-and-uses', from, to, fund], queryFn: () => api<SourcesAndUses>(`/api/v1/ap/processing/sources-and-uses?from=${from}&to=${to}${fund ? `&fund=${fund}` : ''}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>{dateField('Vouchers from', from, setFrom)}{dateField('to', to, setTo)}<FundPick value={fund} onChange={setFund} /></Stack>
      <ErrorAlert error={r.error} />
      {r.data && (
        <>
          {r.data.withoutObligationNo > 0 && <Alert severity="warning" sx={{ mb: 2 }}>{r.data.withoutObligationNo} voucher(s) in the period have no BURS number recorded.</Alert>}
          <Typography variant="subtitle1">Sources of funds</Typography>
          <Table size="small" sx={{ mb: 2 }} aria-label="Sources of funds">
            <TableHead><TableRow><TableCell>Fund</TableCell><TableCell>Funding source</TableCell><TableCell>Allotment class</TableCell><TableCell>Budget line</TableCell>
              <TableCell align="right">Vouchers</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
            <TableBody>{r.data.sources.map((s, i) => (
              <TableRow key={i}><TableCell>{fundName(s.fundCode)}</TableCell><TableCell>{s.fundingSource ?? 'Not stated'}</TableCell><TableCell>{s.allotmentClass ?? '—'}</TableCell>
                <TableCell>{s.budgetAccountCode ? `${s.budgetYear} · ${s.budgetOfficeName ?? ''} · ${s.budgetAccountName ?? s.budgetAccountCode}` : 'Not budget-charged'}</TableCell>
                <TableCell align="right">{s.vouchers}</TableCell><TableCell align="right">{peso(s.amount)}</TableCell></TableRow>
            ))}</TableBody>
          </Table>
          <Typography variant="subtitle1">Application of funds</Typography>
          <Table size="small" sx={{ mb: 2 }} aria-label="Application of funds">
            <TableHead><TableRow><TableCell>Fund</TableCell><TableCell>Applied to</TableCell><TableCell align="right">Vouchers</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
            <TableBody>{r.data.applications.map((a, i) => (
              <TableRow key={i}><TableCell>{fundName(a.fundCode)}</TableCell>
                <TableCell>{a.accountCode ? <Link component={RouterLink} to={ledgerLink(a.accountCode, from, to, { fund: a.fundCode })}>{a.accountName ?? a.accountCode}</Link> : readableCode(a.kind)}</TableCell>
                <TableCell align="right">{a.vouchers}</TableCell><TableCell align="right">{peso(a.amount)}</TableCell></TableRow>
            ))}</TableBody>
          </Table>
          <Typography variant="subtitle1">By fund</Typography>
          <Table size="small" sx={{ mb: 2 }} aria-label="Sources and application by fund">
            <TableHead><TableRow><TableCell>Fund</TableCell><TableCell align="right">Sources</TableCell><TableCell align="right">Charged</TableCell><TableCell align="right">Taxes withheld</TableCell>
              <TableCell align="right">Penalties</TableCell><TableCell align="right">Paid to payees</TableCell></TableRow></TableHead>
            <TableBody>{r.data.totals.map((t) => (
              <TableRow key={t.fundCode}><TableCell>{fundName(t.fundCode)}</TableCell><TableCell align="right">{peso(t.sources)}</TableCell><TableCell align="right">{peso(t.charges)}</TableCell>
                <TableCell align="right">{peso(t.withheld)}</TableCell><TableCell align="right">{peso(t.penalties)}</TableCell><TableCell align="right">{peso(t.toPayees)}</TableCell></TableRow>
            ))}</TableBody>
          </Table>
          <Typography variant="subtitle1">Vouchers</Typography>
          <Table size="small" aria-label="Vouchers and their source of funds">
            <TableHead><TableRow><TableCell>DV</TableCell><TableCell>Date</TableCell><TableCell>Payee</TableCell><TableCell>BURS</TableCell><TableCell>Funding source</TableCell>
              <TableCell>Status</TableCell><TableCell align="right">Gross</TableCell><TableCell align="right">Net</TableCell></TableRow></TableHead>
            <TableBody>{r.data.vouchers.map((v) => (
              <TableRow key={v.dvId}><TableCell>{dvLink(v.dvId, v.dvNo)}</TableCell><TableCell>{formatDate(v.dvDate)}</TableCell><TableCell>{v.payee}</TableCell>
                <TableCell>{v.obligationNo ?? '—'}</TableCell><TableCell>{v.fundingSource ?? '—'}</TableCell><TableCell>{readableCode(v.status)}</TableCell>
                <TableCell align="right">{peso(v.gross)}</TableCell><TableCell align="right">{peso(v.net)}</TableCell></TableRow>
            ))}</TableBody>
          </Table>
        </>
      )}
    </>
  )
}

/** TOR 13.13, 13.14: penalties set and accruing, contracts near rescission, and time extensions. */
function Penalties() {
  const { can } = useSession()
  const fundName = useFundNames()
  const [asOf, setAsOf] = useState(today())
  const [adding, setAdding] = useState(false)
  const [deciding, setDeciding] = useState<{ ext: Extension; approve: boolean } | null>(null)
  const [reason, setReason] = useState('')
  const r = useQuery({ queryKey: ['penalty-report', asOf], queryFn: () => api<PenaltyReport>(`/api/v1/ap/processing/penalties?asOf=${asOf}`) })
  const exts = useQuery({ queryKey: ['delivery-extensions'], queryFn: () => api<Extension[]>('/api/v1/ap/processing/delivery-extensions') })
  const decide = useAction((b: { id: string; approve: boolean; reason: string }) => api(`/api/v1/ap/processing/delivery-extensions/${b.id}/decision`, { method: 'POST', body: { approve: b.approve, reason: b.reason || null } }),
    [['delivery-extensions'], ['penalty-report']])
  const d = r.data
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        {dateField('As of', asOf, setAsOf)}
        {can('ap:invoice:create') && <Button variant="contained" onClick={() => setAdding(true)}>Record a time extension</Button>}
      </Stack>
      <ErrorAlert error={r.error ?? exts.error ?? decide.error} />
      {d && (
        <>
          <Alert severity="info" sx={{ mb: 2 }}>
            {d.basis} Rate {(d.ratePerDay * 100).toFixed(2)}% a day of the value of what is late; at most {(d.maxRatio * 100).toFixed(0)}% of the contract;
            at {(d.rescissionRatio * 100).toFixed(0)}% of the contract the contract may be rescinded.
          </Alert>
          <Typography variant="subtitle1">Penalties set on invoices</Typography>
          <Table size="small" sx={{ mb: 2 }} aria-label="Penalties set on invoices">
            <TableHead><TableRow><TableCell>Invoice</TableCell><TableCell>PO</TableCell><TableCell>Supplier</TableCell><TableCell>Fund</TableCell><TableCell>Status</TableCell>
              <TableCell>Deducted on</TableCell><TableCell align="right">Computed</TableCell><TableCell align="right">Final</TableCell></TableRow></TableHead>
            <TableBody>
              {d.penalties.map((p) => (
                <TableRow key={p.invoiceId}><TableCell><Link component={RouterLink} to={`/payables?tab=invoices&invoice=${p.invoiceId}`}>{p.invoiceNo}</Link></TableCell>
                  <TableCell>{p.poNo ?? '—'}</TableCell><TableCell>{p.supplierName}</TableCell><TableCell>{fundName(p.fundCode)}</TableCell><TableCell>{readableCode(p.status)}</TableCell>
                  <TableCell>{p.dvNo ?? '—'}</TableCell><TableCell align="right">{peso(p.computed)}</TableCell><TableCell align="right">{p.finalAmount === null ? '—' : peso(p.finalAmount)}</TableCell></TableRow>
              ))}
              {d.penalties.length === 0 && <TableRow><TableCell colSpan={8}>No penalties.</TableCell></TableRow>}
            </TableBody>
            <TableFooter><TableRow><TableCell colSpan={7}>Approved</TableCell><TableCell align="right">{peso(d.approvedTotal)}</TableCell></TableRow></TableFooter>
          </Table>
          <Typography variant="subtitle1">Late deliveries still accruing</Typography>
          <Table size="small" sx={{ mb: 2 }} aria-label="Late deliveries still accruing">
            <TableHead><TableRow><TableCell>PO</TableCell><TableCell>Supplier</TableCell><TableCell>Item</TableCell><TableCell>Due (with extensions)</TableCell>
              <TableCell align="right">Days late</TableCell><TableCell align="right">Undelivered</TableCell><TableCell align="right">Accruing</TableCell></TableRow></TableHead>
            <TableBody>
              {d.accruing.map((a) => (
                <TableRow key={`${a.poId}-${a.lineNo}`}><TableCell>{a.poNo ?? '—'}</TableCell><TableCell>{a.supplierName}</TableCell><TableCell>{a.description}</TableCell>
                  <TableCell>{formatDate(a.dueDate)}{a.extensionDays ? ` (+${a.extensionDays} days)` : ''}</TableCell><TableCell align="right">{a.daysLate}</TableCell>
                  <TableCell align="right">{peso(a.undeliveredValue)}</TableCell><TableCell align="right">{peso(a.accruing)}</TableCell></TableRow>
              ))}
              {d.accruing.length === 0 && <TableRow><TableCell colSpan={7}>No late deliveries.</TableCell></TableRow>}
            </TableBody>
            <TableFooter><TableRow><TableCell colSpan={6}>Accruing</TableCell><TableCell align="right">{peso(d.accruingTotal)}</TableCell></TableRow></TableFooter>
          </Table>
          <Typography variant="subtitle1">Contracts with penalties</Typography>
          <Table size="small" sx={{ mb: 2 }} aria-label="Contracts with penalties">
            <TableHead><TableRow><TableCell>PO</TableCell><TableCell>Supplier</TableCell><TableCell align="right">Contract price</TableCell><TableCell align="right">Approved</TableCell>
              <TableCell align="right">Accruing</TableCell><TableCell align="right">Rescission threshold</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>{d.contracts.map((c) => (
              <TableRow key={c.poId}><TableCell>{c.poNo ?? '—'}</TableCell><TableCell>{c.supplierName}</TableCell><TableCell align="right">{peso(c.contractPrice)}</TableCell>
                <TableCell align="right">{peso(c.approved)}</TableCell><TableCell align="right">{peso(c.accruing)}</TableCell><TableCell align="right">{peso(c.threshold)}</TableCell>
                <TableCell>{c.rescissionReached && <Chip size="small" color="error" label="May be rescinded" />}</TableCell></TableRow>
            ))}</TableBody>
          </Table>
        </>
      )}
      <Typography variant="subtitle1">Time extensions, force majeure and suspensions</Typography>
      <Table size="small" aria-label="Delivery extensions">
        <TableHead><TableRow><TableCell>PO</TableCell><TableCell>Supplier</TableCell><TableCell>Kind</TableCell><TableCell align="right">Days</TableCell><TableCell>Reference</TableCell>
          <TableCell>Reason</TableCell><TableCell>Status</TableCell><TableCell>Recorded</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(exts.data ?? []).map((x) => (
            <TableRow key={x.id}><TableCell>{x.poNo ?? '—'}</TableCell><TableCell>{x.supplierName}</TableCell><TableCell>{readableCode(x.kind)}</TableCell><TableCell align="right">{x.days}</TableCell>
              <TableCell>{x.reference ?? '—'}</TableCell><TableCell>{x.reason}</TableCell>
              <TableCell>{readableCode(x.status)}{x.decidedBy ? ` by ${x.decidedBy}` : ''}{x.decisionReason ? ` — ${x.decisionReason}` : ''}</TableCell>
              <TableCell>{x.recordedBy}, {formatDateTime(x.recordedAt)}</TableCell>
              <TableCell>{x.status === 'PENDING' && !x.mine && can('ap:penalty:approve') && <>
                <Button size="small" onClick={() => { setReason(''); setDeciding({ ext: x, approve: true }) }}>Approve</Button>
                <Button size="small" color="error" onClick={() => { setReason(''); setDeciding({ ext: x, approve: false }) }}>Disapprove</Button></>}</TableCell></TableRow>
          ))}
          {(exts.data ?? []).length === 0 && <TableRow><TableCell colSpan={9}>No extensions recorded.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {adding && <ExtensionDialog onClose={() => setAdding(false)} />}
      {deciding && (
        <Dialog open onClose={() => setDeciding(null)} fullWidth maxWidth="sm">
          <DialogTitle>{deciding.approve ? 'Approve' : 'Disapprove'} the extension of {deciding.ext.days} day(s)</DialogTitle>
          <DialogContent>
            <TextField label={deciding.approve ? 'Remarks (optional)' : 'Reason'} value={reason} onChange={(e) => setReason(e.target.value)} fullWidth multiline sx={{ mt: 1 }} required={!deciding.approve} />
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setDeciding(null)}>Close</Button>
            <Button variant="contained" color={deciding.approve ? 'primary' : 'error'} disabled={decide.isPending || (!deciding.approve && !reason.trim())}
              onClick={() => decide.mutate({ id: deciding.ext.id, approve: deciding.approve, reason }, { onSuccess: () => setDeciding(null) })}>
              {deciding.approve ? 'Approve' : 'Disapprove'}</Button>
          </DialogActions>
        </Dialog>
      )}
    </>
  )
}

function ExtensionDialog({ onClose }: { onClose: () => void }) {
  const pos = useQuery({ queryKey: ['pos', 'APPROVED'], queryFn: () => api<PurchaseOrder[]>('/api/v1/procurement/orders?status=APPROVED') })
  const [poId, setPoId] = useState('')
  const [kind, setKind] = useState('TIME_EXTENSION')
  const [days, setDays] = useState('')
  const [reference, setReference] = useState('')
  const [reason, setReason] = useState('')
  const save = useAction(() => api('/api/v1/ap/processing/delivery-extensions', { method: 'POST', body: { poId, kind, days: Number(days), reference: reference || null, reason } }),
    [['delivery-extensions'], ['penalty-report']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Record a time extension</DialogTitle>
      <DialogContent>
        <ErrorAlert error={pos.error ?? save.error} />
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          A duly granted extension moves the delivery date used for liquidated damages; it counts once another officer approves it.
        </Typography>
        <Stack sx={{ gap: 2 }}>
          <PickField label="Purchase order" value={poId} onChange={(e) => setPoId(e.target.value)} required>
            {(pos.data ?? []).map((p) => <MenuItem key={p.id} value={p.id}>{p.poNo ?? 'PO'} · {p.supplierName}</MenuItem>)}
          </PickField>
          <PickField label="Kind" value={kind} onChange={(e) => setKind(e.target.value)}>
            <MenuItem value="TIME_EXTENSION">Time extension</MenuItem><MenuItem value="FORCE_MAJEURE">Force majeure</MenuItem><MenuItem value="SUSPENSION">Suspension of work or delivery</MenuItem>
          </PickField>
          <TextField label="Days" type="number" value={days} onChange={(e) => setDays(e.target.value)} required />
          <TextField label="Reference (extension order, letter)" value={reference} onChange={(e) => setReference(e.target.value)} />
          <TextField label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} multiline required />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!poId || !days || !reason.trim() || save.isPending} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Record</Button>
      </DialogActions>
    </Dialog>
  )
}

/** TOR 13.15: transmittal slips, numbered, with their receipt. */
function Transmittals() {
  const { can } = useSession()
  const [from, setFrom] = useState(monthStart())
  const [to, setTo] = useState(today())
  const [creating, setCreating] = useState(false)
  const [receiving, setReceiving] = useState<Transmittal | null>(null)
  const [receiver, setReceiver] = useState('')
  const list = useQuery({ queryKey: ['transmittals', from, to], queryFn: () => api<Transmittal[]>(`/api/v1/ap/transmittals?from=${from}&to=${to}`) })
  const receive = useAction((b: { id: string; name: string }) => api(`/api/v1/ap/transmittals/${b.id}/receive`, { method: 'POST', body: { receivedBy: b.name } }), [['transmittals']])
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        {dateField('From', from, setFrom)}{dateField('To', to, setTo)}
        {can('ap:dv:create') && <Button variant="contained" onClick={() => setCreating(true)}>New transmittal slip</Button>}
      </Stack>
      <ErrorAlert error={list.error ?? receive.error} />
      <Table size="small" aria-label="Transmittal slips">
        <TableHead><TableRow><TableCell>Slip</TableCell><TableCell>Date</TableCell><TableCell>From</TableCell><TableCell>To</TableCell><TableCell>Vouchers</TableCell>
          <TableCell align="right">Attachments</TableCell><TableCell align="right">Total</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((t) => (
            <TableRow key={t.id}>
              <TableCell>{t.transmittalNo}</TableCell><TableCell>{formatDate(t.slipDate)}</TableCell><TableCell>{t.fromOffice}</TableCell><TableCell>{t.toOffice}</TableCell>
              <TableCell>{t.items.map((i, k) => <span key={i.no}>{k > 0 && ', '}{dvLink(i.dvId, i.dvNo)}</span>)}</TableCell>
              <TableCell align="right">{t.attachments}</TableCell><TableCell align="right">{peso(t.total)}</TableCell>
              <TableCell>{t.status === 'RECEIVED' ? `Received by ${t.receivedBy ?? ''}, ${formatDateTime(t.receivedAt)}` : 'Transmitted'}</TableCell>
              <TableCell>
                <PrintButton size="small" type="TRANSMITTAL_SLIP" docRef={t.id} label="Print" title={`Transmittal slip ${t.transmittalNo}`} />
                {t.status === 'TRANSMITTED' && can('ap:dv:read') && <Button size="small" onClick={() => { setReceiver(''); setReceiving(t) }}>Record receipt</Button>}
              </TableCell>
            </TableRow>
          ))}
          {(list.data ?? []).length === 0 && <TableRow><TableCell colSpan={9}>No transmittal slips in the period.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <TransmittalDialog onClose={() => setCreating(false)} />}
      {receiving && (
        <Dialog open onClose={() => setReceiving(null)} fullWidth maxWidth="sm">
          <DialogTitle>Receipt of {receiving.transmittalNo}</DialogTitle>
          <DialogContent><TextField label="Received by (name)" value={receiver} onChange={(e) => setReceiver(e.target.value)} fullWidth sx={{ mt: 1 }} required /></DialogContent>
          <DialogActions>
            <Button onClick={() => setReceiving(null)}>Close</Button>
            <Button variant="contained" disabled={!receiver.trim() || receive.isPending} onClick={() => receive.mutate({ id: receiving.id, name: receiver }, { onSuccess: () => setReceiving(null) })}>Record receipt</Button>
          </DialogActions>
        </Dialog>
      )}
    </>
  )
}

function TransmittalDialog({ onClose }: { onClose: () => void }) {
  const fundName = useFundNames()
  const vouchers = useQuery({ queryKey: ['vouchers', 'APPROVED'], queryFn: () => api<Voucher[]>('/api/v1/ap/vouchers?status=APPROVED') })
  const [chosen, setChosen] = useState<string[]>([])
  const [toOffice, setToOffice] = useState('Cash Division')
  const [fromOffice, setFromOffice] = useState('Accounting Division')
  const [purpose, setPurpose] = useState('For payment')
  const [remarks, setRemarks] = useState('')
  const save = useAction(() => api<Transmittal>('/api/v1/ap/transmittals', {
    method: 'POST', body: { slipDate: today(), fromOffice, toOffice, purpose, remarks: remarks || null, items: chosen.map((dvId) => ({ dvId })) },
  }), [['transmittals']])
  const toggle = (id: string) => setChosen((c) => (c.includes(id) ? c.filter((x) => x !== id) : [...c, id]))
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>New transmittal slip</DialogTitle>
      <DialogContent>
        <ErrorAlert error={vouchers.error ?? save.error} />
        <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
          <TextField size="small" label="From" value={fromOffice} onChange={(e) => setFromOffice(e.target.value)} />
          <TextField size="small" label="To" value={toOffice} onChange={(e) => setToOffice(e.target.value)} />
          <TextField size="small" label="Purpose" value={purpose} onChange={(e) => setPurpose(e.target.value)} />
          <TextField size="small" label="Remarks" value={remarks} onChange={(e) => setRemarks(e.target.value)} />
        </Stack>
        <Typography variant="body2" color="text.secondary">The number of attachments of each voucher is counted from its supporting documents and its request for payment's.</Typography>
        <Table size="small" aria-label="Approved vouchers">
          <TableHead><TableRow><TableCell /><TableCell>DV</TableCell><TableCell>Fund</TableCell><TableCell>Payee</TableCell><TableCell align="right">Net</TableCell></TableRow></TableHead>
          <TableBody>{(vouchers.data ?? []).map((v) => (
            <TableRow key={v.id} hover onClick={() => toggle(v.id)}>
              <TableCell padding="checkbox"><Checkbox checked={chosen.includes(v.id)} slotProps={{ input: { 'aria-label': `Include ${v.dvNo ?? 'voucher'}` } }} /></TableCell>
              <TableCell>{v.dvNo}</TableCell><TableCell>{fundName(v.fundCode)}</TableCell><TableCell>{v.payeeName}</TableCell><TableCell align="right">{peso(v.netAmount)}</TableCell>
            </TableRow>
          ))}</TableBody>
        </Table>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!chosen.length || !toOffice.trim() || save.isPending} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Transmit {chosen.length} voucher(s)</Button>
      </DialogActions>
    </Dialog>
  )
}

/** TOR 13.8(4): replenishments of the period with the petty cash vouchers they reimbursed. */
function PettyCashProcessed() {
  const [from, setFrom] = useState(monthStart())
  const [to, setTo] = useState(today())
  const r = useQuery({ queryKey: ['pcf-processed', from, to], queryFn: () => api<PcfSchedule>(`/api/v1/cash/petty-cash/processed-schedule?from=${from}&to=${to}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>{dateField('Replenished from', from, setFrom)}{dateField('to', to, setTo)}</Stack>
      <ErrorAlert error={r.error} />
      {r.data && (
        <>
          {r.data.replenishments.map((g) => (
            <Stack key={g.dvId} sx={{ mb: 2 }}>
              <Typography variant="subtitle1">{g.fundName} · replenished by {dvLink(g.dvId, g.dvNo)} of {formatDate(g.dvDate)} ({readableCode(g.dvStatus)}{g.paidOn ? `, paid ${formatDate(g.paidOn)}` : ''})</Typography>
              <PcvTable rows={g.vouchers} total={g.total} label={`Petty cash vouchers replenished by ${g.dvNo ?? 'the voucher'}`} />
              <Typography variant="body2" color="text.secondary">By account: {g.byAccount.map((a) => `${a.accountCode} ${peso(a.amount)} (${a.vouchers})`).join(' · ')}</Typography>
            </Stack>
          ))}
          {r.data.pending.map((g) => (
            <Stack key={g.fundCode} sx={{ mb: 2 }}>
              <Typography variant="subtitle1">{g.fundName} · issued, not yet replenished</Typography>
              <PcvTable rows={g.vouchers} total={g.total} label={`Petty cash vouchers of ${g.fundName} not yet replenished`} />
            </Stack>
          ))}
          <Typography>Processed {peso(r.data.processed)} · awaiting replenishment {peso(r.data.awaiting)}</Typography>
        </>
      )}
    </>
  )
}

function PcvTable({ rows, total, label }: { rows: PcvRow[]; total: number; label: string }) {
  return (
    <Table size="small" aria-label={label}>
      <TableHead><TableRow><TableCell>PCV</TableCell><TableCell>Date</TableCell><TableCell>Payee</TableCell><TableCell>Purpose</TableCell><TableCell>Account</TableCell>
        <TableCell align="right">Documents</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
      <TableBody>{rows.map((v) => (
        <TableRow key={v.pcvId}><TableCell>{v.pcvNo}</TableCell><TableCell>{formatDate(v.pcvDate)}</TableCell><TableCell>{v.payee}</TableCell><TableCell>{v.purpose}</TableCell>
          <TableCell>{v.accountCode}</TableCell><TableCell align="right">{v.documents}</TableCell><TableCell align="right">{peso(v.amount)}</TableCell></TableRow>
      ))}</TableBody>
      <TableFooter><TableRow><TableCell colSpan={6}>Total</TableCell><TableCell align="right">{peso(total)}</TableCell></TableRow></TableFooter>
    </Table>
  )
}

/** TOR 13.3: unmatched invoice lines and deliveries not invoiced, counted by reason. */
function ExceptionsByReason() {
  const r = useQuery({ queryKey: ['match-exception-summary'], queryFn: () => api<ExceptionSummary>('/api/v1/ap/processing/match-exceptions/summary') })
  return (
    <>
      <ErrorAlert error={r.error} />
      {r.data && (
        <>
          <Typography sx={{ mb: 1 }}>{r.data.unmatchedInvoices} invoice(s) with exceptions; {r.data.receiptsNotInvoiced} accepted delivery line(s) not yet invoiced.
            {' '}<Link component={RouterLink} to="/payables?tab=exceptions">Open the exception report</Link></Typography>
          <Table size="small" aria-label="Unmatched data by reason">
            <TableHead><TableRow><TableCell>Reason</TableCell><TableCell align="right">Invoices</TableCell><TableCell align="right">Lines</TableCell></TableRow></TableHead>
            <TableBody>
              {r.data.byReason.map((x) => <TableRow key={x.code}><TableCell>{readableCode(x.code)}</TableCell><TableCell align="right">{x.invoices}</TableCell><TableCell align="right">{x.lines}</TableCell></TableRow>)}
              {r.data.byReason.length === 0 && <TableRow><TableCell colSpan={3}>Nothing unmatched.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}

/** TOR 13.6: the voucher's source of funds (BURS number, allotment class, funding source) and its budget lines; editable until approval. */
export function VoucherFunding({ voucherId }: { voucherId: string }) {
  const { can } = useSession()
  const f = useQuery({ queryKey: ['voucher-funding', voucherId], queryFn: () => api<{ obligationNo: string | null; allotmentClass: string | null; fundingSource: string | null; editable: boolean; lines: { lineNo: number; accountCode: string; accountName: string | null; amount: number; budgetYear: number | null; budgetOfficeName: string | null; budgetAccountCode: string | null; chargedAtReceipt: boolean }[] }>(`/api/v1/ap/vouchers/${voucherId}/funding`) })
  const [edit, setEdit] = useState<{ obligationNo: string; allotmentClass: string; fundingSource: string } | null>(null)
  const save = useAction(() => api(`/api/v1/ap/vouchers/${voucherId}/funding`, { method: 'PUT', body: { obligationNo: edit?.obligationNo || null, allotmentClass: edit?.allotmentClass || null, fundingSource: edit?.fundingSource } }),
    [['voucher-funding', voucherId]])
  const d = f.data
  return (
    <>
      <Typography variant="subtitle2" sx={{ mt: 2 }}>Source of funds</Typography>
      <ErrorAlert error={f.error ?? save.error} />
      {d && !edit && (
        <Typography variant="body2" aria-label="Source of funds">
          BURS {d.obligationNo ?? 'not recorded'} · {d.allotmentClass ?? 'allotment class not stated'} · {d.fundingSource ?? 'funding source not stated'}
          {d.lines.map((l) => <span key={l.lineNo}> · line {l.lineNo}: {l.budgetAccountCode ? `${l.budgetYear} ${l.budgetOfficeName ?? ''} budget` : l.chargedAtReceipt ? 'charged when the goods were accepted' : 'not budget-charged'}</span>)}
          {d.editable && can('ap:dv:create') && <Button size="small" onClick={() => setEdit({ obligationNo: d.obligationNo ?? '', allotmentClass: d.allotmentClass ?? '', fundingSource: d.fundingSource ?? '' })}>Edit</Button>}
        </Typography>
      )}
      {edit && (
        <Stack direction="row" sx={{ gap: 1, flexWrap: 'wrap', alignItems: 'center' }}>
          <TextField size="small" label="BURS number" value={edit.obligationNo} onChange={(e) => setEdit({ ...edit, obligationNo: e.target.value })} />
          <PickField size="small" label="Allotment class" value={edit.allotmentClass} onChange={(e) => setEdit({ ...edit, allotmentClass: e.target.value })} sx={{ minWidth: 200 }}>
            <MenuItem value="">Not stated</MenuItem><MenuItem value="PS">Personnel services</MenuItem><MenuItem value="MOOE">Maintenance and other operating expenses</MenuItem>
            <MenuItem value="CO">Capital outlay</MenuItem><MenuItem value="FINEX">Financial expenses</MenuItem>
          </PickField>
          <TextField size="small" label="Funding source" value={edit.fundingSource} onChange={(e) => setEdit({ ...edit, fundingSource: e.target.value })} required sx={{ minWidth: 260 }} />
          <Button size="small" variant="contained" disabled={!edit.fundingSource.trim() || save.isPending} onClick={() => save.mutate(undefined, { onSuccess: () => setEdit(null) })}>Save</Button>
          <Button size="small" onClick={() => setEdit(null)}>Cancel</Button>
        </Stack>
      )}
    </>
  )
}
