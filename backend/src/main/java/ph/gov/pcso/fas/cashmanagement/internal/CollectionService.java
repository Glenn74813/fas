package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.time.Instant;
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
import ph.gov.pcso.fas.billing.EInvoicing;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;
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
    /** Card payments taken at the counter until the acquiring bank settles them (CL-021 demo). */
    static final String CARD_CLEARING = "CARD_CLEARING";
    /** The acquiring bank's merchant discount fee withheld on settlement. */
    static final String CARD_FEES = "CARD_FEES";
    /** Ways a payor may pay at the counter: cash and checks (TOR 10.2.1), and card and bank transfer (CL-021 demo). */
    static final List<String> METHODS = List.of("CASH", "CHECK", "CARD", "BANK_TRANSFER");
    static final List<String> CARD_BRANDS = List.of("VISA", "MASTERCARD", "JCB", "AMEX", "UNIONPAY", "BANCNET", "OTHER");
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
    private final EInvoicing einvoicing;
    private final ReportingDimensions dimensions;
    private final DataValidation validation;
    private final CollectionDesk desk;
    private final CollectionRules collectionRules;
    private ReceiptNumbering receiptNumbering;
    private CardSettlements settlements;

    @org.springframework.beans.factory.annotation.Autowired
    void cardSettlements(CardSettlements settlements) {
        this.settlements = settlements;
    }

    /** The office's receipt series and the cashier's code in it (CL-022). */
    @org.springframework.beans.factory.annotation.Autowired
    void receiptNumbering(ReceiptNumbering receiptNumbering) {
        this.receiptNumbering = receiptNumbering;
    }

    CollectionService(CollectionDesk desk, CollectionRules collectionRules, DataValidation validation, EInvoicing einvoicing, OrderOfPaymentRepository ops, ReceiptRepository receipts, DepositRepository deposits,
            BankAccountRepository banks, PostingApi posting, AccountDetermination rules, NumberingApi numbering,
            OrgDirectory org, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock,
            AuditTrail audit, ReportingDimensions dimensions) {
        this.validation = validation;
        this.desk = desk;
        this.collectionRules = collectionRules;
        this.dimensions = dimensions;
        this.ops = ops;
        this.einvoicing = einvoicing;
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

    /** @param payorEmail where the receipt is sent electronically (optional) */
    record OpInput(String fundCode, UUID orgUnitId, String payorName, String payorAddress, String payorTin, String reference,
            List<OpLineInput> lines, String payorEmail) {
        OpInput(String fundCode, UUID orgUnitId, String payorName, String payorAddress, String payorTin, String reference, List<OpLineInput> lines) {
            this(fundCode, orgUnitId, payorName, payorAddress, payorTin, reference, lines, null);
        }
    }

    record OpView(UUID id, String opNo, String fundCode, String orgUnitCode, String payorName, String payorAddress,
            String payorTin, LocalDate opDate, String reference, BigDecimal totalAmount, String status, String cancelReason,
            List<OpLineInput> lines, String payorEmail) {
    }

    /**
     * One way the payor paid. CASH; CHECK with its number, bank and date; CARD with its brand, the last four digits of
     * the card (never the full number), the terminal and the approval code; BANK_TRANSFER with the payor's bank, the
     * transfer's reference and date and the PCSO account it credited ({@code creditedAccountId}). On a receipt shown,
     * {@code creditedAccountCode} names that account and {@code settlementRef} the card settlement that cleared a card payment.
     */
    record PaymentInput(String method, BigDecimal amount, String checkNo, String checkBank, LocalDate checkDate, String cardBrand, String cardLast4,
            String terminalId, String approvalCode, String transferBank, String transferRef, LocalDate transferDate, UUID creditedAccountId,
            String creditedAccountCode, String settlementRef) {

        PaymentInput(String method, BigDecimal amount, String checkNo, String checkBank, LocalDate checkDate) {
            this(method, amount, checkNo, checkBank, checkDate, null, null, null, null, null, null, null, null, null, null);
        }

        static PaymentInput card(BigDecimal amount, String brand, String last4, String terminalId, String approvalCode) {
            return new PaymentInput("CARD", amount, null, null, null, brand, last4, terminalId, approvalCode, null, null, null, null, null, null);
        }

        static PaymentInput transfer(BigDecimal amount, String bank, String reference, LocalDate date, UUID creditedAccountId) {
            return new PaymentInput("BANK_TRANSFER", amount, null, null, null, null, null, null, null, bank, reference, date, creditedAccountId, null, null);
        }
    }

    record ReceiptView(UUID id, String receiptNo, String opNo, String fundCode, String orgUnitCode, String payorName,
            String payorAddress, String payorTin, LocalDate receiptDate, BigDecimal totalAmount, BigDecimal cash,
            BigDecimal check, String status, String depositNo, UUID journalId, String cancelReason, List<PaymentInput> payments,
            List<OpLineInput> natures, String payorEmail, EInvoicing.Online online, Instant issuedAt, String journalNo, Instant postedAt,
            BigDecimal card, BigDecimal bankTransfer) {
    }

    record DepositView(UUID id, String depositNo, String bankAccountCode, String fundCode, LocalDate depositDate,
            BigDecimal totalCash, BigDecimal totalCheck, BigDecimal totalAmount, UUID journalId, List<String> receiptNos) {
    }

    /** {@code card} and {@code bankTransfer}: collected by card and by transfer, which reach the bank without a deposit slip. */
    record RegisterTotals(String fundCode, BigDecimal cash, BigDecimal check, BigDecimal collected, BigDecimal deposited,
            BigDecimal undeposited, BigDecimal card, BigDecimal bankTransfer) {
    }

    /** {@code coverage}: the reporting dimension covered (TOR 1.2), empty for all offices. */
    record Register(LocalDate from, LocalDate to, List<ReceiptView> receipts, List<DepositView> deposits,
            List<RegisterTotals> totalsByFund, String coverage) {
    }

    // --- orders of payment ---

    /** Natures of collection = subtypes with an approved COLLECTION/REVENUE posting rule. */
    @Transactional(readOnly = true)
    public List<String> natures() {
        access.requireAny(REPORT);
        return rules.subtypes(EVENT, REVENUE, clock.today());
    }

    @Transactional
    public OpView issueOrder(OpInput in) {
        access.requireAny(ISSUE_OP);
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
        var email = blank(in.payorEmail());
        if (email != null && (!email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$") || email.length() > 254)) {
            problems.add(v("payorEmail", "INVALID_EMAIL", "Give the payor's e-mail address as name@domain"));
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
        // TOR 10.2.3: a receipt is either an invoice (sales) or an acknowledgment receipt (other collections), never both
        var ackNatures = collectionRules.on(today).natures();
        if (!ackNatures.isEmpty() && lines.stream().anyMatch(l -> l.getNature() != null && ackNatures.contains(l.getNature()))
                && lines.stream().anyMatch(l -> l.getNature() != null && !ackNatures.contains(l.getNature()))) {
            problems.add(v("lines", "MIXED_DOCUMENTS", "Charges for sales (invoiced) and other collections (acknowledgment receipt) need separate "
                    + "orders of payment"));
        }
        // TOR 1.11, 1.12: the user-defined rules for orders of payment and receipts
        problems.addAll(validation.check(CashValidationTargets.RECEIPT, today, CashValidationTargets.receipt(fund, unit.map(OrgDirectory.UnitRef::code)
                .orElse(null), blank(in.payorName()), blank(in.payorAddress()), blank(in.payorTin()), email, blank(in.reference()), today,
                input.stream().map(l -> DataValidation.values("nature", l.nature(), "description", blank(l.description()), "amount", l.amount())).toList())));
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_ORDER_OF_PAYMENT", "The order of payment has errors", problems);
        }
        access.require(ISSUE_OP, AccessGuard.Scope.of(unit.get().id(), fund));
        var opId = UUID.randomUUID();
        var number = numbering.allocate(OP_SERIES, scope(fund, unit.get().code()), today, "ORDER_OF_PAYMENT", opId.toString());
        var op = ops.save(new OrderOfPayment(number.number(), fund, unit.get().id(), in.payorName().trim(), blank(in.payorAddress()),
                blank(in.payorTin()), email, today, blank(in.reference()), lines, currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of(MODULE, "collections", "OP_ISSUED").object("OrderOfPayment", op.getOpNo())
                .after(Map.of("total", op.getTotalAmount().toPlainString(), "fund", fund)).build());
        return view(op);
    }

    @Transactional
    public OpView cancelOrder(UUID id, String reason) {
        access.requireAny(ISSUE_OP);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        var op = ops.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Order of payment"));
        access.requireRecord(ISSUE_OP, op.getOrgUnitId(), op.getFundCode(), "Order of payment");
        op = ops.lockById(op.getId()).orElseThrow();
        op.cancel(reason.trim());
        audit.record(AuditEntry.of(MODULE, "collections", "OP_CANCELLED").object("OrderOfPayment", op.getOpNo()).reason(reason).build());
        return view(op);
    }

    @Transactional(readOnly = true)
    public List<OpView> orders(String status, LocalDate from, LocalDate to) {
        var visible = access.requireAny(REPORT);
        OrderOfPayment.Status s = status == null || status.isBlank() ? null : OrderOfPayment.Status.valueOf(status);
        var f = from == null ? clock.today().minusDays(30) : from;
        var t = to == null ? clock.today() : to;
        if (visible.everything()) {
            return ops.search(s, f, t, PageRequest.of(0, 500)).stream().map(this::view).toList();
        }
        // a branch user: the latest 500 of their offices' orders (Inc 164)
        var out = new ArrayList<OpView>();
        for (int page = 0; out.size() < 500; page++) {
            var batch = ops.search(s, f, t, PageRequest.of(page, 500));
            batch.stream().filter(o -> visible.allows(o.getOrgUnitId(), o.getFundCode())).limit(500 - out.size()).map(this::view).forEach(out::add);
            if (batch.size() < 500) {
                break;
            }
        }
        return out;
    }

    @Transactional(readOnly = true)
    public OpView order(String opNo) {
        access.requireAny(REPORT);
        var op = ops.findByOpNo(opNo).orElseThrow(() -> new Errors.NotFound("Order of payment " + opNo));
        access.requireRecord(REPORT, op.getOrgUnitId(), op.getFundCode(), "Order of payment " + opNo);
        return view(op);
    }

    // --- receipts ---

    @Transactional
    public ReceiptView issueReceipt(String opNo, List<PaymentInput> payments) {
        return issueReceipt(opNo, payments, null);
    }

    /**
     * Collects an order of payment in full (TOR 10.2.1): cash, one or more checks, or both. {@code cashTendered}: the
     * cash the payor handed over when it is more than the cash part, so the change is computed and kept (optional).
     */
    @Transactional
    public ReceiptView issueReceipt(String opNo, List<PaymentInput> payments, BigDecimal cashTendered) {
        access.requireAny(ISSUE_RECEIPT);
        var found = ops.findByOpNo(opNo).orElseThrow(() -> new Errors.NotFound("Order of payment " + opNo));
        access.requireRecord(ISSUE_RECEIPT, found.getOrgUnitId(), found.getFundCode(), "Order of payment " + opNo);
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
            if (!METHODS.contains(method)) {
                problems.add(v("payments[" + i + "].method", "INVALID_METHOD", "Payment " + (i + 1) + ": cash, check, card or bank transfer"));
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
            var checkProblem = method.equals("CHECK") ? collectionRules.checkDateProblem(p.checkDate(), clock.today()) : null;
            if (checkProblem != null) {
                problems.add(v("payments[" + i + "].checkDate", "CHECK_DATE", "Payment " + (i + 1) + ": " + checkProblem));
                continue;
            }
            if (method.equals("CARD") || method.equals("BANK_TRANSFER")) {
                var other = otherPayment(i, method, p, op.getFundCode(), problems);
                if (other != null) {
                    sum = sum.add(p.amount());
                    list.add(other);
                }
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
        if (problems.isEmpty()) {
            problems.addAll(CollectionDesk.tenderProblems(cashTendered, list.stream().filter(x -> x.getMethod().equals("CASH"))
                    .map(ReceiptPayment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add)));
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_RECEIPT", "The receipt has errors", problems);
        }
        var today = clock.today();
        var unit = org.unit(op.getOrgUnitId()).orElseThrow();
        validation.enforce(CashValidationTargets.RECEIPT, today, CashValidationTargets.receipt(op, unit.code(), today), "official receipt");
        var receiptId = UUID.randomUUID();
        // CL-022: the office's series, per cashier where PCSO keeps one (cash.receipt-numbering)
        var series = receiptNumbering == null ? new ReceiptNumbering.Use(RECEIPT_SERIES, scope(op.getFundCode(), unit.code()), null)
                : receiptNumbering.use(op.getFundCode(), unit.publicId(), unit.code(), cashier, today);
        var number = numbering.allocate(series.series(), series.scope(), today, "CASH_RECEIPT", receiptId.toString());
        var r = receipts.save(new Receipt(number.number(), number.id(), op, today, list, cashier, clock.now()));
        op.paid();
        var lines = new ArrayList<PostingApi.Line>();
        // cash and checks wait in undeposited collections for the deposit slip; a card payment waits for the acquiring
        // bank's settlement; a bank transfer is already in the PCSO account it credited
        var toDeposit = r.total("CASH").add(r.total("CHECK"));
        if (toDeposit.signum() > 0) {
            lines.add(new PostingApi.Line(rules.account(EVENT, UNDEPOSITED, op.getFundCode(), null, today), op.getFundCode(),
                    unit.publicId(), toDeposit, null, "Collection " + r.getReceiptNo(), null, null));
        }
        if (r.total("CARD").signum() > 0) {
            lines.add(new PostingApi.Line(rules.account(EVENT, CARD_CLEARING, op.getFundCode(), null, today), op.getFundCode(),
                    unit.publicId(), r.total("CARD"), null, "Card payment " + r.getReceiptNo() + ", to be settled by the acquiring bank", null, null));
        }
        for (var p : r.getPayments()) {
            if ("BANK_TRANSFER".equals(p.getMethod())) {
                var credited = banks.findById(p.getCreditedAccountId()).orElseThrow();
                lines.add(new PostingApi.Line(credited.getGlAccountCode(), op.getFundCode(), unit.publicId(), p.getAmount(), null,
                        "Bank transfer " + p.getTransferRef() + " to " + credited.getCode() + " (" + r.getReceiptNo() + ")", null, null));
            }
        }
        for (var l : op.getLines()) {
            lines.add(new PostingApi.Line(rules.account(EVENT, REVENUE, op.getFundCode(), l.getNature(), today), op.getFundCode(),
                    unit.publicId(), null, l.getAmount(), l.getDescription() == null ? l.getNature() : l.getDescription(), null, null));
        }
        var posted = posting.post(new PostingApi.PostingRequest(MODULE, "CASH_RECEIPT", r.getReceiptNo(), "ISSUED",
                "cash-receipt:" + r.getPublicId(), today, today, false, "Collection from " + op.getPayorName() + " (" + r.getReceiptNo()
                + ", " + op.getOpNo() + ")", lines).approvedBy(cashier, r.getIssuedAt(), null, null));
        r.posted(posted.journalId());
        receipts.flush();
        desk.attach(r.getId(), cashier, r.total("CASH"), cashTendered); // TOR 10.2.4: the cashier's session; the change given
        // the receipt as an e-invoice: queued for the BIR and made available to the payor (RMC 98-2026)
        einvoicing.issued(new EInvoicing.CashierReceipt(r.getPublicId(), r.getReceiptNo(), today, op.getPayorName(), op.getPayorTin(), op.getPayorAddress(),
                op.getPayorEmail(), op.getLines().stream().map(l -> new EInvoicing.Item(l.getDescription(), l.getNature(), l.getAmount())).toList(),
                paymentMethod(r), op.getOpNo()));
        audit.record(AuditEntry.of(MODULE, "collections", "RECEIPT_ISSUED").object("Receipt", r.getReceiptNo())
                .transactionRef(op.getOpNo()).after(Map.of("total", r.getTotalAmount().toPlainString(),
                        "cash", r.total("CASH").toPlainString(), "check", r.total("CHECK").toPlainString(), "card", r.total("CARD").toPlainString(),
                        "bankTransfer", r.total("BANK_TRANSFER").toPlainString(), "cashier", series.cashierCode() == null ? "" : series.cashierCode())).build());
        return view(r);
    }

    /** How the receipt was paid, for the e-invoice: one method, or the methods joined (e.g. CASH_AND_CHECK, CASH_AND_CARD). */
    static String paymentMethod(Receipt r) {
        var used = METHODS.stream().filter(m -> r.total(m).signum() > 0).toList();
        return used.isEmpty() ? "CASH" : String.join("_AND_", used);
    }

    /**
     * A card or bank-transfer payment (CL-021 demo), or null with the problems added. A card is taken only with its
     * brand, the last four digits (never the full number: a longer number is refused, PCI DSS), the terminal and the
     * approval code, and only when the card clearing account is mapped (posting rule COLLECTION / CARD_CLEARING). A
     * transfer names the payor's bank, its reference and date (not in the future) and the active peso account of the
     * order's fund that it credited.
     */
    private ReceiptPayment otherPayment(int i, String method, PaymentInput p, String fund, List<DomainException.Violation> problems) {
        var n = "Payment " + (i + 1) + ": ";
        if (p.amount() == null || p.amount().signum() <= 0 || p.amount().stripTrailingZeros().scale() > 2) {
            problems.add(v("payments[" + i + "].amount", "INVALID_AMOUNT", n + "a positive amount in centavos"));
            return null;
        }
        if (method.equals("CARD")) {
            var digits = p.cardLast4() == null ? "" : p.cardLast4().replaceAll("[\\s*xX-]", "");
            if (digits.length() > 4) {
                problems.add(v("payments[" + i + "].cardLast4", "FULL_CARD_NUMBER", n + "enter only the last 4 digits of the card; the full card number is never taken"));
                return null;
            }
            var brand = blank(p.cardBrand()) == null ? null : p.cardBrand().trim().toUpperCase();
            if (brand == null || !CARD_BRANDS.contains(brand) || !digits.matches("\\d{4}") || blank(p.terminalId()) == null || blank(p.approvalCode()) == null
                    || p.terminalId().trim().length() > 30 || p.approvalCode().trim().length() > 20) {
                problems.add(v("payments[" + i + "]", "CARD_DETAILS", n + "the card's brand, its last 4 digits, the terminal ID and the approval code are required"));
                return null;
            }
            try {
                rules.account(EVENT, CARD_CLEARING, fund, null, clock.today());
            } catch (DomainException e) {
                problems.add(v("payments[" + i + "].method", "CARD_NOT_SET_UP", n + "card payments are not set up: the account for card payments awaiting "
                        + "settlement (posting rule Collection / Card clearing) is not approved"));
                return null;
            }
            return ReceiptPayment.card(p.amount(), brand, digits, p.terminalId().trim(), p.approvalCode().trim().toUpperCase());
        }
        if (blank(p.transferBank()) == null || blank(p.transferRef()) == null || p.transferDate() == null || p.creditedAccountId() == null
                || p.transferRef().trim().length() > 60) {
            problems.add(v("payments[" + i + "]", "TRANSFER_DETAILS", n + "the payor's bank, the transfer's reference and date and the PCSO account it credited are required"));
            return null;
        }
        if (p.transferDate().isAfter(clock.today())) {
            problems.add(v("payments[" + i + "].transferDate", "FUTURE_DATE", n + "the transfer is dated in the future"));
            return null;
        }
        var account = banks.findByPublicId(p.creditedAccountId()).orElse(null);
        if (account == null || !account.active() || !"PHP".equals(account.getCurrencyCode()) || !account.getFundCode().equals(fund)) {
            problems.add(v("payments[" + i + "].creditedAccountId", "TRANSFER_ACCOUNT", n + "choose the active peso account of the "
                    + fund + " fund that the transfer credited"));
            return null;
        }
        return ReceiptPayment.transfer(p.amount(), p.transferBank().trim(), p.transferRef().trim().toUpperCase(), p.transferDate(), account.getId());
    }

    @Transactional(readOnly = true)
    public ReceiptView receipt(UUID id) {
        access.requireAny(REPORT);
        var r = receipts.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Receipt"));
        access.requireRecord(REPORT, r.getOrgUnitId(), r.getFundCode(), "Receipt");
        return view(r);
    }

    @Transactional(readOnly = true)
    public List<ReceiptView> undeposited(String fund) {
        var visible = access.requireAny(REPORT);
        return receipts.undeposited(fund == null || fund.isBlank() ? null : fund.trim().toUpperCase()).stream()
                .filter(r -> visible.allows(r.getOrgUnitId(), r.getFundCode())).map(this::view).toList();
    }

    /** E-mails the payor the receipt's private link again, to {@code email} or the address given with the order of payment. */
    @Transactional
    public ReceiptView send(UUID receiptId, String email) {
        access.requireAny(ISSUE_RECEIPT);
        var r = receipts.findByPublicId(receiptId).orElseThrow(() -> new Errors.NotFound("Receipt"));
        access.requireRecord(ISSUE_RECEIPT, r.getOrgUnitId(), r.getFundCode(), "Receipt");
        einvoicing.send(r.getPublicId(), email);
        audit.record(AuditEntry.of(MODULE, "collections", "RECEIPT_SENT").object("Receipt", r.getReceiptNo()).build());
        return view(r);
    }

    @Transactional
    public ReceiptView requestCancel(UUID receiptId, String reason) {
        access.requireAny(ISSUE_RECEIPT);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State why the receipt must be cancelled");
        }
        var r = receipts.lockByPublicId(receiptId).orElseThrow(() -> new Errors.NotFound("Receipt"));
        access.requireRecord(ISSUE_RECEIPT, r.getOrgUnitId(), r.getFundCode(), "Receipt");
        if (r.getPayments().stream().anyMatch(p -> p.getCardSettlementId() != null)) {
            throw new Errors.RuleViolation("CARD_SETTLED", "Receipt " + r.getReceiptNo() + " has a card payment the bank already settled; "
                    + "refund the payor through the acquiring bank instead");
        }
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
            einvoicing.cancelled(r.getPublicId(), r.getCancelReason());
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
        return deposit(bankAccountId, date, receiptIds, null);
    }

    /** {@code denominations}: the cash deposited by bill and coin, as written on the slip (TOR 10.2.7; optional, must add up to the cash). */
    @Transactional
    public DepositView deposit(UUID bankAccountId, LocalDate date, List<UUID> receiptIds, List<CollectionDesk.Pieces> denominations) {
        access.requireAny(DEPOSIT);
        var bank = banks.findByPublicId(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        access.requireRecord(DEPOSIT, bank.getOrgUnitId(), bank.getFundCode(), "Bank account");
        if (!bank.active()) {
            throw new Errors.RuleViolation("BANK_ACCOUNT_CLOSED", "Bank account " + bank.getCode() + " is closed");
        }
        if (!"PHP".equals(bank.getCurrencyCode())) {
            throw new Errors.RuleViolation("FOREIGN_CURRENCY_ACCOUNT", "Official receipts are in pesos; deposit them to a peso account, not the "
                    + bank.getCurrencyCode() + " account " + bank.getCode());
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
            access.requireRecord(DEPOSIT, r.getOrgUnitId(), r.getFundCode(), "Receipt");
            if (!r.getFundCode().equals(bank.getFundCode())) {
                throw new Errors.RuleViolation("FUND_MISMATCH", "Receipt " + r.getReceiptNo() + " is " + r.getFundCode()
                        + " money; bank account " + bank.getCode() + " is for " + bank.getFundCode());
            }
            if (r.getReceiptDate().isAfter(d)) {
                throw new Errors.RuleViolation("DEPOSIT_BEFORE_RECEIPT", "Receipt " + r.getReceiptNo() + " is dated after the deposit");
            }
            if (r.total("CASH").add(r.total("CHECK")).signum() == 0) {
                throw new Errors.RuleViolation("NOTHING_TO_DEPOSIT", "Receipt " + r.getReceiptNo() + " was paid by card or bank transfer: there is no "
                        + "cash or check to deposit");
            }
            cash = cash.add(r.total("CASH"));
            check = check.add(r.total("CHECK"));
        }
        var total = cash.add(check);
        var lockedIds = locked.stream().map(Receipt::getId).toList();
        desk.beforeDeposit(bank.getId(), lockedIds, cash, denominations); // TOR 10.2.2: the receipts' bank account; 10.2.7: the slip's bills and coins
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
        receipts.flush();
        desk.afterDeposit(dep.getId(), bank.getId(), lockedIds, denominations);
        audit.record(AuditEntry.of(MODULE, "deposits", "DEPOSIT_RECORDED").object("Deposit", dep.getDepositNo())
                .after(Map.of("bank", bank.getCode(), "total", total.toPlainString(), "receipts", locked.size())).build());
        return view(dep);
    }

    // --- register (TOR 10.2.8, 10.2.9, 10.1.14(2)) ---

    @Transactional(readOnly = true)
    public Register register(LocalDate from, LocalDate to) {
        return register(from, to, ReportingDimensions.By.ALL);
    }

    /**
     * The collections register for the offices under a unit of a reporting dimension (TOR 1.2): receipts by the office
     * that issued them, deposits by the office that keeps the bank account.
     */
    @Transactional(readOnly = true)
    public Register register(LocalDate from, LocalDate to, ReportingDimensions.By dimension) {
        var visible = access.requireAny(REPORT);
        if (from == null || to == null || to.isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Give a from and to date, from not after to");
        }
        var by = dimensions.filter(dimension, to);
        var bankAccounts = new java.util.HashMap<Long, BankAccount>();
        var rs = receipts.between(from, to).stream().filter(r -> by.includes(r.getOrgUnitId()) && visible.allows(r.getOrgUnitId(), r.getFundCode()))
                .map(this::view).toList();
        // deposits by the bank account's office and fund (Inc 164)
        var ds = deposits.between(from, to).stream()
                .filter(d -> {
                    var b = bankAccounts.computeIfAbsent(d.getBankAccountId(), id -> banks.findById(id).orElse(null));
                    return b != null && by.includes(b.getOrgUnitId()) && visible.allows(b.getOrgUnitId(), b.getFundCode());
                })
                .map(this::view).toList();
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
                t[4] = t[4].add(r.cash()).add(r.check()); // cards and transfers reach the bank without a deposit slip
            }
            t[5] = t[5].add(r.card());
            t[6] = t[6].add(r.bankTransfer());
        }
        for (var d : ds) {
            var t = totals.computeIfAbsent(d.fundCode(), k -> zeros());
            t[3] = t[3].add(d.totalAmount());
        }
        var out = totals.entrySet().stream().map(e -> new RegisterTotals(e.getKey(), e.getValue()[0], e.getValue()[1],
                e.getValue()[2], e.getValue()[3], e.getValue()[4], e.getValue()[5], e.getValue()[6])).toList();
        return new Register(from, to, rs, ds, out, by.label());
    }

    private static BigDecimal[] zeros() {
        return new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
    }

    // --- views ---

    private OpView view(OrderOfPayment o) {
        return new OpView(o.getPublicId(), o.getOpNo(), o.getFundCode(), org.unit(o.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null),
                o.getPayorName(), o.getPayorAddress(), o.getPayorTin(), o.getOpDate(), o.getReference(), o.getTotalAmount(),
                o.getStatus().name(), o.getCancelReason(), o.getLines().stream()
                        .map(l -> new OpLineInput(l.getNature(), l.getDescription(), l.getAmount())).toList(), o.getPayorEmail());
    }

    private ReceiptView view(Receipt r) {
        var posted = r.getJournalId() == null ? null : posting.posted(List.of(r.getJournalId())).get(r.getJournalId());
        var op = ops.findById(r.getOpId()).orElseThrow();
        var depositNo = r.getDepositId() == null ? null : deposits.findById(r.getDepositId()).map(Deposit::getDepositNo).orElse(null);
        return new ReceiptView(r.getPublicId(), r.getReceiptNo(), op.getOpNo(), r.getFundCode(),
                org.unit(r.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null), r.getPayorName(), r.getPayorAddress(),
                r.getPayorTin(), r.getReceiptDate(), r.getTotalAmount(), r.total("CASH"), r.total("CHECK"), r.getStatus().name(),
                depositNo, r.getJournalId(), r.getCancelReason(), r.getPayments().stream().map(this::paymentView).toList(),
                op.getLines().stream().map(l -> new OpLineInput(l.getNature(), l.getDescription(), l.getAmount())).toList(), r.getPayorEmail(),
                einvoicing.online(r.getPublicId()).orElse(null), r.getIssuedAt(), posted == null ? null : posted.journalNo(),
                posted == null ? null : posted.postedAt(), r.total("CARD"), r.total("BANK_TRANSFER"));
    }

    private PaymentInput paymentView(ReceiptPayment p) {
        var credited = p.getCreditedAccountId() == null ? null : banks.findById(p.getCreditedAccountId()).orElse(null);
        var settlement = p.getCardSettlementId() == null || settlements == null ? null : settlements.reference(p.getCardSettlementId());
        return new PaymentInput(p.getMethod(), p.getAmount(), p.getCheckNo(), p.getCheckBank(), p.getCheckDate(), p.getCardBrand(), p.getCardLast4(),
                p.getTerminalId(), p.getApprovalCode(), p.getTransferBank(), p.getTransferRef(), p.getTransferDate(),
                credited == null ? null : credited.getPublicId(), credited == null ? null : credited.getCode(), settlement);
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
