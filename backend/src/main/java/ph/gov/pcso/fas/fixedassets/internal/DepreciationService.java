package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accountsreceivable.EmployeeDirectory;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Monthly depreciation of PPE (MP-10.3-02) and the lapsing schedule (TOR 22.9.2). A run for a month computes, for
 * every PPE in the register that is not disposed, what is due since it was last depreciated ({@link Depreciation});
 * the chief accountant approves it ({@value Fa#DEPRECIATION_WORKFLOW}), and it posts on the month's last day: Dr
 * {@code FA/DEPRECIATION_EXPENSE} / Cr {@code FA/ACCUMULATED_DEPRECIATION} per class, fund and office. A posted run is
 * never recomputed (MP-10.3-09); if an asset changed after the run was prepared, approval is refused.
 */
@Service
class DepreciationService {

    private final DepreciationRunRepository runs;
    private final AssetRepository assets;
    private final AssetClassRepository classes;
    private final AssetHistory history;
    private final FaSettings settings;
    private final EmployeeDirectory employees;
    private final SupplierDirectory suppliers;
    private final OrgDirectory org;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ReportingDimensions dimensions;

    DepreciationService(DepreciationRunRepository runs, AssetRepository assets, AssetClassRepository classes, AssetHistory history, FaSettings settings,
            EmployeeDirectory employees, SupplierDirectory suppliers, OrgDirectory org, PostingApi posting, AccountDetermination rules, WorkflowApi workflow,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, ReportingDimensions dimensions) {
        this.dimensions = dimensions;
        this.runs = runs;
        this.assets = assets;
        this.classes = classes;
        this.history = history;
        this.settings = settings;
        this.employees = employees;
        this.suppliers = suppliers;
        this.org = org;
        this.posting = posting;
        this.rules = rules;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record LineView(String propertyNo, String description, String classCode, String orgUnitCode, int months, BigDecimal amount, BigDecimal accumulatedAfter) {
    }

    record RunView(UUID id, String period, LocalDate periodEnd, String status, BigDecimal totalAmount, boolean mine, String decisionReason, UUID journalId,
            List<LineView> lines) {
    }

    @Transactional
    public RunView prepare(String month) {
        access.require(Fa.DEPRECIATION_PREPARE); // runs are entity-wide: head office only (Inc 166)
        YearMonth ym;
        try {
            ym = YearMonth.parse(month);
        } catch (Exception e) {
            throw new Errors.RuleViolation("INVALID_MONTH", "Give the month as YYYY-MM");
        }
        if (ym.isAfter(YearMonth.from(clock.today()))) {
            throw new Errors.RuleViolation("FUTURE_MONTH", "A month that has not started cannot be depreciated");
        }
        if (runs.anyOpen()) {
            throw new Errors.Conflict("RUN_OPEN", "Another depreciation run is being prepared or approved; finish it first");
        }
        var end = ym.atEndOfMonth();
        if (runs.existsByPeriodEndAndStatus(end, DepreciationRun.Status.POSTED)) {
            throw new Errors.Conflict("ALREADY_DEPRECIATED", ym + " has been depreciated");
        }
        var policy = settings.policy(end);
        var lines = new ArrayList<DepreciationLine>();
        for (var a : assets.register()) {
            var charge = due(a, ym);
            if (charge.months() > 0 && charge.amount().signum() > 0) {
                lines.add(new DepreciationLine(a.getId(), charge.months(), charge.amount(), a.getAccumulatedDepreciation().add(charge.amount())));
            }
        }
        if (lines.isEmpty()) {
            throw new Errors.RuleViolation("NOTHING_DUE", "No PPE has depreciation due up to " + end);
        }
        var run = runs.save(new DepreciationRun(end, policy.versionId(), lines, currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of(Fa.MODULE, "depreciation", "RUN_PREPARED").object("DepreciationRun", ym.toString())
                .after(Map.of("assets", lines.size(), "total", run.getTotalAmount().toPlainString())).build());
        return view(run);
    }

    /** Property numbers of the assets with depreciation still due up to {@code end} (closing checklist, TOR 5.2). */
    List<String> notDepreciatedThrough(LocalDate end) {
        var out = new ArrayList<String>();
        for (var a : assets.register()) {
            var charge = due(a, YearMonth.from(end));
            if (charge.months() > 0 && charge.amount().signum() > 0) {
                out.add(a.getPropertyNo() == null ? "asset #" + a.getId() : a.getPropertyNo());
            }
        }
        return out;
    }

    private Depreciation.Charge due(Asset a, YearMonth upTo) {
        // an asset held for sale is not depreciated from its classification (PFRS 5 ¶25)
        if (a.getStatus() == Asset.Status.DISPOSED || a.isExpensed() || a.isHeldForSale() || a.getUsefulLifeMonths() == null || a.getDepreciationStart() == null) {
            return Depreciation.Charge.NONE;
        }
        return Depreciation.through(a.getAcquisitionCost(), a.getResidualValue(), a.getUsefulLifeMonths(), YearMonth.from(a.getDepreciationStart()),
                a.getDepreciatedThrough() == null ? null : YearMonth.from(a.getDepreciatedThrough()), a.getAccumulatedDepreciation(), a.getAccumulatedImpairment(),
                a.remeasured(), upTo);
    }

    @Transactional
    public RunView submit(UUID id) {
        var run = own(id);
        workflow.start(new WorkflowApi.StartRequest(Fa.DEPRECIATION_WORKFLOW, run.getPublicId().toString(), "Depreciation " + YearMonth.from(run.getPeriodEnd())
                + " · " + run.getLines().size() + " asset(s)", run.getTotalAmount(), "PHP", null, null, Set.of()));
        run.submitted();
        return view(run);
    }

    @Transactional
    public RunView cancel(UUID id) {
        var run = own(id);
        run.cancelled();
        return view(run);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var run = runs.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> run.decided(DepreciationRun.Status.POSTED, e.actorUserId(), Instant.from(clock.now()), e.reason(), post(run, e));
            case REJECTED -> run.decided(DepreciationRun.Status.REJECTED, e.actorUserId(), Instant.from(clock.now()), e.reason(), null);
            case RETURNED, CANCELLED -> run.returned(e.reason());
        }
        audit.record(AuditEntry.of(Fa.MODULE, "depreciation", "RUN_" + e.outcome().name()).object("DepreciationRun", run.getPeriodEnd().toString())
                .reason(e.reason()).build());
    }

    private UUID post(DepreciationRun run, WorkflowEvents.InstanceCompleted e) {
        var end = run.getPeriodEnd();
        var on = end.isAfter(clock.today()) ? clock.today() : end; // a month still running posts on the approval date
        var list = assets.lockByIds(run.getLines().stream().map(DepreciationLine::getAssetId).toList());
        var byId = new java.util.HashMap<Long, Asset>();
        list.forEach(a -> byId.put(a.getId(), a));
        var amounts = new TreeMap<String, BigDecimal>();   // fund|office|class
        for (var l : run.getLines()) {
            var a = byId.get(l.getAssetId());
            if (a.getAccumulatedDepreciation().add(l.getAmount()).compareTo(l.getAccumulatedAfter()) != 0 || a.getStatus() == Asset.Status.DISPOSED) {
                throw new Errors.RuleViolation("RUN_STALE", a.getPropertyNo() + " changed after this run was prepared; reject it and prepare the month again");
            }
            a.depreciated(l.getAmount(), end);
            history.record(a, on, "DEPRECIATED", "DEPRECIATION", YearMonth.from(end).toString(), l.getAmount(), l.getMonths() + " month(s)", currentUser.requireId());
            amounts.merge(a.getFundCode() + "|" + a.getOrgUnitId() + "|" + classes.findById(a.getClassId()).orElseThrow().getCode(), l.getAmount(),
                    BigDecimal::add);
        }
        var text = "Depreciation " + YearMonth.from(end);
        var lines = new ArrayList<PostingApi.Line>();
        amounts.forEach((key, amount) -> {
            var k = key.split("\\|");
            var unit = org.unit(Long.parseLong(k[1])).orElseThrow().publicId();
            lines.add(new PostingApi.Line(rules.account(Fa.EVENT, "DEPRECIATION_EXPENSE", k[0], k[2], end), k[0], unit, amount, null, text + " · " + k[2], null, null));
            lines.add(new PostingApi.Line(rules.account(Fa.EVENT, "ACCUMULATED_DEPRECIATION", k[0], k[2], end), k[0], unit, null, amount, text + " · " + k[2], null,
                    null));
        });
        return posting.post(new PostingApi.PostingRequest(Fa.MODULE, "DEPRECIATION", YearMonth.from(end).toString(), "POSTED", "dep:" + run.getPublicId(), on, on,
                false, text, lines)
                .approvedBy(run.getPreparedBy(), null, e.actorUserId(), clock.now())).journalId();
    }

    @Transactional(readOnly = true)
    public List<RunView> list() {
        access.require(Fa.READ); // entity-wide runs: head office only (Inc 166)
        return runs.findAllByOrderByPeriodEndDesc().stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public RunView get(UUID id) {
        access.require(Fa.READ); // entity-wide runs: head office only (Inc 166)
        return view(runs.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Depreciation run")));
    }

    private RunView view(DepreciationRun r) {
        var lines = r.getLines().stream().map(l -> {
            var a = assets.findById(l.getAssetId()).orElseThrow();
            return new LineView(a.getPropertyNo(), a.getDescription(), classes.findById(a.getClassId()).orElseThrow().getCode(),
                    org.unit(a.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null), l.getMonths(), l.getAmount(), l.getAccumulatedAfter());
        }).toList();
        return new RunView(r.getPublicId(), YearMonth.from(r.getPeriodEnd()).toString(), r.getPeriodEnd(), r.getStatus().name(), r.getTotalAmount(),
                r.getPreparedBy() == currentUser.requireId(), r.getDecisionReason(), r.getJournalId(), lines);
    }

    private DepreciationRun own(UUID id) {
        access.require(Fa.DEPRECIATION_PREPARE);
        var r = runs.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Depreciation run"));
        if (r.getPreparedBy() != currentUser.requireId()) {
            throw new Errors.Forbidden("preparer of this run");
        }
        return r;
    }

    // --- lapsing schedule (TOR 22.9.2) ---

    record LapsingRow(String propertyNo, String description, String classCode, String orgUnitCode, String location, String custodian, String supplier,
            LocalDate acquisitionDate, BigDecimal cost, BigDecimal residualValue, Integer usefulLifeMonths, BigDecimal monthly, BigDecimal accumulated,
            BigDecimal accumulatedImpairment, LocalDate depreciatedThrough, BigDecimal bookValue, Integer remainingMonths, String status) {
    }

    record Lapsing(List<LapsingRow> rows, BigDecimal cost, BigDecimal accumulated, BigDecimal bookValue, String coverage) {
    }

    /** PPE with cost, depreciation to date and book value; each filter is optional. */
    @Transactional(readOnly = true)
    public Lapsing lapsing(String classCode, String orgUnitCode, UUID custodianId, UUID supplierId, String location) {
        return lapsing(classCode, orgUnitCode, custodianId, supplierId, location, ReportingDimensions.By.ALL, null);
    }

    /** As above for the PPE of the offices under a unit of a reporting dimension (TOR 1.2) as the structure stood on {@code asOf}. */
    @Transactional(readOnly = true)
    public Lapsing lapsing(String classCode, String orgUnitCode, UUID custodianId, UUID supplierId, String location, ReportingDimensions.By dimension,
            LocalDate asOf) {
        var visible = access.requireAny(Fa.READ);
        var by = dimensions.filter(dimension, asOf == null ? clock.today() : asOf);
        var custodian = custodianId == null ? null : employees.find(custodianId).map(EmployeeDirectory.EmployeeRef::id).orElse(-1L);
        var supplier = supplierId == null ? null : suppliers.find(supplierId).map(SupplierDirectory.SupplierRef::id).orElse(-1L);
        var rows = new ArrayList<LapsingRow>();
        for (var a : assets.register()) {
            if (!by.includes(a.getOrgUnitId()) || !visible.allows(a.getOrgUnitId(), a.getFundCode())) {
                continue;
            }
            var cls = classes.findById(a.getClassId()).orElseThrow();
            var office = org.unit(a.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null);
            if (!cls.ppe() || a.getStatus() == Asset.Status.DISPOSED || a.isHeldForSale() || (classCode != null && !classCode.equalsIgnoreCase(cls.getCode()))
                    || (orgUnitCode != null && !orgUnitCode.equalsIgnoreCase(office)) || (custodian != null && !custodian.equals(a.getCustodianId()))
                    || (supplier != null && !supplier.equals(a.getSupplierId()))
                    || (location != null && (a.getLocation() == null || !a.getLocation().toLowerCase().contains(location.toLowerCase())))) {
                continue;
            }
            Integer remaining = null;
            if (a.getUsefulLifeMonths() != null && a.getDepreciationStart() != null) {
                var used = a.getDepreciatedThrough() == null ? 0
                        : (int) ChronoUnit.MONTHS.between(YearMonth.from(a.getDepreciationStart()), YearMonth.from(a.getDepreciatedThrough())) + 1;
                remaining = Math.max(0, a.getUsefulLifeMonths() - used);
            }
            rows.add(new LapsingRow(a.getPropertyNo(), a.getDescription(), cls.getCode(), office, a.getLocation(),
                    a.getCustodianId() == null ? null : employees.findById(a.getCustodianId()).map(EmployeeDirectory.EmployeeRef::name).orElse(null),
                    a.getSupplierId() == null ? null : suppliers.findById(a.getSupplierId()).map(SupplierDirectory.SupplierRef::name).orElse(null),
                    a.getAcquisitionDate(), a.getAcquisitionCost(), a.getResidualValue(), a.getUsefulLifeMonths(),
                    a.getUsefulLifeMonths() == null ? null : Depreciation.monthlyNow(a.getAcquisitionCost(), a.getResidualValue(), a.getUsefulLifeMonths(),
                            a.getAccumulatedDepreciation(), a.getAccumulatedImpairment(), a.remeasured(), remaining == null ? 0 : remaining),
                    a.getAccumulatedDepreciation(), a.getAccumulatedImpairment(), a.getDepreciatedThrough(), a.bookValue(), remaining, a.getStatus().name()));
        }
        return new Lapsing(rows, rows.stream().map(LapsingRow::cost).reduce(BigDecimal.ZERO, BigDecimal::add),
                rows.stream().map(LapsingRow::accumulated).reduce(BigDecimal.ZERO, BigDecimal::add),
                rows.stream().map(LapsingRow::bookValue).reduce(BigDecimal.ZERO, BigDecimal::add), by.label());
    }
}
