package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Collections and deposits (TOR 10.2). A collecting officer issues a pre-numbered order of payment; a cashier (not
 * the same person, SOD-03) collects it in cash, check or both and issues the receipt, which posts Dr undeposited
 * collections / Cr the account of each nature of collection. Deposits move undeposited receipts of one fund to a bank
 * account of that fund. A receipt is cancelled only with approval, before it is deposited: its number stays on record
 * as void and its journal is reversed. All accounts come from approved posting rules.
 */
@Service
class CollectionService {

    static final String ISSUE_OP = "cash:op:issue";
    static final String ISSUE_RECEIPT = "cash:receipt:issue";
    static final String DEPOSIT = "cash:deposit:create";
    static final String REPORT = "cash:report:read";
    static final String CANCEL_WORKFLOW = "CASH_RECEIPT_CANCEL";
    static final String MODULE = "cashmanagement";
    /** Posting-rule keys (G §4). PCSO maps each to its accounts; nothing is assumed here. */
    static final String EVENT = "COLLECTION";
    static final String UNDEPOSITED = "UNDEPOSITED";
    static final String REVENUE = "REVENUE";
    /** Number series PCSO configures (with approved formats) before first use. */
    static final String OP_SERIES = "ORDER_OF_PAYMENT";
    static final String RECEIPT_SERIES = "CASH_RECEIPT";
    static final String DEPOSIT_SERIES = "DEPOSIT_SLIP";

