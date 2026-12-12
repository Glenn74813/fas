import { Alert, Button, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { Bir2307Certificate, Bir2307Payee } from '../api/types'
import { PrintDialog } from '../app/PrintDocument'
import { ErrorAlert, today } from '../app/components'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'

// BIR Forms 2307 (creditable tax) and 2306 (final tax) withheld at source: the payees of a quarter, each printed in PCSO's approved template.

export function Bir2307Tab() {
  const [year, setYear] = useState(Number(today().slice(0, 4)))
  const [quarter, setQuarter] = useState(Math.floor((Number(today().slice(5, 7)) - 1) / 3) + 1)
  const [form, setForm] = useState<'2307' | '2306'>('2307')
  const [open, setOpen] = useState<string | null>(null)
  const payees = useQuery({ queryKey: ['bir2307-payees', year, quarter, form], queryFn: () => api<Bir2307Payee[]>(`/api/v1/ap/bir-2307/payees?year=${year}&quarter=${quarter}&form=${form}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        <PickField size="small" label="Form" value={form} onChange={(e) => setForm(e.target.value as '2307' | '2306')} sx={{ minWidth: 300 }}>
          <MenuItem value="2307">BIR Form 2307 · creditable tax withheld</MenuItem>
          <MenuItem value="2306">BIR Form 2306 · final tax withheld</MenuItem>
        </PickField>
        <TextField type="number" size="small" label="Year" value={year} onChange={(e) => setYear(Number(e.target.value))} sx={{ width: 110 }} />
        <PickField size="small" label="Quarter" value={quarter} onChange={(e) => setQuarter(Number(e.target.value))}>
          {[1, 2, 3, 4].map((q) => <MenuItem key={q} value={q}>Q{q}</MenuItem>)}
        </PickField>
      </Stack>
      <ErrorAlert error={payees.error} />
      <Table size="small" aria-label="Payees with tax withheld">
        <TableHead><TableRow><TableCell>Payee</TableCell><TableCell>TIN</TableCell><TableCell align="right">Income payments</TableCell><TableCell align="right">Tax withheld</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(payees.data ?? []).map((p) => (
            <TableRow key={p.supplierId}><TableCell>{p.name}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{p.tin}</TableCell>
              <TableCell align="right">{peso(p.incomePayments)}</TableCell><TableCell align="right">{peso(p.taxWithheld)}</TableCell>
              <TableCell align="right"><Button size="small" onClick={() => setOpen(p.supplierId)}>Certificate</Button></TableCell></TableRow>
          ))}
          {payees.data?.length === 0 && <TableRow><TableCell colSpan={5}>No tax was withheld in the quarter.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {open && <CertificateDialog form={form} supplierId={open} year={year} quarter={quarter} onClose={() => setOpen(null)} />}
    </>
  )
}

/**
 * The certificate in PCSO's approved BIR Form 2307 template (Document templates), with what to check before signing
 * it. Each quarter's certificate is its own document, so its reprints are counted separately.
 */
function CertificateDialog({ form, supplierId, year, quarter, onClose }: { form: '2307' | '2306'; supplierId: string; year: number; quarter: number; onClose: () => void }) {
  const c = useQuery({ queryKey: ['bir2307', supplierId, year, quarter], queryFn: () => api<Bir2307Certificate>(`/api/v1/ap/bir-2307/${supplierId}?year=${year}&quarter=${quarter}`) })
  return (
    <PrintDialog type={`BIR_${form}`} docRef={`${supplierId}:${year}-Q${quarter}`} title={`BIR Form ${form}, Q${quarter} ${year}`} onClose={onClose}>
      {(c.data?.notes ?? []).map((n) => <Alert key={n} severity="info" sx={{ mb: 1 }}>{n}</Alert>)}
    </PrintDialog>
  )
}
