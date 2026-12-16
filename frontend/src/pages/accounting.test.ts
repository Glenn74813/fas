import { describe, expect, it } from 'vitest'
import type { AccountNode } from '../api/types'
import { treeOrder } from './ChartOfAccountsPage'
import { draftTotals } from './JournalsPage'
import { sided } from './LedgerPage'
import { nextMoves, stageLabel, unmetItems } from './PeriodsPage'

describe('journal editor totals', () => {
  it('compares in centavos, so 0.1 + 0.2 balances 0.3', () => {
    expect(draftTotals([{ debit: '0.10', credit: '' }, { debit: '0.20', credit: '' }, { debit: '', credit: '0.30' }]).balanced).toBe(true)
  })
  it('is not balanced when empty or unequal', () => {
    expect(draftTotals([{ debit: '', credit: '' }]).balanced).toBe(false)
    expect(draftTotals([{ debit: '100', credit: '' }, { debit: '', credit: '99.99' }]).balanced).toBe(false)
  })
  it('ignores what is not an amount yet (the server reports it)', () => {
    expect(draftTotals([{ debit: '1.234', credit: '' }, { debit: 'abc', credit: '' }]).debit).toBe(0)
  })
})

describe('chart of accounts tree', () => {
  const a = (code: string, parentCode: string | null): AccountNode => ({
    id: code, code, name: code, type: 'ASSET', parentCode, postable: parentCode !== null, controlAccount: false,
    subledgerType: null, active: true, validFrom: '2027-01-01',
  })
  it('puts children under their parent with depth', () => {
    const rows = treeOrder([a('1-02', '1'), a('1', null), a('1-01', '1'), a('2', null)])
    expect(rows.map((r) => `${r.depth}:${r.node.code}`)).toEqual(['0:1', '1:1-01', '1:1-02', '0:2'])
  })
})

describe('periods', () => {
  it('offers reopening a hard close only as a request', () => {
    expect(nextMoves('HARD_CLOSED').map((m) => m.to)).toEqual(['REOPEN'])
    expect(nextMoves('SOFT_CLOSED').map((m) => m.to)).toEqual(['OPEN', 'HARD_CLOSED'])
  })
  it('names how far a year is in its closing (TOR 5.1, 5.3)', () => {
    expect(stageLabel('CLOSING_ENTRIES_POSTED')).toBe('Closing entries posted; awaiting hard close')
    expect(stageLabel(undefined)).toBe('Open')
  })
  it('needs an override only for required items not met (TOR 5.2)', () => {
    const item = (code: string, status: 'PASS' | 'FAIL' | 'NOT_APPLICABLE', required = true) =>
      ({ code, name: code, status, detail: null, required, overridable: true })
    expect(unmetItems([item('A', 'PASS'), item('B', 'FAIL'), item('C', 'FAIL', false), item('D', 'NOT_APPLICABLE')]).map((i) => i.code)).toEqual(['B'])
  })
})

describe('balances', () => {
  it('shows the side of a signed balance', () => {
    expect(sided(10)).toMatch(/Dr$/)
    expect(sided(-10)).toMatch(/Cr$/)
  })
})

describe('increment 4 helpers', async () => {
  const { utilization } = await import('./BudgetPage')
  const { formatTin } = await import('./SuppliersPage')
  const { splitList } = await import('./StatementsPage')
  it('computes budget used share', () => {
    expect(utilization({ budget: 200, available: 50 })).toBe(75)
    expect(utilization({ budget: 0, available: 0 })).toBeNull()
  })
  it('groups a TIN with its branch code', () => {
    expect(formatTin('12345678900000')).toBe('123-456-789-00000')
    expect(formatTin(null)).toBe('—')
  })
  it('splits layout lists', () => {
    expect(splitList(' 10, 20 ,,30')).toEqual(['10', '20', '30'])
  })
})

