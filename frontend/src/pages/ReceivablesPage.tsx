import {
  Alert,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  MenuItem,
  Stack,
  Switch,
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
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { api } from '../api/client'
import { HistoryButton } from '../app/DocumentHistory'
import type {
  AllocationRule,
  Agent,
  AgentLedger,
  AllocatedTransfer,
  ArAging,
  ArBalance,
  ArWriteOff,
  BankAccount,
  FundPosition,
  MonitoringRow,
  Remittance,
  UnitNode,
} from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, readableCode, today, useAction } from '../app/components'
import { useFundNames, useOfficeNames } from '../app/names'
import { useSession } from '../app/session'
import { Cases, Letters, PenaltiesAndFees } from './ArCollections'
import { peso } from './JournalsPage'
import { ImpairmentAllowance } from './ImpairmentAllowance'
import { WriteOffPolicyTab, WriteOffRequestsTab } from './WriteOffPolicy'
import { AgentMasterfileTab } from './RevenueReports'
import { AgentHistoryDialog } from './ProviderFiles'

import { FloatNotOnUsTab } from './FloatNotOnUs'
import { PickField } from '../app/PickField'
import { AgentField, SuggestField, UnitCodeField } from '../app/lookups'
import { useReportBy } from '../app/ReportBy'

/** TOR 25.1.13 "Shortage (Overage)": a shortage as is, an overage in parentheses. */
export function shortageOverage(n: number | null): string {
  if (n === null) return '—'
  if (n === 0) return peso(0)
  return n > 0 ? peso(n) : `(${peso(-n)})`
}

const REMIT_COLOR: Record<string, 'default' | 'success' | 'warning' | 'error' | 'info'> = {
  APPLIED: 'success', UNMATCHED: 'error', PENDING_RULE: 'warning', HELD: 'info',
}

export function remittanceLabel(r: Pick<Remittance, 'status' | 'outcome'>): string {
  if (r.status === 'APPLIED') return r.outcome === 'EXACT' ? 'applied, exact' : `applied, ${(r.outcome ?? '').toLowerCase()}`
  return { UNMATCHED: 'agency unknown', PENDING_RULE: 'waiting for rule', HELD: 'held' }[r.status] ?? r.status.toLowerCase()
}

const SHORT_TEXT: Record<string, string> = {
  OLDEST_DRAW_PRO_RATA: 'pays the oldest draw first; the day it can only pay in part is shared over that day\'s funds in their legal shares',
  PRO_RATA: 'is shared over the funds in proportion to what each is owed',
  OLDEST_FIRST: 'pays the oldest receivable first',
  FUND_PRIORITY: 'pays the funds in order of priority',
}

/**
 * Increment 182: the approved rule for short and excess remittances in plain words (TOR 25.1.6), with fund names
 * instead of codes. One sentence for a short remittance, one for an excess.
 */
export function allocationRuleText(rule: AllocationRule, fundName: (code: string) => string = (c) => c): { short: string; excess: string } {
  let short = `A short remittance ${SHORT_TEXT[rule.shortMethod] ?? rule.shortMethod.toLowerCase()}`
  if (rule.shortMethod === 'FUND_PRIORITY' && rule.fundPriority.length > 0) short += ` (${rule.fundPriority.map(fundName).join(', then ')})`
  short += '; the unpaid part stays the agent\'s receivable.'
  const fund = fundName(rule.excessFund)
  let excess = rule.excess === 'LATER_DUES_THEN_CREDIT'
    ? `An excess pays the agent's later dues, oldest first; what is left is kept as the agent's credit in the ${fund}`
    : `An excess is kept as the agent's credit in the ${fund}`
  excess += rule.inactiveExcess === 'REFUND' ? ', or is refundable if the agent is no longer active.' : '.'
  return { short, excess }
}

/** What happened to a remittance's excess, for the note column. */
export function excessText(r: Pick<Remittance, 'excessAmount' | 'excessKind'>): string | null {
  if (!r.excessAmount || r.excessAmount <= 0) return null
  return r.excessKind === 'REFUND' ? `${peso(r.excessAmount)} refundable to the agent` : `${peso(r.excessAmount)} kept as the agent's credit`
}

