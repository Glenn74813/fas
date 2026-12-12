import { Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { BankAccount } from '../api/types'
import { ErrorAlert, formatDate, readableCode, useAction } from '../app/components'
import { manilaTime } from '../app/DocumentHistory'
import { useFundNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

interface Limit {
  id: string; scope: 'ACCOUNT' | 'FUND' | 'ALL'; bankAccount: string | null; fundCode: string | null; perTransactionMax: number | null; dailyMax: number | null
  allowedCounterparties: string[]; cutoffTime: string | null; effectiveFrom: string; status: string; inForce: boolean; reason: string
  proposedBy: string; proposedAt: string; decidedBy: string | null; decidedAt: string | null; decisionReason: string | null
}
interface LimitsSummary { limits: Limit[]; withoutLimit: string[] }
interface TransferException {
  id: string; occurredAt: string; transferKind: string; ruleCode: string; message: string; fromAccount: string | null; toAccount: string | null
  amount: number | null; transferDate: string | null; details: string | null; user: string | null; transactionRef: string | null; resolved: boolean
  resolvedBy: string | null; resolvedAt: string | null; resolutionNote: string | null
}
interface ExceptionSummary { open: number; resolved: number; items: TransferException[] }

/** The rule a refused transfer broke, in words. */
const RULES: Record<string, string> = {
  TRANSFER_OVER_TRANSACTION_LIMIT: 'Over the limit per transfer',
  TRANSFER_OVER_DAILY_LIMIT: 'Over the daily limit',
  TRANSFER_COUNTERPARTY_NOT_ALLOWED: 'Receiving account not allowed',
  TRANSFER_AFTER_CUTOFF: 'After the cut-off time',
  SAME_ACCOUNT: 'Same account',
  BANK_ACCOUNT_CLOSED: 'Account closed',
  BEYOND_ALLOCATION: 'More than the allocated collections',
}
const KINDS: Record<string, string> = { FUND_TRANSFER: 'Fund transfer', ALLOCATED_TRANSFER: 'Transfer of allocated collections' }

function scopeText(l: Limit, fundName: (code: string | null | undefined) => string): string {
  return l.scope === 'ACCOUNT' ? `Account ${l.bankAccount}` : l.scope === 'FUND' ? `Every account of the ${fundName(l.fundCode)}` : 'Every bank account'
}

/**
 * Transfer controls (TOR 1.20): the approved limits on transfers out of each bank account, proposed by the treasurer and
 * approved by another person from an effective date, and the log of every refused transfer, resolved with a note.
 */
export function TransferControls() {
  return (
    <>
      <Limits />
      <Typography variant="h6" component="h3" sx={{ mt: 4, mb: 1 }}>Refused transfers</Typography>
      <Exceptions />
    </>
  )
}

function Limits() {
  const { can } = useSession()
  const fundName = useFundNames()
  const list = useQuery({ queryKey: ['transfer-limits'], queryFn: () => api<LimitsSummary>('/api/v1/cash/transfer-controls/limits') })
  const [proposing, setProposing] = useState(false)
  const s = list.data
  return (
    <>
      <Stack direction="row" sx={{ alignItems: 'center', justifyContent: 'space-between', mb: 1 }}>
        <Typography variant="h6" component="h3">Transfer limits</Typography>
        {can('cash:limit:manage') && <Button variant="contained" onClick={() => setProposing(true)}>Propose a limit</Button>}
      </Stack>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
        The limit for a transfer is the latest approved one in force on its date for the source account, else for its fund, else for every account.
        Larger amounts also need more approval levels (the amount bands of the transfer approvals).
      </Typography>
      <ErrorAlert error={list.error} />
      {s && s.withoutLimit.length > 0 && (
        <Alert severity="info" sx={{ mb: 1 }}>No limit applies today to {s.withoutLimit.join(', ')}.</Alert>
      )}
      <Table size="small" aria-label="Transfer limits">
        <TableHead>
          <TableRow>
            <TableCell>Applies to</TableCell><TableCell align="right">Per transfer</TableCell><TableCell align="right">Per day</TableCell>
            <TableCell>Accounts allowed to receive</TableCell><TableCell>Cut-off</TableCell><TableCell>From</TableCell><TableCell>Status</TableCell>
            <TableCell>Proposed</TableCell><TableCell>Decided</TableCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {(s?.limits ?? []).map((l) => (
            <TableRow key={l.id}>
              <TableCell>{scopeText(l, fundName)}<Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{l.reason}</Typography></TableCell>
              <TableCell align="right">{l.perTransactionMax != null ? peso(l.perTransactionMax) : '—'}</TableCell>
              <TableCell align="right">{l.dailyMax != null ? peso(l.dailyMax) : '—'}</TableCell>
              <TableCell>{l.allowedCounterparties.length ? l.allowedCounterparties.join(', ') : 'Any'}</TableCell>
              <TableCell>{l.cutoffTime ? l.cutoffTime.slice(0, 5) : '—'}</TableCell>
              <TableCell>{formatDate(l.effectiveFrom)}</TableCell>
              <TableCell>
                <Chip size="small" color={l.inForce ? 'success' : l.status === 'PENDING_APPROVAL' ? 'warning' : 'default'}
                  label={l.inForce ? 'In force' : readableCode(l.status)} />
              </TableCell>
              <TableCell>{l.proposedBy}<Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{manilaTime(l.proposedAt)}</Typography></TableCell>
              <TableCell>{l.decidedBy ?? '—'}{l.decidedAt && <Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{manilaTime(l.decidedAt)}</Typography>}</TableCell>
            </TableRow>
          ))}
          {s?.limits.length === 0 && <TableRow><TableCell colSpan={9}>No limits yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {proposing && <ProposeLimit onClose={() => setProposing(false)} />}
    </>
  )
}

function ProposeLimit({ onClose }: { onClose: () => void }) {
  const banks = useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') })
  const [scope, setScope] = useState<'ACCOUNT' | 'FUND' | 'ALL'>('ACCOUNT')
  const [account, setAccount] = useState('')
  const [fund, setFund] = useState('')
  const [perTxn, setPerTxn] = useState('')
  const [daily, setDaily] = useState('')
  const [allowed, setAllowed] = useState<string[]>([])
  const [cutoff, setCutoff] = useState('')
  const [from, setFrom] = useState(new Date().toISOString().slice(0, 10))
  const [reason, setReason] = useState('')
  const propose = useAction(() => api('/api/v1/cash/transfer-controls/limits', {
    method: 'POST',
    body: {
      scope, bankAccountId: scope === 'ACCOUNT' ? account : null, fundCode: scope === 'FUND' ? fund : null,
      perTransactionMax: perTxn || null, dailyMax: daily || null, allowedCounterparties: allowed, cutoffTime: cutoff ? `${cutoff}:00` : null,
      effectiveFrom: from, reason,
    },
  }), [['transfer-limits'], ['tasks']])
  const active = (banks.data ?? []).filter((b) => b.status === 'ACTIVE')
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Propose a transfer limit</DialogTitle>
      <DialogContent>
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField select label="Applies to" value={scope} onChange={(e) => setScope(e.target.value as typeof scope)}>
            <MenuItem value="ACCOUNT">One bank account</MenuItem>
            <MenuItem value="FUND">Every account of a fund</MenuItem>
            <MenuItem value="ALL">Every bank account</MenuItem>
          </TextField>
          {scope === 'ACCOUNT' && (
            <TextField select label="Bank account" value={account} onChange={(e) => setAccount(e.target.value)} required>
              {active.map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.accountName}</MenuItem>)}
            </TextField>
          )}
          {scope === 'FUND' && (
            <TextField select label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} required>
              {[...new Set(active.map((b) => b.fundCode))].map((f) => <MenuItem key={f} value={f}>{f}</MenuItem>)}
            </TextField>
          )}
          <TextField label="Most per transfer (₱)" value={perTxn} onChange={(e) => setPerTxn(e.target.value)} />
          <TextField label="Most per day out of one account (₱)" value={daily} onChange={(e) => setDaily(e.target.value)} />
          <TextField select label="Accounts allowed to receive (none chosen: any)" value={allowed} onChange={(e) => setAllowed(e.target.value as unknown as string[])}
            slotProps={{ select: { multiple: true } }}>
            {active.map((b) => <MenuItem key={b.id} value={b.code}>{b.code} · {b.accountName}</MenuItem>)}
          </TextField>
          <TextField type="time" label="Cut-off time for transfers dated today (Manila)" value={cutoff} onChange={(e) => setCutoff(e.target.value)}
            slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="date" label="Effective from" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Reason (e.g. the treasury memo)" value={reason} onChange={(e) => setReason(e.target.value)} required multiline minRows={2} />
          <ErrorAlert error={propose.error} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!reason.trim() || propose.isPending} onClick={() => propose.mutate(undefined, { onSuccess: onClose })}>
          Submit for approval
        </Button>
      </DialogActions>
    </Dialog>
  )
}

