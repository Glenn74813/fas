import { Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableBody, TableCell, TableFooter, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { Ref, UnitNode } from '../api/types'
import { ErrorAlert, formatDate, today, useAction } from '../app/components'
import { ACCOUNTS, AccountField } from '../app/AccountField'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { sided } from './LedgerPage'
import { PickField } from '../app/PickField'

interface Reconciliation {
  asOf: string; dueFromBranches: string; dueToHeadOffice: string; difference: number
  branches: { branchCode: string; branchName: string | null; headOfficeBalance: number; branchBalance: number; difference: number; unmatched: { date: string; journalNo: string; side: string; amount: number; description: string }[] }[]
}

interface Consolidated {
  asOf: string; branches: string[]; totalDebit: number; totalCredit: number; reciprocalDifference: number
  rows: { accountCode: string; accountName: string; accountType: string; headOffice: number; branches: Record<string, number>; elimination: number; consolidated: number }[]
}

const SIDE: Record<string, string> = { HEAD_OFFICE_ONLY: 'head office only', BRANCH_ONLY: 'branch only', BOTH_DIFFER: 'sides differ' }

/** Inter-branch entries, the reciprocal reconciliation and the consolidated trial balance (TOR 1.6, 6.8, 6.9). */
export function InterBranchView() {
  const { can } = useSession()
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const [view, setView] = useState('reconciliation')
  const [asOf, setAsOf] = useState(today())
  const [fund, setFund] = useState('')
  const [posting, setPosting] = useState(false)
  const q = `asOf=${asOf}${fund ? `&fund=${fund}` : ''}`
  const recon = useQuery({ queryKey: ['ib-recon', q], enabled: view === 'reconciliation', queryFn: () => api<Reconciliation>(`/api/v1/accounting/inter-branch/reconciliation?${q}`) })
  const cons = useQuery({ queryKey: ['ib-cons', q], enabled: view === 'consolidated', queryFn: () => api<Consolidated>(`/api/v1/accounting/inter-branch/consolidated-trial-balance?${q}`) })
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
        <PickField size="small" label="Report" value={view} onChange={(e) => setView(e.target.value)} sx={{ minWidth: 300 }}>
          <MenuItem value="reconciliation">Reciprocal accounts reconciliation</MenuItem>
          <MenuItem value="consolidated">Consolidated trial balance</MenuItem>
        </PickField>
        <TextField type="date" size="small" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <PickField size="small" label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 150 }}>
          <MenuItem value="">All</MenuItem>
          {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
        </PickField>
        <Button onClick={() => window.print()}>Print</Button>
        {can('acct:interbranch:post') && <Button variant="contained" onClick={() => setPosting(true)}>Inter-branch entry</Button>}
      </Stack>
      {view === 'reconciliation' && (
        <>
          <ErrorAlert error={recon.error} />
          {recon.data && (
            <>
              <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>Due from branches {recon.data.dueFromBranches} (head office) against due to head office {recon.data.dueToHeadOffice} (each branch).</Typography>
              <Table size="small" aria-label="Reciprocal reconciliation">
                <TableHead><TableRow><TableCell>Branch</TableCell><TableCell align="right">Head office: due from branch</TableCell><TableCell align="right">Branch: due to head office</TableCell><TableCell align="right">Difference</TableCell><TableCell>Entries without a counterpart</TableCell></TableRow></TableHead>
                <TableBody>
                  {recon.data.branches.map((b) => (
                    <TableRow key={b.branchCode}>
                      <TableCell>{b.branchCode} {b.branchName}</TableCell><TableCell align="right">{peso(b.headOfficeBalance)}</TableCell><TableCell align="right">{peso(b.branchBalance)}</TableCell>
                      <TableCell align="right">{b.difference === 0 ? <Chip size="small" color="success" label="agrees" /> : peso(b.difference)}</TableCell>
                      <TableCell>{b.unmatched.map((u, k) => <div key={k}>{formatDate(u.date)} {u.journalNo} · {SIDE[u.side] ?? u.side} · {peso(u.amount)} · {u.description}</div>)}</TableCell>
                    </TableRow>
                  ))}
                  {recon.data.branches.length === 0 && <TableRow><TableCell colSpan={5}>No inter-branch balances.</TableCell></TableRow>}
                </TableBody>
                <TableFooter><TableRow><TableCell colSpan={3}>Total difference</TableCell><TableCell align="right">{peso(recon.data.difference)}</TableCell><TableCell /></TableRow></TableFooter>
              </Table>
            </>
          )}
        </>
      )}
      {view === 'consolidated' && (
        <>
          <ErrorAlert error={cons.error} />
          {cons.data && (
            <>
              {cons.data.reciprocalDifference !== 0 && <Alert severity="warning" sx={{ mb: 1 }}>The reciprocal accounts differ by {peso(cons.data.reciprocalDifference)}; see the reconciliation.</Alert>}
              <Table size="small" aria-label="Consolidated trial balance">
                <TableHead><TableRow><TableCell>Account</TableCell><TableCell align="right">Head office</TableCell>{cons.data.branches.map((b) => <TableCell key={b} align="right">{b}</TableCell>)}<TableCell align="right">Eliminations</TableCell><TableCell align="right">Consolidated</TableCell></TableRow></TableHead>
                <TableBody>
                  {cons.data.rows.map((r) => (
                    <TableRow key={r.accountCode}>
                      <TableCell>{r.accountCode} {r.accountName}</TableCell><TableCell align="right">{sided(r.headOffice)}</TableCell>
                      {cons.data!.branches.map((b) => <TableCell key={b} align="right">{sided(r.branches[b] ?? 0)}</TableCell>)}
                      <TableCell align="right">{r.elimination ? sided(r.elimination) : ''}</TableCell><TableCell align="right">{sided(r.consolidated)}</TableCell>
                    </TableRow>
                  ))}
                </TableBody>
                <TableFooter><TableRow><TableCell colSpan={cons.data.branches.length + 3}>Total</TableCell><TableCell align="right">{peso(cons.data.totalDebit)} Dr / {peso(cons.data.totalCredit)} Cr</TableCell></TableRow></TableFooter>
              </Table>
            </>
          )}
        </>
      )}
      {posting && <EntryDialog onClose={() => setPosting(false)} />}
    </>
  )
}

