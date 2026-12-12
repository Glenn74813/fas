import { Alert, Box, Button, MenuItem, Stack, Tab, Table, TableBody, TableCell, TableHead, TableRow, Tabs, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { AccomplishmentReport, CashForecast, Ref } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, today } from '../app/components'
import { useFundNames } from '../app/names'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'

// The accomplishment report of every module (TOR 10.1.14(1)) and the cash-flow forecast with expected receipts (MP-6.2-10).

const PERIODS = [
  { id: 'month', label: 'Month' },
  { id: 'quarter', label: 'Quarter' },
  { id: 'half', label: 'Semester' },
  { id: 'year', label: 'Year' },
  { id: 'custom', label: 'Dates' },
]

/** The first and last day of the month, quarter, half or year containing {@code month} (YYYY-MM). */
export function periodBounds(kind: string, month: string): [string, string] {
  const [y, m] = month.split('-').map(Number) as [number, number]
  const size = kind === 'quarter' ? 3 : kind === 'half' ? 6 : kind === 'year' ? 12 : 1
  const first = Math.floor((m - 1) / size) * size + 1
  const last = first + size - 1
  const end = new Date(Date.UTC(y, last, 0)).getUTCDate()
  const pad = (n: number) => String(n).padStart(2, '0')
  return [`${y}-${pad(first)}-01`, `${y}-${pad(last)}-${pad(end)}`]
}

function useFunds() {
  return useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') }).data ?? []
}

export function ManagementReportsPage() {
  const [params, setParams] = useSearchParams()
  const tab = params.get('tab') === 'forecast' ? 'forecast' : 'accomplishment'
  return (
    <>
      <PageHeader title="Management reports" subtitle="What every module accomplished in a period, and the cash expected to come in and go out." />
      <Tabs value={tab} onChange={(_, v) => setParams(v === 'accomplishment' ? {} : { tab: v })} sx={{ mb: 2 }}>
        <Tab value="accomplishment" label="Accomplishment report" />
        <Tab value="forecast" label="Cash-flow forecast" />
      </Tabs>
      {tab === 'accomplishment' ? <Accomplishment /> : <Forecast />}
    </>
  )
}

