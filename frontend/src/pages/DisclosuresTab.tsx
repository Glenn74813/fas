import {
  Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Radio, RadioGroup, Stack, Table, TableBody, TableCell,
  TableHead, TableRow, TextField, Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import { ErrorAlert, useAction } from '../app/components'
import { PickField } from '../app/PickField'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

export interface Disclosure {
  id: string
  yearNo: number
  kind: string
  title: string
  details: string
  party: string | null
  relationship: string | null
  amount: number | null
  balance: number | null
  eventDate: string | null
  adjusting: boolean | null
  journalNo: string | null
  status: string
  preparedBy: string
  approvedBy: string | null
  mine: boolean
}

/** What each kind is, in the words of its standard. */
export const KINDS: { value: string; label: string; standard: string; hint: string }[] = [
  { value: 'PROVISION', label: 'Provision', standard: 'PAS 37',
    hint: 'A liability of uncertain timing or amount that PCSO has recognised, such as a pending case it expects to lose. Book it with a journal and give its number.' },
  { value: 'CONTINGENT_LIABILITY', label: 'Contingent liability', standard: 'PAS 37',
    hint: 'A possible obligation that is not booked because it is not probable or cannot be measured reliably. It is disclosed only.' },
  { value: 'CONTINGENT_ASSET', label: 'Contingent asset', standard: 'PAS 37',
    hint: 'A possible asset, such as a claim PCSO expects to win. It is disclosed only when an inflow is probable, and never booked until it is virtually certain.' },
  { value: 'RELATED_PARTY', label: 'Related party', standard: 'PAS 24',
    hint: 'A party related to PCSO, such as key management personnel, the national government or another government entity, and the transactions with it.' },
  { value: 'SUBSEQUENT_EVENT', label: 'Event after the reporting period', standard: 'PAS 10',
    hint: 'Something that happened after December 31 and before the statements are authorised for issue. Adjusting events are booked in the year; others are disclosed.' },
]

export const kindLabel = (k: string) => KINDS.find((x) => x.value === k)?.label ?? k

/**
 * Provisions, contingencies, related parties and events after the reporting period (PAS 37, 24, 10): recorded for a
 * year, approved by someone else, and printed as schedules a note carries.
 */
export function DisclosuresTab({ years }: { years: number[] }) {
  const { can } = useSession()
  const [year, setYear] = useState(String(new Date().getFullYear()))
  const list = useQuery({ queryKey: ['disclosures', year], queryFn: () => api<Disclosure[]>(`/api/v1/reports/disclosures?year=${year}`) })
  const [editing, setEditing] = useState<Disclosure | 'new' | null>(null)
  const approve = useAction((id: string) => api(`/api/v1/reports/disclosures/${id}/approve`, { method: 'POST' }), [['disclosures']])
  const remove = useAction((id: string) => api(`/api/v1/reports/disclosures/${id}`, { method: 'DELETE' }), [['disclosures']])
  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2, maxWidth: 900 }}>
        What PFRS asks the notes to disclose that the books do not show on their own. Approved items print as schedules: in Financial statements,
        Notes to the statements, attach the schedule to a note.
      </Typography>
      <Stack direction="row" sx={{ gap: 2, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
        <PickField label="Year" value={year} onChange={(e) => setYear(e.target.value)} sx={{ minWidth: 120 }}>
          {[...new Set([...years, Number(year)])].sort().map((y) => <MenuItem key={y} value={String(y)}>{y}</MenuItem>)}
        </PickField>
        {can('rpt:statement:manage') && <Button variant="contained" onClick={() => setEditing('new')}>Record a disclosure</Button>}
      </Stack>
      <ErrorAlert error={list.error ?? approve.error ?? remove.error} />
      <Table size="small" aria-label="Disclosures">
        <TableHead>
          <TableRow><TableCell>Kind</TableCell><TableCell>Item</TableCell><TableCell align="right">Amount</TableCell><TableCell>Status</TableCell><TableCell>Recorded by</TableCell><TableCell /></TableRow>
        </TableHead>
        <TableBody>
          {(list.data ?? []).map((d) => (
            <TableRow key={d.id}>
              <TableCell>{kindLabel(d.kind)}</TableCell>
              <TableCell>
                {d.kind === 'RELATED_PARTY' ? `${d.party} (${d.relationship}): ${d.title}` : d.title}
                {d.kind === 'SUBSEQUENT_EVENT' && <Typography variant="caption" color="text.secondary" component="div">{d.eventDate} · {d.adjusting ? 'adjusting' : 'non-adjusting'}</Typography>}
              </TableCell>
              <TableCell align="right">{d.amount == null ? '' : peso(d.amount)}</TableCell>
              <TableCell><Chip size="small" color={d.status === 'APPROVED' ? 'success' : 'default'} label={d.status === 'APPROVED' ? `Approved by ${d.approvedBy}` : 'Draft'} /></TableCell>
              <TableCell>{d.preparedBy}</TableCell>
              <TableCell align="right">
                {can('rpt:statement:manage') && <Button size="small" onClick={() => setEditing(d)}>Change</Button>}
                {d.status === 'DRAFT' && !d.mine && can('rpt:statement:approve') && <Button size="small" onClick={() => approve.mutate(d.id)}>Approve</Button>}
                {d.status === 'DRAFT' && can('rpt:statement:manage') && <Button size="small" color="error" onClick={() => remove.mutate(d.id)}>Delete</Button>}
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={6}><Typography variant="body2" color="text.secondary">Nothing recorded for {year} yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      {editing && <DisclosureDialog year={Number(year)} item={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
    </>
  )
}

function DisclosureDialog({ year, item, onClose }: { year: number; item: Disclosure | null; onClose: () => void }) {
  const [kind, setKind] = useState(item?.kind ?? 'PROVISION')
  const [title, setTitle] = useState(item?.title ?? '')
  const [details, setDetails] = useState(item?.details ?? '')
  const [party, setParty] = useState(item?.party ?? '')
  const [relationship, setRelationship] = useState(item?.relationship ?? '')
  const [amount, setAmount] = useState(item?.amount == null ? '' : String(item.amount))
  const [balance, setBalance] = useState(item?.balance == null ? '' : String(item.balance))
  const [eventDate, setEventDate] = useState(item?.eventDate ?? '')
  const [adjusting, setAdjusting] = useState(item?.adjusting == null ? '' : String(item.adjusting))
  const [journalNo, setJournalNo] = useState(item?.journalNo ?? '')
  const num = (v: string) => (v.trim() === '' ? null : Number(v.replace(/,/g, '')))
  const save = useAction(() => api(item ? `/api/v1/reports/disclosures/${item.id}` : '/api/v1/reports/disclosures', {
    method: item ? 'PUT' : 'POST',
    body: { yearNo: year, kind, title, details, party, relationship, amount: num(amount), balance: num(balance), eventDate: eventDate || null,
      adjusting: adjusting === '' ? null : adjusting === 'true', journalNo },
  }), [['disclosures']])
  const k = KINDS.find((x) => x.value === kind)!
  const related = kind === 'RELATED_PARTY'
  const event = kind === 'SUBSEQUENT_EVENT'
  const amountLabel = kind === 'PROVISION' ? 'Amount recognised' : related ? 'Transactions in the year' : event ? 'Financial effect (if it can be estimated)'
    : 'Estimated amount (if it can be estimated)'
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{item ? `${kindLabel(item.kind)}, ${year}` : `Record a disclosure for ${year}`}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        {item?.status === 'APPROVED' && <Alert severity="info" sx={{ mb: 1 }}>Changing an approved disclosure makes it a draft again, to be approved anew.</Alert>}
        <Stack sx={{ gap: 2, my: 1 }}>
          <PickField label="What is disclosed" value={kind} onChange={(e) => setKind(e.target.value)} disabled={!!item}>
            {KINDS.map((x) => <MenuItem key={x.value} value={x.value}>{x.label} ({x.standard})</MenuItem>)}
          </PickField>
          <Typography variant="body2" color="text.secondary">{k.hint}</Typography>
          {related && (
            <Stack direction={{ xs: 'column', sm: 'row' }} sx={{ gap: 2 }}>
              <TextField label="Related party" value={party} onChange={(e) => setParty(e.target.value)} fullWidth required />
              <TextField label="Relationship to PCSO" value={relationship} onChange={(e) => setRelationship(e.target.value)} fullWidth required
                placeholder="e.g. key management personnel" />
            </Stack>
          )}
          <TextField label={related ? 'Nature of the transactions' : 'Title'} value={title} onChange={(e) => setTitle(e.target.value)} required />
          <TextField label={kind === 'PROVISION' ? 'Nature, expected timing and uncertainties' : 'Details'} value={details} onChange={(e) => setDetails(e.target.value)}
            multiline minRows={3} required />
          {event && (
            <Stack direction={{ xs: 'column', sm: 'row' }} sx={{ gap: 2, alignItems: { sm: 'center' } }}>
              <TextField type="date" label="Date of the event" value={eventDate} onChange={(e) => setEventDate(e.target.value)} required
                slotProps={{ inputLabel: { shrink: true } }} sx={{ minWidth: 200 }} />
              <RadioGroup row value={adjusting} onChange={(e) => setAdjusting(e.target.value)}>
                <FormControlLabel value="true" control={<Radio />} label="Adjusting (booked in the year)" />
                <FormControlLabel value="false" control={<Radio />} label="Non-adjusting (disclosed only)" />
              </RadioGroup>
            </Stack>
          )}
          <Stack direction={{ xs: 'column', sm: 'row' }} sx={{ gap: 2 }}>
            <TextField label={amountLabel} value={amount} onChange={(e) => setAmount(e.target.value)} required={kind === 'PROVISION'} fullWidth
              slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
            {related && <TextField label="Outstanding at year end" value={balance} onChange={(e) => setBalance(e.target.value)} fullWidth
              slotProps={{ htmlInput: { inputMode: 'decimal' } }} />}
            {(kind === 'PROVISION' || (event && adjusting === 'true')) && (
              <TextField label="Journal that books it" value={journalNo} onChange={(e) => setJournalNo(e.target.value)} fullWidth />
            )}
          </Stack>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button>
      </DialogActions>
    </Dialog>
  )
}
