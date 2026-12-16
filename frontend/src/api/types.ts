import type { Violation } from './client'

// Response shapes of /api/v1. Hand-written for Phase 1; to be generated from the OpenAPI document (C §3) once
// the API stabilizes.

export interface Me {
  id: string
  displayName: string | null
  upn: string | null
  permissions: string[]
  /** At least one grant covers every office (Inc 167). Absent (older server): treated as head office. */
  headOffice?: boolean
  /** The offices the user's office-scoped grants name (Inc 167). */
  offices?: MyOffice[]
}

/** An office a user's grant is limited to; `fundCode` null = all funds. */
export interface MyOffice {
  id: string
  code: string
  name: string
  fundCode: string | null
  includeDescendants: boolean
}

export interface UnitNode {
  id: string
  code: string
  name: string
  unitType: string
  parentId: string | null
  validFrom: string
  validTo: string | null
}

export interface UnitVersion {
  name: string
  unitType: string
  parentId: string | null
  validFrom: string
  validTo: string | null
  changeReason: string
}

export interface Ref {
  code: string
  name: string
}

export interface User {
  id: string
  entraOid: string
  upn: string | null
  displayName: string | null
  email: string | null
  mobileNumber: string | null
  status: 'ACTIVE' | 'DISABLED'
  lastLoginAt: string | null
  accountType: 'USER' | 'SERVICE'
}

export interface Role {
  code: string
  name: string
  description: string | null
  active: boolean
  permissions: string[]
}

export interface Grant {
  id: string
  userId: string
  roleCode: string
  orgUnitId: number | null
  includeDescendants: boolean
  fundCode: string | null
  validFrom: string
  validTo: string | null
  status: 'PENDING_APPROVAL' | 'ACTIVE' | 'REJECTED' | 'REVOKED'
  requestedBy: number | null
  decidedBy: number | null
  requestReason: string
  decisionReason: string | null
}

export interface ConfigKey {
  key: string
  description: string
  valueType: string
  scopeType: string
  /** Parts of the value that are account codes (TOR 1.10): field '' is the whole value; kind ACCOUNT, ACCOUNTS, SUMMARY_ACCOUNTS or PREFIXES. */
  accountFields?: { field: string; kind: string }[]
  /** A suggested value while PCSO has not decided; never in force by itself. */
  placeholder?: string | null
  /** What PCSO has to confirm about the placeholder. */
  placeholderNote?: string | null
  /** Whether any value has been approved for the setting. */
  hasApproved?: boolean
  /** Whether the placeholder applies now, because nothing is approved and its module puts its placeholders in force. */
  placeholderInForce?: boolean
}

export interface ConfigVersion {
  id: string
  key: string
  scopeRef: string
  value: string
  effectiveFrom: string
  effectiveTo: string | null
  status: 'PENDING_APPROVAL' | 'APPROVED' | 'REJECTED' | 'WITHDRAWN'
  proposedBy: number
  proposalReason: string
  decidedBy: number | null
  decisionReason: string | null
}

export interface NumberSeries {
  id: string
  code: string
  name: string
  documentType: string
  scopeDimensions: string[]
  resetPolicy: 'NEVER' | 'YEARLY' | 'MONTHLY'
  active: boolean
  formatKey: string
  currentFormat: string | null
}

/** One scope of a series (e.g. a fund, book and month): numbers issued, voided and missing (gap report). */
export interface NumberScopeSummary {
  scopeKey: string; issued: number; voided: number; first: number; last: number; firstNumber: string | null; lastNumber: string | null; missing: number; lastDate: string | null
}

export interface ContinuityReport {
  seriesCode: string
  scopeKey: string
  issued: number
  voided: number
  first: number
  last: number
  missing: number[]
  rows: { id: string; sequence: number; number: string; status: string; businessDate: string; voidReason: string | null }[]
}

export interface AuditEvent {
  seq: number
  id: string
  occurredAt: string
  actorUserId: number | null
  actorName: string | null
  clientIp: string | null
  module: string
  submodule: string | null
  action: string
  objectType: string | null
  objectId: string | null
  outcome: 'SUCCESS' | 'DENIED' | 'FAILED'
  severity: string
  reason: string | null
  alert: boolean
}

export interface ChainResult {
  intact: boolean
  eventsChecked: number
  firstBrokenSeq: number | null
  problem: string | null
}

export interface Task {
  taskId: string
  instanceId: string
  documentType: string
  documentRef: string
  summary: string
  amount: number | null
  currency: string | null
  fundCode: string | null
  stepNo: number
  stepName: string
  stepCount: number
  status: string
  openedAt: string
  dueAt: string | null
  escalated: boolean
  initiatorName: string
  actingForName: string | null
}

export interface HistoryEntry {
  stepNo: number
  stepName: string
  status: string
  actedByName: string | null
  actedForName: string | null
  actedAt: string | null
  comment: string | null
}

export interface Instance {
  instanceId: string
  documentType: string
  documentRef: string
  summary: string
  status: 'IN_PROGRESS' | 'APPROVED' | 'REJECTED' | 'RETURNED' | 'CANCELLED'
  initiatorName: string
  startedAt: string
  completedAt: string | null
  outcomeReason: string | null
  plannedSteps: number[]
  history: HistoryEntry[]
}

export interface StepSpec {
  stepNo: number
  name: string
  approverPermission: string
  minAmount: number | null
  fundCode: string | null
  slaHours: number | null
  escalationPermission: string | null
  /** Share of the SLA after which the approvers are reminded (e.g. 75). */
  reminderPercent?: number | null
  tiers?: TierSpec[] | null
}

/** An escalation tier: after so many working hours, notify or reassign to a permission's holders or one person. */
export interface TierSpec {
  tierNo: number
  afterHours: number
  action: 'NOTIFY' | 'REASSIGN'
  targetPermission: string | null
  targetUserId: string | null
  repeatHours: number | null
  targetUserName?: string | null
}

export interface WorkflowVersion {
  id: string
  versionNo: number
  effectiveFrom: string
  status: 'PENDING_APPROVAL' | 'APPROVED' | 'REJECTED'
  inForce: boolean
  proposalReason: string
  decisionReason: string | null
  proposedBy: number | null
  decidedBy: number | null
  steps: StepSpec[]
}

export interface WorkflowDefinition {
  documentType: string
  name: string
  description: string | null
  versions: WorkflowVersion[]
}

export interface Delegation {
  id: string
  delegatorName: string
  delegateName: string
  documentType: string | null
  validFrom: string
  validTo: string
  reason: string
  status: 'ACTIVE' | 'REVOKED'
  mine: boolean
}

export interface Notice {
  id: string
  category: string
  subject: string
  body: string
  link: string | null
  read: boolean
  createdAt: string
}

export interface ImportColumn {
  name: string
  required: boolean
  type: string
  maxLength: number
  description: string
}

export interface ImportTypeInfo {
  code: string
  name: string
  requiredPermission: string
  columns: ImportColumn[]
  controlTotalColumn: string | null
  /** A financial upload needs the declared control total as well as the row count (TOR 1.19). */
  financial: boolean
  /** The version of the type's required format (TOR 9.3) and the date column checked against a stated period. */
  formatVersion?: number | null
  periodColumn?: string | null
}

export interface ImportJob {
  id: string
  typeCode: string
  fileName: string
  status: 'FILE_REJECTED' | 'HAS_ERRORS' | 'VALIDATED' | 'PENDING_APPROVAL' | 'COMMITTED' | 'REJECTED' | 'CANCELLED'
  fileErrors: string[]
  totalRows: number
  validRows: number
  invalidRows: number
  duplicateRows: number
  declaredRows: number | null
  declaredTotal: number | null
  computedTotal: number | null
  uploadedBy: string
  uploadedAt: string
  decidedBy: string | null
  decidedAt: string | null
  decisionReason: string | null
  committedRows: number | null
  attachmentId: string
  typeName?: string
  declaredHash: number | null
  hashTotal: number | null
  /** The read-back after commit (TOR 1.19): MATCHED, MISMATCH or NOT_AVAILABLE. */
  reconciliation: 'MATCHED' | 'MISMATCH' | 'NOT_AVAILABLE' | null
  reconciledRows: number | null
  reconciledTotal: number | null
  reconciliationNote: string | null
  reconciledAt: string | null
  reconResolvedBy: string | null
  reconResolvedAt: string | null
  reconResolution: string | null
  /** TOR 9.3: the details stated with the upload, and the format version it was checked against. */
  reference?: string | null
  period?: string | null
  fundCode?: string | null
  officeCode?: string | null
  remarks?: string | null
  formatVersion?: number | null
  /** FILE (uploaded) or API (a system's batch). */
  channel?: 'FILE' | 'API'
  fileSha256?: string | null
}

export interface ImportRowView {
  rowNo: number
  status: 'VALID' | 'INVALID' | 'DUPLICATE'
  values: Record<string, string>
  errors: string[]
  /** NEW or UPDATE for uploads that change master data; the values before an update. */
  change: 'NEW' | 'UPDATE' | null
  before: Record<string, string> | null
  /** Names beside the codes (account, office) by column, for the preview (TOR 2.1.10). */
  names?: Record<string, string>
}

// --- accounting (Phase 2) ---

export interface Ref {
  code: string
  name: string
}

export type AccountType = 'ASSET' | 'LIABILITY' | 'EQUITY' | 'INCOME' | 'EXPENSE'

export interface AccountNode {
  id: string
  code: string
  name: string
  type: AccountType
  parentCode: string | null
  postable: boolean
  controlAccount: boolean
  subledgerType: string | null
  active: boolean
  validFrom: string
  /** A contra account: its normal balance is the opposite of its type's. */
  contra?: boolean
  normalBalance?: 'DEBIT' | 'CREDIT'
}

export interface AccountVersion {
  name: string
  parentCode: string | null
  postable: boolean
  controlAccount: boolean
  subledgerType: string | null
  active: boolean
  validFrom: string
  validTo: string | null
  changeReason: string
}

export interface AccountChange {
  id: string
  accountCode: string
  kind: 'CREATE' | 'CHANGE' | 'DELETE'
  status: string
  reason: string
  requestedAt: string
}

export type PeriodStatus = 'FUTURE' | 'OPEN' | 'SOFT_CLOSED' | 'HARD_CLOSED'

export interface Period {
  id: string
  yearNo: number
  periodNo: number
  kind: 'REGULAR' | 'ADJUSTMENT'
  name: string
  startDate: string
  endDate: string
  status: PeriodStatus
  reopenPending: boolean
  /** What an adjustment period is for, e.g. COA audit adjustments (TOR 5.1). */
  purpose?: string | null
  /** Names of the modules closed for the period while the ledger stays open (TOR 5.2). */
  closedModules?: string[]
}

export interface FiscalYear {
  id: string
  yearNo: number
  startDate: string
  endDate: string
  closedAt: string | null
  periods: Period[]
  /** OPEN, CLOSING_ENTRIES_POSTED (adjustment periods still take late adjustments) or HARD_CLOSED. */
  stage?: 'OPEN' | 'CLOSING_ENTRIES_POSTED' | 'HARD_CLOSED'
}

/** One item of a period's closing checklist (TOR 5.2). */
export interface ClosingChecklistItem {
  code: string
  name: string
  status: 'PASS' | 'FAIL' | 'NOT_APPLICABLE'
  detail: string | null
  required: boolean
  overridable: boolean
}

export interface ClosingChecklist {
  periodId: string
  periodName: string
  action: PeriodStatus
  items: ClosingChecklistItem[]
  ready: boolean
  canOverride: boolean
}

export interface ClosingHistoryEvent {
  at: string
  periodName: string
  event: string
  by: string | null
  reason: string | null
  detail: string | null
}

export interface ClosingModule {
  code: string
  name: string
}

/** The year-end worksheet: before adjustments, each adjustment period, after adjustments, closing, after closing (TOR 5.1). */
export interface AdjustedTrialBalance {
  yearNo: number
  fundCode: string | null
  columns: { periodNo: number; name: string; purpose: string | null; status: PeriodStatus }[]
  rows: {
    accountCode: string | null
    accountName: string | null
    accountType: string
    unadjusted: number
    adjustments: number[]
    adjusted: number
    closing: number
    postClosing: number
  }[]
  unadjustedDebit: number
  unadjustedCredit: number
  adjustedDebit: number
  adjustedCredit: number
  postClosingDebit: number
  postClosingCredit: number
  balanced: boolean
  closingEntriesPosted: boolean
}

export interface JournalLineView {
  lineNo: number
  accountCode: string
  accountName: string | null
  fundCode: string
  orgUnitId: string | null
  orgUnitCode: string | null
  description: string | null
  debit: number
  credit: number
  subledgerType: string | null
  subledgerRef: string | null
  /** Set on a line in a foreign currency: the foreign amount and the PHP-per-unit rate the PHP amount was computed with. */
  currency: string | null
  foreignDebit: number | null
  foreignCredit: number | null
  rate: number | null
  /** Administrator-defined segment values (TOR 3.1, 3.6): segment code to value code. */
  segments?: Record<string, string>
}

export interface JournalView {
  id: string
  journalNo: string | null
  type: string
  status: string
  sourceModule: string
  sourceRef: string | null
  documentDate: string
  postingDate: string
  adjustment: boolean
  periodName: string | null
  description: string
  currency: string
  totalDebit: number
  totalCredit: number
  preparedBy: string | null
  preparedAt: string
  approvedBy: string | null
  postedAt: string | null
  reversalOf: string | null
  reversalOfNo: string | null
  reversedBy: string | null
  reversedByNo: string | null
  autoReverseOn: string | null
  decisionReason: string | null
  preparedByMe: boolean
  lines: JournalLineView[]
  sources: { sourceType: string; sourceRef: string; event: string }[]
  problems: Violation[]
  approvedAt?: string | null
  /** For a journal posted from a module: who prepared and who approved the source document, and when (TOR 1.7). */
  sourcePreparedBy?: string | null
  sourcePreparedAt?: string | null
  sourceApprovedBy?: string | null
  sourceApprovedAt?: string | null
  /** TOR 2.1.1: REGULAR, ADJUSTING or CLOSING, and the PAS 8 / audit tag. */
  entryKind?: string | null
  tag?: string | null
}

/** A journal's draft reference, copy links and auto-reversal runs (TOR 4.1, 4.5, 4.7). */
export interface JournalDetails {
  id: string
  /** The JEV number once posted; until then REF- and the first eight characters of the ID. */
  reference: string
  numbered: boolean
  autoReverseMode: 'AUTO_POST' | 'FOR_APPROVAL' | null
  copiedFrom: { lineNo: number | null; journalId: string; journalNo: string | null; journalRef: string; sourceLineNo: number | null; copiedBy: string | null; copiedAt: string }[]
  copiedInto: { journalId: string; journalNo: string | null; journalRef: string; status: string; lineNo: number | null; sourceLineNo: number | null; copiedAt: string }[]
  autoReversalRuns: { dueOn: string; runAt: string; outcome: string; reversalId: string | null; reversalNo: string | null; message: string | null }[]
}

