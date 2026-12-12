import {
  Alert,
  Button,
  Checkbox,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Menu,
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
} from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { api } from '../api/client'
import type { BankAccount, CashPosition, Check, CheckBooklet, Voucher } from '../api/types'
import { ErrorAlert, PageHeader, ReasonDialog, formatDate, readableCode, today, useAction } from '../app/components'
import { CoaReports, PrintButton } from '../app/PrintDocument'
import { useFundNames } from '../app/names'
import { useSession } from '../app/session'
import { HistoryButton, manilaTime, postedText } from '../app/DocumentHistory'
import { peso, pesoEquivalent } from './JournalsPage'
import { foreignAmount, rateText } from './ForeignCurrencyPage'
import { CashDisbursementReports, TreasuryReportsTab } from './TreasuryReports'
import { CheckLifeCycle, ReleaseWithIdDialog, TimelineDialog, VoidAfterReleaseDialog } from './CheckLifeCycle'
import { PickField } from '../app/PickField'
import { ScanField } from './PayablesScan'

const STATUS_COLOR: Record<string, 'default' | 'info' | 'success' | 'warning' | 'error'> = {
  PREPARED: 'default', PARTLY_SIGNED: 'info', AVAILABLE: 'success', RELEASED: 'success', CANCEL_PENDING: 'warning',
  CANCELLED: 'default', STALE_PENDING: 'warning', STALE: 'error',
}

/** The next actions a user may take on a check, given its state and their permissions. */
export function checkActions(c: Pick<Check, 'status' | 'signed1' | 'signed2' | 'preparedByMe' | 'nextSignature'>, can: (p: string) => boolean): string[] {
  const out: string[] = []
  const signable = c.status === 'PREPARED' || c.status === 'PARTLY_SIGNED'
  // the signatures come in the order of the check-signing routing: only the next one is offered
  const next = (level: number, signed: boolean) => (c.nextSignature === undefined ? !signed : c.nextSignature === level)
  if (signable && next(1, c.signed1) && !c.preparedByMe && can('chk:check:sign1')) out.push('sign1')
  if (signable && next(2, c.signed2) && !c.preparedByMe && can('chk:check:sign2')) out.push('sign2')
  if (signable && c.nextSignature === 3 && !c.preparedByMe && can('chk:check:sign3')) out.push('sign3')
  if (c.status === 'AVAILABLE' && can('chk:check:release')) out.push('release')
  if ((signable || c.status === 'AVAILABLE') && can('chk:check:prepare')) out.push('cancel')
  if (c.status === 'RELEASED' && can('chk:check:prepare')) out.push('stale', 'lost')
  // increment 110 (TOR 15.10): a released check returned uncashed is voided, with approval
  if (c.status === 'RELEASED' && (can('chk:check:prepare') || can('chk:check:release'))) out.push('voidReleased')
  if (c.status === 'STALE' && can('chk:check:prepare')) out.push('replacement')
  return out
}

/** The default way a released check returned uncashed is handled (setting checks.returned-uncashed-handling, increment 131). */
export interface ReturnedHandling {
  way: 'VOID_AFTER_RELEASE' | 'LOST_STALE_REPLACE'; label: string; otherWay: string; otherLabel: string; placeholder: boolean
  effectiveFrom: string | null; settingKey: string
}

/** The check's workflows whose approvals its History lists, including those kept under their own request's ID (TOR 15.10). */
export const CHECK_HISTORY_TYPES = ['CHK_CHECK', 'CHK_SIGN', 'CHK_CANCEL', 'CHK_STALE', 'CHK_FORM_VOID', 'CHK_RELEASED_VOID', 'CHK_REPRINT']

/** Puts the default way of handling a returned check first; the other way stays offered (increment 131, TOR 15.10). */
export function returnedFirst(actions: string[], way: string | undefined): string[] {
  if (!way) return actions
  const def = way === 'LOST_STALE_REPLACE' ? ['lost', 'stale'] : ['voidReleased']
  return [...actions.filter((a) => def.includes(a)), ...actions.filter((a) => !def.includes(a))]
}

