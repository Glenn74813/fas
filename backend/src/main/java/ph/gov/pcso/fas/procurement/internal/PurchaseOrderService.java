package ph.gov.pcso.fas.procurement.internal;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.budget.BudgetApi;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Purchase orders (TOR 24.2). POs are generated from the awarded lines of approved PRs, one per supplier, and a PO may
 * consolidate lines of several PRs of the same fund (TOR 24.2.1, 24.2.5, 24.2.14, 24.2.15); a PR may need several POs.
 * Submitting reserves the quantities on the PRs and checks the budget; approval ({@value #WORKFLOW}, levels as PCSO
 * defines, TOR 24.2.2) releases the lines' pre-commitment and commits the PO amount (TOR 24.2.10, G §6). An approved,
 * undelivered PO is cancelled only with approval ({@value #CANCEL_WORKFLOW}); its commitment is released and the
 * quantity is not re-ordered from the same PR.
 */
@Service
class PurchaseOrderService {

    static final String CREATE = "proc:po:create";
    static final String WORKFLOW = "PROC_PO";
    static final String CANCEL_WORKFLOW = "PROC_PO_CANCEL";
    static final String SERIES = "PURCHASE_ORDER";
    static final String SOURCE = "PURCHASE_ORDER";

    private final PurchaseOrderRepository pos;
    private final PurchaseRequestRepository prs;
    private final PurchaseRequestService requests;
    private final ProcAttachments attachments;
    private final SupplierDirectory suppliers;
    private final BudgetApi budget;
    private final NumberingApi numbering;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    private final ph.gov.pcso.fas.systemconfiguration.DataValidation validation;

    PurchaseOrderService(ph.gov.pcso.fas.systemconfiguration.DataValidation validation, PurchaseOrderRepository pos, PurchaseRequestRepository prs, PurchaseRequestService requests, ProcAttachments attachments,
            SupplierDirectory suppliers, BudgetApi budget, NumberingApi numbering, OrgDirectory org, WorkflowApi workflow, AccessGuard access,
            CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.validation = validation;
        this.pos = pos;
        this.prs = prs;
        this.requests = requests;
        this.attachments = attachments;
        this.suppliers = suppliers;
        this.budget = budget;
        this.numbering = numbering;
        this.org = org;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record Terms(LocalDate expectedDelivery, String deliveryPlace, String paymentTerms) {
    }

    record LineInput(UUID prLineId, BigDecimal quantity) {
    }

    record PoInput(UUID supplierId, UUID orgUnitId, Terms terms, List<LineInput> lines) {
    }

    record LineView(int lineNo, UUID prLineId, String prNo, int prLineNo, String description, String unit, BigDecimal quantity, BigDecimal unitPrice,
            BigDecimal amount, BigDecimal deliveredQty) {
    }

    record PoView(UUID id, String poNo, String supplierCode, String supplierName, String fundCode, String orgUnitCode, LocalDate poDate,
            LocalDate expectedDelivery, String deliveryPlace, String paymentTerms, String status, BigDecimal totalAmount, boolean mine, boolean late,
            long daysLate, String decisionReason, String cancelReason, List<LineView> lines, List<ProcAttachments.FileView> attachments) {
    }

    record BudgetCheck(int lineNo, String accountCode, BigDecimal amount, BigDecimal released, BigDecimal additional, BigDecimal available,
            String controlMode, boolean exceeds, String problem) {
    }

    /** Draft POs for every awarded, unordered line of the PRs, one per supplier and fund (TOR 24.2.1). */
    @Transactional
    public List<PoView> generate(List<UUID> prIds, Terms terms) {
        access.requireAny(CREATE);
        terms(terms);
        var groups = new LinkedHashMap<String, List<LineInput>>();
        var units = new HashMap<String, Long>();
        for (var id : prIds == null ? List.<UUID>of() : prIds) {
            var pr = prs.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Purchase request"));
            access.requireRecord(CREATE, pr.getOrgUnitId(), pr.getFundCode(), "Purchase request");
            if (pr.getStatus() != PurchaseRequest.Status.APPROVED) {
                throw new Errors.RuleViolation("PR_NOT_APPROVED", "PR " + pr.getPrNo() + " is " + pr.getStatus());
            }
            var inDraft = draftQuantities(pr);
            for (var l : pr.getLines()) {
                var free = l.remaining().subtract(inDraft.getOrDefault(l.getId(), BigDecimal.ZERO));
                if (l.getAwardedSupplierId() != null && free.signum() > 0) {
                    var key = l.getAwardedSupplierId() + "|" + pr.getFundCode();
                    groups.computeIfAbsent(key, k -> new ArrayList<>()).add(new LineInput(l.getPublicId(), free));
                    units.putIfAbsent(key, pr.getOrgUnitId());
                }
            }
        }
        if (groups.isEmpty()) {
            throw new Errors.RuleViolation("NOTHING_TO_ORDER", "No awarded line is left to order on these purchase requests");
        }
        var out = new ArrayList<PoView>();
        groups.forEach((key, lines) -> {
            var supplier = suppliers.findById(Long.parseLong(key.substring(0, key.indexOf('|')))).orElseThrow();
            out.add(draft(new PoInput(supplier.publicId(), org.unit(units.get(key)).orElseThrow().publicId(), terms, lines)));
        });
        return out;
    }

    /** A draft PO from chosen awarded lines, possibly of several PRs (consolidation, TOR 24.2.14). */
    @Transactional
    public PoView create(PoInput in) {
        access.requireAny(CREATE);
        return draft(in);
    }

    private PoView draft(PoInput in) {
        var t = terms(in.terms());
        var supplier = in.supplierId() == null ? null : suppliers.find(in.supplierId()).orElse(null);
        if (supplier == null || !supplier.canTransact() || supplier.claimant()) { // TOR 12.5: on hold still orders; claimants never
            throw new Errors.RuleViolation("SUPPLIER_NOT_ACTIVE", "Choose an active supplier");
        }
        var input = in.lines() == null ? List.<LineInput>of() : in.lines();
        if (input.isEmpty()) {
            throw new Errors.RuleViolation("REQUIRED", "Add at least one awarded PR line");
        }
        var problems = new ArrayList<DomainException.Violation>();
        var lines = new ArrayList<PoLine>();
        String fund = null;
        Long unitId = null;
        var prsById = new HashMap<UUID, PurchaseRequest>();
        prs.findByLinePublicIds(input.stream().map(LineInput::prLineId).toList()).forEach(p -> p.getLines().forEach(l -> prsById.put(l.getPublicId(), p)));
        for (int i = 0; i < input.size(); i++) {
            var li = input.get(i);
            var pr = prsById.get(li.prLineId());
            if (pr == null) {
                problems.add(v("lines[" + i + "]", "UNKNOWN_LINE", "Line " + (i + 1) + ": no such PR line"));
                continue;
            }
            access.requireRecord(CREATE, pr.getOrgUnitId(), pr.getFundCode(), "Purchase request");
            var l = pr.getLines().stream().filter(x -> x.getPublicId().equals(li.prLineId())).findFirst().orElseThrow();
            var at = "Line " + (i + 1) + " (PR " + pr.getPrNo() + " line " + l.getLineNo() + ")";
            if (pr.getStatus() != PurchaseRequest.Status.APPROVED) {
                problems.add(v("lines[" + i + "]", "PR_NOT_APPROVED", at + ": the PR is " + pr.getStatus()));
                continue;
            }
            if (!Long.valueOf(supplier.id()).equals(l.getAwardedSupplierId())) {
                problems.add(v("lines[" + i + "]", "NOT_AWARDED", at + ": not awarded to " + supplier.code()));
                continue;
            }
            if (fund != null && !fund.equals(pr.getFundCode())) {
                problems.add(v("lines[" + i + "]", "FUND_MISMATCH", at + ": a PO is for one fund; this line is " + pr.getFundCode()));
                continue;
            }
            if (li.quantity() == null || li.quantity().signum() <= 0 || li.quantity().compareTo(l.remaining()) > 0) {
                problems.add(v("lines[" + i + "].quantity", "INVALID_QUANTITY", at + ": between 0 and the " + l.remaining().stripTrailingZeros()
                        .toPlainString() + " " + l.getUnit() + " left to order"));
                continue;
            }
            fund = pr.getFundCode();
            unitId = unitId == null ? pr.getOrgUnitId() : unitId;
            lines.add(new PoLine(lines.size() + 1, l.getId(), l.getDescription(), l.getUnit(), li.quantity(), l.getAwardedPrice()));
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_PO", "The purchase order has errors", problems);
        }
        if (in.orgUnitId() != null) {
            unitId = org.unitOn(in.orgUnitId(), clock.today()).map(OrgDirectory.UnitRef::id)
                    .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "Choose the procuring office"));
        }
        access.require(CREATE, AccessGuard.Scope.of(unitId, fund)); // the procuring office (Inc 166)
        var po = pos.save(new PurchaseOrder(supplier.id(), fund, unitId, clock.today(), t.expectedDelivery(), blank(t.deliveryPlace()),
                blank(t.paymentTerms()), lines, currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of(Proc.MODULE, "orders", "PO_DRAFTED").object("PurchaseOrder", po.getPublicId())
                .after(Map.of("supplier", supplier.code(), "lines", lines.size(), "total", po.getTotalAmount().toPlainString())).build());
        return view(po);
    }

    @Transactional
    public PoView editTerms(UUID id, Terms terms) {
        access.requireAny(CREATE);
        var po = ownDraft(id);
        var t = terms(terms);
        po.editTerms(t.expectedDelivery(), blank(t.deliveryPlace()), blank(t.paymentTerms()));
        return view(po);
    }

    @Transactional
    public PoView discard(UUID id, String reason) {
        access.requireAny(CREATE);
        var po = ownDraft(id);
        po.discarded(reason == null || reason.isBlank() ? "discarded draft" : reason.trim());
        return view(po);
    }

    /** What approval would do to the budget: release of each line's pre-commitment and any additional amount needed. */
    @Transactional(readOnly = true)
    public List<BudgetCheck> budgetCheck(UUID id) {
        return checks(readable(id));
    }

    private List<BudgetCheck> checks(PurchaseOrder po) {
        var out = new ArrayList<BudgetCheck>();
        for (var pl : po.getLines()) {
            var pr = prs.findByLineId(pl.getPrLineId()).orElseThrow();
            var l = prLine(pr, pl.getPrLineId());
            var released = l.preCommitmentFor(pl.getQuantity(), false);
            var additional = pl.getAmount().subtract(released).max(BigDecimal.ZERO);
            var unit = org.unit(l.getOrgUnitId()).orElseThrow();
            try {
                var a = budget.availability(po.getFundCode(), unit.publicId(), l.getAccountCode(), po.getPoDate());
                out.add(new BudgetCheck(pl.getLineNo(), l.getAccountCode(), pl.getAmount(), released, additional, a.available(), a.controlMode(),
                        a.available().compareTo(additional) < 0, null));
            } catch (DomainException e) {
                out.add(new BudgetCheck(pl.getLineNo(), l.getAccountCode(), pl.getAmount(), released, additional, null, null, true, e.getMessage()));
            }
        }
        return out;
    }

    @Transactional
    public PoView submit(UUID id, String budgetAcknowledgement) {
        access.requireAny(CREATE);
        var po = ownDraft(id);
        var supplier = suppliers.findById(po.getSupplierId()).orElseThrow();
        if (!supplier.canTransact()) {
            throw new Errors.RuleViolation("SUPPLIER_NOT_ACTIVE", "Supplier " + supplier.code() + " is now " + supplier.status());
        }
        // TOR 1.11, 1.12: the user-defined rules for purchase orders
        validation.enforce(ProcValidationTargets.ORDER, po.getPoDate(), ProcValidationTargets.order(po, supplier, org), "purchase order");
        var problems = new ArrayList<DomainException.Violation>();
        for (var c : checks(po)) {
            if (c.problem() != null) {
                problems.add(v("lines[" + (c.lineNo() - 1) + "]", "BUDGET", "Line " + c.lineNo() + ": " + c.problem()));
            } else if (c.exceeds() && "SOFT".equals(c.controlMode()) && blank(budgetAcknowledgement) == null) {
                problems.add(v("lines[" + (c.lineNo() - 1) + "]", "BUDGET_WARNING", "Line " + c.lineNo() + " needs " + c.additional().toPlainString()
                        + " more than the PR estimate and the budget has " + c.available().toPlainString() + "; confirm with a reason to proceed"));
            }
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("BUDGET_CHECK", "The budget check did not pass", problems);
        }
        for (var pl : po.getLines()) {
            var pr = lockedPrOf(pl.getPrLineId());
            if (pr.getStatus() != PurchaseRequest.Status.APPROVED) {
                throw new Errors.RuleViolation("PR_NOT_APPROVED", "PR " + pr.getPrNo() + " is now " + pr.getStatus());
            }
            prLine(pr, pl.getPrLineId()).ordered(pl.getQuantity()); // reserves the quantity; refuses over-ordering
        }
        var unit = org.unit(po.getOrgUnitId()).orElseThrow();
        var number = po.getPoNo();
        var allocation = po.getNumberAllocationId();
        if (number == null) {
            var a = numbering.allocate(SERIES, Map.of("FUND", po.getFundCode(), "ORG_UNIT", unit.code()), po.getPoDate(), SOURCE, po.getPublicId().toString());
            number = a.number();
            allocation = a.id();
        }
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, po.getPublicId().toString(), "PO " + number + " · " + supplier.name(), po.getTotalAmount(),
                "PHP", po.getFundCode(), po.getOrgUnitId(), Set.of()));
        po.submitted(number, allocation, blank(budgetAcknowledgement), clock.now());
        audit.record(AuditEntry.of(Proc.MODULE, "orders", "PO_SUBMITTED").object("PurchaseOrder", number)
                .after(Map.of("supplier", supplier.code(), "total", po.getTotalAmount().toPlainString())).build());
        return view(po);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var po = pos.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                for (var pl : po.getLines()) {
                    var pr = lockedPrOf(pl.getPrLineId());
                    var l = prLine(pr, pl.getPrLineId());
                    var closes = l.remaining().signum() == 0 && pos.forPrLines(List.of(l.getId())).stream()
                            .noneMatch(o -> o.getStatus() == PurchaseOrder.Status.PENDING && !o.getId().equals(po.getId()));
                    requests.release(pr, l, l.preCommitmentFor(pl.getQuantity(), closes), "ORDERED", "po:" + po.getPublicId() + ":release:" + pl.getLineNo());
                    var unit = org.unit(l.getOrgUnitId()).orElseThrow();
                    var r = budget.move(new BudgetApi.Movement(Proc.MODULE, SOURCE, po.getPublicId().toString(), "APPROVED",
                            "po:" + po.getPublicId() + ":line:" + pl.getLineNo(), po.getPoDate(), po.getFundCode(), unit.publicId(), l.getAccountCode(), null,
                            BudgetApi.Stage.COMMITMENT, pl.getAmount(), po.getBudgetAcknowledgement(), l.getBudgetLineId()));
                    pl.committed(r.after().budgetLineId());
                    pr.refreshCompletion(otherPoPending(pr, po));
                }
                po.decided(PurchaseOrder.Status.APPROVED, e.actorUserId(), clock.now(), e.reason());
            }
            case REJECTED -> {
                unreserve(po);
                po.decided(PurchaseOrder.Status.REJECTED, e.actorUserId(), clock.now(), e.reason());
                numbering.voidNumber(po.getNumberAllocationId(), "PO rejected: " + e.reason());
            }
            case RETURNED, CANCELLED -> {
                unreserve(po);
                po.returned(e.reason());
            }
        }
        audit.record(AuditEntry.of(Proc.MODULE, "orders", "PO_" + e.outcome().name()).object("PurchaseOrder", po.getPoNo()).reason(e.reason()).build());
    }

    private void unreserve(PurchaseOrder po) {
        for (var pl : po.getLines()) {
            prLine(lockedPrOf(pl.getPrLineId()), pl.getPrLineId()).unordered(pl.getQuantity());
        }
    }

    @Transactional
    public PoView requestCancel(UUID id, String reason) {
        access.requireAny(CREATE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State why the purchase order is cancelled");
        }
        var po = pos.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Purchase order"));
        access.requireRecord(CREATE, po.getOrgUnitId(), po.getFundCode(), "Purchase order");
        po.cancelRequested(reason.trim());
        workflow.start(new WorkflowApi.StartRequest(CANCEL_WORKFLOW, po.getPublicId().toString(), "Cancel PO " + po.getPoNo(), po.getTotalAmount(), "PHP",
                po.getFundCode(), po.getOrgUnitId(), Set.of()));
        audit.record(AuditEntry.of(Proc.MODULE, "orders", "PO_CANCEL_REQUESTED").object("PurchaseOrder", po.getPoNo()).severity(AuditEntry.Severity.MEDIUM)
                .reason(reason).build());
        return view(po);
    }

    @Transactional
    void completeCancel(WorkflowEvents.InstanceCompleted e) {
        var po = pos.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        var approved = e.outcome() == WorkflowEvents.Outcome.APPROVED;
        if (approved) {
            if (po.getLines().stream().anyMatch(l -> l.getDeliveredQty().signum() > 0)) {
                throw new Errors.RuleViolation("PO_DELIVERED", "Goods were delivered on PO " + po.getPoNo() + " meanwhile");
            }
            for (var pl : po.getLines()) {
                var pr = lockedPrOf(pl.getPrLineId());
                var l = prLine(pr, pl.getPrLineId());
                var unit = org.unit(l.getOrgUnitId()).orElseThrow();
                budget.move(new BudgetApi.Movement(Proc.MODULE, SOURCE, po.getPublicId().toString(), "CANCELLED", "po:" + po.getPublicId() + ":cancel:"
                        + pl.getLineNo(), clock.today(), po.getFundCode(), unit.publicId(), l.getAccountCode(), BudgetApi.Stage.COMMITMENT, null,
                        pl.getAmount(), null, pl.getBudgetLineId()));
                l.unordered(pl.getQuantity());
                l.cancelled(pl.getQuantity());
                pr.refreshCompletion(otherPoPending(pr, po));
            }
            numbering.voidNumber(po.getNumberAllocationId(), "PO cancelled: " + po.getCancelReason());
        }
        po.cancelDecided(approved);
        audit.record(AuditEntry.of(Proc.MODULE, "orders", approved ? "PO_CANCELLED" : "PO_CANCEL_REFUSED").object("PurchaseOrder", po.getPoNo())
                .severity(AuditEntry.Severity.HIGH).reason(e.reason()).build());
    }

    @Transactional
    public ProcAttachments.FileView attach(UUID id, String fileName, InputStream content) throws IOException {
        access.requireAny(CREATE);
        var po = pos.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Purchase order"));
        access.requireRecord(CREATE, po.getOrgUnitId(), po.getFundCode(), "Purchase order");
        return attachments.attach("PO", po.getId(), po.getPublicId(), fileName, content, currentUser.requireId(), clock.now());
    }

    // --- monitoring (TOR 24.2.6, 24.2.12) ---

    @Transactional(readOnly = true)
    public List<PoView> list(String status) {
        var visible = access.requireAny(Proc.READ);
        var s = status == null || status.isBlank() ? null : PurchaseOrder.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        return pos.search(s).stream().filter(po -> visible.allows(po.getOrgUnitId(), po.getFundCode())).map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public PoView get(UUID id) {
        return view(readable(id));
    }

    /** A PO the user may read: 404 when it is another office's (Inc 166). */
    PurchaseOrder readable(UUID id) {
        access.requireAny(Proc.READ);
        var po = pos.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Purchase order"));
        access.requireRecord(Proc.READ, po.getOrgUnitId(), po.getFundCode(), "Purchase order");
        return po;
    }

    PoView view(PurchaseOrder po) {
        var supplier = suppliers.findById(po.getSupplierId()).orElseThrow();
        var lines = po.getLines().stream().map(pl -> {
            var pr = prs.findByLineId(pl.getPrLineId()).orElseThrow();
            var l = prLine(pr, pl.getPrLineId());
            return new LineView(pl.getLineNo(), l.getPublicId(), pr.getPrNo(), l.getLineNo(), pl.getDescription(), pl.getUnit(), pl.getQuantity(),
                    pl.getUnitPrice(), pl.getAmount(), pl.getDeliveredQty());
        }).toList();
        var today = clock.today();
        var open = po.getStatus() == PurchaseOrder.Status.APPROVED || po.getStatus() == PurchaseOrder.Status.PARTIALLY_SERVED;
        var late = open && po.getExpectedDelivery().isBefore(today);
        return new PoView(po.getPublicId(), po.getPoNo(), supplier.code(), supplier.name(), po.getFundCode(), org.unit(po.getOrgUnitId()).orElseThrow().code(),
                po.getPoDate(), po.getExpectedDelivery(), po.getDeliveryPlace(), po.getPaymentTerms(), po.getStatus().name(), po.getTotalAmount(),
                po.getPreparedBy() == currentUser.requireId(), late, late ? ChronoUnit.DAYS.between(po.getExpectedDelivery(), today) : 0,
                po.getDecisionReason(), po.getCancelReason(), lines, attachments.list("PO", po.getId()));
    }

    private Map<Long, BigDecimal> draftQuantities(PurchaseRequest pr) {
        var out = new HashMap<Long, BigDecimal>();
        for (var po : pos.forPrLines(pr.getLines().stream().map(PrLine::getId).toList())) {
            if (po.getStatus() == PurchaseOrder.Status.DRAFT) {
                po.getLines().forEach(l -> out.merge(l.getPrLineId(), l.getQuantity(), BigDecimal::add));
            }
        }
        return out;
    }

    /** Whether another PO for any of the PR's lines is still awaiting approval. */
    private boolean otherPoPending(PurchaseRequest pr, PurchaseOrder current) {
        return pos.forPrLines(pr.getLines().stream().map(PrLine::getId).toList()).stream()
                .anyMatch(o -> !o.getId().equals(current.getId()) && o.getStatus() == PurchaseOrder.Status.PENDING);
    }

    private PurchaseRequest lockedPrOf(long prLineId) {
        return prs.lockById(prs.findByLineId(prLineId).orElseThrow().getId()).orElseThrow();
    }

    private static PrLine prLine(PurchaseRequest pr, long lineId) {
        return pr.getLines().stream().filter(l -> l.getId() == lineId).findFirst().orElseThrow();
    }

    private PurchaseOrder ownDraft(UUID id) {
        var po = pos.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Purchase order"));
        access.requireRecord(CREATE, po.getOrgUnitId(), po.getFundCode(), "Purchase order");
        if (po.getPreparedBy() != currentUser.requireId()) {
            throw new Errors.Forbidden("preparer of this purchase order");
        }
        po.requireDraft();
        return po;
    }

    private Terms terms(Terms t) {
        if (t == null || t.expectedDelivery() == null || t.expectedDelivery().isBefore(clock.today())) {
            throw new Errors.RuleViolation("INVALID_DELIVERY_DATE", "Give the expected delivery date (today or later)");
        }
        return t;
    }

    private static DomainException.Violation v(String f, String c, String m) {
        return new DomainException.Violation(f, c, m);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
