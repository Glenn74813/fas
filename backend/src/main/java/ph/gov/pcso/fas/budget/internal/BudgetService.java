package ph.gov.pcso.fas.budget.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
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
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Budget lines, amendments (supplemental, reduction, realignment; TOR 21.3) and utilization reporting (TOR 21.2).
 * The original budget is loaded through the {@code BUDGET_LINES} upload; every later change is an approved
 * amendment. Nothing is edited in place.
 */
@Service
class BudgetService {

    static final String READ = "bud:budget:read";
    static final String MANAGE = "bud:budget:manage";
    static final String AMENDMENT_WORKFLOW = "BUDGET_AMENDMENT";

    private final BudgetLineRepository lines;
    private final BudgetAmendmentRepository amendments;
    private final BudgetOverrideRepository overrides;
    private final BudgetControl control;
    private final ChartApi chart;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final JdbcClient jdbc;

    private final ph.gov.pcso.fas.organization.ReportingDimensions dimensions;
    private final DataValidation validation;

    BudgetService(BudgetLineRepository lines, BudgetAmendmentRepository amendments, BudgetOverrideRepository overrides,
            BudgetControl control, ChartApi chart, OrgDirectory org, WorkflowApi workflow, AccessGuard access,
            CurrentUser currentUser, UserDirectory users, BusinessClock clock, AuditTrail audit, JdbcClient jdbc, ph.gov.pcso.fas.organization.ReportingDimensions dimensions,
            DataValidation validation) {
        this.dimensions = dimensions;
        this.validation = validation;
        this.lines = lines;
        this.amendments = amendments;
        this.overrides = overrides;
        this.control = control;
        this.chart = chart;
        this.org = org;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    record AmendmentLineInput(String fundCode, UUID orgUnitId, String accountCode, BigDecimal delta) {
    }

    record AmendmentInput(int yearNo, String kind, String reference, String reason, List<AmendmentLineInput> lines) {
    }

    record AmendmentLineView(String fundCode, String orgUnitCode, String accountCode, BigDecimal delta) {
    }

    record AmendmentView(UUID id, int yearNo, String kind, String status, String reference, String reason,
            Instant requestedAt, List<AmendmentLineView> lines) {
    }

    record LedgerEntryView(String entryType, String fromStage, String toStage, BigDecimal amount, String sourceType,
            String sourceRef, String event, LocalDate entryDate, boolean exceeded, String acknowledgement, Instant createdAt) {
    }

    record OverrideView(UUID id, String sourceType, String sourceRef, String fundCode, String orgUnitCode,
            String accountCode, BigDecimal amount, BigDecimal availableAtRequest, String reason, String status,
            String requestedBy, String decidedBy, String decisionReason, Instant requestedAt) {
    }

    // --- queries ---

    /**
     * Budget utilization of a fiscal year by budget line (TOR 21): budget, pre-commitments, commitments, obligations,
     * disbursements and the balance available, as of today within the year; optionally one fund or organization unit.
     */
    @Transactional(readOnly = true)
    public List<BudgetApi.Availability> utilization(int yearNo, String fundCode, UUID orgUnitId) {
        return utilization(yearNo, fundCode, orgUnitId, null);
    }

    /** As above, for the offices under a unit of a reporting dimension (TOR 1.2). */
    @Transactional(readOnly = true)
    public List<BudgetApi.Availability> utilization(int yearNo, String fundCode, UUID orgUnitId, UUID dimensionUnitId) {
        return utilization(yearNo, fundCode, orgUnitId, dimensionUnitId, null);
    }

    /** With the basis of the grouping (TOR 1.4): the structure as it stood at the end of the year, or as it stands now. */
    @Transactional(readOnly = true)
    public List<BudgetApi.Availability> utilization(int yearNo, String fundCode, UUID orgUnitId, UUID dimensionUnitId, String dimensionAsOf) {
        var visible = access.requireAny(READ);
        var year = chart.fiscalYear(yearNo).orElseThrow(() -> new Errors.NotFound("Fiscal year " + yearNo));
        var by = dimensions.filter(dimensionUnitId, dimensionAsOf, year.endDate());
        Long unit = orgUnitId == null ? null : org.unitOn(orgUnitId, year.endDate()).map(OrgDirectory.UnitRef::id)
                .orElseThrow(() -> new Errors.NotFound("Org unit"));
        var asOf = clock.today().isAfter(year.endDate()) ? year.endDate() : clock.today().isBefore(year.startDate())
                ? year.startDate() : clock.today();
        return lines.findByYearNoOrderByFundCodeAscOrgUnitIdAscAccountIdAsc(yearNo).stream()
                .filter(l -> fundCode == null || fundCode.isBlank() || l.getFundCode().equalsIgnoreCase(fundCode.trim()))
                .filter(l -> unit == null || l.getOrgUnitId() == unit)
                .filter(l -> by.includes(l.getOrgUnitId()))
                .filter(l -> visible.allows(l.getOrgUnitId(), l.getFundCode()))
                .map(l -> control.view(l, asOf)).toList();
    }

    @Transactional(readOnly = true)
    public List<LedgerEntryView> ledger(UUID lineId) {
        access.requireAny(READ);
        var line = lines.findByPublicId(lineId).orElseThrow(() -> new Errors.NotFound("Budget line"));
        access.requireRecord(READ, line.getOrgUnitId(), line.getFundCode(), "Budget line");
        return jdbc.sql("""
                SELECT entry_type, from_stage, to_stage, amount, source_type, source_ref, event, entry_date, exceeded,
                       acknowledgement, created_at
                FROM bud.budget_ledger_entry WHERE budget_line_id = :id ORDER BY id
                """).param("id", line.getId()).query((rs, n) -> new LedgerEntryView(rs.getString(1), rs.getString(2),
                        rs.getString(3), rs.getBigDecimal(4), rs.getString(5), rs.getString(6), rs.getString(7),
                        rs.getObject(8, LocalDate.class), rs.getBoolean(9), rs.getString(10), rs.getTimestamp(11).toInstant()))
                .list();
    }

    @Transactional(readOnly = true)
    public List<AmendmentView> amendments(int yearNo) {
        var visible = access.requireAny(READ);
        // a branch user sees the amendments touching their offices (head office: all)
        return amendments.findByYearNoOrderByRequestedAtDesc(yearNo).stream()
                .filter(a -> visible.everything() || a.getLines().stream().anyMatch(l -> visible.allows(l.getOrgUnitId(), l.getFundCode())))
                .map(this::view).toList();
    }

    /** Budget override report (G §6): every request with its decision, requester and approver. */
    @Transactional(readOnly = true)
    public List<OverrideView> overrides() {
        var visible = access.requireAny(READ);
        return overrides.findAllByOrderByRequestedAtDesc().stream()
                .filter(o -> visible.everything() || lines.findById(o.getBudgetLineId())
                        .map(l -> visible.allows(l.getOrgUnitId(), l.getFundCode())).orElse(false))
                .map(o -> {
            var line = lines.findById(o.getBudgetLineId()).orElseThrow();
            return new OverrideView(o.getPublicId(), o.getSourceType(), o.getSourceRef(), line.getFundCode(),
                    org.unit(line.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null),
                    chart.codeOf(line.getAccountId()).orElse(null), o.getAmount(), o.getAvailableAtRequest(), o.getReason(),
                    o.getStatus().name(), name(o.getRequestedBy()), o.getDecidedBy() == null ? null : name(o.getDecidedBy()),
                    o.getDecisionReason(), o.getRequestedAt());
        }).toList();
    }

    // --- original budget (from the approved upload) ---

    record Key(int yearNo, String fundCode, long orgUnitId, long accountId) {
    }

    /** Resolves an upload row or amendment line to internal IDs, or explains why it can't. */
    Key key(int yearNo, String fundCode, UUID orgUnitId, String orgUnitCode, String accountCode, List<String> errors) {
        var year = chart.fiscalYear(yearNo);
        if (year.isEmpty()) {
            errors.add("Fiscal year " + yearNo + " has not been created");
            return null;
        }
        var start = year.get().startDate();
        var fund = fundCode == null ? "" : fundCode.trim().toUpperCase();
        if (!org.fundIsActive(fund)) {
            errors.add("Unknown or inactive fund " + fundCode);
        }
        var unit = orgUnitId != null ? org.unitOn(orgUnitId, year.get().endDate())
                : org.unitByCodeOn(orgUnitCode == null ? "" : orgUnitCode, year.get().endDate());
        if (unit.isEmpty()) {
            errors.add("Org unit " + (orgUnitCode != null ? orgUnitCode : "") + " does not exist in FY " + yearNo);
        }
        var account = chart.account(accountCode == null ? "" : accountCode, year.get().endDate())
                .or(() -> chart.account(accountCode == null ? "" : accountCode, start));
        if (account.isEmpty()) {
            errors.add("Account " + accountCode + " does not exist in FY " + yearNo);
        } else if (!account.get().active()) {
            // TOR 1.9: an inactive account takes no budget. A summary (header) account may hold a budget that covers
            // the detail accounts below it (budgeting by allotment class or object of expenditure); it is never charged.
            errors.add("Account " + account.get().code() + " \u00b7 " + account.get().name() + " is inactive and cannot be budgeted");
        }
        return errors.isEmpty() ? new Key(yearNo, fund, unit.get().id(), account.get().id()) : null;
    }

    /**
     * The user-defined rules for budget lines (TOR 1.11, 1.12) broken by one line, as messages naming the rule's field.
     * {@code source} is UPLOAD, PROPOSAL or AMENDMENT; the office is given by ID or by code.
     */
    List<String> userRules(int yearNo, String kind, String source, String fundCode, UUID orgUnitId, String orgUnitCode, String accountCode,
            BigDecimal amount) {
        var office = orgUnitCode != null ? orgUnitCode.trim().toUpperCase(java.util.Locale.ROOT)
                : orgUnitId == null ? null : org.unitOn(orgUnitId, clock.today()).map(OrgDirectory.UnitRef::code).orElse(null);
        return validation.check(BudgetValidationTarget.CODE, clock.today(), DataValidation.Subject.of(DataValidation.values("yearNo", yearNo,
                "kind", kind, "source", source, "fund", fundCode == null ? null : fundCode.trim().toUpperCase(java.util.Locale.ROOT),
                "officeCode", office, "accountCode", accountCode == null ? null : accountCode.trim(), "amount", amount)))
                .stream().map(DomainException.Violation::message).toList();
    }

    boolean lineExists(Key k) {
        return lines.findByYearNoAndFundCodeAndOrgUnitIdAndAccountId(k.yearNo(), k.fundCode(), k.orgUnitId(), k.accountId()).isPresent();
    }

    /** Creates an original budget line; the approved upload is the authority. */
    void createOriginal(Key k, BigDecimal amount, String jobId) {
        var line = lines.saveAndFlush(new BudgetLine(k.yearNo(), k.fundCode(), k.orgUnitId(), k.accountId(), amount, clock.now(),
                currentUser.requireId()));
        entry(line, "ORIGINAL", amount, "imports", "IMPORT_JOB", jobId, "APPROVED");
    }

    /** Creates an original budget line from another approved source (an approved budget proposal); returns its ID. */
    long createApproved(Key k, BigDecimal amount, String sourceType, String ref) {
        var line = lines.saveAndFlush(new BudgetLine(k.yearNo(), k.fundCode(), k.orgUnitId(), k.accountId(), amount, clock.now(),
                currentUser.requireId()));
        entry(line, "ORIGINAL", amount, "budget", sourceType, ref, "APPROVED");
        return line.getId();
    }

    private void entry(BudgetLine line, String type, BigDecimal amount, String module, String sourceType, String ref, String event) {
        jdbc.sql("""
                INSERT INTO bud.budget_ledger_entry (budget_line_id, entry_type, amount, source_module, source_type, source_ref,
                    event, entry_date, exceeded, created_at, created_by)
                VALUES (:line, :type, :amount, :module, :stype, :ref, :event, :date, 0, :at, :by)
                """).param("line", line.getId()).param("type", type).param("amount", amount).param("module", module)
                .param("stype", sourceType).param("ref", ref).param("event", event).param("date", clock.today())
                .param("at", java.sql.Timestamp.from(clock.now())).param("by", BudgetControl.bigint(currentUser.requireId())).update();
    }

    // --- amendments ---

    @Transactional
    public AmendmentView requestAmendment(AmendmentInput in) {
        access.requireAny(MANAGE);
        BudgetAmendment.Kind kind;
        try {
            kind = BudgetAmendment.Kind.valueOf(in.kind());
        } catch (RuntimeException e) {
            throw new Errors.RuleViolation("INVALID_KIND", "Kind must be SUPPLEMENTAL, REDUCTION or REALIGNMENT");
        }
        if (in.reason() == null || in.reason().isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State the reason and authority for the amendment");
        }
        var problems = new ArrayList<DomainException.Violation>();
        var resolved = new ArrayList<AmendmentLine>();
        var perFund = new HashMap<String, BigDecimal>();
        var input = in.lines() == null ? List.<AmendmentLineInput>of() : in.lines();
        if (input.isEmpty()) {
            problems.add(new DomainException.Violation("lines", "REQUIRED", "An amendment needs at least one line"));
        }
        for (int i = 0; i < input.size(); i++) {
            var l = input.get(i);
            var errors = new ArrayList<String>();
            var k = key(in.yearNo(), l.fundCode(), l.orgUnitId(), null, l.accountCode(), errors);
            var d = l.delta() == null ? BigDecimal.ZERO : l.delta();
            if (d.signum() == 0) {
                errors.add("The change cannot be zero");
            } else if (kind == BudgetAmendment.Kind.SUPPLEMENTAL && d.signum() < 0) {
                errors.add("A supplemental budget only adds");
            } else if (kind == BudgetAmendment.Kind.REDUCTION && d.signum() > 0) {
                errors.add("A reduction only subtracts");
            }
            if (d.stripTrailingZeros().scale() > 2) {
                errors.add("At most 2 decimal places");
            }
            errors.addAll(userRules(in.yearNo(), "EXPENSE", "AMENDMENT", l.fundCode(), l.orgUnitId(), null, l.accountCode(), d));
            errors.forEach(e -> problems.add(new DomainException.Violation("lines[" + resolved.size() + "]", "INVALID_LINE", e)));
            if (k != null && errors.isEmpty()) {
                access.require(MANAGE, AccessGuard.Scope.of(k.orgUnitId(), k.fundCode())); // own offices only (Inc 163)
                resolved.add(new AmendmentLine(k.fundCode(), k.orgUnitId(), k.accountId(), d));
                perFund.merge(k.fundCode(), d, BigDecimal::add);
            }
        }
        if (kind == BudgetAmendment.Kind.REALIGNMENT) {
            perFund.forEach((fund, sum) -> {
                if (sum.signum() != 0) {
                    problems.add(new DomainException.Violation("lines", "REALIGNMENT_UNBALANCED", "A realignment moves budget "
                            + "within a fund; fund " + fund + " changes by " + sum.toPlainString()));
                }
            });
        }
        if (problems.isEmpty()) {
            problems.addAll(effectProblems(resolved, in.yearNo()));
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_AMENDMENT", "The amendment is not valid", problems);
        }
        var a = amendments.save(new BudgetAmendment(in.yearNo(), kind, blank(in.reference()), in.reason().trim(),
                currentUser.requireId(), clock.now(), resolved));
        var increase = resolved.stream().map(AmendmentLine::getDelta).filter(d -> d.signum() > 0).reduce(BigDecimal.ZERO, BigDecimal::add);
        var funds = resolved.stream().map(AmendmentLine::getFundCode).distinct().toList();
        workflow.start(new WorkflowApi.StartRequest(AMENDMENT_WORKFLOW, a.getPublicId().toString(),
                kind.name().toLowerCase() + " FY" + in.yearNo() + (in.reference() == null ? "" : " (" + in.reference() + ")"),
                increase.signum() > 0 ? increase : null, increase.signum() > 0 ? "PHP" : null, funds.size() == 1 ? funds.get(0) : null,
                null, Set.of()));
        audit.record(AuditEntry.of("budget", "amendment", "BUDGET_AMENDMENT_REQUESTED").object("BudgetAmendment", a.getPublicId())
                .reason(in.reason()).after(view(a)).build());
        return view(a);
    }

    /** A decrease may not take a line below what is already consumed (and only existing lines can decrease). */
    private List<DomainException.Violation> effectProblems(List<AmendmentLine> resolved, int yearNo) {
        var p = new ArrayList<DomainException.Violation>();
        for (var l : resolved) {
            if (l.getDelta().signum() >= 0) {
                continue;
            }
            var line = lines.findByYearNoAndFundCodeAndOrgUnitIdAndAccountId(yearNo, l.getFundCode(), l.getOrgUnitId(), l.getAccountId());
            if (line.isEmpty()) {
                p.add(new DomainException.Violation("lines", "NO_BUDGET_LINE", "There is no budget line to decrease for "
                        + chart.codeOf(l.getAccountId()).orElse("") + " / " + l.getFundCode()));
            } else if (line.get().available().add(l.getDelta()).signum() < 0) {
                p.add(new DomainException.Violation("lines", "BELOW_CONSUMED", "Decreasing "
                        + chart.codeOf(l.getAccountId()).orElse("") + " by " + l.getDelta().negate().toPlainString()
                        + " exceeds its available " + line.get().available().toPlainString()));
            }
        }
        return p;
    }

    @Transactional
    void completeAmendment(WorkflowEvents.InstanceCompleted e) {
        var a = amendments.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                // Lock in a fixed order, then re-check: consumption may have grown since the request.
                var sorted = a.getLines().stream().sorted(java.util.Comparator.comparing(AmendmentLine::getFundCode)
                        .thenComparingLong(AmendmentLine::getOrgUnitId).thenComparingLong(AmendmentLine::getAccountId)).toList();
                var problems = effectProblems(sorted, a.getYearNo());
                if (!problems.isEmpty()) {
                    throw new Errors.RuleViolation("INVALID_AMENDMENT", "The amendment no longer fits the budget", problems);
                }
                for (var l : sorted) {
                    var line = lines.findByYearNoAndFundCodeAndOrgUnitIdAndAccountId(a.getYearNo(), l.getFundCode(),
                                    l.getOrgUnitId(), l.getAccountId())
                            .map(x -> lines.lockById(x.getId()).orElseThrow())
                            .orElseGet(() -> lines.saveAndFlush(new BudgetLine(a.getYearNo(), l.getFundCode(), l.getOrgUnitId(),
                                    l.getAccountId(), BigDecimal.ZERO, clock.now(), e.actorUserId())));
                    line.amend(l.getDelta());
                    lines.saveAndFlush(line);
                    entry(line, "AMENDMENT", l.getDelta(), "budget", "BUDGET_AMENDMENT", a.getPublicId().toString(), a.getKind().name());
                }
                a.decide(BudgetAmendment.Status.APPLIED, e.actorUserId(), clock.now());
            }
            case REJECTED, RETURNED -> a.decide(BudgetAmendment.Status.REJECTED, e.actorUserId(), clock.now());
            case CANCELLED -> a.decide(BudgetAmendment.Status.WITHDRAWN, null, clock.now());
        }
        audit.record(AuditEntry.of("budget", "amendment", "BUDGET_AMENDMENT_" + a.getStatus().name())
                .object("BudgetAmendment", a.getPublicId()).severity(AuditEntry.Severity.MEDIUM).reason(e.reason()).build());
    }

    private AmendmentView view(BudgetAmendment a) {
        return new AmendmentView(a.getPublicId(), a.getYearNo(), a.getKind().name(), a.getStatus().name(), a.getReference(),
                a.getReason(), a.getRequestedAt(), a.getLines().stream().map(l -> new AmendmentLineView(l.getFundCode(),
                        org.unit(l.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null),
                        chart.codeOf(l.getAccountId()).orElse(null), l.getDelta())).toList());
    }

    private String name(long userId) {
        return users.find(userId).map(UserDirectory.UserRef::displayName).orElse("#" + userId);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
