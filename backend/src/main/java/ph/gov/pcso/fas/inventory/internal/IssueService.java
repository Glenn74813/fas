package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.notifications.NotificationApi;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Requisition and Issue Slips (TOR 23.7, 23.9, 23.22(3)). An office requests items from a warehouse; the RIS is
 * numbered ({@value #SERIES}, TOR 23.23) and approved ({@value #WORKFLOW}, levels as PCSO defines, TOR 23.4); the
 * supply officer then issues up to the approved quantities from the fund's stock. Each issue is costed (FIFO or
 * weighted average) and posts Dr {@code INVENTORY/EXPENSE} for the requesting office / Cr {@code INVENTORY/STOCK},
 * per category. When an item falls to its reorder point or critical level the supply officers are alerted (TOR 23.17).
 */
@Service
class IssueService {

    static final String CREATE = "inv:ris:create";
    static final String ISSUE = "inv:issue";
    static final String WORKFLOW = "INV_RIS";
    static final String SERIES = "RIS";

    private final RisRepository riss;
    private final ItemRepository items;
    private final ItemCategoryRepository categories;
    private final WarehouseRepository warehouses;
    private final StockBalanceRepository balances;
    private final StockLedger ledger;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final NumberingApi numbering;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final NotificationApi notifications;
    private final UserDirectory users;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final RisControls controls;
    private final WarehouseScope places;

    private final ph.gov.pcso.fas.systemconfiguration.DataValidation validation;

    IssueService(ph.gov.pcso.fas.systemconfiguration.DataValidation validation, RisRepository riss, ItemRepository items, ItemCategoryRepository categories, WarehouseRepository warehouses, StockBalanceRepository balances,
            StockLedger ledger, PostingApi posting, AccountDetermination rules, NumberingApi numbering, OrgDirectory org,
            WorkflowApi workflow, NotificationApi notifications, UserDirectory users, AccessGuard access, CurrentUser currentUser, BusinessClock clock,
            AuditTrail audit, RisControls controls) {
        this.validation = validation;
        this.controls = controls;
        this.riss = riss;
        this.items = items;
        this.categories = categories;
        this.warehouses = warehouses;
        this.balances = balances;
        this.ledger = ledger;
        this.posting = posting;
        this.rules = rules;
        this.numbering = numbering;
        this.org = org;
        this.workflow = workflow;
        this.notifications = notifications;
        this.users = users;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.places = new WarehouseScope(warehouses, access);
    }

    record LineInput(String itemCode, BigDecimal quantity) {
    }

    record RisInput(UUID orgUnitId, UUID warehouseId, String fundCode, String purpose, List<LineInput> lines) {
    }

    record LineView(int lineNo, String itemCode, String itemName, String unit, BigDecimal requested, BigDecimal onHand, BigDecimal issued, BigDecimal unitCost,
            BigDecimal totalCost) {
    }

    record RisView(UUID id, String risNo, String orgUnitCode, String warehouseCode, String fundCode, String purpose, LocalDate risDate, String status,
            boolean mine, String decisionReason, Instant issuedAt, UUID journalId, List<LineView> lines, Instant approvedAt, String journalNo,
            Instant postedAt) {
    }

    @Transactional
    public RisView create(RisInput in) {
        access.requireAny(CREATE);
        var today = clock.today();
        var unit = in.orgUnitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(in.orgUnitId(), today);
        if (unit.isEmpty()) {
            throw new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "Choose the requesting office");
        }
        var wh = in.warehouseId() == null ? null : warehouses.findByPublicId(in.warehouseId()).orElse(null);
        if (wh == null || !wh.isActive()) {
            throw new Errors.RuleViolation("UNKNOWN_WAREHOUSE", "Choose an active warehouse");
        }
        var fund = in.fundCode() == null ? "" : in.fundCode().trim().toUpperCase(Locale.ROOT);
        if (!org.fundIsActive(fund)) {
            throw new Errors.RuleViolation("UNKNOWN_FUND", "Choose an active fund");
        }
        access.require(CREATE, AccessGuard.Scope.of(unit.get().id(), fund)); // the requesting office (Inc 166)
        if (in.purpose() == null || in.purpose().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "State the purpose of the requisition");
        }
        var input = in.lines() == null ? List.<LineInput>of() : in.lines();
        if (input.isEmpty()) {
            throw new Errors.RuleViolation("REQUIRED", "Request at least one item");
        }
        var problems = new ArrayList<DomainException.Violation>();
        var lines = new ArrayList<RisLine>();
        for (int i = 0; i < input.size(); i++) {
            var l = input.get(i);
            var item = l.itemCode() == null ? null : items.findByItemCode(l.itemCode().trim().toUpperCase(Locale.ROOT)).orElse(null);
            if (item == null || !item.isActive()) {
                problems.add(new DomainException.Violation("lines[" + i + "].itemCode", "UNKNOWN_ITEM", "Line " + (i + 1) + ": an active item from the item master"));
                continue;
            }
            if (l.quantity() == null || l.quantity().signum() <= 0) {
                problems.add(new DomainException.Violation("lines[" + i + "].quantity", "INVALID_QUANTITY", "Line " + (i + 1) + ": a positive quantity"));
                continue;
            }
            lines.add(new RisLine(lines.size() + 1, item.getId(), l.quantity()));
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_RIS", "The requisition has errors", problems);
        }
        var ris = riss.save(new Ris(unit.get().id(), wh.getId(), fund, in.purpose().trim(), today, lines, currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of(MasterDataService.MODULE, "issues", "RIS_DRAFTED").object("Ris", ris.getPublicId()).build());
        return view(ris);
    }

    @Transactional
    public RisView submit(UUID id) {
        return submit(id, null);
    }

    /** @param budgetAcknowledgement the requester's reason to go past a SOFT budget warning (item-level budget control) */
    @Transactional
    public RisView submit(UUID id, String budgetAcknowledgement) {
        access.requireAny(CREATE);
        var ris = own(id);
        // TOR 1.11, 1.12: the user-defined rules for requisitions
        validation.enforce(InvValidationTargets.ISSUE, ris.getRisDate(), InvValidationTargets.issue(ris, org.unit(ris.getOrgUnitId())
                .map(OrgDirectory.UnitRef::code).orElse(null), warehouses.findById(ris.getWarehouseId()).map(Warehouse::getCode).orElse(null), items),
                "requisition and issue slip");
        controls.commit(ris, budgetAcknowledgement);
        var unit = org.unit(ris.getOrgUnitId()).orElseThrow();
        var no = numbering.allocate(SERIES, Map.of("FUND", ris.getFundCode(), "ORG_UNIT", unit.code()), ris.getRisDate(), "RIS", ris.getPublicId().toString());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, ris.getPublicId().toString(), "RIS " + no.number() + " · " + unit.code() + " · "
                + abbreviate(ris.getPurpose()), null, null, ris.getFundCode(), ris.getOrgUnitId(), Set.of()));
        ris.submitted(no.number(), no.id(), clock.now());
        audit.record(AuditEntry.of(MasterDataService.MODULE, "issues", "RIS_SUBMITTED").object("Ris", no.number()).build());
        return view(ris);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var ris = riss.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> ris.decided(Ris.Status.APPROVED, e.actorUserId(), clock.now(), e.reason());
            case REJECTED -> {
                ris.decided(Ris.Status.REJECTED, e.actorUserId(), clock.now(), e.reason());
                numbering.voidNumber(ris.getNumberAllocationId(), "RIS rejected: " + e.reason());
                controls.release(ris, "rejected");
            }
            case RETURNED, CANCELLED -> {
                ris.returned(e.reason());
                controls.release(ris, e.instanceId().toString());
            }
        }
        audit.record(AuditEntry.of(MasterDataService.MODULE, "issues", "RIS_" + e.outcome().name()).object("Ris", ris.getRisNo()).reason(e.reason()).build());
    }

    /** Issues an approved RIS: quantities per item code, each at most the approved quantity and what is in stock. */
    @Transactional
    public RisView issue(UUID id, Map<String, BigDecimal> quantities) {
        access.requireAny(ISSUE);
        var ris = riss.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("RIS"));
        places.requireRecord(ISSUE, ris.getWarehouseId(), ris.getFundCode(), "RIS"); // issued by the warehouse's office (Inc 166)
        if (ris.getRequestedBy() == currentUser.requireId()) {
            throw new Errors.SodViolation("SOD-06", "You requested these items; another person issues them");
        }
        var wh = warehouses.findById(ris.getWarehouseId()).orElseThrow();
        var whUnit = org.unit(wh.getOrgUnitId()).orElseThrow().publicId();
        var office = org.unit(ris.getOrgUnitId()).orElseThrow();
        var d = clock.today();
        var debits = new TreeMap<String, BigDecimal>();
        var credits = new TreeMap<String, BigDecimal>();
        var issuedAny = false;
        var touched = new ArrayList<Item>();
        for (var l : ris.getLines()) {
            var item = items.findById(l.getItemId()).orElseThrow();
            var qty = quantities == null ? l.getQtyRequested() : quantities.getOrDefault(item.getItemCode(), l.getQtyRequested());
            if (qty == null || qty.signum() < 0 || qty.compareTo(l.getQtyRequested()) > 0) {
                throw new Errors.RuleViolation("INVALID_QUANTITY", item.getItemCode() + ": issue between 0 and the " + l.getQtyRequested().stripTrailingZeros()
                        .toPlainString() + " approved");
            }
            if (qty.signum() == 0) {
                continue;
            }
            controls.requireFree(ris, item, qty);
            var out = ledger.issue(item.getId(), wh.getId(), ris.getFundCode(), d, qty, new StockMovement.Refs("RIS", ris.getRisNo(), ris.getOrgUnitId(), null,
                    null, null, null, null, null, null));
            l.issued(qty, out.unitCost(), out.totalCost());
            var cat = categories.findById(item.getCategoryId()).orElseThrow().getCode();
            debits.merge(cat, out.totalCost(), BigDecimal::add);
            credits.merge(cat, out.totalCost(), BigDecimal::add);
            touched.add(item);
            issuedAny = true;
        }
        if (!issuedAny) {
            throw new Errors.RuleViolation("NOTHING_ISSUED", "Issue at least one item");
        }
        var text = "RIS " + ris.getRisNo() + " · " + office.code();
        var lines = new ArrayList<PostingApi.Line>();
        debits.forEach((cat, amount) -> lines.add(new PostingApi.Line(rules.account("INVENTORY", "EXPENSE", ris.getFundCode(), cat, d), ris.getFundCode(),
                office.publicId(), amount, null, text, null, null)));
        credits.forEach((cat, amount) -> lines.add(new PostingApi.Line(rules.account("INVENTORY", "STOCK", ris.getFundCode(), cat, d), ris.getFundCode(),
                whUnit, null, amount, text, null, null)));
        var posted = posting.post(new PostingApi.PostingRequest(MasterDataService.MODULE, "RIS", ris.getRisNo(), "ISSUED", "ris:" + ris.getPublicId(), d, d,
                false, text + " · " + ris.getPurpose(), lines)
                .approvedBy(ris.getRequestedBy(), null, ris.getApprovedBy(), ris.getApprovedAt()));
        var costByAccount = new TreeMap<String, BigDecimal>();
        debits.forEach((cat, amount) -> costByAccount.merge(rules.account("INVENTORY", "EXPENSE", ris.getFundCode(), cat, d), amount, BigDecimal::add));
        controls.actual(ris, costByAccount, d);
        ris.issued(currentUser.requireId(), clock.now(), posted.journalId());
        audit.record(AuditEntry.of(MasterDataService.MODULE, "issues", "RIS_ISSUED").object("Ris", ris.getRisNo()).severity(AuditEntry.Severity.MEDIUM)
                .after(Map.of("value", debits.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).toPlainString())).build());
        touched.forEach(this::alertIfLow);
        return view(ris);
    }

    @Transactional
    public RisView cancel(UUID id, String reason) {
        var ris = riss.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("RIS"));
        if (ris.getStatus() == Ris.Status.APPROVED) {
            access.requireAny(ISSUE);
            places.requireRecord(ISSUE, ris.getWarehouseId(), ris.getFundCode(), "RIS");
        } else if (ris.getRequestedBy() != currentUser.requireId()) {
            throw new Errors.Forbidden("requester of this RIS");
        }
        ris.cancelled(reason == null || reason.isBlank() ? "cancelled" : reason.trim());
        controls.release(ris, "cancelled");
        if (ris.getNumberAllocationId() != null) {
            numbering.voidNumber(ris.getNumberAllocationId(), "RIS cancelled: " + ris.getDecisionReason());
        }
        return view(ris);
    }

    private void alertIfLow(Item item) {
        var qty = balances.findByItemId(item.getId()).stream().map(StockBalance::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
        var level = MasterDataService.stockLevel(item, qty);
        if ("OK".equals(level)) {
            return;
        }
        for (var u : users.holders(MasterDataService.MANAGE, AccessGuard.Scope.ANY)) {
            notifications.notify(new NotificationApi.Notice(u.id(), "INVENTORY", (level.equals("CRITICAL") ? "Critical stock: " : "Reorder: ") + item.getItemCode(),
                    item.getName() + " is down to " + qty.stripTrailingZeros().toPlainString() + " " + item.getUnit() + ".", "/inventory?tab=items"));
        }
    }

    @Transactional(readOnly = true)
    public List<RisControls.BudgetLine> budgetPreview(UUID id) {
        return controls.preview(readable(id));
    }

    @Transactional(readOnly = true)
    public List<RisControls.Availability> availability(UUID warehouseId, String fund) {
        access.requireAny(MasterDataService.READ);
        var wh = warehouses.findByPublicId(warehouseId).orElseThrow(() -> new Errors.NotFound("Warehouse"));
        var f = fund == null ? "" : fund.trim().toUpperCase(Locale.ROOT);
        // stock of another office's warehouse is shown to whoever may requisition from it (Inc 166)
        if (!places.can(MasterDataService.READ, wh.getId(), f) && access.scopeOf(CREATE).isEmpty()) {
            throw access.outOfScope(MasterDataService.READ, "Warehouse");
        }
        return controls.availability(wh.getId(), f);
    }

    @Transactional(readOnly = true)
    public List<RisView> list(String status) {
        var visible = access.requireAny(MasterDataService.READ);
        var s = status == null || status.isBlank() ? null : Ris.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        return riss.search(s).stream().filter(r -> visible(visible, r)).map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public RisView get(UUID id) {
        return view(readable(id));
    }

    /** A RIS is seen by its requesting office and by the office of the warehouse it draws on (Inc 166). */
    private boolean visible(ph.gov.pcso.fas.shared.security.DataScope visible, Ris r) {
        return visible.allows(r.getOrgUnitId(), r.getFundCode()) || places.allows(visible, r.getWarehouseId(), r.getFundCode());
    }

    private Ris readable(UUID id) {
        var visible = access.requireAny(MasterDataService.READ);
        var r = riss.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("RIS"));
        if (!visible(visible, r)) {
            throw access.outOfScope(MasterDataService.READ, "RIS");
        }
        return r;
    }

    private RisView view(Ris r) {
        var posted = r.getJournalId() == null ? null : posting.posted(List.of(r.getJournalId())).get(r.getJournalId());
        var lines = r.getLines().stream().map(l -> {
            var item = items.findById(l.getItemId()).orElseThrow();
            var onHand = balances.findByItemIdAndWarehouseIdAndFundCode(item.getId(), r.getWarehouseId(), r.getFundCode()).map(StockBalance::getQuantity).orElse(BigDecimal.ZERO);
            return new LineView(l.getLineNo(), item.getItemCode(), item.getName(), item.getUnit(), l.getQtyRequested(), onHand, l.getQtyIssued(), l.getUnitCost(),
                    l.getTotalCost());
        }).toList();
        return new RisView(r.getPublicId(), r.getRisNo(), org.unit(r.getOrgUnitId()).orElseThrow().code(), warehouses.findById(r.getWarehouseId()).orElseThrow()
                .getCode(), r.getFundCode(), r.getPurpose(), r.getRisDate(), r.getStatus().name(), r.getRequestedBy() == currentUser.requireId(),
                r.getDecisionReason(), r.getIssuedAt(), r.getJournalId(), lines, r.getApprovedAt(), posted == null ? null : posted.journalNo(),
                posted == null ? null : posted.postedAt());
    }

    private Ris own(UUID id) {
        var r = riss.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("RIS"));
        access.requireRecord(CREATE, r.getOrgUnitId(), r.getFundCode(), "RIS");
        if (r.getRequestedBy() != currentUser.requireId()) {
            throw new Errors.Forbidden("requester of this RIS");
        }
        return r;
    }

    private static String abbreviate(String s) {
        return s.length() <= 60 ? s : s.substring(0, 57) + "...";
    }
}
