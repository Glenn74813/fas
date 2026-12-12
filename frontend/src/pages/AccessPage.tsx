import {
  Alert,
  Button,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Card,
  CardContent,
  Checkbox,
  Chip,
  FormControlLabel,
  MenuItem,
  Stack,
  Tab,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  Tabs,
  TextField,
  Typography,
  Link,
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link as RouterLink } from 'react-router'
import { api } from '../api/client'
import type { Grant, Ref, Role, UnitNode, User } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, today, useAction } from '../app/components'
import { PrintButton } from '../app/PrintDocument'
import { useFundNames } from '../app/names'
import { useSession } from '../app/session'
import { SystemClients } from './SystemClients'
import { PickField } from '../app/PickField'

export function AccessPage() {
  const { can } = useSession()
  const tabs = [
    can('iam:grant:read') && { id: 'pending', label: 'Pending approvals' },
    can('iam:grant:request') && { id: 'request', label: 'Request access' },
    can('iam:user:read') && { id: 'users', label: 'Users' },
    can('iam:apikey:manage') && { id: 'clients', label: 'System clients' },
  ].filter(Boolean) as { id: string; label: string }[]
  const [tab, setTab] = useState(tabs[0]?.id ?? 'pending')
  return (
    <>
      <PageHeader title="Users and access"
        actions={can('iam:grant:read') && <>
          <PrintButton type="USER_MASTER_LIST" docRef={today()} label="Print user master list" title="User master list" />
          <PrintButton type="ACCESS_REVIEW" docRef={today()} label="Print access review" title="User access review" />
        </>}
        subtitle="Access is granted per role, optionally limited to an org unit or fund, and becomes active only after someone other than the requester and the grantee approves it." />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }}>
        {tabs.map((t) => <Tab key={t.id} value={t.id} label={t.label} />)}
      </Tabs>
      {tab === 'pending' && <PendingGrants />}
      {tab === 'request' && <RequestAccess />}
      {tab === 'users' && <Users />}
      {tab === 'clients' && <SystemClients />}
    </>
  )
}

function useUsers() {
  return useQuery({ queryKey: ['users'], queryFn: () => api<User[]>('/api/v1/iam/users') })
}

function PendingGrants() {
  const fundName = useFundNames()
  const pending = useQuery({ queryKey: ['grants', 'pending'], queryFn: () => api<Grant[]>('/api/v1/iam/grants') })
  const users = useUsers()
  const nameOf = (id: string) => users.data?.find((u) => u.id === id)?.displayName ?? id.slice(0, 8)
  return (
    <>
      <Alert severity="info" sx={{ mb: 2 }}>
        Requests are decided under <Link component={RouterLink} to="/tasks">Approvals</Link>. Nobody can approve a request
        they made or access for themselves, and conflicting role pairs are refused.
      </Alert>
      <ErrorAlert error={pending.error} />
      <Table size="small" aria-label="Pending access requests">
        <TableHead>
          <TableRow>
            <TableCell>User</TableCell><TableCell>Role</TableCell><TableCell>Scope</TableCell>
            <TableCell>Period</TableCell><TableCell>Reason</TableCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {(pending.data ?? []).map((g) => (
            <TableRow key={g.id}>
              <TableCell>{nameOf(g.userId)}</TableCell>
              <TableCell><Chip size="small" label={g.roleCode} /></TableCell>
              <TableCell>{g.orgUnitId ? `Org unit${g.includeDescendants ? ' + below' : ''}` : 'All units'}{g.fundCode ? ` · ${fundName(g.fundCode)}` : ''}</TableCell>
              <TableCell>{formatDate(g.validFrom)} – {g.validTo ? formatDate(g.validTo) : 'open'}</TableCell>
              <TableCell>{g.requestReason}</TableCell>
            </TableRow>
          ))}
          {pending.data?.length === 0 && <TableRow><TableCell colSpan={5}>No requests are waiting.</TableCell></TableRow>}
        </TableBody>
      </Table>
    </>
  )
}

