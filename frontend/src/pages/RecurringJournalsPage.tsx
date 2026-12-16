import { useOfficeUnits } from '../app/offices'
import { TRANS_CODE_NAMES, TransPartyField } from '../app/lookups'
import {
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
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { api } from '../api/client'
import type { AccountNode, Ref, RecurringTemplate } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, today, useAction } from '../app/components'
import { ACCOUNTS, AccountField } from '../app/AccountField'
import { useSession } from '../app/session'
import { draftTotals, peso } from './JournalsPage'
import { PickField } from '../app/PickField'

export function RecurringJournalsPage() {
  const { can } = useSession()
  const list = useQuery({ queryKey: ['recurring'], queryFn: () => api<RecurringTemplate[]>('/api/v1/accounting/recurring-journals') })
  const [creating, setCreating] = useState(false)
  const [editing, setEditing] = useState<RecurringTemplate | null>(null)
  const [stopping, setStopping] = useState<RecurringTemplate | null>(null)
  const stop = useAction((reason: string) => api(`/api/v1/accounting/recurring-journals/${stopping!.id}/deactivate`, { method: 'POST', body: { reason } }), [['recurring']])
  return (
    <>
      <PageHeader title="Recurring journals"
        subtitle="Templates that prepare a draft journal for their owner on each run date. The draft is reviewed and submitted for approval like any journal; nothing posts by itself."
        actions={can('acct:journal:create') && <Button variant="contained" onClick={() => setCreating(true)}>New template</Button>} />
      <ErrorAlert error={list.error} />
      <Table size="small" aria-label="Recurring journals">
        <TableHead><TableRow><TableCell>Name</TableCell><TableCell>Frequency</TableCell><TableCell>Next run</TableCell><TableCell>Ends</TableCell><TableCell align="right">Amount</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((t) => (
            <TableRow key={t.id}>
              <TableCell>{t.name}<div style={{ fontSize: 12, opacity: 0.7 }}>{t.description}</div></TableCell>
              <TableCell>{t.frequency.toLowerCase()}</TableCell>
              <TableCell>{t.active ? formatDate(t.nextRunDate) : '—'}</TableCell>
              <TableCell>{t.endDate ? formatDate(t.endDate) : 'no end'}</TableCell>
              <TableCell align="right">{peso(t.lines.reduce((s, l) => s + (l.debit ?? 0), 0))}</TableCell>
              <TableCell><Chip size="small" color={t.active ? 'success' : 'default'} label={t.active ? 'active' : 'stopped'} /></TableCell>
              <TableCell align="right">
                {t.lastJournalId && <Button size="small" component={Link} to={`/journals?id=${t.lastJournalId}`}>Last draft</Button>}
                {t.active && t.mine && <Button size="small" onClick={() => setEditing(t)}>Edit</Button>}
                {t.active && t.mine && <Button size="small" color="error" onClick={() => setStopping(t)}>Stop</Button>}
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={7}>No templates.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <TemplateDialog onClose={() => setCreating(false)} />}
      {editing && <TemplateDialog template={editing} onClose={() => setEditing(null)} />}
      {stopping && (
        <ReasonDialog open title={`Stop ${stopping.name}`} confirmLabel="Stop" danger busy={stop.isPending} error={stop.error}
          onConfirm={(r) => stop.mutate(r, { onSuccess: () => setStopping(null) })} onClose={() => setStopping(null)} />
      )}
    </>
  )
}

interface Line { accountCode: string; fundCode: string; orgUnitId: string; debit: string; credit: string; subledgerType: string; subledgerRef: string }

function TemplateDialog({ template, onClose }: { template?: RecurringTemplate; onClose: () => void }) {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const units = useOfficeUnits() // a branch user picks only their offices (Inc 167)
  const [form, setForm] = useState(template
    ? { name: template.name, description: template.description, frequency: template.frequency, firstRunDate: template.nextRunDate, endDate: template.endDate ?? '' }
    : { name: '', description: '', frequency: 'MONTHLY', firstRunDate: today(), endDate: '' })
  const [lines, setLines] = useState<Line[]>(template
    ? template.lines.map((l) => ({ accountCode: l.accountCode, fundCode: l.fundCode, orgUnitId: l.orgUnitId, debit: l.debit ? String(l.debit) : '', credit: l.credit ? String(l.credit) : '',
      subledgerType: l.subledgerType ?? '', subledgerRef: l.subledgerRef ?? '' }))
    : [
      { accountCode: '', fundCode: '', orgUnitId: '', debit: '', credit: '', subledgerType: '', subledgerRef: '' },
      { accountCode: '', fundCode: '', orgUnitId: '', debit: '', credit: '', subledgerType: '', subledgerRef: '' },
    ])
  const save = useAction(() => api(template ? `/api/v1/accounting/recurring-journals/${template.id}` : '/api/v1/accounting/recurring-journals', {
    method: template ? 'PUT' : 'POST',
    body: { ...form, endDate: form.endDate || null, lines: lines.map((l) => ({ ...l, debit: l.debit || null, credit: l.credit || null, subledgerType: l.subledgerType || null, subledgerRef: l.subledgerRef || null })) },
  }), [['recurring']])
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  const setLine = (i: number, patch: Partial<Line>) => setLines(lines.map((l, j) => (j === i ? { ...l, ...patch } : l)))
  // the Trans Code comes from the account, as on a journal entry; a party picked for another code is cleared
  const chart = useQuery({ queryKey: ['accounts', form.firstRunDate], queryFn: () => api<AccountNode[]>(`/api/v1/accounting/accounts?asOf=${form.firstRunDate}`) })
  const byCode = new Map((chart.data ?? []).map((a) => [a.code, a]))
  const setAccount = (i: number, code: string) => {
    const type = byCode.get(code)?.subledgerType ?? ''
    setLine(i, { accountCode: code, subledgerType: type, ...(type !== lines[i]?.subledgerType ? { subledgerRef: '' } : {}) })
  }
  const totals = draftTotals(lines)
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{template ? `Edit ${template.name}` : 'New recurring journal'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack direction="row" sx={{ gap: 2, my: 1 }}>
          <TextField label="Name" value={form.name} onChange={set('name')} required sx={{ flex: 1 }} />
          <TextField label="Journal description" value={form.description} onChange={set('description')} required sx={{ flex: 2 }} />
        </Stack>
        <Stack direction="row" sx={{ gap: 2, mb: 1, flexWrap: 'wrap' }}>
          <PickField label="Frequency" value={form.frequency} onChange={set('frequency')}>
            <MenuItem value="MONTHLY">Monthly</MenuItem><MenuItem value="QUARTERLY">Quarterly</MenuItem><MenuItem value="ANNUALLY">Annually</MenuItem>
          </PickField>
          <TextField type="date" label={template ? 'Next run' : 'First run'} value={form.firstRunDate} onChange={set('firstRunDate')} slotProps={{ inputLabel: { shrink: true } }} helperText="Day 1–28" />
          <TextField type="date" label="Ends" value={form.endDate} onChange={set('endDate')} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
        <Table size="small" sx={{ '& td, & th': { px: 0.75 } }}>
          <TableHead><TableRow><TableCell>Account code</TableCell><TableCell>Fund</TableCell><TableCell>Financial unit</TableCell><TableCell>Trans Code / Trans Party</TableCell><TableCell>Debit</TableCell><TableCell>Credit</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {lines.map((l, i) => (
              <TableRow key={i}>
                <TableCell><AccountField label="" ariaLabel="Account" value={l.accountCode} onChange={(code) => setAccount(i, code)} rule={ACCOUNTS.entry} width={300} /></TableCell>
                <TableCell><PickField size="small" value={l.fundCode} onChange={(e) => setLine(i, { fundCode: e.target.value })} sx={{ width: 190, minWidth: 190 }} aria-label="Fund">
                  {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
                </PickField></TableCell>
                <TableCell><PickField size="small" value={l.orgUnitId} onChange={(e) => setLine(i, { orgUnitId: e.target.value })} sx={{ width: 260, minWidth: 260 }} aria-label="Financial unit">
                  {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} {u.name}</MenuItem>)}
                </PickField></TableCell>
                <TableCell>
                  <TransPartyField size="small" code={l.subledgerType} value={l.subledgerRef} onChange={(e) => setLine(i, { subledgerRef: String(e.target.value ?? '') })}
                    label="" aria-label="Trans Code / Trans Party" sx={{ width: 240, minWidth: 240 }} required={byCode.get(l.accountCode)?.controlAccount}
                    placeholder={l.subledgerType ? `Pick the ${TRANS_CODE_NAMES[l.subledgerType]?.toLowerCase() ?? l.subledgerType}` : ''}
                    helperText={l.subledgerType ? `Trans Code: ${TRANS_CODE_NAMES[l.subledgerType] ?? l.subledgerType}` : undefined} />
                </TableCell>
                <TableCell><TextField size="small" value={l.debit} onChange={(e) => setLine(i, { debit: e.target.value })} aria-label="Debit" slotProps={{ htmlInput: { inputMode: 'decimal' } }} /></TableCell>
                <TableCell><TextField size="small" value={l.credit} onChange={(e) => setLine(i, { credit: e.target.value })} aria-label="Credit" slotProps={{ htmlInput: { inputMode: 'decimal' } }} /></TableCell>
                <TableCell><IconButton size="small" aria-label={`Remove line ${i + 1}`} onClick={() => setLines(lines.filter((_, j) => j !== i))}>×</IconButton></TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
        <Stack direction="row" sx={{ gap: 2, mt: 1, alignItems: 'center' }}>
          <Button size="small" onClick={() => setLines([...lines, { accountCode: '', fundCode: lines.at(-1)?.fundCode ?? '', orgUnitId: lines.at(-1)?.orgUnitId ?? '', debit: '', credit: '', subledgerType: '', subledgerRef: '' }])}>Add line</Button>
          <Chip size="small" color={totals.balanced ? 'success' : 'warning'} label={`${peso(totals.debit)} / ${peso(totals.credit)}`} />
        </Stack>
        <Alert severity="info" sx={{ mt: 2 }}>Each run creates a draft in your name, dated the run date. You submit it for approval as usual.
          {template && ' Changes apply to future runs; drafts already created stay as they are.'}</Alert>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !form.name.trim() || !form.description.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>{template ? 'Save' : 'Create'}</Button>
      </DialogActions>
    </Dialog>
  )
}