/** The rule for short and excess remittances in force on a date, or a warning that they wait in Exceptions. */
function RuleInForce({ date }: { date: string }) {
  const fundName = useFundNames()
  const q = useQuery({ queryKey: ['remittance-rule', date], queryFn: () => api<{ rule: AllocationRule | null }>(`/api/v1/ar/remittances/rule?date=${date}`) })
  if (!q.data) return null
  const rule = q.data.rule
  if (!rule) {
    return (
      <Alert severity="warning" sx={{ mb: 2 }}>
        No approved rule for short and excess remittances is in force on {formatDate(date)}: they wait in Exceptions until one is approved
        (Settings › AR and write-offs › Distribution of short and excess remittances).
      </Alert>
    )
  }
  const text = allocationRuleText(rule, fundName)
  return (
    <Alert severity="info" sx={{ mb: 2 }} aria-label="Rule for short and excess remittances">
      <strong>{rule.name ?? 'Rule for short and excess remittances'}</strong>, approved version in force from {formatDate(rule.effectiveFrom)}.
      {' '}{text.short} {text.excess}
      {rule.basis && <Typography variant="body2" sx={{ mt: 0.5 }} color="text.secondary">Basis: {rule.basis}</Typography>}
    </Alert>
  )
}

export function ReceivablesPage() {
  const { can } = useSession()
  const [params, setParams] = useSearchParams()
  const tabs = [
    { id: 'agents', label: 'Agents' },
    { id: 'masterfile', label: 'Agents by office' },
    { id: 'balance', label: 'AR balance' },
    { id: 'aging', label: 'Aging' },
    { id: 'remittances', label: 'Remittances' },
    { id: 'exceptions', label: 'Exceptions' },
    { id: 'float', label: 'Float and Not-on-Us' },
    { id: 'transfers', label: 'Transfers to funds' },
    { id: 'writeoffs', label: 'Residual write-offs' },
    { id: 'writeoff-requests', label: 'Write-off requests' },
    { id: 'writeoff-policy', label: 'Write-off policy' },
    { id: 'allowance', label: 'Allowance for impairment' },
    { id: 'penalties', label: 'Penalties and fees' },
    { id: 'letters', label: 'Letters' },
    { id: 'cases', label: 'Collection cases' },
  ]
  const tab = tabs.some((t) => t.id === params.get('tab')) ? params.get('tab')! : 'agents'
  return (
    <>
      <PageHeader title="Accounts receivable"
        subtitle="What agents owe for their sales, by fund; remittances from the banks' reports applied against it; transfers of collected money to each fund's own account."
        actions={(can('ar:remittance:upload') || can('ar:agent:manage')) && <Button component={Link} to="/imports">Upload agents or remittances</Button>} />
      <Tabs value={tab} onChange={(_, v) => setParams({ tab: v })} sx={{ mb: 2 }} variant="scrollable">
        {tabs.map((t) => <Tab key={t.id} value={t.id} label={t.label} />)}
      </Tabs>
      {tab === 'agents' && <Agents />}
      {tab === 'masterfile' && <AgentMasterfileTab />}
      {tab === 'balance' && <Balance />}
      {tab === 'aging' && <Aging />}
      {tab === 'remittances' && <Remittances />}
      {tab === 'exceptions' && <Exceptions />}
      {tab === 'float' && <FloatNotOnUsTab />}
      {tab === 'transfers' && <Transfers />}
      {tab === 'writeoffs' && <WriteOffs />}
      {tab === 'writeoff-requests' && <WriteOffRequestsTab />}
      {tab === 'writeoff-policy' && <WriteOffPolicyTab />}
      {tab === 'allowance' && <ImpairmentAllowance />}
      {tab === 'penalties' && <PenaltiesAndFees />}
      {tab === 'letters' && <Letters />}
      {tab === 'cases' && <Cases />}
    </>
  )
}