/** A posted accrual waiting for its automatic reversal (TOR 4.7). */
export interface PendingAutoReversal {
  id: string
  journalNo: string
  description: string
  postingDate: string
  autoReverseOn: string
  mode: 'AUTO_POST' | 'FOR_APPROVAL'
  amount: number
  state: 'SCHEDULED' | 'DUE' | 'AWAITING_APPROVAL' | 'FAILED'
  reversalId: string | null
  lastMessage: string | null
  lastRunAt: string | null
}

export interface JournalSummary {
  id: string
  journalNo: string | null
  type: string
  status: string
  sourceModule: string
  postingDate: string
  description: string
  totalDebit: number
  preparedAt: string
  /** The trail (TOR 2.1.7, 2.1.8): document date, preparer and approver (the source document's for module journals), approval and posting times. */
  documentDate?: string | null
  preparedBy?: string | null
  approvedBy?: string | null
  approvedAt?: string | null
  postedAt?: string | null
  /** TOR 2.1.1: REGULAR, ADJUSTING or CLOSING, and the PAS 8 / audit tag. */
  entryKind?: string | null
  tag?: string | null
}

export interface TrialBalanceRow {
  accountCode: string | null
  accountName: string
  accountType: string
  opening: number
  periodDebit: number
  periodCredit: number
  closing: number
  /** DEBIT or CREDIT, from the type and whether the account is a contra account. */
  normalBalance?: string | null
  /** The closing balance is on the side opposite its normal balance. */
  abnormal?: boolean
}

export interface TrialBalance {
  /** The offices covered when run by a reporting dimension (empty for all). */
  coverage?: string
  periodName: string
  startDate: string
  endDate: string
  rows: TrialBalanceRow[]
  totalDebit: number
  totalCredit: number
  periodDebit: number
  periodCredit: number
  balanced: boolean
}

export interface LedgerLine {
  journalId: string
  journalNo: string
  postingDate: string
  journalType: string
  description: string
  fundCode: string
  orgUnitCode: string | null
  debit: number
  credit: number
  balance: number
  /** The date of the source document (TOR 1.8), beside the posting date. */
  documentDate?: string | null
  orgUnitName?: string | null
  /** The trail (TOR 2.1.7): source, preparer and approver and when, and when posted. */
  sourceModule?: string | null
  sourceRef?: string | null
  preparedBy?: string | null
  preparedAt?: string | null
  approvedBy?: string | null
  approvedAt?: string | null
  postedAt?: string | null
}

export interface GeneralLedger {
  /** The offices covered when run by a reporting dimension (empty for all). */
  coverage?: string
  accountCode: string
  accountName: string
  accountType: string
  from: string
  to: string
  opening: number
  lines: LedgerLine[]
  totalDebit: number
  totalCredit: number
  closing: number
  truncated: boolean
}

// --- budget, suppliers, statements, recurring journals (Phase 2, increment 4) ---

export interface BudgetAvailability {
  budgetLineId: string
  yearNo: number
  fundCode: string
  orgUnitCode: string | null
  budgetAccountCode: string | null
  budget: number
  preCommitment: number
  commitment: number
  actual: number
  disbursed: number
  available: number
  controlMode: string | null
}

export interface BudgetLedgerEntry {
  entryType: string
  fromStage: string | null
  toStage: string | null
  amount: number
  sourceType: string
  sourceRef: string
  event: string
  entryDate: string
  exceeded: boolean
  acknowledgement: string | null
  createdAt: string
}

export interface BudgetAmendment {
  id: string
  yearNo: number
  kind: string
  status: string
  reference: string | null
  reason: string
  requestedAt: string
  lines: { fundCode: string; orgUnitCode: string | null; accountCode: string | null; delta: number }[]
}

export interface BudgetOverride {
  id: string
  sourceType: string
  sourceRef: string
  fundCode: string
  orgUnitCode: string | null
  accountCode: string | null
  amount: number
  availableAtRequest: number
  reason: string
  status: string
  requestedBy: string
  decidedBy: string | null
  decisionReason: string | null
  requestedAt: string
}

export interface SupplierDetails {
  name: string | null
  tradeName: string | null
  supplierType: string | null
  tin: string | null
  vatStatus: string | null
  address: string | null
  email: string | null
  phone: string | null
  philgepsNo: string | null
  contactPerson: string | null
  fax: string | null
  paymentTermsDays: number | null
  accountGroup: string | null
  taxCategory: string | null
  reconciliationAccount: string | null
}

export interface Supplier extends SupplierDetails {
  id: string
  code: string
  status: string
  statusReason: string | null
  bankAccounts: { id: string; bankName: string; branch: string | null; accountName: string; accountNumberMasked: string; active: boolean }[]
  changePending: boolean
  /** TOR 12.4: the account group's name, SUPPLIER or CLAIMANT, and whether its records are confidential. */
  accountGroupName?: string
  partyKind?: string
  confidential?: boolean
  /** TOR 12.9: the record's own control account, else its group's. */
  controlAccount?: string | null
  controlAccountFromGroup?: boolean
  /** TOR 12.8: changes approved for a later date. */
  scheduled?: { effectiveFrom: string; what: string }[]
  notices?: string[]
}

export interface SupplierFieldChange {
  field: string
  label: string
  before: string | null
  after: string | null
}

export interface SupplierChange {
  id: string
  supplierCode: string
  kind: string
  status: string
  reason: string
  requestedAt: string
  effectiveFrom?: string | null
  correction?: boolean
  fields?: SupplierFieldChange[]
  requestedBy?: string | null
  decidedBy?: string | null
  decidedAt?: string | null
  decisionReason?: string | null
  warnings?: string[]
  payload?: { bank?: { bankName: string | null; accountNumber: string | null; verification: string | null; deactivateId: string | null } | null } | null
}

export interface SupplierVersion {
  versionNo: number
  effectiveFrom: string
  name: string
  tin: string | null
  address: string | null
  vatStatus: string
  taxCategory: string | null
  accountGroup: string
  reconciliationAccount: string | null
  paymentTermsDays: number | null
  correction: boolean
  inForce: boolean
  scheduled: boolean
  recordedAt: string
  approvedBy: string | null
}

export interface SupplierStatusEntry {
  fromStatus: string | null
  toStatus: string
  reason: string
  effectiveFrom: string | null
  applied: boolean
  changedAt: string
  changedBy: string | null
}

export interface SupplierGroup {
  code: string
  name: string
  kind: string
  oneTime: boolean
  series: string | null
  reconciliationAccount: string | null
  reconciliationAccountName: string | null
  requiredFields: string[]
  requiredFieldLabels: string[]
  maxVouchers: number | null
  confidential: boolean
  manualCode: boolean
  active: boolean
  records: number
}

export interface SupplierGroupList {
  configured: boolean
  settingKey: string
  groups: SupplierGroup[]
  fields: Record<string, string>
}

export interface SimilarSupplier {
  code: string
  name: string
  tin: string | null
  status: string
  why: string
}

export interface SupplierScheduleMonth {
  month: number
  purchases: number
  invoices: number
  vouchers: number
  withholding: number
  payments: number
}

export interface SupplierSchedule {
  code: string
  name: string
  tin: string | null
  address: string | null
  accountGroup: string
  status: string
  year: number
  asOf: string
  months: SupplierScheduleMonth[]
  yearToDate: SupplierScheduleMonth
  payableBalance: number
  unvoucheredInvoices: number
  balance: number
  aging: Record<string, number>
  openItems: { kind: string; number: string; date: string; dueDate: string; daysPastDue: number; bucket: string; amount: number; path: string }[]
  purchases: { kind: string; number: string; date: string; status: string; amount: number | null; reference: string | null; path: string }[]
  payments: { dvNo: string; dvDate: string; gross: number; withholding: number; net: number; status: string; method: string | null; reference: string | null; paidOn: string | null; path: string }[]
  payablesShown: boolean
}

export interface SupplierReconLine {
  supplierCode: string | null
  supplierName: string
  accountCode: string
  accountName: string
  records: number
  ledger: number
  difference: number
}

export interface SupplierReconciliation {
  asOf: string
  lines: SupplierReconLine[]
  unassigned: SupplierReconLine[]
  records: number
  ledger: number
  difference: number
  agrees: boolean
}

export type StatementLineKind = 'HEADER' | 'ACCOUNTS' | 'TOTAL'

export interface StatementLine {
  lineNo: number
  label: string
  kind: StatementLineKind
  accounts: string[] | null
  totalOf: number[] | null
  negate: boolean
  basis?: StatementLineBasis | null
  /** For a layout with columns: the column (from 0) the whole line goes to; null splits it by account. */
  column?: number | null
}

/** A column of a statement: a component of equity and its accounts. */
export interface StatementColumn {
  label: string
  accounts: string[]
}

export type StatementLineBasis = 'OPENING' | 'ACTIVITY' | 'CLOSING' | 'CASH_FLOW'

export interface StatementDefinition {
  code: string
  name: string
  basis: 'BALANCE' | 'ACTIVITY' | 'CASH_FLOW'
  versions: { id: string; effectiveFrom: string; status: string; reason: string; lines: StatementLine[]; columns: StatementColumn[] }[]
}

export interface StatementReport {
  /** The offices covered when run by a reporting dimension (empty for all). */
  coverage?: string
  code: string
  name: string
  basis: string
  periodName: string
  asOf: string
  fundCode: string | null
  layoutEffectiveFrom: string
  lines: { lineNo: number; label: string; kind: StatementLineKind; amount: number | null; accounts: string[] }[]
  unmappedAccounts: string[]
  comparatives: { yearNo: number; periodName: string; asOf: string; amounts: (number | null)[] }[]
  columns: string[]
  columnAmounts: ((number | null)[] | null)[]
}

export interface StatementNote {
  id: string
  yearNo: number
  noteNo: number
  title: string
  body: string
  accounts: string[]
  scheduleCode: string | null
  status: 'DRAFT' | 'APPROVED'
  preparedBy: string
  approvedBy: string | null
  mine: boolean
}

export interface RecurringTemplate {
  id: string
  name: string
  description: string
  frequency: string
  nextRunDate: string
  endDate: string | null
  active: boolean
  mine: boolean
  lines: { accountCode: string; fundCode: string; orgUnitId: string; debit: number | null; credit: number | null; subledgerType?: string | null; subledgerRef?: string | null }[]
  lastJournalId: string | null
}

// --- posting rules and cash management ---

export interface PostingRule {
  id: string
  eventType: string
  accountRole: string
  fundCode: string | null
  subtype: string | null
  accountCode: string
  description: string | null
  effectiveFrom: string
  effectiveTo: string | null
  status: string
  reason: string
}

export interface BankAccount {
  id: string
  code: string
  bankName: string
  branch: string | null
  accountName: string
  accountNumberMasked: string
  accountType: string
  fundCode: string
  orgUnitCode: string | null
  glAccountCode: string
  status: string
  /** PHP, or the currency of a foreign-currency account (TOR 1.14). */
  currency?: string
}

export interface OrderOfPayment {
  id: string
  opNo: string
  fundCode: string
  orgUnitCode: string | null
  payorName: string
  payorAddress: string | null
  payorTin: string | null
  payorEmail: string | null
  opDate: string
  reference: string | null
  totalAmount: number
  status: string
  cancelReason: string | null
  lines: { nature: string; description: string | null; amount: number }[]
}

export interface Receipt {
  /** TOR 1.8: when it was issued, and the journal that posted it. */
  issuedAt?: string | null
  journalNo?: string | null
  postedAt?: string | null
  id: string
  receiptNo: string
  opNo: string
  fundCode: string
  orgUnitCode: string | null
  payorName: string
  receiptDate: string
  totalAmount: number
  cash: number
  check: number
  /** increment 102: paid by card or bank transfer */
  card?: number
  bankTransfer?: number
  payments?: ReceiptPayment[]
  status: string
  depositNo: string | null
  journalId: string | null
  cancelReason: string | null
  payorTin?: string | null
  payorEmail?: string | null
  /** the receipt as an e-invoice: its online copy and where the BIR has it */
  online?: ReceiptOnline | null
}

/** A payment on a receipt: cash, check, card (last 4 digits only) or bank transfer. */
export interface ReceiptPayment {
  method: 'CASH' | 'CHECK' | 'CARD' | 'BANK_TRANSFER'; amount: number; checkNo: string | null; checkBank: string | null; checkDate: string | null
  cardBrand: string | null; cardLast4: string | null; terminalId: string | null; approvalCode: string | null
  transferBank: string | null; transferRef: string | null; transferDate: string | null; creditedAccountId: string | null; creditedAccountCode: string | null; settlementRef: string | null
}

/** A card payment taken at the counter, and the acquiring bank's settlement of it. */
export interface CardPayment {
  receiptId: string; receiptNo: string; receiptDate: string; fundCode: string; payorName: string; receiptStatus: string; cardBrand: string; cardLast4: string
  terminalId: string; approvalCode: string; amount: number; settlementRef: string | null; settledOn: string | null; bankAccountCode: string | null
}

export interface CardSettlement {
  id: string; acquirerRef: string; settlementDate: string; bankAccountCode: string; bankName: string; fundCode: string; grossAmount: number; feeAmount: number
  netAmount: number; payments: number; journalNo: string | null; recordedBy: string
}

export interface ReceiptOnline { url: string; email: string | null; emailStatus: string; emailError: string | null; sentAt: string | null; viewCount: number; birStatus: string | null; birMessage: string | null; eisUniqueIds: string | null }

export interface CashDeposit {
  id: string
  depositNo: string
  bankAccountCode: string
  fundCode: string
  depositDate: string
  totalCash: number
  totalCheck: number
  totalAmount: number
  receiptNos: string[]
}

export interface CashRegister {
  /** The offices covered when run by a reporting dimension (empty for all). */
  coverage?: string
  from: string
  to: string
  receipts: Receipt[]
  deposits: CashDeposit[]
  totalsByFund: { fundCode: string; cash: number; check: number; collected: number; deposited: number; undeposited: number }[]
}

export interface FundTransfer {
  decidedAt?: string | null
  journalNo?: string | null
  postedAt?: string | null
  id: string
  fromAccount: string
  fromFund: string
  toAccount: string
  toFund: string
  amount: number
  transferDate: string
  reference: string | null
  reason: string
  status: string
  requestedAt: string
}

// --- payables and checks ---

