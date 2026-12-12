import { Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { BankAccount } from '../api/types'
import { ErrorAlert, formatDate, readableCode, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'
import { CLASSIFICATION_LABEL } from './PfrsMeasurementTabs'

interface Investment { id: string; kind: string; issuer: string; reference: string; bankAccount: string; fundCode: string; faceValue: number; cost: number; annualRate: number
  placedOn: string; maturesOn: string; status: string; classification?: string; carryingAmount?: number; accruedTo: string | null; accruedInterest: number; proceeds: number | null; maturedOn: string | null; mine: boolean
  decisionReason: string | null }

const KINDS: Record<string, string> = { TIME_DEPOSIT: 'Time deposit', TREASURY_BILL: 'Treasury bill', TREASURY_BOND: 'Treasury bond', OTHER: 'Other' }

/**
 * The investments register: placements approved by the treasurer post the investment; interest is accrued at each
 * month-end; the proceeds are recorded at maturity.
 */
export function Investments() {
  const { can } = useSession()
  const [status, setStatus] = useState('ACTIVE')
  const list = useQuery({ queryKey: ['investments', status], queryFn: () => api<Investment[]>(`/api/v1/cash/investments${status ? `?status=${status}` : ''}`) })
  const [placing, setPlacing] = useState(false)
  const [maturing, setMaturing] = useState<Investment | null>(null)
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center' }}>
        <PickField size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">Any</MenuItem>
          {['PENDING', 'ACTIVE', 'MATURED', 'REJECTED', 'CANCELLED'].map((s) => <MenuItem key={s} value={s}>{readableCode(s)}</MenuItem>)}
        </PickField>
        {can('cash:transfer:request') && <Button variant="contained" onClick={() => setPlacing(true)}>Record a placement</Button>}
      </Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Investments">
        <TableHead><TableRow><TableCell>Investment</TableCell><TableCell>From</TableCell><TableCell align="right">Cost</TableCell><TableCell align="right">Rate</TableCell>
          <TableCell>Placed</TableCell><TableCell>Matures</TableCell><TableCell align="right">Interest accrued</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((i) => (
            <TableRow key={i.id}>
              <TableCell>{KINDS[i.kind] ?? i.kind} {i.reference}<div style={{ fontSize: 12 }}>{i.issuer}{i.classification ? ` · ${CLASSIFICATION_LABEL[i.classification] ?? i.classification}` : ''}</div></TableCell>
              <TableCell>{i.bankAccount}</TableCell><TableCell align="right">{peso(i.cost)}</TableCell><TableCell align="right">{i.annualRate}%</TableCell>
              <TableCell>{formatDate(i.placedOn)}</TableCell><TableCell>{formatDate(i.maturesOn)}</TableCell>
              <TableCell align="right">{peso(i.accruedInterest)}{i.accruedTo ? <div style={{ fontSize: 12 }}>to {formatDate(i.accruedTo)}</div> : null}</TableCell>
              <TableCell><Chip size="small" label={readableCode(i.status)} color={i.status === 'ACTIVE' ? 'success' : i.status === 'PENDING' ? 'warning' : 'default'} /></TableCell>
              <TableCell align="right">{i.status === 'ACTIVE' && can('cash:transfer:request') && <Button size="small" onClick={() => setMaturing(i)}>Record maturity</Button>}</TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={9}><Typography variant="body2" color="text.secondary">None.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      {placing && <PlaceDialog onClose={() => setPlacing(false)} />}
      {maturing && <MatureDialog investment={maturing} onClose={() => setMaturing(null)} />}
    </>
  )
}

function PlaceDialog({ onClose }: { onClose: () => void }) {
  const banks = useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') })
  const [f, setF] = useState({ kind: 'TIME_DEPOSIT', issuer: '', reference: '', bankAccountCode: '', faceValue: '', cost: '', annualRate: '', placedOn: today(), maturesOn: '', classification: 'AMORTISED_COST', businessModel: '' })
  const save = useAction(() => api('/api/v1/cash/investments', { method: 'POST', body: { ...f, faceValue: Number(f.faceValue), cost: Number(f.cost), annualRate: Number(f.annualRate) } }),
    [['investments']])
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Record a placement</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField label="Kind" value={f.kind} onChange={set('kind')}>{Object.entries(KINDS).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}</PickField>
          <TextField label="Issuer (bank or Bureau of the Treasury)" value={f.issuer} onChange={set('issuer')} required />
          <TextField label="Certificate or confirmation number" value={f.reference} onChange={set('reference')} required />
          <PickField label="Paid from bank account" value={f.bankAccountCode} onChange={set('bankAccountCode')} required>
            {(banks.data ?? []).filter((b) => b.status === 'ACTIVE').map((b) => <MenuItem key={b.code} value={b.code}>{b.code} · {b.bankName}</MenuItem>)}
          </PickField>
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField label="Face value" value={f.faceValue} onChange={set('faceValue')} required />
            <TextField label="Cost (paid)" value={f.cost} onChange={set('cost')} required />
            <TextField label="Nominal rate, % a year (0 for a discounted bill)" value={f.annualRate} onChange={set('annualRate')} required />
          </Stack>
          <PickField label="Measured at (PFRS 9)" value={f.classification} onChange={set('classification')}>
            {Object.entries(CLASSIFICATION_LABEL).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
          </PickField>
          {f.classification === 'FVOCI' && <TextField label="Business model: held to collect and to sell" value={f.businessModel} onChange={set('businessModel')} required multiline />}
          <Stack direction="row" sx={{ gap: 2 }}>
            <TextField type="date" label="Placed on" value={f.placedOn} onChange={set('placedOn')} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField type="date" label="Matures on" value={f.maturesOn} onChange={set('maturesOn')} slotProps={{ inputLabel: { shrink: true } }} required />
          </Stack>
          <Alert severity="info">The treasurer approves the placement; it then posts from the bank account to the investment account.</Alert>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.issuer || !f.reference || !f.bankAccountCode || !f.cost || !f.maturesOn}
          onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function MatureDialog({ investment, onClose }: { investment: Investment; onClose: () => void }) {
  const [on, setOn] = useState(investment.maturesOn)
  const [proceeds, setProceeds] = useState('')
  const save = useAction(() => api(`/api/v1/cash/investments/${investment.id}/maturity`, { method: 'POST', body: { maturedOn: on, proceeds: Number(proceeds) } }), [['investments']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>Maturity of {investment.reference}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField type="date" label="Matured on" value={on} onChange={(e) => setOn(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Proceeds credited (net of final tax)" value={proceeds} onChange={(e) => setProceeds(e.target.value)} required />
          <Typography variant="body2" color="text.secondary">Cost {peso(investment.cost)} · interest accrued {peso(investment.accruedInterest)}; the rest of the proceeds is interest income.</Typography>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !proceeds} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Record</Button>
      </DialogActions>
    </Dialog>
  )
}
