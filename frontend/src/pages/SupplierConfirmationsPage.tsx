import { Alert, Button, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Radio, RadioGroup, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { api } from '../api/client'
import type { Supplier } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, today, useAction } from '../app/components'
import { manilaTime } from '../app/DocumentHistory'
import { PickField } from '../app/PickField'
import { PrintButton } from '../app/PrintDocument'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

interface OpenItem { kind: string; docNo: string; date: string; dueDate: string | null; particulars: string | null; amount: number; path: string | null }
interface Balance { supplierId: string; supplierCode: string; supplierName: string; email: string | null; balanceBooks: number; openItemsTotal: number; difference: number; items: OpenItem[] }
export interface Letter {
  id: string; letterNo: string; batchRef: string; supplierId: string; supplierCode: string; supplierName: string; email: string | null; letterDate: string; asOf: string
  balanceBooks: number; openItemsTotal: number; difference: number; status: string; registerStatus: string; emailStatus: string; emailAttempts: number
  emailError: string | null; emailSimulated: boolean; sentAt: string | null; requests: number; lastRequestAt: string | null; secondRequestDue: boolean; viewCount: number
  replyResult: string | null; replyBalance: number | null; replyDifference: number | null; replyExplanation: string | null; replyReference: string | null
  replyName: string | null; replyChannel: string | null; repliedAt: string | null; replyRecordedBy: string | null; resolutionNote: string | null
  resolvedBy: string | null; resolvedAt: string | null; cancelReason: string | null; preparedBy: string; preparedAt: string; onlineLink: string | null; rowVersion: number; items: OpenItem[]
}
interface Register { from: string; to: string; letters: number; sent: number; replied: number; agreed: number; disputed: number; outstanding: number; openDifferences: number; secondRequestsDue: number; items: Letter[] }
interface BatchResult { batchRef: string; letters: Letter[]; skipped: string[] }

/** Where a letter stands, in words. */
export const LETTER_STATUS: Record<string, { label: string; color: 'success' | 'warning' | 'error' | 'default' | 'info' }> = {
  PREPARED: { label: 'Prepared, not sent', color: 'default' },
  OUTSTANDING: { label: 'Sent, no reply', color: 'warning' },
  AGREED: { label: 'Agreed', color: 'success' },
  DISPUTED: { label: 'Disputed, to follow up', color: 'error' },
  RESOLVED: { label: 'Disputed, resolved', color: 'info' },
  CANCELLED: { label: 'Withdrawn', color: 'default' },
}
const EMAIL_STATUS: Record<string, string> = { NOT_SENT: 'Not e-mailed', PENDING: 'E-mail waiting', SENT: 'E-mailed', FAILED: 'E-mail failed' }
const CHANNELS: Record<string, string> = { EMAIL: 'E-mail', MAIL: 'Mail or courier', PHONE: 'Phone', IN_PERSON: 'In person', ONLINE: 'Online, by the supplier' }

