import {
  Alert,
  Box,
  Button,
  Checkbox,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  ListItemText,
  MenuItem,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableFooter,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'
import { useMutation, useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { api, downloadPost } from '../api/client'
import type { AdHocResult, Ref, SavedAdHocReport } from '../api/types'
import { ACCOUNTS, AccountField } from '../app/AccountField'
import { ErrorAlert, PageHeader, formatDate, today, useAction } from '../app/components'
import { useFundNames } from '../app/names'
import { PickField } from '../app/PickField'
import { MODULE_NAMES, moduleName, peso } from './JournalsPage'
import { COLUMNS, DATASET, EMPTY_CRITERIA, criteriaCount, fromFilters, toDefinition, type InquiryCriteria } from './transactionInquiry'

const TYPES = [['ASSET', 'Assets'], ['LIABILITY', 'Liabilities'], ['EQUITY', 'Equity'], ['INCOME', 'Income'], ['EXPENSE', 'Expenses']] as const

/**
 * Transaction inquiry (TOR 7.6): posted journal lines by batch number, transaction number, account name, code and
 * type, dates, process owner (preparer, approver, office), source, party, description and amount, in any
 * combination; queries can be saved, shared and opened again; results open the journal and export to Excel or CSV.
 */
export function TransactionInquiryPage() {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const fundName = useFundNames()
  const saved = useQuery({ queryKey: ['adhoc-saved'], queryFn: () => api<SavedAdHocReport[]>('/api/v1/reports/adhoc/saved') })
  const [c, setC] = useState<InquiryCriteria>({ ...EMPTY_CRITERIA, accountTypes: [] })
  const [from, setFrom] = useState(`${today().slice(0, 4)}-01-01`)
  const [to, setTo] = useState(today())
  const [other, setOther] = useState<number>(0)
  const [savedId, setSavedId] = useState('')
  const [saving, setSaving] = useState(false)
  const run = useMutation({ mutationFn: () => api<AdHocResult>('/api/v1/reports/adhoc/run', { method: 'POST', body: { definition: toDefinition(c), from, to } }) })
  const exportFile = useMutation({ mutationFn: (format: 'xlsx' | 'csv') => downloadPost(format === 'xlsx' ? '/api/v1/reports/adhoc/export.xlsx' : '/api/v1/reports/adhoc/export',
    { definition: toDefinition(c), from, to }, `transactions.${format}`) })
  const set = (k: keyof InquiryCriteria) => (e: { target: { value: string } }) => setC({ ...c, [k]: e.target.value })
  const mine = (saved.data ?? []).filter((s) => s.dataset === DATASET)
  const open = (id: string) => {
    setSavedId(id)
    const s = mine.find((x) => x.id === id)
    if (!s) return
    const back = fromFilters(s.definition.filters)
    setC(back.criteria)
    setOther(back.other.length)
  }
  const r = run.data
  const idAt = COLUMNS.indexOf('journalId')
  const shown = r ? r.columns.map((h, i) => ({ h, i })).filter((x) => x.i !== idAt) : []
  const cell = (v: string | number | null, kind: string, field: string) => {
    if (v === null) return ''
    if (kind === 'AMOUNT') return peso(Number(v))
    if (kind === 'DATE') return formatDate(String(v))
    if (field === 'fund') return fundName(String(v))
    if (field === 'sourceModule') return moduleName(String(v))
    return String(v)
  }
  return (
    <>
      <PageHeader title="Transaction inquiry"
        subtitle="Find posted transactions by batch number, transaction number, account, dates, process owner, source, party, description or amount, in any combination. Save a query to run it again." />
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <PickField size="small" label="Saved query" value={savedId} onChange={(e) => open(e.target.value)} sx={{ minWidth: 280 }}>
          <MenuItem value="">None (new query)</MenuItem>
          {mine.map((s) => <MenuItem key={s.id} value={s.id}>{s.name}{s.mine ? '' : ` (shared by ${s.owner})`}</MenuItem>)}
        </PickField>
        <Button onClick={() => { setC({ ...EMPTY_CRITERIA, accountTypes: [] }); setSavedId(''); setOther(0) }}>Clear the criteria</Button>
      </Stack>
      {other > 0 && <Alert severity="info" sx={{ mb: 2 }}>This saved query has {other} more condition{other > 1 ? 's' : ''} made in Ad hoc reports; open it there to see {other > 1 ? 'them' : 'it'}.</Alert>}
      <Box component="fieldset" sx={{ border: 1, borderColor: 'divider', borderRadius: 1, p: 2, mb: 2 }}>
        <Typography component="legend" variant="subtitle2" sx={{ px: 0.5 }}>Criteria (all that are filled in must hold)</Typography>
        <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
          <TextField size="small" type="date" label="Posted from" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} required />
          <TextField size="small" type="date" label="Posted to" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} required />
          <TextField size="small" type="date" label="Document date from" value={c.documentFrom} onChange={set('documentFrom')} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField size="small" type="date" label="Document date to" value={c.documentTo} onChange={set('documentTo')} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField size="small" label="Batch number (upload)" value={c.batch} onChange={set('batch')} />
          <TextField size="small" label="Transaction (journal) number" value={c.journalNo} onChange={set('journalNo')} />
          <TextField size="small" label="Source document number" value={c.sourceRef} onChange={set('sourceRef')} />
          <AccountField label="Account code (and below)" value={c.accountCode} onChange={(code) => setC({ ...c, accountCode: code })} rule={ACCOUNTS.report} width={300} />
          <TextField size="small" label="Account name contains" value={c.accountName} onChange={set('accountName')} />
          <PickField size="small" label="Account type" value={c.accountTypes as unknown as string} sx={{ minWidth: 200 }}
            slotProps={{ select: { multiple: true, renderValue: (v) => (v as unknown as string[]).map((t) => TYPES.find((x) => x[0] === t)?.[1] ?? t).join(', ') } }}
            onChange={(e) => setC({ ...c, accountTypes: e.target.value as unknown as string[] })}>
            {TYPES.map(([v, label]) => <MenuItem key={v} value={v}><Checkbox size="small" checked={c.accountTypes.includes(v)} /><ListItemText primary={label} /></MenuItem>)}
          </PickField>
          <PickField size="small" label="Fund" value={c.fund} onChange={set('fund')} sx={{ minWidth: 150 }}>
            <MenuItem value="">All funds</MenuItem>
            {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
          </PickField>
          <TextField size="small" label="Office contains" value={c.office} onChange={set('office')} />
          <PickField size="small" label="Source" value={c.sourceModule} onChange={set('sourceModule')} sx={{ minWidth: 190 }}>
            <MenuItem value="">All sources</MenuItem>
            {Object.entries(MODULE_NAMES).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
          </PickField>
          <TextField size="small" label="Prepared by" value={c.preparedBy} onChange={set('preparedBy')} />
          <TextField size="small" label="Approved by" value={c.approvedBy} onChange={set('approvedBy')} />
          <TextField size="small" label="Payee or party (subsidiary ledger)" value={c.party} onChange={set('party')} />
          <TextField size="small" label="Description contains" value={c.description} onChange={set('description')} />
          <TextField size="small" label="Amount from" value={c.amountMin} onChange={set('amountMin')} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
          <TextField size="small" label="Amount to" value={c.amountMax} onChange={set('amountMax')} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
          <PickField size="small" label="Status" value={c.status} onChange={set('status')} sx={{ minWidth: 150 }}>
            <MenuItem value="">Posted or reversed</MenuItem>
            <MenuItem value="POSTED">Posted</MenuItem>
            <MenuItem value="REVERSED">Reversed</MenuItem>
          </PickField>
        </Stack>
        <Stack direction="row" sx={{ gap: 1, mt: 2, flexWrap: 'wrap' }}>
          <Button variant="contained" disabled={run.isPending || !from || !to} onClick={() => run.mutate()}>Find</Button>
          <Button variant="outlined" disabled={exportFile.isPending} onClick={() => exportFile.mutate('xlsx')}>Excel</Button>
          <Button variant="outlined" disabled={exportFile.isPending} onClick={() => exportFile.mutate('csv')}>CSV</Button>
          <Button onClick={() => setSaving(true)}>Save the query</Button>
        </Stack>
      </Box>
      <ErrorAlert error={saved.error ?? run.error ?? exportFile.error} />
      {r && (
        <>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
            {r.rows.length} line{r.rows.length === 1 ? '' : 's'} posted {formatDate(r.from)} to {formatDate(r.to)}, {criteriaCount(c)} other criteri{criteriaCount(c) === 1 ? 'on' : 'a'}
          </Typography>
          {r.truncated && <Alert severity="warning" sx={{ mb: 1 }}>Only the first {r.limit.toLocaleString()} lines are shown; narrow the criteria, or use Excel to get more.</Alert>}
          <Box sx={{ overflowX: 'auto' }}>
            <Table size="small" aria-label="Transactions">
              <TableHead><TableRow>{shown.map(({ h, i }) => <TableCell key={i} align={h.kind === 'AMOUNT' ? 'right' : 'left'}>{h.label}</TableCell>)}</TableRow></TableHead>
              <TableBody>
                {r.rows.map((row, n) => (
                  <TableRow key={n}>
                    {shown.map(({ h, i }) => (
                      <TableCell key={i} align={h.kind === 'AMOUNT' ? 'right' : 'left'} sx={{ whiteSpace: h.kind === 'TEXT' && COLUMNS[i] === 'particulars' ? 'normal' : 'nowrap' }}>
                        {COLUMNS[i] === 'journalNo' && row[idAt] ? <Link to={`/journals?id=${row[idAt]}`}>{cell(row[i]!, h.kind, COLUMNS[i]!)}</Link> : cell(row[i] ?? null, h.kind, COLUMNS[i] ?? '')}
                      </TableCell>
                    ))}
                  </TableRow>
                ))}
                {r.rows.length === 0 && <TableRow><TableCell colSpan={shown.length}>No posted transaction matches.</TableCell></TableRow>}
              </TableBody>
              {r.totals && (
                <TableFooter><TableRow>{shown.map(({ h, i }) => <TableCell key={i} align="right">{i === 0 ? 'Total' : r.totals![i] === null || r.totals![i] === undefined ? '' : cell(r.totals![i]!, h.kind, '')}</TableCell>)}</TableRow></TableFooter>
              )}
            </Table>
          </Box>
        </>
      )}
      {saving && <SaveQueryDialog criteria={c} current={mine.find((s) => s.id === savedId && s.mine) ?? null} onClose={() => setSaving(false)} onSaved={setSavedId} />}
    </>
  )
}

function SaveQueryDialog({ criteria, current, onClose, onSaved }: { criteria: InquiryCriteria; current: SavedAdHocReport | null; onClose: () => void; onSaved: (id: string) => void }) {
  const [name, setName] = useState(current?.name ?? '')
  const [shared, setShared] = useState(current?.shared ?? false)
  const [asNew, setAsNew] = useState(!current)
  const save = useAction(() => {
    const body = { name: name.trim(), shared, definition: toDefinition(criteria) }
    return current && !asNew ? api<SavedAdHocReport>(`/api/v1/reports/adhoc/saved/${current.id}`, { method: 'PUT', body })
      : api<SavedAdHocReport>('/api/v1/reports/adhoc/saved', { method: 'POST', body })
  }, [['adhoc-saved']])
  return (
    <Dialog open onClose={onClose} maxWidth="xs" fullWidth>
      <DialogTitle>Save the query</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <TextField label="Name" value={name} onChange={(e) => setName(e.target.value)} fullWidth sx={{ mt: 1 }} required />
        <FormControlLabel control={<Checkbox checked={shared} onChange={(_, v) => setShared(v)} />} label="Share with others who may read the ledgers" />
        {current && <FormControlLabel control={<Checkbox checked={asNew} onChange={(_, v) => setAsNew(v)} />} label="Save as a new query" />}
        <Typography variant="caption" color="text.secondary" component="p">The posting dates are chosen each time the query is run; every other criterion is saved. Each save is kept as a version.</Typography>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!name.trim() || save.isPending} onClick={() => save.mutate(undefined, { onSuccess: (s) => { onSaved(s.id); onClose() } })}>Save</Button>
      </DialogActions>
    </Dialog>
  )
}
