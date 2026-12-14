import { useOfficeUnits } from '../app/offices'
import {
  Alert,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  IconButton,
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
import { useSearchParams } from 'react-router'
import { api } from '../api/client'
import type {
  BudgetAmendment, BudgetAvailability, BudgetLedgerEntry, BudgetOverride, PoBudgetCheck, PrBudgetCheck, PurchaseOrder, PurchaseRequest, Ref, Ris, UnitNode,
  Voucher, VoucherPreview,
} from '../api/types'
import { ErrorAlert, PageHeader, formatDate, formatDateTime, useAction } from '../app/components'
import { ACCOUNTS, AccountField, useAccountNames } from '../app/AccountField'
import { useFundNames, useOfficeNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { AppTab, BudgetReportsTab, ProposalsTab } from './BudgetPlanning'
import { PickField } from '../app/PickField'
import { useReportBy } from '../app/ReportBy'

/** Share of the budget already used (all stages), for the utilization column. Null when there is no budget. */
export function utilization(a: Pick<BudgetAvailability, 'budget' | 'available'>): number | null {
  if (a.budget <= 0) return null
  return Math.round(((a.budget - a.available) / a.budget) * 1000) / 10
}

/** The budget ledger's document types, in words. */
const SOURCE_LABEL: Record<string, string> = {
  DISBURSEMENT_VOUCHER: 'Voucher', AP_DV: 'Voucher', PURCHASE_REQUEST: 'Purchase request', PURCHASE_ORDER: 'Purchase order', RIS: 'Requisition',
  IAR: 'Inspection and acceptance report', PURCHASE_RETURN: 'Purchase return', SUPPLIER_INVOICE: 'Supplier invoice', LIQUIDATION: 'Liquidation',
  IMPORT_JOB: 'Approved budget upload', BUDGET_PROPOSAL: 'Budget proposal', BUDGET_AMENDMENT: 'Budget amendment',
}

/** A document type in words; an unknown one is spelled out rather than shown as a code. */
export function sourceLabel(type: string): string {
  return SOURCE_LABEL[type] ?? (type.charAt(0) + type.slice(1).toLowerCase()).replace(/_/g, ' ')
}

const STAGE_LABEL: Record<string, string> = { PRE_COMMITMENT: 'pre-committed', COMMITMENT: 'committed', ACTUAL: 'actual', DISBURSED: 'disbursed' }
const ENTRY_LABEL: Record<string, string> = { ORIGINAL: 'original budget', AMENDMENT: 'amendment', MOVEMENT: 'movement' }
const OVERRIDE_STATUS: Record<string, string> = { PENDING_APPROVAL: 'awaiting approval', APPROVED: 'approved', REJECTED: 'disapproved', WITHDRAWN: 'withdrawn', USED: 'used' }

/** A budget stage in words; null is the available balance. */
export function stageLabel(stage: string | null): string {
  return stage ? STAGE_LABEL[stage] ?? stage.toLowerCase().replace(/_/g, ' ') : 'available'
}

/** The Manila calendar year of an instant (an override counts in the year it was requested). */
export function manilaYear(instant: string): number {
  return Number(formatDateTime(instant).slice(0, 4))
}

export function BudgetPage() {
  const [params, setParams] = useSearchParams()
  const tab = params.get('tab') ?? 'preparation'
  const [year, setYear] = useState(String(new Date().getFullYear()))
  return (
    <>
      <PageHeader title="Budget"
        subtitle="Approved budget per fund, org unit and account, and how much sits in each stage. Each peso is in one stage at a time, so nothing is counted twice." />
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center' }}>
        <TextField label="Fiscal year" value={year} onChange={(e) => setYear(e.target.value)} sx={{ width: 140 }} slotProps={{ htmlInput: { inputMode: 'numeric' } }} />
        <Tabs value={tab} onChange={(_, v) => setParams({ tab: v })}>
          <Tab value="preparation" label="Preparation" />
          <Tab value="utilization" label="Utilization" />
          <Tab value="amendments" label="Amendments" />
          <Tab value="overrides" label="Overrides" />
          <Tab value="reports" label="Reports" />
          <Tab value="app" label="APP vs actual" />
        </Tabs>
      </Stack>
      {tab === 'utilization' && <Utilization year={Number(year)} />}
      {tab === 'amendments' && <Amendments year={Number(year)} />}
      {tab === 'overrides' && <Overrides year={Number(year)} />}
      {tab === 'preparation' && <ProposalsTab year={Number(year)} />}
      {tab === 'reports' && <BudgetReportsTab year={Number(year)} />}
      {tab === 'app' && <AppTab year={Number(year)} />}
    </>
  )
}

function Utilization({ year }: { year: number }) {
  const accountNames = useAccountNames()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const [fund, setFund] = useState('')
  const by = useReportBy()
  const lines = useQuery({ queryKey: ['budget', year, fund, by.unitId], enabled: year > 1999,
    queryFn: () => api<BudgetAvailability[]>(`/api/v1/budget/utilization?year=${year}${fund ? `&fund=${fund}` : ''}${by.param}`) })
  const [ledgerOf, setLedgerOf] = useState<BudgetAvailability | null>(null)
  const sum = (k: keyof BudgetAvailability) => (lines.data ?? []).reduce((s, l) => s + (l[k] as number), 0)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <PickField label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 180 }}>
          <MenuItem value="">All funds</MenuItem>
          {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
        </PickField>
        {by.field}
      </Stack>
      <ErrorAlert error={lines.error} />
      <Table size="small" aria-label="Budget utilization">
        <TableHead>
          <TableRow>
            <TableCell>Fund</TableCell><TableCell>Org unit</TableCell><TableCell>Account</TableCell><TableCell>Control</TableCell>
            <TableCell align="right">Budget</TableCell><TableCell align="right">Pre-committed</TableCell><TableCell align="right">Committed</TableCell>
            <TableCell align="right">Actual</TableCell><TableCell align="right">Disbursed</TableCell><TableCell align="right">Available</TableCell><TableCell align="right">Used</TableCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {(lines.data ?? []).map((l) => (
            <TableRow key={l.budgetLineId} hover sx={{ cursor: 'pointer' }} onClick={() => setLedgerOf(l)}>
              <TableCell>{fundName(l.fundCode)}</TableCell><TableCell>{officeName(l.orgUnitCode)}</TableCell>
              <TableCell><span style={{ fontFamily: 'monospace' }}>{l.budgetAccountCode}</span> {accountNames.get(l.budgetAccountCode ?? '') ?? ''}</TableCell>
              <TableCell>{l.controlMode ? <Chip size="small" label={l.controlMode.toLowerCase()} color={l.controlMode === 'HARD' ? 'error' : 'warning'} variant="outlined" /> : <Chip size="small" label="not set" />}</TableCell>
              <TableCell align="right">{peso(l.budget)}</TableCell><TableCell align="right">{peso(l.preCommitment)}</TableCell>
              <TableCell align="right">{peso(l.commitment)}</TableCell><TableCell align="right">{peso(l.actual)}</TableCell>
              <TableCell align="right">{peso(l.disbursed)}</TableCell>
              <TableCell align="right" sx={{ color: l.available < 0 ? 'error.main' : undefined, fontWeight: 600 }}>{peso(l.available)}</TableCell>
              <TableCell align="right">{utilization(l) === null ? '—' : `${utilization(l)}%`}</TableCell>
            </TableRow>
          ))}
          {lines.data?.length === 0 && <TableRow><TableCell colSpan={11}>No budget for this year. Load the approved budget under Imports (Approved budget).</TableCell></TableRow>}
        </TableBody>
        {(lines.data?.length ?? 0) > 0 && (
          <TableFooter>
            <TableRow>
              <TableCell colSpan={4}>Totals</TableCell>
              {(['budget', 'preCommitment', 'commitment', 'actual', 'disbursed', 'available'] as const).map((k) => <TableCell key={k} align="right">{peso(sum(k))}</TableCell>)}
              <TableCell />
            </TableRow>
          </TableFooter>
        )}
      </Table>
      {ledgerOf && <LedgerDialog line={ledgerOf} onClose={() => setLedgerOf(null)} />}
    </>
  )
}

