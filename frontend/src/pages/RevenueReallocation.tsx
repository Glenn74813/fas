import { Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import { DocumentHistory } from '../app/DocumentHistory'
import type { Game } from '../api/types'
import { ErrorAlert, formatDate, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { percent } from './RevenuePage'
import { PickField } from '../app/PickField'

export interface Change { fundCode: string; category: string; oldRate: number; newRate: number; oldGross: number; newGross: number; oldNet: number; newNet: number }

interface Preview { gameCode: string; businessDate: string; ruleEffectiveFrom: string; lines: number; changedLines: number; grossSales: number; changes: Change[]; blockedAgencies: string[] }

interface Reallocation {
  id: string; gameCode: string; businessDate: string; postingDate: string; reason: string; lines: number; grossSales: number; status: string
  journalId: string | null; preparedBy: string | null; preparedAt: string; decidedBy: string | null; decidedAt: string | null; decisionReason: string | null; changes: Change[]
}

const STATUS: Record<string, { label: string; color: 'warning' | 'success' | 'error' }> = {
  PENDING: { label: 'Waiting for approval', color: 'warning' },
  POSTED: { label: 'Posted', color: 'success' },
  REJECTED: { label: 'Disapproved', color: 'error' },
}

/** Fund and category names as the ratios write them, made readable: PRINTING_COST → Printing cost. */
export function categoryLabel(fund: string, category: string): string {
  const words = (s: string) => s.charAt(0) + s.slice(1).toLowerCase().replace(/_/g, ' ')
  return fund === category ? words(fund) : `${words(fund)} · ${words(category)}`
}

/** Recalculation of posted revenue allocation through an approved request (MP 8.1-10). */
export function Reallocations() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['reallocations'], queryFn: () => api<Reallocation[]>('/api/v1/revenue/reallocations') })
  const [creating, setCreating] = useState(false)
  const [open, setOpen] = useState<Reallocation | null>(null)
  return (
    <>
      <Stack direction="row" sx={{ alignItems: 'center', mb: 2, gap: 2 }}>
        <Typography variant="body2" color="text.secondary" sx={{ flex: 1 }}>
          Posted allocation is never edited. When corrected ratios are approved for a past date, the sales of that date are recalculated by a request that
          someone else approves; the agents' unpaid receivables are split anew and the differences are posted.
        </Typography>
        {can('rev:realloc:request') && <Button variant="contained" onClick={() => setCreating(true)}>Recalculate</Button>}
      </Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Recalculations">
        <TableHead><TableRow><TableCell>Game</TableCell><TableCell>Sales date</TableCell><TableCell align="right">Sales recalculated</TableCell><TableCell>Posting date</TableCell><TableCell>Reason</TableCell><TableCell>Status</TableCell><TableCell>Requested by</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((r) => {
            const s = STATUS[r.status] ?? { label: r.status, color: 'warning' as const }
            return (
              <TableRow key={r.id} hover>
                <TableCell>{r.gameCode}</TableCell>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(r.businessDate)}</TableCell>
                <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{peso(r.grossSales)}<Typography variant="caption" color="text.secondary" component="div">{r.lines} line(s)</Typography></TableCell>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(r.postingDate)}</TableCell>
                <TableCell>{r.reason}</TableCell>
                <TableCell><Chip size="small" color={s.color} label={s.label} /></TableCell>
                <TableCell>{r.preparedBy}</TableCell>
                <TableCell align="right"><Button size="small" onClick={() => setOpen(r)}>View</Button></TableCell>
              </TableRow>
            )
          })}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={8}><Typography variant="body2" color="text.secondary">No recalculations yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <RequestDialog onClose={() => setCreating(false)} />}
      {open && (
        <Dialog open onClose={() => setOpen(null)} fullWidth maxWidth="md">
          <DialogTitle>Recalculation of {open.gameCode} sales of {formatDate(open.businessDate)}</DialogTitle>
          <DialogContent>
            <Typography variant="body2" sx={{ mb: 1 }}>{open.reason}</Typography>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
              Requested by {open.preparedBy}{open.decidedBy ? ` · decided by ${open.decidedBy}` : ''}{open.decisionReason ? `: ${open.decisionReason}` : ''} · posted on {formatDate(open.postingDate)}
            </Typography>
            <ChangesTable changes={open.changes} />
            <DocumentHistory types={['REV_REALLOCATION']} refs={[open.id]} />
          </DialogContent>
          <DialogActions><Button onClick={() => setOpen(null)}>Close</Button></DialogActions>
        </Dialog>
      )}
    </>
  )
}