function EntryDialog({ onClose }: { onClose: () => void }) {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const units = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units') })
  const [f, setF] = useState({ date: today(), fundCode: '', direction: 'HO_TO_BRANCH', headOfficeUnitId: '', branchUnitId: '', headOfficeAccount: '', branchAccount: '', amount: '', description: '' })
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value })
  const save = useAction(() => api<{ journalNo: string }>('/api/v1/accounting/inter-branch/entries', { method: 'POST', body: f }), [['ib-recon'], ['ib-cons']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Inter-branch entry</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        {save.data && <Alert severity="success" sx={{ mb: 1 }}>Posted journal {save.data.journalNo}, both sides.</Alert>}
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <TextField type="date" label="Date" value={f.date} onChange={set('date')} slotProps={{ inputLabel: { shrink: true } }} />
            <PickField label="Fund" value={f.fundCode} onChange={set('fundCode')} sx={{ minWidth: 150 }}>{(funds.data ?? []).map((x) => <MenuItem key={x.code} value={x.code}>{x.name}</MenuItem>)}</PickField>
            <PickField label="Direction" value={f.direction} onChange={set('direction')} sx={{ minWidth: 240 }}>
              <MenuItem value="HO_TO_BRANCH">Head office to branch</MenuItem><MenuItem value="BRANCH_TO_HO">Branch to head office</MenuItem></PickField>
            <TextField label="Amount" value={f.amount} onChange={set('amount')} sx={{ width: 140, minWidth: 140 }} />
          </Stack>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <PickField label="Head-office unit" value={f.headOfficeUnitId} onChange={set('headOfficeUnitId')} sx={{ minWidth: 200 }}>{(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}</PickField>
            <AccountField label="Head-office account" value={f.headOfficeAccount} onChange={(code) => setF({ ...f, headOfficeAccount: code })} rule={ACCOUNTS.entry} size="medium" width={280} asOf={f.date} />
            <PickField label="Branch unit" value={f.branchUnitId} onChange={set('branchUnitId')} sx={{ minWidth: 200 }}>{(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}</PickField>
            <AccountField label="Branch account" value={f.branchAccount} onChange={(code) => setF({ ...f, branchAccount: code })} rule={ACCOUNTS.entry} size="medium" width={280} asOf={f.date} />
          </Stack>
          <TextField label="Description" value={f.description} onChange={set('description')} />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button><Button variant="contained" disabled={save.isPending} onClick={() => save.mutate(undefined)}>Post both sides</Button></DialogActions>
    </Dialog>
  )
}
