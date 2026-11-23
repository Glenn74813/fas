import {
  Alert,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  MenuItem,
  Stack,
  Switch,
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
import { Link, useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { AdvanceSale, AllocationReport, ForfeitureReport, Game, GameShare } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, readableCode, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { Reallocations } from './RevenueReallocation'

/** Sum of a game's ratios; the server refuses anything but exactly 1, this is for display. */
export function ratesTotal(shares: GameShare[]): number {
  return Math.round(shares.reduce((s, x) => s + x.rate, 0) * 1e8) / 1e8
}

export const percent = (rate: number) => `${(Math.round(rate * 1e6) / 1e4).toString()}%`

export function RevenuePage() {
  const { can } = useSession()
  const [params, setParams] = useSearchParams()
  const tabs = [
    { id: 'allocation', label: 'Allocation' },
    { id: 'advance', label: 'Advance sales' },
    { id: 'games', label: 'Games and ratios' },
    { id: 'forfeitures', label: 'Forfeitures' },
    { id: 'recalculations', label: 'Recalculations' },
  ]
  const tab = tabs.some((t) => t.id === params.get('tab')) ? params.get('tab')! : 'allocation'
  return (
    <>
      <PageHeader title="Revenue allocation"
        subtitle="Sales uploaded under Imports (Sales) are split over the Prize, Charity and Operating Funds by the ratios approved for each game on the sales date, and posted by branch with each agent's receivable."
        actions={can('rev:sales:upload') && <Button component={Link} to="/imports">Upload sales</Button>} />
      <Tabs value={tab} onChange={(_, v) => setParams({ tab: v })} sx={{ mb: 2 }}>
        {tabs.map((t) => <Tab key={t.id} value={t.id} label={t.label} />)}
      </Tabs>
      {tab === 'allocation' && <Allocation />}
      {tab === 'advance' && <Advance />}
      {tab === 'games' && <Games />}
      {tab === 'forfeitures' && <Forfeitures />}
      {tab === 'recalculations' && <Reallocations />}
    </>
  )
}

function Allocation() {
  const [from, setFrom] = useState(today().slice(0, 8) + '01')
  const [to, setTo] = useState(today())
  const [level, setLevel] = useState('BRANCH')
  const [salesType, setSalesType] = useState('')
  const report = useQuery({ queryKey: ['allocation', from, to, level, salesType],
    queryFn: () => api<AllocationReport>(`/api/v1/revenue/allocation?from=${from}&to=${to}&level=${level}&salesType=${salesType}`) })
  const r = report.data
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <TextField type="date" label="Sales from" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="to" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField select label="By" value={level} onChange={(e) => setLevel(e.target.value)} sx={{ minWidth: 140 }}>
          <MenuItem value="AREA">Area</MenuItem><MenuItem value="REGION">Region</MenuItem><MenuItem value="BRANCH">Branch</MenuItem>
        </TextField>
        <TextField select label="Sales" value={salesType} onChange={(e) => setSalesType(e.target.value)} sx={{ minWidth: 140 }}>
          <MenuItem value="">All</MenuItem><MenuItem value="DRAWN">Drawn</MenuItem><MenuItem value="ADVANCE">Advance</MenuItem>
        </TextField>
      </Stack>
      <ErrorAlert error={report.error} />
      {r && (
        <>
          <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
            {Object.entries(r.grossByFund).map(([f, v]) => <Chip key={f} label={`${f} ${peso(v)}`} />)}
            <Chip color={r.reconciliation.balanced ? 'success' : 'error'}
              label={r.reconciliation.balanced
                ? `Reconciled: ${r.reconciliation.lines} sales lines, ${peso(r.reconciliation.sourceGross)} allocated in full`
                : `Not reconciled: sales ${peso(r.reconciliation.sourceGross)}, allocated ${peso(r.reconciliation.allocatedGross)}, ${r.reconciliation.linesNotPosted} not posted`} />
          </Stack>
          <Table size="small" aria-label="Revenue allocation">
            <TableHead><TableRow>
              <TableCell>Area</TableCell>{level !== 'AREA' && <TableCell>Region</TableCell>}{level === 'BRANCH' && <TableCell>Branch</TableCell>}
              <TableCell>Game</TableCell><TableCell>Sales</TableCell><TableCell>Fund</TableCell><TableCell>Category</TableCell>
              <TableCell align="right">Gross share</TableCell><TableCell align="right">Deductions</TableCell><TableCell align="right">Net due</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {r.rows.map((x, i) => (
                <TableRow key={i}>
                  <TableCell>{x.areaCode ?? '—'}</TableCell>{level !== 'AREA' && <TableCell>{x.regionCode ?? '—'}</TableCell>}
                  {level === 'BRANCH' && <TableCell>{x.branchCode}</TableCell>}
                  <TableCell>{x.gameCode}</TableCell><TableCell>{readableCode(x.salesType)}</TableCell><TableCell>{x.fundCode}</TableCell><TableCell>{x.category}</TableCell>
                  <TableCell align="right">{peso(x.gross)}</TableCell><TableCell align="right">{peso(x.deductions)}</TableCell><TableCell align="right">{peso(x.net)}</TableCell>
                </TableRow>
              ))}
              {r.rows.length === 0 && <TableRow><TableCell colSpan={10}>No sales in this period.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}

function Advance() {
  const { can } = useSession()
  const [from, setFrom] = useState(today().slice(0, 8) + '01')
  const [to, setTo] = useState(today())
  const [upTo, setUpTo] = useState(today())
  const list = useQuery({ queryKey: ['advance-sales', from, to], queryFn: () => api<AdvanceSale[]>(`/api/v1/revenue/advance-sales?from=${from}&to=${to}`) })
  const recognize = useAction(() => api<{ lines: number; gross: number }>('/api/v1/revenue/advance-sales/recognize', { method: 'POST', body: { upTo } }),
    [['advance-sales'], ['allocation']])
  const pending = (list.data ?? []).filter((a) => a.status === 'PENDING_DRAW')
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField type="date" label="Sold from" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="to" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        {can('rev:sales:upload') && (
          <>
            <TextField type="date" label="Recognize draws up to" value={upTo} onChange={(e) => setUpTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
            <Button variant="contained" disabled={recognize.isPending} onClick={() => recognize.mutate(undefined)}>Recognize drawn advance sales</Button>
          </>
        )}
      </Stack>
      <ErrorAlert error={list.error ?? recognize.error} />
      {recognize.data && <Alert severity="success" sx={{ mb: 2 }}>{recognize.data.lines} advance sales ({peso(recognize.data.gross)}) recognized as revenue.</Alert>}
      <Typography variant="body2" sx={{ mb: 1 }}>{pending.length} waiting for their draw, {peso(pending.reduce((s, a) => s + a.gross, 0))}.</Typography>
      <Table size="small" aria-label="Advance sales">
        <TableHead><TableRow><TableCell>Sold</TableCell><TableCell>Draw</TableCell><TableCell>Area</TableCell><TableCell>Region</TableCell><TableCell>Branch</TableCell><TableCell>Game</TableCell><TableCell>Agency</TableCell><TableCell align="right">Gross</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((a, i) => (
            <TableRow key={i}>
              <TableCell>{formatDate(a.businessDate)}</TableCell><TableCell>{formatDate(a.drawDate)}</TableCell><TableCell>{a.areaCode ?? '—'}</TableCell>
              <TableCell>{a.regionCode ?? '—'}</TableCell><TableCell>{a.branchCode}</TableCell><TableCell>{a.gameCode}</TableCell><TableCell>{a.agencyCode}</TableCell>
              <TableCell align="right">{peso(a.gross)}</TableCell>
              <TableCell><Chip size="small" color={a.status === 'RECOGNIZED' ? 'success' : 'warning'}
                label={a.status === 'RECOGNIZED' ? `recognized ${formatDate(a.recognizedOn)}` : 'waiting for draw'} /></TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={9}>No advance sales in this period.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}

function Games() {
  const { can } = useSession()
  const games = useQuery({ queryKey: ['games'], queryFn: () => api<Game[]>('/api/v1/revenue/games') })
  const [editing, setEditing] = useState<Game | 'new' | null>(null)
  return (
    <>
      <Alert severity="info" sx={{ mb: 2 }}>
        Ratios are the approved revenue allocation rules, changed under <Link to="/configuration">Configuration</Link> by one person
        and approved by another; every version keeps its effectivity date. A new game takes part in allocation once its ratios are approved.
      </Alert>
      <ErrorAlert error={games.error} />
      {can('rev:game:manage') && <Button sx={{ mb: 1 }} onClick={() => setEditing('new')}>New game</Button>}
      <Table size="small" aria-label="Games">
        <TableHead><TableRow><TableCell>Game</TableCell><TableCell>Product line</TableCell><TableCell>Ratios in force today</TableCell><TableCell>Deductions borne by</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(games.data ?? []).map((g) => (
            <TableRow key={g.id}>
              <TableCell>{g.code} · {g.name} {!g.active && <Chip size="small" label="inactive" sx={{ ml: 1 }} />}</TableCell>
              <TableCell>{g.productLine}</TableCell>
              <TableCell>
                {g.shares.length === 0 ? <Chip size="small" color="warning" label="no approved ratios" />
                  : g.shares.map((s) => <Chip key={s.fund + s.category} size="small" sx={{ mr: 0.5, mb: 0.5 }}
                    label={`${s.fund}${s.category !== s.fund ? ' / ' + s.category : ''} ${percent(s.rate)}`} />)}
              </TableCell>
              <TableCell>{g.deductionsBorneBy === 'PRO_RATA' ? 'every share, pro rata' : g.deductionsBorneBy}</TableCell>
              <TableCell align="right">{can('rev:game:manage') && <Button size="small" onClick={() => setEditing(g)}>Edit</Button>}</TableCell>
            </TableRow>
          ))}
          {games.data?.length === 0 && <TableRow><TableCell colSpan={5}>No games yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {editing && <GameDialog game={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
    </>
  )
}

function GameDialog({ game, onClose }: { game: Game | null; onClose: () => void }) {
  const [f, setF] = useState({ code: game?.code ?? '', name: game?.name ?? '', productLine: game?.productLine ?? '', active: game?.active ?? true })
  const save = useAction(() => game
    ? api(`/api/v1/revenue/games/${game.id}`, { method: 'PUT', body: { name: f.name, productLine: f.productLine, active: f.active } })
    : api('/api/v1/revenue/games', { method: 'POST', body: { code: f.code, name: f.name, productLine: f.productLine } }), [['games']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{game ? `Edit ${game.code}` : 'New game'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Code" value={f.code} disabled={!!game} onChange={(e) => setF({ ...f, code: e.target.value.toUpperCase() })} required
            helperText="Used in sales files and in the allocation ratios; cannot be changed" />
          <TextField label="Name" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} required />
          <TextField label="Product line" value={f.productLine} onChange={(e) => setF({ ...f, productLine: e.target.value })} />
          {game && <FormControlLabel control={<Switch checked={f.active} onChange={(e) => setF({ ...f, active: e.target.checked })} />} label="Active (accepts new sales)" />}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.code.trim() || !f.name.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button>
      </DialogActions>
    </Dialog>
  )
}

function Forfeitures() {
  const [asOf, setAsOf] = useState(today())
  const r = useQuery({ queryKey: ['forfeitures', asOf], queryFn: () => api<ForfeitureReport>(`/api/v1/revenue/forfeitures?asOf=${asOf}`) })
  return (
    <>
      <Alert severity="info" sx={{ mb: 2 }}>
        Prizes still unclaimed after the approved prize claim period (Administration › Configuration). Prizes and claims are uploaded under Imports
        (Prizes won, Prize claims). How forfeited prizes are accounted for is for PCSO to confirm.
      </Alert>
      <TextField type="date" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} sx={{ mb: 2 }} />
      <ErrorAlert error={r.error} />
      {r.data && (
        <>
          <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>
            <Chip color="error" label={`Forfeited ${peso(r.data.totalForfeited)}`} />
            {Object.entries(r.data.forfeitedByGame).map(([g, v]) => <Chip key={g} label={`${g} ${peso(v)}`} />)}
            <Chip label={`Still claimable: ${r.data.stillClaimableCount} prizes, ${peso(r.data.stillClaimable)}`} />
          </Stack>
          <Table size="small" aria-label="Forfeited prizes">
            <TableHead><TableRow><TableCell>Prize</TableCell><TableCell>Game</TableCell><TableCell>Draw</TableCell><TableCell>Tier</TableCell><TableCell>Branch</TableCell><TableCell>Forfeited on</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
            <TableBody>
              {r.data.forfeited.map((p) => (
                <TableRow key={p.prizeRef}>
                  <TableCell sx={{ fontFamily: 'monospace' }}>{p.prizeRef}</TableCell><TableCell>{p.gameCode}</TableCell><TableCell>{formatDate(p.drawDate)}</TableCell>
                  <TableCell>{p.tier}</TableCell><TableCell>{p.branchCode ?? '—'}</TableCell><TableCell>{formatDate(p.forfeitedOn)}</TableCell><TableCell align="right">{peso(p.amount)}</TableCell>
                </TableRow>
              ))}
              {r.data.forfeited.length === 0 && <TableRow><TableCell colSpan={7}>No prize is forfeited as of this date.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}
