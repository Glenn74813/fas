import { Alert, Box, Chip, FormControlLabel, Paper, Stack, Switch, Table, TableBody, TableCell, TableHead, TableRow, Typography } from '@mui/material'
import { useEffect, useRef, useState } from 'react'
import { api } from '../api/client'
import type { PropertyFeed, PropertyFeedEntry } from '../api/types'
import { ErrorAlert, formatDate, formatDateTime } from '../app/components'
import { peso } from './JournalsPage'

export const REFRESH_MS = 10_000
export const KEEP = 200

/** New entries first, without repeats, at most {@link KEEP}. */
export function mergeEntries(older: PropertyFeedEntry[], newer: PropertyFeedEntry[]): PropertyFeedEntry[] {
  const seen = new Set(newer.map((e) => e.id))
  return [...newer, ...older.filter((e) => !seen.has(e.id))].sort((a, b) => b.id - a.id).slice(0, KEEP)
}

/**
 * The live status of property transactions (TOR 22.2.1): open work, recent decisions and every property card entry as
 * it is made. The page asks for what is new every ten seconds while it is visible.
 */
export function PropertyActivity() {
  const [feed, setFeed] = useState<PropertyFeed | null>(null)
  const [entries, setEntries] = useState<PropertyFeedEntry[]>([])
  const [fresh, setFresh] = useState<Set<number>>(new Set())
  const [live, setLive] = useState(true)
  const [error, setError] = useState<unknown>(null)
  const cursor = useRef<number | null>(null)

  useEffect(() => {
    let stopped = false
    const load = async () => {
      if (document.hidden) return
      try {
        const f = await api<PropertyFeed>(`/api/v1/property/feed${cursor.current == null ? '' : `?after=${cursor.current}`}`)
        if (stopped) return
        const first = cursor.current == null
        cursor.current = f.cursor
        setFeed(f)
        setEntries((old) => mergeEntries(old, f.entries))
        setFresh(first ? new Set() : new Set(f.entries.map((e) => e.id)))
        setError(null)
      } catch (e) {
        if (!stopped) setError(e)
      }
    }
    void load()
    const timer = live ? window.setInterval(() => void load(), REFRESH_MS) : undefined
    return () => { stopped = true; if (timer) window.clearInterval(timer) }
  }, [live])

  return (
    <>
      <Stack direction="row" sx={{ alignItems: 'center', gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <Typography variant="body2" color="text.secondary" sx={{ flexGrow: 1 }} aria-live="polite">
          {live ? 'Live' : 'Paused'}{feed ? ` · updated ${formatDateTime(feed.asOf)}` : ''}
        </Typography>
        <FormControlLabel control={<Switch checked={live} onChange={(e) => setLive(e.target.checked)} />} label="Update every 10 seconds" />
      </Stack>
      <ErrorAlert error={error} />
      <Typography variant="subtitle2" sx={{ mb: 1 }}>Open now</Typography>
      <Stack direction="row" sx={{ gap: 1, flexWrap: 'wrap', mb: 3 }} aria-label="Open property transactions">
        {(feed?.open ?? []).map((s) => <Chip key={s.kind + s.stage} variant="outlined" label={`${s.kind}: ${s.count} ${s.stage.toLowerCase()}`} />)}
        {feed && feed.open.length === 0 && <Typography variant="body2" color="text.secondary">Nothing is open.</Typography>}
      </Stack>

      {(feed?.decisions.length ?? 0) > 0 && (
        <>
          <Typography variant="subtitle2" sx={{ mb: 1 }}>Decided in the last seven days</Typography>
          <Table size="small" aria-label="Recent decisions" sx={{ mb: 3 }}>
            <TableHead><TableRow><TableCell>When</TableCell><TableCell>Transaction</TableCell><TableCell>Decision</TableCell><TableCell>By</TableCell><TableCell>Reason</TableCell></TableRow></TableHead>
            <TableBody>
              {feed!.decisions.map((d, k) => (
                <TableRow key={k}>
                  <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(d.decidedAt)}</TableCell>
                  <TableCell>{d.kind} {d.docNo ?? ''}</TableCell>
                  <TableCell><Chip size="small" variant="outlined" label={d.outcome} color={d.outcome === 'Approved' ? 'success' : 'default'} /></TableCell>
                  <TableCell>{d.decidedBy ?? ''}</TableCell>
                  <TableCell>{d.reason ?? ''}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </>
      )}

      <Typography variant="subtitle2" sx={{ mb: 1 }}>Property card entries</Typography>
      <Paper variant="outlined">
        <Box sx={{ overflowX: 'auto' }}>
          <Table size="small" aria-label="Property activity">
            <TableHead><TableRow><TableCell>Recorded</TableCell><TableCell>Property</TableCell><TableCell>What happened</TableCell><TableCell>Document</TableCell>
              <TableCell>Office</TableCell><TableCell align="right">Amount</TableCell><TableCell>By</TableCell></TableRow></TableHead>
            <TableBody>
              {entries.map((e) => (
                <TableRow key={e.id} sx={fresh.has(e.id) ? { bgcolor: 'rgba(25, 118, 210, 0.08)' } : undefined}>
                  <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(e.at)}{e.date !== e.at.slice(0, 10) && <Typography variant="caption" component="div" color="text.secondary">dated {formatDate(e.date)}</Typography>}</TableCell>
                  <TableCell>{e.propertyNo ?? '(not yet numbered)'}<Typography variant="caption" component="div" color="text.secondary">{e.description}</Typography></TableCell>
                  <TableCell>{e.event}</TableCell>
                  <TableCell sx={{ fontFamily: 'monospace' }}>{e.document ?? ''}</TableCell>
                  <TableCell>{e.officeCode ?? ''}</TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{e.amount == null ? '' : peso(e.amount)}</TableCell>
                  <TableCell>{e.by}</TableCell>
                </TableRow>
              ))}
              {feed && entries.length === 0 && <TableRow><TableCell colSpan={7}>No entries yet.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </Box>
      </Paper>
      {entries.length >= KEEP && <Alert severity="info" sx={{ mt: 1 }}>The latest {KEEP} entries are shown; each card keeps its full history.</Alert>}
    </>
  )
}
