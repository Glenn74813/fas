import {
  Alert,
  Box,
  Button,
  Checkbox,
  FormControlLabel,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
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
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { ApiError, api } from '../api/client'
import { DocumentHistory, manilaTime } from '../app/DocumentHistory'
import type {
  Accountability, Asset, AssetClass, AssetMasterList, DepreciationRun, DisposalMode, EmployeeAccountability, Lapsing, PropertyCard, PropertyDisposal,
  PropertyEmployee, PropertyTransfer, Ref, Registrable, UnitNode,
} from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, today, useAction } from '../app/components'
import { CoaReports, PrintButton } from '../app/PrintDocument'
import { useAccountNames } from '../app/AccountField'
import { useFundNames, useOfficeNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { AssetPhotos } from './AssetPhotos'
import { PropertyActivity } from './PropertyActivity'
import { FormsTab } from './PropertyForms'
import { AccountabilitySummary, CountsTab, GatePassDialog, GatePassesTab, ImpairmentDialog, ImpairmentTab, InactiveReport, RepairsTab, ScanTab, SendForRepairDialog, TagDialog } from './PropertyOps'
import { PickField } from '../app/PickField'
import { CoverageNote, useReportBy } from '../app/ReportBy'

const STATUS_COLOR: Record<string, 'default' | 'success' | 'warning' | 'error' | 'info'> = {
  DRAFT: 'info', PENDING: 'warning', ACTIVE: 'success', APPROVED: 'success', POSTED: 'success', ISSUED: 'success', ACKNOWLEDGED: 'success', CLOSED: 'default',
  IN_STORAGE: 'info', FOR_REPAIR: 'warning', UNSERVICEABLE: 'warning', LOST: 'error', STOLEN: 'error', DAMAGED: 'error', DESTROYED: 'error', DISPOSED: 'default',
  REJECTED: 'error', VOIDED: 'default', CANCELLED: 'default',
}

const STATUS_LABEL: Record<string, string> = { IN_STORAGE: 'in storage', FOR_REPAIR: 'for repair' }

export const statusLabel = (s: string) => STATUS_LABEL[s] ?? s.replace(/_/g, ' ').toLowerCase()

/** The accountability document a kind of property goes on (TOR 22.5). */
export const accountabilityFor = (kind: string) => (kind === 'PPE' || kind === 'INVESTMENT_PROP' ? 'PAR' : 'ICS')
/** Property carried and depreciated on the books: PPE and investment property (PAS 40). */
const carried = (kind: string) => kind === 'PPE' || kind === 'INVESTMENT_PROP'
const kindName = (kind: string) => (kind === 'PPE' ? 'PPE' : kind === 'INVESTMENT_PROP' ? 'investment property' : kind === 'INTANGIBLE' ? 'intangible' : 'semi-expendable')

/** Selected assets can share one PAR/ICS only if they are of one kind and one fund. */
export function canGroup(assets: Pick<Asset, 'kind' | 'fundCode'>[]): boolean {
  return assets.length > 0 && new Set(assets.map((a) => a.kind)).size === 1 && new Set(assets.map((a) => a.fundCode)).size === 1
}

export function StatusChip({ status }: { status: string }) {
  return <Chip size="small" color={STATUS_COLOR[status] ?? 'default'} label={statusLabel(status)} />
}

export function PropertyPage() {
  const [params, setParams] = useSearchParams()
  const tabs = [
    { id: 'register', label: 'Register' },
    { id: 'activity', label: 'Activity' },
    { id: 'accountability', label: 'PAR / ICS' },
    { id: 'transfers', label: 'Transfers and returns' },
    { id: 'depreciation', label: 'Depreciation' },
    { id: 'disposals', label: 'Disposals' },
    { id: 'scan', label: 'Scan' },
    { id: 'counts', label: 'Physical counts' },
    { id: 'impairment', label: 'Impairment' },
    { id: 'repairs', label: 'Repairs' },
    { id: 'gate-passes', label: 'Gate passes' },
    { id: 'reports', label: 'Reports' },
    { id: 'forms', label: 'Forms' },
    { id: 'classes', label: 'Classes' },
  ]
  const tab = tabs.some((t) => t.id === params.get('tab')) ? params.get('tab')! : 'register'
  const [scannedCard, setScannedCard] = useState<string | null>(null)
  return (
    <>
      <PageHeader title="Property, plant and equipment"
        subtitle="PPE and semi-expendable property: registered from accepted deliveries, tagged, assigned to employees on PAR/ICS, transferred, counted, repaired, depreciated monthly, impaired and disposed by an approved mode." />
      <Tabs value={tab} onChange={(_, v) => setParams({ tab: v })} sx={{ mb: 2 }} variant="scrollable" allowScrollButtonsMobile>
        {tabs.map((t) => <Tab key={t.id} value={t.id} label={t.label} />)}
      </Tabs>
      {tab === 'register' && <Register />}
      {tab === 'activity' && <PropertyActivity />}
      {tab === 'accountability' && <Accountabilities />}
      {tab === 'transfers' && <Transfers />}
      {tab === 'depreciation' && <Depreciation />}
      {tab === 'disposals' && <Disposals />}
      {tab === 'scan' && <ScanTab onOpen={setScannedCard} />}
      {tab === 'counts' && <CountsTab />}
      {tab === 'impairment' && <ImpairmentTab />}
      {tab === 'repairs' && <RepairsTab />}
      {tab === 'gate-passes' && <GatePassesTab />}
      {tab === 'reports' && <Reports />}
      {tab === 'forms' && <FormsTab />}
      {tab === 'classes' && <Classes />}
      {scannedCard && <CardDialog id={scannedCard} onClose={() => setScannedCard(null)} />}
    </>
  )
}

// --- register ---

function Register() {
  const { can } = useSession()
  const officeName = useOfficeNames()
  const accountNames = useAccountNames()
  const [status, setStatus] = useState('')
  const [kindFilter, setKindFilter] = useState('')
  const [q, setQ] = useState('')
  // TOR 1.2, 1.4: the register of the offices under a sector, region, branch …
  const by = useReportBy()
  const list = useQuery({ queryKey: ['fa-assets', status, q, by.param], queryFn: () => api<AssetMasterList>(`/api/v1/property/assets?status=${status}&q=${encodeURIComponent(q)}${by.param}`) })
  const registrable = useQuery({ queryKey: ['fa-registrable'], queryFn: () => api<Registrable[]>('/api/v1/property/registrable') })
  const [registering, setRegistering] = useState<Registrable | null>(null)
  const [opening, setOpening] = useState(false)
  const [card, setCard] = useState<string | null>(null)
  const [selected, setSelected] = useState<string[]>([])
  const [assigning, setAssigning] = useState(false)
  const rows = (list.data?.rows ?? []).filter((a) => !kindFilter || a.kind === kindFilter)
  const chosen = rows.filter((a) => selected.includes(a.id))
  return (
    <>
      <ErrorAlert error={list.error ?? registrable.error} />
      {(registrable.data ?? []).length > 0 && (
        <>
          <Typography variant="subtitle2">Accepted deliveries to register as property</Typography>
          <Table size="small" aria-label="Deliveries to register" sx={{ mb: 3 }}>
            <TableHead><TableRow><TableCell>IAR</TableCell><TableCell>PO / DR</TableCell><TableCell>Supplier</TableCell><TableCell>Item</TableCell><TableCell align="right">Units</TableCell><TableCell align="right">Registered</TableCell><TableCell align="right">Unit cost</TableCell><TableCell>Account</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {(registrable.data ?? []).map((r) => (
                <TableRow key={r.iarLineId}>
                  <TableCell sx={{ fontFamily: 'monospace' }}>{r.iarNo}</TableCell><TableCell>{r.poNo} / {r.drNo}</TableCell><TableCell>{r.supplierName}</TableCell>
                  <TableCell>{r.description}</TableCell><TableCell align="right">{r.quantity} {r.unit}</TableCell><TableCell align="right">{r.registered}</TableCell>
                  <TableCell align="right">{peso(r.unitCost)}</TableCell><TableCell><span style={{ fontFamily: 'monospace' }}>{r.accountCode}</span> {accountNames.get(r.accountCode ?? '') ?? ''}</TableCell>
                  <TableCell>{can('fa:asset:manage') && <Button size="small" onClick={() => setRegistering(r)}>Register…</Button>}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </>
      )}
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <TextField size="small" label="Search number, description, serial" value={q} onChange={(e) => setQ(e.target.value)} sx={{ minWidth: 310 }} />
        <PickField size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 180 }}>
          <MenuItem value="">Not disposed</MenuItem>
          {['IN_STORAGE', 'ISSUED', 'FOR_REPAIR', 'UNSERVICEABLE', 'LOST', 'STOLEN', 'DAMAGED', 'DESTROYED', 'DISPOSED'].map((s) => <MenuItem key={s} value={s}>{statusLabel(s)}</MenuItem>)}
        </PickField>
        <PickField size="small" label="Kind" value={kindFilter} onChange={(e) => setKindFilter(e.target.value)} sx={{ minWidth: 190 }}>
          <MenuItem value="">All kinds</MenuItem><MenuItem value="PPE">PPE</MenuItem><MenuItem value="INVESTMENT_PROP">Investment property</MenuItem>
          <MenuItem value="INTANGIBLE">Intangible assets</MenuItem><MenuItem value="SEMI_EXPENDABLE">Semi-expendable</MenuItem>
        </PickField>
        {by.field}
        {can('fa:asset:manage') && <Button variant="contained" disabled={!canGroup(chosen) || chosen.some((a) => a.status !== 'IN_STORAGE')} onClick={() => setAssigning(true)}>
          Assign on {chosen.length > 0 && canGroup(chosen) ? accountabilityFor(chosen[0]!.kind) : 'PAR/ICS'}…</Button>}
        {can('fa:asset:manage') && <Button onClick={() => setOpening(true)}>Register opening property…</Button>}
      </Stack>
      <CoverageNote coverage={list.data?.coverage} />
      <Table size="small" aria-label="Asset master list">
        <TableHead><TableRow><TableCell padding="checkbox" /><TableCell>Property no.</TableCell><TableCell>Description</TableCell><TableCell>Class</TableCell><TableCell>Office</TableCell><TableCell>Custodian</TableCell><TableCell align="right">Cost</TableCell><TableCell align="right">Book value</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {rows.map((a) => (
            <TableRow key={a.id} hover>
              <TableCell padding="checkbox"><Checkbox checked={selected.includes(a.id)} onChange={(e) => setSelected(e.target.checked ? [...selected, a.id] : selected.filter((x) => x !== a.id))}
                slotProps={{ input: { 'aria-label': `Select ${a.propertyNo}` } }} /></TableCell>
              <TableCell sx={{ fontFamily: 'monospace', cursor: 'pointer' }} onClick={() => setCard(a.id)}>{a.propertyNo}</TableCell>
              <TableCell>{a.description}{a.serialNo ? ` · SN ${a.serialNo}` : ''}</TableCell><TableCell>{a.classCode}</TableCell><TableCell>{officeName(a.orgUnitCode)}</TableCell>
              <TableCell>{a.custodianName ?? ''}</TableCell><TableCell align="right">{peso(a.acquisitionCost)}</TableCell>
              <TableCell align="right">{carried(a.kind) || a.kind === 'INTANGIBLE' ? peso(a.bookValue) : a.expensed ? 'expensed' : ''}</TableCell><TableCell><StatusChip status={a.status} /></TableCell>
            </TableRow>
          ))}
          {rows.length === 0 && <TableRow><TableCell colSpan={9}>No property.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {list.data && <Typography sx={{ mt: 1 }}>Cost {peso(list.data.cost)} · accumulated depreciation {peso(list.data.accumulated)} · book value {peso(list.data.bookValue)}</Typography>}
      {registering && <RegisterDialog r={registering} onClose={() => setRegistering(null)} />}
      {opening && <OpeningDialog onClose={() => setOpening(false)} />}
      {card && <CardDialog id={card} onClose={() => setCard(null)} />}
      {assigning && <AssignDialog assets={chosen} onClose={() => { setAssigning(false); setSelected([]) }} />}
    </>
  )
}

function useActiveClasses() {
  const classes = useQuery({ queryKey: ['fa-classes'], queryFn: () => api<AssetClass[]>('/api/v1/property/classes') })
  return (classes.data ?? []).filter((c) => c.status === 'ACTIVE')
}

export function useUnits() {
  return useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units') }).data ?? []
}

function RegisterDialog({ r, onClose }: { r: Registrable; onClose: () => void }) {
  const accountNames = useAccountNames()
  const classes = useActiveClasses()
  const units = useUnits()
  const left = r.quantity - r.registered
  const [h, setH] = useState({ classCode: '', orgUnitId: '', description: r.description, warrantyUntil: '' })
  const [serials, setSerials] = useState<{ serialNo: string; model: string; location: string }[]>(Array.from({ length: left }, () => ({ serialNo: '', model: '', location: '' })))
  const save = useAction(() => api('/api/v1/property/assets/from-iar', { method: 'POST', body: { iarLineId: r.iarLineId, classCode: h.classCode, orgUnitId: h.orgUnitId || null,
    description: h.description, warrantyUntil: h.warrantyUntil || null, units: serials.map((s) => ({ serialNo: s.serialNo || null, model: s.model || null, location: s.location || null })) } }),
  [['fa-assets'], ['fa-registrable']])
  const set = (i: number, p: Partial<(typeof serials)[number]>) => setSerials(serials.map((s, j) => (j === i ? { ...s, ...p } : s)))
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Register {left} {r.unit} from {r.iarNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>{r.description} · {peso(r.unitCost)} each · charged to {r.accountCode} {accountNames.get(r.accountCode ?? '') ?? ''}. Choose the class kept in that account.</Typography>
        <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
          <PickField label="Class" value={h.classCode} onChange={(e) => setH({ ...h, classCode: e.target.value })} sx={{ minWidth: 240 }} required>
            {classes.map((c) => <MenuItem key={c.id} value={c.code}>{c.code} · {c.name} ({kindName(c.kind)})</MenuItem>)}
          </PickField>
          <PickField label="Office accountable" value={h.orgUnitId} onChange={(e) => setH({ ...h, orgUnitId: e.target.value })} sx={{ minWidth: 220 }} helperText="blank: the PO's office">
            <MenuItem value="">The PO's office</MenuItem>
            {units.map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
          </PickField>
          <TextField type="date" label="Warranty until" value={h.warrantyUntil} onChange={(e) => setH({ ...h, warrantyUntil: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
        <TextField label="Description" value={h.description} onChange={(e) => setH({ ...h, description: e.target.value })} fullWidth sx={{ my: 1 }} />
        <Table size="small" aria-label="Units">
          <TableHead><TableRow><TableCell>#</TableCell><TableCell>Serial no.</TableCell><TableCell>Model</TableCell><TableCell>Location</TableCell></TableRow></TableHead>
          <TableBody>
            {serials.map((s, i) => (
              <TableRow key={i}>
                <TableCell>{i + 1}</TableCell>
                <TableCell><TextField size="small" value={s.serialNo} onChange={(e) => set(i, { serialNo: e.target.value })} slotProps={{ htmlInput: { 'aria-label': `Serial, unit ${i + 1}` } }} /></TableCell>
                <TableCell><TextField size="small" value={s.model} onChange={(e) => set(i, { model: e.target.value })} slotProps={{ htmlInput: { 'aria-label': `Model, unit ${i + 1}` } }} /></TableCell>
                <TableCell><TextField size="small" value={s.location} onChange={(e) => set(i, { location: e.target.value })} slotProps={{ htmlInput: { 'aria-label': `Location, unit ${i + 1}` } }} /></TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !h.classCode} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Register {serials.length} unit(s)</Button>
      </DialogActions>
    </Dialog>
  )
}

function OpeningDialog({ onClose }: { onClose: () => void }) {
  const classes = useActiveClasses()
  const units = useUnits()
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') }).data ?? []
  const [h, setH] = useState({ classCode: '', description: '', model: '', serialNo: '', unit: 'unit', cost: '', acquisitionDate: '', accumulatedDepreciation: '', depreciatedThrough: '',
    fundCode: '', orgUnitId: '', location: '', reference: '', source: 'OPENING' })
  const set = (k: keyof typeof h) => (e: { target: { value: string } }) => setH({ ...h, [k]: e.target.value })
  const SOURCES: Record<string, string> = {
    OPENING: 'Held before the system: approved by the property approver; nothing is posted (the balances come from the opening journal).',
    DONATION: 'Donated: recorded at fair value when approved, credited to the donations account PCSO maps (FA/DONATION_SOURCE).',
    TRANSFER_IN: 'Transferred in from another agency: recorded at its carrying amount (cost and the depreciation it carries), credited to FA/TRANSFER_IN_SOURCE.',
    CONSTRUCTION: 'Construction completed: the cost moves out of construction in progress (FA/CONSTRUCTION_IN_PROGRESS) when approved.',
  }
  const save = useAction(() => api('/api/v1/property/assets/opening', { method: 'POST', body: { ...h, accumulatedDepreciation: h.accumulatedDepreciation || null,
    depreciatedThrough: h.depreciatedThrough || null, model: h.model || null, serialNo: h.serialNo || null, location: h.location || null, reference: h.reference || null } }),
  [['fa-assets']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Register property not received on an IAR</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <PickField label="How it was acquired" value={h.source} onChange={set('source')} sx={{ minWidth: 300, mt: 1 }}>
          <MenuItem value="OPENING">Held before the system</MenuItem>
          <MenuItem value="DONATION">Donated</MenuItem>
          <MenuItem value="TRANSFER_IN">Transferred in from another agency</MenuItem>
          <MenuItem value="CONSTRUCTION">Construction completed</MenuItem>
        </PickField>
        <Alert severity="info" sx={{ my: 1 }}>{SOURCES[h.source]}</Alert>
        <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
          <PickField label="Class" value={h.classCode} onChange={set('classCode')} sx={{ minWidth: 220 }} required>
            {classes.map((c) => <MenuItem key={c.id} value={c.code}>{c.code} · {c.name}</MenuItem>)}
          </PickField>
          <PickField label="Fund" value={h.fundCode} onChange={set('fundCode')} sx={{ minWidth: 150 }} required>
            {funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
          </PickField>
          <PickField label="Office" value={h.orgUnitId} onChange={set('orgUnitId')} sx={{ minWidth: 200 }} required>
            {units.map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
          </PickField>
        </Stack>
        <TextField label="Description" value={h.description} onChange={set('description')} fullWidth required sx={{ my: 1 }} />
        <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
          <TextField label="Model" value={h.model} onChange={set('model')} />
          <TextField label="Serial no." value={h.serialNo} onChange={set('serialNo')} />
          <TextField label="Unit" value={h.unit} onChange={set('unit')} sx={{ width: 100, minWidth: 100 }} />
          <TextField label="Acquisition cost" value={h.cost} onChange={set('cost')} slotProps={{ htmlInput: { inputMode: 'decimal' } }} required />
          <TextField type="date" label="Acquired" value={h.acquisitionDate} onChange={set('acquisitionDate')} slotProps={{ inputLabel: { shrink: true } }} required />
          <TextField label="Depreciation recorded" value={h.accumulatedDepreciation} onChange={set('accumulatedDepreciation')} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
          <TextField type="date" label="…up to" value={h.depreciatedThrough} onChange={set('depreciatedThrough')} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Location" value={h.location} onChange={set('location')} />
          <TextField label={h.source === 'OPENING' ? 'Reference (count sheet, PAR)' : h.source === 'DONATION' ? 'Deed of donation' : h.source === 'TRANSFER_IN' ? 'Transfer report' : 'Certificate of completion'}
            value={h.reference} onChange={set('reference')} slotProps={{ htmlInput: { maxLength: 60 } }} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !h.classCode || !h.description.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

interface Adjustment {
  id: string; kind: string; date: string; amount: number | null; addedLifeMonths: number | null; fromClass: string | null; toClass: string | null
  description: string; reference: string | null; status: string
}

/** A capitalized improvement: adds capacity or life (routine repair stays an expense); approved by the chief accountant. */
function ImprovementDialog({ asset, onClose }: { asset: Asset; onClose: () => void }) {
  const [f, setF] = useState({ date: today(), amount: '', addedLifeMonths: '0', description: '', reference: '' })
  const save = useAction(() => api('/api/v1/property/adjustments/improvements', { method: 'POST', body: { assetId: asset.id, ...f, addedLifeMonths: Number(f.addedLifeMonths || 0) } }),
    [['fa-adjustments', asset.id], ['tasks']])
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Capitalized improvement · {asset.propertyNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Alert severity="info">Cost {peso(asset.acquisitionCost)} · book value {peso(asset.bookValue)} · {asset.usefulLifeMonths} months. Routine repairs and maintenance are expenses, not improvements.</Alert>
          <TextField type="date" label="Date" value={f.date} onChange={(e) => setF({ ...f, date: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Cost of the improvement" value={f.amount} onChange={(e) => setF({ ...f, amount: e.target.value })} required slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
          <TextField label="Months added to the useful life" value={f.addedLifeMonths} onChange={(e) => setF({ ...f, addedLifeMonths: e.target.value })} slotProps={{ htmlInput: { inputMode: 'numeric' } }} />
          <TextField label="What was improved, and why it is capitalized" value={f.description} onChange={(e) => setF({ ...f, description: e.target.value })} required multiline minRows={2} />
          <TextField label="Reference (voucher, contract or job order)" value={f.reference} onChange={(e) => setF({ ...f, reference: e.target.value })} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.amount || !f.description.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

/** Reclassification to another PPE class, moving its cost, depreciation and impairment; approved by the chief accountant. */
function ReclassifyDialog({ asset, onClose }: { asset: Asset; onClose: () => void }) {
  const classes = useActiveClasses().filter((c) => carried(c.kind) && c.code !== asset.classCode)
  const [f, setF] = useState({ date: today(), toClassCode: '', reason: '' })
  const save = useAction(() => api('/api/v1/property/adjustments/reclassifications', { method: 'POST', body: { assetId: asset.id, ...f } }),
    [['fa-adjustments', asset.id], ['tasks']])
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Reclassify · {asset.propertyNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Alert severity="info">Now in {asset.classCode}. The cost, accumulated depreciation and any impairment move to the new class's accounts.</Alert>
          <TextField type="date" label="Date" value={f.date} onChange={(e) => setF({ ...f, date: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <PickField label="New class" value={f.toClassCode} onChange={(e) => setF({ ...f, toClassCode: e.target.value })}>
            {classes.map((c) => <MenuItem key={c.id} value={c.code}>{c.code} · {c.name}</MenuItem>)}
          </PickField>
          <TextField label="Reason and authority" value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} required multiline minRows={2} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.toClassCode || !f.reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

/** A change in accounting estimate: the new total useful life and residual value, applied from now on after approval. */
function EstimateDialog({ asset, onClose }: { asset: Asset; onClose: () => void }) {
  const [f, setF] = useState({ date: today(), usefulLifeMonths: String(asset.usefulLifeMonths ?? ''), residualValue: String(asset.residualValue), reason: '' })
  const save = useAction(() => api('/api/v1/property/adjustments/estimates', { method: 'POST', body: { assetId: asset.id, date: f.date,
    usefulLifeMonths: Number(f.usefulLifeMonths), residualValue: f.residualValue, reason: f.reason } }), [['fa-adjustments', asset.id], ['tasks']])
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Revise estimate · {asset.propertyNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Alert severity="info">Now {asset.usefulLifeMonths} months, residual {peso(asset.residualValue)}, book value {peso(asset.bookValue)}. After approval the book value less the new residual value is spread over the months left of the new life; past depreciation is not changed.</Alert>
          <TextField type="date" label="Date" value={f.date} onChange={(e) => setF({ ...f, date: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="New total useful life (months)" value={f.usefulLifeMonths} onChange={(e) => setF({ ...f, usefulLifeMonths: e.target.value })} required slotProps={{ htmlInput: { inputMode: 'numeric' } }} />
          <TextField label="New residual value" value={f.residualValue} onChange={(e) => setF({ ...f, residualValue: e.target.value })} required slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
          <TextField label="Basis of the new estimate" value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} required multiline minRows={2}
            helperText="e.g. an engineering assessment or the property inspection report" />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.usefulLifeMonths || !f.reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function CardDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const { can } = useSession()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const card = useQuery({ queryKey: ['fa-card', id], queryFn: () => api<PropertyCard>(`/api/v1/property/assets/${id}`) })
  const [reporting, setReporting] = useState('')
  const [extra, setExtra] = useState<'' | 'tag' | 'repair' | 'impair' | 'improve' | 'reclassify' | 'estimate' | 'gate'>('')
  const adjustments = useQuery({ queryKey: ['fa-adjustments', id], queryFn: () => api<Adjustment[]>(`/api/v1/property/adjustments?assetId=${id}`) })
  const status = useAction((p: { status: string; reason: string }) => api(`/api/v1/property/assets/${id}/status`, { method: 'POST', body: p }), [['fa-card', id], ['fa-assets']])
  const a = card.data?.asset
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{a ? `${carried(a.kind) ? 'Property card' : 'Semi-expendable property card'} · ${a.propertyNo}` : 'Property card'} {a && <StatusChip status={a.status} />}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={card.error ?? status.error} />
        {a && (
          <>
            <Typography sx={{ mb: 1 }}>{a.description}{a.model ? ` · ${a.model}` : ''}{a.serialNo ? ` · SN ${a.serialNo}` : ''}</Typography>
            <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>
              <Chip label={`${a.classCode} · ${kindName(a.kind)}`} /><Chip label={fundName(a.fundCode)} /><Chip label={officeName(a.orgUnitCode)} />
              {a.location && <Chip label={a.location} />}{a.custodianName && <Chip label={`Custodian ${a.custodianName}`} />}
              <Chip label={`Cost ${peso(a.acquisitionCost)} · ${formatDate(a.acquisitionDate)}`} />
              {carried(a.kind) && <Chip label={`${a.usefulLifeMonths} months · residual ${peso(a.residualValue)} · book value ${peso(a.bookValue)}`} />}
              {a.accumulatedImpairment > 0 && <Chip color="warning" label={`Impaired ${peso(a.accumulatedImpairment)}`} />}
              {a.iarNo && <Chip label={`${a.iarNo} · PO ${a.poNo} · DR ${a.drNo}`} />}{a.supplierName && <Chip label={a.supplierName} />}
              {a.warrantyUntil && <Chip label={`Warranty until ${formatDate(a.warrantyUntil)}`} />}
              {a.itemCode && <Chip label={`Item ${a.itemCode}`} />}
            </Stack>
            <Table size="small" aria-label="Property card">
              <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Event</TableCell><TableCell>Document</TableCell><TableCell>Custodian</TableCell><TableCell>Office</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Accumulated</TableCell><TableCell>Status</TableCell><TableCell>Remarks</TableCell><TableCell>Recorded on</TableCell></TableRow></TableHead>
              <TableBody>
                {card.data!.lines.map((l, i) => (
                  <TableRow key={i}>
                    <TableCell>{formatDate(l.date)}</TableCell><TableCell>{l.event.toLowerCase()}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{[l.docType, l.docNo].filter(Boolean).join(' ')}</TableCell>
                    <TableCell>{l.custodian}</TableCell><TableCell>{officeName(l.orgUnitCode)}</TableCell><TableCell align="right">{l.amount === null ? '' : peso(l.amount)}</TableCell>
                    <TableCell align="right">{l.accumulated === null ? '' : peso(l.accumulated)}</TableCell><TableCell>{l.status ? statusLabel(l.status) : ''}</TableCell><TableCell>{l.remarks}</TableCell>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>{l.recordedAt ? manilaTime(l.recordedAt) : ''}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
            <AssetPhotos assetId={a.id} propertyNo={a.propertyNo} />
            <DocumentHistory types={['FA_ASSET', 'FA_REGISTER', 'FA_ADJUSTMENT', 'FA_IMPAIRMENT']} refs={[a.id, a.propertyNo]} />
            {(adjustments.data ?? []).length > 0 && (
              <>
                <Typography variant="subtitle2" sx={{ mt: 2, mb: 1 }}>Improvements and reclassifications</Typography>
                <Table size="small" aria-label="Improvements and reclassifications">
                  <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Kind</TableCell><TableCell>Details</TableCell><TableCell align="right">Amount</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
                  <TableBody>
                    {adjustments.data!.map((x) => (
                      <TableRow key={x.id}>
                        <TableCell>{formatDate(x.date)}</TableCell>
                        <TableCell>{x.kind === 'IMPROVEMENT' ? 'Capitalized improvement' : 'Reclassification'}</TableCell>
                        <TableCell>{x.kind === 'IMPROVEMENT' ? `${x.description}${x.addedLifeMonths ? ` · life +${x.addedLifeMonths} months` : ''}${x.reference ? ` · ${x.reference}` : ''}` : `${x.fromClass} → ${x.toClass} · ${x.description}`}</TableCell>
                        <TableCell align="right">{x.amount === null ? '' : peso(x.amount)}</TableCell>
                        <TableCell><StatusChip status={x.status} /></TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </>
            )}
          </>
        )}
      </DialogContent>
      <DialogActions>
        {a && can('fa:asset:manage') && carried(a.kind) && !a.expensed && !['DISPOSED', 'PENDING', 'REJECTED'].includes(a.status) && <>
          <Button onClick={() => setExtra('improve')}>Improvement</Button>
          <Button onClick={() => setExtra('reclassify')}>Reclassify</Button>
          {a.usefulLifeMonths != null && <Button onClick={() => setExtra('estimate')}>Revise estimate</Button>}
        </>}
        {a && can('fa:asset:manage') && ['IN_STORAGE', 'ISSUED', 'FOR_REPAIR'].includes(a.status) && (
          <PickField size="small" label="Report…" value="" onChange={(e) => setReporting(e.target.value)} sx={{ minWidth: 200 }}>
            {(a.status === 'FOR_REPAIR' ? ['IN_SERVICE'] : ['FOR_REPAIR', 'UNSERVICEABLE', 'LOST', 'STOLEN', 'DAMAGED', 'DESTROYED']).map((s) => <MenuItem key={s} value={s}>{s === 'IN_SERVICE' ? 'back in service' : statusLabel(s)}</MenuItem>)}
          </PickField>
        )}
        {a && a.propertyNo && a.status !== 'DISPOSED' && <Button onClick={() => setExtra('tag')}>Tag</Button>}
        {a && can('fa:asset:manage') && ['IN_STORAGE', 'ISSUED'].includes(a.status) && <Button onClick={() => setExtra('repair')}>Send for repair</Button>}
        {a && can('fa:asset:manage') && ['IN_STORAGE', 'ISSUED'].includes(a.status) && <Button onClick={() => setExtra('gate')}>Gate pass</Button>}
        {a && can('fa:impairment:prepare') && !a.expensed && !['DISPOSED', 'PENDING', 'REJECTED', 'LIFE_ENDED'].includes(a.status) && (
          <Button onClick={() => setExtra('impair')}>Impair</Button>
        )}
        {a && a.propertyNo && <PrintButton type="PROPERTY_CARD" docRef={a.id} label="Property card" title={`Property Card ${a.propertyNo}`} />}
        {a && a.propertyNo && carried(a.kind) && <PrintButton type="PPE_LEDGER_CARD" docRef={a.id} label="PPE ledger card" title={`PPE Ledger Card ${a.propertyNo}`} />}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {a && extra === 'tag' && <TagDialog asset={a} onClose={() => setExtra('')} />}
      {a && extra === 'repair' && <SendForRepairDialog asset={a} onClose={() => setExtra('')} />}
      {a && extra === 'gate' && <GatePassDialog asset={a} onClose={() => setExtra('')} />}
      {a && extra === 'impair' && <ImpairmentDialog asset={a} onClose={() => setExtra('')} />}
      {a && extra === 'improve' && <ImprovementDialog asset={a} onClose={() => setExtra('')} />}
      {a && extra === 'reclassify' && <ReclassifyDialog asset={a} onClose={() => setExtra('')} />}
      {a && extra === 'estimate' && <EstimateDialog asset={a} onClose={() => setExtra('')} />}
      {reporting && (
        <ReasonDialog open title={`Report ${reporting === 'IN_SERVICE' ? 'back in service' : statusLabel(reporting)}`} confirmLabel="Record" busy={status.isPending} error={status.error}
          description="State what happened and the report it is based on (e.g. RLSDDP, IIRUP, repair job order)."
          onConfirm={(r) => status.mutate({ status: reporting, reason: r }, { onSuccess: () => setReporting('') })} onClose={() => setReporting('')} />
      )}
    </Dialog>
  )
}

export function useEmployees() {
  return useQuery({ queryKey: ['fa-employees'], queryFn: () => api<PropertyEmployee[]>('/api/v1/property/employees') }).data ?? []
}

function AssignDialog({ assets, onClose }: { assets: Asset[]; onClose: () => void }) {
  const officeName = useOfficeNames()
  const employees = useEmployees()
  const [h, setH] = useState({ employeeId: '', issueDate: today(), remarks: '', reissueJustification: '' })
  const keys = [['fa-assets'], ['fa-accountabilities']]
  const save = useAction(async () => {
    const acc = await api<Accountability>('/api/v1/property/accountabilities', { method: 'POST', body: { ...h, remarks: h.remarks || null,
      reissueJustification: h.reissueJustification || null, assetIds: assets.map((a) => a.id) } })
    return api<Accountability>(`/api/v1/property/accountabilities/${acc.id}/issue`, { method: 'POST', body: {} })
  }, keys)
  const doc = accountabilityFor(assets[0]?.kind ?? 'PPE')
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Issue {doc} for {assets.length} item(s)</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField label="Employee" value={h.employeeId} onChange={(e) => setH({ ...h, employeeId: e.target.value })} required>
            {employees.map((e) => <MenuItem key={e.id} value={e.id}>{e.employeeNo} · {e.name} ({officeName(e.orgUnitCode)})</MenuItem>)}
          </PickField>
          <TextField type="date" label="Issue date" value={h.issueDate} onChange={(e) => setH({ ...h, issueDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Remarks" value={h.remarks} onChange={(e) => setH({ ...h, remarks: e.target.value })} />
          {(save.error instanceof ApiError && save.error.code === 'SAME_NATURE_HELD' || h.reissueJustification) && (
            <TextField label="Why another item of the same kind is issued now" required multiline minRows={2} value={h.reissueJustification}
              onChange={(e) => setH({ ...h, reissueJustification: e.target.value })}
              helperText="COA Circular 2022-004 §4.10: a low-valued item of the same nature is not issued before the earlier one's useful life ends, unless justified" />
          )}
        </Stack>
        <Typography variant="body2" sx={{ mt: 2 }}>{assets.map((a) => a.propertyNo).join(', ')} · {peso(assets.reduce((s, a) => s + a.acquisitionCost, 0))}</Typography>
        {doc === 'ICS' && assets.some((a) => !a.expensed) && <Alert severity="info" sx={{ mt: 1 }}>Semi-expendables are charged to expense when first issued on an ICS.</Alert>}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !h.employeeId} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Issue {doc}</Button>
      </DialogActions>
    </Dialog>
  )
}

// --- PAR / ICS ---

function Accountabilities() {
  const { can } = useSession()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const [type, setType] = useState('')
  const list = useQuery({ queryKey: ['fa-accountabilities', type], queryFn: () => api<Accountability[]>(`/api/v1/property/accountabilities${type ? `?type=${type}` : ''}`) })
  const [open, setOpen] = useState<Accountability | null>(null)
  const [voiding, setVoiding] = useState<Accountability | null>(null)
  const [acknowledging, setAcknowledging] = useState<Accountability | null>(null)
  const [who, setWho] = useState('')
  const keys = [['fa-accountabilities'], ['fa-assets']]
  const voidIt = useAction((p: { id: string; reason: string }) => api(`/api/v1/property/accountabilities/${p.id}/void`, { method: 'POST', body: { reason: p.reason } }), keys)
  const ack = useAction((p: { id: string; receivedBy: string }) => api(`/api/v1/property/accountabilities/${p.id}/acknowledge`, { method: 'POST', body: { receivedBy: p.receivedBy, receivedAt: today() } }), keys)
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>Select property in storage on the Register tab to issue a PAR (PPE) or ICS (semi-expendable). Voided documents stay listed.</Typography>
      <PickField size="small" label="Type" value={type} onChange={(e) => setType(e.target.value)} sx={{ minWidth: 160, mb: 2 }}>
        <MenuItem value="">PAR and ICS</MenuItem><MenuItem value="PAR">PAR</MenuItem><MenuItem value="ICS">ICS (RegSPI)</MenuItem>
      </PickField>
      <ErrorAlert error={list.error ?? voidIt.error ?? ack.error} />
      <Table size="small" aria-label="PAR and ICS">
        <TableHead><TableRow><TableCell>Number</TableCell><TableCell>Date</TableCell><TableCell>Employee</TableCell><TableCell>Office</TableCell><TableCell align="right">Items</TableCell><TableCell align="right">Cost</TableCell><TableCell>Received by</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((a) => (
            <TableRow key={a.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{a.docNo ?? '—'}{a.valueClass && <Chip size="small" variant="outlined" sx={{ ml: 1 }} label={a.valueClass === 'LOW' ? 'Low-valued' : 'High-valued'} />}</TableCell><TableCell>{formatDate(a.issueDate)}</TableCell><TableCell>{a.employeeNo} · {a.employeeName}</TableCell>
              <TableCell>{officeName(a.orgUnitCode)}</TableCell><TableCell align="right">{a.lines.length}</TableCell><TableCell align="right">{peso(a.totalCost)}</TableCell>
              <TableCell>{a.receivedByName ? `${a.receivedByName} · ${formatDate(a.receivedAt)}` : ''}</TableCell><TableCell><StatusChip status={a.status} /></TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                {a.status === 'ISSUED' && can('fa:asset:manage') && <Button size="small" onClick={() => { setWho(a.employeeName); setAcknowledging(a) }}>Acknowledged…</Button>}
                {(a.status === 'ISSUED' || a.status === 'ACKNOWLEDGED') && can('fa:asset:manage') && <Button size="small" color="error" onClick={() => setVoiding(a)}>Void</Button>}
                <Button size="small" onClick={() => setOpen(a)}>Open</Button>
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={9}>None yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {open && (
        <Dialog open onClose={() => setOpen(null)} fullWidth maxWidth="md">
          <DialogTitle>{open.type === 'PAR' ? 'Property Acknowledgement Receipt' : 'Inventory Custodian Slip'} {open.docNo}</DialogTitle>
          <DialogContent>
            <Typography sx={{ mb: 1 }}>{open.employeeNo} · {open.employeeName}{open.position ? `, ${open.position}` : ''} · {officeName(open.orgUnitCode)} · {fundName(open.fundCode)} · issued {formatDate(open.issueDate)}</Typography>
            {open.voidReason && <Alert severity="warning" sx={{ mb: 1 }}>{open.status === 'VOIDED' ? 'Voided' : 'Cancelled'}: {open.voidReason}</Alert>}
            <Table size="small">
              <TableHead><TableRow><TableCell>Property no.</TableCell><TableCell>Description</TableCell><TableCell>Serial</TableCell><TableCell align="right">Cost</TableCell><TableCell>Released</TableCell></TableRow></TableHead>
              <TableBody>{open.lines.map((l) => <TableRow key={l.assetId}><TableCell sx={{ fontFamily: 'monospace' }}>{l.propertyNo}</TableCell><TableCell>{l.description}</TableCell><TableCell>{l.serialNo}</TableCell><TableCell align="right">{peso(l.cost)}</TableCell><TableCell>{l.releasedOn ? `${formatDate(l.releasedOn)} · ${l.releasedByDoc}` : ''}</TableCell></TableRow>)}</TableBody>
            </Table>
            {open.receivedByName && <Typography variant="body2" sx={{ mt: 2 }}>Received by {open.receivedByName} on {formatDate(open.receivedAt)}</Typography>}
          </DialogContent>
          <DialogActions>
            {open.status !== 'DRAFT' && <PrintButton type={open.type === 'PAR' ? 'PROPERTY_ACKNOWLEDGMENT_RECEIPT' : 'INVENTORY_CUSTODIAN_SLIP'} docRef={open.id}
              label={`Print ${open.type}`} title={`${open.type === 'PAR' ? 'Property Acknowledgment Receipt' : 'Inventory Custodian Slip'} ${open.docNo ?? ''}`} />}
            <Button onClick={() => setOpen(null)}>Close</Button>
          </DialogActions>
        </Dialog>
      )}
      {acknowledging && (
        <Dialog open onClose={() => setAcknowledging(null)} fullWidth maxWidth="xs">
          <DialogTitle>Acceptance by the end-user</DialogTitle>
          <DialogContent><TextField label="Received by" value={who} onChange={(e) => setWho(e.target.value)} fullWidth sx={{ mt: 1 }} /></DialogContent>
          <DialogActions><Button onClick={() => setAcknowledging(null)}>Cancel</Button>
            <Button variant="contained" disabled={!who.trim() || ack.isPending} onClick={() => ack.mutate({ id: acknowledging.id, receivedBy: who }, { onSuccess: () => setAcknowledging(null) })}>Record</Button></DialogActions>
        </Dialog>
      )}
      {voiding && (
        <ReasonDialog open title={`Void ${voiding.docNo}`} confirmLabel="Void" danger busy={voidIt.isPending} error={voidIt.error}
          description="The items return to storage; an ICS's expense is reversed. The voided document stays on record."
          onConfirm={(r) => voidIt.mutate({ id: voiding.id, reason: r }, { onSuccess: () => setVoiding(null) })} onClose={() => setVoiding(null)} />
      )}
    </>
  )
}

// --- transfers and returns ---

function Transfers() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['fa-transfers'], queryFn: () => api<PropertyTransfer[]>('/api/v1/property/transfers') })
  const keys = [['fa-transfers'], ['fa-assets']]
  const submit = useAction((id: string) => api(`/api/v1/property/transfers/${id}/submit`, { method: 'POST', body: {} }), keys)
  const [cancelling, setCancelling] = useState<PropertyTransfer | null>(null)
  const cancel = useAction((c: { id: string; reason: string }) => api(`/api/v1/property/transfers/${c.id}/cancel`, { method: 'POST', body: { reason: c.reason } }), keys)
  const [creating, setCreating] = useState(false)
  return (
    <>
      {can('fa:transfer:create') && <Button variant="contained" sx={{ mb: 2 }} onClick={() => setCreating(true)}>New transfer or return</Button>}
      <ErrorAlert error={list.error ?? submit.error ?? cancel.error} />
      <Table size="small" aria-label="Property transfers">
        <TableHead><TableRow><TableCell>Number</TableCell><TableCell>Type</TableCell><TableCell>Date</TableCell><TableCell>From</TableCell><TableCell>To</TableCell><TableCell>Items</TableCell><TableCell>New PAR/ICS</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((t) => (
            <TableRow key={t.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{t.docNo ?? '—'}</TableCell><TableCell>{t.type === 'TRANSFER' ? 'transfer' : 'return to storage'}</TableCell>
              <TableCell>{formatDate(t.date)}</TableCell><TableCell>{t.fromEmployee}</TableCell><TableCell>{t.toEmployee ? `${t.toEmployee} (${t.toOrgUnitCode})` : 'storage'}</TableCell>
              <TableCell>{t.lines.map((l) => l.propertyNo).join(', ')}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{t.newAccountabilityNo ?? ''}</TableCell>
              <TableCell><StatusChip status={t.status} /></TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>
                {t.status !== 'DRAFT' && <PrintButton size="small" type="PROPERTY_TRANSFER_REPORT" docRef={t.id} label="Print PTR" title={`Property Transfer Report ${t.docNo ?? ''}`} />}
                {t.status !== 'DRAFT' && <PrintButton size="small" type="INVENTORY_TRANSFER_REPORT" docRef={t.id} label="Print ITR (semi-expendables)" title={`Inventory Transfer Report ${t.docNo ?? ''}`} />}
                {t.status !== 'DRAFT' && t.type === 'RETURN' && <PrintButton size="small" type="RRSP" docRef={t.id} label="Print RRSP (semi-expendables)" title={`Receipt of Returned Semi-expendable Property ${t.docNo ?? ''}`} />}
                {t.status === 'DRAFT' && t.mine && <Button size="small" disabled={submit.isPending} onClick={() => submit.mutate(t.id)}>Submit</Button>}
                {t.status === 'DRAFT' && t.mine && <Button size="small" color="error" onClick={() => setCancelling(t)}>Cancel draft…</Button>}
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={9}>None yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <TransferDialog onClose={() => setCreating(false)} />}
      {cancelling && <ReasonDialog open title="Cancel draft transfer" confirmLabel="Cancel draft" danger reasonRequired={false} busy={cancel.isPending} error={cancel.error}
        description="The draft is set aside; the property stays where it is."
        onConfirm={(r) => cancel.mutate({ id: cancelling.id, reason: r }, { onSuccess: () => setCancelling(null) })} onClose={() => setCancelling(null)} />}
    </>
  )
}

function TransferDialog({ onClose }: { onClose: () => void }) {
  const officeName = useOfficeNames()
  const employees = useEmployees()
  const units = useUnits()
  const [h, setH] = useState({ type: 'TRANSFER', fromEmployeeId: '', toEmployeeId: '', toOrgUnitId: '', date: today(), reason: '' })
  const from = employees.find((e) => e.id === h.fromEmployeeId)
  const held = useQuery({ queryKey: ['fa-employee', h.fromEmployeeId], enabled: !!h.fromEmployeeId,
    queryFn: () => api<EmployeeAccountability>(`/api/v1/property/reports/employee/${h.fromEmployeeId}`) })
  const assets = useQuery({ queryKey: ['fa-assets', 'ISSUED', ''], queryFn: () => api<AssetMasterList>('/api/v1/property/assets?status=ISSUED&q=') })
  const mine = (assets.data?.rows ?? []).filter((a) => held.data?.held.some((x) => x.propertyNo === a.propertyNo))
  const [chosen, setChosen] = useState<Record<string, string>>({})
  const save = useAction(() => api('/api/v1/property/transfers', { method: 'POST', body: { ...h, toEmployeeId: h.type === 'TRANSFER' ? h.toEmployeeId : null, toOrgUnitId: h.toOrgUnitId || null,
    lines: Object.entries(chosen).map(([assetId, condition]) => ({ assetId, condition: condition || null })) } }), [['fa-transfers']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>New property transfer or return</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
          <PickField label="Type" value={h.type} onChange={(e) => setH({ ...h, type: e.target.value })} sx={{ minWidth: 200 }}>
            <MenuItem value="TRANSFER">Transfer to an employee (PTR/ITR)</MenuItem><MenuItem value="RETURN">Return to storage (RRP/RRSP)</MenuItem>
          </PickField>
          <PickField label="From (holder)" value={h.fromEmployeeId} onChange={(e) => { setH({ ...h, fromEmployeeId: e.target.value }); setChosen({}) }} sx={{ minWidth: 240 }} required>
            {employees.map((e) => <MenuItem key={e.id} value={e.id}>{e.employeeNo} · {e.name}</MenuItem>)}
          </PickField>
          {h.type === 'TRANSFER' && (
            <PickField label="To" value={h.toEmployeeId} onChange={(e) => setH({ ...h, toEmployeeId: e.target.value })} sx={{ minWidth: 240 }} required>
              {employees.filter((e) => e.id !== h.fromEmployeeId).map((e) => <MenuItem key={e.id} value={e.id}>{e.employeeNo} · {e.name} ({officeName(e.orgUnitCode)})</MenuItem>)}
            </PickField>
          )}
          {h.type === 'TRANSFER' && (
            <PickField label="Receiving office" value={h.toOrgUnitId} onChange={(e) => setH({ ...h, toOrgUnitId: e.target.value })} sx={{ minWidth: 200 }} helperText="blank: the employee's office">
              <MenuItem value="">The employee's office</MenuItem>
              {units.map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
            </PickField>
          )}
          <TextField type="date" label="Date" value={h.date} onChange={(e) => setH({ ...h, date: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
        <TextField label="Reason" value={h.reason} onChange={(e) => setH({ ...h, reason: e.target.value })} fullWidth required sx={{ my: 1 }} />
        {from && (
          <Table size="small" aria-label="Items held">
            <TableHead><TableRow><TableCell padding="checkbox" /><TableCell>Property no.</TableCell><TableCell>Description</TableCell><TableCell>Condition</TableCell></TableRow></TableHead>
            <TableBody>
              {mine.map((a) => (
                <TableRow key={a.id}>
                  <TableCell padding="checkbox"><Checkbox checked={a.id in chosen} onChange={(e) => { const c = { ...chosen }; if (e.target.checked) c[a.id] = ''; else delete c[a.id]; setChosen(c) }}
                    slotProps={{ input: { 'aria-label': `Choose ${a.propertyNo}` } }} /></TableCell>
                  <TableCell sx={{ fontFamily: 'monospace' }}>{a.propertyNo}</TableCell><TableCell>{a.description}</TableCell>
                  <TableCell><TextField size="small" value={chosen[a.id] ?? ''} disabled={!(a.id in chosen)} onChange={(e) => setChosen({ ...chosen, [a.id]: e.target.value })} slotProps={{ htmlInput: { 'aria-label': `Condition, ${a.propertyNo}` } }} /></TableCell>
                </TableRow>
              ))}
              {mine.length === 0 && <TableRow><TableCell colSpan={4}>{from.name} holds no issued property.</TableCell></TableRow>}
            </TableBody>
          </Table>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !h.reason.trim() || Object.keys(chosen).length === 0} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save draft</Button>
      </DialogActions>
    </Dialog>
  )
}

// --- depreciation ---

function Depreciation() {
  const { can } = useSession()
  const officeName = useOfficeNames()
  const runs = useQuery({ queryKey: ['fa-runs'], queryFn: () => api<DepreciationRun[]>('/api/v1/property/depreciation') })
  const [month, setMonth] = useState(today().slice(0, 7))
  const keys = [['fa-runs'], ['fa-assets']]
  const prepare = useAction(() => api('/api/v1/property/depreciation', { method: 'POST', body: { month } }), keys)
  const submit = useAction((id: string) => api(`/api/v1/property/depreciation/${id}/submit`, { method: 'POST', body: {} }), keys)
  const cancel = useAction((id: string) => api(`/api/v1/property/depreciation/${id}/cancel`, { method: 'POST', body: {} }), keys)
  const [open, setOpen] = useState<DepreciationRun | null>(null)
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>Straight line over each class's useful life to its residual value; months not yet run are caught up. The chief accountant approves each run before it posts.</Typography>
      {can('fa:depreciation:prepare') && (
        <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
          <TextField type="month" size="small" label="Month" value={month} onChange={(e) => setMonth(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <Button variant="contained" disabled={prepare.isPending || !month} onClick={() => prepare.mutate(undefined)}>Prepare run</Button>
        </Stack>
      )}
      <ErrorAlert error={runs.error ?? prepare.error ?? submit.error ?? cancel.error} />
      <Table size="small" aria-label="Depreciation runs">
        <TableHead><TableRow><TableCell>Month</TableCell><TableCell align="right">Assets</TableCell><TableCell align="right">Depreciation</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(runs.data ?? []).map((r) => (
            <TableRow key={r.id}>
              <TableCell>{r.period}</TableCell><TableCell align="right">{r.lines.length}</TableCell><TableCell align="right">{peso(r.totalAmount)}</TableCell><TableCell><StatusChip status={r.status} /></TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                {r.status === 'DRAFT' && r.mine && <Button size="small" onClick={() => submit.mutate(r.id)}>Submit</Button>}
                {r.status === 'DRAFT' && r.mine && <Button size="small" color="error" onClick={() => cancel.mutate(r.id)}>Cancel</Button>}
                <Button size="small" onClick={() => setOpen(r)}>Open</Button>
              </TableCell>
            </TableRow>
          ))}
          {runs.data?.length === 0 && <TableRow><TableCell colSpan={5}>No runs yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {open && (
        <Dialog open onClose={() => setOpen(null)} fullWidth maxWidth="md">
          <DialogTitle>Depreciation {open.period} · {peso(open.totalAmount)}</DialogTitle>
          <DialogContent>
            <Table size="small">
              <TableHead><TableRow><TableCell>Property no.</TableCell><TableCell>Description</TableCell><TableCell>Class</TableCell><TableCell>Office</TableCell><TableCell align="right">Months</TableCell><TableCell align="right">Amount</TableCell><TableCell align="right">Accumulated after</TableCell></TableRow></TableHead>
              <TableBody>{open.lines.map((l) => <TableRow key={l.propertyNo}><TableCell sx={{ fontFamily: 'monospace' }}>{l.propertyNo}</TableCell><TableCell>{l.description}</TableCell><TableCell>{l.classCode}</TableCell><TableCell>{officeName(l.orgUnitCode)}</TableCell><TableCell align="right">{l.months}</TableCell><TableCell align="right">{peso(l.amount)}</TableCell><TableCell align="right">{peso(l.accumulatedAfter)}</TableCell></TableRow>)}</TableBody>
            </Table>
          </DialogContent>
          <DialogActions><Button onClick={() => setOpen(null)}>Close</Button></DialogActions>
        </Dialog>
      )}
    </>
  )
}

// --- disposals ---

function Disposals() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['fa-disposals'], queryFn: () => api<PropertyDisposal[]>('/api/v1/property/disposals') })
  const keys = [['fa-disposals'], ['fa-assets']]
  const submit = useAction((id: string) => api(`/api/v1/property/disposals/${id}/submit`, { method: 'POST', body: {} }), keys)
  const [cancelling, setCancelling] = useState<PropertyDisposal | null>(null)
  const cancel = useAction((c: { id: string; reason: string }) => api(`/api/v1/property/disposals/${c.id}/cancel`, { method: 'POST', body: { reason: c.reason } }), keys)
  const [creating, setCreating] = useState(false)
  return (
    <>
      {can('fa:dispose:create') && <Button variant="contained" sx={{ mb: 2 }} onClick={() => setCreating(true)}>New disposal</Button>}
      <ErrorAlert error={list.error ?? submit.error ?? cancel.error} />
      <Table size="small" aria-label="Disposals">
        <TableHead><TableRow><TableCell>Number</TableCell><TableCell>Date</TableCell><TableCell>Mode</TableCell><TableCell>Items</TableCell><TableCell align="right">Proceeds</TableCell><TableCell align="right">Gain / loss</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((d) => (
            <TableRow key={d.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{d.docNo ?? '—'}</TableCell><TableCell>{formatDate(d.date)}</TableCell><TableCell>{d.modeName}</TableCell>
              <TableCell>{d.lines.map((l) => l.propertyNo).join(', ')}</TableCell><TableCell align="right">{peso(d.proceeds)}</TableCell>
              <TableCell align="right">{d.status === 'APPROVED' ? peso(d.lines.reduce((s, l) => s + (l.gainLoss ?? 0), 0)) : ''}</TableCell><TableCell><StatusChip status={d.status} /></TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>
                {d.status === 'DRAFT' && d.mine && <Button size="small" disabled={submit.isPending} onClick={() => submit.mutate(d.id)}>Submit</Button>}
                {d.status === 'DRAFT' && d.mine && <Button size="small" color="error" onClick={() => setCancelling(d)}>Cancel draft…</Button>}
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={8}>None yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <DisposalDialog onClose={() => setCreating(false)} />}
      {cancelling && <ReasonDialog open title="Cancel draft disposal" confirmLabel="Cancel draft" danger reasonRequired={false} busy={cancel.isPending} error={cancel.error}
        description="The draft is set aside; the property stays where it is."
        onConfirm={(r) => cancel.mutate({ id: cancelling.id, reason: r }, { onSuccess: () => setCancelling(null) })} onClose={() => setCancelling(null)} />}
    </>
  )
}

function DisposalDialog({ onClose }: { onClose: () => void }) {
  const modes = useQuery({ queryKey: ['fa-modes'], queryFn: () => api<DisposalMode[]>('/api/v1/property/disposal-modes') })
  const assets = useQuery({ queryKey: ['fa-assets', '', ''], queryFn: () => api<AssetMasterList>('/api/v1/property/assets?status=&q=') })
  const disposable = (assets.data?.rows ?? []).filter((a) => ['IN_STORAGE', 'UNSERVICEABLE', 'LOST', 'STOLEN', 'DAMAGED', 'DESTROYED'].includes(a.status))
  const [h, setH] = useState({ mode: '', date: today(), reason: '' })
  const [chosen, setChosen] = useState<Record<string, string>>({})
  const mode = (modes.data ?? []).find((m) => m.code === h.mode)
  const save = useAction(() => api('/api/v1/property/disposals', { method: 'POST', body: { ...h, lines: Object.entries(chosen).map(([assetId, p]) => ({ assetId, proceeds: p || null })) } }),
    [['fa-disposals']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>New disposal</DialogTitle>
      <DialogContent>
        <ErrorAlert error={modes.error ?? save.error} />
        <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
          <PickField label="Mode of disposal" value={h.mode} onChange={(e) => setH({ ...h, mode: e.target.value })} sx={{ minWidth: 240 }} required>
            {(modes.data ?? []).map((m) => <MenuItem key={m.code} value={m.code}>{m.name}</MenuItem>)}
          </PickField>
          <TextField type="date" label="Date" value={h.date} onChange={(e) => setH({ ...h, date: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
        <TextField label="Basis (IIRUP, committee resolution, RLSDDP)" value={h.reason} onChange={(e) => setH({ ...h, reason: e.target.value })} fullWidth required sx={{ my: 1 }} />
        <Table size="small" aria-label="Disposable property">
          <TableHead><TableRow><TableCell padding="checkbox" /><TableCell>Property no.</TableCell><TableCell>Description</TableCell><TableCell>Status</TableCell><TableCell align="right">Book value</TableCell><TableCell>Proceeds</TableCell></TableRow></TableHead>
          <TableBody>
            {disposable.map((a) => (
              <TableRow key={a.id}>
                <TableCell padding="checkbox"><Checkbox checked={a.id in chosen} onChange={(e) => { const c = { ...chosen }; if (e.target.checked) c[a.id] = ''; else delete c[a.id]; setChosen(c) }}
                  slotProps={{ input: { 'aria-label': `Choose ${a.propertyNo}` } }} /></TableCell>
                <TableCell sx={{ fontFamily: 'monospace' }}>{a.propertyNo}</TableCell><TableCell>{a.description}</TableCell><TableCell><StatusChip status={a.status} /></TableCell>
                <TableCell align="right">{a.expensed ? 'expensed' : peso(a.bookValue)}</TableCell>
                <TableCell><TextField size="small" value={chosen[a.id] ?? ''} disabled={!(a.id in chosen) || !mode?.proceeds} onChange={(e) => setChosen({ ...chosen, [a.id]: e.target.value })}
                  slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `Proceeds, ${a.propertyNo}` } }} sx={{ width: 140, minWidth: 140 }} /></TableCell>
              </TableRow>
            ))}
            {disposable.length === 0 && <TableRow><TableCell colSpan={6}>No property in storage or reported unserviceable, lost or destroyed.</TableCell></TableRow>}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !h.mode || !h.reason.trim() || Object.keys(chosen).length === 0} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save draft</Button>
      </DialogActions>
    </Dialog>
  )
}

// --- reports ---

function Reports() {
  const officeName = useOfficeNames()
  const employees = useEmployees()
  const classes = useActiveClasses()
  const [classCode, setClassCode] = useState('')
  const [employeeId, setEmployeeId] = useState('')
  const [asOf, setAsOf] = useState(today())
  const by = useReportBy(asOf)
  const lapsing = useQuery({ queryKey: ['fa-lapsing', classCode, asOf, by.param],
    queryFn: () => api<Lapsing>(`/api/v1/property/reports/lapsing?asOf=${asOf}${classCode ? `&classCode=${classCode}` : ''}${by.param}`) })
  const emp = useQuery({ queryKey: ['fa-employee', employeeId, asOf], enabled: !!employeeId, queryFn: () => api<EmployeeAccountability>(`/api/v1/property/reports/employee/${employeeId}?asOf=${asOf}`) })
  const warranty = useQuery({ queryKey: ['fa-warranty', asOf], queryFn: () => api<Asset[]>(`/api/v1/property/reports/warranty?asOf=${asOf}`) })
  return (
    <>
      <CoaReports reports={[
        { type: 'LAPSING_SCHEDULE', label: 'Lapsing schedule (schedule of depreciation)', dates: 'asOf', byDimension: true },
        { type: 'ASSET_MASTER_LIST', label: 'Asset master list', dates: 'asOf', byDimension: true },
        { type: 'PROPERTY_INVENTORY_FORM', label: 'Property inventory form (per accountable officer)', dates: 'asOf',
          choose: { label: 'Accountable officer', options: employees.map((e) => ({ value: e.id, label: `${e.employeeNo} · ${e.name}` })) } },
        { type: 'COS_UNDERTAKING', label: 'Letter of undertaking (contract of service / job order)', dates: 'asOf',
          choose: { label: 'Worker', options: employees.filter((e) => e.employmentType && e.employmentType !== 'PLANTILLA')
            .map((e) => ({ value: e.id, label: `${e.employeeNo} · ${e.name}` })) } },
        { type: 'PAR_REGISTER', label: 'PARs issued', dates: 'period' },
        { type: 'ICS_REGISTER', label: 'ICSs issued', dates: 'period' },
        { type: 'PROPERTY_TRANSACTIONS', label: 'Property card transactions', dates: 'period' },
        { type: 'RTA_REGISTER', label: 'Transfers of accountability', dates: 'period' },
        { type: 'DISPOSAL_REGISTER', label: 'Unserviceable property inspected and disposed', dates: 'period' },
        { type: 'RLSDDP_REGISTER', label: 'Lost, stolen, damaged or destroyed property', dates: 'period' },
        { type: 'PROPERTY_COUNTS', label: 'Physical counts of property', dates: 'period' },
      ]} />
      <Typography variant="subtitle1">Lapsing schedule</Typography>
      <PickField size="small" label="Class" value={classCode} onChange={(e) => setClassCode(e.target.value)} sx={{ minWidth: 200, my: 1 }}>
        <MenuItem value="">All PPE</MenuItem>{classes.filter((c) => c.kind === 'PPE').map((c) => <MenuItem key={c.id} value={c.code}>{c.code} · {c.name}</MenuItem>)}
      </PickField>
      <Box sx={{ mb: 1 }}>{by.field}</Box>
      <ErrorAlert error={lapsing.error ?? emp.error ?? warranty.error} />
      <CoverageNote coverage={lapsing.data?.coverage} />
      <Table size="small" aria-label="Lapsing schedule" sx={{ mb: 3 }}>
        <TableHead><TableRow><TableCell>Property no.</TableCell><TableCell>Description</TableCell><TableCell>Office</TableCell><TableCell>Acquired</TableCell><TableCell align="right">Cost</TableCell><TableCell align="right">Monthly</TableCell><TableCell align="right">Accumulated</TableCell><TableCell align="right">Book value</TableCell><TableCell align="right">Months left</TableCell></TableRow></TableHead>
        <TableBody>
          {(lapsing.data?.rows ?? []).map((r) => (
            <TableRow key={r.propertyNo}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{r.propertyNo}</TableCell><TableCell>{r.description}</TableCell><TableCell>{officeName(r.orgUnitCode)}</TableCell><TableCell>{formatDate(r.acquisitionDate)}</TableCell>
              <TableCell align="right">{peso(r.cost)}</TableCell><TableCell align="right">{r.monthly === null ? '' : peso(r.monthly)}</TableCell><TableCell align="right">{peso(r.accumulated)}</TableCell>
              <TableCell align="right">{peso(r.bookValue)}</TableCell><TableCell align="right">{r.remainingMonths ?? ''}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {lapsing.data && <Typography sx={{ mb: 3 }}>Cost {peso(lapsing.data.cost)} · accumulated {peso(lapsing.data.accumulated)} · book value {peso(lapsing.data.bookValue)}</Typography>}
      <Typography variant="subtitle1">Employee accountability</Typography>
      <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
        <PickField size="small" label="Employee" value={employeeId} onChange={(e) => setEmployeeId(e.target.value)} sx={{ minWidth: 280 }}>
          {employees.map((e) => <MenuItem key={e.id} value={e.id}>{e.employeeNo} · {e.name}</MenuItem>)}
        </PickField>
        <TextField type="date" size="small" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
      </Stack>
      {emp.data && (
        <Table size="small" aria-label="Employee accountability" sx={{ mb: 3 }}>
          <TableHead><TableRow><TableCell>Property no.</TableCell><TableCell>Description</TableCell><TableCell>Document</TableCell><TableCell>Issued</TableCell><TableCell>Released</TableCell><TableCell align="right">Cost</TableCell></TableRow></TableHead>
          <TableBody>
            {[...emp.data.held, ...emp.data.history].map((i, k) => (
              <TableRow key={k} sx={{ opacity: i.released ? 0.6 : 1 }}>
                <TableCell sx={{ fontFamily: 'monospace' }}>{i.propertyNo}</TableCell><TableCell>{i.description}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{i.docNo}</TableCell>
                <TableCell>{formatDate(i.issued)}</TableCell><TableCell>{i.released ? `${formatDate(i.released)} · ${i.releasedBy}` : 'held'}</TableCell><TableCell align="right">{peso(i.cost)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
      {emp.data && <AccountabilitySummary name={emp.data.name} position={emp.data.position} employeeNo={emp.data.employeeNo} items={emp.data.held.length} cost={emp.data.heldCost} asOf={emp.data.asOf} />}
      <Typography variant="subtitle1">Under warranty</Typography>
      <Table size="small" aria-label="Property under warranty">
        <TableBody>
          {(warranty.data ?? []).map((a) => <TableRow key={a.id}><TableCell sx={{ fontFamily: 'monospace' }}>{a.propertyNo}</TableCell><TableCell>{a.description}</TableCell><TableCell>{a.supplierName}</TableCell><TableCell>until {formatDate(a.warrantyUntil)}</TableCell></TableRow>)}
          {warranty.data?.length === 0 && <TableRow><TableCell>None.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <InactiveReport />
    </>
  )
}

// --- classes ---

function Classes() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['fa-classes'], queryFn: () => api<AssetClass[]>('/api/v1/property/classes') })
  const [h, setH] = useState({ code: '', name: '', kind: 'PPE', usefulLifeMonths: '', residualPercent: '', depreciable: true })
  const save = useAction(() => api('/api/v1/property/classes', { method: 'POST', body: { ...h, usefulLifeMonths: h.depreciable && h.usefulLifeMonths ? Number(h.usefulLifeMonths) : null,
    residualPercent: h.depreciable ? h.residualPercent || null : null } }), [['fa-classes']])
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>Useful lives and residual values are PCSO's (GAM); each class is approved by the chief accountant. The class code is the subtype of the FA posting rules.</Typography>
      {can('fa:asset:manage') && (
        <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
          <TextField size="small" label="Code" value={h.code} onChange={(e) => setH({ ...h, code: e.target.value.toUpperCase() })} />
          <TextField size="small" label="Name" value={h.name} onChange={(e) => setH({ ...h, name: e.target.value })} sx={{ minWidth: 240 }} />
          <PickField size="small" label="Kind" value={h.kind} onChange={(e) => setH({ ...h, kind: e.target.value })} sx={{ minWidth: 180 }}>
            <MenuItem value="PPE">PPE</MenuItem><MenuItem value="SEMI_EXPENDABLE">Semi-expendable</MenuItem><MenuItem value="INTANGIBLE">Intangible asset (amortized)</MenuItem><MenuItem value="INVESTMENT_PROP">Investment property (PAS 40, cost model)</MenuItem>
          </PickField>
          {carried(h.kind) && <FormControlLabel control={<Checkbox checked={!h.depreciable} onChange={(_, c) => setH({ ...h, depreciable: !c })} />} label="Not depreciated (land, construction in progress)" />}
          {h.depreciable && <TextField size="small" label={carried(h.kind) ? 'Useful life (months)' : 'Estimated useful life (months)'} required value={h.usefulLifeMonths}
            onChange={(e) => setH({ ...h, usefulLifeMonths: e.target.value })} sx={{ width: 200 }} />}
          {carried(h.kind) && h.depreciable && <TextField size="small" label="Residual value (%)" value={h.residualPercent} onChange={(e) => setH({ ...h, residualPercent: e.target.value })} sx={{ width: 150 }} />}
          <Button variant="contained" disabled={save.isPending || !h.code || !h.name || (h.depreciable && !h.usefulLifeMonths)} onClick={() => save.mutate(undefined, { onSuccess: () => setH({ code: '', name: '', kind: 'PPE', usefulLifeMonths: '', residualPercent: '', depreciable: true }) })}>Request class</Button>
        </Stack>
      )}
      <ErrorAlert error={list.error ?? save.error} />
      <Table size="small" aria-label="Asset classes">
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Name</TableCell><TableCell>Kind</TableCell><TableCell align="right">Useful life</TableCell><TableCell align="right">Residual</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((c) => (
            <TableRow key={c.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{c.code}</TableCell><TableCell>{c.name}</TableCell><TableCell>{kindName(c.kind)}{c.measurement === 'REVALUATION' ? ' · revaluation model' : ''}</TableCell>
              <TableCell align="right">{c.usefulLifeMonths ? `${c.usefulLifeMonths} months` : ''}</TableCell><TableCell align="right">{c.residualPercent === null ? '' : `${c.residualPercent}%`}</TableCell>
              <TableCell><StatusChip status={c.status} /></TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={6}>No classes yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}
