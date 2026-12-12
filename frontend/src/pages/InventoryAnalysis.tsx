import { Alert, Button, Chip, MenuItem, Stack, Table, TableBody, TableCell, TableFooter, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { Ref } from '../api/types'
import { CoverageNote, useReportBy } from '../app/ReportBy'
import { ErrorAlert, formatDate, today } from '../app/components'
import { peso } from './JournalsPage'
import { useAccountNames } from '../app/AccountField'
import { useFundNames } from '../app/names'
import { PickField } from '../app/PickField'

interface Valuation {
  asOf: string; total: number; layersShown: boolean; coverage?: string
  rows: { itemCode: string; itemName: string; categoryCode: string; costingMethod: string; unit: string; warehouseCode: string; fundCode: string; quantity: number; unitCost: number; value: number }[]
  categories: { categoryCode: string; categoryName: string; costingMethod: string; value: number }[]
  layers: { itemCode: string; warehouseCode: string; fundCode: string; received: string; reference: string; quantity: number; unitCost: number; value: number; supplier: string | null; siNo: string | null; drNo: string | null; batchNo: string | null; expiry: string | null; expiringSoon: boolean }[]
}

interface Reconciliation {
  asOf: string; itemsChecked: number; notes: string[]
  differences: { itemCode: string; warehouseCode: string; fundCode: string; recordQty: number | null; recordValue: number | null; ledgerQty: number; ledgerValue: number; movementsQty: number; movementsValue: number }[]
  ledger: { fundCode: string; account: string; categories: string[]; stockValue: number; glBalance: number; difference: number }[]
  warehouses: { warehouseCode: string; warehouseName: string; level: number; ownValue: number; totalValue: number }[]
  pending: { docType: string; docNo: string | null; status: string; fromWarehouse: string; toWarehouse: string | null; fundCode: string; date: string }[]
}

interface Aging {
  asOf: string; coverage?: string; buckets: string[]; nonMovingDays: number; bucketTotals: number[]; total: number; nonMovingCount: number; nonMovingValue: number
  rows: { itemCode: string; itemName: string; categoryCode: string; unit: string; warehouseCode: string; fundCode: string; quantity: number; value: number
    bucketQuantity: number[]; bucketValue: number[]; oldestArrival: string | null; oldestDays: number | null; lastIssue: string | null; daysSinceIssue: number | null; nonMoving: boolean }[]
}

/** The aging query string: limits typed as "30, 90, 180" become bucket parameters. */
export function agingQuery(asOf: string, fund: string, limits: string, nonMovingDays: string): string {
  const buckets = limits.split(',').map((x) => x.trim()).filter((x) => /^\d+$/.test(x))
  return [`asOf=${asOf}`, ...(fund ? [`fund=${fund}`] : []), ...buckets.map((b) => `buckets=${b}`),
    ...(/^\d+$/.test(nonMovingDays.trim()) ? [`nonMovingDays=${nonMovingDays.trim()}`] : [])].join('&')
}

interface Adhoc { rows: { group: Record<string, string>; quantityIn: number; quantityOut: number; valueIn: number; valueOut: number; movements: number }[]; valueIn: number; valueOut: number }

export const GROUPS = ['ITEM', 'CATEGORY', 'WAREHOUSE', 'OFFICE', 'TYPE', 'FUND', 'MONTH']

/** The ad hoc query string: dates, fund and every grouping and type chosen. */
export function adhocQuery(from: string, to: string, fund: string, groupBy: string[], types: string[]): string {
  return [`from=${from}`, `to=${to}`, ...(fund ? [`fund=${fund}`] : []), ...groupBy.map((g) => `groupBy=${g}`), ...types.map((t) => `types=${t}`)].join('&')
}

export function InventoryAnalysisTab() {
  const fundName = useFundNames()
  const accountNames = useAccountNames()
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const [view, setView] = useState('valuation')
  const [asOf, setAsOf] = useState(today())
  const [from, setFrom] = useState(today().slice(0, 8) + '01')
  const [fund, setFund] = useState('')
  const [groupBy, setGroupBy] = useState<string[]>(['ITEM'])
  const [types, setTypes] = useState<string[]>([])
  const [limits, setLimits] = useState('30, 90, 180, 365')
  const [idle, setIdle] = useState('180')
  const [idleOnly, setIdleOnly] = useState(false)
  const fundQ = fund ? `&fund=${fund}` : ''
  // TOR 1.2, 1.4: valuation and aging by the warehouses' offices under a sector, region, branch …
  const by = useReportBy(asOf)
  const valuation = useQuery({ queryKey: ['inv-valuation', asOf, fund, by.param], enabled: view === 'valuation', queryFn: () => api<Valuation>(`/api/v1/inventory/analysis/valuation?asOf=${asOf}${fundQ}${by.param}`) })
  const recon = useQuery({ queryKey: ['inv-recon', asOf, fund], enabled: view === 'reconciliation', queryFn: () => api<Reconciliation>(`/api/v1/inventory/analysis/reconciliation?asOf=${asOf}${fundQ}`) })
  const aging = useQuery({ queryKey: ['inv-aging', asOf, fund, limits, idle, by.param], enabled: view === 'aging',
    queryFn: () => api<Aging>(`/api/v1/inventory/analysis/aging?${agingQuery(asOf, fund, limits, idle)}${by.param}`) })
  const adhoc = useQuery({ queryKey: ['inv-adhoc', from, asOf, fund, groupBy.join(), types.join()], enabled: view === 'adhoc',
    queryFn: () => api<Adhoc>(`/api/v1/inventory/analysis/adhoc?${adhocQuery(from, asOf, fund, groupBy, types)}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <PickField size="small" label="Analysis" value={view} onChange={(e) => setView(e.target.value)} sx={{ minWidth: 260 }}>
          <MenuItem value="valuation">Inventory valuation</MenuItem>
          <MenuItem value="aging">Inventory aging</MenuItem>
          <MenuItem value="reconciliation">Reconciliation (warehouses and ledger)</MenuItem>
          <MenuItem value="adhoc">Ad hoc movements</MenuItem>
        </PickField>
        {view === 'adhoc' && <TextField type="date" size="small" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />}
        <TextField type="date" size="small" label={view === 'adhoc' ? 'To' : 'As of'} value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <PickField size="small" label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 150 }}>
          <MenuItem value="">All</MenuItem>
          {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
        </PickField>
        {view === 'adhoc' && <TextField select size="small" label="Group by" value={groupBy} slotProps={{ select: { multiple: true } }} sx={{ minWidth: 220 }}
          onChange={(e) => setGroupBy(typeof e.target.value === 'string' ? e.target.value.split(',') : e.target.value)}>
          {GROUPS.map((g) => <MenuItem key={g} value={g}>{g.toLowerCase()}</MenuItem>)}</TextField>}
        {view === 'adhoc' && <TextField select size="small" label="Movement types" value={types} slotProps={{ select: { multiple: true } }} sx={{ minWidth: 200 }}
          onChange={(e) => setTypes(typeof e.target.value === 'string' ? e.target.value.split(',') : e.target.value)}>
          {['RECEIPT', 'ISSUE', 'TRANSFER', 'ADJUST', 'RETURN'].map((t) => <MenuItem key={t} value={t}>{t.toLowerCase()}</MenuItem>)}</TextField>}
        {view === 'aging' && <TextField size="small" label="Age limits (days)" value={limits} onChange={(e) => setLimits(e.target.value)} sx={{ width: 190 }} />}
        {view === 'aging' && <TextField size="small" label="Non-moving after (days)" value={idle} onChange={(e) => setIdle(e.target.value)} sx={{ width: 190 }} />}
        {view === 'aging' && <Button variant={idleOnly ? 'contained' : 'outlined'} onClick={() => setIdleOnly(!idleOnly)}>Non-moving only</Button>}
        {(view === 'valuation' || view === 'aging') && by.field}
        <Button onClick={() => window.print()}>Print</Button>
      </Stack>
      {view === 'aging' && (
        <>
          <ErrorAlert error={aging.error} />
          <CoverageNote coverage={aging.data?.coverage} />
          {aging.data && (
            <>
              <Alert severity={aging.data.nonMovingCount ? 'warning' : 'success'} sx={{ mb: 2 }}>
                {aging.data.nonMovingCount} stock line(s) worth {peso(aging.data.nonMovingValue)} have not been issued for more than {aging.data.nonMovingDays} days.
                Stock on hand is counted as the newest arrivals in its warehouse.
              </Alert>
              <Table size="small" aria-label="Inventory aging">
                <TableHead><TableRow><TableCell>Item</TableCell><TableCell>Warehouse · fund</TableCell><TableCell align="right">On hand</TableCell>
                  {aging.data.buckets.map((b) => <TableCell key={b} align="right">{b}</TableCell>)}<TableCell align="right">Value</TableCell><TableCell>Last issued</TableCell></TableRow></TableHead>
                <TableBody>
                  {aging.data.rows.filter((r) => !idleOnly || r.nonMoving).map((r, k) => (
                    <TableRow key={k} sx={r.nonMoving ? { bgcolor: 'rgba(237, 108, 2, 0.06)' } : undefined}>
                      <TableCell>{r.itemCode} {r.itemName}</TableCell><TableCell>{r.warehouseCode} · {fundName(r.fundCode)}</TableCell>
                      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{r.quantity} {r.unit}</TableCell>
                      {r.bucketValue.map((v, b) => <TableCell key={b} align="right">{Number(r.bucketQuantity[b]) ? <>{peso(v)}<Typography variant="caption" component="div" color="text.secondary">{r.bucketQuantity[b]} {r.unit}</Typography></> : '—'}</TableCell>)}
                      <TableCell align="right">{peso(r.value)}</TableCell>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{r.lastIssue ? `${formatDate(r.lastIssue)} (${r.daysSinceIssue} days)` : 'Never'}{r.nonMoving && <Chip size="small" color="warning" variant="outlined" label="Non-moving" sx={{ ml: 1 }} />}</TableCell>
                    </TableRow>
                  ))}
                  {aging.data.rows.length === 0 && <TableRow><TableCell colSpan={aging.data.buckets.length + 5}>No stock on hand.</TableCell></TableRow>}
                </TableBody>
                <TableFooter><TableRow><TableCell colSpan={3}>Total as of {formatDate(aging.data.asOf)}</TableCell>
                  {aging.data.bucketTotals.map((t, b) => <TableCell key={b} align="right">{peso(t)}</TableCell>)}<TableCell align="right">{peso(aging.data.total)}</TableCell><TableCell /></TableRow></TableFooter>
              </Table>
            </>
          )}
        </>
      )}
      {view === 'valuation' && (
        <>
          <ErrorAlert error={valuation.error} />
          <CoverageNote coverage={valuation.data?.coverage} />
          <Table size="small" aria-label="Inventory valuation">
            <TableHead><TableRow><TableCell>Item</TableCell><TableCell>Category · method</TableCell><TableCell>Warehouse · fund</TableCell><TableCell align="right">Quantity</TableCell><TableCell align="right">Unit cost</TableCell><TableCell align="right">Value</TableCell></TableRow></TableHead>
            <TableBody>
              {(valuation.data?.rows ?? []).map((r, k) => <TableRow key={k}><TableCell>{r.itemCode} {r.itemName}</TableCell><TableCell>{r.categoryCode} · {r.costingMethod.toLowerCase().replace('_', ' ')}</TableCell>
                <TableCell>{r.warehouseCode} · {fundName(r.fundCode)}</TableCell><TableCell align="right">{r.quantity} {r.unit}</TableCell><TableCell align="right">{peso(r.unitCost)}</TableCell><TableCell align="right">{peso(r.value)}</TableCell></TableRow>)}
              {(valuation.data?.categories ?? []).map((c) => <TableRow key={c.categoryCode} sx={{ '& td': { fontWeight: 600 } }}><TableCell colSpan={5}>Category {c.categoryCode} {c.categoryName}</TableCell><TableCell align="right">{peso(c.value)}</TableCell></TableRow>)}
            </TableBody>
            {valuation.data && <TableFooter><TableRow><TableCell colSpan={5}>Total as of {formatDate(valuation.data.asOf)}</TableCell><TableCell align="right">{peso(valuation.data.total)}</TableCell></TableRow></TableFooter>}
          </Table>
          {valuation.data?.layersShown && (
            <>
              <Typography variant="subtitle1" sx={{ mt: 2 }}>Cost layers on hand</Typography>
              <Table size="small" aria-label="Cost layers">
                <TableHead><TableRow><TableCell>Item</TableCell><TableCell>Warehouse</TableCell><TableCell>Received</TableCell><TableCell>Supplier · SI · DR</TableCell><TableCell align="right">Quantity</TableCell><TableCell align="right">Unit cost</TableCell><TableCell align="right">Value</TableCell><TableCell>Batch · expiry</TableCell></TableRow></TableHead>
                <TableBody>
                  {valuation.data.layers.map((l, k) => <TableRow key={k}><TableCell>{l.itemCode}</TableCell><TableCell>{l.warehouseCode}</TableCell><TableCell>{formatDate(l.received)} · {l.reference}</TableCell>
                    <TableCell>{[l.supplier, l.siNo, l.drNo].filter(Boolean).join(' · ')}</TableCell><TableCell align="right">{l.quantity}</TableCell><TableCell align="right">{peso(l.unitCost)}</TableCell><TableCell align="right">{peso(l.value)}</TableCell>
                    <TableCell>{[l.batchNo, l.expiry && formatDate(l.expiry)].filter(Boolean).join(' · ')} {l.expiringSoon && <Chip size="small" color="warning" label="expires soon" />}</TableCell></TableRow>)}
                </TableBody>
              </Table>
            </>
          )}
        </>
      )}
      {view === 'reconciliation' && (
        <>
          <ErrorAlert error={recon.error} />
          {recon.data && (
            <>
              {recon.data.notes.map((n, k) => <Alert key={k} severity="info" sx={{ mb: 1 }}>{n}</Alert>)}
              <Alert severity={recon.data.differences.length ? 'error' : 'success'} sx={{ mb: 2 }}>
                {recon.data.itemsChecked} item balance(s) checked against their movements; {recon.data.differences.length} difference(s).
              </Alert>
              {recon.data.differences.length > 0 && (
                <Table size="small" aria-label="Stock differences">
                  <TableHead><TableRow><TableCell>Item</TableCell><TableCell>Warehouse · fund</TableCell><TableCell align="right">Record</TableCell><TableCell align="right">Running balance</TableCell><TableCell align="right">Movements</TableCell></TableRow></TableHead>
                  <TableBody>{recon.data.differences.map((d, k) => <TableRow key={k}><TableCell>{d.itemCode}</TableCell><TableCell>{d.warehouseCode} · {fundName(d.fundCode)}</TableCell>
                    <TableCell align="right">{d.recordQty ?? '—'} · {d.recordValue === null ? '—' : peso(d.recordValue)}</TableCell><TableCell align="right">{d.ledgerQty} · {peso(d.ledgerValue)}</TableCell><TableCell align="right">{d.movementsQty} · {peso(d.movementsValue)}</TableCell></TableRow>)}</TableBody>
                </Table>
              )}
              <Typography variant="subtitle1" sx={{ mt: 2 }}>Stock against the general ledger</Typography>
              <Table size="small" aria-label="Stock against the ledger">
                <TableHead><TableRow><TableCell>Fund</TableCell><TableCell>Inventory account</TableCell><TableCell>Categories</TableCell><TableCell align="right">Stock value</TableCell><TableCell align="right">Ledger balance</TableCell><TableCell align="right">Difference</TableCell></TableRow></TableHead>
                <TableBody>{recon.data.ledger.map((g, k) => <TableRow key={k}><TableCell>{fundName(g.fundCode)}</TableCell><TableCell><span style={{ fontFamily: 'monospace' }}>{g.account}</span> {accountNames.get(g.account) ?? ''}</TableCell><TableCell>{g.categories.join(', ')}</TableCell>
                  <TableCell align="right">{peso(g.stockValue)}</TableCell><TableCell align="right">{peso(g.glBalance)}</TableCell><TableCell align="right">{peso(g.difference)}</TableCell></TableRow>)}</TableBody>
              </Table>
              <Typography variant="subtitle1" sx={{ mt: 2 }}>Warehouses</Typography>
              <Table size="small" aria-label="Warehouse totals">
                <TableHead><TableRow><TableCell>Warehouse</TableCell><TableCell align="right">Own stock</TableCell><TableCell align="right">With sub-warehouses</TableCell></TableRow></TableHead>
                <TableBody>{recon.data.warehouses.map((w) => <TableRow key={w.warehouseCode}><TableCell sx={{ pl: 2 + w.level * 3 }}>{w.warehouseCode} {w.warehouseName}</TableCell>
                  <TableCell align="right">{peso(w.ownValue)}</TableCell><TableCell align="right">{peso(w.totalValue)}</TableCell></TableRow>)}</TableBody>
              </Table>
              <Typography variant="subtitle1" sx={{ mt: 2 }}>Documents not yet approved (nothing moved)</Typography>
              <Table size="small" aria-label="Pending stock documents">
                <TableBody>{recon.data.pending.map((p, k) => <TableRow key={k}><TableCell>{p.docType.toLowerCase()} {p.docNo ?? '(draft)'}</TableCell><TableCell>{p.fromWarehouse}{p.toWarehouse ? ` → ${p.toWarehouse}` : ''}</TableCell>
                  <TableCell>{fundName(p.fundCode)}</TableCell><TableCell>{formatDate(p.date)}</TableCell><TableCell>{p.status.toLowerCase()}</TableCell></TableRow>)}
                  {recon.data.pending.length === 0 && <TableRow><TableCell>None.</TableCell></TableRow>}</TableBody>
              </Table>
            </>
          )}
        </>
      )}
      {view === 'adhoc' && (
        <>
          <ErrorAlert error={adhoc.error} />
          <Table size="small" aria-label="Ad hoc inventory movements">
            <TableHead><TableRow>{groupBy.map((g) => <TableCell key={g}>{g.toLowerCase()}</TableCell>)}<TableCell align="right">Qty in</TableCell><TableCell align="right">Qty out</TableCell><TableCell align="right">Value in</TableCell><TableCell align="right">Value out</TableCell><TableCell align="right">Movements</TableCell></TableRow></TableHead>
            <TableBody>
              {(adhoc.data?.rows ?? []).map((r, k) => <TableRow key={k}>{groupBy.map((g) => <TableCell key={g}>{r.group[g]}</TableCell>)}<TableCell align="right">{r.quantityIn}</TableCell><TableCell align="right">{r.quantityOut}</TableCell>
                <TableCell align="right">{peso(r.valueIn)}</TableCell><TableCell align="right">{peso(r.valueOut)}</TableCell><TableCell align="right">{r.movements}</TableCell></TableRow>)}
            </TableBody>
            {adhoc.data && <TableFooter><TableRow><TableCell colSpan={groupBy.length + 2}>Total</TableCell><TableCell align="right">{peso(adhoc.data.valueIn)}</TableCell><TableCell align="right">{peso(adhoc.data.valueOut)}</TableCell><TableCell /></TableRow></TableFooter>}
          </Table>
        </>
      )}
    </>
  )
}
