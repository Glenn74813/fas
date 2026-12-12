import { Alert, Box, Button, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, MenuItem, Paper, Stack, Table, TableBody, TableCell, TableFooter, TableHead, TableRow, TableSortLabel, TextField, ToggleButton, ToggleButtonGroup, Typography } from '@mui/material'
import { useMutation, useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api, downloadPost } from '../api/client'
import type { AdHocDataset, AdHocDefinition, AdHocField, AdHocResult, AdHocVersion, SavedAdHocReport } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import {
  BUCKET_LABELS, cleanDefinition, humanize, isGrouped, moveColumn, newDefinition, newFilter, operatorLabel, operatorsOf, removeColumn, setColumn,
  summariesFor, summaryLabel, toggleSort, valueCount,
  additiveMeasuresOf, dimensionsOf, pivot, series,
} from './adhoc'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'
import { AdHocSchedulesPanel } from './AdHocSchedulesPanel'

// Ad hoc reports (MP-5.6-21; TOR 6.2, 6.11, 13.8(5), 25.1.15(3)): choose a module's records, the columns to show or
// summarise, filters and a period; run, sort, export to CSV, and save for later or for others.

const COUNT_RECORDS = '__records'

export function AdHocReportsPage() {
  const datasets = useQuery({ queryKey: ['adhoc-datasets'], queryFn: () => api<AdHocDataset[]>('/api/v1/reports/adhoc/datasets') })
  const saved = useQuery({ queryKey: ['adhoc-saved'], queryFn: () => api<SavedAdHocReport[]>('/api/v1/reports/adhoc/saved') })
  const [def, setDef] = useState<AdHocDefinition | null>(null)
  const [current, setCurrent] = useState<SavedAdHocReport | null>(null)
  const [history, setHistory] = useState<SavedAdHocReport | null>(null)
  const list = datasets.data ?? []
  const start = (d: AdHocDefinition, s: SavedAdHocReport | null) => { setDef(d); setCurrent(s) }
  return (
    <>
      <PageHeader title="Ad hoc reports" subtitle="Build a report from posted journal lines, vouchers, receivables or the property register: pick the columns, filters and period, then run, export or save it." />
      <ErrorAlert error={datasets.error ?? saved.error} />
      <SavedReports reports={saved.data ?? []} onOpen={(s) => start(s.definition, s)} onHistory={setHistory} />
      <AdHocSchedulesPanel reports={saved.data ?? []} />
      <Paper variant="outlined" sx={{ p: 2, mb: 2 }}>
        <Stack direction="row" sx={{ gap: 2, alignItems: 'center', flexWrap: 'wrap' }}>
          <PickField size="small" label="Records" value={def?.dataset ?? ''} sx={{ minWidth: 320 }}
            onChange={(e) => { const ds = list.find((d) => d.code === e.target.value); if (ds) start(newDefinition(ds), null) }}
            slotProps={{ select: { SelectDisplayProps: { 'aria-label': 'Records' } as object } }}>
            {list.map((d) => <MenuItem key={d.code} value={d.code}>{d.name}</MenuItem>)}
          </PickField>
          {current && <Typography variant="body2" color="text.secondary">Editing <b>{current.name}</b> (version {current.versionNo})</Typography>}
          {def && <Button onClick={() => { const ds = list.find((d) => d.code === def.dataset); if (ds) start(newDefinition(ds), null) }}>Start over</Button>}
        </Stack>
        {def && <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>{list.find((d) => d.code === def.dataset)?.description}</Typography>}
      </Paper>
      {def && list.find((d) => d.code === def.dataset) && (
        <Builder key={`${def.dataset}-${current?.id ?? 'new'}-${current?.versionNo ?? 0}`} ds={list.find((d) => d.code === def.dataset)!} initial={def}
          current={current} onSaved={(s) => start(s.definition, s)} />
      )}
      {history && <HistoryDialog report={history} onClose={() => setHistory(null)} onOpen={(v) => { start(v.definition, history); setHistory(null) }} />}
    </>
  )
}

