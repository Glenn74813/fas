import {
  Alert,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  MenuItem,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { PostingRule, Ref } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, readableCode, today, useAction } from '../app/components'
import { ACCOUNTS, AccountField, useAccountNames } from '../app/AccountField'
import { useFundNames } from '../app/names'
import { useSession } from '../app/session'
import { PickField } from '../app/PickField'

/** Readable names of the events the modules post (the event type of a rule). */
export const EVENT_NAMES: Record<string, string> = {
  COLLECTION: 'Collection',
  FUND_TRANSFER: 'Fund transfer',
  CASH_DISBURSEMENT: 'Payment in cash',
  CHECK: 'Check',
  CASH_ADVANCE: 'Cash advance',
  AP_VOUCHER: 'Disbursement voucher',
  AP_MATCH: 'Matched supplier invoice',
  IAR: 'Inspection and acceptance',
  INVENTORY: 'Inventory',
  FA: 'Property (PPE)',
  SALES: 'Sales',
  REMITTANCE: 'Remittance',
  AR_PENALTY: 'Penalty on an agent',
  AR_FEE: 'Fee charged to an agent',
  AR_WRITE_OFF: 'AR write-off',
  BILLING: 'Billing',
  FX_REVALUATION: 'Foreign currency revaluation',
  FX_REALIZED: 'Realized foreign exchange',
}

/**
 * Event types and account roles the modules post with (grep of the services' rule lookups). PCSO's rules map each to
 * an account; the subtype, where the module gives one, narrows the rule (e.g. to one nature of collection).
 */
