import { Alert, Button, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { JournalView } from '../api/types'
import { ErrorAlert, useAction } from '../app/components'
import { useSession } from '../app/session'

export interface JournalTagView {
  journalId: string
  journalNo: string | null
  postingDate: string | null
  status: string
  description: string
  amount: number
  kind: 'PRIOR_PERIOD_ERROR' | 'COA_AUDIT_ADJUSTMENT'
  restatesYear: number | null
  reference: string
  taggedBy: string
}

export const TAG_LABEL: Record<JournalTagView['kind'], string> = {
  PRIOR_PERIOD_ERROR: 'Correction of a prior-period error',
  COA_AUDIT_ADJUSTMENT: 'Adjustment asked for by the COA auditor',
}

/**
 * A journal's tag: the correction of a prior-period error (restating an earlier year) or an adjustment the COA audit
 * team asked for. The preparer tags a draft or pending journal; the chief accountant can change the tag once posted.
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
        <Button size="small" onClick={() => setOpen(true)}>{t ? 'Change tag' : 'Tag as prior-period correction or COA adjustment'}</Button>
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
    method: 'PUT', body: { kind, restatesYear: kind === 'PRIOR_PERIOD_ERROR' ? Number(year) : null, reference },
  }), [['journal-tag', journal.id], ['journal-tags']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Tag the journal</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <TextField select label="This journal is" value={kind} onChange={(e) => setKind(e.target.value as JournalTagView['kind'])} fullWidth sx={{ mt: 1 }}>
          <MenuItem value="COA_AUDIT_ADJUSTMENT">{TAG_LABEL.COA_AUDIT_ADJUSTMENT}</MenuItem>
          <MenuItem value="PRIOR_PERIOD_ERROR">{TAG_LABEL.PRIOR_PERIOD_ERROR}</MenuItem>
        </TextField>
        {kind === 'PRIOR_PERIOD_ERROR' && <>
          <TextField label="Year it restates" value={year} onChange={(e) => setYear(e.target.value)} sx={{ mt: 2, width: 180 }} />
          <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
            Once posted, the statements show its effect in the opening balances and restate the comparative year.
          </Typography>
        </>}
        <TextField label={kind === 'COA_AUDIT_ADJUSTMENT' ? 'Audit observation memorandum or report' : 'How the error was found'} value={reference}
          onChange={(e) => setReference(e.target.value)} fullWidth required sx={{ mt: 2 }} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !reference.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button>
      </DialogActions>
    </Dialog>
  )
}