describe('payables and checks helpers', async () => {
  const { agingTotals } = await import('./PayablesPage')
  const { checkActions } = await import('./ChecksPage')
  it('totals aging buckets', () => {
    expect(agingTotals([{ bucket: '0-30', netAmount: 10 }, { bucket: '31-60', netAmount: 5 }, { bucket: '0-30', netAmount: 1 }]))
      .toEqual([{ bucket: '0-30', total: 11 }, { bucket: '31-60', total: 5 }])
  })
  it('never offers the preparer a signature, and releases only available checks', () => {
    const all = () => true
    expect(checkActions({ status: 'PREPARED', signed1: false, signed2: false, preparedByMe: true }, all)).toEqual(['cancel'])
    expect(checkActions({ status: 'PARTLY_SIGNED', signed1: true, signed2: false, preparedByMe: false }, all)).toEqual(['sign2', 'cancel'])
    expect(checkActions({ status: 'AVAILABLE', signed1: true, signed2: true, preparedByMe: false }, all)).toEqual(['release', 'cancel'])
    expect(checkActions({ status: 'RELEASED', signed1: true, signed2: true, preparedByMe: false }, all)).toEqual(['stale', 'lost', 'voidReleased'])
    expect(checkActions({ status: 'STALE', signed1: true, signed2: true, preparedByMe: false }, all)).toEqual(['replacement'])
    // the check-signing routing decides the order and whether a third signature is needed
    expect(checkActions({ status: 'PREPARED', signed1: false, signed2: false, preparedByMe: false, nextSignature: 1 }, all)).toEqual(['sign1', 'cancel'])
    expect(checkActions({ status: 'PARTLY_SIGNED', signed1: true, signed2: true, preparedByMe: false, nextSignature: 3 }, all)).toEqual(['sign3', 'cancel'])
  })
})

describe('bank reconciliation statement', async () => {
  const { reconRows } = await import('./BankReconPage')
  it('lays out bank and book sides with the difference', () => {
    const rows = reconRows({
      bankAccountCode: 'X', fundCode: 'OPERATING', asOf: '2026-10-22', bankBalance: 1000, bankBalanceDate: '2026-10-22',
      outstandingChecks: [], outstandingChecksTotal: 200, depositsInTransit: [], depositsInTransitTotal: 50, adjustedBankBalance: 850,
      bookBalance: 870, unbookedDebits: [{ debit: 20 } as never], unbookedCredits: [], adjustedBookBalance: 850, difference: 0,
    })
    expect(rows.map((r) => r.amount)).toEqual([1000, -200, 50, 850, 870, -20, 0, 850, 0])
  })
})

describe('revenue allocation helpers', async () => {
  const { ratesTotal, percent } = await import('./RevenuePage')
  it('adds ratios without floating-point noise and shows them as percentages', () => {
    expect(ratesTotal([{ fund: 'A', category: 'A', rate: 0.55 }, { fund: 'B', category: 'B', rate: 0.3 }, { fund: 'C', category: 'C', rate: 0.15 }])).toBe(1)
    expect(percent(0.55)).toBe('55%')
    expect(percent(0.0325)).toBe('3.25%')
  })
})

