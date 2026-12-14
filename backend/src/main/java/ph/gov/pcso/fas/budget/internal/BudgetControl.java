package ph.gov.pcso.fas.budget.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import java.sql.Types;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.budget.BudgetApi;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Budget availability and stage movements (G §6). The budget line row is locked for the rest of the caller's
 * transaction, so two documents cannot both spend the last peso.
 *
 * <p>Which line covers a charge: the fiscal year of the date, the fund, and the nearest account up the chart
 * that has a line; among those, the nearest org unit up the structure (CL-029 to confirm).
 */
@Service
class BudgetControl implements BudgetApi {

    static final String MODE_KEY = "budget.control-mode";
    static final String OVERRIDE_WORKFLOW = "BUDGET_OVERRIDE";
    static final String REQUEST_OVERRIDE = "bud:override:request";

    private final BudgetLineRepository lines;
    private final BudgetOverrideRepository overrides;
    private final ChartApi chart;
    private final OrgDirectory org;
    private final ConfigLookup config;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final JdbcClient jdbc;

    BudgetControl(BudgetLineRepository lines, BudgetOverrideRepository overrides, ChartApi chart, OrgDirectory org,
            ConfigLookup config, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock,
            AuditTrail audit, JdbcClient jdbc) {
        this.lines = lines;
        this.overrides = overrides;
        this.chart = chart;
        this.org = org;
        this.config = config;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public Availability availability(String fundCode, UUID orgUnitId, String accountCode, LocalDate date) {
        requireActive(accountCode, date);
        return view(resolve(fundCode, orgUnitId, accountCode, date), date);
    }

    /** TOR 1.9: an inactive account takes no new charge against the budget (releasing what it already holds still works). */
    private void requireActive(String accountCode, LocalDate date) {
        var account = chart.account(accountCode == null ? "" : accountCode, date);
        if (account.isPresent() && !account.get().active()) {
            throw new Errors.RuleViolation("INACTIVE_ACCOUNT", "Account " + account.get().code() + " \u00b7 " + account.get().name()
                    + " is inactive and takes no new charges");
        }
    }

    /** The covering line (unlocked). */
    BudgetLine resolve(String fundCode, UUID orgUnitId, String accountCode, LocalDate date) {
        var year = chart.fiscalYearOf(date).orElseThrow(() -> new Errors.RuleViolation("NO_FISCAL_YEAR",
                "No fiscal year covers " + date));
        var account = chart.account(accountCode, date).orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_ACCOUNT",
                "Account " + accountCode + " does not exist on " + date));
        var unit = org.unitOn(orgUnitId, date).orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_ORG_UNIT",
                "The org unit does not exist on " + date));
        var units = org.selfAndAncestorsOn(unit.id(), date);
        var accounts = account.selfAndAncestorIds();
        var fund = fundCode == null ? null : fundCode.trim().toUpperCase();
        return lines.findCandidates(year.yearNo(), fund, units, accounts).stream()
                .min(Comparator.<BudgetLine>comparingInt(l -> accounts.indexOf(l.getAccountId()))
                        .thenComparingInt(l -> units.indexOf(l.getOrgUnitId())))
                .orElseThrow(() -> new Errors.RuleViolation("NO_BUDGET", "No budget for account " + account.code() + ", fund "
                        + fund + " and org unit " + unit.code() + " (or any parent) in FY " + year.yearNo()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Result move(Movement m) {
        if (m.amount() == null || m.amount().signum() <= 0) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "Budget movements are positive amounts");
        }
        if (m.from() == null && m.to() == null) {
            throw new Errors.RuleViolation("INVALID_MOVEMENT", "A movement needs a stage to leave, to enter, or both");
        }
        if (m.from() != null && m.from() == m.to()) {
            throw new Errors.RuleViolation("INVALID_MOVEMENT", "From and to stages are the same");
        }
        if (m.idempotencyKey() != null) {
            var done = jdbc.sql("SELECT budget_line_id FROM bud.budget_ledger_entry WHERE idempotency_key = :k")
                    .param("k", m.idempotencyKey()).query(Long.class).optional();
            if (done.isPresent()) {
                return new Result(view(lines.findById(done.get()).orElseThrow(), m.date()), false, true);
            }
        }
        if (m.from() == null && m.budgetLineId() == null) {
            requireActive(m.accountCode(), m.date());
        }
        var found = m.budgetLineId() != null
                ? lines.findByPublicId(m.budgetLineId()).orElseThrow(() -> new Errors.NotFound("Budget line"))
                : resolve(m.fundCode(), m.orgUnitId(), m.accountCode(), m.date());
        var line = lines.lockById(found.getId()).orElseThrow();
        var grows = m.from() == null;
        var exceeded = false;
        Long overrideId = null;
        String ack = null;
        if (grows && line.available().compareTo(m.amount()) < 0) {
            var shortfall = m.amount().subtract(line.available().max(BigDecimal.ZERO));
            switch (mode(line.getFundCode(), m.date())) {
                case "HARD" -> {
                    var approved = overrides.findByBudgetLineIdAndSourceTypeAndSourceRefAndStatus(line.getId(), m.sourceType(),
                            m.sourceRef(), BudgetOverride.Status.APPROVED).stream()
                            .filter(o -> o.getAmount().compareTo(shortfall) >= 0).findFirst()
                            .orElseThrow(() -> new Errors.RuleViolation("BUDGET_EXCEEDED", "Insufficient budget: "
                                    + line.available().toPlainString() + " available, " + m.amount().toPlainString()
                                    + " needed. The budget is hard-controlled; request an override for this document."));
                    approved.use();
                    overrides.save(approved);
                    overrideId = approved.getId();
                }
                case "SOFT" -> {
                    if (m.acknowledgement() == null || m.acknowledgement().isBlank()) {
                        throw new Errors.RuleViolation("BUDGET_WARNING", "Budget will be exceeded: "
                                + line.available().toPlainString() + " available, " + m.amount().toPlainString()
                                + " needed. Confirm with a reason to proceed.");
                    }
                    ack = m.acknowledgement().trim();
                }
                default -> throw new IllegalStateException();
            }
            exceeded = true;
        }
        line.move(m.from(), m.to(), m.amount());
        lines.saveAndFlush(line);
        jdbc.sql("""
                INSERT INTO bud.budget_ledger_entry (budget_line_id, entry_type, from_stage, to_stage, amount, source_module,
                    source_type, source_ref, event, entry_date, override_id, exceeded, acknowledgement, idempotency_key,
                    created_at, created_by)
                VALUES (:line, 'MOVEMENT', :from, :to, :amount, :module, :type, :ref, :event, :date, :override, :exceeded,
                    :ack, :key, :at, :by)
                """).param("line", line.getId()).param("from", text(m.from() == null ? null : m.from().name()))
                .param("to", text(m.to() == null ? null : m.to().name())).param("amount", m.amount())
                .param("module", m.sourceModule()).param("type", m.sourceType()).param("ref", m.sourceRef())
                .param("event", m.event()).param("date", m.date()).param("override", bigint(overrideId)).param("exceeded", exceeded)
                .param("ack", text(ack)).param("key", text(m.idempotencyKey())).param("at", java.sql.Timestamp.from(clock.now()))
                .param("by", bigint(RequestContext.current().actorUserId())).update();
        if (exceeded) {
            audit.record(AuditEntry.of("budget", "control", ack != null ? "BUDGET_WARNING_ACKNOWLEDGED" : "BUDGET_OVERRIDE_USED")
                    .object("BudgetLine", line.getPublicId()).severity(AuditEntry.Severity.HIGH)
                    .transactionRef(m.sourceType() + ":" + m.sourceRef()).reason(ack)
                    .after(Map.of("amount", m.amount().toPlainString(), "availableAfter", line.available().toPlainString()))
                    .build());
        }
        return new Result(view(line, m.date()), exceeded, false);
    }

    static SqlParameterValue text(String v) {
        return new SqlParameterValue(Types.NVARCHAR, v);
    }

    static SqlParameterValue bigint(Long v) {
        return new SqlParameterValue(Types.BIGINT, v);
    }

    String mode(String fundCode, LocalDate date) {
        var value = config.effective(MODE_KEY, fundCode, date).map(ConfigLookup.Value::value).map(String::trim)
                .map(String::toUpperCase).orElseThrow(() -> new Errors.RuleViolation("BUDGET_CONTROL_NOT_CONFIGURED",
                        "No approved " + MODE_KEY + " for fund " + fundCode + " on " + date));
        if (!value.equals("HARD") && !value.equals("SOFT")) {
            throw new Errors.RuleViolation("BUDGET_CONTROL_INVALID", MODE_KEY + " for fund " + fundCode + " must be HARD or SOFT");
        }
        return value;
    }

    @Override
    @Transactional
    public UUID requestOverride(String sourceType, String sourceRef, String fundCode, UUID orgUnitId, String accountCode,
            LocalDate date, BigDecimal amount, String reason) {
        access.requireAny(REQUEST_OVERRIDE);
        if (amount == null || amount.signum() <= 0) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "State the amount by which the budget will be exceeded");
        }
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State why the budget must be exceeded");
        }
        if (sourceType == null || sourceType.isBlank() || sourceRef == null || sourceRef.isBlank()) {
            throw new Errors.RuleViolation("SOURCE_REQUIRED", "An override is for one document: give its type and reference");
        }
        requireActive(accountCode, date);
        var line = resolve(fundCode, orgUnitId, accountCode, date);
        access.require(REQUEST_OVERRIDE, AccessGuard.Scope.of(line.getOrgUnitId(), line.getFundCode())); // own offices only (Inc 163)
        var o = overrides.save(new BudgetOverride(line.getId(), sourceType, sourceRef, amount, line.available(), reason.trim(),
                currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of("budget", "override", "BUDGET_OVERRIDE_REQUESTED").object("BudgetOverride", o.getPublicId())
                .severity(AuditEntry.Severity.MEDIUM).transactionRef(sourceType + ":" + sourceRef).reason(reason)
                .after(Map.of("amount", amount.toPlainString(), "available", line.available().toPlainString())).build());
        workflow.start(new WorkflowApi.StartRequest(OVERRIDE_WORKFLOW, o.getPublicId().toString(),
                "Exceed budget by " + amount.toPlainString() + " for " + sourceType + " " + sourceRef, amount, "PHP",
                line.getFundCode(), line.getOrgUnitId(), java.util.Set.of()));
        return o.getPublicId();
    }

    @Transactional
    void completeOverride(WorkflowEvents.InstanceCompleted e) {
        var o = overrides.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        var outcome = switch (e.outcome()) {
            case APPROVED -> BudgetOverride.Status.APPROVED;
            case REJECTED, RETURNED -> BudgetOverride.Status.REJECTED;
            case CANCELLED -> BudgetOverride.Status.WITHDRAWN;
        };
        o.decide(outcome, outcome == BudgetOverride.Status.WITHDRAWN ? null : e.actorUserId(), clock.now(), e.reason());
        audit.record(AuditEntry.of("budget", "override", "BUDGET_OVERRIDE_" + outcome.name()).object("BudgetOverride", o.getPublicId())
                .severity(AuditEntry.Severity.HIGH).reason(e.reason()).build());
    }

    Availability view(BudgetLine l, LocalDate date) {
        var unit = org.unit(l.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null);
        var account = chart.codeOf(l.getAccountId()).orElse(null);
        var mode = config.effective(MODE_KEY, l.getFundCode(), date).map(ConfigLookup.Value::value).orElse(null);
        return new Availability(l.getPublicId(), l.getYearNo(), l.getFundCode(), unit, account, l.budget(),
                l.stage(Stage.PRE_COMMITMENT), l.stage(Stage.COMMITMENT), l.stage(Stage.ACTUAL), l.stage(Stage.DISBURSED),
                l.available(), mode);
    }
}
