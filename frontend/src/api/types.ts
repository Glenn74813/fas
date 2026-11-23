import type { Violation } from './client'

// Response shapes of /api/v1. Hand-written for Phase 1; to be generated from the OpenAPI document (C §3) once
// the API stabilizes.

export interface Me {
  id: string
  displayName: string | null
  upn: string | null
  permissions: string[]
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
  resetPolicy: 'NEVER' | 'YEARLY'
  active: boolean
  formatKey: string
  currentFormat: string | null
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
}

export interface ImportRowView {
  rowNo: number
  status: 'VALID' | 'INVALID' | 'DUPLICATE'
  values: Record<string, string>
  errors: string[]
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
  kind: 'CREATE' | 'CHANGE'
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
}

export interface FiscalYear {
  id: string
  yearNo: number
  startDate: string
  endDate: string
  closedAt: string | null
  periods: Period[]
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
}

export interface GeneralLedger {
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
}

export interface SupplierChange {
  id: string
  supplierCode: string
  kind: string
  status: string
  reason: string
  requestedAt: string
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
  lines: { accountCode: string; fundCode: string; orgUnitId: string; debit: number | null; credit: number | null }[]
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
}

export interface OrderOfPayment {
  id: string
  opNo: string
  fundCode: string
  orgUnitCode: string | null
  payorName: string
  payorAddress: string | null
  payorTin: string | null
  opDate: string
  reference: string | null
  totalAmount: number
  status: string
  cancelReason: string | null
  lines: { nature: string; description: string | null; amount: number }[]
}

export interface Receipt {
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
  status: string
  depositNo: string | null
  journalId: string | null
  cancelReason: string | null
}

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
  from: string
  to: string
  receipts: Receipt[]
  deposits: CashDeposit[]
  totalsByFund: { fundCode: string; cash: number; check: number; collected: number; deposited: number; undeposited: number }[]
}