export function ChecksPage() {
  const { can } = useSession()
  const [params, setParams] = useSearchParams()
  const tab = params.get('tab') ?? 'checks'
  return (
    <>
      <PageHeader title="Checks"
        subtitle="Checks for approved vouchers (or payment in cash by the disbursing officer). A check is never issued without sufficient funds. It needs a countersignature and the principal signature (and a third signature above the amount PCSO sets), each by a different person other than the preparer, before it is released."
        actions={<ScanField />} />
      <Tabs value={tab} onChange={(_, v) => setParams({ tab: v })} sx={{ mb: 2 }}>
        <Tab value="checks" label="Checks" />
        <Tab value="prepare" label="To prepare" />
        <Tab value="position" label="Cash position and booklets" />
        <Tab value="reports" label="Reports" />
        <Tab value="life-cycle" label="Life cycle and tags" />
      </Tabs>
      {tab === 'checks' && <CheckList />}
      {tab === 'prepare' && <ToPrepare />}
      {tab === 'position' && <Position />}
      {tab === 'life-cycle' && <CheckLifeCycle />}
      {tab === 'reports' && (
        <>
          <CheckForms />
          <TreasuryReportsTab />
          {/* the disbursing officer's cash reports, also on Petty cash for custodians */}
          {can('cash:report:read') && <CashDisbursementReports />}
        </>
      )}
    </>
  )
}

