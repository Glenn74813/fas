import { Alert, Chip, Table, TableBody, TableCell, TableHead, TableRow, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { api } from '../api/client'
import { ErrorAlert, formatDate } from '../app/components'
import { peso } from './JournalsPage'

interface Line { fundCode: string; accountCode: string; accountName: string; records: number; ledger: number; difference: number }
interface Section { code: string; name: string; lines: Line[]; records: number; ledger: number; difference: number; agrees: boolean }
interface Reconciliation { asOf: string; sections: Section[]; agrees: boolean }

/**
 * Each module's records against the general ledger today (GAM Vol. I): agents' receivables, cash advances, payables,
 * the property register, petty cash funds and stock, and the control accounts' postings without a subledger reference.
 */
export function SubledgerReconciliation() {
  const rec = useQuery({ queryKey: ['subledger-reconciliation'], queryFn: () => api<Reconciliation>('/api/v1/reports/subledger-reconciliation') })
  const r = rec.data
  return (
    <>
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
              <Table size="small" aria-label={s.name}>
                <TableHead><TableRow><TableCell>Fund</TableCell><TableCell>Account</TableCell><TableCell align="right">Per records</TableCell><TableCell align="right">Per ledger</TableCell><TableCell align="right">Difference</TableCell></TableRow></TableHead>
                <TableBody>
                  {s.lines.map((l) => (
                    <TableRow key={l.fundCode + l.accountCode}>
                      <TableCell>{l.fundCode}</TableCell><TableCell><span style={{ fontFamily: 'monospace' }}>{l.accountCode}</span> {l.accountName}</TableCell>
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
