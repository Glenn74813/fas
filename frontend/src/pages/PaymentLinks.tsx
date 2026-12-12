import { Alert, Box, Button, Chip, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { PaymentLink } from '../api/types'
import { ErrorAlert, ReasonDialog, formatDateTime, useAction } from '../app/components'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'
import { PickField } from '../app/PickField'

export const LINK_STATUS: Record<PaymentLink['status'], string> = {
  PENDING: 'Waiting for the customer', PAID: 'Paid and recorded', FAILED: 'Failed', EXPIRED: 'Expired', REFUNDED: 'Refunded', MISMATCH: 'Needs checking',
  REVERSED: 'Reversed by the gateway', WRITTEN_OFF: 'Written off',
}

/** Online payment of a bill (MP 14): a link to the gateway's own page; the payment is recorded when the gateway confirms it. */
export function PaymentLinks({ billId, payable }: { billId: string; payable: boolean }) {
  const { can } = useSession()
  const gateways = useQuery({ queryKey: ['payment-gateways'], queryFn: () => api<{ code: string; name: string }[]>('/api/v1/billing/payment-gateways') })
  const links = useQuery({ queryKey: ['payment-links', billId], queryFn: () => api<PaymentLink[]>(`/api/v1/billing/bills/${billId}/payment-links`) })
  const [gateway, setGateway] = useState('')
  const [refunding, setRefunding] = useState<PaymentLink | null>(null)
  const create = useAction(() => api(`/api/v1/billing/bills/${billId}/payment-links`, { method: 'POST', body: { gateway: gateway || gateways.data?.[0]?.code } }),
    [['payment-links', billId]])
  const refund = useAction(({ link, reason }: { link: PaymentLink; reason: string }) => api(`/api/v1/billing/payment-links/${link.id}/refund`,
    { method: 'POST', body: { reason } }), [['payment-links', billId]])
  if ((gateways.data?.length ?? 0) === 0 && (links.data?.length ?? 0) === 0) return null
  return (
    <Box sx={{ mt: 2 }}>
      <Typography variant="subtitle2" sx={{ mb: 1 }}>Online payment</Typography>
      <ErrorAlert error={create.error ?? links.error} />
      {payable && can('bill:payment:record') && (gateways.data?.length ?? 0) > 0 && (
        <Stack direction="row" sx={{ gap: 1, mb: 1, alignItems: 'center' }}>
          <PickField size="small" label="Gateway" value={gateway || gateways.data![0]!.code} onChange={(e) => setGateway(e.target.value)} sx={{ width: 240 }}>
            {gateways.data!.map((g) => <MenuItem key={g.code} value={g.code}>{g.name}</MenuItem>)}
          </PickField>
          <Button variant="outlined" disabled={create.isPending} onClick={() => create.mutate(undefined)}>Create payment link</Button>
          <Typography variant="caption" color="text.secondary">The customer pays on the gateway's page; no card details reach the FAS.</Typography>
        </Stack>
      )}
      {(links.data?.length ?? 0) > 0 && (
        <Table size="small" aria-label="Payment links">
          <TableHead><TableRow><TableCell>Created</TableCell><TableCell>Gateway reference</TableCell><TableCell align="right">Amount</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {links.data!.map((l) => (
              <TableRow key={l.id}>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(l.createdAt)}</TableCell>
                <TableCell sx={{ fontFamily: 'monospace' }}>{l.providerRef}{l.status === 'PENDING' && l.checkoutUrl && <Typography variant="caption" component="div" sx={{ wordBreak: 'break-all' }}>{l.checkoutUrl}</Typography>}</TableCell>
                <TableCell align="right">{peso(l.amount)}</TableCell>
                <TableCell><Chip size="small" variant="outlined" color={l.status === 'PAID' ? 'success' : l.status === 'MISMATCH' ? 'warning' : 'default'} label={LINK_STATUS[l.status]} />
                  {l.failureReason && <Typography variant="caption" component="div" color="text.secondary">{l.failureReason}</Typography>}
                  {l.pendingAction && <Typography variant="caption" component="div" color="warning.main">{l.pendingAction === 'REFUND' ? 'Refund' : 'Resolution'} waiting for approval</Typography>}</TableCell>
                <TableCell align="right">{l.status === 'PAID' && !l.pendingAction && can('bill:payment:record') && <Button size="small" color="error" onClick={() => setRefunding(l)}>Request refund</Button>}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
      {refunding && <ReasonDialog open title="Request a refund of the online payment" description="Another person approves the refund first; the gateway then refunds the customer and the recorded payment is voided."
        confirmLabel="Request refund" danger busy={refund.isPending} error={refund.error} onClose={() => { refund.reset(); setRefunding(null) }}
        onConfirm={(reason) => refund.mutate({ link: refunding, reason }, { onSuccess: () => setRefunding(null) })} />}
      {links.data?.some((l) => l.status === 'MISMATCH') && <Alert severity="warning" sx={{ mt: 1 }}>A payment needs checking against the gateway's records before anything is recorded.</Alert>}
    </Box>
  )
}
