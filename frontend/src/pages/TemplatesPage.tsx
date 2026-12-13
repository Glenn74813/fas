import { Alert, Box, Button, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Table, TableBody, TableCell, TableHead, TableRow, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link as RouterLink } from 'react-router'
import { api } from '../api/client'
import type { BillingTemplate } from '../api/types'
import { ErrorAlert, PageHeader, formatDate, useAction } from '../app/components'
import { useSession } from '../app/session'
import { RestoreDialog, VersionDiffDialog } from '../app/VersionDiff'
import { VERSION_STATUS } from '../app/versionDiffModel'

interface DocType { code: string; name: string; approvedVersion: number | null; inForceFrom: string | null; pending: boolean; scheduled: { versionNo: number; effectiveFrom: string }[] }

interface LayoutVersion {
  id: string; code: string; name: string; versionNo: number; effectiveFrom: string; status: string; reason: string
  requestedBy: string | null; requestedAt: string; decidedBy: string | null; decidedAt: string | null
}

interface ConfigVersion { id: string; key: string; scopeRef: string; value: string; effectiveFrom: string; effectiveTo: string | null; status: string; proposalReason: string }

/** A generic version row for the history dialog of statement layouts and letter templates. */
interface HistoryRow { id: string; label: string; effectiveFrom: string | null; status: string; note: string; who: string }

const LETTER_KEY = 'ar.letter-templates'
const NOTICE_KEY = 'notifications.templates'
const BILL_KINDS: Record<string, string> = { BILL: 'Bill', E_INVOICE: 'E-invoice', E_RECEIPT: 'E-acknowledgement receipt' }

function Status({ status }: { status: string }) {
  const s = VERSION_STATUS[status] ?? { label: status, color: 'default' as const }
  return <Chip size="small" color={s.color} label={s.label} />
}

function Summary({ inForce, since, scheduled, pending }: { inForce: number | null; since: string | null; scheduled: { versionNo: number; effectiveFrom: string }[]; pending: number }) {
  return (
    <>
      <TableCell>{inForce ? `Version ${inForce}${since ? ` since ${formatDate(since)}` : ''}` : 'None yet'}</TableCell>
      <TableCell>{scheduled.length === 0 ? '—' : scheduled.map((s) => <Chip key={s.versionNo} size="small" color="info" sx={{ mr: 0.5 }} label={`Version ${s.versionNo} from ${formatDate(s.effectiveFrom)}`} />)}</TableCell>
      <TableCell>{pending > 0 ? <Chip size="small" color="warning" label={`${pending} waiting`} /> : '—'}</TableCell>
    </>
  )
}

/**
 * Every kind of template in one place (TOR 1.22): document templates, billing, e-invoice and e-receipt templates,
 * financial statement layouts and AR letter templates, each with the version in force, scheduled versions and
 * versions waiting for approval, and a link to where it is edited.
 */
