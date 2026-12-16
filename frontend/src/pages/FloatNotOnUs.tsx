import {
  Alert,
  Box,
  Button,
  Chip,
  Collapse,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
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
import { useQuery } from '@tanstack/react-query'
import { useRef, useState } from 'react'
import { Link } from 'react-router'
import { api } from '../api/client'
import type { BankAccount } from '../api/types'
import { ErrorAlert, formatDate, today, useAction } from '../app/components'
import { DrillAmount } from '../app/Drilldown'
import { ExportMenu } from '../app/ExportMenu'
import { UnitCodeField } from '../app/lookups'
import { PickField } from '../app/PickField'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

// Increment 183 (TOR 25.1.10, CL-028): float and Not-on-Us transactions of agents' remittances, under the approved
// definitions (ar.float-policy) or their demo placeholder.

export interface FloatChannel {
  paymentMode: string
  name: string
  instrument: string
  onUs: string
  clearingDays: number
  confirm: boolean
}

export interface FloatTransaction {
  id: string
  bankRef: string
  remittanceDate: string
  bankAccountCode: string
  depositoryBank: string
  agencyCode: string
  agencyName: string | null
  areaCode: string | null
  areaName: string | null
  branchCode: string | null
  branchName: string | null
  paymentMode: string
  channelName: string
  instrument: string
  draweeBank: string | null
  checkNo: string | null
  notOnUs: boolean
  onUsBasis: string
  clearingDays: number
  confirm: boolean
  availableOn: string
  clearing: 'IN_FLOAT' | 'OVERDUE' | 'CLEARED' | 'RETURNED'
  clearedOn: string | null
  daysInFloat: number
  ageing: string | null
  amount: number
  remittanceStatus: string
  clearingRecord: string | null
  returnReason: string | null
  note: string | null
  groupKey: string
}

export interface FloatGroup {
  key: string
  label: string
  count: number
  amount: number
  onUsCount: number
  onUs: number
  notOnUsCount: number
  notOnUs: number
  floatCount: number
  inFloat: number
  overdue: number
  cleared: number
  returnedCount: number
  returned: number
  notOnUsInFloat: number
  ageing: number[]
  maxDaysInFloat: number
}

export interface FloatReport {
  from: string
  to: string
  asOf: string
  groupBy: string
  definitions: {
    basis: string
    placeholder: boolean
    versionId: string | null
    effectiveFrom: string | null
    checkClearingDays: number
    onUsCheckClearingDays: number
    channels: FloatChannel[]
    ageingLabels: string[]
  }
  groups: FloatGroup[]
  total: FloatGroup
  transactions: FloatTransaction[]
}

export const GROUP_BY: { value: string; label: string }[] = [
  { value: 'CHANNEL', label: 'Channel (mode of payment)' },
  { value: 'ON_US', label: 'On-us or Not-on-Us' },
  { value: 'BANK', label: 'Depository bank account' },
  { value: 'AREA', label: 'Area' },
  { value: 'BRANCH', label: 'Branch' },
  { value: 'DATE', label: 'Remittance date' },
]

const INSTRUMENT: Record<string, string> = { CASH: 'Cash', CHECK: 'Check', EPAY: 'Electronic payment', OTHER: 'Other' }
const PAID_THROUGH: Record<string, string> = { DEPOSITORY: 'Depository bank (on-us)', OTHER_BANK: 'Another bank (Not-on-Us)', DRAWEE: "As the check's drawee bank" }

/** The clearing status in words (never the code). */
export function clearingLabel(t: Pick<FloatTransaction, 'clearing' | 'clearedOn' | 'availableOn'>): string {
  switch (t.clearing) {
    case 'IN_FLOAT': return `In float, clears ${formatDate(t.availableOn)}`
    case 'OVERDUE': return `In float, past its clearing date ${formatDate(t.availableOn)}`
    case 'CLEARED': return `Cleared ${formatDate(t.clearedOn)}`
    case 'RETURNED': return `Returned ${formatDate(t.clearedOn)}`
  }
}

const CLEARING_COLOR = { IN_FLOAT: 'info', OVERDUE: 'warning', CLEARED: 'success', RETURNED: 'error' } as const

/** Which transactions a clicked amount stands for. */
export type DrillPart = 'all' | 'onUs' | 'notOnUs' | 'float' | 'overdue' | 'cleared' | 'returned' | `ageing:${number}`

export function drillRows(rows: FloatTransaction[], groupKey: string | null, part: DrillPart, ageingLabels: string[]): FloatTransaction[] {
  return rows.filter((t) => (groupKey === null || t.groupKey === groupKey) && (() => {
    switch (part) {
      case 'all': return true
      case 'onUs': return !t.notOnUs
      case 'notOnUs': return t.notOnUs
      case 'float': return t.clearing === 'IN_FLOAT'
      case 'overdue': return t.clearing === 'OVERDUE'
      case 'cleared': return t.clearing === 'CLEARED'
      case 'returned': return t.clearing === 'RETURNED'
      default: return t.ageing === ageingLabels[Number(part.slice(7))]
    }
  })())
}

const PART_LABEL: Record<string, string> = {
  all: 'All remittances', onUs: 'On-us', notOnUs: 'Not-on-Us', float: 'In float', overdue: 'In float past the clearing date', cleared: 'Cleared', returned: 'Returned',
}

export function FloatNotOnUsTab() {
  const [f, setF] = useState(() => {
    const to = today()
    const d = new Date(to + 'T00:00:00')
    d.setDate(d.getDate() - 6)
    const from = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
    return { from, to, asOf: '', groupBy: 'CHANNEL', bankAccount: '', paymentMode: '', area: '', branch: '', onUs: '', clearing: '' }
  })
  const [drill, setDrill] = useState<{ key: string | null; label: string; part: DrillPart } | null>(null)
  const [showDefinitions, setShowDefinitions] = useState(false)
  const q = new URLSearchParams(Object.entries(f).filter(([, v]) => v !== '')).toString()
  const report = useQuery({ queryKey: ['ar-float-report', q], queryFn: () => api<FloatReport>(`/api/v1/ar/float-report?${q}`) })
  const banks = useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') })
  const r = report.data
  const set = (k: keyof typeof f) => (e: { target: { value: unknown } }) => setF({ ...f, [k]: String(e.target.value ?? '') })
  const amount = (g: FloatGroup, value: number, part: DrillPart, label: string, bold?: boolean) =>
    value === 0 ? <>{peso(0)}</> : <DrillAmount value={value} label={`${label} of ${g.label}`} bold={bold}
      onOpen={() => setDrill({ key: g.key === 'TOTAL' ? null : g.key, label: g.label, part })} />
  const row = (g: FloatGroup, total = false) => (
    <TableRow key={g.key} sx={total ? { '& td': { fontWeight: 700 } } : undefined}>
      <TableCell>{g.label}</TableCell>
      <TableCell align="right">{g.count}</TableCell>
      <TableCell align="right">{amount(g, g.amount, 'all', 'All remittances', total)}</TableCell>
      <TableCell align="right">{amount(g, g.onUs, 'onUs', 'On-us', total)}</TableCell>
      <TableCell align="right">{amount(g, g.notOnUs, 'notOnUs', 'Not-on-Us', total)}</TableCell>
      <TableCell align="right">{amount(g, g.inFloat, 'float', 'In float', total)}</TableCell>
      <TableCell align="right">{amount(g, g.overdue, 'overdue', 'Past the clearing date', total)}</TableCell>
      <TableCell align="right">{amount(g, g.cleared, 'cleared', 'Cleared', total)}</TableCell>
      <TableCell align="right">{amount(g, g.returned, 'returned', 'Returned', total)}</TableCell>
      {g.ageing.map((a, i) => <TableCell key={i} align="right">{amount(g, a, `ageing:${i}`, r?.definitions.ageingLabels[i] ?? '', total)}</TableCell>)}
    </TableRow>
  )
  const bankAccounts = banks.data ?? []
  const groupName = GROUP_BY.find((g) => g.value === (r?.groupBy ?? f.groupBy))?.label ?? ''
  return (
    <>
      <Alert severity={r?.definitions.placeholder ? 'warning' : 'info'} sx={{ mb: 2 }}
        action={<Button size="small" onClick={() => setShowDefinitions(!showDefinitions)}>{showDefinitions ? 'Hide definitions' : 'Definitions'}</Button>}>
        <b>Float</b>: a remittance the depository bank has credited but that has not cleared yet (checks until the bank&apos;s clearing advice,
        e-payments until their settlement). <b>Not-on-Us</b>: paid through a bank other than the depository bank of the PCSO account it went into
        (a check drawn on another bank, an InstaPay or PESONet transfer).{' '}
        {r && (r.definitions.placeholder
          ? <>These are <b>demo definitions (placeholder)</b> until PCSO approves its own under Settings › AR and write-offs › Float and Not-on-Us definitions.</>
          : <>Approved definitions in force from {formatDate(r.definitions.effectiveFrom)}.</>)}
      </Alert>
      <Collapse in={showDefinitions && !!r}>
        {r && (
          <Box sx={{ mb: 2 }}>
            <Typography variant="body2" sx={{ mb: 1 }}>
              {r.definitions.basis}. Checks drawn on other banks clear in {r.definitions.checkClearingDays} banking day(s), checks drawn on the
              depository bank in {r.definitions.onUsCheckClearingDays}; banking days skip weekends and the approved holidays.
            </Typography>
            <Table size="small" aria-label="Float definitions by channel">
              <TableHead><TableRow><TableCell>Channel</TableCell><TableCell>Mode of payment in the bank&apos;s report</TableCell><TableCell>Instrument</TableCell>
                <TableCell>Paid through</TableCell><TableCell align="right">Clears in (banking days)</TableCell><TableCell>Float ends</TableCell></TableRow></TableHead>
              <TableBody>
                {r.definitions.channels.map((c) => (
                  <TableRow key={c.paymentMode}>
                    <TableCell>{c.name}</TableCell><TableCell>{c.paymentMode === '*' ? 'Any other' : c.paymentMode}</TableCell>
                    <TableCell>{INSTRUMENT[c.instrument] ?? c.instrument}</TableCell><TableCell>{PAID_THROUGH[c.onUs] ?? c.onUs}</TableCell>
                    <TableCell align="right">{c.clearingDays}</TableCell>
                    <TableCell>{c.confirm ? "When the bank's advice is recorded" : 'At the end of the clearing period'}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </Box>
        )}
      </Collapse>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField size="small" type="date" label="Remitted from" value={f.from} onChange={set('from')} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField size="small" type="date" label="to" value={f.to} onChange={set('to')} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField size="small" type="date" label="Status as of" value={f.asOf} onChange={set('asOf')} helperText={f.asOf ? '' : 'The last date'}
          slotProps={{ inputLabel: { shrink: true } }} />
        <PickField size="small" label="Summarise by" value={f.groupBy} onChange={set('groupBy')} sx={{ minWidth: 220 }}
          options={GROUP_BY} />
        <PickField size="small" label="Depository bank account" value={f.bankAccount} onChange={set('bankAccount')} sx={{ minWidth: 220 }}
          options={[{ value: '', label: 'All accounts' }, ...bankAccounts.map((b) => ({ value: b.code, label: `${b.code} · ${b.bankName}` }))]} />
        <PickField size="small" label="Channel" value={f.paymentMode} onChange={set('paymentMode')} sx={{ minWidth: 200 }}
          options={[{ value: '', label: 'All channels' }, ...(r?.definitions.channels ?? []).filter((c) => c.paymentMode !== '*').map((c) => ({ value: c.paymentMode, label: c.name }))]} />
        <UnitCodeField size="small" label="Area" value={f.area} onChange={set('area')} types={['AREA']} blank="All areas" sx={{ minWidth: 180 }} />
        <UnitCodeField size="small" label="Branch" value={f.branch} onChange={set('branch')} types={['BRANCH']} blank="All branches" sx={{ minWidth: 180 }} />
        <PickField size="small" label="Paid through" value={f.onUs} onChange={set('onUs')} sx={{ minWidth: 170 }}
          options={[{ value: '', label: 'Any bank' }, { value: 'ON_US', label: 'On-us' }, { value: 'NOT_ON_US', label: 'Not-on-Us' }]} />
        <PickField size="small" label="Clearing" value={f.clearing} onChange={set('clearing')} sx={{ minWidth: 190 }}
          options={[{ value: '', label: 'Any' }, { value: 'FLOAT', label: 'In float' }, { value: 'OVERDUE', label: 'In float past the clearing date' },
            { value: 'CLEARED', label: 'Cleared' }, { value: 'RETURNED', label: 'Returned' }]} />
        <ExportMenu title="Float and Not-on-Us transactions" subtitle={r ? `Remitted ${formatDate(r.from)} to ${formatDate(r.to)}, status as of ${formatDate(r.asOf)}, by ${groupName.toLowerCase()}` : undefined} />
      </Stack>
      <ErrorAlert error={report.error} />
      {r && (
        <>
          <Stack direction="row" sx={{ gap: 1, mb: 1, flexWrap: 'wrap' }}>
            <Chip label={`In float ${peso(r.total.inFloat + r.total.overdue)} (${r.total.floatCount})`} color={r.total.floatCount > 0 ? 'info' : 'default'} />
            <Chip label={`Not-on-Us ${peso(r.total.notOnUs)} (${r.total.notOnUsCount})`} />
            <Chip label={`Not-on-Us still in float ${peso(r.total.notOnUsInFloat)}`} />
            {r.total.overdue > 0 && <Chip color="warning" label={`Past the clearing date ${peso(r.total.overdue)}`} />}
            {r.total.returnedCount > 0 && <Chip color="error" label={`Returned ${peso(r.total.returned)} (${r.total.returnedCount})`} />}
            {r.total.floatCount > 0 && <Chip variant="outlined" label={`Longest in float: ${r.total.maxDaysInFloat} day(s)`} />}
          </Stack>
          <Table size="small" aria-label="Float and Not-on-Us summary">
            <TableHead>
              <TableRow>
                <TableCell>{groupName}</TableCell><TableCell align="right">Remittances</TableCell><TableCell align="right">Amount</TableCell>
                <TableCell align="right">On-us</TableCell><TableCell align="right">Not-on-Us</TableCell><TableCell align="right">In float</TableCell>
                <TableCell align="right">In float past clearing date</TableCell><TableCell align="right">Cleared</TableCell><TableCell align="right">Returned</TableCell>
                {r.definitions.ageingLabels.map((l) => <TableCell key={l} align="right">Float {l}</TableCell>)}
              </TableRow>
            </TableHead>
            <TableBody>
              {r.groups.map((g) => row(g))}
              {r.groups.length === 0 && <TableRow><TableCell colSpan={9 + r.definitions.ageingLabels.length}>No remittances match.</TableCell></TableRow>}
            </TableBody>
            <TableFooter>{row(r.total, true)}</TableFooter>
          </Table>
          <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
            Click an amount to see its remittances. The bank&apos;s clearing advices (drawee bank, cleared or returned) are recorded there.
            Returned checks are followed up as returned-check fees on the <Link to="/receivables?tab=penalties">Penalties and fees</Link> tab.
          </Typography>
        </>
      )}
      {drill && r && (
        <FloatTransactionsDialog title={`${drill.label}: ${PART_LABEL[drill.part] ?? `float ${r.definitions.ageingLabels[Number(drill.part.slice(7))]}`}`}
          rows={drillRows(r.transactions, drill.key, drill.part, r.definitions.ageingLabels)} asOf={r.asOf} onClose={() => setDrill(null)} />
      )}
    </>
  )
}

export function FloatTransactionsDialog({ title, rows, asOf, onClose }: { title: string; rows: FloatTransaction[]; asOf: string; onClose: () => void }) {
  const { can } = useSession()
  const content = useRef<HTMLDivElement>(null)
  const [recording, setRecording] = useState<FloatTransaction | null>(null)
  const total = rows.reduce((s, t) => s + t.amount, 0)
  return (
    <Dialog open onClose={onClose} maxWidth="xl" fullWidth>
      <DialogTitle>{title}</DialogTitle>
      <DialogContent ref={content}>
        <Stack direction="row" sx={{ mb: 1, alignItems: 'center' }}>
          <Typography variant="body2" color="text.secondary">Status as of {formatDate(asOf)} · {rows.length} remittance(s)</Typography>
          <Box sx={{ flexGrow: 1 }} />
          <ExportMenu size="small" title={`Float and Not-on-Us: ${title}`} subtitle={`Status as of ${formatDate(asOf)}`} scope={() => content.current} />
        </Stack>
        <Table size="small" aria-label="Remittances">
          <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Bank reference</TableCell><TableCell>Agency</TableCell><TableCell>Branch</TableCell>
            <TableCell>Depository account</TableCell><TableCell>Channel</TableCell><TableCell>Instrument</TableCell><TableCell>Drawn on / from</TableCell>
            <TableCell>On-us or Not-on-Us</TableCell><TableCell>Clearing</TableCell><TableCell align="right">Days in float</TableCell>
            <TableCell align="right">Amount</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {rows.map((t) => (
              <TableRow key={t.id}>
                <TableCell>{formatDate(t.remittanceDate)}</TableCell>
                <TableCell>{t.bankRef}</TableCell>
                <TableCell>{t.agencyCode}{t.agencyName ? ` · ${t.agencyName}` : ''}</TableCell>
                <TableCell>{t.branchName ?? t.branchCode ?? '—'}</TableCell>
                <TableCell>{t.bankAccountCode} · {t.depositoryBank}</TableCell>
                <TableCell>{t.channelName}</TableCell>
                <TableCell>{INSTRUMENT[t.instrument] ?? t.instrument}{t.checkNo ? ` no. ${t.checkNo}` : ''}</TableCell>
                <TableCell>{t.draweeBank ?? '—'}</TableCell>
                <TableCell title={t.onUsBasis}>{t.notOnUs ? 'Not-on-Us' : 'On-us'}<Typography variant="caption" color="text.secondary" sx={{ display: 'block' }}>{t.onUsBasis}</Typography></TableCell>
                <TableCell>
                  <Chip size="small" color={CLEARING_COLOR[t.clearing]} label={clearingLabel(t)} />
                  {t.returnReason && <Typography variant="caption" sx={{ display: 'block' }}>{t.returnReason}</Typography>}
                </TableCell>
                <TableCell align="right">{t.clearing === 'CLEARED' || t.clearing === 'RETURNED' ? t.daysInFloat : <b>{t.daysInFloat}</b>}</TableCell>
                <TableCell align="right">{peso(t.amount)}</TableCell>
                <TableCell>{can('ar:remittance:upload') && <Button size="small" onClick={() => setRecording(t)}>Bank advice…</Button>}</TableCell>
              </TableRow>
            ))}
            {rows.length === 0 && <TableRow><TableCell colSpan={13}>No remittances.</TableCell></TableRow>}
          </TableBody>
          <TableFooter><TableRow><TableCell colSpan={11}>Total</TableCell><TableCell align="right">{peso(total)}</TableCell><TableCell /></TableRow></TableFooter>
        </Table>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
      {recording && <ClearingDialog remittance={recording} onClose={(done) => { setRecording(null); if (done) onClose() }} />}
    </Dialog>
  )
}

function ClearingDialog({ remittance, onClose }: { remittance: FloatTransaction; onClose: (done: boolean) => void }) {
  const [c, setC] = useState({
    instrument: remittance.instrument === 'CHECK' ? 'CHECK' : '', draweeBank: remittance.draweeBank ?? '', checkNo: remittance.checkNo ?? '',
    status: remittance.clearingRecord ?? 'PENDING', statusDate: remittance.clearedOn && remittance.clearingRecord ? remittance.clearedOn : today(),
    returnReason: remittance.returnReason ?? '', note: '',
  })
  const save = useAction(() => api(`/api/v1/ar/remittances/${remittance.id}/clearing`, {
    method: 'POST', body: { ...c, statusDate: c.status === 'PENDING' ? null : c.statusDate },
  }), [['ar-float-report']])
  return (
    <Dialog open onClose={() => onClose(false)} fullWidth maxWidth="sm">
      <DialogTitle>Bank&apos;s clearing advice: {remittance.bankRef}</DialogTitle>
      <DialogContent>
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Typography variant="body2">{remittance.agencyCode} · {peso(remittance.amount)} · {remittance.channelName}, {formatDate(remittance.remittanceDate)}</Typography>
          <ErrorAlert error={save.error} />
          <PickField label="Paid by" value={c.instrument} onChange={(e) => setC({ ...c, instrument: String(e.target.value) })}
            options={[{ value: '', label: `As the channel says (${(INSTRUMENT[remittance.instrument] ?? '').toLowerCase()})` }, { value: 'CASH', label: 'Cash' },
              { value: 'CHECK', label: 'Check' }, { value: 'EPAY', label: 'Electronic payment' }, { value: 'OTHER', label: 'Other' }]} />
          <TextField label="Drawn on / transferred from (bank)" value={c.draweeBank} onChange={(e) => setC({ ...c, draweeBank: e.target.value })}
            helperText={`The same bank as the depository (${remittance.depositoryBank}) makes it on-us`} />
          <TextField label="Check number" value={c.checkNo} onChange={(e) => setC({ ...c, checkNo: e.target.value })} />
          <PickField label="Bank's advice" value={c.status} onChange={(e) => setC({ ...c, status: String(e.target.value) })}
            options={[{ value: 'PENDING', label: 'Not yet received' }, { value: 'CLEARED', label: 'Cleared' }, { value: 'RETURNED', label: 'Returned (dishonoured)' }]} />
          {c.status !== 'PENDING' && <TextField type="date" label={c.status === 'CLEARED' ? 'Cleared on' : 'Returned on'} value={c.statusDate}
            onChange={(e) => setC({ ...c, statusDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />}
          {c.status === 'RETURNED' && <TextField label="Reason for the return" value={c.returnReason} onChange={(e) => setC({ ...c, returnReason: e.target.value })}
            placeholder="e.g. drawn against insufficient funds" />}
          <TextField label="Source or remarks" value={c.note} onChange={(e) => setC({ ...c, note: e.target.value })} placeholder="e.g. the bank's clearing advice of today" />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={() => onClose(false)}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending} onClick={() => save.mutate(undefined, { onSuccess: () => onClose(true) })}>Record</Button>
      </DialogActions>
    </Dialog>
  )
}
