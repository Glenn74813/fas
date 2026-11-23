import {
  Alert,
  Autocomplete,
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
  Table,
  TableBody,
  TableCell,
  TableFooter,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'
import { useQueries, useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { AccountNode, JournalSummary, JournalView, Ref, UnitNode } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, formatDateTime, readableCode, today, useAction } from '../app/components'
import { ACCOUNTS, AccountField } from '../app/AccountField'
import { useSession } from '../app/session'
import { foreignAmount, rateText, type Currency } from './ForeignCurrencyPage'
import { DocumentHistory } from '../app/DocumentHistory'
import { SupportingDocuments } from '../app/SupportingDocuments'
import { JournalTag } from './JournalTag'
import { type Page, Pager, SortCell, pageQuery, usePaging } from '../app/paging'
import { PrintButton } from '../app/PrintDocument'
import { formatAmount } from './TasksPage'

const STATUSES = ['DRAFT', 'PENDING_APPROVAL', 'POSTED', 'REVERSED', 'REJECTED', 'CANCELLED']
const STATUS_COLOR: Record<string, 'default' | 'info' | 'success' | 'warning' | 'error'> = {
  DRAFT: 'default', PENDING_APPROVAL: 'info', POSTED: 'success', REVERSED: 'warning', REJECTED: 'error', CANCELLED: 'default',
}

export const peso = (n: number) => formatAmount(n, 'PHP')

/** The modules that post journals, by the names on the menu (a journal's source module). */
export const MODULE_NAMES: Record<string, string> = {
  accounting: 'Accounting',
  imports: 'Imports',
  cashmanagement: 'Cash management',
  checkmanagement: 'Checks',
  accountspayable: 'Accounts payable',
  accountsreceivable: 'Accounts receivable',
  revenueallocation: 'Revenue allocation',
  billing: 'Billing',
  inventory: 'Inventory',
  fixedassets: 'Property (PPE)',
  procurement: 'Procurement',
  integration: 'Integrations',
}

export const moduleName = (module: string | null | undefined) => (module ? MODULE_NAMES[module] ?? readableCode(module) : '—')
export const journalTypeName = (type: string) => readableCode(type)

interface LineDraft {
  accountCode: string
  fundCode: string
  orgUnitId: string
  description: string
  debit: string
  credit: string
  subledgerType: string
  subledgerRef: string
  /** '' for pesos; otherwise debit/credit are typed in this currency. */
  currency: string
}

const blankLine = (fundCode = '', orgUnitId = '', currency = ''): LineDraft => ({
  accountCode: '', fundCode, orgUnitId, description: '', debit: '', credit: '', subledgerType: '', subledgerRef: '', currency,
})

/**
 * The peso amount of a foreign amount at a rate, to the centavo (half up), as the server books it; '' if not a number.
 * Computed in integers of the rate's decimals so that e.g. 1,000.00 at 56.10 is exactly 56,100.00.
 */
export function pesoEquivalent(amount: string, rate: number): string {
  const a = /^\s*(\d+)(?:\.(\d+))?\s*$/.exec(amount)
  if (!a || !(rate > 0)) return ''
  const [ri, rf = ''] = rate.toFixed(8).split('.')
  const units = BigInt(a[1]! + (a[2] ?? '')) * BigInt(ri! + rf)
  const scale = (a[2] ?? '').length + rf.length // decimals in units
  const factor = 10n ** BigInt(scale - 2)
  const cents = scale >= 2 ? (units + factor / 2n) / factor : units * 10n ** BigInt(2 - scale)
  return `${cents / 100n}.${String(cents % 100n).padStart(2, '0')}`
}

/**
 * Totals of the lines being typed, in centavos so the on-screen check is exact. The server's check is the one that
 * counts; this only tells the preparer early.
 */
export function draftTotals(lines: Pick<LineDraft, 'debit' | 'credit'>[]): { debit: number; credit: number; balanced: boolean } {
  const cents = (v: string) => {
    const m = /^\s*(\d+)(?:\.(\d{0,2}))?\s*$/.exec(v)
    return m ? Number(m[1]) * 100 + Number((m[2] ?? '').padEnd(2, '0')) : 0
  }
  const d = lines.reduce((s, l) => s + cents(l.debit), 0)
  const c = lines.reduce((s, l) => s + cents(l.credit), 0)
  return { debit: d / 100, credit: c / 100, balanced: d === c && d > 0 }
}

export function JournalsPage() {
  const { can } = useSession()
  const [params, setParams] = useSearchParams()
  const [filter, setFilter] = useState({ status: '', from: '', to: '', text: '', account: '' })
  const [editing, setEditing] = useState<JournalView | 'new' | null>(null)
  const { paging, setPaging, sortBy, reset } = usePaging('postingDate')
  const query = new URLSearchParams(Object.entries(filter).filter(([, v]) => v)).toString()
  const list = useQuery({ queryKey: ['journals', query, paging], queryFn: () => api<Page<JournalSummary>>(`/api/v1/accounting/journals/page?${query}&${pageQuery(paging)}`) })
  const openId = params.get('id')
  const set = (k: keyof typeof filter) => (e: { target: { value: string } }) => { setFilter({ ...filter, [k]: e.target.value }); reset() }
  return (
    <>
      <PageHeader title="Journal entries"
        subtitle="Manual journals are approved by someone other than the preparer and numbered when posted. Posted journals are never edited: reverse them, then copy to re-enter."
        actions={can('acct:journal:create') && <Button variant="contained" onClick={() => setEditing('new')}>New journal</Button>} />
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <TextField select label="Status" value={filter.status} onChange={set('status')} sx={{ minWidth: 180 }}>
          <MenuItem value="">Any</MenuItem>
          {STATUSES.map((s) => <MenuItem key={s} value={s}>{readableCode(s)}</MenuItem>)}
        </TextField>
        <TextField type="date" label="From" value={filter.from} onChange={set('from')} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="To" value={filter.to} onChange={set('to')} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField label="Number, description or reference" value={filter.text} onChange={set('text')} sx={{ flex: 1, minWidth: 200 }} />
        <AccountField label="Account" value={filter.account} onChange={(code) => { setFilter({ ...filter, account: code }); reset() }} rule={ACCOUNTS.entry} size="medium" width={280} />
      </Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Journals">
        <TableHead>
          <TableRow>
            <SortCell label="Number" sortKey="journalNo" paging={paging} onSort={sortBy} /><SortCell label="Date" sortKey="postingDate" paging={paging} onSort={sortBy} />
            <SortCell label="Type" sortKey="type" paging={paging} onSort={sortBy} /><TableCell>Source</TableCell><TableCell>Description</TableCell>
            <SortCell label="Amount" sortKey="amount" paging={paging} onSort={sortBy} align="right" /><SortCell label="Status" sortKey="status" paging={paging} onSort={sortBy} />
          </TableRow>
        </TableHead>
        <TableBody>
          {(list.data?.items ?? []).map((j) => (
            <TableRow key={j.id} hover sx={{ cursor: 'pointer' }} onClick={() => setParams({ id: j.id })}>
              <TableCell sx={{ fontFamily: 'monospace', whiteSpace: 'nowrap' }}>{j.journalNo ?? '(unposted)'}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(j.postingDate)}</TableCell>
              <TableCell>{journalTypeName(j.type)}</TableCell>
              <TableCell>{moduleName(j.sourceModule)}</TableCell>
              <TableCell>{j.description}</TableCell>
              <TableCell align="right">{peso(j.totalDebit)}</TableCell>
              <TableCell><Chip size="small" color={STATUS_COLOR[j.status] ?? 'default'} label={readableCode(j.status)} /></TableCell>
            </TableRow>
          ))}
          {list.data?.items.length === 0 && <TableRow><TableCell colSpan={7}>No journals match.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Pager page={list.data} paging={paging} onChange={setPaging} />
      {openId && <JournalDialog id={openId} onClose={() => setParams({})} onEdit={(j) => { setParams({}); setEditing(j) }}
        onCopied={(j) => setParams({ id: j.id })} />}
      {editing && <JournalEditor journal={editing === 'new' ? null : editing} onClose={() => setEditing(null)}
        onSaved={(j) => { setEditing(null); setParams({ id: j.id }) }} />}
    </>
  )
}

function JournalDialog({ id, onClose, onEdit, onCopied }: {
  id: string; onClose: () => void; onEdit: (j: JournalView) => void; onCopied: (j: JournalView) => void
}) {
  const { can } = useSession()
  const journal = useQuery({ queryKey: ['journal', id], queryFn: () => api<JournalView>(`/api/v1/accounting/journals/${id}`) })
  const [asking, setAsking] = useState<'cancel' | 'reverse' | null>(null)
  const [reversalDate, setReversalDate] = useState(today())
  const keys = [['journal', id], ['journals'], ['my-submissions']]
  const submit = useAction(() => api(`/api/v1/accounting/journals/${id}/submit`, { method: 'POST' }), keys)
  const copy = useAction(() => api<JournalView>(`/api/v1/accounting/journals/${id}/copy`, { method: 'POST' }), keys)
  const cancel = useAction((reason: string) => api(`/api/v1/accounting/journals/${id}/cancel`, { method: 'POST', body: { reason } }), keys)
  const reverse = useAction((reason: string) => api<JournalView>(`/api/v1/accounting/journals/${id}/reversals`, {
    method: 'POST', body: { reason, reversalDate },
  }), keys)
  const j = journal.data
  const mine = !!j && j.preparedByMe
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>
        {j ? (j.journalNo ?? 'Unposted journal') : 'Journal'}{' '}
        {j && <Chip size="small" color={STATUS_COLOR[j.status] ?? 'default'} label={readableCode(j.status)} />}
      </DialogTitle>
      <DialogContent>
        <ErrorAlert error={journal.error ?? submit.error ?? copy.error} />
        {j && (
          <>
            <Stack direction="row" sx={{ gap: 4, mb: 2, flexWrap: 'wrap' }}>
              <Field label="Posting date" value={formatDate(j.postingDate)} />
              <Field label="Document date" value={formatDate(j.documentDate)} />
              <Field label="Period" value={j.periodName ?? (j.adjustment ? 'adjustment period' : '—')} />
              <Field label="Type / source" value={`${journalTypeName(j.type)} · ${moduleName(j.sourceModule)}${j.sourceRef ? ` · ${j.sourceRef}` : ''}`} />
              <Field label="Prepared" value={`${j.preparedBy ?? 'system'} · ${formatDateTime(j.preparedAt)}`} />
              {j.approvedBy && <Field label="Approved" value={`${j.approvedBy}${j.postedAt ? ` · ${formatDateTime(j.postedAt)}` : ''}`} />}
              {!j.approvedBy && j.postedAt && <Field label="Posted" value={formatDateTime(j.postedAt)} />}
              {j.autoReverseOn && <Field label="Auto-reverses on" value={formatDate(j.autoReverseOn)} />}
              {j.reversalOfNo && <Field label="Reverses" value={j.reversalOfNo} />}
              {j.reversedByNo && <Field label="Reversed by" value={j.reversedByNo} />}
            </Stack>
            <Typography sx={{ mb: 1 }}>{j.description}</Typography>
            {j.decisionReason && <Alert severity="warning" sx={{ mb: 2 }}>{j.decisionReason}</Alert>}
            {j.problems.length > 0 && (
              <Alert severity="error" sx={{ mb: 2 }}>
                Not ready to submit:
                <ul style={{ margin: '4px 0 0', paddingLeft: 20 }}>{j.problems.map((p, i) => <li key={i}>{p.message}</li>)}</ul>
              </Alert>
            )}
            <Table size="small" aria-label="Journal lines">
              <TableHead><TableRow><TableCell>#</TableCell><TableCell>Account</TableCell><TableCell>Fund</TableCell><TableCell>Org unit</TableCell><TableCell>Particulars</TableCell><TableCell>Subledger</TableCell><TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell></TableRow></TableHead>
              <TableBody>
                {j.lines.map((l) => (
                  <TableRow key={l.lineNo}>
                    <TableCell>{l.lineNo}</TableCell>
                    <TableCell><span style={{ fontFamily: 'monospace' }}>{l.accountCode}</span> {l.accountName}</TableCell>
                    <TableCell>{l.fundCode}</TableCell><TableCell>{l.orgUnitCode}</TableCell>
                    <TableCell>
                      {l.description}
                      {l.currency && (l.foreignDebit || l.foreignCredit) ? (
                        <Typography variant="caption" color="text.secondary" component="div">
                          {foreignAmount(l.foreignDebit || l.foreignCredit || 0, l.currency)} at ₱{rateText(l.rate ?? 0)}
                        </Typography>
                      ) : l.currency ? (
                        <Typography variant="caption" color="text.secondary" component="div">Revaluation of {l.currency} at ₱{rateText(l.rate ?? 0)}</Typography>
                      ) : null}
                    </TableCell>
                    <TableCell>{l.subledgerRef ? `${l.subledgerType ?? ''} ${l.subledgerRef}` : ''}</TableCell>
                    <TableCell align="right">{l.debit ? peso(l.debit) : ''}</TableCell>
                    <TableCell align="right">{l.credit ? peso(l.credit) : ''}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
              <TableFooter>
                <TableRow><TableCell colSpan={6}>Totals</TableCell><TableCell align="right">{peso(j.totalDebit)}</TableCell><TableCell align="right">{peso(j.totalCredit)}</TableCell></TableRow>
              </TableFooter>
            </Table>
            {j.sources.length > 0 && (
              <Typography variant="body2" color="text.secondary" sx={{ mt: 2 }}>
                Source documents: {j.sources.map((s) => `${s.sourceType} ${s.sourceRef} (${s.event})`).join('; ')}
              </Typography>
            )}
            <JournalTag journal={j} />
            <SupportingDocuments ownerType="JOURNAL" ownerRef={j.id} />
            <DocumentHistory types={['ACCT_JOURNAL', 'ACCT_JOURNAL_REVERSAL']} refs={[j.id, j.journalNo]} />
          </>
        )}
      </DialogContent>
      <DialogActions>
        {j && j.status === 'DRAFT' && mine && <Button onClick={() => onEdit(j)}>Edit</Button>}
        {j && j.status === 'DRAFT' && mine && <Button variant="contained" disabled={submit.isPending || j.problems.length > 0} onClick={() => submit.mutate(undefined)}>Submit for approval</Button>}
        {j && (j.status === 'DRAFT' || j.status === 'PENDING_APPROVAL') && mine && <Button color="error" onClick={() => setAsking('cancel')}>Cancel journal</Button>}
        {j && j.status === 'POSTED' && j.type !== 'REVERSAL' && j.type !== 'SYSTEM' && can('acct:journal:reverse') && (
          <>
            <TextField type="date" size="small" label="Reversal date" value={reversalDate} onChange={(e) => setReversalDate(e.target.value)}
              slotProps={{ inputLabel: { shrink: true } }} />
            <Button onClick={() => setAsking('reverse')}>Reverse…</Button>
          </>
        )}
        {j && can('acct:journal:create') && <Button onClick={() => copy.mutate(undefined, { onSuccess: onCopied })}>Copy</Button>}
        {j && j.status !== 'DRAFT' && <PrintButton type="JOURNAL_ENTRY_VOUCHER" docRef={j.id} label="Print JEV" title={`Journal Entry Voucher ${j.journalNo ?? ''}`} />}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {asking === 'cancel' && (
        <ReasonDialog open title="Cancel journal" confirmLabel="Cancel journal" danger busy={cancel.isPending} error={cancel.error}
          onConfirm={(r) => cancel.mutate(r, { onSuccess: () => setAsking(null) })} onClose={() => setAsking(null)} />
      )}
      {asking === 'reverse' && (
        <ReasonDialog open title={`Reverse ${j?.journalNo}`} confirmLabel="Submit reversal" busy={reverse.isPending} error={reverse.error}
          description={`A reversal dated ${reversalDate}, with debits and credits swapped, goes for approval.`}
          onConfirm={(r) => reverse.mutate(r, { onSuccess: () => setAsking(null) })} onClose={() => setAsking(null)} />
      )}
    </Dialog>
  )
}

function Field({ label, value }: { label: string; value: string }) {
  return (
    <Stack>
      <Typography variant="caption" color="text.secondary">{label}</Typography>
      <Typography variant="body2">{value}</Typography>
    </Stack>
  )
}

function JournalEditor({ journal, onClose, onSaved }: { journal: JournalView | null; onClose: () => void; onSaved: (j: JournalView) => void }) {
  const [header, setHeader] = useState({
    postingDate: journal?.postingDate ?? today(),
    documentDate: journal?.documentDate ?? today(),
    description: journal?.description ?? '',
    adjustment: journal?.adjustment ?? false,
    autoReverseOn: journal?.autoReverseOn ?? '',
  })
  const [lines, setLines] = useState<LineDraft[]>(journal
    ? journal.lines.map((l) => ({
      accountCode: l.accountCode, fundCode: l.fundCode, orgUnitId: l.orgUnitId ?? '', description: l.description ?? '',
      debit: l.currency ? (l.foreignDebit ? String(l.foreignDebit) : '') : l.debit ? String(l.debit) : '',
      credit: l.currency ? (l.foreignCredit ? String(l.foreignCredit) : '') : l.credit ? String(l.credit) : '',
      subledgerType: l.subledgerType ?? '', subledgerRef: l.subledgerRef ?? '', currency: l.currency ?? '',
    }))
    : [blankLine(), blankLine()])
  const accounts = useQuery({ queryKey: ['accounts', header.postingDate], queryFn: () => api<AccountNode[]>(`/api/v1/accounting/accounts?asOf=${header.postingDate}`) })
  const units = useQuery({ queryKey: ['org-units', header.postingDate], queryFn: () => api<UnitNode[]>(`/api/v1/org/units?asOf=${header.postingDate}`) })
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const postable = (accounts.data ?? []).filter((a) => a.postable && a.active)
  const { can } = useSession()
  const currencies = useQuery({ queryKey: ['fx-currencies'], enabled: can('acct:fx:read'), queryFn: () => api<Currency[]>('/api/v1/accounting/fx/currencies') })
  const foreign = (currencies.data ?? []).filter((c) => c.code !== 'PHP' && c.active)
  const used = [...new Set(lines.map((l) => l.currency).filter(Boolean))]
  const rateQueries = useQueries({
    queries: used.map((c) => ({
      queryKey: ['fx-effective', c, header.postingDate], retry: false,
      queryFn: () => api<{ rate: number; rateDate: string }>(`/api/v1/accounting/fx/rates/effective?currency=${c}&date=${header.postingDate}`),
    })),
  })
  const rateOf = (c: string) => rateQueries[used.indexOf(c)]?.data
  const inPesos = lines.map((l) => {
    if (!l.currency) return l
    const r = rateOf(l.currency)
    return { debit: r && l.debit ? pesoEquivalent(l.debit, r.rate) : '', credit: r && l.credit ? pesoEquivalent(l.credit, r.rate) : '' }
  })
  const totals = draftTotals(inPesos)
  const save = useAction(() => {
    const body = {
      ...header,
      autoReverseOn: header.autoReverseOn || null,
      lines: lines.filter((l) => l.accountCode || l.debit || l.credit).map((l) => ({
        accountCode: l.accountCode, fundCode: l.fundCode, orgUnitId: l.orgUnitId || null, description: l.description || null,
        subledgerType: l.subledgerType || null, subledgerRef: l.subledgerRef || null,
        ...(l.currency
          ? { currency: l.currency, foreignDebit: l.debit || null, foreignCredit: l.credit || null }
          : { debit: l.debit || null, credit: l.credit || null }),
      })),
    }
    return journal
      ? api<JournalView>(`/api/v1/accounting/journals/${journal.id}`, { method: 'PUT', body })
      : api<JournalView>('/api/v1/accounting/journals', { method: 'POST', body })
  }, [['journals']])
  const setLine = (i: number, patch: Partial<LineDraft>) => setLines(lines.map((l, j) => (j === i ? { ...l, ...patch } : l)))
  const setH = (k: 'postingDate' | 'documentDate' | 'description' | 'autoReverseOn') => (e: { target: { value: string } }) => setHeader({ ...header, [k]: e.target.value })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xl">
      <DialogTitle>{journal ? 'Edit draft journal' : 'New journal'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack direction="row" sx={{ gap: 2, mt: 1, mb: 2, flexWrap: 'wrap' }}>
          <TextField type="date" label="Posting date" value={header.postingDate} onChange={setH('postingDate')} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="date" label="Document date" value={header.documentDate} onChange={setH('documentDate')} slotProps={{ inputLabel: { shrink: true } }} />
          <FormControlLabel control={<Checkbox checked={header.adjustment} onChange={(_, c) => setHeader({ ...header, adjustment: c })} />} label="Adjustment period" />
          <TextField type="date" label="Auto-reverse on (accruals)" value={header.autoReverseOn} onChange={setH('autoReverseOn')} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Description" value={header.description} onChange={setH('description')} required sx={{ flex: 1, minWidth: 300 }}
            slotProps={{ htmlInput: { maxLength: 2000 } }} />
        </Stack>
        <Table size="small" aria-label="Lines" sx={{ '& td, & th': { px: 0.75 } }}>
          <TableHead><TableRow><TableCell>#</TableCell><TableCell sx={{ minWidth: 190 }}>Account</TableCell><TableCell>Fund</TableCell><TableCell sx={{ minWidth: 140 }}>Org unit</TableCell><TableCell>Particulars</TableCell><TableCell>Subledger ref</TableCell>{foreign.length > 0 && <TableCell>Currency</TableCell>}<TableCell>Debit</TableCell><TableCell>Credit</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {lines.map((l, i) => {
              const account = postable.find((a) => a.code === l.accountCode) ?? null
              const rate = l.currency ? rateOf(l.currency) : undefined
              const ratePending = l.currency ? rateQueries[used.indexOf(l.currency)]?.isLoading : false
              const php = inPesos[i]!
              const hint = !l.currency || !(l.debit || l.credit) ? null
                : rate ? `= ${peso(Number(php.debit || php.credit))} at ₱${rateText(rate.rate)} (${formatDate(rate.rateDate)})`
                  : ratePending ? '' : `No approved ${l.currency} rate on or before ${formatDate(header.postingDate)}`
              return (
                <TableRow key={i}>
                  <TableCell>{i + 1}</TableCell>
                  <TableCell>
                    <Autocomplete size="small" options={postable} value={account} sx={{ minWidth: 200 }}
                      getOptionLabel={(a) => `${a.code} ${a.name}`} isOptionEqualToValue={(a, b) => a.code === b.code}
                      onChange={(_, a) => setLine(i, { accountCode: a?.code ?? '', subledgerType: a?.subledgerType ?? '' })}
                      renderInput={(p) => <TextField {...p} label="Code or title" />} />
                  </TableCell>
                  <TableCell>
                    <TextField select size="small" value={l.fundCode} onChange={(e) => setLine(i, { fundCode: e.target.value })} sx={{ minWidth: 110 }} aria-label="Fund">
                      {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
                    </TextField>
                  </TableCell>
                  <TableCell>
                    <TextField select size="small" value={l.orgUnitId} onChange={(e) => setLine(i, { orgUnitId: e.target.value })} fullWidth aria-label="Org unit">
                      {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
                    </TextField>
                  </TableCell>
                  <TableCell><TextField size="small" value={l.description} onChange={(e) => setLine(i, { description: e.target.value })} aria-label="Particulars" sx={{ minWidth: 170 }} /></TableCell>
                  <TableCell>
                    <TextField size="small" value={l.subledgerRef} onChange={(e) => setLine(i, { subledgerRef: e.target.value })} aria-label="Subledger reference" sx={{ minWidth: 150 }}
                      required={account?.controlAccount} placeholder={account?.controlAccount ? account.subledgerType ?? '' : ''} />
                  </TableCell>
                  {foreign.length > 0 && (
                    <TableCell>
                      <TextField select size="small" value={l.currency || 'PHP'} onChange={(e) => setLine(i, { currency: e.target.value === 'PHP' ? '' : e.target.value })} sx={{ minWidth: 90 }}
                        slotProps={{ select: { SelectDisplayProps: { 'aria-label': `Currency of line ${i + 1}` } as object } }}>
                        <MenuItem value="PHP">PHP</MenuItem>
                        {foreign.map((c) => <MenuItem key={c.code} value={c.code}>{c.code}</MenuItem>)}
                      </TextField>
                    </TableCell>
                  )}
                  <TableCell><TextField size="small" value={l.debit} onChange={(e) => setLine(i, { debit: e.target.value, credit: e.target.value ? '' : l.credit })} slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': l.currency ? `Debit in ${l.currency}` : 'Debit' } }}
                    helperText={l.debit ? hint : undefined} error={!!hint && hint.startsWith('No ')} /></TableCell>
                  <TableCell><TextField size="small" value={l.credit} onChange={(e) => setLine(i, { credit: e.target.value, debit: e.target.value ? '' : l.debit })} slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': l.currency ? `Credit in ${l.currency}` : 'Credit' } }}
                    helperText={l.credit ? hint : undefined} error={!!hint && hint.startsWith('No ')} /></TableCell>
                  <TableCell><IconButton aria-label={`Remove line ${i + 1}`} size="small" onClick={() => setLines(lines.filter((_, j) => j !== i))}>×</IconButton></TableCell>
                </TableRow>
              )
            })}
          </TableBody>
          <TableFooter>
            <TableRow>
              <TableCell colSpan={foreign.length > 0 ? 7 : 6}>
                <Button size="small" onClick={() => setLines([...lines, blankLine(lines.at(-1)?.fundCode, lines.at(-1)?.orgUnitId)])}>Add line</Button>
                {totals.balanced ? <Chip size="small" color="success" label="Balanced" sx={{ ml: 2 }} /> : <Chip size="small" color="warning" label="Not balanced" sx={{ ml: 2 }} />}
              </TableCell>
              <TableCell>{peso(totals.debit)}</TableCell><TableCell>{peso(totals.credit)}</TableCell>
              <TableCell />
            </TableRow>
          </TableFooter>
        </Table>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !header.description.trim()} onClick={() => save.mutate(undefined, { onSuccess: onSaved })}>Save draft</Button>
      </DialogActions>
    </Dialog>
  )
}
