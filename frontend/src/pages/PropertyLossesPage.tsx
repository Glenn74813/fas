import { Alert, Autocomplete, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Radio, RadioGroup, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { Asset, AssetMasterList, PropertyEmployee } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { formatAmount } from './TasksPage'
import { PickField } from '../app/PickField'

interface Loss {
  id: string; propertyNo: string; description: string; kind: string; reportDate: string; circumstances: string; accountableName: string; issued: boolean
  carryingAmount: number; replacementCost: number | null; chargeAmount: number; reliefDue: string; reliefRequestedOn: string | null; reliefReference: string | null
  status: string; chargeJournalId: string | null; reliefJournalId: string | null; decisionDate: string | null; decisionReference: string | null
}

const KIND: Record<string, string> = { LOST: 'Lost', STOLEN: 'Stolen', DAMAGED: 'Damaged', DESTROYED: 'Destroyed' }
const STATUS: Record<string, { label: string; color: 'default' | 'warning' | 'info' | 'error' | 'success' }> = {
  REPORTED: { label: 'Reported', color: 'warning' },
  RELIEF_REQUESTED: { label: 'Relief requested', color: 'info' },
  CHARGED: { label: 'Charged', color: 'error' },
  RELIEVED: { label: 'Relieved', color: 'success' },
  RELIEF_DENIED: { label: 'Relief denied', color: 'error' },
}
const php = (n: number | null) => formatAmount(n, 'PHP')

/**
 * Property reported lost, stolen, damaged or destroyed (RLSDDP/RLSDDSP) and the relief from accountability (PD 1445
 * s.73; COA Circular 2022-004 §4.17-4.19).
 */
export function PropertyLossesPage() {
  const { can } = useSession()
  const manage = can('fa:loss:manage')
  const list = useQuery({ queryKey: ['property-losses'], queryFn: () => api<Loss[]>('/api/v1/property/losses') })
  const assets = useQuery({ queryKey: ['fa-assets', '', ''], queryFn: () => api<AssetMasterList>('/api/v1/property/assets?status=&q='), enabled: manage })
  const employees = useQuery({ queryKey: ['fa-employees'], queryFn: () => api<PropertyEmployee[]>('/api/v1/property/employees'), enabled: manage })
  const empty = { asset: null as Asset | null, kind: 'LOST', reportDate: today(), circumstances: '', accountableEmployeeId: '', replacementCost: '' }
  const [form, setForm] = useState<typeof empty | null>(null)
  const [step, setStep] = useState<{ loss: Loss; mode: 'REQUEST' | 'DECIDE' } | null>(null)
  const [s, setS] = useState({ date: today(), reference: '', granted: 'true' })
  const report = useAction(() => api('/api/v1/property/losses', { method: 'POST', body: {
    assetId: form!.asset!.id, kind: form!.kind, reportDate: form!.reportDate, circumstances: form!.circumstances,
    accountableEmployeeId: form!.accountableEmployeeId || null, replacementCost: form!.replacementCost ? Number(form!.replacementCost) : null,
  } }), [['property-losses'], ['fa-assets']])
  const act = useAction(() => step!.mode === 'REQUEST'
    ? api(`/api/v1/property/losses/${step!.loss.id}/relief-request`, { method: 'POST', body: { date: s.date, reference: s.reference } })
    : api(`/api/v1/property/losses/${step!.loss.id}/relief-decision`, { method: 'POST', body: { granted: s.granted === 'true', date: s.date, reference: s.reference } }),
  [['property-losses']])
  const reportable = (assets.data?.rows ?? []).filter((a) => ['IN_STORAGE', 'ISSUED', 'FOR_REPAIR'].includes(a.status))
  const issued = !!form?.asset?.custodianName
  return (
    <>
      <PageHeader title="Lost property and relief"
        subtitle="Property reported lost, stolen, damaged or destroyed, and the officer's request for relief from accountability."
        actions={manage ? <Button variant="contained" onClick={() => { report.reset(); setForm(empty) }}>Report loss</Button> : undefined} />
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Loss reports">
        <TableHead><TableRow>
          <TableCell>Property</TableCell><TableCell>What happened</TableCell><TableCell>Reported</TableCell><TableCell>Accountable officer</TableCell>
          <TableCell align="right">Amount charged</TableCell><TableCell>Relief</TableCell><TableCell>Status</TableCell><TableCell align="right" />
        </TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((l) => (
            <TableRow key={l.id}>
              <TableCell sx={{ minWidth: 200 }}>
                <Typography variant="body2" sx={{ whiteSpace: 'nowrap' }}>{l.propertyNo}</Typography>
                <Typography variant="caption" color="text.secondary">{l.description}</Typography>
              </TableCell>
              <TableCell sx={{ minWidth: 220 }}>
                <Chip size="small" label={KIND[l.kind]} sx={{ mr: 1 }} />
                <Typography variant="caption" sx={{ display: 'block' }}>{l.circumstances}</Typography>
              </TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(l.reportDate)}</TableCell>
              <TableCell>
                {l.accountableName}
                <Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{l.issued ? 'In the end-user’s custody' : 'In storage'}</Typography>
              </TableCell>
              <TableCell align="right">
                {php(l.chargeAmount)}
                <Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{l.issued ? 'Replacement cost' : 'Carrying amount'}</Typography>
              </TableCell>
              <TableCell sx={{ minWidth: 180 }}>
                {l.reliefRequestedOn ? <>Requested {formatDate(l.reliefRequestedOn)}<Typography variant="caption" sx={{ display: 'block' }}>{l.reliefReference}</Typography></>
                  : l.status === 'REPORTED' ? <>Request by {formatDate(l.reliefDue)}</> : ''}
                {l.decisionReference && <Typography variant="caption" sx={{ display: 'block' }}>{l.decisionReference}</Typography>}
              </TableCell>
              <TableCell><Chip size="small" color={STATUS[l.status]?.color ?? 'default'} label={STATUS[l.status]?.label ?? l.status} /></TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                {manage && (l.status === 'REPORTED' || l.status === 'CHARGED') &&
                  <Button size="small" onClick={() => { act.reset(); setS({ date: today(), reference: '', granted: 'true' }); setStep({ loss: l, mode: 'REQUEST' }) }}>Record relief request</Button>}
                {manage && l.status === 'RELIEF_REQUESTED' &&
                  <Button size="small" onClick={() => { act.reset(); setS({ date: today(), reference: '', granted: 'true' }); setStep({ loss: l, mode: 'DECIDE' }) }}>Record decision</Button>}
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={8}>No property has been reported lost or damaged.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {form && (
        <Dialog open onClose={() => setForm(null)} maxWidth="md" fullWidth>
          <DialogTitle>Report lost, stolen, damaged or destroyed property</DialogTitle>
          <DialogContent>
            <ErrorAlert error={report.error} />
            <Stack sx={{ gap: 2 }}>
              <Autocomplete options={reportable} value={form.asset} onChange={(_, v) => setForm({ ...form, asset: v })}
                getOptionLabel={(a) => `${a.propertyNo ?? ''} · ${a.description}`} isOptionEqualToValue={(a, b) => a.id === b.id}
                renderInput={(p) => <TextField {...p} label="Property" required />} />
              {form.asset && (
                <Alert severity="info">
                  {issued ? `In the custody of ${form.asset.custodianName}. The end-user is charged its current replacement cost when the report is filed (COA Circular 2022-004 §4.19).`
                    : 'In storage. The accountable officer is charged its carrying amount if no request for relief is filed within 30 days of the report (§4.18).'}
                </Alert>
              )}
              <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
                <PickField label="What happened" value={form.kind} onChange={(e) => setForm({ ...form, kind: e.target.value })} sx={{ minWidth: 180 }}>
                  {Object.entries(KIND).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
                </PickField>
                <TextField type="date" label="Report date" value={form.reportDate} onChange={(e) => setForm({ ...form, reportDate: e.target.value })}
                  slotProps={{ inputLabel: { shrink: true } }} sx={{ maxWidth: 180 }} />
                {issued ? (
                  <TextField label="Current replacement cost" type="number" required value={form.replacementCost}
                    onChange={(e) => setForm({ ...form, replacementCost: e.target.value })} sx={{ maxWidth: 240 }} />
                ) : (
                  <PickField label="Accountable officer" required value={form.accountableEmployeeId}
                    onChange={(e) => setForm({ ...form, accountableEmployeeId: e.target.value })} sx={{ minWidth: 260, flex: 1 }}>
                    {(employees.data ?? []).map((e) => <MenuItem key={e.id} value={e.id}>{e.employeeNo} · {e.name}</MenuItem>)}
                  </PickField>
                )}
              </Stack>
              <TextField label="Circumstances" required multiline minRows={3} value={form.circumstances}
                onChange={(e) => setForm({ ...form, circumstances: e.target.value })} helperText="What happened, when and where, and any police report" />
            </Stack>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setForm(null)}>Close</Button>
            <Button variant="contained" disabled={report.isPending || !form.asset || !form.circumstances.trim() || (issued ? !(Number(form.replacementCost) > 0) : !form.accountableEmployeeId)}
              onClick={() => report.mutate(undefined, { onSuccess: () => setForm(null) })}>Report</Button>
          </DialogActions>
        </Dialog>
      )}
      {step && (
        <Dialog open onClose={() => setStep(null)} maxWidth="sm" fullWidth>
          <DialogTitle>{step.mode === 'REQUEST' ? 'Request for relief filed' : 'Decision on the request for relief'} · {step.loss.propertyNo}</DialogTitle>
          <DialogContent>
            <ErrorAlert error={act.error} />
            <Stack sx={{ gap: 2 }}>
              {step.mode === 'DECIDE' && (
                <RadioGroup row value={s.granted} onChange={(e) => setS({ ...s, granted: e.target.value })}>
                  <FormControlLabel value="true" control={<Radio />} label="Relief granted" />
                  <FormControlLabel value="false" control={<Radio />} label="Relief denied" />
                </RadioGroup>
              )}
              <TextField type="date" label="Date" value={s.date} onChange={(e) => setS({ ...s, date: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} sx={{ maxWidth: 180 }} />
              <TextField label={step.mode === 'REQUEST' ? 'Reference of the request filed with COA' : 'Reference of the COA decision'} required value={s.reference}
                onChange={(e) => setS({ ...s, reference: e.target.value })} />
              {step.mode === 'DECIDE' && <Typography variant="body2" color="text.secondary">
                {s.granted === 'true' ? 'Any charge to the officer is reversed.' : 'The officer is charged if not charged yet.'}</Typography>}
            </Stack>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setStep(null)}>Close</Button>
            <Button variant="contained" disabled={act.isPending || !s.reference.trim()} onClick={() => act.mutate(undefined, { onSuccess: () => setStep(null) })}>Save</Button>
          </DialogActions>
        </Dialog>
      )}
    </>
  )
}
