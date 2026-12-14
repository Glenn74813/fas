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
import type { Ref, StepSpec, TierSpec, WorkflowDefinition, WorkflowVersion } from '../api/types'
import { LEVEL_FIELDS, compareVersions, levelCells } from './workflowDiff'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { PickField } from '../app/PickField'
import { PermissionField, usePermissions } from '../app/lookups'

export function WorkflowPage() {
  const { can } = useSession()
  const defs = useQuery({ queryKey: ['workflow-definitions'], queryFn: () => api<WorkflowDefinition[]>('/api/v1/workflow/definitions') })
  const [proposing, setProposing] = useState<WorkflowDefinition | null>(null)
  const [deciding, setDeciding] = useState<{ v: WorkflowVersion; approve: boolean } | null>(null)
  const [comparing, setComparing] = useState<WorkflowDefinition | null>(null)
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
                      <Button size="small" color="error" onClick={() => setDeciding({ v, approve: false })}>Disapprove</Button>
                    </>
                  )} />
              ))}
              <Stack direction="row" sx={{ gap: 1 }}>
                {can('wf:definition:manage') && (
                  <Button variant="outlined" onClick={() => setProposing(d)}>Propose a new version</Button>
                )}
                {d.versions.length > 1 && <Button onClick={() => setComparing(d)}>Compare versions</Button>}
              </Stack>
            </AccordionDetails>
          </Accordion>
        )
      })}
      {proposing && <ProposeDialog definition={proposing} onClose={() => setProposing(null)} />}
      {comparing && <CompareDialog definition={comparing} onClose={() => setComparing(null)} />}
      {deciding && (
        <ReasonDialog open title={`${deciding.approve ? 'Approve' : 'Disapprove'} version ${deciding.v.versionNo}`}
          description={deciding.approve ? `From ${deciding.v.effectiveFrom}, new approvals follow these ${deciding.v.steps.length} level(s).` : undefined}
          confirmLabel={deciding.approve ? 'Approve' : 'Disapprove'} danger={!deciding.approve} reasonRequired={!deciding.approve}
          busy={decide.isPending} error={decide.error}
          onClose={() => { decide.reset(); setDeciding(null) }}
          onConfirm={(reason) => decide.mutate({ id: deciding.v.id, approve: deciding.approve, reason }, { onSuccess: () => setDeciding(null) })} />
      )}
    </>
  )
}