export interface VoucherBilling {
  invoiceNo: string
  invoiceDate: string
  amount: number
  description: string | null
}

/** A document's foreign currency (TOR 1.14): amounts in the currency, booked in pesos at {@link rate}. */
export interface ForeignView {
  currency: string
  rate: number
  rateDate: string
  rateReason: string | null
  gross?: number
  net?: number
  total?: number
  paid?: number
  balance?: number
  billingAmounts?: number[]
  lineAmounts?: number[]
  lineUnitPrices?: number[]
  lineTotals?: number[]
}

export interface Voucher {
  /** Null for a peso voucher. */
  foreign?: ForeignView | null
  journalNo?: string | null
  postedAt?: string | null
  id: string
  dvNo: string | null
  fundCode: string
  orgUnitCode: string | null
  orgUnitId: string | null
  supplierId: string
  supplierCode: string
  payeeName: string
  dvDate: string
  particulars: string
  grossAmount: number
  taxAmount: number
  netAmount: number
  status: string
  preparedByMe: boolean
  preparedAt: string
  paidAt: string | null
  journalId: string | null
  decisionReason: string | null
  budgetAcknowledgement: string | null
  billings: VoucherBilling[]
  lines: { lineNo: number; accountCode: string; description: string | null; amount: number; budgetLineId: string | null; preCharged: boolean }[]
  taxes: { taxCode: string; description: string; baseAmount: number; rate: number; amount: number }[]
  /** The matched supplier invoice this voucher pays, if any (TOR 13.4). */
  invoiceId: string | null
  penaltyAmount: number
  approvedAt: string | null
  /** The kind of claim (setting ap.claim-types), which sets its required supporting documents. */
  claimType?: string | null
}

export interface MatchExceptionItem {
  lineNo: number | null
  code: string
  message: string
}

export interface SupplierInvoice {
  id: string
  invoiceNo: string
  invoiceDate: string
  receivedDate: string
  poId: string
  poNo: string
  supplierCode: string
  supplierName: string
  fundCode: string
  statedTotal: number
  totalAmount: number
  receiptAmount: number
  status: string
  matchStatus: 'MATCHED' | 'EXCEPTION' | null
  preparedByMe: boolean
  remarks: string | null
  decisionReason: string | null
  journalId: string | null
  dvId: string | null
  dvNo: string | null
  lines: {
    lineNo: number; poLineId: number; description: string; quantity: number; unitPrice: number; amount: number; poUnitPrice: number
    receiptAmount: number; variance: number; discount: number; payable: number; receipts: { iarNo: string; drNo: string; quantity: number; amount: number }[]
  }[]
  exceptions: MatchExceptionItem[]
}

export interface OpenOrderLine {
  poLineId: number
  lineNo: number
  description: string
  unit: string
  ordered: number
  unitPrice: number
  accepted: number
  invoiced: number
  open: number
  openAmount: number
}

export interface OpenOrder {
  poId: string
  poNo: string
  supplierCode: string
  supplierName: string
  fundCode: string
  poDate: string
  openAmount: number
  lines: OpenOrderLine[]
}

export interface MatchExceptionReport {
  unmatchedInvoices: { invoiceId: string; invoiceNo: string; supplierCode: string; supplierName: string; poNo: string; receivedDate: string; days: number; statedTotal: number; exceptions: MatchExceptionItem[] }[]
  receivedNotInvoiced: { poNo: string; supplierCode: string; supplierName: string; iarNo: string; drNo: string; deliveryDate: string; days: number; description: string; quantity: number; amount: number; fundCode: string }[]
}

export interface BillingAgeRow {
  invoiceNo: string
  supplierCode: string
  supplierName: string
  poNo: string
  invoiceDate: string
  receivedDate: string
  days: number
  status: string
  matchStatus: string | null
  amount: number
}

export interface VoucherPreview {
  taxes: Voucher['taxes']
  taxAmount: number
  netAmount: number
  budget: { lineNo: number; accountCode: string; amount: number; available: number | null; controlMode: string | null; exceeds: boolean; problem: string | null }[]
}

export interface AgingRow {
  supplierCode: string
  payeeName: string
  dvNo: string
  dvDate: string
  days: number
  bucket: string
  netAmount: number
  fundCode: string
}

export interface Check {
  preparedAt?: string | null
  /** When the last signatory signed. */
  signedAt?: string | null
  journalNo?: string | null
  postedAt?: string | null
  id: string
  checkNo: string
  bankAccountCode: string
  dvNo: string
  dvId: string
  payeeName: string
  amount: number
  checkDate: string
  status: string
  preparedByMe: boolean
  signed1: boolean
  signed2: boolean
  /** Third signature, above the amount band PCSO sets (check-signing routing). */
  signed3?: boolean
  /** The signature level the check needs next (1, 2 or 3); none once signed or refused. */
  nextSignature?: number | null
  signaturesRequired?: number
  releasedAt: string | null
  releasedTo: string | null
  statusReason: string | null
  /** For a voucher in a foreign currency: the amount in it, the rate on the check date and the realized gain (+) or loss (-). */
  currency?: string | null
  foreignAmount?: number | null
  fxRate?: number | null
  realizedFx?: number | null
}

export interface CheckBooklet {
  id: string
  bankAccountCode: string
  firstNo: number
  lastNo: number
  nextNo: number
  status: string
}

export interface CashPosition {
  bankAccountCode: string
  fundCode: string
  bookBalance: number
  unreleased: number
  releasedOutstanding: number
}

// --- bank reconciliation and petty cash ---

export interface StatementLine {
  id: string
  txnDate: string
  description: string | null
  reference: string | null
  debit: number
  credit: number
  balance: number | null
  bankRef: string
  status: string
  matchKind: string | null
  matchRef: string | null
  matchNote: string | null
  /** The adjusting journal prepared here for a bank-side item not yet in the books (charge, interest, error). */
  adjustingKind?: string | null
  adjustingAccount?: string | null
  adjustingJournalId?: string | null
  adjustingJournalStatus?: string | null
  adjustingJournalNo?: string | null
}

export interface Reconciliation {
  bankAccountCode: string
  fundCode: string
  asOf: string
  bankBalance: number | null
  bankBalanceDate: string | null
  outstandingChecks: { checkId: string; checkNo: string; checkDate: string; payeeName: string; amount: number; status: string }[]
  outstandingChecksTotal: number
  depositsInTransit: { depositId: string; depositNo: string; depositDate: string; amount: number }[]
  depositsInTransitTotal: number
  adjustedBankBalance: number | null
  bookBalance: number
  unbookedDebits: StatementLine[]
  unbookedCredits: StatementLine[]
  adjustedBookBalance: number
  difference: number | null
}

export interface PettyCashFund {
  id: string
  code: string
  name: string
  fundCode: string
  orgUnitCode: string | null
  custodian: string | null
  mine: boolean
  glAccountCode: string
  imprestAmount: number
  unreplenished: number
  balance: number
  status: string
  advancesOut: number
  overdueAdvances: number
  replenishmentDue: boolean
}

export interface PettyCashVoucher {
  kind: string
  liquidatedOn: string | null
  expenseTotal: number | null
  refundAmount: number | null
  additionalAmount: number | null
  replenishedOn: string | null
  cancelledOn: string | null
  issuedAt?: string | null
  replenishmentDvNo?: string | null
  journalNo?: string | null
  postedAt?: string | null
  id: string
  pcvNo: string
  pcvDate: string
  payee: string
  purpose: string
  accountCode: string
  amount: number
  status: string
  replenishmentDv: string | null
  cancelReason: string | null
}

/** A receipt matched to a petty cash voucher (TOR 17.1). */
export interface PettyCashReceipt {
  lineNo: number
  expenseDate: string
  receiptType: string
  receiptNo: string | null
  supplierName: string
  supplierTin: string | null
  particulars: string
  accountCode: string
  amount: number
}

export interface PettyCashReplenishment {
  id: string
  dvId: string
  dvNo: string | null
  dvStatus: string | null
  requestedOn: string
  imprest: number
  balanceBefore: number
  amount: number
  balanceAfter: number
  advancesOut: number
  voucherCount: number
  cashCounted: number | null
  countVariance: number | null
  countNote: string | null
  status: string
  releasedOn: string | null
  balanceReleased: number | null
}

/** The fund's cash on hand per books on a date (TOR 17.2). */
export interface PettyCashBalance {
  fundCode: string
  asOf: string
  imprest: number
  unreplenished: number
  balance: number
  advancesOut: number
  awaitingReplenishment: number
  inReplenishment: number
  vouchersOut: number
  overdueAdvances: number
  replenishAt: number | null
  replenishmentDue: boolean
  lastReplenishment: PettyCashReplenishment | null
  established: string | null
}

export interface PettyCashPreviewVoucher {
  pcvNo: string
  pcvDate: string
  kind: string
  payee: string
  amount: number
}

export interface PettyCashReplenishmentPreview {
  fundCode: string
  asOf: string
  imprest: number
  balanceBefore: number
  vouchers: PettyCashPreviewVoucher[]
  byAccount: Record<string, number>
  amount: number
  advancesNotLiquidated: PettyCashPreviewVoucher[]
  advancesOut: number
  balanceAfter: number
  countTolerance: number
  replenishmentDue: boolean
}

export interface PettyCashMatch {
  id: string
  pcvNo: string
  fundCode: string
  fundName: string
  kind: string
  pcvDate: string
  payee: string
  purpose: string
  accountCode: string
  amount: number
  status: string
  receipts: PettyCashReceipt[]
  receiptsTotal: number
  expenseTotal: number | null
  refundAmount: number | null
  additionalAmount: number | null
  liquidatedOn: string | null
  match: string
  mismatch: string | null
  replenishmentDvNo: string | null
  replenishedAmount: number | null
  replenishedOn: string | null
  documents: number
  daysOpen: number
}

export interface PettyCashMatchingReport {
  fundCode: string
  fundName: string
  from: string
  to: string
  vouchers: PettyCashMatch[]
  paidOut: number
  receipts: number
  refunds: number
  additional: number
  openAdvances: number
  overdueAdvances: number
  mismatches: number
  liquidateWithinDays: number | null
}

// --- revenue allocation (TOR 19, 20) ---

export interface GameShare {
  fund: string
  category: string
  rate: number
}

export interface Game {
  id: string
  code: string
  name: string
  productLine: string | null
  active: boolean
  rounding: string | null
  deductionsBorneBy: string | null
  shares: GameShare[]
  /** the authority for the game's ratios */
  basis?: string | null
  /** the ratios in force are the entry for every game without its own (TOR 19.4) */
  defaultRatios?: boolean
}

/** One span of dates a game's ratios were in force (TOR 19.10, 19.13). */
export interface RatioSpan {
  effectiveFrom: string
  effectiveTo: string | null
  defaultRatios: boolean
  rounding: string
  deductionsBorneBy: string
  shares: GameShare[]
  basis: string | null
  proposedBy: string
  approvedBy: string | null
  approvedAt: string | null
  reason: string | null
  versionId: string
}

export interface RatioHistory {
  gameCode: string
  gameName: string
  spans: RatioSpan[]
}

/** Further distribution of each fund (TOR 19.9). */
export interface FundDistributionReport {
  from: string
  to: string
  level: string
  period: string
  rows: { period: string | null; areaCode: string | null; regionCode: string | null; branchCode: string | null; fundCode: string; partCode: string | null; partName: string | null; rate: number | null; amount: number; basis: string | null }[]
  funds: { fundCode: string; allocated: number; distributed: number; notDistributed: number }[]
  balanced: boolean
}

export interface ForfeitureBooking {
  asOf: string
  prizes: number
  amount: number
  fromFund: string
  toFund: string
  journalId: string
}

/** The agents' master file by area, region and branch (TOR 19.6). */
export interface AgentMasterfileSummary {
  level: string
  groups: { areaCode: string | null; areaName: string | null; regionCode: string | null; regionName: string | null; branchCode: string | null; branchName: string | null; agents: number; active: number; inactive: number; bondAmount: number; bondsExpired: number; agreementsExpired: number }[]
  agents: number
  active: number
  bondAmount: number
  bondsExpired: number
  agreementsExpired: number
}

export interface AllocationRow {
  areaCode: string | null
  regionCode: string | null
  branchCode: string | null
  gameCode: string
  salesType: string
  fundCode: string
  category: string
  gross: number
  deductions: number
  net: number
  /** the day (yyyy-mm-dd) or month (yyyy-mm) when broken down by period */
  period?: string | null
}

export interface AllocationReport {
  /** The offices covered when run by a reporting dimension (empty for all). */
  coverage?: string
  from: string
  to: string
  level: string
  period?: string
  rows: AllocationRow[]
  grossByFund: Record<string, number>
  reconciliation: { sourceGross: number; allocatedGross: number; sourceNet: number; allocatedNet: number; lines: number; linesNotPosted: number; balanced: boolean }
}

export interface AdvanceSale {
  businessDate: string
  drawDate: string
  areaCode: string | null
  regionCode: string | null
  branchCode: string
  gameCode: string
  agencyCode: string
  gross: number
  status: string
  recognizedOn: string | null
}

// --- accounts receivable (TOR 25) ---

export interface Agent {
  id: string
  agencyCode: string
  agencyName: string
  branchCode: string
  branchName: string
  regionCode: string | null
  regionName: string | null
  areaCode: string | null
  areaName: string | null
  agentType: string
  bondType: string | null
  bondAmount: number | null
  bondExpiry: string | null
  insuranceClaimsAmount: number | null
  agreementExpiry: string | null
  address: string | null
  email: string | null
  contactNo: string | null
  status: string
  bondExpired: boolean
  agreementExpired: boolean
}

export interface ArBalanceRow {
  agencyCode: string
  agencyName: string
  areaCode: string | null
  regionCode: string | null
  branchCode: string
  gameCode: string
  fundCode: string
  category: string
  open: number
}

export interface ArTotal {
  key: string
  open: number
}

export interface ArBalance {
  asOf: string
  rows: ArBalanceRow[]
  byGame: ArTotal[]
  byArea: ArTotal[]
  byFund: ArTotal[]
  total: number
}

export interface ArAging {
  asOf: string
  bucketLabels: string[]
  rows: { agencyCode: string; agencyName: string; branchCode: string; buckets: number[]; total: number }[]
  totals: number[]
}

export interface AgentLedger {
  agencyCode: string
  agencyName: string
  from: string
  to: string
  opening: number
  entries: { date: string; kind: string; reference: string; description: string; debit: number; credit: number; balance: number }[]
  closing: number
  agentCredit: number
}

