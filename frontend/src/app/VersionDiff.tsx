import { Alert, Box, Button, Dialog, DialogActions, DialogContent, DialogTitle, Table, TableBody, TableCell, TableHead, TableRow, TextField, ToggleButton, ToggleButtonGroup, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import { ErrorAlert } from './components'
import { collapse, sideBySide, type DiffLine, type VersionComparison } from './versionDiffModel'

const COLORS = { ADDED: '#e6f4ea', REMOVED: '#fdecea', SAME: 'transparent' } as const
const MARK = { ADDED: '+', REMOVED: '−', SAME: ' ' } as const
const mono = { fontFamily: 'monospace', fontSize: 12, whiteSpace: 'pre-wrap', wordBreak: 'break-all' } as const

/** Compares two versions of a template (TOR 1.22): `url` is the module's compare endpoint with left and right filled in. */
export function VersionDiffDialog({ url, title, onClose }: { url: string; title: string; onClose: () => void }) {
  const diff = useQuery({ queryKey: ['version-compare', url], queryFn: () => api<VersionComparison>(url) })
  const [view, setView] = useState<'inline' | 'side'>('side')
  const [all, setAll] = useState(false)
  const d = diff.data
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xl">
      <DialogTitle>{title}{d ? ` · ${d.left} and ${d.right}` : ''}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={diff.error} />
        {d && (
          <>
            <Table size="small" aria-label="Changed fields" sx={{ mb: 2 }}>
              <TableHead><TableRow><TableCell /><TableCell>{d.left}</TableCell><TableCell>{d.right}</TableCell></TableRow></TableHead>
              <TableBody>
                {d.fields.map((f) => (
                  <TableRow key={f.field} sx={{ background: f.changed ? '#fff8e1' : undefined }}>
                    <TableCell sx={{ fontWeight: 600 }}>{f.field}{f.changed ? ' (changed)' : ''}</TableCell><TableCell>{f.left || '—'}</TableCell><TableCell>{f.right || '—'}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
            <Box sx={{ display: 'flex', gap: 2, alignItems: 'center', mb: 1, flexWrap: 'wrap' }}>
              <Typography variant="body2" aria-label="Line changes">{d.removed} line{d.removed === 1 ? '' : 's'} removed, {d.added} added</Typography>
              <ToggleButtonGroup size="small" exclusive value={view} onChange={(_, v: 'inline' | 'side' | null) => v && setView(v)}>
                <ToggleButton value="side">Side by side</ToggleButton>
                <ToggleButton value="inline">Inline</ToggleButton>
              </ToggleButtonGroup>
              <Button size="small" onClick={() => setAll(!all)}>{all ? 'Show changes only' : 'Show every line'}</Button>
            </Box>
            {d.approximate && <Alert severity="info" sx={{ mb: 1 }}>The change is very large, so the old text is shown removed and the new text added.</Alert>}
            {d.added + d.removed === 0 && <Alert severity="success" sx={{ mb: 1 }}>The text of the two versions is the same.</Alert>}
            {view === 'inline' ? <Inline lines={d.lines} all={all} /> : <Side lines={d.lines} all={all} />}
          </>
        )}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

function Hidden({ cols }: { cols: number }) {
  return <TableRow><TableCell colSpan={cols} sx={{ color: 'text.secondary', fontStyle: 'italic', py: 0.25 }}>… unchanged lines …</TableCell></TableRow>
}

function Inline({ lines, all }: { lines: DiffLine[]; all: boolean }) {
  const rows = all ? lines : collapse(lines, (l) => l.change === 'SAME')
  return (
    <Table size="small" aria-label="Inline comparison">
      <TableBody>
        {rows.map((l, i) => l === null ? <Hidden key={i} cols={4} /> : (
          <TableRow key={i} sx={{ background: COLORS[l.change] }}>
            <TableCell sx={{ width: 48, color: 'text.secondary', py: 0 }}>{l.leftNo ?? ''}</TableCell>
            <TableCell sx={{ width: 48, color: 'text.secondary', py: 0 }}>{l.rightNo ?? ''}</TableCell>
            <TableCell sx={{ width: 16, py: 0, ...mono }}>{MARK[l.change]}</TableCell>
            <TableCell sx={{ py: 0, ...mono }}>{l.text}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  )
}

function Side({ lines, all }: { lines: DiffLine[]; all: boolean }) {
  const pairs = sideBySide(lines)
  const rows = all ? pairs : collapse(pairs, (r) => r.left?.change === 'SAME')
  return (
    <Table size="small" aria-label="Side-by-side comparison" sx={{ tableLayout: 'fixed' }}>
      <TableBody>
        {rows.map((r, i) => r === null ? <Hidden key={i} cols={4} /> : (
          <TableRow key={i}>
            <TableCell sx={{ width: 48, color: 'text.secondary', py: 0 }}>{r.left?.leftNo ?? ''}</TableCell>
            <TableCell sx={{ py: 0, background: r.left ? COLORS[r.left.change] : '#f5f5f5', ...mono }}>{r.left?.text ?? ''}</TableCell>
            <TableCell sx={{ width: 48, color: 'text.secondary', py: 0 }}>{r.right?.rightNo ?? ''}</TableCell>
            <TableCell sx={{ py: 0, background: r.right ? COLORS[r.right.change] : '#f5f5f5', ...mono }}>{r.right?.text ?? ''}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  )
}

/** Restores an earlier version as a new proposal: the date it takes effect and why. */
export function RestoreDialog({ title, busy, error, needDate, onConfirm, onClose }: {
  title: string; busy: boolean; error: unknown; needDate?: boolean
  onConfirm: (v: { effectiveFrom: string | null; note: string }) => void; onClose: () => void
}) {
  const [from, setFrom] = useState('')
  const [note, setNote] = useState('')
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{title}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={error} />
        <Typography variant="body2" sx={{ mb: 2 }}>
          The earlier version is copied into a new version, which another person approves before it takes effect. The earlier version stays on record unchanged.
        </Typography>
        <Box sx={{ display: 'flex', flexDirection: 'column', gap: 2 }}>
          <TextField type="date" label={needDate ? 'Takes effect on' : 'Takes effect on (empty: on approval)'} value={from} onChange={(e) => setFrom(e.target.value)}
            required={needDate} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Why, and on whose authority" value={note} onChange={(e) => setNote(e.target.value)} multiline minRows={2} required
            slotProps={{ htmlInput: { maxLength: 900 } }} />
        </Box>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={busy || !note.trim() || (needDate && !from)} onClick={() => onConfirm({ effectiveFrom: from || null, note: note.trim() })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}