function VersionTable({ version, actions }: { version: WorkflowVersion; actions: React.ReactNode }) {
  const permissions = usePermissions().data ?? []
  // what the permission allows, in plain words; the code only while the list is loading
  const allows = (code: string) => permissions.find((p) => p.code === code)?.description ?? code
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
          <TableRow><TableCell>Level</TableCell>{LEVEL_FIELDS.map((f) => <TableCell key={f}>{f}</TableCell>)}</TableRow>
        </TableHead>
        <TableBody>
          {version.steps.map((s) => (
            <TableRow key={s.stepNo}>
              <TableCell>{s.stepNo}</TableCell>
              {levelCells(s, allows).map((c, k) => <TableCell key={k}>{c}</TableCell>)}
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </Stack>
  )
}

const emptyStep = (n: number): StepSpec => ({ stepNo: n, name: '', approverPermission: '', minAmount: null, fundCode: null, slaHours: null, escalationPermission: null, reminderPercent: null, tiers: [] })

/** Two versions of a routing side by side; changed fields are highlighted. */
function CompareDialog({ definition, onClose }: { definition: WorkflowDefinition; onClose: () => void }) {
  const permissions = usePermissions().data ?? []
  const allows = (code: string) => permissions.find((p) => p.code === code)?.description ?? code
  const sorted = [...definition.versions].sort((a, b) => a.versionNo - b.versionNo)
  const inForce = sorted.find((v) => v.inForce)
  const firstV = sorted[0] as WorkflowVersion
  const lastV = sorted[sorted.length - 1] as WorkflowVersion
  const [leftId, setLeftId] = useState(inForce?.id ?? firstV.id)
  const [rightId, setRightId] = useState(sorted.find((v) => v.status === 'PENDING_APPROVAL')?.id ?? lastV.id)
  const left = sorted.find((v) => v.id === leftId) ?? firstV
  const right = sorted.find((v) => v.id === rightId) ?? lastV
  const rows = compareVersions(left, right, allows)
  const label = (v: WorkflowVersion) => `Version ${v.versionNo} · ${formatDate(v.effectiveFrom)} · ${v.inForce ? 'in force' : v.status === 'PENDING_APPROVAL' ? 'pending approval' : v.status === 'APPROVED' ? 'approved' : 'disapproved'}`
  const changed = { bgcolor: 'warning.light' }
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xl">
      <DialogTitle>Compare routing versions: {definition.name}</DialogTitle>
      <DialogContent>
        <Stack direction="row" sx={{ gap: 2, my: 1 }}>
          <PickField label="Left" value={leftId} onChange={(e) => setLeftId(e.target.value)} sx={{ minWidth: 320 }}>
            {sorted.map((v) => <MenuItem key={v.id} value={v.id}>{label(v)}</MenuItem>)}
          </PickField>
          <PickField label="Right" value={rightId} onChange={(e) => setRightId(e.target.value)} sx={{ minWidth: 320 }}>
            {sorted.map((v) => <MenuItem key={v.id} value={v.id}>{label(v)}</MenuItem>)}
          </PickField>
        </Stack>
        {rows.map((r) => (
          <Stack key={r.stepNo} sx={{ mb: 2 }}>
            <Typography variant="subtitle2">Level {r.stepNo}{!r.left ? ' (added)' : !r.right ? ' (removed)' : ''}</Typography>
            <Table size="small">
              <TableHead><TableRow><TableCell sx={{ width: 220 }} /><TableCell>Version {left.versionNo}</TableCell><TableCell>Version {right.versionNo}</TableCell></TableRow></TableHead>
              <TableBody>
                {LEVEL_FIELDS.map((f, k) => (
                  <TableRow key={f}>
                    <TableCell>{f}</TableCell>
                    <TableCell sx={r.changed[k] ? changed : undefined}>{r.left?.[k] ?? '—'}</TableCell>
                    <TableCell sx={r.changed[k] ? changed : undefined}>{r.right?.[k] ?? '—'}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </Stack>
        ))}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

/** The escalation tiers of one level: after so many working hours, notify (again every few hours) or reassign. */
function TiersEditor({ tiers, onChange }: { tiers: TierSpec[]; onChange: (t: TierSpec[]) => void }) {
  const num = (v: string) => (v.trim() === '' ? null : Number(v))
  const update = (i: number, patch: Partial<TierSpec>) => onChange(tiers.map((t, j) => (j === i ? { ...t, ...patch } : t)))
  return (
    <Stack sx={{ pl: 4, gap: 1, width: '100%' }}>
      {tiers.map((t, i) => (
        <Stack key={i} direction="row" sx={{ gap: 1, alignItems: 'center', flexWrap: 'wrap' }}>
          <Typography variant="body2" sx={{ width: 60 }}>Tier {i + 1}</Typography>
          <TextField size="small" label="After working hours" type="number" value={t.afterHours || ''} onChange={(e) => update(i, { afterHours: Number(e.target.value) })} sx={{ maxWidth: 150 }} />
          <PickField size="small" label="Then" value={t.action} onChange={(e) => update(i, { action: e.target.value as TierSpec['action'], repeatHours: e.target.value === 'REASSIGN' ? null : t.repeatHours })} sx={{ minWidth: 140 }}>
            <MenuItem value="NOTIFY">Notify</MenuItem>
            <MenuItem value="REASSIGN">Reassign to</MenuItem>
          </PickField>
          <PermissionField size="small" label="Holders of" value={t.targetPermission ?? ''} onChange={(e) => update(i, { targetPermission: e.target.value || null, targetUserId: null })} sx={{ minWidth: 260, flex: 1 }} />
          {t.action === 'NOTIFY' && (
            <TextField size="small" label="Again every (hours)" type="number" value={t.repeatHours ?? ''} onChange={(e) => update(i, { repeatHours: num(e.target.value) })} sx={{ maxWidth: 160 }} />
          )}
          <IconButton aria-label={`Remove tier ${i + 1}`} onClick={() => onChange(tiers.filter((_, j) => j !== i))}>×</IconButton>
        </Stack>
      ))}
      <Button size="small" sx={{ alignSelf: 'flex-start' }} disabled={tiers.length >= 5}
        onClick={() => onChange([...tiers, { tierNo: tiers.length + 1, afterHours: 0, action: 'NOTIFY', targetPermission: null, targetUserId: null, repeatHours: null }])}>
        Add escalation tier
      </Button>
    </Stack>
  )
}

function ProposeDialog({ definition, onClose }: { definition: WorkflowDefinition; onClose: () => void }) {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const current = definition.versions.find((v) => v.inForce)
  const [steps, setSteps] = useState<StepSpec[]>(current?.steps.map((s) => ({ ...s })) ?? [emptyStep(1)])
  const [effectiveFrom, setEffectiveFrom] = useState(today())
  const [reason, setReason] = useState('')
  const propose = useAction(() => api(`/api/v1/workflow/definitions/${definition.documentType}/versions`, {
    method: 'POST', body: { effectiveFrom, reason, steps: steps.map((s, i) => ({ ...s, stepNo: i + 1, tiers: (s.tiers ?? []).map((t, k) => ({ ...t, tierNo: k + 1 })) })) },
  }), [['workflow-definitions']])
  const update = (i: number, patch: Partial<StepSpec>) => setSteps(steps.map((s, j) => (j === i ? { ...s, ...patch } : s)))
  const num = (v: string) => (v.trim() === '' ? null : Number(v))
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>New routing for {definition.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={propose.error} />
        <Alert severity="info" sx={{ mb: 2 }}>
          Amount thresholds, SLAs and levels are PCSO policy (CL-016). Enter them as approved. SLA hours are working hours of the business calendar (office hours, no weekends or holidays); up to ten levels per document (the baseline matrix uses up to five).
        </Alert>
        {steps.map((s, i) => (
          <Stack key={i} direction="row" sx={{ gap: 1, mb: 2, alignItems: 'center', flexWrap: 'wrap' }}>
            <Typography sx={{ width: 24 }}>{i + 1}</Typography>
            <TextField label="Level name" value={s.name} onChange={(e) => update(i, { name: e.target.value })} />
            <PermissionField label="Who approves" value={s.approverPermission} onChange={(e) => update(i, { approverPermission: e.target.value })} required sx={{ minWidth: 280, flex: 1 }} />
            <TextField label="From amount (optional)" type="number" value={s.minAmount ?? ''} onChange={(e) => update(i, { minAmount: num(e.target.value) })} />
            <PickField label="Fund only" value={s.fundCode ?? ''} onChange={(e) => update(i, { fundCode: e.target.value || null })} sx={{ minWidth: 140 }}>
              <MenuItem value="">All funds</MenuItem>
              {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
            </PickField>
            <TextField label="SLA hours" type="number" value={s.slaHours ?? ''} onChange={(e) => update(i, { slaHours: num(e.target.value) })} sx={{ maxWidth: 110 }} />
            <PermissionField label="Escalates to" blank="Nobody" value={s.escalationPermission ?? ''} onChange={(e) => update(i, { escalationPermission: e.target.value || null })} sx={{ minWidth: 280, flex: 1 }} />
            <TextField label="Remind at % of SLA" type="number" value={s.reminderPercent ?? ''} onChange={(e) => update(i, { reminderPercent: num(e.target.value) })} sx={{ maxWidth: 150 }} />
            <IconButton aria-label={`Remove level ${i + 1}`} disabled={steps.length === 1} onClick={() => setSteps(steps.filter((_, j) => j !== i))}>×</IconButton>
            <TiersEditor tiers={s.tiers ?? []} onChange={(t) => update(i, { tiers: t })} />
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
