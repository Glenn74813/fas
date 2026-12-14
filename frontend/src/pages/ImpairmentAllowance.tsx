import { Alert, Button, Chip, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { Ref, UnitNode } from '../api/types'
import { ErrorAlert, formatDate, today, useAction } from '../app/components'
import { useFundNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'

interface Preview {
  asOf: string; fundCode: string; buckets: { overDays: number; rate: number; receivables: number; allowance: number }[]
  receivables: number; required: number; current: number; adjustment: number
}
interface Run { id: string; asOf: string; fundCode: string; receivables: number; required: number; current: number; adjustment: number; status: string; reason: string }

/**
 * The allowance for impairment of agents' receivables (PFRS 9): the open receivables of a fund aged by days since the
 * sales date, the loss rate PCSO approved for each age, the allowance required, and the adjustment to the ledger.
 */
export function ImpairmentAllowance() {
  const { can } = useSession()
  const fundName = useFundNames()
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') }).data ?? []
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units'), enabled: can('ar:allowance:prepare') }).data ?? []
  const [fund, setFund] = useState('OPERATING')
  const [asOf, setAsOf] = useState(today())
  const [office, setOffice] = useState('')
  const [reason, setReason] = useState('')
  const preview = useQuery({ queryKey: ['ar-allowance-preview', fund, asOf], enabled: !!fund,
    queryFn: () => api<Preview>(`/api/v1/ar/impairment-allowance/preview?fund=${fund}&asOf=${asOf}`) })
  const runs = useQuery({ queryKey: ['ar-allowance-runs'], queryFn: () => api<Run[]>('/api/v1/ar/impairment-allowance') })
  const propose = useAction(() => api('/api/v1/ar/impairment-allowance', { method: 'POST', body: { asOf, fundCode: fund, orgUnitId: office, reason } }),
    [['ar-allowance-runs'], ['ar-allowance-preview'], ['tasks']])
  const p = preview.data
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <PickField size="small" label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 160 }}>
          {funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
        </PickField>
        <TextField type="date" size="small" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
      </Stack>
      <ErrorAlert error={preview.error} />
      {p && (
        <>
          <Table size="small" aria-label="Allowance by age" sx={{ maxWidth: 760 }}>
            <TableHead><TableRow><TableCell>Days since the sales date</TableCell><TableCell align="right">Open receivables</TableCell><TableCell align="right">Loss rate</TableCell><TableCell align="right">Allowance</TableCell></TableRow></TableHead>
            <TableBody>
              {p.buckets.map((b, i) => (
                <TableRow key={b.overDays}>
                  <TableCell>{i + 1 < p.buckets.length ? `${b.overDays} to ${(p.buckets[i + 1]?.overDays ?? 0) - 1}` : `${b.overDays} and over`}</TableCell>
                  <TableCell align="right">{peso(b.receivables)}</TableCell><TableCell align="right">{(b.rate * 100).toFixed(2)}%</TableCell>
                  <TableCell align="right">{peso(b.allowance)}</TableCell>
                </TableRow>
              ))}
              <TableRow><TableCell><b>Total</b></TableCell><TableCell align="right"><b>{peso(p.receivables)}</b></TableCell><TableCell /><TableCell align="right"><b>{peso(p.required)}</b></TableCell></TableRow>
            </TableBody>
          </Table>
          <Typography sx={{ mt: 1 }}>Allowance in the ledger {peso(p.current)} · adjustment <b>{peso(p.adjustment)}</b></Typography>
          {can('ar:allowance:prepare') && p.adjustment !== 0 && (
            <Stack direction="row" sx={{ gap: 2, mt: 2, flexWrap: 'wrap', alignItems: 'center' }}>
              <ErrorAlert error={propose.error} />
              <PickField size="small" label="Recorded for office" value={office} onChange={(e) => setOffice(e.target.value)} sx={{ minWidth: 240 }}>
                {units.map((u) => <MenuItem key={u.id} value={u.id}>{u.name}</MenuItem>)}
              </PickField>
              <TextField size="small" label="Basis of the assessment" value={reason} onChange={(e) => setReason(e.target.value)} sx={{ minWidth: 320, flex: 1 }} />
              <Button variant="contained" disabled={propose.isPending || !office || !reason.trim()} onClick={() => propose.mutate(undefined, { onSuccess: () => setReason('') })}>
                Submit for approval</Button>
            </Stack>
          )}
        </>
      )}
      {preview.error ? <Alert severity="info" sx={{ mt: 1 }}>Accounting sets the expected loss rates under Configuration (ar.impairment-rates).</Alert> : null}
      <Typography variant="subtitle1" sx={{ mt: 3 }}>Allowances recorded</Typography>
      <Table size="small" aria-label="Allowances recorded">
        <TableHead><TableRow><TableCell>As of</TableCell><TableCell>Fund</TableCell><TableCell align="right">Required</TableCell><TableCell align="right">Adjustment</TableCell><TableCell>Basis</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(runs.data ?? []).map((r) => (
            <TableRow key={r.id}>
              <TableCell>{formatDate(r.asOf)}</TableCell><TableCell>{fundName(r.fundCode)}</TableCell><TableCell align="right">{peso(r.required)}</TableCell>
              <TableCell align="right">{peso(r.adjustment)}</TableCell><TableCell>{r.reason}</TableCell>
              <TableCell><Chip size="small" color={r.status === 'APPROVED' ? 'success' : r.status === 'PENDING' ? 'warning' : 'default'}
                label={r.status === 'APPROVED' ? 'Posted' : r.status === 'PENDING' ? 'Awaiting approval' : r.status === 'REJECTED' ? 'Disapproved' : 'Withdrawn'} /></TableCell>
            </TableRow>
          ))}
          {runs.data?.length === 0 && <TableRow><TableCell colSpan={6}>None yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}
