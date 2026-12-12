import {
  Alert,
  Box,
  Breadcrumbs,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Link as MuiLink,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableFooter,
  TableHead,
  TableRow,
  Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useRef, useState } from 'react'
import { Link } from 'react-router'
import { api } from '../api/client'
import { ErrorAlert, formatDate, formatDateTime, readableCode } from './components'
import { formatAmount } from '../pages/TasksPage'
import { ExportMenu } from './ExportMenu'
import { useFundNames } from './names'

// Management tools (TOR 7.1, 7.2, 7.7; increment 82): from a statement line to the accounts that make it up (or the
// lines a total adds), from an account to its general ledger with the report's filters kept, and from a journal to the
// source document it was posted from.

export interface LineComponents {
  code: string
  name: string
  lineNo: number
  label: string
  kind: 'HEADER' | 'ACCOUNTS' | 'TOTAL'
  basis: string
  basisLabel: string
  amount: number | null
  componentsTotal: number
  mappedAccounts: string[]
  /** On a consolidated statement, a reciprocal account's elimination entry follows it (elimination true). */
  accounts: { accountCode: string; accountName: string; amount: number; ledgerFrom: string; ledgerTo: string; elimination?: boolean }[]
  lines: { lineNo: number; label: string; kind: string; amount: number; subtracted: boolean }[]
  from: string
  to: string
  fundCode: string | null
  coverage: string
}

/** The report a drilldown starts from: by period (year to date) or by dates, with its fund and offices. */
export interface DrillContext {
  code: string
  year?: number
  period?: number
  from?: string
  to?: string
  fund?: string
  orgUnitId?: string
  /** The Report by parameters (dimensionUnitId, dimensionAsOf), kept on the way down. */
  params?: Record<string, string>
  /** A consolidated statement: the reciprocal accounts are offset, and their elimination entries are among the parts. */
  eliminate?: boolean
}

const peso = (n: number) => formatAmount(n, 'PHP')

/** This year's amount against the year before: the change in pesos and per cent of the earlier amount (none when it is nil). */
export function changeAgainst(current: number | null | undefined, prior: number | null | undefined): { amount: number; percent: number | null } | null {
  if (current === null || current === undefined) return null
  const before = prior ?? 0
  const amount = Math.round((current - before) * 100) / 100
  return { amount, percent: before === 0 ? null : Math.round((amount / Math.abs(before)) * 10000) / 100 }
}

/** The query string of a drilldown, the report's filters included. */
export function drillQuery(c: DrillContext, lineNo: number): string {
  const q = new URLSearchParams({ code: c.code, lineNo: String(lineNo) })
  if (c.year !== undefined && c.period !== undefined) { q.set('year', String(c.year)); q.set('period', String(c.period)) }
  if (c.from) q.set('from', c.from)
  if (c.to) q.set('to', c.to)
  if (c.fund) q.set('fund', c.fund)
  if (c.orgUnitId) q.set('orgUnitId', c.orgUnitId)
  if (c.eliminate) q.set('eliminate', 'true')
  for (const [k, v] of Object.entries(c.params ?? {})) if (v) q.set(k, v)
  return q.toString()
}

/** The general ledger of an account over the drilldown's dates, with the fund, office and Report by kept. */
export function ledgerLink(account: string, from: string, to: string, c: { fund?: string | null; orgUnitId?: string; params?: Record<string, string> }): string {
  const q = new URLSearchParams({ tab: 'gl', account, from, to })
  if (c.fund) q.set('fund', c.fund)
  if (c.orgUnitId) q.set('orgUnitId', c.orgUnitId)
  for (const [k, v] of Object.entries(c.params ?? {})) if (v) q.set(k, v)
  return `/ledgers?${q.toString()}`
}

/** An amount on a report that opens its components when clicked. */
export function DrillAmount({ value, label, onOpen, bold }: { value: number; label: string; onOpen: () => void; bold?: boolean }) {
  return (
    <MuiLink component="button" type="button" underline="hover" onClick={onOpen} aria-label={`Show what makes up ${label}`}
      sx={{ font: 'inherit', fontWeight: bold ? 700 : 'inherit', color: 'inherit', textAlign: 'right', '@media print': { textDecoration: 'none' } }}>
      {peso(value)}
    </MuiLink>
  )
}