export interface Remittance {
  id: string
  bankAccountCode: string
  bankName: string
  bankRef: string
  remittanceDate: string
  agencyCode: string
  agencyName: string | null
  reportedBranchCode: string | null
  paymentMode: string
  amount: number
  salesDateTo: string | null
  status: string
  outcome: string | null
  amountDue: number | null
  appliedAmount: number | null
  excessAmount: number | null
  shortage: number | null
  exceptionNote: string | null
  journalId: string | null
  applications: { fundCode: string; category: string; businessDate: string; gameCode: string; amount: number }[]
  /** Increment 182: what the excess left over became, CREDIT or REFUND. */
  excessKind: string | null
  /** The approved rule a short or excess remittance was distributed by (TOR 25.1.6). */
  rule: AllocationRule | null
}

/** An approved version of ar.remittance-allocation, the rule for short and excess remittances (TOR 25.1.6, Increment 182). */
export interface AllocationRule {
  versionId: string
  effectiveFrom: string
  name: string | null
  basis: string | null
  shortMethod: string
  fundPriority: string[]
  excess: string
  excessFund: string
  inactiveExcess: string | null
}

export interface MonitoringRow {
  bankName: string
  bankAccountCode: string
  agencyCode: string
  agencyName: string | null
  amountDue: number | null
  remitted: number
  shortageOverage: number | null
  status: string
}

export interface FundPosition {
  fundCode: string
  allocated: number
  transferred: number
  pending: number
  available: number
}

export interface AllocatedTransfer {
  id: string
  collectingAccount: string
  fundAccount: string
  fundCode: string
  amount: number
  transferDate: string
  reference: string | null
  status: string
  journalId: string | null
  requestedAt: string
}

export interface ArWriteOff {
  id: string
  agencyCode: string
  agencyName: string
  amount: number
  threshold: number
  reason: string
  status: string
  journalId: string | null
  requestedAt: string
}

// --- penalties, letters, collections, employee receivables, forfeitures (TOR 25.1.11, 25.1.17-19, 25.3, 25.4, 19.11) ---

export interface PenaltyRule {
  code: string
  name: string
  kind: string
  graceDays: number | null
  method: string | null
  amount: number | null
  rate: number | null
  fund: string
  category: string
}

export interface PenaltyRow {
  agencyCode: string
  agencyName: string
  salesDate: string
  gameCode: string
  fundCode: string
  category: string
  open: number
  ruleCode: string
  charge: number
}

export interface PenaltyAssessment {
  asOf: string
  rows: PenaltyRow[]
  total: number
  journalId: string | null
}

export interface FeeCharge {
  id: string
  agencyCode: string
  agencyName: string
  ruleCode: string
  fundCode: string
  category: string
  amount: number
  chargeDate: string
  reason: string
  status: string
  journalId: string | null
  requestedAt: string
}

export interface LetterTemplate {
  code: string
  name: string
  kind: string
  debtorType: string
  minDays: number | null
  subject: string
  body: string
}

export interface ArLetter {
  id: string
  letterNo: string | null
  debtorType: string
  debtorCode: string
  debtorName: string
  templateCode: string
  amountDue: number
  oldestDate: string
  daysOverdue: number
  subject: string
  body: string
  status: string
  releasedAt: string | null
}

export interface LetterBatch {
  id: string
  kind: string
  debtorType: string
  asOf: string
  criteria: string | null
  status: string
  createdAt: string
  letters: number
  discarded: number
  amountDue: number
  items: ArLetter[]
}

export interface CollectionAction {
  id: string
  actionType: string
  actionDate: string
  notes: string
  amount: number | null
  reference: string | null
  attachmentId: string | null
  attachmentName: string | null
}

export interface CollectionCase {
  id: string
  debtorType: string
  debtorCode: string
  debtorName: string
  balance: number
  status: string
  openedAt: string
  closedAt: string | null
  closeReason: string | null
  actions: CollectionAction[]
  letters: ArLetter[]
}

export interface EmployeeDebtor {
  id: string
  employeeNo: string
  name: string
  orgUnitCode: string
  position: string | null
  /** PLANTILLA, CONTRACT_OF_SERVICE or JOB_ORDER */
  employmentType: string
  email: string | null
  payeeCode: string | null
  status: string
  unliquidated: number
  userId: string | null
  userName: string | null
}

export interface CashAdvance {
  /** The disbursement voucher that granted the advance: its number, approval and posting. */
  dvNo?: string | null
  approvedAt?: string | null
  journalNo?: string | null
  postedAt?: string | null
  id: string
  caNo: string
  employeeNo: string
  employeeName: string
  fundCode: string
  orgUnitCode: string
  purpose: string
  amount: number
  caDate: string
  liquidationDue: string
  status: string
  liquidated: number
  refunded: number
  unliquidated: number
  daysOverdue: number
  dvId: string
  liquidationPending: boolean
}

export interface AdvanceSchedule {
  asOf: string
  rows: { employeeNo: string; employeeName: string; orgUnitCode: string; caNo: string; caDate: string; liquidationDue: string; amount: number; liquidated: number; refunded: number; unliquidated: number; daysOverdue: number }[]
  totalUnliquidated: number
  totalOverdue: number
}

export interface EmployeeLedger {
  employeeNo: string
  name: string
  entries: { date: string; kind: string; reference: string; description: string; debit: number; credit: number; balance: number }[]
  balance: number
}

export interface ForfeitureReport {
  asOf: string
  forfeited: { prizeRef: string; gameCode: string; drawDate: string; tier: string | null; amount: number; forfeitedOn: string; branchCode: string | null; bookedOn: string | null }[]
  forfeitedByGame: Record<string, number>
  totalForfeited: number
  stillClaimable: number
  stillClaimableCount: number
  notYetBooked: number
}

// --- procurement (TOR 24) ---

export interface PrLineView {
  id: string
  lineNo: number
  orgUnitCode: string
  orgUnitId: string
  accountCode: string
  itemCode: string | null
  description: string
  unit: string
  quantity: number
  unitCost: number
  amount: number
  orderedQty: number
  cancelledQty: number
  remaining: number
  preCommitted: number
  awardedSupplierId: number | null
  awardedPrice: number | null
}

export interface ProcFile {
  id: string
  fileName: string
  uploadedAt: string
}

export interface PurchaseRequest {
  id: string
  prNo: string | null
  fundCode: string
  orgUnitCode: string
  orgUnitId: string
  category: string | null
  purpose: string
  requiredBy: string | null
  prDate: string
  status: string
  total: number
  mine: boolean
  decisionReason: string | null
  submittedAt: string | null
  decidedAt: string | null
  lines: PrLineView[]
  purchaseOrders: string[]
  attachments: ProcFile[]
}

export interface PrBudgetCheck {
  lineNo: number
  orgUnitCode: string
  accountCode: string
  amount: number
  available: number | null
  controlMode: string | null
  exceeds: boolean
  problem: string | null
}

export interface CanvassQuote {
  supplierId: string
  supplierCode: string
  supplierName: string
  unitPrice: number
  amount: number
  deliveryDays: number | null
  remarks: string | null
  rank: number
  lowest: boolean
  awarded: boolean
}

export interface CanvassSummary {
  prId: string
  prNo: string
  status: string
  lines: { lineId: string; lineNo: number; description: string; unit: string; quantity: number; remaining: number; estimate: number; quotes: CanvassQuote[]; awardedSupplierCode: string | null; awardedPrice: number | null; awardReason: string | null }[]
  totalBySupplier: Record<string, number>
}

export interface PurchaseOrder {
  id: string
  poNo: string | null
  supplierCode: string
  supplierName: string
  fundCode: string
  orgUnitCode: string
  poDate: string
  expectedDelivery: string
  deliveryPlace: string | null
  paymentTerms: string | null
  status: string
  totalAmount: number
  mine: boolean
  late: boolean
  daysLate: number
  decisionReason: string | null
  cancelReason: string | null
  lines: { lineNo: number; prLineId: string; prNo: string; prLineNo: number; description: string; unit: string; quantity: number; unitPrice: number; amount: number; deliveredQty: number }[]
  attachments: ProcFile[]
}

export interface PoBudgetCheck {
  lineNo: number
  accountCode: string
  amount: number
  released: number
  additional: number
  available: number | null
  controlMode: string | null
  exceeds: boolean
  problem: string | null
}

// --- inventory (TOR 23, 22.4) ---

export interface InvCategory {
  id: string
  code: string
  name: string
  costingMethod: string
  pendingMethod: string | null
  pendingReason: string | null
}

export interface InvItem {
  id: string
  itemCode: string
  name: string
  description: string | null
  categoryCode: string
  costingMethod: string
  unit: string
  reorderPoint: number | null
  criticalLevel: number | null
  active: boolean
  onHand: number
  value: number
  stockLevel: string
  stocked: boolean
  standardCode: string | null
}

/** A standard item code from the item master (TOR 22.3.2). */
export interface CatalogItem {
  code: string
  name: string
  unit: string
  active: boolean
  stocked: boolean
  standardCode: string | null
}

export interface InvWarehouse {
  id: string
  code: string
  name: string
  orgUnitCode: string
  parentCode: string | null
  active: boolean
}

export interface ReceivablePo {
  id: string
  poNo: string
  supplierCode: string
  supplierName: string
  fundCode: string
  expectedDelivery: string
  status: string
  lines: { lineId: number; lineNo: number; prNo: string; itemCode: string | null; stockItem: boolean; description: string; unit: string; ordered: number; delivered: number; awaitingAcceptance: number; receivable: number; unitPrice: number }[]
}

export interface Iar {
  id: string
  iarNo: string | null
  poNo: string
  supplierCode: string
  supplierName: string
  fundCode: string
  warehouseCode: string
  deliveryDate: string
  drNo: string
  siNo: string | null
  inspectionRemarks: string | null
  status: string
  acceptedAmount: number
  mine: boolean
  decisionReason: string | null
  createdAt: string
  journalId: string | null
  lines: { lineNo: number; itemCode: string | null; description: string; unit: string; qtyDelivered: number; qtyAccepted: number; unitCost: number; amount: number; batchNo: string | null; expiryDate: string | null }[]
}

export interface Ris {
  approvedAt?: string | null
  journalNo?: string | null
  postedAt?: string | null
  id: string
  risNo: string | null
  orgUnitCode: string
  warehouseCode: string
  fundCode: string
  purpose: string
  risDate: string
  status: string
  mine: boolean
  decisionReason: string | null
  issuedAt: string | null
  journalId: string | null
  lines: { lineNo: number; itemCode: string; itemName: string; unit: string; requested: number; onHand: number; issued: number; unitCost: number | null; totalCost: number | null }[]
}

export interface StockCard {
  itemCode: string
  itemName: string
  unit: string
  categoryCode: string
  costingMethod: string
  asOf: string
  lines: { date: string; warehouseCode: string; fundCode: string; type: string; docNo: string; office: string | null; prNo: string | null; poNo: string | null; supplier: string | null; siNo: string | null; drNo: string | null; batchNo: string | null; expiryDate: string | null; qtyIn: number | null; costIn: number | null; qtyOut: number | null; costOut: number | null; unitCost: number; balanceQty: number; balanceCost: number }[]
}

export interface InvSummary {
  coverage?: string
  asOf: string
  rows: { itemCode: string; itemName: string; categoryCode: string; unit: string; warehouseCode: string; fundCode: string; quantity: number; averageCost: number; totalCost: number; lastSupplier: string | null; lastSiNo: string | null; lastDrNo: string | null }[]
  totalCost: number
}

export interface Rsmi {
  /** The offices covered when run by a reporting dimension (empty for all). */
  coverage?: string
  from: string
  to: string
  rows: { date: string; risNo: string; office: string | null; itemCode: string; itemName: string; unit: string; quantity: number; unitCost: number; amount: number; fundCode: string; warehouseCode: string }[]
  totalByItem: Record<string, number>
  total: number
}

export interface StockDoc {
  id: string
  type: 'TRANSFER' | 'ADJUSTMENT' | 'RETURN'
  docNo: string | null
  fundCode: string
  warehouseCode: string
  toWarehouseCode: string | null
  date: string
  reason: string
  status: string
  mine: boolean
  iarNo: string | null
  poNo: string | null
  supplierName: string | null
  countNo: string | null
  decisionReason: string | null
  journalId: string | null
  createdAt: string
  lines: { lineNo: number; itemCode: string | null; description: string; unit: string | null; quantity: number; unitCost: number | null; amount: number | null; costOut: number | null; onHand: number | null }[]
}

export interface Returnable {
  iarId: string
  iarNo: string
  poNo: string
  drNo: string
  supplierName: string
  warehouseCode: string
  fundCode: string
  lines: { iarLineNo: number; itemCode: string | null; description: string; unit: string; accepted: number; returned: number; returnable: number; unitCost: number }[]
}

export interface PhysicalCount {
  id: string
  countNo: string | null
  warehouseCode: string
  fundCode: string
  countDate: string
  openedAt: string
  status: string
  mine: boolean
  remarks: string | null
  decisionReason: string | null
  adjustmentId: string | null
  adjustmentNo: string | null
  uncounted: number
  shortageValue: number
  overageValue: number
  lines: { itemCode: string; itemName: string; unit: string; systemQty: number; systemCost: number; countedQty: number | null; variance: number | null; unitCost: number | null; varianceValue: number | null; remarks: string | null }[]
}

export interface AssetClass {
  id: string
  code: string
  name: string
  kind: 'PPE' | 'SEMI_EXPENDABLE' | 'INTANGIBLE' | 'INVESTMENT_PROP'
  usefulLifeMonths: number | null
  residualPercent: number | null
  status: string
  decisionReason: string | null
  /** COST or REVALUATION (PAS 16 ¶29) */
  measurement?: string
}

export interface Asset {
  id: string
  propertyNo: string | null
  classCode: string
  kind: 'PPE' | 'SEMI_EXPENDABLE' | 'INTANGIBLE' | 'INVESTMENT_PROP'
  description: string
  model: string | null
  serialNo: string | null
  unit: string
  acquisitionCost: number
  acquisitionDate: string
  residualValue: number
  usefulLifeMonths: number | null
  depreciationStart: string | null
  accumulatedDepreciation: number
  accumulatedImpairment: number
  depreciatedThrough: string | null
  bookValue: number
  fundCode: string
  orgUnitCode: string | null
  location: string | null
  supplierName: string | null
  poNo: string | null
  iarNo: string | null
  drNo: string | null
  invoiceNo: string | null
  warrantyUntil: string | null
  insurancePolicyNo: string | null
  insuranceCompany: string | null
  insuranceAmount: number | null
  insuranceFrom: string | null
  insuranceTo: string | null
  source: string
  status: string
  custodianNo: string | null
  custodianName: string | null
  expensed: boolean
  itemCode: string | null
}

export interface AssetMasterList { coverage?: string; rows: Asset[]; cost: number; accumulated: number; bookValue: number }

