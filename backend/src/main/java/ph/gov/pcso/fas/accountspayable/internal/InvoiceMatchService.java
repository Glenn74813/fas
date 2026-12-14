package ph.gov.pcso.fas.accountspayable.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accountspayable.DisbursementApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.budget.BudgetApi;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.inventory.ReceiptApi;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.procurement.PurchaseOrderApi;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Supplier invoices and the three-way match (TOR 13.2–13.4, 22.4.9).
 *
 * <ul>
 * <li>The AP clerk enters the supplier's invoice against its PO (TOR 13.2: the PO's lines and prices are retrieved).
 * Each invoice line is matched automatically with the PO line's price and with the accepted deliveries (IAR lines) on
 * it not yet invoiced ({@link MatchRules}); what does not match is listed as exceptions (TOR 13.3).</li>
 * <li>A matched invoice is submitted to the Department Manager ({@code AP_MATCH}). Approval posts the AP clearing
 * entry: Dr goods received not invoiced ({@code IAR/SUSPENSE}, the receipts' value) / Cr AP clearing
 * ({@code AP_MATCH/CLEARING}, the amount payable), with any tolerated price variance to {@code AP_MATCH/PRICE_VARIANCE}
 * and added to (or released from) the PO line's budget at actual, and any purchase discount to {@code AP_MATCH/DISCOUNT}
 * and released from the budget (TOR 22.4.8).</li>
 * <li>The voucher is then prepared from the invoice (TOR 13.4): Dr AP clearing / Cr taxes / Cr AP trade. Its lines are
 * not charged to the budget again; paying it moves them from actual to disbursed.</li>
 * </ul>
 */
@Service
class InvoiceMatchService {

    static final String CREATE = "ap:invoice:create";
    static final String WORKFLOW = "AP_MATCH";
    static final String TOLERANCE_KEY = "ap.match-tolerances";
    static final String SOURCE = "SUPPLIER_INVOICE";
    /** Posting-rule keys (G §4): AP_MATCH/CLEARING and AP_MATCH/PRICE_VARIANCE; the receipts clear IAR/SUSPENSE. */
    static final String EVENT = "AP_MATCH";
    private static final List<String> COMMITTED = List.of("PENDING_APPROVAL", "APPROVED", "VOUCHERED", "PAID");

    private final SupplierInvoiceRepository invoices;
    private final DisbursementVoucherRepository dvs;
    private final VoucherService vouchers;
    private final PurchaseOrderApi orders;
    private final ReceiptApi receipts;
    private final SupplierDirectory suppliers;
    private final OrgDirectory org;
    private final BudgetApi budget;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final ConfigLookup config;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ObjectMapper json;
    private final JdbcClient jdbc;
    private final DeliveryPenaltyService penalties;

    private final ph.gov.pcso.fas.organization.ReportingDimensions dimensions;

    InvoiceMatchService(SupplierInvoiceRepository invoices, DisbursementVoucherRepository dvs, VoucherService vouchers, PurchaseOrderApi orders,
            ReceiptApi receipts, SupplierDirectory suppliers, OrgDirectory org, BudgetApi budget, PostingApi posting, AccountDetermination rules,
            ConfigLookup config, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            ObjectMapper json, JdbcClient jdbc, DeliveryPenaltyService penalties, ph.gov.pcso.fas.organization.ReportingDimensions dimensions) {
        this.dimensions = dimensions;
        this.penalties = penalties;
        this.invoices = invoices;
        this.dvs = dvs;
        this.vouchers = vouchers;
        this.orders = orders;
        this.receipts = receipts;
        this.suppliers = suppliers;
        this.org = org;
        this.budget = budget;
        this.posting = posting;
        this.rules = rules;
        this.config = config;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.json = json;
        this.jdbc = jdbc;
    }

    /** @param discount purchase discount on the line stated by the supplier (TOR 22.4.8); null = none */
    record LineInput(long poLineId, BigDecimal quantity, BigDecimal unitPrice, BigDecimal discount) {
    }

    record InvoiceInput(UUID poId, String invoiceNo, LocalDate invoiceDate, LocalDate receivedDate, BigDecimal statedTotal, String remarks,
            List<LineInput> lines) {
    }

    record ReceiptView(String iarNo, String drNo, BigDecimal quantity, BigDecimal amount) {
    }

    record LineView(int lineNo, long poLineId, String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal amount,
            BigDecimal poUnitPrice, BigDecimal receiptAmount, BigDecimal variance, BigDecimal discount, BigDecimal payable, List<ReceiptView> receipts) {
    }

    record ExceptionView(Integer lineNo, String code, String message) {
    }

    record InvoiceView(UUID id, String invoiceNo, LocalDate invoiceDate, LocalDate receivedDate, UUID poId, String poNo, String supplierCode,
            String supplierName, String fundCode, BigDecimal statedTotal, BigDecimal totalAmount, BigDecimal receiptAmount, String status,
            String matchStatus, boolean preparedByMe, String remarks, String decisionReason, UUID journalId, UUID dvId, String dvNo,
            List<LineView> lines, List<ExceptionView> exceptions) {
    }

    /** A PO line with what was accepted and what is still to invoice (TOR 13.2). */
    record OpenLine(long poLineId, int lineNo, String description, String unit, BigDecimal ordered, BigDecimal unitPrice, BigDecimal accepted,
            BigDecimal invoiced, BigDecimal open, BigDecimal openAmount) {
    }

    record OpenOrder(UUID poId, String poNo, String supplierCode, String supplierName, String fundCode, LocalDate poDate, BigDecimal openAmount,
            List<OpenLine> lines) {
    }

    /** Received and not yet invoiced (accepted IAR lines not fully covered by a submitted invoice), with their age. */
    record UninvoicedRow(String poNo, String supplierCode, String supplierName, String iarNo, String drNo, LocalDate deliveryDate, long days,
            String description, BigDecimal quantity, BigDecimal amount, String fundCode) {
    }

    record ExceptionRow(UUID invoiceId, String invoiceNo, String supplierCode, String supplierName, String poNo, LocalDate receivedDate, long days,
            BigDecimal statedTotal, List<ExceptionView> exceptions) {
    }

    record ExceptionReport(List<ExceptionRow> unmatchedInvoices, List<UninvoicedRow> receivedNotInvoiced) {
    }

    /** Billings and their age (TOR 13.12): every invoice not yet paid, by days since PCSO received it. */
    record BillingAgeRow(String invoiceNo, String supplierCode, String supplierName, String poNo, LocalDate invoiceDate, LocalDate receivedDate,
            long days, String status, String matchStatus, BigDecimal amount) {
    }

    // --- retrieving POs to invoice (TOR 13.2) ---

    @Transactional(readOnly = true)
    public List<OpenOrder> invoiceable() {
        var visible = access.requireAny(VoucherService.READ);
        var byPo = new java.util.LinkedHashMap<UUID, List<ReceiptApi.Receipt>>();
        receipts.accepted().forEach(r -> byPo.computeIfAbsent(r.poId(), k -> new ArrayList<>()).add(r));
        var out = new ArrayList<OpenOrder>();
        for (var e : byPo.entrySet()) {
            if (!visible.everything() && !poVisible(visible, e.getKey())) {
                continue; // another office's PO (Inc 165)
            }
            var o = openOrder(e.getKey(), e.getValue(), -1);
            if (o.openAmount().signum() > 0) {
                out.add(o);
            }
        }
        return out;
    }

    @Transactional(readOnly = true)
    public OpenOrder openOrder(UUID poId) {
        access.requireAny(VoucherService.READ);
        var po = orders.find(poId).orElseThrow(() -> new Errors.NotFound("Purchase order"));
        access.requireRecord(VoucherService.READ, po.orgUnitId(), po.fundCode(), "Purchase order");
        return openOrder(poId, receipts.accepted(poId), -1);
    }

    /** The invoice takes its office and fund from its PO. */
    private boolean poVisible(ph.gov.pcso.fas.shared.security.DataScope visible, UUID poId) {
        return orders.find(poId).map(po -> visible.allows(po.orgUnitId(), po.fundCode())).orElse(false);
    }

    private OpenOrder openOrder(UUID poId, List<ReceiptApi.Receipt> accepted, long self) {
        var po = orders.find(poId).orElseThrow(() -> new Errors.NotFound("Purchase order"));
        var s = suppliers.findById(po.supplierId()).orElseThrow();
        var invoiced = invoiced(poId, self);
        var lines = new ArrayList<OpenLine>();
        var total = BigDecimal.ZERO;
        for (var pl : po.lines()) {
            var got = accepted.stream().filter(r -> r.poLineId() == pl.id()).toList();
            var acceptedQty = got.stream().map(ReceiptApi.Receipt::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
            var invQty = BigDecimal.ZERO;
            var openAmount = BigDecimal.ZERO;
            for (var r : got) {
                var done = invoiced.getOrDefault(r.iarLineId(), Done.NONE);
                invQty = invQty.add(done.quantity());
                openAmount = openAmount.add(r.amount().subtract(done.amount()));
            }
            total = total.add(openAmount);
            lines.add(new OpenLine(pl.id(), pl.lineNo(), pl.description(), pl.unit(), pl.quantity(), pl.unitPrice(), acceptedQty, invQty,
                    acceptedQty.subtract(invQty), openAmount));
        }
        return new OpenOrder(po.publicId(), po.poNo(), s.code(), s.name(), po.fundCode(), po.poDate(), total, lines);
    }

    private record Done(BigDecimal quantity, BigDecimal amount) {
        static final Done NONE = new Done(BigDecimal.ZERO, BigDecimal.ZERO);
    }

    /** What submitted invoices (other than {@code self}) already took from each receipt of a PO. */
    private Map<Long, Done> invoiced(UUID poId, long self) {
        var out = new HashMap<Long, Done>();
        jdbc.sql("""
                SELECT r.iar_line_id, SUM(r.quantity) AS q, SUM(r.amount) AS a
                FROM ap.invoice_receipt r
                JOIN ap.supplier_invoice_line l ON l.id = r.invoice_line_id
                JOIN ap.supplier_invoice i ON i.id = l.invoice_id
                WHERE i.po_id = :po AND i.status IN (:statuses) AND i.id <> :self
                GROUP BY r.iar_line_id""").param("po", poId).param("statuses", COMMITTED).param("self", self)
                .query((rs, n) -> Map.entry(rs.getLong(1), new Done(rs.getBigDecimal(2), rs.getBigDecimal(3))))
                .list().forEach(e -> out.put(e.getKey(), e.getValue()));
        return out;
    }

    // --- drafts and matching ---

    @Transactional
    public InvoiceView create(InvoiceInput in) {
        access.requireAny(CREATE);
        if (in.poId() == null) {
            throw new Errors.RuleViolation("INVALID_INVOICE", "Choose the purchase order the invoice is for");
        }
        var po = orders.find(in.poId()).orElseThrow(() -> new Errors.NotFound("Purchase order"));
        access.requireRecord(CREATE, po.orgUnitId(), po.fundCode(), "Purchase order"); // the invoice is the PO's office's
        var inv = new SupplierInvoice(po.supplierId(), po.publicId(), po.poNo(), po.fundCode(), po.orgUnitId(), currentUser.requireId(), clock.now());
        apply(inv, po, in);
        invoices.saveAndFlush(inv);
        match(inv);
        audit.record(AuditEntry.of(VoucherService.MODULE, "invoice", "INVOICE_ENTERED").object("SupplierInvoice", inv.getPublicId())
                .transactionRef(po.poNo()).after(Map.of("invoiceNo", inv.getInvoiceNo(), "match", inv.getMatchStatus().name())).build());
        return view(inv);
    }

    @Transactional
    public InvoiceView update(UUID id, InvoiceInput in) {
        var inv = ownDraft(id);
        var po = orders.find(inv.getPoId()).orElseThrow();
        inv.clearLines();
        invoices.saveAndFlush(inv);
        apply(inv, po, in);
        invoices.saveAndFlush(inv);
        match(inv);
        return view(inv);
    }

    /** Runs the match again, e.g. after more deliveries were accepted. */
    @Transactional
    public InvoiceView rematch(UUID id) {
        var inv = ownDraft(id);
        match(inv);
        return view(inv);
    }

    @Transactional
    public InvoiceView cancel(UUID id, String reason) {
        var inv = ownDraft(id);
        inv.cancelDraft(reason == null || reason.isBlank() ? "cancelled draft" : reason.trim());
        audit.record(AuditEntry.of(VoucherService.MODULE, "invoice", "INVOICE_CANCELLED").object("SupplierInvoice", inv.getPublicId())
                .reason(inv.getDecisionReason()).build());
        return view(inv);
    }

    private SupplierInvoice ownDraft(UUID id) {
        access.requireAny(CREATE);
        var inv = invoices.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Supplier invoice"));
        access.requireRecord(CREATE, inv.getOrgUnitId(), inv.getFundCode(), "Supplier invoice");
        if (inv.getPreparedBy() != currentUser.requireId()) {
            throw new Errors.Forbidden("preparer of this invoice");
        }
        if (inv.getStatus() != SupplierInvoice.Status.DRAFT) {
            throw new Errors.Conflict("INVOICE_STATUS", "Only a draft invoice can be changed; this one is " + inv.getStatus());
        }
        return inv;
    }

    private void apply(SupplierInvoice inv, PurchaseOrderApi.Order po, InvoiceInput in) {
        var p = new ArrayList<DomainException.Violation>();
        var no = in.invoiceNo() == null ? null : in.invoiceNo().trim();
        if (no == null || no.isEmpty() || no.length() > 60) {
            p.add(v("invoiceNo", "REQUIRED", "The supplier's invoice number (up to 60 characters) is required"));
        } else if (invoices.duplicate(po.supplierId(), no, inv.getId() == null ? -1 : inv.getId())) {
            throw new Errors.Conflict("DUPLICATE_INVOICE", "Invoice " + no + " of this supplier has already been entered");
        }
        if (in.invoiceDate() == null) {
            p.add(v("invoiceDate", "REQUIRED", "The invoice date is required"));
        }
        var received = in.receivedDate() == null ? clock.today() : in.receivedDate();
        if (received.isAfter(clock.today())) {
            p.add(v("receivedDate", "FUTURE_DATE", "The date the billing was received cannot be in the future"));
        }
        if (in.statedTotal() == null || in.statedTotal().signum() <= 0 || in.statedTotal().stripTrailingZeros().scale() > 2) {
            p.add(v("statedTotal", "INVALID_AMOUNT", "The invoice total as stated by the supplier, in centavos"));
        }
        if (in.remarks() != null && in.remarks().length() > 1000) {
            p.add(v("remarks", "TOO_LONG", "Remarks of up to 1,000 characters"));
        }
        var ls = in.lines() == null ? List.<LineInput>of() : in.lines();
        if (ls.isEmpty()) {
            p.add(v("lines", "REQUIRED", "Add the invoiced PO lines with quantity and unit price"));
        }
        var seen = new HashSet<Long>();
        var lines = new ArrayList<InvoiceLine>();
        for (int i = 0; i < ls.size(); i++) {
            var l = ls.get(i);
            var pl = po.lines().stream().filter(x -> x.id() == l.poLineId()).findFirst();
            if (pl.isEmpty()) {
                p.add(v("lines[" + i + "].poLineId", "NOT_ON_PO", "Line " + (i + 1) + " is not a line of PO " + po.poNo()));
                continue;
            }
            if (!seen.add(l.poLineId())) {
                p.add(v("lines[" + i + "].poLineId", "DUPLICATE_LINE", "PO line " + pl.get().lineNo() + " is invoiced twice"));
                continue;
            }
            if (l.quantity() == null || l.quantity().signum() <= 0 || l.quantity().stripTrailingZeros().scale() > 4) {
                p.add(v("lines[" + i + "].quantity", "INVALID_QUANTITY", "Line " + (i + 1) + ": a positive quantity"));
                continue;
            }
            if (l.unitPrice() == null || l.unitPrice().signum() < 0 || l.unitPrice().stripTrailingZeros().scale() > 4) {
                p.add(v("lines[" + i + "].unitPrice", "INVALID_PRICE", "Line " + (i + 1) + ": the invoiced unit price"));
                continue;
            }
            var discount = l.discount() == null ? BigDecimal.ZERO : l.discount();
            if (discount.signum() < 0 || discount.stripTrailingZeros().scale() > 2) {
                p.add(v("lines[" + i + "].discount", "INVALID_DISCOUNT", "Line " + (i + 1) + ": a discount of 0 or more, in centavos"));
                continue;
            }
            var x = pl.get();
            lines.add(new InvoiceLine(lines.size() + 1, x.id(), x.description(), l.quantity(), l.unitPrice(), discount, x.unitPrice(), x.budgetLineId(),
                    x.accountCode(), x.chargedOrgUnit()));
        }
        if (!p.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_INVOICE", "The invoice has errors", p);
        }
        inv.edit(no, in.invoiceDate(), received, in.statedTotal(), blank(in.remarks()), lines);
    }

    /** The three-way match (TOR 13.3): every line against the PO price and the accepted, not yet invoiced receipts. */
    private void match(SupplierInvoice inv) {
        var tolerance = tolerance(inv.getInvoiceDate());
        var open = new HashMap<Long, List<MatchRules.Open>>();
        var done = invoiced(inv.getPoId(), inv.getId());
        for (var r : receipts.accepted(inv.getPoId())) {
            var d = done.getOrDefault(r.iarLineId(), Done.NONE);
            var q = r.quantity().subtract(d.quantity());
            if (q.signum() > 0) {
                open.computeIfAbsent(r.poLineId(), k -> new ArrayList<>()).add(new MatchRules.Open(r.iarLineId(), r.iarNo(), r.drNo(), r.orgUnitId(), q,
                        r.amount().subtract(d.amount()), r.unitCost()));
            }
        }
        var found = new ArrayList<MatchException>();
        var supplier = suppliers.findById(inv.getSupplierId()).orElseThrow();
        if (!supplier.canTransact()) { // TOR 12.5: an invoice of a supplier on hold is matched; its payment is held
            found.add(new MatchException(null, "SUPPLIER_NOT_ACTIVE", "Supplier " + supplier.code() + " is " + supplier.status()));
        }
        var lines = BigDecimal.ZERO;
        for (var l : inv.getLines()) {
            var r = MatchRules.line(l.getLineNo(), l.getQuantity(), l.getUnitPrice(), l.getPoUnitPrice(), open.getOrDefault(l.getPoLineId(), List.of()),
                    tolerance.tolerance());
            l.matched(r);
            r.exceptions().forEach(x -> found.add(new MatchException(x.lineNo(), x.code(), x.message())));
            if (l.getDiscount().compareTo(r.amount()) >= 0 && l.getDiscount().signum() > 0) {
                found.add(new MatchException(l.getLineNo(), "DISCOUNT_TOO_LARGE", "Line " + l.getLineNo() + ": the discount must be less than the line's "
                        + r.amount().toPlainString()));
            }
            lines = lines.add(l.getPayable());
        }
        MatchRules.total(inv.getStatedTotal(), lines, tolerance.tolerance()).forEach(x -> found.add(new MatchException(x.lineNo(), x.code(), x.message())));
        inv.matched(found, tolerance.versionId(), clock.now());
        invoices.saveAndFlush(inv);
    }

    private record Applied(MatchRules.Tolerance tolerance, UUID versionId) {
    }

    private Applied tolerance(LocalDate date) {
        return config.effective(TOLERANCE_KEY, date).map(v -> {
            try {
                return new Applied(MatchRules.parse(v.value(), json), v.versionId());
            } catch (IllegalArgumentException e) {
                throw new Errors.RuleViolation("TOLERANCE_INVALID", "The approved " + TOLERANCE_KEY + " setting is invalid: " + e.getMessage());
            }
        }).orElse(new Applied(MatchRules.Tolerance.NONE, null));
    }

    // --- submission and the Department Manager's approval (TOR 13.3) ---

    /** @param budgetAcknowledgement reason for exceeding a SOFT-controlled budget with a tolerated price increase, if any */
    @Transactional
    public InvoiceView submit(UUID id, String budgetAcknowledgement) {
        var inv = ownDraft(id);
        // one submission per PO at a time, so two invoices cannot take the same receipts
        var lock = jdbc.sql("""
                DECLARE @r INT;
                EXEC @r = sp_getapplock @Resource = :r, @LockMode = 'Exclusive', @LockOwner = 'Transaction', @LockTimeout = 10000;
                SELECT @r""").param("r", "ap-match:" + inv.getPoId()).query(Integer.class).single();
        if (lock < 0) {
            throw new Errors.Conflict("INVOICE_BUSY", "Another invoice for PO " + inv.getPoNo() + " is being submitted; try again");
        }
        match(inv);
        var instance = workflow.start(new WorkflowApi.StartRequest(WORKFLOW, inv.getPublicId().toString(), "Invoice " + inv.getInvoiceNo() + " · PO "
                + inv.getPoNo() + " · " + suppliers.findById(inv.getSupplierId()).orElseThrow().name(), inv.getTotalAmount(), "PHP", inv.getFundCode(),
                inv.getOrgUnitId(), Set.of()));
        inv.submitted(instance, clock.now(), blank(budgetAcknowledgement));
        audit.record(AuditEntry.of(VoucherService.MODULE, "invoice", "INVOICE_SUBMITTED").object("SupplierInvoice", inv.getPublicId())
                .transactionRef(inv.getPoNo()).after(Map.of("amount", inv.getTotalAmount().toPlainString())).build());
        return view(inv);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var inv = invoices.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> approve(inv, e.actorUserId());
            case RETURNED -> inv.returned(e.reason());
            case REJECTED -> inv.rejected(e.actorUserId(), clock.now(), e.reason());
            case CANCELLED -> inv.returned("withdrawn by the preparer");
        }
        audit.record(AuditEntry.of(VoucherService.MODULE, "invoice", "INVOICE_" + e.outcome().name()).object("SupplierInvoice", inv.getPublicId())
                .transactionRef(inv.getPoNo()).reason(e.reason()).build());
    }

    private void approve(SupplierInvoice inv, Long approver) {
        var date = clock.today();
        var fund = inv.getFundCode();
        var unit = org.unit(inv.getOrgUnitId()).orElseThrow().publicId();
        var supplier = suppliers.findById(inv.getSupplierId()).orElseThrow();
        var clearing = rules.account(EVENT, "CLEARING", fund, null, date);
        var suspense = rules.account("IAR", "SUSPENSE", fund, null, date);
        var text = "Invoice " + inv.getInvoiceNo() + " · PO " + inv.getPoNo() + " · " + supplier.name();
        var lines = new ArrayList<PostingApi.Line>();
        for (var l : inv.getLines()) {
            for (var r : l.getReceipts()) {
                if (r.getAmount().signum() > 0) {
                    lines.add(new PostingApi.Line(suspense, fund, r.getOrgUnitId(), r.getAmount(), null, "IAR " + r.getIarNo() + " · DR " + r.getDrNo(), null,
                            null));
                }
            }
            var variance = l.getVariance();
            if (variance.signum() != 0) {
                var account = rules.account(EVENT, "PRICE_VARIANCE", fund, null, date);
                var at = l.getChargedOrgUnit() == null ? unit : l.getChargedOrgUnit();
                lines.add(new PostingApi.Line(account, fund, at, variance.signum() > 0 ? variance : null, variance.signum() < 0 ? variance.negate() : null,
                        "Price variance, line " + l.getLineNo(), null, null));
                if (l.getBudgetLineId() != null) {
                    var up = variance.signum() > 0;
                    budget.move(new BudgetApi.Movement(VoucherService.MODULE, SOURCE, inv.getPublicId().toString(), "VARIANCE",
                            "sinv:" + inv.getPublicId() + ":variance:" + l.getLineNo(), date, fund, at, l.getBudgetAccount(), up ? null : BudgetApi.Stage.ACTUAL,
                            up ? BudgetApi.Stage.ACTUAL : null, variance.abs(), inv.getBudgetAcknowledgement(), l.getBudgetLineId()));
                }
            }
        }
        for (var l : inv.getLines()) {
            if (l.getDiscount().signum() == 0) {
                continue;
            }
            // a purchase discount: less to pay, and less of the budget used
            var at = l.getChargedOrgUnit() == null ? unit : l.getChargedOrgUnit();
            lines.add(new PostingApi.Line(rules.account(EVENT, "DISCOUNT", fund, null, date), fund, at, null, l.getDiscount(), "Purchase discount, line "
                    + l.getLineNo(), null, null));
            if (l.getBudgetLineId() != null) {
                budget.move(new BudgetApi.Movement(VoucherService.MODULE, SOURCE, inv.getPublicId().toString(), "DISCOUNT",
                        "sinv:" + inv.getPublicId() + ":discount:" + l.getLineNo(), date, fund, at, l.getBudgetAccount(), BudgetApi.Stage.ACTUAL, null,
                        l.getDiscount(), null, l.getBudgetLineId()));
            }
        }
        lines.add(new PostingApi.Line(clearing, fund, unit, null, inv.getTotalAmount(), text, "SUPPLIER", supplier.code()));
        var now = clock.now();
        var posted = posting.post(new PostingApi.PostingRequest(VoucherService.MODULE, SOURCE, inv.getInvoiceNo(), "MATCHED", "sinv:" + inv.getPublicId(),
                inv.getInvoiceDate(), date, false, text, lines).approvedBy(inv.getPreparedBy(), inv.getCreatedAt(), approver, now));
        inv.approved(approver, now, clearing, posted.journalId());
    }

    // --- the voucher (TOR 13.4) ---

    @Transactional
    public InvoiceView prepareVoucher(UUID id, LocalDate dvDate, String particulars) {
        access.requireAny(CREATE);
        var inv = invoices.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Supplier invoice"));
        access.requireRecord(CREATE, inv.getOrgUnitId(), inv.getFundCode(), "Supplier invoice");
        if (inv.getStatus() != SupplierInvoice.Status.APPROVED) {
            throw new Errors.Conflict("INVOICE_STATUS", "Invoice " + inv.getInvoiceNo() + " is " + inv.getStatus() + "; only an approved, matched "
                    + "invoice without a voucher can be vouchered");
        }
        var charges = inv.getLines().stream().map(l -> new VoucherService.MatchedCharge(inv.getClearingAccount(), "PO " + inv.getPoNo() + " line "
                + l.getLineNo() + " · " + truncate(l.getDescription(), 400), l.getPayable(), l.getBudgetLineId())).toList();
        var text = blank(particulars) == null ? "Payment of invoice " + inv.getInvoiceNo() + " for PO " + inv.getPoNo() : particulars.trim();
        var penalty = penalties.toWithhold(inv); // TOR 13.13: an approved late-delivery penalty is withheld
        var dvId = vouchers.submitMatched(inv.getId(), inv.getFundCode(), inv.getOrgUnitId(), inv.getSupplierId(), dvDate, text, inv.getInvoiceNo(),
                inv.getInvoiceDate(), "PO " + inv.getPoNo(), charges, penalty);
        inv.vouchered(dvId);
        return view(inv);
    }

    /**
     * Goods are about to be returned to the supplier (TOR 22.4.8). Only what is not yet invoiced can go back this way;
     * returning invoiced goods needs a debit memo against the supplier, which is not built (CL-077).
     */
    @EventListener
    void on(ReceiptApi.ReturningGoods e) {
        var have = receipts.accepted(e.poId()).stream().filter(r -> r.iarLineId() == e.iarLineId()).map(ReceiptApi.Receipt::quantity)
                .findFirst().orElse(BigDecimal.ZERO);
        var open = have.subtract(invoiced(e.poId(), -1).getOrDefault(e.iarLineId(), Done.NONE).quantity());
        if (e.quantity().compareTo(open) > 0) {
            throw new Errors.RuleViolation("RETURN_ALREADY_INVOICED", "IAR " + e.iarNo() + ": only " + open.stripTrailingZeros().toPlainString()
                    + " of this delivery is not yet invoiced; goods already invoiced cannot be returned this way");
        }
    }

    @EventListener
    void on(DisbursementApi.VoucherWithdrawn e) {
        dvs.findByPublicId(e.dvId()).flatMap(dv -> invoices.findByDvId(dv.getId())).ifPresent(inv -> {
            inv.voucherWithdrawn();
            invoices.save(inv);
        });
    }

    @EventListener
    void on(DisbursementApi.VoucherPaid e) {
        dvs.findByPublicId(e.dvId()).flatMap(dv -> invoices.findByDvId(dv.getId())).ifPresent(inv -> {
            inv.paid();
            invoices.save(inv);
        });
    }

    // --- queries and reports ---

    @Transactional(readOnly = true)
    public List<InvoiceView> list(String status) {
        var visible = access.requireAny(VoucherService.READ);
        var s = blank(status) == null ? null : SupplierInvoice.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        return invoices.search(s).stream().filter(i -> visible.allows(i.getOrgUnitId(), i.getFundCode())).map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public InvoiceView get(UUID id) {
        access.requireAny(VoucherService.READ);
        var inv = invoices.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Supplier invoice"));
        access.requireRecord(VoucherService.READ, inv.getOrgUnitId(), inv.getFundCode(), "Supplier invoice");
        return view(inv);
    }

    /** The exception report (TOR 13.3, 22.4.9): unmatched draft invoices, and deliveries received but not invoiced. */
    @Transactional(readOnly = true)
    public ExceptionReport exceptions(LocalDate asOf) {
        var visible = access.requireAny(VoucherService.READ);
        var date = asOf == null ? clock.today() : asOf;
        var unmatched = invoices.findByMatchStatusAndStatusOrderByReceivedDateAsc(SupplierInvoice.Match.EXCEPTION, SupplierInvoice.Status.DRAFT).stream()
                .filter(i -> visible.allows(i.getOrgUnitId(), i.getFundCode()))
                .map(i -> {
                    var s = suppliers.findById(i.getSupplierId()).orElseThrow();
                    return new ExceptionRow(i.getPublicId(), i.getInvoiceNo(), s.code(), s.name(), i.getPoNo(), i.getReceivedDate(),
                            ChronoUnit.DAYS.between(i.getReceivedDate(), date), i.getStatedTotal(), exceptions(i));
                }).toList();
        var rows = new ArrayList<UninvoicedRow>();
        var done = new HashMap<UUID, Map<Long, Done>>();
        var poOk = new HashMap<UUID, Boolean>();
        for (var r : receipts.accepted()) {
            if (!visible.everything() && !poOk.computeIfAbsent(r.poId(), p -> poVisible(visible, p))) {
                continue; // another office's PO (Inc 165)
            }
            var d = done.computeIfAbsent(r.poId(), p -> invoiced(p, -1)).getOrDefault(r.iarLineId(), Done.NONE);
            var q = r.quantity().subtract(d.quantity());
            if (q.signum() > 0 && !r.deliveryDate().isAfter(date)) {
                var s = suppliers.findById(r.supplierId()).orElseThrow();
                rows.add(new UninvoicedRow(r.poNo(), s.code(), s.name(), r.iarNo(), r.drNo(), r.deliveryDate(), ChronoUnit.DAYS.between(r.deliveryDate(), date),
                        r.description(), q, r.amount().subtract(d.amount()), r.fundCode()));
            }
        }
        return new ExceptionReport(unmatched, rows);
    }

    /** Supplier billings not yet paid, aged from the date PCSO received them (TOR 13.12). */
    @Transactional(readOnly = true)
    public List<BillingAgeRow> billingAge(LocalDate asOf) {
        return billingAge(asOf, null);
    }

    /** As above, for the offices under a unit of a reporting dimension (TOR 1.2). */
    @Transactional(readOnly = true)
    public List<BillingAgeRow> billingAge(LocalDate asOf, UUID dimensionUnitId) {
        return billingAge(asOf, dimensionUnitId, null);
    }

    /** With the basis of the grouping (TOR 1.4): the structure as it stood on {@code asOf}, or as it stands now. */
    @Transactional(readOnly = true)
    public List<BillingAgeRow> billingAge(LocalDate asOf, UUID dimensionUnitId, String dimensionAsOf) {
        var visible = access.requireAny(VoucherService.READ);
        var date = asOf == null ? clock.today() : asOf;
        var by = dimensions.filter(dimensionUnitId, dimensionAsOf, date);
        return invoices.search(null).stream()
                .filter(i -> visible.allows(i.getOrgUnitId(), i.getFundCode()))
                .filter(i -> i.getStatus() == SupplierInvoice.Status.DRAFT || i.getStatus() == SupplierInvoice.Status.PENDING_APPROVAL
                        || i.getStatus() == SupplierInvoice.Status.APPROVED || i.getStatus() == SupplierInvoice.Status.VOUCHERED)
                .filter(i -> !i.getReceivedDate().isAfter(date))
                .filter(i -> by.includes(i.getOrgUnitId()))
                .sorted(java.util.Comparator.comparing(SupplierInvoice::getReceivedDate))
                .map(i -> {
                    var s = suppliers.findById(i.getSupplierId()).orElseThrow();
                    return new BillingAgeRow(i.getInvoiceNo(), s.code(), s.name(), i.getPoNo(), i.getInvoiceDate(), i.getReceivedDate(),
                            ChronoUnit.DAYS.between(i.getReceivedDate(), date), i.getStatus().name(),
                            i.getMatchStatus() == null ? null : i.getMatchStatus().name(), i.getStatedTotal());
                }).toList();
    }

    private InvoiceView view(SupplierInvoice i) {
        var s = suppliers.findById(i.getSupplierId()).orElseThrow();
        var actor = ph.gov.pcso.fas.shared.context.RequestContext.current().actorUserId();
        Optional<DisbursementVoucher> dv = i.getDvId() == null ? Optional.empty() : dvs.findById(i.getDvId());
        return new InvoiceView(i.getPublicId(), i.getInvoiceNo(), i.getInvoiceDate(), i.getReceivedDate(), i.getPoId(), i.getPoNo(), s.code(), s.name(),
                i.getFundCode(), i.getStatedTotal(), i.getTotalAmount(), i.getReceiptAmount(), i.getStatus().name(),
                i.getMatchStatus() == null ? null : i.getMatchStatus().name(), actor != null && actor == i.getPreparedBy(), i.getRemarks(),
                i.getDecisionReason(), i.getJournalId(), dv.map(DisbursementVoucher::getPublicId).orElse(null), dv.map(DisbursementVoucher::getDvNo).orElse(null),
                i.getLines().stream().map(l -> new LineView(l.getLineNo(), l.getPoLineId(), l.getDescription(), l.getQuantity(), l.getUnitPrice(), l.getAmount(),
                        l.getPoUnitPrice(), l.getReceiptAmount(), l.getVariance(), l.getDiscount(), l.getPayable(), l.getReceipts().stream()
                                .map(r -> new ReceiptView(r.getIarNo(), r.getDrNo(), r.getQuantity(), r.getAmount())).toList())).toList(),
                exceptions(i));
    }

    private static List<ExceptionView> exceptions(SupplierInvoice i) {
        return i.getExceptions().stream().map(x -> new ExceptionView(x.getLineNo(), x.getCode(), x.getMessage())).toList();
    }

    private static String truncate(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n);
    }

    private static DomainException.Violation v(String f, String c, String m) {
        return new DomainException.Violation(f, c, m);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
