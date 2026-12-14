package ph.gov.pcso.fas.billing.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.billing.BillingApi;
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
 * Billing statements (e-bills, TOR 26.2): prepared on the page or asked for by another module ({@link BillingApi}),
 * saved as drafts, then finalized and sent (TOR 26.2.1.4). Finalizing takes the approved template, numbers the bill
 * from {@value Bill#BILL_SERIES} (TOR 26.2.3), posts Dr {@code BILLING/RECEIVABLE} by customer / Cr
 * {@code BILLING/REVENUE} per revenue code and Cr {@code BILLING/OUTPUT_TAX} per tax code, and queues it for BIR EIS.
 * An unpaid bill is cancelled only with approval ({@value Bill#CANCEL_WORKFLOW}): the entry is reversed, the number
 * stays on record as cancelled, and the cancellation is reported to EIS.
 */
@Service
class BillService implements BillingApi {

    static final Set<String> KINDS = Set.of("ITEM", "SHIPPING");

    private final BillingStatementRepository bills;
    private final CustomerRepository customers;
    private final MasterService master;
    private final BillSettings settings;
    private final EisService eis;
    private final EDeliveryService delivery;
    private final OrgDirectory org;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final NumberingApi numbering;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ph.gov.pcso.fas.accounting.ForeignExchangeApi fx;

    private final ph.gov.pcso.fas.systemconfiguration.DataValidation validation;
    private final JdbcClient jdbc;
    private final com.fasterxml.jackson.databind.ObjectMapper mapper;

    BillService(JdbcClient jdbc, com.fasterxml.jackson.databind.ObjectMapper mapper, ph.gov.pcso.fas.systemconfiguration.DataValidation validation, ph.gov.pcso.fas.accounting.ForeignExchangeApi fx, EDeliveryService delivery, BillingStatementRepository bills, CustomerRepository customers, MasterService master, BillSettings settings, EisService eis, OrgDirectory org,
            PostingApi posting, AccountDetermination rules, NumberingApi numbering, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser,
            BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.validation = validation;
        this.fx = fx;
        this.bills = bills;
        this.customers = customers;
        this.master = master;
        this.settings = settings;
        this.eis = eis;
        this.delivery = delivery;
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

    record LineInput(String kind, String component, String revenueCode, String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal discount,
            String taxCode) {
    }

    /**
     * @param currency a foreign currency (TOR 1.14), or null/PHP for pesos; unit prices and discounts are then in that currency
     *                 and the bill is booked in pesos at the approved rate of the bill date, or at {@code fxRate} with {@code fxRateReason}
     */
    /**
     * @param narrative              the services provided, at length (TOR 16.5); on update, null keeps the draft's
     * @param collectionInstructions where and how to pay (TOR 16.5); none takes the customer's, then PCSO's default, at finalization
     * @param contentTemplateId      the saved bill template the draft starts from (TOR 16.1)
     */
    record BillInput(UUID customerId, String fundCode, UUID orgUnitId, LocalDate billDate, LocalDate dueDate, String particulars, List<LineInput> lines,
            String currency, BigDecimal fxRate, String fxRateReason, String narrative, String collectionInstructions, UUID contentTemplateId) {

        BillInput(UUID customerId, String fundCode, UUID orgUnitId, LocalDate billDate, LocalDate dueDate, String particulars, List<LineInput> lines) {
            this(customerId, fundCode, orgUnitId, billDate, dueDate, particulars, lines, null, null, null);
        }

        BillInput(UUID customerId, String fundCode, UUID orgUnitId, LocalDate billDate, LocalDate dueDate, String particulars, List<LineInput> lines,
                String currency, BigDecimal fxRate, String fxRateReason) {
            this(customerId, fundCode, orgUnitId, billDate, dueDate, particulars, lines, currency, fxRate, fxRateReason, null, null, null);
        }
    }

    /** The longest narrative of a bill (TOR 16.5: "sufficient and flexible"); the column is NVARCHAR(MAX). */
    static final int NARRATIVE_MAX = 20_000;
    static final int INSTRUCTIONS_MAX = 4_000;

    /** A foreign-currency bill's amounts in its currency and the rate used (TOR 1.14); null for a peso bill. */
    record ForeignView(String currency, BigDecimal rate, LocalDate rateDate, String rateReason, BigDecimal total, BigDecimal paid, BigDecimal balance,
            List<BigDecimal> lineUnitPrices, List<BigDecimal> lineTotals) {
    }

    record LineView(int lineNo, String kind, String component, String revenueCode, String description, BigDecimal quantity, BigDecimal unitPrice,
            BigDecimal discount, String taxCode, BigDecimal taxRate, BigDecimal netAmount, BigDecimal taxAmount, BigDecimal total, BigDecimal paid) {
    }

    record BillView(UUID id, String billNo, UUID customerId, String customerNo, String customerName, String customerTin, String customerAddress,
            String fundCode, String orgUnitCode, LocalDate billDate, LocalDate dueDate, String particulars, String sourceModule, String sourceRef,
            BigDecimal netTotal, BigDecimal discountTotal, BigDecimal taxTotal, BigDecimal total, BigDecimal paid, BigDecimal balance, String status,
            boolean mine, String sentTo, Instant sentAt, String cancelReason, UUID journalId, UUID templateId, List<LineView> lines, String narrative,
            String replacesBillNo, String penaltyOfBillNo, Instant finalizedAt, String journalNo, Instant postedAt, ForeignView foreign,
            String collectionInstructions, String collectionInstructionsSource, int revisionNo, String contentTemplateName, String chargeAdjustmentStatus) {
    }

    /** A change to the wording of an issued bill (TOR 16.4). */
    record RevisionView(int revisionNo, String reason, String revisedBy, Instant revisedAt, Map<String, String> before, Map<String, String> after) {
    }

    // --- drafts ---

    @Transactional
    public BillView create(BillInput in) {
        access.requireAny(Bill.CREATE);
        var b = new BillingStatement(null, null, currentUser.requireId(), clock.now());
        apply(b, in);
        requireOffice(b);
        texts(b, in);
        bills.save(b);
        audit.record(AuditEntry.of(Bill.MODULE, "bills", "BILL_DRAFTED").object("BillingStatement", b.getPublicId()).build());
        return view(b);
    }

    @Transactional
    public BillView update(UUID id, BillInput in) {
        var b = own(id);
        apply(b, in);
        requireOffice(b);
        texts(b, in);
        return view(bills.saveAndFlush(b));
    }

    @Transactional
    public BillView cancelDraft(UUID id, String reason) {
        var b = own(id);
        b.cancelDraft(blank(reason) == null ? "cancelled draft" : reason.trim());
        bills.flush(); // queries of the same transaction (a resubmitted penalty) see it cancelled
        return view(b);
    }

    /** A draft for another flow of this module (e.g. a cash sale), saved and flushed. */
    BillingStatement draftFor(String sourceModule, String sourceRef, BillInput in) {
        var b = new BillingStatement(sourceModule, sourceRef, currentUser.requireId(), clock.now());
        apply(b, in);
        return bills.saveAndFlush(b);
    }

    /** The narrative, collection instructions and saved template given with a draft (null keeps what the draft has). */
    private void texts(BillingStatement b, BillInput in) {
        if (in.narrative() != null) {
            b.narrative(checkedText(in.narrative(), NARRATIVE_MAX, "narrative"));
        }
        if (in.collectionInstructions() != null) {
            b.collectionInstructions(checkedText(in.collectionInstructions(), INSTRUCTIONS_MAX, "collection instructions"));
        }
        if (in.contentTemplateId() != null && b.getContentTemplateId() == null) {
            var t = jdbc.sql("SELECT id FROM bill.content_template WHERE public_id = :id AND status = 'ACTIVE'").param("id", in.contentTemplateId())
                    .query(Long.class).optional().orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_TEMPLATE", "Choose an active saved bill template"));
            b.contentTemplate(t);
            jdbc.sql("UPDATE bill.content_template SET times_used = times_used + 1 WHERE id = :id").param("id", t).update();
        }
    }

    static String checkedText(String text, int max, String what) {
        if (text != null && text.length() > max) {
            throw new Errors.RuleViolation("TOO_LONG", "The " + what + " is up to " + String.format("%,d", max) + " characters");
        }
        return text == null || text.isBlank() ? null : text.strip();
    }

    private BillingStatement own(UUID id) {
        access.requireAny(Bill.CREATE);
        var b = bills.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Bill"));
        access.requireRecord(Bill.CREATE, b.getOrgUnitId(), b.getFundCode(), "Bill");
        if (b.getPreparedBy() != currentUser.requireId()) {
            throw new Errors.Forbidden("preparer of this bill");
        }
        return b;
    }

    /** The billing office and fund chosen on a draft must be the user's (Inc 165). */
    private void requireOffice(BillingStatement b) {
        access.require(Bill.CREATE, AccessGuard.Scope.of(b.getOrgUnitId(), b.getFundCode()));
    }

    /** 404 unless the bill is in the user's scope for {@code permission} (403 without the permission anywhere). */
    void requireBill(String permission, BillingStatement b) {
        access.requireRecord(permission, b.getOrgUnitId(), b.getFundCode(), "Bill");
    }

    private void apply(BillingStatement b, BillInput in) {
        var p = new ArrayList<DomainException.Violation>();
        var customer = in.customerId() == null ? null : customers.findByPublicId(in.customerId()).orElse(null);
        if (customer == null || !customer.active()) {
            p.add(v("customerId", "UNKNOWN_CUSTOMER", "Choose an active customer"));
        }
        var fund = in.fundCode() == null ? "" : in.fundCode().trim().toUpperCase(Locale.ROOT);
        if (!org.fundIsActive(fund)) {
            p.add(v("fundCode", "UNKNOWN_FUND", "Choose an active fund"));
        }
        var date = in.billDate() == null ? clock.today() : in.billDate();
        var unit = in.orgUnitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(in.orgUnitId(), date);
        if (unit.isEmpty()) {
            p.add(v("orgUnitId", "UNKNOWN_ORG_UNIT", "Choose the billing office"));
        }
        var due = in.dueDate() == null ? date : in.dueDate();
        if (due.isBefore(date)) {
            p.add(v("dueDate", "INVALID_DUE_DATE", "The due date cannot be before the bill date"));
        }
        if (in.particulars() == null || in.particulars().isBlank() || in.particulars().length() > 1000) {
            p.add(v("particulars", "REQUIRED", "Particulars of up to 1,000 characters"));
        }
        var taxes = settings.taxes(date);
        String currency = null;
        try {
            currency = fx.foreignCurrency(in.currency());
        } catch (Errors.RuleViolation e) {
            p.add(v("currency", e.code(), e.getMessage()));
        }
        var lineTaxes = new ArrayList<BillRules.Tax>();
        var input = in.lines() == null ? List.<LineInput>of() : in.lines();
        if (input.isEmpty()) {
            p.add(v("lines", "REQUIRED", "Add at least one line"));
        }
        var lines = new ArrayList<BillingLine>();
        for (int i = 0; i < input.size(); i++) {
            var l = input.get(i);
            var at = "lines[" + i + "]";
            var kind = l.kind() == null ? "ITEM" : l.kind().trim().toUpperCase(Locale.ROOT);
            var component = l.component() == null ? "PRINCIPAL" : l.component().trim().toUpperCase(Locale.ROOT);
            var code = l.revenueCode() == null ? "" : l.revenueCode().trim().toUpperCase(Locale.ROOT);
            if (!KINDS.contains(kind) || !BillRules.COMPONENTS.contains(component)) {
                p.add(v(at, "INVALID_LINE", "Line " + (i + 1) + ": kind ITEM or SHIPPING; component PRINCIPAL, INTEREST or PENALTY"));
                continue;
            }
            if (l.description() == null || l.description().isBlank() || l.description().length() > 1000) {
                p.add(v(at + ".description", "REQUIRED", "Line " + (i + 1) + ": describe what is billed"));
                continue;
            }
            if (code.isEmpty() || !rules.subtypes(Bill.EVENT, "REVENUE", date).contains(code)) {
                p.add(v(at + ".revenueCode", "UNKNOWN_REVENUE", "Line " + (i + 1) + ": a revenue code with an approved BILLING/REVENUE rule"));
                continue;
            }
            if (l.quantity() == null || l.quantity().signum() <= 0 || l.unitPrice() == null || l.unitPrice().signum() < 0
                    || (l.discount() != null && l.discount().signum() < 0)) {
                p.add(v(at, "INVALID_AMOUNT", "Line " + (i + 1) + ": a positive quantity, a price and a discount of 0 or more"));
                continue;
            }
            BillRules.Tax tax = null;
            if (blank(l.taxCode()) != null) {
                tax = taxes.find(l.taxCode().trim().toUpperCase(Locale.ROOT)).orElse(null);
                if (tax == null) {
                    p.add(v(at + ".taxCode", "UNKNOWN_TAX", "Line " + (i + 1) + ": a tax code of the approved " + Bill.TAX_KEY));
                    continue;
                }
            }
            BillRules.LineAmounts amounts;
            try {
                amounts = BillRules.amounts(l.quantity(), l.unitPrice(), l.discount(), tax);
            } catch (IllegalArgumentException e) {
                p.add(v(at + ".discount", "INVALID_DISCOUNT", "Line " + (i + 1) + ": " + e.getMessage()));
                continue;
            }
            lines.add(new BillingLine(lines.size() + 1, kind, component, code, l.description().trim(), l.quantity(), l.unitPrice(),
                    l.discount() == null ? BigDecimal.ZERO : BillRules.cents(l.discount()), tax, amounts));
            lineTaxes.add(tax);
        }
        ph.gov.pcso.fas.accounting.ForeignExchangeApi.Translation t = null;
        if (currency != null && p.isEmpty() && !lines.isEmpty()) {
            try {
                t = fx.translate(currency, lines.stream().map(BillingLine::getTotal).reduce(BigDecimal.ZERO, BigDecimal::add), date, in.fxRate(),
                        in.fxRateReason());
            } catch (Errors.RuleViolation e) {
                p.add(v(e.code().equals("RATE_OVERRIDE_REASON") || e.code().equals("INVALID_RATE") ? "fxRate" : "currency", e.code(), e.getMessage()));
            }
        }
        if (!p.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_BILL", "The bill has errors", p);
        }
        if (t != null) {
            // the prices were in the currency: book each line in pesos at the rate, keeping the foreign figures for the bill
            var rate = t.rate();
            var booked = new ArrayList<BillingLine>();
            for (int i = 0; i < lines.size(); i++) {
                var f = lines.get(i);
                var net = BillRules.cents(f.getNetAmount().multiply(rate));
                var tax = BillRules.cents(f.getTaxAmount().multiply(rate));
                booked.add(new BillingLine(f.getLineNo(), f.getKind(), f.getComponent(), f.getRevenueCode(), f.getDescription(), f.getQuantity(),
                        f.getUnitPrice().multiply(rate).setScale(4, java.math.RoundingMode.HALF_UP), BillRules.cents(f.getDiscount().multiply(rate)),
                        lineTaxes.get(i), new BillRules.LineAmounts(net, tax, net.add(tax))).foreign(f.getUnitPrice(), f.getDiscount(), f.getTotal()));
            }
            lines = booked;
        }
        var total = lines.stream().map(BillingLine::getTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.signum() <= 0) {
            throw new Errors.RuleViolation("INVALID_BILL", "A bill must come to more than zero");
        }
        b.edit(customer.getId(), fund, unit.get().id(), date, due, in.particulars().trim(), lines, taxes.versionId());
        b.foreign(currency, t == null ? null : t.rate(), t == null ? null : t.rateDate(), t == null ? null : t.overrideReason(),
                t == null ? null : t.foreignAmount());
    }

    // --- finalize, send ---

    @Transactional
    public BillView finalizeBill(UUID id) {
        var b = own(id);
        finalizeInternal(b, true);
        return view(b);
    }

    /** Numbers, posts and (unless {@code report} is false, e.g. a cash sale reported by its e-invoice) queues the bill for EIS. */
    void finalizeInternal(BillingStatement b, boolean report) {
        if (b.getReplacesBillId() != null) {
            var original = bills.findById(b.getReplacesBillId()).orElseThrow();
            if (original.getStatus() != BillingStatement.Status.CANCELLED) {
                throw new Errors.Conflict("ORIGINAL_NOT_CANCELLED", "This corrects bill " + original.getBillNo() + ", which is " + original.getStatus()
                        + "; it can be finalized once that bill's cancellation is approved");
            }
        }
        // TOR 16.1: a penalty or fee set at other than the computed amount waits for its approval
        var adjustment = jdbc.sql("SELECT status FROM bill.charge_adjustment WHERE bill_id = :b").param("b", b.getId()).query(String.class).optional();
        if (adjustment.isPresent() && !"APPROVED".equals(adjustment.get())) {
            throw new Errors.Conflict("ADJUSTMENT_NOT_APPROVED", "The penalty or fee on this bill differs from the computed amount and its adjustment is "
                    + adjustment.get().toLowerCase(Locale.ROOT) + "; it can be finalized once the adjustment is approved");
        }
        var template = master.inUse(Template.Kind.BILL, b.getBillDate()); // TOR 1.22: the version in force on the bill date
        var unit = org.unit(b.getOrgUnitId()).orElseThrow();
        var customer = customers.findById(b.getCustomerId()).orElseThrow();
        // TOR 1.11, 1.12: the user-defined rules for bills
        validation.enforce(BillingValidationTargets.BILL, b.getBillDate(), BillingValidationTargets.bill(b, customer, unit.code()), "bill");
        if (b.getCollectionInstructions() == null) {
            // TOR 16.5: the instructions printed are fixed with the bill, so its reprints read the same
            b.collectionInstructions(defaultInstructions(customer, b.getBillDate()).map(Map.Entry::getValue).orElse(null));
        }
        var no = numbering.allocate(Bill.BILL_SERIES, Map.of("FUND", b.getFundCode(), "ORG_UNIT", unit.code()), b.getBillDate(), Bill.BILL_SERIES,
                b.getPublicId().toString());
        var d = b.getBillDate();
        var text = "Bill " + no.number() + " · " + customer.getName();
        var revenue = new TreeMap<String, BigDecimal>();
        var taxes = new TreeMap<String, BigDecimal>();
        for (var l : b.getLines()) {
            revenue.merge(l.getRevenueCode(), l.getNetAmount(), BigDecimal::add);
            if (l.getTaxAmount().signum() > 0) {
                taxes.merge(l.getTaxCode(), l.getTaxAmount(), BigDecimal::add);
            }
        }
        var lines = new ArrayList<PostingApi.Line>();
        // a foreign-currency receivable keeps its foreign amount and rate for revaluation and settlement (PAS 21.23, 21.28)
        lines.add(new PostingApi.Line(rules.account(Bill.EVENT, "RECEIVABLE", b.getFundCode(), null, d), b.getFundCode(), unit.publicId(), b.getTotal(), null, text,
                "CUSTOMER", customer.getCustomerNo(), b.getCurrencyCode() == null ? null
                        : new PostingApi.Foreign(b.getCurrencyCode(), b.getFcTotal(), BigDecimal.ZERO, b.getFxRate())));
        revenue.forEach((code, amount) -> {
            if (amount.signum() > 0) {
                lines.add(new PostingApi.Line(rules.account(Bill.EVENT, "REVENUE", b.getFundCode(), code, d), b.getFundCode(), unit.publicId(), null, amount, text,
                        null, null));
            }
        });
        taxes.forEach((code, amount) -> lines.add(new PostingApi.Line(rules.account(Bill.EVENT, "OUTPUT_TAX", b.getFundCode(), code, d), b.getFundCode(),
                unit.publicId(), null, amount, text + " · " + code, null, null)));
        var journal = posting.post(new PostingApi.PostingRequest(Bill.MODULE, "BILL", no.number(), "FINALIZED", "bill:" + b.getPublicId(), d, clock.today(), false,
                text + " · " + b.getParticulars(), lines).approvedBy(b.getPreparedBy(), b.getCreatedAt(), null, null)).journalId();
        b.finalized(no.number(), no.id(), template.getId(), journal, clock.now());
        if (report) {
            var issued = payload(b, customer, "ISSUE");
            eis.enqueue("BILL", b.getPublicId(), no.number(), "ISSUE", issued);
            delivery.register("BILL", b.getPublicId(), no.number(), issued, false); // its link exists from now; "Send" e-mails it
        }
        audit.record(AuditEntry.of(Bill.MODULE, "bills", "BILL_FINALIZED").object("BillingStatement", no.number())
                .after(Map.of("total", b.getTotal().toPlainString(), "customer", customer.getCustomerNo())).build());
    }

    /** E-mails the customer a private link to the bill (viewable online, with its data in the BIR's format) and records it as sent (TOR 26.2.1.4). */
    @Transactional
    public BillView send(UUID id, String to) {
        access.requireAny(Bill.CREATE);
        var b = bills.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Bill"));
        requireBill(Bill.CREATE, b);
        var customer = customers.findById(b.getCustomerId()).orElseThrow();
        var address = blank(to) == null ? customer.getEmail() : to.trim();
        if (address == null) {
            throw new Errors.RuleViolation("NO_ADDRESS", "The customer has no e-mail address; give one");
        }
        if (delivery.entity("BILL", b.getPublicId()).isEmpty()) {
            delivery.register("BILL", b.getPublicId(), b.getBillNo(), payload(b, customer, "ISSUE"), false);
        }
        delivery.send("BILL", b.getPublicId(), address);
        b.sent(address, clock.now());
        audit.record(AuditEntry.of(Bill.MODULE, "bills", "BILL_SENT").object("BillingStatement", b.getBillNo()).after(Map.of("to", address)).build());
        return view(b);
    }

    // --- cancellation (with approval) ---

    @Transactional
    public BillView requestCancel(UUID id, String reason) {
        access.requireAny(Bill.CREATE);
        if (blank(reason) == null) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State why the bill is cancelled");
        }
        var b = bills.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Bill"));
        requireBill(Bill.CREATE, b);
        if (b.getStatus() == BillingStatement.Status.DRAFT) {
            b.cancelDraft(reason.trim());
            return view(b);
        }
        b.cancelRequested(reason.trim());
        workflow.start(new WorkflowApi.StartRequest(Bill.CANCEL_WORKFLOW, "BILL:" + b.getPublicId(), "Cancel bill " + b.getBillNo(), b.getTotal(), "PHP",
                b.getFundCode(), b.getOrgUnitId(), Set.of()));
        audit.record(AuditEntry.of(Bill.MODULE, "bills", "BILL_CANCEL_REQUESTED").object("BillingStatement", b.getBillNo()).reason(reason).build());
        return view(b);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void completeCancel(UUID id, WorkflowEvents.InstanceCompleted e) {
        var b = bills.lockByPublicId(id).orElseThrow();
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            b.cancelDecided(false, null);
            return;
        }
        cancelApproved(b, e.reason());
    }

    /** Reverses and cancels a finalized, unpaid bill; its number stays on record as cancelled (TOR 26.3.3.4). */
    void cancelApproved(BillingStatement b, String reason) {
        if (b.getPaid().signum() != 0) {
            throw new Errors.Conflict("BILL_PAID", "Bill " + b.getBillNo() + " has payments; void them first");
        }
        var reversal = posting.reverse(b.getJournalId(), clock.today(), "Bill " + b.getBillNo() + " cancelled: " + b.getCancelReason(), Bill.MODULE).journalId();
        if (b.getStatus() != BillingStatement.Status.CANCEL_PENDING) {
            b.cancelRequested(reason);
        }
        b.cancelDecided(true, reversal);
        numbering.voidNumber(b.getNumberAllocationId(), "Bill cancelled: " + b.getCancelReason());
        eis.enqueue("BILL", b.getPublicId(), b.getBillNo(), "CANCEL", payload(b, customers.findById(b.getCustomerId()).orElseThrow(), "CANCEL"));
        delivery.cancelled("BILL", b.getPublicId(), b.getCancelReason());
        audit.record(AuditEntry.of(Bill.MODULE, "bills", "BILL_CANCELLED").object("BillingStatement", b.getBillNo()).severity(AuditEntry.Severity.HIGH)
                .reason(b.getCancelReason()).build());
    }

    // --- BillingApi (other modules) ---

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID issue(BillRequest r) {
        if (r.sourceModule() == null || r.sourceModule().isBlank() || r.sourceRef() == null || r.sourceRef().isBlank()) {
            throw new IllegalArgumentException("A source module and reference are required");
        }
        var existing = bills.findBySourceModuleAndSourceRef(r.sourceModule(), r.sourceRef()).stream()
                .filter(b -> b.getStatus() != BillingStatement.Status.CANCELLED).findFirst();
        if (existing.isPresent()) {
            return existing.get().getPublicId();
        }
        var customer = customers.findByCustomerNo(r.customerNo() == null ? "" : r.customerNo().trim().toUpperCase(Locale.ROOT))
                .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_CUSTOMER", "Customer " + r.customerNo() + " is not in the customer master"));
        var b = new BillingStatement(r.sourceModule(), r.sourceRef(), currentUser.requireId(), clock.now());
        apply(b, new BillInput(customer.getPublicId(), r.fundCode(), r.orgUnitId(), r.billDate(), r.dueDate(), r.particulars(),
                r.lines().stream().map(l -> new LineInput(l.shipping() ? "SHIPPING" : "ITEM", l.component(), l.revenueCode(), l.description(), l.quantity(),
                        l.unitPrice(), l.discount(), l.taxCode())).toList()));
        bills.saveAndFlush(b);
        finalizeInternal(b, true);
        return b.getPublicId();
    }

    // --- views ---

    @Transactional(readOnly = true)
    public List<BillView> list(UUID customerId, String status) {
        var visible = access.requireAny(Bill.READ);
        Long customer = customerId == null ? null : customers.findByPublicId(customerId).map(Customer::getId).orElse(-1L);
        var s = blank(status) == null ? null : BillingStatement.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        return bills.search(customer, s).stream().filter(b -> visible.allows(b.getOrgUnitId(), b.getFundCode())).map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public BillView get(UUID id) {
        access.requireAny(Bill.READ);
        var b = bills.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Bill"));
        requireBill(Bill.READ, b);
        return view(b);
    }

    BillView view(BillingStatement b) {
        var posted = b.getJournalId() == null ? null : posting.posted(List.of(b.getJournalId())).get(b.getJournalId());
        var c = customers.findById(b.getCustomerId()).orElse(null);
        var template = b.getTemplateId() == null ? null : master.templateId(b.getTemplateId());
        return new BillView(b.getPublicId(), b.getBillNo(), c == null ? null : c.getPublicId(), c == null ? null : c.getCustomerNo(), c == null ? null : c.getName(),
                c == null ? null : c.getTin(), c == null ? null : c.getAddress(), b.getFundCode(), org.unit(b.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null),
                b.getBillDate(), b.getDueDate(), b.getParticulars(), b.getSourceModule(), b.getSourceRef(), b.getNetTotal(), b.getDiscountTotal(), b.getTaxTotal(),
                b.getTotal(), b.getPaid(), b.balance(), b.getStatus().name(), b.getPreparedBy() == currentUser.requireId(), b.getSentTo(), b.getSentAt(),
                b.getCancelReason(), b.getJournalId(), template, b.getLines().stream().map(l -> new LineView(l.getLineNo(), l.getKind(), l.getComponent(),
                        l.getRevenueCode(), l.getDescription(), l.getQuantity(), l.getUnitPrice(), l.getDiscount(), l.getTaxCode(), l.getTaxRate(), l.getNetAmount(),
                        l.getTaxAmount(), l.getTotal(), l.getPaid())).toList(), b.getNarrative(), billNo(b.getReplacesBillId()), billNo(b.getPenaltyOfBillId()),
                b.getFinalizedAt(), posted == null ? null : posted.journalNo(), posted == null ? null : posted.postedAt(), foreignView(b),
                instructions(b, c).map(Map.Entry::getValue).orElse(null), instructions(b, c).map(Map.Entry::getKey).orElse(null), b.getRevisionNo(),
                b.getContentTemplateId() == null ? null : jdbc.sql("SELECT name FROM bill.content_template WHERE id = :id").param("id", b.getContentTemplateId())
                        .query(String.class).optional().orElse(null),
                b.getId() == null ? null : jdbc.sql("SELECT status FROM bill.charge_adjustment WHERE bill_id = :b").param("b", b.getId()).query(String.class)
                        .optional().orElse(null));
    }

    /** The collection instructions of a bill and where they come from: BILL (its own), CUSTOMER or DEFAULT (the setting). */
    Optional<Map.Entry<String, String>> instructions(BillingStatement b, Customer c) {
        if (b.getCollectionInstructions() != null) {
            return Optional.of(Map.entry("BILL", b.getCollectionInstructions()));
        }
        return b.getStatus() == BillingStatement.Status.DRAFT && c != null ? defaultInstructions(c, b.getBillDate()) : Optional.empty();
    }

    private Optional<Map.Entry<String, String>> defaultInstructions(Customer c, LocalDate date) {
        if (c.getCollectionInstructions() != null && !c.getCollectionInstructions().isBlank()) {
            return Optional.of(Map.entry("CUSTOMER", c.getCollectionInstructions()));
        }
        return settings.collectionInstructions(date).map(v -> Map.entry("DEFAULT", v));
    }

    static ForeignView foreignView(BillingStatement b) {
        return b.getCurrencyCode() == null ? null : new ForeignView(b.getCurrencyCode(), plain(b.getFxRate()), b.getFxRateDate(), b.getFxRateReason(),
                b.getFcTotal(), b.getFcPaid(), b.fcBalance(), b.getLines().stream().map(BillingLine::getFcUnitPrice).toList(),
                b.getLines().stream().map(BillingLine::getFcTotal).toList());
    }

    static BigDecimal plain(BigDecimal v) {
        if (v == null) {
            return null;
        }
        var s = v.stripTrailingZeros();
        return s.scale() < 0 ? s.setScale(0) : s;
    }

    /** The bill's currency, foreign amounts and rate in words for the printed and online copies; empty for pesos. */
    static String foreignNote(BillingStatement b) {
        if (b.getCurrencyCode() == null) {
            return "";
        }
        return "Billed in " + b.getCurrencyCode() + ": total " + b.getCurrencyCode() + " " + money(b.getFcTotal()) + " at ₱" + plain(b.getFxRate()).toPlainString()
                + " per " + b.getCurrencyCode() + (b.getFxRateReason() == null ? " (approved rate of " + b.getFxRateDate() + ")" : " (" + b.getFxRateReason() + ")")
                + " = ₱" + money(b.getTotal());
    }

    private String billNo(Long id) {
        return id == null ? null : bills.findById(id).map(BillingStatement::getBillNo).orElse(null);
    }

    /** A draft prepared by this module's statement features: links it to its origin and keeps its narrative. */
    @Transactional
    BillView draftLinked(BillInput in, String narrative, Long replacesBillId, Long penaltyOfBillId, Long recurringId) {
        access.requireAny(Bill.CREATE);
        var b = new BillingStatement(null, null, currentUser.requireId(), clock.now());
        apply(b, in);
        requireOffice(b);
        texts(b, in);
        if (narrative != null) {
            b.narrative(checkedText(narrative, NARRATIVE_MAX, "narrative"));
        }
        b.origin(replacesBillId, penaltyOfBillId, recurringId);
        bills.saveAndFlush(b);
        audit.record(AuditEntry.of(Bill.MODULE, "bills", "BILL_DRAFTED").object("BillingStatement", b.getPublicId())
                .after(Map.of("replaces", String.valueOf(replacesBillId), "penaltyOf", String.valueOf(penaltyOfBillId), "recurring", String.valueOf(recurringId)))
                .build());
        return view(b);
    }

    /** Sets the long narrative of one's own draft (TOR 16.5). */
    @Transactional
    public BillView setNarrative(UUID id, String text) {
        var b = own(id);
        b.narrative(checkedText(text, NARRATIVE_MAX, "narrative"));
        return view(b);
    }

    /** Sets the collection instructions of one's own draft (TOR 16.5); empty falls back to the customer's or PCSO's default. */
    @Transactional
    public BillView setCollectionInstructions(UUID id, String text) {
        var b = own(id);
        b.collectionInstructions(checkedText(text, INSTRUCTIONS_MAX, "collection instructions"));
        return view(b);
    }

    /**
     * Revises the wording of an issued bill (TOR 16.4): its particulars, narrative and collection instructions, with the
     * reason. Amounts, dates and the customer are corrected by a replacement bill instead ({@link BillingStatements#correct}).
     * The revision is kept with what it changed, and the next print is marked as a revised copy.
     */
    @Transactional
    public BillView revise(UUID id, String particulars, String narrative, String collectionInstructions, String reason) {
        access.requireAny(Bill.CREATE);
        if (blank(reason) == null || reason.length() > 1000) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say what is corrected, in up to 1,000 characters");
        }
        var b = bills.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Bill"));
        requireBill(Bill.CREATE, b);
        var p = blank(particulars) == null ? b.getParticulars() : particulars.strip();
        if (p.length() > 1000) {
            throw new Errors.RuleViolation("TOO_LONG", "The particulars are up to 1,000 characters");
        }
        var n = checkedText(narrative, NARRATIVE_MAX, "narrative");
        var ci = checkedText(collectionInstructions, INSTRUCTIONS_MAX, "collection instructions");
        var before = texts(b.getParticulars(), b.getNarrative(), b.getCollectionInstructions());
        var after = texts(p, n, ci);
        if (before.equals(after)) {
            throw new Errors.RuleViolation("NO_CHANGE", "Nothing was changed");
        }
        var no = b.revise(p, n, ci);
        jdbc.sql("""
                INSERT INTO bill.bill_revision (bill_id, revision_no, reason, before_json, after_json, revised_by, revised_at)
                VALUES (:b, :n, :r, :before, :after, :by, :at)""").param("b", b.getId()).param("n", no).param("r", reason.strip())
                .param("before", json(before)).param("after", json(after)).param("by", currentUser.requireId())
                .param("at", java.time.LocalDateTime.ofInstant(clock.now(), java.time.ZoneOffset.UTC)).update();
        audit.record(AuditEntry.of(Bill.MODULE, "bills", "BILL_REVISED").object("BillingStatement", b.getBillNo()).reason(reason.strip()).before(before)
                .after(after).build());
        return view(bills.saveAndFlush(b));
    }

    @Transactional(readOnly = true)
    public List<RevisionView> revisions(UUID id) {
        access.requireAny(Bill.READ);
        var b = bills.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Bill"));
        requireBill(Bill.READ, b);
        return jdbc.sql("""
                SELECT r.revision_no, r.reason, u.display_name, r.revised_at, r.before_json, r.after_json FROM bill.bill_revision r
                JOIN iam.fas_user u ON u.id = r.revised_by WHERE r.bill_id = :b ORDER BY r.revision_no""").param("b", b.getId())
                .query((rs, i) -> new RevisionView(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toLocalDateTime().toInstant(java.time.ZoneOffset.UTC),
                        map(rs.getString(5)), map(rs.getString(6)))).list();
    }

    private static Map<String, String> texts(String particulars, String narrative, String instructions) {
        var m = new LinkedHashMap<String, String>();
        m.put("particulars", particulars);
        m.put("narrative", narrative == null ? "" : narrative);
        m.put("collectionInstructions", instructions == null ? "" : instructions);
        return m;
    }

    private String json(Map<String, String> m) {
        try {
            return mapper.writeValueAsString(m);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, String> map(String value) {
        try {
            return mapper.readValue(value, new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, String>>() {
            });
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    Optional<BillingStatement> entity(UUID id) {
        return bills.findByPublicId(id);
    }

    Optional<BillingStatement> entityById(long id) {
        return bills.findById(id);
    }

    /** Validates a bill without saving it; returns its total. */
    BigDecimal check(BillInput in) {
        var b = new BillingStatement(null, null, currentUser.requireId(), clock.now());
        apply(b, in);
        return b.getTotal();
    }

    /** The system's own data of a bill for the EIS queue and the buyer's online view; {@link BirEis} writes the BIR's format from it. */
    Map<String, Object> payload(BillingStatement b, Customer c, String event) {
        var p = new LinkedHashMap<String, Object>();
        p.put("documentType", "BILLING_STATEMENT");
        p.put("event", event);
        p.put("documentNumber", b.getBillNo());
        p.put("documentDate", b.getBillDate().toString());
        p.put("dueDate", b.getDueDate().toString());
        p.put("seller", seller(b.getBillDate()));
        p.put("buyer", buyer(c));
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : b.getLines()) {
            var m = new LinkedHashMap<String, Object>();
            m.put("lineNo", l.getLineNo());
            m.put("description", l.getDescription());
            m.put("quantity", l.getQuantity().stripTrailingZeros().toPlainString());
            m.put("unitPrice", l.getUnitPrice().stripTrailingZeros().toPlainString());
            m.put("discount", money(l.getDiscount()));
            m.put("netAmount", money(l.getNetAmount()));
            m.put("taxCode", l.getTaxCode());
            m.put("taxRate", l.getTaxRate() == null ? null : l.getTaxRate().stripTrailingZeros().toPlainString());
            m.put("taxAmount", money(l.getTaxAmount()));
            m.put("total", money(l.getTotal()));
            lines.add(m);
        }
        p.put("lines", lines);
        p.put("netTotal", money(b.getNetTotal()));
        p.put("discountTotal", money(b.getDiscountTotal()));
        p.put("taxTotal", money(b.getTaxTotal()));
        p.put("total", money(b.getTotal()));
        // the amounts are in pesos, as the BIR receives them; a foreign-currency bill adds its currency, foreign total and rate
        p.put("currency", "PHP");
        if (b.getCurrencyCode() != null) {
            var f = new LinkedHashMap<String, Object>();
            f.put("currency", b.getCurrencyCode());
            f.put("total", money(b.getFcTotal()));
            f.put("rate", plain(b.getFxRate()).toPlainString());
            f.put("rateDate", b.getFxRateDate().toString());
            f.put("note", foreignNote(b));
            p.put("foreignCurrency", f);
        }
        if ("CANCEL".equals(event)) {
            p.put("cancelReason", b.getCancelReason());
        }
        return p;
    }

    Map<String, Object> seller(LocalDate date) {
        var s = settings.seller(date);
        var m = new LinkedHashMap<String, Object>();
        m.put("tin", s.map(BillSettings.Seller::tin).orElse(null));
        m.put("name", s.map(BillSettings.Seller::name).orElse(null));
        m.put("address", s.map(BillSettings.Seller::address).orElse(null));
        m.put("branchCode", s.map(BillSettings.Seller::branchCode).orElse(null));
        m.put("businessName", s.map(BillSettings.Seller::businessName).orElse(null));
        m.put("email", s.map(BillSettings.Seller::email).orElse(null));
        m.put("vatRegistered", s.map(BillSettings.Seller::vatRegistered).orElse(null));
        m.put("ptiNumber", s.map(BillSettings.Seller::ptiNumber).orElse(null));
        return m;
    }

    static Map<String, Object> buyer(Customer c) {
        var m = new LinkedHashMap<String, Object>();
        m.put("customerNo", c.getCustomerNo());
        m.put("name", c.getName());
        m.put("tin", c.getTin());
        m.put("address", c.getAddress());
        m.put("email", c.getEmail());
        return m;
    }

    static String money(BigDecimal v) {
        return BillRules.cents(v).toPlainString();
    }

    private static DomainException.Violation v(String f, String c, String m) {
        return new DomainException.Violation(f, c, m);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