export const KNOWN_KEYS: { event: string; role: string; roleName: string; meaning: string; subtype?: string }[] = [
  { event: 'COLLECTION', role: 'UNDEPOSITED', roleName: 'Undeposited collections', meaning: 'Debit when a receipt is issued; credit when it is deposited' },
  { event: 'COLLECTION', role: 'REVENUE', roleName: 'Revenue', meaning: 'Credit per nature of collection', subtype: 'nature of collection' },
  { event: 'FUND_TRANSFER', role: 'TRANSFER_OUT', roleName: 'Transfer out', meaning: 'Debit in the sending fund when money moves between funds' },
  { event: 'FUND_TRANSFER', role: 'TRANSFER_IN', roleName: 'Transfer in', meaning: 'Credit in the receiving fund when money moves between funds' },
  { event: 'CASH_DISBURSEMENT', role: 'CASH', roleName: 'Cash on hand', meaning: 'Credit when a voucher is paid in cash by the disbursing officer' },
  { event: 'CHECK', role: 'STALE', roleName: 'Stale checks', meaning: 'Credit when a released check is declared stale' },
  { event: 'CASH_ADVANCE', role: 'RECEIVABLE', roleName: 'Advances to officers and employees', meaning: 'Debit when a cash advance is paid; credit when it is liquidated' },
  { event: 'CASH_ADVANCE', role: 'REFUND', roleName: 'Cash refunded', meaning: 'Debit for cash refunded on liquidation' },
  { event: 'AP_VOUCHER', role: 'PAYABLE', roleName: 'Accounts payable', meaning: 'Credit when a voucher is approved (unless the supplier has its own account)' },
  { event: 'AP_VOUCHER', role: 'WITHHOLDING', roleName: 'Taxes withheld', meaning: 'Credit per tax withheld on a voucher', subtype: 'tax code' },
  { event: 'AP_VOUCHER', role: 'PENALTY', roleName: 'Late-delivery penalty', meaning: 'Credit for a penalty withheld from a supplier' },
  { event: 'AP_MATCH', role: 'CLEARING', roleName: 'Payables clearing', meaning: 'Credit when a matched supplier invoice is approved' },
  { event: 'AP_MATCH', role: 'PRICE_VARIANCE', roleName: 'Price variance', meaning: 'Difference between the invoice and the accepted price' },
  { event: 'AP_MATCH', role: 'DISCOUNT', roleName: 'Purchase discount', meaning: 'Credit for a discount on the invoice' },
  { event: 'IAR', role: 'SUSPENSE', roleName: 'Goods received, not invoiced', meaning: 'Credit when deliveries are accepted; cleared by the matched invoice' },
  { event: 'INVENTORY', role: 'STOCK', roleName: 'Inventory', meaning: 'Debit on receipt, credit on issue', subtype: 'item category' },
  { event: 'INVENTORY', role: 'EXPENSE', roleName: 'Expense on issue', meaning: 'Debit when supplies are issued', subtype: 'item category' },
  { event: 'INVENTORY', role: 'ADJUSTMENT_GAIN', roleName: 'Stock adjustment gain', meaning: 'Credit for a count or adjustment surplus', subtype: 'item category' },
  { event: 'INVENTORY', role: 'ADJUSTMENT_LOSS', roleName: 'Stock adjustment loss', meaning: 'Debit for a count or adjustment shortage', subtype: 'item category' },
  { event: 'FA', role: 'ASSET', roleName: 'Property, plant and equipment', meaning: 'Debit on registration; credit on disposal', subtype: 'asset class' },
  { event: 'FA', role: 'ACCUMULATED_DEPRECIATION', roleName: 'Accumulated depreciation', meaning: 'Credit per depreciation run', subtype: 'asset class' },
  { event: 'FA', role: 'DEPRECIATION_EXPENSE', roleName: 'Depreciation expense', meaning: 'Debit per depreciation run', subtype: 'asset class' },
  { event: 'FA', role: 'ACCUMULATED_IMPAIRMENT', roleName: 'Accumulated impairment', meaning: 'Credit when an impairment is recognized', subtype: 'asset class' },
  { event: 'FA', role: 'IMPAIRMENT_LOSS', roleName: 'Impairment loss', meaning: 'Debit when an impairment is recognized', subtype: 'asset class' },
  { event: 'FA', role: 'IMPROVEMENT_SOURCE', roleName: 'Source of an improvement', meaning: 'Credit for a capitalized improvement', subtype: 'asset class' },
  { event: 'FA', role: 'SEMI_EXPENSE', roleName: 'Semi-expendable property expense', meaning: 'Debit when semi-expendable property is issued', subtype: 'asset class' },
  { event: 'FA', role: 'DISPOSAL_PROCEEDS', roleName: 'Disposal proceeds', meaning: 'Debit for proceeds of a disposal', subtype: 'asset class' },
  { event: 'FA', role: 'DISPOSAL_GAIN', roleName: 'Gain on disposal', meaning: 'Credit for a gain on disposal', subtype: 'asset class' },
  { event: 'FA', role: 'DISPOSAL_LOSS', roleName: 'Loss on disposal', meaning: 'Debit for a loss on disposal', subtype: 'asset class' },
  { event: 'SALES', role: 'RECEIVABLE', roleName: 'Receivable from agents', meaning: 'Debit for sales; credit for remittances, write-offs', subtype: 'revenue category' },
  { event: 'SALES', role: 'DEDUCTION', roleName: 'Deductions from sales', meaning: 'Debit for deductions from gross sales', subtype: 'revenue category' },
  { event: 'SALES', role: 'REVENUE', roleName: 'Revenue', meaning: 'Credit for each fund\'s share of sales', subtype: 'revenue category' },
  { event: 'SALES', role: 'ADVANCE', roleName: 'Advance sales', meaning: 'Credit for sales of future draws; moved to revenue on the draw', subtype: 'revenue category' },
  { event: 'REMITTANCE', role: 'UNTRANSFERRED', roleName: 'Untransferred collections', meaning: 'Debit when a remittance is applied; credit when transferred' },
  { event: 'REMITTANCE', role: 'AGENT_CREDIT', roleName: 'Excess remittance (agent credit)', meaning: 'Credit for a remittance above what is due' },
  { event: 'AR_PENALTY', role: 'INCOME', roleName: 'Penalty income', meaning: 'Credit for penalties assessed on agents', subtype: 'penalty rule' },
  { event: 'AR_FEE', role: 'INCOME', roleName: 'Fee income', meaning: 'Credit for fees charged to agents', subtype: 'fee rule' },
  { event: 'AR_WRITE_OFF', role: 'EXPENSE', roleName: 'Write-off expense', meaning: 'Debit when a receivable is written off', subtype: 'revenue category' },
  { event: 'AR_WRITE_OFF', role: 'ALLOWANCE', roleName: 'Allowance for impairment (write-off)', meaning: 'Debit when a receivable is written off against the allowance; credit when a recovery is reinstated (e.g. 10301262)', subtype: 'kind of debtor' },
  { event: 'AR_WRITE_OFF', role: 'RECOVERY_INCOME', roleName: 'Recovery of written-off accounts', meaning: 'Credit when an account written off directly is recovered (e.g. 40602010)', subtype: 'kind of debtor' },
  { event: 'AR_WRITE_OFF', role: 'COLLECTION', roleName: 'Cash from recoveries', meaning: 'Debit when a written-off account is collected (e.g. 10102020)', subtype: 'kind of debtor' },
  { event: 'BILLING', role: 'RECEIVABLE', roleName: 'Receivable from customers', meaning: 'Debit when a bill is finalized; credit when paid' },
  { event: 'BILLING', role: 'REVENUE', roleName: 'Revenue', meaning: 'Credit per revenue line of a bill', subtype: 'revenue code' },
  { event: 'BILLING', role: 'OUTPUT_TAX', roleName: 'Output tax', meaning: 'Credit per tax on a bill', subtype: 'tax code' },
  { event: 'BILLING', role: 'CASH', roleName: 'Cash received', meaning: 'Debit when a customer pays', subtype: 'payment method' },
  { event: 'BILLING', role: 'ADVANCES', roleName: 'Customer advances', meaning: 'Credit for a payment above what is billed' },
  { event: 'BILLING', role: 'CASH_FOREIGN', roleName: 'Foreign currency received', meaning: 'Debit when a customer pays in a foreign currency (e.g. 10103020)', subtype: 'currency' },
  { event: 'FX_REALIZED', role: 'GAIN', roleName: 'Realized foreign exchange gain', meaning: 'Credit when a foreign payable or receivable is settled at a better rate (e.g. 40501010)', subtype: 'currency' },
  { event: 'FX_REALIZED', role: 'LOSS', roleName: 'Realized foreign exchange loss', meaning: 'Debit when a foreign payable or receivable is settled at a worse rate (e.g. 50504010)', subtype: 'currency' },
  { event: 'FX_REVALUATION', role: 'UNREALIZED_GAIN', roleName: 'Unrealized foreign exchange gain', meaning: 'Credit for a revaluation gain', subtype: 'currency' },
  { event: 'FX_REVALUATION', role: 'UNREALIZED_LOSS', roleName: 'Unrealized foreign exchange loss', meaning: 'Debit for a revaluation loss', subtype: 'currency' },
]

