import { Alert, Box, Button, Dialog, DialogActions, DialogContent, DialogTitle, Link, Stack, TextField, Typography } from '@mui/material'
import { useState } from 'react'
import { ErrorAlert, formatDateTime } from '../app/components'

/** Where a document stands as an e-invoice delivered to its buyer (RMC 98-2026): its private link, the e-mail that carried it, and its views. */
export interface OnlineCopyState {
  url: string
  email: string | null
  status: string
  error: string | null
  sentAt: string | null
  viewCount: number
  simulated?: boolean
  cancelled?: boolean
}

const STATUS: Record<string, string> = {
  NOT_SENT: 'Not e-mailed yet',
  PENDING: 'E-mail waiting to go out',
  SENT: 'E-mailed',
  FAILED: 'E-mail failed',
}

/** The buyer's online copy of a document, and a button to e-mail its link (again or to another address). */
export function OnlineCopy({ copy, canSend, onSend, busy, error, who }: {
  copy: OnlineCopyState | null | undefined
  canSend: boolean
  onSend: (to: string, done: () => void) => void
  busy: boolean
  error: unknown
  who: string
}) {
  const [open, setOpen] = useState(false)
  const [to, setTo] = useState('')
  if (!copy) return null
  const severity = copy.status === 'FAILED' ? 'warning' : 'info'
  return (
    <Alert severity={severity} sx={{ mt: 2 }} action={canSend && !copy.cancelled ? <Button color="inherit" size="small" onClick={() => { setTo(''); setOpen(true) }}>{copy.status === 'SENT' ? 'Send again' : 'Send'}</Button> : undefined}>
      <Typography variant="body2"><b>Online copy for the {who}</b> (electronic invoice): <Link href={copy.url} target="_blank" rel="noopener noreferrer">open</Link>
        {copy.viewCount > 0 ? ` · opened ${copy.viewCount} time${copy.viewCount === 1 ? '' : 's'}` : ' · not opened yet'}</Typography>
      <Typography variant="body2">
        {STATUS[copy.status] ?? copy.status}{copy.email ? ` to ${copy.email}` : ' (no e-mail address on record)'}{copy.sentAt ? ` on ${formatDateTime(copy.sentAt)}` : ''}
        {copy.simulated ? ' by the e-mail simulator (no real e-mail leaves this server)' : ''}
      </Typography>
      {copy.error && <Typography variant="body2">{copy.error}</Typography>}
      <Typography variant="caption" color="text.secondary">The printed copy carries the same link as a QR code.</Typography>
      {open && (
        <Dialog open onClose={() => setOpen(false)} fullWidth maxWidth="sm">
          <DialogTitle>E-mail the link to the {who}</DialogTitle>
          <DialogContent>
            <ErrorAlert error={error} />
            <Stack sx={{ gap: 2, mt: 1 }}>
              <Typography variant="body2">The e-mail carries a private link to the document: it opens without an account, can be printed, and gives the data in the BIR's format. Leave the address empty to use {copy.email ?? 'the address on record'}.</Typography>
              <TextField label="E-mail address (optional)" value={to} onChange={(e) => setTo(e.target.value)} autoFocus slotProps={{ htmlInput: { maxLength: 254 } }} />
            </Stack>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setOpen(false)}>Cancel</Button>
            <Button variant="contained" disabled={busy} onClick={() => onSend(to.trim(), () => setOpen(false))}>Send</Button>
          </DialogActions>
        </Dialog>
      )}
    </Alert>
  )
}

/** The documents of a BIR EIS submission in the BIR's e-invoice JSON format. */
export function BirJson({ text }: { text: string | null }) {
  if (!text) return <Typography variant="body2">Not written in the BIR's format.</Typography>
  let shown = text
  try { shown = JSON.stringify(JSON.parse(text), null, 2) } catch { /* shown as stored */ }
  return <Box component="pre" sx={{ fontSize: 12, whiteSpace: 'pre-wrap', m: 0 }}>{shown}</Box>
}
