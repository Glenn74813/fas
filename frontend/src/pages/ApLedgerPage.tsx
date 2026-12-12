import { Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Tab, Table, TableBody, TableCell, TableFooter, TableHead, TableRow, Tabs, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { Ref } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, today, useAction } from '../app/components'
import { manilaTime } from '../app/DocumentHistory'
import { PickField } from '../app/PickField'
import { PrintButton } from '../app/PrintDocument'
import { CoverageNote, useReportBy } from '../app/ReportBy'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

export interface LedgerLine {
  postingDate: string; journalNo: string; journalPath: string; source: string; sourceRef: string | null; sourcePath: string
  supplierCode: string | null; supplierName: string | null; accountCode: string; accountName: string | null; fundCode: string; office: string
  debit: number; credit: number; tagged: boolean
}
export interface LedgerDay { date: string; debit: number; credit: number; apLedger: number; generalLedger: number; difference: number; untaggedLines: number; agrees: boolean }
export interface ApLedger {
  from: string; to: string; fund: string | null; coverage: string; lines: LedgerLine[]; days: LedgerDay[]; debit: number; credit: number
  apLedger: number; generalLedger: number; difference: number; untaggedLines: number; agrees: boolean; truncated: boolean
  controls: ControlRow[]; controlsAgree: boolean
}
/** Per payables account: the open vouchers and invoices (the payables records) against the general ledger control balance. */
export interface ControlRow { accountCode: string; accountName: string | null; subsidiary: number; control: number; difference: number }
export interface ProofItem { kind: string; kindName: string; document: string | null; path: string | null; journalNo: string | null; accountCode: string | null; amount: number | null; detail: string }
export interface ProofDay {
  id: string; date: string; documents: number; journals: number; missingJournals: number; amountDifferences: number; untaggedLines: number
  glDebit: number; glCredit: number; apLedger: number; generalLedger: number; difference: number; agrees: boolean; reviewRequired: boolean; runs: number
  runAt: string; runBy: string; reviewedBy: string | null; reviewedAt: string | null; reviewNote: string | null; rowVersion: number; status: string; items: ProofItem[]
  controls: ControlRow[]
}
interface GlSummary {
  from: string; to: string; fund: string | null; source: string; sourceLabel: string; coverage: string
  accounts: { accountCode: string; accountName: string | null; debit: number; credit: number; net: number }[]
  days: { date: string; journals: number; debit: number; credit: number }[]
  sources: { sourceType: string; sourceName: string; journals: number; debit: number; credit: number }[]
  journals: { journalNo: string; postingDate: string; sourceName: string; sourceRef: string | null; description: string; debit: number; credit: number; path: string }[]
  journalCount: number; debit: number; credit: number; balanced: boolean; truncated: boolean
}

const TABS = [
  { id: 'ledger', label: 'AP ledger by day' },
  { id: 'proof', label: 'Daily posting proof' },
  { id: 'summary', label: 'Summary of GL postings' },
]

/** The status of a day's proof, in words. */
export const PROOF_STATUS: Record<string, { label: string; color: 'success' | 'warning' | 'error' | 'default' | 'info' }> = {
  REVIEWED: { label: 'Agrees, reviewed', color: 'success' },
  REVIEWED_WITH_DIFFERENCE: { label: 'Difference, reviewed', color: 'info' },
  NOTHING_POSTED: { label: 'Nothing posted', color: 'default' },
  AGREES_NOT_REVIEWED: { label: 'Agrees, to review', color: 'warning' },
  DIFFERENCE: { label: 'Difference, to review', color: 'error' },
}

const monthStart = () => `${today().slice(0, 8)}01`

