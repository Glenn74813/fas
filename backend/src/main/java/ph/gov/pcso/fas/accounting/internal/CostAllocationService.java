package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Cost allocation (TOR 1.15, 2.1.15). A rule names a cost pool (one or more accounts at an org unit, in a fund) and the
 * targets it is spread over, by one of these bases:
 * <ul>
 * <li><b>RATIO</b> (standard ratio): each target's fixed share in percent, adding up to 100;</li>
 * <li><b>VARIABLE</b> (variable figures): a figure per target entered for each run;</li>
 * <li><b>CRITERIA</b> (user-defined criterion): each office's balance of an account, or of an account range, over the
 * period, e.g. its salaries;</li>
 * <li><b>STATISTIC</b>: each office's figure of an approved allocation statistic (headcount, floor area, number of
 * transactions …) in force at the end of the period;</li>
 * <li><b>WEIGHTED</b>: several criteria (statistics and accounts), each with a weight; an office's share is the weighted
 * sum of its share of each criterion.</li>
 * </ul>
 * The pool is allocated whole (its net debit for the period), as a fixed amount, or as a percentage. A target is an
 * office or a unit of a reporting dimension (sector, department, division, area, region, branch), whose offices share
 * the target's amount (by the rule's own per-office figures, or for a ratio or variable figures by a spread statistic);
 * a target may be charged in another fund, and the journal then passes through the rule's inter-fund accounts so that
 * each fund balances. Rules with a sequence number are allocated step-down: a later step's pool includes what earlier
 * steps of the same period charged to it, even while those runs wait for approval. A rule may be set to prepare a run
 * every month; the scheduled job prepares it and sends it for approval, never posting by itself.
 *
 * <p>Rules are approved by someone other than the one who proposed them ({@value #RULE_WORKFLOW}). A run is approved by
 * someone else ({@value #RUN_WORKFLOW}) and then posts one journal; shares are rounded to centavos, the difference to
 * the largest share. A rule allocates a period once; approval is refused if the pool changed after the run was
 * prepared. A posted run is reversed through {@value #REVERSE_WORKFLOW}; when its journal is reversed (by any path) the
 * run becomes REVERSED and the period can be allocated again.
 */
@Service
class CostAllocationService {

    static final String READ = "acct:alloc:read";
    static final String MANAGE = "acct:alloc:manage";
    static final String RULE_WORKFLOW = "ACCT_ALLOC_RULE";
    static final String RUN_WORKFLOW = "ACCT_ALLOC_RUN";
    static final String REVERSE_WORKFLOW = "ACCT_ALLOC_REVERSE";
    static final Set<String> BASES = Set.of("RATIO", "VARIABLE", "CRITERIA", "STATISTIC", "WEIGHTED");
    static final Set<String> POOL_MODES = Set.of("BALANCE", "FIXED", "PERCENT");
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final JdbcClient jdbc;
    private final ChartApi chart;
    private final OrgDirectory org;
    private final ReportingDimensions dims;
    private final AllocationStatistics statistics;
    private final PostingApi posting;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    CostAllocationService(JdbcClient jdbc, ChartApi chart, OrgDirectory org, ReportingDimensions dims, AllocationStatistics statistics, PostingApi posting,
            WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, UserDirectory users, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.chart = chart;
        this.org = org;
        this.dims = dims;
        this.statistics = statistics;
        this.posting = posting;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    // --- API records ---

    /** One of {@code orgUnitId} (an office) or {@code dimensionUnitId} (a unit of a reporting dimension); {@code fundCode} when not the rule's. */
    record TargetInput(UUID orgUnitId, String targetAccount, BigDecimal ratio, UUID dimensionUnitId, String fundCode) {

        TargetInput(UUID orgUnitId, String targetAccount, BigDecimal ratio) {
            this(orgUnitId, targetAccount, ratio, null, null);
        }
    }

    /** A criterion of a WEIGHTED rule: {@code kind} STATISTIC (with {@code statisticId}) or ACCOUNT (an account or range); weight in percent. */
    record CriterionInput(String kind, UUID statisticId, String accountFrom, String accountTo, BigDecimal weight) {
    }

    /**
     * {@code basisLabel}: what the variable figures are (VARIABLE). {@code poolAccounts}: the pool's accounts (default
     * {@code sourceAccount} alone). {@code poolMode}: BALANCE (default), FIXED (an amount) or PERCENT. {@code schedule}:
     * MONTHLY from {@code scheduleFrom}, or none.
     */
    record RuleInput(String code, String name, String fundCode, String sourceAccount, UUID sourceUnitId, String basis, String basisAccount,
            String basisLabel, List<TargetInput> targets, String basisAccountTo, UUID statisticId, UUID spreadStatisticId, List<CriterionInput> criteria,
            List<String> poolAccounts, String poolMode, BigDecimal poolValue, String interfundReceivable, String interfundPayable, Integer sequenceNo,
            String schedule, LocalDate scheduleFrom) {

        RuleInput(String code, String name, String fundCode, String sourceAccount, UUID sourceUnitId, String basis, String basisAccount, String basisLabel,
                List<TargetInput> targets) {
            this(code, name, fundCode, sourceAccount, sourceUnitId, basis, basisAccount, basisLabel, targets, null, null, null, null, null, null, null, null,
                    null, null, null, null);
        }
    }

    record AccountView(String code, String name) {
    }

    record TargetView(int lineNo, UUID orgUnitId, String orgUnitCode, String orgUnitName, String targetAccount, String targetAccountName,
            BigDecimal ratio, UUID dimensionUnitId, String dimensionName, String dimensionType, String fundCode) {
    }

    record CriterionView(int lineNo, String kind, UUID statisticId, String statisticName, String unitLabel, String accountFrom, String accountFromName,
            String accountTo, String accountToName, BigDecimal weight) {
    }

    record RuleView(UUID id, String code, String name, String fundCode, String sourceAccount, String sourceAccountName, UUID sourceUnitId,
            String sourceUnitCode, String sourceUnitName, String basis, String basisAccount, String basisAccountName, String basisAccountTo,
            String basisAccountToName, String basisLabel, UUID statisticId, String statisticName, String statisticUnit, UUID spreadStatisticId,
            String spreadStatisticName, List<CriterionView> criteria, List<AccountView> poolAccounts, String poolMode, BigDecimal poolValue,
            String interfundReceivable, String interfundReceivableName, String interfundPayable, String interfundPayableName, Integer sequenceNo,
            String schedule, LocalDate scheduleFrom, LocalDate nextPeriod, String status, boolean replacement, String preparedBy, Instant preparedAt,
            String decidedBy, Instant decidedAt, String decisionReason, List<TargetView> targets) {
    }

    /** {@code figures}: for a VARIABLE rule, one figure per target in the rule's order. */
    record RunInput(UUID ruleId, LocalDate periodFrom, LocalDate periodTo, List<BigDecimal> figures) {
    }

    record RunLine(int lineNo, Integer targetNo, UUID orgUnitId, String orgUnitCode, String orgUnitName, String targetAccount, String targetAccountName,
            String fundCode, String dimensionName, BigDecimal basisValue, String basisDetail, BigDecimal sharePercent, BigDecimal amount) {
    }

    /** A pool account: its balance for the period (with what earlier steps carried in) and the part credited to it. */
    record SourceLine(int lineNo, String account, String accountName, BigDecimal balance, BigDecimal amount) {
    }

    /** What an earlier step of the same period, still waiting for approval, charged to this pool. */
    record CarryView(UUID runId, String ruleCode, String ruleName, BigDecimal amount) {
    }

    record Preview(UUID ruleId, String ruleCode, String ruleName, Integer stepNo, LocalDate periodFrom, LocalDate periodTo, BigDecimal poolBalance,
            BigDecimal carriedIn, BigDecimal pool, List<SourceLine> sources, List<CarryView> carries, List<RunLine> lines) {
    }

    record RunView(UUID id, UUID ruleId, String ruleCode, String ruleName, String basis, LocalDate periodFrom, LocalDate periodTo, BigDecimal pool,
            BigDecimal poolBalance, BigDecimal carriedIn, String status, UUID journalId, String journalNo, String preparedBy, Instant preparedAt,
            String decidedBy, Instant decidedAt, String decisionReason, UUID batchId, Integer stepNo, boolean scheduled, boolean reversalPending,
            String reversalReason, LocalDate reversalDate, String reversalRequestedBy, String reversalJournalNo, Instant reversedAt,
            List<SourceLine> sources, List<CarryView> carries, List<RunLine> lines) {
    }

    /** A step-down run of a period: the rules (default: every approved rule with a sequence number) in sequence order. */
    record StepDownInput(LocalDate periodFrom, LocalDate periodTo, List<UUID> ruleIds) {
    }

    /** One step: what it allocates (and the run, once submitted), or why it was skipped. */
    record StepResult(UUID ruleId, String ruleCode, String ruleName, Integer stepNo, Preview preview, UUID runId, String skipped) {
    }

    record ReversalInput(LocalDate reversalDate, String reason) {
    }

    record ReportRow(UUID runId, String ruleCode, String ruleName, String basis, LocalDate periodFrom, LocalDate periodTo, String status, String journalNo,
            Integer stepNo, int lineNo, String officeCode, String officeName, String dimensionName, String account, String accountName, String fundCode,
            BigDecimal basisValue, String basisDetail, BigDecimal sharePercent, BigDecimal amount) {
    }

    record Report(LocalDate from, LocalDate to, String rule, List<ReportRow> rows, BigDecimal total) {
    }

    /** A month a scheduled rule is due to be prepared for, and who prepares it (the rule's proposer). */
    record DueSchedule(long ruleId, String code, Integer sequenceNo, LocalDate month, long ownerId) {
    }

    // --- internal records ---

    private record Rule(long id, UUID publicId, String code, String name, String fund, String sourceAccount, long sourceUnit, String basis,
            String basisAccount, String basisAccountTo, String basisLabel, Long statisticId, Long spreadStatisticId, String poolMode, BigDecimal poolValue,
            String interfundReceivable, String interfundPayable, Integer sequenceNo, String status) {
    }

    private record Target(int lineNo, Long unitId, Long dimensionUnitId, String account, BigDecimal ratio, String fund) {
    }

    private record Criterion(int lineNo, String kind, Long statisticId, String accountFrom, String accountTo, BigDecimal weight) {
    }

    /** One office charged: the target it comes from, the account and fund, and the dimension unit it falls under. */
    private record Slot(int targetNo, long unitId, String account, String fund, Long dimensionUnitId, String dimensionName) {
    }

    private static final class Computed {
        Rule rule;
        BigDecimal poolBalance;
        BigDecimal carriedIn = BigDecimal.ZERO;
        BigDecimal pool;
        List<SourceLine> sources = new ArrayList<>();
        Map<Long, BigDecimal> carries = new LinkedHashMap<>();
        List<CarryView> carryViews = new ArrayList<>();
        List<Slot> slots = new ArrayList<>();
        List<RunLine> lines = new ArrayList<>();
        List<BigDecimal> shares = new ArrayList<>();
    }

    // --- rules ---

    @Transactional
    public RuleView propose(RuleInput in) {
        access.require(MANAGE);
        var today = clock.today();
        var code = in.code() == null ? "" : in.code().trim().toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z0-9][A-Z0-9_-]{0,29}")) {
            throw new Errors.RuleViolation("INVALID_CODE", "A code of up to 30 letters, digits, - or _");
        }
        if (in.name() == null || in.name().isBlank() || in.name().length() > 200) {
            throw new Errors.RuleViolation("REQUIRED", "Name the rule (up to 200 characters)");
        }
        var fund = in.fundCode() == null ? "" : in.fundCode().trim().toUpperCase(Locale.ROOT);
        if (!org.fundIsActive(fund)) {
            throw new Errors.RuleViolation("UNKNOWN_FUND", "Choose an active fund");
        }
        var basis = in.basis() == null ? "" : in.basis().trim().toUpperCase(Locale.ROOT);
        if (!BASES.contains(basis)) {
            throw new Errors.RuleViolation("INVALID_BASIS", "Standard ratio, variable figures, a criterion account, a statistic or weighted criteria");
        }
        // the pool: one or more accounts at one office
        var poolInput = in.poolAccounts() != null && !in.poolAccounts().isEmpty() ? in.poolAccounts()
                : in.sourceAccount() == null ? List.<String>of() : List.of(in.sourceAccount());
        if (poolInput.isEmpty() || poolInput.size() > 20) {
            throw new Errors.RuleViolation("REQUIRED", "Name 1 to 20 accounts making up the cost pool");
        }
        var pool = new ArrayList<String>();
        for (int i = 0; i < poolInput.size(); i++) {
            var a = detailAccount(poolInput.get(i), today, "Pool account " + (i + 1));
            if (pool.contains(a)) {
                throw new Errors.RuleViolation("DUPLICATE_ACCOUNT", "Pool account " + a + " is named twice");
            }
            pool.add(a);
        }
        var sourceUnit = in.sourceUnitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(in.sourceUnitId(), today);
        if (sourceUnit.isEmpty()) {
            throw new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "Choose the org unit that holds the cost pool");
        }
        var poolMode = in.poolMode() == null || in.poolMode().isBlank() ? "BALANCE" : in.poolMode().trim().toUpperCase(Locale.ROOT);
        if (!POOL_MODES.contains(poolMode)) {
            throw new Errors.RuleViolation("INVALID_POOL_MODE", "Allocate the whole balance, a fixed amount or a percentage of the pool");
        }
        BigDecimal poolValue = null;
        if (poolMode.equals("FIXED")) {
            if (in.poolValue() == null || in.poolValue().signum() <= 0 || in.poolValue().stripTrailingZeros().scale() > 2) {
                throw new Errors.RuleViolation("INVALID_POOL_VALUE", "Give the fixed amount to allocate: more than zero, in pesos and centavos");
            }
            poolValue = in.poolValue();
        } else if (poolMode.equals("PERCENT")) {
            if (in.poolValue() == null || in.poolValue().signum() <= 0 || in.poolValue().compareTo(HUNDRED) > 0
                    || in.poolValue().stripTrailingZeros().scale() > 4) {
                throw new Errors.RuleViolation("INVALID_POOL_VALUE", "Give the percentage of the pool to allocate: more than 0, up to 100, up to 4 decimals");
            }
            poolValue = in.poolValue();
        }
        // the basis
        String basisAccount = null;
        String basisAccountTo = null;
        if (basis.equals("CRITERIA")) {
            var range = range(in.basisAccount(), in.basisAccountTo(), today, "The criterion");
            basisAccount = range[0];
            basisAccountTo = range[1];
        }
        var label = in.basisLabel() == null || in.basisLabel().isBlank() ? null : in.basisLabel().trim();
        if (basis.equals("VARIABLE") && (label == null || label.length() > 100)) {
            throw new Errors.RuleViolation("REQUIRED", "Say what the variable figures are, e.g. Headcount or Floor area (up to 100 characters)");
        }
        Long statisticId = basis.equals("STATISTIC") ? statistics.approved(in.statisticId(), "The basis").id() : null;
        var criteria = new ArrayList<Criterion>();
        if (basis.equals("WEIGHTED")) {
            var list = in.criteria() == null ? List.<CriterionInput>of() : in.criteria();
            if (list.size() < 2 || list.size() > 10) {
                throw new Errors.RuleViolation("INVALID_CRITERIA", "Weighted criteria need 2 to 10 criteria");
            }
            var weights = BigDecimal.ZERO;
            for (int i = 0; i < list.size(); i++) {
                var c = list.get(i);
                var where = "Criterion " + (i + 1);
                if (c.weight() == null || c.weight().signum() <= 0 || c.weight().compareTo(HUNDRED) > 0 || c.weight().stripTrailingZeros().scale() > 4) {
                    throw new Errors.RuleViolation("INVALID_WEIGHT", where + ": a weight in percent, more than 0, up to 4 decimals");
                }
                weights = weights.add(c.weight());
                var kind = c.kind() == null ? "" : c.kind().trim().toUpperCase(Locale.ROOT);
                if (kind.equals("STATISTIC")) {
                    criteria.add(new Criterion(i + 1, kind, statistics.approved(c.statisticId(), where).id(), null, null, c.weight()));
                } else if (kind.equals("ACCOUNT")) {
                    var range = range(c.accountFrom(), c.accountTo(), today, where);
                    criteria.add(new Criterion(i + 1, kind, null, range[0], range[1], c.weight()));
                } else {
                    throw new Errors.RuleViolation("INVALID_CRITERIA", where + ": a statistic or an account");
                }
            }
            if (weights.compareTo(HUNDRED) != 0) {
                throw new Errors.RuleViolation("WEIGHTS_NOT_100", "The weights add up to " + plain(weights).toPlainString() + "%, not 100%");
            }
        }
        // the targets
        var targets = in.targets() == null ? List.<TargetInput>of() : in.targets();
        if (targets.isEmpty() || targets.size() > 200) {
            throw new Errors.RuleViolation("INVALID_TARGETS", "Name 1 to 200 targets");
        }
        var seen = new HashSet<String>();
        var resolved = new ArrayList<Target>();
        var total = BigDecimal.ZERO;
        var crossFund = false;
        var dimensionTargets = false;
        for (int i = 0; i < targets.size(); i++) {
            var t = targets.get(i);
            var where = "Target " + (i + 1);
            if ((t.orgUnitId() == null) == (t.dimensionUnitId() == null)) {
                throw new Errors.RuleViolation("INVALID_TARGETS", where + ": choose an office or a unit of a reporting dimension (one of the two)");
            }
            Long unitId = null;
            Long dimensionId = null;
            if (t.orgUnitId() != null) {
                var unit = org.unitOn(t.orgUnitId(), today);
                if (unit.isEmpty()) {
                    throw new Errors.RuleViolation("UNKNOWN_ORG_UNIT", where + ": choose an existing org unit");
                }
                unitId = unit.get().id();
            } else {
                dims.filter(t.dimensionUnitId(), today); // refuses a unit that is not a sector, department, division, area, region or branch
                dimensionId = org.unitOn(t.dimensionUnitId(), today).orElseThrow().id();
                dimensionTargets = true;
            }
            var account = detailAccount(t.targetAccount(), today, where);
            var targetFund = t.fundCode() == null || t.fundCode().isBlank() ? fund : t.fundCode().trim().toUpperCase(Locale.ROOT);
            if (!org.fundIsActive(targetFund)) {
                throw new Errors.RuleViolation("UNKNOWN_FUND", where + ": choose an active fund");
            }
            crossFund |= !targetFund.equals(fund);
            if (unitId != null && pool.contains(account) && unitId == sourceUnit.get().id() && targetFund.equals(fund)) {
                throw new Errors.RuleViolation("TARGET_IS_POOL", where + " is the cost pool itself");
            }
            if (!seen.add((unitId != null ? "U" + unitId : "D" + dimensionId) + "|" + account + "|" + targetFund)) {
                throw new Errors.RuleViolation("DUPLICATE_TARGET", where + " repeats an org unit and account");
            }
            BigDecimal ratio = null;
            if (basis.equals("RATIO")) {
                if (t.ratio() == null || t.ratio().signum() <= 0 || t.ratio().compareTo(HUNDRED) > 0 || t.ratio().stripTrailingZeros().scale() > 4) {
                    throw new Errors.RuleViolation("INVALID_RATIO", where + ": a share in percent, more than 0, up to 4 decimals");
                }
                ratio = t.ratio();
                total = total.add(ratio);
            }
            resolved.add(new Target(i + 1, unitId, dimensionId, account, ratio, targetFund.equals(fund) ? null : targetFund));
        }
        if (basis.equals("RATIO") && total.compareTo(HUNDRED) != 0) {
            throw new Errors.RuleViolation("RATIOS_NOT_100", "The shares add up to " + total.stripTrailingZeros().toPlainString() + "%, not 100%");
        }
        Long spreadId = null;
        if ((basis.equals("RATIO") || basis.equals("VARIABLE")) && dimensionTargets) {
            spreadId = statistics.approved(in.spreadStatisticId(), "A ratio or variable figures over a dimension: how its offices share it").id();
        }
        // inter-fund (reciprocal) accounts, when a target is charged in another fund
        String receivable = null;
        String payable = null;
        var anyInterfund = (in.interfundReceivable() != null && !in.interfundReceivable().isBlank())
                || (in.interfundPayable() != null && !in.interfundPayable().isBlank());
        if (crossFund || anyInterfund) {
            if (!crossFund) {
                throw new Errors.RuleViolation("INTERFUND_UNUSED", "Inter-fund accounts are only for targets charged in another fund");
            }
            receivable = detailAccount(in.interfundReceivable(), today, "Due from other funds (inter-fund receivable)");
            payable = detailAccount(in.interfundPayable(), today, "Due to other funds (inter-fund payable)");
        }
        if (in.sequenceNo() != null && (in.sequenceNo() < 1 || in.sequenceNo() > 999)) {
            throw new Errors.RuleViolation("INVALID_SEQUENCE", "A step-down sequence number from 1 to 999");
        }
        String schedule = null;
        LocalDate scheduleFrom = null;
        if (in.schedule() != null && !in.schedule().isBlank()) {
            schedule = in.schedule().trim().toUpperCase(Locale.ROOT);
            if (!schedule.equals("MONTHLY")) {
                throw new Errors.RuleViolation("INVALID_SCHEDULE", "A rule can be scheduled monthly");
            }
            if (basis.equals("VARIABLE")) {
                throw new Errors.RuleViolation("INVALID_SCHEDULE", "Variable figures are entered for each run; base a scheduled rule on a statistic instead");
            }
            if (in.scheduleFrom() == null) {
                throw new Errors.RuleViolation("REQUIRED", "Give the first month the schedule prepares");
            }
            scheduleFrom = in.scheduleFrom().withDayOfMonth(1);
        }
        var pending = jdbc.sql("SELECT COUNT(*) FROM acct.allocation_rule WHERE code = :c AND status = 'PENDING'").param("c", code).query(Long.class).single();
        if (pending > 0) {
            throw new Errors.Conflict("RULE_PENDING", "A version of " + code + " is already waiting for approval");
        }
        var replaces = jdbc.sql("SELECT id FROM acct.allocation_rule WHERE code = :c AND status = 'APPROVED'").param("c", code).query(Long.class)
                .optional().orElse(null);
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO acct.allocation_rule (public_id, code, name, fund_code, source_account, source_unit_id, basis, basis_account, basis_label,
                                                  status, replaces_id, prepared_by, prepared_at, basis_account_to, statistic_id, spread_statistic_id,
                                                  pool_mode, pool_value, interfund_receivable, interfund_payable, sequence_no, schedule, schedule_from)
                VALUES (:id, :code, :name, :fund, :src, :unit, :basis, :ba, :bl, 'PENDING', :rep, :by, :at, :bat, :stat, :spread, :pm, :pv, :ir, :ip,
                        :seq, :sch, :schf)""")
                .param("id", id).param("code", code).param("name", in.name().trim()).param("fund", fund).param("src", pool.getFirst())
                .param("unit", sourceUnit.get().id()).param("basis", basis).param("ba", new SqlParameterValue(Types.NVARCHAR, basisAccount))
                .param("bl", new SqlParameterValue(Types.NVARCHAR, label)).param("rep", new SqlParameterValue(Types.BIGINT, replaces))
                .param("by", currentUser.requireId()).param("at", utc(clock.now())).param("bat", new SqlParameterValue(Types.NVARCHAR, basisAccountTo))
                .param("stat", new SqlParameterValue(Types.BIGINT, statisticId)).param("spread", new SqlParameterValue(Types.BIGINT, spreadId))
                .param("pm", poolMode).param("pv", new SqlParameterValue(Types.DECIMAL, poolValue))
                .param("ir", new SqlParameterValue(Types.NVARCHAR, receivable)).param("ip", new SqlParameterValue(Types.NVARCHAR, payable))
                .param("seq", new SqlParameterValue(Types.INTEGER, in.sequenceNo())).param("sch", new SqlParameterValue(Types.NVARCHAR, schedule))
                .param("schf", new SqlParameterValue(Types.DATE, scheduleFrom == null ? null : java.sql.Date.valueOf(scheduleFrom))).update();
        var ruleId = jdbc.sql("SELECT id FROM acct.allocation_rule WHERE public_id = :id").param("id", id).query(Long.class).single();
        for (int i = 0; i < pool.size(); i++) {
            jdbc.sql("INSERT INTO acct.allocation_pool_account (rule_id, line_no, account_code) VALUES (:r, :n, :a)").param("r", ruleId).param("n", i + 1)
                    .param("a", pool.get(i)).update();
        }
        for (var c : criteria) {
            jdbc.sql("""
                    INSERT INTO acct.allocation_criterion (rule_id, line_no, kind, statistic_id, account_from, account_to, weight)
                    VALUES (:r, :n, :k, :s, :af, :at, :w)""").param("r", ruleId).param("n", c.lineNo()).param("k", c.kind())
                    .param("s", new SqlParameterValue(Types.BIGINT, c.statisticId())).param("af", new SqlParameterValue(Types.NVARCHAR, c.accountFrom()))
                    .param("at", new SqlParameterValue(Types.NVARCHAR, c.accountTo())).param("w", c.weight()).update();
        }
        for (var t : resolved) {
            jdbc.sql("""
                    INSERT INTO acct.allocation_target (rule_id, line_no, org_unit_id, target_account, ratio, dimension_unit_id, fund_code)
                    VALUES (:r, :n, :u, :a, :ratio, :d, :f)""")
                    .param("r", ruleId).param("n", t.lineNo()).param("u", new SqlParameterValue(Types.BIGINT, t.unitId())).param("a", t.account())
                    .param("ratio", new SqlParameterValue(Types.DECIMAL, t.ratio())).param("d", new SqlParameterValue(Types.BIGINT, t.dimensionUnitId()))
                    .param("f", new SqlParameterValue(Types.NVARCHAR, t.fund())).update();
        }
        workflow.start(new WorkflowApi.StartRequest(RULE_WORKFLOW, id.toString(), (replaces == null ? "Cost allocation rule " : "Replacement of allocation rule ")
                + code + ": " + abbreviate(in.name().trim()), null, null, fund, sourceUnit.get().id(), Set.of()));
        var after = new LinkedHashMap<String, Object>();
        after.put("basis", basis);
        after.put("poolAccounts", String.join(",", pool));
        after.put("poolMode", poolMode);
        after.put("targets", resolved.size());
        if (in.sequenceNo() != null) {
            after.put("sequence", in.sequenceNo());
        }
        if (schedule != null) {
            after.put("schedule", schedule + " from " + scheduleFrom);
        }
        audit.record(AuditEntry.of(JournalService.MODULE, "allocation", replaces == null ? "ALLOCATION_RULE_PROPOSED" : "ALLOCATION_RULE_REPLACEMENT_PROPOSED")
                .object("AllocationRule", id).transactionRef(code).after(after).build());
        return rule(id);
    }

    /** An account, or an account range ({@code to} given): [from, to or null]. A single account must be a detail account. */
    private String[] range(String from, String to, LocalDate date, String what) {
        if (to == null || to.isBlank() || to.trim().equals(from == null ? null : from.trim())) {
            return new String[] {detailAccount(from, date, what), null};
        }
        var a = chart.account(from == null ? "" : from.trim(), date);
        var b = chart.account(to.trim(), date);
        if (a.isEmpty() || b.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_ACCOUNT", what + ": the account range must start and end with existing accounts");
        }
        if (a.get().code().compareTo(b.get().code()) > 0) {
            throw new Errors.RuleViolation("INVALID_ACCOUNT", what + ": the range must run from the lower account code to the higher");
        }
        return new String[] {a.get().code(), b.get().code()};
    }

    @Transactional
    void completeRule(WorkflowEvents.InstanceCompleted e) {
        var id = UUID.fromString(e.documentRef());
        var r = jdbc.sql("SELECT id, replaces_id, status, code, schedule_from FROM acct.allocation_rule WHERE public_id = :id").param("id", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getObject(2), rs.getString(3), rs.getString(4), rs.getObject(5, LocalDate.class)}).single();
        if (!"PENDING".equals(r[2])) {
            return;
        }
        var approved = e.outcome() == WorkflowEvents.Outcome.APPROVED;
        if (approved) {
            LocalDate next = (LocalDate) r[4];
            if (r[1] != null) {
                var oldNext = jdbc.sql("SELECT next_period FROM acct.allocation_rule WHERE id = :id").param("id", ((Number) r[1]).longValue())
                        .query((rs, n) -> Optional.ofNullable(rs.getObject(1, LocalDate.class))).single();
                if (next != null && oldNext.isPresent() && oldNext.get().isAfter(next)) {
                    next = oldNext.get(); // the schedule carries on where the replaced rule left off
                }
                jdbc.sql("UPDATE acct.allocation_rule SET status = 'SUPERSEDED', next_period = NULL WHERE id = :id AND status = 'APPROVED'").param("id", r[1])
                        .update();
            }
            jdbc.sql("UPDATE acct.allocation_rule SET next_period = :n WHERE id = :id")
                    .param("n", new SqlParameterValue(Types.DATE, next == null ? null : java.sql.Date.valueOf(next))).param("id", r[0]).update();
        }
        decide("acct.allocation_rule", (long) r[0], approved ? "APPROVED" : "REJECTED", e);
        audit.record(AuditEntry.of(JournalService.MODULE, "allocation", approved ? "ALLOCATION_RULE_APPROVED" : "ALLOCATION_RULE_REJECTED")
                .object("AllocationRule", id).transactionRef((String) r[3]).build());
    }

    public List<RuleView> rules() {
        access.require(READ);
        return jdbc.sql("""
                SELECT public_id FROM acct.allocation_rule
                ORDER BY code, CASE status WHEN 'APPROVED' THEN 0 WHEN 'PENDING' THEN 1 ELSE 2 END, id DESC""")
                .query(UUID.class).list().stream().map(this::rule).toList();
    }

    public RuleView rule(UUID id) {
        access.require(READ);
        var today = clock.today();
        var r = jdbc.sql(RULE + " WHERE public_id = :id").param("id", id).query((rs, n) -> rule(rs)).optional()
                .orElseThrow(() -> new Errors.NotFound("Allocation rule " + id));
        var meta = jdbc.sql("""
                SELECT replaces_id, prepared_by, prepared_at, decided_by, decided_at, decision_reason, schedule, schedule_from, next_period
                FROM acct.allocation_rule WHERE id = :id""").param("id", r.id()).query((rs, n) -> new Object[] {rs.getObject(1) != null, rs.getLong(2),
                        rs.getObject(3, LocalDateTime.class), rs.getObject(4) == null ? null : rs.getLong(4), rs.getObject(5, LocalDateTime.class),
                        rs.getString(6), rs.getString(7), rs.getObject(8, LocalDate.class), rs.getObject(9, LocalDate.class)}).single();
        var unit = org.unit(r.sourceUnit());
        var stat = r.statisticId() == null ? Optional.<AllocationStatistics.Ref>empty() : statistics.byId(r.statisticId());
        var spread = r.spreadStatisticId() == null ? Optional.<AllocationStatistics.Ref>empty() : statistics.byId(r.spreadStatisticId());
        var criteria = criteria(r.id()).stream().map(c -> {
            var s = c.statisticId() == null ? Optional.<AllocationStatistics.Ref>empty() : statistics.byId(c.statisticId());
            return new CriterionView(c.lineNo(), c.kind(), s.map(AllocationStatistics.Ref::publicId).orElse(null), s.map(AllocationStatistics.Ref::name).orElse(null),
                    s.map(AllocationStatistics.Ref::unitLabel).orElse(null), c.accountFrom(), accountName(c.accountFrom(), today), c.accountTo(),
                    accountName(c.accountTo(), today), plain(c.weight()));
        }).toList();
        var targets = targets(r.id()).stream().map(t -> {
            var u = t.unitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unit(t.unitId());
            String dimName = null;
            String dimType = null;
            UUID dimId = null;
            if (t.dimensionUnitId() != null) {
                var d = org.unit(t.dimensionUnitId());
                dimId = d.map(OrgDirectory.UnitRef::publicId).orElse(null);
                dimName = d.map(OrgDirectory.UnitRef::name).orElse(null);
                dimType = dimensionType(dimId, today);
            }
            return new TargetView(t.lineNo(), u.map(OrgDirectory.UnitRef::publicId).orElse(null), u.map(OrgDirectory.UnitRef::code).orElse(null),
                    u.map(OrgDirectory.UnitRef::name).orElse(null), t.account(), accountName(t.account(), today), t.ratio() == null ? null : plain(t.ratio()),
                    dimId, dimName, dimType, t.fund() == null ? r.fund() : t.fund());
        }).toList();
        var poolAccounts = poolAccounts(r.id()).stream().map(a -> new AccountView(a, accountName(a, today))).toList();
        var preparedAt = (LocalDateTime) meta[2];
        var decidedAt = (LocalDateTime) meta[4];
        return new RuleView(r.publicId(), r.code(), r.name(), r.fund(), r.sourceAccount(), accountName(r.sourceAccount(), today),
                unit.map(OrgDirectory.UnitRef::publicId).orElse(null), unit.map(OrgDirectory.UnitRef::code).orElse(null),
                unit.map(OrgDirectory.UnitRef::name).orElse(null), r.basis(), r.basisAccount(), accountName(r.basisAccount(), today), r.basisAccountTo(),
                accountName(r.basisAccountTo(), today), r.basisLabel(), stat.map(AllocationStatistics.Ref::publicId).orElse(null),
                stat.map(AllocationStatistics.Ref::name).orElse(null), stat.map(AllocationStatistics.Ref::unitLabel).orElse(null),
                spread.map(AllocationStatistics.Ref::publicId).orElse(null), spread.map(AllocationStatistics.Ref::name).orElse(null), criteria, poolAccounts,
                r.poolMode(), r.poolValue() == null ? null : plain(r.poolValue()), r.interfundReceivable(), accountName(r.interfundReceivable(), today),
                r.interfundPayable(), accountName(r.interfundPayable(), today), r.sequenceNo(), (String) meta[6], (LocalDate) meta[7], (LocalDate) meta[8],
                r.status(), (boolean) meta[0], name((Long) meta[1]), preparedAt.toInstant(ZoneOffset.UTC), name((Long) meta[3]),
                decidedAt == null ? null : decidedAt.toInstant(ZoneOffset.UTC), (String) meta[5], targets);
    }

    private String dimensionType(UUID dimensionUnitId, LocalDate date) {
        if (dimensionUnitId == null) {
            return null;
        }
        try {
            return dims.filter(dimensionUnitId, date).dimensionName();
        } catch (Errors.RuleViolation e) {
            return null;
        }
    }

    // --- runs ---

    public Preview preview(RunInput in) {
        access.require(READ);
        var r = approvedRule(in.ruleId());
        var c = compute(r, in.periodFrom(), in.periodTo(), in.figures(), null, List.of());
        return preview(c, in.periodFrom(), in.periodTo());
    }

    private Preview preview(Computed c, LocalDate from, LocalDate to) {
        return new Preview(c.rule.publicId(), c.rule.code(), c.rule.name(), c.rule.sequenceNo(), from, to, c.poolBalance, c.carriedIn, c.pool, c.sources,
                c.carryViews, c.lines);
    }

    @Transactional
    public RunView submit(RunInput in) {
        access.require(MANAGE);
        var r = approvedRule(in.ruleId());
        return run(prepare(r, in.periodFrom(), in.periodTo(), in.figures(), null, null, false));
    }

    /** Checks the period is free, computes and saves the run, and sends it for approval; @return the run's ID. */
    private UUID prepare(Rule r, LocalDate from, LocalDate to, List<BigDecimal> figures, UUID batchId, Integer stepNo, boolean scheduled) {
        if (from == null || to == null || to.isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_PERIOD", "Give the period to allocate: from and to dates, in order");
        }
        var taken = jdbc.sql("""
                SELECT COUNT(*) FROM acct.allocation_run x JOIN acct.allocation_rule r ON r.id = x.rule_id
                WHERE r.code = :code AND x.status IN ('PENDING', 'POSTED') AND x.period_from <= :t AND x.period_to >= :f""")
                .param("code", r.code()).param("f", from).param("t", to).query(Long.class).single();
        if (taken > 0) {
            throw new Errors.Conflict("PERIOD_ALLOCATED", r.code() + " already has a run waiting or posted for a period overlapping " + from + " to " + to);
        }
        var c = compute(r, from, to, figures, null, List.of());
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO acct.allocation_run (public_id, rule_id, period_from, period_to, pool_amount, status, prepared_by, prepared_at, batch_id, step_no,
                                                 pool_balance, carried_in, scheduled)
                VALUES (:id, :r, :f, :t, :pool, 'PENDING', :by, :at, :batch, :step, :bal, :carry, :sch)""")
                .param("id", id).param("r", r.id()).param("f", from).param("t", to).param("pool", c.pool).param("by", currentUser.requireId())
                .param("at", utc(clock.now())).param("batch", new SqlParameterValue(Types.VARCHAR, batchId == null ? null : batchId.toString()))
                .param("step", new SqlParameterValue(Types.INTEGER, stepNo)).param("bal", c.poolBalance)
                .param("carry", new SqlParameterValue(Types.DECIMAL, c.carriedIn.signum() == 0 ? null : c.carriedIn)).param("sch", scheduled).update();
        var runId = jdbc.sql("SELECT id FROM acct.allocation_run WHERE public_id = :id").param("id", id).query(Long.class).single();
        for (var s : c.sources) {
            jdbc.sql("INSERT INTO acct.allocation_run_source (run_id, line_no, account_code, balance, amount) VALUES (:run, :n, :a, :b, :amt)")
                    .param("run", runId).param("n", s.lineNo()).param("a", s.account()).param("b", s.balance()).param("amt", s.amount()).update();
        }
        for (int i = 0; i < c.lines.size(); i++) {
            var l = c.lines.get(i);
            var slot = c.slots.get(i);
            jdbc.sql("""
                    INSERT INTO acct.allocation_run_line (run_id, line_no, org_unit_id, target_account, basis_value, share, amount, target_no, fund_code,
                                                          dimension_unit_id, basis_detail)
                    VALUES (:run, :n, :u, :a, :b, :s, :amt, :t, :f, :d, :detail)""").param("run", runId).param("n", l.lineNo()).param("u", slot.unitId())
                    .param("a", slot.account()).param("b", new SqlParameterValue(Types.DECIMAL, 4, l.basisValue().setScale(4, RoundingMode.HALF_UP)))
                    .param("s", new SqlParameterValue(Types.DECIMAL, 10, c.shares.get(i))).param("amt", l.amount()).param("t", slot.targetNo())
                    .param("f", slot.fund()).param("d", new SqlParameterValue(Types.BIGINT, slot.dimensionUnitId()))
                    .param("detail", new SqlParameterValue(Types.NVARCHAR, l.basisDetail())).update();
        }
        c.carries.forEach((from2, amount) -> jdbc.sql("INSERT INTO acct.allocation_run_carry (run_id, from_run_id, amount) VALUES (:r, :f, :a)")
                .param("r", runId).param("f", from2).param("a", amount).update());
        var instance = workflow.start(new WorkflowApi.StartRequest(RUN_WORKFLOW, id.toString(), "Cost allocation " + r.code()
                + (stepNo == null ? "" : " (step " + stepNo + ")") + " · " + from + " to " + to + (scheduled ? " (scheduled)" : ""), c.pool, "PHP", r.fund(),
                r.sourceUnit(), Set.of()));
        jdbc.sql("UPDATE acct.allocation_run SET workflow_instance_id = :wf WHERE id = :id").param("wf", instance).param("id", runId).update();
        var after = new LinkedHashMap<String, Object>();
        after.put("pool", c.pool.toPlainString());
        after.put("from", from.toString());
        after.put("to", to.toString());
        if (c.carriedIn.signum() != 0) {
            after.put("carriedIn", c.carriedIn.toPlainString());
        }
        if (scheduled) {
            after.put("scheduled", true);
        }
        audit.record(AuditEntry.of(JournalService.MODULE, "allocation", "ALLOCATION_RUN_SUBMITTED").object("AllocationRun", id).transactionRef(r.code())
                .after(after).build());
        return id;
    }

    /**
     * Step-down allocation of a period: the rules in sequence order, each later step's pool including what the earlier
     * steps charged to it. With {@code save} each step is submitted for approval (a step with nothing to allocate, or
     * whose period is already allocated, is skipped and says why); otherwise it is a preview.
     */
    @Transactional
    public List<StepResult> stepDown(StepDownInput in, boolean save) {
        access.require(save ? MANAGE : READ);
        if (in.periodFrom() == null || in.periodTo() == null || in.periodTo().isBefore(in.periodFrom())) {
            throw new Errors.RuleViolation("INVALID_PERIOD", "Give the period to allocate: from and to dates, in order");
        }
        List<Rule> steps;
        if (in.ruleIds() == null || in.ruleIds().isEmpty()) {
            steps = jdbc.sql(RULE + " WHERE status = 'APPROVED' AND sequence_no IS NOT NULL AND basis <> 'VARIABLE'").query((rs, n) -> rule(rs)).list();
        } else {
            steps = in.ruleIds().stream().map(this::approvedRule).toList();
            for (var r : steps) {
                if (r.sequenceNo() == null) {
                    throw new Errors.RuleViolation("NO_SEQUENCE", r.code() + " has no step-down sequence number");
                }
                if (r.basis().equals("VARIABLE")) {
                    throw new Errors.RuleViolation("FIGURES_REQUIRED", r.code() + " needs figures for each run; prepare it on its own");
                }
            }
        }
        if (steps.isEmpty()) {
            throw new Errors.RuleViolation("NO_STEPS", "No approved rule has a step-down sequence number");
        }
        steps = steps.stream().sorted(Comparator.comparing(Rule::sequenceNo).thenComparing(Rule::code)).toList();
        var batch = UUID.randomUUID();
        var done = new ArrayList<Computed>();
        var out = new ArrayList<StepResult>();
        for (var r : steps) {
            try {
                if (save) {
                    var runId = prepare(r, in.periodFrom(), in.periodTo(), null, batch, r.sequenceNo(), false);
                    var v = run(runId);
                    out.add(new StepResult(r.publicId(), r.code(), r.name(), r.sequenceNo(), new Preview(r.publicId(), r.code(), r.name(), r.sequenceNo(),
                            v.periodFrom(), v.periodTo(), v.poolBalance(), v.carriedIn(), v.pool(), v.sources(), v.carries(), v.lines()), runId, null));
                } else {
                    var c = compute(r, in.periodFrom(), in.periodTo(), null, null, done);
                    done.add(c);
                    out.add(new StepResult(r.publicId(), r.code(), r.name(), r.sequenceNo(), preview(c, in.periodFrom(), in.periodTo()), null, null));
                }
            } catch (Errors.RuleViolation | Errors.Conflict e) {
                if (!e.code().equals("NOTHING_TO_ALLOCATE") && !e.code().equals("PERIOD_ALLOCATED")) {
                    throw e;
                }
                out.add(new StepResult(r.publicId(), r.code(), r.name(), r.sequenceNo(), null, null, e.getMessage()));
            }
        }
        if (save) {
            audit.record(AuditEntry.of(JournalService.MODULE, "allocation", "ALLOCATION_STEP_DOWN_SUBMITTED").object("AllocationBatch", batch)
                    .after(Map.of("from", in.periodFrom().toString(), "to", in.periodTo().toString(),
                            "runs", out.stream().filter(s -> s.runId() != null).count())).build());
        }
        return out;
    }

    @Transactional
    void completeRun(WorkflowEvents.InstanceCompleted e) {
        var id = UUID.fromString(e.documentRef());
        var row = jdbc.sql("""
                SELECT r.id, r.rule_id, r.period_from, r.period_to, r.pool_amount, r.status, COALESCE(r.pool_balance, r.pool_amount)
                FROM acct.allocation_run r WHERE r.public_id = :id""")
                .param("id", id).query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getObject(3, LocalDate.class),
                        rs.getObject(4, LocalDate.class), rs.getBigDecimal(5), rs.getString(6), rs.getBigDecimal(7)}).single();
        if (!"PENDING".equals(row[5])) {
            return;
        }
        var runId = (long) row[0];
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            decide("acct.allocation_run", runId, "REJECTED", e);
            audit.record(AuditEntry.of(JournalService.MODULE, "allocation", "ALLOCATION_RUN_REJECTED").object("AllocationRun", id).build());
            return;
        }
        var waiting = jdbc.sql("""
                SELECT TOP 1 ru.code FROM acct.allocation_run_carry c JOIN acct.allocation_run x ON x.id = c.from_run_id
                JOIN acct.allocation_rule ru ON ru.id = x.rule_id WHERE c.run_id = :r AND x.status = 'PENDING'""").param("r", runId).query(String.class)
                .optional();
        if (waiting.isPresent()) {
            throw new Errors.Conflict("EARLIER_STEP_PENDING", "This pool includes what " + waiting.get()
                    + " charges to it; approve that earlier step first");
        }
        var r = ruleById((long) row[1]);
        var from = (LocalDate) row[2];
        var to = (LocalDate) row[3];
        var pool = (BigDecimal) row[4];
        var balance = (BigDecimal) row[6];
        var now = poolBase(r, from, to, runId);
        if (now.compareTo(balance) != 0) {
            throw new Errors.Conflict("POOL_CHANGED", "The cost pool for " + from + " to " + to + " is now " + now.toPlainString()
                    + ", not the " + balance.toPlainString() + " this run was prepared from; reject it and prepare it again");
        }
        var sourceUnit = org.unit(r.sourceUnit()).orElseThrow().publicId();
        var text = "Cost allocation " + r.code() + " · " + from + " to " + to;
        var lines = new ArrayList<PostingApi.Line>();
        var byFund = new LinkedHashMap<String, BigDecimal>();
        jdbc.sql("SELECT org_unit_id, target_account, amount, fund_code FROM acct.allocation_run_line WHERE run_id = :r AND amount > 0 ORDER BY line_no")
                .param("r", runId).query((rs, n) -> {
                    var fund = rs.getString(4) == null ? r.fund() : rs.getString(4);
                    byFund.merge(fund, rs.getBigDecimal(3), BigDecimal::add);
                    return new PostingApi.Line(rs.getString(2), fund, org.unit(rs.getLong(1)).orElseThrow().publicId(), rs.getBigDecimal(3), null, text, null, null);
                }).list().forEach(lines::add);
        jdbc.sql("SELECT account_code, amount FROM acct.allocation_run_source WHERE run_id = :r AND amount > 0 ORDER BY line_no").param("r", runId)
                .query((rs, n) -> new PostingApi.Line(rs.getString(1), r.fund(), sourceUnit, null, rs.getBigDecimal(2), text, null, null)).list()
                .forEach(lines::add);
        // each fund balances: the pool's fund lends to the funds charged through the inter-fund (reciprocal) accounts
        for (var f : byFund.entrySet()) {
            if (f.getKey().equals(r.fund())) {
                continue;
            }
            if (r.interfundReceivable() == null || r.interfundPayable() == null) {
                throw new Errors.RuleViolation("INTERFUND_REQUIRED", "The rule charges another fund but names no inter-fund accounts");
            }
            var t = text + " · charged to " + f.getKey();
            lines.add(new PostingApi.Line(r.interfundReceivable(), r.fund(), sourceUnit, f.getValue(), null, t, null, null));
            lines.add(new PostingApi.Line(r.interfundPayable(), f.getKey(), sourceUnit, null, f.getValue(), t, null, null));
        }
        var posted = posting.post(new PostingApi.PostingRequest(JournalService.MODULE, "ALLOCATION_RUN", id.toString(), "POSTED", "alloc:" + id, to, to,
                false, text, lines)
                .approvedBy(e.initiatorUserId(), null, e.actorUserId(), clock.now()));
        var journalId = jdbc.sql("SELECT id FROM acct.journal WHERE public_id = :j").param("j", posted.journalId()).query(Long.class).single();
        jdbc.sql("UPDATE acct.allocation_run SET journal_id = :j WHERE id = :id").param("j", journalId).param("id", runId).update();
        decide("acct.allocation_run", runId, "POSTED", e);
        audit.record(AuditEntry.of(JournalService.MODULE, "allocation", "ALLOCATION_RUN_POSTED").object("AllocationRun", id).transactionRef(posted.journalNo())
                .after(Map.of("pool", pool.toPlainString(), "funds", byFund.size())).build());
    }

    // --- reversal ---

    /** Asks for the reversal of a posted run's journal, approved by someone else ({@value #REVERSE_WORKFLOW}). */
    @Transactional
    public RunView requestReversal(UUID runId, ReversalInput in) {
        access.require(MANAGE);
        var row = jdbc.sql("""
                SELECT x.id, x.status, x.reversal_requested_at, x.period_to, r.code, r.fund_code, r.source_unit_id, x.pool_amount
                FROM acct.allocation_run x JOIN acct.allocation_rule r ON r.id = x.rule_id WHERE x.public_id = :id""").param("id", runId)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getObject(3), rs.getObject(4, LocalDate.class), rs.getString(5),
                        rs.getString(6), rs.getLong(7), rs.getBigDecimal(8)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Allocation run " + runId));
        if (!"POSTED".equals(row[1])) {
            throw new Errors.Conflict("RUN_STATUS", "Only a posted run can be reversed");
        }
        if (row[2] != null) {
            throw new Errors.Conflict("REVERSAL_PENDING", "A reversal of this run is already waiting for approval");
        }
        if (in == null || in.reason() == null || in.reason().isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason for reversing the allocation");
        }
        var date = in.reversalDate() == null ? clock.today() : in.reversalDate();
        if (date.isBefore((LocalDate) row[3])) {
            throw new Errors.RuleViolation("REVERSAL_DATE", "The reversal cannot be dated before the run's journal (" + row[3] + ")");
        }
        jdbc.sql("""
                UPDATE acct.allocation_run SET reversal_reason = :why, reversal_date = :d, reversal_requested_by = :by, reversal_requested_at = :at
                WHERE id = :id""").param("why", abbreviate500(in.reason().trim())).param("d", date).param("by", currentUser.requireId())
                .param("at", utc(clock.now())).param("id", row[0]).update();
        workflow.start(new WorkflowApi.StartRequest(REVERSE_WORKFLOW, runId.toString(), "Reverse cost allocation " + row[4] + ": " + abbreviate(in.reason().trim()),
                (BigDecimal) row[7], "PHP", (String) row[5], (long) row[6], Set.of()));
        audit.record(AuditEntry.of(JournalService.MODULE, "allocation", "ALLOCATION_RUN_REVERSAL_REQUESTED").object("AllocationRun", runId)
                .transactionRef((String) row[4]).reason(in.reason().trim()).build());
        return run(runId);
    }

    @Transactional
    void completeReversal(WorkflowEvents.InstanceCompleted e) {
        var id = UUID.fromString(e.documentRef());
        var row = jdbc.sql("""
                SELECT x.status, j.public_id, x.reversal_date, x.reversal_reason, r.code FROM acct.allocation_run x
                JOIN acct.allocation_rule r ON r.id = x.rule_id LEFT JOIN acct.journal j ON j.id = x.journal_id WHERE x.public_id = :id""").param("id", id)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getObject(2, UUID.class), rs.getObject(3, LocalDate.class), rs.getString(4),
                        rs.getString(5)}).single();
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            jdbc.sql("""
                    UPDATE acct.allocation_run SET reversal_reason = NULL, reversal_date = NULL, reversal_requested_by = NULL, reversal_requested_at = NULL
                    WHERE public_id = :id""").param("id", id).update();
            audit.record(AuditEntry.of(JournalService.MODULE, "allocation", "ALLOCATION_RUN_REVERSAL_REJECTED").object("AllocationRun", id)
                    .reason(e.reason()).build());
            return;
        }
        if (!"POSTED".equals(row[0])) {
            return;
        }
        // the journal reversal marks the run REVERSED (onJournalReversed)
        posting.reverse((UUID) row[1], (LocalDate) row[2], "Reversal of cost allocation " + row[4] + ": " + row[3], JournalService.MODULE);
    }

    /** A run whose journal is reversed, by whatever path, is REVERSED: the period is free for a new run. */
    @EventListener
    void onJournalReversed(JournalReversedEvent e) {
        var runs = jdbc.sql("SELECT public_id FROM acct.allocation_run WHERE journal_id = :j AND status = 'POSTED'").param("j", e.originalJournalId())
                .query(UUID.class).list();
        for (var run : runs) {
            jdbc.sql("UPDATE acct.allocation_run SET status = 'REVERSED', reversal_journal_id = :rev, reversed_at = :at WHERE public_id = :id")
                    .param("rev", e.reversalJournalId()).param("at", utc(clock.now())).param("id", run).update();
            audit.record(AuditEntry.of(JournalService.MODULE, "allocation", "ALLOCATION_RUN_REVERSED").object("AllocationRun", run).build());
        }
    }

    // --- schedule ---

    /** Scheduled rules due for a month that has ended before {@code today}, oldest month first, in step-down order. */
    List<DueSchedule> dueSchedules(LocalDate today) {
        return jdbc.sql("""
                SELECT id, code, sequence_no, next_period, prepared_by FROM acct.allocation_rule
                WHERE status = 'APPROVED' AND schedule = 'MONTHLY' AND next_period IS NOT NULL AND EOMONTH(next_period) < :d
                ORDER BY next_period, CASE WHEN sequence_no IS NULL THEN 1 ELSE 0 END, sequence_no, code""").param("d", today)
                .query((rs, n) -> new DueSchedule(rs.getLong(1), rs.getString(2), (Integer) rs.getObject(3), rs.getObject(4, LocalDate.class),
                        rs.getLong(5))).list();
    }

    /**
     * Prepares a scheduled rule's run for {@code s.month()} as the rule's proposer and sends it for approval (never posts),
     * then moves the schedule to the next month. A month with nothing to allocate, or already allocated by hand, is
     * passed over. Any other refusal leaves the month due (it is retried on the next pass). @return the run, or empty.
     */
    @Transactional
    public Optional<UUID> prepareScheduled(DueSchedule s, UUID batchId) {
        access.require(MANAGE);
        var r = ruleById(s.ruleId());
        if (!r.status().equals("APPROVED")) {
            return Optional.empty();
        }
        var from = s.month();
        var to = from.plusMonths(1).minusDays(1);
        Optional<UUID> out;
        try {
            out = Optional.of(prepare(r, from, to, null, r.sequenceNo() == null ? null : batchId, r.sequenceNo(), true));
        } catch (Errors.RuleViolation | Errors.Conflict e) {
            if (!e.code().equals("NOTHING_TO_ALLOCATE") && !e.code().equals("PERIOD_ALLOCATED")) {
                throw e;
            }
            audit.record(AuditEntry.of(JournalService.MODULE, "allocation", "ALLOCATION_SCHEDULE_PASSED").object("AllocationRule", r.publicId())
                    .transactionRef(r.code()).reason(e.getMessage()).build());
            out = Optional.empty();
        }
        jdbc.sql("UPDATE acct.allocation_rule SET next_period = DATEADD(MONTH, 1, next_period) WHERE id = :id AND next_period = :m").param("id", r.id())
                .param("m", from).update();
        return out;
    }

    // --- lists ---

    public List<RunView> runs(UUID ruleId) {
        access.require(READ);
        var ids = ruleId == null
                ? jdbc.sql("SELECT TOP 500 public_id FROM acct.allocation_run ORDER BY period_to DESC, step_no, id DESC").query(UUID.class).list()
                : jdbc.sql("""
                        SELECT TOP 500 x.public_id FROM acct.allocation_run x JOIN acct.allocation_rule r ON r.id = x.rule_id
                        WHERE r.code = (SELECT code FROM acct.allocation_rule WHERE public_id = :rule) ORDER BY x.period_to DESC, x.id DESC""")
                        .param("rule", ruleId).query(UUID.class).list();
        return ids.stream().map(this::run).toList();
    }

    public RunView run(UUID id) {
        access.require(READ);
        var today = clock.today();
        var row = jdbc.sql("""
                SELECT x.id, r.public_id, r.code, r.name, r.basis, x.period_from, x.period_to, x.pool_amount, x.status, j.public_id, j.journal_no,
                       x.prepared_by, x.prepared_at, x.decided_by, x.decided_at, x.decision_reason, x.public_id, COALESCE(x.pool_balance, x.pool_amount),
                       COALESCE(x.carried_in, 0), x.batch_id, x.step_no, x.scheduled, x.reversal_reason, x.reversal_date, x.reversal_requested_by,
                       rj.journal_no, x.reversed_at, x.reversal_requested_at
                FROM acct.allocation_run x JOIN acct.allocation_rule r ON r.id = x.rule_id LEFT JOIN acct.journal j ON j.id = x.journal_id
                LEFT JOIN acct.journal rj ON rj.id = x.reversal_journal_id
                WHERE x.public_id = :id""").param("id", id).query((rs, n) -> {
                    var decidedBy = rs.getObject(14) == null ? null : rs.getLong(14);
                    var decidedAt = rs.getObject(15, LocalDateTime.class);
                    var reversedAt = rs.getObject(27, LocalDateTime.class);
                    var status = rs.getString(9);
                    return new Object[] {rs.getLong(1), new RunView(rs.getObject(17, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getObject(6, LocalDate.class), rs.getObject(7, LocalDate.class), rs.getBigDecimal(8),
                            rs.getBigDecimal(18), rs.getBigDecimal(19), status, rs.getObject(10, UUID.class), rs.getString(11), name(rs.getLong(12)),
                            rs.getObject(13, LocalDateTime.class).toInstant(ZoneOffset.UTC), name(decidedBy),
                            decidedAt == null ? null : decidedAt.toInstant(ZoneOffset.UTC), rs.getString(16), rs.getObject(20, UUID.class),
                            (Integer) rs.getObject(21), rs.getBoolean(22), "POSTED".equals(status) && rs.getObject(28) != null, rs.getString(23),
                            rs.getObject(24, LocalDate.class), name(rs.getObject(25) == null ? null : rs.getLong(25)), rs.getString(26),
                            reversedAt == null ? null : reversedAt.toInstant(ZoneOffset.UTC), List.of(), List.of(), List.of())};
                }).optional().orElseThrow(() -> new Errors.NotFound("Allocation run " + id));
        var v = (RunView) row[1];
        var runId = (long) row[0];
        var sources = jdbc.sql("SELECT line_no, account_code, balance, amount FROM acct.allocation_run_source WHERE run_id = :r ORDER BY line_no")
                .param("r", runId).query((rs, n) -> new SourceLine(rs.getInt(1), rs.getString(2), accountName(rs.getString(2), today), rs.getBigDecimal(3),
                        rs.getBigDecimal(4))).list();
        var carries = jdbc.sql("""
                SELECT x.public_id, ru.code, ru.name, c.amount FROM acct.allocation_run_carry c JOIN acct.allocation_run x ON x.id = c.from_run_id
                JOIN acct.allocation_rule ru ON ru.id = x.rule_id WHERE c.run_id = :r ORDER BY x.step_no, ru.code""").param("r", runId)
                .query((rs, n) -> new CarryView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getBigDecimal(4))).list();
        var lines = jdbc.sql("""
                SELECT line_no, org_unit_id, target_account, basis_value, share, amount, target_no, fund_code, dimension_unit_id, basis_detail
                FROM acct.allocation_run_line WHERE run_id = :r ORDER BY line_no""")
                .param("r", runId).query((rs, n) -> runLine(rs, today)).list();
        return new RunView(v.id(), v.ruleId(), v.ruleCode(), v.ruleName(), v.basis(), v.periodFrom(), v.periodTo(), v.pool(), v.poolBalance(), v.carriedIn(),
                v.status(), v.journalId(), v.journalNo(), v.preparedBy(), v.preparedAt(), v.decidedBy(), v.decidedAt(), v.decisionReason(), v.batchId(),
                v.stepNo(), v.scheduled(), v.reversalPending(), v.reversalReason(), v.reversalDate(), v.reversalRequestedBy(), v.reversalJournalNo(),
                v.reversedAt(), sources, carries, lines);
    }

    private RunLine runLine(java.sql.ResultSet rs, LocalDate today) throws java.sql.SQLException {
        var unit = org.unit(rs.getLong(2));
        var dim = rs.getObject(9) == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unit(rs.getLong(9));
        return new RunLine(rs.getInt(1), (Integer) rs.getObject(7), unit.map(OrgDirectory.UnitRef::publicId).orElse(null),
                unit.map(OrgDirectory.UnitRef::code).orElse(null), unit.map(OrgDirectory.UnitRef::name).orElse(null), rs.getString(3),
                accountName(rs.getString(3), today), rs.getString(8), dim.map(OrgDirectory.UnitRef::name).orElse(null), plain(rs.getBigDecimal(4)),
                rs.getString(10), percent(rs.getBigDecimal(5)), rs.getBigDecimal(6));
    }

    // --- report ---

    /** The allocation report: every line of the runs of a period (and rule), with basis, share and amount; rejected runs left out. */
    public Report report(LocalDate from, LocalDate to, String ruleCode) {
        access.require(READ);
        var today = clock.today();
        var f = from == null ? today.withDayOfYear(1) : from;
        var t = to == null ? today : to;
        if (t.isBefore(f)) {
            throw new Errors.RuleViolation("INVALID_PERIOD", "The report's dates must be in order");
        }
        var code = ruleCode == null || ruleCode.isBlank() ? null : ruleCode.trim().toUpperCase(Locale.ROOT);
        var rows = jdbc.sql("""
                SELECT x.public_id, r.code, r.name, r.basis, r.basis_label, r.statistic_id, x.period_from, x.period_to, x.status, j.journal_no, x.step_no,
                       l.line_no, l.org_unit_id, l.target_account, l.basis_value, l.share, l.amount, l.target_no, l.fund_code, l.dimension_unit_id,
                       l.basis_detail, r.basis_account
                FROM acct.allocation_run x JOIN acct.allocation_rule r ON r.id = x.rule_id JOIN acct.allocation_run_line l ON l.run_id = x.id
                LEFT JOIN acct.journal j ON j.id = x.journal_id
                WHERE x.status <> 'REJECTED' AND x.period_to >= :f AND x.period_from <= :t AND (:all = 1 OR r.code = :code)
                ORDER BY x.period_to, COALESCE(x.step_no, 9999), r.code, x.id, l.line_no""")
                .param("f", f).param("t", t).param("all", code == null ? 1 : 0).param("code", code == null ? "" : code).query((rs, n) -> {
                    var unit = org.unit(rs.getLong(13));
                    var dim = rs.getObject(20) == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unit(rs.getLong(20));
                    var stat = rs.getObject(6) == null ? Optional.<AllocationStatistics.Ref>empty() : statistics.byId(rs.getLong(6));
                    return new ReportRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                            basisName(rs.getString(4), rs.getString(5), stat.map(AllocationStatistics.Ref::name).orElse(null),
                                    accountName(rs.getString(22), today)),
                            rs.getObject(7, LocalDate.class), rs.getObject(8, LocalDate.class), statusName(rs.getString(9)), rs.getString(10),
                            (Integer) rs.getObject(11), rs.getInt(12), unit.map(OrgDirectory.UnitRef::code).orElse(null),
                            unit.map(OrgDirectory.UnitRef::name).orElse(null), dim.map(OrgDirectory.UnitRef::name).orElse(null), rs.getString(14),
                            accountName(rs.getString(14), today), rs.getString(19), plain(rs.getBigDecimal(15)), rs.getString(21),
                            percent(rs.getBigDecimal(16)), rs.getBigDecimal(17));
                }).list();
        var total = rows.stream().filter(r -> !r.status().equals("Reversed")).map(ReportRow::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Report(f, t, code, rows, total);
    }

    static String basisName(String basis, String label, String statistic, String account) {
        return switch (basis) {
            case "RATIO" -> "Standard ratio";
            case "VARIABLE" -> "Variable figures" + (label == null ? "" : ": " + label);
            case "CRITERIA" -> "Criterion account" + (account == null ? "" : ": " + account);
            case "STATISTIC" -> "Statistic" + (statistic == null ? "" : ": " + statistic);
            case "WEIGHTED" -> "Weighted criteria";
            default -> basis;
        };
    }

    static String statusName(String status) {
        return switch (status) {
            case "PENDING" -> "Waiting for approval";
            case "POSTED" -> "Posted";
            case "REVERSED" -> "Reversed";
            case "REJECTED" -> "Rejected";
            default -> status;
        };
    }

    static final List<String> REPORT_HEADERS = List.of("Rule", "Rule name", "Basis", "Period from", "Period to", "Status", "Journal", "Step", "Line",
            "Office code", "Office", "Dimension unit", "Account", "Account name", "Fund", "Basis figure", "How the basis is made up", "Share (%)", "Amount");

    static List<Object> reportCells(ReportRow r) {
        return java.util.Arrays.asList(r.ruleCode(), r.ruleName(), r.basis(), r.periodFrom(), r.periodTo(), r.status(), r.journalNo(), r.stepNo(), r.lineNo(),
                r.officeCode(), r.officeName(), r.dimensionName(), r.account(), r.accountName(), r.fundCode(), r.basisValue(), r.basisDetail(),
                r.sharePercent(), r.amount());
    }

    public String reportCsv(LocalDate from, LocalDate to, String rule) {
        var out = new StringBuilder(String.join(",", REPORT_HEADERS)).append('\n');
        for (var r : report(from, to, rule).rows()) {
            out.append(String.join(",", reportCells(r).stream().map(CostAllocationService::csvCell).toList())).append('\n');
        }
        return out.toString();
    }

    public byte[] reportXlsx(LocalDate from, LocalDate to, String rule) {
        var report = report(from, to, rule);
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(); var out = new java.io.ByteArrayOutputStream()) {
            var bold = wb.createFont();
            bold.setBold(true);
            var head = wb.createCellStyle();
            head.setFont(bold);
            var sheet = wb.createSheet("Cost allocation");
            sheet.createRow(0).createCell(0).setCellValue("Cost allocation report, " + report.from() + " to " + report.to()
                    + (report.rule() == null ? "" : " · rule " + report.rule()));
            sheet.getRow(0).getCell(0).setCellStyle(head);
            var h = sheet.createRow(2);
            for (int i = 0; i < REPORT_HEADERS.size(); i++) {
                h.createCell(i).setCellValue(REPORT_HEADERS.get(i));
                h.getCell(i).setCellStyle(head);
            }
            int n = 3;
            for (var r : report.rows()) {
                var row = sheet.createRow(n++);
                var c = reportCells(r);
                for (int i = 0; i < c.size(); i++) {
                    var val = c.get(i);
                    if (val instanceof BigDecimal d) {
                        row.createCell(i).setCellValue(d.doubleValue());
                    } else if (val instanceof Integer k) {
                        row.createCell(i).setCellValue(k);
                    } else {
                        row.createCell(i).setCellValue(val == null ? "" : val.toString());
                    }
                }
            }
            var totalRow = sheet.createRow(n);
            totalRow.createCell(0).setCellValue("Total allocated (runs not reversed)");
            totalRow.getCell(0).setCellStyle(head);
            totalRow.createCell(REPORT_HEADERS.size() - 1).setCellValue(report.total().doubleValue());
            for (int i = 0; i < REPORT_HEADERS.size(); i++) {
                sheet.autoSizeColumn(i);
            }
            wb.write(out);
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static String csvCell(Object v) {
        if (v == null) {
            return "";
        }
        var s = v instanceof BigDecimal d ? d.toPlainString() : v.toString();
        if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0 && !(v instanceof BigDecimal)) {
            s = "'" + s; // no formulas in a spreadsheet opened from the export
        }
        return s.contains(",") || s.contains("\"") || s.contains("\n") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    // --- computation ---

    /**
     * What a rule allocates for a period: the pool (with what earlier steps still waiting for approval, or previewed
     * before it in {@code earlier}, charged to it) and each office's basis, share and amount. {@code ownRunId}: the run
     * being approved, left out of the carry.
     */
    private Computed compute(Rule r, LocalDate from, LocalDate to, List<BigDecimal> figures, Long ownRunId, List<Computed> earlier) {
        if (from == null || to == null || to.isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_PERIOD", "Give the period to allocate: from and to dates, in order");
        }
        var c = new Computed();
        c.rule = r;
        var today = clock.today();
        // 1. the pool
        var accounts = poolAccounts(r.id());
        var balances = new LinkedHashMap<String, BigDecimal>();
        for (var a : accounts) {
            balances.put(a, balance(a, a, r.sourceUnit(), r.fund(), from, to));
        }
        if (r.sequenceNo() != null) {
            carry(r, from, to, ownRunId, accounts).forEach(cr -> {
                balances.merge(cr.account(), cr.amount(), BigDecimal::add);
                c.carriedIn = c.carriedIn.add(cr.amount());
                c.carries.merge(cr.runId(), cr.amount(), BigDecimal::add);
            });
            for (var e : earlier) {
                if (e.rule.sequenceNo() == null || e.rule.sequenceNo() >= r.sequenceNo()) {
                    continue;
                }
                var amount = BigDecimal.ZERO;
                for (int i = 0; i < e.slots.size(); i++) {
                    var s = e.slots.get(i);
                    if (s.unitId() == r.sourceUnit() && s.fund().equals(r.fund()) && accounts.contains(s.account())) {
                        balances.merge(s.account(), e.lines.get(i).amount(), BigDecimal::add);
                        amount = amount.add(e.lines.get(i).amount());
                    }
                }
                if (amount.signum() != 0) {
                    c.carriedIn = c.carriedIn.add(amount);
                    c.carryViews.add(new CarryView(null, e.rule.code(), e.rule.name(), amount));
                }
            }
            c.carries.forEach((runId, amount) -> jdbc.sql("""
                    SELECT x.public_id, ru.code, ru.name FROM acct.allocation_run x JOIN acct.allocation_rule ru ON ru.id = x.rule_id WHERE x.id = :id""")
                    .param("id", runId).query((rs, n) -> new CarryView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), amount)).list()
                    .forEach(c.carryViews::add));
        }
        var base = balances.values().stream().filter(b -> b.signum() > 0).reduce(BigDecimal.ZERO, BigDecimal::add);
        c.poolBalance = base;
        if (base.signum() <= 0) {
            throw new Errors.RuleViolation("NOTHING_TO_ALLOCATE", "The cost pool " + String.join(", ", accounts) + " has no debit balance to allocate for "
                    + from + " to " + to);
        }
        c.pool = switch (r.poolMode()) {
            case "FIXED" -> {
                var fixed = r.poolValue().setScale(2, RoundingMode.HALF_UP);
                if (fixed.compareTo(base) > 0) {
                    throw new Errors.RuleViolation("POOL_SHORT", "The rule allocates a fixed " + fixed.toPlainString() + " but the pool holds only "
                            + base.toPlainString() + " for " + from + " to " + to);
                }
                yield fixed;
            }
            case "PERCENT" -> base.multiply(r.poolValue()).divide(HUNDRED, 2, RoundingMode.HALF_UP);
            default -> base;
        };
        if (c.pool.signum() <= 0) {
            throw new Errors.RuleViolation("NOTHING_TO_ALLOCATE", "The share of the pool to allocate rounds to nothing for " + from + " to " + to);
        }
        var positive = new ArrayList<String>();
        var weights = new ArrayList<BigDecimal>();
        balances.forEach((a, b) -> {
            if (b.signum() > 0) {
                positive.add(a);
                weights.add(b);
            }
        });
        var credit = spread(c.pool, weights);
        int n = 1;
        for (var a : accounts) {
            var idx = positive.indexOf(a);
            c.sources.add(new SourceLine(n++, a, accountName(a, today), balances.get(a), idx < 0 ? BigDecimal.ZERO.setScale(2) : credit.get(idx)));
        }
        // 2. the offices charged
        var targets = targets(r.id());
        var twoLevel = r.basis().equals("RATIO") || r.basis().equals("VARIABLE");
        var slotsByTarget = new LinkedHashMap<Integer, List<Slot>>();
        var seen = new HashMap<String, Integer>();
        for (var t : targets) {
            var fund = t.fund() == null ? r.fund() : t.fund();
            var list = new ArrayList<Slot>();
            if (t.unitId() != null) {
                list.add(new Slot(t.lineNo(), t.unitId(), t.account(), fund, null, null));
            } else {
                var dim = org.unit(t.dimensionUnitId()).orElseThrow();
                var filter = dims.filter(dim.publicId(), to);
                filter.unitIds().stream().map(id -> org.unit(id)).flatMap(Optional::stream)
                        .sorted(Comparator.comparing(OrgDirectory.UnitRef::code))
                        .filter(u -> !(u.id() == r.sourceUnit() && fund.equals(r.fund()) && accounts.contains(t.account())))
                        .forEach(u -> list.add(new Slot(t.lineNo(), u.id(), t.account(), fund, dim.id(), dim.name())));
            }
            slotsByTarget.put(t.lineNo(), list);
        }
        // 3. the basis of each office (single level) or of each target with a spread over a dimension's offices (two levels)
        var slotWeight = new HashMap<Slot, BigDecimal>();
        var slotDetail = new HashMap<Slot, String>();
        var targetWeight = new LinkedHashMap<Integer, BigDecimal>();
        if (twoLevel) {
            List<BigDecimal> values = new ArrayList<>();
            if (r.basis().equals("RATIO")) {
                targets.forEach(t -> values.add(t.ratio()));
            } else {
                var f = figures == null ? List.<BigDecimal>of() : figures;
                if (f.size() != targets.size()) {
                    throw new Errors.RuleViolation("FIGURES_REQUIRED", "Give one figure for each of the " + targets.size() + " targets");
                }
                for (int i = 0; i < f.size(); i++) {
                    if (f.get(i) == null || f.get(i).signum() < 0 || f.get(i).stripTrailingZeros().scale() > 4) {
                        throw new Errors.RuleViolation("INVALID_FIGURE", "Target " + (i + 1) + ": a figure of zero or more, up to 4 decimals");
                    }
                    values.add(f.get(i));
                }
            }
            Map<Long, BigDecimal> spread = r.spreadStatisticId() == null ? Map.of() : statistics.valuesOn(r.spreadStatisticId(), to);
            var spreadName = r.spreadStatisticId() == null ? "" : statistics.byId(r.spreadStatisticId()).map(AllocationStatistics.Ref::name).orElse("");
            for (int i = 0; i < targets.size(); i++) {
                var t = targets.get(i);
                targetWeight.put(t.lineNo(), values.get(i));
                for (var s : slotsByTarget.get(t.lineNo())) {
                    if (t.unitId() != null) {
                        slotWeight.put(s, BigDecimal.ONE);
                    } else {
                        var v = spread.getOrDefault(s.unitId(), BigDecimal.ZERO);
                        slotWeight.put(s, v);
                        slotDetail.put(s, "Share of " + s.dimensionName() + " by " + spreadName + ": " + plain(v).toPlainString());
                    }
                }
            }
        } else {
            var all = slotsByTarget.values().stream().flatMap(List::stream).toList();
            switch (r.basis()) {
                case "STATISTIC" -> {
                    var v = statistics.valuesOn(r.statisticId(), to);
                    all.forEach(s -> slotWeight.put(s, v.getOrDefault(s.unitId(), BigDecimal.ZERO)));
                }
                case "CRITERIA" -> {
                    var cache = new HashMap<String, Map<Long, BigDecimal>>();
                    for (var s : all) {
                        var v = cache.computeIfAbsent(s.fund(), f -> balancesByUnit(r.basisAccount(), r.basisAccountTo(), f, from, to))
                                .getOrDefault(s.unitId(), BigDecimal.ZERO);
                        if (v.signum() < 0) {
                            throw new Errors.RuleViolation("NEGATIVE_CRITERION", "The criterion account " + r.basisAccount() + " has a credit balance at "
                                    + org.unit(s.unitId()).map(OrgDirectory.UnitRef::name).orElse("?") + " for the period");
                        }
                        slotWeight.put(s, v);
                    }
                }
                default -> weighted(r, all, from, to, slotWeight, slotDetail);
            }
            for (var t : targets) {
                targetWeight.put(t.lineNo(), slotsByTarget.get(t.lineNo()).stream().map(s -> slotWeight.getOrDefault(s, BigDecimal.ZERO))
                        .reduce(BigDecimal.ZERO, BigDecimal::add));
            }
        }
        // offices of a dimension with no figure take no share
        for (var t : targets) {
            if (t.dimensionUnitId() != null) {
                slotsByTarget.get(t.lineNo()).removeIf(s -> slotWeight.getOrDefault(s, BigDecimal.ZERO).signum() == 0);
                if (twoLevel && targetWeight.get(t.lineNo()).signum() > 0 && slotsByTarget.get(t.lineNo()).isEmpty()) {
                    throw new Errors.RuleViolation("NO_SPREAD_FIGURES", "Target " + t.lineNo() + ": no office under "
                            + org.unit(t.dimensionUnitId()).map(OrgDirectory.UnitRef::name).orElse("the unit") + " has a figure to share it by");
                }
            }
        }
        for (var e : slotsByTarget.values()) {
            for (var s : e) {
                var key = s.unitId() + "|" + s.account() + "|" + s.fund();
                var before = seen.putIfAbsent(key, s.targetNo());
                if (before != null) {
                    throw new Errors.RuleViolation("DUPLICATE_TARGET", org.unit(s.unitId()).map(OrgDirectory.UnitRef::name).orElse("An office")
                            + " is charged by targets " + before + " and " + s.targetNo() + " on the same account");
                }
            }
        }
        var total = targetWeight.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.signum() <= 0) {
            throw new Errors.RuleViolation("NO_BASIS", "The basis adds up to zero for the period; nothing can be shared");
        }
        // 4. amounts: to each target, then to the offices within it; each rounded to centavos, the difference on the largest
        var targetAmounts = spread(c.pool, new ArrayList<>(targetWeight.values()));
        var keys = new ArrayList<>(targetWeight.keySet());
        int lineNo = 1;
        for (int i = 0; i < keys.size(); i++) {
            var t = targets.get(i);
            var tw = targetWeight.get(keys.get(i));
            var slots = slotsByTarget.get(keys.get(i));
            if (slots.isEmpty()) {
                continue;
            }
            var within = slots.stream().map(s -> slotWeight.getOrDefault(s, BigDecimal.ZERO)).toList();
            var withinTotal = within.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            var amounts = withinTotal.signum() == 0 ? slots.stream().map(s -> BigDecimal.ZERO.setScale(2)).toList() : spread(targetAmounts.get(i), within);
            for (int k = 0; k < slots.size(); k++) {
                var s = slots.get(k);
                var share = withinTotal.signum() == 0 ? BigDecimal.ZERO
                        : tw.multiply(within.get(k)).divide(total.multiply(withinTotal), 10, RoundingMode.HALF_UP);
                BigDecimal basisValue;
                if (twoLevel) {
                    basisValue = t.unitId() != null ? tw : within.get(k);
                } else {
                    basisValue = within.get(k);
                }
                var detail = slotDetail.get(s);
                if (twoLevel && t.dimensionUnitId() != null) {
                    detail = s.dimensionName() + " takes " + percent(tw.divide(total, 10, RoundingMode.HALF_UP)).toPlainString() + "%; "
                            + (detail == null ? "" : detail);
                } else if (!twoLevel && t.dimensionUnitId() != null && detail == null) {
                    detail = "An office under " + s.dimensionName();
                }
                var unit = org.unit(s.unitId());
                c.slots.add(s);
                c.shares.add(share);
                c.lines.add(new RunLine(lineNo++, s.targetNo(), unit.map(OrgDirectory.UnitRef::publicId).orElse(null),
                        unit.map(OrgDirectory.UnitRef::code).orElse(null), unit.map(OrgDirectory.UnitRef::name).orElse(null), s.account(),
                        accountName(s.account(), today), s.fund(), s.dimensionName(), plain(basisValue.setScale(4, RoundingMode.HALF_UP)),
                        detail == null ? null : abbreviate400(detail), percent(share), amounts.get(k)));
            }
        }
        return c;
    }

    /** WEIGHTED: an office's basis is the weighted sum, in percent, of its share of each criterion over all offices charged. */
    private void weighted(Rule r, List<Slot> all, LocalDate from, LocalDate to, Map<Slot, BigDecimal> weight, Map<Slot, String> detail) {
        var composite = new HashMap<Slot, BigDecimal>();
        var parts = new HashMap<Slot, List<String>>();
        for (var cr : criteria(r.id())) {
            var values = new HashMap<Slot, BigDecimal>();
            String label;
            if (cr.kind().equals("STATISTIC")) {
                var ref = statistics.byId(cr.statisticId()).orElseThrow();
                label = ref.name();
                var v = statistics.valuesOn(cr.statisticId(), to);
                all.forEach(s -> values.put(s, v.getOrDefault(s.unitId(), BigDecimal.ZERO)));
            } else {
                label = accountName(cr.accountFrom(), clock.today()) + (cr.accountTo() == null ? "" : " to " + accountName(cr.accountTo(), clock.today()));
                var cache = new HashMap<String, Map<Long, BigDecimal>>();
                for (var s : all) {
                    var v = cache.computeIfAbsent(s.fund(), f -> balancesByUnit(cr.accountFrom(), cr.accountTo(), f, from, to)).getOrDefault(s.unitId(),
                            BigDecimal.ZERO);
                    if (v.signum() < 0) {
                        throw new Errors.RuleViolation("NEGATIVE_CRITERION", "Criterion " + cr.lineNo() + " has a credit balance at "
                                + org.unit(s.unitId()).map(OrgDirectory.UnitRef::name).orElse("?") + " for the period");
                    }
                    values.put(s, v);
                }
            }
            var total = values.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            if (total.signum() <= 0) {
                throw new Errors.RuleViolation("NO_BASIS", "Criterion " + cr.lineNo() + " (" + label + ") adds up to zero for the period");
            }
            for (var s : all) {
                var v = values.get(s);
                composite.merge(s, cr.weight().multiply(v).divide(total, 12, RoundingMode.HALF_UP), BigDecimal::add);
                parts.computeIfAbsent(s, k -> new ArrayList<>()).add(label + " " + plain(v).toPlainString() + " of " + plain(total).toPlainString()
                        + " (weight " + plain(cr.weight()).toPlainString() + "%)");
            }
        }
        for (var s : all) {
            weight.put(s, composite.getOrDefault(s, BigDecimal.ZERO));
            detail.put(s, String.join(" · ", parts.getOrDefault(s, List.of())));
        }
    }

    /** Spreads {@code amount} over {@code weights}: rounded to centavos, the rounding difference on the (first) largest weight. */
    static List<BigDecimal> spread(BigDecimal amount, List<BigDecimal> weights) {
        var total = weights.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        var out = new ArrayList<BigDecimal>();
        if (total.signum() == 0) {
            weights.forEach(w -> out.add(BigDecimal.ZERO.setScale(2)));
            return out;
        }
        var largest = 0;
        for (int i = 0; i < weights.size(); i++) {
            out.add(amount.multiply(weights.get(i)).divide(total, 2, RoundingMode.HALF_UP));
            if (weights.get(i).compareTo(weights.get(largest)) > 0) {
                largest = i;
            }
        }
        var diff = amount.subtract(out.stream().reduce(BigDecimal.ZERO, BigDecimal::add));
        out.set(largest, out.get(largest).add(diff));
        return out;
    }

    private record Carry(long runId, String account, BigDecimal amount) {
    }

    /** What runs of earlier steps of the same period, still waiting for approval, charged to the rule's pool. */
    private List<Carry> carry(Rule r, LocalDate from, LocalDate to, Long ownRunId, List<String> accounts) {
        return jdbc.sql("""
                SELECT x.id, l.target_account, SUM(l.amount) FROM acct.allocation_run_line l JOIN acct.allocation_run x ON x.id = l.run_id
                JOIN acct.allocation_rule ru ON ru.id = x.rule_id
                WHERE x.status = 'PENDING' AND x.period_from = :f AND x.period_to = :t AND ru.sequence_no < :seq AND ru.code <> :code
                  AND l.org_unit_id = :u AND COALESCE(l.fund_code, ru.fund_code) = :fund AND l.target_account IN (:accts) AND x.id <> :own
                GROUP BY x.id, l.target_account ORDER BY x.id""").param("f", from).param("t", to).param("seq", r.sequenceNo()).param("code", r.code())
                .param("u", r.sourceUnit()).param("fund", r.fund()).param("accts", accounts).param("own", ownRunId == null ? -1L : ownRunId)
                .query((rs, n) -> new Carry(rs.getLong(1), rs.getString(2), rs.getBigDecimal(3))).list();
    }

    /** The pool's base (sum of the accounts' positive balances, with what is carried in) as it stands now. */
    private BigDecimal poolBase(Rule r, LocalDate from, LocalDate to, Long ownRunId) {
        var accounts = poolAccounts(r.id());
        var balances = new LinkedHashMap<String, BigDecimal>();
        for (var a : accounts) {
            balances.put(a, balance(a, a, r.sourceUnit(), r.fund(), from, to));
        }
        if (r.sequenceNo() != null) {
            carry(r, from, to, ownRunId, accounts).forEach(cr -> balances.merge(cr.account(), cr.amount(), BigDecimal::add));
        }
        return balances.values().stream().filter(b -> b.signum() > 0).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Net debit of an account (or the range {@code from}–{@code to}) at an office, in a fund, over the period, from posted journals. */
    private BigDecimal balance(String accountFrom, String accountTo, long unitId, String fund, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(l.debit - l.credit), 0) FROM acct.journal_line l
                JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE a.code BETWEEN :a AND :b AND l.org_unit_id = :u AND l.fund_code = :f AND j.status IN ('POSTED', 'REVERSED')
                  AND j.posting_date BETWEEN :from AND :to""")
                .param("a", accountFrom).param("b", accountTo == null ? accountFrom : accountTo).param("u", unitId).param("f", fund).param("from", from)
                .param("to", to).query(BigDecimal.class).single().setScale(2, RoundingMode.HALF_UP);
    }

    /** Net debit of an account (or range) over the period, by office, in a fund. */
    private Map<Long, BigDecimal> balancesByUnit(String accountFrom, String accountTo, String fund, LocalDate from, LocalDate to) {
        var out = new HashMap<Long, BigDecimal>();
        jdbc.sql("""
                SELECT l.org_unit_id, SUM(l.debit - l.credit) FROM acct.journal_line l
                JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE a.code BETWEEN :a AND :b AND l.fund_code = :f AND j.status IN ('POSTED', 'REVERSED') AND j.posting_date BETWEEN :from AND :to
                GROUP BY l.org_unit_id""")
                .param("a", accountFrom).param("b", accountTo == null ? accountFrom : accountTo).param("f", fund).param("from", from).param("to", to)
                .query((rs, n) -> Map.entry(rs.getLong(1), rs.getBigDecimal(2).setScale(2, RoundingMode.HALF_UP))).list()
                .forEach(e -> out.put(e.getKey(), e.getValue()));
        return out;
    }

    private Rule approvedRule(UUID id) {
        var r = id == null ? null : jdbc.sql(RULE + " WHERE public_id = :id").param("id", id).query((rs, n) -> rule(rs)).optional().orElse(null);
        if (r == null || !r.status().equals("APPROVED")) {
            throw new Errors.RuleViolation("RULE_NOT_APPROVED", "Choose an approved allocation rule");
        }
        return r;
    }

    private Rule ruleById(long id) {
        return jdbc.sql(RULE + " WHERE id = :id").param("id", id).query((rs, n) -> rule(rs)).single();
    }

    private static final String RULE = """
            SELECT id, public_id, code, name, fund_code, source_account, source_unit_id, basis, basis_account, basis_account_to, basis_label, statistic_id,
                   spread_statistic_id, pool_mode, pool_value, interfund_receivable, interfund_payable, sequence_no, status
            FROM acct.allocation_rule""";

    private static Rule rule(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Rule(rs.getLong(1), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getLong(7),
                rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11), rs.getObject(12) == null ? null : rs.getLong(12),
                rs.getObject(13) == null ? null : rs.getLong(13), rs.getString(14), rs.getBigDecimal(15), rs.getString(16), rs.getString(17),
                (Integer) rs.getObject(18), rs.getString(19));
    }

    private List<Target> targets(long ruleId) {
        return jdbc.sql("""
                SELECT line_no, org_unit_id, dimension_unit_id, target_account, ratio, fund_code FROM acct.allocation_target WHERE rule_id = :r ORDER BY line_no""")
                .param("r", ruleId).query((rs, n) -> new Target(rs.getInt(1), rs.getObject(2) == null ? null : rs.getLong(2),
                        rs.getObject(3) == null ? null : rs.getLong(3), rs.getString(4), rs.getBigDecimal(5), rs.getString(6))).list();
    }

    private List<Criterion> criteria(long ruleId) {
        return jdbc.sql("SELECT line_no, kind, statistic_id, account_from, account_to, weight FROM acct.allocation_criterion WHERE rule_id = :r ORDER BY line_no")
                .param("r", ruleId).query((rs, n) -> new Criterion(rs.getInt(1), rs.getString(2), rs.getObject(3) == null ? null : rs.getLong(3),
                        rs.getString(4), rs.getString(5), rs.getBigDecimal(6))).list();
    }

    private List<String> poolAccounts(long ruleId) {
        return jdbc.sql("SELECT account_code FROM acct.allocation_pool_account WHERE rule_id = :r ORDER BY line_no").param("r", ruleId).query(String.class)
                .list();
    }

    private String detailAccount(String code, LocalDate date, String what) {
        var c = code == null ? "" : code.trim();
        var a = chart.account(c, date);
        if (a.isEmpty() || !a.get().postable() || !a.get().active()) {
            throw new Errors.RuleViolation("INVALID_ACCOUNT", what + ": account " + code + " must be an active detail account");
        }
        return a.get().code();
    }

    private String accountName(String code, LocalDate date) {
        return code == null ? null : chart.account(code, date).map(ChartApi.AccountRef::name).orElse(null);
    }

    private void decide(String table, long id, String status, WorkflowEvents.InstanceCompleted e) {
        jdbc.sql("UPDATE " + table + " SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :why WHERE id = :id")
                .param("s", status).param("by", new SqlParameterValue(Types.BIGINT, e.actorUserId())).param("at", utc(clock.now()))
                .param("why", new SqlParameterValue(Types.NVARCHAR, e.reason() == null ? null : abbreviate500(e.reason()))).param("id", id).update();
    }

    private static BigDecimal percent(BigDecimal share) {
        return plain(share.multiply(HUNDRED).setScale(4, RoundingMode.HALF_UP));
    }

    /** Without trailing zeros, but never in exponent form (100, not 1E+2). */
    static BigDecimal plain(BigDecimal v) {
        var s = v.stripTrailingZeros();
        return s.scale() < 0 ? s.setScale(0) : s;
    }

    private static String abbreviate(String s) {
        return s.length() <= 80 ? s : s.substring(0, 79) + "…";
    }

    private static String abbreviate400(String s) {
        return s.length() <= 400 ? s : s.substring(0, 399) + "…";
    }

    private static String abbreviate500(String s) {
        return s.length() <= 500 ? s : s.substring(0, 500);
    }

    private static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    private String name(Long userId) {
        return userId == null ? null : users.find(userId).map(UserDirectory.UserRef::displayName).orElse("#" + userId);
    }
}