/** The components of a statement line; a total's lines can be opened in turn (and returned from with the trail above). */
export function LineComponentsDialog({ context, lineNo, onClose }: { context: DrillContext; lineNo: number; onClose: () => void }) {
  const [trail, setTrail] = useState<{ lineNo: number; label: string }[]>([])
  const current = trail.length > 0 ? trail[trail.length - 1]!.lineNo : lineNo
  const q = drillQuery(context, current)
  const data = useQuery({ queryKey: ['drill-line', q], queryFn: () => api<LineComponents>(`/api/v1/reports/drilldown/statement-line?${q}`) })
  const fundName = useFundNames()
  const content = useRef<HTMLDivElement>(null)
  const d = data.data
  return (
    <Dialog open onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>{d ? d.label : 'Statement line'}</DialogTitle>
      <DialogContent ref={content}>
        {trail.length > 0 && (
          <Breadcrumbs sx={{ mb: 1 }} aria-label="Lines opened">
            <MuiLink component="button" type="button" onClick={() => setTrail([])}>Line {lineNo}</MuiLink>
            {trail.map((t, i) => i < trail.length - 1
              ? <MuiLink key={t.lineNo} component="button" type="button" onClick={() => setTrail(trail.slice(0, i + 1))}>{t.label}</MuiLink>
              : <Typography key={t.lineNo} color="text.primary">{t.label}</Typography>)}
          </Breadcrumbs>
        )}
        <ErrorAlert error={data.error} />
        {d && (
          <>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
              {d.name} · {formatDate(d.from)} to {formatDate(d.to)} · {d.fundCode ? fundName(d.fundCode) : 'All funds'}
              {d.coverage ? ` · ${d.coverage}` : ''}
            </Typography>
            <Stack direction="row" sx={{ gap: 1, mb: 1, flexWrap: 'wrap', alignItems: 'center' }}>
              <Chip size="small" label={d.basisLabel} />
              {d.kind === 'ACCOUNTS' && d.mappedAccounts.length > 0 && <Chip size="small" variant="outlined" label={`Takes ${d.mappedAccounts.join(', ')} and the accounts below`} />}
              <Box sx={{ flexGrow: 1 }} />
              <ExportMenu size="small" title={`${d.name}: ${d.label}`} subtitle={`${d.from} to ${d.to}`} scope={() => content.current} />
            </Stack>
            {d.kind === 'ACCOUNTS' && (
              <Table size="small" aria-label="Accounts in the line">
                <TableHead><TableRow><TableCell>Account code</TableCell><TableCell>Account</TableCell><TableCell align="right">Amount</TableCell><TableCell /></TableRow></TableHead>
                <TableBody>
                  {d.accounts.map((a) => (
                    <TableRow key={`${a.accountCode}${a.elimination ? ':elimination' : ''}`}>
                      <TableCell sx={{ fontFamily: 'monospace' }}>{a.accountCode}</TableCell>
                      <TableCell>{a.accountName}{a.elimination ? <Chip size="small" variant="outlined" label="Consolidation" sx={{ ml: 1 }} /> : null}</TableCell>
                      <TableCell align="right">{peso(a.amount)}</TableCell>
                      <TableCell>{a.elimination ? null : <Button size="small" component={Link} to={ledgerLink(a.accountCode, a.ledgerFrom, a.ledgerTo, { fund: d.fundCode, orgUnitId: context.orgUnitId, params: context.params })}
                        onClick={onClose}>General ledger</Button>}</TableCell>
                    </TableRow>
                  ))}
                  {d.accounts.length === 0 && <TableRow><TableCell colSpan={4}>No account in this line has an amount.</TableCell></TableRow>}
                </TableBody>
                <TableFooter><TableRow><TableCell colSpan={2}>Total of the line</TableCell><TableCell align="right">{peso(d.componentsTotal)}</TableCell><TableCell /></TableRow></TableFooter>
              </Table>
            )}
            {d.kind === 'TOTAL' && (
              <Table size="small" aria-label="Lines in the total">
                <TableHead><TableRow><TableCell>Line</TableCell><TableCell align="right">Amount</TableCell><TableCell>Added or taken away</TableCell></TableRow></TableHead>
                <TableBody>
                  {d.lines.map((l) => (
                    <TableRow key={l.lineNo}>
                      <TableCell>
                        <MuiLink component="button" type="button" onClick={() => setTrail([...trail, { lineNo: l.lineNo, label: l.label }])}>{l.label}</MuiLink>
                      </TableCell>
                      <TableCell align="right">{peso(l.amount)}</TableCell>
                      <TableCell>{l.subtracted ? 'Taken away' : 'Added'}</TableCell>
                    </TableRow>
                  ))}
                </TableBody>
                <TableFooter><TableRow><TableCell>Total</TableCell><TableCell align="right">{peso(d.componentsTotal)}</TableCell><TableCell /></TableRow></TableFooter>
              </Table>
            )}
            {d.amount !== null && Math.abs(d.amount - d.componentsTotal) > 0.004 && (
              <Alert severity="warning" sx={{ mt: 1 }}>The parts add up to {peso(d.componentsTotal)}, not the line's {peso(d.amount)}.</Alert>
            )}
          </>
        )}
      </DialogContent>
      <DialogActions>
        {trail.length > 0 && <Button onClick={() => setTrail(trail.slice(0, -1))}>Back</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
    </Dialog>
  )
}

export interface SourceDocumentView {
  sourceType: string | null
  sourceRef: string | null
  module: string | null
  document: { title: string; number: string | null; date: string | null; party: string | null; amount: number | null; status: string | null; particulars: string | null; fundCode: string | null; path: string } | null
  journals: { id: string; journalNo: string | null; postingDate: string; status: string; amount: number; event: string | null; description: string }[]
  importBatch: { id: string; fileName: string; type: string; status: string; uploadedBy: string | null; uploadedAt: string; rows: number | null } | null
}

/**
 * The source documents of a journal (TOR 7.2): what the document is, its party, amount and status, a button that
 * opens it on its own screen, every journal posted from it, and the upload batch an imported journal came in.
 */
export function JournalSourceDocuments({ journalId, onOpenJournal }: { journalId: string; onOpenJournal?: (id: string) => void }) {
  const [open, setOpen] = useState(false)
  const sources = useQuery({ queryKey: ['journal-sources', journalId], enabled: open,
    queryFn: () => api<SourceDocumentView[]>(`/api/v1/reports/drilldown/journal-sources?journalId=${journalId}`) })
  const fundName = useFundNames()
  return (
    <Box sx={{ mt: 2, displayPrint: 'none' }}>
      <Button size="small" onClick={() => setOpen(!open)}>{open ? 'Hide source document' : 'Source document'}</Button>
      {open && <ErrorAlert error={sources.error} />}
      {open && sources.data && sources.data.length === 0 && <Typography variant="body2" color="text.secondary">This journal was entered directly; it has no source document.</Typography>}
      {open && (sources.data ?? []).map((s, i) => (
        <Box key={i} sx={{ mt: 1, p: 1.5, border: 1, borderColor: 'divider', borderRadius: 1 }} aria-label="Source document">
          <Stack direction="row" sx={{ gap: 1, alignItems: 'center', flexWrap: 'wrap' }}>
            <Typography sx={{ fontWeight: 600 }}>
              {s.document ? `${s.document.title} ${s.document.number ?? ''}` : s.sourceType ? `${readableCode(s.sourceType)} ${s.sourceRef ?? ''}` : `Reference ${s.sourceRef ?? ''}`}
            </Typography>
            {s.document?.status && <Chip size="small" label={readableCode(s.document.status)} />}
            <Box sx={{ flexGrow: 1 }} />
            {s.document && <Button size="small" variant="outlined" component={Link} to={s.document.path}>Open the document</Button>}
          </Stack>
          {s.document && (
            <Typography variant="body2" color="text.secondary">
              {[s.document.date && formatDate(s.document.date), s.document.party, s.document.amount !== null && peso(s.document.amount),
                s.document.fundCode && fundName(s.document.fundCode), s.document.particulars].filter(Boolean).join(' · ')}
            </Typography>
          )}
          {!s.document && s.sourceType && <Typography variant="body2" color="text.secondary">The module that holds this document shows it on its own screen; its journals are below.</Typography>}
          {s.importBatch && (
            <Typography variant="body2" sx={{ mt: 0.5 }}>
              Uploaded in batch <Box component="span" sx={{ fontFamily: 'monospace' }}>{s.importBatch.id}</Box> ({s.importBatch.fileName}
              {s.importBatch.uploadedBy ? `, by ${s.importBatch.uploadedBy}` : ''}{s.importBatch.uploadedAt ? `, ${formatDateTime(s.importBatch.uploadedAt + 'Z')}` : ''}
              {s.importBatch.rows !== null ? `, ${s.importBatch.rows} rows` : ''}) · <Link to="/imports">Imports</Link>
            </Typography>
          )}
          {s.journals.length > 0 && (
            <Table size="small" aria-label="Journals posted from the document" sx={{ mt: 1 }}>
              <TableHead><TableRow><TableCell>Journal</TableCell><TableCell>Posting date</TableCell><TableCell>Event</TableCell><TableCell>Status</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
              <TableBody>
                {s.journals.map((j) => (
                  <TableRow key={j.id} selected={j.id === journalId}>
                    <TableCell sx={{ fontFamily: 'monospace' }}>
                      {onOpenJournal && j.id !== journalId ? <MuiLink component="button" type="button" onClick={() => onOpenJournal(j.id)}>{j.journalNo ?? `REF-${j.id.slice(0, 8).toUpperCase()}`}</MuiLink>
                        : <Link to={`/journals?id=${j.id}`}>{j.journalNo ?? `REF-${j.id.slice(0, 8).toUpperCase()}`}</Link>}
                    </TableCell>
                    <TableCell>{formatDate(j.postingDate)}</TableCell>
                    <TableCell>{j.event ? readableCode(j.event) : ''}</TableCell>
                    <TableCell>{readableCode(j.status)}</TableCell>
                    <TableCell align="right">{peso(j.amount)}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          )}
        </Box>
      ))}
    </Box>
  )
}
