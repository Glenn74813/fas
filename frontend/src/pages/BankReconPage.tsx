import {
  Alert,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  MenuItem,
  Stack,
  Tab,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  Tabs,
  TextField,
  Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { api } from '../api/client'
import type { BankAccount, Reconciliation, StatementLine } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, readableCode, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

/** The reconciliation statement's rows in the usual bank-to-book order. */
export function reconRows(r: Reconciliation): { label: string; amount: number | null; strong?: boolean }[] {
  const sum = (xs: { debit?: number; credit?: number }[], k: 'debit' | 'credit') => xs.reduce((s, x) => s + (x[k] ?? 0), 0)
  const less = (n: number) => (n === 0 ? 0 : -n) // never show "-₱0.00"
  return [
    { label: `Balance per bank${r.bankBalanceDate ? ` (${r.bankBalanceDate})` : ''}`, amount: r.bankBalance },
    { label: 'Less: outstanding checks', amount: less(r.outstandingChecksTotal) },
    { label: 'Add: deposits in transit', amount: r.depositsInTransitTotal },
    { label: 'Adjusted bank balance', amount: r.adjustedBankBalance, strong: true },
    { label: 'Balance per books', amount: r.bookBalance },
    { label: 'Less: bank debits not yet booked', amount: less(sum(r.unbookedDebits, 'debit')) },
    { label: 'Add: bank credits not yet booked', amount: sum(r.unbookedCredits, 'credit') },
    { label: 'Adjusted book balance', amount: r.adjustedBookBalance, strong: true },
    { label: 'Difference', amount: r.difference, strong: true },
  ]
}

/** A kept reconciliation as listed in its history. */
export interface KeptSummary {
  id: string; asOf: string; bankBalance: number; adjustedBank: number; bookBalance: number; adjustedBook: number; difference: number
  explanation: string | null; status: string; preparedBy: string | null; preparedAt: string; decidedBy: string | null; decidedAt: string | null
  decisionReason: string | null
}

const KEPT_STATUS: Record<string, { label: string; color: 'warning' | 'success' | 'error' }> = {
  PENDING: { label: 'Waiting for review', color: 'warning' },
  APPROVED: { label: 'Completed', color: 'success' },
  REJECTED: { label: 'Returned', color: 'error' },
}

export function BankReconPage() {
  const { can } = useSession()
  const banks = useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') })
  const [bankId, setBankId] = useState('')
  const [asOf, setAsOf] = useState(today())
  const [tab, setTab] = useState<'reconcile' | 'history'>('reconcile')
  const [unmatching, setUnmatching] = useState<StatementLine | null>(null)
  const [submitting, setSubmitting] = useState(false)
  const unmatch = useAction((reason: string) => api(`/api/v1/bank-reconciliation/lines/${unmatching!.id}/unmatch`, { method: 'POST', body: { reason } }),
    [['recon'], ['statement-lines']])
  const submit = useAction((explanation: string) => api<KeptSummary>('/api/v1/bank-reconciliation/reconciliations', {
    method: 'POST', body: { bankAccountId: bankId, asOf, explanation: explanation || null },
  }), [['recon-history'], ['tasks']])
  const recon = useQuery({ queryKey: ['recon', bankId, asOf], enabled: !!bankId,
    queryFn: () => api<Reconciliation>(`/api/v1/bank-reconciliation/reconciliation?bankAccountId=${bankId}&asOf=${asOf}`) })
  const lines = useQuery({ queryKey: ['statement-lines', bankId, asOf], enabled: !!bankId,
    queryFn: () => api<StatementLine[]>(`/api/v1/bank-reconciliation/lines?bankAccountId=${bankId}&to=${asOf}`) })
  const [matching, setMatching] = useState<StatementLine | null>(null)
  return (
    <>
      <PageHeader title="Bank reconciliation"
        subtitle="Bank statements are uploaded under Imports (Bank statement) and loaded only after a checker approves them. Checks, and deposits with only one candidate of the same amount, are matched automatically; the rest are matched or booked here. A reconciliation is kept and completed once a reviewer approves it." />
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
        <TextField select label="Bank account" value={bankId} onChange={(e) => setBankId(e.target.value)} sx={{ minWidth: 320 }}>
          {(banks.data ?? []).map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName} ({b.fundCode})</MenuItem>)}
        </TextField>
        <TextField type="date" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        {can('brec:recon:match') && <Button component={Link} to="/imports">Upload a statement</Button>}
        {tab === 'reconcile' && can('brec:recon:match') && recon.data && recon.data.bankBalance !== null && (
          <Button variant="contained" onClick={() => setSubmitting(true)}>Send for review</Button>
        )}
      </Stack>
      {bankId && (
        <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }}>
          <Tab value="reconcile" label="Reconcile" />
          <Tab value="history" label="Reconciliations kept" />
        </Tabs>
      )}
      {submit.data && tab === 'reconcile' && <Alert severity="success" sx={{ mb: 2 }}>The reconciliation as of {formatDate(submit.data.asOf)} is waiting for review.</Alert>}
      {tab === 'history' && bankId && <History bankId={bankId} />}
      {tab === 'reconcile' && <>
      <ErrorAlert error={recon.error ?? lines.error} />
      {recon.data && (
        <Stack direction={{ xs: 'column', md: 'row' }} sx={{ gap: 3, mb: 3 }}>
          <Table size="small" aria-label="Reconciliation statement" sx={{ maxWidth: 520 }}>
            <TableBody>
              {reconRows(recon.data).map((r) => (
                <TableRow key={r.label}>
                  <TableCell sx={{ fontWeight: r.strong ? 700 : 400 }}>{r.label}</TableCell>
                  <TableCell align="right" sx={{ fontWeight: r.strong ? 700 : 400, color: r.label === 'Difference' && r.amount ? 'error.main' : undefined }}>
                    {r.amount === null ? 'no statement yet' : peso(r.amount)}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          <Stack sx={{ flex: 1, gap: 1 }}>
            <Typography variant="subtitle2">Outstanding checks ({recon.data.outstandingChecks.length})</Typography>
            <Table size="small">
              <TableBody>
                {recon.data.outstandingChecks.map((c) => (
                  <TableRow key={c.checkId}><TableCell sx={{ fontFamily: 'monospace' }}>{c.checkNo}</TableCell><TableCell>{formatDate(c.checkDate)}</TableCell><TableCell>{c.payeeName}</TableCell><TableCell align="right">{peso(c.amount)}</TableCell></TableRow>
                ))}
                {recon.data.outstandingChecks.length === 0 && <TableRow><TableCell>None.</TableCell></TableRow>}
              </TableBody>
            </Table>
            <Typography variant="subtitle2">Deposits in transit ({recon.data.depositsInTransit.length})</Typography>
            <Table size="small">
              <TableBody>
                {recon.data.depositsInTransit.map((d) => (
                  <TableRow key={d.depositId}><TableCell sx={{ fontFamily: 'monospace' }}>{d.depositNo}</TableCell><TableCell>{formatDate(d.depositDate)}</TableCell><TableCell align="right">{peso(d.amount)}</TableCell></TableRow>
                ))}
                {recon.data.depositsInTransit.length === 0 && <TableRow><TableCell>None.</TableCell></TableRow>}
              </TableBody>
            </Table>
          </Stack>
        </Stack>
      )}
      {lines.data && (
        <>
          <Typography variant="subtitle2">Statement lines</Typography>
          <Table size="small" aria-label="Statement lines">
            <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Bank ref</TableCell><TableCell>Description</TableCell><TableCell>Reference</TableCell><TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell><TableCell align="right">Balance</TableCell><TableCell>Match</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {lines.data.map((l) => (
                <TableRow key={l.id}>
                  <TableCell>{formatDate(l.txnDate)}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{l.bankRef}</TableCell><TableCell>{l.description}</TableCell>
                  <TableCell>{l.reference}</TableCell><TableCell align="right">{l.debit ? peso(l.debit) : ''}</TableCell><TableCell align="right">{l.credit ? peso(l.credit) : ''}</TableCell>
                  <TableCell align="right">{l.balance === null ? '' : peso(l.balance)}</TableCell>
                  <TableCell>{l.status === 'MATCHED' ? <Chip size="small" color="success" label={`${readableCode(l.matchKind)}${l.matchNote ? ': ' + l.matchNote : ''}`} /> : <Chip size="small" color="warning" label="Unmatched" />}</TableCell>
                  <TableCell align="right">
                    {l.status === 'UNMATCHED' && can('brec:recon:match') && <Button size="small" onClick={() => setMatching(l)}>Match…</Button>}
                    {l.status === 'MATCHED' && can('brec:recon:match') && <Button size="small" color="error" onClick={() => setUnmatching(l)}>Undo match</Button>}
                  </TableCell>
                </TableRow>
              ))}
              {lines.data.length === 0 && <TableRow><TableCell colSpan={9}>No statement lines up to this date.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
      </>}
      {matching && recon.data && <MatchDialog line={matching} recon={recon.data} onClose={() => setMatching(null)} />}
      <ReasonDialog open={!!unmatching} title="Undo this match?" danger reasonRequired confirmLabel="Undo match" busy={unmatch.isPending} error={unmatch.error}
        description={unmatching ? `The ${unmatching.matchKind === 'CHECK' ? 'check becomes outstanding' : unmatching.matchKind === 'DEPOSIT' ? 'deposit is back in transit' : 'line becomes unbooked'} again and the line is unmatched. Lines inside a completed reconciliation cannot be undone.` : undefined}
        onConfirm={(reason) => unmatch.mutate(reason, { onSuccess: () => setUnmatching(null) })} onClose={() => { setUnmatching(null); unmatch.reset() }} />
      <ReasonDialog open={submitting} title={`Send the reconciliation as of ${formatDate(asOf)} for review?`} confirmLabel="Send for review"
        reasonRequired={!!recon.data?.difference} busy={submit.isPending} error={submit.error}
        description={recon.data?.difference ? `It differs by ${peso(recon.data.difference)}: explain the difference for the reviewer.` : 'It is kept as it is now, with its items, and completed once a reviewer approves it.'}
        onConfirm={(why) => submit.mutate(why, { onSuccess: () => setSubmitting(false) })} onClose={() => { setSubmitting(false); submit.reset() }} />
    </>
  )
}

function History({ bankId }: { bankId: string }) {
  const history = useQuery({ queryKey: ['recon-history', bankId], queryFn: () => api<KeptSummary[]>(`/api/v1/bank-reconciliation/reconciliations?bankAccountId=${bankId}`) })
  const [open, setOpen] = useState<string | null>(null)
  return (
    <>
      <ErrorAlert error={history.error} />
      <Table size="small" aria-label="Reconciliations kept">
        <TableHead><TableRow><TableCell>As of</TableCell><TableCell align="right">Adjusted bank</TableCell><TableCell align="right">Adjusted books</TableCell><TableCell align="right">Difference</TableCell><TableCell>Status</TableCell><TableCell>Prepared by</TableCell><TableCell>Reviewed by</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(history.data ?? []).map((h) => {
            const s = KEPT_STATUS[h.status] ?? { label: h.status, color: 'warning' as const }
            return (
              <TableRow key={h.id} hover>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(h.asOf)}</TableCell>
                <TableCell align="right">{peso(h.adjustedBank)}</TableCell><TableCell align="right">{peso(h.adjustedBook)}</TableCell>
                <TableCell align="right" sx={{ color: h.difference ? 'error.main' : undefined }}>{peso(h.difference)}</TableCell>
                <TableCell><Chip size="small" color={s.color} label={s.label} /></TableCell>
                <TableCell>{h.preparedBy}</TableCell><TableCell>{h.decidedBy ?? ''}</TableCell>
                <TableCell align="right"><Button size="small" onClick={() => setOpen(h.id)}>View</Button></TableCell>
              </TableRow>
            )
          })}
          {history.data?.length === 0 && <TableRow><TableCell colSpan={8}><Typography variant="body2" color="text.secondary">No reconciliation has been kept for this account yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      {open && <KeptDialog id={open} onClose={() => setOpen(null)} />}
    </>
  )
}

function KeptDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const kept = useQuery({ queryKey: ['recon-kept', id], queryFn: () => api<{ summary: KeptSummary; statement: Reconciliation }>(`/api/v1/bank-reconciliation/reconciliations/${id}`) })
  const k = kept.data
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Bank reconciliation{k ? ` ${k.statement.bankAccountCode} as of ${formatDate(k.summary.asOf)}` : ''}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={kept.error} />
        {k && (
          <>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
              Prepared by {k.summary.preparedBy}{k.summary.decidedBy ? ` · reviewed by ${k.summary.decidedBy}` : ''}{k.summary.decisionReason ? `: ${k.summary.decisionReason}` : ''}
            </Typography>
            {k.summary.explanation && <Alert severity="info" sx={{ mb: 2 }}>{k.summary.explanation}</Alert>}
            <Table size="small" aria-label="Kept reconciliation statement">
              <TableBody>
                {reconRows(k.statement).map((r) => (
                  <TableRow key={r.label}><TableCell sx={{ fontWeight: r.strong ? 700 : 400 }}>{r.label}</TableCell><TableCell align="right" sx={{ fontWeight: r.strong ? 700 : 400 }}>{r.amount === null ? '' : peso(r.amount)}</TableCell></TableRow>
                ))}
              </TableBody>
            </Table>
            <Typography variant="body2" sx={{ mt: 2 }}>
              {k.statement.outstandingChecks.length} outstanding check(s), {k.statement.depositsInTransit.length} deposit(s) in transit,{' '}
              {k.statement.unbookedDebits.length + k.statement.unbookedCredits.length} bank item(s) not yet booked.
            </Typography>
          </>
        )}
      </DialogContent>
      <DialogActions><Button onClick={() => window.print()}>Print</Button><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

function MatchDialog({ line, recon, onClose }: { line: StatementLine; recon: Reconciliation; onClose: () => void }) {
  const debit = line.debit > 0
  const amount = debit ? line.debit : line.credit
  const candidates = debit
    ? recon.outstandingChecks.filter((c) => c.amount === amount).map((c) => ({ id: c.checkId, label: `Check ${c.checkNo} · ${c.payeeName}` }))
    : recon.depositsInTransit.filter((d) => d.amount === amount).map((d) => ({ id: d.depositId, label: `Deposit ${d.depositNo} · ${d.depositDate}` }))
  const [target, setTarget] = useState('')
  const [note, setNote] = useState('')
  const match = useAction(() => api(`/api/v1/bank-reconciliation/lines/${line.id}/match`, {
    method: 'POST', body: target ? { kind: debit ? 'CHECK' : 'DEPOSIT', targetId: target, note: note || null } : { kind: 'BOOKED', note },
  }), [['recon'], ['statement-lines']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Match {debit ? 'debit' : 'credit'} of {peso(amount)}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={match.error} />
        <Typography variant="body2" sx={{ mb: 2 }}>{formatDate(line.txnDate)} · {line.description} {line.reference && `· ref ${line.reference}`}</Typography>
        <Stack sx={{ gap: 2 }}>
          <TextField select label={debit ? 'Outstanding check of the same amount' : 'Deposit in transit of the same amount'} value={target} onChange={(e) => setTarget(e.target.value)}>
            <MenuItem value="">— none: the item is booked another way —</MenuItem>
            {candidates.map((c) => <MenuItem key={c.id} value={c.id}>{c.label}</MenuItem>)}
          </TextField>
          <TextField label={target ? 'Note (optional)' : 'Where it is booked (e.g. journal no. for a bank charge)'} value={note} onChange={(e) => setNote(e.target.value)} required={!target} />
          {!target && <Alert severity="info">Record bank charges, interest or errors as a journal first, then note its number here.</Alert>}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={match.isPending || (!target && !note.trim())} onClick={() => match.mutate(undefined, { onSuccess: onClose })}>Match</Button>
      </DialogActions>
    </Dialog>
  )
}