describe('receivables helpers', async () => {
  const { shortageOverage, remittanceLabel } = await import('./ReceivablesPage')
  it('shows a shortage as is and an overage in parentheses', () => {
    expect(shortageOverage(null)).toBe('—')
    expect(shortageOverage(0.5)).toContain('0.50')
    expect(shortageOverage(0.5)).not.toContain('(')
    expect(shortageOverage(-50)).toMatch(/^\(.*50\.00\)$/)
  })
  it('labels remittances by status and outcome', () => {
    expect(remittanceLabel({ status: 'APPLIED', outcome: 'EXACT' })).toBe('applied, exact')
    expect(remittanceLabel({ status: 'APPLIED', outcome: 'SHORT' })).toBe('applied, short')
    expect(remittanceLabel({ status: 'PENDING_RULE', outcome: null })).toBe('waiting for rule')
  })
  it('describes the approved rule for short and excess remittances in plain words (Inc 182)', async () => {
    const { allocationRuleText, excessText } = await import('./ReceivablesPage')
    const rule = { versionId: 'v', effectiveFrom: '2026-01-01', name: 'Short and excess remittances (demo)', basis: 'agency agreement',
      shortMethod: 'OLDEST_DRAW_PRO_RATA', fundPriority: [], excess: 'LATER_DUES_THEN_CREDIT', excessFund: 'OPERATING', inactiveExcess: 'REFUND' }
    const t = allocationRuleText(rule, (c) => (c === 'OPERATING' ? 'Operating Fund' : c))
    expect(t.short).toContain('oldest draw first')
    expect(t.excess).toContain("later dues")
    expect(t.excess).toContain('Operating Fund')
    expect(t.excess).not.toContain('OPERATING')
    expect(t.excess).toContain('refundable')
    const plain = allocationRuleText({ ...rule, shortMethod: 'FUND_PRIORITY', fundPriority: ['PRIZE', 'CHARITY'], excess: 'AGENT_CREDIT', inactiveExcess: 'AGENT_CREDIT' })
    expect(plain.short).toContain('PRIZE, then CHARITY')
    expect(plain.excess).not.toContain('refundable')
    expect(excessText({ excessAmount: 0, excessKind: null })).toBeNull()
    expect(excessText({ excessAmount: 100, excessKind: 'REFUND' })).toContain('refundable')
    expect(excessText({ excessAmount: 100, excessKind: 'CREDIT' })).toContain('credit')
  })
})

describe('collections helpers', async () => {
  const { actionTypesFor, describeRule } = await import('./ArCollections')
  const { advanceLabel, liquidationTotal } = await import('./EmployeeReceivablesPage')
  it('offers garnishment and legal endorsement only to authorized personnel', () => {
    expect(actionTypesFor(false).map((t) => t.value)).not.toContain('BANK_GARNISHMENT')
    expect(actionTypesFor(true).map((t) => t.value)).toContain('LEGAL_ENDORSEMENT')
  })
  it('describes penalty rules', () => {
    expect(describeRule({ code: 'L', name: 'Late', kind: 'OVERDUE', graceDays: 30, method: 'PERCENT_OF_OPEN', amount: null, rate: 0.02, fund: 'F', category: 'C' }))
      .toBe('2% of the open amount, once, after 30 days')
  })
  it('labels advances and totals liquidations', () => {
    expect(advanceLabel({ status: 'OUTSTANDING', daysOverdue: 5, liquidationPending: false })).toBe('5 days overdue')
    expect(advanceLabel({ status: 'OUTSTANDING', daysOverdue: 5, liquidationPending: true })).toBe('liquidation awaiting approval')
    expect(liquidationTotal([{ amount: '1000.10' }, { amount: '' }], '0.20')).toBe(1000.3)
  })
})

describe('procurement helpers', async () => {
  const { poStatusLabel, lineAmount } = await import('./ProcurementPage')
  it('reads delivery status against the expected date', () => {
    expect(poStatusLabel({ status: 'APPROVED', late: false, daysLate: 0 })).toBe('open')
    expect(poStatusLabel({ status: 'APPROVED', late: true, daysLate: 3 })).toBe('not served, 3 days late')
    expect(poStatusLabel({ status: 'PARTIALLY_SERVED', late: false, daysLate: 0 })).toBe('partially served')
    expect(poStatusLabel({ status: 'CANCEL_PENDING', late: false, daysLate: 0 })).toBe('cancel pending')
  })
  it('computes line amounts like the server', () => {
    expect(lineAmount('3', '33.33')).toBe(99.99)
    expect(lineAmount('', '5')).toBe(0)
  })
})

describe('inventory helpers', async () => {
  const { qty } = await import('./InventoryPage')
  it('shows quantities without trailing zeros', () => {
    expect(qty(10)).toBe('10')
    expect(qty(2.5)).toBe('2.5')
    expect(qty(null)).toBe('')
  })
})

