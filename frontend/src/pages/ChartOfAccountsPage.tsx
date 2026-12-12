import {
  Alert,
  Button,
  Checkbox,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  MenuItem,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  Tab,
  TableRow,
  Tabs,
  TextField,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useMemo, useState } from 'react'
import { api } from '../api/client'
import type { AccountChange, AccountNode, AccountVersion } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, today, useAction } from '../app/components'
import { useSession } from '../app/session'
import { PickField } from '../app/PickField'
import { SuggestField } from '../app/lookups'
import { ChangeLog, DeleteAccountDialog, SegmentReportPanel, SegmentsPanel, VersionsPanel } from './ChartControl'
import { useSearchParams } from 'react-router'

const TYPES = ['ASSET', 'LIABILITY', 'EQUITY', 'INCOME', 'EXPENSE']
const TYPE_LABELS: Record<string, string> = { ASSET: 'Asset', LIABILITY: 'Liability', EQUITY: 'Equity', INCOME: 'Income', EXPENSE: 'Expense' }

/** Accounts in tree order with their depth, from the flat list the API returns. */
export function treeOrder(accounts: AccountNode[]): { node: AccountNode; depth: number }[] {
  const children = new Map<string | null, AccountNode[]>()
  const codes = new Set(accounts.map((a) => a.code))
  for (const a of accounts) {
    const parent = a.parentCode && codes.has(a.parentCode) ? a.parentCode : null
    children.set(parent, [...(children.get(parent) ?? []), a])
  }
  const out: { node: AccountNode; depth: number }[] = []
  const walk = (parent: string | null, depth: number) => {
    for (const a of (children.get(parent) ?? []).sort((x, y) => x.code.localeCompare(y.code))) {
      out.push({ node: a, depth })
      walk(a.code, depth + 1)
    }
  }
  walk(null, 0)
  return out
}

/** The chart, its segments, the ledger by segment and its versions (TOR 3.1-3.7), one tab each. */
export function ChartOfAccountsPage() {
  const [params, setParams] = useSearchParams()
  const tab = params.get('tab') ?? 'accounts'
  return (
    <>
      {tab !== 'accounts' && <PageHeader title="Chart of accounts" subtitle="Segments, value lists and versions of the chart; every change is approved by another person and kept." />}
      <Tabs value={tab} onChange={(_, v) => setParams({ tab: v })} sx={{ mb: 2 }}>
        <Tab value="accounts" label="Accounts" />
        <Tab value="segments" label="Segments and value lists" />
        <Tab value="segment-report" label="Ledger by segment" />
        <Tab value="versions" label="Versions and deletions" />
      </Tabs>
      {tab === 'accounts' && <AccountsTab />}
      {tab === 'segments' && <SegmentsPanel />}
      {tab === 'segment-report' && <SegmentReportPanel />}
      {tab === 'versions' && <VersionsPanel />}
    </>
  )
}

