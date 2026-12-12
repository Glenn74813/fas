import {
  Alert,
  Button,
  Checkbox,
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
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { Violation } from '../api/client'
import type { JournalDetails, JournalSummary, JournalView, PendingAutoReversal } from '../api/types'
import { ErrorAlert, formatDate, formatDateTime, readableCode, today, useAction } from '../app/components'
import { PickField } from '../app/PickField'
import type { Page } from '../app/paging'
import { formatAmount } from './TasksPage'

/**
 * The reference of a journal until posting gives it its JEV number (TOR 4.1): REF- and the first eight characters of
 * its ID, as the server prints it on a JEV not yet posted.
 */
export const draftRef = (id: string) => `REF-${id.slice(0, 8).toUpperCase()}`

/** The journal's number, or its draft reference before posting. */
export const journalRef = (j: { id: string; journalNo: string | null }) => j.journalNo ?? draftRef(j.id)

/** The first day of the month after a date (yyyy-mm-dd), the usual auto-reversal date of a month-end accrual. */
export function firstOfNextMonth(date: string): string {
  const m = /^(\d{4})-(\d{2})-\d{2}$/.exec(date)
  if (!m) return ''
  const y = Number(m[1])
  const mo = Number(m[2])
  return mo === 12 ? `${y + 1}-01-01` : `${y}-${String(mo + 1).padStart(2, '0')}-01`
}

/** The line numbers (1-based) that a check's reasons concern, from fields such as lines[2].accountCode. */
export function linesWithProblems(problems: Violation[]): Set<number> {
  const out = new Set<number>()
  for (const p of problems) {
    const m = /^lines\[(\d+)\]/.exec(p.field ?? '')
    if (m) out.add(Number(m[1]) + 1)
  }
  return out
}

export const AUTO_REVERSE_MODES: Record<string, string> = {
  AUTO_POST: 'Posts on its date (approved with this accrual)',
  FOR_APPROVAL: 'Prepared on its date and sent for approval',
}

const RUN_OUTCOMES: Record<string, string> = { POSTED: 'Reversal posted', SUBMITTED: 'Reversal sent for approval', FAILED: 'Could not reverse; retried' }

/** Copy links and auto-reversal runs of a journal (TOR 4.5, 4.7). */
export function JournalEntryLinks({ id, onOpen }: { id: string; onOpen: (id: string) => void }) {
  const details = useQuery({ queryKey: ['journal-details', id], queryFn: () => api<JournalDetails>(`/api/v1/accounting/journals/${id}/details`) })
  const d = details.data
  if (!d) return null
  const link = (journalId: string, ref: string) => <Button size="small" sx={{ p: 0, minWidth: 0, textTransform: 'none' }} onClick={() => onOpen(journalId)}>{ref}</Button>
  return (
    <Stack sx={{ gap: 0.5, mt: 2 }}>
      {d.autoReverseMode && (
        <Typography variant="body2" color="text.secondary">Auto-reversal: {AUTO_REVERSE_MODES[d.autoReverseMode]}</Typography>
      )}
      {d.copiedFrom.length > 0 && (
        <Typography variant="body2" color="text.secondary" component="div">
          Copied from:{' '}
          {d.copiedFrom.map((c, i) => (
            <span key={i}>{i > 0 && '; '}{c.lineNo == null ? 'the whole entry ' : `line ${c.lineNo} from line ${c.sourceLineNo} of `}{link(c.journalId, c.journalRef)}</span>
          ))}
        </Typography>
      )}
      {d.copiedInto.length > 0 && (
        <Typography variant="body2" color="text.secondary" component="div">
          Copied into:{' '}
          {d.copiedInto.map((c, i) => <span key={i}>{i > 0 && '; '}{link(c.journalId, c.journalRef)}{c.sourceLineNo != null ? ` (line ${c.sourceLineNo})` : ''}</span>)}
        </Typography>
      )}
      {d.autoReversalRuns.map((r, i) => (
        <Typography key={i} variant="body2" color={r.outcome === 'FAILED' ? 'error' : 'text.secondary'}>
          {formatDateTime(r.runAt)}: {RUN_OUTCOMES[r.outcome] ?? readableCode(r.outcome)}{r.reversalNo ? ` (${r.reversalNo})` : ''}{r.message ? ` — ${r.message}` : ''}
        </Typography>
      ))}
    </Stack>
  )
}

/**
 * Copy line items (TOR 4.5a): pick lines of this journal and copy them into a new draft, or add them to one of my
 * drafts. The copy is a draft: it is checked, submitted and approved like any other.
 */
export function CopyLinesDialog({ journal, onClose, onCopied }: { journal: JournalView; onClose: () => void; onCopied: (j: JournalView) => void }) {
  const [picked, setPicked] = useState<number[]>([])
  const [into, setInto] = useState('')
  const [postingDate, setPostingDate] = useState(today())
  const drafts = useQuery({ queryKey: ['journals', 'my-drafts'], queryFn: () => api<Page<JournalSummary>>('/api/v1/accounting/journals/page?status=DRAFT&size=100&page=0') })
  const copy = useAction(() => api<JournalView>('/api/v1/accounting/journals/copy-lines', {
    method: 'POST',
    body: { intoDraft: into || null, postingDate: into ? null : postingDate, lines: picked.map((lineNo) => ({ journalId: journal.id, lineNo })) },
  }), [['journals'], ['journal']])
  const toggle = (n: number) => setPicked(picked.includes(n) ? picked.filter((x) => x !== n) : [...picked, n].sort((a, b) => a - b))
  const others = (drafts.data?.items ?? []).filter((d) => d.id !== journal.id)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Copy lines of {journalRef(journal)}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={copy.error} />
        <Table size="small" aria-label="Lines to copy">
          <TableHead><TableRow><TableCell padding="checkbox" /><TableCell>#</TableCell><TableCell>Account</TableCell><TableCell>Particulars</TableCell><TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell></TableRow></TableHead>
          <TableBody>
            {journal.lines.map((l) => (
              <TableRow key={l.lineNo} hover onClick={() => toggle(l.lineNo)} sx={{ cursor: 'pointer' }}>
                <TableCell padding="checkbox"><Checkbox checked={picked.includes(l.lineNo)} slotProps={{ input: { 'aria-label': `Copy line ${l.lineNo}` } }} /></TableCell>
                <TableCell>{l.lineNo}</TableCell>
                <TableCell>{l.accountCode} {l.accountName}</TableCell>
                <TableCell>{l.description}</TableCell>
                <TableCell align="right">{l.debit ? formatAmount(l.debit, 'PHP') : ''}</TableCell>
                <TableCell align="right">{l.credit ? formatAmount(l.credit, 'PHP') : ''}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
        <Stack direction="row" sx={{ gap: 2, mt: 2, flexWrap: 'wrap' }}>
          <PickField label="Copy into" value={into} onChange={(e) => setInto(e.target.value)} sx={{ minWidth: 320 }}>
            <MenuItem value="">A new draft</MenuItem>
            {others.map((d) => <MenuItem key={d.id} value={d.id}>{`${draftRef(d.id)} · ${d.description}`}</MenuItem>)}
          </PickField>
          {!into && <TextField type="date" label="Posting date of the new draft" value={postingDate} onChange={(e) => setPostingDate(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />}
        </Stack>
        <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
          Only your own drafts can take the lines. The draft keeps a link to this journal and its lines.
        </Typography>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        <Button variant="contained" disabled={picked.length === 0 || copy.isPending} onClick={() => copy.mutate(undefined, { onSuccess: onCopied })}>
          Copy {picked.length || ''} line{picked.length === 1 ? '' : 's'}
        </Button>
      </DialogActions>
    </Dialog>
  )
}

const STATE_LABEL: Record<PendingAutoReversal['state'], { label: string; color: 'default' | 'info' | 'warning' | 'error' }> = {
  SCHEDULED: { label: 'Scheduled', color: 'default' },
  DUE: { label: 'Due', color: 'warning' },
  AWAITING_APPROVAL: { label: 'Waiting for approval', color: 'info' },
  FAILED: { label: 'Could not reverse', color: 'error' },
}

/** Posted accruals waiting for their automatic reversal (TOR 4.7). */
export function AutoReversalsDialog({ onClose, onOpen }: { onClose: () => void; onOpen: (id: string) => void }) {
  const [dueBy, setDueBy] = useState('')
  const list = useQuery({
    queryKey: ['journal-auto-reversals', dueBy],
    queryFn: () => api<PendingAutoReversal[]>(`/api/v1/accounting/journals/auto-reversals${dueBy ? `?dueBy=${dueBy}` : ''}`),
  })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>Accruals to reverse</DialogTitle>
      <DialogContent>
        <Alert severity="info" sx={{ mb: 2 }}>
          Accruals are reversed automatically on their auto-reversal date. Those set to go for approval wait in Approvals until someone other
          than the preparer approves the reversal.
        </Alert>
        <TextField type="date" size="small" label="Due by" value={dueBy} onChange={(e) => setDueBy(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} sx={{ mb: 2 }} />
        <ErrorAlert error={list.error} />
        <Table size="small" aria-label="Accruals to reverse">
          <TableHead><TableRow><TableCell>Number</TableCell><TableCell>Posted</TableCell><TableCell>Reverses on</TableCell><TableCell>Description</TableCell><TableCell>Clearance</TableCell><TableCell align="right">Amount</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
          <TableBody>
            {(list.data ?? []).map((p) => (
              <TableRow key={p.id} hover sx={{ cursor: 'pointer' }} onClick={() => onOpen(p.id)}>
                <TableCell sx={{ fontFamily: 'monospace', whiteSpace: 'nowrap' }}>{p.journalNo}</TableCell>
                <TableCell>{formatDate(p.postingDate)}</TableCell>
                <TableCell>{formatDate(p.autoReverseOn)}</TableCell>
                <TableCell>{p.description}{p.lastMessage && <Typography variant="caption" color="error" component="div">{p.lastMessage}</Typography>}</TableCell>
                <TableCell>{p.mode === 'FOR_APPROVAL' ? 'Approval on the date' : 'Approved with the accrual'}</TableCell>
                <TableCell align="right">{formatAmount(p.amount, 'PHP')}</TableCell>
                <TableCell><Chip size="small" color={STATE_LABEL[p.state].color} label={STATE_LABEL[p.state].label} /></TableCell>
              </TableRow>
            ))}
            {list.data?.length === 0 && <TableRow><TableCell colSpan={7}>No accruals are waiting to be reversed.</TableCell></TableRow>}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}