function Accomplishment() {
  const fundName = useFundNames()
  const funds = useFunds()
  const [kind, setKind] = useState('month')
  const [month, setMonth] = useState(today().slice(0, 7))
  const [range, setRange] = useState({ from: `${today().slice(0, 8)}01`, to: today() })
  const [fund, setFund] = useState('')
  const [from, to] = kind === 'custom' ? [range.from, range.to] : periodBounds(kind, month)
  const r = useQuery({ queryKey: ['accomplishment', from, to, fund], queryFn: () => api<AccomplishmentReport>(`/api/v1/reports/accomplishment?from=${from}&to=${to}${fund ? `&fund=${fund}` : ''}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <PickField size="small" label="Period" value={kind} onChange={(e) => setKind(e.target.value)} sx={{ minWidth: 140 }}>
          {PERIODS.map((p) => <MenuItem key={p.id} value={p.id}>{p.label}</MenuItem>)}
        </PickField>
        {kind === 'custom' ? (
          <>
            <TextField type="date" size="small" label="From" value={range.from} onChange={(e) => setRange({ ...range, from: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField type="date" size="small" label="To" value={range.to} onChange={(e) => setRange({ ...range, to: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          </>
        ) : <TextField type="month" size="small" label="Containing" value={month} onChange={(e) => setMonth(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />}
        <PickField size="small" label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">All funds</MenuItem>{funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
        </PickField>
        <Button onClick={() => window.print()}>Print</Button>
      </Stack>
      <ErrorAlert error={r.error} />
      {r.data && (
        <>
          <Typography variant="h6">Accomplishment report · {formatDate(r.data.from)} – {formatDate(r.data.to)}{r.data.fundCode ? ` · ${fundName(r.data.fundCode)}` : ''}</Typography>
          <Table size="small" aria-label="Accomplishment report" sx={{ maxWidth: 900 }}>
            <TableHead><TableRow><TableCell>Activity</TableCell><TableCell align="right">Number</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
            <TableBody>
              {r.data.sections.flatMap((s) => [
                <TableRow key={s.area} sx={{ bgcolor: 'action.hover' }}><TableCell colSpan={3} sx={{ fontWeight: 700 }}>{s.area}</TableCell></TableRow>,
                ...s.lines.map((l) => (
                  <TableRow key={s.area + l.item}><TableCell sx={{ pl: 4 }}>{l.item}</TableCell><TableCell align="right">{l.count}</TableCell>
                    <TableCell align="right">{l.amount === null ? '' : peso(l.amount)}</TableCell></TableRow>
                )),
              ])}
            </TableBody>
          </Table>
        </>
      )}
    </>
  )
}

function Forecast() {
  const fundName = useFundNames()
  const funds = useFunds()
  const [fund, setFund] = useState('')
  const [granularity, setGranularity] = useState('WEEK')
  const [periods, setPeriods] = useState('8')
  const r = useQuery({ queryKey: ['cash-forecast', fund, granularity, periods],
    queryFn: () => api<CashForecast>(`/api/v1/reports/cash-forecast?granularity=${granularity}&periods=${periods}${fund ? `&fund=${fund}` : ''}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <PickField size="small" label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">All funds</MenuItem>{funds.map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
        </PickField>
        <PickField size="small" label="By" value={granularity} onChange={(e) => setGranularity(e.target.value)}>
          <MenuItem value="WEEK">Week</MenuItem><MenuItem value="MONTH">Month</MenuItem>
        </PickField>
        <PickField size="small" label="Periods ahead" value={periods} onChange={(e) => setPeriods(e.target.value)}>
          {['4', '8', '12', '26'].map((n) => <MenuItem key={n} value={n}>{n}</MenuItem>)}
        </PickField>
        <Button onClick={() => window.print()}>Print</Button>
      </Stack>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        From the book balance of each fund's bank accounts: receipts expected from open orders of payment, unpaid bills (by due date) and agents' open
        receivables; payments expected for approved vouchers not yet being paid. Overdue items fall in the first period.
      </Typography>
      <ErrorAlert error={r.error} />
      {(r.data?.funds ?? []).map((f) => (
        <Box key={f.fundCode} sx={{ mb: 4 }}>
          <Typography variant="subtitle1">{fundName(f.fundCode)} · bank balance {peso(f.bankBalance)}</Typography>
          {f.firstShortfall && <Alert severity="warning" sx={{ my: 1 }}>Cash runs short in the period starting {formatDate(f.firstShortfall)}.</Alert>}
          <Table size="small" aria-label={`Forecast ${f.fundCode}`}>
            <TableHead><TableRow><TableCell>Period</TableCell><TableCell align="right">Opening</TableCell><TableCell align="right">Receipts expected</TableCell><TableCell align="right">Payments expected</TableCell><TableCell align="right">Closing</TableCell></TableRow></TableHead>
            <TableBody>
              {f.periods.map((p) => (
                <TableRow key={p.from}><TableCell>{formatDate(p.from)} – {formatDate(p.to)}</TableCell><TableCell align="right">{peso(p.opening)}</TableCell>
                  <TableCell align="right">{peso(p.receipts)}</TableCell><TableCell align="right">{peso(p.payments)}</TableCell>
                  <TableCell align="right" sx={{ color: p.closing < 0 ? 'error.main' : undefined, fontWeight: 600 }}>{peso(p.closing)}</TableCell></TableRow>
              ))}
              {(f.receiptsBeyond > 0 || f.paymentsBeyond > 0) && (
                <TableRow><TableCell>Later</TableCell><TableCell /><TableCell align="right">{peso(f.receiptsBeyond)}</TableCell><TableCell align="right">{peso(f.paymentsBeyond)}</TableCell><TableCell /></TableRow>
              )}
            </TableBody>
          </Table>
          <Table size="small" aria-label={`Forecast items ${f.fundCode}`} sx={{ mt: 1 }}>
            <TableHead><TableRow><TableCell>Expected</TableCell><TableCell>In / out</TableCell><TableCell>Source</TableCell><TableCell>Reference</TableCell><TableCell>From / to</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
            <TableBody>
              {f.items.map((i, k) => (
                <TableRow key={k}><TableCell sx={{ color: i.overdue ? 'warning.main' : undefined }}>{formatDate(i.expected)}{i.overdue ? ' (overdue)' : ''}</TableCell>
                  <TableCell>{i.direction === 'IN' ? 'receipt' : 'payment'}</TableCell><TableCell>{i.source}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{i.reference}</TableCell>
                  <TableCell>{i.counterparty}</TableCell><TableCell align="right">{peso(i.amount)}</TableCell></TableRow>
              ))}
              {f.items.length === 0 && <TableRow><TableCell colSpan={6}>Nothing open.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </Box>
      ))}
    </>
  )
}
