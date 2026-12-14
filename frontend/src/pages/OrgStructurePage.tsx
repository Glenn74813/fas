import {
  Alert,
  Box,
  Button,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  MenuItem,
  Chip,
  Stack,
  Typography,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useMemo, useState } from 'react'
import { api } from '../api/client'
import type { Ref, UnitNode, UnitVersion } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, today, useAction } from '../app/components'
import { useFundNames } from '../app/names'
import { useSession } from '../app/session'
import { Link } from 'react-router'
import { PickField } from '../app/PickField'

interface Row extends UnitNode {
  depth: number
}

/** Orders units parent-first with depth, for an indented tree in a table. */
export function toTreeRows(units: UnitNode[]): Row[] {
  const children = new Map<string | null, UnitNode[]>()
  for (const u of units) {
    const key = u.parentId && units.some((p) => p.id === u.parentId) ? u.parentId : null
    children.set(key, [...(children.get(key) ?? []), u])
  }
  const rows: Row[] = []
  const walk = (parent: string | null, depth: number) => {
    for (const u of (children.get(parent) ?? []).sort((a, b) => a.code.localeCompare(b.code))) {
      rows.push({ ...u, depth })
      walk(u.id, depth + 1)
    }
  }
  walk(null, 0)
  return rows
}

export function OrgStructurePage() {
  const { can } = useSession()
  const [asOf, setAsOf] = useState(today())
  const units = useQuery({ queryKey: ['org-units', asOf], queryFn: () => api<UnitNode[]>(`/api/v1/org/units?asOf=${asOf}`) })
  const types = useQuery({ queryKey: ['unit-types'], queryFn: () => api<Ref[]>('/api/v1/org/unit-types') })
  const rows = useMemo(() => toTreeRows(units.data ?? []), [units.data])
  const [editing, setEditing] = useState<UnitNode | 'new' | null>(null)
  const [historyOf, setHistoryOf] = useState<UnitNode | null>(null)
  const [dimsOf, setDimsOf] = useState<UnitNode | null>(null)
  const [closing, setClosing] = useState<UnitNode | null>(null)

  return (
    <>
      <PageHeader title="Organization structure"
        subtitle="Changes take effect from a date and never rewrite history, so reports can use the structure as of any date."
        actions={can('org:unit:manage') && <Button variant="contained" onClick={() => setEditing('new')}>New unit</Button>} />
      <TextField type="date" label="Structure as of" value={asOf} onChange={(e) => setAsOf(e.target.value)}
        sx={{ maxWidth: 220, mb: 2 }} slotProps={{ inputLabel: { shrink: true } }} />
      <ErrorAlert error={units.error} />
      <Table size="small" aria-label="Org units">
        <TableHead>
          <TableRow>
            <TableCell>Code</TableCell><TableCell>Name</TableCell><TableCell>Type</TableCell>
            <TableCell>In this version since</TableCell><TableCell align="right">Actions</TableCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {rows.map((r) => (
            <TableRow key={r.id} hover>
              <TableCell sx={{ pl: 2 + r.depth * 3, fontFamily: 'monospace' }}>{r.code}</TableCell>
              <TableCell>{r.name}</TableCell>
              <TableCell>{types.data?.find((t) => t.code === r.unitType)?.name ?? r.unitType}</TableCell>
              <TableCell>{formatDate(r.validFrom)}</TableCell>
              <TableCell align="right">
                <Button size="small" onClick={() => setDimsOf(r)}>Reporting</Button>
                <Button size="small" onClick={() => setHistoryOf(r)}>History</Button>
                {can('org:unit:manage') && <Button size="small" onClick={() => setEditing(r)}>Change</Button>}
                {can('org:unit:manage') && <Button size="small" onClick={() => setClosing(r)}>Close…</Button>}
              </TableCell>
            </TableRow>
          ))}
          {rows.length === 0 && !units.isLoading && (
            <TableRow><TableCell colSpan={5}>No org units exist on {asOf}.</TableCell></TableRow>
          )}
        </TableBody>
      </Table>
      {editing && (
        <UnitDialog unit={editing === 'new' ? null : editing} units={units.data ?? []} types={types.data ?? []}
          onClose={() => setEditing(null)} />
      )}
      {dimsOf && <DimensionsDialog unit={dimsOf} onClose={() => setDimsOf(null)} />}
      {historyOf && <HistoryDialog unit={historyOf} units={units.data ?? []} onClose={() => setHistoryOf(null)} />}
      {closing && <CloseDialog unit={closing} units={units.data ?? []} onClose={() => setClosing(null)} />}
      <Successions />
      <Funds />
    </>
  )
}