    private final OrderOfPaymentRepository ops;
    private final ReceiptRepository receipts;
    private final DepositRepository deposits;
    private final BankAccountRepository banks;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final NumberingApi numbering;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    CollectionService(OrderOfPaymentRepository ops, ReceiptRepository receipts, DepositRepository deposits,
            BankAccountRepository banks, PostingApi posting, AccountDetermination rules, NumberingApi numbering,
            OrgDirectory org, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock,
            AuditTrail audit) {
        this.ops = ops;
        this.receipts = receipts;
        this.deposits = deposits;
        this.banks = banks;
        this.posting = posting;
        this.rules = rules;
        this.numbering = numbering;
        this.org = org;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record OpLineInput(String nature, String description, BigDecimal amount) {
    }

    record OpInput(String fundCode, UUID orgUnitId, String payorName, String payorAddress, String payorTin, String reference,
            List<OpLineInput> lines) {
    }

    record OpView(UUID id, String opNo, String fundCode, String orgUnitCode, String payorName, String payorAddress,
            String payorTin, LocalDate opDate, String reference, BigDecimal totalAmount, String status, String cancelReason,
            List<OpLineInput> lines) {
    }

    record PaymentInput(String method, BigDecimal amount, String checkNo, String checkBank, LocalDate checkDate) {
    }

    record ReceiptView(UUID id, String receiptNo, String opNo, String fundCode, String orgUnitCode, String payorName,
            String payorAddress, String payorTin, LocalDate receiptDate, BigDecimal totalAmount, BigDecimal cash,
            BigDecimal check, String status, String depositNo, UUID journalId, String cancelReason, List<PaymentInput> payments,
            List<OpLineInput> natures) {
    }

    record DepositView(UUID id, String depositNo, String bankAccountCode, String fundCode, LocalDate depositDate,
            BigDecimal totalCash, BigDecimal totalCheck, BigDecimal totalAmount, UUID journalId, List<String> receiptNos) {
    }

    record RegisterTotals(String fundCode, BigDecimal cash, BigDecimal check, BigDecimal collected, BigDecimal deposited,
            BigDecimal undeposited) {
    }

    record Register(LocalDate from, LocalDate to, List<ReceiptView> receipts, List<DepositView> deposits,
            List<RegisterTotals> totalsByFund) {
    }

    // --- orders of payment ---

    /** Natures of collection = subtypes with an approved COLLECTION/REVENUE posting rule. */
    @Transactional(readOnly = true)
    public List<String> natures() {
        access.require(REPORT);
        return rules.subtypes(EVENT, REVENUE, clock.today());
    }

    @Transactional
    public OpView issueOrder(OpInput in) {
        access.require(ISSUE_OP);
        var today = clock.today();
        var problems = new ArrayList<DomainException.Violation>();
        var fund = in.fundCode() == null ? null : in.fundCode().trim().toUpperCase();
        if (fund == null || !org.fundIsActive(fund)) {
            problems.add(v("fundCode", "UNKNOWN_FUND", "Choose an active fund"));
        }
        var unit = in.orgUnitId() == null ? java.util.Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(in.orgUnitId(), today);
        if (unit.isEmpty()) {
            problems.add(v("orgUnitId", "UNKNOWN_ORG_UNIT", "Choose the collecting office"));
        }
        if (in.payorName() == null || in.payorName().isBlank()) {
            problems.add(v("payorName", "REQUIRED", "The payor's name is required (TOR 10.2.3)"));
        }
        var natures = new HashSet<>(rules.subtypes(EVENT, REVENUE, today));
        var lines = new ArrayList<OpLine>();
        var input = in.lines() == null ? List.<OpLineInput>of() : in.lines();
        if (input.isEmpty()) {
            problems.add(v("lines", "REQUIRED", "Add at least one charge"));
        }
        for (int i = 0; i < input.size(); i++) {
            var l = input.get(i);
            var nature = l.nature() == null ? null : l.nature().trim().toUpperCase();
            if (nature == null || !natures.contains(nature)) {
                problems.add(v("lines[" + i + "].nature", "UNKNOWN_NATURE", "Line " + (i + 1) + ": choose a nature of collection that "
                        + "has an approved posting rule"));
            }
            if (l.amount() == null || l.amount().signum() <= 0 || l.amount().stripTrailingZeros().scale() > 2) {
                problems.add(v("lines[" + i + "].amount", "INVALID_AMOUNT", "Line " + (i + 1) + ": a positive amount in centavos"));
            }
            lines.add(new OpLine(i + 1, nature, blank(l.description()), l.amount()));
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_ORDER_OF_PAYMENT", "The order of payment has errors", problems);
        }
        var opId = UUID.randomUUID();
        var number = numbering.allocate(OP_SERIES, scope(fund, unit.get().code()), today, "ORDER_OF_PAYMENT", opId.toString());
        var op = ops.save(new OrderOfPayment(number.number(), fund, unit.get().id(), in.payorName().trim(), blank(in.payorAddress()),
                blank(in.payorTin()), today, blank(in.reference()), lines, currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of(MODULE, "collections", "OP_ISSUED").object("OrderOfPayment", op.getOpNo())
                .after(Map.of("total", op.getTotalAmount().toPlainString(), "fund", fund)).build());
        return view(op);
    }

    @Transactional
    public OpView cancelOrder(UUID id, String reason) {
        access.require(ISSUE_OP);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        var op = ops.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Order of payment"));
        op = ops.lockById(op.getId()).orElseThrow();
        op.cancel(reason.trim());
        audit.record(AuditEntry.of(MODULE, "collections", "OP_CANCELLED").object("OrderOfPayment", op.getOpNo()).reason(reason).build());
        return view(op);
    }

    @Transactional(readOnly = true)
    public List<OpView> orders(String status, LocalDate from, LocalDate to) {
        access.require(REPORT);
        OrderOfPayment.Status s = status == null || status.isBlank() ? null : OrderOfPayment.Status.valueOf(status);
        var f = from == null ? clock.today().minusDays(30) : from;
        var t = to == null ? clock.today() : to;
        return ops.search(s, f, t, PageRequest.of(0, 500)).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public OpView order(String opNo) {
        access.require(REPORT);
        return view(ops.findByOpNo(opNo).orElseThrow(() -> new Errors.NotFound("Order of payment " + opNo)));
    }

    // --- receipts ---

    @Transactional
    public ReceiptView issueReceipt(String opNo, List<PaymentInput> payments) {
        access.require(ISSUE_RECEIPT);
        var found = ops.findByOpNo(opNo).orElseThrow(() -> new Errors.NotFound("Order of payment " + opNo));
        var op = ops.lockById(found.getId()).orElseThrow();
        if (op.getStatus() != OrderOfPayment.Status.OPEN) {
            throw new Errors.Conflict("OP_STATUS", "Order of payment " + opNo + " is " + op.getStatus());
        }
        var cashier = currentUser.requireId();
        if (op.getIssuedBy() == cashier) {
            throw new Errors.SodViolation("SOD-03", "You issued this order of payment; another person must collect it");
        }
        var problems = new ArrayList<DomainException.Violation>();
        var list = new ArrayList<ReceiptPayment>();
        var sum = BigDecimal.ZERO;
        var input = payments == null ? List.<PaymentInput>of() : payments;
        for (int i = 0; i < input.size(); i++) {
            var p = input.get(i);
            var method = p.method() == null ? "" : p.method().trim().toUpperCase();
            if (!method.equals("CASH") && !method.equals("CHECK")) {
                problems.add(v("payments[" + i + "].method", "INVALID_METHOD", "Payment " + (i + 1) + ": CASH or CHECK (TOR 10.2.1)"));
                continue;
            }
            if (p.amount() == null || p.amount().signum() <= 0 || p.amount().stripTrailingZeros().scale() > 2) {
                problems.add(v("payments[" + i + "].amount", "INVALID_AMOUNT", "Payment " + (i + 1) + ": a positive amount in centavos"));
                continue;
            }
            if (method.equals("CHECK") && (blank(p.checkNo()) == null || blank(p.checkBank()) == null || p.checkDate() == null)) {
                problems.add(v("payments[" + i + "]", "CHECK_DETAILS", "Payment " + (i + 1) + ": check number, bank and date are required"));
                continue;
            }
            sum = sum.add(p.amount());
            list.add(new ReceiptPayment(method, p.amount(), method.equals("CHECK") ? p.checkNo().trim() : null,
                    method.equals("CHECK") ? p.checkBank().trim() : null, method.equals("CHECK") ? p.checkDate() : null));
        }
        if (problems.isEmpty() && sum.compareTo(op.getTotalAmount()) != 0) {
            problems.add(v("payments", "AMOUNT_MISMATCH", "Payments total " + sum.toPlainString() + "; the order of payment is for "
                    + op.getTotalAmount().toPlainString()));
        }
        if (input.isEmpty()) {
            problems.add(v("payments", "REQUIRED", "Record how the payor paid"));
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_RECEIPT", "The receipt has errors", problems);
        }
        var today = clock.today();
        var unit = org.unit(op.getOrgUnitId()).orElseThrow();
        var receiptId = UUID.randomUUID();
        var number = numbering.allocate(RECEIPT_SERIES, scope(op.getFundCode(), unit.code()), today, "CASH_RECEIPT", receiptId.toString());
        var r = receipts.save(new Receipt(number.number(), number.id(), op, today, list, cashier, clock.now()));
        op.paid();
        var lines = new ArrayList<PostingApi.Line>();
        lines.add(new PostingApi.Line(rules.account(EVENT, UNDEPOSITED, op.getFundCode(), null, today), op.getFundCode(),
                unit.publicId(), op.getTotalAmount(), null, "Collection " + r.getReceiptNo(), null, null));
        for (var l : op.getLines()) {
            lines.add(new PostingApi.Line(rules.account(EVENT, REVENUE, op.getFundCode(), l.getNature(), today), op.getFundCode(),
                    unit.publicId(), null, l.getAmount(), l.getDescription() == null ? l.getNature() : l.getDescription(), null, null));
        }
        var posted = posting.post(new PostingApi.PostingRequest(MODULE, "CASH_RECEIPT", r.getReceiptNo(), "ISSUED",
                "cash-receipt:" + r.getPublicId(), today, today, false, "Collection from " + op.getPayorName() + " (" + r.getReceiptNo()
                + ", " + op.getOpNo() + ")", lines));
        r.posted(posted.journalId());
        audit.record(AuditEntry.of(MODULE, "collections", "RECEIPT_ISSUED").object("Receipt", r.getReceiptNo())
                .transactionRef(op.getOpNo()).after(Map.of("total", r.getTotalAmount().toPlainString(),
                        "cash", r.total("CASH").toPlainString(), "check", r.total("CHECK").toPlainString())).build());
        return view(r);
    }

    @Transactional(readOnly = true)
    public ReceiptView receipt(UUID id) {
        access.require(REPORT);
        return view(receipts.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Receipt")));
    }

    @Transactional(readOnly = true)
    public List<ReceiptView> undeposited(String fund) {
        access.require(REPORT);
        return receipts.undeposited(fund == null || fund.isBlank() ? null : fund.trim().toUpperCase()).stream().map(this::view).toList();
    }

    @Transactional
    public ReceiptView requestCancel(UUID receiptId, String reason) {
        access.require(ISSUE_RECEIPT);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State why the receipt must be cancelled");
        }
        var r = receipts.lockByPublicId(receiptId).orElseThrow(() -> new Errors.NotFound("Receipt"));
        r.cancelRequested(reason.trim());
        audit.record(AuditEntry.of(MODULE, "collections", "RECEIPT_CANCEL_REQUESTED").object("Receipt", r.getReceiptNo())
                .severity(AuditEntry.Severity.MEDIUM).reason(reason).build());
        workflow.start(new WorkflowApi.StartRequest(CANCEL_WORKFLOW, r.getPublicId().toString(), "Cancel receipt " + r.getReceiptNo()
                + " (" + r.getPayorName() + ")", r.getTotalAmount(), "PHP", r.getFundCode(), r.getOrgUnitId(), Set.of()));
        return view(r);
    }

    @Transactional
    void completeCancel(WorkflowEvents.InstanceCompleted e) {
        var r = receipts.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        if (e.outcome() == WorkflowEvents.Outcome.APPROVED) {
            if (r.getDepositId() != null) {
                throw new Errors.RuleViolation("RECEIPT_DEPOSITED", "Receipt " + r.getReceiptNo() + " was deposited meanwhile");
            }
            var reversal = posting.reverse(r.getJournalId(), clock.today(), "Receipt " + r.getReceiptNo() + " cancelled: "
                    + r.getCancelReason(), MODULE);
            numbering.voidNumber(r.getNumberAllocationId(), r.getCancelReason());
            r.cancelled(reversal.journalId());
            ops.lockById(r.getOpId()).orElseThrow().reopen(); // the payor's obligation is open again
            audit.record(AuditEntry.of(MODULE, "collections", "RECEIPT_CANCELLED").object("Receipt", r.getReceiptNo())
                    .severity(AuditEntry.Severity.HIGH).reason(r.getCancelReason()).build());
        } else {
            r.cancelRefused();
        }
    }

    // --- deposits ---

    @Transactional
    public DepositView deposit(UUID bankAccountId, LocalDate date, List<UUID> receiptIds) {
        access.require(DEPOSIT);
        var bank = banks.findByPublicId(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        if (!bank.active()) {
            throw new Errors.RuleViolation("BANK_ACCOUNT_CLOSED", "Bank account " + bank.getCode() + " is closed");
        }
        if (receiptIds == null || receiptIds.isEmpty()) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the receipts to deposit");
        }
        var d = date == null ? clock.today() : date;
        if (d.isAfter(clock.today())) {
            throw new Errors.RuleViolation("FUTURE_DATE", "A deposit cannot be dated in the future");
        }
        var locked = receipts.lockByPublicIds(new HashSet<>(receiptIds));
        if (locked.size() != new HashSet<>(receiptIds).size()) {
            throw new Errors.NotFound("Receipt");
        }
        var cash = BigDecimal.ZERO;
        var check = BigDecimal.ZERO;
        for (var r : locked) {
            if (!r.getFundCode().equals(bank.getFundCode())) {
                throw new Errors.RuleViolation("FUND_MISMATCH", "Receipt " + r.getReceiptNo() + " is " + r.getFundCode()
                        + " money; bank account " + bank.getCode() + " is for " + bank.getFundCode());
            }
            if (r.getReceiptDate().isAfter(d)) {
                throw new Errors.RuleViolation("DEPOSIT_BEFORE_RECEIPT", "Receipt " + r.getReceiptNo() + " is dated after the deposit");
            }
            cash = cash.add(r.total("CASH"));
            check = check.add(r.total("CHECK"));
        }
        var total = cash.add(check);
        var unit = org.unit(bank.getOrgUnitId()).orElseThrow();
        var depositId = UUID.randomUUID();
        var number = numbering.allocate(DEPOSIT_SERIES, scope(bank.getFundCode(), unit.code()), d, "DEPOSIT_SLIP", depositId.toString());
        var posted = posting.post(new PostingApi.PostingRequest(MODULE, "DEPOSIT", number.number(), "DEPOSITED", "deposit:" + depositId,
                d, d, false, "Deposit " + number.number() + " to " + bank.getCode(), List.of(
                        new PostingApi.Line(bank.getGlAccountCode(), bank.getFundCode(), unit.publicId(), total, null,
                                "Deposit " + number.number(), null, null),
                        new PostingApi.Line(rules.account(EVENT, UNDEPOSITED, bank.getFundCode(), null, d), bank.getFundCode(),
                                unit.publicId(), null, total, "Deposit " + number.number(), null, null))));
        var dep = deposits.saveAndFlush(new Deposit(number.number(), bank.getId(), bank.getFundCode(), d, cash, check, posted.journalId(),
                currentUser.requireId(), clock.now()));
        locked.forEach(r -> r.deposited(dep.getId()));
        audit.record(AuditEntry.of(MODULE, "deposits", "DEPOSIT_RECORDED").object("Deposit", dep.getDepositNo())
                .after(Map.of("bank", bank.getCode(), "total", total.toPlainString(), "receipts", locked.size())).build());
        return view(dep);
    }

    // --- register (TOR 10.2.8, 10.2.9, 10.1.14(2)) ---

    @Transactional(readOnly = true)
    public Register register(LocalDate from, LocalDate to) {
        access.require(REPORT);
        if (from == null || to == null || to.isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Give a from and to date, from not after to");
        }
        var rs = receipts.between(from, to).stream().map(this::view).toList();
        var ds = deposits.between(from, to).stream().map(this::view).toList();
        var totals = new TreeMap<String, BigDecimal[]>();
        for (var r : rs) {
            if (r.status().equals("CANCELLED")) {
                continue;
            }
            var t = totals.computeIfAbsent(r.fundCode(), k -> zeros());
            t[0] = t[0].add(r.cash());
            t[1] = t[1].add(r.check());
            t[2] = t[2].add(r.totalAmount());
            if (r.depositNo() == null) {
                t[4] = t[4].add(r.totalAmount());
            }
        }
        for (var d : ds) {
            var t = totals.computeIfAbsent(d.fundCode(), k -> zeros());
            t[3] = t[3].add(d.totalAmount());
        }
        var out = totals.entrySet().stream().map(e -> new RegisterTotals(e.getKey(), e.getValue()[0], e.getValue()[1],
                e.getValue()[2], e.getValue()[3], e.getValue()[4])).toList();
        return new Register(from, to, rs, ds, out);
    }

    private static BigDecimal[] zeros() {
        return new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
    }

    // --- views ---

    private OpView view(OrderOfPayment o) {
        return new OpView(o.getPublicId(), o.getOpNo(), o.getFundCode(), org.unit(o.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null),
                o.getPayorName(), o.getPayorAddress(), o.getPayorTin(), o.getOpDate(), o.getReference(), o.getTotalAmount(),
                o.getStatus().name(), o.getCancelReason(), o.getLines().stream()
                        .map(l -> new OpLineInput(l.getNature(), l.getDescription(), l.getAmount())).toList());
    }

    private ReceiptView view(Receipt r) {
        var op = ops.findById(r.getOpId()).orElseThrow();
        var depositNo = r.getDepositId() == null ? null : deposits.findById(r.getDepositId()).map(Deposit::getDepositNo).orElse(null);
        return new ReceiptView(r.getPublicId(), r.getReceiptNo(), op.getOpNo(), r.getFundCode(),
                org.unit(r.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null), r.getPayorName(), r.getPayorAddress(),
                r.getPayorTin(), r.getReceiptDate(), r.getTotalAmount(), r.total("CASH"), r.total("CHECK"), r.getStatus().name(),
                depositNo, r.getJournalId(), r.getCancelReason(), r.getPayments().stream().map(p -> new PaymentInput(p.getMethod(),
                        p.getAmount(), p.getCheckNo(), p.getCheckBank(), p.getCheckDate())).toList(),
                op.getLines().stream().map(l -> new OpLineInput(l.getNature(), l.getDescription(), l.getAmount())).toList());
    }

    private DepositView view(Deposit d) {
        var bank = banks.findById(d.getBankAccountId()).orElseThrow();
        return new DepositView(d.getPublicId(), d.getDepositNo(), bank.getCode(), d.getFundCode(), d.getDepositDate(),
                d.getTotalCash(), d.getTotalCheck(), d.getTotalAmount(), d.getJournalId(),
                receipts.findByDepositId(d.getId()).stream().map(Receipt::getReceiptNo).toList());
    }

    static Map<String, String> scope(String fund, String unitCode) {
        return Map.of("FUND", fund, "ORG_UNIT", unitCode);
    }

    private static DomainException.Violation v(String f, String c, String m) {
        return new DomainException.Violation(f, c, m);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
