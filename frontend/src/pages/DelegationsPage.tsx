import { Button, Card, CardContent, Chip, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { Delegation, User, WorkflowDefinition } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { DOC_TYPES, docLabel } from './TasksPage'
import { PickField } from '../app/PickField'

export function DelegationsPage() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['delegations'], queryFn: () => api<Delegation[]>('/api/v1/workflow/delegations') })
  const users = useQuery({ queryKey: ['users'], queryFn: () => api<User[]>('/api/v1/iam/users'), enabled: can('iam:user:read') })
  // Every workflow document type: the defined workflows when the user may read them (new ones included), else the known list.
  const defs = useQuery({ queryKey: ['workflow-definitions'], queryFn: () => api<WorkflowDefinition[]>('/api/v1/workflow/definitions'), enabled: can('wf:definition:read') })
  const docTypes = defs.data
    ? defs.data.map((d) => ({ type: d.documentType, name: DOC_TYPES.includes(d.documentType) ? docLabel(d.documentType) : d.name })).sort((a, b) => a.name.localeCompare(b.name))
    : DOC_TYPES.map((t) => ({ type: t, name: docLabel(t) }))
  const empty = { delegateUserId: '', documentType: '', validFrom: today(), validTo: '', reason: '' }
  const [form, setForm] = useState(empty)
  const [revoking, setRevoking] = useState<Delegation | null>(null)
  const create = useAction(() => api('/api/v1/workflow/delegations', { method: 'POST', body: { ...form, documentType: form.documentType || null } }), [['delegations']])
  const revoke = useAction(({ id, reason }: { id: string; reason: string }) =>
    api(`/api/v1/workflow/delegations/${id}/revoke`, { method: 'POST', body: { reason } }), [['delegations']])
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  return (
    <>
      <PageHeader title="Delegations"
        subtitle="Lend your approval authority for a period (e.g. leave). The delegate acts in your name; both names are recorded, and neither can approve a document either of you submitted." />
      {can('wf:delegation:create') && (
        <Card variant="outlined" sx={{ mb: 3, maxWidth: 900 }}>
          <CardContent>
            <ErrorAlert error={create.error} />
            <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
              <PickField label="Delegate" value={form.delegateUserId} onChange={set('delegateUserId')} sx={{ minWidth: 220, flex: 1 }}
                helperText={users.data ? undefined : 'The list of users needs the right to view users (Users and access); ask the administrator.'}>
                {(users.data ?? []).filter((u) => u.status === 'ACTIVE').map((u) =>
                  <MenuItem key={u.id} value={u.id}>{u.displayName ?? u.upn}</MenuItem>)}
              </PickField>
              <PickField label="For" value={form.documentType} onChange={set('documentType')} sx={{ minWidth: 260 }}>
                <MenuItem value="">All document types</MenuItem>
                {docTypes.map((t) => <MenuItem key={t.type} value={t.type}>{t.name}</MenuItem>)}
              </PickField>
              <TextField type="date" label="From" value={form.validFrom} onChange={set('validFrom')} slotProps={{ inputLabel: { shrink: true } }} sx={{ maxWidth: 170 }} />
              <TextField type="date" label="Until" value={form.validTo} onChange={set('validTo')} slotProps={{ inputLabel: { shrink: true } }} sx={{ maxWidth: 170 }} required />
              <TextField label="Reason" required value={form.reason} onChange={set('reason')} sx={{ flex: 2, minWidth: 240 }} />
              <Button variant="contained" disabled={create.isPending || !form.delegateUserId || !form.validTo || !form.reason.trim()}
                onClick={() => create.mutate(undefined, { onSuccess: () => setForm(empty) })}>Delegate</Button>
            </Stack>
          </CardContent>
        </Card>
      )}
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Delegations">
        <TableHead>
          <TableRow><TableCell>From</TableCell><TableCell>To</TableCell><TableCell>For</TableCell><TableCell>Period</TableCell><TableCell>Reason</TableCell><TableCell>Status</TableCell><TableCell align="right" /></TableRow>
        </TableHead>
        <TableBody>
          {(list.data ?? []).map((d) => (
            <TableRow key={d.id}>
              <TableCell>{d.delegatorName}</TableCell><TableCell>{d.delegateName}</TableCell>
              <TableCell>{d.documentType ? docLabel(d.documentType) : 'All'}</TableCell>
              <TableCell>{formatDate(d.validFrom)} – {formatDate(d.validTo)}</TableCell>
              <TableCell>{d.reason}</TableCell>
              <TableCell><Chip size="small" label={d.status === 'ACTIVE' ? 'Active' : 'Revoked'} color={d.status === 'ACTIVE' ? 'success' : 'default'} /></TableCell>
              <TableCell align="right">
                {d.status === 'ACTIVE' && (d.mine || can('wf:delegation:manage')) && (
                  <Button size="small" color="error" onClick={() => setRevoking(d)}>Revoke</Button>
                )}
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={7}>No delegations.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {revoking && (
        <ReasonDialog open title="Revoke delegation" confirmLabel="Revoke" danger busy={revoke.isPending} error={revoke.error}
          onClose={() => { revoke.reset(); setRevoking(null) }}
          onConfirm={(reason) => revoke.mutate({ id: revoking.id, reason }, { onSuccess: () => setRevoking(null) })} />
      )}
    </>
  )
}
