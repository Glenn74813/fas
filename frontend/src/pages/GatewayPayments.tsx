import { Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { PaymentLink } from '../api/types'
import { ErrorAlert, formatDate, formatDateTime, useAction } from '../app/components'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { LINK_STATUS } from './PaymentLinks'

interface GatewayAction {
  id: string; intentId: string; billNo: string; providerRef: string | null; action: string; reason: string; amount: number | null; status: string
  requestedBy: string | null; requestedAt: string; decidedBy: string | null; decidedAt: string | null; decisionReason: string | null; outcome: string | null
}
interface Rejection { id: string; gateway: string; remoteAddress: string | null; reasonCode: string; reason: string; receivedAt: string }
interface Settlement {
  id: string; gateway: string; providerRef: string; settlementDate: string; gross: number; fee: number; net: number; payoutRef: string; billNo: string | null
  matchStatus: 'MATCHED' | 'MISMATCH' | 'UNMATCHED'; matchNote: string | null; resolved: boolean; resolvedBy: string | null; resolvedAt: string | null
  resolutionNote: string | null
}
interface SettlementSummary { matched: number; open: number; resolved: number; items: Settlement[] }
interface Payout {
  id: string; gateway: string; payoutRef: string; bankAccount: string; settlementDate: string; gross: number; fee: number; net: number; payments: number
  journalId: string | null; bankRef: string | null; bankDate: string | null; bankMatchedAt: string | null
}

const ACTIONS: Record<string, string> = { ACCEPT: 'Accept the amount paid', REFUND: 'Refund through the gateway', WRITE_OFF: 'Write off', VOID: 'Void the recorded payment' }
const ACTION_STATUS: Record<string, string> = { PENDING: 'Waiting for approval', DONE: 'Done', REJECTED: 'Disapproved', WITHDRAWN: 'Withdrawn' }
const MATCH: Record<string, string> = { MATCHED: 'Matched', MISMATCH: 'Does not agree', UNMATCHED: 'Not found here' }
const REFUSALS: Record<string, string> = {
  ADDRESS_NOT_ALLOWED: 'Address not allowed', NO_ALLOW_LIST: 'No allowed addresses set', BAD_SIGNATURE: 'Signature does not check out',
  NO_TIMESTAMP: 'No signed time', OUTSIDE_WINDOW: 'Outside the replay window', REPLAYED: 'Replayed', UNKNOWN_GATEWAY: 'Unknown gateway',
}

/**
 * Online payments that need a person (TOR 1.21): mismatched and reversed payments with their resolutions (approved by
 * another person), the gateway's settlement reports matched to payments and bank credits, and the callbacks refused.
 */
export function GatewayPayments() {
  return (
    <>
      <Exceptions />
      <Typography variant="h6" component="h3" sx={{ mt: 4, mb: 1 }}>Refunds and resolutions</Typography>
      <Actions />
      <Typography variant="h6" component="h3" sx={{ mt: 4, mb: 1 }}>Settlement reports</Typography>
      <Settlements />
      <Typography variant="h6" component="h3" sx={{ mt: 4, mb: 1 }}>Callbacks refused</Typography>
      <Rejections />
    </>
  )
}

function Exceptions() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['payment-links', 'exceptions'], queryFn: () => api<PaymentLink[]>('/api/v1/billing/payment-links/exceptions') })
  const [resolving, setResolving] = useState<PaymentLink | null>(null)
  const [action, setAction] = useState('')
  const [reason, setReason] = useState('')
  const resolve = useAction(() => api(`/api/v1/billing/payment-links/${resolving!.id}/resolution`, { method: 'POST', body: { action, reason } }),
    [['payment-links'], ['gateway-actions'], ['tasks']])
  const choices = resolving?.status === 'REVERSED' ? ['VOID'] : ['ACCEPT', 'REFUND', 'WRITE_OFF']
  return (
    <>
      <Typography variant="h6" component="h3" sx={{ mb: 1 }}>Payments that need checking</Typography>
      <ErrorAlert error={list.error} />
      {list.data && list.data.length === 0 && <Alert severity="success">No online payment needs checking.</Alert>}
      {(list.data?.length ?? 0) > 0 && (
        <Table size="small" aria-label="Payments that need checking">
          <TableHead>
            <TableRow>
              <TableCell>Bill</TableCell><TableCell>Gateway reference</TableCell><TableCell align="right">Link amount</TableCell><TableCell align="right">Paid</TableCell>
              <TableCell>Status</TableCell><TableCell>Waiting</TableCell><TableCell />
            </TableRow>
          </TableHead>
          <TableBody>
            {list.data!.map((l) => (
              <TableRow key={l.id}>
                <TableCell>{l.billNo}</TableCell>
                <TableCell sx={{ fontFamily: 'monospace' }}>{l.providerRef}</TableCell>
                <TableCell align="right">{peso(l.amount)}</TableCell>
                <TableCell align="right">{l.paidAmount != null ? peso(l.paidAmount) : '—'}</TableCell>
                <TableCell><Chip size="small" color="warning" variant="outlined" label={LINK_STATUS[l.status]} />
                  {l.failureReason && <Typography variant="caption" component="div" color="text.secondary">{l.failureReason}</Typography>}</TableCell>
                <TableCell>{l.pendingAction ? `${ACTIONS[l.pendingAction] ?? l.pendingAction}, asked by ${l.pendingBy ?? '—'}` : '—'}</TableCell>
                <TableCell align="right">
                  {!l.pendingAction && can('bill:payment:record') && (
                    <Button size="small" onClick={() => { setResolving(l); setAction(l.status === 'REVERSED' ? 'VOID' : 'ACCEPT'); setReason('') }}>Resolve</Button>
                  )}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
      <Dialog open={!!resolving} onClose={() => setResolving(null)} fullWidth maxWidth="sm">
        <DialogTitle>Resolve the online payment</DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ mb: 2 }}>
            {resolving?.failureReason} Another person approves the resolution before anything is recorded, refunded or voided.
          </Typography>
          <Stack sx={{ gap: 2 }}>
            <TextField select label="Resolution" value={action} onChange={(e) => setAction(e.target.value)}>
              {choices.map((c) => <MenuItem key={c} value={c}>{ACTIONS[c]}</MenuItem>)}
            </TextField>
            <TextField label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} required multiline minRows={2} />
          </Stack>
          <ErrorAlert error={resolve.error} />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setResolving(null)}>Cancel</Button>
          <Button variant="contained" disabled={!reason.trim() || resolve.isPending} onClick={() => resolve.mutate(undefined, { onSuccess: () => setResolving(null) })}>
            Submit for approval
          </Button>
        </DialogActions>
      </Dialog>
    </>
  )
}

