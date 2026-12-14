import {
  Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import { ErrorAlert, formatDate, today, useAction } from '../app/components'
import { PickField } from '../app/PickField'
import { useFundNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

const MANAGE = 'rpt:statement:manage'
const APPROVE = 'rpt:statement:approve'

const num = (v: string) => (v.trim() === '' ? null : Number(v.replace(/,/g, '')))

const statusChip = (status: string) => (
  <Chip size="small" color={status === 'APPROVED' ? 'success' : status === 'REJECTED' ? 'error' : 'default'}
    label={status === 'APPROVED' ? 'Approved' : status === 'REJECTED' ? 'Disapproved' : 'Waiting for approval'} />
)

const LEVELS = [
  { value: '1', label: 'Level 1: quoted price in an active market' },
  { value: '2', label: 'Level 2: other observable inputs' },
  { value: '3', label: 'Level 3: unobservable inputs' },
]

// --- property: investment property, held for sale, revaluation, borrowing costs (PAS 16, 23, 40, PFRS 5) ---

interface AssetRow {
  id: string; propertyNo: string; description: string; classCode: string; className: string; kind: string; measurement: string; depreciable: boolean
  cost: number; bookValue: number; heldForSale: boolean; revaluationSurplus: number; status: string; fairValue: number | null; fairValueOn: string | null
  fairValueLevel: number | null
}
interface Measure {
  id: string; assetId: string; propertyNo: string; description: string; className: string; kind: string; date: string; carryingAmount: number | null
  fairValue: number | null; costsToSell: number | null; fairValueLevel: number | null; amount: number | null; profitEffect: number | null
  surplusChange: number | null; basis: string; status: string; journalNo: string | null; mine: boolean
}
interface Policy { id: string; classCode: string; className: string; measurement: string; reason: string; status: string; mine: boolean; preparedAt: string }

const MEASURE_KINDS: Record<string, string> = {
  HFS_CLASSIFY: 'Classify as held for sale (PFRS 5)',
  HFS_REMEASURE: 'Remeasure held for sale (PFRS 5)',
  HFS_DECLASSIFY: 'No longer held for sale (PFRS 5)',
  HFS_SALE: 'Sale of property held for sale (PFRS 5)',
  REVALUATION: 'Revaluation (PAS 16)',
  BORROWING_COST: 'Borrowing costs capitalised (PAS 23)',
  IP_FAIR_VALUE: 'Fair value of investment property (PAS 40)',
}

const KIND_LABEL: Record<string, string> = { PPE: 'Property, plant and equipment', INVESTMENT_PROP: 'Investment property', INTANGIBLE: 'Intangible asset' }

export function PropertyMeasureTab() {
  const { can } = useSession()
  const assets = useQuery({ queryKey: ['pfrs-fa-assets'], queryFn: () => api<AssetRow[]>('/api/v1/property/pfrs/assets') })
  const measures = useQuery({ queryKey: ['pfrs-fa-measures'], queryFn: () => api<Measure[]>('/api/v1/property/pfrs/measures') })
  const policies = useQuery({ queryKey: ['pfrs-fa-policies'], queryFn: () => api<Policy[]>('/api/v1/property/pfrs/class-policies') })
  const [filter, setFilter] = useState('ALL')
  const [proposing, setProposing] = useState<{ kind: string; asset?: AssetRow } | null>(null)
  const [policy, setPolicy] = useState(false)
  const keys = [['pfrs-fa-assets'], ['pfrs-fa-measures'], ['pfrs-fa-policies']]
  const approve = useAction((id: string) => api(`/api/v1/property/pfrs/measures/${id}/approve`, { method: 'POST' }), keys)
  const reject = useAction((id: string) => api(`/api/v1/property/pfrs/measures/${id}/reject`, { method: 'POST', body: { reason: 'Returned to the preparer' } }), keys)
  const approvePolicy = useAction((id: string) => api(`/api/v1/property/pfrs/class-policies/${id}/approve`, { method: 'POST' }), keys)
  const shown = (assets.data ?? []).filter((a) => filter === 'ALL' || (filter === 'HFS' ? a.heldForSale : filter === 'REVALUATION' ? a.measurement === 'REVALUATION' : a.kind === filter))
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2, maxWidth: 950 }}>
        Investment property is carried at cost and depreciated, with its fair value disclosed (PAS 40); it moves to or from PPE by reclassification under
        Property (PPE) when its use changes. Property held for sale is no longer depreciated and is carried at the lower of its carrying amount and fair value
        less costs to sell (PFRS 5). A class under the revaluation model is carried at fair value, the increase in the revaluation surplus (PAS 16). Borrowing
        costs on construction in progress are added to its cost (PAS 23). Each entry is prepared by one person and posted when another approves it.
      </Typography>
      {can(MANAGE) && (
        <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>
          <Button variant="contained" onClick={() => setProposing({ kind: 'HFS_CLASSIFY' })}>Prepare a measurement</Button>
          <Button onClick={() => setPolicy(true)}>Change a class's measurement model</Button>
        </Stack>
      )}
      <ErrorAlert error={assets.error ?? measures.error ?? approve.error ?? reject.error ?? approvePolicy.error} />
      <Typography variant="subtitle1">Waiting for approval and recent entries</Typography>
      <Table size="small" aria-label="Property measurements" sx={{ mb: 3 }}>
        <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Property</TableCell><TableCell>Entry</TableCell><TableCell align="right">Carrying amount before</TableCell><TableCell align="right">Fair value / amount</TableCell><TableCell align="right">Profit or loss</TableCell><TableCell align="right">Revaluation surplus</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(measures.data ?? []).slice(0, 50).map((m) => (
            <TableRow key={m.id} sx={{ verticalAlign: 'top' }}>
              <TableCell>{formatDate(m.date)}</TableCell>
              <TableCell>{m.propertyNo} · {m.description}<Typography variant="caption" color="text.secondary" component="div">{m.basis}</Typography></TableCell>
              <TableCell>{MEASURE_KINDS[m.kind] ?? m.kind}</TableCell>
              <TableCell align="right">{m.carryingAmount == null ? '' : peso(m.carryingAmount)}</TableCell>
              <TableCell align="right">{m.fairValue != null ? peso(m.fairValue) : m.amount != null ? peso(m.amount) : ''}{m.fairValueLevel ? ` (Level ${m.fairValueLevel})` : ''}</TableCell>
              <TableCell align="right">{m.profitEffect == null ? '' : peso(m.profitEffect)}</TableCell>
              <TableCell align="right">{m.surplusChange == null ? '' : peso(m.surplusChange)}</TableCell>
              <TableCell>{statusChip(m.status)} {m.journalNo}</TableCell>
              <TableCell align="right">
                {m.status === 'PENDING' && !m.mine && can(APPROVE) && <>
                  <Button size="small" onClick={() => approve.mutate(m.id)}>Approve</Button>
                  <Button size="small" color="inherit" onClick={() => reject.mutate(m.id)}>Disapprove</Button>
                </>}
              </TableCell>
            </TableRow>
          ))}
          {measures.data?.length === 0 && <TableRow><TableCell colSpan={9}><Typography variant="body2" color="text.secondary">Nothing prepared yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      {(policies.data ?? []).some((p) => p.status === 'PENDING') && (
        <Table size="small" aria-label="Changes of measurement model" sx={{ mb: 3 }}>
          <TableHead><TableRow><TableCell>Class</TableCell><TableCell>New model</TableCell><TableCell>Reason</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {(policies.data ?? []).filter((p) => p.status === 'PENDING').map((p) => (
              <TableRow key={p.id}>
                <TableCell>{p.className}</TableCell><TableCell>{p.measurement === 'REVALUATION' ? 'Revaluation model' : 'Cost model'}</TableCell><TableCell>{p.reason}</TableCell>
                <TableCell>{statusChip(p.status)}</TableCell>
                <TableCell align="right">{!p.mine && can(APPROVE) && <Button size="small" onClick={() => approvePolicy.mutate(p.id)}>Approve</Button>}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
      <Stack direction="row" sx={{ gap: 2, alignItems: 'center', mb: 1 }}>
        <Typography variant="subtitle1">Property</Typography>
        <PickField label="Show" value={filter} onChange={(e) => setFilter(e.target.value)} sx={{ minWidth: 240 }} size="small">
          <MenuItem value="ALL">All property, plant and equipment and investment property</MenuItem>
          <MenuItem value="INVESTMENT_PROP">Investment property</MenuItem>
          <MenuItem value="HFS">Held for sale</MenuItem>
          <MenuItem value="REVALUATION">Under the revaluation model</MenuItem>
          <MenuItem value="PPE">Property, plant and equipment</MenuItem>
        </PickField>
      </Stack>
      <Table size="small" aria-label="Property for PFRS measurement">
        <TableHead><TableRow><TableCell>Property</TableCell><TableCell>Class</TableCell><TableCell align="right">Cost or revalued amount</TableCell><TableCell align="right">Carrying amount</TableCell><TableCell align="right">Fair value</TableCell><TableCell>Measured</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {shown.slice(0, 200).map((a) => (
            <TableRow key={a.id}>
              <TableCell>{a.propertyNo} · {a.description}</TableCell>
              <TableCell>{a.className}<Typography variant="caption" color="text.secondary" component="div">{KIND_LABEL[a.kind] ?? a.kind}</Typography></TableCell>
              <TableCell align="right">{peso(a.cost)}</TableCell>
              <TableCell align="right">{peso(a.bookValue)}</TableCell>
              <TableCell align="right">{a.fairValue == null ? '' : `${peso(a.fairValue)} (Level ${a.fairValueLevel})`}</TableCell>
              <TableCell>
                {a.heldForSale ? 'Held for sale' : a.measurement === 'REVALUATION' ? 'Revaluation model' : 'Cost model'}
                {a.revaluationSurplus > 0 && <Typography variant="caption" component="div">Surplus {peso(a.revaluationSurplus)}</Typography>}
              </TableCell>
              <TableCell align="right">
                {can(MANAGE) && <Button size="small" onClick={() => setProposing({
                  kind: a.heldForSale ? 'HFS_REMEASURE' : a.kind === 'INVESTMENT_PROP' ? 'IP_FAIR_VALUE' : a.measurement === 'REVALUATION' ? 'REVALUATION' : !a.depreciable ? 'BORROWING_COST' : 'HFS_CLASSIFY',
                  asset: a,
                })}>Measure</Button>}
              </TableCell>
            </TableRow>
          ))}
          {assets.data && shown.length === 0 && <TableRow><TableCell colSpan={7}><Typography variant="body2" color="text.secondary">No property to show.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      {proposing && <MeasureDialog initial={proposing} assets={assets.data ?? []} onClose={() => setProposing(null)} />}
      {policy && <PolicyDialog onClose={() => setPolicy(false)} />}
    </>
  )
}

function MeasureDialog({ initial, assets, onClose }: { initial: { kind: string; asset?: AssetRow }; assets: AssetRow[]; onClose: () => void }) {
  const [f, setF] = useState({ kind: initial.kind, assetId: initial.asset?.id ?? '', date: today(), fairValue: '', costsToSell: '', fairValueLevel: '2', amount: '',
    rate: '', periodFrom: '', periodTo: '', expenditure: '', borrowing: '', basis: '' })
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const save = useAction(() => api('/api/v1/property/pfrs/measures', { method: 'POST', body: {
    kind: f.kind, assetId: f.assetId, date: f.date || null, fairValue: num(f.fairValue), costsToSell: num(f.costsToSell), fairValueLevel: Number(f.fairValueLevel),
    amount: num(f.amount), rate: num(f.rate), periodFrom: f.periodFrom || null, periodTo: f.periodTo || null, expenditure: num(f.expenditure),
    borrowing: f.borrowing || null, basis: f.basis } }), [['pfrs-fa-measures'], ['pfrs-fa-assets']])
  const fair = ['HFS_CLASSIFY', 'HFS_REMEASURE', 'HFS_DECLASSIFY', 'REVALUATION', 'IP_FAIR_VALUE'].includes(f.kind)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Prepare a measurement</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, my: 1 }}>
          <PickField label="Entry" value={f.kind} onChange={set('kind')}>
            {Object.entries(MEASURE_KINDS).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
          </PickField>
          <PickField label="Property" value={f.assetId} onChange={set('assetId')}>
            {assets.map((a) => <MenuItem key={a.id} value={a.id}>{a.propertyNo} · {a.description}</MenuItem>)}
          </PickField>
          {f.kind !== 'BORROWING_COST' && <TextField type="date" label="Date" value={f.date} onChange={set('date')} slotProps={{ inputLabel: { shrink: true } }} />}
          {fair && <Stack direction={{ xs: 'column', sm: 'row' }} sx={{ gap: 2 }}>
            <TextField label={f.kind === 'HFS_DECLASSIFY' ? 'Recoverable amount at the decision not to sell' : 'Fair value'} value={f.fairValue} onChange={set('fairValue')} fullWidth slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
            <PickField label="Level" value={f.fairValueLevel} onChange={set('fairValueLevel')} fullWidth>{LEVELS.map((l) => <MenuItem key={l.value} value={l.value}>{l.label}</MenuItem>)}</PickField>
          </Stack>}
          {f.kind.startsWith('HFS_') && ['HFS_CLASSIFY', 'HFS_REMEASURE'].includes(f.kind) && <TextField label="Costs to sell" value={f.costsToSell} onChange={set('costsToSell')} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />}
          {f.kind === 'HFS_SALE' && <TextField label="Proceeds of the sale" value={f.amount} onChange={set('amount')} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />}
          {f.kind === 'BORROWING_COST' && <>
            <TextField label="Borrowing (loan agreement)" value={f.borrowing} onChange={set('borrowing')} />
            <Stack direction={{ xs: 'column', sm: 'row' }} sx={{ gap: 2 }}>
              <TextField type="date" label="From" value={f.periodFrom} onChange={set('periodFrom')} fullWidth slotProps={{ inputLabel: { shrink: true } }} />
              <TextField type="date" label="To" value={f.periodTo} onChange={set('periodTo')} fullWidth slotProps={{ inputLabel: { shrink: true } }} />
            </Stack>
            <Stack direction={{ xs: 'column', sm: 'row' }} sx={{ gap: 2 }}>
              <TextField label="Capitalisation rate, % a year" value={f.rate} onChange={set('rate')} fullWidth />
              <TextField label="Weighted average expenditure" value={f.expenditure} onChange={set('expenditure')} fullWidth />
              <TextField label="Borrowing costs incurred" value={f.amount} onChange={set('amount')} fullWidth />
            </Stack>
          </>}
          <TextField label="Basis and evidence" value={f.basis} onChange={set('basis')} multiline minRows={2} required />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.assetId} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function PolicyDialog({ onClose }: { onClose: () => void }) {
  const classes = useQuery({ queryKey: ['fa-classes'], queryFn: () => api<{ code: string; name: string; kind: string }[]>('/api/v1/property/classes') })
  const [f, setF] = useState({ classCode: '', measurement: 'REVALUATION', reason: '' })
  const save = useAction(() => api('/api/v1/property/pfrs/class-policies', { method: 'POST', body: f }), [['pfrs-fa-policies']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Change a class's measurement model (PAS 16)</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error ?? classes.error} />
        <Stack sx={{ gap: 2, my: 1 }}>
          <PickField label="Class" value={f.classCode} onChange={(e) => setF({ ...f, classCode: e.target.value })}>
            {(classes.data ?? []).filter((c) => c.kind === 'PPE').map((c) => <MenuItem key={c.code} value={c.code}>{c.name}</MenuItem>)}
          </PickField>
          <PickField label="Model" value={f.measurement} onChange={(e) => setF({ ...f, measurement: e.target.value })}>
            <MenuItem value="REVALUATION">Revaluation model</MenuItem><MenuItem value="COST">Cost model</MenuItem>
          </PickField>
          <TextField label="Reason and authority (e.g. the Board resolution)" value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} multiline minRows={2} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.classCode} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

// --- financial instruments: classification, effective interest, fair value, expected credit losses (PFRS 9, 13) ---

interface Investment {
  id: string; kind: string; issuer: string; reference: string; faceValue: number; cost: number; annualRate: number; maturesOn: string; status: string
  classification: string; effectiveRate: number | null; amortisation: number; fairValueAdjustment: number; carryingAmount: number; eclAllowance: number
  eclStage: number; fairValue: number | null; fairValueOn: string | null; fairValueLevel: number | null
}
interface Valuation {
  id: string; investmentId: string; reference: string; issuer: string; classification: string; kind: string; valuedOn: string; fairValue: number | null
  fairValueLevel: number | null; stage: number | null; rate: number | null; exposure: number | null; required: number; adjustment: number; basis: string
  status: string; journalNo: string | null; mine: boolean
}
interface ScheduleRow { from: string; to: string; days: number; opening: number; income: number; coupon: number; amortisation: number; closing: number }

export const CLASSIFICATION_LABEL: Record<string, string> = {
  AMORTISED_COST: 'Amortised cost',
  FVOCI: 'Fair value through other comprehensive income',
  FVTPL: 'Fair value through profit or loss',
}

export function InstrumentsTab() {
  const { can } = useSession()
  const investments = useQuery({ queryKey: ['investments'], queryFn: () => api<Investment[]>('/api/v1/cash/investments'), enabled: can('cash:report:read') })
  const valuations = useQuery({ queryKey: ['investment-valuations'], queryFn: () => api<Valuation[]>('/api/v1/cash/investment-valuations') })
  const [valuing, setValuing] = useState<{ investment: Investment; kind: string } | null>(null)
  const [schedule, setSchedule] = useState<Investment | null>(null)
  const keys = [['investments'], ['investment-valuations']]
  const approve = useAction((id: string) => api(`/api/v1/cash/investment-valuations/${id}/approve`, { method: 'POST' }), keys)
  const reject = useAction((id: string) => api(`/api/v1/cash/investment-valuations/${id}/reject`, { method: 'POST' }), keys)
  const active = (investments.data ?? []).filter((i) => i.status === 'ACTIVE')
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2, maxWidth: 950 }}>
        Each investment is classified when placed (PFRS 9): at amortised cost, at fair value through other comprehensive income, or through profit or loss.
        Interest is earned at the effective rate, which spreads a discount or premium over the term. Fair values carry their level in the hierarchy (PFRS 13);
        expected credit losses follow the stage of the investment and the approved rates (setting cash.investment-ecl-rates).
      </Typography>
      <ErrorAlert error={investments.error ?? valuations.error ?? approve.error ?? reject.error} />
      <Table size="small" aria-label="Investments under PFRS 9" sx={{ mb: 3 }}>
        <TableHead><TableRow><TableCell>Investment</TableCell><TableCell>Measured at</TableCell><TableCell align="right">Face value</TableCell><TableCell align="right">Nominal / effective rate</TableCell><TableCell align="right">Carrying amount</TableCell><TableCell align="right">Fair value</TableCell><TableCell align="right">Loss allowance</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {active.map((i) => (
            <TableRow key={i.id}>
              <TableCell>{i.reference} · {i.issuer}<Typography variant="caption" color="text.secondary" component="div">Matures {formatDate(i.maturesOn)}</Typography></TableCell>
              <TableCell>{CLASSIFICATION_LABEL[i.classification] ?? i.classification}</TableCell>
              <TableCell align="right">{peso(i.faceValue)}</TableCell>
              <TableCell align="right">{i.annualRate}% / {i.effectiveRate == null ? '' : `${Number(i.effectiveRate).toFixed(4)}%`}</TableCell>
              <TableCell align="right">{peso(i.carryingAmount)}</TableCell>
              <TableCell align="right">{i.fairValue == null ? 'Not yet valued' : `${peso(i.fairValue)} (Level ${i.fairValueLevel})`}</TableCell>
              <TableCell align="right">{i.classification === 'FVTPL' ? 'None' : `${peso(i.eclAllowance)} · stage ${i.eclStage}`}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                <Button size="small" onClick={() => setSchedule(i)}>Schedule</Button>
                {can(MANAGE) && <Button size="small" onClick={() => setValuing({ investment: i, kind: 'FAIR_VALUE' })}>Fair value</Button>}
                {can(MANAGE) && i.classification !== 'FVTPL' && <Button size="small" onClick={() => setValuing({ investment: i, kind: 'ECL' })}>Credit losses</Button>}
              </TableCell>
            </TableRow>
          ))}
          {investments.data && active.length === 0 && <TableRow><TableCell colSpan={8}><Typography variant="body2" color="text.secondary">No active investments.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      <Typography variant="subtitle1">Valuations</Typography>
      <Table size="small" aria-label="Investment valuations">
        <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Investment</TableCell><TableCell>Valuation</TableCell><TableCell align="right">Result</TableCell><TableCell align="right">Adjustment</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(valuations.data ?? []).map((v) => (
            <TableRow key={v.id} sx={{ verticalAlign: 'top' }}>
              <TableCell>{formatDate(v.valuedOn)}</TableCell>
              <TableCell>{v.reference} · {v.issuer}<Typography variant="caption" color="text.secondary" component="div">{v.basis}</Typography></TableCell>
              <TableCell>{v.kind === 'FAIR_VALUE' ? `Fair value, Level ${v.fairValueLevel}` : `Expected credit losses, stage ${v.stage} at ${((v.rate ?? 0) * 100).toFixed(2)}%`}</TableCell>
              <TableCell align="right">{peso(v.required)}</TableCell>
              <TableCell align="right">{peso(v.adjustment)}</TableCell>
              <TableCell>{statusChip(v.status)} {v.journalNo}</TableCell>
              <TableCell align="right">
                {v.status === 'PENDING' && !v.mine && can(APPROVE) && <>
                  <Button size="small" onClick={() => approve.mutate(v.id)}>Approve</Button>
                  <Button size="small" color="inherit" onClick={() => reject.mutate(v.id)}>Disapprove</Button>
                </>}
              </TableCell>
            </TableRow>
          ))}
          {valuations.data?.length === 0 && <TableRow><TableCell colSpan={7}><Typography variant="body2" color="text.secondary">No valuations yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      {valuing && <ValuationDialog investment={valuing.investment} kind={valuing.kind} onClose={() => setValuing(null)} />}
      {schedule && <ScheduleDialog investment={schedule} onClose={() => setSchedule(null)} />}
    </>
  )
}

function ValuationDialog({ investment, kind, onClose }: { investment: Investment; kind: string; onClose: () => void }) {
  const [f, setF] = useState({ valuedOn: today(), fairValue: '', fairValueLevel: '2', stage: String(investment.eclStage), basis: '' })
  const save = useAction(() => api('/api/v1/cash/investment-valuations', { method: 'POST', body: {
    investmentId: investment.id, kind, valuedOn: f.valuedOn, fairValue: kind === 'FAIR_VALUE' ? num(f.fairValue) : null,
    fairValueLevel: kind === 'FAIR_VALUE' ? Number(f.fairValueLevel) : null, stage: kind === 'ECL' ? Number(f.stage) : null, basis: f.basis } }), [['investment-valuations']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{kind === 'FAIR_VALUE' ? 'Fair value' : 'Expected credit losses'} of {investment.reference}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, my: 1 }}>
          <TextField type="date" label="As of" value={f.valuedOn} onChange={(e) => setF({ ...f, valuedOn: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          {kind === 'FAIR_VALUE' ? <>
            <TextField label="Fair value" value={f.fairValue} onChange={(e) => setF({ ...f, fairValue: e.target.value })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
            <PickField label="Level" value={f.fairValueLevel} onChange={(e) => setF({ ...f, fairValueLevel: e.target.value })}>{LEVELS.map((l) => <MenuItem key={l.value} value={l.value}>{l.label}</MenuItem>)}</PickField>
          </> : (
            <PickField label="Stage" value={f.stage} onChange={(e) => setF({ ...f, stage: e.target.value })}>
              <MenuItem value="1">Stage 1: 12-month expected credit losses</MenuItem>
              <MenuItem value="2">Stage 2: lifetime, credit risk increased significantly</MenuItem>
              <MenuItem value="3">Stage 3: lifetime, credit-impaired</MenuItem>
            </PickField>
          )}
          <TextField label={kind === 'FAIR_VALUE' ? 'Source of the fair value' : 'Evidence for the stage'} value={f.basis} onChange={(e) => setF({ ...f, basis: e.target.value })} multiline minRows={2} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function ScheduleDialog({ investment, onClose }: { investment: Investment; onClose: () => void }) {
  const rows = useQuery({ queryKey: ['investment-schedule', investment.id], queryFn: () => api<ScheduleRow[]>(`/api/v1/cash/investments/${investment.id}/schedule`) })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Effective interest schedule of {investment.reference}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={rows.error} />
        <Table size="small" aria-label="Effective interest schedule">
          <TableHead><TableRow><TableCell>Period</TableCell><TableCell align="right">Opening</TableCell><TableCell align="right">Interest income</TableCell><TableCell align="right">Coupon</TableCell><TableCell align="right">Amortised</TableCell><TableCell align="right">Closing</TableCell></TableRow></TableHead>
          <TableBody>
            {(rows.data ?? []).map((r) => (
              <TableRow key={r.from}>
                <TableCell>{formatDate(r.from)} to {formatDate(r.to)}</TableCell>
                <TableCell align="right">{peso(r.opening)}</TableCell><TableCell align="right">{peso(r.income)}</TableCell><TableCell align="right">{peso(r.coupon)}</TableCell>
                <TableCell align="right">{peso(r.amortisation)}</TableCell><TableCell align="right">{peso(r.closing)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

// --- tax losses and credits carried forward (PAS 12) ---

interface Carryover { id: number; kind: string; yearNo: number; fundCode: string; amount: number; used: number; remaining: number; expiresYear: number; status: string }

export function CarryoverTable() {
  const fundName = useFundNames()
  const rows = useQuery({ queryKey: ['pfrs-tax-carryovers'], queryFn: () => api<Carryover[]>('/api/v1/reports/pfrs/tax-carryovers') })
  if (!rows.data?.length) return null
  return (
    <>
      <Typography variant="subtitle1" sx={{ mt: 2 }}>Tax losses and credits carried forward</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1, maxWidth: 900 }}>
        A net operating loss is deducted from the taxable income of the next three years (five for losses of 2020 and 2021); minimum corporate income tax paid
        over the regular tax is credited against the regular tax of the next three years. Oldest first.
      </Typography>
      <Table size="small" aria-label="Tax carry-overs" sx={{ maxWidth: 900 }}>
        <TableHead><TableRow><TableCell>Kind</TableCell><TableCell>Year</TableCell><TableCell>Fund</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Used</TableCell><TableCell align="right">Left</TableCell><TableCell>Usable up to</TableCell></TableRow></TableHead>
        <TableBody>
          {rows.data.map((c) => (
            <TableRow key={c.id}>
              <TableCell>{c.kind === 'NOLCO' ? 'Net operating loss (NOLCO)' : 'Excess minimum corporate income tax'}</TableCell>
              <TableCell>{c.yearNo}</TableCell><TableCell>{fundName(c.fundCode)}</TableCell>
              <TableCell align="right">{peso(c.amount)}</TableCell><TableCell align="right">{peso(c.used)}</TableCell><TableCell align="right">{peso(c.remaining)}</TableCell>
              <TableCell>{c.expiresYear}{c.status !== 'APPROVED' ? ' (once its year is approved)' : ''}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </>
  )
}
