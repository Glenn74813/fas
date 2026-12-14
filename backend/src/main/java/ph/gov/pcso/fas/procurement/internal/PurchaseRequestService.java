package ph.gov.pcso.fas.procurement.internal;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.budget.BudgetApi;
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
 * Purchase requests (TOR 24.1). A requisitioner drafts a PR whose lines may charge different offices' budgets (bulk
 * procurement, TOR 24.1.7), sees each line's budget, and submits it: the PR is numbered ({@value #SERIES}, TOR 24.1.2)
 * and goes to the approval levels PCSO defines ({@value #WORKFLOW}, TOR 24.1.3). On approval each line's estimate is
 * pre-committed in the budget (G §6), subject to its control mode; it is released as lines are ordered or cancelled.
 */
@Service
class PurchaseRequestService {

    static final String CREATE = "proc:pr:create";
    static final String APPROVE = "proc:pr:approve";
    static final String WORKFLOW = "PROC_PR";
    static final String SERIES = "PURCHASE_REQUEST";
    static final String SOURCE = "PURCHASE_REQUEST";

    private final PurchaseRequestRepository prs;
    private final PurchaseOrderRepository pos;
    private final PrCategories categories;
    private final ProcAttachments attachments;
    private final BudgetApi budget;
    private final ChartApi chart;
    private final NumberingApi numbering;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    /** The standard item codes (TOR 22.3.2); null only where no module offers them. */
    private final ph.gov.pcso.fas.procurement.ItemCatalog catalog;

    private final ph.gov.pcso.fas.systemconfiguration.DataValidation validation;

    PurchaseRequestService(ph.gov.pcso.fas.systemconfiguration.DataValidation validation, PurchaseRequestRepository prs, PurchaseOrderRepository pos, PrCategories categories, ProcAttachments attachments,
            BudgetApi budget, ChartApi chart, NumberingApi numbering, OrgDirectory org, WorkflowApi workflow, AccessGuard access,
            CurrentUser currentUser, BusinessClock clock, AuditTrail audit, java.util.List<ph.gov.pcso.fas.procurement.ItemCatalog> catalog) {
        this.validation = validation;
        this.catalog = catalog.isEmpty() ? null : catalog.get(0);
        this.prs = prs;
        this.pos = pos;
        this.categories = categories;
        this.attachments = attachments;
        this.budget = budget;
        this.chart = chart;
        this.numbering = numbering;
        this.org = org;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    /** Standard item codes for a purchase request line (TOR 22.3.2). */
    @Transactional(readOnly = true)
    public java.util.List<ph.gov.pcso.fas.procurement.ItemCatalog.CatalogItem> items(String text) {
        // shared item master (Inc 166)
        if (access.scopeOf(CREATE).isEmpty()) {
            access.requireAny(Proc.READ);
        }
        return catalog == null ? java.util.List.of() : catalog.search(text, 20);
    }

    record LineInput(UUID orgUnitId, String accountCode, String itemCode, String description, String unit, BigDecimal quantity, BigDecimal unitCost) {
    }

    record PrInput(String fundCode, UUID orgUnitId, String category, String purpose, LocalDate requiredBy, List<LineInput> lines) {
    }

    record BudgetCheck(int lineNo, String orgUnitCode, String accountCode, BigDecimal amount, BigDecimal available, String controlMode,
            boolean exceeds, String problem) {
    }

    record LineView(UUID id, int lineNo, String orgUnitCode, UUID orgUnitId, String accountCode, String itemCode, String description, String unit,
            BigDecimal quantity, BigDecimal unitCost, BigDecimal amount, BigDecimal orderedQty, BigDecimal cancelledQty, BigDecimal remaining,
            BigDecimal preCommitted, Long awardedSupplierId, BigDecimal awardedPrice) {
    }

    record PrView(UUID id, String prNo, String fundCode, String orgUnitCode, UUID orgUnitId, String category, String purpose, LocalDate requiredBy,
            LocalDate prDate, String status, BigDecimal total, boolean mine, String decisionReason, Instant submittedAt, Instant decidedAt,
            List<LineView> lines, List<String> purchaseOrders, List<ProcAttachments.FileView> attachments) {
    }

    @Transactional(readOnly = true)
    public List<PrCategories.Category> categories() {
        access.requireAny(Proc.READ);
        return categories.on(clock.today());
    }

    @Transactional
    public PrView save(UUID id, PrInput in) {
        access.requireAny(CREATE);
        var pr = id == null ? new PurchaseRequest(currentUser.requireId(), clock.today(), clock.now()) : ownDraft(id);
        var today = clock.today();
        var problems = new ArrayList<DomainException.Violation>();
        var fund = in.fundCode() == null ? "" : in.fundCode().trim().toUpperCase(Locale.ROOT);
        if (!org.fundIsActive(fund)) {
            problems.add(v("fundCode", "UNKNOWN_FUND", "Choose an active fund"));
        }
        var unit = in.orgUnitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(in.orgUnitId(), today);
        if (unit.isEmpty()) {
            problems.add(v("orgUnitId", "UNKNOWN_ORG_UNIT", "Choose the requesting office"));
        }
        var cats = categories.on(today);
        var category = in.category() == null || in.category().isBlank() ? null : in.category().trim();
        if (!cats.isEmpty() && cats.stream().noneMatch(c -> c.code().equals(category))) {
            problems.add(v("category", "UNKNOWN_CATEGORY", "Choose one of PCSO's PR categories"));
        }
        if (in.purpose() == null || in.purpose().isBlank()) {
            problems.add(v("purpose", "REQUIRED", "State the purpose of the request"));
        }
        if (in.requiredBy() != null && in.requiredBy().isBefore(today)) {
            problems.add(v("requiredBy", "PAST_DATE", "The date needed cannot be in the past"));
        }
        var input = in.lines() == null ? List.<LineInput>of() : in.lines();
        if (input.isEmpty()) {
            problems.add(v("lines", "REQUIRED", "Add at least one item"));
        }
        var lines = new ArrayList<PrLine>();
        for (int i = 0; i < input.size(); i++) {
            var l = input.get(i);
            var at = "lines[" + i + "]";
            var lineUnit = l.orgUnitId() == null ? unit : org.unitOn(l.orgUnitId(), today);
            if (lineUnit.isEmpty()) {
                problems.add(v(at + ".orgUnitId", "UNKNOWN_ORG_UNIT", "Line " + (i + 1) + ": choose the office whose budget is charged"));
            }
            var acct = l.accountCode() == null ? Optional.<ChartApi.AccountRef>empty() : chart.account(l.accountCode().trim(), today);
            if (acct.isEmpty() || !acct.get().postable() || !acct.get().active() || acct.get().controlAccount()) {
                problems.add(v(at + ".accountCode", "INVALID_ACCOUNT", "Line " + (i + 1) + ": a postable, active, non-control account"));
            }
            if (l.description() == null || l.description().isBlank() || l.unit() == null || l.unit().isBlank()) {
                problems.add(v(at + ".description", "REQUIRED", "Line " + (i + 1) + ": describe the item and its unit of measure"));
            }
            // an item code must be a standard code from the item master, with its unit of measure (TOR 22.3.2)
            String itemCode = blank(l.itemCode()) == null ? null : l.itemCode().trim().toUpperCase(java.util.Locale.ROOT);
            if (itemCode != null && catalog != null) {
                var item = catalog.find(itemCode);
                if (item.isEmpty() || !item.get().active()) {
                    problems.add(v(at + ".itemCode", "UNKNOWN_ITEM", "Line " + (i + 1) + ": " + itemCode
                            + " is not an active item code in the item master; leave it blank for an item that is not catalogued"));
                } else if (l.unit() != null && !l.unit().isBlank() && !item.get().unit().equalsIgnoreCase(l.unit().trim())) {
                    problems.add(v(at + ".unit", "ITEM_UNIT", "Line " + (i + 1) + ": " + itemCode + " is counted in " + item.get().unit()));
                }
            }
            if (l.quantity() == null || l.quantity().signum() <= 0 || l.quantity().stripTrailingZeros().scale() > 4) {
                problems.add(v(at + ".quantity", "INVALID_QUANTITY", "Line " + (i + 1) + ": a positive quantity"));
            }
            if (l.unitCost() == null || l.unitCost().signum() <= 0 || l.unitCost().stripTrailingZeros().scale() > 2) {
                problems.add(v(at + ".unitCost", "INVALID_COST", "Line " + (i + 1) + ": a positive estimated unit cost in centavos"));
            }
            if (problems.isEmpty()) {
                lines.add(new PrLine(i + 1, lineUnit.get().id(), l.accountCode().trim(), itemCode, l.description().trim(), l.unit().trim(),
                        l.quantity(), l.unitCost()));
            }
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_PR", "The purchase request has errors", problems);
        }
        // the requesting office and every office charged must be in the user's scope (Inc 166)
        access.require(CREATE, AccessGuard.Scope.of(unit.get().id(), fund));
        for (var l : lines) {
            access.require(CREATE, AccessGuard.Scope.of(l.getOrgUnitId(), fund));
        }
        pr.edit(fund, unit.get().id(), category, in.purpose().trim(), in.requiredBy(), lines);
        pr = prs.save(pr);
        audit.record(AuditEntry.of(Proc.MODULE, "requests", id == null ? "PR_DRAFTED" : "PR_EDITED").object("PurchaseRequest", pr.getPublicId())
                .after(Map.of("lines", lines.size(), "total", pr.total().toPlainString())).build());
        return view(pr);
    }

    /** The budget each line would draw on, added up per budget line, as the preparer sees it before submitting. */
    @Transactional(readOnly = true)
    public List<BudgetCheck> budgetCheck(UUID id) {
        return checks(readable(id));
    }

    private List<BudgetCheck> checks(PurchaseRequest pr) {
        var out = new ArrayList<BudgetCheck>();
        var cumulative = new HashMap<UUID, BigDecimal>();
        for (var l : pr.getLines()) {
            var unit = org.unit(l.getOrgUnitId()).orElseThrow();
            try {
                var a = budget.availability(pr.getFundCode(), unit.publicId(), l.getAccountCode(), pr.getPrDate());
                var used = cumulative.merge(a.budgetLineId(), l.getAmount(), BigDecimal::add);
                out.add(new BudgetCheck(l.getLineNo(), unit.code(), l.getAccountCode(), l.getAmount(), a.available(), a.controlMode(),
                        a.available().compareTo(used) < 0, null));
            } catch (DomainException e) {
                out.add(new BudgetCheck(l.getLineNo(), unit.code(), l.getAccountCode(), l.getAmount(), null, null, true, e.getMessage()));
            }
        }
        return out;
    }

    @Transactional
    public PrView submit(UUID id, String budgetAcknowledgement) {
        access.requireAny(CREATE);
        var pr = ownDraft(id);
        // TOR 1.11, 1.12: the user-defined rules for purchase requests
        validation.enforce(ProcValidationTargets.REQUEST, pr.getPrDate(), ProcValidationTargets.request(pr, org), "purchase request");
        var problems = new ArrayList<DomainException.Violation>();
        for (var c : checks(pr)) {
            if (c.problem() != null) {
                problems.add(v("lines[" + (c.lineNo() - 1) + "]", "BUDGET", "Line " + c.lineNo() + ": " + c.problem()));
            } else if (c.exceeds() && "SOFT".equals(c.controlMode()) && blank(budgetAcknowledgement) == null) {
                problems.add(v("lines[" + (c.lineNo() - 1) + "]", "BUDGET_WARNING", "Line " + c.lineNo() + " exceeds the available budget ("
                        + c.available().toPlainString() + "); confirm with a reason to proceed"));
            }
            // HARD excess is checked again at approval, where an approved budget override for this PR lets it through.
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("BUDGET_CHECK", "The budget check did not pass", problems);
        }
        var unit = org.unit(pr.getOrgUnitId()).orElseThrow();
        var number = pr.getPrNo();
        var allocation = pr.getNumberAllocationId();
        if (number == null) {
            var a = numbering.allocate(SERIES, Map.of("FUND", pr.getFundCode(), "ORG_UNIT", unit.code()), pr.getPrDate(), SOURCE,
                    pr.getPublicId().toString());
            number = a.number();
            allocation = a.id();
        }
        var instance = workflow.start(new WorkflowApi.StartRequest(WORKFLOW, pr.getPublicId().toString(), "PR " + number + " · " + abbreviate(pr.getPurpose()),
                pr.total(), "PHP", pr.getFundCode(), pr.getOrgUnitId(), Set.of()));
        pr.submitted(number, allocation, blank(budgetAcknowledgement), instance, clock.now());
        audit.record(AuditEntry.of(Proc.MODULE, "requests", "PR_SUBMITTED").object("PurchaseRequest", number)
                .after(Map.of("total", pr.total().toPlainString())).build());
        return view(pr);
    }

    /** Approval pre-commits every line's estimate; a budget refusal rolls the approval back. */
    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var pr = prs.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                for (var l : pr.getLines()) {
                    var unit = org.unit(l.getOrgUnitId()).orElseThrow();
                    var r = budget.move(new BudgetApi.Movement(Proc.MODULE, SOURCE, pr.getPublicId().toString(), "APPROVED",
                            "pr:" + pr.getPublicId() + ":line:" + l.getLineNo(), pr.getPrDate(), pr.getFundCode(), unit.publicId(), l.getAccountCode(),
                            null, BudgetApi.Stage.PRE_COMMITMENT, l.getAmount(), pr.getBudgetAcknowledgement(), null));
                    l.preCommitted(r.after().budgetLineId(), l.getAmount());
                }
                pr.decided(PurchaseRequest.Status.APPROVED, e.actorUserId(), clock.now(), e.reason());
            }
            case REJECTED -> {
                pr.decided(PurchaseRequest.Status.REJECTED, e.actorUserId(), clock.now(), e.reason());
                numbering.voidNumber(pr.getNumberAllocationId(), "PR rejected: " + e.reason());
            }
            case RETURNED, CANCELLED -> pr.returned(e.reason());
        }
        audit.record(AuditEntry.of(Proc.MODULE, "requests", "PR_" + e.outcome().name()).object("PurchaseRequest", pr.getPrNo()).reason(e.reason()).build());
    }

    /**
     * Cancels a draft (by its preparer), or what is still unordered on an approved PR (by an approver): the
     * pre-commitment of the remainder is released. Lines already on purchase orders stay ordered.
     */
    @Transactional
    public PrView cancel(UUID id, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State why the purchase request is cancelled");
        }
        if (access.scopeOf(CREATE).isEmpty() && access.scopeOf(APPROVE).isEmpty()) {
            access.requireAny(CREATE);
        }
        var pr = prs.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Purchase request"));
        if (pr.getStatus() == PurchaseRequest.Status.DRAFT) {
            access.requireRecord(CREATE, pr.getOrgUnitId(), pr.getFundCode(), "Purchase request");
            if (pr.getPreparedBy() != currentUser.requireId()) {
                throw new Errors.Forbidden("preparer of this purchase request");
            }
            pr.cancelled(reason.trim());
            if (pr.getNumberAllocationId() != null) {
                numbering.voidNumber(pr.getNumberAllocationId(), "PR cancelled: " + reason.trim());
            }
        } else if (pr.getStatus() == PurchaseRequest.Status.APPROVED) {
            access.requireRecord(APPROVE, pr.getOrgUnitId(), pr.getFundCode(), "Purchase request");
            if (!pos.forPrLines(pr.getLines().stream().map(PrLine::getId).toList()).stream().filter(p -> p.getStatus() == PurchaseOrder.Status.PENDING
                    || p.getStatus() == PurchaseOrder.Status.DRAFT).toList().isEmpty()) {
                throw new Errors.Conflict("PO_IN_PROGRESS", "A purchase order for this PR is in draft or awaiting approval; decide it first");
            }
            for (var l : pr.getLines()) {
                var left = l.remaining();
                if (left.signum() > 0) {
                    l.cancelled(left);
                    release(pr, l, l.getPreCommitted(), "CANCELLED", "pr:" + pr.getPublicId() + ":cancel:" + l.getLineNo());
                }
            }
            pr.refreshCompletion(false); // no PO is pending: checked above
        } else {
            throw new Errors.Conflict("PR_NOT_CANCELLABLE", "A " + pr.getStatus() + " purchase request cannot be cancelled");
        }
        audit.record(AuditEntry.of(Proc.MODULE, "requests", "PR_CANCELLED").object("PurchaseRequest", pr.getPrNo() == null ? pr.getPublicId() : pr.getPrNo())
                .severity(AuditEntry.Severity.MEDIUM).reason(reason).build());
        return view(pr);
    }

    /** Releases {@code amount} of a line's pre-commitment (PRE_COMMITMENT → available). */
    void release(PurchaseRequest pr, PrLine l, BigDecimal amount, String event, String key) {
        if (amount.signum() <= 0) {
            return;
        }
        var unit = org.unit(l.getOrgUnitId()).orElseThrow();
        budget.move(new BudgetApi.Movement(Proc.MODULE, SOURCE, pr.getPublicId().toString(), event, key, clock.today(), pr.getFundCode(), unit.publicId(),
                l.getAccountCode(), BudgetApi.Stage.PRE_COMMITMENT, null, amount, null, l.getBudgetLineId()));
        l.released(amount);
    }

    @Transactional
    public ProcAttachments.FileView attach(UUID id, String fileName, InputStream content) throws IOException {
        var pr = readable(id);
        if (!access.can(CREATE, AccessGuard.Scope.of(pr.getOrgUnitId(), pr.getFundCode()))
                && !access.can("proc:canvass:manage", AccessGuard.Scope.of(pr.getOrgUnitId(), pr.getFundCode()))) {
            throw new Errors.Forbidden(CREATE);
        }
        return attachments.attach("PR", pr.getId(), pr.getPublicId(), fileName, content, currentUser.requireId(), clock.now());
    }

    // --- reports ---

    @Transactional(readOnly = true)
    public List<PrView> list(String status, LocalDate from, LocalDate to) {
        var visible = access.requireAny(Proc.READ);
        var s = status == null || status.isBlank() ? null : PurchaseRequest.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        var t = to == null ? clock.today() : to;
        var f = from == null ? t.minusDays(90) : from;
        return prs.search(s, f, t).stream().filter(pr -> visible.allows(pr.getOrgUnitId(), pr.getFundCode())).map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public PrView get(UUID id) {
        return view(readable(id));
    }

    /** A PR the user may read: 404 when it is another office's (Inc 166). */
    PurchaseRequest readable(UUID id) {
        access.requireAny(Proc.READ);
        var pr = prs.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Purchase request"));
        access.requireRecord(Proc.READ, pr.getOrgUnitId(), pr.getFundCode(), "Purchase request");
        return pr;
    }

    record RegisterRow(String category, String status, long count, BigDecimal total) {
    }

    /** Processed PRs by PCSO category and status for a period (TOR 24.1.4, 24.1.5). */
    @Transactional(readOnly = true)
    public List<RegisterRow> register(LocalDate from, LocalDate to) {
        var visible = access.requireAny(Proc.READ);
        var t = to == null ? clock.today() : to;
        var f = from == null ? t.withDayOfMonth(1) : from;
        var grouped = new TreeMap<String, Object[]>();
        for (var pr : prs.search(null, f, t)) {
            if (!visible.allows(pr.getOrgUnitId(), pr.getFundCode())) {
                continue;
            }
            var k = (pr.getCategory() == null ? "(none)" : pr.getCategory()) + "|" + pr.getStatus();
            var g = grouped.computeIfAbsent(k, x -> new Object[] {0L, BigDecimal.ZERO});
            g[0] = (Long) g[0] + 1;
            g[1] = ((BigDecimal) g[1]).add(pr.total());
        }
        return grouped.entrySet().stream().map(e -> {
            var p = e.getKey().split("\\|");
            return new RegisterRow(p[0], p[1], (Long) e.getValue()[0], (BigDecimal) e.getValue()[1]);
        }).toList();
    }

    PrView view(PurchaseRequest pr) {
        var units = new LinkedHashMap<Long, OrgDirectory.UnitRef>();
        var lines = pr.getLines().stream().map(l -> {
            var u = units.computeIfAbsent(l.getOrgUnitId(), k -> org.unit(k).orElseThrow());
            return new LineView(l.getPublicId(), l.getLineNo(), u.code(), u.publicId(), l.getAccountCode(), l.getItemCode(), l.getDescription(), l.getUnit(),
                    l.getQuantity(), l.getUnitCost(), l.getAmount(), l.getOrderedQty(), l.getCancelledQty(), l.remaining(), l.getPreCommitted(),
                    l.getAwardedSupplierId(), l.getAwardedPrice());
        }).toList();
        var unit = org.unit(pr.getOrgUnitId()).orElseThrow();
        var orders = pr.getId() == null ? List.<String>of() : pos.forPrLines(pr.getLines().stream().map(PrLine::getId).toList()).stream()
                .map(p -> p.getPoNo() == null ? "draft" : p.getPoNo()).distinct().toList();
        var me = currentUser.requireId();
        return new PrView(pr.getPublicId(), pr.getPrNo(), pr.getFundCode(), unit.code(), unit.publicId(), pr.getCategory(), pr.getPurpose(),
                pr.getRequiredBy(), pr.getPrDate(), pr.getStatus().name(), pr.total(), pr.getPreparedBy() == me, pr.getDecisionReason(),
                pr.getSubmittedAt(), pr.getDecidedAt(), lines, orders, pr.getId() == null ? List.of() : attachments.list("PR", pr.getId()));
    }

    private PurchaseRequest ownDraft(UUID id) {
        var pr = prs.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Purchase request"));
        access.requireRecord(CREATE, pr.getOrgUnitId(), pr.getFundCode(), "Purchase request");
        if (pr.getPreparedBy() != currentUser.requireId()) {
            throw new Errors.Forbidden("preparer of this purchase request");
        }
        pr.requireDraft();
        return pr;
    }

    private static String abbreviate(String s) {
        return s.length() <= 80 ? s : s.substring(0, 77) + "...";
    }

    private static DomainException.Violation v(String f, String c, String m) {
        return new DomainException.Violation(f, c, m);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