function Actions() {
  const list = useQuery({ queryKey: ['gateway-actions'], queryFn: () => api<GatewayAction[]>('/api/v1/billing/payment-links/actions') })
  return (
    <>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Refunds and resolutions">
        <TableHead>
          <TableRow>
            <TableCell>Bill</TableCell><TableCell>Action</TableCell><TableCell>Reason</TableCell><TableCell>Requested</TableCell><TableCell>Decided</TableCell>
            <TableCell>Status</TableCell><TableCell>Outcome</TableCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {(list.data ?? []).map((a) => (
            <TableRow key={a.id}>
              <TableCell>{a.billNo}<Typography variant="caption" component="div" color="text.secondary">{a.providerRef}</Typography></TableCell>
              <TableCell>{ACTIONS[a.action] ?? a.action}</TableCell>
              <TableCell>{a.reason}</TableCell>
              <TableCell>{a.requestedBy}<Typography variant="caption" component="div" color="text.secondary">{formatDateTime(a.requestedAt)}</Typography></TableCell>
              <TableCell>{a.decidedBy ?? '—'}{a.decidedAt && <Typography variant="caption" component="div" color="text.secondary">{formatDateTime(a.decidedAt)}</Typography>}</TableCell>
              <TableCell><Chip size="small" color={a.status === 'DONE' ? 'success' : a.status === 'PENDING' ? 'warning' : 'default'} label={ACTION_STATUS[a.status] ?? a.status} /></TableCell>
              <TableCell>{a.outcome ?? a.decisionReason ?? ''}</TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={7}>No refunds or resolutions yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}

function Settlements() {
  const { can } = useSession()
  const [status, setStatus] = useState('OPEN')
  const list = useQuery({ queryKey: ['gateway-settlements', status], queryFn: () => api<SettlementSummary>(`/api/v1/bank-reconciliation/gateway/settlements?status=${status}`),
    enabled: can('brec:recon:read') })
  const payouts = useQuery({ queryKey: ['gateway-payouts'], queryFn: () => api<Payout[]>('/api/v1/bank-reconciliation/gateway/payouts'), enabled: can('brec:recon:read') })
  const [resolving, setResolving] = useState<Settlement | null>(null)
  const [note, setNote] = useState('')
  const resolve = useAction(() => api(`/api/v1/bank-reconciliation/gateway/settlements/${resolving!.id}/resolve`, { method: 'POST', body: { note } }),
    [['gateway-settlements']])
  const matchBank = useAction(() => api('/api/v1/bank-reconciliation/gateway/payouts/match-bank', { method: 'POST' }), [['gateway-payouts']])
  if (!can('brec:recon:read')) return null
  const s = list.data
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
        Upload the gateway's settlement report under Imports. Each payment is matched to the online payment recorded here, the fees are posted, and
        each payout is matched to the bank's credit.
      </Typography>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center' }}>
        <TextField select size="small" label="Show" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="OPEN">Not matched, open</MenuItem><MenuItem value="MATCHED">Matched</MenuItem><MenuItem value="RESOLVED">Resolved</MenuItem><MenuItem value="">All</MenuItem>
        </TextField>
        <Button href="/imports">Upload a settlement report</Button>
        {can('brec:recon:match') && <Button variant="outlined" disabled={matchBank.isPending} onClick={() => matchBank.mutate(undefined)}>Match payouts to bank credits</Button>}
      </Stack>
      <ErrorAlert error={list.error ?? matchBank.error} />
      {s && <Alert severity={s.open === 0 ? 'success' : 'warning'} sx={{ mb: 2 }}>{s.matched} matched · {s.open} not matched and open · {s.resolved} resolved</Alert>}
      <Table size="small" aria-label="Settled payments">
        <TableHead>
          <TableRow>
            <TableCell>Settled</TableCell><TableCell>Gateway reference</TableCell><TableCell>Bill</TableCell><TableCell align="right">Gross</TableCell><TableCell align="right">Fee</TableCell>
            <TableCell align="right">Net</TableCell><TableCell>Payout</TableCell><TableCell>Match</TableCell><TableCell>Resolution</TableCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {(s?.items ?? []).map((x) => (
            <TableRow key={x.id}>
              <TableCell>{formatDate(x.settlementDate)}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{x.providerRef}</TableCell>
              <TableCell>{x.billNo ?? '—'}</TableCell>
              <TableCell align="right">{peso(x.gross)}</TableCell><TableCell align="right">{peso(x.fee)}</TableCell><TableCell align="right">{peso(x.net)}</TableCell>
              <TableCell>{x.payoutRef}</TableCell>
              <TableCell><Chip size="small" color={x.matchStatus === 'MATCHED' ? 'success' : 'warning'} label={MATCH[x.matchStatus]} />
                {x.matchNote && <Typography variant="caption" component="div" color="text.secondary">{x.matchNote}</Typography>}</TableCell>
              <TableCell>
                {x.resolved
                  ? <>{x.resolutionNote}<Typography variant="caption" component="div" color="text.secondary">{x.resolvedBy} · {formatDateTime(x.resolvedAt)}</Typography></>
                  : x.matchStatus !== 'MATCHED' && can('brec:recon:match') && <Button size="small" onClick={() => { setResolving(x); setNote('') }}>Resolve</Button>}
              </TableCell>
            </TableRow>
          ))}
          {s?.items.length === 0 && <TableRow><TableCell colSpan={9}>Nothing to show.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Typography variant="subtitle2" sx={{ mt: 2, mb: 1 }}>Payouts</Typography>
      <Table size="small" aria-label="Payouts">
        <TableHead>
          <TableRow>
            <TableCell>Payout</TableCell><TableCell>Bank account</TableCell><TableCell>Settled</TableCell><TableCell align="right">Payments</TableCell>
            <TableCell align="right">Gross</TableCell><TableCell align="right">Fees</TableCell><TableCell align="right">Net</TableCell><TableCell>Bank credit</TableCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {(payouts.data ?? []).map((p) => (
            <TableRow key={p.id}>
              <TableCell>{p.payoutRef}</TableCell><TableCell>{p.bankAccount}</TableCell><TableCell>{formatDate(p.settlementDate)}</TableCell>
              <TableCell align="right">{p.payments}</TableCell><TableCell align="right">{peso(p.gross)}</TableCell><TableCell align="right">{peso(p.fee)}</TableCell>
              <TableCell align="right">{peso(p.net)}</TableCell>
              <TableCell>{p.bankRef ? `${p.bankRef}, ${formatDate(p.bankDate)}` : <Chip size="small" color="warning" variant="outlined" label="Not on a statement yet" />}</TableCell>
            </TableRow>
          ))}
          {payouts.data?.length === 0 && <TableRow><TableCell colSpan={8}>No payouts yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Dialog open={!!resolving} onClose={() => setResolving(null)} fullWidth maxWidth="sm">
        <DialogTitle>Resolve the settled payment</DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ mb: 2 }}>{resolving?.matchNote}</Typography>
          <TextField label="How it was cleared" value={note} onChange={(e) => setNote(e.target.value)} fullWidth multiline minRows={2} required
            helperText="e.g. not ours, refunded by the gateway; journal taking it out of suspense" />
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

function Rejections() {
  const list = useQuery({ queryKey: ['gateway-rejections'], queryFn: () => api<Rejection[]>('/api/v1/billing/payment-callbacks/rejections') })
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
        A callback is accepted only from the gateway's allowed addresses, with a valid signature, sent within the replay window and never seen before.
      </Typography>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Callbacks refused">
        <TableHead><TableRow><TableCell>Received</TableCell><TableCell>Gateway</TableCell><TableCell>From</TableCell><TableCell>Why</TableCell></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((r) => (
            <TableRow key={r.id}>
              <TableCell>{formatDateTime(r.receivedAt)}</TableCell><TableCell>{r.gateway}</TableCell><TableCell>{r.remoteAddress ?? '—'}</TableCell>
              <TableCell>{REFUSALS[r.reasonCode] ?? r.reasonCode}<Typography variant="caption" component="div" color="text.secondary">{r.reason}</Typography></TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={4}>No callback refused.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}
