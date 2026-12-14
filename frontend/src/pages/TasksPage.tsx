import {
  Alert,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  MenuItem,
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
import { useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { Instance, Task, User } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDateTime, readableCode, useAction } from '../app/components'
import { useSession } from '../app/session'
import { PickField } from '../app/PickField'

type Decision = 'approve' | 'reject' | 'return'

const DOC_LABELS: Record<string, string> = {
  IAM_ROLE_GRANT: 'Access request',
  CFG_CHANGE: 'Configuration change',
  IMPORT_ORG_UNITS: 'Org unit upload',
  ACCT_JOURNAL: 'Journal entry',
  ACCT_JOURNAL_REVERSAL: 'Journal reversal',
  ACCT_COA_CHANGE: 'Chart of accounts change',
  ACCT_COA_SEGMENT: 'Account segment change',
  ACCT_COA_DELETE: 'Account deletion',
  ACCT_PERIOD_REOPEN: 'Period reopening',
  IMPORT_JOURNALS: 'Journal upload',
  IMPORT_ACCOUNTS: 'Chart of accounts upload',
  IMPORT_ACCOUNT_CHANGES: 'Chart of accounts changes upload',
  ORG_FUND: 'New fund',
  AR_ALLOWANCE: 'Allowance for impairment',
  INV_WRITE_DOWN: 'Inventory write-down',
  ACCT_YEAR_END: 'Year-end closing',
  BUDGET_AMENDMENT: 'Budget amendment',
  BUDGET_OVERRIDE: 'Budget override',
  IMPORT_BUDGET_LINES: 'Budget upload',
  SUPPLIER_CHANGE: 'Supplier change',
  IMPORT_SUPPLIERS: 'Supplier upload',
  RPT_STATEMENT: 'Statement layout',
  ACCT_POSTING_RULE: 'Posting rule',
  ACCT_FX_RATE: 'Exchange rate',
  ACCT_FX_CURRENCY: 'Currency change',
  ACCT_FX_REVALUATION: 'Foreign-currency revaluation',
  BREC_ADJUSTMENT: 'Bank reconciliation adjustment',
  IMPORT_EXCHANGE_RATES: 'Exchange rates upload (BSP reference rates)',
  ACCT_ALLOC_RULE: 'Allocation rule',
  ACCT_ALLOC_STAT: 'Allocation statistic',
  ACCT_ALLOC_STATVAL: 'Allocation statistic figures',
  ACCT_ALLOC_REVERSE: 'Cost allocation reversal',
  IMPORT_ALLOC_STATISTICS: 'Allocation statistics upload',
  BREC_RECON: 'Bank reconciliation',
  REV_REALLOCATION: 'Revenue recalculation',
  DOC_TEMPLATE: 'Document template',
  ACCT_ALLOC_RUN: 'Cost allocation',
  CASH_BANK_ACCOUNT: 'Bank account',
  CASH_RECEIPT_CANCEL: 'Receipt cancellation',
  CASH_FUND_TRANSFER: 'Fund transfer',
  AP_DV: 'Disbursement voucher',
  AP_DV_CANCEL: 'Voucher cancellation',
  AP_MATCH: 'Matched supplier invoice',
  AP_RFP: 'Request for Payment',
  BUDGET_PROPOSAL: 'Budget proposal',
  IMPORT_APP_ITEMS: 'Annual procurement plan upload',
  AP_SCHEDULE: 'Prepaid or accrued expense schedule',
  AP_PENALTY: 'Late-delivery penalty',
  CHK_CANCEL: 'Check cancellation',
  CHK_STALE: 'Stale check',
  CHK_FORM_VOID: 'Spoiled check form',
  CHK_RELEASED_VOID: 'Void a released check',
  CHK_OUTSIDE_PAY: 'Payment made outside FAS',
  CHK_MANUAL: 'Manual check',
  CHK_ASSIGN_RULE: 'Check assignment rule',
  CHK_BANK_INTERFACE: 'Bank interface profile',
  CHK_REPRINT: 'Check reprint',
  IMPORT_BANK_STATEMENT: 'Bank statement upload',
  IMPORT_SALES: 'Sales upload',
  IMPORT_AGENT_MASTER: 'Agent master file upload',
  IMPORT_REMITTANCE: 'Remittance report upload',
  AR_WRITE_OFF: 'AR write-off',
  AR_WRITE_OFF_REQUEST: 'Write-off of receivables',
  AR_WRITE_OFF_RECOVERY: 'Recovery of a written-off account',
  AR_REMITTANCE_TRANSFER: 'Transfer of allocated collections',
  AR_FEE: 'Fee charge',
  AR_LETTER_RELEASE: 'Release of letters',
  AR_LIQUIDATION: 'Cash advance liquidation',
  IMPORT_PRIZES: 'Prizes upload',
  IMPORT_PRIZE_CLAIMS: 'Prize claims upload',
  PROC_PR: 'Purchase request',
  PROC_PO: 'Purchase order',
  PROC_PO_CANCEL: 'Purchase order cancellation',
  INV_IAR: 'Inspection and acceptance',
  INV_RIS: 'Requisition and issue slip',
  INV_COSTING: 'Costing method change',
  INV_TRANSFER: 'Stock transfer',
  INV_ADJUSTMENT: 'Stock adjustment',
  INV_COUNT: 'Physical count',
  INV_RETURN: 'Purchase return',
  FA_CLASS: 'Asset class',
  FA_REGISTER: 'Property registration',
  FA_TRANSFER: 'Property transfer or return',
  FA_DEPRECIATION: 'Depreciation run',
  FA_DISPOSAL: 'Property disposal',
  BILL_TEMPLATE: 'Billing template',
  BILL_CANCEL: 'Bill cancellation or payment void',
  FA_ADJUSTMENT: 'Property improvement or reclassification',
  FA_COUNT: 'Physical count of property',
  FA_IMPAIRMENT: 'Property impairment',
  PROC_FRAMEWORK: 'Framework agreement',
}

export const docLabel = (type: string) => DOC_LABELS[type] ?? readableCode(type)

/** Every kind of document that goes through approval, by its readable name (delegations, filters). */
export const DOC_TYPES = Object.keys(DOC_LABELS).sort((a, b) => docLabel(a).localeCompare(docLabel(b)))

/** Where an approver reviews the document itself before deciding. */
export function documentLink(type: string, ref: string): string | null {
  switch (type) {
    case 'ACCT_JOURNAL':
    case 'ACCT_JOURNAL_REVERSAL':
      return `/journals?id=${encodeURIComponent(ref)}`
    case 'ACCT_COA_CHANGE':
    case 'ACCT_COA_DELETE':
      return '/accounts'
    case 'ACCT_COA_SEGMENT':
      return '/accounts?tab=segments'
    case 'ACCT_PERIOD_REOPEN':
    case 'ACCT_YEAR_END':
      return '/periods'
    case 'BUDGET_AMENDMENT':
      return '/budget?tab=amendments'
    case 'BUDGET_OVERRIDE':
      return '/budget?tab=overrides'
    case 'SUPPLIER_CHANGE':
      return `/suppliers?change=${ref}`
    case 'RPT_STATEMENT':
      return '/statements'
    case 'ACCT_POSTING_RULE':
      return '/posting-rules'
    case 'ACCT_FX_RATE':
    case 'ACCT_FX_CURRENCY':
    case 'ACCT_FX_REVALUATION':
      return '/foreign-currency'
    case 'ACCT_ALLOC_RULE':
      return '/cost-allocation'
    case 'BREC_RECON':
    case 'BREC_ADJUSTMENT':
      return '/bank-reconciliation'
    case 'REV_REALLOCATION':
      return '/revenue?tab=recalculations'
    case 'DOC_TEMPLATE':
      return '/document-templates'
    case 'ACCT_ALLOC_RUN':
    case 'ACCT_ALLOC_REVERSE':
      return '/cost-allocation?tab=runs'
    case 'ACCT_ALLOC_STAT':
    case 'ACCT_ALLOC_STATVAL':
      return '/cost-allocation?tab=statistics'
    case 'CASH_BANK_ACCOUNT':
      return '/cash?tab=banks'
    case 'CASH_RECEIPT_CANCEL':
      return '/cash?tab=deposits'
    case 'CASH_FUND_TRANSFER':
      return '/cash?tab=transfers'
    case 'AP_DV':
    case 'AP_DV_CANCEL':
      return `/payables?id=${encodeURIComponent(ref)}`
    case 'AP_MATCH':
      return `/payables?tab=invoices&invoice=${encodeURIComponent(ref)}`
    case 'BUDGET_PROPOSAL':
      return '/budget?tab=preparation'
    case 'AP_RFP':
      return `/payment-requests?id=${encodeURIComponent(ref)}`
    case 'AP_SCHEDULE':
      return '/expense-schedules'
    case 'AP_PENALTY':
      return '/payables?tab=invoices'
    case 'AR_WRITE_OFF':
      return '/receivables?tab=writeoffs'
    case 'AR_WRITE_OFF_REQUEST':
    case 'AR_WRITE_OFF_RECOVERY':
      return '/receivables?tab=writeoff-requests'
    case 'AR_REMITTANCE_TRANSFER':
      return '/receivables?tab=transfers'
    case 'INV_IAR':
      return '/inventory?tab=receiving'
    case 'INV_RIS':
      return '/inventory?tab=ris'
    case 'INV_COSTING':
      return '/inventory?tab=setup'
    case 'INV_TRANSFER':
    case 'INV_ADJUSTMENT':
    case 'INV_RETURN':
      return '/inventory?tab=movements'
    case 'INV_COUNT':
      return '/inventory?tab=counts'
    case 'FA_CLASS':
      return '/property?tab=classes'
    case 'FA_REGISTER':
      return '/property?tab=register'
    case 'FA_TRANSFER':
      return '/property?tab=transfers'
    case 'FA_DEPRECIATION':
      return '/property?tab=depreciation'
    case 'FA_DISPOSAL':
      return '/property?tab=disposals'
    case 'BILL_TEMPLATE':
      return '/billing?tab=templates'
    case 'BILL_CANCEL':
      return ref.startsWith('BILL:') ? `/billing?tab=bills&id=${encodeURIComponent(ref.slice(5))}` : '/billing?tab=payments'
    case 'PROC_PR':
      return '/procurement?tab=requests'
    case 'PROC_PO':
    case 'PROC_PO_CANCEL':
      return '/procurement?tab=orders'
    case 'AR_FEE':
      return '/receivables?tab=penalties'
    case 'AR_LETTER_RELEASE':
      return '/receivables?tab=letters'
    case 'AR_LIQUIDATION':
      return '/employee-receivables'
    case 'CHK_CANCEL':
    case 'CHK_STALE':
      return `/checks?tab=life-cycle&view=jev&check=${encodeURIComponent(ref)}` // the JEV held for this approval (TOR 15.8)
    case 'CHK_RELEASED_VOID':
      return '/checks?tab=life-cycle&view=voids'
    case 'CHK_OUTSIDE_PAY':
      return '/checks?tab=life-cycle&view=outside'
    case 'CHK_FORM_VOID':
      return '/checks?tab=life-cycle&view=forms'
    case 'CHK_MANUAL':
      return '/check-preparation?tab=manual'
    case 'CHK_ASSIGN_RULE':
      return '/check-preparation?tab=rules'
    case 'CHK_BANK_INTERFACE':
      return '/check-preparation?tab=interfaces'
    case 'CHK_REPRINT':
      return '/check-preparation?tab=printing'
    case 'FA_ADJUSTMENT':
      return '/property?tab=activity'
    case 'FA_COUNT':
      return '/property?tab=counts'
    case 'FA_IMPAIRMENT':
      return '/property?tab=impairment'
    case 'PROC_FRAMEWORK':
      return '/procurement?tab=frameworks'
    case 'CFG_CHANGE':
      return '/configuration'
    case 'IAM_ROLE_GRANT':
      return '/access?tab=pending'
    default:
      return type.startsWith('IMPORT_') ? '/imports' : null
  }
}

export function formatAmount(amount: number | null, currency: string | null): string {
  if (amount === null) return ''
  // Display only: amounts are computed and stored by the server as fixed-point decimals.
  return new Intl.NumberFormat('en-PH', { style: 'currency', currency: currency ?? 'PHP' }).format(amount)
}

export function TasksPage() {
  const [params, setParams] = useSearchParams()
  const { can } = useSession()
  const tab = params.get('tab') === 'submissions' ? 'submissions' : params.get('tab') === 'open' && can('wf:task:reassign') ? 'open' : 'tasks'
  return (
    <>
      <PageHeader title="Approvals"
        subtitle="Work waiting for your decision, and the status of what you submitted. You never see your own documents as tasks." />
      <Tabs value={tab} onChange={(_, v) => setParams(v === 'tasks' ? {} : { tab: v })} sx={{ mb: 2 }}>
        <Tab value="tasks" label="Waiting for me" />
        <Tab value="submissions" label="My submissions" />
        {can('wf:task:reassign') && <Tab value="open" label="All open tasks" />}
      </Tabs>
      {tab === 'tasks' ? <MyTasks /> : tab === 'open' ? <OpenTasks /> : <MySubmissions />}
    </>
  )
}

function MyTasks() {
  const { can } = useSession()
  const [params] = useSearchParams()
  const linked = params.get('task') // opened from a notice (TOR 8.1)
  const [reassigning, setReassigning] = useState<Task | null>(null)
  const tasks = useQuery({ queryKey: ['tasks'], queryFn: () => api<Task[]>('/api/v1/workflow/tasks'), refetchInterval: 60_000 })
  const [acting, setActing] = useState<{ task: Task; decision: Decision } | null>(null)
  const [historyOf, setHistoryOf] = useState<string | null>(null)
  const act = useAction(
    ({ id, decision, reason }: { id: string; decision: Decision; reason: string }) =>
      api(`/api/v1/workflow/tasks/${id}/${decision}`, { method: 'POST', body: decision === 'approve' ? { comment: reason } : { reason } }),
    [['tasks'], ['grants'], ['config-pending'], ['imports'], ['notifications']],
  )
  return (
    <>
      <ErrorAlert error={tasks.error} />
      {linked && tasks.data && !tasks.data.some((t) => t.taskId === linked) && (
        <Alert severity="info" sx={{ mb: 2 }}>The approval in the notice no longer waits for you: it was decided, withdrawn or moved to someone else.</Alert>
      )}
      <Table size="small" aria-label="Tasks waiting for me">
        <TableHead>
          <TableRow>
            <TableCell>Document</TableCell><TableCell>Summary</TableCell><TableCell>Amount</TableCell><TableCell>Step</TableCell>
            <TableCell>Submitted by</TableCell><TableCell>Due</TableCell><TableCell align="right">Decision</TableCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {(tasks.data ?? []).map((t) => (
            <TableRow key={t.taskId} hover selected={t.taskId === linked} ref={t.taskId === linked ? (el) => el?.scrollIntoView({ block: 'center' }) : undefined}>
              <TableCell><Chip size="small" label={docLabel(t.documentType)} /></TableCell>
              <TableCell>
                {t.summary}
                {t.actingForName && <Typography variant="caption" color="text.secondary" sx={{ display: "block" }}>As delegate of {t.actingForName}</Typography>}
              </TableCell>
              <TableCell>{formatAmount(t.amount, t.currency)}</TableCell>
              <TableCell>{t.stepNo} of {t.stepCount}: {t.stepName}</TableCell>
              <TableCell>{t.initiatorName}</TableCell>
              <TableCell>
                {formatDateTime(t.dueAt)}
                {t.escalated && <Chip size="small" color="warning" label="Escalated" sx={{ ml: 1 }} />}
              </TableCell>
              <TableCell align="right" sx={{ minWidth: 190 }}>
                {documentLink(t.documentType, t.documentRef) && (
                  <Button size="small" component={Link} to={documentLink(t.documentType, t.documentRef)!}>Open</Button>
                )}
                <Button size="small" onClick={() => setHistoryOf(t.instanceId)}>History</Button>
                <Button size="small" onClick={() => setActing({ task: t, decision: 'approve' })}>Approve</Button>
                <Button size="small" onClick={() => setActing({ task: t, decision: 'return' })}>Return</Button>
                <Button size="small" color="error" onClick={() => setActing({ task: t, decision: 'reject' })}>Disapprove</Button>
                {can('wf:task:reassign') && <Button size="small" onClick={() => setReassigning(t)}>Reassign</Button>}
              </TableCell>
            </TableRow>
          ))}
          {tasks.data?.length === 0 && <TableRow><TableCell colSpan={7}>Nothing is waiting for you.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {acting && (
        <ReasonDialog open
          title={`${acting.decision === 'approve' ? 'Approve' : acting.decision === 'return' ? 'Return for correction' : 'Disapprove'}: ${acting.task.summary}`}
          description={acting.decision === 'approve'
            ? `Your approval is recorded${acting.task.actingForName ? ` as delegate of ${acting.task.actingForName}` : ''}. You cannot act on another level of the same document.`
            : acting.decision === 'return' ? 'The submitter will see your reason and can correct and resubmit.' : 'This ends the approval. The submitter will see your reason.'}
          confirmLabel={acting.decision === 'approve' ? 'Approve' : acting.decision === 'return' ? 'Return' : 'Disapprove'}
          danger={acting.decision === 'reject'} reasonRequired={acting.decision !== 'approve'}
          busy={act.isPending} error={act.error}
          onClose={() => { act.reset(); setActing(null) }}
          onConfirm={(reason) => act.mutate({ id: acting.task.taskId, decision: acting.decision, reason }, { onSuccess: () => setActing(null) })} />
      )}
      {historyOf && <HistoryDialog instanceId={historyOf} onClose={() => setHistoryOf(null)} />}
      {reassigning && <ReassignDialog task={reassigning} onClose={() => setReassigning(null)} />}
    </>
  )
}

/** Every open task, for the workflow administrator to reassign; deciding stays with the step's approvers. */
function OpenTasks() {
  const [reassigning, setReassigning] = useState<Task | null>(null)
  const tasks = useQuery({ queryKey: ['tasks', 'open'], queryFn: () => api<Task[]>('/api/v1/workflow/tasks/open'), refetchInterval: 60_000 })
  return (
    <>
      <ErrorAlert error={tasks.error} />
      <Table size="small" aria-label="All open tasks">
        <TableHead>
          <TableRow>
            <TableCell>Document</TableCell><TableCell>Summary</TableCell><TableCell>Amount</TableCell><TableCell>Step</TableCell>
            <TableCell>Submitted by</TableCell><TableCell>Waiting since</TableCell><TableCell>Due</TableCell><TableCell align="right" />
          </TableRow>
        </TableHead>
        <TableBody>
          {tasks.data?.map((t) => (
            <TableRow key={t.taskId} hover>
              <TableCell><Chip size="small" label={docLabel(t.documentType)} /></TableCell>
              <TableCell>{t.summary}</TableCell>
              <TableCell>{formatAmount(t.amount, t.currency)}</TableCell>
              <TableCell>{t.stepNo} of {t.stepCount}: {t.stepName}</TableCell>
              <TableCell>{t.initiatorName}</TableCell>
              <TableCell>{formatDateTime(t.openedAt)}</TableCell>
              <TableCell>{t.dueAt ? formatDateTime(t.dueAt) : ''}{t.escalated && <Chip size="small" color="warning" label="Escalated" sx={{ ml: 1 }} />}</TableCell>
              <TableCell align="right"><Button size="small" onClick={() => setReassigning(t)}>Reassign</Button></TableCell>
            </TableRow>
          ))}
          {tasks.data?.length === 0 && <TableRow><TableCell colSpan={8}>No approval is open.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {reassigning && <ReassignDialog task={reassigning} onClose={() => setReassigning(null)} />}
    </>
  )
}

/**
 * Assigns an open task to one eligible person, or back to everyone eligible (MP §15 reassignment). The server
 * refuses a person who cannot act on the step (no permission, the maker, or an earlier approver).
 */
function ReassignDialog({ task, onClose }: { task: Task; onClose: () => void }) {
  const users = useQuery({ queryKey: ['users'], queryFn: () => api<User[]>('/api/v1/iam/users') })
  const [userId, setUserId] = useState('')
  const [reason, setReason] = useState('')
  const reassign = useAction(() => api(`/api/v1/workflow/tasks/${task.taskId}/reassign`, { method: 'POST', body: { userId: userId || null, reason: reason.trim() } }),
    [['tasks'], ['notifications']])
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Reassign: {task.summary}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={users.error ?? reassign.error} />
        <Typography variant="body2" sx={{ mb: 2 }}>
          Step {task.stepNo} of {task.stepCount} ({task.stepName}) goes to the person you choose, who is notified. Only someone who may approve this step can take it.
        </Typography>
        <PickField label="Assign to" value={userId} onChange={(e) => setUserId(e.target.value)} sx={{ mb: 2 }} fullWidth>
          <MenuItem value="">Everyone who may approve this step</MenuItem>
          {(users.data ?? []).filter((u) => u.status === 'ACTIVE' && u.accountType === 'USER').map((u) =>
            <MenuItem key={u.id} value={u.id}>{u.displayName ?? u.upn}</MenuItem>)}
        </PickField>
        <TextField label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} multiline minRows={2} required fullWidth
          slotProps={{ htmlInput: { maxLength: 1000 } }} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={reassign.isPending || reason.trim() === ''}
          onClick={() => reassign.mutate(undefined, { onSuccess: onClose })}>Reassign</Button>
      </DialogActions>
    </Dialog>
  )
}

function MySubmissions() {
  const subs = useQuery({ queryKey: ['submissions'], queryFn: () => api<Instance[]>('/api/v1/workflow/submissions') })
  const [cancelling, setCancelling] = useState<Instance | null>(null)
  const [historyOf, setHistoryOf] = useState<string | null>(null)
  const cancel = useAction(({ id, reason }: { id: string; reason: string }) =>
    api(`/api/v1/workflow/instances/${id}/cancel`, { method: 'POST', body: { reason } }), [['submissions'], ['grants'], ['imports']])
  return (
    <>
      <ErrorAlert error={subs.error} />
      <Table size="small" aria-label="My submissions">
        <TableHead>
          <TableRow><TableCell>Document</TableCell><TableCell>Summary</TableCell><TableCell>Status</TableCell><TableCell>Submitted</TableCell><TableCell>Outcome note</TableCell><TableCell align="right" /></TableRow>
        </TableHead>
        <TableBody>
          {(subs.data ?? []).map((i) => (
            <TableRow key={i.instanceId}>
              <TableCell><Chip size="small" label={docLabel(i.documentType)} /></TableCell>
              <TableCell>{i.summary}</TableCell>
              <TableCell><StatusChip status={i.status} /></TableCell>
              <TableCell>{formatDateTime(i.startedAt)}</TableCell>
              <TableCell>{i.outcomeReason ?? ''}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                <Button size="small" onClick={() => setHistoryOf(i.instanceId)}>History</Button>
                {i.status === 'IN_PROGRESS' && <Button size="small" color="error" onClick={() => setCancelling(i)}>Withdraw</Button>}
              </TableCell>
            </TableRow>
          ))}
          {subs.data?.length === 0 && <TableRow><TableCell colSpan={6}>You have not submitted anything for approval.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {cancelling && (
        <ReasonDialog open title={`Withdraw: ${cancelling.summary}`} confirmLabel="Withdraw" danger
          description="The approval stops and the document is not applied." busy={cancel.isPending} error={cancel.error}
          onClose={() => { cancel.reset(); setCancelling(null) }}
          onConfirm={(reason) => cancel.mutate({ id: cancelling.instanceId, reason }, { onSuccess: () => setCancelling(null) })} />
      )}
      {historyOf && <HistoryDialog instanceId={historyOf} onClose={() => setHistoryOf(null)} />}
    </>
  )
}

export function StatusChip({ status }: { status: string }) {
  const color = status === 'APPROVED' || status === 'COMMITTED' ? 'success'
    : status === 'REJECTED' || status === 'FILE_REJECTED' || status === 'HAS_ERRORS' ? 'error'
    : status === 'RETURNED' || status === 'PENDING_APPROVAL' || status === 'IN_PROGRESS' ? 'warning' : 'default'
  return <Chip size="small" color={color} label={readableCode(status)} />
}

function HistoryDialog({ instanceId, onClose }: { instanceId: string; onClose: () => void }) {
  const instance = useQuery({ queryKey: ['instance', instanceId], queryFn: () => api<Instance>(`/api/v1/workflow/instances/${instanceId}`) })
  const i = instance.data
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Approval history</DialogTitle>
      <DialogContent>
        <ErrorAlert error={instance.error} />
        {i && (
          <>
            <Alert severity="info" sx={{ mb: 2 }}>
              {i.summary} — submitted by {i.initiatorName} on {formatDateTime(i.startedAt)}; levels required: {i.plannedSteps.join(', ')}
            </Alert>
            <Table size="small">
              <TableHead><TableRow><TableCell>Level</TableCell><TableCell>Status</TableCell><TableCell>By</TableCell><TableCell>When</TableCell><TableCell>Comment</TableCell></TableRow></TableHead>
              <TableBody>
                {i.history.map((h) => (
                  <TableRow key={h.stepNo}>
                    <TableCell>{h.stepNo}. {h.stepName}</TableCell>
                    <TableCell><StatusChip status={h.status} /></TableCell>
                    <TableCell>{h.actedByName ?? '—'}{h.actedForName ? ` (for ${h.actedForName})` : ''}</TableCell>
                    <TableCell>{formatDateTime(h.actedAt)}</TableCell>
                    <TableCell>{h.comment ?? ''}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </>
        )}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  )
}
