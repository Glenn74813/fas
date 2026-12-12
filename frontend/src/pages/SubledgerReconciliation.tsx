import { Alert, Chip, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import { ErrorAlert, formatDate } from '../app/components'
import { peso } from './JournalsPage'
import { useFundNames } from '../app/names'

interface Line { fundCode: string; accountCode: string; accountName: string; records: number; ledger: number; difference: number }
interface Section { code: string; name: string; lines: Line[]; records: number; ledger: number; difference: number; agrees: boolean; basis?: string | null }
interface Reconciliation { asOf: string; sections: Section[]; agrees: boolean }

/** The last day of the month before today, as yyyy-MM-dd. */
function lastMonthEnd(): string {
  const d = new Date()
  const end = new Date(d.getFullYear(), d.getMonth(), 0)
  return `${end.getFullYear()}-${String(end.getMonth() + 1).padStart(2, '0')}-${String(end.getDate()).padStart(2, '0')}`
}

/**
 * Each module's records against the general ledger as of any date, e.g. a month end (GAM Vol. I): agents' and
 * billing receivables, cash advances, payables, the property register, lease liabilities, investments, undeposited
 * collections, inter-branch accounts, cash in bank against outstanding checks, petty cash funds and stock, and the
 * control accounts' postings without a subledger reference.
 */
export function SubledgerReconciliation() {
  const fundName = useFundNames()
  const [asOf, setAsOf] = useState('')
  const rec = useQuery({
    queryKey: ['subledger-reconciliation', asOf],
    queryFn: () => api<Reconciliation>(`/api/v1/reports/subledger-reconciliation${asOf ? `?asOf=${asOf}` : ''}`),
  })
  const r = rec.data
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, alignItems: 'center', mb: 2, flexWrap: 'wrap' }}>
        <TextField type="date" size="small" label="As of the end of" value={asOf} onChange={(e) => setAsOf(e.target.value)}
          slotProps={{ inputLabel: { shrink: true } }} helperText="Leave empty for today" />
        <Chip label="Last month end" onClick={() => setAsOf(lastMonthEnd())} variant="outlined" />
        {asOf && <Chip label="Today" onClick={() => setAsOf('')} variant="outlined" />}
      </Stack>
      <ErrorAlert error={rec.error} />
      {r && (
        <>
          <Alert severity={r.agrees ? 'success' : 'warning'} sx={{ mb: 2 }}>
            {r.agrees ? `Every subsidiary ledger agrees with the general ledger as of ${formatDate(r.asOf)}.`
              : 'Some subsidiary ledgers differ from the general ledger. A difference is a posting the records do not hold (or the other way round), an account shared by two kinds of records, or a balance brought in before the system.'}
          </Alert>
          {r.sections.map((s) => (
            <div key={s.code}>
              <Typography variant="subtitle1" sx={{ mt: 2 }}>{s.name} <Chip size="small" color={s.agrees ? 'success' : 'warning'} label={s.agrees ? 'Agrees' : 'Differs'} sx={{ ml: 1 }} /></Typography>
              {s.basis && <Typography variant="body2" color="text.secondary">{s.basis}</Typography>}
              <Table size="small" aria-label={s.name}>
                <TableHead><TableRow><TableCell>Fund</TableCell><TableCell>Account</TableCell><TableCell align="right">Per records</TableCell><TableCell align="right">Per ledger</TableCell><TableCell align="right">Difference</TableCell></TableRow></TableHead>
                <TableBody>
                  {s.lines.map((l) => (
                    <TableRow key={l.fundCode + l.accountCode}>
                      <TableCell>{fundName(l.fundCode)}</TableCell><TableCell><span style={{ fontFamily: 'monospace' }}>{l.accountCode}</span> {l.accountName}</TableCell>
                      <TableCell align="right">{peso(l.records)}</TableCell><TableCell align="right">{peso(l.ledger)}</TableCell>
                      <TableCell align="right" sx={{ color: l.difference !== 0 ? 'warning.main' : undefined }}>{peso(l.difference)}</TableCell>
                    </TableRow>
                  ))}
                  {s.lines.length === 0 && <TableRow><TableCell colSpan={5}>Nothing held.</TableCell></TableRow>}
                </TableBody>
              </Table>
            </div>
          ))}
        </>
      )}
    </>
  )
}
