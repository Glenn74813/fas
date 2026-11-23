package ph.gov.pcso.fas.billing.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Customer payments and the e-invoices / e-acknowledgement receipts issued for them (TOR 26.1, 26.3, 26.6, 26.7).
 * <ul>
 * <li>A payment by any method (TOR 26.1.3, 26.6.1) is applied to the open charges of the bills chosen, in the priority
 * the cashier gives or PCSO's default ({@code bill.payment-priority}) (TOR 26.1.1–26.1.2). Anything left over is
 * kept as the customer's advance. It posts Dr {@code BILLING/CASH} (per method) / Cr {@code BILLING/RECEIVABLE}
 * by customer and Cr {@code BILLING/ADVANCES}.</li>
 * <li>Each payment gets one e-receipt (or e-invoice), numbered gap-free from its series (TOR 26.3.3), on the approved
 * template, linked to the bills it paid (TOR 26.3.1.4), and queued for BIR EIS.</li>
 * <li>A <b>cash sale</b> bills and collects in one step and issues an e-invoice (TOR 26.3.1.2).</li>
 * <li>Voiding a payment needs approval ({@value Bill#CANCEL_WORKFLOW}): the entry is reversed, the charges are open
 * again, and the e-document keeps its number as voided (TOR 26.3.3.4); the void is reported to EIS.</li>
 * </ul>
 */
@Service
class PaymentService {

    static final Set<String> METHODS = Set.of("CASH", "CHECK", "CREDIT_CARD", "DEBIT_CARD", "BANK_TRANSFER", "DIRECT_DEBIT", "EFT", "E_WALLET", "ONLINE", "MIXED");
    static final String CASH_SALE = "cash-sale";

    private final PaymentRepository payments;
    private final BillingStatementRepository bills;
    private final CustomerRepository customers;
    private final EDocumentRepository edocs;
    private final BillService billing;
    private final MasterService master;
    private final BillSettings settings;
    private final EisService eis;
    private final OrgDirectory org;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final NumberingApi numbering;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    PaymentService(PaymentRepository payments, BillingStatementRepository bills, CustomerRepository customers, EDocumentRepository edocs, BillService billing,
            MasterService master, BillSettings settings, EisService eis, OrgDirectory org, PostingApi posting, AccountDetermination rules,
            NumberingApi numbering, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.payments = payments;
        this.bills = bills;
        this.customers = customers;
        this.edocs = edocs;
        this.billing = billing;
        this.master = master;
        this.settings = settings;
        this.eis = eis;
        this.org = org;
        this.posting = posting;
        this.rules = rules;
        this.numbering = numbering;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    /**
     * @param billIds      the bills the payment is for (none: an advance)
     * @param priority     order of PRINCIPAL, INTEREST and PENALTY; null for PCSO's default
     * @param documentKind E_RECEIPT (default) or E_INVOICE (CL-021)
     */
    record PaymentInput(UUID customerId, LocalDate date, String method, String referenceNo, BigDecimal amount, String fundCode, UUID orgUnitId,
            List<UUID> billIds, List<String> priority, String documentKind) {
    }

    record CashSaleInput(UUID customerId, LocalDate date, String method, String referenceNo, String fundCode, UUID orgUnitId, String particulars,
            List<BillService.LineInput> lines) {
    }

    record ApplicationView(String billNo, int lineNo, String description, String component, BigDecimal amount) {
    }

    record PaymentView(UUID id, String customerNo, String customerName, LocalDate date, String method, String referenceNo, BigDecimal amount,
            BigDecimal unapplied, String priority, String status, UUID journalId, UUID documentId, String documentKind, String documentNo,
            String documentStatus, List<ApplicationView> applications) {
    }

    record EDocumentView(UUID id, String kind, String docNo, LocalDate issueDate, String customerNo, String customerName, String customerTin,
            String customerAddress, BigDecimal total, BigDecimal taxTotal, String status, String voidReason, String method, String referenceNo,
            UUID templateId, List<String> billNos, List<ApplicationView> lines) {
    }

    @Transactional
    public PaymentView record(PaymentInput in) {
        access.require(Bill.PAYMENT);
        var p = recordInternal(in, null);
        return view(p);
    }

    private Payment recordInternal(PaymentInput in, BillingStatement cashSale) {
        var customer = in.customerId() == null ? null : customers.findByPublicId(in.customerId()).orElse(null);
        if (customer == null) {
            throw new Errors.RuleViolation("UNKNOWN_CUSTOMER", "Choose the customer who paid");
        }
        var method = in.method() == null ? "" : in.method().trim().toUpperCase(Locale.ROOT);
        if (!METHODS.contains(method)) {
            throw new Errors.RuleViolation("INVALID_METHOD", "The payment method is one of " + METHODS);
        }
        if (in.amount() == null || in.amount().signum() <= 0 || in.amount().stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "A positive amount in centavos");
        }
        if (!"CASH".equals(method) && (in.referenceNo() == null || in.referenceNo().isBlank())) {
            throw new Errors.RuleViolation("REFERENCE_REQUIRED", "Give the check, card, transfer or transaction reference");
        }
        var date = in.date() == null ? clock.today() : in.date();
        if (date.isAfter(clock.today())) {
            throw new Errors.RuleViolation("FUTURE_DATE", "A payment cannot be dated in the future");
        }
        var fund = in.fundCode() == null ? "" : in.fundCode().trim().toUpperCase(Locale.ROOT);
        if (!org.fundIsActive(fund)) {
            throw new Errors.RuleViolation("UNKNOWN_FUND", "Choose an active fund");
        }
        var unit = in.orgUnitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(in.orgUnitId(), date);
        if (unit.isEmpty()) {
            throw new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "Choose the collecting office");
        }
        var kind = in.documentKind() == null || in.documentKind().isBlank() ? EDocument.Kind.E_RECEIPT
                : EDocument.Kind.valueOf(in.documentKind().trim().toUpperCase(Locale.ROOT));
        var template = master.inUse(kind == EDocument.Kind.E_INVOICE ? Template.Kind.E_INVOICE : Template.Kind.E_RECEIPT);
        var priority = in.priority() != null && !in.priority().isEmpty() ? in.priority() : settings.priority(date)
                .orElseThrow(() -> new Errors.RuleViolation("PRIORITY_REQUIRED", "Give the order the charges are paid in; no default " + Bill.PRIORITY_KEY
                        + " is approved"));
        try {
            BillRules.apply(BigDecimal.ZERO, List.of(), priority);
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("INVALID_PRIORITY", e.getMessage());
        }
        // the bills chosen, locked: open, the customer's own, same fund
        var ids = in.billIds() == null ? List.<UUID>of() : in.billIds();
        var chosen = new ArrayList<BillingStatement>();
        for (var id : ids) {
            var b = bills.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Bill"));
            if (b.getCustomerId() != customer.getId() || !b.open() || !b.getFundCode().equals(fund)) {
                throw new Errors.RuleViolation("BILL_NOT_PAYABLE", "Bill " + b.getBillNo() + " is not an open bill of " + customer.getName() + " in the " + fund
                        + " fund");
            }
            chosen.add(b);
        }
        var open = new ArrayList<BillRules.Open>();
        var lineById = new HashMap<Long, BillingLine>();
        var billById = new HashMap<Long, BillingStatement>();
        for (var b : chosen) {
            billById.put(b.getId(), b);
            for (var l : b.getLines()) {
                lineById.put(l.getId(), l);
                if (l.open().signum() > 0) {
                    open.add(new BillRules.Open(l.getId(), b.getId(), b.getBillNo(), l.getComponent(), b.getDueDate(), l.getLineNo(), l.open()));
                }
            }
        }
        var result = BillRules.apply(in.amount(), open, priority);
        var p = new Payment(customer.getId(), fund, unit.get().id(), date, method, blank(in.referenceNo()), in.amount(), String.join(",", priority),
                currentUser.requireId(), clock.now());
        var apps = new ArrayList<PaymentApplication>();
        var applied = BigDecimal.ZERO;
        var tax = BigDecimal.ZERO;
        for (var a : result.applied()) {
            var line = lineById.get(a.lineId());
            line.paid(a.amount());
            billById.get(a.billId()).paid(a.amount());
            apps.add(new PaymentApplication(a.lineId(), a.billId(), a.amount()));
            applied = applied.add(a.amount());
            tax = tax.add(line.getTaxAmount().multiply(a.amount()).divide(line.getTotal(), 2, RoundingMode.HALF_UP));
        }
        var text = "Payment · " + customer.getName() + (p.getReferenceNo() == null ? "" : " · " + p.getReferenceNo());
        var lines = new ArrayList<PostingApi.Line>();
        lines.add(new PostingApi.Line(rules.account(Bill.EVENT, "CASH", fund, method, date), fund, unit.get().publicId(), in.amount(), null, text, null, null));
        if (applied.signum() > 0) {
            lines.add(new PostingApi.Line(rules.account(Bill.EVENT, "RECEIVABLE", fund, null, date), fund, unit.get().publicId(), null, applied, text, "CUSTOMER",
                    customer.getCustomerNo()));
        }
        if (result.unapplied().signum() > 0) {
            lines.add(new PostingApi.Line(rules.account(Bill.EVENT, "ADVANCES", fund, null, date), fund, unit.get().publicId(), null, result.unapplied(),
                    text + " · advance", "CUSTOMER", customer.getCustomerNo()));
        }
        payments.saveAndFlush(p);
        var journal = posting.post(new PostingApi.PostingRequest(Bill.MODULE, "PAYMENT", p.getPublicId().toString(), "RECORDED", "bpay:" + p.getPublicId(), date,
                clock.today(), false, text, lines)).journalId();
        p.applied(apps, result.unapplied(), journal);
        var series = kind == EDocument.Kind.E_INVOICE ? Bill.INVOICE_SERIES : Bill.RECEIPT_SERIES;
        var no = numbering.allocate(series, Map.of("FUND", fund, "ORG_UNIT", unit.get().code()), date, series, p.getPublicId().toString());
        var doc = edocs.save(new EDocument(kind, no.number(), no.id(), customer.getId(), p.getId(), template.getId(), date, in.amount(), tax,
                currentUser.requireId(), clock.now()));
        eis.enqueue(kind.name(), doc.getPublicId(), doc.getDocNo(), "ISSUE", payload(doc, p, customer, cashSale, "ISSUE"));
        audit.record(AuditEntry.of(Bill.MODULE, "payments", "PAYMENT_RECORDED").object("Payment", p.getPublicId()).transactionRef(doc.getDocNo())
                .after(Map.of("amount", in.amount().toPlainString(), "applied", applied.toPlainString(), "method", method)).build());
        return p;
    }

    /** Bills and collects in one step, with an e-invoice (TOR 26.3.1.2). */
    @Transactional
    public PaymentView cashSale(CashSaleInput in) {
        access.require(Bill.PAYMENT);
        access.require(Bill.CREATE);
        var date = in.date() == null ? clock.today() : in.date();
        var b = billing.draftFor(Bill.MODULE, CASH_SALE + ":" + UUID.randomUUID(), new BillService.BillInput(in.customerId(), in.fundCode(), in.orgUnitId(), date,
                date, in.particulars(), in.lines()));
        billing.finalizeInternal(b, false);
        var p = recordInternal(new PaymentInput(in.customerId(), date, in.method(), in.referenceNo(), b.getTotal(), in.fundCode(), in.orgUnitId(),
                List.of(b.getPublicId()), List.of("PENALTY", "INTEREST", "PRINCIPAL"), "E_INVOICE"), b);
        return view(p);
    }

    // --- void (with approval) ---

    @Transactional
    public PaymentView requestVoid(UUID id, String reason) {
        access.require(Bill.PAYMENT);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State why the payment and its document are voided");
        }
        var p = payments.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Payment"));
        p.voidRequested(reason.trim());
        var doc = edocs.findByPaymentId(p.getId()).orElseThrow();
        workflow.start(new WorkflowApi.StartRequest(Bill.CANCEL_WORKFLOW, "PAYMENT:" + p.getPublicId(), "Void " + doc.getDocNo() + " · " + reason.trim(),
                p.getAmount(), "PHP", p.getFundCode(), p.getOrgUnitId(), Set.of()));
        audit.record(AuditEntry.of(Bill.MODULE, "payments", "VOID_REQUESTED").object("EDocument", doc.getDocNo()).reason(reason).build());
        return view(p);
    }

    void completeVoid(UUID id, WorkflowEvents.InstanceCompleted e) {
        var p = payments.lockByPublicId(id).orElseThrow();
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            p.voidRefused();
            return;
        }
        var reason = p.getVoidReason();
        var reversal = posting.reverse(p.getJournalId(), clock.today(), "Payment voided: " + reason, Bill.MODULE).journalId();
        p.voided(reversal);
        var billIds = p.getApplications().stream().map(PaymentApplication::getBillId).distinct().toList();
        var locked = billIds.isEmpty() ? List.<BillingStatement>of() : bills.lockByIds(billIds);
        for (var a : p.getApplications()) {
            var b = locked.stream().filter(x -> x.getId() == a.getBillId()).findFirst().orElseThrow();
            b.getLines().stream().filter(l -> l.getId() == a.getBillLineId()).findFirst().orElseThrow().paid(a.getAmount().negate());
            b.paid(a.getAmount().negate());
        }
        var doc = edocs.findByPaymentId(p.getId()).orElseThrow();
        doc.voided(reason, clock.now());
        numbering.voidNumber(doc.getNumberAllocationId(), doc.getDocNo() + " voided: " + reason);
        var customer = customers.findById(p.getCustomerId()).orElseThrow();
        var cashSale = locked.stream().filter(b -> b.getSourceRef() != null && b.getSourceRef().startsWith(CASH_SALE)).findFirst().orElse(null);
        eis.enqueue(doc.getKind().name(), doc.getPublicId(), doc.getDocNo(), "CANCEL", payload(doc, p, customer, cashSale, "CANCEL"));
        if (cashSale != null) {
            billing.cancelApproved(cashSale, "Cash sale voided: " + reason); // the sale itself is undone
        }
        audit.record(AuditEntry.of(Bill.MODULE, "payments", "PAYMENT_VOIDED").object("EDocument", doc.getDocNo()).severity(AuditEntry.Severity.HIGH)
                .reason(reason).build());
    }

    // --- views ---

    @Transactional(readOnly = true)
    public List<PaymentView> list(UUID customerId) {
        access.require(Bill.READ);
        var list = customerId == null ? payments.findAll() : customers.findByPublicId(customerId).map(c -> payments.findByCustomerIdOrderByPaymentDateAsc(c.getId()))
                .orElse(List.of());
        return list.stream().sorted(java.util.Comparator.comparing(Payment::getPaymentDate).reversed()).map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public EDocumentView document(UUID id) {
        access.require(Bill.READ);
        var d = edocs.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("E-document"));
        return documentView(d);
    }

    @Transactional(readOnly = true)
    public List<EDocumentView> documents(UUID customerId) {
        access.require(Bill.READ);
        Long c = customerId == null ? null : customers.findByPublicId(customerId).map(Customer::getId).orElse(-1L);
        return edocs.search(c).stream().map(this::documentView).toList();
    }

    EDocumentView documentView(EDocument d) {
        var p = payments.findById(d.getPaymentId()).orElseThrow();
        var c = customers.findById(d.getCustomerId()).orElseThrow();
        var apps = applications(p);
        return new EDocumentView(d.getPublicId(), d.getKind().name(), d.getDocNo(), d.getIssueDate(), c.getCustomerNo(), c.getName(), c.getTin(), c.getAddress(),
                d.getTotal(), d.getTaxTotal(), d.getStatus().name(), d.getVoidReason(), p.getMethod(), p.getReferenceNo(), master.templateId(d.getTemplateId()),
                apps.stream().map(ApplicationView::billNo).distinct().toList(), apps);
    }

    PaymentView view(Payment p) {
        var c = customers.findById(p.getCustomerId()).orElseThrow();
        var doc = edocs.findByPaymentId(p.getId()).orElse(null);
        return new PaymentView(p.getPublicId(), c.getCustomerNo(), c.getName(), p.getPaymentDate(), p.getMethod(), p.getReferenceNo(), p.getAmount(), p.getUnapplied(),
                p.getPriority(), p.getStatus().name(), p.getJournalId(), doc == null ? null : doc.getPublicId(), doc == null ? null : doc.getKind().name(),
                doc == null ? null : doc.getDocNo(), doc == null ? null : doc.getStatus().name(), applications(p));
    }

    private List<ApplicationView> applications(Payment p) {
        var out = new ArrayList<ApplicationView>();
        for (var a : p.getApplications()) {
            var b = bills.findById(a.getBillId()).orElseThrow();
            var l = b.getLines().stream().filter(x -> x.getId() == a.getBillLineId()).findFirst().orElseThrow();
            out.add(new ApplicationView(b.getBillNo(), l.getLineNo(), l.getDescription(), l.getComponent(), a.getAmount()));
        }
        if (p.getUnapplied().signum() > 0) {
            out.add(new ApplicationView(null, 0, "Advance payment", null, p.getUnapplied()));
        }
        return out;
    }

    /** The EIS payload of an e-invoice or e-receipt: the cash sale's lines, or what the payment settled (field names ours, CL-023). */
    private Map<String, Object> payload(EDocument d, Payment p, Customer c, BillingStatement cashSale, String event) {
        var m = new LinkedHashMap<String, Object>();
        m.put("documentType", d.getKind().name());
        m.put("event", event);
        m.put("documentNumber", d.getDocNo());
        m.put("documentDate", d.getIssueDate().toString());
        m.put("seller", billing.seller(d.getIssueDate()));
        m.put("buyer", BillService.buyer(c));
        var lines = new ArrayList<Map<String, Object>>();
        if (cashSale != null) {
            for (var l : cashSale.getLines()) {
                var x = new LinkedHashMap<String, Object>();
                x.put("description", l.getDescription());
                x.put("quantity", l.getQuantity().stripTrailingZeros().toPlainString());
                x.put("unitPrice", l.getUnitPrice().stripTrailingZeros().toPlainString());
                x.put("discount", BillService.money(l.getDiscount()));
                x.put("taxCode", l.getTaxCode());
                x.put("taxAmount", BillService.money(l.getTaxAmount()));
                x.put("total", BillService.money(l.getTotal()));
                lines.add(x);
            }
        } else {
            for (var a : applications(p)) {
                var x = new LinkedHashMap<String, Object>();
                x.put("billNumber", a.billNo());
                x.put("description", a.description());
                x.put("component", a.component());
                x.put("total", BillService.money(a.amount()));
                lines.add(x);
            }
        }
        m.put("lines", lines);
        m.put("taxTotal", BillService.money(d.getTaxTotal()));
        m.put("total", BillService.money(d.getTotal()));
        m.put("currency", "PHP");
        var pay = new LinkedHashMap<String, Object>();
        pay.put("method", p.getMethod());
        pay.put("reference", p.getReferenceNo());
        pay.put("date", p.getPaymentDate().toString());
        m.put("payment", pay);
        m.put("linkedBills", applications(p).stream().map(ApplicationView::billNo).filter(java.util.Objects::nonNull).distinct().toList());
        return m;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