export function TemplatesPage() {
  const { can } = useSession()
  const docs = useQuery({ queryKey: ['doc-types'], enabled: can('doc:template:read'), queryFn: () => api<DocType[]>('/api/v1/documents/types') })
  const bills = useQuery({ queryKey: ['bill-templates'], enabled: can('bill:read'), queryFn: () => api<BillingTemplate[]>('/api/v1/billing/templates') })
  const layouts = useQuery({ queryKey: ['statement-layout-versions'], enabled: can('acct:report:read'), queryFn: () => api<LayoutVersion[]>('/api/v1/reports/statement-layouts') })
  const letters = useQuery({ queryKey: ['config-history', LETTER_KEY], enabled: can('cfg:config:read'), queryFn: () => api<ConfigVersion[]>(`/api/v1/config/versions?key=${LETTER_KEY}`) })
  const [statement, setStatement] = useState<string | null>(null)
  const [showLetters, setShowLetters] = useState(false)
  const notices = useQuery({ queryKey: ['config-history', NOTICE_KEY], enabled: can('cfg:config:read'), queryFn: () => api<ConfigVersion[]>(`/api/v1/config/versions?key=${NOTICE_KEY}`) })
  const [showNotices, setShowNotices] = useState(false)

  const docRows = docs.data ?? []
  const billRows = bills.data ?? []
  const layoutRows = layouts.data ?? []
  const letterRows = letters.data ?? []
  const pending = docRows.filter((d) => d.pending).length + billRows.filter((b) => b.status === 'PENDING').length
    + layoutRows.filter((l) => l.status === 'PENDING_APPROVAL').length + letterRows.filter((l) => l.status === 'PENDING_APPROVAL').length
    + (notices.data ?? []).filter((l) => l.status === 'PENDING_APPROVAL').length
  const statements = [...new Set(layoutRows.map((l) => l.code))]
  const today = new Date().toISOString().slice(0, 10)
  const lettersInForce = letterRows.filter((l) => l.status === 'APPROVED' && l.effectiveFrom <= today && (!l.effectiveTo || l.effectiveTo >= today))[0]
  const noticeRows = notices.data ?? []
  const noticesInForce = noticeRows.filter((l) => l.status === 'APPROVED' && l.effectiveFrom <= today && (!l.effectiveTo || l.effectiveTo >= today))[0]

  return (
    <>
      <PageHeader title="Templates"
        subtitle="Every kind of template the system uses, in one list. Each is versioned: a version is proposed by one person and approved by another, takes effect on its date (shown as scheduled until then), and every version stays on record. Documents use the version in force on their date." />
      <ErrorAlert error={docs.error ?? bills.error ?? layouts.error ?? letters.error} />
      <Alert severity={pending > 0 ? 'warning' : 'info'} sx={{ mb: 2 }} aria-label="Pending template approvals">
        {pending > 0 ? `${pending} template version${pending === 1 ? '' : 's'} waiting for approval. They are decided under Approvals.` : 'No template version is waiting for approval.'}
      </Alert>

      {can('doc:template:read') && (
        <Box sx={{ mb: 3 }}>
          <Typography variant="h6">Document templates (forms, letters, slips, invoices)</Typography>
          <Table size="small" aria-label="Document templates">
            <TableHead><TableRow><TableCell>Document</TableCell><TableCell>In force</TableCell><TableCell>Scheduled</TableCell><TableCell>Waiting for approval</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {docRows.map((d) => (
                <TableRow key={d.code}>
                  <TableCell>{d.name}</TableCell>
                  <Summary inForce={d.approvedVersion} since={d.inForceFrom} scheduled={d.scheduled} pending={d.pending ? 1 : 0} />
                  <TableCell align="right"><Button size="small" component={RouterLink} to={`/document-templates?type=${d.code}`}>Open</Button></TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </Box>
      )}

      {can('bill:read') && (
        <Box sx={{ mb: 3 }}>
          <Typography variant="h6">Billing, e-invoice and e-receipt templates</Typography>
          <Table size="small" aria-label="Billing templates">
            <TableHead><TableRow><TableCell>Template</TableCell><TableCell>In force</TableCell><TableCell>Scheduled</TableCell><TableCell>Waiting for approval</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {Object.entries(BILL_KINDS).map(([kind, name]) => {
                const versions = billRows.filter((b) => b.kind === kind)
                const current = versions.find((b) => b.status === 'APPROVED')
                return (
                  <TableRow key={kind}>
                    <TableCell>{name}</TableCell>
                    <Summary inForce={current?.versionNo ?? null} since={current?.effectiveFrom ?? null}
                      scheduled={versions.filter((b) => b.status === 'SCHEDULED').map((b) => ({ versionNo: b.versionNo, effectiveFrom: b.effectiveFrom ?? '' }))}
                      pending={versions.filter((b) => b.status === 'PENDING').length} />
                    <TableCell align="right"><Button size="small" component={RouterLink} to="/billing?tab=templates">Open</Button></TableCell>
                  </TableRow>
                )
              })}
            </TableBody>
          </Table>
        </Box>
      )}

      {can('acct:report:read') && (
        <Box sx={{ mb: 3 }}>
          <Typography variant="h6">Financial statement layouts</Typography>
          <Table size="small" aria-label="Statement layouts">
            <TableHead><TableRow><TableCell>Statement</TableCell><TableCell>In force</TableCell><TableCell>Scheduled</TableCell><TableCell>Waiting for approval</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {statements.map((code) => {
                const versions = layoutRows.filter((l) => l.code === code)
                const current = versions.find((l) => l.status === 'APPROVED')
                return (
                  <TableRow key={code}>
                    <TableCell>{versions[0]?.name ?? code}</TableCell>
                    <Summary inForce={current?.versionNo ?? null} since={current?.effectiveFrom ?? null}
                      scheduled={versions.filter((l) => l.status === 'SCHEDULED').map((l) => ({ versionNo: l.versionNo, effectiveFrom: l.effectiveFrom }))}
                      pending={versions.filter((l) => l.status === 'PENDING_APPROVAL').length} />
                    <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                      <Button size="small" onClick={() => setStatement(code)}>Versions</Button>
                      <Button size="small" component={RouterLink} to="/statements">Open</Button>
                    </TableCell>
                  </TableRow>
                )
              })}
              {statements.length === 0 && <TableRow><TableCell colSpan={5}><Typography variant="body2" color="text.secondary">No statement layout yet.</Typography></TableCell></TableRow>}
            </TableBody>
          </Table>
        </Box>
      )}

      {can('cfg:config:read') && (
        <Box sx={{ mb: 3 }}>
          <Typography variant="h6">Collection letter templates (dunning and demand letters)</Typography>
          <Table size="small" aria-label="Letter templates">
            <TableHead><TableRow><TableCell>Template set</TableCell><TableCell>In force</TableCell><TableCell>Scheduled</TableCell><TableCell>Waiting for approval</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              <TableRow>
                <TableCell>Dunning and demand letters</TableCell>
                <TableCell>{lettersInForce ? `Since ${formatDate(lettersInForce.effectiveFrom)}` : 'None yet'}</TableCell>
                <TableCell>{letterRows.filter((l) => l.status === 'APPROVED' && l.effectiveFrom > today).map((l) => <Chip key={l.id} size="small" color="info" sx={{ mr: 0.5 }} label={`From ${formatDate(l.effectiveFrom)}`} />)}</TableCell>
                <TableCell>{letterRows.some((l) => l.status === 'PENDING_APPROVAL') ? <Chip size="small" color="warning" label="Waiting" /> : '—'}</TableCell>
                <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                  <Button size="small" onClick={() => setShowLetters(true)}>Versions</Button>
                  <Button size="small" component={RouterLink} to="/configuration">Open</Button>
                </TableCell>
              </TableRow>
            </TableBody>
          </Table>
        </Box>
      )}

      {can('cfg:config:read') && (
        <Box sx={{ mb: 3 }}>
          <Typography variant="h6">Notification message templates (e-mail and SMS)</Typography>
          <Table size="small" aria-label="Notification templates">
            <TableHead><TableRow><TableCell>Template set</TableCell><TableCell>In force</TableCell><TableCell>Scheduled</TableCell><TableCell>Waiting for approval</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              <TableRow>
                <TableCell>Approval notices: e-mail subject and body, SMS text</TableCell>
                <TableCell>{noticesInForce ? `Since ${formatDate(noticesInForce.effectiveFrom)}` : 'None yet (the modules\' own wording)'}</TableCell>
                <TableCell>{noticeRows.filter((l) => l.status === 'APPROVED' && l.effectiveFrom > today).map((l) => <Chip key={l.id} size="small" color="info" sx={{ mr: 0.5 }} label={`From ${formatDate(l.effectiveFrom)}`} />)}</TableCell>
                <TableCell>{noticeRows.some((l) => l.status === 'PENDING_APPROVAL') ? <Chip size="small" color="warning" label="Waiting" /> : '—'}</TableCell>
                <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                  <Button size="small" onClick={() => setShowNotices(true)}>Versions</Button>
                  <Button size="small" component={RouterLink} to="/configuration">Open</Button>
                </TableCell>
              </TableRow>
            </TableBody>
          </Table>
        </Box>
      )}

      {statement && (
        <HistoryDialog title={`Layout versions · ${layoutRows.find((l) => l.code === statement)?.name ?? statement}`}
          rows={layoutRows.filter((l) => l.code === statement).map((l) => ({ id: l.id, label: `Version ${l.versionNo}`, effectiveFrom: l.effectiveFrom, status: l.status, note: l.reason,
            who: `${l.requestedBy ?? ''}${l.decidedBy ? ` / ${l.decidedBy}` : ''}` }))}
          compareUrl={(a, b) => `/api/v1/reports/statement-layouts/compare?left=${a}&right=${b}`}
          restoreUrl={(id) => `/api/v1/reports/statement-layouts/${id}/restore`} restoreNoteField="reason" canRestore={can('rpt:statement:manage')}
          invalidate={[['statement-layout-versions'], ['statements'], ['tasks']]} onClose={() => setStatement(null)} />
      )}
      {showLetters && (
        <HistoryDialog title="Collection letter template versions"
          rows={letterRows.map((l) => ({ id: l.id, label: `From ${formatDate(l.effectiveFrom)}`, effectiveFrom: l.effectiveFrom,
            status: l.status === 'APPROVED' && l.id === lettersInForce?.id ? 'APPROVED' : l.status === 'APPROVED' && l.effectiveFrom > today ? 'SCHEDULED' : l.status === 'APPROVED' ? 'SUPERSEDED' : l.status,
            note: l.proposalReason, who: '' }))}
          compareUrl={(a, b) => `/api/v1/config/versions/compare?left=${a}&right=${b}`}
          restoreUrl={(id) => `/api/v1/config/versions/${id}/restore`} restoreNoteField="reason" canRestore={can('cfg:config:propose')}
          invalidate={[['config-history', LETTER_KEY], ['tasks']]} onClose={() => setShowLetters(false)} />
      )}
      {showNotices && (
        <HistoryDialog title="Notification message template versions"
          rows={noticeRows.map((l) => ({ id: l.id, label: `From ${formatDate(l.effectiveFrom)}`, effectiveFrom: l.effectiveFrom,
            status: l.status === 'APPROVED' && l.id === noticesInForce?.id ? 'APPROVED' : l.status === 'APPROVED' && l.effectiveFrom > today ? 'SCHEDULED' : l.status === 'APPROVED' ? 'SUPERSEDED' : l.status,
            note: l.proposalReason, who: '' }))}
          compareUrl={(a, b) => `/api/v1/config/versions/compare?left=${a}&right=${b}`}
          restoreUrl={(id) => `/api/v1/config/versions/${id}/restore`} restoreNoteField="reason" canRestore={can('cfg:config:propose')}
          invalidate={[['config-history', NOTICE_KEY], ['tasks']]} onClose={() => setShowNotices(false)} />
      )}
    </>
  )
}

/** The versions of one template, with compare and restore. */
function HistoryDialog({ title, rows, compareUrl, restoreUrl, restoreNoteField, canRestore, invalidate, onClose }: {
  title: string; rows: HistoryRow[]; compareUrl: (left: string, right: string) => string; restoreUrl: (id: string) => string
  restoreNoteField: 'reason' | 'changeNote'; canRestore: boolean; invalidate: string[][]; onClose: () => void
}) {
  const [picked, setPicked] = useState<string[]>([])
  const [comparing, setComparing] = useState(false)
  const [restoring, setRestoring] = useState<HistoryRow | null>(null)
  const restore = useAction((p: { id: string; effectiveFrom: string | null; note: string }) => api(restoreUrl(p.id),
    { method: 'POST', body: { effectiveFrom: p.effectiveFrom, [restoreNoteField]: p.note } }), invalidate)
  const order = (id: string) => rows.length - rows.findIndex((r) => r.id === id)
  const pair = [...picked].sort((a, b) => order(a) - order(b))
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{title}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={restore.error} />
        {restore.isSuccess && <Alert severity="success" sx={{ mb: 1 }}>The restore was submitted for approval.</Alert>}
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>Tick two versions and choose <b>Compare</b> to see what changed.</Typography>
        <Table size="small" aria-label="Versions">
          <TableHead><TableRow><TableCell padding="checkbox" /><TableCell>Version</TableCell><TableCell>Status</TableCell><TableCell>Takes effect</TableCell><TableCell>Reason</TableCell><TableCell>Proposed / decided by</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {rows.map((r) => (
              <TableRow key={r.id}>
                <TableCell padding="checkbox"><Checkbox size="small" checked={picked.includes(r.id)} onChange={() => setPicked(picked.includes(r.id) ? picked.filter((x) => x !== r.id) : [...picked.slice(-1), r.id])}
                  slotProps={{ input: { 'aria-label': `Pick ${r.label} to compare` } }} /></TableCell>
                <TableCell>{r.label}</TableCell><TableCell><Status status={r.status} /></TableCell><TableCell>{r.effectiveFrom ? formatDate(r.effectiveFrom) : ''}</TableCell>
                <TableCell>{r.note}</TableCell><TableCell>{r.who}</TableCell>
                <TableCell>{canRestore && ['SUPERSEDED', 'SCHEDULED'].includes(r.status) && <Button size="small" onClick={() => setRestoring(r)}>Restore</Button>}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </DialogContent>
      <DialogActions>
        <Button disabled={picked.length !== 2} onClick={() => setComparing(true)}>Compare</Button>
        <Button onClick={onClose}>Close</Button>
      </DialogActions>
      {comparing && pair.length === 2 && <VersionDiffDialog url={compareUrl(pair[0]!, pair[1]!)} title={title} onClose={() => setComparing(false)} />}
      {restoring && <RestoreDialog title={`Restore ${restoring.label}`} needDate busy={restore.isPending} error={restore.error} onClose={() => setRestoring(null)}
        onConfirm={(x) => restore.mutate({ id: restoring.id, effectiveFrom: x.effectiveFrom, note: x.note }, { onSuccess: () => setRestoring(null) })} />}
    </Dialog>
  )
}