export interface PropertyCard {
  asset: Asset
  lines: { date: string; event: string; docType: string | null; docNo: string | null; custodian: string | null; orgUnitCode: string | null; amount: number | null; accumulated: number | null; status: string | null; remarks: string | null; recordedAt?: string | null }[]
}

export interface Registrable {
  iarLineId: number
  iarNo: string
  poNo: string
  drNo: string
  supplierName: string | null
  deliveryDate: string
  description: string
  unit: string
  quantity: number
  registered: number
  unitCost: number
  amount: number
  fundCode: string
  accountCode: string | null
}

export interface PropertyEmployee { id: string; employeeNo: string; name: string; orgUnitCode: string | null; employmentType: string }

/** Property taken out of the premises on a gate pass. */
export interface GatePass {
  id: string
  passNo: string
  assetId: string
  propertyNo: string
  description: string
  custodian: string | null
  releasedOn: string
  carriedBy: string
  purpose: string
  expectedBack: string | null
  returnedOn: string | null
  remarks: string | null
  status: 'RELEASED' | 'RETURNED'
  overdue: boolean
}

/** A Certificate of Non-Availability of Stock received from PS-DBM. */
export interface Cnas {
  id: string
  cnasNo: string
  issuedOn: string
  aprNo: string
  aprDate: string
  prId: string
  prNo: string | null
  endUser: string | null
  certifiedBy: string | null
  remarks: string | null
  lines: { lineNo: number; prLineId: string; itemCode: string | null; description: string; unit: string; quantity: number; remarks: string }[]
}

export interface Accountability {
  id: string
  type: 'PAR' | 'ICS'
  docNo: string | null
  employeeNo: string
  employeeName: string
  position: string | null
  orgUnitCode: string | null
  fundCode: string
  issueDate: string
  status: string
  remarks: string | null
  receivedByName: string | null
  receivedAt: string | null
  voidReason: string | null
  journalId: string | null
  totalCost: number
  /** LOW or HIGH: low- or high-valued semi-expendables (COA Circular 2022-004 §4.8), when PCSO set the limit. */
  valueClass?: string | null
  reissueJustification?: string | null
  lines: { assetId: string; propertyNo: string; description: string; serialNo: string | null; unit: string; cost: number; releasedOn: string | null; releasedByDoc: string | null }[]
}

export interface PropertyTransfer {
  id: string
  type: 'TRANSFER' | 'RETURN'
  docNo: string | null
  fromEmployee: string | null
  toEmployee: string | null
  toOrgUnitCode: string | null
  date: string
  reason: string
  status: string
  mine: boolean
  decisionReason: string | null
  newAccountabilityNo: string | null
  journalId: string | null
  lines: { assetId: string; propertyNo: string; description: string; cost: number; condition: string | null }[]
}

export interface DepreciationRun {
  id: string
  period: string
  periodEnd: string
  status: string
  totalAmount: number
  mine: boolean
  decisionReason: string | null
  journalId: string | null
  lines: { propertyNo: string; description: string; classCode: string; orgUnitCode: string | null; months: number; amount: number; accumulatedAfter: number }[]
}

export interface Lapsing {
  /** The offices covered when run by a reporting dimension (empty for all). */
  coverage?: string
  rows: { propertyNo: string; description: string; classCode: string; orgUnitCode: string | null; location: string | null; custodian: string | null; supplier: string | null; acquisitionDate: string; cost: number; residualValue: number; usefulLifeMonths: number | null; monthly: number | null; accumulated: number; accumulatedImpairment: number; depreciatedThrough: string | null; bookValue: number; remainingMonths: number | null; status: string }[]
  cost: number
  accumulated: number
  bookValue: number
}

export interface DisposalMode { code: string; name: string; proceeds: boolean }

export interface PropertyDisposal {
  id: string
  docNo: string | null
  mode: string
  modeName: string
  fundCode: string
  date: string
  reason: string
  status: string
  mine: boolean
  decisionReason: string | null
  journalId: string | null
  proceeds: number
  lines: { propertyNo: string; description: string; status: string; proceeds: number; cost: number | null; accumulated: number | null; bookValue: number; gainLoss: number | null }[]
}

export interface EmployeeAccountability {
  employeeNo: string
  name: string
  position: string | null
  asOf: string
  held: { propertyNo: string; description: string; kind: string; docType: string; docNo: string; issued: string; released: string | null; releasedBy: string | null; cost: number; status: string }[]
  history: EmployeeAccountability['held']
  heldCost: number
}

export interface BillingCustomer { id: string; customerNo: string; name: string; tin: string | null; address: string | null; email: string | null; phone: string | null; customerType: string; status: string; collectionInstructions?: string | null }

export interface BillingTemplate {
  id: string
  kind: 'BILL' | 'E_INVOICE' | 'E_RECEIPT'
  name: string
  layout: { title: string; headerLines: string[] | null; footerLines: string[] | null; showFields: string[] | null }
  logoId: string | null
  status: string
  mine: boolean
  decisionReason: string | null
  versionNo: number
  effectiveFrom: string | null
  changeNote: string | null
  restoredFromVersion: number | null
  requestedBy: string | null
  requestedAt: string
  decidedBy: string | null
  decidedAt: string | null
  retiredBy: string | null
  retiredAt: string | null
  retireReason: string | null
}

export interface BillLine { lineNo: number; kind: string; component: string; revenueCode: string; description: string; quantity: number; unitPrice: number; discount: number; taxCode: string | null; taxRate: number | null; netAmount: number; taxAmount: number; total: number; paid: number }

export interface BillingStatement {
  /** Increment 94 (TOR 16.1, 16.4, 16.5); optional until the billing builder settles the shape. */
  revisionNo?: number | null
  chargeAdjustmentStatus?: string | null
  collectionInstructions?: string | null
  collectionInstructionsSource?: string | null
  contentTemplateName?: string | null
  /** Null for a bill in pesos (TOR 1.14). */
  foreign?: ForeignView | null
  finalizedAt?: string | null
  journalNo?: string | null
  postedAt?: string | null
  id: string
  billNo: string | null
  customerId: string | null
  customerNo: string | null
  customerName: string | null
  customerTin: string | null
  customerAddress: string | null
  fundCode: string
  orgUnitCode: string | null
  billDate: string
  dueDate: string
  particulars: string
  sourceModule: string | null
  sourceRef: string | null
  netTotal: number
  discountTotal: number
  taxTotal: number
  total: number
  paid: number
  balance: number
  status: string
  mine: boolean
  sentTo: string | null
  sentAt: string | null
  cancelReason: string | null
  journalId: string | null
  templateId: string | null
  lines: BillLine[]
  narrative: string | null
  replacesBillNo: string | null
  penaltyOfBillNo: string | null
}

export interface BillApplication { billNo: string | null; lineNo: number; description: string; component: string | null; amount: number }

export interface BillPayment {
  /** For a payment received in a foreign currency: the amount in it, the rate and the realized gain (+) or loss (-). */
  currency?: string | null
  foreignAmount?: number | null
  fxRate?: number | null
  realizedFx?: number | null
  id: string
  customerNo: string
  customerName: string
  date: string
  method: string
  referenceNo: string | null
  amount: number
  unapplied: number
  priority: string
  status: string
  journalId: string | null
  documentId: string | null
  documentKind: string | null
  documentNo: string | null
  documentStatus: string | null
  applications: BillApplication[]
}

export interface EDocument {
  /** The foreign amount and rate of a payment in another currency; amounts are in pesos (BIR). */
  foreignNote?: string | null
  id: string
  kind: 'E_INVOICE' | 'E_RECEIPT'
  docNo: string
  issueDate: string
  customerNo: string
  customerName: string
  customerTin: string | null
  customerAddress: string | null
  total: number
  taxTotal: number
  status: string
  voidReason: string | null
  method: string
  referenceNo: string | null
  templateId: string | null
  billNos: string[]
  lines: BillApplication[]
}

export interface BillingOptions { revenueCodes: string[]; taxes: { code: string; name: string; rate: number; inclusive: boolean }[] }

export interface BillingAging { asOf: string; rows: { billNo: string; customerNo: string; customerName: string; billDate: string; dueDate: string; daysPastDue: number; bucket: string; balance: number; fundCode: string }[]; totals: Record<string, number> }

export interface EisSubmission { id: string; docType: string; docNo: string; event: string; status: string; attempts: number; nextAttemptAt: string | null; lastError: string | null; ackRef: string | null; createdAt: string; updatedAt: string; payload: string; birJson: string | null; eisUniqueIds: string | null; submitId: string | null }

/** A document made available to its buyer (RMC 98-2026): its private link and the e-mail that carried it. */
export interface EDelivery { id: string; docType: string; docId: string; docNo: string; recipientName: string; email: string | null; status: string; simulated: boolean; lastError: string | null; sentAt: string | null; viewCount: number; lastViewedAt: string | null; cancelled: boolean; url: string; createdAt: string }

export interface BillingLedger { customer: BillingCustomer; bills: BillingStatement[]; payments: BillPayment[]; documents: EDocument[]; balance: number; advances: number }

export interface OutboxMessage { id: string; channel: string; messageType: string; sourceModule: string; sourceRef: string; idempotencyKey: string; status: string; attempts: number; nextAttemptAt: string | null; lastError: string | null; createdAt: string; deliveredAt: string | null; updatedAt: string }

export interface OutboxAttempt { attemptNo: number; startedAt: string; finishedAt: string; outcome: string; httpStatus: number | null; detail: string | null }

export interface OutboxDetail { message: OutboxMessage; payload: string; payloadSha256: string; attempts: OutboxAttempt[] }

export interface IntegrationChannel { name: string; host: string | null; configured: boolean; problem: string | null; circuitOpen: boolean; openUntil: string | null; consecutiveFailures: number }

export interface TagLabel { assetId: string; tagCode: string; version: number; propertyNo: string; description: string; qr: string[]; qrText: string; fields: Record<string, string> }

export interface TagHistoryEntry { tagCode: string; version: number; status: string; reason: string | null; createdAt: string; supersededAt: string | null }

export interface ScanResult { scanned: string; current: boolean; currentTag: string | null; asset: Asset }

export interface CountRow { assetId: string | null; propertyNo: string | null; description: string; unit: string | null; unitValue: number | null; perCard: number; perCount: number; shortage: number; shortageValue: number; result: string; custodian: string | null; scannedCode: string | null; condition: string | null; location: string | null; remarks: string | null }

export interface PropertyCount { id: string; docNo: string; kind: string; report: string; fundCode: string; orgUnitCode: string | null; countDate: string; committee: string | null; status: string; mine: boolean; decisionReason: string | null; expected: number; found: number; missing: number; missingValue: number; foundElsewhere: number; unknownTags: number; rows: CountRow[] }

export interface Impairment { id: string; assetId: string; propertyNo: string; description: string; classCode: string; date: string; carryingAmount: number; recoverableAmount: number; loss: number; basis: string; status: string; mine: boolean; decisionReason: string | null; journalId: string | null }

export interface Repair { id: string; assetId: string; propertyNo: string; description: string; sentDate: string; repairer: string; supplierName: string | null; problem: string; reference: string | null; estimatedCost: number | null; actualCost: number | null; returnedDate: string | null; outcome: string | null; remarks: string | null; status: string; days: number }

export interface RepairReport { from: string; to: string; rows: Repair[]; actualCost: number; open: number }

export interface InactiveRow { asset: Asset; lastMovement: string }

export interface GeneralJournalReport {
  from: string; to: string; fundCode: string | null; totalDebit: number; totalCredit: number; truncated: boolean; coverage?: string
  entries: { journalId: string; journalNo: string; postingDate: string; documentDate: string; journalType: string; sourceModule: string; sourceRef: string | null; description: string; status: string; totalDebit: number; totalCredit: number
    lines: { lineNo: number; accountCode: string; accountName: string | null; fundCode: string; orgUnitCode: string | null; description: string | null; debit: number; credit: number; subledgerType: string | null; subledgerRef: string | null; orgUnitName?: string | null }[] }[]
}

export interface SubledgerSummary { subledgerType: string; accountCode: string | null; from: string; to: string; fundCode: string | null; rows: { subledgerRef: string; opening: number; debit: number; credit: number; closing: number }[]; opening: number; debit: number; credit: number; closing: number; coverage?: string; accountName?: string | null }

export interface SubledgerDetail { subledgerType: string; subledgerRef: string; opening: number; closing: number; truncated: boolean; lines: { journalId: string; journalNo: string; postingDate: string; accountCode: string; description: string; fundCode: string; debit: number; credit: number; balance: number; accountName?: string | null; orgUnitCode?: string | null; orgUnitName?: string | null; documentDate?: string | null }[]; coverage?: string }

export interface PostClosingTrialBalance { yearNo: number; asOf: string; fundCode: string | null; rows: { accountCode: string; accountName: string | null; accountType: string; debit: number; credit: number }[]; totalDebit: number; totalCredit: number; balanced: boolean; nominalAccountsClosed: boolean; coverage?: string }

export interface AccountTrend { yearNo: number; fundCode: string | null; accountCode: string | null; periods: string[]; rows: { accountCode: string; accountName: string | null; accountType: string; opening: number; activity: number[]; closing: number[] }[]; coverage?: string }

export interface CheckDisbursementRecord { coverage?: string; bankAccountCode: string; bankName: string; fundCode: string; from: string; to: string; total: number; cancelled: number; rows: { checkId: string; checkDate: string; checkNo: string; dvNo: string; payee: string; particulars: string; amount: number; status: string; runningTotal: number; signatories?: string | null }[] }

export interface ChecksDisbursed { coverage?: string; from: string; to: string; fundCode: string | null; gross: number; tax: number; net: number; rows: { checkId: string; releasedOn: string; bankAccountCode: string; checkNo: string; checkDate: string; dvNo: string; dvDate: string; payee: string; particulars: string; fundCode: string; gross: number; tax: number; net: number; releasedTo: string }[] }

export interface PendingCheck { checkId: string; bankAccountCode: string; checkNo: string; checkDate: string; dvNo: string; payee: string; amount: number; waitingFor: string; daysSincePrepared: number; preparedBy: string }

export interface PreparationTimes { from: string; to: string; rows: { preparedBy: string; checks: number; amount: number; avgHoursApprovalToPreparation: number | null; avgHoursPreparationToAvailable: number | null; avgHoursAvailableToRelease: number | null; notYetReleased: number }[] }

export interface StaleCheckRow { checkId: string; bankAccountCode: string; checkNo: string; checkDate: string; payee: string; amount: number; status: string; daysOutstanding: number }

export interface StaleMonitor { coverage?: string; asOf: string; staleAfterDays: number | null; due: StaleCheckRow[]; tagged: StaleCheckRow[] }