export interface FundTransfer {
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

export interface Voucher {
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
  releasedAt: string | null
  releasedTo: string | null
  statusReason: string | null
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
}

export interface PettyCashVoucher {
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
}

export interface AllocationReport {
  from: string
  to: string
  level: string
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
  email: string | null
  payeeCode: string | null
  status: string
  unliquidated: number
  userId: string | null
  userName: string | null
}

export interface CashAdvance {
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
  forfeited: { prizeRef: string; gameCode: string; drawDate: string; tier: string | null; amount: number; forfeitedOn: string; branchCode: string | null }[]
  forfeitedByGame: Record<string, number>
  totalForfeited: number
  stillClaimable: number
  stillClaimableCount: number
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
  asOf: string
  rows: { itemCode: string; itemName: string; categoryCode: string; unit: string; warehouseCode: string; fundCode: string; quantity: number; averageCost: number; totalCost: number; lastSupplier: string | null; lastSiNo: string | null; lastDrNo: string | null }[]
  totalCost: number
}

export interface Rsmi {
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
  kind: 'PPE' | 'SEMI_EXPENDABLE'
  usefulLifeMonths: number | null
  residualPercent: number | null
  status: string
  decisionReason: string | null
}

export interface Asset {
  id: string
  propertyNo: string | null
  classCode: string
  kind: 'PPE' | 'SEMI_EXPENDABLE'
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

export interface AssetMasterList { rows: Asset[]; cost: number; accumulated: number; bookValue: number }

export interface PropertyCard {
  asset: Asset
  lines: { date: string; event: string; docType: string | null; docNo: string | null; custodian: string | null; orgUnitCode: string | null; amount: number | null; accumulated: number | null; status: string | null; remarks: string | null }[]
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

export interface PropertyEmployee { id: string; employeeNo: string; name: string; orgUnitCode: string | null }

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

export interface BillingCustomer { id: string; customerNo: string; name: string; tin: string | null; address: string | null; email: string | null; phone: string | null; customerType: string; status: string }

export interface BillingTemplate {
  id: string
  kind: 'BILL' | 'E_INVOICE' | 'E_RECEIPT'
  name: string
  layout: { title: string; headerLines: string[] | null; footerLines: string[] | null; showFields: string[] | null }
  logoId: string | null
  status: string
  mine: boolean
  decisionReason: string | null
}

export interface BillLine { lineNo: number; kind: string; component: string; revenueCode: string; description: string; quantity: number; unitPrice: number; discount: number; taxCode: string | null; taxRate: number | null; netAmount: number; taxAmount: number; total: number; paid: number }

export interface BillingStatement {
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

export interface EisSubmission { id: string; docType: string; docNo: string; event: string; status: string; attempts: number; nextAttemptAt: string | null; lastError: string | null; ackRef: string | null; createdAt: string; updatedAt: string; payload: string }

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
  from: string; to: string; fundCode: string | null; totalDebit: number; totalCredit: number; truncated: boolean
  entries: { journalId: string; journalNo: string; postingDate: string; documentDate: string; journalType: string; sourceModule: string; sourceRef: string | null; description: string; status: string; totalDebit: number; totalCredit: number
    lines: { lineNo: number; accountCode: string; accountName: string | null; fundCode: string; orgUnitCode: string | null; description: string | null; debit: number; credit: number; subledgerType: string | null; subledgerRef: string | null }[] }[]
}

export interface SubledgerSummary { subledgerType: string; accountCode: string | null; from: string; to: string; fundCode: string | null; rows: { subledgerRef: string; opening: number; debit: number; credit: number; closing: number }[]; opening: number; debit: number; credit: number; closing: number }

export interface SubledgerDetail { subledgerType: string; subledgerRef: string; opening: number; closing: number; truncated: boolean; lines: { journalId: string; journalNo: string; postingDate: string; accountCode: string; description: string; fundCode: string; debit: number; credit: number; balance: number }[] }

export interface PostClosingTrialBalance { yearNo: number; asOf: string; fundCode: string | null; rows: { accountCode: string; accountName: string | null; accountType: string; debit: number; credit: number }[]; totalDebit: number; totalCredit: number; balanced: boolean; nominalAccountsClosed: boolean }

export interface AccountTrend { yearNo: number; fundCode: string | null; accountCode: string | null; periods: string[]; rows: { accountCode: string; accountName: string | null; accountType: string; opening: number; activity: number[]; closing: number[] }[] }

export interface CheckDisbursementRecord { bankAccountCode: string; bankName: string; fundCode: string; from: string; to: string; total: number; cancelled: number; rows: { checkId: string; checkDate: string; checkNo: string; dvNo: string; payee: string; particulars: string; amount: number; status: string; runningTotal: number }[] }

export interface ChecksDisbursed { from: string; to: string; fundCode: string | null; gross: number; tax: number; net: number; rows: { checkId: string; releasedOn: string; bankAccountCode: string; checkNo: string; checkDate: string; dvNo: string; dvDate: string; payee: string; particulars: string; fundCode: string; gross: number; tax: number; net: number; releasedTo: string }[] }

export interface PendingCheck { checkId: string; bankAccountCode: string; checkNo: string; checkDate: string; dvNo: string; payee: string; amount: number; waitingFor: string; daysSincePrepared: number; preparedBy: string }

export interface PreparationTimes { from: string; to: string; rows: { preparedBy: string; checks: number; amount: number; avgHoursApprovalToPreparation: number | null; avgHoursPreparationToAvailable: number | null; avgHoursAvailableToRelease: number | null; notYetReleased: number }[] }

export interface StaleCheckRow { checkId: string; bankAccountCode: string; checkNo: string; checkDate: string; payee: string; amount: number; status: string; daysOutstanding: number }

export interface StaleMonitor { asOf: string; staleAfterDays: number | null; due: StaleCheckRow[]; tagged: StaleCheckRow[] }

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

export interface CashDisbursementRecord { from: string; to: string; fundCode: string | null; total: number; rows: { id: string; date: string; reference: string; source: 'PETTY_CASH' | 'VOUCHER'; book: string; fundCode: string; payee: string; purpose: string; accountCode: string; amount: number; status: string; runningTotal: number }[] }

export interface CashDisbursed { from: string; to: string; fundCode: string | null; total: number; rows: { source: 'PETTY_CASH' | 'VOUCHER'; book: string; fundCode: string; accountCode: string; vouchers: number; amount: number }[] }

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

export interface RfpBilling { invoiceNo: string; invoiceDate: string; amount: number; description: string | null }

export interface PaymentRequest {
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
export interface RetentionYear { year: number; records: number; keepThrough: number; eligible: boolean; held: boolean }
export interface RetentionFamily { family: string; name: string; records: number; years: RetentionYear[]; holds: number }
export interface RetentionSchedule { retentionYears: number | null; retentionSet: boolean; effectiveYears: number; families: RetentionFamily[] }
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
  id: string; billNo: string; gateway: string; amount: number; status: 'PENDING' | 'PAID' | 'FAILED' | 'EXPIRED' | 'REFUNDED' | 'MISMATCH'
  providerRef: string | null; checkoutUrl: string | null; expiresAt: string | null; createdAt: string; paidAt: string | null; paidAmount: number | null
  paymentId: string | null; failureReason: string | null; refundedAt: string | null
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
}