function Agents() {
  const { can } = useSession()
  const [filter, setFilter] = useState({ area: '', region: '', branch: '', q: '' })
  const qs = new URLSearchParams(filter).toString()
  const agents = useQuery({ queryKey: ['agents', qs], queryFn: () => api<Agent[]>(`/api/v1/ar/agents?${qs}`) })
  const [editing, setEditing] = useState<Agent | 'new' | null>(null)
  const [ledger, setLedger] = useState<Agent | null>(null)
  const [history, setHistory] = useState<Agent | null>(null)
  const set = (k: keyof typeof filter) => (e: { target: { value: string } }) => setFilter({ ...filter, [k]: e.target.value })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <TextField label="Search code or name" value={filter.q} onChange={set('q')} />
        <UnitCodeField label="Area" types={['AREA']} blank="All areas" value={filter.area} onChange={set('area')} sx={{ width: 200 }} />
        <UnitCodeField label="Region" types={['REGION']} blank="All regions" value={filter.region} onChange={set('region')} sx={{ width: 200 }} />
        <UnitCodeField label="Branch" types={['BRANCH']} blank="All branches" value={filter.branch} onChange={set('branch')} sx={{ width: 200 }} />
        {can('ar:agent:manage') && <Button variant="contained" onClick={() => setEditing('new')}>New agent</Button>}
      </Stack>
      <ErrorAlert error={agents.error} />
      <Table size="small" aria-label="Agents">
        <TableHead><TableRow><TableCell>Agency</TableCell><TableCell>Area / region / branch</TableCell><TableCell>Type</TableCell><TableCell>Bond</TableCell><TableCell>Agreement until</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(agents.data ?? []).map((a) => (
            <TableRow key={a.id}>
              <TableCell><span style={{ fontFamily: 'monospace' }}>{a.agencyCode}</span> · {a.agencyName}</TableCell>
              <TableCell>{[a.areaCode, a.regionCode, a.branchCode].filter(Boolean).join(' / ')}</TableCell>
              <TableCell>{readableCode(a.agentType)}</TableCell>
              <TableCell>{a.bondType ? `${a.bondType.toLowerCase()} ${a.bondAmount !== null ? peso(a.bondAmount) : ''}` : '—'}
                {a.bondExpired && <Chip size="small" color="error" label="expired" sx={{ ml: 1 }} />}</TableCell>
              <TableCell>{formatDate(a.agreementExpiry)}{a.agreementExpired && <Chip size="small" color="error" label="expired" sx={{ ml: 1 }} />}</TableCell>
              <TableCell><Chip size="small" color={a.status === 'ACTIVE' ? 'success' : 'default'} label={readableCode(a.status)} /></TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                <Button size="small" onClick={() => setLedger(a)}>Ledger</Button>
                <Button size="small" onClick={() => setHistory(a)}>History</Button>
                {can('ar:agent:manage') && <Button size="small" onClick={() => setEditing(a)}>Edit</Button>}
              </TableCell>
            </TableRow>
          ))}
          {agents.data?.length === 0 && <TableRow><TableCell colSpan={7}>No agents match.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {editing && <AgentDialog agent={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
      {ledger && <LedgerDialog agent={ledger} onClose={() => setLedger(null)} />}
      {history && <AgentHistoryDialog agent={history} onClose={() => setHistory(null)} />}
    </>
  )
}

function AgentDialog({ agent, onClose }: { agent: Agent | null; onClose: () => void }) {
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units') })
  const [f, setF] = useState({
    agencyCode: agent?.agencyCode ?? '', agencyName: agent?.agencyName ?? '', branchCode: agent?.branchCode ?? '', agentType: agent?.agentType ?? '',
    bondType: agent?.bondType ?? '', bondAmount: agent?.bondAmount?.toString() ?? '', bondExpiry: agent?.bondExpiry ?? '',
    insuranceClaimsAmount: agent?.insuranceClaimsAmount?.toString() ?? '', agreementExpiry: agent?.agreementExpiry ?? '',
    address: agent?.address ?? '', email: agent?.email ?? '', contactNo: agent?.contactNo ?? '', active: agent ? agent.status === 'ACTIVE' : true,
  })
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const body = { ...f, bondType: f.bondType || null, bondAmount: f.bondAmount || null, bondExpiry: f.bondExpiry || null,
    insuranceClaimsAmount: f.insuranceClaimsAmount || null, agreementExpiry: f.agreementExpiry || null }
  const save = useAction(() => agent ? api(`/api/v1/ar/agents/${agent.id}`, { method: 'PUT', body }) : api('/api/v1/ar/agents', { method: 'POST', body }),
    [['agents']])
  const branches = (units.data ?? []).filter((u) => u.unitType === 'BRANCH')
  const agentTypes = (useQuery({ queryKey: ['agents', ''], queryFn: () => api<Agent[]>('/api/v1/ar/agents') }).data ?? []).map((a) => a.agentType)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{agent ? `Edit agency ${agent.agencyCode}` : 'New agent'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="Agency code" value={f.agencyCode} onChange={set('agencyCode')} disabled={!!agent} required sx={{ flex: 1 }} />
            <TextField label="Agency name" value={f.agencyName} onChange={set('agencyName')} required sx={{ flex: 2 }} />
          </Stack>
          <Stack direction="row" sx={{ gap: 2 }}>
            <PickField label="Branch" value={f.branchCode} onChange={set('branchCode')} required sx={{ flex: 2 }}
              helperText={branches.length === 0 ? 'No units of type Branch yet; add them under Organization structure' : undefined}>
              {branches.map((u) => <MenuItem key={u.id} value={u.code}>{u.code} {u.name}</MenuItem>)}
            </PickField>
            <SuggestField label="Agent type" values={agentTypes} value={f.agentType} onChange={set('agentType')} required sx={{ flex: 1 }} helperText="e.g. individual, corporation" />
          </Stack>
          <Stack direction="row" sx={{ gap: 2 }}>
            <PickField label="Bond" value={f.bondType} onChange={set('bondType')} sx={{ flex: 1 }}>
              <MenuItem value="">None</MenuItem><MenuItem value="CASH">Cash bond</MenuItem><MenuItem value="SURETY">Surety bond</MenuItem>
            </PickField>
            <TextField label="Bond amount" value={f.bondAmount} onChange={set('bondAmount')} sx={{ flex: 1 }} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
            <TextField type="date" label="Bond expiry" value={f.bondExpiry} onChange={set('bondExpiry')} sx={{ flex: 1 }} slotProps={{ inputLabel: { shrink: true } }} />
          </Stack>
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="Insurance claims amount" value={f.insuranceClaimsAmount} onChange={set('insuranceClaimsAmount')} sx={{ flex: 1 }} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
            <TextField type="date" label="Agency agreement expiry" value={f.agreementExpiry} onChange={set('agreementExpiry')} sx={{ flex: 1 }} slotProps={{ inputLabel: { shrink: true } }} />
          </Stack>
          <TextField label="Address" value={f.address} onChange={set('address')} />
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="Email" value={f.email} onChange={set('email')} sx={{ flex: 1 }} />
            <TextField label="Contact number" value={f.contactNo} onChange={set('contactNo')} sx={{ flex: 1 }} />
          </Stack>
          {agent && <FormControlLabel control={<Switch checked={f.active} onChange={(e) => setF({ ...f, active: e.target.checked })} />} label="Active" />}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.agencyCode.trim() || !f.agencyName.trim() || !f.branchCode}
          onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button>
      </DialogActions>
    </Dialog>
  )
}