function CheckList() {
  const { can } = useSession()
  const [status, setStatus] = useState('')
  const list = useQuery({ queryKey: ['checks', status], queryFn: () => api<Check[]>(`/api/v1/checks${status ? `?status=${status}` : ''}`) })
  const [releasing, setReleasing] = useState<Check | null>(null)
  const [timelineOf, setTimelineOf] = useState<string | null>(null)
  const [voiding, setVoiding] = useState<Check | null>(null)
  const handling = useQuery({ queryKey: ['returned-uncashed-handling'],
    queryFn: () => api<ReturnedHandling>('/api/v1/checks/life-cycle/returned-uncashed-handling') })
  const way = handling.data?.way
  const defaultTitle = handling.data ? `Default way for a check returned uncashed: ${handling.data.label}${handling.data.placeholder ? ' (placeholder until a setting is approved)' : ''}` : undefined
  const [reasonFor, setReasonFor] = useState<{ check: Check; kind: 'cancel' | 'stale' | 'lost' | 'replacement' } | null>(null)
  const keys = [['checks'], ['vouchers']]
  const sign = useAction(({ id, level }: { id: string; level: number }) => api(`/api/v1/checks/${id}/sign/${level}`, { method: 'POST' }), keys)
  // TOR 10.1.14(6): an unreleased check is taken back as spoiled, returned or cancelled
  const [cancelMenu, setCancelMenu] = useState<{ anchor: HTMLElement; check: Check } | null>(null)
  const [cancelKind, setCancelKind] = useState<'CANCELLED' | 'SPOILED' | 'RETURNED'>('CANCELLED')
  const withReason = useAction((reason: string) => api(`/api/v1/checks/${reasonFor!.check.id}/${reasonFor!.kind}`, { method: 'POST',
    body: reasonFor!.kind === 'cancel' ? { reason, kind: cancelKind } : { reason } }), keys)
  const cancelTitle = { CANCELLED: 'Cancel', SPOILED: 'Void', RETURNED: 'Returned' }[cancelKind]
  return (
    <>
      <PickField size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 180, mb: 2 }}>
        <MenuItem value="">Any</MenuItem>
        {Object.keys(STATUS_COLOR).map((s) => <MenuItem key={s} value={s}>{readableCode(s)}</MenuItem>)}
      </PickField>
      <ErrorAlert error={list.error ?? sign.error} />
      <Table size="small" aria-label="Checks">
        <TableHead><TableRow><TableCell>Check</TableCell><TableCell>Bank</TableCell><TableCell>Date</TableCell><TableCell>Voucher</TableCell><TableCell>Payee</TableCell><TableCell align="right">Amount</TableCell><TableCell>Signatures</TableCell><TableCell>Status</TableCell><TableCell>Signed on</TableCell><TableCell>Posted on</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {(list.data ?? []).map((c) => (
            <TableRow key={c.id}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{c.checkNo}</TableCell><TableCell>{c.bankAccountCode}</TableCell><TableCell>{formatDate(c.checkDate)}</TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{c.dvNo}</TableCell><TableCell>{c.payeeName}</TableCell>
              <TableCell align="right">{peso(c.amount)}{c.currency && c.foreignAmount != null && (
                <Typography variant="caption" component="div" color="text.secondary">
                  {foreignAmount(c.foreignAmount, c.currency)} at {rateText(c.fxRate ?? 0)}{c.realizedFx ? ` · ${c.realizedFx > 0 ? 'gain' : 'loss'} ${peso(Math.abs(c.realizedFx))}` : ''}
                </Typography>)}</TableCell>
              <TableCell>{c.signed1 ? '✓' : '—'} / {c.signed2 ? '✓' : '—'}{(c.signaturesRequired ?? 2) > 2 && <> / {c.signed3 ? '✓' : '—'}</>}</TableCell>
              <TableCell><Chip size="small" color={STATUS_COLOR[c.status] ?? 'default'} label={readableCode(c.status)} />
                {c.releasedTo && <div style={{ fontSize: 12, opacity: 0.7 }}>to {c.releasedTo}</div>}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{c.signedAt ? manilaTime(c.signedAt) : ''}</TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{postedText(c.journalNo, c.postedAt)}</TableCell>
              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                <HistoryButton types={CHECK_HISTORY_TYPES} refs={[c.id, c.checkNo]} title={`Check ${c.checkNo}`} />
                <Button size="small" onClick={() => setTimelineOf(c.id)}>Timeline</Button>
                {c.signed2 && <PrintButton size="small" type="CHECK" docRef={c.id} label="Print check" title={`Check ${c.checkNo}`} />}
                {c.signed2 && <PrintButton size="small" type="DV_WITH_CHECK" docRef={c.id} label="Print DV with check" title={`Voucher and check ${c.checkNo}`} />}
                {returnedFirst(checkActions(c, can), way).map((a) => {
                  switch (a) {
                    case 'sign1': return <Button key={a} size="small" onClick={() => sign.mutate({ id: c.id, level: 1 })}>Countersign</Button>
                    case 'sign2': return <Button key={a} size="small" onClick={() => sign.mutate({ id: c.id, level: 2 })}>Sign (principal)</Button>
                    case 'sign3': return <Button key={a} size="small" onClick={() => sign.mutate({ id: c.id, level: 3 })}>Sign (third signatory)</Button>
                    case 'release': return <Button key={a} size="small" variant="contained" onClick={() => setReleasing(c)}>Release</Button>
                    case 'cancel': return <Button key={a} size="small" color="error" onClick={(e) => setCancelMenu({ anchor: e.currentTarget, check: c })}>Cancel…</Button>
                    case 'lost': return <Button key={a} size="small" color="warning" variant={way === 'LOST_STALE_REPLACE' ? 'outlined' : 'text'}
                      title={way === 'LOST_STALE_REPLACE' ? defaultTitle : undefined} onClick={() => setReasonFor({ check: c, kind: 'lost' })}>Report lost</Button>
                    case 'voidReleased': return <Button key={a} size="small" color="error" variant={way === 'VOID_AFTER_RELEASE' ? 'outlined' : 'text'}
                      title={way === 'VOID_AFTER_RELEASE' ? defaultTitle : undefined} onClick={() => setVoiding(c)}>Void after release</Button>
                    case 'replacement': return <Button key={a} size="small" onClick={() => setReasonFor({ check: c, kind: 'replacement' })}>Issue replacement</Button>
                    default: return <Button key={a} size="small" color="warning" onClick={() => setReasonFor({ check: c, kind: 'stale' })}>Tag stale</Button>
                  }
                })}
              </TableCell>
            </TableRow>
          ))}
          {list.data?.length === 0 && <TableRow><TableCell colSpan={11}>No checks.</TableCell></TableRow>}
        </TableBody>
      </Table>
      <Menu open={!!cancelMenu} anchorEl={cancelMenu?.anchor} onClose={() => setCancelMenu(null)}>
        {([['SPOILED', 'Void (spoiled, misprinted or written wrongly)'], ['RETURNED', 'Returned unreleased'], ['CANCELLED', 'Cancel for another reason']] as const).map(([k, label]) => (
          <MenuItem key={k} onClick={() => { setCancelKind(k); setReasonFor({ check: cancelMenu!.check, kind: 'cancel' }); setCancelMenu(null) }}>{label}</MenuItem>
        ))}
      </Menu>
      {releasing && <ReleaseWithIdDialog check={releasing} onClose={() => setReleasing(null)} />}
      {timelineOf && <TimelineDialog checkId={timelineOf} onClose={() => setTimelineOf(null)} />}
      {voiding && <VoidAfterReleaseDialog check={voiding} onClose={() => setVoiding(null)} />}
      {reasonFor && (
        <ReasonDialog open title={`${{ cancel: cancelTitle, stale: 'Tag stale', lost: 'Report lost', replacement: 'Replace' }[reasonFor.kind]}: check ${reasonFor.check.checkNo}`}
          confirmLabel={reasonFor.kind === 'replacement' ? 'Prepare the replacement' : 'Submit for approval'} danger={reasonFor.kind !== 'replacement'} busy={withReason.isPending}
          error={withReason.error}
          description={{
            cancel: `On approval the check is ${cancelKind === 'SPOILED' ? 'voided as spoiled' : cancelKind === 'RETURNED' ? 'taken back as returned' : 'cancelled'} and its entry reversed: the reversing Journal Entry Voucher is generated now and posts only on approval; the voucher can then be paid with a new check. It is listed in the report of spoiled, returned and cancelled checks.`,
            stale: 'The Journal Entry Voucher (cash in bank against the stale-checks account) is generated now and posts only when the tagging is approved.',
            lost: 'Once the bank confirms the stop-payment order: on approval the amount returns to the bank balance against the stale-checks account, and a replacement can be issued.',
            replacement: 'A new check from the same bank account to the same payee and amount, paying the stale-checks account. It is signed and released like any check.',
          }[reasonFor.kind]}
          onConfirm={(r) => withReason.mutate(r, { onSuccess: () => setReasonFor(null) })} onClose={() => setReasonFor(null)} />
      )}
    </>
  )
}

