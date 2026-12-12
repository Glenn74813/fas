import { Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import { ErrorAlert, formatDate, readableCode, useAction } from '../app/components'
import { manilaTime } from '../app/DocumentHistory'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

export interface PostingException {
  id: string; occurredAt: string; sourceModule: string | null; sourceType: string | null; sourceRef: string | null; event: string | null
  postingDate: string | null; amount: number | null; ruleCode: string; message: string; details: string | null; transactionRef: string | null
  user: string | null; resolved: boolean; resolvedBy: string | null; resolvedAt: string | null; resolutionNote: string | null
}
interface Summary { open: number; resolved: number; items: PostingException[] }

/** The rule a refused posting broke, in words. */
export const RULES: Record<string, string> = {
  PERIOD_CLOSED: 'Period closed',
  PERIOD_NOT_OPEN: 'Period not open',
  NO_PERIOD: 'No fiscal period',
  UNKNOWN_ACCOUNT: 'Account not in the chart',
  ACCOUNT_INACTIVE: 'Account inactive',
  ACCOUNT_NOT_POSTABLE: 'Header account',
  NO_POSTING_RULE: 'No posting rule',
  UNBALANCED: 'Debits and credits differ',
  JOURNAL_INVALID: 'Journal incomplete',
}

export function ruleLabel(code: string): string {
  return RULES[code] ?? readableCode(code)
}

/** The details kept with a refused posting, as readable lines: each rule broken, then the lines that were refused. */
export function detailLines(details: string | null): string[] {
  if (!details) return []
  try {
    const d = JSON.parse(details) as { violations?: { message?: string }[]; lines?: { account?: string; fund?: string; debit?: number | null; credit?: number | null }[]; accountRole?: string; eventType?: string }
    const out = (d.violations ?? []).map((v) => v.message).filter((m): m is string => !!m)
    for (const l of d.lines ?? []) {
      out.push(`${l.account ?? '?'} · ${l.fund ?? ''} · ${l.debit ? `Dr ${peso(l.debit)}` : `Cr ${peso(l.credit ?? 0)}`}`)
    }
    return out
  } catch {
    return []
  }
}

/**
 * Postings the ledger refused (TOR 1.5: every error captured): the source document, the rule broken and its details,
 * kept even though the transaction was rolled back, until someone resolves each with a note.
 */
export function PostingExceptions() {
  const { can } = useSession()
  const [status, setStatus] = useState('OPEN')
  const [from, setFrom] = useState('')
  const [to, setTo] = useState('')
  const [resolving, setResolving] = useState<PostingException | null>(null)
  const [note, setNote] = useState('')
  const query = new URLSearchParams({ ...(status ? { status } : {}), ...(from ? { from } : {}), ...(to ? { to } : {}) }).toString()
  const list = useQuery({ queryKey: ['posting-exceptions', query], queryFn: () => api<Summary>(`/api/v1/accounting/posting-exceptions?${query}`) })
  const resolve = useAction(() => api(`/api/v1/accounting/posting-exceptions/${resolving!.id}/resolve`, { method: 'POST', body: { note } }),
    [['posting-exceptions']])
  const s = list.data
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField select size="small" label="Show" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="OPEN">Open</MenuItem>
          <MenuItem value="RESOLVED">Resolved</MenuItem>
          <MenuItem value="">All</MenuItem>
        </TextField>
        <TextField type="date" size="small" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" size="small" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <Button variant="outlined" href={`/api/v1/accounting/posting-exceptions/export?${query}`}>Export CSV</Button>
      </Stack>
      <ErrorAlert error={list.error} />
      {s && (
        <>
          <Alert severity={s.open === 0 ? 'success' : 'warning'} sx={{ mb: 2 }}>
            {s.open === 0 ? 'No refused posting is waiting.' : `${s.open} refused posting${s.open === 1 ? '' : 's'} waiting to be resolved.`} {s.resolved} resolved.
          </Alert>
          <Table size="small" aria-label="Posting exceptions">
            <TableHead>
              <TableRow>
                <TableCell>When</TableCell><TableCell>Source</TableCell><TableCell>Rule broken</TableCell><TableCell>Details</TableCell>
                <TableCell>Posting date</TableCell><TableCell align="right">Amount</TableCell><TableCell>By</TableCell><TableCell>Resolution</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {s.items.map((e) => (
                <TableRow key={e.id}>
                  <TableCell>{manilaTime(e.occurredAt)}</TableCell>
                  <TableCell>{[e.sourceType ? readableCode(e.sourceType) : null, e.sourceRef].filter(Boolean).join(' ') || '—'}
                    {e.sourceModule && <Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{readableCode(e.sourceModule)}</Typography>}
                  </TableCell>
                  <TableCell><Chip size="small" color={e.resolved ? 'default' : 'warning'} label={ruleLabel(e.ruleCode)} /></TableCell>
                  <TableCell>{e.message}
                    {detailLines(e.details).map((d, i) => <Typography key={i} variant="caption" sx={{ display: 'block' }} color="text.secondary">{d}</Typography>)}
                  </TableCell>
                  <TableCell>{e.postingDate ? formatDate(e.postingDate) : ''}</TableCell>
                  <TableCell align="right">{e.amount != null ? peso(e.amount) : ''}</TableCell>
                  <TableCell>{e.user ?? 'System'}</TableCell>
                  <TableCell>
                    {e.resolved
                      ? <>{e.resolutionNote}<Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{e.resolvedBy}{e.resolvedAt ? ` · ${manilaTime(e.resolvedAt)}` : ''}</Typography></>
                      : can('acct:journal:approve') && <Button size="small" onClick={() => { setResolving(e); setNote('') }}>Resolve</Button>}
                  </TableCell>
                </TableRow>
              ))}
              {s.items.length === 0 && <TableRow><TableCell colSpan={8}>Nothing to show.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
      <Dialog open={!!resolving} onClose={() => setResolving(null)} fullWidth maxWidth="sm">
        <DialogTitle>Resolve the refused posting</DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ mb: 2 }}>{resolving?.message}</Typography>
          <TextField label="What was done" value={note} onChange={(e) => setNote(e.target.value)} fullWidth multiline minRows={2} required
            helperText="e.g. the period was reopened and the receipt posted again; the posting rule was added" />
          <ErrorAlert error={resolve.error} />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setResolving(null)}>Cancel</Button>
          <Button variant="contained" disabled={!note.trim() || resolve.isPending} onClick={() => resolve.mutate(undefined, { onSuccess: () => setResolving(null) })}>Resolve</Button>
        </DialogActions>
      </Dialog>
    </>
  )
}