describe('supplier invoice helpers', async () => {
  const { invoiceLines, linesTotal, exceptionLabel } = await import('./SupplierInvoices')
  const order = {
    lines: [
      { poLineId: 1, lineNo: 1, description: 'Pens', unit: 'box', ordered: 100, unitPrice: 10, accepted: 100, invoiced: 70, open: 30, openAmount: 300 },
      { poLineId: 2, lineNo: 2, description: 'Repair', unit: 'lot', ordered: 1, unitPrice: 500, accepted: 1, invoiced: 1, open: 0, openAmount: 0 },
    ],
  }
  it('pre-fills only what is accepted and not yet invoiced, at the PO price', () => {
    expect(invoiceLines(order)).toEqual([
      { poLineId: 1, include: true, quantity: '30', unitPrice: '10', discount: '' },
      { poLineId: 2, include: false, quantity: '', unitPrice: '500', discount: '' },
    ])
  })
  it('totals the included lines in centavos', () => {
    expect(linesTotal([{ poLineId: 1, include: true, quantity: '3', unitPrice: '0.335', discount: '' },
      { poLineId: 2, include: false, quantity: '1', unitPrice: '500', discount: '' }])).toBe(1.01)
    expect(linesTotal([{ poLineId: 1, include: true, quantity: '50', unitPrice: '10', discount: '25.10' }])).toBe(474.9)
  })
  it('labels exceptions and passes unknown codes through', () => {
    expect(exceptionLabel('QTY_NOT_RECEIVED')).toBe('Not received')
    expect(exceptionLabel('OTHER')).toBe('OTHER')
  })
})

describe('inventory movement helpers', async () => {
  const { signedQty, uncountedItems } = await import('./InventoryMovements')
  it('signs adjustment quantities by direction and refuses blanks and negatives', () => {
    expect(signedQty('REMOVE', '2')).toBe(-2)
    expect(signedQty('ADD', '1.5')).toBe(1.5)
    expect(signedQty('ADD', '')).toBeNull()
    expect(signedQty('REMOVE', '-3')).toBeNull()
  })
  it('lists the items still to count', () => {
    expect(uncountedItems([{ itemCode: 'A', countedQty: 0 }, { itemCode: 'B', countedQty: null }])).toEqual(['B'])
  })
})

describe('property helpers', async () => {
  const { statusLabel, accountabilityFor, canGroup } = await import('./PropertyPage')
  it('labels statuses', () => {
    expect(statusLabel('IN_STORAGE')).toBe('in storage')
    expect(statusLabel('UNSERVICEABLE')).toBe('unserviceable')
  })
  it('puts PPE on a PAR and semi-expendables on an ICS', () => {
    expect(accountabilityFor('PPE')).toBe('PAR')
    expect(accountabilityFor('SEMI_EXPENDABLE')).toBe('ICS')
  })
  it('groups only one kind of one fund on a document', () => {
    expect(canGroup([{ kind: 'PPE', fundCode: 'OPERATING' }, { kind: 'PPE', fundCode: 'OPERATING' }])).toBe(true)
    expect(canGroup([{ kind: 'PPE', fundCode: 'OPERATING' }, { kind: 'SEMI_EXPENDABLE', fundCode: 'OPERATING' }])).toBe(false)
    expect(canGroup([{ kind: 'PPE', fundCode: 'OPERATING' }, { kind: 'PPE', fundCode: 'CHARITY' }])).toBe(false)
    expect(canGroup([])).toBe(false)
  })
})

describe('billing helpers', async () => {
  const { code39, draftLine } = await import('./BillingPage')
  it('encodes Code 39 with start and stop characters and refuses what it cannot carry', () => {
    const c = code39('EB-1')!
    expect(c.bars).toHaveLength(6 * 5) // *, E, B, -, 1, * — five bars each
    expect(c.width).toBe(6 * 16) // 3 wide + 6 narrow elements, plus the gap, per character
    expect(code39('a_b')).toBeNull()
  })
  it('computes lines as the server does', () => {
    expect(draftLine('2', '5000', '500', { rate: 0.12, inclusive: false })).toEqual({ net: 9500, tax: 1140, total: 10640 })
    expect(draftLine('1', '250', '', { rate: 0.12, inclusive: true })).toEqual({ net: 223.21, tax: 26.79, total: 250 })
    expect(draftLine('3', '33.333', '', null)).toEqual({ net: 100, tax: 0, total: 100 })
  })
})
