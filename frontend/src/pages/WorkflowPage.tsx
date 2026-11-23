import {
  Accordion,
  AccordionDetails,
  AccordionSummary,
  Alert,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  IconButton,
  MenuItem,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { Ref, StepSpec, WorkflowDefinition, WorkflowVersion } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, today, useAction } from '../app/components'
import { useSession } from '../app/session'

export function WorkflowPage() {
  const { can } = useSession()
  const defs = useQuery({ queryKey: ['workflow-definitions'], queryFn: () => api<WorkflowDefinition[]>('/api/v1/workflow/definitions') })
  const [proposing, setProposing] = useState<WorkflowDefinition | null>(null)
  const [deciding, setDeciding] = useState<{ v: WorkflowVersion; approve: boolean } | null>(null)
  const decide = useAction(({ id, approve, reason }: { id: string; approve: boolean; reason: string }) =>
    api(`/api/v1/workflow/versions/${id}/${approve ? 'approve' : 'reject'}`, { method: 'POST', body: approve ? { comment: reason } : { reason } }),
    [['workflow-definitions']])
  return (
    <>
      <PageHeader title="Approval workflows"
        subtitle="Who approves what, in how many levels, above which amounts and within what time. A change takes effect only after a second person approves it; approvals already running keep the routing they started with." />
      <ErrorAlert error={defs.error} />
      {(defs.data ?? []).map((d) => {
        const inForce = d.versions.find((v) => v.inForce)
        return (
          <Accordion key={d.documentType} variant="outlined" disableGutters>
            <AccordionSummary>
              <Stack direction="row" sx={{ gap: 2, alignItems: 'center', width: '100%' }}>
                <Typography sx={{ fontWeight: 600, minWidth: 220 }}>{d.name}</Typography>
                <Typography variant="body2" color="text.secondary" sx={{ flexGrow: 1 }}>
                  {inForce ? `Version ${inForce.versionNo}: ${inForce.steps.length} level(s)` : 'No version in force'}
                </Typography>
                {d.versions.some((v) => v.status === 'PENDING_APPROVAL') && <Chip size="small" color="warning" label="Change pending" />}
              </Stack>
            </AccordionSummary>
            <AccordionDetails>
              {d.description && <Typography variant="body2" sx={{ mb: 2 }}>{d.description}</Typography>}
              {d.versions.map((v) => (
                <VersionTable key={v.id} version={v}
                  actions={v.status === 'PENDING_APPROVAL' && can('wf:definition:approve') && (
                    <>
                      <Button size="small" onClick={() => setDeciding({ v, approve: true })}>Approve</Button>
                      <Button size="small" color="error" onClick={() => setDeciding({ v, approve: false })}>Reject</Button>
                    </>
                  )} />
              ))}
              {can('wf:definition:manage') && (
                <Button variant="outlined" onClick={() => setProposing(d)}>Propose a new version</Button>
              )}
            </AccordionDetails>
          </Accordion>
        )
      })}
      {proposing && <ProposeDialog definition={proposing} onClose={() => setProposing(null)} />}
      {deciding && (
        <ReasonDialog open title={`${deciding.approve ? 'Approve' : 'Reject'} version ${deciding.v.versionNo}`}
          description={deciding.approve ? `From ${deciding.v.effectiveFrom}, new approvals follow these ${deciding.v.steps.length} level(s).` : undefined}
          confirmLabel={deciding.approve ? 'Approve' : 'Reject'} danger={!deciding.approve} reasonRequired={!deciding.approve}
          busy={decide.isPending} error={decide.error}
          onClose={() => { decide.reset(); setDeciding(null) }}
          onConfirm={(reason) => decide.mutate({ id: deciding.v.id, approve: deciding.approve, reason }, { onSuccess: () => setDeciding(null) })} />
      )}
    </>
  )
}