/** The COA check forms: the Report of Checks Issued of a bank account, and the accountability for the check booklets. */
function CheckForms() {
  const banks = useBanks()
  return (
    <CoaReports reports={[
      { type: 'REPORT_OF_CHECKS_ISSUED', label: 'Report of Checks Issued (RCI)', dates: 'period',
        choose: { label: 'Bank account', param: 'bank', options: (banks.data ?? []).map((b) => ({ value: b.code, label: `${b.code} · ${b.bankName}` })) }, byDimension: true },
      { type: 'ACCOUNTABLE_FORMS', label: 'Report of Accountability for Accountable Forms (RAAF)', dates: 'period' },
    ]} />
  )
}

function useBanks() {
  return useQuery({ queryKey: ['bank-accounts'], queryFn: () => api<BankAccount[]>('/api/v1/cash/bank-accounts') })
}

function ToPrepare() {
  const { can } = useSession()
  const fundName = useFundNames()
  const vouchers = useQuery({ queryKey: ['vouchers', 'APPROVED'], queryFn: () => api<Voucher[]>('/api/v1/ap/vouchers?status=APPROVED') })
  const checks = useQuery({ queryKey: ['checks', ''], queryFn: () => api<Check[]>('/api/v1/checks') })
  const banks = useBanks()
  const [pick, setPick] = useState<Voucher | null>(null)
  const [selected, setSelected] = useState<string[]>([])
  const [cashPay, setCashPay] = useState<Voucher | null>(null)
  const [receivedBy, setReceivedBy] = useState('')
  const payCash = useAction(() => api('/api/v1/cash/payments', { method: 'POST', body: { dvId: cashPay!.id, paymentDate: cashDate, receivedBy } }), [['checks'], ['vouchers']])
  // the vouchers of the open batch, kept as they were when it opened: once paid they leave the list above
  const [batching, setBatching] = useState<Voucher[] | null>(null)
  const batch = useAction(() => api<Check[]>('/api/v1/checks/batch', { method: 'POST', body: { bankAccountId: bankId, checkDate: batchDate, dvIds: batching!.map((v) => v.id) } }),
    [['checks'], ['vouchers']])
  const [bankId, setBankId] = useState('')
  // each dialog has its own date, so a date changed in one does not carry over to another
  const [checkDate, setCheckDate] = useState(today())
  const [batchDate, setBatchDate] = useState(today())
  const [cashDate, setCashDate] = useState(today())
  const [fxRate, setFxRate] = useState('')
  const [fxReason, setFxReason] = useState('')
  const prepare = useAction(() => api('/api/v1/checks', { method: 'POST', body: {
    dvId: pick!.id, bankAccountId: bankId, checkDate, fxRate: pick?.foreign && fxRate.trim() ? fxRate.trim() : null, fxRateReason: pick?.foreign && fxRate.trim() ? fxReason.trim() || null : null,
  } }), [['checks'], ['vouchers']])
  const pickCur = pick?.foreign?.currency
  const approved = useQuery({
    queryKey: ['fx-effective', pickCur, checkDate], enabled: !!pickCur, retry: false,
    queryFn: () => api<{ rate: number; rateDate: string }>(`/api/v1/accounting/fx/rates/effective?currency=${pickCur}&date=${checkDate}`),
  })
  const payRate = fxRate.trim() && Number(fxRate) > 0 ? Number(fxRate) : approved.data?.rate
  // a peso voucher is paid from a peso account; one in a foreign currency from a peso account or one in its currency
  const bankFits = (b: BankAccount, v: Voucher) => (b.currency ?? 'PHP') === 'PHP' || b.currency === v.foreign?.currency
  const live = new Set((checks.data ?? []).filter((c) => c.status !== 'CANCELLED').map((c) => c.dvId))
  const waiting = (vouchers.data ?? []).filter((v) => !live.has(v.id))
  const chosen = waiting.filter((v) => selected.includes(v.id))
  const toggle = (v: Voucher) => setSelected(selected.includes(v.id) ? selected.filter((x) => x !== v.id) : [...selected, v.id])
  return (
    <>
      <ErrorAlert error={vouchers.error} />
      {can('chk:check:prepare') && (
        <Stack direction="row" sx={{ gap: 2, mb: 1, alignItems: 'center' }}>
          <Button variant="outlined" disabled={chosen.length < 2 || new Set(chosen.map((v) => v.fundCode)).size > 1}
            onClick={() => { batch.reset(); setBatchDate(today()); setBatching(chosen) }}>Prepare checks for {chosen.length} selected</Button>
          {new Set(chosen.map((v) => v.fundCode)).size > 1 && <Typography variant="body2" color="error">A batch is paid from one bank account: choose vouchers of one fund.</Typography>}
        </Stack>
      )}
      <Table size="small" aria-label="Vouchers awaiting a check">
        <TableHead><TableRow><TableCell padding="checkbox" /><TableCell>Voucher</TableCell><TableCell>Date</TableCell><TableCell>Payee</TableCell><TableCell>Fund</TableCell><TableCell align="right">Net payable</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {waiting.map((v) => (
            <TableRow key={v.id}>
              <TableCell padding="checkbox"><Checkbox checked={selected.includes(v.id)} onChange={() => toggle(v)} slotProps={{ input: { 'aria-label': `Select ${v.dvNo}` } }} /></TableCell>
              <TableCell sx={{ fontFamily: 'monospace' }}>{v.dvNo}</TableCell><TableCell>{formatDate(v.dvDate)}</TableCell><TableCell>{v.payeeName}</TableCell>
              <TableCell>{fundName(v.fundCode)}</TableCell>
              <TableCell align="right">{peso(v.netAmount)}{v.foreign?.net != null && <Typography variant="caption" component="div" color="text.secondary">{foreignAmount(v.foreign.net, v.foreign.currency)}</Typography>}</TableCell>
              <TableCell align="right">
                {can('chk:check:prepare') && <Button size="small" variant="contained" onClick={() => { prepare.reset(); setCheckDate(today()); setFxRate(''); setFxReason(''); setPick(v) }}>Prepare check</Button>}
                {can('cash:payment:disburse') && <Button size="small" sx={{ ml: 1 }} onClick={() => { payCash.reset(); setReceivedBy(''); setCashDate(today()); setCashPay(v) }}>Pay in cash</Button>}
              </TableCell>
            </TableRow>
          ))}
          {waiting.length === 0 && <TableRow><TableCell colSpan={7}>No approved vouchers waiting for a check.</TableCell></TableRow>}
        </TableBody>
      </Table>
      {batching && (
        <Dialog open onClose={() => setBatching(null)} fullWidth maxWidth="sm">
          <DialogTitle>Prepare {batching.length} checks</DialogTitle>
          <DialogContent>
            <ErrorAlert error={batch.error} />
            {batch.data ? (
              <Alert severity="success">Prepared checks {batch.data.map((c) => c.checkNo).join(', ')}. They now need their signatures.</Alert>
            ) : (
              <Stack sx={{ gap: 2, mt: 1 }}>
                <PickField label="Bank account" value={bankId} onChange={(e) => setBankId(e.target.value)} required>
                  {(banks.data ?? []).filter((b) => b.status === 'ACTIVE' && b.fundCode === batching[0]?.fundCode).map((b) => (
                    <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName} {b.accountNumberMasked}</MenuItem>
                  ))}
                </PickField>
                <TextField type="date" label="Check date" value={batchDate} onChange={(e) => setBatchDate(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
                <Alert severity="info">{batching.map((v) => v.dvNo).join(', ')}: {peso(batching.reduce((t, v) => t + v.netAmount, 0))} in all, numbered consecutively in this order. If one cannot be paid, none is prepared.</Alert>
              </Stack>
            )}
          </DialogContent>
          <DialogActions>
            <Button onClick={() => { setBatching(null); if (batch.data) setSelected([]) }}>Close</Button>
            {!batch.data && <Button variant="contained" disabled={batch.isPending || !bankId} onClick={() => batch.mutate(undefined)}>Prepare</Button>}
          </DialogActions>
        </Dialog>
      )}
      {cashPay && (
        <Dialog open onClose={() => setCashPay(null)} fullWidth maxWidth="sm">
          <DialogTitle>Pay {cashPay.dvNo} in cash</DialogTitle>
          <DialogContent>
            <ErrorAlert error={payCash.error} />
            <Stack sx={{ gap: 2, mt: 1 }}>
              <Alert severity="info">{cashPay.payeeName} · {peso(cashPay.netAmount)} from the fund's cash on hand. The voucher is then paid and cannot also be paid by check.</Alert>
              <TextField type="date" label="Payment date" value={cashDate} onChange={(e) => setCashDate(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
              <TextField label="Received by" value={receivedBy} onChange={(e) => setReceivedBy(e.target.value)} required />
            </Stack>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setCashPay(null)}>Cancel</Button>
            <Button variant="contained" disabled={payCash.isPending || !receivedBy.trim()} onClick={() => payCash.mutate(undefined, { onSuccess: () => setCashPay(null) })}>Pay</Button>
          </DialogActions>
        </Dialog>
      )}
      {pick && (
        <Dialog open onClose={() => setPick(null)} fullWidth maxWidth="sm">
          <DialogTitle>Prepare check for {pick.dvNo}</DialogTitle>
          <DialogContent>
            <ErrorAlert error={prepare.error} />
            <Stack sx={{ gap: 2, mt: 1 }}>
              <PickField label="Bank account" value={bankId} onChange={(e) => setBankId(e.target.value)} required>
                {(banks.data ?? []).filter((b) => b.status === 'ACTIVE' && b.fundCode === pick.fundCode && bankFits(b, pick)).map((b) => (
                  <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName} {b.accountNumberMasked}{b.currency && b.currency !== 'PHP' ? ` (${b.currency})` : ''}</MenuItem>
                ))}
              </PickField>
              <TextField type="date" label="Check date" value={checkDate} onChange={(e) => setCheckDate(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
              {pick.foreign && (
                <>
                  <Stack direction="row" sx={{ gap: 2 }}>
                    <TextField size="small" label="Bank's own rate (optional)" value={fxRate} onChange={(e) => setFxRate(e.target.value)} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
                    {fxRate.trim() && <TextField size="small" label="Reason for the own rate" value={fxReason} onChange={(e) => setFxReason(e.target.value)} required sx={{ flex: 1 }} />}
                  </Stack>
                  <Alert severity="info" aria-label="Foreign currency payment">
                    Pays {foreignAmount(pick.foreign.net ?? 0, pick.foreign.currency)}, booked at {rateText(pick.foreign.rate)} ({peso(pick.netAmount)}).
                    {payRate ? ` At ${rateText(payRate)} it costs ${peso(Number(pesoEquivalent(String(pick.foreign.net ?? 0), payRate)))}; the difference is posted as a realized exchange gain or loss.`
                      : ` No approved ${pick.foreign.currency} rate on or before the check date: give the bank's rate with its reason.`}
                  </Alert>
                </>
              )}
              <Alert severity="info">{pick.payeeName} · {pick.foreign ? foreignAmount(pick.foreign.net ?? 0, pick.foreign.currency) : peso(pick.netAmount)}. The next number of the account's booklet is used; the check is refused if the book balance does not cover it.</Alert>
            </Stack>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setPick(null)}>Cancel</Button>
            <Button variant="contained" disabled={prepare.isPending || !bankId} onClick={() => prepare.mutate(undefined, { onSuccess: () => setPick(null) })}>Prepare</Button>
          </DialogActions>
        </Dialog>
      )}
    </>
  )
}

function Position() {
  const { can } = useSession()
  const fundName = useFundNames()
  const banks = useBanks()
  const [bankId, setBankId] = useState('')
  const position = useQuery({ queryKey: ['cash-position', bankId], enabled: !!bankId, queryFn: () => api<CashPosition>(`/api/v1/checks/position?bankAccountId=${bankId}`) })
  const booklets = useQuery({ queryKey: ['booklets', bankId], enabled: !!bankId, queryFn: () => api<CheckBooklet[]>(`/api/v1/checks/booklets?bankAccountId=${bankId}`) })
  const [range, setRange] = useState({ first: '', last: '', digits: '6' })
  const [payFrom, setPayFrom] = useState(`${today().slice(0, 4)}-01-01`)
  const [payTo, setPayTo] = useState(today())
  const register = useAction(() => api('/api/v1/checks/booklets', {
    method: 'POST', body: { bankAccountId: bankId, firstNo: Number(range.first), lastNo: Number(range.last), digits: Number(range.digits) },
  }), [['booklets', bankId]])
  return (
    <>
      <PickField label="Bank account" value={bankId} onChange={(e) => setBankId(e.target.value)} sx={{ minWidth: 320, mb: 2 }}>
        {(banks.data ?? []).map((b) => <MenuItem key={b.id} value={b.id}>{b.code} · {b.bankName} ({fundName(b.fundCode)})</MenuItem>)}
      </PickField>
      <ErrorAlert error={position.error ?? booklets.error} />
      {position.data && (
        <Stack direction="row" sx={{ gap: 2, mb: 3, flexWrap: 'wrap' }}>
          <Chip color="primary" label={`Book balance ${peso(position.data.bookBalance)}`} />
          <Chip label={`Checks not yet released ${peso(position.data.unreleased)}`} />
          <Chip label={`Released, not yet stale ${peso(position.data.releasedOutstanding)}`} />
        </Stack>
      )}
      {position.data && can('chk:check:prepare') && (
        <Stack direction="row" sx={{ gap: 2, mb: 3, flexWrap: 'wrap', alignItems: 'center' }}>
          <Typography variant="body2">Positive Pay file of checks dated</Typography>
          <TextField type="date" size="small" label="From" value={payFrom} onChange={(e) => setPayFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="date" size="small" label="To" value={payTo} onChange={(e) => setPayTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <Button size="small" variant="outlined" disabled={!payFrom || !payTo || payFrom > payTo}
            href={`/api/v1/checks/positive-pay.csv?bankAccountId=${bankId}&from=${payFrom}&to=${payTo}`}>Positive Pay file (generic CSV)</Button>
        </Stack>
      )}
      {bankId && (
        <>
          <Table size="small" aria-label="Check booklets" sx={{ mb: 2 }}>
            <TableHead><TableRow><TableCell>From</TableCell><TableCell>To</TableCell><TableCell>Next</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
            <TableBody>
              {(booklets.data ?? []).map((b) => <TableRow key={b.id}><TableCell>{b.firstNo}</TableCell><TableCell>{b.lastNo}</TableCell><TableCell>{b.nextNo}</TableCell><TableCell>{readableCode(b.status)}</TableCell></TableRow>)}
              {booklets.data?.length === 0 && <TableRow><TableCell colSpan={4}>No booklets registered.</TableCell></TableRow>}
            </TableBody>
          </Table>
          {can('chk:check:prepare') && (
            <Stack direction="row" sx={{ gap: 1, alignItems: 'center' }}>
              <ErrorAlert error={register.error} />
              <TextField size="small" label="First no." value={range.first} onChange={(e) => setRange({ ...range, first: e.target.value })} />
              <TextField size="small" label="Last no." value={range.last} onChange={(e) => setRange({ ...range, last: e.target.value })} />
              <TextField size="small" label="Digits" value={range.digits} onChange={(e) => setRange({ ...range, digits: e.target.value })} sx={{ width: 90 }} />
              <Button variant="outlined" disabled={register.isPending || !range.first || !range.last} onClick={() => register.mutate(undefined, { onSuccess: () => setRange({ first: '', last: '', digits: range.digits }) })}>Register booklet</Button>
            </Stack>
          )}
        </>
      )}
    </>
  )
}
