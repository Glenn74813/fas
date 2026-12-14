package ph.gov.pcso.fas.procurement.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;

/**
 * Canvass of an approved PR (TOR 24.2.4, 24.2.8, 24.2.9): prospective suppliers' prices per line, the summary of
 * canvass ranked from the lowest price, and the award of each line to a supplier. The system shows who is lowest; a
 * person awards, and awarding to anyone but the lowest needs a stated reason (MP-12.2-02).
 */
@Service
class CanvassService {

    static final String MANAGE = "proc:canvass:manage";

    private final PurchaseRequestRepository prs;
    private final QuotationRepository quotes;
    private final SupplierDirectory suppliers;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    CanvassService(PurchaseRequestRepository prs, QuotationRepository quotes, SupplierDirectory suppliers, AccessGuard access, CurrentUser currentUser,
            BusinessClock clock, AuditTrail audit) {
        this.prs = prs;
        this.quotes = quotes;
        this.suppliers = suppliers;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record QuoteInput(UUID supplierId, BigDecimal unitPrice, Integer deliveryDays, String remarks) {
    }

    record QuoteView(UUID supplierId, String supplierCode, String supplierName, BigDecimal unitPrice, BigDecimal amount, Integer deliveryDays,
            String remarks, int rank, boolean lowest, boolean awarded) {
    }

    record LineSummary(UUID lineId, int lineNo, String description, String unit, BigDecimal quantity, BigDecimal remaining, BigDecimal estimate,
            List<QuoteView> quotes, String awardedSupplierCode, BigDecimal awardedPrice, String awardReason) {
    }

    record Summary(UUID prId, String prNo, String status, List<LineSummary> lines, Map<String, BigDecimal> totalBySupplier) {
    }

    @Transactional
    public Summary quote(UUID prLineId, QuoteInput in) {
        access.requireAny(MANAGE);
        var pr = approvedPrOf(prLineId, MANAGE);
        var line = line(pr, prLineId);
        if (line.remaining().signum() <= 0) {
            throw new Errors.RuleViolation("LINE_CLOSED", "Line " + line.getLineNo() + " has nothing left to order");
        }
        var supplier = in.supplierId() == null ? null : suppliers.find(in.supplierId()).orElse(null);
        if (supplier == null || !supplier.canTransact() || supplier.claimant()) { // TOR 12.5: on hold still quotes; claimants never
            throw new Errors.RuleViolation("SUPPLIER_NOT_ACTIVE", "Choose an active supplier from the supplier master");
        }
        if (in.unitPrice() == null || in.unitPrice().signum() <= 0 || in.unitPrice().stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("INVALID_PRICE", "A positive unit price in centavos is required");
        }
        if (in.deliveryDays() != null && in.deliveryDays() < 0) {
            throw new Errors.RuleViolation("INVALID_DAYS", "Delivery days cannot be negative");
        }
        var q = quotes.findByPrLineIdAndSupplierId(line.getId(), supplier.id()).orElseGet(() -> new Quotation(line.getId(), supplier.id()));
        q.quote(in.unitPrice(), in.deliveryDays(), in.remarks() == null || in.remarks().isBlank() ? null : in.remarks().trim(), currentUser.requireId(),
                clock.now());
        quotes.save(q);
        audit.record(AuditEntry.of(Proc.MODULE, "canvass", "QUOTATION_RECORDED").object("PurchaseRequest", pr.getPrNo())
                .after(Map.of("line", line.getLineNo(), "supplier", supplier.code(), "unitPrice", in.unitPrice().toPlainString())).build());
        return summary(pr);
    }

    @Transactional
    public Summary award(UUID prLineId, UUID supplierId, String reason) {
        access.requireAny(MANAGE);
        var pr = approvedPrOf(prLineId, MANAGE);
        var line = line(pr, prLineId);
        var supplier = suppliers.find(supplierId).filter(SupplierDirectory.SupplierRef::active)
                .orElseThrow(() -> new Errors.RuleViolation("SUPPLIER_NOT_ACTIVE", "Choose an active supplier"));
        var lineQuotes = quotes.findByPrLineIdIn(List.of(line.getId()));
        var q = lineQuotes.stream().filter(x -> x.getSupplierId() == supplier.id()).findFirst()
                .orElseThrow(() -> new Errors.RuleViolation("NO_QUOTATION", "Record " + supplier.code() + "'s quotation for line " + line.getLineNo() + " first"));
        var lowest = lineQuotes.stream().map(Quotation::getUnitPrice).min(Comparator.naturalOrder()).orElseThrow();
        var r = reason == null || reason.isBlank() ? null : reason.trim();
        if (q.getUnitPrice().compareTo(lowest) > 0 && r == null) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "This is not the lowest quotation (" + lowest.toPlainString()
                    + "); state why it is awarded");
        }
        line.awarded(supplier.id(), q.getUnitPrice(), r, currentUser.requireId(), clock.now());
        audit.record(AuditEntry.of(Proc.MODULE, "canvass", "LINE_AWARDED").object("PurchaseRequest", pr.getPrNo()).reason(r)
                .severity(q.getUnitPrice().compareTo(lowest) > 0 ? AuditEntry.Severity.MEDIUM : AuditEntry.Severity.INFO)
                .after(Map.of("line", line.getLineNo(), "supplier", supplier.code(), "unitPrice", q.getUnitPrice().toPlainString(),
                        "lowest", lowest.toPlainString())).build());
        return summary(pr);
    }

    @Transactional(readOnly = true)
    public Summary summary(UUID prId) {
        access.requireAny(Proc.READ);
        var pr = prs.findByPublicId(prId).orElseThrow(() -> new Errors.NotFound("Purchase request"));
        access.requireRecord(Proc.READ, pr.getOrgUnitId(), pr.getFundCode(), "Purchase request");
        return summary(pr);
    }

    private Summary summary(PurchaseRequest pr) {
        var byLine = new HashMap<Long, List<Quotation>>();
        quotes.findByPrLineIdIn(pr.getLines().stream().map(PrLine::getId).toList()).forEach(q -> byLine.computeIfAbsent(q.getPrLineId(),
                k -> new ArrayList<>()).add(q));
        var totals = new java.util.TreeMap<String, BigDecimal>();
        var out = new ArrayList<LineSummary>();
        for (var l : pr.getLines()) {
            var list = byLine.getOrDefault(l.getId(), List.of()).stream().sorted(Comparator.comparing(Quotation::getUnitPrice)
                    .thenComparing(q -> q.getDeliveryDays() == null ? Integer.MAX_VALUE : q.getDeliveryDays())).toList();
            var views = new ArrayList<QuoteView>();
            for (int i = 0; i < list.size(); i++) {
                var q = list.get(i);
                var s = suppliers.findById(q.getSupplierId()).orElseThrow();
                var amount = q.getUnitPrice().multiply(l.getQuantity()).setScale(2, java.math.RoundingMode.HALF_UP);
                views.add(new QuoteView(s.publicId(), s.code(), s.name(), q.getUnitPrice(), amount, q.getDeliveryDays(), q.getRemarks(), i + 1,
                        q.getUnitPrice().compareTo(list.get(0).getUnitPrice()) == 0, Long.valueOf(q.getSupplierId()).equals(l.getAwardedSupplierId())));
                totals.merge(s.code(), amount, BigDecimal::add);
            }
            var awarded = l.getAwardedSupplierId() == null ? null : suppliers.findById(l.getAwardedSupplierId()).map(SupplierDirectory.SupplierRef::code)
                    .orElse(null);
            out.add(new LineSummary(l.getPublicId(), l.getLineNo(), l.getDescription(), l.getUnit(), l.getQuantity(), l.remaining(), l.getUnitCost(), views,
                    awarded, l.getAwardedPrice(), l.getAwardReason()));
        }
        return new Summary(pr.getPublicId(), pr.getPrNo(), pr.getStatus().name(), out, totals);
    }

    record PriceRow(String supplierCode, String supplierName, BigDecimal unitPrice, String unit, String prNo) {
    }

    /** The lowest prices quoted for an item (by item code or exact description) across canvasses, lowest first (TOR 24.2.9). */
    @Transactional(readOnly = true)
    public List<PriceRow> lowest(String item, int top) {
        var visible = access.requireAny(Proc.READ);
        if (item == null || item.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Give an item code or description");
        }
        var rows = new ArrayList<PriceRow>();
        for (var q : quotes.forItem(item.trim())) {
            var pr = prs.findByLineId(q.getPrLineId()).orElseThrow();
            if (!visible.allows(pr.getOrgUnitId(), pr.getFundCode())) {
                continue; // only the canvasses of the user's offices (Inc 166)
            }
            var line = pr.getLines().stream().filter(l -> l.getId() == q.getPrLineId()).findFirst().orElseThrow();
            var s = suppliers.findById(q.getSupplierId()).orElseThrow();
            rows.add(new PriceRow(s.code(), s.name(), q.getUnitPrice(), line.getUnit(), pr.getPrNo()));
        }
        rows.sort(Comparator.comparing(PriceRow::unitPrice));
        return rows.subList(0, Math.min(rows.size(), Math.max(1, top)));
    }

    /** The approved PR of a line, 404 when it is outside the user's scope for {@code permission} (Inc 166). */
    PurchaseRequest approvedPrOf(UUID prLineId, String permission) {
        var pr = prs.findByLinePublicIds(List.of(prLineId)).stream().findFirst().orElseThrow(() -> new Errors.NotFound("PR line"));
        access.requireRecord(permission, pr.getOrgUnitId(), pr.getFundCode(), "PR line");
        pr = prs.lockById(pr.getId()).orElseThrow();
        if (pr.getStatus() != PurchaseRequest.Status.APPROVED) {
            throw new Errors.RuleViolation("PR_NOT_APPROVED", "Only an approved purchase request is canvassed (this one is " + pr.getStatus() + ")");
        }
        return pr;
    }

    static PrLine line(PurchaseRequest pr, UUID lineId) {
        return pr.getLines().stream().filter(l -> l.getPublicId().equals(lineId)).findFirst().orElseThrow();
    }
}