function Exceptions() {
  const { can } = useSession()
  const [status, setStatus] = useState('OPEN')
  const [from, setFrom] = useState('')
  const [to, setTo] = useState('')
  const [kind, setKind] = useState('')
  const [rule, setRule] = useState('')
  const [account, setAccount] = useState('')
  const [resolving, setResolving] = useState<TransferException | null>(null)
  const [note, setNote] = useState('')
  const query = new URLSearchParams({
    ...(status ? { status } : {}), ...(from ? { from } : {}), ...(to ? { to } : {}), ...(kind ? { kind } : {}), ...(rule ? { rule } : {}),
    ...(account ? { account } : {}),
  }).toString()
  const list = useQuery({ queryKey: ['transfer-exceptions', query], queryFn: () => api<ExceptionSummary>(`/api/v1/cash/transfer-controls/exceptions?${query}`) })
  const resolve = useAction(() => api(`/api/v1/cash/transfer-controls/exceptions/${resolving!.id}/resolve`, { method: 'POST', body: { note } }),
    [['transfer-exceptions']])
  const s = list.data
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField select size="small" label="Show" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 140 }}>
          <MenuItem value="OPEN">Open</MenuItem><MenuItem value="RESOLVED">Resolved</MenuItem><MenuItem value="">All</MenuItem>
        </TextField>
        <TextField select size="small" label="Transfer" value={kind} onChange={(e) => setKind(e.target.value)} sx={{ minWidth: 200 }}>
          <MenuItem value="">Any</MenuItem>
          {Object.entries(KINDS).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
        </TextField>
        <TextField select size="small" label="Rule broken" value={rule} onChange={(e) => setRule(e.target.value)} sx={{ minWidth: 220 }}>
          <MenuItem value="">Any</MenuItem>
          {Object.entries(RULES).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
        </TextField>
        <TextField size="small" label="Account code" value={account} onChange={(e) => setAccount(e.target.value)} sx={{ maxWidth: 150 }} />
        <TextField type="date" size="small" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" size="small" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <Button variant="outlined" href={`/api/v1/cash/transfer-controls/exceptions/export?${query}`}>Export CSV</Button>
        <Button variant="outlined" href={`/api/v1/cash/transfer-controls/exceptions/export?${query}${query ? '&' : ''}format=xlsx`}>Export Excel</Button>
      </Stack>
      <ErrorAlert error={list.error} />
      {s && (
        <>
          <Alert severity={s.open === 0 ? 'success' : 'warning'} sx={{ mb: 2 }}>
            {s.open === 0 ? 'No refused transfer is waiting.' : `${s.open} refused transfer${s.open === 1 ? '' : 's'} waiting to be reviewed.`} {s.resolved} resolved.
          </Alert>
          <Table size="small" aria-label="Refused transfers">
            <TableHead>
              <TableRow>
                <TableCell>When</TableCell><TableCell>Transfer</TableCell><TableCell>Rule broken</TableCell><TableCell>Message</TableCell>
                <TableCell>From → to</TableCell><TableCell align="right">Amount</TableCell><TableCell>Requested by</TableCell><TableCell>Resolution</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {s.items.map((e) => (
                <TableRow key={e.id}>
                  <TableCell>{manilaTime(e.occurredAt)}</TableCell>
                  <TableCell>{KINDS[e.transferKind] ?? readableCode(e.transferKind)}{e.transferDate && <Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">dated {formatDate(e.transferDate)}</Typography>}</TableCell>
                  <TableCell><Chip size="small" color={e.resolved ? 'default' : 'warning'} label={RULES[e.ruleCode] ?? readableCode(e.ruleCode)} /></TableCell>
                  <TableCell>{e.message}</TableCell>
                  <TableCell>{e.fromAccount ?? '—'} → {e.toAccount ?? '—'}</TableCell>
                  <TableCell align="right">{e.amount != null ? peso(e.amount) : ''}</TableCell>
                  <TableCell>{e.user ?? 'System'}</TableCell>
                  <TableCell>
                    {e.resolved
                      ? <>{e.resolutionNote}<Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{e.resolvedBy}{e.resolvedAt ? ` · ${manilaTime(e.resolvedAt)}` : ''}</Typography></>
                      : can('cash:transfer:approve') && <Button size="small" onClick={() => { setResolving(e); setNote('') }}>Resolve</Button>}
                  </TableCell>
                </TableRow>
              ))}
              {s.items.length === 0 && <TableRow><TableCell colSpan={8}>Nothing to show.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
      <Dialog open={!!resolving} onClose={() => setResolving(null)} fullWidth maxWidth="sm">
        <DialogTitle>Resolve the refused transfer</DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ mb: 2 }}>{resolving?.message}</Typography>
          <TextField label="What was done" value={note} onChange={(e) => setNote(e.target.value)} fullWidth multiline minRows={2} required
            helperText="e.g. split into two approved transfers; the request was an error and was not repeated" />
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
