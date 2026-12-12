import { Alert, Button, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { JournalView } from '../api/types'
import { ErrorAlert, useAction } from '../app/components'
import { useSession } from '../app/session'
import { PickField } from '../app/PickField'

export interface JournalTagView {
  journalId: string
  journalNo: string | null
  postingDate: string | null
  status: string
  description: string
  amount: number
  kind: 'PRIOR_PERIOD_ERROR' | 'COA_AUDIT_ADJUSTMENT' | 'CHANGE_IN_ACCOUNTING_POLICY' | 'CHANGE_IN_ESTIMATE'
  restatesYear: number | null
  reference: string
  taggedBy: string
}

export const TAG_LABEL: Record<JournalTagView['kind'], string> = {
  PRIOR_PERIOD_ERROR: 'Correction of a prior-period error',
  COA_AUDIT_ADJUSTMENT: 'Adjustment asked for by the COA auditor',
  CHANGE_IN_ACCOUNTING_POLICY: 'Change in accounting policy (PAS 8, applied retrospectively)',
  CHANGE_IN_ESTIMATE: 'Change in accounting estimate (PAS 8, applied prospectively)',
}

/** The tags that restate an earlier year (PAS 8 ¶19-22, ¶42): the year is asked for. */
export const RESTATES: JournalTagView['kind'][] = ['PRIOR_PERIOD_ERROR', 'CHANGE_IN_ACCOUNTING_POLICY']

/**
 * A journal's tag (TOR 2.1.1): the correction of a prior-period error or a change in accounting policy (both restating
 * an earlier year), a change in an accounting estimate (prospective), or an adjustment the COA audit team asked for. The preparer tags a draft or pending journal; the chief accountant can change the tag once posted.
 */
export function JournalTag({ journal }: { journal: JournalView }) {
  const { can } = useSession()
  const tag = useQuery({ queryKey: ['journal-tag', journal.id], queryFn: () => api<JournalTagView | null>(`/api/v1/accounting/journals/${journal.id}/tag`) })
  const [open, setOpen] = useState(false)
  const keys = [['journal-tag', journal.id], ['journal-tags']]
  const untag = useAction(() => api(`/api/v1/accounting/journals/${journal.id}/tag`, { method: 'DELETE' }), keys)
  const open_ = journal.status === 'DRAFT' || journal.status === 'PENDING_APPROVAL'
  const mayChange = open_ ? journal.preparedByMe && can('acct:journal:create') : journal.status === 'POSTED' && can('acct:journal:tag')
  const t = tag.data
  return (
    <Stack sx={{ mt: 2, gap: 1 }}>
      <ErrorAlert error={tag.error ?? untag.error} />
      {t && <Alert severity="info">
        {TAG_LABEL[t.kind]}{t.restatesYear ? `, restating ${t.restatesYear}` : ''} · {t.reference} <Typography component="span" variant="caption">(tagged by {t.taggedBy})</Typography>
      </Alert>}
      {mayChange && <Stack direction="row" sx={{ gap: 1 }}>
        <Button size="small" onClick={() => setOpen(true)}>{t ? 'Change tag' : 'Tag as a PAS 8 change, prior-period correction or COA adjustment'}</Button>
        {t && <Button size="small" color="error" onClick={() => untag.mutate()}>Remove tag</Button>}
      </Stack>}
      {open && <TagDialog journal={journal} current={t ?? null} onClose={() => setOpen(false)} />}
    </Stack>
  )
}

function TagDialog({ journal, current, onClose }: { journal: JournalView; current: JournalTagView | null; onClose: () => void }) {
  const [kind, setKind] = useState<JournalTagView['kind']>(current?.kind ?? 'COA_AUDIT_ADJUSTMENT')
  const [year, setYear] = useState(String(current?.restatesYear ?? (Number(journal.postingDate.slice(0, 4)) - 1)))
  const [reference, setReference] = useState(current?.reference ?? '')
  const save = useAction(() => api(`/api/v1/accounting/journals/${journal.id}/tag`, {
    method: 'PUT', body: { kind, restatesYear: RESTATES.includes(kind) ? Number(year) : null, reference },
  }), [['journal-tag', journal.id], ['journal-tags']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Tag the journal</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <PickField label="This journal is" value={kind} onChange={(e) => setKind(e.target.value as JournalTagView['kind'])} fullWidth sx={{ mt: 1 }}>
          <MenuItem value="COA_AUDIT_ADJUSTMENT">{TAG_LABEL.COA_AUDIT_ADJUSTMENT}</MenuItem>
          <MenuItem value="PRIOR_PERIOD_ERROR">{TAG_LABEL.PRIOR_PERIOD_ERROR}</MenuItem>
          <MenuItem value="CHANGE_IN_ACCOUNTING_POLICY">{TAG_LABEL.CHANGE_IN_ACCOUNTING_POLICY}</MenuItem>
          <MenuItem value="CHANGE_IN_ESTIMATE">{TAG_LABEL.CHANGE_IN_ESTIMATE}</MenuItem>
        </PickField>
        {kind === 'CHANGE_IN_ESTIMATE' && <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
          Applied from this period on; earlier years are not restated. It is listed in the PAS 8 schedule of the notes.
        </Typography>}
        {RESTATES.includes(kind) && <>
          <TextField label="Year it restates" value={year} onChange={(e) => setYear(e.target.value)} sx={{ mt: 2, width: 180 }} />
          <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
            Once posted, the statements show its effect in the opening balances and restate the comparative year.
          </Typography>
        </>}
        <TextField label={kind === 'COA_AUDIT_ADJUSTMENT' ? 'Audit observation memorandum or report' : kind === 'PRIOR_PERIOD_ERROR' ? 'How the error was found'
          : 'Approval of the change (board resolution or memorandum)'} value={reference}
          onChange={(e) => setReference(e.target.value)} fullWidth required sx={{ mt: 2 }} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !reference.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button>
      </DialogActions>
    </Dialog>
  )
}