function AccountsTab() {
  const { can } = useSession()
  const [asOf, setAsOf] = useState(today())
  const [search, setSearch] = useState('')
  const accounts = useQuery({ queryKey: ['accounts', asOf], queryFn: () => api<AccountNode[]>(`/api/v1/accounting/accounts?asOf=${asOf}`) })
  const pending = useQuery({ queryKey: ['account-changes'], queryFn: () => api<AccountChange[]>('/api/v1/accounting/account-changes') })
  const [creating, setCreating] = useState(false)
  const [changing, setChanging] = useState<AccountNode | null>(null)
  const [historyOf, setHistoryOf] = useState<string | null>(null)
  const [deleting, setDeleting] = useState<AccountNode | null>(null)
  const rows = useMemo(() => {
    const q = search.trim().toLowerCase()
    const all = treeOrder(accounts.data ?? [])
    return q ? all.filter((r) => r.node.code.toLowerCase().includes(q) || r.node.name.toLowerCase().includes(q)) : all
  }, [accounts.data, search])
  return (
    <>
      <PageHeader title="Chart of accounts"
        subtitle="Accounts as they stood on the chosen date. New accounts and changes take effect only after approval; history is kept, never rewritten."
        actions={(
          <Stack direction="row" sx={{ gap: 1 }}>
            <Button href={`/api/v1/accounting/accounts-export.xlsx?asOf=${asOf}`}>Export Excel</Button>
            {can('acct:coa:manage') && <Button variant="contained" onClick={() => setCreating(true)}>New account</Button>}
          </Stack>
        )} />
      <Stack direction="row" sx={{ gap: 2, mb: 2 }}>
        <TextField type="date" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField label="Find code or title" value={search} onChange={(e) => setSearch(e.target.value)} sx={{ flex: 1 }} />
      </Stack>
      {(pending.data?.length ?? 0) > 0 && (
        <Alert severity="info" sx={{ mb: 2 }}>
          {pending.data!.length} change(s) awaiting approval: {pending.data!.map((c) => `${c.kind === 'CREATE' ? 'new' : c.kind === 'DELETE' ? 'delete' : 'change'} ${c.accountCode}`).join(', ')}.
          Approvers act on them under Approvals.
        </Alert>
      )}
      <ErrorAlert error={accounts.error} />
      <Table size="small" aria-label="Chart of accounts">
        <TableHead>
          <TableRow><TableCell>Code</TableCell><TableCell>Title</TableCell><TableCell>Type</TableCell><TableCell>Kind</TableCell><TableCell>Since</TableCell><TableCell align="right" /></TableRow>
        </TableHead>
        <TableBody>
          {rows.map(({ node: a, depth }) => (
            <TableRow key={a.id}>
              <TableCell sx={{ fontFamily: 'monospace', pl: 2 + depth * 2 }}>{a.code}</TableCell>
              <TableCell sx={{ fontWeight: a.postable ? 400 : 600 }}>{a.name}</TableCell>
              <TableCell>{TYPE_LABELS[a.type] ?? a.type}</TableCell>
              <TableCell>
                <Stack direction="row" sx={{ gap: 0.5 }}>
                  <Chip size="small" label={a.postable ? 'Detail' : 'Summary'} variant="outlined" />
                  {a.controlAccount && <Chip size="small" label={`Control: ${a.subledgerType}`} color="info" variant="outlined" />}
                  {a.contra && <Chip size="small" label={`Contra · ${a.normalBalance === 'CREDIT' ? 'credit' : 'debit'} balance`} variant="outlined" />}
                  {!a.active && <Chip size="small" label="Inactive" color="warning" />}
                </Stack>
              </TableCell>
              <TableCell>{formatDate(a.validFrom)}</TableCell>
              <TableCell align="right">
                <Button size="small" onClick={() => setHistoryOf(a.code)}>History</Button>
                {can('acct:coa:manage') && <Button size="small" onClick={() => setChanging(a)}>Change</Button>}
                {can('acct:coa:delete') && <Button size="small" color="error" onClick={() => setDeleting(a)}>Delete</Button>}
              </TableCell>
            </TableRow>
          ))}
          {accounts.data?.length === 0 && <TableRow><TableCell colSpan={6}>No accounts on this date. Load the chart under Imports (Chart of accounts) or add accounts one by one.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {creating && <AccountDialog accounts={accounts.data ?? []} onClose={() => setCreating(false)} />}
      {changing && <AccountDialog accounts={accounts.data ?? []} account={changing} onClose={() => setChanging(null)} />}
      {historyOf && <HistoryDialog code={historyOf} onClose={() => setHistoryOf(null)} />}
      {deleting && <DeleteAccountDialog code={deleting.code} name={deleting.name} onClose={() => setDeleting(null)} />}
    </>
  )
}

function AccountDialog({ account, accounts, onClose }: { account?: AccountNode; accounts: AccountNode[]; onClose: () => void }) {
  const [form, setForm] = useState({
    code: account?.code ?? '',
    type: account?.type ?? 'ASSET',
    name: account?.name ?? '',
    parentCode: account?.parentCode ?? '',
    postable: account?.postable ?? true,
    controlAccount: account?.controlAccount ?? false,
    subledgerType: account?.subledgerType ?? '',
    active: account?.active ?? true,
    effectiveFrom: today(),
    reason: '',
  })
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  const subledgerTypes = useQuery({ queryKey: ['subledger-types'], retry: false, queryFn: () => api<string[]>('/api/v1/accounting/reports/subledger-types') })
  const flag = (k: 'postable' | 'controlAccount' | 'active') => (_: unknown, checked: boolean) => setForm({ ...form, [k]: checked })
  const parents = accounts.filter((a) => !a.postable && a.type === form.type && a.code !== account?.code)
  const save = useAction(() => account
    ? api(`/api/v1/accounting/accounts/${encodeURIComponent(account.code)}/changes`, {
      method: 'POST',
      body: {
        name: form.name !== account.name ? form.name : null,
        parentCode: form.parentCode && form.parentCode !== account.parentCode ? form.parentCode : null,
        moveToRoot: !form.parentCode && !!account.parentCode,
        postable: form.postable, controlAccount: form.controlAccount,
        subledgerType: form.subledgerType || null, active: form.active,
        effectiveFrom: form.effectiveFrom, reason: form.reason,
      },
    })
    : api('/api/v1/accounting/accounts', {
      method: 'POST',
      body: { ...form, parentCode: form.parentCode || null, subledgerType: form.subledgerType || null },
    }), [['accounts'], ['account-changes'], ['my-submissions']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{account ? `Change account ${account.code}` : 'New account'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Code" value={form.code} onChange={set('code')} required disabled={!!account}
            helperText="Letters, digits, '.' and '-'; the code never changes once created" />
          <PickField label="Type" value={form.type} onChange={set('type')} disabled={!!account}>
            {TYPES.map((t) => <MenuItem key={t} value={t}>{TYPE_LABELS[t]}</MenuItem>)}
          </PickField>
          <TextField label="Title / description" value={form.name} onChange={set('name')} required multiline
            slotProps={{ htmlInput: { maxLength: 1000 } }} helperText={`${form.name.length}/1000`} />
          <PickField label="Parent (summary account)" value={form.parentCode} onChange={set('parentCode')}>
            <MenuItem value="">— top level —</MenuItem>
            {parents.map((p) => <MenuItem key={p.code} value={p.code}>{p.code} {p.name}</MenuItem>)}
          </PickField>
          <FormControlLabel control={<Checkbox checked={form.postable} onChange={flag('postable')} />} label="Detail account (takes entries)" />
          <FormControlLabel control={<Checkbox checked={form.controlAccount} onChange={flag('controlAccount')} />} label="Control account (entries need a subledger reference)" />
          {form.controlAccount && <SuggestField label="Subledger type" values={['SUPPLIER', 'AGENT', 'EMPLOYEE', 'CUSTOMER', ...(subledgerTypes.data ?? [])]} value={form.subledgerType} onChange={set('subledgerType')} required helperText="Whose ledger keeps the detail" />}
          {account && <FormControlLabel control={<Checkbox checked={form.active} onChange={flag('active')} />} label="Active" />}
          <TextField type="date" label="Effective from" value={form.effectiveFrom} onChange={set('effectiveFrom')} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField label="Reason / authority" value={form.reason} onChange={set('reason')} required multiline />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !form.reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>
          Submit for approval
        </Button>
      </DialogActions>
    </Dialog>
  )
}

function HistoryDialog({ code, onClose }: { code: string; onClose: () => void }) {
  const history = useQuery({ queryKey: ['account-history', code], queryFn: () => api<AccountVersion[]>(`/api/v1/accounting/accounts/${encodeURIComponent(code)}/history`) })
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>History — {code}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={history.error} />
        <Table size="small">
          <TableHead><TableRow><TableCell>From</TableCell><TableCell>To</TableCell><TableCell>Title</TableCell><TableCell>Parent</TableCell><TableCell>Status</TableCell><TableCell>Reason</TableCell></TableRow></TableHead>
          <TableBody>
            {(history.data ?? []).map((v) => (
              <TableRow key={v.validFrom}>
                <TableCell>{formatDate(v.validFrom)}</TableCell><TableCell>{v.validTo ? formatDate(v.validTo) : 'open'}</TableCell>
                <TableCell>{v.name}</TableCell><TableCell>{v.parentCode ?? '—'}</TableCell>
                <TableCell>{v.active ? 'Active' : 'Inactive'}{v.postable ? '' : ', summary'}</TableCell><TableCell>{v.changeReason}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
        <ChangeLog code={code} />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}
