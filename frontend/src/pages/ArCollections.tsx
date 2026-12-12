import {
  Alert,
  Box,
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
  Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api, upload } from '../api/client'
import type { Agent, ArLetter, CollectionCase, FeeCharge, LetterBatch, LetterTemplate, PenaltyAssessment, PenaltyRule } from '../api/types'
import { ErrorAlert, ReasonDialog, formatDate, readableCode, today, useAction } from '../app/components'
import { useFundNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'
import { AgentField, EmployeeField, UnitCodeField } from '../app/lookups'

/** Collection activity types; garnishment and legal endorsement need the legal permission (shown only to holders). */
export const ACTION_TYPES: { value: string; label: string; legal?: boolean }[] = [
  { value: 'CALL', label: 'Call' },
  { value: 'VISIT', label: 'Visit' },
  { value: 'LETTER', label: 'Letter' },
  { value: 'PAYMENT_ARRANGEMENT', label: 'Payment arrangement' },
  { value: 'WAGE_GARNISHMENT', label: 'Wage garnishment', legal: true },
  { value: 'BANK_GARNISHMENT', label: 'Bank garnishment', legal: true },
  { value: 'LEGAL_ENDORSEMENT', label: 'Endorse for legal action', legal: true },
  { value: 'OTHER', label: 'Other' },
]

export function actionTypesFor(canLegal: boolean) {
  return ACTION_TYPES.filter((t) => canLegal || !t.legal)
}

/** How a penalty or fee rule reads to a person. */
export function describeRule(r: PenaltyRule): string {
  const how = r.method === 'FIXED' ? peso(r.amount ?? 0) : r.method === 'PERCENT_OF_OPEN' ? `${(r.rate ?? 0) * 100}% of the open amount` : 'amount entered'
  return r.kind === 'OVERDUE' ? `${how}, once, after ${r.graceDays} days` : `${how}, on request`
}

const STATUS_COLOR: Record<string, 'default' | 'success' | 'warning' | 'error' | 'info'> = {
  DRAFT: 'info', PENDING_RELEASE: 'warning', PENDING: 'warning', RELEASED: 'success', POSTED: 'success', REJECTED: 'error', DISCARDED: 'default',
  WITHDRAWN: 'default', OPEN: 'info', LEGAL: 'error', CLOSED: 'default',
}

export function PenaltiesAndFees() {
  const { can } = useSession()
  const fundName = useFundNames()
  const rules = useQuery({ queryKey: ['penalty-rules'], queryFn: () => api<PenaltyRule[]>('/api/v1/ar/penalty-rules') })
  const fees = useQuery({ queryKey: ['ar-fees'], queryFn: () => api<FeeCharge[]>('/api/v1/ar/fees') })
  const [asOf, setAsOf] = useState(today())
  const preview = useQuery({ queryKey: ['penalty-preview', asOf], enabled: can('ar:penalty:assess'),
    queryFn: () => api<PenaltyAssessment>(`/api/v1/ar/penalties/preview?asOf=${asOf}`) })
  const assess = useAction(() => api<PenaltyAssessment>('/api/v1/ar/penalties/assess', { method: 'POST', body: { asOf } }),
    [['penalty-preview'], ['ar-balance'], ['agent-ledger']])
  const [charging, setCharging] = useState(false)
  return (
    <>
      <Alert severity="info" sx={{ mb: 2 }}>
        Penalties and fees follow the approved penalty rules (Administration › Configuration, changed with maker-checker). A charge becomes
        an open receivable of the agent, paid by remittances like any other.
      </Alert>
      <ErrorAlert error={rules.error ?? fees.error} />
      <Typography variant="subtitle2">Rules in force</Typography>
      <Table size="small" aria-label="Penalty rules" sx={{ mb: 3 }}>
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Name</TableCell><TableCell>Charge</TableCell><TableCell>Owed to</TableCell></TableRow></TableHead>
        <TableBody>
          {(rules.data ?? []).map((r) => (
            <TableRow key={r.code}><TableCell>{r.code}</TableCell><TableCell>{r.name}</TableCell><TableCell>{describeRule(r)}</TableCell><TableCell>{r.fund} / {r.category}</TableCell></TableRow>
          ))}
          {rules.data?.length === 0 && <TableRow><TableCell colSpan={4}>PCSO has not approved penalty or fee rules yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {can('ar:penalty:assess') && (
        <>
          <Stack direction="row" sx={{ gap: 2, mb: 1, alignItems: 'center' }}>
            <Typography variant="subtitle2">Penalties due</Typography>
            <TextField type="date" size="small" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
            <Button variant="contained" disabled={assess.isPending || !preview.data?.rows.length} onClick={() => assess.mutate(undefined)}>
              Assess {preview.data ? peso(preview.data.total) : ''}
            </Button>
          </Stack>
          <ErrorAlert error={preview.error ?? assess.error} />
          {assess.data && <Alert severity="success" sx={{ mb: 1 }}>{assess.data.rows.length} penalties charged, {peso(assess.data.total)}.</Alert>}
          <Table size="small" aria-label="Penalties due" sx={{ mb: 3 }}>
            <TableHead><TableRow><TableCell>Agency</TableCell><TableCell>Sales of</TableCell><TableCell>Game</TableCell><TableCell>Fund / category</TableCell><TableCell align="right">Open</TableCell><TableCell>Rule</TableCell><TableCell align="right">Charge</TableCell></TableRow></TableHead>
            <TableBody>
              {(preview.data?.rows ?? []).map((r, i) => (
                <TableRow key={i}>
                  <TableCell>{r.agencyCode} · {r.agencyName}</TableCell><TableCell>{formatDate(r.salesDate)}</TableCell><TableCell>{r.gameCode}</TableCell>
                  <TableCell>{fundName(r.fundCode)} / {r.category}</TableCell><TableCell align="right">{peso(r.open)}</TableCell><TableCell>{r.ruleCode}</TableCell>
                  <TableCell align="right">{peso(r.charge)}</TableCell>
                </TableRow>
              ))}
              {preview.data?.rows.length === 0 && <TableRow><TableCell colSpan={7}>No penalty is due on this date.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
      <Stack direction="row" sx={{ gap: 2, mb: 1, alignItems: 'center' }}>
        <Typography variant="subtitle2">Fees</Typography>
        {can('ar:fee:request') && <Button size="small" onClick={() => setCharging(true)}>Charge a fee…</Button>}
      </Stack>
      <Table size="small" aria-label="Fees">
        <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Agency</TableCell><TableCell>Fee</TableCell><TableCell align="right">Amount</TableCell><TableCell>Reason</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(fees.data ?? []).map((f) => (
            <TableRow key={f.id}>
              <TableCell>{formatDate(f.chargeDate)}</TableCell><TableCell>{f.agencyCode} · {f.agencyName}</TableCell><TableCell>{f.ruleCode}</TableCell>
              <TableCell align="right">{peso(f.amount)}</TableCell><TableCell>{f.reason}</TableCell>
              <TableCell><Chip size="small" color={STATUS_COLOR[f.status] ?? 'default'} label={readableCode(f.status)} /></TableCell>
            </TableRow>
          ))}
          {fees.data?.length === 0 && <TableRow><TableCell colSpan={6}>No fees charged.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {charging && <FeeDialog rules={(rules.data ?? []).filter((r) => r.kind === 'MANUAL')} onClose={() => setCharging(false)} />}
    </>
  )
}

function FeeDialog({ rules, onClose }: { rules: PenaltyRule[]; onClose: () => void }) {
  const agents = useQuery({ queryKey: ['agents', ''], queryFn: () => api<Agent[]>('/api/v1/ar/agents') })
  const [f, setF] = useState({ agentId: '', ruleCode: rules[0]?.code ?? '', amount: '', reason: '' })
  const rule = rules.find((r) => r.code === f.ruleCode)
  const save = useAction(() => api('/api/v1/ar/fees', { method: 'POST', body: { ...f, amount: f.amount || null } }), [['ar-fees']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Charge a fee</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          {rules.length === 0 && <Alert severity="warning">There is no approved fee rule charged on request (the penalty rules in Administration › Configuration).</Alert>}
          <PickField label="Agency" value={f.agentId} onChange={(e) => setF({ ...f, agentId: e.target.value })} required>
            {(agents.data ?? []).map((a) => <MenuItem key={a.id} value={a.id}>{a.agencyCode} · {a.agencyName}</MenuItem>)}
          </PickField>
          <PickField label="Fee" value={f.ruleCode} onChange={(e) => setF({ ...f, ruleCode: e.target.value })} required
            helperText={rule ? describeRule(rule) : undefined}>
            {rules.map((r) => <MenuItem key={r.code} value={r.code}>{r.code} · {r.name}</MenuItem>)}
          </PickField>
          {rule && rule.method !== 'FIXED' && <TextField label="Amount" value={f.amount} onChange={(e) => setF({ ...f, amount: e.target.value })} required />}
          <TextField label="Reason" value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} required multiline />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.agentId || !f.ruleCode || !f.reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>
          Submit for approval
        </Button>
      </DialogActions>
    </Dialog>
  )
}

export function Letters() {
  const { can } = useSession()
  const batches = useQuery({ queryKey: ['letter-batches'], queryFn: () => api<LetterBatch[]>('/api/v1/ar/letter-batches') })
  const templates = useQuery({ queryKey: ['letter-templates'], queryFn: () => api<LetterTemplate[]>('/api/v1/ar/letter-templates') })
  const [debtorType, setDebtorType] = useState('AGENT')
  const [asOf, setAsOf] = useState(today())
  const [open, setOpen] = useState<string | null>(null)
  const [demanding, setDemanding] = useState(false)
  const dunning = useAction(() => api<LetterBatch>('/api/v1/ar/letter-batches/dunning', { method: 'POST', body: { debtorType, asOf } }), [['letter-batches']])
  return (
    <>
      <Alert severity="info" sx={{ mb: 2 }}>
        Letters use the approved letter templates (Administration › Configuration). A batch is drafted, reviewed (letters can be discarded) and released
        only after a supervisor authorizes it; each letter is numbered on release.
      </Alert>
      <ErrorAlert error={batches.error ?? templates.error ?? dunning.error} />
      {can('ar:letter:generate') && (
        <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
          <PickField size="small" label="To" value={debtorType} onChange={(e) => setDebtorType(e.target.value)} sx={{ minWidth: 140 }}>
            <MenuItem value="AGENT">Agents</MenuItem><MenuItem value="EMPLOYEE">Employees</MenuItem>
          </PickField>
          <TextField type="date" size="small" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <Button variant="contained" disabled={dunning.isPending} onClick={() => dunning.mutate(undefined, { onSuccess: (b) => setOpen(b.id) })}>Draft dunning letters</Button>
          <Button onClick={() => setDemanding(true)}>Draft demand letters…</Button>
        </Stack>
      )}
      <Table size="small" aria-label="Letter batches">
        <TableHead><TableRow><TableCell>Drafted</TableCell><TableCell>Kind</TableCell><TableCell>To</TableCell><TableCell>As of</TableCell><TableCell>Criteria</TableCell><TableCell align="right">Letters</TableCell><TableCell align="right">Amount due</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(batches.data ?? []).map((b) => (
            <TableRow key={b.id}>
              <TableCell>{formatDate(b.createdAt.slice(0, 10))}</TableCell><TableCell>{b.kind === 'DUNNING' ? 'Dunning' : b.kind === 'DEMAND' ? 'Demand' : readableCode(b.kind)}</TableCell><TableCell>{b.debtorType.toLowerCase()}s</TableCell>
              <TableCell>{formatDate(b.asOf)}</TableCell><TableCell>{b.criteria}</TableCell><TableCell align="right">{b.letters}{b.discarded ? ` (+${b.discarded} discarded)` : ''}</TableCell>
              <TableCell align="right">{peso(b.amountDue)}</TableCell>
              <TableCell><Chip size="small" color={STATUS_COLOR[b.status] ?? 'default'} label={readableCode(b.status)} /></TableCell>
              <TableCell align="right"><Button size="small" onClick={() => setOpen(b.id)}>Open</Button></TableCell>
            </TableRow>
          ))}
          {batches.data?.length === 0 && <TableRow><TableCell colSpan={9}>No letters yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {open && <BatchDialog id={open} onClose={() => setOpen(null)} />}
      {demanding && <DemandDialog templates={(templates.data ?? []).filter((t) => t.kind === 'DEMAND')} onCreated={(id) => { setDemanding(false); setOpen(id) }}
        onClose={() => setDemanding(false)} />}
    </>
  )
}

function DemandDialog({ templates, onCreated, onClose }: { templates: LetterTemplate[]; onCreated: (id: string) => void; onClose: () => void }) {
  const [f, setF] = useState({ templateCode: templates[0]?.code ?? '', minAmount: '', oldestFrom: '', oldestTo: '', orgUnitCode: '' })
  const template = templates.find((t) => t.code === f.templateCode)
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const save = useAction(() => api<LetterBatch>('/api/v1/ar/letter-batches/demand', { method: 'POST', body: {
    debtorType: template?.debtorType, templateCode: f.templateCode, minAmount: f.minAmount || null, oldestFrom: f.oldestFrom || null,
    oldestTo: f.oldestTo || null, orgUnitCode: f.orgUnitCode || null } }), [['letter-batches']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Draft demand letters</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          {templates.length === 0 && <Alert severity="warning">There is no approved demand letter template (Administration › Configuration).</Alert>}
          <PickField label="Template" value={f.templateCode} onChange={set('templateCode')} required>
            {templates.map((t) => <MenuItem key={t.code} value={t.code}>{t.code} · {t.name} (to {t.debtorType.toLowerCase()}s)</MenuItem>)}
          </PickField>
          <TextField label="Owing at least" value={f.minAmount} onChange={set('minAmount')} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField type="date" label="Oldest debt from" value={f.oldestFrom} onChange={set('oldestFrom')} sx={{ flex: 1 }} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField type="date" label="to" value={f.oldestTo} onChange={set('oldestTo')} sx={{ flex: 1 }} slotProps={{ inputLabel: { shrink: true } }} />
          </Stack>
          <UnitCodeField label="Under office" blank="All offices" value={f.orgUnitCode} onChange={set('orgUnitCode')} helperText="An area, region or branch" />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !template} onClick={() => save.mutate(undefined, { onSuccess: (b) => onCreated(b.id) })}>Draft</Button>
      </DialogActions>
    </Dialog>
  )
}

function BatchDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const { can } = useSession()
  const batch = useQuery({ queryKey: ['letter-batch', id], queryFn: () => api<LetterBatch>(`/api/v1/ar/letter-batches/${id}`) })
  const keys = [['letter-batch', id], ['letter-batches']]
  const discard = useAction((letterId: string) => api(`/api/v1/ar/letters/${letterId}/discard`, { method: 'POST', body: {} }), keys)
  const submit = useAction(() => api(`/api/v1/ar/letter-batches/${id}/submit`, { method: 'POST', body: {} }), keys)
  const [reading, setReading] = useState<ArLetter | null>(null)
  const b = batch.data
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{b ? `${b.kind === 'DUNNING' ? 'Dunning' : 'Demand'} letters to ${b.debtorType.toLowerCase()}s, as of ${b.asOf}` : 'Letters'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={batch.error ?? discard.error ?? submit.error} />
        {b?.status === 'PENDING_RELEASE' && <Alert severity="warning" sx={{ mb: 1 }}>Waiting for release authorization under Approvals.</Alert>}
        <Table size="small" aria-label="Letters">
          <TableHead><TableRow><TableCell>No.</TableCell><TableCell>Debtor</TableCell><TableCell>Template</TableCell><TableCell align="right">Amount due</TableCell><TableCell>Oldest</TableCell><TableCell align="right">Days</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {(b?.items ?? []).map((l) => (
              <TableRow key={l.id}>
                <TableCell sx={{ fontFamily: 'monospace' }}>{l.letterNo ?? '—'}</TableCell><TableCell>{l.debtorCode} · {l.debtorName}</TableCell><TableCell>{l.templateCode}</TableCell>
                <TableCell align="right">{peso(l.amountDue)}</TableCell><TableCell>{formatDate(l.oldestDate)}</TableCell><TableCell align="right">{l.daysOverdue}</TableCell>
                <TableCell><Chip size="small" color={STATUS_COLOR[l.status] ?? 'default'} label={readableCode(l.status)} /></TableCell>
                <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                  <Button size="small" onClick={() => setReading(l)}>{l.status === 'RELEASED' ? 'Print' : 'Read'}</Button>
                  {b?.status === 'DRAFT' && l.status === 'DRAFT' && can('ar:letter:generate') && <Button size="small" color="error" onClick={() => discard.mutate(l.id)}>Discard</Button>}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions>
        {b?.status === 'DRAFT' && can('ar:letter:generate') && <Button variant="contained" disabled={submit.isPending} onClick={() => submit.mutate(undefined)}>Submit for release</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {reading && <LetterDialog letter={reading} onClose={() => setReading(null)} />}
    </Dialog>
  )
}

function LetterDialog({ letter, onClose }: { letter: ArLetter; onClose: () => void }) {
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{letter.letterNo ?? 'Draft'} · {letter.subject}</DialogTitle>
      <DialogContent>
        {letter.status !== 'RELEASED' && <Alert severity="info" sx={{ mb: 2 }}>Draft: the letter number is filled in on release.</Alert>}
        <Box className="printable-letter" sx={{ whiteSpace: 'pre-wrap', fontFamily: 'serif', p: 2, border: 1, borderColor: 'divider' }}>
          <Typography variant="body2" sx={{ mb: 2 }}>{letter.debtorName} ({letter.debtorCode})</Typography>
          <Typography variant="subtitle1" sx={{ mb: 2, fontWeight: 600 }}>{letter.subject}</Typography>
          {letter.body}
        </Box>
      </DialogContent>
      <DialogActions>
        {letter.status === 'RELEASED' && <Button onClick={() => window.print()}>Print</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
    </Dialog>
  )
}

export function Cases() {
  const { can } = useSession()
  const cases = useQuery({ queryKey: ['collection-cases'], queryFn: () => api<CollectionCase[]>('/api/v1/ar/collection-cases') })
  const [openId, setOpenId] = useState<string | null>(null)
  const [opening, setOpening] = useState(false)
  return (
    <>
      <ErrorAlert error={cases.error} />
      {can('ar:collection:manage') && <Button sx={{ mb: 1 }} variant="contained" onClick={() => setOpening(true)}>Open a case</Button>}
      <Table size="small" aria-label="Collection cases">
        <TableHead><TableRow><TableCell>Opened</TableCell><TableCell>Debtor</TableCell><TableCell align="right">Owes</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(cases.data ?? []).map((c) => (
            <TableRow key={c.id}>
              <TableCell>{formatDate(c.openedAt.slice(0, 10))}</TableCell><TableCell>{c.debtorType.toLowerCase()} {c.debtorCode} · {c.debtorName}</TableCell>
              <TableCell align="right">{peso(c.balance)}</TableCell>
              <TableCell><Chip size="small" color={STATUS_COLOR[c.status] ?? 'default'} label={c.status === 'LEGAL' ? 'Under legal action' : readableCode(c.status)} /></TableCell>
              <TableCell align="right"><Button size="small" onClick={() => setOpenId(c.id)}>Open</Button></TableCell>
            </TableRow>
          ))}
          {cases.data?.length === 0 && <TableRow><TableCell colSpan={5}>No collection cases.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {opening && <OpenCaseDialog onOpened={(id) => { setOpening(false); setOpenId(id) }} onClose={() => setOpening(false)} />}
      {openId && <CaseDialog id={openId} onClose={() => setOpenId(null)} />}
    </>
  )
}

function OpenCaseDialog({ onOpened, onClose }: { onOpened: (id: string) => void; onClose: () => void }) {
  const [f, setF] = useState({ debtorType: 'AGENT', debtorCode: '' })
  const save = useAction(() => api<CollectionCase>('/api/v1/ar/collection-cases', { method: 'POST', body: f }), [['collection-cases']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>Open a collection case</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField label="Debtor" value={f.debtorType} onChange={(e) => setF({ ...f, debtorType: e.target.value })}>
            <MenuItem value="AGENT">Agent</MenuItem><MenuItem value="EMPLOYEE">Employee</MenuItem>
          </PickField>
          {f.debtorType === 'AGENT'
            ? <AgentField label="Agent" value={f.debtorCode} onChange={(e) => setF({ ...f, debtorCode: e.target.value })} required />
            : <EmployeeField label="Employee" value={f.debtorCode} onChange={(e) => setF({ ...f, debtorCode: e.target.value })} required />}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.debtorCode.trim()} onClick={() => save.mutate(undefined, { onSuccess: (c) => onOpened(c.id) })}>Open</Button>
      </DialogActions>
    </Dialog>
  )
}

function CaseDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const { can } = useSession()
  const c = useQuery({ queryKey: ['collection-case', id], queryFn: () => api<CollectionCase>(`/api/v1/ar/collection-cases/${id}`) })
  const keys = [['collection-case', id], ['collection-cases']]
  const types = actionTypesFor(can('ar:collection:legal'))
  const [f, setF] = useState({ actionType: 'CALL', actionDate: today(), notes: '', amount: '', reference: '' })
  const [file, setFile] = useState<File | null>(null)
  const record = useAction(async () => {
    const after = await api<CollectionCase>(`/api/v1/ar/collection-cases/${id}/actions`, { method: 'POST', body: { ...f, amount: f.amount || null, reference: f.reference || null } })
    const recorded = after.actions.at(-1)
    if (file && recorded) {
      const form = new FormData()
      form.append('file', file)
      await upload(`/api/v1/ar/collection-actions/${recorded.id}/attachment`, form)
    }
    return after
  }, keys)
  const [closing, setClosing] = useState(false)
  const close = useAction((reason: string) => api(`/api/v1/ar/collection-cases/${id}/close`, { method: 'POST', body: { reason } }), keys)
  const d = c.data
  const canClose = d && d.status !== 'CLOSED' && can('ar:collection:manage') && (d.status !== 'LEGAL' || can('ar:collection:legal'))
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{d ? `Collection case · ${d.debtorCode} ${d.debtorName}` : 'Collection case'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={c.error ?? record.error} />
        {d && (
          <>
            <Stack direction="row" sx={{ gap: 1, mb: 2 }}>
              <Chip label={`Owes ${peso(d.balance)}`} color="primary" />
              <Chip label={d.status === 'LEGAL' ? 'Under legal action' : readableCode(d.status)} color={STATUS_COLOR[d.status] ?? 'default'} />
              {d.closeReason && <Chip label={`Closed: ${d.closeReason}`} />}
            </Stack>
            <Table size="small" aria-label="Collection activities" sx={{ mb: 2 }}>
              <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Activity</TableCell><TableCell>Notes</TableCell><TableCell align="right">Amount</TableCell><TableCell>Reference</TableCell><TableCell>Document</TableCell></TableRow></TableHead>
              <TableBody>
                {d.actions.map((a) => (
                  <TableRow key={a.id}>
                    <TableCell>{formatDate(a.actionDate)}</TableCell><TableCell>{ACTION_TYPES.find((t) => t.value === a.actionType)?.label ?? a.actionType}</TableCell>
                    <TableCell>{a.notes}</TableCell><TableCell align="right">{a.amount !== null ? peso(a.amount) : ''}</TableCell><TableCell>{a.reference}</TableCell>
                    <TableCell>{a.attachmentId && <a href={`/api/v1/attachments/${a.attachmentId}/content`}>{a.attachmentName}</a>}</TableCell>
                  </TableRow>
                ))}
                {d.actions.length === 0 && <TableRow><TableCell colSpan={6}>No activity recorded yet.</TableCell></TableRow>}
              </TableBody>
            </Table>
            {d.letters.length > 0 && <Typography variant="body2" sx={{ mb: 2 }}>Letters released: {d.letters.map((l) => `${l.letterNo} (${l.templateCode})`).join(', ')}</Typography>}
            {d.status !== 'CLOSED' && can('ar:collection:manage') && (
              <Stack sx={{ gap: 2, p: 2, border: 1, borderColor: 'divider', borderRadius: 1 }}>
                <Typography variant="subtitle2">Record an activity</Typography>
                <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
                  <PickField label="Activity" value={f.actionType} onChange={(e) => setF({ ...f, actionType: e.target.value })} sx={{ minWidth: 220 }}>
                    {types.map((t) => <MenuItem key={t.value} value={t.value}>{t.label}</MenuItem>)}
                  </PickField>
                  <TextField type="date" label="Date" value={f.actionDate} onChange={(e) => setF({ ...f, actionDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
                  <TextField label="Amount" value={f.amount} onChange={(e) => setF({ ...f, amount: e.target.value })} sx={{ width: 140 }} />
                  <TextField label="Reference (e.g. writ no.)" value={f.reference} onChange={(e) => setF({ ...f, reference: e.target.value })} />
                </Stack>
                <TextField label="Notes" value={f.notes} onChange={(e) => setF({ ...f, notes: e.target.value })} required multiline />
                <Stack direction="row" sx={{ gap: 2, alignItems: 'center' }}>
                  <Button component="label" variant="outlined">Supporting document<input hidden type="file" onChange={(e) => setFile(e.target.files?.[0] ?? null)} /></Button>
                  <Typography variant="body2">{file?.name ?? 'none'}</Typography>
                  <Box sx={{ flex: 1 }} />
                  <Button variant="contained" disabled={record.isPending || !f.notes.trim()}
                    onClick={() => record.mutate(undefined, { onSuccess: () => { setF({ ...f, notes: '', amount: '', reference: '' }); setFile(null) } })}>Record</Button>
                </Stack>
              </Stack>
            )}
          </>
        )}
      </DialogContent>
      <DialogActions>
        {canClose && <Button color="warning" onClick={() => setClosing(true)}>Close case…</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {closing && <ReasonDialog open title="Close the collection case" confirmLabel="Close case" busy={close.isPending} error={close.error}
        onConfirm={(r) => close.mutate(r, { onSuccess: () => setClosing(false) })} onClose={() => setClosing(false)} />}
    </Dialog>
  )
}