function FundPick({ value, onChange }: { value: string; onChange: (v: string) => void }) {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  return (
    <PickField label="Fund" value={value} onChange={(e) => onChange(e.target.value)} sx={{ minWidth: 160 }}>
      <MenuItem value="">All funds</MenuItem>
      {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
    </PickField>
  )
}

/** A/P entries to the general ledger (TOR 14.1, 14.2): the AP ledger by day, the daily posting proof and the summary of GL postings. */
export function ApLedgerPage() {
  const [params, setParams] = useSearchParams()
  const tab = TABS.some((t) => t.id === params.get('tab')) ? params.get('tab')! : 'ledger'
  return (
    <>
      <PageHeader title="AP ledger and GL postings"
        subtitle="Vouchers, matched invoices, expense schedules, checks and cash payments post to the general ledger when they are approved or issued. Here each day's postings to the payables accounts are proved against the general ledger and reviewed by an accountant." />
      <Tabs value={tab} onChange={(_, v) => setParams({ tab: v })} sx={{ mb: 2 }} variant="scrollable" allowScrollButtonsMobile>
        {TABS.map((t) => <Tab key={t.id} value={t.id} label={t.label} />)}
      </Tabs>
      {tab === 'ledger' && <LedgerTab />}
      {tab === 'proof' && <ProofTab initialDate={params.get('date')} />}
      {tab === 'summary' && <SummaryTab />}
    </>
  )
}

function LedgerTab() {
  const [from, setFrom] = useState(today())
  const [to, setTo] = useState(today())
  const [fund, setFund] = useState('')
  const by = useReportBy(to)
  const query = new URLSearchParams({ from, to, ...(fund ? { fund } : {}), ...by.params }).toString()
  const ledger = useQuery({ queryKey: ['ap-ledger', query], enabled: !!from && !!to, queryFn: () => api<ApLedger>(`/api/v1/ap/ledger?${query}`) })
  const l = ledger.data
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <FundPick value={fund} onChange={setFund} />
        {by.field}
        <Button variant="outlined" href={`/api/v1/ap/ledger.csv?${query}`}>Export CSV</Button>
      </Stack>
      <ErrorAlert error={ledger.error} />
      {l && (
        <>
          <CoverageNote coverage={l.coverage} />
          <Alert severity={l.agrees ? 'success' : 'warning'} sx={{ mb: 2 }}>
            {l.agrees ? 'The AP ledger agrees with the general ledger: every posting to the payables accounts names its supplier.'
              : `${l.untaggedLines} posting${l.untaggedLines === 1 ? '' : 's'} to the payables accounts name${l.untaggedLines === 1 ? 's' : ''} no supplier: the general ledger differs from the AP ledger by ${peso(l.difference)}.`}
          </Alert>
          <Typography variant="subtitle1" sx={{ mb: 1 }}>Payables records against the control accounts, end of {formatDate(l.to)}</Typography>
          <ControlTable rows={l.controls} />
          {l.truncated && <Alert severity="info" sx={{ mb: 2 }}>Only the first 5,000 lines are listed; the day totals cover every line. Choose fewer days.</Alert>}
          <Typography variant="subtitle1" sx={{ mb: 1 }}>Day totals</Typography>
          <Table size="small" aria-label="AP ledger day totals" sx={{ mb: 3 }}>
            <TableHead>
              <TableRow>
                <TableCell>Day</TableCell><TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell>
                <TableCell align="right">AP ledger (net credit)</TableCell><TableCell align="right">General ledger (net credit)</TableCell>
                <TableCell align="right">Difference</TableCell><TableCell align="right">Lines naming no supplier</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {l.days.map((d) => (
                <TableRow key={d.date}>
                  <TableCell>{formatDate(d.date)}</TableCell><TableCell align="right">{peso(d.debit)}</TableCell><TableCell align="right">{peso(d.credit)}</TableCell>
                  <TableCell align="right">{peso(d.apLedger)}</TableCell><TableCell align="right">{peso(d.generalLedger)}</TableCell>
                  <TableCell align="right">{d.agrees ? peso(d.difference) : <Chip size="small" color="warning" label={peso(d.difference)} />}</TableCell>
                  <TableCell align="right">{d.untaggedLines}</TableCell>
                </TableRow>
              ))}
              {l.days.length === 0 && <TableRow><TableCell colSpan={7}>Nothing was posted to the payables accounts on these days.</TableCell></TableRow>}
            </TableBody>
            <TableFooter>
              <TableRow>
                <TableCell>Total</TableCell><TableCell align="right">{peso(l.debit)}</TableCell><TableCell align="right">{peso(l.credit)}</TableCell>
                <TableCell align="right">{peso(l.apLedger)}</TableCell><TableCell align="right">{peso(l.generalLedger)}</TableCell>
                <TableCell align="right">{peso(l.difference)}</TableCell><TableCell align="right">{l.untaggedLines}</TableCell>
              </TableRow>
            </TableFooter>
          </Table>
          <Typography variant="subtitle1" sx={{ mb: 1 }}>Postings</Typography>
          <Table size="small" aria-label="AP ledger postings">
            <TableHead>
              <TableRow>
                <TableCell>Date</TableCell><TableCell>Journal</TableCell><TableCell>Source document</TableCell><TableCell>Supplier</TableCell>
                <TableCell>Account</TableCell><TableCell>Fund</TableCell><TableCell>Office</TableCell><TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {l.lines.map((x, i) => (
                <TableRow key={i} sx={x.tagged ? undefined : { bgcolor: 'warning.light' }}>
                  <TableCell>{formatDate(x.postingDate)}</TableCell>
                  <TableCell><Link to={x.journalPath}>{x.journalNo}</Link></TableCell>
                  <TableCell><Link to={x.sourcePath}>{x.source}{x.sourceRef ? ` ${x.sourceRef}` : ''}</Link></TableCell>
                  <TableCell>{x.tagged ? x.supplierName : <Chip size="small" color="warning" label="Names no supplier" />}</TableCell>
                  <TableCell>{x.accountCode} {x.accountName}</TableCell>
                  <TableCell>{x.fundCode}</TableCell>
                  <TableCell>{x.office}</TableCell>
                  <TableCell align="right">{x.debit ? peso(x.debit) : ''}</TableCell>
                  <TableCell align="right">{x.credit ? peso(x.credit) : ''}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}

function ProofTab({ initialDate }: { initialDate: string | null }) {
  const { can } = useSession()
  const [from, setFrom] = useState(monthStart())
  const [to, setTo] = useState(today())
  const [open, setOpen] = useState<string | null>(initialDate)
  const [runDate, setRunDate] = useState(today())
  const list = useQuery({ queryKey: ['ap-proofs', from, to], queryFn: () => api<ProofDay[]>(`/api/v1/ap/daily-postings?from=${from}&to=${to}`) })
  const run = useAction((date: string) => api<ProofDay>(`/api/v1/ap/daily-postings/${date}/run`, { method: 'POST' }), [['ap-proofs'], ['ap-proof']])
  const canRun = can('ap:ledger:review') || can('ap:dv:create')
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        {canRun && <>
          <TextField type="date" label="Day to run" value={runDate} onChange={(e) => setRunDate(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <Button variant="contained" disabled={run.isPending || !runDate} onClick={() => run.mutate(runDate, { onSuccess: (d) => setOpen(d.date) })}>Run now</Button>
        </>}
      </Stack>
      <ErrorAlert error={list.error ?? run.error} />
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
        The nightly job proves each day just ended. A day with postings is reviewed by an accountant other than the person who ran it.
      </Typography>
      <Table size="small" aria-label="Daily posting proofs">
        <TableHead>
          <TableRow>
            <TableCell>Day</TableCell><TableCell align="right">Documents</TableCell><TableCell align="right">Journals</TableCell>
            <TableCell align="right">Without journal</TableCell><TableCell align="right">AP ledger</TableCell><TableCell align="right">General ledger</TableCell>
            <TableCell align="right">Difference</TableCell><TableCell>Status</TableCell><TableCell>Run by</TableCell><TableCell>Reviewed by</TableCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {(list.data ?? []).map((d) => (
            <TableRow key={d.date} hover onClick={() => setOpen(d.date)} sx={{ cursor: 'pointer' }}>
              <TableCell>{formatDate(d.date)}</TableCell><TableCell align="right">{d.documents}</TableCell><TableCell align="right">{d.journals}</TableCell>
              <TableCell align="right">{d.missingJournals}</TableCell><TableCell align="right">{peso(d.apLedger)}</TableCell>
              <TableCell align="right">{peso(d.generalLedger)}</TableCell><TableCell align="right">{peso(d.difference)}</TableCell>
              <TableCell><Chip size="small" color={PROOF_STATUS[d.status]?.color ?? 'default'} label={PROOF_STATUS[d.status]?.label ?? d.status} /></TableCell>
              <TableCell>{d.runBy}</TableCell><TableCell>{d.reviewedBy ?? ''}</TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={10}>No day has been proved in this range yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {open && <ProofDialog date={open} onClose={() => setOpen(null)} />}
    </>
  )
}

function ProofDialog({ date, onClose }: { date: string; onClose: () => void }) {
  const { can } = useSession()
  const [note, setNote] = useState('')
  const day = useQuery({ queryKey: ['ap-proof', date], queryFn: () => api<ProofDay>(`/api/v1/ap/daily-postings/${date}`) })
  const review = useAction(() => api<ProofDay>(`/api/v1/ap/daily-postings/${date}/review`, { method: 'POST', body: { note, rowVersion: day.data?.rowVersion } }),
    [['ap-proofs'], ['ap-proof', date]])
  const d = day.data
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Posting proof of {formatDate(date)}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={day.error ?? review.error} />
        {d && (
          <>
            <Alert severity={d.agrees ? 'success' : 'warning'} sx={{ mb: 2 }}>
              {d.agrees ? 'Every payables document finalised that day has its posted journal, and the AP ledger agrees with the general ledger.'
                : `${d.missingJournals} document(s) without a posted journal, ${d.amountDifferences} amount difference(s), ${d.untaggedLines} line(s) naming no supplier; difference ${peso(d.difference)}.`}
            </Alert>
            <Table size="small" aria-label="Proof figures" sx={{ mb: 2 }}>
              <TableBody>
                <TableRow><TableCell>Documents finalised</TableCell><TableCell align="right">{d.documents}</TableCell><TableCell>Their posted journals</TableCell><TableCell align="right">{d.journals}</TableCell></TableRow>
                <TableRow><TableCell>Debits to payables accounts</TableCell><TableCell align="right">{peso(d.glDebit)}</TableCell><TableCell>Credits</TableCell><TableCell align="right">{peso(d.glCredit)}</TableCell></TableRow>
                <TableRow><TableCell>AP ledger (naming a supplier)</TableCell><TableCell align="right">{peso(d.apLedger)}</TableCell><TableCell>General ledger</TableCell><TableCell align="right">{peso(d.generalLedger)}</TableCell></TableRow>
                <TableRow><TableCell>Run</TableCell><TableCell colSpan={3}>{d.runBy}, {manilaTime(d.runAt)} ({d.runs} run{d.runs === 1 ? '' : 's'})</TableCell></TableRow>
                {d.reviewedBy && <TableRow><TableCell>Reviewed</TableCell><TableCell colSpan={3}>{d.reviewedBy}, {manilaTime(d.reviewedAt ?? '')}{d.reviewNote ? ` · ${d.reviewNote}` : ''}</TableCell></TableRow>}
              </TableBody>
            </Table>
            <Typography variant="subtitle2" sx={{ mb: 1 }}>Payables records against the control accounts at the end of the day (as they stand now)</Typography>
            <ControlTable rows={d.controls} />
            {d.items.length > 0 && (
              <Table size="small" aria-label="Exceptions found">
                <TableHead><TableRow><TableCell>Found</TableCell><TableCell>Document</TableCell><TableCell>Journal</TableCell><TableCell>Account</TableCell><TableCell align="right">Amount</TableCell><TableCell>Details</TableCell></TableRow></TableHead>
                <TableBody>
                  {d.items.map((i, k) => (
                    <TableRow key={k}>
                      <TableCell><Chip size="small" color="warning" label={i.kindName} /></TableCell>
                      <TableCell>{i.path ? <Link to={i.path}>{i.document}</Link> : i.document}</TableCell>
                      <TableCell>{i.journalNo ?? ''}</TableCell><TableCell>{i.accountCode ?? ''}</TableCell>
                      <TableCell align="right">{i.amount != null ? peso(i.amount) : ''}</TableCell><TableCell>{i.detail}</TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            )}
            {!d.reviewedBy && can('ap:ledger:review') && (
              <Box sx={{ mt: 2 }}>
                <TextField label={d.agrees ? 'Review note (optional)' : 'What was found and what is being done'} value={note} onChange={(e) => setNote(e.target.value)}
                  fullWidth multiline minRows={2} required={!d.agrees} />
              </Box>
            )}
          </>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        {d && !d.reviewedBy && can('ap:ledger:review') && (
          <Button variant="contained" disabled={review.isPending || (!d.agrees && !note.trim())} onClick={() => review.mutate(undefined)}>Mark reviewed</Button>
        )}
      </DialogActions>
    </Dialog>
  )
}

function ControlTable({ rows }: { rows: ControlRow[] }) {
  return (
    <Table size="small" aria-label="Payables records against the control accounts" sx={{ mb: 3 }}>
      <TableHead>
        <TableRow>
          <TableCell>Account</TableCell><TableCell align="right">Open vouchers and invoices</TableCell>
          <TableCell align="right">General ledger balance</TableCell><TableCell align="right">Difference</TableCell>
        </TableRow>
      </TableHead>
      <TableBody>
        {rows.map((c) => (
          <TableRow key={c.accountCode}>
            <TableCell>{c.accountCode} {c.accountName}</TableCell><TableCell align="right">{peso(c.subsidiary)}</TableCell>
            <TableCell align="right">{peso(c.control)}</TableCell>
            <TableCell align="right">{c.difference === 0 ? peso(0) : <Chip size="small" color="warning" label={peso(c.difference)} />}</TableCell>
          </TableRow>
        ))}
        {rows.length === 0 && <TableRow><TableCell colSpan={4}>No balance on the payables accounts.</TableCell></TableRow>}
      </TableBody>
    </Table>
  )
}

function SummaryTab() {
  const { can } = useSession()
  const [from, setFrom] = useState(monthStart())
  const [to, setTo] = useState(today())
  const [fund, setFund] = useState('')
  const [source, setSource] = useState('PAYABLES')
  const by = useReportBy(to)
  const query = new URLSearchParams({ from, to, source, ...(fund ? { fund } : {}), ...by.params }).toString()
  const s = useQuery({ queryKey: ['gl-postings', query], enabled: !!from && !!to, queryFn: () => api<GlSummary>(`/api/v1/ap/gl-postings?${query}`) })
  const printParams: Record<string, string> = { source, ...(fund ? { fund } : {}), ...by.params }
  const d = s.data
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <TextField type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <FundPick value={fund} onChange={setFund} />
        <PickField label="Source" value={source} onChange={(e) => setSource(e.target.value)} sx={{ minWidth: 220 }}>
          <MenuItem value="PAYABLES">Payables documents</MenuItem>
          {can('acct:journal:read') && <MenuItem value="ALL">Every module</MenuItem>}
        </PickField>
        {by.field}
        <PrintButton type="GL_POSTINGS_SUMMARY" docRef={`${from}:${to}`} params={printParams} label="Print" title="Summary of GL postings" />
        <Button variant="outlined" href={`/api/v1/ap/gl-postings.csv?${query}`}>Export CSV</Button>
      </Stack>
      <ErrorAlert error={s.error} />
      {d && (
        <>
          <CoverageNote coverage={d.coverage} />
          <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>{d.sourceLabel}: {d.journalCount} journal{d.journalCount === 1 ? '' : 's'}, debits {peso(d.debit)}, credits {peso(d.credit)}.</Typography>
          <Typography variant="subtitle1" sx={{ mb: 1 }}>By account</Typography>
          <Table size="small" aria-label="GL postings by account" sx={{ mb: 3 }}>
            <TableHead><TableRow><TableCell>Account</TableCell><TableCell>Title</TableCell><TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell><TableCell align="right">Net</TableCell></TableRow></TableHead>
            <TableBody>
              {d.accounts.map((a) => (
                <TableRow key={a.accountCode}><TableCell>{a.accountCode}</TableCell><TableCell>{a.accountName}</TableCell><TableCell align="right">{peso(a.debit)}</TableCell><TableCell align="right">{peso(a.credit)}</TableCell><TableCell align="right">{peso(a.net)}</TableCell></TableRow>
              ))}
            </TableBody>
            <TableFooter><TableRow><TableCell colSpan={2}>Total</TableCell><TableCell align="right">{peso(d.debit)}</TableCell><TableCell align="right">{peso(d.credit)}</TableCell><TableCell align="right">{peso(d.debit - d.credit)}</TableCell></TableRow></TableFooter>
          </Table>
          <Stack direction={{ xs: 'column', md: 'row' }} sx={{ gap: 3, mb: 3 }}>
            <Box sx={{ flex: 1 }}>
              <Typography variant="subtitle1" sx={{ mb: 1 }}>By day</Typography>
              <Table size="small" aria-label="GL postings by day">
                <TableHead><TableRow><TableCell>Day</TableCell><TableCell align="right">Journals</TableCell><TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell></TableRow></TableHead>
                <TableBody>{d.days.map((x) => <TableRow key={x.date}><TableCell>{formatDate(x.date)}</TableCell><TableCell align="right">{x.journals}</TableCell><TableCell align="right">{peso(x.debit)}</TableCell><TableCell align="right">{peso(x.credit)}</TableCell></TableRow>)}</TableBody>
              </Table>
            </Box>
            <Box sx={{ flex: 1 }}>
              <Typography variant="subtitle1" sx={{ mb: 1 }}>By source document</Typography>
              <Table size="small" aria-label="GL postings by source document">
                <TableHead><TableRow><TableCell>Source</TableCell><TableCell align="right">Journals</TableCell><TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell></TableRow></TableHead>
                <TableBody>{d.sources.map((x) => <TableRow key={x.sourceType}><TableCell>{x.sourceName}</TableCell><TableCell align="right">{x.journals}</TableCell><TableCell align="right">{peso(x.debit)}</TableCell><TableCell align="right">{peso(x.credit)}</TableCell></TableRow>)}</TableBody>
              </Table>
            </Box>
          </Stack>
          <Typography variant="subtitle1" sx={{ mb: 1 }}>Journals</Typography>
          {d.truncated && <Alert severity="info" sx={{ mb: 1 }}>Only the first 5,000 journals are listed; the totals cover them all.</Alert>}
          <Table size="small" aria-label="Journals">
            <TableHead><TableRow><TableCell>Journal</TableCell><TableCell>Date</TableCell><TableCell>Source</TableCell><TableCell>Description</TableCell><TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell></TableRow></TableHead>
            <TableBody>
              {d.journals.map((j) => (
                <TableRow key={j.path}>
                  <TableCell><Link to={j.path}>{j.journalNo}</Link></TableCell><TableCell>{formatDate(j.postingDate)}</TableCell>
                  <TableCell>{j.sourceName}{j.sourceRef ? ` ${j.sourceRef}` : ''}</TableCell><TableCell>{j.description}</TableCell>
                  <TableCell align="right">{peso(j.debit)}</TableCell><TableCell align="right">{peso(j.credit)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}