export interface ChecksByFund { fundCode: string; prepared: number; preparedAmount: number; released: number; releasedAmount: number; cancelled: number; cancelledAmount: number; stale: number; staleAmount: number; outstanding: number; outstandingAmount: number }

export interface FundRequirement { fundCode: string; required: number; bankBalance: number; shortfall: number; vouchers: { dvId: string; dvNo: string; dvDate: string; payee: string; particulars: string; net: number; daysWaiting: number; checkPrepared: boolean }[] }

export interface AccomplishmentReport { from: string; to: string; fundCode: string | null; sections: { area: string; lines: { item: string; count: number; amount: number | null }[] }[] }

export interface CashForecast { asOf: string; granularity: string; periods: number; funds: { fundCode: string; bankBalance: number; receiptsBeyond: number; paymentsBeyond: number; firstShortfall: string | null
  periods: { from: string; to: string; opening: number; receipts: number; payments: number; closing: number }[]
  items: { expected: string; overdue: boolean; direction: 'IN' | 'OUT'; source: string; reference: string; counterparty: string; amount: number }[] }[] }

export interface Bir2307Payee { supplierId: string; code: string; name: string; tin: string | null; incomePayments: number; taxWithheld: number }

export interface Bir2307Row { description: string; atc: string | null; month1: number; month2: number; month3: number; total: number; taxWithheld: number }

export interface Bir2307Certificate { year: number; quarter: number; periodFrom: string; periodTo: string
  payee: { tin: string | null; name: string; registeredAddress: string | null; zip: string | null; foreignAddress: string | null }
  payor: { tin: string | null; name: string; registeredAddress: string | null; zip: string | null; foreignAddress: string | null }
  expanded: Bir2307Row[]; expandedTotal: Bir2307Row; business: Bir2307Row[]; businessTotal: Bir2307Row; signatoryName: string | null; signatoryTin: string | null; signatoryTitle: string | null; notes: string[] }

export interface CashDisbursementRecord { coverage?: string; from: string; to: string; fundCode: string | null; total: number; rows: { id: string; date: string; reference: string; source: 'PETTY_CASH' | 'VOUCHER'; book: string; fundCode: string; payee: string; purpose: string; accountCode: string; amount: number; status: string; runningTotal: number; officeCode?: string; dvId?: string | null }[] }

export interface CashDisbursed { coverage?: string; from: string; to: string; fundCode: string | null; total: number; rows: { source: 'PETTY_CASH' | 'VOUCHER'; book: string; fundCode: string; accountCode: string; vouchers: number; amount: number }[] }

export interface OpsErrorRow { id: string; occurredAt: string; severity: string; code: string; type: string | null; message: string; source: string; resource: string | null; correlationId: string | null; userId: number | null; userName: string | null; clientIp: string | null; actionTaken: string; status: string; handledByName: string | null; handledAt: string | null; resolution: string | null }

export interface OpsErrorDetail { error: OpsErrorRow; stackTrace: string | null; environment: string; sessionRef: string | null }

export interface OpsTransactionRow { id: number; transactionId: string; startedAt: string; userId: number | null; userName: string | null; clientIp: string | null; method: string; path: string; operation: string | null; affectedData: string | null; httpStatus: number; status: string; errorCode: string | null; durationMs: number; requestBytes: number; responseBytes: number }

export interface OpsCounts { openErrors: number; criticalOpen: number; transactionsToday: number; failedToday: number; rejectedToday: number }

export interface SecurityEvent { seq: number; occurredAt: string; actorUserId: number | null; actorName: string | null; clientIp: string | null; correlationId: string | null; action: string; severity: string; reason: string | null; alert: boolean }

export interface PenaltyRow { iarNo: string; drNo: string; description: string; expected: string; delivered: string; daysLate: number; amount: number; penalty: number }

export interface PenaltyAssessment {
  computation: { ruleSet: boolean; ratePerDay: number | null; graceDays: number; maxRatio: number | null; rows: PenaltyRow[]; uncapped: number; cap: number; computed: number }
  penalty: { id: string; computedAmount: number; finalAmount: number; reason: string | null; status: string; decisionReason: string | null } | null
}

export interface RfpLine { accountCode: string; description: string | null; computation: string | null; amount: number }

export interface RfpBilling { invoiceNo: string; invoiceDate: string; amount: number; description: string | null; receivedDate?: string | null }

export interface PaymentRequest {
  decidedAt?: string | null
  /** The posted journal of the voucher the request became. */
  journalNo?: string | null
  postedAt?: string | null
  id: string; rfpNo: string | null; fundCode: string; orgUnitId: string | null; orgUnitCode: string | null; supplierId: string; supplierCode: string; payeeName: string
  requestDate: string; purpose: string; poId: string | null; poNo: string | null; totalAmount: number; status: string; mine: boolean; requestedByName: string
  decisionReason: string | null; dvId: string | null; dvNo: string | null; dvStatus: string | null; lines: RfpLine[]; billings: RfpBilling[]
  attachments: { id: string; fileName: string; uploadedAt: string }[]
}

export interface ScheduleRow {
  id: string; kind: string; fundCode: string; orgUnitCode: string | null; supplierName: string | null; description: string; reference: string | null
  balanceAccount: string; expenseAccount: string; startMonth: string; months: number; totalAmount: number; recognized: number; toRecognize: number
  settled: number; balance: number; nextPeriod: string | null; status: string
}

export interface ScheduleReport { asOf: string; prepaid: ScheduleRow[]; accrued: ScheduleRow[]; unexpiredPrepaid: number; accruedUnpaid: number }

export interface ScheduleDetail {
  id: string; kind: string; fundCode: string; orgUnitCode: string | null; supplierName: string | null; description: string; reference: string | null
  balanceAccount: string; expenseAccount: string; totalAmount: number; startMonth: string; months: number; status: string; decisionReason: string | null
  recognized: number; settled: number; balance: number; lines: { periodNo: number; period: string; amount: number; journalId: string | null }[]
}

export interface ProposalLine { lineNo: number; kind: string; fundCode: string; orgUnitId: string | null; orgUnitCode: string | null; accountCode: string; phasing: string; annualAmount: number; percents: number[] | null; months: number[]; basis: string | null }

export interface BudgetProposal { id: string; yearNo: number; title: string; basis: string | null; status: string; mine: boolean; preparedByName: string; decisionReason: string | null; expenseTotal: number; revenueTotal: number; lines: ProposalLine[] }

export interface UtilizationRow { fundCode: string | null; orgUnitCode: string | null; accountCode: string | null; accountName: string | null; expenseClass: string | null; annualBudget: number; periodBudget: number; periodObligations: number; periodUtilized: number; periodDisbursed: number; ytdUtilized: number; balance: number; utilizationRate: number | null }

export interface UtilizationReport { yearNo: number; fromMonth: number; toMonth: number; fundCode: string | null; groupBy: string[]; classesConfigured: boolean; rows: UtilizationRow[]; total: UtilizationRow }

export interface RevenueRow { fundCode: string | null; orgUnitCode: string | null; accountCode: string | null; accountName: string | null; annualBudget: number; periodBudget: number; periodActual: number; ytdActual: number; variance: number }

export interface RevenueReport { yearNo: number; fromMonth: number; toMonth: number; rows: RevenueRow[]; total: RevenueRow }

export interface MultiYearReport { yearNo: number; years: number[]; rows: { fundCode: string; accountCode: string; accountName: string; years: { yearNo: number; budget: number | null; utilized: number | null }[] }[] }

export interface AppRow { fundCode: string; orgUnitCode: string; itemCode: string; description: string; mode: string | null; schedule: string | null; plannedQuantity: number | null; plannedCost: number | null; orderedQuantity: number; orderedAmount: number; orders: number; variance: number; usedPercent: number | null; status: string }

export interface AppComparison { yearNo: number; fundCode: string | null; planned: AppRow[]; unplanned: AppRow[]; plannedCost: number; orderedAgainstPlan: number; orderedUnplanned: number }

export interface VarianceRow { accountCode: string; accountName: string | null; accountType: string; current: number; comparison: number; variance: number; percent: number | null; flagged: boolean }
export interface VarianceReport {
  from: string; to: string; compareFrom: string; compareTo: string; basis: string; measure: string; fundCode: string | null; accountCode: string | null
  rows: VarianceRow[]
  totals: { accountType: string; current: number; comparison: number; variance: number; percent: number | null }[]
  flaggedCount: number
  coverage?: string
}

export interface AdHocField { key: string; label: string; kind: 'TEXT' | 'DATE' | 'AMOUNT'; choices: string[]; operators: string[] }
export interface AdHocDataset { code: string; name: string; description: string; periodField: string; fields: AdHocField[]; defaultFields: string[] }
export interface AdHocColumn { field: string | null; aggregate: string | null; bucket: string | null }
export interface AdHocFilter { field: string; op: string; values: string[] }
export interface AdHocSort { column: number; direction: 'ASC' | 'DESC' }
export interface AdHocDefinition { dataset: string; columns: AdHocColumn[]; filters: AdHocFilter[]; sort: AdHocSort[] }
export interface AdHocHeader { label: string; kind: 'TEXT' | 'DATE' | 'AMOUNT' | 'COUNT'; total: boolean }
export interface AdHocResult {
  dataset: string; datasetName: string; from: string; to: string; columns: AdHocHeader[]; rows: (string | number | null)[][]
  totals: (string | number | null)[] | null; grouped: boolean; truncated: boolean; limit: number
}
export interface SavedAdHocReport { id: string; name: string; dataset: string; datasetName: string; owner: string; mine: boolean; shared: boolean; versionNo: number; updatedAt: string; definition: AdHocDefinition }
export interface AdHocVersion { versionNo: number; name: string; savedBy: string; savedAt: string; definition: AdHocDefinition }

// --- user-defined validation rules (TOR 1.12) ---

export type ValidationKind = 'TEXT' | 'AMOUNT' | 'DATE'

export interface ValidationField {
  key: string
  label: string
  kind: ValidationKind
  line: boolean
}

export interface ValidationTarget {
  code: string
  name: string
  appliedWhen: string
  fields: ValidationField[]
  rulesInForce: number
  pending: boolean
}

export interface ValidationCondition {
  field: string
  op: string
  values: string[] | null
  /** The field compared with, for the *_FIELD conditions (TOR 2.1.12). */
  otherField?: string | null
}

export interface ValidationRule {
  id: string | null
  name: string
  field: string
  check: string
  number: number | null
  text: string | null
  values: string[] | null
  when: ValidationCondition | null
  message: string | null
  /** The field compared with, for the *_FIELD checks (TOR 2.1.12). */
  otherField?: string | null
}

export interface ValidationVersion {
  id: string
  effectiveFrom: string
  effectiveTo: string | null
  status: string
  proposedBy: string
  proposalReason: string
  decidedBy: string | null
  decisionReason: string | null
  rules: ValidationRule[]
}

export interface ValidationRulesView {
  target: ValidationTarget
  inForce: ValidationRule[]
  inForceFrom: string | null
  versions: ValidationVersion[]
}

// --- system clients and API keys (TOR 27.3.3) ---

export interface ApiKeyView {
  id: string
  name: string
  prefix: string
  status: 'ACTIVE' | 'REVOKED'
  createdAt: string
  expiresAt: string
  lastUsedAt: string | null
  revokedAt: string | null
  revokeReason: string | null
  expired: boolean
}

export interface SystemClient {
  id: string
  name: string
  status: 'ACTIVE' | 'DISABLED'
  keys: ApiKeyView[]
}

export interface IssuedKey {
  view: ApiKeyView
  key: string
}

// --- scheduled alerts (TOR 22.2.4) ---

export interface AlertSourceView {
  code: string
  name: string
  description: string
  defaultDays: number | null
}

export interface AlertSubscription {
  id: string
  sourceCode: string
  sourceName: string
  withinDays: number | null
  frequency: 'DAILY' | 'WEEKLY' | 'MONTHLY'
  weekday: number | null
  monthDay: number | null
  active: boolean
  lastRunOn: string | null
  lastSentOn: string | null
  lastCount: number | null
  schedule: string
}

export interface AlertPreview {
  sourceName: string
  items: { text: string; link: string | null }[]
  total: number
}

// --- property photos (TOR 22.4.5, 22.4.6) ---

export interface AssetImage {
  id: string
  fileId: string
  fileName: string
  sizeBytes: number
  caption: string | null
  takenOn: string | null
  uploadedBy: string
  uploadedAt: string
  removed: boolean
  removedBy: string | null
  removedAt: string | null
  removeReason: string | null
  retainUntil: string | null
}

export interface AssetGallery {
  images: AssetImage[]
  maxPerAsset: number | null
  maxMegabytes: number | null
  retainYears: number | null
  settingsInForce: boolean
}

// --- live property activity (TOR 22.2.1) ---

export interface PropertyFeedEntry {
  id: number; at: string; date: string; event: string; propertyNo: string | null; description: string; document: string | null
  officeCode: string | null; amount: number | null; statusAfter: string | null; by: string
}

export interface PropertyFeed {
  open: { kind: string; stage: string; count: number }[]
  decisions: { kind: string; docNo: string | null; outcome: string; decidedBy: string | null; decidedAt: string; reason: string | null }[]
  entries: PropertyFeedEntry[]
  cursor: number
  asOf: string
}

// --- role dashboards (MP-21-01) ---

export interface DashboardTrendView {
  code: string; area: string; label: string; link: string; kind: 'COUNT' | 'AMOUNT'; points: { month: string; value: number }[]
}

export interface DashboardFigureView {
  code: string; area: string; label: string; link: string; value: number; kind: 'COUNT' | 'AMOUNT'; note: string | null; attention: boolean
}

// --- recovery checks and records retention (MP 19-04, 19-06) ---

export interface IntegrityResult { code: string; area: string; description: string; remedy: string; passed: boolean; problems: number; examples: string[]; error: string | null }
export interface IntegrityRun { at: string; results: IntegrityResult[]; failed: number }
export interface RetentionYear { year: number; records: number; keepThrough: number | null; eligible: boolean; held: boolean }
export interface RetentionRule {
  scheduled: boolean; seriesTitle: string | null; grdsItem: string | null; retentionYears: number | null; permanent: boolean; activeYears: number
  postAuditRequired: boolean; legalBasis: string; trigger: string; effectiveFrom: string | null
}
export interface RetentionFamily {
  family: string; name: string; module: string; records: number; years: RetentionYear[]; holds: number; rule: RetentionRule; clockRule: string
  settledRule: string; itemised: boolean; archived: number; disposed: number
}
export interface RetentionSchedule { retentionYears: number | null; retentionSet: boolean; effectiveYears: number; scheduledSeries: number; families: RetentionFamily[] }