function LedgerDialog({ agent, onClose }: { agent: Agent; onClose: () => void }) {
  const { can } = useSession()
  const [from, setFrom] = useState(today().slice(0, 8) + '01')
  const [to, setTo] = useState(today())
  const ledger = useQuery({ queryKey: ['agent-ledger', agent.id, from, to], queryFn: () => api<AgentLedger>(`/api/v1/ar/agents/${agent.id}/ledger?from=${from}&to=${to}`) })
  const [writingOff, setWritingOff] = useState(false)
  const writeOff = useAction((reason: string) => api('/api/v1/ar/write-offs', { method: 'POST', body: { agentId: agent.id, reason } }),
    [['ar-write-offs'], ['agent-ledger', agent.id]])
  const l = ledger.data
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>Subsidiary ledger · {agent.agencyCode} {agent.agencyName}</DialogTitle>
      <DialogContent>
        <Stack direction="row" sx={{ gap: 2, my: 1 }}>
          <TextField type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
        <ErrorAlert error={ledger.error} />
        {writeOff.isSuccess && <Alert severity="success" sx={{ mb: 1 }}>Write-off submitted for approval.</Alert>}
        {l && (
          <Table size="small" aria-label="Agent ledger">
            <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Entry</TableCell><TableCell>Reference</TableCell><TableCell align="right">Due</TableCell><TableCell align="right">Paid</TableCell><TableCell align="right">Balance</TableCell></TableRow></TableHead>
            <TableBody>
              <TableRow><TableCell colSpan={5}>Opening balance</TableCell><TableCell align="right">{peso(l.opening)}</TableCell></TableRow>
              {l.entries.map((e, i) => (
                <TableRow key={i}>
                  <TableCell>{formatDate(e.date)}</TableCell><TableCell>{e.description}</TableCell>
                  <TableCell sx={{ fontFamily: 'monospace', fontSize: 12 }}>{e.kind === 'SALES' ? e.reference.slice(0, 8) : e.reference}</TableCell>
                  <TableCell align="right">{e.debit ? peso(e.debit) : ''}</TableCell><TableCell align="right">{e.credit ? peso(e.credit) : ''}</TableCell>
                  <TableCell align="right">{peso(e.balance)}</TableCell>
                </TableRow>
              ))}
              <TableRow><TableCell colSpan={5} sx={{ fontWeight: 700 }}>Closing balance</TableCell><TableCell align="right" sx={{ fontWeight: 700 }}>{peso(l.closing)}</TableCell></TableRow>
            </TableBody>
          </Table>
        )}
        {l && l.agentCredit > 0 && <Typography variant="body2" sx={{ mt: 1 }}>Excess remittances held as the agent's credit: {peso(l.agentCredit)}</Typography>}
      </DialogContent>
      <DialogActions>
        {can('ar:writeoff:request') && <Button color="warning" onClick={() => setWritingOff(true)}>Write off residual balance…</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {writingOff && (
        <ReasonDialog open title={`Write off the open balance of ${agent.agencyCode}`} confirmLabel="Submit for approval" busy={writeOff.isPending}
          error={writeOff.error} onConfirm={(r) => writeOff.mutate(r, { onSuccess: () => setWritingOff(false) })} onClose={() => setWritingOff(false)} />
      )}
    </Dialog>
  )
}

function Balance() {
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const [asOf, setAsOf] = useState(today())
  const by = useReportBy()
  const b = useQuery({ queryKey: ['ar-balance', asOf, by.unitId], queryFn: () => api<ArBalance>(`/api/v1/ar/balance?asOf=${asOf}${by.param}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <TextField type="date" label="Sales up to" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        {by.field}
      </Stack>
      <ErrorAlert error={b.error} />
      {b.data && (
        <>
          <Stack direction="row" sx={{ gap: 3, mb: 2, flexWrap: 'wrap' }}>
            <Totals title="By game" rows={b.data.byGame} /><Totals title="By area" rows={b.data.byArea} label={officeName} /><Totals title="By fund" rows={b.data.byFund} label={fundName} />
            <Stack><Typography variant="subtitle2">Total open</Typography><Typography variant="h6">{peso(b.data.total)}</Typography></Stack>
          </Stack>
          <Table size="small" aria-label="AR balance">
            <TableHead><TableRow><TableCell>Agency</TableCell><TableCell>Area</TableCell><TableCell>Branch</TableCell><TableCell>Game</TableCell><TableCell>Fund</TableCell><TableCell>Category</TableCell><TableCell align="right">Open</TableCell></TableRow></TableHead>
            <TableBody>
              {b.data.rows.map((r, i) => (
                <TableRow key={i}>
                  <TableCell>{r.agencyCode} · {r.agencyName}</TableCell><TableCell>{r.areaCode ? officeName(r.areaCode) : '—'}</TableCell><TableCell>{officeName(r.branchCode)}</TableCell>
                  <TableCell>{r.gameCode}</TableCell><TableCell>{fundName(r.fundCode)}</TableCell><TableCell>{r.category}</TableCell><TableCell align="right">{peso(r.open)}</TableCell>
                </TableRow>
              ))}
              {b.data.rows.length === 0 && <TableRow><TableCell colSpan={7}>Nothing is owed.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}

function Totals({ title, rows, label = (k) => k }: { title: string; rows: { key: string; open: number }[]; label?: (key: string) => string }) {
  return (
    <Stack>
      <Typography variant="subtitle2">{title}</Typography>
      {rows.map((r) => <Typography key={r.key} variant="body2">{label(r.key)}: {peso(r.open)}</Typography>)}
      {rows.length === 0 && <Typography variant="body2">—</Typography>}
    </Stack>
  )
}

function Aging() {
  const [asOf, setAsOf] = useState(today())
  const [buckets, setBuckets] = useState('30,60,90')
  const by = useReportBy()
  const a = useQuery({ queryKey: ['ar-aging', asOf, buckets, by.unitId], queryFn: () => api<ArAging>(`/api/v1/ar/aging?asOf=${asOf}&buckets=${encodeURIComponent(buckets)}${by.param}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'flex-start' }}>
        <TextField type="date" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField label="Buckets (days)" value={buckets} onChange={(e) => setBuckets(e.target.value)} helperText="Upper limits, comma-separated" />
        {by.field}
      </Stack>
      <ErrorAlert error={a.error} />
      {a.data && (
        <Table size="small" aria-label="AR aging">
          <TableHead><TableRow><TableCell>Agency</TableCell><TableCell>Branch</TableCell>{a.data.bucketLabels.map((l) => <TableCell key={l} align="right">{l} days</TableCell>)}<TableCell align="right">Total</TableCell></TableRow></TableHead>
          <TableBody>
            {a.data.rows.map((r) => (
              <TableRow key={r.agencyCode}>
                <TableCell>{r.agencyCode} · {r.agencyName}</TableCell><TableCell>{r.branchCode}</TableCell>
                {r.buckets.map((v, i) => <TableCell key={i} align="right">{v ? peso(v) : ''}</TableCell>)}<TableCell align="right">{peso(r.total)}</TableCell>
              </TableRow>
            ))}
            <TableRow>
              <TableCell colSpan={2} sx={{ fontWeight: 700 }}>Total</TableCell>
              {a.data.totals.map((v, i) => <TableCell key={i} align="right" sx={{ fontWeight: 700 }}>{peso(v)}</TableCell>)}
              <TableCell align="right" sx={{ fontWeight: 700 }}>{peso(a.data.totals.reduce((s, v) => s + v, 0))}</TableCell>
            </TableRow>
          </TableBody>
        </Table>
      )}
    </>
  )
}

function RemittanceTable({ rows, actions }: { rows: Remittance[]; actions?: (r: Remittance) => React.ReactNode }) {
  return (
    <Table size="small" aria-label="Remittances">
      <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Bank / ref</TableCell><TableCell>Agency</TableCell><TableCell>Mode</TableCell><TableCell align="right">Due</TableCell><TableCell align="right">Remitted</TableCell><TableCell>Status</TableCell><TableCell>Note</TableCell>{actions && <TableCell />}</TableRow></TableHead>
      <TableBody>
        {rows.map((r) => (
          <TableRow key={r.id}>
            <TableCell>{formatDate(r.remittanceDate)}</TableCell><TableCell>{r.bankAccountCode} · <span style={{ fontFamily: 'monospace' }}>{r.bankRef}</span></TableCell>
            <TableCell>{r.agencyCode}{r.agencyName ? ` · ${r.agencyName}` : ''}</TableCell><TableCell>{r.paymentMode}</TableCell>
            <TableCell align="right">{r.amountDue !== null ? peso(r.amountDue) : '—'}</TableCell><TableCell align="right">{peso(r.amount)}</TableCell>
            <TableCell><Chip size="small" color={REMIT_COLOR[r.status] ?? 'default'} label={remittanceLabel(r)} /></TableCell>
            <TableCell sx={{ maxWidth: 280 }}>
              {r.exceptionNote}
              {r.rule && <Typography variant="body2" color="text.secondary" title={r.rule.basis ?? undefined}>By rule: {r.rule.name ?? 'rule for short and excess remittances'} (from {formatDate(r.rule.effectiveFrom)})</Typography>}
              {excessText(r) && <Typography variant="body2" color="text.secondary">Excess: {excessText(r)}</Typography>}
            </TableCell>
            {actions && <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{actions(r)}</TableCell>}
          </TableRow>
        ))}
        {rows.length === 0 && <TableRow><TableCell colSpan={9}>None.</TableCell></TableRow>}
      </TableBody>
    </Table>
  )
}

function Remittances() {
  const [date, setDate] = useState(today())
  const monitoring = useQuery({ queryKey: ['ar-monitoring', date], queryFn: () => api<MonitoringRow[]>(`/api/v1/ar/monitoring?date=${date}`) })
  const list = useQuery({ queryKey: ['remittances', date], queryFn: () => api<Remittance[]>(`/api/v1/ar/remittances?from=${date}&to=${date}`) })
  return (
    <>
      <TextField type="date" label="Remittance date" value={date} onChange={(e) => setDate(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} sx={{ mb: 2 }} />
      <RuleInForce date={date} />
      <ErrorAlert error={monitoring.error ?? list.error} />
      <Typography variant="subtitle2">Daily monitoring: amount due against actual bank remittance</Typography>
      <Table size="small" aria-label="Daily monitoring" sx={{ mb: 3 }}>
        <TableHead><TableRow><TableCell>Bank</TableCell><TableCell>Agency no.</TableCell><TableCell>Agency name</TableCell><TableCell align="right">Amount due</TableCell><TableCell align="right">Bank remittance</TableCell><TableCell align="right">Shortage (overage)</TableCell></TableRow></TableHead>
        <TableBody>
          {(monitoring.data ?? []).map((m, i) => (
            <TableRow key={i}>
              <TableCell>{m.bankName} ({m.bankAccountCode})</TableCell><TableCell>{m.agencyCode}</TableCell><TableCell>{m.agencyName}</TableCell>
              <TableCell align="right">{m.amountDue !== null ? peso(m.amountDue) : '—'}</TableCell><TableCell align="right">{peso(m.remitted)}</TableCell>
              <TableCell align="right">{shortageOverage(m.shortageOverage)}</TableCell>
            </TableRow>
          ))}
          {monitoring.data?.length === 0 && <TableRow><TableCell colSpan={6}>No remittances on this date.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Typography variant="subtitle2">Remittances and how they were applied</Typography>
      <RemittanceTable rows={list.data ?? []} />
    </>
  )
}

function Exceptions() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['remittance-exceptions'], queryFn: () => api<Remittance[]>('/api/v1/ar/remittances/exceptions') })
  const keys = [['remittance-exceptions'], ['remittances'], ['ar-monitoring'], ['ar-balance']]
  const retry = useAction((id: string) => api(`/api/v1/ar/remittances/${id}/retry`, { method: 'POST', body: {} }), keys)
  const [holding, setHolding] = useState<Remittance | null>(null)
  const [assigning, setAssigning] = useState<Remittance | null>(null)
  const hold = useAction((note: string) => api(`/api/v1/ar/remittances/${holding!.id}/hold`, { method: 'POST', body: { note } }), keys)
  return (
    <>
      <Alert severity="info" sx={{ mb: 2 }}>
        Remittances not yet applied: from an agency not in the master file, short or excess on a date with no approved rule for
        them in force, or held as irregular. Apply tries again under the rule in force on the remittance date.
      </Alert>
      <RuleInForce date={today()} />
      <ErrorAlert error={list.error ?? retry.error} />
      <RemittanceTable rows={list.data ?? []} actions={can('ar:remittance:upload') ? (r) => (
        <>
          {r.status === 'UNMATCHED' && <Button size="small" onClick={() => setAssigning(r)}>Assign agency</Button>}
          {r.status !== 'UNMATCHED' && <Button size="small" disabled={retry.isPending} onClick={() => retry.mutate(r.id)}>Apply</Button>}
          {r.status !== 'HELD' && <Button size="small" onClick={() => setHolding(r)}>Hold</Button>}
        </>
      ) : undefined} />
      {holding && <ReasonDialog open title={`Hold remittance ${holding.bankRef}`} confirmLabel="Hold" busy={hold.isPending} error={hold.error}
        onConfirm={(n) => hold.mutate(n, { onSuccess: () => setHolding(null) })} onClose={() => setHolding(null)} />}
      {assigning && <AssignDialog remittance={assigning} onClose={() => setAssigning(null)} />}
    </>
  )
}