interface FundRequest { id: string; code: string; name: string; reason: string; status: string; requestedAt: string; decisionReason: string | null }

/** The funds, and new ones requested by Accounting and approved by another person (e.g. a Printing Cost Fund, CL-011). */
function Funds() {
  const { can } = useSession()
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const requests = useQuery({ queryKey: ['fund-requests'], queryFn: () => api<FundRequest[]>('/api/v1/org/fund-requests') })
  const empty = { code: '', name: '', reason: '' }
  const [f, setF] = useState(empty)
  const request = useAction(() => api('/api/v1/org/fund-requests', { method: 'POST', body: f }), [['fund-requests'], ['tasks']])
  const open = (requests.data ?? []).filter((r) => r.status !== 'APPROVED')
  return (
    <>
      <Typography variant="h6" sx={{ mt: 4, mb: 1 }}>Funds</Typography>
      <Stack direction="row" sx={{ gap: 1, flexWrap: 'wrap', mb: 2 }}>
        {(funds.data ?? []).map((x) => <Chip key={x.code} label={`${x.code} · ${x.name}`} variant="outlined" />)}
      </Stack>
      {open.length > 0 && (
        <Table size="small" aria-label="Fund requests" sx={{ mb: 2 }}>
          <TableHead><TableRow><TableCell>Requested fund</TableCell><TableCell>Authority</TableCell><TableCell>Requested</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
          <TableBody>
            {open.map((r) => (
              <TableRow key={r.id}>
                <TableCell>{r.code} · {r.name}</TableCell><TableCell>{r.reason}</TableCell><TableCell>{formatDate(r.requestedAt)}</TableCell>
                <TableCell><Chip size="small" color={r.status === 'PENDING' ? 'warning' : 'default'} label={r.status === 'PENDING' ? 'Awaiting approval' : r.status === 'REJECTED' ? 'Disapproved' : 'Withdrawn'} />
                  {r.decisionReason && <Typography variant="caption" sx={{ display: 'block' }}>{r.decisionReason}</Typography>}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
      {can('org:fund:request') && (
        <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', alignItems: 'center' }}>
          <ErrorAlert error={request.error} />
          <TextField size="small" label="Fund code" value={f.code} onChange={(e) => setF({ ...f, code: e.target.value.toUpperCase() })} sx={{ width: 180 }} />
          <TextField size="small" label="Name" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} sx={{ minWidth: 240 }} />
          <TextField size="small" label="Authority (e.g. board resolution)" value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} sx={{ minWidth: 300, flex: 1 }} />
          <Button variant="contained" disabled={request.isPending || !f.code || !f.name.trim() || !f.reason.trim()}
            onClick={() => request.mutate(undefined, { onSuccess: () => setF(empty) })}>Request fund</Button>
        </Stack>
      )}
    </>
  )
}

function UnitDialog({ unit, units, types, onClose }: { unit: UnitNode | null; units: UnitNode[]; types: Ref[]; onClose: () => void }) {
  const [form, setForm] = useState({
    code: '', name: unit?.name ?? '', unitType: unit?.unitType ?? '', parentId: unit?.parentId ?? '',
    effectiveFrom: today(), reason: '',
  })
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  const save = useAction(
    () => unit
      ? api(`/api/v1/org/units/${unit.id}/changes`, {
          method: 'POST',
          body: { name: form.name, unitType: form.unitType, parentId: form.parentId || null, moveToRoot: !form.parentId,
            effectiveFrom: form.effectiveFrom, reason: form.reason },
        })
      : api('/api/v1/org/units', {
          method: 'POST',
          body: { code: form.code, name: form.name, unitType: form.unitType, parentId: form.parentId || null,
            effectiveFrom: form.effectiveFrom, reason: form.reason },
        }),
    [['org-units']],
  )
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{unit ? `Change ${unit.code}` : 'New org unit'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          {!unit && <TextField label="Code" value={form.code} onChange={set('code')} required
            helperText="Permanent identifier, e.g. a branch code. Cannot be changed later." />}
          <TextField label="Name" value={form.name} onChange={set('name')} required />
          <PickField label="Type" value={form.unitType} onChange={set('unitType')} required>
            {types.map((t) => <MenuItem key={t.code} value={t.code}>{t.name}</MenuItem>)}
          </PickField>
          <PickField label="Parent" value={form.parentId} onChange={set('parentId')}>
            <MenuItem value="">(top level)</MenuItem>
            {units.filter((u) => u.id !== unit?.id).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} — {u.name}</MenuItem>)}
          </PickField>
          <TextField type="date" label="Effective from" value={form.effectiveFrom} onChange={set('effectiveFrom')} required
            slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Reason / authority" value={form.reason} onChange={set('reason')} required multiline minRows={2} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !form.reason.trim()}
          onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button>
      </DialogActions>
    </Dialog>
  )
}

function HistoryDialog({ unit, units, onClose }: { unit: UnitNode; units: UnitNode[]; onClose: () => void }) {
  const history = useQuery({ queryKey: ['org-history', unit.id], queryFn: () => api<UnitVersion[]>(`/api/v1/org/units/${unit.id}/history`) })
  const nameOf = (id: string | null) => (id ? units.find((u) => u.id === id)?.code ?? id.slice(0, 8) : '(top level)')
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>History of {unit.code}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={history.error} />
        <Table size="small">
          <TableHead>
            <TableRow><TableCell>From</TableCell><TableCell>To</TableCell><TableCell>Name</TableCell><TableCell>Parent</TableCell><TableCell>Reason</TableCell></TableRow>
          </TableHead>
          <TableBody>
            {(history.data ?? []).map((v) => (
              <TableRow key={v.validFrom}>
                <TableCell>{formatDate(v.validFrom)}</TableCell><TableCell>{formatDate(v.validTo)}</TableCell>
                <TableCell>{v.name}</TableCell><TableCell>{nameOf(v.parentId)}</TableCell><TableCell>{v.changeReason}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

interface UnitDimension {
  dimension: string; dimensionName: string; valueId: string | null; valueCode: string | null; valueName: string | null
  assigned: boolean; reason: string | null; assignedFrom: string | null
}

interface Placement {
  dimension: string; dimensionName: string; valueCode: string; valueName: string; validFrom: string; validTo: string | null
  state: 'IN_FORCE' | 'ENDED' | 'FUTURE' | 'WITHDRAWN'; reason: string; setBy: string | null; setAt: string
  endedBy: string | null; endedAt: string | null; endReason: string | null
}

const PLACEMENT_STATE: Record<Placement['state'], { label: string; color: 'success' | 'default' | 'info' | 'warning' }> = {
  IN_FORCE: { label: 'In force', color: 'success' },
  ENDED: { label: 'Ended', color: 'default' },
  FUTURE: { label: 'From a later date', color: 'info' },
  WITHDRAWN: { label: 'Withdrawn before it began', color: 'warning' },
}

/** yyyy-mm-dd plus or minus days. */
function addDays(iso: string, days: number): string {
  const d = new Date(`${iso}T00:00:00Z`)
  d.setUTCDate(d.getUTCDate() + days)
  return d.toISOString().slice(0, 10)
}

/**
 * The sector, department, division, area, region and branch a unit is reported under (TOR 1.2, 1.3). Each comes from the
 * structure (the nearest unit of that kind above it); one can be placed across the structure from a date, e.g. a branch
 * placed in a region. A placement is never overwritten: a new one ends the old, and both stay in the history.
 */
function DimensionsDialog({ unit, onClose }: { unit: UnitNode; onClose: () => void }) {
  const { can } = useSession()
  const [asOf, setAsOf] = useState(today())
  const dims = useQuery({ queryKey: ['unit-dimensions', unit.id, asOf], queryFn: () => api<UnitDimension[]>(`/api/v1/org/units/${unit.id}/dimensions?asOf=${asOf}`) })
  const history = useQuery({ queryKey: ['unit-dimension-history', unit.id], queryFn: () => api<Placement[]>(`/api/v1/org/units/${unit.id}/dimensions/history`) })
  const [editing, setEditing] = useState<UnitDimension | null>(null)
  const [ending, setEnding] = useState<UnitDimension | null>(null)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{unit.name}: reported under</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          Reports run by sector, department, division, area, region or branch take this office&apos;s records under the units below. Each comes from the
          structure unless it was placed elsewhere from a date, e.g. a branch that reports to a region outside its line. A report dated before a change
          groups the office as it stood then, unless it is asked for the structure as it stands now.
        </Typography>
        <TextField type="date" size="small" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} sx={{ mb: 2 }} slotProps={{ inputLabel: { shrink: true } }} />
        <ErrorAlert error={dims.error ?? history.error} />
        <Table size="small" aria-label="Reporting dimensions">
          <TableHead><TableRow><TableCell>Dimension</TableCell><TableCell>Under</TableCell><TableCell>How</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {(dims.data ?? []).map((d) => (
              <TableRow key={d.dimension}>
                <TableCell>{d.dimensionName}</TableCell>
                <TableCell>{d.valueName ?? '—'}</TableCell>
                <TableCell>{d.assigned ? <Chip size="small" color="primary" variant="outlined" label={`Placed from ${formatDate(d.assignedFrom)}: ${d.reason}`} /> : d.valueName ? 'The structure' : ''}</TableCell>
                <TableCell align="right">
                  {can('org:unit:manage') && <Button size="small" onClick={() => setEditing(d)}>Place…</Button>}
                  {can('org:unit:manage') && d.assigned && <Button size="small" onClick={() => setEnding(d)}>Use the structure…</Button>}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
        <Typography variant="subtitle2" sx={{ mt: 3, mb: 1 }}>Placement history</Typography>
        <Table size="small" aria-label="Placement history">
          <TableHead><TableRow><TableCell>Dimension</TableCell><TableCell>Under</TableCell><TableCell>From</TableCell><TableCell>To</TableCell><TableCell>State</TableCell><TableCell>Reason</TableCell><TableCell>Set by</TableCell><TableCell>Ended</TableCell></TableRow></TableHead>
          <TableBody>
            {(history.data ?? []).map((h, i) => (
              <TableRow key={i}>
                <TableCell>{h.dimensionName}</TableCell><TableCell>{h.valueName}</TableCell>
                <TableCell>{formatDate(h.validFrom)}</TableCell><TableCell>{h.validTo ? formatDate(h.validTo) : '—'}</TableCell>
                <TableCell><Chip size="small" variant="outlined" color={PLACEMENT_STATE[h.state].color} label={PLACEMENT_STATE[h.state].label} /></TableCell>
                <TableCell>{h.reason}</TableCell><TableCell>{h.setBy} · {formatDate(h.setAt)}</TableCell>
                <TableCell>{h.endedBy ? `${h.endedBy} · ${formatDate(h.endedAt)}${h.endReason ? `: ${h.endReason}` : ''}` : ''}</TableCell>
              </TableRow>
            ))}
            {history.data?.length === 0 && <TableRow><TableCell colSpan={8}>Never placed: every dimension comes from the structure.</TableCell></TableRow>}
          </TableBody>
        </Table>
        {editing && <PlaceDialog unit={unit} dimension={editing} onClose={() => setEditing(null)} />}
        {ending && <EndPlacementDialog unit={unit} dimension={ending} onClose={() => setEnding(null)} />}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

const PLACEMENT_KEYS = [['unit-dimensions'], ['unit-dimension-history'], ['org-dimension-values']]

function PlaceDialog({ unit, dimension, onClose }: { unit: UnitNode; dimension: UnitDimension; onClose: () => void }) {
  const [from, setFrom] = useState(today())
  const values = useQuery({ queryKey: ['org-dimension-values', dimension.dimension, from],
    queryFn: () => api<{ id: string; name: string }[]>(`/api/v1/org/dimensions/${dimension.dimension}/values?asOf=${from}`) })
  const [valueUnitId, setValue] = useState(dimension.valueId ?? '')
  const [reason, setReason] = useState('')
  const save = useAction(() => api(`/api/v1/org/units/${unit.id}/dimensions/${dimension.dimension}`, { method: 'PUT', body: { valueUnitId, reason, effectiveFrom: from } }),
    PLACEMENT_KEYS)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Report {unit.name} under a {dimension.dimensionName.toLowerCase()}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, my: 1 }}>
          <TextField type="date" label="Effective from" value={from} onChange={(e) => setFrom(e.target.value)} required slotProps={{ inputLabel: { shrink: true } }}
            helperText="The placement in force until then ends the day before; it stays in the history." />
          <PickField label={dimension.dimensionName} value={valueUnitId} onChange={(e) => setValue(e.target.value)}>
            {(values.data ?? []).filter((v) => v.id !== unit.id).map((v) => <MenuItem key={v.id} value={v.id}>{v.name}</MenuItem>)}
          </PickField>
          <TextField label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} required placeholder="e.g. the office order" />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !valueUnitId || !reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button>
      </DialogActions>
    </Dialog>
  )
}

function EndPlacementDialog({ unit, dimension, onClose }: { unit: UnitNode; dimension: UnitDimension; onClose: () => void }) {
  const [from, setFrom] = useState(today())
  const [reason, setReason] = useState('')
  const end = useAction(() => api(`/api/v1/org/units/${unit.id}/dimensions/${dimension.dimension}?effectiveFrom=${from}&why=${encodeURIComponent(reason)}`, { method: 'DELETE' }),
    PLACEMENT_KEYS)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Report {unit.name} by the structure again ({dimension.dimensionName.toLowerCase()})</DialogTitle>
      <DialogContent>
        <ErrorAlert error={end.error} />
        <Stack sx={{ gap: 2, my: 1 }}>
          <TextField type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} required slotProps={{ inputLabel: { shrink: true } }}
            helperText="The placement ends the day before. One that has not begun yet is withdrawn." />
          <TextField label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} required placeholder="e.g. the office order" />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={end.isPending || !reason.trim()} onClick={() => end.mutate(undefined, { onSuccess: onClose })}>End placement</Button>
      </DialogActions>
    </Dialog>
  )
}

interface Holding { area: string; what: string; count: number; amount: number | null; action: string }
interface Succession {
  id: string; fromUnitId: string; fromCode: string; fromName: string; toUnitId: string; toCode: string; toName: string; effectiveDate: string
  reason: string; namedBy: string | null; namedAt: string; transferJournalId: string | null; transferJournalRef: string | null
  transferPreparedBy: string | null; transferPreparedAt: string | null
}
interface ClosureCheck { unitId: string; code: string; name: string; lastDay: string; successor: Succession | null; blockers: Holding[]; canClose: boolean }
interface TransferPreview { balances: { accountCode: string; accountName: string; fundCode: string; balance: number }[]; journalId: string | null; journalStatus: string | null }

/**
 * Closing a unit (TOR 1.3, 1.6): refused while it holds balances, open documents, property, agents or warehouses. Its
 * successor is named, and the balances move to it by a balance-transfer journal approved like any other journal.
 */
function CloseDialog({ unit, units, onClose }: { unit: UnitNode; units: UnitNode[]; onClose: () => void }) {
  const { can } = useSession()
  const fundName = useFundNames()
  const [lastDay, setLastDay] = useState(today())
  const check = useQuery({ queryKey: ['unit-closure', unit.id, lastDay], queryFn: () => api<ClosureCheck>(`/api/v1/org/units/${unit.id}/closure-check?lastDay=${lastDay}`) })
  const hasBalances = (check.data?.blockers ?? []).some((b) => b.area === 'General ledger' && b.what === 'Accounts with a balance')
  const transfer = useQuery({ queryKey: ['unit-transfer', unit.id], enabled: can('acct:journal:read') && hasBalances,
    queryFn: () => api<TransferPreview>(`/api/v1/accounting/unit-transfers/${unit.id}`) })
  const [successor, setSuccessor] = useState({ successorId: '', reason: '' })
  const keys = [['unit-closure'], ['unit-transfer'], ['org-successions'], ['org-units']]
  const name = useAction(() => api(`/api/v1/org/units/${unit.id}/successor`, { method: 'PUT',
    body: { successorId: successor.successorId, effectiveDate: addDays(lastDay, 1), reason: successor.reason } }), keys)
  const withdraw = useAction(() => api(`/api/v1/org/units/${unit.id}/successor/withdraw`, { method: 'POST', body: { reason: 'Successor withdrawn before closing' } }), keys)
  const prepare = useAction(() => api(`/api/v1/accounting/unit-transfers/${unit.id}`, { method: 'POST' }), keys)
  const [reason, setReason] = useState('')
  const close = useAction(() => api(`/api/v1/org/units/${unit.id}/close`, { method: 'POST', body: { lastDay, reason } }), keys)
  const c = check.data
  const named = c?.successor
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Close {unit.code} {unit.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={check.error ?? name.error ?? withdraw.error ?? prepare.error ?? close.error ?? transfer.error} />
        <Stack direction="row" sx={{ gap: 2, my: 1, alignItems: 'center' }}>
          <TextField type="date" size="small" label="Last day" value={lastDay} onChange={(e) => setLastDay(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          {c && <Chip color={c.canClose ? 'success' : 'warning'} label={c.canClose ? 'Nothing stops it closing' : `${c.blockers.length} thing(s) stop it closing`} />}
        </Stack>
        {c && c.blockers.length > 0 && (
          <Table size="small" aria-label="What stops the unit closing" sx={{ mb: 2 }}>
            <TableHead><TableRow><TableCell>Where</TableCell><TableCell>What</TableCell><TableCell align="right">How many</TableCell><TableCell align="right">Amount</TableCell><TableCell>To clear it</TableCell></TableRow></TableHead>
            <TableBody>
              {c.blockers.map((b, i) => (
                <TableRow key={i}><TableCell>{b.area}</TableCell><TableCell>{b.what}</TableCell><TableCell align="right">{b.count}</TableCell>
                  <TableCell align="right">{b.amount == null ? '' : b.amount.toLocaleString('en-PH', { minimumFractionDigits: 2 })}</TableCell><TableCell>{b.action}</TableCell></TableRow>
              ))}
            </TableBody>
          </Table>
        )}
        <Typography variant="subtitle2" sx={{ mt: 1 }}>Successor</Typography>
        {named ? (
          <Alert severity="info" sx={{ my: 1 }} action={can('org:unit:manage') && !named.transferJournalId && <Button size="small" onClick={() => withdraw.mutate(undefined)}>Withdraw</Button>}>
            {named.toCode} {named.toName} takes over from {formatDate(named.effectiveDate)} ({named.reason}).
            {named.transferJournalId && <> Balance-transfer journal <Link to={`/journals?id=${named.transferJournalId}`}>{named.transferJournalRef}</Link>
              {transfer.data?.journalStatus ? ` (${transfer.data.journalStatus === 'POSTED' ? 'posted' : transfer.data.journalStatus === 'DRAFT' ? 'draft: submit it for approval in Journals' : 'awaiting approval'})` : ''}.</>}
          </Alert>
        ) : can('org:unit:manage') && (
          <Stack direction="row" sx={{ gap: 2, my: 1, flexWrap: 'wrap' }}>
            <PickField size="small" label="Taken over by" value={successor.successorId} onChange={(e) => setSuccessor({ ...successor, successorId: e.target.value })} sx={{ minWidth: 260 }}>
              {units.filter((u) => u.id !== unit.id).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} — {u.name}</MenuItem>)}
            </PickField>
            <TextField size="small" label="Authority (e.g. board resolution)" value={successor.reason} onChange={(e) => setSuccessor({ ...successor, reason: e.target.value })} sx={{ minWidth: 280, flex: 1 }} />
            <Button variant="outlined" disabled={name.isPending || !successor.successorId || !successor.reason.trim()} onClick={() => name.mutate(undefined)}>
              Name successor from {formatDate(addDays(lastDay, 1))}</Button>
          </Stack>
        )}
        {hasBalances && named && (
          <Box sx={{ my: 2 }}>
            <Typography variant="body2" sx={{ mb: 1 }}>
              The balances below move to {named.toName} on {formatDate(addDays(named.effectiveDate, -1))} by a journal prepared here and approved by another person in Journals.
            </Typography>
            {transfer.data && (
              <Table size="small" aria-label="Balances to transfer" sx={{ mb: 1 }}>
                <TableHead><TableRow><TableCell>Account</TableCell><TableCell>Fund</TableCell><TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell></TableRow></TableHead>
                <TableBody>
                  {transfer.data.balances.map((b) => (
                    <TableRow key={b.accountCode + b.fundCode}><TableCell>{b.accountCode} {b.accountName}</TableCell><TableCell>{fundName(b.fundCode)}</TableCell>
                      <TableCell align="right">{b.balance > 0 ? b.balance.toLocaleString('en-PH', { minimumFractionDigits: 2 }) : ''}</TableCell>
                      <TableCell align="right">{b.balance < 0 ? (-b.balance).toLocaleString('en-PH', { minimumFractionDigits: 2 }) : ''}</TableCell></TableRow>
                  ))}
                </TableBody>
              </Table>
            )}
            {can('acct:journal:create') && (!named.transferJournalId || ['REJECTED', 'CANCELLED'].includes(transfer.data?.journalStatus ?? '')) && (
              <Button variant="outlined" disabled={prepare.isPending} onClick={() => prepare.mutate(undefined)}>Prepare balance-transfer journal</Button>
            )}
          </Box>
        )}
        {can('org:unit:manage') && (
          <TextField fullWidth label="Reason / authority for closing" value={reason} onChange={(e) => setReason(e.target.value)} sx={{ mt: 2 }} multiline minRows={2} />
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        {can('org:unit:manage') && (
          <Button variant="contained" color="warning" disabled={close.isPending || !c?.canClose || !reason.trim()} onClick={() => close.mutate(undefined, { onSuccess: onClose })}>
            Close the unit</Button>
        )}
      </DialogActions>
    </Dialog>
  )
}

/** Units closed or closing and the units that took them over (TOR 1.3, 1.6). */
function Successions() {
  const list = useQuery({ queryKey: ['org-successions'], queryFn: () => api<Succession[]>('/api/v1/org/successions') })
  if (!list.data?.length) return null
  return (
    <>
      <Typography variant="h6" sx={{ mt: 4, mb: 1 }}>Closed units and their successors</Typography>
      <Table size="small" aria-label="Successions">
        <TableHead><TableRow><TableCell>Unit</TableCell><TableCell>Taken over by</TableCell><TableCell>From</TableCell><TableCell>Authority</TableCell><TableCell>Balance transfer</TableCell></TableRow></TableHead>
        <TableBody>
          {list.data.map((s) => (
            <TableRow key={s.id}>
              <TableCell>{s.fromCode} {s.fromName}</TableCell><TableCell>{s.toCode} {s.toName}</TableCell><TableCell>{formatDate(s.effectiveDate)}</TableCell>
              <TableCell>{s.reason}</TableCell>
              <TableCell>{s.transferJournalId ? <Link to={`/journals?id=${s.transferJournalId}`}>{s.transferJournalRef}</Link> : '—'}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </>
  )
}