function LedgerDialog({ line, onClose }: { line: BudgetAvailability; onClose: () => void }) {
  const accountNames = useAccountNames()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const entries = useQuery({ queryKey: ['budget-ledger', line.budgetLineId], queryFn: () => api<BudgetLedgerEntry[]>(`/api/v1/budget/lines/${line.budgetLineId}/ledger`) })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>Budget ledger — {fundName(line.fundCode)} · {officeName(line.orgUnitCode)} · {line.budgetAccountCode} {accountNames.get(line.budgetAccountCode ?? '') ?? ''}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={entries.error} />
        <Table size="small">
          <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Entry</TableCell><TableCell>Movement</TableCell><TableCell>Document</TableCell><TableCell align="right">Amount</TableCell><TableCell>Note</TableCell></TableRow></TableHead>
          <TableBody>
            {(entries.data ?? []).map((e, i) => (
              <TableRow key={i}>
                <TableCell>{formatDate(e.entryDate)}</TableCell><TableCell>{ENTRY_LABEL[e.entryType] ?? e.entryType.toLowerCase()}</TableCell>
                <TableCell>{e.entryType === 'MOVEMENT' ? `${stageLabel(e.fromStage)} → ${stageLabel(e.toStage)}` : ''}</TableCell>
                <TableCell>{sourceLabel(e.sourceType)} {e.sourceRef}</TableCell>
                <TableCell align="right">{peso(e.amount)}</TableCell>
                <TableCell>{e.exceeded && <Chip size="small" color="error" label={e.acknowledgement ? `exceeded: ${e.acknowledgement}` : 'exceeded (override)'} />}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

interface AmendLine { fundCode: string; orgUnitId: string; accountCode: string; delta: string }

function Amendments({ year }: { year: number }) {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['budget-amendments', year], enabled: year > 1999, queryFn: () => api<BudgetAmendment[]>(`/api/v1/budget/amendments?year=${year}`) })
  const [creating, setCreating] = useState(false)
  const accountNames = useAccountNames()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  return (
    <>
      {can('bud:budget:manage') && <Button variant="contained" sx={{ mb: 2 }} onClick={() => setCreating(true)}>Request amendment</Button>}
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Budget amendments">
        <TableHead><TableRow><TableCell>Requested</TableCell><TableCell>Kind</TableCell><TableCell>Authority</TableCell><TableCell>Reason</TableCell><TableCell>Lines</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((a) => (
            <TableRow key={a.id}>
              <TableCell>{new Date(a.requestedAt).toLocaleDateString()}</TableCell><TableCell>{a.kind.toLowerCase()}</TableCell>
              <TableCell>{a.reference ?? '—'}</TableCell><TableCell>{a.reason}</TableCell>
              <TableCell>{a.lines.map((l, i) => <div key={i}>{fundName(l.fundCode)} · {officeName(l.orgUnitCode)} · {l.accountCode} {accountNames.get(l.accountCode ?? '') ?? ''}: {peso(l.delta)}</div>)}</TableCell>
              <TableCell><Chip size="small" label={a.status.replace('_', ' ').toLowerCase()} /></TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={6}>No amendments.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <AmendmentDialog year={year} onClose={() => setCreating(false)} />}
    </>
  )
}

function AmendmentDialog({ year, onClose }: { year: number; onClose: () => void }) {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const units = useOfficeUnits() // a branch user picks only their offices (Inc 167)
  const [kind, setKind] = useState('REALIGNMENT')
  const [reference, setReference] = useState('')
  const [reason, setReason] = useState('')
  const [lines, setLines] = useState<AmendLine[]>([{ fundCode: '', orgUnitId: units.defaultId, accountCode: '', delta: '' }])
  const save = useAction(() => api('/api/v1/budget/amendments', {
    method: 'POST', body: { yearNo: year, kind, reference, reason, lines: lines.map((l) => ({ ...l, delta: l.delta })) },
  }), [['budget-amendments', year]])
  const setLine = (i: number, patch: Partial<AmendLine>) => setLines(lines.map((l, j) => (j === i ? { ...l, ...patch } : l)))
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Budget amendment — FY {year}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack direction="row" sx={{ gap: 2, my: 1 }}>
          <PickField label="Kind" value={kind} onChange={(e) => setKind(e.target.value)} sx={{ minWidth: 180 }}>
            <MenuItem value="SUPPLEMENTAL">Supplemental (adds)</MenuItem>
            <MenuItem value="REDUCTION">Reduction (subtracts)</MenuItem>
            <MenuItem value="REALIGNMENT">Realignment (nets to zero per fund)</MenuItem>
          </PickField>
          <TextField label="Authority (e.g. board resolution)" value={reference} onChange={(e) => setReference(e.target.value)} sx={{ flex: 1 }} />
        </Stack>
        <Table size="small">
          <TableHead><TableRow><TableCell>Fund</TableCell><TableCell>Org unit</TableCell><TableCell>Account</TableCell><TableCell>Change (+/−)</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {lines.map((l, i) => (
              <TableRow key={i}>
                <TableCell><PickField size="small" value={l.fundCode} onChange={(e) => setLine(i, { fundCode: e.target.value })} sx={{ minWidth: 120 }} aria-label="Fund">
                  {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
                </PickField></TableCell>
                <TableCell><PickField size="small" value={l.orgUnitId} onChange={(e) => setLine(i, { orgUnitId: e.target.value })} sx={{ minWidth: 180 }} aria-label="Org unit">
                  {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
                </PickField></TableCell>
                <TableCell><AccountField label="" ariaLabel="Account" value={l.accountCode} onChange={(code) => setLine(i, { accountCode: code })} rule={ACCOUNTS.expense} width={240} /></TableCell>
                <TableCell><TextField size="small" value={l.delta} onChange={(e) => setLine(i, { delta: e.target.value })} aria-label="Change" slotProps={{ htmlInput: { inputMode: 'decimal' } }} /></TableCell>
                <TableCell><IconButton size="small" aria-label={`Remove line ${i + 1}`} onClick={() => setLines(lines.filter((_, j) => j !== i))}>×</IconButton></TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
        <Button size="small" onClick={() => setLines([...lines, { fundCode: lines.at(-1)?.fundCode ?? '', orgUnitId: lines.at(-1)?.orgUnitId ?? '', accountCode: '', delta: '' }])}>Add line</Button>
        <TextField label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} fullWidth multiline required sx={{ mt: 2 }} />
        <Alert severity="info" sx={{ mt: 2 }}>A decrease cannot go below what the line has already committed or spent. The amendment applies only after approval.</Alert>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function Overrides({ year }: { year: number }) {
  const { can } = useSession()
  const accountNames = useAccountNames()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const list = useQuery({ queryKey: ['budget-overrides'], queryFn: () => api<BudgetOverride[]>('/api/v1/budget/overrides') })
  const [requesting, setRequesting] = useState(false)
  // The list has no year filter of its own; an override counts in the year it was requested.
  const rows = (list.data ?? []).filter((o) => manilaYear(o.requestedAt) === year)
  return (
    <>
      {can('bud:override:request') && <Button variant="contained" sx={{ mb: 2 }} onClick={() => setRequesting(true)}>Request override</Button>}
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Budget overrides">
        <TableHead><TableRow><TableCell>Requested</TableCell><TableCell>Document</TableCell><TableCell>Budget line</TableCell><TableCell align="right">Excess</TableCell><TableCell align="right">Available then</TableCell><TableCell>Reason</TableCell><TableCell>Requested by</TableCell><TableCell>Decided by</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {rows.map((o) => (
            <TableRow key={o.id}>
              <TableCell>{formatDateTime(o.requestedAt)}</TableCell><TableCell>{sourceLabel(o.sourceType)} {o.sourceRef}</TableCell>
              <TableCell>{fundName(o.fundCode)} · {officeName(o.orgUnitCode)} · {o.accountCode} {accountNames.get(o.accountCode ?? '') ?? ''}</TableCell>
              <TableCell align="right">{peso(o.amount)}</TableCell><TableCell align="right">{peso(o.availableAtRequest)}</TableCell>
              <TableCell>{o.reason}</TableCell><TableCell>{o.requestedBy}</TableCell><TableCell>{o.decidedBy ?? '—'}</TableCell>
              <TableCell><Chip size="small" label={OVERRIDE_STATUS[o.status] ?? o.status.replace(/_/g, ' ').toLowerCase()} /></TableCell>
            </TableRow>
          ))}
          {list.data && rows.length === 0 && <TableRow><TableCell colSpan={9}>No overrides requested in FY {year}.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {requesting && <RequestOverrideDialog onClose={() => setRequesting(false)} />}
    </>
  )
}

/** The documents a hard-controlled budget can stop, and what their override is recorded against. */
export type OverrideKind = 'voucher' | 'pr' | 'po' | 'ris'
const OVERRIDE_SOURCE: Record<OverrideKind, { type: string; label: string }> = {
  voucher: { type: 'DISBURSEMENT_VOUCHER', label: 'Voucher' }, pr: { type: 'PURCHASE_REQUEST', label: 'Purchase request' },
  po: { type: 'PURCHASE_ORDER', label: 'Purchase order' }, ris: { type: 'RIS', label: 'Requisition' },
}

/** One budget line the document charges, and by how much it would go over. */
export interface OverrideChoice { lineNo: number | null; orgUnitId: string; orgUnitCode: string; accountCode: string; shortfall: number }
interface OverrideTarget { sourceRef: string; label: string; fundCode: string; date: string; choices: OverrideChoice[] }

/** How far a charge goes beyond the available amount (what the control compares the override with). */
export function shortfall(amount: number, available: number | null): number {
  return Math.max(0, Math.round((amount - Math.max(available ?? 0, 0)) * 100) / 100)
}

/** Over-budget lines first; if the check finds none (e.g. the budget changed since), every line can still be chosen. */
function overBudgetFirst(all: (OverrideChoice & { exceeds: boolean })[]): OverrideChoice[] {
  const over = all.filter((c) => c.exceeds)
  return (over.length > 0 ? over : all).map(({ exceeds: _, ...c }) => c)
}

/** Reads the document and its budget check, giving what an override request for it needs. */
async function overrideTarget(kind: OverrideKind, id: string, units: UnitNode[]): Promise<OverrideTarget> {
  const unitId = (code: string) => units.find((u) => u.code === code)?.id ?? ''
  if (kind === 'voucher') {
    const [v, p] = await Promise.all([api<Voucher>(`/api/v1/ap/vouchers/${id}`), api<VoucherPreview>(`/api/v1/ap/vouchers/${id}/preview`)])
    if (!v.dvNo) throw new Error('The voucher gets its number when it is submitted. Submit it for approval first, then request the override.')
    return {
      sourceRef: v.dvNo, label: `Voucher ${v.dvNo} · ${v.payeeName}`, fundCode: v.fundCode, date: v.dvDate,
      choices: overBudgetFirst(p.budget.filter((b) => b.available !== null).map((b) => ({ lineNo: b.lineNo, orgUnitId: v.orgUnitId ?? '', orgUnitCode: v.orgUnitCode ?? '',
        accountCode: b.accountCode, shortfall: shortfall(b.amount, b.available), exceeds: b.exceeds }))),
    }
  }
  if (kind === 'pr') {
    const [pr, checks] = await Promise.all([api<PurchaseRequest>(`/api/v1/procurement/requests/${id}`), api<PrBudgetCheck[]>(`/api/v1/procurement/requests/${id}/budget`)])
    return {
      sourceRef: pr.id, label: `Purchase request ${pr.prNo ?? '(draft)'} · ${pr.purpose}`, fundCode: pr.fundCode, date: pr.prDate,
      choices: overBudgetFirst(checks.filter((c) => c.available !== null).map((c) => ({ lineNo: c.lineNo, orgUnitId: pr.lines.find((l) => l.lineNo === c.lineNo)?.orgUnitId ?? unitId(c.orgUnitCode),
        orgUnitCode: c.orgUnitCode, accountCode: c.accountCode, shortfall: shortfall(c.amount, c.available), exceeds: c.exceeds }))),
    }
  }
  if (kind === 'po') {
    // A PO line charges the office of the purchase request line it orders.
    const [po, checks, prs] = await Promise.all([api<PurchaseOrder>(`/api/v1/procurement/orders/${id}`), api<PoBudgetCheck[]>(`/api/v1/procurement/orders/${id}/budget`),
      api<PurchaseRequest[]>('/api/v1/procurement/requests?status=APPROVED')])
    const prLines = prs.flatMap((r) => r.lines)
    return {
      sourceRef: po.id, label: `Purchase order ${po.poNo ?? '(draft)'} · ${po.supplierName}`, fundCode: po.fundCode, date: po.poDate,
      choices: overBudgetFirst(checks.filter((c) => c.available !== null).map((c) => {
        const prLine = prLines.find((l) => l.id === po.lines.find((pl) => pl.lineNo === c.lineNo)?.prLineId)
        return { lineNo: c.lineNo, orgUnitId: prLine?.orgUnitId ?? unitId(po.orgUnitCode), orgUnitCode: prLine?.orgUnitCode ?? po.orgUnitCode, accountCode: c.accountCode,
          shortfall: shortfall(c.additional, c.available), exceeds: c.exceeds }
      })),
    }
  }
  const [ris, lines] = await Promise.all([api<Ris>(`/api/v1/inventory/ris/${id}`),
    api<{ accountCode: string; estimate: number; available: number; exceeds: boolean }[]>(`/api/v1/inventory/ris/${id}/budget`)])
  return {
    sourceRef: ris.id, label: `Requisition ${ris.risNo ?? '(draft)'} · ${ris.purpose}`, fundCode: ris.fundCode, date: ris.risDate,
    choices: overBudgetFirst(lines.map((l) => ({ lineNo: null, orgUnitId: unitId(ris.orgUnitCode), orgUnitCode: ris.orgUnitCode, accountCode: l.accountCode,
      shortfall: shortfall(l.estimate, l.available), exceeds: l.exceeds }))),
  }
}

interface OverrideDoc { id: string; label: string }

/** The documents still waiting for the budget check, by kind (a voucher is checked again at approval, so it must be submitted). */
async function overrideDocuments(kind: OverrideKind): Promise<OverrideDoc[]> {
  const of = <T,>(statuses: string[], path: string) => Promise.all(statuses.map((s) => api<T[]>(`${path}?status=${s}`))).then((r) => r.flat())
  if (kind === 'voucher') return (await of<Voucher>(['PENDING_APPROVAL'], '/api/v1/ap/vouchers')).map((v) => ({ id: v.id, label: `${v.dvNo} · ${v.payeeName}` }))
  if (kind === 'pr') return (await of<PurchaseRequest>(['DRAFT', 'PENDING'], '/api/v1/procurement/requests')).map((p) => ({ id: p.id, label: `${p.prNo ?? 'Draft'} · ${p.purpose}` }))
  if (kind === 'po') return (await of<PurchaseOrder>(['DRAFT', 'PENDING'], '/api/v1/procurement/orders')).map((p) => ({ id: p.id, label: `${p.poNo ?? 'Draft'} · ${p.supplierName}` }))
  return (await of<Ris>(['DRAFT'], '/api/v1/inventory/ris')).map((r) => ({ id: r.id, label: `${r.risNo ?? 'Draft'} · ${r.purpose}` }))
}

/**
 * Asks to exceed a hard-controlled budget for one document (G §6). The override is approved through its own workflow and then
 * lets that document's charge through, once, up to the amount asked. Opened from the document, or from Budget › Overrides
 * where the document is chosen first.
 */
export function RequestOverrideDialog({ kind: fixedKind, id: fixedId, onClose }: { kind?: OverrideKind; id?: string; onClose: () => void }) {
  const [kind, setKind] = useState<OverrideKind>(fixedKind ?? 'voucher')
  const accountNames = useAccountNames()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const [id, setId] = useState(fixedId ?? '')
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units') })
  const docs = useQuery({ queryKey: ['override-docs', kind], enabled: !fixedId, queryFn: () => overrideDocuments(kind) })
  const target = useQuery({ queryKey: ['override-target', kind, id], enabled: !!id && !!units.data, queryFn: () => overrideTarget(kind, id, units.data ?? []) })
  const [choice, setChoice] = useState(0)
  const [amount, setAmount] = useState<string | null>(null) // null: the shortfall itself
  const [reason, setReason] = useState('')
  const t = target.data
  const line = t?.choices[choice]
  const save = useAction(() => api('/api/v1/budget/overrides', {
    method: 'POST',
    body: { sourceType: OVERRIDE_SOURCE[kind].type, sourceRef: t!.sourceRef, fundCode: t!.fundCode, orgUnitId: line!.orgUnitId, accountCode: line!.accountCode,
      date: t!.date, amount: amount ?? String(line!.shortfall), reason },
  }), [['budget-overrides']])
  const pick = (i: number) => { setChoice(i); setAmount(null) }
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Request budget override</DialogTitle>
      <DialogContent>
        <ErrorAlert error={units.error ?? docs.error ?? target.error ?? save.error} />
        {!fixedId && (
          <Stack direction="row" sx={{ gap: 2, my: 1 }}>
            <PickField label="Document type" value={kind} onChange={(e) => { setKind(e.target.value as OverrideKind); setId(''); pick(0) }} sx={{ minWidth: 180 }}>
              {(Object.keys(OVERRIDE_SOURCE) as OverrideKind[]).map((k) => <MenuItem key={k} value={k}>{OVERRIDE_SOURCE[k].label}</MenuItem>)}
            </PickField>
            <PickField label="Document" value={id} onChange={(e) => { setId(e.target.value); pick(0) }} sx={{ flex: 1 }}
              helperText={docs.data?.length === 0 ? 'No document of this type is waiting for its budget check.' : kind === 'voucher' ? 'Vouchers awaiting approval' : undefined}>
              {(docs.data ?? []).map((d) => <MenuItem key={d.id} value={d.id}>{d.label}</MenuItem>)}
            </PickField>
          </Stack>
        )}
        {t && (
          <>
            <Typography variant="body2" sx={{ mb: 2 }}>
              {t.label}. Once approved, the override lets this document's charge to the budget line go beyond what is available, by up to the amount below, once.
            </Typography>
            {t.choices.length === 0 && <Alert severity="info">This document charges no budget-controlled line.</Alert>}
            {t.choices.length > 0 && (
              <>
                <PickField label="Budget line" value={choice} onChange={(e) => pick(Number(e.target.value))} fullWidth sx={{ mb: 2 }}>
                  {t.choices.map((c, i) => (
                    <MenuItem key={i} value={i}>{c.lineNo ? `Line ${c.lineNo}: ` : ''}{fundName(t.fundCode)} · {officeName(c.orgUnitCode)} · {c.accountCode} {accountNames.get(c.accountCode ?? '') ?? ''} — short by {peso(c.shortfall)}</MenuItem>
                  ))}
                </PickField>
                <TextField label="Amount beyond the budget" value={amount ?? String(line?.shortfall ?? '')} onChange={(e) => setAmount(e.target.value)} fullWidth sx={{ mb: 2 }}
                  slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
                <TextField label="Why the budget must be exceeded" value={reason} onChange={(e) => setReason(e.target.value)} fullWidth multiline minRows={2} required
                  slotProps={{ htmlInput: { maxLength: 1000 } }} />
              </>
            )}
          </>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !line || !line.orgUnitId || !reason.trim() || !(Number(amount ?? line.shortfall) > 0)}
          onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

/** The request action shown under a hard-control warning; without the permission, says who can ask. */
export function RequestOverrideButton({ kind, id }: { kind: OverrideKind; id: string }) {
  const { can } = useSession()
  const [open, setOpen] = useState(false)
  if (!can('bud:override:request')) {
    return <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>Ask the accounting staff to request a budget override for this document (Budget › Overrides).</Typography>
  }
  return (
    <>
      <Button size="small" sx={{ mt: 1 }} onClick={() => setOpen(true)}>Request budget override…</Button>
      {open && <RequestOverrideDialog kind={kind} id={id} onClose={() => setOpen(false)} />}
    </>
  )
}