function AssignDialog({ remittance, onClose }: { remittance: Remittance; onClose: () => void }) {
  const [agencyCode, setAgencyCode] = useState('')
  const [note, setNote] = useState('')
  const assign = useAction(() => api(`/api/v1/ar/remittances/${remittance.id}/assign`, { method: 'POST', body: { agencyCode, note } }),
    [['remittance-exceptions'], ['remittances'], ['ar-monitoring'], ['ar-balance']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Assign remittance {remittance.bankRef}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={assign.error} />
        <Typography variant="body2" sx={{ mb: 2 }}>The bank reported agency {remittance.agencyCode} {remittance.agencyName}, {peso(remittance.amount)}.</Typography>
        <Stack sx={{ gap: 2 }}>
          <AgentField label="Agent it belongs to" value={agencyCode} onChange={(e) => setAgencyCode(e.target.value)} required />
          <TextField label="Why (kept in the audit log)" value={note} onChange={(e) => setNote(e.target.value)} required multiline />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={assign.isPending || !agencyCode.trim() || !note.trim()} onClick={() => assign.mutate(undefined, { onSuccess: onClose })}>Assign and apply</Button>
      </DialogActions>
    </Dialog>
  )
}

function Transfers() {
  const { can } = useSession()
  const fundName = useFundNames()
  const banks = useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') })
  const [collecting, setCollecting] = useState('')
  const positions = useQuery({ queryKey: ['fund-positions', collecting], enabled: !!collecting,
    queryFn: () => api<FundPosition[]>(`/api/v1/ar/transfers/positions?collectingAccountId=${collecting}`) })
  const list = useQuery({ queryKey: ['allocated-transfers'], queryFn: () => api<AllocatedTransfer[]>('/api/v1/ar/transfers') })
  const [requesting, setRequesting] = useState<FundPosition | null>(null)
  return (
    <>
      <PickField label="Collecting account" value={collecting} onChange={(e) => setCollecting(e.target.value)} sx={{ minWidth: 340, mb: 2 }}>
        {(banks.data ?? []).map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName} ({fundName(b.fundCode)})</MenuItem>)}
      </PickField>
      <ErrorAlert error={banks.error ?? positions.error ?? list.error} />
      {positions.data && (
        <Table size="small" aria-label="Allocated collections" sx={{ mb: 3 }}>
          <TableHead><TableRow><TableCell>Fund</TableCell><TableCell align="right">Allocated from remittances</TableCell><TableCell align="right">Transferred</TableCell><TableCell align="right">Awaiting approval</TableCell><TableCell align="right">May still be transferred</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {positions.data.map((p) => (
              <TableRow key={p.fundCode}>
                <TableCell>{fundName(p.fundCode)}</TableCell><TableCell align="right">{peso(p.allocated)}</TableCell><TableCell align="right">{peso(p.transferred)}</TableCell>
                <TableCell align="right">{peso(p.pending)}</TableCell><TableCell align="right" sx={{ fontWeight: 600 }}>{peso(p.available)}</TableCell>
                <TableCell align="right">{can('ar:transfer:request') && p.available > 0 && <Button size="small" onClick={() => setRequesting(p)}>Transfer…</Button>}</TableCell>
              </TableRow>
            ))}
            {positions.data.length === 0 && <TableRow><TableCell colSpan={6}>No remittances have been applied to this account.</TableCell></TableRow>}
          </TableBody>
        </Table>
      )}
      <Typography variant="subtitle2">Transfers</Typography>
      <Table size="small" aria-label="Transfers to fund accounts">
        <TableHead><TableRow><TableCell>Date</TableCell><TableCell>From</TableCell><TableCell>To</TableCell><TableCell>Fund</TableCell><TableCell align="right">Amount</TableCell><TableCell>Reference</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((t) => (
            <TableRow key={t.id}>
              <TableCell>{formatDate(t.transferDate)}</TableCell><TableCell>{t.collectingAccount}</TableCell><TableCell>{t.fundAccount}</TableCell><TableCell>{fundName(t.fundCode)}</TableCell>
              <TableCell align="right">{peso(t.amount)}</TableCell><TableCell>{t.reference}</TableCell>
              <TableCell><Chip size="small" color={t.status === 'POSTED' ? 'success' : t.status === 'PENDING' ? 'warning' : 'default'} label={readableCode(t.status)} /></TableCell>
              <TableCell align="right"><HistoryButton types={['AR_REMITTANCE_TRANSFER']} refs={[t.id]} title={`Transfer of ${fundName(t.fundCode)} collections`} /></TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={8}>No transfers yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {requesting && <TransferDialog collectingId={collecting} position={requesting} banks={(banks.data ?? []).filter((b) => b.fundCode === requesting.fundCode && b.id !== collecting)}
        onClose={() => setRequesting(null)} />}
    </>
  )
}

function TransferDialog({ collectingId, position, banks, onClose }: { collectingId: string; position: FundPosition; banks: BankAccount[]; onClose: () => void }) {
  const fundName = useFundNames()
  const [f, setF] = useState({ fundAccountId: banks[0]?.id ?? '', amount: position.available.toFixed(2), transferDate: today(), reference: '' })
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const request = useAction(() => api('/api/v1/ar/transfers', { method: 'POST', body: { collectingAccountId: collectingId, ...f } }),
    [['fund-positions'], ['allocated-transfers']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Transfer {fundName(position.fundCode)} collections</DialogTitle>
      <DialogContent>
        <ErrorAlert error={request.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          {banks.length === 0 && <Alert severity="warning">There is no other active {fundName(position.fundCode)} bank account to transfer to.</Alert>}
          <PickField label={`${fundName(position.fundCode)} account`} value={f.fundAccountId} onChange={set('fundAccountId')} required>
            {banks.map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName}</MenuItem>)}
          </PickField>
          <TextField label="Amount" value={f.amount} onChange={set('amount')} required helperText={`At most ${peso(position.available)} (TOR 25.1.7)`}
            slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
          <TextField type="date" label="Transfer date" value={f.transferDate} onChange={set('transferDate')} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Bank reference" value={f.reference} onChange={set('reference')} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={request.isPending || !f.fundAccountId || !f.amount} onClick={() => request.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function WriteOffs() {
  const list = useQuery({ queryKey: ['ar-write-offs'], queryFn: () => api<ArWriteOff[]>('/api/v1/ar/write-offs') })
  return (
    <>
      <Alert severity="info" sx={{ mb: 2 }}>
        Request a write-off from an agent's ledger (Agents tab). Only a residual balance up to the approved limit (the write-off policy's
        residual balance limit, or the write-off threshold setting when the policy sets none) can be written off, and only after a supervisor
        approves it. Dormant receivables are written off through Write-off requests.
      </Alert>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Write-offs">
        <TableHead><TableRow><TableCell>Requested</TableCell><TableCell>Agency</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Threshold</TableCell><TableCell>Reason</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((w) => (
            <TableRow key={w.id}>
              <TableCell>{formatDate(w.requestedAt.slice(0, 10))}</TableCell><TableCell>{w.agencyCode} · {w.agencyName}</TableCell>
              <TableCell align="right">{peso(w.amount)}</TableCell><TableCell align="right">{peso(w.threshold)}</TableCell><TableCell>{w.reason}</TableCell>
              <TableCell><Chip size="small" color={w.status === 'POSTED' ? 'success' : w.status === 'PENDING' ? 'warning' : 'default'} label={readableCode(w.status)} /></TableCell>
              <TableCell align="right"><HistoryButton types={['AR_WRITE_OFF']} refs={[w.id]} title={`Write-off for ${w.agencyCode}`} /></TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={7}>No write-offs.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}