function RequestAccess() {
  const users = useUsers()
  const roles = useQuery({ queryKey: ['roles'], queryFn: () => api<Role[]>('/api/v1/iam/roles') })
  const units = useQuery({ queryKey: ['org-units', today()], queryFn: () => api<UnitNode[]>(`/api/v1/org/units?asOf=${today()}`) })
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const empty = { userId: '', roleCode: '', orgUnitId: '', includeDescendants: false, fundCode: '', validFrom: today(), validTo: '', reason: '' }
  const [form, setForm] = useState(empty)
  const [done, setDone] = useState(false)
  const submit = useAction(
    () => api('/api/v1/iam/grants', {
      method: 'POST',
      body: { ...form, orgUnitId: form.orgUnitId || null, fundCode: form.fundCode || null, validTo: form.validTo || null },
    }),
    [['grants']],
  )
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  const role = roles.data?.find((r) => r.code === form.roleCode)
  return (
    <Card variant="outlined" sx={{ maxWidth: 720 }}>
      <CardContent>
        <ErrorAlert error={submit.error} />
        {done && <Typography color="success.main" sx={{ mb: 2 }}>Request submitted for approval.</Typography>}
        <Stack sx={{ gap: 2 }}>
          <PickField label="User" value={form.userId} onChange={set('userId')} required>
            {(users.data ?? []).filter((u) => u.status === 'ACTIVE').map((u) =>
              <MenuItem key={u.id} value={u.id}>{u.displayName ?? u.upn ?? u.entraOid}</MenuItem>)}
          </PickField>
          <PickField label="Role" value={form.roleCode} onChange={set('roleCode')} required
            helperText={role ? `${role.description ?? ''} Permissions: ${role.permissions.join(', ')}` : undefined}>
            {(roles.data ?? []).filter((r) => r.active).map((r) => <MenuItem key={r.code} value={r.code}>{r.name}</MenuItem>)}
          </PickField>
          <Stack sx={{ gap: 2 }} direction="row">
            <PickField label="Limit to org unit" value={form.orgUnitId} onChange={set('orgUnitId')}>
              <MenuItem value="">All org units</MenuItem>
              {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.id}>{u.code} — {u.name}</MenuItem>)}
            </PickField>
            <PickField label="Limit to fund" value={form.fundCode} onChange={set('fundCode')}>
              <MenuItem value="">All funds</MenuItem>
              {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
            </PickField>
          </Stack>
          <FormControlLabel disabled={!form.orgUnitId}
            control={<Checkbox checked={form.includeDescendants}
              onChange={(e) => setForm({ ...form, includeDescendants: e.target.checked })} />}
            label="Include units below the selected org unit" />
          <Stack sx={{ gap: 2 }} direction="row">
            <TextField type="date" label="Valid from" value={form.validFrom} onChange={set('validFrom')}
              slotProps={{ inputLabel: { shrink: true } }} />
            <TextField type="date" label="Valid to (optional)" value={form.validTo} onChange={set('validTo')}
              slotProps={{ inputLabel: { shrink: true } }} />
          </Stack>
          <TextField label="Business reason" value={form.reason} onChange={set('reason')} multiline minRows={2} required />
          <Stack sx={{ justifyContent: "flex-end" }} direction="row">
            <Button variant="contained" disabled={submit.isPending || !form.userId || !form.roleCode || !form.reason.trim()}
              onClick={() => submit.mutate(undefined, { onSuccess: () => { setForm(empty); setDone(true) } })}>
              Submit for approval
            </Button>
          </Stack>
        </Stack>
      </CardContent>
    </Card>
  )
}

