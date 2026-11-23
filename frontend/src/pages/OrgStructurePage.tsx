import {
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
import { useSession } from '../app/session'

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
                <Button size="small" onClick={() => setHistoryOf(r)}>History</Button>
                {can('org:unit:manage') && <Button size="small" onClick={() => setEditing(r)}>Change</Button>}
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
      {historyOf && <HistoryDialog unit={historyOf} units={units.data ?? []} onClose={() => setHistoryOf(null)} />}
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
                <TableCell><Chip size="small" color={r.status === 'PENDING' ? 'warning' : 'default'} label={r.status === 'PENDING' ? 'Awaiting approval' : r.status === 'REJECTED' ? 'Rejected' : 'Withdrawn'} />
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
          <TextField select label="Type" value={form.unitType} onChange={set('unitType')} required>
            {types.map((t) => <MenuItem key={t.code} value={t.code}>{t.name}</MenuItem>)}
          </TextField>
          <TextField select label="Parent" value={form.parentId} onChange={set('parentId')}>
            <MenuItem value="">(top level)</MenuItem>
            {units.filter((u) => u.id !== unit?.id).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} — {u.name}</MenuItem>)}
          </TextField>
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
