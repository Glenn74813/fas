import { Alert, Button, Chip, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { AuditEvent, ChainResult } from '../api/types'
import { ErrorAlert, PageHeader, useAction } from '../app/components'
import { CoaReports } from '../app/PrintDocument'
import { useSession } from '../app/session'

export function AuditPage() {
  const { can } = useSession()
  const [filter, setFilter] = useState({ module: '', action: '', objectId: '' })
  const [applied, setApplied] = useState(filter)
  const params = new URLSearchParams(Object.entries(applied).filter(([, v]) => v !== '')).toString()
  const events = useQuery({ queryKey: ['audit', params], queryFn: () => api<AuditEvent[]>(`/api/v1/audit/events?${params}`) })
  const verify = useAction(() => api<ChainResult>('/api/v1/audit/verify'), [])
  const set = (k: keyof typeof filter) => (e: { target: { value: string } }) => setFilter({ ...filter, [k]: e.target.value })

  return (
    <>
      <PageHeader title="Audit log" subtitle="Append-only and hash-chained. Your searches are recorded too."
        actions={can('aud:audit:verify') && <Button variant="outlined" onClick={() => verify.mutate(undefined)} disabled={verify.isPending}>Verify integrity</Button>} />
      <CoaReports title="Print the audit trail" reports={[{ type: 'AUDIT_TRAIL', label: 'Audit trail (activity log)', dates: 'period' }]} />
      <ErrorAlert error={verify.error} />
      {verify.data && (
        <Alert severity={verify.data.intact ? 'success' : 'error'} sx={{ mb: 2 }}>
          {verify.data.intact
            ? `Chain intact: ${verify.data.eventsChecked} events verified.`
            : `TAMPERING DETECTED at event ${verify.data.firstBrokenSeq}: ${verify.data.problem}`}
        </Alert>
      )}
      <Stack direction="row" sx={{ gap: 2, mb: 2, maxWidth: 800 }}>
        <TextField label="Module" value={filter.module} onChange={set('module')} />
        <TextField label="Action" value={filter.action} onChange={set('action')} />
        <TextField label="Object ID" value={filter.objectId} onChange={set('objectId')} />
        <Button variant="contained" onClick={() => setApplied(filter)}>Search</Button>
      </Stack>
      <ErrorAlert error={events.error} />
      <Table size="small" aria-label="Audit events">
        <TableHead>
          <TableRow><TableCell>#</TableCell><TableCell>When</TableCell><TableCell>Who</TableCell><TableCell>Module</TableCell><TableCell>Action</TableCell><TableCell>Object</TableCell><TableCell>Outcome</TableCell><TableCell>Reason</TableCell></TableRow>
        </TableHead>
        <TableBody>
          {(events.data ?? []).map((e) => (
            <TableRow key={e.seq} selected={e.alert}>
              <TableCell>{e.seq}</TableCell>
              <TableCell>{new Date(e.occurredAt).toLocaleString()}</TableCell>
              <TableCell>{e.actorName ?? '—'}{e.clientIp ? ` (${e.clientIp})` : ''}</TableCell>
              <TableCell>{e.module}{e.submodule ? `/${e.submodule}` : ''}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{e.action}</TableCell>
              <TableCell>{e.objectType ? `${e.objectType} ${e.objectId?.slice(0, 8) ?? ''}` : ''}</TableCell>
              <TableCell>
                <Chip size="small" label={e.outcome}
                  color={e.outcome === 'SUCCESS' ? 'default' : e.outcome === 'DENIED' ? 'warning' : 'error'} />
              </TableCell>
              <TableCell>{e.reason ?? ''}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </>
  )
}
