import {
  Alert,
  Box,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  IconButton,
  MenuItem,
  Paper,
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
import { api, type Violation } from '../api/client'
import type { ValidationField, ValidationRule, ValidationRulesView, ValidationTarget } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { CHECKS, CONDITIONS, STATUS_LABELS, checksFor, cleanRule, comparableFields, conditionFields, conditionsFor, describeRule, newRule, ruleReady, splitValues } from './validation'
import { PickField } from '../app/PickField'

const KIND_LABELS = { TEXT: 'text', AMOUNT: 'amount', DATE: 'date' }

function fieldLabel(f: ValidationField) {
  return f.line ? `${f.label} (each line)` : f.label
}

export function ValidationRulesPage() {
  const targets = useQuery({ queryKey: ['validation-targets'], queryFn: () => api<ValidationTarget[]>('/api/v1/config/validation/targets') })
  const [selected, setSelected] = useState<string | null>(null)
  const code = selected ?? targets.data?.[0]?.code ?? null

  return (
    <>
      <PageHeader title="Validation rules"
        subtitle="Checks PCSO adds to its records without changing the system. A change of rules is proposed by one person, approved by another, and applies from its effective date." />
      <ErrorAlert error={targets.error} />
      <Table size="small" aria-label="Kinds of record" sx={{ mb: 3 }}>
        <TableHead>
          <TableRow><TableCell>Records</TableCell><TableCell>Rules are applied</TableCell><TableCell align="right">Rules in force</TableCell><TableCell /></TableRow>
        </TableHead>
        <TableBody>
          {(targets.data ?? []).map((t) => (
            <TableRow key={t.code} hover selected={t.code === code} onClick={() => setSelected(t.code)} sx={{ cursor: 'pointer' }}>
              <TableCell>{t.name}</TableCell>
              <TableCell>{t.appliedWhen}</TableCell>
              <TableCell align="right">{t.rulesInForce}</TableCell>
              <TableCell>{t.pending && <Chip size="small" label="Change waiting for approval" color="warning" variant="outlined" />}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {code && <TargetRules key={code} code={code} />}
    </>
  )
}

function TargetRules({ code }: { code: string }) {
  const { can } = useSession()
  const view = useQuery({ queryKey: ['validation-rules', code], queryFn: () => api<ValidationRulesView>(`/api/v1/config/validation/targets/${code}`) })
  const [editing, setEditing] = useState(false)
  const [shown, setShown] = useState<string | null>(null)
  if (view.error) return <ErrorAlert error={view.error} />
  const v = view.data
  if (!v) return null
  const fields = v.target.fields
  const pending = v.versions.some((x) => x.status === 'PENDING_APPROVAL')
  const upcoming = v.versions.filter((x) => x.status === 'APPROVED' && x.effectiveFrom > today()).at(-1)

  return (
    <Paper variant="outlined" sx={{ p: 2 }}>
      <Stack direction="row" sx={{ alignItems: 'center', mb: 1, gap: 2 }}>
        <Typography variant="h6" component="h3" sx={{ flexGrow: 1 }}>{v.target.name}</Typography>
        {can('cfg:config:propose') && (
          <Button variant="contained" disabled={pending} onClick={() => setEditing(true)}>Change rules</Button>
        )}
      </Stack>
      {pending && <Alert severity="info" sx={{ mb: 2 }}>A change is waiting for approval under Approvals; it can be changed again once decided.</Alert>}
      <Typography variant="subtitle2" sx={{ mb: 1 }}>
        {v.inForce.length === 0 ? 'No rules are in force today.' : `In force since ${formatDate(v.inForceFrom)}`}
      </Typography>
      {upcoming && (
        <Alert severity="info" sx={{ mb: 2 }}>
          Approved rules ({upcoming.rules.length}) take effect on {formatDate(upcoming.effectiveFrom)}.
        </Alert>
      )}
      {v.inForce.length > 0 && <RuleTable rules={v.inForce} fields={fields} label={`Rules in force for ${v.target.name}`} />}

      <Typography variant="subtitle2" sx={{ mt: 3, mb: 1 }}>History</Typography>
      <Box sx={{ overflowX: 'auto' }}>
        <Table size="small" aria-label="History of the rules">
          <TableHead>
            <TableRow><TableCell>Status</TableCell><TableCell>In force</TableCell><TableCell align="right">Rules</TableCell>
              <TableCell>Proposed</TableCell><TableCell>Decided</TableCell><TableCell /></TableRow>
          </TableHead>
          <TableBody>
            {v.versions.map((x) => (
              <TableRow key={x.id}>
                <TableCell><Chip size="small" label={STATUS_LABELS[x.status] ?? x.status} color={x.status === 'APPROVED' ? 'success' : x.status === 'PENDING_APPROVAL' ? 'warning' : 'default'} variant="outlined" /></TableCell>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(x.effectiveFrom)}{x.effectiveTo ? ` to ${formatDate(x.effectiveTo)}` : ' onwards'}</TableCell>
                <TableCell align="right">{x.rules.length}</TableCell>
                <TableCell>{x.proposedBy}<Typography variant="body2" color="text.secondary">{x.proposalReason}</Typography></TableCell>
                <TableCell>{x.decidedBy ?? ''}{x.decisionReason && <Typography variant="body2" color="text.secondary">{x.decisionReason}</Typography>}</TableCell>
                <TableCell align="right"><Button size="small" onClick={() => setShown(shown === x.id ? null : x.id)}>{shown === x.id ? 'Hide' : 'Show'}</Button></TableCell>
              </TableRow>
            ))}
            {v.versions.length === 0 && <TableRow><TableCell colSpan={6}>No rules have been proposed yet.</TableCell></TableRow>}
          </TableBody>
        </Table>
      </Box>
      {shown && (() => {
        const x = v.versions.find((y) => y.id === shown)
        return x && <Box sx={{ mt: 2 }}><RuleTable rules={x.rules} fields={fields} label={`Rules from ${formatDate(x.effectiveFrom)}`} /></Box>
      })()}
      {editing && <RuleEditor view={v} onClose={() => setEditing(false)} />}
    </Paper>
  )
}

function RuleTable({ rules, fields, label }: { rules: ValidationRule[]; fields: ValidationField[]; label: string }) {
  return (
    <Table size="small" aria-label={label}>
      <TableHead><TableRow><TableCell>Rule</TableCell><TableCell>Check</TableCell><TableCell>Message shown</TableCell></TableRow></TableHead>
      <TableBody>
        {rules.map((r) => (
          <TableRow key={r.id ?? r.name}>
            <TableCell>{r.name}</TableCell>
            <TableCell>{describeRule(r, fields)}</TableCell>
            <TableCell>{r.message ?? 'The standard message'}</TableCell>
          </TableRow>
        ))}
        {rules.length === 0 && <TableRow><TableCell colSpan={3}>No rules: nothing is checked beyond the system's own rules.</TableCell></TableRow>}
      </TableBody>
    </Table>
  )
}

const compact = { width: 190 }

function RuleEditor({ view, onClose }: { view: ValidationRulesView; onClose: () => void }) {
  const fields = view.target.fields
  const [rules, setRules] = useState<ValidationRule[]>(view.inForce.map((r) => ({ ...r })))
  const [effectiveFrom, setEffectiveFrom] = useState(today())
  const [reason, setReason] = useState('')
  const [sample, setSample] = useState<Record<string, string>>({})
  const [trial, setTrial] = useState<Violation[] | null>(null)
  const set = (i: number, r: Partial<ValidationRule>) => { setRules(rules.map((x, j) => (j === i ? { ...x, ...r } : x))); setTrial(null) }
  const code = view.target.code
  const propose = useAction(() => api(`/api/v1/config/validation/targets/${code}/proposals`, {
    method: 'POST', body: { rules: rules.map(cleanRule), effectiveFrom, reason },
  }), [['validation-rules', code], ['validation-targets']])
  const tryRules = useAction(() => {
    const values: Record<string, string> = {}
    const line: Record<string, string> = {}
    for (const f of fields) {
      const value = sample[f.key]
      if (value != null && value !== '') (f.line ? line : values)[f.key] = value
    }
    return api<Violation[]>(`/api/v1/config/validation/targets/${code}/trial`, {
      method: 'POST', body: { rules: rules.map(cleanRule), values, lines: [line] },
    })
  }, [])
  const ready = rules.every(ruleReady) && reason.trim().length > 0

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>Change the rules for {view.target.name}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={propose.error} />
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          The whole list below replaces the rules in force from its effective date. A blank value passes every check except “is required”.
        </Typography>
        <Stack sx={{ gap: 1.5 }}>
          {rules.map((r, i) => {
            const field = fields.find((f) => f.key === r.field)
            const needs = CHECKS[r.check]?.needs
            const condFields = conditionFields(fields, r.field)
            const condField = fields.find((f) => f.key === r.when?.field)
            return (
              <Paper key={i} variant="outlined" sx={{ p: 1.5 }}>
                <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 1, alignItems: 'center' }}>
                  <TextField size="small" label="Rule name" value={r.name} onChange={(e) => set(i, { name: e.target.value })} sx={compact} />
                  <PickField size="small" label="Field" value={r.field} sx={compact}
                    onChange={(e) => {
                      const f = fields.find((x) => x.key === e.target.value)
                      set(i, { field: e.target.value, check: checksFor(f?.kind).includes(r.check) ? r.check : 'REQUIRED', when: null })
                    }}>
                    {fields.map((f) => <MenuItem key={f.key} value={f.key}>{fieldLabel(f)}</MenuItem>)}
                  </PickField>
                  <PickField size="small" label="Check" value={r.check} onChange={(e) => set(i, { check: e.target.value, values: null, otherField: null })} sx={compact}>
                    {checksFor(field?.kind).map((c) => <MenuItem key={c} value={c}>{CHECKS[c]?.label}</MenuItem>)}
                  </PickField>
                  {(needs === 'number' || needs === 'whole') && (
                    <TextField size="small" type="number" label={needs === 'whole' ? (r.check === 'MAX_AGE_DAYS' ? 'Days' : 'Characters') : 'Amount'}
                      value={r.number ?? ''} onChange={(e) => set(i, { number: e.target.value === '' ? null : Number(e.target.value) })} sx={{ width: 130 }} />
                  )}
                  {needs === 'text' && (
                    <TextField size="small" label="Format (regular expression)" value={r.text ?? ''} onChange={(e) => set(i, { text: e.target.value })}
                      sx={compact} helperText="e.g. \d{3}-\d{3}-\d{3}" />
                  )}
                  {needs === 'values' && (
                    <TextField size="small" label={r.check === 'STARTS_WITH' ? 'Beginnings, separated by commas' : 'Values, separated by commas'}
                      defaultValue={(r.values ?? []).join(', ')}
                      onBlur={(e) => set(i, { values: splitValues(e.target.value) })} sx={compact} />
                  )}
                  {needs === 'range' && (
                    <>
                      <TextField size="small" label="From" value={r.values?.[0] ?? ''} sx={{ width: 150 }}
                        onChange={(e) => set(i, { values: [e.target.value, r.values?.[1] ?? ''] })} />
                      <TextField size="small" label="To" value={r.values?.[1] ?? ''} sx={{ width: 150 }}
                        onChange={(e) => set(i, { values: [r.values?.[0] ?? '', e.target.value] })} />
                    </>
                  )}
                  {needs === 'field' && (
                    <PickField size="small" label="Compared with" value={r.otherField ?? ''} sx={compact}
                      onChange={(e) => set(i, { otherField: e.target.value || null })}>
                      {comparableFields(fields, r.field, !!field?.line).map((f) => <MenuItem key={f.key} value={f.key}>{fieldLabel(f)}</MenuItem>)}
                    </PickField>
                  )}
                  <IconButton aria-label={`Remove rule ${i + 1}`} onClick={() => setRules(rules.filter((_, j) => j !== i))} size="small">✕</IconButton>
                </Stack>
                <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 1, alignItems: 'center', mt: 1 }}>
                  <PickField size="small" label="Only when" value={r.when?.field ?? ''} sx={compact}
                    slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}
                    onChange={(e) => set(i, { when: e.target.value ? { field: e.target.value, op: 'IS', values: [] } : null })}>
                    <MenuItem value="">Always</MenuItem>
                    {condFields.map((f) => <MenuItem key={f.key} value={f.key}>{fieldLabel(f)}</MenuItem>)}
                  </PickField>
                  {r.when && (
                    <PickField size="small" label="Condition" value={r.when.op} sx={compact}
                      onChange={(e) => set(i, { when: { ...r.when!, op: e.target.value, values: [], otherField: null } })}>
                      {conditionsFor(condField?.kind).map((c) => <MenuItem key={c} value={c}>{CONDITIONS[c]?.label}</MenuItem>)}
                    </PickField>
                  )}
                  {r.when && CONDITIONS[r.when.op]?.input === 'range' && (
                    <>
                      <TextField size="small" label="From" value={r.when.values?.[0] ?? ''} sx={{ width: 150 }}
                        onChange={(e) => set(i, { when: { ...r.when!, values: [e.target.value, r.when!.values?.[1] ?? ''] } })} />
                      <TextField size="small" label="To" value={r.when.values?.[1] ?? ''} sx={{ width: 150 }}
                        onChange={(e) => set(i, { when: { ...r.when!, values: [r.when!.values?.[0] ?? '', e.target.value] } })} />
                    </>
                  )}
                  {r.when && CONDITIONS[r.when.op]?.input === 'field' && (
                    <PickField size="small" label="Compared with" value={r.when.otherField ?? ''} sx={compact}
                      onChange={(e) => set(i, { when: { ...r.when!, otherField: e.target.value || null } })}>
                      {comparableFields(fields, r.when.field, !!field?.line).map((f) => <MenuItem key={f.key} value={f.key}>{fieldLabel(f)}</MenuItem>)}
                    </PickField>
                  )}
                  {r.when && CONDITIONS[r.when.op]?.values && !CONDITIONS[r.when.op]?.input && (
                    <TextField size="small" label={condField?.kind === 'AMOUNT' && r.when.op !== 'IS' && r.when.op !== 'IS_NOT' ? 'Amount' : 'Values, separated by commas'}
                      defaultValue={(r.when.values ?? []).join(', ')} sx={compact}
                      onBlur={(e) => set(i, { when: { ...r.when!, values: splitValues(e.target.value) } })} />
                  )}
                  <TextField size="small" label="Message (optional)" value={r.message ?? ''} onChange={(e) => set(i, { message: e.target.value })}
                    sx={{ width: 320 }} placeholder="The standard message" slotProps={{ inputLabel: { shrink: true } }} />
                </Stack>
              </Paper>
            )
          })}
          <Box><Button onClick={() => setRules([...rules, newRule(fields)])}>Add a rule</Button></Box>
        </Stack>

        <Typography variant="subtitle2" sx={{ mt: 3 }}>Try the rules</Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>Type sample values (one line); nothing is saved. Dates as YYYY-MM-DD.</Typography>
        {[false, true].map((line) => fields.some((f) => f.line === line) && (
          <Stack key={String(line)} direction="row" sx={{ flexWrap: 'wrap', gap: 1, alignItems: 'center', mb: 1 }}>
            <Typography variant="body2" sx={{ width: 90 }}>{line ? 'One line' : 'The record'}</Typography>
            {fields.filter((f) => f.line === line).map((f) => (
              <TextField key={f.key} size="small" label={f.label} value={sample[f.key] ?? ''} sx={compact}
                placeholder={KIND_LABELS[f.kind]} slotProps={{ inputLabel: { shrink: true } }}
                onChange={(e) => { setSample({ ...sample, [f.key]: e.target.value }); setTrial(null) }} />
            ))}
          </Stack>
        ))}
        <Box sx={{ mt: 1 }}>
          <Button variant="outlined" disabled={tryRules.isPending || !rules.every(ruleReady)}
            onClick={() => tryRules.mutate(undefined, { onSuccess: (v) => setTrial(v) })}>Try</Button>
        </Box>
        <ErrorAlert error={tryRules.error} />
        {trial && (trial.length === 0
          ? <Alert severity="success" sx={{ mt: 1 }}>The sample passes every rule.</Alert>
          : <Alert severity="warning" sx={{ mt: 1 }}>{trial.map((t, k) => <div key={k}>{t.message}</div>)}</Alert>)}

        <Stack direction="row" sx={{ gap: 2, mt: 3, flexWrap: 'wrap' }}>
          <TextField size="small" type="date" label="Effective from" value={effectiveFrom} onChange={(e) => setEffectiveFrom(e.target.value)}
            slotProps={{ inputLabel: { shrink: true } }} sx={compact} />
          <TextField size="small" label="Reason and authority" value={reason} onChange={(e) => setReason(e.target.value)} sx={{ width: 420 }}
            placeholder="e.g. Office memorandum no." slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={propose.isPending || !ready}
          onClick={() => propose.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}