function Users() {
  const { can } = useSession()
  const users = useUsers()
  const [target, setTarget] = useState<User | null>(null)
  const [mobileFor, setMobileFor] = useState<User | null>(null)
  const [rolesOf, setRolesOf] = useState<User | null>(null)
  const [adding, setAdding] = useState(false)
  const toggle = useAction(
    ({ user, reason }: { user: User; reason: string }) =>
      api(`/api/v1/iam/users/${user.id}/${user.status === 'ACTIVE' ? 'disable' : 'enable'}`, { method: 'POST', body: { reason } }),
    [['users']],
  )
  return (
    <>
      {can('iam:user:manage') && <Button variant="contained" sx={{ mb: 2 }} onClick={() => setAdding(true)}>Add user</Button>}
      <ErrorAlert error={users.error} />
      <Table size="small" aria-label="Users">
        <TableHead>
          <TableRow><TableCell>Name</TableCell><TableCell>Sign-in name</TableCell><TableCell>Mobile (SMS)</TableCell><TableCell>Status</TableCell><TableCell>Last sign-in</TableCell><TableCell align="right" /></TableRow>
        </TableHead>
        <TableBody>
          {(users.data ?? []).map((u) => (
            <TableRow key={u.id}>
              <TableCell>{u.displayName ?? '—'}{u.accountType === 'SERVICE' && <Chip size="small" variant="outlined" label="System client" sx={{ ml: 1 }} />}</TableCell>
              <TableCell>{u.accountType === 'SERVICE' ? 'API keys only' : u.upn ?? u.entraOid}</TableCell>
              <TableCell>{u.mobileNumber ?? '—'}</TableCell>
              <TableCell><Chip size="small" label={u.status === 'ACTIVE' ? 'Active' : 'Disabled'} color={u.status === 'ACTIVE' ? 'success' : 'default'} /></TableCell>
              <TableCell>{u.lastLoginAt ? new Date(u.lastLoginAt).toLocaleString() : 'never'}</TableCell>
              <TableCell align="right">
                <Button size="small" onClick={() => setRolesOf(u)}>Roles</Button>
                {can('iam:user:manage') && <Button size="small" onClick={() => setMobileFor(u)}>Mobile</Button>}
                {can('iam:user:manage') && (
                  <Button size="small" color={u.status === 'ACTIVE' ? 'error' : 'primary'} onClick={() => setTarget(u)}>
                    {u.status === 'ACTIVE' ? 'Disable' : 'Enable'}
                  </Button>
                )}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {target && (
        <ReasonDialog open title={`${target.status === 'ACTIVE' ? 'Disable' : 'Enable'} ${target.displayName ?? 'user'}`}
          description={target.status === 'ACTIVE' ? 'Disabling ends the user\'s sessions immediately. Their records and history are kept.' : undefined}
          confirmLabel={target.status === 'ACTIVE' ? 'Disable' : 'Enable'} danger={target.status === 'ACTIVE'}
          busy={toggle.isPending} error={toggle.error}
          onClose={() => { toggle.reset(); setTarget(null) }}
          onConfirm={(reason) => toggle.mutate({ user: target, reason }, { onSuccess: () => setTarget(null) })} />
      )}
      {mobileFor && <MobileDialog user={mobileFor} onClose={() => setMobileFor(null)} />}
      {rolesOf && <RolesDialog user={rolesOf} onClose={() => setRolesOf(null)} />}
      {adding && <AddUserDialog onClose={() => setAdding(false)} />}
    </>
  )
}

/** Registers a user ahead of their first sign-in, so access can be requested for them (normally created at sign-in). */
function AddUserDialog({ onClose }: { onClose: () => void }) {
  const [form, setForm] = useState({ entraOid: '', upn: '', displayName: '', email: '' })
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  const save = useAction(() => api('/api/v1/iam/users', {
    method: 'POST', body: { ...form, upn: form.upn || null, email: form.email || null },
  }), [['users']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Add user</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <TextField label="Entra ID object ID" value={form.entraOid} onChange={set('entraOid')} required
            helperText="From the user's Entra ID profile; it links the FAS user to their sign-in" />
          <TextField label="Display name" value={form.displayName} onChange={set('displayName')} required />
          <TextField label="Sign-in name (UPN)" value={form.upn} onChange={set('upn')} />
          <TextField label="Email" value={form.email} onChange={set('email')} />
          <Typography variant="body2" color="text.secondary">The user has no access until a role is requested and approved.</Typography>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !form.entraOid.trim() || !form.displayName.trim()}
          onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Add</Button>
      </DialogActions>
    </Dialog>
  )
}

/** A user's role grants, with revoke for active ones (revoking ends the access at once; history is kept). */
function RolesDialog({ user, onClose }: { user: User; onClose: () => void }) {
  const { can } = useSession()
  const fundName = useFundNames()
  const grants = useQuery({ queryKey: ['grants', user.id], queryFn: () => api<Grant[]>(`/api/v1/iam/grants?userId=${user.id}`) })
  const [revoking, setRevoking] = useState<Grant | null>(null)
  const revoke = useAction((reason: string) => api(`/api/v1/iam/grants/${revoking!.id}/revoke`, { method: 'POST', body: { reason } }),
    [['grants', user.id], ['grants', 'pending']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Roles of {user.displayName ?? 'user'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={grants.error} />
        <Table size="small">
          <TableHead><TableRow><TableCell>Role</TableCell><TableCell>Scope</TableCell><TableCell>Period</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {(grants.data ?? []).map((g) => (
              <TableRow key={g.id}>
                <TableCell><Chip size="small" label={g.roleCode} /></TableCell>
                <TableCell>{g.orgUnitId ? `Org unit${g.includeDescendants ? ' + below' : ''}` : 'All units'}{g.fundCode ? ` · ${fundName(g.fundCode)}` : ''}</TableCell>
                <TableCell>{formatDate(g.validFrom)} – {g.validTo ? formatDate(g.validTo) : 'open'}</TableCell>
                <TableCell>{g.status.replace('_', ' ').toLowerCase()}</TableCell>
                <TableCell align="right">
                  {g.status === 'ACTIVE' && can('iam:grant:revoke') && <Button size="small" color="error" onClick={() => setRevoking(g)}>Revoke</Button>}
                </TableCell>
              </TableRow>
            ))}
            {grants.data?.length === 0 && <TableRow><TableCell colSpan={5}>No roles. Use Request access to ask for one.</TableCell></TableRow>}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
      {revoking && (
        <ReasonDialog open title={`Revoke ${revoking.roleCode}`} confirmLabel="Revoke" danger busy={revoke.isPending} error={revoke.error}
          description="The access ends immediately. The grant and its history stay on record."
          onConfirm={(r) => revoke.mutate(r, { onSuccess: () => setRevoking(null) })} onClose={() => setRevoking(null)} />
      )}
    </Dialog>
  )
}

function MobileDialog({ user, onClose }: { user: User; onClose: () => void }) {
  const [mobile, setMobile] = useState('')
  const [reason, setReason] = useState('')
  const save = useAction(() => api(`/api/v1/iam/users/${user.id}/mobile`, { method: 'POST', body: { mobileNumber: mobile, reason } }), [['users']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>SMS number for {user.displayName ?? 'user'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack sx={{ gap: 2, mt: 1 }}>
          <Typography variant="body2" color="text.secondary">Personal data: stored for SMS notifications only and shown masked. Leave empty to remove.</Typography>
          <TextField label="Mobile number" placeholder="+639171234567" value={mobile} onChange={(e) => setMobile(e.target.value)} />
          <TextField label="Reason" required value={reason} onChange={(e) => setReason(e.target.value)} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !reason.trim()} onClick={() => save.mutate(undefined, { onSuccess: onClose })}>Save</Button>
      </DialogActions>
    </Dialog>
  )
}