function SavedReports({ reports, onOpen, onHistory }: { reports: SavedAdHocReport[]; onOpen: (r: SavedAdHocReport) => void; onHistory: (r: SavedAdHocReport) => void }) {
  const archive = useAction((id: string) => api<void>(`/api/v1/reports/adhoc/saved/${id}/archive`, { method: 'POST' }), [['adhoc-saved']])
  if (reports.length === 0) return null
  return (
    <Paper variant="outlined" sx={{ mb: 2 }}>
      <Typography variant="subtitle2" sx={{ px: 2, pt: 1.5 }}>Saved reports</Typography>
      <ErrorAlert error={archive.error} />
      <Table size="small" aria-label="Saved reports">
        <TableHead><TableRow><TableCell>Name</TableCell><TableCell>Records</TableCell><TableCell>Owner</TableCell><TableCell>Version</TableCell><TableCell>Saved</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {reports.map((r) => (
            <TableRow key={r.id}>
              <TableCell>{r.name} {r.shared && <Chip size="small" label="shared" sx={{ ml: 1 }} />}</TableCell>
              <TableCell>{r.datasetName}</TableCell>
              <TableCell>{r.mine ? 'You' : r.owner}</TableCell>
              <TableCell>{r.versionNo}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(r.updatedAt)}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                <Button size="small" onClick={() => onOpen(r)}>Open</Button>
                <Button size="small" onClick={() => onHistory(r)}>History</Button>
                {r.mine && <Button size="small" color="inherit" onClick={() => archive.mutate(r.id)}>Remove</Button>}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </Paper>
  )
}

function HistoryDialog({ report, onClose, onOpen }: { report: SavedAdHocReport; onClose: () => void; onOpen: (v: AdHocVersion) => void }) {
  const versions = useQuery({ queryKey: ['adhoc-versions', report.id], queryFn: () => api<AdHocVersion[]>(`/api/v1/reports/adhoc/saved/${report.id}/versions`) })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{report.name}: saved versions</DialogTitle>
      <DialogContent>
        <ErrorAlert error={versions.error} />
        <Table size="small" aria-label="Saved versions">
          <TableHead><TableRow><TableCell>Version</TableCell><TableCell>Name</TableCell><TableCell>Saved by</TableCell><TableCell>Saved</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {(versions.data ?? []).map((v) => (
              <TableRow key={v.versionNo}>
                <TableCell>{v.versionNo}</TableCell><TableCell>{v.name}</TableCell><TableCell>{v.savedBy}</TableCell>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(v.savedAt)}</TableCell>
                <TableCell><Button size="small" onClick={() => onOpen(v)}>Open</Button></TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

function Builder({ ds, initial, current, onSaved }: { ds: AdHocDataset; initial: AdHocDefinition; current: SavedAdHocReport | null; onSaved: (s: SavedAdHocReport) => void }) {
  const [def, setDef] = useState(initial)
  const [period, setPeriod] = useState({ from: `${today().slice(0, 4)}-01-01`, to: today() })
  const [saving, setSaving] = useState(false)
  const fields = new Map(ds.fields.map((f) => [f.key, f]))
  const run = useMutation({ mutationFn: (d: AdHocDefinition) => api<AdHocResult>('/api/v1/reports/adhoc/run', { method: 'POST', body: { definition: cleanDefinition(d), ...period } }) })
  const exporting = useMutation({ mutationFn: () => downloadPost('/api/v1/reports/adhoc/export', { definition: cleanDefinition(def), ...period }, 'adhoc-report.csv') })
  const sortBy = (i: number) => { const next = toggleSort(def, i); setDef(next); run.mutate(next) }
  return (
    <>
      <Paper variant="outlined" sx={{ p: 2, mb: 2 }}>
        <Typography variant="subtitle2" sx={{ mb: 1 }}>Period ({fields.get(ds.periodField)?.label.toLowerCase()})</Typography>
        <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
          <TextField type="date" size="small" label="From" value={period.from} onChange={(e) => setPeriod({ ...period, from: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="date" size="small" label="To" value={period.to} onChange={(e) => setPeriod({ ...period, to: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>

        <Typography variant="subtitle2" sx={{ mb: 1 }}>Columns {isGrouped(def) && <Typography component="span" variant="body2" color="text.secondary">· columns without a summary group the report</Typography>}</Typography>
        {def.columns.map((c, i) => {
          const f = c.field ? fields.get(c.field) : undefined
          return (
            <Stack key={i} direction="row" sx={{ gap: 1, mb: 1, alignItems: 'center', flexWrap: 'wrap' }}>
              <PickField size="small" value={c.field ?? COUNT_RECORDS} sx={{ minWidth: 240 }}
                slotProps={{ select: { SelectDisplayProps: { 'aria-label': `Column ${i + 1} field` } as object } }}
                onChange={(e) => setDef(setColumn(def, i, e.target.value === COUNT_RECORDS ? { field: null, aggregate: 'COUNT', bucket: null }
                  : { field: e.target.value, aggregate: c.aggregate && summariesFor(fields.get(e.target.value)?.kind).includes(c.aggregate) ? c.aggregate : null, bucket: null }))}>
                {ds.fields.map((x) => <MenuItem key={x.key} value={x.key}>{x.label}</MenuItem>)}
                <MenuItem value={COUNT_RECORDS}>Number of records</MenuItem>
              </PickField>
              {c.field && (
                <PickField size="small" value={c.aggregate ?? ''} sx={{ minWidth: 140 }}
                  slotProps={{ select: { displayEmpty: true, SelectDisplayProps: { 'aria-label': `Column ${i + 1} summary` } as object } }}
                  onChange={(e) => setDef(setColumn(def, i, { aggregate: e.target.value || null }))}>
                  <MenuItem value="">{isGrouped(def) ? 'Group by' : 'Show'}</MenuItem>
                  {summariesFor(f?.kind).map((a) => <MenuItem key={a} value={a}>{summaryLabel(a, f?.kind)}</MenuItem>)}
                </PickField>
              )}
              {f?.kind === 'DATE' && !c.aggregate && (
                <PickField size="small" value={c.bucket ?? 'DAY'} sx={{ minWidth: 120 }}
                  slotProps={{ select: { SelectDisplayProps: { 'aria-label': `Column ${i + 1} date grouping` } as object } }}
                  onChange={(e) => setDef(setColumn(def, i, { bucket: e.target.value === 'DAY' ? null : e.target.value }))}>
                  {Object.entries(BUCKET_LABELS).map(([k, v]) => <MenuItem key={k} value={k}>By {v.toLowerCase()}</MenuItem>)}
                </PickField>
              )}
              <IconButton size="small" aria-label={`Move column ${i + 1} up`} disabled={i === 0} onClick={() => setDef(moveColumn(def, i, -1))}>↑</IconButton>
              <IconButton size="small" aria-label={`Move column ${i + 1} down`} disabled={i === def.columns.length - 1} onClick={() => setDef(moveColumn(def, i, 1))}>↓</IconButton>
              <IconButton size="small" aria-label={`Remove column ${i + 1}`} disabled={def.columns.length === 1} onClick={() => setDef(removeColumn(def, i))}>×</IconButton>
            </Stack>
          )
        })}
        <Button size="small" disabled={def.columns.length >= 20} onClick={() => setDef({ ...def, columns: [...def.columns, { field: ds.fields[0]!.key, aggregate: null, bucket: null }] })}>Add column</Button>

        <Typography variant="subtitle2" sx={{ mt: 2, mb: 1 }}>Filters</Typography>
        {def.filters.length === 0 && <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>Every record in the period.</Typography>}
        {def.filters.map((flt, i) => {
          const f = fields.get(flt.field)
          const setFilter = (change: Partial<typeof flt>) => setDef({ ...def, filters: def.filters.map((x, j) => (j === i ? { ...x, ...change } : x)) })
          return (
            <Stack key={i} direction="row" sx={{ gap: 1, mb: 1, alignItems: 'center', flexWrap: 'wrap' }}>
              <PickField size="small" value={flt.field} sx={{ minWidth: 220 }}
                slotProps={{ select: { SelectDisplayProps: { 'aria-label': `Filter ${i + 1} field` } as object } }}
                onChange={(e) => { const nf = fields.get(e.target.value); setFilter({ field: e.target.value, op: operatorsOf(nf)[0] ?? 'EQ', values: [''] }) }}>
                {ds.fields.map((x) => <MenuItem key={x.key} value={x.key}>{x.label}</MenuItem>)}
              </PickField>
              <PickField size="small" value={flt.op} sx={{ minWidth: 150 }}
                slotProps={{ select: { SelectDisplayProps: { 'aria-label': `Filter ${i + 1} condition` } as object } }}
                onChange={(e) => setFilter({ op: e.target.value })}>
                {operatorsOf(f).map((o) => <MenuItem key={o} value={o}>{operatorLabel(o, f?.kind)}</MenuItem>)}
              </PickField>
              <FilterValues field={f} op={flt.op} values={flt.values} index={i} onChange={(values) => setFilter({ values })} />
              <IconButton size="small" aria-label={`Remove filter ${i + 1}`} onClick={() => setDef({ ...def, filters: def.filters.filter((_, j) => j !== i) })}>×</IconButton>
            </Stack>
          )
        })}
        <Button size="small" disabled={def.filters.length >= 20} onClick={() => setDef({ ...def, filters: [...def.filters, newFilter(ds)] })}>Add filter</Button>

        <Stack direction="row" sx={{ gap: 1, mt: 2 }}>
          <Button variant="contained" onClick={() => run.mutate(def)} disabled={run.isPending}>Run report</Button>
          <Button variant="outlined" onClick={() => exporting.mutate()} disabled={exporting.isPending}>Export CSV</Button>
          <Button variant="outlined" onClick={() => window.print()} disabled={!run.data}>Print</Button>
          <Button onClick={() => setSaving(true)}>{current?.mine ? 'Save…' : 'Save as…'}</Button>
        </Stack>
      </Paper>
      <ErrorAlert error={run.error ?? exporting.error} />
      {run.data && <ResultViews result={run.data} def={def} fields={fields} onSort={sortBy} />}
      {saving && <SaveDialog def={def} current={current} onClose={() => setSaving(false)} onSaved={(s) => { setSaving(false); onSaved(s) }} />}
    </>
  )
}

function FilterValues({ field, op, values, index, onChange }: { field: AdHocField | undefined; op: string; values: string[]; index: number; onChange: (v: string[]) => void }) {
  const n = valueCount(op)
  if (n === 0 || !field) return null
  const type = field.kind === 'DATE' ? 'date' : 'text'
  const one = (i: number, label: string) => {
    const value = values[i] ?? ''
    const set = (v: string) => { const next = [...values]; next[i] = v; onChange(next) }
    if (field.choices.length > 0 && n === 1) {
      return (
        <PickField size="small" value={value} sx={{ minWidth: 180 }} onChange={(e) => set(e.target.value)}
          slotProps={{ select: { SelectDisplayProps: { 'aria-label': label } as object } }}>
          {field.choices.map((c) => <MenuItem key={c} value={c}>{humanize(c)}</MenuItem>)}
        </PickField>
      )
    }
    return <TextField size="small" type={type} value={value} onChange={(e) => set(e.target.value)} placeholder={n === 'list' ? 'Values, separated by commas' : undefined}
      slotProps={{ htmlInput: { 'aria-label': label, inputMode: field.kind === 'AMOUNT' ? 'decimal' : undefined }, inputLabel: { shrink: true } }} sx={n === 'list' ? { minWidth: 280 } : undefined} />
  }
  if (n === 2) return <>{one(0, `Filter ${index + 1} from`)}<Typography variant="body2">and</Typography>{one(1, `Filter ${index + 1} to`)}</>
  if (n === 'list' && field.choices.length > 0) {
    const chosen = values.flatMap((v) => v.split(',')).map((v) => v.trim()).filter(Boolean)
    return (
      <TextField select size="small" value={chosen} sx={{ minWidth: 240 }} onChange={(e) => onChange(e.target.value as unknown as string[])}
        slotProps={{ select: { multiple: true, renderValue: (v) => (v as string[]).map(humanize).join(', '), SelectDisplayProps: { 'aria-label': `Filter ${index + 1} values` } as object } }}>
        {field.choices.map((c) => <MenuItem key={c} value={c}>{humanize(c)}</MenuItem>)}
      </TextField>
    )
  }
  return one(0, `Filter ${index + 1} value`)
}

/** The result as a table, or, for a summary, as a pivot table or a bar chart (TOR 22.2.2). */
function ResultViews(props: { result: AdHocResult; def: AdHocDefinition; fields: Map<string, AdHocField>; onSort: (i: number) => void }) {
  const { result } = props
  const dims = dimensionsOf(result)
  const measures = additiveMeasuresOf(result)
  const [view, setView] = useState<'table' | 'pivot' | 'chart'>('table')
  const [across, setAcross] = useState(dims[dims.length - 1] ?? 0)
  const [measure, setMeasure] = useState(measures[0] ?? 0)
  const canPivot = result.grouped && dims.length >= 2 && measures.length > 0
  const canChart = result.grouped && dims.length >= 1 && measures.length > 0
  const shown = view === 'pivot' && !canPivot ? 'table' : view === 'chart' && !canChart ? 'table' : view
  const a = dims.includes(across) ? across : dims[dims.length - 1]!
  const m = measures.includes(measure) ? measure : measures[0]!
  return (
    <>
      {(canPivot || canChart) && (
        <Stack direction="row" sx={{ gap: 2, mb: 1.5, alignItems: 'center', flexWrap: 'wrap' }} className="no-print">
          <ToggleButtonGroup size="small" exclusive value={shown} onChange={(_, v) => v && setView(v)} aria-label="Show the result as">
            <ToggleButton value="table">Table</ToggleButton>
            {canPivot && <ToggleButton value="pivot">Pivot</ToggleButton>}
            <ToggleButton value="chart">Chart</ToggleButton>
          </ToggleButtonGroup>
          {shown !== 'table' && (
            <PickField size="small" label={shown === 'pivot' ? 'Across' : 'By'} value={a} onChange={(e) => setAcross(Number(e.target.value))} sx={{ width: 190 }}>
              {dims.map((i) => <MenuItem key={i} value={i}>{result.columns[i]!.label}</MenuItem>)}
            </PickField>
          )}
          {shown !== 'table' && (
            <PickField size="small" label="Value" value={m} onChange={(e) => setMeasure(Number(e.target.value))} sx={{ width: 190 }}>
              {measures.map((i) => <MenuItem key={i} value={i}>{result.columns[i]!.label}</MenuItem>)}
            </PickField>
          )}
        </Stack>
      )}
      {shown === 'table' && <ResultTable {...props} />}
      {shown === 'pivot' && <PivotTable result={result} across={a} measure={m} />}
      {shown === 'chart' && <BarChart result={result} by={a} measure={m} />}
    </>
  )
}

function measureText(result: AdHocResult, measure: number, v: number) {
  return result.columns[measure]!.kind === 'COUNT' ? v.toLocaleString('en-PH') : peso(v)
}

function PivotTable({ result, across, measure }: { result: AdHocResult; across: number; measure: number }) {
  const p = pivot(result, across, measure)
  const down = dimensionsOf(result).filter((i) => i !== across)
  const cell = { whiteSpace: 'nowrap' as const }
  return (
    <Paper variant="outlined">
      <Box sx={{ px: 2, py: 1.5 }}>
        <Typography variant="subtitle2">{result.columns[measure]!.label} by {down.map((i) => result.columns[i]!.label.toLowerCase()).join(', ')} and {result.columns[across]!.label.toLowerCase()}</Typography>
        {p.folded && <Typography variant="body2" color="text.secondary">The smaller values across are added under Other.</Typography>}
      </Box>
      <Box sx={{ overflowX: 'auto' }}>
        <Table size="small" aria-label="Pivot table">
          <TableHead>
            <TableRow>
              {down.map((i) => <TableCell key={i}>{result.columns[i]!.label}</TableCell>)}
              {p.across.map((x) => <TableCell key={x} align="right" sx={cell}>{x}</TableCell>)}
              <TableCell align="right">Total</TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {p.rowLabels.map((labels, r) => (
              <TableRow key={r}>
                {labels.map((l, k) => <TableCell key={k}>{l}</TableCell>)}
                {p.cells[r]!.map((v, j) => <TableCell key={j} align="right" sx={cell}>{v ? measureText(result, measure, v) : '—'}</TableCell>)}
                <TableCell align="right" sx={{ ...cell, fontWeight: 600 }}>{measureText(result, measure, p.rowTotals[r]!)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
          <TableFooter>
            <TableRow>
              <TableCell colSpan={Math.max(1, down.length)} sx={{ fontWeight: 600 }}>Total</TableCell>
              {p.columnTotals.map((v, j) => <TableCell key={j} align="right" sx={{ ...cell, fontWeight: 600 }}>{measureText(result, measure, v)}</TableCell>)}
              <TableCell align="right" sx={{ ...cell, fontWeight: 600 }}>{measureText(result, measure, p.total)}</TableCell>
            </TableRow>
          </TableFooter>
        </Table>
      </Box>
    </Paper>
  )
}

function BarChart({ result, by, measure }: { result: AdHocResult; by: number; measure: number }) {
  const data = series(result, by, measure)
  const max = Math.max(...data.map((d) => Math.abs(d.value)), 1)
  const title = `${result.columns[measure]!.label} by ${result.columns[by]!.label.toLowerCase()}`
  return (
    <Paper variant="outlined" sx={{ p: 2 }}>
      <Typography variant="subtitle2" sx={{ mb: 1.5 }}>{title}</Typography>
      <Box component="ul" aria-label={title} sx={{ listStyle: 'none', p: 0, m: 0, display: 'grid', gap: 0.75 }}>
        {data.map((d) => (
          <Box component="li" key={d.label} sx={{ display: 'grid', gridTemplateColumns: 'minmax(120px, 30%) 1fr auto', gap: 1.5, alignItems: 'center' }}>
            <Typography variant="body2" noWrap title={d.label}>{d.label}</Typography>
            <Box sx={{ height: 18, bgcolor: 'grey.100', borderRadius: 0.5 }}>
              <Box sx={{ height: '100%', width: `${(Math.abs(d.value) / max) * 100}%`, bgcolor: d.value < 0 ? 'warning.main' : 'primary.main', borderRadius: 0.5 }} />
            </Box>
            <Typography variant="body2" sx={{ whiteSpace: 'nowrap', minWidth: 110, textAlign: 'right' }}>{measureText(result, measure, d.value)}</Typography>
          </Box>
        ))}
      </Box>
    </Paper>
  )
}

function ResultTable({ result, def, fields, onSort }: { result: AdHocResult; def: AdHocDefinition; fields: Map<string, AdHocField>; onSort: (i: number) => void }) {
  const coded = def.columns.map((c) => !c.aggregate && !!c.field && (fields.get(c.field)?.choices.length ?? 0) > 0)
  const show = (v: string | number | null, i: number) => {
    if (v === null || v === undefined) return ''
    const kind = result.columns[i]!.kind
    if (kind === 'AMOUNT') return peso(Number(v))
    if (kind === 'COUNT') return Number(v).toLocaleString('en-PH')
    if (kind === 'DATE') return formatDate(String(v))
    return coded[i] ? humanize(String(v)) : String(v)
  }
  const numeric = (i: number) => ['AMOUNT', 'COUNT'].includes(result.columns[i]!.kind)
  const sort = def.sort[0]
  return (
    <Paper variant="outlined">
      <Box sx={{ px: 2, py: 1.5 }}>
        <Typography variant="subtitle2">{result.datasetName} · {formatDate(result.from)} to {formatDate(result.to)}</Typography>
        <Typography variant="body2" color="text.secondary">{result.rows.length.toLocaleString('en-PH')} {result.grouped ? 'groups' : 'records'}. Click a column heading to sort.</Typography>
      </Box>
      {result.truncated && <Alert severity="warning" sx={{ mx: 2, mb: 1 }}>Only the first {result.limit.toLocaleString('en-PH')} rows are shown; narrow the period or add filters. The totals cover every row.</Alert>}
      <Box sx={{ overflowX: 'auto' }}>
        <Table size="small" aria-label="Report result">
          <TableHead>
            <TableRow>
              {result.columns.map((h, i) => (
                <TableCell key={i} align={numeric(i) ? 'right' : 'left'} sortDirection={sort?.column === i ? (sort.direction === 'ASC' ? 'asc' : 'desc') : false}>
                  <TableSortLabel active={sort?.column === i} direction={sort?.column === i && sort.direction === 'DESC' ? 'desc' : 'asc'} onClick={() => onSort(i)}>{h.label}</TableSortLabel>
                </TableCell>
              ))}
            </TableRow>
          </TableHead>
          <TableBody>
            {result.rows.map((r, ri) => (
              <TableRow key={ri}>{r.map((v, i) => <TableCell key={i} align={numeric(i) ? 'right' : 'left'} sx={numeric(i) || result.columns[i]!.kind === 'DATE' ? { whiteSpace: 'nowrap' } : undefined}>{show(v, i)}</TableCell>)}</TableRow>
            ))}
            {result.rows.length === 0 && <TableRow><TableCell colSpan={result.columns.length}>Nothing matches.</TableCell></TableRow>}
          </TableBody>
          {result.totals && (
            <TableFooter>
              <TableRow>{result.totals.map((v, i) => <TableCell key={i} align={numeric(i) ? 'right' : 'left'} sx={{ fontWeight: 600, whiteSpace: 'nowrap' }}>{i === 0 && v === null ? 'Total' : show(v, i)}</TableCell>)}</TableRow>
            </TableFooter>
          )}
        </Table>
      </Box>
    </Paper>
  )
}

function SaveDialog({ def, current, onClose, onSaved }: { def: AdHocDefinition; current: SavedAdHocReport | null; onClose: () => void; onSaved: (s: SavedAdHocReport) => void }) {
  const { can } = useSession()
  const own = current?.mine ? current : null
  const [name, setName] = useState(own?.name ?? '')
  const [shared, setShared] = useState(own?.shared ?? false)
  const save = useAction(({ asNew }: { asNew: boolean }) => {
    const body = { name, shared, definition: cleanDefinition(def) }
    return own && !asNew ? api<SavedAdHocReport>(`/api/v1/reports/adhoc/saved/${own.id}`, { method: 'PUT', body })
      : api<SavedAdHocReport>('/api/v1/reports/adhoc/saved', { method: 'POST', body })
  }, [['adhoc-saved']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{own ? 'Save report' : 'Save as a new report'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <TextField label="Name" value={name} onChange={(e) => setName(e.target.value)} sx={{ mt: 1 }} autoFocus />
        {can('rpt:adhoc:share') && (
          <FormControlLabel control={<Checkbox checked={shared} onChange={(_, c) => setShared(c)} />} label="Share with others who may read these records" />
        )}
        <Typography variant="body2" color="text.secondary">The period is chosen each time the report is run. Each save is kept as a version.</Typography>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        {own && <Button disabled={!name.trim() || save.isPending} onClick={() => save.mutate({ asNew: true }, { onSuccess: onSaved })}>Save as new</Button>}
        <Button variant="contained" disabled={!name.trim() || save.isPending} onClick={() => save.mutate({ asNew: false }, { onSuccess: onSaved })}>Save</Button>
      </DialogActions>
    </Dialog>
  )
}