function VersionTable({ version, actions }: { version: WorkflowVersion; actions: React.ReactNode }) {
  return (
    <Stack sx={{ mb: 2 }}>
      <Stack direction="row" sx={{ gap: 1, alignItems: 'center', mb: 1 }}>
        <Typography variant="subtitle2">Version {version.versionNo} · effective {formatDate(version.effectiveFrom)}</Typography>
        <Chip size="small" label={version.inForce ? 'IN FORCE' : version.status.replace('_', ' ')}
          color={version.inForce ? 'success' : version.status === 'PENDING_APPROVAL' ? 'warning' : 'default'} />
        <Typography variant="body2" color="text.secondary" sx={{ flexGrow: 1 }}>{version.proposalReason}</Typography>
        {actions}
      </Stack>
      <Table size="small">
        <TableHead>
          <TableRow><TableCell>Level</TableCell><TableCell>Name</TableCell><TableCell>Approver permission</TableCell><TableCell>From amount</TableCell><TableCell>Fund only</TableCell><TableCell>SLA</TableCell><TableCell>Escalates to</TableCell></TableRow>
        </TableHead>
        <TableBody>
          {version.steps.map((s) => (
            <TableRow key={s.stepNo}>
              <TableCell>{s.stepNo}</TableCell><TableCell>{s.name}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{s.approverPermission}</TableCell>
              <TableCell>{s.minAmount ?? 'any'}</TableCell><TableCell>{s.fundCode ?? 'all'}</TableCell>
              <TableCell>{s.slaHours ? `${s.slaHours} h` : '—'}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{s.escalationPermission ?? '—'}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </Stack>
  )
}

const emptyStep = (n: number): StepSpec => ({ stepNo: n, name: '', approverPermission: '', minAmount: null, fundCode: null, slaHours: null, escalationPermission: null })

function ProposeDialog({ definition, onClose }: { definition: WorkflowDefinition; onClose: () => void }) {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const current = definition.versions.find((v) => v.inForce)
  const [steps, setSteps] = useState<StepSpec[]>(current?.steps.map((s) => ({ ...s })) ?? [emptyStep(1)])
  const [effectiveFrom, setEffectiveFrom] = useState(today())
  const [reason, setReason] = useState('')
  const propose = useAction(() => api(`/api/v1/workflow/definitions/${definition.documentType}/versions`, {
    method: 'POST', body: { effectiveFrom, reason, steps: steps.map((s, i) => ({ ...s, stepNo: i + 1 })) },
  }), [['workflow-definitions']])
  const update = (i: number, patch: Partial<StepSpec>) => setSteps(steps.map((s, j) => (j === i ? { ...s, ...patch } : s)))
  const num = (v: string) => (v.trim() === '' ? null : Number(v))
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>New routing for {definition.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={propose.error} />
        <Alert severity="info" sx={{ mb: 2 }}>
          Amount thresholds, SLAs and levels are PCSO policy (CL-016). Enter them as approved; nothing here is pre-filled from assumptions.
        </Alert>
        {steps.map((s, i) => (
          <Stack key={i} direction="row" sx={{ gap: 1, mb: 1, alignItems: 'center' }}>
            <Typography sx={{ width: 24 }}>{i + 1}</Typography>
            <TextField label="Level name" value={s.name} onChange={(e) => update(i, { name: e.target.value })} />
            <TextField label="Approver permission" value={s.approverPermission} onChange={(e) => update(i, { approverPermission: e.target.value })} />
            <TextField label="From amount (optional)" type="number" value={s.minAmount ?? ''} onChange={(e) => update(i, { minAmount: num(e.target.value) })} />
            <TextField select label="Fund only" value={s.fundCode ?? ''} onChange={(e) => update(i, { fundCode: e.target.value || null })} sx={{ minWidth: 140 }}>
              <MenuItem value="">All funds</MenuItem>
              {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
            </TextField>
            <TextField label="SLA hours" type="number" value={s.slaHours ?? ''} onChange={(e) => update(i, { slaHours: num(e.target.value) })} sx={{ maxWidth: 110 }} />
            <TextField label="Escalation permission" value={s.escalationPermission ?? ''} onChange={(e) => update(i, { escalationPermission: e.target.value || null })} />
            <IconButton aria-label={`Remove level ${i + 1}`} disabled={steps.length === 1} onClick={() => setSteps(steps.filter((_, j) => j !== i))}>×</IconButton>
          </Stack>
        ))}
        <Button disabled={steps.length >= 10} onClick={() => setSteps([...steps, emptyStep(steps.length + 1)])}>Add level</Button>
        <Stack direction="row" sx={{ gap: 2, mt: 2 }}>
          <TextField type="date" label="Effective from" value={effectiveFrom} onChange={(e) => setEffectiveFrom(e.target.value)}
            slotProps={{ inputLabel: { shrink: true } }} sx={{ maxWidth: 200 }} />
          <TextField label="Reason and authority" required value={reason} onChange={(e) => setReason(e.target.value)} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={propose.isPending || !reason.trim()} onClick={() => propose.mutate(undefined, { onSuccess: onClose })}>
          Submit for approval
        </Button>
      </DialogActions>
    </Dialog>
  )
}
