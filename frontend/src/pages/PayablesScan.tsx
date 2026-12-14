import { Alert, Box, Chip, List, ListItemButton, ListItemText, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useNavigate } from 'react-router'
import { api } from '../api/client'
import type { ApFundReport, ApScanMatch } from '../api/types'
import { ErrorAlert, formatDate, today } from '../app/components'
import { useFundNames } from '../app/names'
import { PickField } from '../app/PickField'
import { peso } from './JournalsPage'

// Payables per fund (TOR 11.2) and barcode capture (TOR 11.10).

const KIND: Record<ApScanMatch['kind'], string> = {
  VOUCHER: 'Voucher', INVOICE: 'Supplier invoice', PAYMENT_REQUEST: 'Request for payment', PURCHASE_ORDER: 'Purchase order', RECEIPT: 'Receipt', CHECK: 'Check',
}

/**
 * A keyboard-wedge scanner types the barcode of a voucher, supplier invoice, request for payment, purchase order, cashier's
 * receipt or check (each found only for users who may see it), then Enter; the document found opens (several found: the user picks one). Typing the number works the same way.
 */
export function ScanField() {
  const navigate = useNavigate()
  const [code, setCode] = useState('')
  const [found, setFound] = useState<ApScanMatch[] | null>(null)
  const [error, setError] = useState<unknown>(null)
  const scan = (c: string) => {
    setError(null)
    api<ApScanMatch[]>(`/api/v1/ap/scan?code=${encodeURIComponent(c)}`).then((m) => {
      setCode('')
      if (m.length === 1) void navigate(m[0]!.link)
      else setFound(m)
    }).catch(setError)
  }
  return (
    <Box sx={{ minWidth: 300 }}>
      <TextField size="small" label="Scan a barcode" value={code} onChange={(e) => setCode(e.target.value)} fullWidth
        onKeyDown={(e) => { if (e.key === 'Enter' && code.trim()) { e.preventDefault(); scan(code.trim()) } }}
        helperText="Voucher, supplier invoice, request for payment, purchase order, receipt or check; or type its number and press Enter"
        slotProps={{ htmlInput: { 'aria-label': 'Scan a barcode', autoComplete: 'off' } }} />
      <ErrorAlert error={error} />
      {found && found.length > 1 && (
        <List dense aria-label="Documents found">
          {found.map((m) => (
            <ListItemButton key={m.kind + m.id} onClick={() => { setFound(null); void navigate(m.link) }}>
              <ListItemText primary={`${KIND[m.kind]} ${m.number}`} secondary={`${m.supplier} · ${formatDate(m.date)}${m.amount == null ? '' : ` · ${peso(m.amount)}`}`} />
            </ListItemButton>
          ))}
        </List>
      )}
    </Box>
  )
}

/** The voucher number as the barcode printed on the voucher. */
export function VoucherBarcode({ dvNo }: { dvNo: string }) {
  const b = useQuery({ queryKey: ['barcode', dvNo], queryFn: () => api<{ text: string; image: string }>(`/api/v1/ap/barcode?text=${encodeURIComponent(dvNo)}`), staleTime: Infinity })
  if (!b.data?.image) return null
  return <Box component="img" src={b.data.image} alt={`Barcode of voucher ${dvNo}`} sx={{ height: 40, display: 'block' }} />
}

/** Fund filter used by the aging and supplier ledger reports. */
export function FundFilter({ value, onChange }: { value: string; onChange: (v: string) => void }) {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<{ code: string; name: string }[]>('/api/v1/org/funds'), staleTime: 60_000 })
  return (
    <PickField size="small" label="Fund" value={value} onChange={(e) => onChange(e.target.value)} sx={{ minWidth: 200 }}>
      <MenuItem value="">All funds</MenuItem>
      {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
    </PickField>
  )
}

export function ByFund() {
  const fundName = useFundNames()
  const [asOf, setAsOf] = useState(today())
  const [from, setFrom] = useState(`${today().slice(0, 7)}-01`)
  const r = useQuery({ queryKey: ['ap-by-fund', asOf, from], queryFn: () => api<ApFundReport>(`/api/v1/ap/reports/by-fund?asOf=${asOf}&from=${from}&to=${asOf}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        <TextField type="date" size="small" label="Period from" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" size="small" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
      </Stack>
      <ErrorAlert error={r.error} />
      <Table size="small" aria-label="Accounts payable by fund">
        <TableHead><TableRow><TableCell>Fund</TableCell><TableCell align="right">Unpaid vouchers</TableCell><TableCell align="right">Unpaid</TableCell><TableCell align="right">0-30 days</TableCell>
          <TableCell align="right">31-60</TableCell><TableCell align="right">61-90</TableCell><TableCell align="right">Over 90</TableCell><TableCell align="right">Approved in period</TableCell>
          <TableCell align="right">Paid in period</TableCell><TableCell align="right">Withheld in period</TableCell></TableRow></TableHead>
        <TableBody>
          {(r.data?.funds ?? []).map((f) => (
            <TableRow key={f.fundCode}><TableCell>{fundName(f.fundCode)}</TableCell><TableCell align="right">{f.unpaidCount}</TableCell><TableCell align="right">{peso(f.unpaid)}</TableCell>
              <TableCell align="right">{peso(f.days0to30)}</TableCell><TableCell align="right">{peso(f.days31to60)}</TableCell><TableCell align="right">{peso(f.days61to90)}</TableCell>
              <TableCell align="right">{peso(f.over90)}</TableCell><TableCell align="right">{peso(f.approvedInPeriod)}</TableCell><TableCell align="right">{peso(f.paidInPeriod)}</TableCell>
              <TableCell align="right">{peso(f.withheldInPeriod)}</TableCell></TableRow>
          ))}
        </TableBody>
      </Table>
      <Typography variant="h6" sx={{ mt: 3 }}>Voucher numbers per fund</Typography>
      <Typography variant="body2" sx={{ mb: 1 }}>Each fund keeps its own number series. A number is taken only when a voucher is submitted, and a disapproved or cancelled voucher keeps its number as void, so there are no gaps.</Typography>
      <Table size="small" aria-label="Voucher number series per fund">
        <TableHead><TableRow><TableCell>Fund</TableCell><TableCell>Series</TableCell><TableCell align="right">Issued</TableCell><TableCell align="right">Void</TableCell><TableCell align="right">First</TableCell><TableCell align="right">Last</TableCell><TableCell>Gaps</TableCell></TableRow></TableHead>
        <TableBody>
          {(r.data?.series ?? []).map((s) => (
            <TableRow key={s.fundCode + s.scope}><TableCell>{fundName(s.fundCode)}</TableCell><TableCell>{s.scope.replaceAll(';', ', ')}</TableCell><TableCell align="right">{s.issued}</TableCell>
              <TableCell align="right">{s.voided}</TableCell><TableCell align="right">{s.first}</TableCell><TableCell align="right">{s.last}</TableCell>
              <TableCell>{s.missing === 0 ? <Chip size="small" color="success" label="none" /> : <Chip size="small" color="error" label={`${s.missing} missing`} />}</TableCell></TableRow>
          ))}
          {r.data?.series.length === 0 && <TableRow><TableCell colSpan={7}>No voucher numbers issued yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {r.data && r.data.series.some((s) => s.missing > 0) && <Alert severity="error" sx={{ mt: 1 }}>A series has missing numbers. Check the series under Numbering.</Alert>}
    </>
  )
}