// --- records retention: schedule versions, archive and disposal (TOR 1.13; NAP GRDS) ---

export interface RetentionSeries {
  id: string; family: string; familyName: string; seriesTitle: string; grdsItem: string; retentionYears: number | null; permanent: boolean; activeYears: number
  postAuditRequired: boolean; legalBasis: string; trigger: string; effectiveFrom: string; effectiveTo: string | null
  status: 'PENDING_APPROVAL' | 'APPROVED' | 'REJECTED' | 'WITHDRAWN'; proposedBy: string; proposedAt: string; proposalReason: string
  decidedBy: string | null; decidedAt: string | null; decisionReason: string | null
}
export interface PostAuditedYear { year: number; aarReference: string; aarDate: string; remarks: string | null; recordedBy: string; recordedAt: string }
export interface ArchiveBatch { id: string; batchNo: string; family: string; familyName: string; cutoff: string; records: number; checksum: string; createdBy: string; createdAt: string }
export interface ArchiveBatchCheck { id: string; batchNo: string; intact: boolean; records: number; storedChecksum: string; computedChecksum: string; altered: string[] }
export interface ArchivedRecord {
  id: string; batchNo: string; family: string; familyName: string; ref: string; number: string | null; date: string | null; clockDate: string
  amount: number | null; party: string | null; checksum: string; status: 'ARCHIVED' | 'RESTORED' | 'DISPOSED'; archivedAt: string; disposedAt: string | null
}
export interface ArchivedRecordDetail {
  record: ArchivedRecord; content: string | null; copyIntact: boolean; liveMatches: boolean | null; restoredBy: string | null; restoredAt: string | null
  restoreReason: string | null; disposalRequestNo: string | null; napAuthority: string | null
}
export interface DisposalCandidate {
  archiveId: string; ref: string; number: string | null; date: string | null; clockDate: string; amount: number | null; party: string | null; checksum: string
  keepUntil: string | null; eligible: boolean; keptBecause: string | null
}
export interface DisposalRequest {
  id: string; requestNo: string; family: string; familyName: string; napAuthorityNo: string; napAuthorityDate: string; method: 'SHREDDING' | 'PULPING' | 'ERASURE'
  records: number; totalAmount: number | null; status: 'PENDING_APPROVAL' | 'APPROVED' | 'REJECTED' | 'WITHDRAWN'; reason: string; requestedBy: string
  requestedAt: string; decidedBy: string | null; decidedAt: string | null; decisionReason: string | null; coaNotifiedAt: string | null
}
export interface DisposalItem { archiveId: string; ref: string; number: string | null; date: string | null; amount: number | null; party: string | null; checksum: string; disposedAt: string | null }
export interface DisposalRequestDetail { request: DisposalRequest; items: DisposalItem[] }
export interface LegalHold {
  id: string; family: string; recordRef: string | null; reason: string; authority: string; placedBy: string; placedAt: string
  releasedBy: string | null; releasedAt: string | null; releaseReason: string | null
}

// --- framework agreements (MP 12.2-05) ---

export interface FrameworkItem { id: string; lineNo: number; itemCode: string | null; description: string; unit: string; unitPrice: number; maxQuantity: number | null; calledQuantity: number }
export interface FrameworkCallOff { prNo: string; prLineNo: number; itemLineNo: number; quantity: number; amount: number; at: string }
export interface FrameworkAgreement {
  id: string; reference: string; title: string; supplierId: string; supplierCode: string; supplierName: string; startDate: string; endDate: string
  ceiling: number; calledOff: number; remaining: number; status: 'DRAFT' | 'PENDING' | 'ACTIVE' | 'REJECTED' | 'TERMINATED'; inForce: boolean
  preparedByMe: boolean; decisionReason: string | null; items: FrameworkItem[]; callOffs: FrameworkCallOff[]
}

// --- online payments (MP 14) ---

export interface PaymentLink {
  id: string; billNo: string; gateway: string; amount: number
  status: 'PENDING' | 'PAID' | 'FAILED' | 'EXPIRED' | 'REFUNDED' | 'MISMATCH' | 'REVERSED' | 'WRITTEN_OFF'
  providerRef: string | null; checkoutUrl: string | null; expiresAt: string | null; createdAt: string; paidAt: string | null; paidAmount: number | null
  paymentId: string | null; failureReason: string | null; refundedAt: string | null
  /** From the gateway's settlement report (TOR 1.21). */
  settledOn?: string | null; settledFee?: number | null; settledNet?: number | null; reversedAt?: string | null; resolution?: string | null
  /** A refund or resolution waiting for another person's approval. */
  pendingAction?: string | null; pendingReason?: string | null; pendingBy?: string | null; pendingAt?: string | null
}

// --- payment request from a purchase order (TOR 13.1) ---

/** What a payment request for a PO starts from: its supplier, fund and one charge per PO line (delivered quantity when any). */
export interface PoSuggestion {
  poId: string; poNo: string; supplierId: string; fundCode: string
  lines: { accountCode: string; description: string | null; computation: string | null; amount: number }[]
}

/** A credit or debit note on a bill (RMC 5-2021 Annex B item 12). */
export interface BillAdjustmentNote {
  id: string; kind: 'CREDIT' | 'DEBIT'; noteNo: string | null; billNo: string; billId: string; customerNo: string; customerName: string; customerTin: string | null
  customerAddress: string | null; noteDate: string; reason: string; netAmount: number; taxAmount: number; total: number; status: string; mine: boolean
  debitBillNo: string | null; journalId: string | null; decisionReason: string | null
  /** Who approved or declined the note, and when (TOR 1.8). */
  approvedBy?: string | null; decidedAt?: string | null
}

/** Increment 83 (TOR 8.1): the user's notification settings. */
export interface ChannelChoice {
  enabled: boolean
  mandatory: boolean
  available: boolean
}

export interface KindChoice {
  category: string
  label: string
  description: string
  approval: boolean
  email: ChannelChoice
  sms: ChannelChoice
}

export interface MyNotificationSettings {
  email: string | null
  mobile: string | null
  mobileVerified: boolean
  verificationPending: boolean
  emailChannel: boolean
  smsChannel: boolean
  smsChannelSimulated: boolean
  quietStart: string | null
  quietEnd: string | null
  digest: boolean
  kinds: KindChoice[]
}

/** Increment 83 (TOR 8.1, 8.2): one e-mail or SMS in the delivery log. */
export interface DeliveryRow {
  id: string
  createdAt: string
  recipient: string
  channel: 'EMAIL' | 'SMS'
  kind: string
  subject: string
  address: string | null
  status: 'PENDING' | 'SENDING' | 'SENT' | 'FAILED' | 'CANCELLED'
  attempts: number
  lastError: string | null
  nextAttemptAt: string | null
  sentAt: string | null
  provider: string | null
  segments: number | null
  cost: number | null
  deliveryStatus: 'DELIVERED' | 'UNDELIVERED' | 'EXPIRED' | 'REJECTED' | 'UNKNOWN' | null
  deliveryDetail: string | null
  deliveredAt: string | null
  office: string | null
  cancelReason: string | null
}

export interface DeliverySummary {
  waiting: number
  retrying: number
  sentToday: number
  failed: number
  undelivered: number
  cancelledToday: number
  emailChannel: string
  smsChannel: string
}

export interface SmsUsage {
  year: number
  providerName: string | null
  gateway: string
  simulated: boolean
  costPerSegment: number | null
  monthlyQuota: number | null
  alertPercent: number
  stopAtQuota: boolean
  months: { month: string; messages: number; segments: number; failed: number; cost: number; quota: number | null; percentOfQuota: number | null; budget: number | null; percentOfBudget: number | null }[]
  rows: { month: string; provider: string; office: string; messages: number; segments: number; delivered: number; notDelivered: number; cost: number | null }[]
  yearMessages: number
  yearSegments: number
  yearCost: number
  projectedAnnualCost: number
  alerts: string[]
  /** Increment 100: the approved SMS budget per month in pesos, and the year's total of the months shown. */
  monthlyBudget: number | null
  annualBudget: number
}

// --- data integration (TOR 9.1-9.3, increment 84) ---

export interface CodeRef { code: string; name: string }

export interface UploadFormatColumn { name: string; required: boolean; dataType: string; maxLength: number; description: string; codeList: string | null }

export interface UploadFormat {
  code: string
  name: string
  version: number
  effectiveAt: string
  columns: UploadFormatColumn[]
  financial: boolean
  controlTotalColumn: string | null
  periodColumn: string | null
  details: { field: string; label: string; effect: string }[]
  sampleRows: Record<string, string>[]
  codeLists: { name: string; columns: string[]; codes: CodeRef[]; truncated: boolean }[]
  versions: { version: number; effectiveAt: string; columns: string[]; changes: string[] }[]
  funds: CodeRef[]
  offices: CodeRef[]
}

export interface UploadHistoryPage { items: ImportJob[]; total: number; truncated: boolean }

export interface UploadedRecord { kind: string; reference: string; description: string | null; amount: number | null; path: string }

export interface UploadRecords { job: ImportJob; records: UploadedRecord[]; truncated: boolean; note: string | null }

export interface StoredFile { id: string; attachedTo: string; ownerRef: string; fileName: string; contentType: string; sizeBytes: number; sha256: string; uploadedBy: string | null; uploadedAt: string }

export interface IntegrationFlow {
  code: string; from: string; to: string; mechanism: string; data: string; screen: string; lastRun: string | null; lastRef: string | null
  runs: number; errors: number; lastError: string | null
  consistency: 'AGREES' | 'DIFFERS' | 'NOT_CHECKED'; difference: number | null; consistencyNote: string | null
  status: 'OK' | 'ATTENTION' | 'IDLE'
}

export interface ExternalSystem {
  code: string; system: string; direction: string; method: string; data: string
  state: 'IN_USE' | 'SIMULATED' | 'AWAITING_PCSO'; stateNote: string; lastActivity: string | null; runs: number; errors: number; lastError: string | null
  pending: number; screen: string
}

export interface IntegrationMap { asOf: string; consistencyAsOf: string; windowDays: number; flows: IntegrationFlow[]; external: ExternalSystem[]; attention: number }

// --- collections and deposits (increment 86, TOR 10.2) ---

export interface DenominationCount { denomination: number; pieces: number; amount: number }

export interface CashierSessionReceipt {
  id: string; receiptNo: string; receiptDate: string; payorName: string; cash: number; check: number
  cashTendered: number | null; changeGiven: number | null; status: string; depositNo: string | null
}

/** A cashier's session at the counter (TOR 10.2.4). cashOnHand: change fund plus undeposited cash (kept as expectedCash at closing). */
export interface CashierSession {
  id: string; cashierName: string; sessionDate: string; openingFloat: number; openedHow: 'MANUAL' | 'AUTO'; openedAt: string; status: 'OPEN' | 'CLOSED'
  closedAt: string | null; receiptCount: number; cashCollected: number; checkCollected: number; cashDeposited: number; cashOnHand: number
  checksOnHand: number; checksOnHandCount: number; expectedCash: number | null; countedCash: number | null; variance: number | null
  explanation: string | null; counts: DenominationCount[]; receipts: CashierSessionReceipt[]
  /** How a shortage or overage is accounted for: posted on the supervisor's approval (TOR 10.2.4). */
  varianceStatus: 'PENDING_APPROVAL' | 'POSTED' | 'REJECTED' | 'MANUAL' | null; varianceFundCode: string | null; varianceJournalNo: string | null
}

export interface CurrentCashierSession { session: CashierSession | null; denominations: number[] }

/** A cash receipt with the bank account its collection is assigned to (TOR 10.2.2). */
export interface ReceiptRow {
  id: string; receiptNo: string; receiptDate: string; opNo: string; payorName: string; fundCode: string; orgUnitCode: string | null
  cash: number; check: number; totalAmount: number; status: string; cashierName: string; bankAccountId: string | null; bankAccountCode: string | null
  bankName: string | null; depositNo: string | null; depositDate: string | null; cashTendered: number | null; changeGiven: number | null; assignments: number
  card?: number; bankTransfer?: number
}

export interface ReceiptBankAssignment { fromBankAccountCode: string | null; toBankAccountCode: string; reason: string | null; assignedBy: string; assignedAt: string }

export interface DepositRow {
  id: string; depositNo: string; depositDate: string; bankAccountId: string; bankAccountCode: string; bankName: string; accountName: string; fundCode: string
  totalCash: number; totalCheck: number; totalAmount: number; receipts: number; depositedBy: string; validationRef: string | null
  validatedOn: string | null; clearedOn: string | null; inTransit: boolean
}

export interface CollectionFundSummary {
  fundCode: string | null; receipts: number; cash: number; check: number; collected: number; depositedCash: number; depositedCheck: number
  deposited: number; undepositedAtEnd: number
  card?: number; bankTransfer?: number; cardUnsettledAtEnd?: number
}

/** Collections and deposits per fund, by nature and by type (TOR 10.2.9). */
export interface CollectionSummary {
  from: string; to: string; coverage?: string; funds: CollectionFundSummary[]; total: CollectionFundSummary
  natures: { fundCode: string; nature: string; receipts: number; amount: number }[]
  types: { fundCode: string; type: string; payments: number; amount: number }[]
  banks: { fundCode: string; bankAccountCode: string; bankName: string; deposits: number; amount: number; inTransit: number }[]
}

