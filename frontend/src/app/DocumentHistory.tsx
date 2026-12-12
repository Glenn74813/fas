import { Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Stack, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import { ErrorAlert } from './components'

interface Event { at: string; stage: string; stageLabel: string; what: string; who: string | null; note: string | null; source: string }

interface Timeline { refs: string[]; currentStage: string; currentStageLabel: string; events: Event[] }

const STAGE_COLOR: Record<string, 'default' | 'info' | 'warning' | 'success' | 'error'> = {
  DRAFT: 'default', VALIDATED: 'info', SUBMITTED: 'info', PENDING_APPROVAL: 'warning', APPROVED: 'success', POSTED: 'success',
  REJECTED: 'error', RETURNED: 'warning', CANCELLED: 'default', REVERSED: 'warning', FAILED: 'error', PENDING_RECONCILIATION: 'warning', RECORDED: 'default',
}

/** Date and time in Manila, e.g. "10/26/2026 4:55 PM". */
export function manilaTime(iso: string): string {
  return new Intl.DateTimeFormat('en-PH', { timeZone: 'Asia/Manila', year: 'numeric', month: '2-digit', day: '2-digit', hour: 'numeric', minute: '2-digit' }).format(new Date(iso))
}

/**
 * A document's history in the shared lifecycle (MP 5.2): each submission, approval step and audited event with who,
 * when and why. Loaded on demand, since it reads the audit trail.
 */
export function DocumentHistory({ types, refs, initiallyOpen = false }: { types: string[]; refs: (string | null | undefined)[]; initiallyOpen?: boolean }) {
  const [open, setOpen] = useState(initiallyOpen)
  const known = refs.filter((r): r is string => !!r)
  const q = `types=${types.map(encodeURIComponent).join(',')}&refs=${known.map(encodeURIComponent).join(',')}`
  const timeline = useQuery({ queryKey: ['timeline', q], enabled: open, queryFn: () => api<Timeline>(`/api/v1/documents/timeline?${q}`) })
  return (
    <Box sx={{ mt: 2, displayPrint: 'none' }}>
      <Button size="small" onClick={() => setOpen(!open)}>{open ? 'Hide history' : 'Show history'}</Button>
      {open && (
        <Box sx={{ mt: 1 }}>
          <ErrorAlert error={timeline.error} />
          {timeline.data && (
            <>
              <Typography variant="body2" sx={{ mb: 1 }}>Stage now: <Chip size="small" color={STAGE_COLOR[timeline.data.currentStage] ?? 'default'} label={timeline.data.currentStageLabel} /></Typography>
              <Box component="ol" aria-label="Document history" sx={{ listStyle: 'none', p: 0, m: 0, borderLeft: 2, borderColor: 'divider', pl: 2 }}>
                {timeline.data.events.map((e, i) => (
                  <Box component="li" key={i} sx={{ mb: 1.25 }}>
                    <Stack direction="row" sx={{ gap: 1, alignItems: 'center', flexWrap: 'wrap' }}>
                      <Typography variant="caption" color="text.secondary" sx={{ minWidth: 130 }}>{manilaTime(e.at)}</Typography>
                      <Chip size="small" variant="outlined" color={STAGE_COLOR[e.stage] ?? 'default'} label={e.stageLabel} />
                      <Typography variant="body2">{e.what}{e.who ? ` · ${e.who}` : ''}</Typography>
                    </Stack>
                    {e.note && <Typography variant="body2" color="text.secondary" sx={{ ml: { sm: '146px' } }}>“{e.note}”</Typography>}
                  </Box>
                ))}
                {timeline.data.events.length === 0 && <Typography variant="body2" color="text.secondary">Nothing recorded yet.</Typography>}
              </Box>
            </>
          )}
        </Box>
      )}
    </Box>
  )
}

/** A "History" button for a row of a list, opening the document's history in a dialog (TOR 1.8). */
export function HistoryButton({ types, refs, title }: { types: string[]; refs: (string | null | undefined)[]; title: string }) {
  const [open, setOpen] = useState(false)
  return (
    <>
      <Button size="small" onClick={() => setOpen(true)}>History</Button>
      {open && (
        <Dialog open onClose={() => setOpen(false)} fullWidth maxWidth="sm">
          <DialogTitle>History · {title}</DialogTitle>
          <DialogContent><DocumentHistory types={types} refs={refs} initiallyOpen /></DialogContent>
          <DialogActions><Button onClick={() => setOpen(false)}>Close</Button></DialogActions>
        </Dialog>
      )}
    </>
  )
}

/** "approved on" / "posted on" of a list row as one short text, e.g. "Posted 10/26/2026 4:55 PM · JEV-2026-00012". */
export function postedText(journalNo: string | null | undefined, postedAt: string | null | undefined): string {
  if (!postedAt) return ''
  return `${manilaTime(postedAt)}${journalNo ? ` · ${journalNo}` : ''}`
}