/** Supplier confirmation letters (TOR 14.3): batches, e-mail with a private reply link, replies, differences and the register. */
export function SupplierConfirmationsPage() {
  const { can } = useSession()
  const [from, setFrom] = useState(`${today().slice(0, 4)}-01-01`)
  const [to, setTo] = useState(today())
  const [status, setStatus] = useState('')
  const [preparing, setPreparing] = useState(false)
  const [open, setOpen] = useState<string | null>(null)
  const query = new URLSearchParams({ from, to, ...(status ? { status } : {}) }).toString()
  const register = useQuery({ queryKey: ['confirmations', query], queryFn: () => api<Register>(`/api/v1/ap/confirmations?${query}`) })
  const second = useAction(() => api<{ count: number }>('/api/v1/ap/confirmations/second-requests', { method: 'POST' }), [['confirmations']])
  const manage = can('ap:confirm:manage')
  const r = register.data
  return (
    <>
      <PageHeader title="Supplier confirmations"
        subtitle="Letters asking suppliers to confirm the balance PCSO owes them per its books, with the open items making it up. Letters are numbered, printed or e-mailed with a private link where the supplier replies; disputed balances are followed up until resolved."
        actions={manage && <>
          <Button onClick={() => second.mutate(undefined)} disabled={second.isPending}>Send second requests</Button>
          <Button variant="contained" onClick={() => setPreparing(true)}>Prepare letters</Button>
        </>} />
      <ErrorAlert error={register.error ?? second.error} />
      {second.data && <Alert severity="info" sx={{ mb: 2 }} onClose={() => second.reset()}>{second.data.count} second request{second.data.count === 1 ? '' : 's'} sent.</Alert>}
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField type="date" label="Letters dated from" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <PickField label="Show" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 220 }}>
          <MenuItem value="">All letters</MenuItem>
          {Object.entries(LETTER_STATUS).map(([k, v]) => <MenuItem key={k} value={k}>{v.label}</MenuItem>)}
          <MenuItem value="SECOND_REQUEST_DUE">Second request due</MenuItem>
        </PickField>
        <Button variant="outlined" href={`/api/v1/ap/confirmations.csv?${query}`}>Export CSV</Button>
      </Stack>
      {r && (
        <>
          <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>
            <Chip label={`${r.letters} letters`} /><Chip label={`${r.sent} sent`} /><Chip label={`${r.replied} replied`} />
            <Chip color="success" label={`${r.agreed} agreed`} /><Chip color="error" label={`${r.disputed} disputed (${r.openDifferences} open)`} />
            <Chip color="warning" label={`${r.outstanding} outstanding`} /><Chip label={`${r.secondRequestsDue} second requests due`} />
          </Stack>
          <Table size="small" aria-label="Register of confirmation letters">
            <TableHead>
              <TableRow>
                <TableCell>Letter</TableCell><TableCell>Date</TableCell><TableCell>Balance as of</TableCell><TableCell>Supplier</TableCell>
                <TableCell align="right">Per books</TableCell><TableCell align="right">Open items</TableCell><TableCell align="right">Reconciling difference</TableCell>
                <TableCell>Status</TableCell><TableCell>E-mail</TableCell><TableCell align="right">Per supplier</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {r.items.map((l) => (
                <TableRow key={l.id} hover onClick={() => setOpen(l.id)} sx={{ cursor: 'pointer' }}>
                  <TableCell>{l.letterNo}{l.requests >= 2 && <Typography variant="caption" sx={{ display: 'block' }}>Second request</Typography>}</TableCell>
                  <TableCell>{formatDate(l.letterDate)}</TableCell><TableCell>{formatDate(l.asOf)}</TableCell>
                  <TableCell>{l.supplierName}<Typography variant="caption" sx={{ display: 'block' }} color="text.secondary">{l.supplierCode}</Typography></TableCell>
                  <TableCell align="right">{peso(l.balanceBooks)}</TableCell><TableCell align="right">{peso(l.openItemsTotal)}</TableCell>
                  <TableCell align="right">{peso(l.difference)}</TableCell>
                  <TableCell><Chip size="small" color={LETTER_STATUS[l.registerStatus]?.color ?? 'default'} label={LETTER_STATUS[l.registerStatus]?.label ?? l.registerStatus} />
                    {l.secondRequestDue && <Typography variant="caption" sx={{ display: 'block' }} color="warning.main">Second request due</Typography>}</TableCell>
                  <TableCell>{EMAIL_STATUS[l.emailStatus] ?? l.emailStatus}</TableCell>
                  <TableCell align="right">{l.replyBalance != null ? peso(l.replyBalance) : ''}</TableCell>
                </TableRow>
              ))}
              {r.items.length === 0 && <TableRow><TableCell colSpan={10}>No letter in this range.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </>
      )}
      {preparing && <PrepareDialog onClose={() => setPreparing(false)} />}
      {open && <LetterDialog id={open} onClose={() => setOpen(null)} />}
    </>
  )
}