// Cash and check reports (increment 85, TOR 10.1.6, 10.1.14, 10.1.15)
export interface CheckSignature { level: number; role: string; signedBy: string; signedAt: string }
export interface CheckStatusTotal { category: string; label: string; checks: number; amount: number }
export interface CheckStatusReport {
  from: string; to: string; totals: CheckStatusTotal[]; checks: number; amount: number; coverage?: string
  rows: { checkId: string; category: string; bankAccountCode: string; fundCode: string; office: string | null; checkNo: string; checkDate: string; dvNo: string; payee: string; amount: number; releasedAt: string | null; releasedTo: string | null; clearedOn: string | null; daysOutstanding: number; note: string | null }[]
}
export interface CheckCancelReport {
  from: string; to: string; totals: CheckStatusTotal[]; coverage?: string
  rows: { checkId: string; kind: string; bankAccountCode: string; fundCode: string; office: string | null; checkNo: string; checkDate: string; dvNo: string; payee: string; amount: number; reason: string | null; requestedBy: string | null; requestedAt: string | null; approvedBy: string | null; approvedAt: string | null; status: string }[]
}
export interface CheckReleaseReport {
  asOf: string; checks: number; amount: number; coverage?: string
  rows: { checkId: string; bankAccountCode: string; fundCode: string; office: string | null; checkNo: string; checkDate: string; dvNo: string; payee: string; amount: number; preparedBy: string; preparedAt: string; signatures: CheckSignature[]; reason: string | null; since: string | null; daysWaiting: number }[]
}
export interface CheckUserTimes { preparedBy: string; checks: number; amount: number; avgHoursToPrepare: number | null; avgHoursToSign: number | null; avgHoursToRelease: number | null; avgTotalHours: number | null; notYetReleased: number; overTarget: number; percentWithinTarget: number | null }
export interface CheckTimeMonitor {
  from: string; to: string; targetHours: number | null; users: CheckUserTimes[]; overall: CheckUserTimes; coverage?: string
  /** WORKING_HOURS: the target counts office hours on working days; ELAPSED_HOURS: every hour */
  targetBasis?: string
  checks: { checkId: string; preparedBy: string; bankAccountCode: string; checkNo: string; dvNo: string; payee: string; amount: number; voucherApprovedAt: string | null; preparedAt: string; signatures: CheckSignature[]; availableAt: string | null; releasedAt: string | null; hoursToPrepare: number | null; hoursToSign: number | null; hoursToRelease: number | null; totalHours: number | null; released: boolean; withinTarget: boolean | null; workingHours?: number | null }[]
}
export interface CheckAdaRecord {
  bankAccountCode: string; bankName: string; fundCode: string; glAccountCode: string; from: string; to: string; opening: number; deposits: number; checks: number; adas: number; closing: number; closingPerBooks: number
  rows: { date: string; dvNo: string | null; dvDate: string | null; checkNo: string | null; checkDate: string | null; releasedOn: string | null; payee: string | null; nature: string | null; deposit: number | null; check: number | null; ada: number | null; balance: number; status: string; signatories: string | null; checkId: string | null }[]
}
export interface CashReceiptsRecord {
  from: string; to: string; fundCode: string | null; opening: number; collected: number; deposited: number; closing: number; coverage?: string
  officers: { accountableOfficer: string; opening: number; collected: number; deposited: number; closing: number
    rows: { date: string; kind: string; reference: string; payor: string | null; nature: string | null; accountCodes: string | null; fundCode: string; collection: number | null; deposit: number | null; undeposited: number; status: string; id: string }[] }[]
}
export interface CashRecordBook { kind: string; code: string; fundCode: string; name: string }
export interface PettyCashFundRecord {
  fundCode: string; fundName: string; fundCluster: string; custodian: string; imprest: number; from: string; to: string; opening: number; received: number; paid: number; closing: number
  rows: { date: string; kind: string; reference: string; payee: string | null; nature: string | null; accountCode: string | null; received: number | null; paid: number | null; balance: number; status: string; id: string | null }[]
  byAccount: { accountCode: string; vouchers: number; amount: number }[]
}
export interface CashOnHandBook {
  book: string; fundCode: string; from: string; to: string; opening: number; received: number; paid: number; closing: number
  rows: { date: string; reference: string; payee: string | null; accountCode: string | null; nature: string | null; received: number | null; paid: number | null; balance: number; id: string | null }[]
}
export interface CollectionTransferLine { sourceAccount: string; sourceOffice: string | null; kind: string; fundCode: string; legalShare: number | null; legalAmount: number | null; collected: number; transferred: number; pending: number; remaining: number; destinationAccounts: string | null; suggestedAccount: string | null }
export interface CollectionTransferBreakdown {
  from: string; to: string; basis: string; legalShares: Record<string, number>; salesCollected: number; otherCollected: number; transferred: number; pending: number; remaining: number; salesIncluded: boolean; coverage?: string
  /** the approved split of each game's sales among the funds (revenue allocation rules) */
  gameRatios?: { game: string; gameName: string; productLine: string | null; fundShares: Record<string, number>; basis: string | null }[]
  sources: { account: string; bankName: string; fundCode: string; office: string | null; salesCollected: number; otherCollected: number; transferred: number; pending: number; remaining: number; lines: CollectionTransferLine[] }[]
  transfers: { id: string; kind: string; date: string; reference: string; sourceAccount: string; destinationAccount: string; fundCode: string; amount: number; status: string; journalNo: string | null }[]
}

// Increment 87: accounts payable tax compliance (TOR 11.2-11.10)
export interface BirAtcRow { atc: string; description: string; rate: number | null; base: number; tax: number; taxByMonth: Record<string, number> }
export interface BirReturn {
  form: string; title: string; period: string; from: string; to: string; dueDate: string; rows: BirAtcRow[]; totalBase: number; totalTax: number
  remitted: number; stillDue: number; withholdingAgent: string | null; tin: string | null; rdo: string | null; notes: string[]
}
export interface BirAlphalistRow { seq: number; tin: string; branch: string; payee: string; individual: boolean; atc: string; rate: number | null; base: number; tax: number }
export interface BirAlphalist { form: string; period: string; rows: BirAlphalistRow[]; totalBase: number; totalTax: number; tinsMasked: boolean }
export interface BirFiling { form: string; period: string; dueDate: string; tax: number | null; kind: string; year: number; quarter: number | null; month: number | null }
export interface TaxComputationLine {
  lineNo: number; gameCode: string; gameName: string | null; lguId: string | null; lguName: string | null; lguType: string | null; province: string | null
  role: string | null; receipts: number; base: number; rate: number; ticketPrice: number | null; amount: number; dvNo: string | null; voucherId: string | null
}
export interface TaxComputation {
  id: string | null; kind: 'DST' | 'LGU'; month: string; status: string | null; basis: string; legalDefault: boolean; receipts: number; amount: number
  dueDate: string | null; lines: TaxComputationLine[]; notes: string[]; preparedBy: string | null; preparedAt: string | null; decidedBy: string | null
  decidedAt: string | null; decisionReason: string | null; preparedByMe: boolean
}
export interface TaxComputationSummary { id: string; kind: string; month: string; status: string; receipts: number; amount: number; dueDate: string | null; preparedBy: string; preparedAt: string; vouchers: number }
export interface Form2000 { month: string; tin: string | null; taxpayer: string | null; address: string | null; rdo: string | null; legalBasis: string; lines: TaxComputationLine[]; taxableBase: number; taxDue: number; dueDate: string; status: string; dvNo: string | null }
export interface Lgu { id: string; code: string; name: string; type: 'PROVINCE' | 'CITY' | 'MUNICIPALITY'; provinceId: string | null; province: string | null; region: string | null; supplierId: string | null; payee: string | null; active: boolean; agents: string[] }
export interface TaxExemption {
  id: string; supplierId: string; supplierCode: string; supplierName: string; certificateNo: string; issuedBy: string; legalBasis: string; taxCodes: string[]
  validFrom: string; validTo: string | null; status: string; recordedBy: string; recordedAt: string; decidedBy: string | null; decidedAt: string | null
  decisionReason: string | null; recordedByMe: boolean
}
export interface RemittanceAgency { code: string; name: string; accounts: string[]; columns: string[]; dueDay: number | null; basis: string; legalDefault: boolean; settingBasis: string }
export interface RemittanceReport {
  agency: string; agencyName: string; month: string; columns: string[]; rows: { values: Record<string, string>; amount: number }[]; withheld: number; remitted: number
  openingBalance: number; closingBalance: number; dueDate: string | null; basis: string; masked: boolean; notes: string[]
}
export interface ApFundReport {
  asOf: string; from: string; to: string
  funds: { fundCode: string; unpaidCount: number; unpaid: number; days0to30: number; days31to60: number; days61to90: number; over90: number; approvedInPeriod: number; paidInPeriod: number; withheldInPeriod: number }[]
  series: { fundCode: string; scope: string; issued: number; voided: number; first: number; last: number; missing: number }[]
}
export interface ApScanMatch { kind: 'VOUCHER' | 'INVOICE' | 'PAYMENT_REQUEST' | 'PURCHASE_ORDER' | 'RECEIPT' | 'CHECK'; id: string; number: string; label: string; supplierId: string | null; supplier: string; date: string; amount: number | null; status: string; link: string }
export interface TaxSetting { key: string; title: string; legalDefault: boolean; effectiveFrom: string | null; basis: string; value: string; defaultValue: string }

/** Increment 100: a connector to one of PCSO's own systems (CSIS, HRIS, lottery sales platform). */
export interface PcsoFeed {
  code: string
  name: string
  systemName: string
  sourceKind: 'SIMULATOR' | 'HTTP'
  endpointUrl: string | null
  messageFormat: 'JSON' | 'CSV'
  enabled: boolean
  pullTime: string
  lookbackDays: number
  runAsUserId: string | null
  runAsName: string | null
  lastBusinessDate: string | null
  lastRunAt: string | null
  openRejected: number
  openRejectedAmount: number
  lastRunStatus: string | null
  lastReconciliation: string | null
  runs30: number
  posted30: number
  frequency: string
  postsTo: string
  simulatorAvailable: boolean
  missingPermissions: string[]
}

export interface PcsoFeedRun {
  id: string
  feedCode: string
  trigger: 'SCHEDULED' | 'ON_DEMAND' | 'RETRY'
  businessDate: string | null
  messageId: string | null
  startedAt: string
  finishedAt: string | null
  status: 'RUNNING' | 'COMPLETED' | 'REJECTIONS' | 'FAILED'
  declaredCount: number | null
  declaredTotal: number | null
  receivedCount: number
  receivedTotal: number
  postedCount: number
  postedTotal: number
  rejectedCount: number
  rejectedTotal: number
  duplicateCount: number
  reconciliation: 'AGREES' | 'DIFFERS' | null
  reconciliationNote: string | null
  errorMessage: string | null
  triggeredBy: string | null
  runAs: string | null
}

export interface PcsoFeedRecord {
  id: string
  feedCode: string
  recordType: string
  recordTypeName: string
  sourceKey: string
  businessDate: string | null
  amount: number | null
  summary: string | null
  status: 'POSTED' | 'RECORDED' | 'REJECTED' | 'RESOLVED'
  errors: string | null
  targetKind: 'UPLOAD' | 'VOUCHER' | null
  targetRef: string | null
  targetState: string | null
  targetPath: string | null
  targetRefused: boolean
  attempts: number
  receivedAt: string
  updatedAt: string
  resolvedBy: string | null
  resolution: string | null
  payload: Record<string, string>
}

export interface PcsoFeedFormat {
  feed: string
  system: string
  direction: string
  frequency: string
  postsTo: string
  records: { type: string; name: string; description: string; amountField: string | null; summaryField: string | null
    fields: { name: string; kind: 'TEXT' | 'CODE' | 'DATE' | 'AMOUNT'; required: boolean; maxLength: number; description: string }[] }[]
}

// --- AI assistant (/api/v1/assistant) ---

export interface AssistantStatus {
  enabled: boolean
  dataTools: boolean
  model: string | null
}

export interface AssistantConversationSummary {
  id: string
  title: string
  updatedAt: string
}

export interface AssistantTurn {
  seq: number
  question: string
  answer: string
  /** The read-only lookups used for this answer, e.g. "run_report, my_dashboard"; null when none. */
  toolsUsed: string | null
  createdAt: string
}

export interface AssistantConversation {
  id: string
  title: string
  turns: AssistantTurn[]
}

export interface AssistantAnswer {
  conversationId: string
  title: string
  turn: AssistantTurn
}

/** One planned procurement project, with the columns of the GPPB PPMP and APP forms (Inc 180, TOR 24.2.13, 24.3). */
export interface PlanRow {
  fundCode: string
  fundName: string
  officeCode: string
  officeName: string
  papCode: string | null
  itemCode: string
  project: string
  projectType: 'GOODS' | 'INFRASTRUCTURE' | 'CONSULTING'
  quantitySize: string
  mode: string | null
  preProcurementConference: boolean
  procurementStart: string | null
  procurementEnd: string | null
  deliveryPeriod: string | null
  earlyProcurement: boolean
  postingSchedule: string | null
  bidOpeningSchedule: string | null
  awardSchedule: string | null
  contractSchedule: string | null
  expenseClass: 'MOOE' | 'CO'
  estimatedBudget: number
  mooe: number
  co: number
  supportingDocuments: string | null
  remarks: string | null
  planKind: 'ORIGINAL' | 'SUPPLEMENTAL' | 'AMENDMENT'
  revisionNo: number
  approvedOn: string
}

export interface PpmpReport {
  yearNo: number
  asOf: string
  status: 'INDICATIVE' | 'FINAL'
  layout: string
  plans: { officeCode: string; officeName: string; fundCode: string; fundName: string; rows: PlanRow[]; total: number }[]
  total: number
  amendments: number
  supplementals: number
}

export interface AppReport {
  yearNo: number
  asOf: string
  status: 'INDICATIVE' | 'FINAL'
  layout: string
  rows: PlanRow[]
  funds: { fundCode: string; fundName: string; total: number; mooe: number; co: number }[]
  total: number
  mooe: number
  co: number
  amendments: number
  supplementals: number
}

// --- lottery provider files and agent master history (Inc 181, TOR 25.1.1, 25.1.2) ---

export interface ProviderFileField {
  name: string
  start: number
  length: number
  type: string
  required: boolean
  /** The FAS upload template column the field fills; null when only the conversion uses it. */
  fillsColumn: string | null
  description: string
}

export interface ProviderFileRecord {
  recordType: string
  name: string
  length: number
  fields: ProviderFileField[]
}

/** A provider file layout: a demo placeholder until the provider's approved specification replaces it. */
export interface ProviderFileLayout {
  kind: string
  name: string
  uploadType: string
  description: string
  label: string
  controlField: string
  records: ProviderFileRecord[]
}

export interface ProviderFile {
  id: string
  providerCode: string
  kind: string
  kindName: string
  fileSeq: number
  businessDate: string
  fileName: string
  encoding: 'FIXED' | 'CSV'
  recordCount: number
  controlTotal: number
  importJobId: string
  importStatus: string | null
  validRows: number
  invalidRows: number
  duplicateRows: number
  warnings: string[]
  uploadedBy: string
  uploadedAt: string
}

export interface AgentFieldChange {
  field: string
  label: string
  before: string
  after: string
}

/** One change to an agent: NEW, UPDATE, DEACTIVATE or REACTIVATE; APPLIED, SCHEDULED, SUPERSEDED or FAILED. */
export interface AgentMasterChange {
  agencyCode: string
  agencyName: string
  kind: 'NEW' | 'UPDATE' | 'DEACTIVATE' | 'REACTIVATE'
  effectiveDate: string
  status: 'APPLIED' | 'SCHEDULED' | 'SUPERSEDED' | 'FAILED'
  source: 'UPLOAD' | 'SCREEN'
  importJobId: string | null
  changes: AgentFieldChange[]
  problem: string | null
  recordedAt: string
  appliedAt: string | null
}
