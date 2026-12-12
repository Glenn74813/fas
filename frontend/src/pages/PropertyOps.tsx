import {
  Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, GlobalStyles, MenuItem, Stack, Table, TableBody, TableCell, TableHead,
  TableRow, TextField, Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type {
  Asset, EmployeeAccountability, GatePass, Impairment, InactiveRow, PropertyCount, Ref, Repair, RepairReport, ScanResult, TagHistoryEntry, TagLabel,
} from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, today, useAction } from '../app/components'
import { CoaReports, PrintButton } from '../app/PrintDocument'
import { useFundNames, useOfficeNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { StatusChip, useUnits } from './PropertyPage'
import { PickField } from '../app/PickField'
import { PropertyNoField } from '../app/lookups'

// Tags, physical counts, impairment, repairs and the employee's own accountability (TOR 22.3.3, 22.4.11, 22.4.12,
// 22.4.17-18, 22.9.1).

/** A QR code from the server's modules (rows of 0/1), with a quiet zone of four modules. */
export function QrCode({ rows, size = 88, label }: { rows: string[]; size?: number; label: string }) {
  const n = rows.length + 8
  return (
    <svg viewBox={`0 0 ${n} ${n}`} width={size} height={size} role="img" aria-label={label} shapeRendering="crispEdges">
      <rect x={0} y={0} width={n} height={n} fill="#fff" />
      {rows.flatMap((row, y) => row.split('').map((c, x) => (c === '1' ? <rect key={`${x}-${y}`} x={x + 4} y={y + 4} width={1} height={1} fill="#000" /> : null)))}
    </svg>
  )
}

/**
 * One 2 × 1 inch label (TOR 22.12): the QR code and the tag number in text. A Code 39 barcode of a tag number this long
 * would need about 2.7 inches at 203 dpi, so the label carries the 2D code only (CL-081).
 */
export function PropertyLabel({ label }: { label: TagLabel }) {
  return (
    <Box className="fas-label" sx={{ width: '2in', height: '1in', boxSizing: 'border-box', p: '0.05in', display: 'flex', gap: '0.05in', alignItems: 'center',
      border: '1px dashed', borderColor: 'divider', bgcolor: '#fff', color: '#000', overflow: 'hidden', '@media print': { border: 'none', breakAfter: 'page' } }}>
      <QrCode rows={label.qr} size={80} label={`QR code ${label.tagCode}`} />
      <Box sx={{ minWidth: 0, fontSize: 7, lineHeight: 1.2 }}>
        <Box sx={{ fontWeight: 700 }}>PCSO PROPERTY</Box>
        <Box sx={{ fontFamily: 'monospace', wordBreak: 'break-all' }}>{label.tagCode}</Box>
        <Box sx={{ whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>{label.description}</Box>
      </Box>
    </Box>
  )
}

const printLabelsOnly = (
  <GlobalStyles styles={{
    '@media print': {
      'body *': { visibility: 'hidden' },
      '.fas-labels, .fas-labels *': { visibility: 'visible' },
      '.fas-labels': { position: 'absolute', left: 0, top: 0 },
      '@page': { size: '2in 1in', margin: 0 },
    },
  }} />
)

/** Tag history of an item, its current label, and issuing or replacing its tag. */
export function TagDialog({ asset, onClose }: { asset: Asset; onClose: () => void }) {
  const { can } = useSession()
  const history = useQuery({ queryKey: ['fa-tags', asset.id], queryFn: () => api<TagHistoryEntry[]>(`/api/v1/property/assets/${asset.id}/tags`) })
  const labels = useQuery({ queryKey: ['fa-label', asset.id], queryFn: () => api<TagLabel[]>('/api/v1/property/labels', { method: 'POST', body: { assetIds: [asset.id] } }) })
  const [replacing, setReplacing] = useState(false)
  const issue = useAction((reason: string | null) => api<TagLabel>(`/api/v1/property/assets/${asset.id}/tags`, { method: 'POST', body: { reason } }),
    [['fa-tags', asset.id], ['fa-label', asset.id], ['fa-card', asset.id]])
  const label = labels.data?.[0]
  const active = history.data?.some((t) => t.status === 'ACTIVE')
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      {printLabelsOnly}
      <DialogTitle>Tag · {asset.propertyNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={history.error ?? labels.error ?? issue.error} />
        {label ? <Box className="fas-labels" sx={{ my: 1 }}><PropertyLabel label={label} /></Box>
          : <Alert severity="info" sx={{ my: 1 }}>No tag has been issued for this item yet.</Alert>}
        {label && Object.keys(label.fields).length === 0 && (
          <Typography variant="body2" color="text.secondary">The QR code carries only the tag number until PCSO approves the tag fields (Administration › Configuration).</Typography>
        )}
        <Table size="small" aria-label="Tag history" sx={{ mt: 2 }}>
          <TableHead><TableRow><TableCell>Tag</TableCell><TableCell>Status</TableCell><TableCell>Issued</TableCell><TableCell>Reason</TableCell></TableRow></TableHead>
          <TableBody>
            {(history.data ?? []).map((t) => (
              <TableRow key={t.tagCode}><TableCell sx={{ fontFamily: 'monospace' }}>{t.tagCode}</TableCell><TableCell>{t.status.toLowerCase()}</TableCell>
                <TableCell>{formatDate(t.createdAt.slice(0, 10))}</TableCell><TableCell>{t.reason}</TableCell></TableRow>
            ))}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions>
        {can('fa:asset:manage') && !active && <Button onClick={() => issue.mutate(null)} disabled={issue.isPending}>Issue tag</Button>}
        {can('fa:asset:manage') && active && <Button onClick={() => setReplacing(true)}>Replace tag</Button>}
        {label && <Button onClick={() => window.print()}>Print label</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {replacing && (
        <ReasonDialog open title="Replace tag" confirmLabel="Replace" busy={issue.isPending} error={issue.error}
          description="The current tag number is superseded; scanning it will still find the item and say it was replaced."
          onConfirm={(r) => issue.mutate(r, { onSuccess: () => setReplacing(false) })} onClose={() => setReplacing(false)} />
      )}
    </Dialog>
  )
}

/** Keyboard-wedge scanners type the code and Enter; a typed property number works the same way (MP-10.5-01). */
function ScanField({ label, onScan, busy }: { label: string; onScan: (code: string) => void; busy?: boolean }) {
  const [code, setCode] = useState('')
  return (
    <TextField size="small" label={label} value={code} autoFocus disabled={busy} sx={{ minWidth: 320 }}
      onChange={(e) => setCode(e.target.value)}
      onKeyDown={(e) => {
        if (e.key === 'Enter' && code.trim()) {
          onScan(code.trim())
          setCode('')
        }
      }}
      helperText="Scan the tag, or type the property number and press Enter" />
  )
}

export function ScanTab({ onOpen }: { onOpen: (id: string) => void }) {
  const officeName = useOfficeNames()
  const [scanned, setScanned] = useState<string | null>(null)
  const result = useQuery({ queryKey: ['fa-scan', scanned], enabled: !!scanned, retry: false,
    queryFn: () => api<ScanResult>(`/api/v1/property/scan?code=${encodeURIComponent(scanned!)}`) })
  const a = result.data?.asset
  return (
    <>
      <ScanField label="Scan or look up" onScan={setScanned} />
      <ErrorAlert error={result.error} />
      {a && (
        <Box sx={{ mt: 2 }}>
          {!result.data!.current && (
            <Alert severity="warning" sx={{ mb: 1 }}>Tag {result.data!.scanned} was replaced{result.data!.currentTag ? ` by ${result.data!.currentTag}` : ''}; remove the old label.</Alert>
          )}
          <Typography variant="h6" sx={{ fontFamily: 'monospace' }}>{a.propertyNo}</Typography>
          <Typography>{a.description}{a.serialNo ? ` · SN ${a.serialNo}` : ''}</Typography>
          <Stack direction="row" sx={{ gap: 1, my: 1, flexWrap: 'wrap' }}>
            <StatusChip status={a.status} /><Chip label={officeName(a.orgUnitCode)} />{a.location && <Chip label={a.location} />}
            {a.custodianName && <Chip label={`Custodian ${a.custodianName}`} />}<Chip label={`Book value ${peso(a.bookValue)}`} />
          </Stack>
          <Button onClick={() => onOpen(a.id)}>Open property card</Button>
        </Box>
      )}
    </>
  )
}

// --- physical counts ---

export function CountsTab() {
  const { can } = useSession()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const counts = useQuery({ queryKey: ['fa-counts'], queryFn: () => api<PropertyCount[]>('/api/v1/property/counts') })
  const [opening, setOpening] = useState(false)
  const [open, setOpen] = useState<string | null>(null)
  return (
    <>
      {can('fa:asset:manage') && <Button variant="contained" onClick={() => setOpening(true)} sx={{ mb: 2 }}>Start a count</Button>}
      <ErrorAlert error={counts.error} />
      <Table size="small" aria-label="Physical counts">
        <TableHead><TableRow><TableCell>No.</TableCell><TableCell>Report</TableCell><TableCell>Office · fund</TableCell><TableCell>Date</TableCell><TableCell align="right">On records</TableCell><TableCell align="right">Found</TableCell><TableCell align="right">Missing</TableCell><TableCell align="right">From elsewhere</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(counts.data ?? []).map((c) => (
            <TableRow key={c.id} hover sx={{ cursor: 'pointer' }} onClick={() => setOpen(c.id)}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{c.docNo}</TableCell><TableCell>{c.report}</TableCell><TableCell>{officeName(c.orgUnitCode)} · {fundName(c.fundCode)}</TableCell>
              <TableCell>{formatDate(c.countDate)}</TableCell><TableCell align="right">{c.expected}</TableCell><TableCell align="right">{c.found}</TableCell>
              <TableCell align="right">{c.missing}</TableCell><TableCell align="right">{c.foundElsewhere + c.unknownTags}</TableCell><TableCell><Chip size="small" label={c.status.toLowerCase()} /></TableCell>
            </TableRow>
          ))}
          {counts.data?.length === 0 && <TableRow><TableCell colSpan={9}>No counts yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {opening && <OpenCountDialog onClose={() => setOpening(false)} onOpened={(id) => { setOpening(false); setOpen(id) }} />}
      {open && <CountDialog id={open} onClose={() => setOpen(null)} />}
    </>
  )
}

function OpenCountDialog({ onClose, onOpened }: { onClose: () => void; onOpened: (id: string) => void }) {
  const units = useUnits()
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') }).data ?? []
  const [f, setF] = useState({ kind: 'PPE', fundCode: '', orgUnitId: '', countDate: today(), committee: '' })
  const create = useAction(() => api<PropertyCount>('/api/v1/property/counts', { method: 'POST', body: f }), [['fa-counts']])
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Start a physical count</DialogTitle>
      <DialogContent>
        <ErrorAlert error={create.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField label="Property" value={f.kind} onChange={set('kind')}>
            <MenuItem value="PPE">PPE (RPCPPE)</MenuItem><MenuItem value="SEMI_EXPENDABLE">Semi-expendable (RPCSP)</MenuItem>
          </PickField>
          <PickField label="Office" value={f.orgUnitId} onChange={set('orgUnitId')} required>
            {units.map((u) => <MenuItem key={u.id} value={u.id}>{u.code} · {u.name}</MenuItem>)}
          </PickField>
          <PickField label="Fund" value={f.fundCode} onChange={set('fundCode')} required>
            {funds.map((x) => <MenuItem key={x.code} value={x.code}>{x.code} · {x.name}</MenuItem>)}
          </PickField>
          <TextField type="date" label="Count date" value={f.countDate} onChange={set('countDate')} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Inventory committee" value={f.committee} onChange={set('committee')} multiline minRows={2} />
          <Typography variant="body2" color="text.secondary">The count lists the items on the office's records today; anything else scanned is reported as found from elsewhere.</Typography>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={create.isPending || !f.orgUnitId || !f.fundCode} onClick={() => create.mutate(undefined, { onSuccess: (c) => onOpened(c.id) })}>Start</Button>
      </DialogActions>
    </Dialog>
  )
}

const RESULT_LABEL: Record<string, string> = { NOT_YET: 'not yet counted', FOUND: 'found', MISSING: 'missing', FOUND_ELSEWHERE: 'recorded elsewhere', UNKNOWN_TAG: 'not in the register' }

function CountDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const { can } = useSession()
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const count = useQuery({ queryKey: ['fa-count', id], queryFn: () => api<PropertyCount>(`/api/v1/property/counts/${id}`) })
  const [where, setWhere] = useState({ condition: '', location: '' })
  const [cancelling, setCancelling] = useState(false)
  const scan = useAction((code: string) => api<PropertyCount>(`/api/v1/property/counts/${id}/scan`, { method: 'POST', body: { code, ...where, remarks: null } }),
    [['fa-count', id], ['fa-counts']])
  const submit = useAction(() => api(`/api/v1/property/counts/${id}/submit`, { method: 'POST' }), [['fa-count', id], ['fa-counts']])
  const cancel = useAction((reason: string) => api(`/api/v1/property/counts/${id}/cancel`, { method: 'POST', body: { reason } }), [['fa-count', id], ['fa-counts']])
  const c = count.data
  const editable = c?.status === 'OPEN' && can('fa:asset:manage')
  return (
    <Dialog open onClose={onClose} maxWidth="lg" fullWidth>
      <DialogTitle>{c ? `${c.report === 'RPCPPE' ? 'Report on the Physical Count of PPE' : 'Report on the Physical Count of Semi-expendable Property'} · ${c.docNo}` : 'Physical count'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={count.error ?? scan.error ?? submit.error} />
        {c && (
          <>
            <Typography sx={{ mb: 1 }}>{officeName(c.orgUnitCode)} · {fundName(c.fundCode)} · as of {formatDate(c.countDate)}{c.committee ? ` · committee: ${c.committee}` : ''}</Typography>
            <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>
              <Chip label={`${c.found} of ${c.expected} found`} color={c.found === c.expected ? 'success' : 'default'} />
              {c.missing > 0 && <Chip color="error" label={`${c.missing} missing · ${peso(c.missingValue)}`} />}
              {c.foundElsewhere > 0 && <Chip color="warning" label={`${c.foundElsewhere} recorded at another office (found at station)`} />}
              {c.unknownTags > 0 && <Chip color="warning" label={`${c.unknownTags} not in the register`} />}
              <Chip label={c.status.toLowerCase()} />
            </Stack>
            {editable && (
              <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'flex-start' }}>
                <ScanField label="Scan item" onScan={(code) => scan.mutate(code)} busy={scan.isPending} />
                <TextField size="small" label="Condition" value={where.condition} onChange={(e) => setWhere({ ...where, condition: e.target.value })} />
                <TextField size="small" label="Where found" value={where.location} onChange={(e) => setWhere({ ...where, location: e.target.value })} />
              </Stack>
            )}
            <Table size="small" aria-label="Count result">
              <TableHead><TableRow><TableCell>Property no.</TableCell><TableCell>Description</TableCell><TableCell align="right">Unit value</TableCell><TableCell align="right">Per card</TableCell><TableCell align="right">Per count</TableCell><TableCell align="right">Shortage</TableCell><TableCell>Result</TableCell><TableCell>Custodian</TableCell><TableCell>Condition · where</TableCell><TableCell>Remarks</TableCell></TableRow></TableHead>
              <TableBody>
                {c.rows.map((r, i) => (
                  <TableRow key={i}>
                    <TableCell sx={{ fontFamily: 'monospace' }}>{r.propertyNo ?? r.scannedCode}</TableCell><TableCell>{r.description}</TableCell>
                    <TableCell align="right">{r.unitValue === null ? '' : peso(r.unitValue)}</TableCell><TableCell align="right">{r.perCard}</TableCell><TableCell align="right">{r.perCount}</TableCell>
                    <TableCell align="right">{r.shortage ? peso(r.shortageValue) : ''}</TableCell>
                    <TableCell><Chip size="small" label={RESULT_LABEL[r.result] ?? r.result} color={r.result === 'MISSING' ? 'error' : r.result === 'FOUND' ? 'success' : r.result === 'NOT_YET' ? 'default' : 'warning'} /></TableCell>
                    <TableCell>{r.custodian}</TableCell><TableCell>{[r.condition, r.location].filter(Boolean).join(' · ')}</TableCell><TableCell>{r.remarks}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </>
        )}
      </DialogContent>
      <DialogActions>
        {editable && c?.mine && <Button color="error" onClick={() => setCancelling(true)}>Cancel count</Button>}
        {editable && c?.mine && <Button variant="contained" onClick={() => submit.mutate(undefined)} disabled={submit.isPending}>Submit for approval</Button>}
        {count.data && <PrintButton type={count.data.kind === 'PPE' ? 'RPCPPE' : 'RPCSP'} docRef={id} label={`Print ${count.data.kind === 'PPE' ? 'RPCPPE' : 'RPCSP'}`}
          title={`Report on the Physical Count of ${count.data.kind === 'PPE' ? 'Property, Plant and Equipment' : 'Semi-expendable Property'} ${count.data.docNo ?? ''}`} />}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {cancelling && (
        <ReasonDialog open title="Cancel count" confirmLabel="Cancel count" danger busy={cancel.isPending} error={cancel.error}
          onConfirm={(r) => cancel.mutate(r, { onSuccess: () => setCancelling(false) })} onClose={() => setCancelling(false)} />
      )}
    </Dialog>
  )
}

// --- impairment ---

export function ImpairmentTab() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['fa-impairments'], queryFn: () => api<Impairment[]>('/api/v1/property/impairments') })
  const [requesting, setRequesting] = useState(false)
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        The loss is the carrying amount less the recoverable amount PCSO determined. The chief accountant approves it; later depreciation spreads the
        reduced carrying amount over the remaining life.
      </Typography>
      {can('fa:impairment:prepare') && <Button variant="contained" onClick={() => setRequesting(true)} sx={{ mb: 2 }}>Record an impairment</Button>}
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Impairments">
        <TableHead><TableRow><TableCell>Property no.</TableCell><TableCell>Description</TableCell><TableCell>Date</TableCell><TableCell align="right">Carrying amount</TableCell><TableCell align="right">Recoverable</TableCell><TableCell align="right">Loss</TableCell><TableCell>Basis</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((i) => (
            <TableRow key={i.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{i.propertyNo}</TableCell><TableCell>{i.description}</TableCell><TableCell>{formatDate(i.date)}</TableCell>
              <TableCell align="right">{peso(i.carryingAmount)}</TableCell><TableCell align="right">{peso(i.recoverableAmount)}</TableCell><TableCell align="right">{peso(i.loss)}</TableCell>
              <TableCell>{i.basis}</TableCell><TableCell><Chip size="small" label={i.status.toLowerCase()} /></TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={8}>No impairments.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {requesting && <ImpairmentDialog onClose={() => setRequesting(false)} />}
    </>
  )
}

export function ImpairmentDialog({ asset, onClose }: { asset?: Asset; onClose: () => void }) {
  const [propertyNo, setPropertyNo] = useState(asset?.propertyNo ?? '')
  const lookup = useQuery({ queryKey: ['fa-scan', propertyNo], enabled: !asset && propertyNo.length > 3, retry: false,
    queryFn: () => api<ScanResult>(`/api/v1/property/scan?code=${encodeURIComponent(propertyNo)}`) })
  const target = asset ?? lookup.data?.asset
  const [f, setF] = useState({ date: today(), recoverableAmount: '', basis: '' })
  const request = useAction(() => api('/api/v1/property/impairments', { method: 'POST', body: { assetId: target!.id, ...f } }), [['fa-impairments'], ['fa-card', target?.id ?? '']])
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Record an impairment</DialogTitle>
      <DialogContent>
        <ErrorAlert error={request.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          {!asset && <PropertyNoField label="Property" value={propertyNo} onChange={(e) => setPropertyNo(e.target.value.trim())} />}
          {target && <Alert severity="info">{target.propertyNo} · {target.description} · carrying amount {peso(target.bookValue)} · residual {peso(target.residualValue)}</Alert>}
          <TextField type="date" label="Date" value={f.date} onChange={(e) => setF({ ...f, date: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Recoverable amount" value={f.recoverableAmount} onChange={(e) => setF({ ...f, recoverableAmount: e.target.value })} required />
          <TextField label="Basis (appraisal, inspection report, indication)" value={f.basis} onChange={(e) => setF({ ...f, basis: e.target.value })} required multiline minRows={2} />
          {target && f.recoverableAmount && (Number(f.recoverableAmount) >= target.bookValue && target.accumulatedImpairment > 0
            ? <Typography>Reversal of earlier impairment {peso(Math.min(Number(f.recoverableAmount) - target.bookValue, target.accumulatedImpairment))} (computed again when approved)</Typography>
            : <Typography>Loss {peso(Math.max(0, target.bookValue - Number(f.recoverableAmount)))} (computed again when approved)</Typography>)}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={request.isPending || !target || !f.recoverableAmount || !f.basis.trim()} onClick={() => request.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

// --- repairs ---

export function RepairsTab() {
  const { can } = useSession()
  const [from, setFrom] = useState(`${today().slice(0, 4)}-01-01`)
  const [to, setTo] = useState(today())
  const report = useQuery({ queryKey: ['fa-repairs', from, to], queryFn: () => api<RepairReport>(`/api/v1/property/reports/repairs?from=${from}&to=${to}`) })
  const [returning, setReturning] = useState<Repair | null>(null)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <TextField type="date" size="small" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" size="small" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
      </Stack>
      <ErrorAlert error={report.error} />
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>Items are sent for repair from their property card.</Typography>
      <Table size="small" aria-label="Repair and maintenance report">
        <TableHead><TableRow><TableCell>Property no.</TableCell><TableCell>Description</TableCell><TableCell>Sent</TableCell><TableCell>Repairer</TableCell><TableCell>Problem</TableCell><TableCell>Returned</TableCell><TableCell align="right">Days</TableCell><TableCell align="right">Cost</TableCell><TableCell>Outcome</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(report.data?.rows ?? []).map((r) => (
            <TableRow key={r.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{r.propertyNo}</TableCell><TableCell>{r.description}</TableCell><TableCell>{formatDate(r.sentDate)}</TableCell>
              <TableCell>{r.repairer}</TableCell><TableCell>{r.problem}</TableCell><TableCell>{formatDate(r.returnedDate)}</TableCell><TableCell align="right">{r.days}</TableCell>
              <TableCell align="right">{r.actualCost === null ? (r.estimatedCost === null ? '' : `est. ${peso(r.estimatedCost)}`) : peso(r.actualCost)}</TableCell>
              <TableCell>{r.outcome ? r.outcome.replace('_', ' ').toLowerCase() : 'out for repair'}</TableCell>
              <TableCell>{r.status === 'OPEN' && can('fa:asset:manage') && <Button size="small" onClick={() => setReturning(r)}>Returned</Button>}</TableCell>
            </TableRow>
          ))}
          {report.data?.rows.length === 0 && <TableRow><TableCell colSpan={10}>No repairs in the period.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {report.data && <Typography sx={{ mt: 1 }}>{report.data.rows.length} repair(s), {report.data.open} still out · cost {peso(report.data.actualCost)}</Typography>}
      {returning && <ReturnDialog repair={returning} onClose={() => setReturning(null)} />}
    </>
  )
}

// --- gate passes ---

/** Property out of the premises on a gate pass (GAM Vol. I ch. 10); items go out from their property card. */
export function GatePassesTab() {
  const { can } = useSession()
  const [from, setFrom] = useState(`${today().slice(0, 4)}-01-01`)
  const [to, setTo] = useState(today())
  const [status, setStatus] = useState('')
  const list = useQuery({ queryKey: ['fa-gate-passes', from, to, status], queryFn: () => api<GatePass[]>(`/api/v1/property/gate-passes?from=${from}&to=${to}&status=${status}`) })
  const [returning, setReturning] = useState<GatePass | null>(null)
  const rows = list.data ?? []
  return (
    <>
      <CoaReports reports={[{ type: 'GATE_PASS_REGISTER', label: 'Gate passes issued', dates: 'period' }]} />
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <TextField type="date" size="small" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" size="small" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <PickField size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">All</MenuItem><MenuItem value="RELEASED">Still out</MenuItem><MenuItem value="RETURNED">Returned</MenuItem>
        </PickField>
      </Stack>
      <ErrorAlert error={list.error} />
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>Items go out on a gate pass from their property card; they stay with their accountable officer.</Typography>
      <Table size="small" aria-label="Gate passes">
        <TableHead><TableRow><TableCell>Gate pass no.</TableCell><TableCell>Released</TableCell><TableCell>Property no.</TableCell><TableCell>Description</TableCell><TableCell>Carried out by</TableCell><TableCell>Purpose</TableCell><TableCell>Expected back</TableCell><TableCell>Returned</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {rows.map((g) => (
            <TableRow key={g.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{g.passNo}</TableCell><TableCell>{formatDate(g.releasedOn)}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{g.propertyNo}</TableCell><TableCell>{g.description}</TableCell><TableCell>{g.carriedBy}</TableCell>
              <TableCell>{g.purpose}</TableCell><TableCell>{g.expectedBack ? formatDate(g.expectedBack) : 'Not coming back on this pass'}</TableCell><TableCell>{formatDate(g.returnedOn)}</TableCell>
              <TableCell>{g.status === 'RETURNED' ? <Chip size="small" label="Returned" /> : <Chip size="small" color={g.overdue ? 'error' : 'warning'} label={g.overdue ? 'Overdue' : 'Out'} />}</TableCell>
              <TableCell>{g.status === 'RELEASED' && can('fa:asset:manage') && <Button size="small" onClick={() => setReturning(g)}>Returned</Button>}</TableCell>
            </TableRow>
          ))}
          {list.data && rows.length === 0 && <TableRow><TableCell colSpan={10}>No gate passes in the period.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {list.data && <Typography sx={{ mt: 1 }}>{rows.length} gate pass(es), {rows.filter((g) => g.status === 'RELEASED').length} still out, {rows.filter((g) => g.overdue).length} overdue</Typography>}
      {returning && <GatePassReturnDialog pass={returning} onClose={() => setReturning(null)} />}
    </>
  )
}

export function GatePassDialog({ asset, onClose }: { asset: Asset; onClose: () => void }) {
  const [f, setF] = useState({ releasedOn: today(), carriedBy: '', purpose: '', expectedBack: '', remarks: '' })
  const release = useAction(() => api('/api/v1/property/gate-passes', { method: 'POST', body: { assetId: asset.id, ...f, carriedBy: f.carriedBy || null,
    expectedBack: f.expectedBack || null, remarks: f.remarks || null } }), [['fa-card', asset.id], ['fa-gate-passes']])
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Gate pass · {asset.propertyNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={release.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField type="date" label="Released" value={f.releasedOn} onChange={set('releasedOn')} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Carried out by" value={f.carriedBy} onChange={set('carriedBy')} helperText={`Leave blank for the accountable officer${asset.custodianName ? ` (${asset.custodianName})` : ''}`} />
          <TextField label="Purpose" value={f.purpose} onChange={set('purpose')} required multiline minRows={2} />
          <TextField type="date" label="Expected back" value={f.expectedBack} onChange={set('expectedBack')} slotProps={{ inputLabel: { shrink: true } }}
            helperText="Leave blank if the item does not come back on this pass" />
          <TextField label="Remarks" value={f.remarks} onChange={set('remarks')} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={release.isPending || !f.purpose.trim()} onClick={() => release.mutate(undefined, { onSuccess: onClose })}>Issue gate pass</Button>
      </DialogActions>
    </Dialog>
  )
}

function GatePassReturnDialog({ pass, onClose }: { pass: GatePass; onClose: () => void }) {
  const [f, setF] = useState({ returnedOn: today(), remarks: '' })
  const back = useAction(() => api(`/api/v1/property/gate-passes/${pass.id}/return`, { method: 'POST', body: { ...f, remarks: f.remarks || null } }), [['fa-gate-passes']])
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Back from gate pass {pass.passNo} · {pass.propertyNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={back.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField type="date" label="Returned" value={f.returnedOn} onChange={(e) => setF({ ...f, returnedOn: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Remarks" value={f.remarks} onChange={(e) => setF({ ...f, remarks: e.target.value })} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={back.isPending} onClick={() => back.mutate(undefined, { onSuccess: onClose })}>Record</Button>
      </DialogActions>
    </Dialog>
  )
}

export function SendForRepairDialog({ asset, onClose }: { asset: Asset; onClose: () => void }) {
  const [f, setF] = useState({ sentDate: today(), repairer: '', problem: '', reference: '', estimatedCost: '' })
  const send = useAction(() => api('/api/v1/property/repairs', { method: 'POST', body: { assetId: asset.id, ...f, estimatedCost: f.estimatedCost || null, reference: f.reference || null } }),
    [['fa-card', asset.id], ['fa-repairs'], ['fa-assets']])
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Send for repair · {asset.propertyNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={send.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField type="date" label="Sent" value={f.sentDate} onChange={set('sentDate')} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Repairer" value={f.repairer} onChange={set('repairer')} required />
          <TextField label="Problem" value={f.problem} onChange={set('problem')} required multiline minRows={2} />
          <TextField label="Job order / pre-repair inspection no." value={f.reference} onChange={set('reference')} />
          <TextField label="Estimated cost" value={f.estimatedCost} onChange={set('estimatedCost')} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={send.isPending || !f.repairer.trim() || !f.problem.trim()} onClick={() => send.mutate(undefined, { onSuccess: onClose })}>Send</Button>
      </DialogActions>
    </Dialog>
  )
}

function ReturnDialog({ repair, onClose }: { repair: Repair; onClose: () => void }) {
  const [f, setF] = useState({ returnedDate: today(), outcome: 'REPAIRED', actualCost: '', remarks: '' })
  const back = useAction(() => api(`/api/v1/property/repairs/${repair.id}/return`, { method: 'POST', body: { ...f, actualCost: f.actualCost || null } }), [['fa-repairs'], ['fa-assets']])
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Back from repair · {repair.propertyNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={back.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField type="date" label="Returned" value={f.returnedDate} onChange={set('returnedDate')} slotProps={{ inputLabel: { shrink: true } }} />
          <PickField label="Outcome" value={f.outcome} onChange={set('outcome')}>
            <MenuItem value="REPAIRED">Repaired: back in service</MenuItem><MenuItem value="BEYOND_REPAIR">Beyond repair: unserviceable</MenuItem>
          </PickField>
          <TextField label="Cost" value={f.actualCost} onChange={set('actualCost')} />
          <TextField label={f.outcome === 'BEYOND_REPAIR' ? "Repairer's finding" : 'Remarks'} required={f.outcome === 'BEYOND_REPAIR'} value={f.remarks} onChange={set('remarks')} multiline minRows={2} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={back.isPending || (f.outcome === 'BEYOND_REPAIR' && !f.remarks.trim())} onClick={() => back.mutate(undefined, { onSuccess: onClose })}>Record</Button>
      </DialogActions>
    </Dialog>
  )
}

// --- reports ---

/** Property without movement since a date (TOR 22.4.12). */
export function InactiveReport() {
  const officeName = useOfficeNames()
  const [since, setSince] = useState(`${Number(today().slice(0, 4)) - 1}${today().slice(4)}`)
  const rows = useQuery({ queryKey: ['fa-inactive', since], queryFn: () => api<InactiveRow[]>(`/api/v1/property/reports/inactive?since=${since}`) })
  return (
    <>
      <Typography variant="subtitle1" sx={{ mt: 3 }}>Inactive property</Typography>
      <TextField type="date" size="small" label="No movement since" value={since} onChange={(e) => setSince(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} sx={{ my: 1 }} />
      <ErrorAlert error={rows.error} />
      <Table size="small" aria-label="Inactive property">
        <TableBody>
          {(rows.data ?? []).map((r) => (
            <TableRow key={r.asset.id}><TableCell sx={{ fontFamily: 'monospace' }}>{r.asset.propertyNo}</TableCell><TableCell>{r.asset.description}</TableCell>
              <TableCell>{officeName(r.asset.orgUnitCode)}</TableCell><TableCell>{r.asset.custodianName}</TableCell><TableCell>last moved {formatDate(r.lastMovement)}</TableCell></TableRow>
          ))}
          {rows.data?.length === 0 && <TableRow><TableCell>None.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}

/** Whose accountability it is and what they hold: the holder, then the count, cost and date in labelled boxes. */
export function AccountabilitySummary({ name, position, employeeNo, items, cost, asOf }: {
  name: string; position?: string | null; employeeNo?: string | null; items: number; cost: number; asOf: string
}) {
  const box = (label: string, value: string) => (
    <Box sx={{ border: 1, borderColor: 'divider', borderRadius: 2, px: 2, py: 1.25, minWidth: 170 }}>
      <Typography variant="caption" color="text.secondary" sx={{ display: 'block', fontWeight: 600 }}>{label}</Typography>
      <Typography sx={{ fontWeight: 650, fontSize: '1.1rem' }}>{value}</Typography>
    </Box>
  )
  return (
    <Box sx={{ mb: 2 }}>
      <Typography variant="subtitle1">{name}</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
        {[position, employeeNo && `Employee no. ${employeeNo}`].filter(Boolean).join(' · ')}
      </Typography>
      <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
        {box('Items held', `${items} ${items === 1 ? 'item' : 'items'}`)}
        {box('Total cost', peso(cost))}
        {box('As of', formatDate(asOf))}
      </Stack>
    </Box>
  )
}

/** Every employee's own accountabilities, printable (TOR 22.3.3). */
export function MyAccountabilityPage() {
  const [asOf, setAsOf] = useState(today())
  const mine = useQuery({ queryKey: ['my-accountability', asOf], retry: false, queryFn: () => api<EmployeeAccountability>(`/api/v1/property/my-accountability?asOf=${asOf}`) })
  const m = mine.data
  return (
    <>
      <PageHeader title="My accountability" subtitle="Property issued to you on PAR or ICS, and what you held before. Report any difference to the property office."
        actions={m && <Button variant="outlined" onClick={() => window.print()}>Print</Button>} />
      <TextField type="date" size="small" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} sx={{ mb: 2 }} />
      <ErrorAlert error={mine.error} />
      {m && (
        <>
          <AccountabilitySummary name={m.name} position={m.position} employeeNo={m.employeeNo} items={m.held.length} cost={m.heldCost} asOf={m.asOf} />
          <Table size="small" aria-label="My accountability">
            <TableHead><TableRow><TableCell>Property no.</TableCell><TableCell>Description</TableCell><TableCell>Document</TableCell><TableCell>Issued</TableCell><TableCell>Released</TableCell><TableCell align="right">Cost</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
            <TableBody>
              {[...m.held, ...m.history].map((i, k) => (
                <TableRow key={k} sx={{ opacity: i.released ? 0.6 : 1 }}>
                  <TableCell sx={{ fontFamily: 'monospace', whiteSpace: 'nowrap' }}>{i.propertyNo}</TableCell><TableCell>{i.description}</TableCell><TableCell sx={{ fontFamily: 'monospace', whiteSpace: 'nowrap' }}>{i.docNo}</TableCell>
                  <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(i.issued)}</TableCell><TableCell>{i.released ? `${formatDate(i.released)} · ${i.releasedBy}` : 'held'}</TableCell>
                  <TableCell align="right">{peso(i.cost)}</TableCell><TableCell><StatusChip status={i.status} /></TableCell>
                </TableRow>
              ))}
              {m.held.length + m.history.length === 0 && <TableRow><TableCell colSpan={7}>Nothing has been issued to you.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}
