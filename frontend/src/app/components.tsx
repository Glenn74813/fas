import {
  Alert,
  Box,
  Button,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Stack,
  TextField,
  Typography,
} from '@mui/material'
import { useMutation, useQueryClient, type QueryKey } from '@tanstack/react-query'
import { useState, type ReactNode } from 'react'
import { ApiError, api, describeError } from '../api/client'
import { HelpButton } from './HelpButton'
import { ExportMenu } from './ExportMenu'
import { SettingsLink } from './SettingsLink'
import { useSession } from './session'

export function PageHeader({ title, subtitle, actions }: { title: string; subtitle?: string; actions?: ReactNode }) {
  return (
    <Stack direction="row" sx={{ alignItems: 'flex-start', justifyContent: 'space-between', mb: 2.5, pb: 2, gap: 2, borderBottom: 1, borderColor: 'divider',
      flexWrap: { xs: 'wrap', md: 'nowrap' } }}>
      <Box sx={{ minWidth: 0 }}>
        <Stack direction="row" sx={{ alignItems: 'center' }}><Typography variant="h5" component="h2">{title}</Typography><HelpButton /></Stack>
        {subtitle && <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5, maxWidth: 900, lineHeight: 1.5 }}>{subtitle}</Typography>}
      </Box>
      {/* TOR 7.8 (increment 82): every screen's tables can be saved as Excel or CSV, or printed */}
      <Stack sx={{ gap: 1, flexShrink: 0, displayPrint: 'none', alignItems: 'flex-start' }} direction="row">{actions}<SettingsLink /><ExportMenu title={title} /></Stack>
    </Stack>
  )
}

/** Shows a server error with its field-level reasons (TOR 4.4) and the correlation ID for support. */
export function ErrorAlert({ error }: { error: unknown }) {
  if (!error) return null
  const violations = error instanceof ApiError ? error.violations : []
  const notFound = error instanceof ApiError && error.status === 404
  return (
    <Alert severity={notFound ? 'warning' : 'error'} role="alert" sx={{ mb: 2 }}>
      {describeError(error)}
      {notFound && <Box component="div" sx={{ mt: 0.5 }}>Check the link, or ask the office that keeps the record.</Box>}
      {violations.length > 0 && (
        <ul style={{ margin: '4px 0 0', paddingLeft: 20 }}>
          {violations.map((v, i) => (
            <li key={i}>{v.message}</li>
          ))}
        </ul>
      )}
    </Alert>
  )
}

/** A mutation that refreshes the given queries on success. */
export function useAction<TArgs, TResult>(fn: (args: TArgs) => Promise<TResult>, invalidate: QueryKey[]) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: fn,
    onSuccess: () => Promise.all(invalidate.map((queryKey) => client.invalidateQueries({ queryKey }))),
  })
}

/**
 * Confirmation that captures a mandatory reason. Every state change in FAS records why (audit trail, MP §16.3),
 * and irreversible actions say so before the user confirms (MP §21).
 */
export function ReasonDialog(props: {
  open: boolean
  title: string
  description?: string
  confirmLabel: string
  reasonRequired?: boolean
  danger?: boolean
  busy?: boolean
  error?: unknown
  onConfirm: (reason: string) => void
  onClose: () => void
}) {
  const [reason, setReason] = useState('')
  const required = props.reasonRequired ?? true
  return (
    <Dialog open={props.open} onClose={props.onClose} fullWidth maxWidth="sm">
      <DialogTitle>{props.title}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={props.error} />
        {props.description && <Typography variant="body2" sx={{ mb: 2 }}>{props.description}</Typography>}
        <TextField
          label={required ? 'Reason' : 'Comment (optional)'}
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          multiline
          minRows={2}
          required={required}
          autoFocus
          slotProps={{ htmlInput: { maxLength: 1000 } }}
        />
      </DialogContent>
      <DialogActions>
        <Button onClick={props.onClose}>Cancel</Button>
        <Button
          variant="contained"
          color={props.danger ? 'error' : 'primary'}
          disabled={props.busy || (required && reason.trim() === '')}
          onClick={() => props.onConfirm(reason.trim())}
        >
          {props.confirmLabel}
        </Button>
      </DialogActions>
    </Dialog>
  )
}

export function formatDate(value: string | null | undefined): string {
  return value ? value.slice(0, 10) : '—'
}

/** An instant as a Manila date and time, e.g. "2026-10-27 14:05"; null → "—". */
export function formatDateTime(value: string | null | undefined): string {
  if (!value) return '—'
  const parts = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Manila', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })
    .formatToParts(new Date(value))
  const get = (t: string) => parts.find((p) => p.type === t)?.value ?? ''
  return `${get('year')}-${get('month')}-${get('day')} ${get('hour')}:${get('minute')}`
}

/** The Manila calendar date of an instant, e.g. "2026-10-27" (an instant late at night UTC is already the next day here). */
export function formatManilaDate(value: string | null | undefined): string {
  return value ? formatDateTime(value).slice(0, 10) : '—'
}

/** A status or kind code as words ("ON_HOLD" → "On hold"), for codes without a screen-specific name; never show the raw code. */
export function readableCode(code: string | null | undefined): string {
  if (!code) return '—'
  const words = code.replace(/_/g, ' ').toLowerCase()
  return words.charAt(0).toUpperCase() + words.slice(1)
}

export function today(): string {
  // Business dates are Asia/Manila (D §1); the browser's locale date is only a default the user can change.
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Manila' }).format(new Date())
}

/**
 * A masked number (bank account) with a Reveal button for holders of {@code permission} (MP-16.2-03). Each reveal is
 * audited by the server; the clear value stays on screen only until the user hides it or leaves.
 */
export function MaskedNumber({ masked, revealUrl, permission, label }: { masked: string; revealUrl: string; permission: string; label: string }) {
  const { can } = useSession()
  const [clear, setClear] = useState<string | null>(null)
  const [error, setError] = useState<unknown>(null)
  const [busy, setBusy] = useState(false)
  const reveal = () => {
    setBusy(true)
    setError(null)
    api<{ accountNumber: string }>(revealUrl, { method: 'POST' })
      .then((r) => setClear(r.accountNumber))
      .catch(setError)
      .finally(() => setBusy(false))
  }
  return (
    <Box component="span" sx={{ fontFamily: 'monospace', display: 'inline-flex', alignItems: 'center', gap: 1 }}>
      <span aria-label={label}>{clear ?? masked}</span>
      {can(permission) && (clear
        ? <Button size="small" onClick={() => setClear(null)}>Hide</Button>
        : <Button size="small" disabled={busy} onClick={reveal} aria-label={`Reveal ${label}`}>Reveal</Button>)}
      {error ? <Typography component="span" variant="caption" color="error">{describeError(error)}</Typography> : null}
    </Box>
  )
}
