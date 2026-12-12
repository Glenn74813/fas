import {
  Alert,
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
import { useMutation, useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api, downloadPost } from '../api/client'
import type { AgentMasterfileSummary, FundDistributionReport, Game, RatioHistory } from '../api/types'
import { ErrorAlert, formatDate, formatDateTime, today } from '../app/components'
import { useFundNames, useOfficeNames } from '../app/names'
import { PickField } from '../app/PickField'
import { peso } from './JournalsPage'

export const PERIOD_LABEL: Record<string, string> = { TOTAL: 'Whole range', DAY: 'Daily', MONTH: 'Monthly' }

/** A day (yyyy-mm-dd) or month (yyyy-mm) as words. */
export function periodText(p: string | null | undefined): string {
  if (!p) return 'Whole range'
  if (p.length === 7) {
    const [y = 0, m = 1] = p.split('-').map(Number)
    return new Date(y, m - 1, 1).toLocaleDateString('en-PH', { month: 'long', year: 'numeric' })
  }
  return formatDate(p)
}

export function PeriodField({ value, onChange }: { value: string; onChange: (v: string) => void }) {
  return (
    <PickField label="Period" value={value} onChange={(e) => onChange(e.target.value)} sx={{ minWidth: 150 }}>
      {Object.entries(PERIOD_LABEL).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
    </PickField>
  )
}

/** TOR 19.9: each fund's allocation distributed further by the approved distribution. */
export function FundDistributionTab() {
  const fundName = useFundNames()
  const officeName = useOfficeNames()
  const [from, setFrom] = useState(today().slice(0, 8) + '01')
  const [to, setTo] = useState(today())
  const [level, setLevel] = useState('REGION')
  const [period, setPeriod] = useState('MONTH')
  const report = useQuery({ queryKey: ['fund-distribution', from, to, level, period],
    queryFn: () => api<FundDistributionReport>(`/api/v1/revenue/fund-distribution?from=${from}&to=${to}&level=${level}&period=${period}`) })
  const download = useMutation({ mutationFn: () => downloadPost('/api/v1/revenue/fund-distribution/download', { from, to, level, period }, 'fund-distribution.csv') })
  const r = report.data
  return (
    <>
      <Alert severity="info" sx={{ mb: 2 }}>
        Each fund's share of the drawn sales, split further by the distribution approved for the fund under Administration › Settings
        (Further distribution of each fund). The distribution in force on the last day of each period applies.
      </Alert>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField type="date" label="Sales from" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="to" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <PickField label="By" value={level} onChange={(e) => setLevel(e.target.value)} sx={{ minWidth: 140 }}>
          <MenuItem value="AREA">Area</MenuItem><MenuItem value="REGION">Region</MenuItem><MenuItem value="BRANCH">Branch</MenuItem>
        </PickField>
        <PeriodField value={period} onChange={setPeriod} />
        <Button disabled={download.isPending} onClick={() => download.mutate()}>Download</Button>
      </Stack>
      <ErrorAlert error={report.error ?? download.error} />
      {r && (
        <>
          <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>
            {r.funds.map((f) => (
              <Chip key={f.fundCode} color={f.notDistributed === 0 ? 'default' : 'warning'}
                label={`${fundName(f.fundCode)} ${peso(f.allocated)}${f.notDistributed === 0 ? '' : `, ${peso(f.notDistributed)} with no approved distribution`}`} />
            ))}
            <Chip color={r.balanced ? 'success' : 'error'} label={r.balanced ? 'Distributed in full' : 'Does not add up to the allocation'} />
          </Stack>
          <Table size="small" aria-label="Fund distribution">
            <TableHead><TableRow>
              <TableCell>Period</TableCell><TableCell>Area</TableCell>{level !== 'AREA' && <TableCell>Region</TableCell>}{level === 'BRANCH' && <TableCell>Branch</TableCell>}
              <TableCell>Fund</TableCell><TableCell>Part</TableCell><TableCell align="right">Rate</TableCell><TableCell align="right">Amount</TableCell><TableCell>Basis</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {r.rows.map((x, i) => (
                <TableRow key={i}>
                  <TableCell>{periodText(x.period)}</TableCell>
                  <TableCell>{x.areaCode ? officeName(x.areaCode) : '—'}</TableCell>
                  {level !== 'AREA' && <TableCell>{x.regionCode ? officeName(x.regionCode) : '—'}</TableCell>}
                  {level === 'BRANCH' && <TableCell>{x.branchCode ? officeName(x.branchCode) : '—'}</TableCell>}
                  <TableCell>{fundName(x.fundCode)}</TableCell>
                  <TableCell>{x.partName ?? <Chip size="small" color="warning" label="no approved distribution" />}</TableCell>
                  <TableCell align="right">{x.rate == null ? '' : `${Math.round(x.rate * 1e6) / 1e4}%`}</TableCell>
                  <TableCell align="right">{peso(x.amount)}</TableCell>
                  <TableCell>{x.basis ?? ''}</TableCell>
                </TableRow>
              ))}
              {r.rows.length === 0 && <TableRow><TableCell colSpan={9}>No sales in this period.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}

/** TOR 19.10, 19.13: every span of dates a game's ratios were in force, with who changed them. */
export function RatioHistoryDialog({ game, onClose }: { game: Game; onClose: () => void }) {
  const fundName = useFundNames()
  const h = useQuery({ queryKey: ['ratio-history', game.id], queryFn: () => api<RatioHistory>(`/api/v1/revenue/games/${game.id}/ratio-history`) })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>Ratio history · {game.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={h.error} />
        <Typography variant="body2" sx={{ mb: 1 }}>
          Every change is a new approved version of the allocation ratios, kept with its effectivity dates and the audit log.
        </Typography>
        <Table size="small" aria-label="Ratio history">
          <TableHead><TableRow><TableCell>In force</TableCell><TableCell>Ratios</TableCell><TableCell>Authority</TableCell><TableCell>Proposed by</TableCell><TableCell>Approved by</TableCell><TableCell>Reason</TableCell></TableRow></TableHead>
          <TableBody>
            {(h.data?.spans ?? []).map((s) => (
              <TableRow key={s.versionId}>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(s.effectiveFrom)} – {s.effectiveTo ? formatDate(s.effectiveTo) : 'today'}</TableCell>
                <TableCell>
                  {s.defaultRatios && <Chip size="small" color="info" label="ratios for every game" sx={{ mr: 0.5, mb: 0.5 }} />}
                  {s.shares.map((x) => <Chip key={x.fund + x.category} size="small" sx={{ mr: 0.5, mb: 0.5 }}
                    label={`${fundName(x.fund)}${x.category !== x.fund ? ' / ' + x.category : ''} ${Math.round(x.rate * 1e6) / 1e4}%`} />)}
                </TableCell>
                <TableCell>{s.basis ?? ''}</TableCell>
                <TableCell>{s.proposedBy}</TableCell>
                <TableCell>{s.approvedBy ?? ''}{s.approvedAt ? ` · ${formatDateTime(s.approvedAt)}` : ''}</TableCell>
                <TableCell>{s.reason ?? ''}</TableCell>
              </TableRow>
            ))}
            {h.data?.spans.length === 0 && <TableRow><TableCell colSpan={6}>No approved ratios yet.</TableCell></TableRow>}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

/** TOR 19.6: the agents' master file by area, region and branch. */
export function AgentMasterfileTab() {
  const [level, setLevel] = useState('BRANCH')
  const s = useQuery({ queryKey: ['agent-masterfile', level], queryFn: () => api<AgentMasterfileSummary>(`/api/v1/ar/agent-reports/summary?level=${level}`) })
  const download = useMutation({ mutationFn: () => downloadPost('/api/v1/ar/agent-reports/masterfile/download', {}, 'agent-masterfile.csv') })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <PickField label="By" value={level} onChange={(e) => setLevel(e.target.value)} sx={{ minWidth: 140 }}>
          <MenuItem value="AREA">Area</MenuItem><MenuItem value="REGION">Region</MenuItem><MenuItem value="BRANCH">Branch</MenuItem>
        </PickField>
        <Button disabled={download.isPending} onClick={() => download.mutate()}>Download the master file</Button>
      </Stack>
      <ErrorAlert error={s.error ?? download.error} />
      {s.data && (
        <>
          <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>
            <Chip label={`${s.data.agents} agents, ${s.data.active} active`} />
            <Chip label={`Bonds ${peso(s.data.bondAmount)}`} />
            <Chip color={s.data.bondsExpired ? 'warning' : 'default'} label={`${s.data.bondsExpired} bonds expired`} />
            <Chip color={s.data.agreementsExpired ? 'warning' : 'default'} label={`${s.data.agreementsExpired} agreements expired`} />
          </Stack>
          <Table size="small" aria-label="Agents by office">
            <TableHead><TableRow>
              <TableCell>Area</TableCell>{level !== 'AREA' && <TableCell>Region</TableCell>}{level === 'BRANCH' && <TableCell>Branch</TableCell>}
              <TableCell align="right">Agents</TableCell><TableCell align="right">Active</TableCell><TableCell align="right">Inactive</TableCell>
              <TableCell align="right">Bonds</TableCell><TableCell align="right">Bonds expired</TableCell><TableCell align="right">Agreements expired</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {s.data.groups.map((g, i) => (
                <TableRow key={i}>
                  <TableCell>{g.areaName ?? '—'}</TableCell>
                  {level !== 'AREA' && <TableCell>{g.regionName ?? '—'}</TableCell>}
                  {level === 'BRANCH' && <TableCell>{g.branchName ?? '—'}</TableCell>}
                  <TableCell align="right">{g.agents}</TableCell><TableCell align="right">{g.active}</TableCell><TableCell align="right">{g.inactive}</TableCell>
                  <TableCell align="right">{peso(g.bondAmount)}</TableCell><TableCell align="right">{g.bondsExpired}</TableCell><TableCell align="right">{g.agreementsExpired}</TableCell>
                </TableRow>
              ))}
              {s.data.groups.length === 0 && <TableRow><TableCell colSpan={9}>No agents yet.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}
