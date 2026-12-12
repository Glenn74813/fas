import { Box, Button, FormControlLabel, IconButton, InputAdornment, Paper, Stack, Switch, Table, TableBody, TableCell, TableHead, TableRow, TextField, Tooltip, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { api } from '../api/client'
import type { BankAccount, Game, NumberSeries, Ref, Role, Supplier, UnitNode, User, WorkflowDefinition } from '../api/types'
import { ACCOUNTS, AccountField } from './AccountField'
import { PickField } from './PickField'
import type { PickOption } from './PickField'
import { useSession } from './session'
import { emptyValue, parseJson } from './settingSchema'
import type { Json, Picker, SchemaField } from './settingSchema'
import { today } from './components'

/**
 * The editor of a structured setting (Increment 161), drawn from its form: groups of fields, tables whose rows can be
 * added, removed and moved, lists, two-column tables, and pickers for accounts, funds, games, offices, bank accounts,
 * document kinds, users and numbering series, so nobody types JSON or codes from memory.
 */
export function SettingForm({ field, value, onChange, disabled }: { field: SchemaField; value: Json | undefined; onChange: (v: Json | undefined) => void; disabled?: boolean }) {
  return <FieldEditor field={field} value={value} onChange={onChange} disabled={disabled} where="" />
}

type Obj = { [k: string]: Json }
const isObj = (v: unknown): v is Obj => typeof v === 'object' && v !== null && !Array.isArray(v)
const SIMPLE = new Set(['TEXT', 'NUMBER', 'INTEGER', 'BOOLEAN', 'DATE', 'ENUM', 'PICK'])

interface EditorProps {
  field: SchemaField
  value: Json | undefined
  onChange: (v: Json | undefined) => void
  disabled?: boolean
  /** Where the field is ("Taxes, row 2"), for its accessible name. */
  where: string
  /** In a table cell: no visible label. */
  compact?: boolean
}

function aria(where: string, f: SchemaField) {
  return where ? `${f.label || f.name}, ${where}` : f.label || f.name
}

function FieldEditor(p: EditorProps) {
  switch (p.field.kind) {
    case 'OBJECT':
      return <ObjectEditor {...p} />
    case 'TABLE':
      return <TableEditor {...p} />
    case 'LIST':
      return <ListEditor {...p} />
    case 'MAP':
      return <MapEditor {...p} />
    default:
      return <ScalarEditor {...p} />
  }
}

function Title({ f }: { f: SchemaField }) {
  if (!f.label) return null
  return (
    <Box>
      <Typography variant="subtitle2" component="h4">{f.label}{f.required ? ' *' : ''}</Typography>
      {f.help && <Typography variant="caption" color="text.secondary">{f.help}</Typography>}
    </Box>
  )
}

function ObjectEditor({ field, value, onChange, disabled, where }: EditorProps) {
  const o = isObj(value) ? value : {}
  const set = (name: string) => (v: Json | undefined) => {
    const next: Obj = { ...o }
    if (v === undefined) delete next[name]
    else next[name] = v
    onChange(next)
  }
  const body = (
    <Stack sx={{ gap: 2 }}>
      {field.fields.map((c) => (
        <FieldEditor key={c.name} field={c} value={o[c.name]} onChange={set(c.name)} disabled={disabled} where={where} />
      ))}
    </Stack>
  )
  if (!field.label) return body
  return (
    <Paper variant="outlined" sx={{ p: 2 }}>
      <Title f={field} />
      <Box sx={{ mt: 1.5 }}>{body}</Box>
    </Paper>
  )
}

/** Up, down and remove buttons of one row. */
function RowActions({ i, count, label, move, remove, disabled }: { i: number; count: number; label: string; move: (from: number, to: number) => void; remove: (i: number) => void; disabled?: boolean }) {
  return (
    <Stack direction="row" sx={{ flexShrink: 0 }}>
      <Tooltip title="Move up"><span><IconButton size="small" aria-label={`Move ${label} up`} disabled={disabled || i === 0} onClick={() => move(i, i - 1)}>↑</IconButton></span></Tooltip>
      <Tooltip title="Move down"><span><IconButton size="small" aria-label={`Move ${label} down`} disabled={disabled || i === count - 1} onClick={() => move(i, i + 1)}>↓</IconButton></span></Tooltip>
      <Tooltip title="Remove"><span><IconButton size="small" aria-label={`Remove ${label}`} disabled={disabled} onClick={() => remove(i)}>×</IconButton></span></Tooltip>
    </Stack>
  )
}

function useRows(value: Json | undefined, onChange: (v: Json | undefined) => void) {
  const rows = Array.isArray(value) ? value : []
  return {
    rows,
    move: (from: number, to: number) => {
      const next = [...rows]
      const [x] = next.splice(from, 1)
      next.splice(to, 0, x as Json)
      onChange(next)
    },
    remove: (i: number) => onChange(rows.filter((_, k) => k !== i)),
    set: (i: number, v: Json | undefined) => onChange(rows.map((r, k) => (k === i ? (v ?? null) : r))),
    add: (v: Json) => onChange([...rows, v]),
  }
}

function TableEditor({ field, value, onChange, disabled, where }: EditorProps) {
  const { rows, move, remove, set, add } = useRows(value, onChange)
  const name = field.label || 'Rows'
  const flat = field.fields.every((c) => SIMPLE.has(c.kind))
  const keyField = field.fields.find((c) => c.unique && SIMPLE.has(c.kind))
  const rowName = (r: Json, i: number) => `${name} row ${i + 1}${keyField && isObj(r) && r[keyField.name] ? ` (${String(r[keyField.name])})` : ''}`
  const cell = (r: Json, i: number, c: SchemaField) => {
    const o = isObj(r) ? r : {}
    return (
      <FieldEditor field={c} value={o[c.name]} disabled={disabled} where={`${where ? `${where}, ` : ''}${name} row ${i + 1}`} compact={flat}
        onChange={(v) => {
          const next: Obj = { ...o }
          if (v === undefined) delete next[c.name]
          else next[c.name] = v
          set(i, next)
        }} />
    )
  }
  return (
    <Box>
      <Title f={field} />
      {flat ? (
        <Box sx={{ overflowX: 'auto', mt: 1 }}>
          <Table size="small" aria-label={name}>
            <TableHead>
              <TableRow>
                <TableCell sx={{ width: 32 }}>#</TableCell>
                {field.fields.map((c) => <TableCell key={c.name}>{c.label}{c.required ? ' *' : ''}{c.unit ? ` (${unitWord(c.unit)})` : ''}</TableCell>)}
                <TableCell align="right" />
              </TableRow>
            </TableHead>
            <TableBody>
              {rows.map((r, i) => (
                <TableRow key={i}>
                  <TableCell>{i + 1}</TableCell>
                  {field.fields.map((c) => <TableCell key={c.name} sx={{ minWidth: c.kind === 'BOOLEAN' ? 60 : 140, verticalAlign: 'top' }}>{cell(r, i, c)}</TableCell>)}
                  <TableCell align="right"><RowActions i={i} count={rows.length} label={rowName(r, i)} move={move} remove={remove} disabled={disabled} /></TableCell>
                </TableRow>
              ))}
              {rows.length === 0 && <TableRow><TableCell colSpan={field.fields.length + 2}><Typography variant="body2" color="text.secondary">No rows yet.</Typography></TableCell></TableRow>}
            </TableBody>
          </Table>
        </Box>
      ) : (
        <Stack sx={{ gap: 1.5, mt: 1 }}>
          {rows.map((r, i) => (
            <Paper key={i} variant="outlined" sx={{ p: 2 }} aria-label={rowName(r, i)} role="group">
              <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center', mb: 1 }}>
                <Typography variant="subtitle2">{rowName(r, i)}</Typography>
                <RowActions i={i} count={rows.length} label={rowName(r, i)} move={move} remove={remove} disabled={disabled} />
              </Stack>
              <Stack sx={{ gap: 2 }}>{field.fields.map((c) => <Box key={c.name}>{cell(r, i, c)}</Box>)}</Stack>
            </Paper>
          ))}
          {rows.length === 0 && <Typography variant="body2" color="text.secondary">No rows yet.</Typography>}
        </Stack>
      )}
      <Button size="small" sx={{ mt: 1 }} disabled={disabled} onClick={() => add(emptyValue({ ...field, kind: 'OBJECT', label: '' }) ?? {})}>Add row to {name}</Button>
    </Box>
  )
}

function ListEditor({ field, value, onChange, disabled, where }: EditorProps) {
  const { rows, move, remove, set, add } = useRows(value, onChange)
  const item = field.item!
  const name = field.label || 'List'
  return (
    <Box>
      <Title f={field} />
      <Stack sx={{ gap: 1, mt: 1 }}>
        {rows.map((r, i) => (
          <Stack key={i} direction="row" sx={{ gap: 1, alignItems: 'center' }}>
            <Typography variant="body2" color="text.secondary" sx={{ width: 24 }}>{i + 1}.</Typography>
            <Box sx={{ flex: 1, minWidth: 0 }}>
              <FieldEditor field={{ ...item, label: item.label || name }} value={r} onChange={(v) => set(i, v)} disabled={disabled} where={`${where ? `${where}, ` : ''}${name} entry ${i + 1}`} compact />
            </Box>
            <RowActions i={i} count={rows.length} label={`${name} entry ${i + 1}`} move={move} remove={remove} disabled={disabled} />
          </Stack>
        ))}
        {rows.length === 0 && <Typography variant="body2" color="text.secondary">None.</Typography>}
      </Stack>
      <Button size="small" sx={{ mt: 1 }} disabled={disabled} onClick={() => add((emptyValue(item) ?? '') as Json)}>Add to {name}</Button>
    </Box>
  )
}

function MapEditor({ field, value, onChange, disabled, where }: EditorProps) {
  const o = isObj(value) ? value : {}
  const entries = Object.entries(o)
  const name = field.label || 'Entries'
  const keyField = field.key!
  const valueField = field.item!
  const rename = (from: string, to: string) => {
    if (from === to || (to in o && to !== '')) return
    const next: Obj = {}
    for (const [k, v] of entries) next[k === from ? to : k] = v
    onChange(next)
  }
  return (
    <Box>
      <Title f={field} />
      <Table size="small" aria-label={name} sx={{ mt: 1 }}>
        <TableHead>
          <TableRow><TableCell>{keyField.label}</TableCell><TableCell>{valueField.label}{valueField.unit ? ` (${unitWord(valueField.unit)})` : ''}</TableCell><TableCell align="right" /></TableRow>
        </TableHead>
        <TableBody>
          {entries.map(([k, v], i) => (
            <TableRow key={i}>
              <TableCell sx={{ minWidth: 180, verticalAlign: 'top' }}>
                <FieldEditor field={keyField} value={k} onChange={(nk) => rename(k, typeof nk === 'string' ? nk : '')} disabled={disabled} where={`${where ? `${where}, ` : ''}${name} entry ${i + 1}`} compact />
              </TableCell>
              <TableCell sx={{ minWidth: 180, verticalAlign: 'top' }}>
                <FieldEditor field={valueField} value={v} onChange={(nv) => onChange({ ...o, [k]: nv ?? null })} disabled={disabled} where={`${where ? `${where}, ` : ''}${name} ${k || `entry ${i + 1}`}`} compact />
              </TableCell>
              <TableCell align="right">
                <Tooltip title="Remove"><span><IconButton size="small" aria-label={`Remove ${name} ${k || `entry ${i + 1}`}`} disabled={disabled}
                  onClick={() => { const next = { ...o }; delete next[k]; onChange(next) }}>×</IconButton></span></Tooltip>
              </TableCell>
            </TableRow>
          ))}
          {entries.length === 0 && <TableRow><TableCell colSpan={3}><Typography variant="body2" color="text.secondary">None.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
      <Button size="small" sx={{ mt: 1 }} disabled={disabled || '' in o} onClick={() => onChange({ ...o, '': (emptyValue(valueField) ?? null) as Json })}>Add to {name}</Button>
    </Box>
  )
}

function unitWord(unit: string) {
  return unit === 'fraction' ? '0.05 = 5%' : unit === 'percent' ? '%' : unit === 'pesos' ? '₱' : unit
}

function ScalarEditor({ field: f, value, onChange, disabled, where, compact }: EditorProps) {
  const label = compact ? undefined : `${f.label}`
  const name = aria(where, f)
  const helper = compact ? undefined : f.help ?? undefined
  const common = { size: 'small' as const, fullWidth: true, disabled, required: f.required, label, helperText: helper }
  switch (f.kind) {
    case 'BOOLEAN':
      return (
        <FormControlLabel label={compact ? '' : f.label} disabled={disabled}
          control={<Switch checked={value === true} onChange={(e) => onChange(e.target.checked)} slotProps={{ input: { 'aria-label': name } }} />} />
      )
    case 'NUMBER':
    case 'INTEGER': {
      const shown = typeof value === 'number' ? String(value) : typeof value === 'string' ? value : ''
      const pct = f.unit === 'fraction' && typeof value === 'number' ? ` = ${Number((value * 100).toFixed(8))}%` : ''
      return (
        <TextField {...common} value={shown} helperText={compact ? (pct || undefined) : [helper, f.unit === 'fraction' ? `0.05 means 5%${pct ? `; now${pct}` : ''}` : ''].filter(Boolean).join(' · ') || undefined}
          onChange={(e) => {
            const t = e.target.value.trim()
            if (t === '') return onChange(undefined)
            const n = Number(t)
            onChange(Number.isNaN(n) || t.endsWith('.') ? t : n)
          }}
          slotProps={{
            htmlInput: { inputMode: 'decimal', 'aria-label': name },
            input: {
              startAdornment: f.unit === 'pesos' ? <InputAdornment position="start">₱</InputAdornment> : undefined,
              endAdornment: f.unit && !['pesos', 'fraction'].includes(f.unit) ? <InputAdornment position="end">{f.unit === 'percent' ? '%' : f.unit}</InputAdornment> : undefined,
            },
          }} />
      )
    }
    case 'DATE':
      return <TextField {...common} type="date" value={typeof value === 'string' ? value : ''} onChange={(e) => onChange(e.target.value || undefined)}
        slotProps={{ inputLabel: { shrink: true }, htmlInput: { 'aria-label': name, placeholder: today() } }} />
    case 'ENUM': {
      const options: PickOption[] = f.options.map((o) => ({ value: o.value, label: o.label }))
      if (typeof value === 'string' && value && !options.some((o) => o.value === value)) options.push({ value, label: `${value} (not on the list)` })
      return <PickField {...common} options={f.required ? options : [{ value: '', label: '(none)' }, ...options]} value={typeof value === 'string' ? value : ''}
        onChange={(e) => onChange(e.target.value || undefined)} slotProps={{ htmlInput: { 'aria-label': name } }} />
    }
    case 'PICK':
      return <CodePicker f={f} value={typeof value === 'string' ? value : ''} onChange={(v) => onChange(v || undefined)} disabled={disabled} label={label} name={name} helper={helper} />
    case 'LONG_TEXT':
      return <TextField {...common} multiline minRows={compact ? 1 : 3} value={typeof value === 'string' ? value : ''} onChange={(e) => onChange(e.target.value)}
        slotProps={{ htmlInput: { 'aria-label': name, maxLength: f.maxLength ?? undefined } }} />
    default:
      return <TextField {...common} value={typeof value === 'string' ? value : value === undefined || value === null ? '' : String(value)} onChange={(e) => onChange(e.target.value)}
        slotProps={{ htmlInput: { 'aria-label': name, maxLength: f.maxLength ?? undefined } }} />
  }
}

function useLookup<T>(key: string, url: string, enabled: boolean) {
  return useQuery({ queryKey: ['lookup', key], queryFn: () => api<T>(url), staleTime: 60_000, retry: false, enabled })
}

/** The choices of a picker, from the records already in the system; what is typed is kept when a list cannot be read. */
function usePickerOptions(picker: Picker | null): { options: PickOption[]; free: boolean } {
  const { can } = useSession()
  const on = (p: Picker) => picker === p
  const funds = useLookup<Ref[]>('funds', '/api/v1/org/funds', on('FUND'))
  const games = useLookup<Game[]>('games', '/api/v1/revenue/games', on('GAME'))
  const units = useLookup<UnitNode[]>('units', '/api/v1/org/units', on('OFFICE') || on('OFFICE_TYPE'))
  const banks = useLookup<BankAccount[]>('bank-accounts', '/api/v1/cash/bank-accounts', on('BANK_ACCOUNT'))
  const docs = useLookup<WorkflowDefinition[]>('workflow-definitions', '/api/v1/workflow/definitions', on('DOCUMENT_KIND') && can('wf:definition:read'))
  const users = useLookup<User[]>('users', '/api/v1/iam/users', on('USER') && can('iam:user:read'))
  const roles = useLookup<Role[]>('roles', '/api/v1/iam/roles', on('ROLE') && can('iam:role:read'))
  const series = useLookup<NumberSeries[]>('series', '/api/v1/numbering/series', on('SERIES'))
  const suppliers = useLookup<Supplier[]>('suppliers-all', '/api/v1/suppliers?q=&status=ACTIVE', on('SUPPLIER'))
  const natures = useLookup<string[]>('cash-natures', '/api/v1/cash/natures', on('COLLECTION_NATURE'))
  const taxes = useLookup<{ value: string }>('bill-tax-rates', `/api/v1/config/effective?key=bill.tax-rates&date=${today()}`, on('TAX_CODE'))
  switch (picker) {
    case 'FUND': return { options: (funds.data ?? []).map((f) => ({ value: f.code, label: f.name })), free: funds.isError }
    case 'GAME': return { options: [{ value: '*', label: '* · Every game without its own entry' }, ...(games.data ?? []).map((g) => ({ value: g.code, label: `${g.code} · ${g.name}` })),
      ...[...new Set((games.data ?? []).map((g) => g.productLine).filter((x): x is string => !!x))].map((pl) => ({ value: pl, label: `${pl} · product line` }))], free: true }
    case 'OFFICE': return { options: (units.data ?? []).map((u) => ({ value: u.code, label: `${u.code} · ${u.name}` })), free: units.isError }
    case 'OFFICE_TYPE': return { options: [...new Set((units.data ?? []).map((u) => u.unitType.toUpperCase()))].map((t) => ({ value: t, label: t.charAt(0) + t.slice(1).toLowerCase().replaceAll('_', ' ') })), free: true }
    case 'BANK_ACCOUNT': return { options: (banks.data ?? []).map((b) => ({ value: b.code, label: `${b.code} · ${b.bankName} ${b.accountNumberMasked}` })), free: banks.isError }
    case 'DOCUMENT_KIND': return { options: (docs.data ?? []).map((d) => ({ value: d.documentType, label: d.name })), free: true }
    case 'USER': return { options: (users.data ?? []).filter((u) => u.upn && u.status === 'ACTIVE').map((u) => ({ value: u.upn!.toLowerCase(), label: `${u.displayName ?? u.upn} · ${u.upn}` })), free: true }
    case 'ROLE': return { options: (roles.data ?? []).map((r) => ({ value: r.code, label: r.name })), free: roles.isError }
    case 'SERIES': return { options: (series.data ?? []).map((s) => ({ value: s.code, label: `${s.name} (${s.code})` })), free: series.isError }
    case 'SUPPLIER': return { options: (suppliers.data ?? []).map((s) => ({ value: s.code, label: `${s.code} · ${s.name ?? ''}` })), free: suppliers.isError }
    case 'COLLECTION_NATURE': return { options: (natures.data ?? []).map((n) => ({ value: n, label: n.charAt(0) + n.slice(1).toLowerCase().replaceAll('_', ' ') })), free: true }
    case 'TAX_CODE': {
      const list = parseJson(taxes.data?.value ?? '[]')
      const rows = Array.isArray(list) ? list.filter(isObj) : []
      return { options: rows.map((t) => ({ value: String(t.code), label: `${String(t.code)} · ${String(t.name ?? '')}` })), free: true }
    }
    default: return { options: [], free: true }
  }
}

function CodePicker({ f, value, onChange, disabled, label, name, helper }: { f: SchemaField; value: string; onChange: (v: string) => void; disabled?: boolean; label?: string; name: string; helper?: string }) {
  if (f.picker === 'ACCOUNT' || f.picker === 'ACCOUNT_PREFIX') {
    return <AccountField value={value} onChange={onChange} rule={f.picker === 'ACCOUNT' ? ACCOUNTS.entry : ACCOUNTS.report} label={label ?? ''} width="100%"
      required={f.required} helperText={helper} ariaLabel={name} disabled={disabled} />
  }
  return <PickerSelect f={f} value={value} onChange={onChange} disabled={disabled} label={label} name={name} helper={helper} />
}

function PickerSelect({ f, value, onChange, disabled, label, name, helper }: { f: SchemaField; value: string; onChange: (v: string) => void; disabled?: boolean; label?: string; name: string; helper?: string }) {
  const { options, free } = usePickerOptions(f.picker)
  return <PickField size="small" fullWidth options={options} freeSolo={free} value={value} onChange={(e) => onChange(e.target.value)} disabled={disabled}
    label={label} required={f.required} helperText={helper} slotProps={{ htmlInput: { 'aria-label': name } }} />
}
