import { Alert, Box, Button, Chip, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { PenaltyAssessment } from '../api/types'
import { ErrorAlert, formatDate, useAction } from '../app/components'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

/** Late-delivery penalty of an approved invoice (TOR 13.13, 13.14): computed, finalized by AP, approved before the voucher. */
export function PenaltyPanel({ invoiceId, editable }: { invoiceId: string; editable: boolean }) {
  const { can } = useSession()
  const a = useQuery({ queryKey: ['ap-penalty', invoiceId], queryFn: () => api<PenaltyAssessment>(`/api/v1/ap/invoices/${invoiceId}/penalty`) })
  const [finalAmount, setFinal] = useState('')
  const [reason, setReason] = useState('')
  const propose = useAction(() => api(`/api/v1/ap/invoices/${invoiceId}/penalty`, { method: 'POST', body: { finalAmount: finalAmount || String(a.data?.computation.computed ?? 0), reason: reason || null } }),
    [['ap-penalty', invoiceId]])
  const c = a.data?.computation
  const p = a.data?.penalty
  if (!c) return <ErrorAlert error={a.error} />
  if (!c.ruleSet) return <Typography variant="body2" color="text.secondary" sx={{ mt: 2 }}>No late-delivery penalty rule is approved (Administration › Configuration).</Typography>
  const open = !p || p.status === 'REJECTED'
  return (
    <Box sx={{ mt: 2 }} aria-label="Late-delivery penalty">
      <Typography variant="subtitle2">Late-delivery penalty</Typography>
      <Typography variant="body2" color="text.secondary">
        {(Number(c.ratePerDay) * 100).toLocaleString('en-PH', { maximumFractionDigits: 4 })}% of the late delivery a day after {c.graceDays} day(s) of grace, at most {peso(c.cap)}
      </Typography>
      <Table size="small" aria-label="Penalty computation">
        <TableHead><TableRow><TableCell>Delivery</TableCell><TableCell>Due</TableCell><TableCell>Delivered</TableCell><TableCell align="right">Days late</TableCell><TableCell align="right">Value</TableCell><TableCell align="right">Penalty</TableCell></TableRow></TableHead>
        <TableBody>
          {c.rows.map((r, k) => (
            <TableRow key={k}><TableCell>{r.iarNo} (DR {r.drNo})</TableCell><TableCell>{formatDate(r.expected)}</TableCell><TableCell>{formatDate(r.delivered)}</TableCell>
              <TableCell align="right">{r.daysLate}</TableCell><TableCell align="right">{peso(r.amount)}</TableCell><TableCell align="right">{peso(r.penalty)}</TableCell></TableRow>
          ))}
        </TableBody>
      </Table>
      <Typography variant="body2" sx={{ mt: 1 }}>Computed penalty <b>{peso(c.computed)}</b>{c.uncapped > c.cap ? ` (capped from ${peso(c.uncapped)})` : ''}</Typography>
      {p && (
        <Stack direction="row" sx={{ gap: 1, alignItems: 'center', mt: 1 }}>
          <Chip size="small" label={p.status.replace('_', ' ').toLowerCase()} color={p.status === 'APPROVED' ? 'success' : p.status === 'REJECTED' ? 'error' : 'warning'} />
          <Typography variant="body2">Final {peso(p.finalAmount)}{p.reason ? ` · ${p.reason}` : ''}{p.decisionReason ? ` · ${p.decisionReason}` : ''}</Typography>
        </Stack>
      )}
      {editable && open && can('ap:invoice:create') && (
        <>
          <ErrorAlert error={propose.error} />
          {c.computed > 0 && !p && <Alert severity="warning" sx={{ my: 1 }}>The voucher can be prepared once the final penalty is approved.</Alert>}
          <Stack direction="row" sx={{ gap: 2, mt: 1, flexWrap: 'wrap' }}>
            <TextField size="small" label="Final penalty" value={finalAmount} placeholder={String(c.computed)} onChange={(e) => setFinal(e.target.value)} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
            <TextField size="small" label="Reason (if it differs)" value={reason} onChange={(e) => setReason(e.target.value)} sx={{ flex: '1 1 240px', minWidth: 0 }} />
            <Button variant="outlined" disabled={propose.isPending} onClick={() => propose.mutate(undefined)}>Submit penalty for approval</Button>
          </Stack>
        </>
      )}
    </Box>
  )
}
