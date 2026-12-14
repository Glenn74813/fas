export interface NavItem {
  path: string
  label: string
  /** Shown if the user holds any of these permissions. Presentation only; the server enforces. */
  anyOf: string[]
  /** The menu section the item is listed under. */
  group: string
}

/** Menu sections in order, each with its icon (see icons.tsx). Notifications are reached from the bell in the header. */
export const GROUPS: { name: string; icon: string }[] = [
  { name: 'Overview', icon: 'home' },
  { name: 'Accounting', icon: 'book' },
  { name: 'Treasury', icon: 'bank' },
  { name: 'Payables', icon: 'outgoing' },
  { name: 'Receivables and billing', icon: 'incoming' },
  { name: 'Supply and property', icon: 'box' },
  { name: 'Budget and reports', icon: 'chart' },
  { name: 'Administration', icon: 'settings' },
]

export const NAV: NavItem[] = [
  { path: '/', label: 'Home', anyOf: [], group: 'Overview' },
  { path: '/tasks', label: 'Approvals', anyOf: [], group: 'Overview' },
  { path: '/my-accountability', label: 'My accountability', anyOf: [], group: 'Overview' },
  { path: '/alerts', label: 'My alerts', anyOf: [], group: 'Overview' },
  { path: '/assistant', label: 'AI assistant', anyOf: ['ai:assistant:use'], group: 'Overview' },
  { path: '/journals', label: 'Journal entries', anyOf: ['acct:journal:read', 'acct:journal:create'], group: 'Accounting' },
  { path: '/recurring-journals', label: 'Recurring journals', anyOf: ['acct:journal:create'], group: 'Accounting' },
  { path: '/ledgers', label: 'Ledgers', anyOf: ['acct:report:read'], group: 'Accounting' },
  { path: '/statements', label: 'Financial statements', anyOf: ['acct:report:read'], group: 'Accounting' },
  { path: '/transaction-inquiry', label: 'Transaction inquiry', anyOf: ['rpt:adhoc:run'], group: 'Accounting' },
  { path: '/pfrs', label: 'PFRS year-end', anyOf: ['acct:report:read'], group: 'Accounting' },
  { path: '/accounts', label: 'Chart of accounts', anyOf: ['acct:coa:read'], group: 'Accounting' },
  { path: '/cost-allocation', label: 'Cost allocation', anyOf: ['acct:alloc:read'], group: 'Accounting' },
  { path: '/foreign-currency', label: 'Foreign currency', anyOf: ['acct:fx:read'], group: 'Accounting' },
  { path: '/posting-rules', label: 'Posting rules', anyOf: ['acct:rule:manage', 'acct:rule:approve'], group: 'Accounting' },
  { path: '/periods', label: 'Fiscal periods', anyOf: ['acct:period:read'], group: 'Accounting' },
  { path: '/coa-findings', label: 'COA audit findings', anyOf: ['coa:findings:read'], group: 'Accounting' },
  { path: '/cash', label: 'Cash management', anyOf: ['cash:op:issue', 'cash:receipt:issue', 'cash:deposit:create', 'cash:bank:read', 'cash:transfer:request', 'cash:report:read'], group: 'Treasury' },
  { path: '/checks', label: 'Checks', anyOf: ['chk:check:read'], group: 'Treasury' },
  { path: '/check-preparation', label: 'Check preparation and banking', anyOf: ['chk:check:read'], group: 'Treasury' },
  { path: '/bank-reconciliation', label: 'Bank reconciliation', anyOf: ['brec:recon:read'], group: 'Treasury' },
  { path: '/petty-cash', label: 'Petty cash', anyOf: ['cash:pcv:issue', 'cash:pcf:manage'], group: 'Treasury' },
  { path: '/cash-position', label: 'Cash position and forecast', anyOf: ['chk:check:read', 'rpt:accomplishment:read'], group: 'Treasury' },
  { path: '/cash-check-reports', label: 'Cash and check reports', anyOf: ['chk:check:read', 'cash:report:read'], group: 'Treasury' },
  { path: '/cash-exceptions', label: 'Dishonored checks and cash counts', anyOf: ['cash:report:read', 'cash:dishonored:record', 'cash:variance:record'], group: 'Treasury' },
  { path: '/payables', label: 'Accounts payable', anyOf: ['ap:dv:read'], group: 'Payables' },
  { path: '/payment-processing', label: 'Processing of payments', anyOf: ['ap:dv:read'], group: 'Payables' },
  { path: '/tax-compliance', label: 'BIR returns and remittances', anyOf: ['ap:dv:read'], group: 'Payables' },
  { path: '/payment-requests', label: 'Payment requests', anyOf: ['ap:rfp:create', 'ap:rfp:read'], group: 'Payables' },
  { path: '/expense-schedules', label: 'Prepaid and accrued', anyOf: ['ap:schedule:read'], group: 'Payables' },
  { path: '/ap-ledger', label: 'AP ledger and GL postings', anyOf: ['ap:dv:read'], group: 'Payables' },
  { path: '/supplier-confirmations', label: 'Supplier confirmations', anyOf: ['ap:dv:read', 'ap:confirm:manage'], group: 'Payables' },
  { path: '/suppliers', label: 'Suppliers and claimants', anyOf: ['sup:supplier:read'], group: 'Payables' },
  { path: '/receivables', label: 'Accounts receivable', anyOf: ['ar:agent:read'], group: 'Receivables and billing' },
  { path: '/employee-receivables', label: 'Employee receivables', anyOf: ['ar:employee:manage', 'ar:liquidation:approve', 'ar:agent:read'], group: 'Receivables and billing' },
  { path: '/revenue', label: 'Revenue allocation', anyOf: ['rev:report:read'], group: 'Receivables and billing' },
  { path: '/billing', label: 'Billing and e-invoices', anyOf: ['bill:read'], group: 'Receivables and billing' },
  { path: '/procurement', label: 'Procurement', anyOf: ['proc:read'], group: 'Supply and property' },
  { path: '/inventory', label: 'Inventory', anyOf: ['inv:read'], group: 'Supply and property' },
  { path: '/property', label: 'Property (PPE)', anyOf: ['fa:read'], group: 'Supply and property' },
  { path: '/property-losses', label: 'Lost property and relief', anyOf: ['fa:read', 'fa:loss:manage'], group: 'Supply and property' },
  { path: '/budget', label: 'Budget', anyOf: ['bud:budget:read'], group: 'Budget and reports' },
  { path: '/financial-reports', label: 'Financial reports by date', anyOf: ['acct:report:read'], group: 'Budget and reports' },
  { path: '/management-reports', label: 'Management reports', anyOf: ['rpt:accomplishment:read'], group: 'Budget and reports' },
  { path: '/adhoc-reports', label: 'Ad hoc reports', anyOf: ['rpt:adhoc:run'], group: 'Budget and reports' },
  { path: '/organization', label: 'Organization structure', anyOf: ['org:unit:read'], group: 'Administration' },
  { path: '/access', label: 'Users and access', anyOf: ['iam:grant:read', 'iam:user:read', 'iam:grant:request'], group: 'Administration' },
  { path: '/configuration', label: 'Configuration', anyOf: ['cfg:config:read'], group: 'Administration' },
  { path: '/validation-rules', label: 'Validation rules', anyOf: ['cfg:config:read'], group: 'Administration' },
  { path: '/document-templates', label: 'Document templates', anyOf: ['doc:template:read'], group: 'Administration' },
  { path: '/templates', label: 'Templates (all kinds)', anyOf: ['doc:template:read', 'bill:read', 'cfg:config:read', 'acct:report:read'], group: 'Administration' },
  { path: '/numbering', label: 'Document numbering', anyOf: ['cfg:numbering:read'], group: 'Administration' },
  { path: '/imports', label: 'Imports', anyOf: ['imp:job:upload', 'imp:job:read'], group: 'Administration' },
  { path: '/workflow', label: 'Approval workflows', anyOf: ['wf:definition:read'], group: 'Administration' },
  { path: '/business-calendar', label: 'Business calendar', anyOf: ['wf:definition:read'], group: 'Administration' },
  { path: '/approval-sla', label: 'Approval turnaround (SLA)', anyOf: ['wf:report:read'], group: 'Administration' },
  { path: '/delegations', label: 'Delegations', anyOf: ['wf:delegation:create', 'wf:delegation:manage'], group: 'Administration' },
  { path: '/integrations', label: 'Integrations', anyOf: ['intg:outbox:read', 'imp:job:read', 'acct:report:read'], group: 'Administration' },
  { path: '/notification-delivery', label: 'Notification delivery', anyOf: ['ntf:delivery:read'], group: 'Administration' },
  { path: '/operations', label: 'Operations', anyOf: ['ops:log:read', 'iam:security:alert', 'ops:retention:read'], group: 'Administration' },
  { path: '/records-retention', label: 'Records retention', anyOf: ['ops:retention:read'], group: 'Administration' },
  { path: '/audit', label: 'Audit log', anyOf: ['aud:audit:read'], group: 'Administration' },
]

/** The visible items grouped by section, in menu order; empty sections are left out. */
export function groupedNav(can: (permission: string) => boolean): { name: string; icon: string; items: NavItem[] }[] {
  const items = visibleNav(can)
  return GROUPS.map((g) => ({ ...g, items: items.filter((i) => i.group === g.name) })).filter((g) => g.items.length > 0)
}

export function visibleNav(can: (permission: string) => boolean): NavItem[] {
  return NAV.filter((item) => item.anyOf.length === 0 || item.anyOf.some(can))
}