function ChangesTable({ changes }: { changes: Change[] }) {
  return (
    <Table size="small" aria-label="Changes by fund">
      <TableHead><TableRow><TableCell>Fund</TableCell><TableCell align="right">Ratio</TableCell><TableCell align="right">Share before</TableCell><TableCell align="right">Share after</TableCell><TableCell align="right">Difference</TableCell></TableRow></TableHead>
      <TableBody>
        {changes.map((c) => (
          <TableRow key={c.fundCode + c.category}>
            <TableCell>{categoryLabel(c.fundCode, c.category)}</TableCell>
            <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{percent(c.oldRate)} → {percent(c.newRate)}</TableCell>
            <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{peso(c.oldGross)}</TableCell>
            <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{peso(c.newGross)}</TableCell>
            <TableCell align="right" sx={{ whiteSpace: 'nowrap', color: c.newGross < c.oldGross ? 'error.main' : undefined }}>{peso(c.newGross - c.oldGross)}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  )
}

function RequestDialog({ onClose }: { onClose: () => void }) {
  const games = useQuery({ queryKey: ['games'], queryFn: () => api<Game[]>('/api/v1/revenue/games') })
  const [form, setForm] = useState({ gameCode: '', businessDate: '', postingDate: today(), reason: '' })
  const preview = useAction(() => api<Preview>(`/api/v1/revenue/reallocations/preview?game=${form.gameCode}&date=${form.businessDate}`, { method: 'POST' }), [])
  const submit = useAction(() => api<Reallocation>('/api/v1/revenue/reallocations', { method: 'POST', body: form }), [['reallocations'], ['tasks']])
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => { setForm({ ...form, [k]: e.target.value }); if (k === 'gameCode' || k === 'businessDate') preview.reset() }
  const p = preview.data
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Recalculate posted allocation</DialogTitle>
      <DialogContent>
        <ErrorAlert error={preview.error ?? submit.error} />
        <Stack direction="row" sx={{ gap: 2, mt: 1, mb: 2, flexWrap: 'wrap' }}>
          <PickField label="Game" value={form.gameCode} onChange={set('gameCode')}>
            {(games.data ?? []).map((g) => <MenuItem key={g.code} value={g.code}>{g.code} · {g.name}</MenuItem>)}
          </PickField>
          <TextField type="date" label="Sales date" value={form.businessDate} onChange={set('businessDate')} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="date" label="Post the differences on" value={form.postingDate} onChange={set('postingDate')} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
        {p && (
          <>
            <Typography variant="body2" sx={{ mb: 1 }}>
              {p.changedLines} of {p.lines} sales line(s), {peso(p.grossSales)} in sales, are split anew by the ratios approved from {formatDate(p.ruleEffectiveFrom)}.
            </Typography>
            {p.blockedAgencies.length > 0 && <Alert severity="error" sx={{ mb: 2 }}>Collections or write-offs are already applied for {p.blockedAgencies.join(', ')}. Reverse them first.</Alert>}
            <ChangesTable changes={p.changes} />
            <TextField label="Reason and authority" value={form.reason} onChange={set('reason')} multiline minRows={2} sx={{ mt: 2, width: '100%' }} required
              helperText="e.g. the Board resolution or memo that corrected the ratios" slotProps={{ htmlInput: { maxLength: 1000 } }} />
          </>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button disabled={!form.gameCode || !form.businessDate || preview.isPending} onClick={() => preview.mutate(undefined)}>Preview</Button>
        <Button variant="contained" disabled={!p || p.blockedAgencies.length > 0 || !form.reason.trim() || submit.isPending}
          onClick={() => submit.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}
