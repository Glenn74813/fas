import {
  Alert,
  Autocomplete,
  Box,
  Button,
  Checkbox,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  IconButton,
  MenuItem,
  Stack,
  Switch,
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
import type { Agent } from '../api/types'
import { AccountField, AccountsField } from '../app/AccountField'
import { HistoryButton } from '../app/DocumentHistory'
import { PickField } from '../app/PickField'
import { PrintDialog } from '../app/PrintDocument'
import { SupportingDocuments } from '../app/SupportingDocuments'
import { ErrorAlert, ReasonDialog, formatDate, readableCode, today, useAction } from '../app/components'
import { EmployeeField, FundCodeField, UnitIdField } from '../app/lookups'
import { useFundNames } from '../app/names'
import { useSession } from '../app/session'
import { peso } from './JournalsPage'

// --- the policy, as the setting ar.writeoff-policy holds it (Increment 160) ---

export interface DocKind { code: string; name: string }
export interface Ground { code: string; name: string; documents: string[]; maxAmount?: number | null }
export interface TypeRule { type: string; enabled: boolean; minAgeYears: number; minAgeDays: number; dormantYears: number; grounds: string[]; accounts: string[] }
export interface Band { upTo?: number | null; authority: string; external: boolean; steps: string[] }
export interface Policy { basis: string; residualLimit?: number | null; method: string; documentKinds: DocKind[]; grounds: Ground[]; types: TypeRule[]; bands: Band[] }

interface PolicyVersion { value: string; effectiveFrom: string; effectiveTo: string | null; versionId: string; reason: string; approvedAt: string | null }
interface PolicyView {
  current: string | null; versionId: string | null; effectiveFrom: string | null; placeholder: string; placeholderNote: string
  history: PolicyVersion[]; types: string[]; grounds: string[]; thresholdSetting: number | null
}
interface Evaluation {
  qualifies: boolean; total: number; problems: string[]; missingDocuments: string[]; requiredDocuments: string[]
  bandNo: number | null; authority: string | null; external: boolean | null; steps: string[]; method: string | null
}

export const TYPE_LABEL: Record<string, string> = { AGENT: 'Agents', EMPLOYEE: 'Officers and employees', CUSTOMER: 'Billing customers', OTHER: 'Other debtors' }
export const GROUND_LABEL: Record<string, string> = {
  PRESCRIBED: 'Prescribed claim', DECEASED: 'Debtor deceased', INSOLVENT: 'Debtor insolvent', CANNOT_LOCATE: 'Debtor cannot be located',
  NO_DOCUMENTS: 'Records lost', UNECONOMICAL: 'Uneconomical to collect',
}
const ALL_TYPES = ['AGENT', 'EMPLOYEE', 'CUSTOMER', 'OTHER']
const ALL_GROUNDS = Object.keys(GROUND_LABEL)

/** Reads a stored policy into the form, filling what an older version left out so every field shows. */
export function toForm(json: string): Policy {
  const raw = JSON.parse(json) as Partial<Policy>
  const types = ALL_TYPES.map((t) => {
    const r = (raw.types ?? []).find((x) => x.type === t)
    return { type: t, enabled: r?.enabled ?? false, minAgeYears: r?.minAgeYears ?? 0, minAgeDays: r?.minAgeDays ?? 0, dormantYears: r?.dormantYears ?? 0,
      grounds: r?.grounds ?? [], accounts: r?.accounts ?? [] }
  })
  return { basis: raw.basis ?? '', residualLimit: raw.residualLimit ?? null, method: raw.method ?? 'ALLOWANCE', documentKinds: raw.documentKinds ?? [],
    grounds: (raw.grounds ?? []).map((g) => ({ ...g, documents: g.documents ?? [] })), types, bands: (raw.bands ?? []).map((b) => ({ ...b, steps: b.steps ?? [], external: b.external ?? false })) }
}

/** The form as the setting's value: compact, without empty optional parts (the setting holds at most 4,000 characters). */
export function toValue(p: Policy): string {
  const out: Record<string, unknown> = { basis: p.basis.trim(), method: p.method }
  if (p.residualLimit !== null && p.residualLimit !== undefined && String(p.residualLimit) !== '') out.residualLimit = Number(p.residualLimit)
  out.documentKinds = p.documentKinds.map((d) => ({ code: d.code.trim().toUpperCase(), name: d.name.trim() }))
  out.grounds = p.grounds.map((g) => {
    const r: Record<string, unknown> = { code: g.code, name: g.name.trim(), documents: g.documents }
    if (g.maxAmount !== null && g.maxAmount !== undefined && String(g.maxAmount) !== '') r.maxAmount = Number(g.maxAmount)
    return r
  })
  out.types = p.types.map((t) => ({ type: t.type, enabled: t.enabled, minAgeYears: Number(t.minAgeYears), minAgeDays: Number(t.minAgeDays),
    dormantYears: Number(t.dormantYears), grounds: t.grounds, accounts: t.type === 'AGENT' ? [] : t.accounts }))
  out.bands = p.bands.map((b) => {
    const r: Record<string, unknown> = { authority: b.authority.trim(), external: b.external, steps: b.steps }
    if (b.upTo !== null && b.upTo !== undefined && String(b.upTo) !== '') r.upTo = Number(b.upTo)
    return r
  })
  return JSON.stringify(out)
}

/** Plain checks made while typing, before the server's full check (which also looks up the accounts). */
export function formProblems(p: Policy): string[] {
  const out: string[] = []
  if (!p.basis.trim()) out.push('Say what the policy is based on (the circular or board resolution).')
  const codes = p.documentKinds.map((d) => d.code.trim().toUpperCase())
  if (codes.some((c, i) => c && codes.indexOf(c) !== i)) out.push('Two documents have the same code.')
  if (p.documentKinds.some((d) => !d.code.trim() || !d.name.trim())) out.push('Each document needs a short code and a name.')
  if (p.grounds.length === 0) out.push('Describe at least one ground.')
  const un = p.grounds.find((g) => g.code === 'UNECONOMICAL')
  if (un && !(Number(un.maxAmount) > 0)) out.push('Give the largest amount that is uneconomical to collect.')
  for (const t of p.types.filter((x) => x.enabled)) {
    if (t.grounds.length === 0) out.push(`Choose at least one ground for ${TYPE_LABEL[t.type]?.toLowerCase()}.`)
    if (t.type !== 'AGENT' && t.accounts.length === 0) out.push(`Choose the receivable accounts for ${TYPE_LABEL[t.type]?.toLowerCase()}.`)
  }
  if (p.bands.length === 0) out.push('Give at least one amount band.')
  p.bands.forEach((b, i) => {
    const last = i === p.bands.length - 1
    const open = b.upTo === null || b.upTo === undefined || String(b.upTo) === ''
    if (last && !open) out.push('Leave the upper limit of the last band empty, so every amount has an approving authority.')
    if (!last && open) out.push(`Band ${i + 1} needs an upper limit (only the last band has none).`)
    if (!b.authority.trim()) out.push(`Band ${i + 1} needs its approving authority.`)
    if (b.steps.length === 0) out.push(`Band ${i + 1} needs at least one approval level.`)
    const prev = p.bands[i - 1]
    if (i > 0 && !open && prev && Number(b.upTo) <= Number(prev.upTo)) out.push('List the bands from the smallest amount up.')
  })
  return out
}

export function WriteOffPolicyTab() {
  const { can } = useSession()
  const view = useQuery({ queryKey: ['write-off-policy'], queryFn: () => api<PolicyView>('/api/v1/ar/write-off-policy') })
  const [form, setForm] = useState<Policy | null>(null)
  const [serverProblems, setServerProblems] = useState<string[] | null>(null)
  const [proposing, setProposing] = useState(false)
  const v = view.data
  const check = useAction((value: string) => api<string[]>('/api/v1/ar/write-off-policy/validate', { method: 'POST', body: { value } }), [])
  if (!v) return <ErrorAlert error={view.error} />
  const shown = form ?? (v.current ? toForm(v.current) : null)
  const editing = form !== null
  return (
    <>
      <Alert severity="info" sx={{ mb: 2 }}>
        The write-off policy decides which receivables may be written off, the documents each ground needs, who approves each amount and how the
        write-off is booked. A change takes effect only after a second person approves it (Approvals), from the date chosen; earlier write-offs keep the
        version they were decided under.
      </Alert>
      <ErrorAlert error={view.error} />
      <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        {v.current ? <Chip color="success" label={`Approved version in force since ${formatDate(v.effectiveFrom)}`} />
          : <Chip color="warning" label="No policy approved yet: write-offs of dormant receivables cannot be requested" />}
        {!editing && v.current && <Button variant="contained" onClick={() => { setForm(toForm(v.current!)); setServerProblems(null) }}>Copy current and edit</Button>}
        {!editing && <Button onClick={() => { setForm(toForm(v.placeholder)); setServerProblems(null) }}>Start from the COA Circular 2016-005 placeholder</Button>}
        {editing && <Button onClick={() => setForm(null)}>Discard changes</Button>}
      </Stack>
      {!v.current && !editing && <Alert severity="warning" sx={{ mb: 2 }}>{v.placeholderNote}</Alert>}
      {shown && <PolicyForm policy={shown} onChange={editing ? (p) => { setForm(p); setServerProblems(null) } : undefined} thresholdSetting={v.thresholdSetting} />}
      {editing && form && (
        <Box sx={{ mt: 2 }}>
          <FormChecks problems={[...formProblems(form), ...(serverProblems ?? [])]} checked={serverProblems !== null} />
          <Stack direction="row" sx={{ gap: 1, mt: 1 }}>
            <Button variant="outlined" disabled={check.isPending} onClick={() => check.mutate(toValue(form), { onSuccess: (p) => setServerProblems(p) })}>Check the policy</Button>
            {can('cfg:config:propose') && (
              <Button variant="contained" disabled={formProblems(form).length > 0 || (serverProblems?.length ?? 0) > 0} onClick={() => setProposing(true)}>
                Propose for approval…
              </Button>
            )}
          </Stack>
          {!can('cfg:config:propose') && <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>Only a configuration maker may propose the change; you can still check and preview it.</Typography>}
          <ErrorAlert error={check.error} />
        </Box>
      )}
      {shown && <PreviewPanel policy={shown} value={editing && form ? toValue(form) : null} />}
      {proposing && form && <ProposeDialog value={toValue(form)} onClose={() => setProposing(false)} onDone={() => { setProposing(false); setForm(null) }} />}
      <Typography variant="subtitle1" sx={{ mt: 3 }}>Approved versions</Typography>
      <Table size="small" aria-label="Approved write-off policy versions">
        <TableHead><TableRow><TableCell>Effective from</TableCell><TableCell>Until</TableCell><TableCell>Reason and authority</TableCell><TableCell>Approved</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {v.history.slice().reverse().map((h) => (
            <TableRow key={h.versionId}>
              <TableCell>{formatDate(h.effectiveFrom)}</TableCell><TableCell>{h.effectiveTo ? formatDate(h.effectiveTo) : 'open'}</TableCell>
              <TableCell>{h.reason}</TableCell><TableCell>{h.approvedAt ? formatDate(h.approvedAt.slice(0, 10)) : ''}</TableCell>
              <TableCell align="right"><Button size="small" onClick={() => { setForm(toForm(h.value)); setServerProblems(null) }}>Copy and edit</Button></TableCell>
            </TableRow>
          ))}
          {v.history.length === 0 && <TableRow><TableCell colSpan={5}>None yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}

function FormChecks({ problems, checked }: { problems: string[]; checked: boolean }) {
  if (problems.length === 0) return checked ? <Alert severity="success">The policy passes every check.</Alert> : null
  return (
    <Alert severity="warning">
      <Typography variant="body2" sx={{ fontWeight: 600 }}>Correct these before proposing:</Typography>
      <ul style={{ margin: 0, paddingLeft: 18 }}>{problems.map((p) => <li key={p}>{p}</li>)}</ul>
    </Alert>
  )
}

function num(v: unknown): string {
  return v === null || v === undefined ? '' : String(v)
}

/** The policy as a form: read-only unless {@code onChange} is given. */
export function PolicyForm({ policy: p, onChange, thresholdSetting }: { policy: Policy; onChange?: (p: Policy) => void; thresholdSetting: number | null }) {
  const ro = !onChange
  const set = (patch: Partial<Policy>) => onChange?.({ ...p, ...patch })
  const kindName = (code: string) => p.documentKinds.find((d) => d.code === code)?.name ?? code
  const groundOptions = p.grounds.map((g) => g.code)
  return (
    <Stack sx={{ gap: 2 }}>
      <Typography variant="subtitle1">General</Typography>
      <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
        <TextField label="Based on" value={p.basis} onChange={(e) => set({ basis: e.target.value })} disabled={ro} sx={{ flex: 3, minWidth: 320 }} multiline
          helperText="The circular, law or board resolution the policy follows" />
        <PickField label="Booked" value={p.method} onChange={(e) => set({ method: e.target.value })} disabled={ro} sx={{ flex: 1, minWidth: 260 }}>
          <MenuItem value="ALLOWANCE">Against the allowance for impairment</MenuItem>
          <MenuItem value="DIRECT">Directly as an expense</MenuItem>
        </PickField>
        <TextField label="Residual balance limit (pesos)" value={num(p.residualLimit)} disabled={ro} sx={{ flex: 1, minWidth: 220 }}
          onChange={(e) => set({ residualLimit: e.target.value === '' ? null : (e.target.value as unknown as number) })} slotProps={{ htmlInput: { inputMode: 'decimal' } }}
          helperText={`Small leftover agent balances written off as rounding. Empty: the write-off threshold setting applies${thresholdSetting !== null ? ` (now ${peso(thresholdSetting)})` : ''}.`} />
      </Stack>

      <Typography variant="subtitle1">Documents</Typography>
      <Table size="small" aria-label="Documents">
        <TableHead><TableRow><TableCell sx={{ width: 140 }}>Code</TableCell><TableCell>Name (as filed with the request)</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {p.documentKinds.map((d, i) => (
            <TableRow key={i}>
              <TableCell><TextField size="small" value={d.code} disabled={ro} slotProps={{ htmlInput: { 'aria-label': `Document ${i + 1} code`, maxLength: 20 } }}
                onChange={(e) => set({ documentKinds: p.documentKinds.map((x, j) => (j === i ? { ...x, code: e.target.value.toUpperCase() } : x)) })} /></TableCell>
              <TableCell><TextField size="small" fullWidth value={d.name} disabled={ro} slotProps={{ htmlInput: { 'aria-label': `Document ${i + 1} name`, maxLength: 200 } }}
                onChange={(e) => set({ documentKinds: p.documentKinds.map((x, j) => (j === i ? { ...x, name: e.target.value } : x)) })} /></TableCell>
              <TableCell align="right">{!ro && <IconButton size="small" aria-label={`Remove document ${i + 1}`} onClick={() => set({ documentKinds: p.documentKinds.filter((_, j) => j !== i),
                grounds: p.grounds.map((g) => ({ ...g, documents: g.documents.filter((c) => c !== d.code) })) })}>✕</IconButton>}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {!ro && <Box><Button size="small" onClick={() => set({ documentKinds: [...p.documentKinds, { code: '', name: '' }] })}>Add a document</Button></Box>}

      <Typography variant="subtitle1">Grounds and the documents each needs</Typography>
      <Table size="small" aria-label="Grounds">
        <TableHead><TableRow><TableCell>Ground</TableCell><TableCell>Described as</TableCell><TableCell>Documents required</TableCell><TableCell>Largest amount</TableCell></TableRow></TableHead>
        <TableBody>
          {ALL_GROUNDS.map((code) => {
            const g = p.grounds.find((x) => x.code === code)
            const update = (patch: Partial<Ground>) => set({ grounds: p.grounds.map((x) => (x.code === code ? { ...x, ...patch } : x)) })
            return (
              <TableRow key={code}>
                <TableCell>
                  <FormControlLabel label={GROUND_LABEL[code]} control={<Checkbox checked={!!g} disabled={ro} onChange={(e) => set(e.target.checked
                    ? { grounds: [...p.grounds, { code, name: GROUND_LABEL[code] ?? code, documents: [], maxAmount: code === 'UNECONOMICAL' ? 5000 : null }] }
                    : { grounds: p.grounds.filter((x) => x.code !== code), types: p.types.map((t) => ({ ...t, grounds: t.grounds.filter((x) => x !== code) })) })} />} />
                </TableCell>
                <TableCell>{g && <TextField size="small" fullWidth value={g.name} disabled={ro} onChange={(e) => update({ name: e.target.value })}
                  slotProps={{ htmlInput: { 'aria-label': `${GROUND_LABEL[code]} description` } }} />}</TableCell>
                <TableCell sx={{ minWidth: 280 }}>{g && (
                  <Autocomplete multiple size="small" options={p.documentKinds.map((d) => d.code)} value={g.documents} disabled={ro} getOptionLabel={kindName}
                    onChange={(_, vals) => update({ documents: vals })} renderInput={(params) => <TextField {...params} label="Documents" />} />
                )}</TableCell>
                <TableCell sx={{ width: 160 }}>{g && code === 'UNECONOMICAL' && <TextField size="small" label="Pesos" value={num(g.maxAmount)} disabled={ro}
                  onChange={(e) => update({ maxAmount: e.target.value as unknown as number })} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />}</TableCell>
              </TableRow>
            )
          })}
        </TableBody>
      </Table>

      <Typography variant="subtitle1">Who may be written off</Typography>
      <Table size="small" aria-label="Eligibility by kind of debtor">
        <TableHead><TableRow><TableCell>Debtor</TableCell><TableCell>Allowed</TableCell><TableCell>Age at least</TableCell><TableCell>No movement for</TableCell><TableCell>Grounds</TableCell><TableCell>Receivable accounts</TableCell></TableRow></TableHead>
        <TableBody>
          {p.types.map((t, i) => {
            const update = (patch: Partial<TypeRule>) => set({ types: p.types.map((x, j) => (j === i ? { ...x, ...patch } : x)) })
            return (
              <TableRow key={t.type}>
                <TableCell>{TYPE_LABEL[t.type]}</TableCell>
                <TableCell><Switch checked={t.enabled} disabled={ro} onChange={(e) => update({ enabled: e.target.checked })} slotProps={{ input: { 'aria-label': `${TYPE_LABEL[t.type]} allowed` } }} /></TableCell>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>
                  <TextField size="small" label="Years" value={num(t.minAgeYears)} disabled={ro || !t.enabled} sx={{ width: 80, mr: 1 }} onChange={(e) => update({ minAgeYears: e.target.value as unknown as number })} />
                  <TextField size="small" label="Days" value={num(t.minAgeDays)} disabled={ro || !t.enabled} sx={{ width: 80 }} onChange={(e) => update({ minAgeDays: e.target.value as unknown as number })} />
                </TableCell>
                <TableCell><TextField size="small" label="Years" value={num(t.dormantYears)} disabled={ro || !t.enabled} sx={{ width: 90 }} onChange={(e) => update({ dormantYears: e.target.value as unknown as number })} /></TableCell>
                <TableCell sx={{ minWidth: 240 }}>
                  <Autocomplete multiple size="small" options={groundOptions} value={t.grounds.filter((g) => groundOptions.includes(g))} disabled={ro || !t.enabled}
                    getOptionLabel={(c) => GROUND_LABEL[c] ?? c} onChange={(_, vals) => update({ grounds: vals })} renderInput={(params) => <TextField {...params} label="Grounds" />} />
                </TableCell>
                <TableCell>
                  {t.type === 'AGENT' ? <Typography variant="body2" color="text.secondary">From the posting rules (Sales, receivable from agents)</Typography>
                    : <AccountsField value={t.accounts.join(', ')} disabled={ro || !t.enabled} rule={{ types: ['ASSET'] }} label="Accounts" ariaLabel={`${TYPE_LABEL[t.type]} accounts`}
                      onChange={(codes) => update({ accounts: codes.split(',').map((c) => c.trim()).filter(Boolean) })} />}
                </TableCell>
              </TableRow>
            )
          })}
        </TableBody>
      </Table>

      <Typography variant="subtitle1">Amount bands and approving authority</Typography>
      <Table size="small" aria-label="Amount bands">
        <TableHead><TableRow><TableCell>Up to (pesos)</TableCell><TableCell>Approving authority</TableCell><TableCell>Outside PCSO (COA)</TableCell><TableCell>Approval levels inside PCSO, in order</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {p.bands.map((b, i) => {
            const update = (patch: Partial<Band>) => set({ bands: p.bands.map((x, j) => (j === i ? { ...x, ...patch } : x)) })
            return (
              <TableRow key={i}>
                <TableCell sx={{ width: 170 }}><TextField size="small" value={num(b.upTo)} disabled={ro} placeholder={i === p.bands.length - 1 ? 'no limit' : ''}
                  onChange={(e) => update({ upTo: e.target.value === '' ? null : (e.target.value as unknown as number) })} slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `Band ${i + 1} up to` } }} /></TableCell>
                <TableCell><TextField size="small" fullWidth value={b.authority} disabled={ro} onChange={(e) => update({ authority: e.target.value })} slotProps={{ htmlInput: { 'aria-label': `Band ${i + 1} authority` } }} /></TableCell>
                <TableCell><Checkbox checked={b.external} disabled={ro} onChange={(e) => update({ external: e.target.checked })} slotProps={{ input: { 'aria-label': `Band ${i + 1} outside PCSO` } }} /></TableCell>
                <TableCell sx={{ minWidth: 320 }}>
                  <Autocomplete multiple freeSolo size="small" options={['AR Supervisor review', 'Chief Accountant certification', 'Legal review', 'General Manager approval']}
                    value={b.steps} disabled={ro} onChange={(_, vals) => update({ steps: vals.map(String) })} renderInput={(params) => <TextField {...params} label="Levels" />} />
                </TableCell>
                <TableCell align="right">{!ro && <IconButton size="small" aria-label={`Remove band ${i + 1}`} onClick={() => set({ bands: p.bands.filter((_, j) => j !== i) })}>✕</IconButton>}</TableCell>
              </TableRow>
            )
          })}
        </TableBody>
      </Table>
      {!ro && <Box><Button size="small" onClick={() => set({ bands: [...p.bands, { upTo: null, authority: '', external: true, steps: [] }] })}>Add a band</Button></Box>}
      <Typography variant="body2" color="text.secondary">
        The levels of each band must exist in the approval route “Write-off of receivables” (Administration › Workflows), whose steps start at the same amounts;
        a request is refused when the route has fewer levels than its band names.
      </Typography>
    </Stack>
  )
}

/** Whether a sample receivable qualifies under the policy in the form (or the approved one). */
function PreviewPanel({ policy, value }: { policy: Policy; value: string | null }) {
  const [s, setS] = useState({ type: 'OTHER', ground: policy.grounds[0]?.code ?? 'PRESCRIBED', amount: '5000', incurredOn: '2012-01-15', lastMovementOn: '2014-06-30', account: '', documents: [] as string[] })
  const preview = useAction(() => api<Evaluation>('/api/v1/ar/write-off-policy/preview', { method: 'POST', body: { value, ...s, lastMovementOn: s.lastMovementOn || null, account: s.account || null, asOf: today() } }), [])
  const e = preview.data
  const rule = policy.types.find((t) => t.type === s.type)
  return (
    <Box sx={{ mt: 3, p: 2, border: '1px solid', borderColor: 'divider', borderRadius: 1 }}>
      <Typography variant="subtitle1">Try a sample receivable</Typography>
      <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', mt: 1 }}>
        <PickField label="Debtor" value={s.type} onChange={(ev) => setS({ ...s, type: ev.target.value })} sx={{ width: 200 }}>
          {ALL_TYPES.map((t) => <MenuItem key={t} value={t}>{TYPE_LABEL[t]}</MenuItem>)}
        </PickField>
        <PickField label="Ground" value={s.ground} onChange={(ev) => setS({ ...s, ground: ev.target.value })} sx={{ width: 220 }}>
          {ALL_GROUNDS.map((g) => <MenuItem key={g} value={g}>{GROUND_LABEL[g]}</MenuItem>)}
        </PickField>
        <TextField label="Amount" value={s.amount} onChange={(ev) => setS({ ...s, amount: ev.target.value })} sx={{ width: 140 }} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
        <TextField type="date" label="Arose on" value={s.incurredOn} onChange={(ev) => setS({ ...s, incurredOn: ev.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="Last movement" value={s.lastMovementOn} onChange={(ev) => setS({ ...s, lastMovementOn: ev.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
        {s.type !== 'AGENT' && (
          <PickField label="Account" value={s.account} onChange={(ev) => setS({ ...s, account: ev.target.value })} sx={{ width: 160 }}>
            {(rule?.accounts ?? []).map((a) => <MenuItem key={a} value={a}>{a}</MenuItem>)}
          </PickField>
        )}
        <Autocomplete multiple size="small" options={policy.documentKinds.map((d) => d.name)} value={s.documents} onChange={(_, vals) => setS({ ...s, documents: vals })}
          sx={{ minWidth: 300 }} renderInput={(params) => <TextField {...params} label="Documents filed" />} />
        <Button variant="outlined" onClick={() => preview.mutate(undefined)} disabled={preview.isPending}>Check the sample</Button>
      </Stack>
      <ErrorAlert error={preview.error} />
      {e && <EvaluationResult e={e} />}
    </Box>
  )
}

function EvaluationResult({ e }: { e: Evaluation }) {
  return (
    <Box sx={{ mt: 1 }}>
      <Alert severity={e.qualifies ? 'success' : 'warning'}>
        {e.qualifies ? 'It qualifies for write-off.' : 'It does not qualify yet:'}
        {(e.problems.length > 0 || e.missingDocuments.length > 0) && (
          <ul style={{ margin: 0, paddingLeft: 18 }}>
            {e.problems.map((p) => <li key={p}>{p}</li>)}
            {e.missingDocuments.map((d) => <li key={d}>Missing document: {d}</li>)}
          </ul>
        )}
      </Alert>
      {e.bandNo && (
        <Typography variant="body2" sx={{ mt: 1 }}>
          Band {e.bandNo}: approved by <b>{e.authority}</b>{e.external ? ' (outside PCSO: the COA decision is recorded before posting)' : ''}; levels inside PCSO: {e.steps.join(' → ')}.
          {e.method && ` Booked ${e.method === 'DIRECT' ? 'directly as an expense' : 'against the allowance for impairment'}.`}
        </Typography>
      )}
    </Box>
  )
}

function ProposeDialog({ value, onClose, onDone }: { value: string; onClose: () => void; onDone: () => void }) {
  const [from, setFrom] = useState(today())
  const [reason, setReason] = useState('')
  const propose = useAction(() => api('/api/v1/config/versions', { method: 'POST', body: { key: 'ar.writeoff-policy', value, effectiveFrom: from, reason } }),
    [['write-off-policy'], ['config-versions']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Propose the write-off policy</DialogTitle>
      <DialogContent>
        <ErrorAlert error={propose.error} />
        {value.length > 4000 && <Alert severity="error" sx={{ mb: 1 }}>The policy is too long to keep ({value.length} of 4,000 characters); shorten the names.</Alert>}
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField type="date" label="Takes effect on" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }}
            helperText="After the version now in force; approved history is never rewritten" />
          <TextField label="Reason and authority" value={reason} onChange={(e) => setReason(e.target.value)} multiline minRows={2} required
            helperText="e.g. Board Resolution No. ___, s. 2026; COA Circular No. 2016-005" />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={propose.isPending || !reason.trim() || value.length > 4000} onClick={() => propose.mutate(undefined, { onSuccess: onDone })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

// --- write-off requests ---

interface RequestLine { lineNo: number; reference: string; description: string | null; fundCode: string; category: string | null; accountCode: string; incurredOn: string; lastMovementOn: string | null; amount: number }
interface Recovery { id: string; amount: number; recoveredOn: string; receiptRef: string; note: string | null; status: string; journalId: string | null; requestedAt: string }
interface WriteOffRequest {
  id: string; requestNo: string; debtorType: string; partyRef: string; partyName: string; office: string; ground: string; groundName: string; reason: string
  amount: number; status: string; method: string | null; bandNo: number | null; bandAuthority: string | null; bandExternal: boolean | null; lastCheck: string | null
  refusedAt: string | null; externalRef: string | null; externalDate: string | null; journalId: string | null; postedOn: string | null; recoveredAmount: number
  requestedAt: string; submittedAt: string | null; decidedAt: string | null; decisionNote: string | null; lines: RequestLine[]; recoveries: Recovery[]; check: Evaluation | null
}
interface Report {
  from: string; to: string; totalWrittenOff: number; totalRecovered: number
  writtenOff: { id: string; requestNo: string; debtorType: string; partyName: string; ground: string; postedOn: string; authority: string | null; externalRef: string | null; amount: number; recovered: number; outstanding: number }[]
  recovered: { id: string; requestNo: string; partyName: string; recoveredOn: string; receiptRef: string; amount: number }[]
}

const STATUS_COLOR: Record<string, 'default' | 'success' | 'warning' | 'error' | 'info'> = {
  DRAFT: 'default', PENDING: 'warning', AWAITING_COA: 'info', POSTED: 'success', REJECTED: 'error', COA_DENIED: 'error', WITHDRAWN: 'default',
}
const STATUS_LABEL: Record<string, string> = { AWAITING_COA: 'Waiting for COA', COA_DENIED: 'Denied by COA' }

export function WriteOffRequestsTab() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['write-off-requests'], queryFn: () => api<WriteOffRequest[]>('/api/v1/ar/write-off-requests') })
  const [creating, setCreating] = useState(false)
  const [open, setOpen] = useState<string | null>(null)
  return (
    <>
      <Alert severity="info" sx={{ mb: 2 }}>
        Write-off of dormant receivables under the approved write-off policy (COA Circular No. 2016-005): draft the request, file the documents its
        ground needs, and submit. It goes through the approval levels of its amount band; when the band's authority is COA, the Chief Accountant records
        COA's decision before it is posted. Small leftover agent balances are written off from the agent's ledger instead.
      </Alert>
      <Stack direction="row" sx={{ gap: 1, mb: 2 }}>
        {can('ar:writeoff:request') && <Button variant="contained" onClick={() => setCreating(true)}>New write-off request</Button>}
      </Stack>
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Write-off requests">
        <TableHead><TableRow><TableCell>Request</TableCell><TableCell>Debtor</TableCell><TableCell>Ground</TableCell><TableCell align="right">Amount</TableCell><TableCell>Approving authority</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((r) => (
            <TableRow key={r.id}>
              <TableCell>{r.requestNo}<br /><Typography variant="caption">{formatDate(r.requestedAt.slice(0, 10))}</Typography></TableCell>
              <TableCell>{r.partyName}<br /><Typography variant="caption">{TYPE_LABEL[r.debtorType]} · {r.partyRef}</Typography></TableCell>
              <TableCell>{r.groundName}</TableCell>
              <TableCell align="right">{peso(r.amount)}{r.recoveredAmount > 0 && <><br /><Typography variant="caption">recovered {peso(r.recoveredAmount)}</Typography></>}</TableCell>
              <TableCell>{r.bandAuthority ?? '—'}</TableCell>
              <TableCell>
                <Chip size="small" color={STATUS_COLOR[r.status] ?? 'default'} label={STATUS_LABEL[r.status] ?? readableCode(r.status)} />
                {r.status === 'DRAFT' && r.lastCheck && <Chip size="small" color="error" variant="outlined" label="refused: documents or rules missing" sx={{ ml: 1 }} />}
              </TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                <Button size="small" onClick={() => setOpen(r.id)}>Open</Button>
                <HistoryButton types={['AR_WRITE_OFF_REQUEST']} refs={[r.id, r.requestNo]} title={`Write-off request ${r.requestNo}`} />
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={7}>No write-off requests yet.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <WriteOffReport />
      {creating && <NewRequestDialog onClose={() => setCreating(false)} onCreated={(id) => { setCreating(false); setOpen(id) }} />}
      {open && <RequestDialog id={open} onClose={() => setOpen(null)} />}
    </>
  )
}

interface LineDraft { reference: string; description: string; fundCode: string; accountCode: string; incurredOn: string; lastMovementOn: string; amount: string }

function NewRequestDialog({ onClose, onCreated }: { onClose: () => void; onCreated: (id: string) => void }) {
  const agents = useQuery({ queryKey: ['agents', ''], queryFn: () => api<Agent[]>('/api/v1/ar/agents') })
  const policy = useQuery({ queryKey: ['write-off-policy'], queryFn: () => api<PolicyView>('/api/v1/ar/write-off-policy') })
  const current = policy.data?.current ? toForm(policy.data.current) : null
  const [f, setF] = useState({ debtorType: 'AGENT', agentId: '', partyRef: '', partyName: '', orgUnitId: '', ground: '', reason: '' })
  const [lines, setLines] = useState<LineDraft[]>([{ reference: '', description: '', fundCode: '', accountCode: '', incurredOn: '', lastMovementOn: '', amount: '' }])
  const rule = current?.types.find((t) => t.type === f.debtorType)
  const create = useAction(() => api<WriteOffRequest>('/api/v1/ar/write-off-requests', { method: 'POST', body: {
    ...f, agentId: f.agentId || null, orgUnitId: f.orgUnitId || null,
    lines: f.debtorType === 'AGENT' ? null : lines.map((l) => ({ ...l, lastMovementOn: l.lastMovementOn || null, amount: l.amount || null, description: l.description || null })),
  } }), [['write-off-requests']])
  const setLine = (i: number, patch: Partial<LineDraft>) => setLines(lines.map((l, j) => (j === i ? { ...l, ...patch } : l)))
  const allowedGrounds = (rule?.grounds ?? ALL_GROUNDS)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>New write-off request</DialogTitle>
      <DialogContent>
        <ErrorAlert error={create.error} />
        {!current && <Alert severity="warning" sx={{ mb: 1 }}>No write-off policy is approved yet; the request can be drafted but not submitted.</Alert>}
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <PickField label="Debtor" value={f.debtorType} onChange={(e) => setF({ ...f, debtorType: e.target.value, ground: '' })} sx={{ width: 220 }}>
              {ALL_TYPES.map((t) => <MenuItem key={t} value={t} disabled={!!current && !current.types.find((x) => x.type === t)?.enabled}>{TYPE_LABEL[t]}</MenuItem>)}
            </PickField>
            {f.debtorType === 'AGENT' && (
              <PickField label="Agent" value={f.agentId} onChange={(e) => setF({ ...f, agentId: e.target.value })} sx={{ width: 340 }} required
                options={(agents.data ?? []).map((a) => ({ value: a.id, label: `${a.agencyCode} · ${a.agencyName}` }))} helperText="All its open receivables are listed" />
            )}
            {f.debtorType === 'EMPLOYEE' && <EmployeeField label="Employee" value={f.partyRef} onChange={(e) => setF({ ...f, partyRef: e.target.value })} sx={{ width: 340 }} required />}
            {(f.debtorType === 'CUSTOMER' || f.debtorType === 'OTHER') && (
              <>
                <TextField label={f.debtorType === 'CUSTOMER' ? 'Customer number' : 'Identifier (TIN or ID number)'} value={f.partyRef} onChange={(e) => setF({ ...f, partyRef: e.target.value })} required />
                {f.debtorType === 'OTHER' && <TextField label="Name" value={f.partyName} onChange={(e) => setF({ ...f, partyName: e.target.value })} required sx={{ width: 280 }} />}
                <UnitIdField label="Office whose books carry it" value={f.orgUnitId} onChange={(e) => setF({ ...f, orgUnitId: e.target.value })} sx={{ width: 300 }} required />
              </>
            )}
          </Stack>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
            <PickField label="Ground" value={f.ground} onChange={(e) => setF({ ...f, ground: e.target.value })} sx={{ width: 300 }} required>
              {allowedGrounds.map((g) => <MenuItem key={g} value={g}>{current?.grounds.find((x) => x.code === g)?.name ?? GROUND_LABEL[g]}</MenuItem>)}
            </PickField>
            <TextField label="Facts supporting the request" value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} required multiline minRows={2} sx={{ flex: 1, minWidth: 320 }}
              helperText="Efforts to collect, findings, where the debtor was last known" slotProps={{ htmlInput: { maxLength: 2000 } }} />
          </Stack>
          {f.debtorType !== 'AGENT' && (
            <>
              <Typography variant="subtitle2">Receivables to write off</Typography>
              {lines.map((l, i) => (
                <Stack key={i} direction="row" sx={{ gap: 1, flexWrap: 'wrap', alignItems: 'center' }}>
                  <TextField size="small" label="Reference" value={l.reference} onChange={(e) => setLine(i, { reference: e.target.value })} sx={{ width: 150 }} />
                  <TextField size="small" label="Particulars" value={l.description} onChange={(e) => setLine(i, { description: e.target.value })} sx={{ width: 200 }} />
                  <FundCodeField size="small" label="Fund" value={l.fundCode} onChange={(e) => setLine(i, { fundCode: e.target.value })} sx={{ width: 170 }} />
                  {rule && rule.accounts.length > 0
                    ? <PickField size="small" label="Account" value={l.accountCode} onChange={(e) => setLine(i, { accountCode: e.target.value })} sx={{ width: 170 }}>
                      {rule.accounts.map((a) => <MenuItem key={a} value={a}>{a}</MenuItem>)}
                    </PickField>
                    : <AccountField value={l.accountCode} onChange={(c) => setLine(i, { accountCode: c })} rule={{ types: ['ASSET'] }} width={200} />}
                  <TextField size="small" type="date" label="Arose on" value={l.incurredOn} onChange={(e) => setLine(i, { incurredOn: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
                  <TextField size="small" type="date" label="Last movement" value={l.lastMovementOn} onChange={(e) => setLine(i, { lastMovementOn: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
                  <TextField size="small" label="Amount" value={l.amount} onChange={(e) => setLine(i, { amount: e.target.value })} sx={{ width: 120 }} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
                  {lines.length > 1 && <IconButton size="small" aria-label={`Remove line ${i + 1}`} onClick={() => setLines(lines.filter((_, j) => j !== i))}>✕</IconButton>}
                </Stack>
              ))}
              <Box><Button size="small" onClick={() => setLines([...lines, { reference: '', description: '', fundCode: '', accountCode: '', incurredOn: '', lastMovementOn: '', amount: '' }])}>Add a receivable</Button></Box>
            </>
          )}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={create.isPending || !f.ground || !f.reason.trim()} onClick={() => create.mutate(undefined, { onSuccess: (r) => onCreated(r.id) })}>Save draft</Button>
      </DialogActions>
    </Dialog>
  )
}

function RequestDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const { can } = useSession()
  const fundName = useFundNames()
  const key = ['write-off-request', id]
  const r = useQuery({ queryKey: key, queryFn: () => api<WriteOffRequest>(`/api/v1/ar/write-off-requests/${id}`) }).data
  const submit = useAction(() => api(`/api/v1/ar/write-off-requests/${id}/submit`, { method: 'POST' }), [key, ['write-off-requests']])
  const withdraw = useAction((reason: string) => api(`/api/v1/ar/write-off-requests/${id}/withdraw`, { method: 'POST', body: { reason } }), [key, ['write-off-requests']])
  const [dialog, setDialog] = useState<'withdraw' | 'coa' | 'recover' | 'print' | null>(null)
  if (!r) return null
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>Write-off request {r.requestNo} · {r.partyName}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={submit.error ?? withdraw.error} />
        <Stack direction="row" sx={{ gap: 3, flexWrap: 'wrap', mb: 1 }}>
          <Typography variant="body2">{TYPE_LABEL[r.debtorType]} · {r.partyRef}</Typography>
          <Typography variant="body2">Office: {r.office}</Typography>
          <Typography variant="body2">Ground: <b>{r.groundName}</b></Typography>
          <Typography variant="body2">Total: <b>{peso(r.amount)}</b></Typography>
          <Chip size="small" color={STATUS_COLOR[r.status] ?? 'default'} label={STATUS_LABEL[r.status] ?? readableCode(r.status)} />
          {r.bandAuthority && <Typography variant="body2">Approving authority: {r.bandAuthority}</Typography>}
          {r.externalRef && <Typography variant="body2">COA decision {r.externalRef}, {formatDate(r.externalDate)}</Typography>}
        </Stack>
        <Typography variant="body2" sx={{ mb: 1 }}>{r.reason}</Typography>
        {r.decisionNote && <Alert severity={r.status === 'POSTED' ? 'success' : 'warning'} sx={{ mb: 1 }}>{r.decisionNote}</Alert>}
        {r.status === 'DRAFT' && r.lastCheck && (
          <Alert severity="error" sx={{ mb: 1 }}>
            Submission refused on {formatDate(r.refusedAt?.slice(0, 10))}:
            <ul style={{ margin: 0, paddingLeft: 18 }}>{r.lastCheck.split('\n').map((p) => <li key={p}>{p}</li>)}</ul>
          </Alert>
        )}
        {r.check && <><Typography variant="subtitle2">Check against the policy now</Typography><EvaluationResult e={r.check} /></>}
        <Table size="small" aria-label="Schedule of accounts" sx={{ mt: 1 }}>
          <TableHead><TableRow><TableCell>No.</TableCell><TableCell>Reference</TableCell><TableCell>Particulars</TableCell><TableCell>Fund</TableCell><TableCell>Account</TableCell><TableCell>Arose on</TableCell><TableCell>Last movement</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
          <TableBody>
            {r.lines.map((l) => (
              <TableRow key={l.lineNo}>
                <TableCell>{l.lineNo}</TableCell><TableCell>{l.reference}</TableCell><TableCell>{l.description}</TableCell><TableCell>{fundName(l.fundCode)}</TableCell>
                <TableCell>{l.accountCode}</TableCell><TableCell>{formatDate(l.incurredOn)}</TableCell><TableCell>{l.lastMovementOn ? formatDate(l.lastMovementOn) : 'none'}</TableCell>
                <TableCell align="right">{peso(l.amount)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
        <SupportingDocuments ownerType="AR_WRITE_OFF_REQUEST" ownerRef={r.id} suggested={r.check?.requiredDocuments ?? []} />
        {r.recoveries.length > 0 && (
          <>
            <Typography variant="subtitle2" sx={{ mt: 2 }}>Recoveries</Typography>
            <Table size="small" aria-label="Recoveries">
              <TableHead><TableRow><TableCell>Collected</TableCell><TableCell>Receipt</TableCell><TableCell align="right">Amount</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
              <TableBody>
                {r.recoveries.map((c) => (
                  <TableRow key={c.id}>
                    <TableCell>{formatDate(c.recoveredOn)}</TableCell><TableCell>{c.receiptRef}</TableCell><TableCell align="right">{peso(c.amount)}</TableCell>
                    <TableCell><Chip size="small" color={STATUS_COLOR[c.status] ?? 'default'} label={readableCode(c.status)} /></TableCell>
                    <TableCell align="right"><HistoryButton types={['AR_WRITE_OFF_RECOVERY']} refs={[c.id]} title={`Recovery ${c.receiptRef}`} /></TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={() => setDialog('print')}>Print request and schedule</Button>
        {r.status === 'DRAFT' && can('ar:writeoff:request') && <Button variant="contained" disabled={submit.isPending} onClick={() => submit.mutate(undefined)}>Submit for approval</Button>}
        {(r.status === 'DRAFT' || r.status === 'PENDING') && can('ar:writeoff:request') && <Button color="warning" onClick={() => setDialog('withdraw')}>Withdraw…</Button>}
        {r.status === 'AWAITING_COA' && can('ar:writeoff:certify') && <Button variant="contained" onClick={() => setDialog('coa')}>Record COA decision…</Button>}
        {r.status === 'POSTED' && r.recoveredAmount < r.amount && can('ar:writeoff:request') && <Button onClick={() => setDialog('recover')}>Record a recovery…</Button>}
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {dialog === 'withdraw' && <ReasonDialog open title={`Withdraw ${r.requestNo}`} confirmLabel="Withdraw" busy={withdraw.isPending} error={withdraw.error}
        onConfirm={(reason) => withdraw.mutate(reason, { onSuccess: () => setDialog(null) })} onClose={() => setDialog(null)} />}
      {dialog === 'coa' && <CoaDialog request={r} onClose={() => setDialog(null)} />}
      {dialog === 'recover' && <RecoveryDialog request={r} onClose={() => setDialog(null)} />}
      {dialog === 'print' && <PrintDialog type="AR_WRITE_OFF_REQUEST" docRef={r.id} title={`Write-off request ${r.requestNo}`} onClose={() => setDialog(null)} />}
    </Dialog>
  )
}

function CoaDialog({ request: r, onClose }: { request: WriteOffRequest; onClose: () => void }) {
  const [f, setF] = useState({ approved: true, reference: '', decidedOn: today(), note: '' })
  const save = useAction(() => api(`/api/v1/ar/write-off-requests/${r.id}/coa-decision`, { method: 'POST', body: f }), [['write-off-request', r.id], ['write-off-requests']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>COA decision on {r.requestNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <PickField label="Decision" value={f.approved ? 'Y' : 'N'} onChange={(e) => setF({ ...f, approved: e.target.value === 'Y' })}>
            <MenuItem value="Y">Approved: post the write-off</MenuItem><MenuItem value="N">Denied</MenuItem>
          </PickField>
          <TextField label="Reference (letter or indorsement no.)" value={f.reference} onChange={(e) => setF({ ...f, reference: e.target.value })} required />
          <TextField type="date" label="Date of the decision" value={f.decidedOn} onChange={(e) => setF({ ...f, decidedOn: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label={f.approved ? 'Remarks' : 'Why COA denied it'} value={f.note} onChange={(e) => setF({ ...f, note: e.target.value })} multiline required={!f.approved} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.reference.trim() || (!f.approved && !f.note.trim())} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Record</Button>
      </DialogActions>
    </Dialog>
  )
}

function RecoveryDialog({ request: r, onClose }: { request: WriteOffRequest; onClose: () => void }) {
  const [f, setF] = useState({ amount: '', recoveredOn: today(), receiptRef: '', note: '' })
  const save = useAction(() => api(`/api/v1/ar/write-off-requests/${r.id}/recoveries`, { method: 'POST', body: f }), [['write-off-request', r.id], ['write-off-requests']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Recovery of {r.requestNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Typography variant="body2" sx={{ mb: 1 }}>The amount is reinstated as a receivable and recorded as collected in one journal, once the AR Supervisor approves it.</Typography>
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Amount collected" value={f.amount} onChange={(e) => setF({ ...f, amount: e.target.value })} required helperText={`At most ${peso(r.amount - r.recoveredAmount)}`} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
          <TextField type="date" label="Collected on" value={f.recoveredOn} onChange={(e) => setF({ ...f, recoveredOn: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Official receipt or bank reference" value={f.receiptRef} onChange={(e) => setF({ ...f, receiptRef: e.target.value })} required />
          <TextField label="How it was recovered" value={f.note} onChange={(e) => setF({ ...f, note: e.target.value })} multiline />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.amount || !f.receiptRef.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function WriteOffReport() {
  const [from, setFrom] = useState(today().slice(0, 4) + '-01-01')
  const [to, setTo] = useState(today())
  const [printing, setPrinting] = useState(false)
  const rep = useQuery({ queryKey: ['write-off-report', from, to], queryFn: () => api<Report>(`/api/v1/ar/write-off-report?from=${from}&to=${to}`) }).data
  return (
    <Box sx={{ mt: 3 }}>
      <Typography variant="subtitle1">Accounts written off and recovered</Typography>
      <Stack direction="row" sx={{ gap: 2, my: 1, alignItems: 'center' }}>
        <TextField type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <Button onClick={() => setPrinting(true)}>Print report</Button>
      </Stack>
      {rep && (
        <>
          <Table size="small" aria-label="Accounts written off">
            <TableHead><TableRow><TableCell>Request</TableCell><TableCell>Debtor</TableCell><TableCell>Ground</TableCell><TableCell>Posted</TableCell><TableCell>Authority</TableCell><TableCell align="right">Written off</TableCell><TableCell align="right">Recovered</TableCell><TableCell align="right">Outstanding</TableCell></TableRow></TableHead>
            <TableBody>
              {rep.writtenOff.map((w) => (
                <TableRow key={w.id}>
                  <TableCell>{w.requestNo}</TableCell><TableCell>{w.partyName} <Typography variant="caption">({TYPE_LABEL[w.debtorType]})</Typography></TableCell><TableCell>{w.ground}</TableCell>
                  <TableCell>{formatDate(w.postedOn)}</TableCell><TableCell>{w.authority}{w.externalRef ? ` · ${w.externalRef}` : ''}</TableCell>
                  <TableCell align="right">{peso(w.amount)}</TableCell><TableCell align="right">{peso(w.recovered)}</TableCell><TableCell align="right">{peso(w.outstanding)}</TableCell>
                </TableRow>
              ))}
              {rep.writtenOff.length === 0 && <TableRow><TableCell colSpan={8}>Nothing written off in the period.</TableCell></TableRow>}
              <TableRow><TableCell colSpan={5} sx={{ fontWeight: 700 }}>Total</TableCell><TableCell align="right" sx={{ fontWeight: 700 }}>{peso(rep.totalWrittenOff)}</TableCell><TableCell colSpan={2} /></TableRow>
            </TableBody>
          </Table>
          <Table size="small" aria-label="Recoveries in the period" sx={{ mt: 2 }}>
            <TableHead><TableRow><TableCell>Request</TableCell><TableCell>Debtor</TableCell><TableCell>Collected</TableCell><TableCell>Receipt</TableCell><TableCell align="right">Amount</TableCell></TableRow></TableHead>
            <TableBody>
              {rep.recovered.map((c) => (
                <TableRow key={c.id}><TableCell>{c.requestNo}</TableCell><TableCell>{c.partyName}</TableCell><TableCell>{formatDate(c.recoveredOn)}</TableCell><TableCell>{c.receiptRef}</TableCell><TableCell align="right">{peso(c.amount)}</TableCell></TableRow>
              ))}
              {rep.recovered.length === 0 && <TableRow><TableCell colSpan={5}>No recoveries in the period.</TableCell></TableRow>}
              <TableRow><TableCell colSpan={4} sx={{ fontWeight: 700 }}>Total recovered</TableCell><TableCell align="right" sx={{ fontWeight: 700 }}>{peso(rep.totalRecovered)}</TableCell></TableRow>
            </TableBody>
          </Table>
        </>
      )}
      {printing && <PrintDialog type="AR_WRITTEN_OFF_ACCOUNTS" docRef={`${from}:${to}`} title="Accounts written off and recovered" onClose={() => setPrinting(false)} />}
    </Box>
  )
}