function PrepareDialog({ onClose }: { onClose: () => void }) {
  const [asOf, setAsOf] = useState(today())
  const [mode, setMode] = useState<'min' | 'chosen'>('min')
  const [minBalance, setMinBalance] = useState('1000.00')
  const [chosen, setChosen] = useState<string[]>([])
  const [send, setSend] = useState(true)
  const suppliers = useQuery({ queryKey: ['suppliers', '', ''], queryFn: () => api<Supplier[]>('/api/v1/suppliers?q=&status=') })
  const preview = useQuery({ queryKey: ['confirmation-balances', asOf, minBalance], enabled: mode === 'min' && !!asOf,
    queryFn: () => api<Balance[]>(`/api/v1/ap/confirmations/balances?asOf=${asOf}&minBalance=${encodeURIComponent(minBalance || '0')}`) })
  const prepare = useAction(() => api<BatchResult>('/api/v1/ap/confirmations/batch', { method: 'POST',
    body: { asOf, letterDate: today(), supplierIds: mode === 'chosen' ? chosen : null, minBalance: mode === 'min' ? minBalance || '0' : null, send } }), [['confirmations']])
  const done = prepare.data
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Prepare confirmation letters</DialogTitle>
      <DialogContent>
        <ErrorAlert error={preview.error ?? prepare.error} />
        {done ? (
          <>
            <Alert severity="success" sx={{ mb: 2 }}>{done.letters.length} letter{done.letters.length === 1 ? '' : 's'} prepared (batch {done.batchRef}).</Alert>
            {done.skipped.map((s, i) => <Alert key={i} severity="warning" sx={{ mb: 1 }}>{s}</Alert>)}
          </>
        ) : (
          <Stack sx={{ gap: 2, mt: 1 }}>
            <TextField type="date" label="Balance as of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
            <RadioGroup row value={mode} onChange={(e) => setMode(e.target.value as 'min' | 'chosen')}>
              <FormControlLabel value="min" control={<Radio />} label="Every supplier with a balance of at least" />
              <FormControlLabel value="chosen" control={<Radio />} label="Chosen suppliers" />
            </RadioGroup>
            {mode === 'min' ? (
              <>
                <TextField label="Least balance (PHP)" value={minBalance} onChange={(e) => setMinBalance(e.target.value)} />
                <Table size="small" aria-label="Suppliers to confirm">
                  <TableHead><TableRow><TableCell>Supplier</TableCell><TableCell align="right">Per books</TableCell><TableCell align="right">Open items</TableCell><TableCell align="right">Difference</TableCell><TableCell>E-mail</TableCell></TableRow></TableHead>
                  <TableBody>
                    {(preview.data ?? []).map((b) => (
                      <TableRow key={b.supplierId}><TableCell>{b.supplierCode} {b.supplierName}</TableCell><TableCell align="right">{peso(b.balanceBooks)}</TableCell>
                        <TableCell align="right">{peso(b.openItemsTotal)}</TableCell><TableCell align="right">{peso(b.difference)}</TableCell><TableCell>{b.email ?? 'none: print it'}</TableCell></TableRow>
                    ))}
                    {preview.data?.length === 0 && <TableRow><TableCell colSpan={5}>No supplier has that balance.</TableCell></TableRow>}
                  </TableBody>
                </Table>
              </>
            ) : (
              <PickField label="Suppliers" value={chosen} onChange={(e) => setChosen(e.target.value as unknown as string[])} slotProps={{ select: { multiple: true } }} sx={{ minWidth: 400 }}>
                {(suppliers.data ?? []).map((s) => <MenuItem key={s.id} value={s.id}>{s.code} {s.name}</MenuItem>)}
              </PickField>
            )}
            <FormControlLabel control={<Checkbox checked={send} onChange={(e) => setSend(e.target.checked)} />} label="E-mail each letter's private link to the supplier now" />
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        {!done && <Button variant="contained" disabled={prepare.isPending || (mode === 'chosen' && chosen.length === 0)} onClick={() => prepare.mutate(undefined)}>Prepare</Button>}
      </DialogActions>
    </Dialog>
  )
}

function LetterDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const { can } = useSession()
  const manage = can('ap:confirm:manage')
  const letter = useQuery({ queryKey: ['confirmation', id], queryFn: () => api<Letter>(`/api/v1/ap/confirmations/${id}`) })
  const [email, setEmail] = useState('')
  const [reply, setReply] = useState({ result: 'AGREED', balance: '', explanation: '', reference: '', repliedBy: '', channel: 'EMAIL', repliedOn: today() })
  const [note, setNote] = useState('')
  const keys = [['confirmations'], ['confirmation', id]]
  const version = letter.data?.rowVersion
  const send = useAction(() => api<Letter>(`/api/v1/ap/confirmations/${id}/send`, { method: 'POST', body: { email: email || null, rowVersion: version } }), keys)
  const markSent = useAction(() => api<Letter>(`/api/v1/ap/confirmations/${id}/mark-sent`, { method: 'POST' }), keys)
  const second = useAction(() => api<Letter>(`/api/v1/ap/confirmations/${id}/second-request`, { method: 'POST', body: { note: null, rowVersion: version } }), keys)
  const record = useAction(() => api<Letter>(`/api/v1/ap/confirmations/${id}/reply?rowVersion=${version ?? ''}`, { method: 'POST',
    body: { ...reply, balance: reply.result === 'DISPUTED' ? reply.balance : null } }), keys)
  const resolve = useAction(() => api<Letter>(`/api/v1/ap/confirmations/${id}/resolve`, { method: 'POST', body: { note, rowVersion: version } }), keys)
  const cancel = useAction(() => api<Letter>(`/api/v1/ap/confirmations/${id}/cancel`, { method: 'POST', body: { note, rowVersion: version } }), keys)
  const l = letter.data
  const openLetter = l && (l.status === 'PREPARED' || l.status === 'SENT')
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Confirmation letter {l?.letterNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={letter.error ?? send.error ?? markSent.error ?? second.error ?? record.error ?? resolve.error ?? cancel.error} />
        {l && (
          <>
            <Typography sx={{ mb: 1 }}><b>{l.supplierName}</b> ({l.supplierCode}) · balance as of {formatDate(l.asOf)} · letter of {formatDate(l.letterDate)}</Typography>
            <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>
              <Chip color={LETTER_STATUS[l.registerStatus]?.color ?? 'default'} label={LETTER_STATUS[l.registerStatus]?.label ?? l.registerStatus} />
              <Chip label={`${EMAIL_STATUS[l.emailStatus] ?? l.emailStatus}${l.emailSimulated ? ' (simulated)' : ''}, ${l.emailAttempts} attempt(s)`} />
              <Chip label={`Opened online ${l.viewCount} time(s)`} />
            </Stack>
            {l.emailError && <Alert severity="warning" sx={{ mb: 2 }}>E-mail not sent: {l.emailError}</Alert>}
            <Table size="small" aria-label="Balance" sx={{ mb: 2 }}>
              <TableBody>
                <TableRow><TableCell>Balance per books</TableCell><TableCell align="right">{peso(l.balanceBooks)}</TableCell></TableRow>
                <TableRow><TableCell>Open items (unpaid vouchers, invoices not yet vouchered)</TableCell><TableCell align="right">{peso(l.openItemsTotal)}</TableCell></TableRow>
                <TableRow><TableCell>Reconciling difference</TableCell><TableCell align="right">{peso(l.difference)}</TableCell></TableRow>
                {l.replyBalance != null && <TableRow><TableCell>Balance per the supplier</TableCell><TableCell align="right">{peso(l.replyBalance)} (difference {peso(l.replyDifference ?? 0)})</TableCell></TableRow>}
              </TableBody>
            </Table>
            <Table size="small" aria-label="Open items" sx={{ mb: 2 }}>
              <TableHead><TableRow><TableCell>Document</TableCell><TableCell>Date</TableCell><TableCell>Due</TableCell><TableCell>Particulars</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
              <TableBody>
                {l.items.map((i, k) => (
                  <TableRow key={k}>
                    <TableCell>{i.path ? <Link to={i.path}>{i.kind === 'VOUCHER' ? 'Voucher' : 'Invoice'} {i.docNo}</Link> : i.docNo}</TableCell>
                    <TableCell>{formatDate(i.date)}</TableCell><TableCell>{i.dueDate ? formatDate(i.dueDate) : ''}</TableCell><TableCell>{i.particulars}</TableCell>
                    <TableCell align="right">{peso(i.amount)}</TableCell>
                  </TableRow>
                ))}
                {l.items.length === 0 && <TableRow><TableCell colSpan={5}>No open item.</TableCell></TableRow>}
              </TableBody>
            </Table>
            {l.replyResult && (
              <Alert severity={l.replyResult === 'AGREED' ? 'success' : 'warning'} sx={{ mb: 2 }}>
                {l.replyResult === 'AGREED' ? 'The supplier agrees with the balance.' : `The supplier gives ${peso(l.replyBalance ?? 0)}: ${l.replyExplanation ?? ''}`}
                {' '}Replied by {l.replyName} ({CHANNELS[l.replyChannel ?? ''] ?? l.replyChannel}) on {manilaTime(l.repliedAt ?? '')}; recorded by {l.replyRecordedBy}.
                {l.replyReference ? ` Reference: ${l.replyReference}.` : ''}
                {l.resolutionNote && ` Resolved by ${l.resolvedBy} on ${manilaTime(l.resolvedAt ?? '')}: ${l.resolutionNote}`}
              </Alert>
            )}
            {l.cancelReason && <Alert severity="info" sx={{ mb: 2 }}>Withdrawn: {l.cancelReason}</Alert>}
            {manage && openLetter && (
              <Stack sx={{ gap: 2 }}>
                <Stack direction="row" sx={{ gap: 2, alignItems: 'center', flexWrap: 'wrap' }}>
                  <TextField label="E-mail address" value={email} onChange={(e) => setEmail(e.target.value)} placeholder={l.email ?? 'none on record'} />
                  <Button onClick={() => send.mutate(undefined)} disabled={send.isPending}>{l.sentAt ? 'E-mail again' : 'E-mail the link'}</Button>
                  {l.status === 'PREPARED' && <Button onClick={() => markSent.mutate(undefined)} disabled={markSent.isPending}>Mark sent (printed)</Button>}
                  {l.secondRequestDue && <Button onClick={() => second.mutate(undefined)} disabled={second.isPending}>
                    {l.email ? 'E-mail the second request' : 'Second request printed and sent'}</Button>}
                </Stack>
                <Typography variant="subtitle2">Record a reply received by e-mail, mail, phone or in person</Typography>
                <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
                  <PickField label="Reply" value={reply.result} onChange={(e) => setReply({ ...reply, result: e.target.value })} sx={{ minWidth: 180 }}>
                    <MenuItem value="AGREED">Agrees</MenuItem><MenuItem value="DISPUTED">Gives another balance</MenuItem>
                  </PickField>
                  {reply.result === 'DISPUTED' && <TextField label="Balance per supplier" value={reply.balance} onChange={(e) => setReply({ ...reply, balance: e.target.value })} />}
                  <PickField label="Received by" value={reply.channel} onChange={(e) => setReply({ ...reply, channel: e.target.value })} sx={{ minWidth: 170 }}>
                    {['EMAIL', 'MAIL', 'PHONE', 'IN_PERSON'].map((c) => <MenuItem key={c} value={c}>{CHANNELS[c]}</MenuItem>)}
                  </PickField>
                  <TextField type="date" label="Received on" value={reply.repliedOn} onChange={(e) => setReply({ ...reply, repliedOn: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
                  <TextField label="Replied by (name, position)" value={reply.repliedBy} onChange={(e) => setReply({ ...reply, repliedBy: e.target.value })} />
                  <TextField label="Supplier's reference" value={reply.reference} onChange={(e) => setReply({ ...reply, reference: e.target.value })} />
                </Stack>
                {reply.result === 'DISPUTED' && <TextField label="Explanation of the difference" value={reply.explanation} onChange={(e) => setReply({ ...reply, explanation: e.target.value })} multiline minRows={2} />}
                <Stack direction="row" sx={{ gap: 2 }}><Button variant="outlined" onClick={() => record.mutate(undefined)} disabled={record.isPending}>Record reply</Button></Stack>
              </Stack>
            )}
            {manage && (l.registerStatus === 'DISPUTED' || openLetter) && (
              <TextField sx={{ mt: 2 }} label={l.registerStatus === 'DISPUTED' ? 'How the difference was resolved' : 'Reason for withdrawing the letter'} value={note}
                onChange={(e) => setNote(e.target.value)} fullWidth multiline minRows={2} />
            )}
          </>
        )}
      </DialogContent>
      <DialogActions>
        {l && <PrintButton type="SUPPLIER_CONFIRMATION" docRef={l.id} label="Print letter" title={`Confirmation letter ${l.letterNo}`} />}
        {manage && l?.registerStatus === 'DISPUTED' && <Button disabled={!note.trim() || resolve.isPending} onClick={() => resolve.mutate(undefined)}>Mark resolved</Button>}
        {manage && openLetter && <Button color="error" disabled={!note.trim() || cancel.isPending} onClick={() => cancel.mutate(undefined)}>Withdraw</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
    </Dialog>
  )
}
