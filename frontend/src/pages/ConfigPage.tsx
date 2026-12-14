import {
  Alert,
  Box,
  Button,
  Checkbox,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  Link,
  MenuItem,
  Paper,
  Stack,
  Switch,
  Tab,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  Tabs,
  TextField,
  Typography,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useEffect, useMemo, useRef, useState } from 'react'
import { Link as RouterLink, useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { ConfigKey, ConfigVersion } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { PickField } from '../app/PickField'
import { FundCodeField, UnitIdField } from '../app/lookups'
import { SettingForm } from '../app/SettingForm'
import { ACCOUNTS, AccountField } from '../app/AccountField'
import { checkValue, diffTexts, emptyValue, parseJson, readSettingFile, settingFile, toText } from '../app/settingSchema'
import type { CheckResult, FieldChange, Json, SettingInfo, SettingSchema, SettingsCatalog } from '../app/settingSchema'

const VALUE_TYPES = ['STRING', 'INTEGER', 'DECIMAL', 'BOOLEAN', 'DATE', 'JSON']
const SCOPE_TYPES = ['GLOBAL', 'ORG_UNIT', 'FUND']
const TYPE_WORDS: Record<string, string> = { STRING: 'Text', INTEGER: 'Whole number', DECIMAL: 'Number', BOOLEAN: 'Yes or no', DATE: 'Date', JSON: 'Form' }
const SCOPE_WORDS: Record<string, string> = { GLOBAL: 'Whole of PCSO', ORG_UNIT: 'Per office', FUND: 'Per fund' }
const STATUS_WORDS: Record<string, string> = { APPROVED: 'Approved', PENDING_APPROVAL: 'Waiting for approval', REJECTED: 'Disapproved', WITHDRAWN: 'Withdrawn' }

/** The version in force today (approved, started, not ended), if any. */
function inForce(history: ConfigVersion[] | undefined, scopeRef = ''): ConfigVersion | undefined {
  const t = today()
  return (history ?? []).filter((v) => v.status === 'APPROVED' && v.scopeRef === scopeRef && v.effectiveFrom <= t && (v.effectiveTo === null || v.effectiveTo >= t))
    .sort((a, b) => b.effectiveFrom.localeCompare(a.effectiveFrom))[0]
}

function download(name: string, text: string) {
  const url = URL.createObjectURL(new Blob([text], { type: 'application/json' }))
  const a = document.createElement('a')
  a.href = url
  a.download = name
  a.click()
  URL.revokeObjectURL(url)
}

/**
 * Settings (Increment 161): every setting grouped by module with search, a plain description, its legal basis or
 * placeholder note and who may change it. Structured settings are edited in forms drawn from their schema; each change
 * has an effective date and goes to another person for approval (maker-checker, unchanged).
 */
export function ConfigPage() {
  const { can } = useSession()
  const [params, setParams] = useSearchParams()
  const group = params.get('group') ?? ''
  const [search, setSearch] = useState(params.get('q') ?? '') // the header search opens a setting with ?q=
  const asked = params.get('q')
  useEffect(() => { if (asked !== null) setSearch(asked) }, [asked])
  const catalog = useQuery({ queryKey: ['config-catalog'], queryFn: () => api<SettingsCatalog>('/api/v1/config/catalog') })
  const keys = useQuery({ queryKey: ['config-keys'], queryFn: () => api<ConfigKey[]>('/api/v1/config/keys') })
  const schemas = useQuery({ queryKey: ['config-schemas'], queryFn: () => api<SettingSchema[]>('/api/v1/config/schemas') })
  const pending = useQuery({ queryKey: ['config-pending'], queryFn: () => api<ConfigVersion[]>('/api/v1/config/versions') })
  const [editing, setEditing] = useState<{ key: string; start?: string } | null>(null)
  const [historyFor, setHistoryFor] = useState<string | null>(null)
  const [comparing, setComparing] = useState<ConfigVersion | null>(null)
  const [defining, setDefining] = useState(false)

  const info = useMemo(() => new Map((catalog.data?.settings ?? []).map((s) => [s.key, s])), [catalog.data])
  const keyOf = useMemo(() => new Map((keys.data ?? []).map((k) => [k.key, k])), [keys.data])
  const schemaOf = useMemo(() => new Map((schemas.data ?? []).map((s) => [s.key, s])), [schemas.data])
  const waiting = new Set((pending.data ?? []).map((v) => v.key))

  const words = search.trim().toLowerCase().split(/\s+/).filter(Boolean)
  const shown = (catalog.data?.settings ?? []).filter((s) => (!group || s.group === group)
    && words.every((w) => `${s.title} ${s.description} ${s.legalBasis} ${s.groupLabel} ${s.key}`.toLowerCase().includes(w)))
  const groups = (catalog.data?.groups ?? []).filter((g) => !group || g.code === group)
  const count = (code: string) => (catalog.data?.settings ?? []).filter((s) => s.group === code).length

  return (
    <>
      <PageHeader title="Configuration"
        subtitle="PCSO's rules (rates, limits, formats and policies such as write-offs) are settings with effective dates, grouped by module. Each change is filled in on a form, proposed by one person and approved by another."
        actions={can('cfg:config:define') && <Button variant="outlined" onClick={() => setDefining(true)}>Define setting</Button>} />

      <Typography variant="h6" component="h3" sx={{ mt: 1 }}>Waiting for approval</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
        Decided under <Link component={RouterLink} to="/tasks">Approvals</Link> by someone other than the proposer.
      </Typography>
      <ErrorAlert error={pending.error} />
      <Table size="small" aria-label="Pending configuration changes" sx={{ mb: 4 }}>
        <TableHead>
          <TableRow><TableCell>Setting</TableCell><TableCell>Module</TableCell><TableCell>Applies to</TableCell><TableCell>Effective from</TableCell><TableCell>Reason</TableCell><TableCell align="right" /></TableRow>
        </TableHead>
        <TableBody>
          {(pending.data ?? []).filter((v) => !group || info.get(v.key)?.group === group).map((v) => (
            <TableRow key={v.id}>
              <TableCell>{info.get(v.key)?.title ?? v.key}</TableCell>
              <TableCell>{info.get(v.key)?.groupLabel ?? ''}</TableCell>
              <TableCell>{v.scopeRef ? 'One fund or office' : 'Whole of PCSO'}</TableCell>
              <TableCell>{formatDate(v.effectiveFrom)}</TableCell>
              <TableCell>{v.proposalReason}</TableCell>
              <TableCell align="right"><Button size="small" onClick={() => setComparing(v)}>What changes</Button></TableCell>
            </TableRow>
          ))}
          {pending.data?.length === 0 && <TableRow><TableCell colSpan={6}>Nothing is waiting.</TableCell></TableRow>}
        </TableBody>
      </Table>

      <Typography variant="h6" component="h3">Settings by module</Typography>
      <ErrorAlert error={catalog.error ?? keys.error} />
      <Stack direction="row" sx={{ gap: 1, flexWrap: 'wrap', my: 1.5 }} role="group" aria-label="Modules">
        <Chip label={`All modules (${catalog.data?.settings.length ?? 0})`} color={group ? 'default' : 'primary'} onClick={() => setParams({})} />
        {(catalog.data?.groups ?? []).map((g) => (
          <Chip key={g.code} label={`${g.label} (${count(g.code)})`} color={group === g.code ? 'primary' : 'default'} variant={group === g.code ? 'filled' : 'outlined'}
            onClick={() => setParams({ group: g.code })} />
        ))}
      </Stack>
      <TextField size="small" label="Search settings" value={search} onChange={(e) => setSearch(e.target.value)} sx={{ mb: 2, width: { xs: '100%', sm: 420 } }}
        helperText="By name, description or legal basis, e.g. write-off, withholding, penalty" />

      {groups.map((g) => {
        const rows = shown.filter((s) => s.group === g.code)
        if (rows.length === 0) return null
        return (
          <Box key={g.code} sx={{ mb: 3 }} component="section" aria-label={g.label}>
            <Typography variant="subtitle1" component="h4" sx={{ color: 'primary.dark', mb: 0.5 }}>{g.label}</Typography>
            <Table size="small" aria-label={`${g.label} settings`}>
              <TableHead>
                <TableRow><TableCell>Setting</TableCell><TableCell>Legal basis</TableCell><TableCell>Who may change it</TableCell><TableCell>Status</TableCell><TableCell align="right" /></TableRow>
              </TableHead>
              <TableBody>
                {rows.map((s) => {
                  const k = keyOf.get(s.key)
                  return (
                    <TableRow key={s.key}>
                      <TableCell sx={{ maxWidth: 420 }}>
                        <Typography variant="body2" sx={{ fontWeight: 600 }}>{s.title}</Typography>
                        <Typography variant="caption" color="text.secondary" component="div">{schemaOf.get(s.key)?.help ?? s.description}</Typography>
                        <Typography variant="caption" color="text.secondary">{TYPE_WORDS[s.valueType] ?? s.valueType} · {SCOPE_WORDS[s.scopeType] ?? s.scopeType}</Typography>
                      </TableCell>
                      <TableCell sx={{ maxWidth: 280 }}><Typography variant="caption">{s.legalBasis}</Typography></TableCell>
                      <TableCell sx={{ maxWidth: 220 }}>
                        <Typography variant="caption" component="div">Proposed by: {s.proposers.join(', ') || 'no role yet'}</Typography>
                        <Typography variant="caption" component="div">Approved by another person: {s.approvers.join(', ') || 'no role yet'}</Typography>
                      </TableCell>
                      <TableCell>
                        {waiting.has(s.key) && <Chip size="small" color="warning" label="Change waiting" sx={{ mb: 0.5 }} />}
                        <Chip size="small" variant="outlined" color={k?.hasApproved ? 'success' : 'default'}
                          label={k?.hasApproved ? 'Approved value' : k?.placeholderInForce ? 'Placeholder in force' : k?.placeholder ? 'Placeholder offered' : 'No value yet'} />
                      </TableCell>
                      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                        <Button size="small" onClick={() => setHistoryFor(s.key)}>History</Button>
                        {can('cfg:config:propose') && <Button size="small" variant="outlined" onClick={() => setEditing({ key: s.key })} aria-label={`Change ${s.title}`}>Change</Button>}
                      </TableCell>
                    </TableRow>
                  )
                })}
              </TableBody>
            </Table>
          </Box>
        )
      })}
      {catalog.data && shown.length === 0 && <Typography>No setting matches.</Typography>}

      {editing && info.get(editing.key) && (
        <EditorDialog info={info.get(editing.key)!} configKey={keyOf.get(editing.key)} schema={schemaOf.get(editing.key)} start={editing.start} onClose={() => setEditing(null)} />
      )}
      {historyFor && info.get(historyFor) && (
        <HistoryDialog info={info.get(historyFor)!} schema={schemaOf.get(historyFor)} onClose={() => setHistoryFor(null)}
          onCopy={can('cfg:config:propose') ? (value) => { setHistoryFor(null); setEditing({ key: historyFor, start: value }) } : undefined} />
      )}
      {comparing && <PendingChangeDialog version={comparing} info={info.get(comparing.key)} schema={schemaOf.get(comparing.key)} onClose={() => setComparing(null)} />}
      {defining && <DefineDialog onClose={() => setDefining(false)} />}
    </>
  )
}

/** A field-by-field list of differences. */
export function ChangesTable({ changes, left, right }: { changes: FieldChange[]; left: string; right: string }) {
  if (changes.length === 0) return <Typography variant="body2" color="text.secondary">No differences.</Typography>
  return (
    <Table size="small" aria-label="Differences field by field">
      <TableHead><TableRow><TableCell>Field</TableCell><TableCell>{left}</TableCell><TableCell>{right}</TableCell></TableRow></TableHead>
      <TableBody>
        {changes.map((c, i) => (
          <TableRow key={i}>
            <TableCell>{c.field}</TableCell>
            <TableCell sx={{ bgcolor: '#fdecea', wordBreak: 'break-word' }}>{c.before}</TableCell>
            <TableCell sx={{ bgcolor: '#e8f5e9', wordBreak: 'break-word' }}>{c.after}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  )
}

/** A single value of a non-structured setting, in the field its type needs. */
function PlainValue({ valueType, value, onChange, account }: { valueType: string; value: string; onChange: (v: string) => void; account?: boolean }) {
  if (account) return <AccountField label="Account" value={value} onChange={onChange} rule={ACCOUNTS.entry} width="100%" ariaLabel="Value" />
  if (valueType === 'BOOLEAN') {
    return <FormControlLabel label={value === 'true' ? 'Yes' : 'No'} control={<Switch checked={value === 'true'} onChange={(e) => onChange(String(e.target.checked))} slotProps={{ input: { 'aria-label': 'Value' } }} />} />
  }
  if (valueType === 'DATE') {
    return <TextField type="date" label="Value" value={value} onChange={(e) => onChange(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
  }
  return <TextField label="Value" value={value} onChange={(e) => onChange(e.target.value)} required multiline={valueType === 'STRING'}
    slotProps={{ htmlInput: { inputMode: valueType === 'INTEGER' || valueType === 'DECIMAL' ? 'decimal' : 'text' } }} />
}

function EditorDialog({ info, configKey, schema, start, onClose }: { info: SettingInfo; configKey?: ConfigKey; schema?: SettingSchema; start?: string; onClose: () => void }) {
  const { can } = useSession()
  const raw = can('cfg:config:raw')
  const structured = info.valueType === 'JSON'
  const history = useQuery({ queryKey: ['config-history', info.key], queryFn: () => api<ConfigVersion[]>(`/api/v1/config/versions?key=${encodeURIComponent(info.key)}`) })
  const [scopeRef, setScopeRef] = useState('')
  const current = inForce(history.data, scopeRef)
  const [text, setText] = useState<string | null>(start ?? null)
  const [tab, setTab] = useState<'form' | 'raw'>(schema || !structured ? 'form' : 'raw')
  const [effectiveFrom, setEffectiveFrom] = useState(today())
  const [reason, setReason] = useState('')
  const [checked, setChecked] = useState<CheckResult | null>(null)
  const [fileError, setFileError] = useState<string | null>(null)
  const fileInput = useRef<HTMLInputElement>(null)
  // until something is chosen, the editor starts from the value in force
  const valueText = text ?? current?.value ?? (structured && schema ? toText(schema.root, emptyValue(schema.root)) : '')
  const parsed = structured ? parseJson(valueText) : undefined
  const formProblems = schema && parsed !== undefined ? checkValue(schema.root, parsed) : []
  const changes = current ? diffTexts(schema?.root, current.value, valueText) : []
  const propose = useAction(() => api('/api/v1/config/versions', { method: 'POST', body: { key: info.key, scopeRef, value: valueText, effectiveFrom, reason } }),
    [['config-pending'], ['config-history', info.key], ['config-keys']])
  const check = useAction(() => api<CheckResult>('/api/v1/config/check', { method: 'POST', body: { key: info.key, value: valueText } }), [])
  const setValue = (t: string) => { setText(t); setChecked(null) }

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>Change: {info.title}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={propose.error ?? check.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Typography variant="body2" color="text.secondary">{schema?.help ?? info.description}</Typography>
          <Typography variant="caption" color="text.secondary">Legal basis: {info.legalBasis}</Typography>
          {info.scopeType !== 'GLOBAL' && (info.scopeType === 'FUND'
            ? <FundCodeField label="Fund" value={scopeRef} onChange={(e) => setScopeRef(e.target.value)} required />
            : <UnitIdField label="Office" value={scopeRef} onChange={(e) => setScopeRef(e.target.value)} required />)}

          <Stack direction="row" sx={{ gap: 1, flexWrap: 'wrap', alignItems: 'center' }}>
            <Button size="small" variant="outlined" disabled={!current} onClick={() => current && setValue(current.value)}>Copy current version and edit</Button>
            {configKey?.placeholder && <Button size="small" variant="outlined" onClick={() => { setValue(configKey.placeholder!); if (!reason) setReason(`Placeholder until PCSO decides: ${configKey.placeholderNote ?? ''}`.slice(0, 1000)) }}>Start from the placeholder</Button>}
            {schema && <Button size="small" variant="outlined" onClick={() => setValue(schema.example)}>Start from the example</Button>}
            <Button size="small" onClick={() => download(`${info.key}.json`, JSON.stringify(settingFile(info.key, info.title, valueText, scopeRef, effectiveFrom), null, 2))}>Export to a file</Button>
            <Button size="small" onClick={() => fileInput.current?.click()}>Import from a file</Button>
            <input ref={fileInput} type="file" accept="application/json,.json" hidden aria-label="Settings file to import"
              onChange={async (e) => {
                const f = e.target.files?.[0]
                e.target.value = ''
                if (!f) return
                try {
                  const read = readSettingFile(await f.text(), info.key)
                  setValue(read.value)
                  if (read.effectiveFrom && read.effectiveFrom >= today()) setEffectiveFrom(read.effectiveFrom)
                  setFileError(null)
                } catch (err) {
                  setFileError(err instanceof Error ? err.message : String(err))
                }
              }} />
          </Stack>
          {fileError && <Alert severity="error">{fileError}</Alert>}
          {current
            ? <Typography variant="caption" color="text.secondary">Version in force: from {formatDate(current.effectiveFrom)}. The form starts from it.</Typography>
            : <Typography variant="caption" color="text.secondary">No approved version is in force{configKey?.placeholderInForce ? '; the placeholder applies until one is approved' : ''}.</Typography>}

          {structured && (schema || raw) && (
            <Tabs value={tab} onChange={(_, v) => setTab(v)} aria-label="How to edit">
              {schema && <Tab value="form" label="Form" />}
              {raw && <Tab value="raw" label="Raw JSON (administrators)" />}
            </Tabs>
          )}
          {structured && !schema && !raw && <Alert severity="info">This setting has no form yet. Ask a configuration administrator to change it.</Alert>}
          {structured && tab === 'form' && schema && (parsed === undefined
            ? <Alert severity="warning">The value is not valid JSON, so the form cannot show it.{raw ? ' Correct it under Raw JSON.' : ''}</Alert>
            : <Paper variant="outlined" sx={{ p: 2 }}><SettingForm field={schema.root} value={parsed} onChange={(v: Json | undefined) => setValue(toText(schema.root, v))} /></Paper>)}
          {structured && tab === 'raw' && raw && (
            <TextField label="Value (JSON)" value={valueText} onChange={(e) => setValue(e.target.value)} multiline minRows={8} slotProps={{ htmlInput: { style: { fontFamily: 'monospace' } } }} />
          )}
          {!structured && <PlainValue valueType={info.valueType} value={valueText} onChange={setValue}
            account={(configKey?.accountFields ?? []).some((f) => f.field === '' && f.kind === 'ACCOUNT')} />}

          {formProblems.length > 0 && (
            <Alert severity="warning" aria-label="Problems in the form">
              <Typography variant="body2">Please check:</Typography>
              <ul style={{ margin: '4px 0 0', paddingLeft: 20 }}>{formProblems.slice(0, 20).map((p, i) => <li key={i}>{p}</li>)}</ul>
            </Alert>
          )}
          {checked && (checked.ok
            ? <Alert severity="success">The setting's own checks accept this value.</Alert>
            : <Alert severity="error" aria-label="Problems found by the checks"><ul style={{ margin: 0, paddingLeft: 20 }}>{checked.problems.map((p, i) => <li key={i}>{p}</li>)}</ul></Alert>)}

          {current && (
            <Box>
              <Typography variant="subtitle2" sx={{ mb: 0.5 }}>Effect: what changes from the version in force</Typography>
              <ChangesTable changes={changes} left="In force" right="Proposed" />
            </Box>
          )}

          <Stack direction={{ xs: 'column', sm: 'row' }} sx={{ gap: 2 }}>
            <TextField type="date" label="Effective from" value={effectiveFrom} onChange={(e) => setEffectiveFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }}
              helperText={current ? `Must be after ${formatDate(current.effectiveFrom)}` : undefined} />
            <TextField label="Reason and authority (e.g. Board Resolution no.)" value={reason} onChange={(e) => setReason(e.target.value)} required multiline minRows={2} sx={{ flex: 1 }} />
          </Stack>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button disabled={check.isPending || !valueText} onClick={() => check.mutate(undefined, { onSuccess: (r) => setChecked(r) })}>Check</Button>
        <Button variant="contained" disabled={propose.isPending || !valueText || !reason.trim() || (info.scopeType !== 'GLOBAL' && !scopeRef)}
          onClick={() => propose.mutate(undefined, { onSuccess: onClose })}>Submit for approval</Button>
      </DialogActions>
    </Dialog>
  )
}

function HistoryDialog({ info, schema, onClose, onCopy }: { info: SettingInfo; schema?: SettingSchema; onClose: () => void; onCopy?: (value: string) => void }) {
  const { can } = useSession()
  const history = useQuery({ queryKey: ['config-history', info.key], queryFn: () => api<ConfigVersion[]>(`/api/v1/config/versions?key=${encodeURIComponent(info.key)}`) })
  const [picked, setPicked] = useState<string[]>([])
  const rows = history.data ?? []
  const toggle = (id: string) => setPicked((p) => (p.includes(id) ? p.filter((x) => x !== id) : [...p.slice(-1), id]))
  const [a, b] = picked.map((id) => rows.find((v) => v.id === id)).filter((v): v is ConfigVersion => !!v)
    .sort((x, y) => x.effectiveFrom.localeCompare(y.effectiveFrom))
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>History: {info.title}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={history.error} />
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>Tick two versions to compare them field by field.</Typography>
        <Table size="small" aria-label="Versions">
          <TableHead>
            <TableRow><TableCell padding="checkbox" /><TableCell>Status</TableCell><TableCell>From</TableCell><TableCell>To</TableCell><TableCell>Reason</TableCell><TableCell align="right" /></TableRow>
          </TableHead>
          <TableBody>
            {rows.map((v) => (
              <TableRow key={v.id} selected={picked.includes(v.id)}>
                <TableCell padding="checkbox"><Checkbox checked={picked.includes(v.id)} onChange={() => toggle(v.id)} slotProps={{ input: { 'aria-label': `Compare the version from ${formatDate(v.effectiveFrom)}` } }} /></TableCell>
                <TableCell><Chip size="small" label={STATUS_WORDS[v.status] ?? v.status} color={v.status === 'APPROVED' ? 'success' : 'default'} /></TableCell>
                <TableCell>{formatDate(v.effectiveFrom)}</TableCell><TableCell>{formatDate(v.effectiveTo)}</TableCell>
                <TableCell>{v.proposalReason}{v.decisionReason ? ` · ${v.decisionReason}` : ''}</TableCell>
                <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                  <Button size="small" onClick={() => download(`${info.key}-${v.effectiveFrom}.json`, JSON.stringify(settingFile(info.key, info.title, v.value, v.scopeRef, v.effectiveFrom), null, 2))}>Export</Button>
                  {onCopy && <Button size="small" onClick={() => onCopy(v.value)}>Copy and edit</Button>}
                </TableCell>
              </TableRow>
            ))}
            {history.data?.length === 0 && <TableRow><TableCell colSpan={6}>No versions yet.</TableCell></TableRow>}
          </TableBody>
        </Table>
        {a && b && (
          <Box sx={{ mt: 2 }}>
            <Typography variant="subtitle2" sx={{ mb: 0.5 }}>From {formatDate(a.effectiveFrom)} compared with from {formatDate(b.effectiveFrom)}</Typography>
            <ChangesTable changes={diffTexts(info.valueType === 'JSON' ? schema?.root : undefined, a.value, b.value)} left={`From ${formatDate(a.effectiveFrom)}`} right={`From ${formatDate(b.effectiveFrom)}`} />
          </Box>
        )}
        {can('cfg:config:raw') && rows.length > 0 && (
          <Typography variant="caption" color="text.secondary" component="div" sx={{ mt: 2 }}>Raw values (administrators): {rows.map((v) => `${formatDate(v.effectiveFrom)}: ${v.value}`).join(' | ')}</Typography>
        )}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

/** A change waiting for approval compared with the version in force. */
function PendingChangeDialog({ version, info, schema, onClose }: { version: ConfigVersion; info?: SettingInfo; schema?: SettingSchema; onClose: () => void }) {
  const history = useQuery({ queryKey: ['config-history', version.key], queryFn: () => api<ConfigVersion[]>(`/api/v1/config/versions?key=${encodeURIComponent(version.key)}`) })
  const current = inForce(history.data, version.scopeRef)
  const root = info?.valueType === 'JSON' ? schema?.root : undefined
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>What changes: {info?.title ?? version.key}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" sx={{ mb: 1 }}>From {formatDate(version.effectiveFrom)}. Reason: {version.proposalReason}</Typography>
        {current
          ? <ChangesTable changes={diffTexts(root, current.value, version.value)} left="In force" right="Proposed" />
          : <ChangesTable changes={diffTexts(root, root ? toText(root, emptyValue(root)) : '', version.value)} left="Nothing approved yet" right="Proposed" />}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}

function DefineDialog({ onClose }: { onClose: () => void }) {
  const [form, setForm] = useState({ key: '', description: '', valueType: 'DECIMAL', scopeType: 'GLOBAL' })
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  const define = useAction(() => api('/api/v1/config/keys', { method: 'POST', body: form }), [['config-keys'], ['config-catalog']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Define a setting</DialogTitle>
      <DialogContent>
        <ErrorAlert error={define.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Key" value={form.key} onChange={set('key')} helperText="Dotted lower-case name, e.g. tax.ewt.goods.rate" required />
          <TextField label="What it controls" value={form.description} onChange={set('description')} required />
          <PickField label="Value type" value={form.valueType} onChange={set('valueType')}>
            {VALUE_TYPES.map((t) => <MenuItem key={t} value={t}>{TYPE_WORDS[t]}</MenuItem>)}
          </PickField>
          <PickField label="Applies per" value={form.scopeType} onChange={set('scopeType')}>
            {SCOPE_TYPES.map((t) => <MenuItem key={t} value={t}>{SCOPE_WORDS[t]}</MenuItem>)}
          </PickField>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={define.isPending || !form.key || !form.description}
          onClick={() => define.mutate(undefined, { onSuccess: onClose })}>Define</Button>
      </DialogActions>
    </Dialog>
  )
}
