import { Alert, Box, Button, Chip, MenuItem, Stack, Table, TableBody, TableCell, TableFooter, TableHead, TableRow, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { api } from '../api/client'
import type { FiscalYear, Ref, UnitNode } from '../api/types'
import { ACCOUNTS, AccountField } from '../app/AccountField'
import { ErrorAlert, formatDate, readableCode } from '../app/components'
import { ledgerLink } from '../app/Drilldown'
import { PickField } from '../app/PickField'
import { CoverageNote, useReportBy } from '../app/ReportBy'
import { compact } from '../app/TrendChart'
import { brand } from '../app/theme'
import { peso } from './JournalsPage'

export interface CumulativeBalance {
  accountCode: string
  accountName: string
  accountType: string
  normalBalance: 'DEBIT' | 'CREDIT'
  fundCode: string | null
  coverage: string
  from: string
  to: string
  opening: number
  totalDebit: number
  totalCredit: number
  closing: number
  periods: { yearNo: number; periodNo: number; periodName: string; startDate: string; endDate: string; opening: number; debit: number; credit: number; net: number; cumulative: number; rangeMovement: number }[]
}

/** A signed debit-positive balance on its side, e.g. "1,200.00 Dr". */
export function onSide(n: number): string {
  if (n === 0) return peso(0)
  return n > 0 ? `${peso(n)} Dr` : `${peso(-n)} Cr`
}

/** Points of a line chart scaled into a box: x across the periods, y between the lowest and highest balance (zero included). */
export function chartPoints(values: number[], width: number, height: number): { points: string; zeroY: number; min: number; max: number } {
  const min = Math.min(0, ...values)
  const max = Math.max(0, ...values)
  const span = max - min || 1
  const step = values.length > 1 ? width / (values.length - 1) : 0
  const y = (v: number) => Math.round((height - ((v - min) / span) * height) * 10) / 10
  return { points: values.map((v, i) => `${Math.round(i * step * 10) / 10},${y(v)}`).join(' '), zeroY: y(0), min, max }
}

function BalanceChart({ data }: { data: CumulativeBalance }) {
  const w = 640
  const h = 160
  const pad = { left: 64, top: 8, bottom: 24 }
  const values = data.periods.map((p) => p.cumulative)
  const c = chartPoints(values, w - pad.left - 8, h - pad.top - pad.bottom)
  const label = (i: number) => data.periods[i]!.periodName
  return (
    <Box sx={{ overflowX: 'auto', mb: 2 }}>
      <svg width={w} height={h} role="img" aria-label={`Cumulative balance of ${data.accountName} by period`}>
        <g transform={`translate(${pad.left},${pad.top})`}>
          <line x1={0} x2={w - pad.left - 8} y1={c.zeroY} y2={c.zeroY} stroke="#c9d1dd" />
          <text x={-8} y={0} dy="0.8em" textAnchor="end" fontSize={11} fill="#56627a">{compact(c.max, true)}</text>
          <text x={-8} y={h - pad.top - pad.bottom} textAnchor="end" fontSize={11} fill="#56627a">{compact(c.min, true)}</text>
          <polyline points={c.points} fill="none" stroke={brand.blue} strokeWidth={2} />
          {values.length > 0 && <text x={0} y={h - pad.top - 6} fontSize={11} fill="#56627a">{label(0)}</text>}
          {values.length > 1 && <text x={w - pad.left - 8} y={h - pad.top - 6} textAnchor="end" fontSize={11} fill="#56627a">{label(values.length - 1)}</text>}
        </g>
      </svg>
    </Box>
  )
}

/**
 * The cumulative balance of an account (and the accounts below it) over any range of accounting periods, across
 * fiscal years (TOR 7.5): the balance brought in, each period's debits and credits, and the balance after each.
 */
export function CumulativeBalanceView() {
  const years = useQuery({ queryKey: ['fiscal-years'], queryFn: () => api<FiscalYear[]>('/api/v1/accounting/fiscal-years') })
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units') })
  const periods = (years.data ?? []).flatMap((y) => y.periods.map((p) => ({ ...p, yearNo: y.yearNo })))
  const [f, setF] = useState({ account: '', from: '', to: '', fund: '', orgUnitId: '' })
  const [q, setQ] = useState('')
  const last = periods.find((p) => p.id === f.to)
  const by = useReportBy(last?.endDate)
  const data = useQuery({ queryKey: ['cumulative-balance', q], enabled: !!q, queryFn: () => api<CumulativeBalance>(`/api/v1/reports/drilldown/cumulative-balance?${q}`) })
  const run = () => {
    const a = periods.find((p) => p.id === f.from)
    const b = periods.find((p) => p.id === f.to)
    if (!a || !b) return
    const p = new URLSearchParams({ account: f.account, fromYear: String(a.yearNo), fromPeriod: String(a.periodNo), toYear: String(b.yearNo), toPeriod: String(b.periodNo),
      ...(f.fund ? { fund: f.fund } : {}), ...(f.orgUnitId ? { orgUnitId: f.orgUnitId } : {}), ...by.params })
    setQ(p.toString())
  }
  const d = data.data
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <AccountField label="Account (and the accounts below it)" value={f.account} onChange={(code) => setF({ ...f, account: code })} rule={ACCOUNTS.report} width={320} required />
        <PickField size="small" label="From the period" value={f.from} onChange={(e) => setF({ ...f, from: e.target.value })} sx={{ minWidth: 200 }}>
          {periods.map((p) => <MenuItem key={p.id} value={p.id}>{p.name}</MenuItem>)}
        </PickField>
        <PickField size="small" label="To the period" value={f.to} onChange={(e) => setF({ ...f, to: e.target.value })} sx={{ minWidth: 200 }}>
          {periods.map((p) => <MenuItem key={p.id} value={p.id}>{p.name}</MenuItem>)}
        </PickField>
        <PickField size="small" label="Fund" value={f.fund} onChange={(e) => setF({ ...f, fund: e.target.value })} sx={{ minWidth: 150 }}>
          <MenuItem value="">All funds</MenuItem>
          {(funds.data ?? []).map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}
        </PickField>
        <PickField size="small" label="Office" value={f.orgUnitId} onChange={(e) => setF({ ...f, orgUnitId: e.target.value })} sx={{ minWidth: 200 }}>
          <MenuItem value="">All offices</MenuItem>
          {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.name}</MenuItem>)}
        </PickField>
        {by.field}
        <Button variant="contained" disabled={!f.account || !f.from || !f.to} onClick={run}>Show</Button>
      </Stack>
      <ErrorAlert error={years.error ?? data.error} />
      {d && (
        <>
          <CoverageNote coverage={d.coverage} />
          <Stack direction="row" sx={{ gap: 1, mb: 1, flexWrap: 'wrap', alignItems: 'center' }}>
            <Chip label={`${d.accountCode} ${d.accountName}`} />
            <Chip variant="outlined" label={readableCode(d.accountType)} />
            <Chip variant="outlined" label={`Normal balance: ${d.normalBalance === 'DEBIT' ? 'debit' : 'credit'}`} />
            <Typography variant="body2" color="text.secondary">{formatDate(d.from)} to {formatDate(d.to)}</Typography>
          </Stack>
          {d.periods.length > 1 && <BalanceChart data={d} />}
          <Table size="small" aria-label="Cumulative balance">
            <TableHead>
              <TableRow>
                <TableCell>Period</TableCell><TableCell align="right">Balance brought in</TableCell><TableCell align="right">Debits</TableCell>
                <TableCell align="right">Credits</TableCell><TableCell align="right">Net movement</TableCell><TableCell align="right">Cumulative balance</TableCell>
                <TableCell align="right">Movement since the first period</TableCell><TableCell />
              </TableRow>
            </TableHead>
            <TableBody>
              {d.periods.map((p) => (
                <TableRow key={`${p.yearNo}-${p.periodNo}`}>
                  <TableCell sx={{ whiteSpace: 'nowrap' }}>{p.periodName}</TableCell>
                  <TableCell align="right">{onSide(p.opening)}</TableCell>
                  <TableCell align="right">{peso(p.debit)}</TableCell>
                  <TableCell align="right">{peso(p.credit)}</TableCell>
                  <TableCell align="right">{onSide(p.net)}</TableCell>
                  <TableCell align="right" sx={{ fontWeight: 600 }}>{onSide(p.cumulative)}</TableCell>
                  <TableCell align="right">{onSide(p.rangeMovement)}</TableCell>
                  <TableCell>
                    <Button size="small" component={Link} to={ledgerLink(d.accountCode, p.startDate, p.endDate, { fund: d.fundCode, orgUnitId: f.orgUnitId || undefined, params: by.params })}>
                      Ledger
                    </Button>
                  </TableCell>
                </TableRow>
              ))}
              {d.periods.length === 0 && <TableRow><TableCell colSpan={8}>No period in the range.</TableCell></TableRow>}
            </TableBody>
            <TableFooter>
              <TableRow>
                <TableCell>Whole range</TableCell><TableCell align="right">{onSide(d.opening)}</TableCell><TableCell align="right">{peso(d.totalDebit)}</TableCell>
                <TableCell align="right">{peso(d.totalCredit)}</TableCell><TableCell align="right">{onSide(d.totalDebit - d.totalCredit)}</TableCell>
                <TableCell align="right">{onSide(d.closing)}</TableCell><TableCell /><TableCell />
              </TableRow>
            </TableFooter>
          </Table>
          <Alert severity="info" variant="outlined" sx={{ mt: 1 }}>
            Balances are shown on their side (Dr or Cr). Revenue and expense accounts return to nil at the closing of each year, so their cumulative balance
            starts again after a year-end close.
          </Alert>
        </>
      )}
    </>
  )
}
