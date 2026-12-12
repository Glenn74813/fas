import { Alert, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import { ErrorAlert, formatDate } from '../app/components'
import { useAccountNames } from '../app/AccountField'
import { useFundNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

interface Pcvs { asOf: string; vouchers: { fundCode: string; pcvNo: string; pcvDate: string; payee: string; accountCode: string; amount: number }[]; byAccount: Record<string, number>; total: number }
interface Checks { asOf: string; checks: { bankAccountCode: string; checkNo: string; checkDate: string; payee: string; amount: number; dvNo: string }[];
  byBankAccount: { bankAccountCode: string; glAccountCode: string; fundCode: string; checks: number; amount: number }[]; total: number }

/**
 * Year-end adjustments of the GAM (Vol. I ch. 19) the accountant books by journal entry voucher: petty cash vouchers not
 * yet replenished are recognized as expenses, and checks not yet released are restored to cash.
 */
export function YearEndItems() {
  const { can } = useSession()
  const fundName = useFundNames()
  const accountNames = useAccountNames()
  const [asOf, setAsOf] = useState(`${new Date().getFullYear()}-12-31`)
  const pcvs = useQuery({ queryKey: ['year-end-pcvs', asOf], enabled: can('cash:pcf:manage'), queryFn: () => api<Pcvs>(`/api/v1/cash/petty-cash/unreplenished?asOf=${asOf}`) })
  const checks = useQuery({ queryKey: ['year-end-checks', asOf], enabled: can('chk:check:read'), queryFn: () => api<Checks>(`/api/v1/checks/unreleased?asOf=${asOf}`) })
  if (!can('cash:pcf:manage') && !can('chk:check:read')) {
    return null
  }
  return (
    <>
      <Typography variant="h6" sx={{ mt: 4 }}>Year-end adjustments</Typography>
      <Alert severity="info" sx={{ my: 1 }}>
        Book these by journal entry voucher as of the year-end, and reverse them on the first day of the new year (GAM Vol. I ch. 19).
      </Alert>
      <TextField type="date" size="small" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} sx={{ mb: 2 }} />
      {can('cash:pcf:manage') && (
        <>
          <Typography variant="subtitle1">Petty cash vouchers not yet replenished: Dr the expenses / Cr Petty Cash</Typography>
          <ErrorAlert error={pcvs.error} />
          <Table size="small" aria-label="Unreplenished petty cash vouchers" sx={{ mb: 1 }}>
            <TableHead><TableRow><TableCell>Voucher</TableCell><TableCell>Date</TableCell><TableCell>Payee</TableCell><TableCell>Account</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
            <TableBody>
              {(pcvs.data?.vouchers ?? []).map((v) => (
                <TableRow key={v.pcvNo}><TableCell>{v.pcvNo}</TableCell><TableCell>{formatDate(v.pcvDate)}</TableCell><TableCell>{v.payee}</TableCell>
                  <TableCell><span style={{ fontFamily: 'monospace' }}>{v.accountCode}</span> {accountNames.get(v.accountCode) ?? ''}</TableCell><TableCell align="right">{peso(v.amount)}</TableCell></TableRow>
              ))}
              {pcvs.data?.vouchers.length === 0 && <TableRow><TableCell colSpan={5}>None.</TableCell></TableRow>}
            </TableBody>
          </Table>
          {pcvs.data && pcvs.data.total > 0 && (
            <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', mb: 3 }}>
              {Object.entries(pcvs.data.byAccount).map(([a, n]) => <Typography key={a} variant="body2">Dr {a}: {peso(n)}</Typography>)}
              <Typography variant="body2"><b>Cr Petty Cash: {peso(pcvs.data.total)}</b></Typography>
            </Stack>
          )}
        </>
      )}
      {can('chk:check:read') && (
        <>
          <Typography variant="subtitle1">Checks not yet released: Dr Cash in Bank / Cr Accounts Payable</Typography>
          <ErrorAlert error={checks.error} />
          <Table size="small" aria-label="Unreleased checks" sx={{ mb: 1 }}>
            <TableHead><TableRow><TableCell>Bank account</TableCell><TableCell>Check</TableCell><TableCell>Dated</TableCell><TableCell>Payee</TableCell><TableCell>Voucher</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
            <TableBody>
              {(checks.data?.checks ?? []).map((c) => (
                <TableRow key={c.bankAccountCode + c.checkNo}><TableCell>{c.bankAccountCode}</TableCell><TableCell>{c.checkNo}</TableCell><TableCell>{formatDate(c.checkDate)}</TableCell>
                  <TableCell>{c.payee}</TableCell><TableCell>{c.dvNo}</TableCell><TableCell align="right">{peso(c.amount)}</TableCell></TableRow>
              ))}
              {checks.data?.checks.length === 0 && <TableRow><TableCell colSpan={6}>None.</TableCell></TableRow>}
            </TableBody>
          </Table>
          {(checks.data?.byBankAccount ?? []).map((t) => (
            <Typography key={t.bankAccountCode} variant="body2">Dr {t.glAccountCode} {accountNames.get(t.glAccountCode) ?? ''} ({t.bankAccountCode}, {fundName(t.fundCode)}): {peso(t.amount)} for {t.checks} check(s)</Typography>
          ))}
        </>
      )}
    </>
  )
}