export const eventName = (event: string) => EVENT_NAMES[event] ?? readableCode(event)
export const roleName = (event: string, role: string) => KNOWN_KEYS.find((k) => k.event === event && k.role === role)?.roleName ?? readableCode(role)

export function PostingRulesPage() {
  const { can } = useSession()
  const rules = useQuery({ queryKey: ['posting-rules'], queryFn: () => api<PostingRule[]>('/api/v1/accounting/posting-rules') })
  const [editing, setEditing] = useState<PostingRule | 'new' | null>(null)
  const [filter, setFilter] = useState('')
  const rows = (rules.data ?? []).filter((r) => !filter || r.eventType === filter)
  const accountNames = useAccountNames()
  const fundName = useFundNames()
  return (
    <>
      <PageHeader title="Posting rules"
        subtitle="Which account each kind of transaction debits or credits, by fund and subtype, from a date. A rule takes effect after someone else approves it; changing a rule means a new rule from a later date, so history is kept."
        actions={can('acct:rule:manage') && <Button variant="contained" onClick={() => setEditing('new')}>New rule</Button>} />
      <PickField label="Event" value={filter} onChange={(e) => setFilter(e.target.value)} sx={{ minWidth: 220, mb: 2 }}>
        <MenuItem value="">All events</MenuItem>
        {[...new Set((rules.data ?? []).map((r) => r.eventType))].map((e) => <MenuItem key={e} value={e}>{eventName(e)}</MenuItem>)}
      </PickField>
      <ErrorAlert error={rules.error} />
      <Table size="small" aria-label="Posting rules">
        <TableHead>
          <TableRow><TableCell>Event</TableCell><TableCell>Role</TableCell><TableCell>Fund</TableCell><TableCell>Subtype</TableCell><TableCell>Account</TableCell><TableCell>Effective</TableCell><TableCell>Status</TableCell><TableCell /></TableRow>
        </TableHead>
        <TableBody>
          {rows.map((r) => (
            <TableRow key={r.id}>
              <TableCell>{eventName(r.eventType)}</TableCell>
              <TableCell>{roleName(r.eventType, r.accountRole)}</TableCell>
              <TableCell>{r.fundCode ? fundName(r.fundCode) : 'any'}</TableCell>
              <TableCell>{r.subtype ?? 'any'}</TableCell>
              <TableCell><span style={{ fontFamily: 'monospace' }}>{r.accountCode}</span> {accountNames.get(r.accountCode) ?? ''}</TableCell>
              <TableCell>{formatDate(r.effectiveFrom)} – {r.effectiveTo ? formatDate(r.effectiveTo) : 'open'}</TableCell>
              <TableCell><Chip size="small" label={readableCode(r.status)} color={r.status === 'APPROVED' ? 'success' : 'default'} /></TableCell>
              <TableCell align="right">
                {can('acct:rule:manage') && r.status === 'APPROVED' && !r.effectiveTo && <Button size="small" onClick={() => setEditing(r)}>Change</Button>}
              </TableCell>
            </TableRow>
          ))}
          {rows.length === 0 && <TableRow><TableCell colSpan={8}>No rules yet. Until a rule exists, documents that need it are refused with a message naming the missing rule.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {editing && <RuleDialog rule={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
    </>
  )
}

function RuleDialog({ rule, onClose }: { rule: PostingRule | null; onClose: () => void }) {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const [form, setForm] = useState({
    eventType: rule?.eventType ?? '', accountRole: rule?.accountRole ?? '', fundCode: rule?.fundCode ?? '', subtype: rule?.subtype ?? '',
    accountCode: rule?.accountCode ?? '', description: rule?.description ?? '', effectiveFrom: today(), reason: '',
  })
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  const [other, setOther] = useState(false)
  const known = KNOWN_KEYS.find((k) => k.event === form.eventType && k.role === form.accountRole)
  const save = useAction(() => api('/api/v1/accounting/posting-rules', {
    method: 'POST', body: { ...form, fundCode: form.fundCode || null, subtype: form.subtype || null, description: form.description || null },
  }), [['posting-rules']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{rule ? 'Change posting rule' : 'New posting rule'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          {!rule && (
            <PickField label="Event and role" value={other ? 'other' : known ? `${known.event}/${known.role}` : ''} required
              onChange={(e) => {
                if (e.target.value === 'other') { setOther(true); setForm({ ...form, eventType: '', accountRole: '' }); return }
                const [ev = '', ro = ''] = e.target.value.split('/'); setOther(false); setForm({ ...form, eventType: ev, accountRole: ro })
              }}>
              {KNOWN_KEYS.map((k) => <MenuItem key={`${k.event}/${k.role}`} value={`${k.event}/${k.role}`}>{eventName(k.event)} · {k.roleName} — {k.meaning}</MenuItem>)}
              <MenuItem value="other">Other (a new module's event, typed in)</MenuItem>
            </PickField>
          )}
          {rule && <TextField label="Event and role" value={`${eventName(rule.eventType)} · ${roleName(rule.eventType, rule.accountRole)}`} disabled />}
          {other && (
            <Stack direction="row" sx={{ gap: 2 }}>
              <TextField label="Event type" value={form.eventType} onChange={set('eventType')} required sx={{ flex: 1 }} helperText="As the module's documentation names it" />
              <TextField label="Account role" value={form.accountRole} onChange={set('accountRole')} required sx={{ flex: 1 }} />
            </Stack>
          )}
          <Stack direction="row" sx={{ gap: 2 }}>
            <PickField label="Fund" value={form.fundCode} onChange={set('fundCode')} disabled={!!rule} sx={{ flex: 1 }}>
              <MenuItem value="">Any fund</MenuItem>
              {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
            </PickField>
            <TextField label={known?.subtype ? `Subtype (${known.subtype})` : 'Subtype'} value={form.subtype} onChange={set('subtype')}
              disabled={!!rule} sx={{ flex: 1 }} helperText="Empty = any" />
          </Stack>
          <AccountField label="Account" value={form.accountCode} onChange={(code) => setForm({ ...form, accountCode: code })} rule={ACCOUNTS.entry} size="medium" width="100%" required />
          <TextField label="Description" value={form.description} onChange={set('description')} />
          <TextField type="date" label="Effective from" value={form.effectiveFrom} onChange={set('effectiveFrom')} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Reason / authority" value={form.reason} onChange={set('reason')} required />
          {rule && <Alert severity="info">The current rule ends the day before the new one starts, once the new one is approved.</Alert>}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !form.reason.trim() || !form.accountCode.trim() || !form.eventType.trim() || !form.accountRole.trim()}
          onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}
