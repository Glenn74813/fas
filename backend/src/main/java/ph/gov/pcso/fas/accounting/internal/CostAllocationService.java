package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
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
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Cost allocation (TOR 1.15, 2.1.15). A rule names a cost pool (an account at an org unit, in a fund) and the target
 * org units and accounts it is spread over, by one of three bases:
 * <ul>
 * <li><b>RATIO</b> (standard ratio): each target's fixed share in percent, adding up to 100;</li>
 * <li><b>VARIABLE</b> (variable figures): a figure per target entered for each run, e.g. headcount or floor area;</li>
 * <li><b>CRITERIA</b> (user-defined criterion): each target's balance of a basis account over the period, e.g. its
 * salaries.</li>
 * </ul>
 * Rules are approved by someone other than the one who proposed them ({@value #RULE_WORKFLOW}); a rule is changed by
 * proposing a replacement with the same code. A run allocates the pool's net debit over a period: shares are rounded to
 * centavos and the rounding difference goes to the largest share. It is approved by someone else
 * ({@value #RUN_WORKFLOW}) and then posts one journal crediting the pool and debiting the targets. A rule allocates a
 * period once; approval is refused if the pool changed after the run was prepared.
 */
@Service
class CostAllocationService {

    static final String READ = "acct:alloc:read";
    static final String MANAGE = "acct:alloc:manage";
    static final String RULE_WORKFLOW = "ACCT_ALLOC_RULE";
    static final String RUN_WORKFLOW = "ACCT_ALLOC_RUN";
    static final Set<String> BASES = Set.of("RATIO", "VARIABLE", "CRITERIA");
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final JdbcClient jdbc;
    private final ChartApi chart;
    private final OrgDirectory org;
    private final PostingApi posting;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    CostAllocationService(JdbcClient jdbc, ChartApi chart, OrgDirectory org, PostingApi posting, WorkflowApi workflow, AccessGuard access,
            CurrentUser currentUser, UserDirectory users, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.chart = chart;
        this.org = org;
        this.posting = posting;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    record TargetInput(UUID orgUnitId, String targetAccount, BigDecimal ratio) {
    }

    /** {@code basisLabel}: what the variable figures are (e.g. "Headcount"); required for VARIABLE. */
    record RuleInput(String code, String name, String fundCode, String sourceAccount, UUID sourceUnitId, String basis, String basisAccount,
            String basisLabel, List<TargetInput> targets) {
    }

    record TargetView(int lineNo, UUID orgUnitId, String orgUnitCode, String orgUnitName, String targetAccount, String targetAccountName,
            BigDecimal ratio) {
    }

    record RuleView(UUID id, String code, String name, String fundCode, String sourceAccount, String sourceAccountName, UUID sourceUnitId,
            String sourceUnitCode, String basis, String basisAccount, String basisLabel, String status, boolean replacement, String preparedBy,
            Instant preparedAt, String decidedBy, Instant decidedAt, String decisionReason, List<TargetView> targets) {
    }

    /** {@code figures}: for a VARIABLE rule, one figure per target in the rule's order. */
    record RunInput(UUID ruleId, LocalDate periodFrom, LocalDate periodTo, List<BigDecimal> figures) {
    }

    record RunLine(int lineNo, UUID orgUnitId, String orgUnitCode, String targetAccount, BigDecimal basisValue, BigDecimal sharePercent,
            BigDecimal amount) {
    }

    record Preview(UUID ruleId, String ruleCode, LocalDate periodFrom, LocalDate periodTo, BigDecimal pool, List<RunLine> lines) {
    }

    record RunView(UUID id, UUID ruleId, String ruleCode, String ruleName, String basis, LocalDate periodFrom, LocalDate periodTo, BigDecimal pool,
            String status, UUID journalId, String journalNo, String preparedBy, Instant preparedAt, String decidedBy, Instant decidedAt,
            String decisionReason, List<RunLine> lines) {
    }

    private record Rule(long id, UUID publicId, String code, String fund, String sourceAccount, long sourceUnit, String basis, String basisAccount,
            String status) {
    }

    private record Target(int lineNo, long unitId, String account, BigDecimal ratio) {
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
            throw new Errors.RuleViolation("INVALID_BASIS", "Standard ratio, variable figures or a criterion account");
        }
        var source = detailAccount(in.sourceAccount(), today, "The cost pool");
        var sourceUnit = in.sourceUnitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(in.sourceUnitId(), today);
        if (sourceUnit.isEmpty()) {
            throw new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "Choose the org unit that holds the cost pool");
        }
        var basisAccount = basis.equals("CRITERIA") ? detailAccount(in.basisAccount(), today, "The criterion") : null;
        var label = in.basisLabel() == null || in.basisLabel().isBlank() ? null : in.basisLabel().trim();
        if (basis.equals("VARIABLE") && (label == null || label.length() > 100)) {
            throw new Errors.RuleViolation("REQUIRED", "Say what the variable figures are, e.g. Headcount or Floor area (up to 100 characters)");
        }
        var targets = in.targets() == null ? List.<TargetInput>of() : in.targets();
        if (targets.isEmpty() || targets.size() > 200) {
            throw new Errors.RuleViolation("INVALID_TARGETS", "Name 1 to 200 targets");
        }
        var seen = new HashSet<String>();
        var resolved = new ArrayList<Target>();
        var total = BigDecimal.ZERO;
        for (int i = 0; i < targets.size(); i++) {
            var t = targets.get(i);
            var unit = t.orgUnitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(t.orgUnitId(), today);
            if (unit.isEmpty()) {
                throw new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "Target " + (i + 1) + ": choose an existing org unit");
            }
            var account = detailAccount(t.targetAccount(), today, "Target " + (i + 1));
            if (account.equals(source) && unit.get().id() == sourceUnit.get().id()) {
                throw new Errors.RuleViolation("TARGET_IS_POOL", "Target " + (i + 1) + " is the cost pool itself");
            }
            if (!seen.add(unit.get().id() + "|" + account)) {
                throw new Errors.RuleViolation("DUPLICATE_TARGET", "Target " + (i + 1) + " repeats an org unit and account");
            }
            BigDecimal ratio = null;
            if (basis.equals("RATIO")) {
                if (t.ratio() == null || t.ratio().signum() <= 0 || t.ratio().compareTo(HUNDRED) > 0 || t.ratio().stripTrailingZeros().scale() > 4) {
                    throw new Errors.RuleViolation("INVALID_RATIO", "Target " + (i + 1) + ": a share in percent, more than 0, up to 4 decimals");
                }
                ratio = t.ratio();
                total = total.add(ratio);
            }
            resolved.add(new Target(i + 1, unit.get().id(), account, ratio));
        }
        if (basis.equals("RATIO") && total.compareTo(HUNDRED) != 0) {
            throw new Errors.RuleViolation("RATIOS_NOT_100", "The shares add up to " + total.stripTrailingZeros().toPlainString() + "%, not 100%");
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
                                                  status, replaces_id, prepared_by, prepared_at)
                VALUES (:id, :code, :name, :fund, :src, :unit, :basis, :ba, :bl, 'PENDING', :rep, :by, :at)""")
                .param("id", id).param("code", code).param("name", in.name().trim()).param("fund", fund).param("src", source)
                .param("unit", sourceUnit.get().id()).param("basis", basis).param("ba", new SqlParameterValue(Types.NVARCHAR, basisAccount))
                .param("bl", new SqlParameterValue(Types.NVARCHAR, label)).param("rep", new SqlParameterValue(Types.BIGINT, replaces))
                .param("by", currentUser.requireId()).param("at", utc(clock.now())).update();
        var ruleId = jdbc.sql("SELECT id FROM acct.allocation_rule WHERE public_id = :id").param("id", id).query(Long.class).single();
        for (var t : resolved) {
            jdbc.sql("INSERT INTO acct.allocation_target (rule_id, line_no, org_unit_id, target_account, ratio) VALUES (:r, :n, :u, :a, :ratio)")
                    .param("r", ruleId).param("n", t.lineNo()).param("u", t.unitId()).param("a", t.account())
                    .param("ratio", new SqlParameterValue(Types.DECIMAL, t.ratio())).update();
        }
        workflow.start(new WorkflowApi.StartRequest(RULE_WORKFLOW, id.toString(), (replaces == null ? "Cost allocation rule " : "Replacement of allocation rule ")
                + code + ": " + abbreviate(in.name().trim()), null, null, fund, sourceUnit.get().id(), Set.of()));
        audit.record(AuditEntry.of(JournalService.MODULE, "allocation", replaces == null ? "ALLOCATION_RULE_PROPOSED" : "ALLOCATION_RULE_REPLACEMENT_PROPOSED")
                .object("AllocationRule", id).transactionRef(code)
                .after(Map.of("basis", basis, "sourceAccount", source, "targets", resolved.size())).build());
        return rule(id);
    }

    @Transactional
    void completeRule(WorkflowEvents.InstanceCompleted e) {
        var id = UUID.fromString(e.documentRef());
        var r = jdbc.sql("SELECT id, replaces_id, status, code FROM acct.allocation_rule WHERE public_id = :id").param("id", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getObject(2), rs.getString(3), rs.getString(4)}).single();
        if (!"PENDING".equals(r[2])) {
            return;
        }
        var approved = e.outcome() == WorkflowEvents.Outcome.APPROVED;
        if (approved && r[1] != null) {
            jdbc.sql("UPDATE acct.allocation_rule SET status = 'SUPERSEDED' WHERE id = :id AND status = 'APPROVED'").param("id", r[1]).update();
        }
        decide("acct.allocation_rule", (long) r[0], approved ? "APPROVED" : "REJECTED", e);
        audit.record(AuditEntry.of(JournalService.MODULE, "allocation", approved ? "ALLOCATION_RULE_APPROVED" : "ALLOCATION_RULE_REJECTED")
                .object("AllocationRule", id).transactionRef((String) r[3]).build());
    }

    public List<RuleView> rules() {
        access.require(READ);
        return jdbc.sql("SELECT public_id FROM acct.allocation_rule ORDER BY code, CASE status WHEN 'APPROVED' THEN 0 WHEN 'PENDING' THEN 1 ELSE 2 END, id DESC")
                .query(UUID.class).list().stream().map(this::rule).toList();
    }

    public RuleView rule(UUID id) {
        access.require(READ);
        var today = clock.today();
        var row = jdbc.sql("""
                SELECT id, public_id, code, name, fund_code, source_account, source_unit_id, basis, basis_account, basis_label, status, replaces_id,
                       prepared_by, prepared_at, decided_by, decided_at, decision_reason
                FROM acct.allocation_rule WHERE public_id = :id""").param("id", id).query((rs, n) -> {
                    var unit = org.unit(rs.getLong(7));
                    var decidedBy = rs.getObject(15) == null ? null : rs.getLong(15);
                    var decidedAt = rs.getObject(16, LocalDateTime.class);
                    return new Object[] {rs.getLong(1), new RuleView(rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getString(5),
                            rs.getString(6), accountName(rs.getString(6), today), unit.map(OrgDirectory.UnitRef::publicId).orElse(null),
                            unit.map(OrgDirectory.UnitRef::code).orElse(null), rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11),
                            rs.getObject(12) != null, name(rs.getLong(13)), rs.getObject(14, LocalDateTime.class).toInstant(ZoneOffset.UTC), name(decidedBy),
                            decidedAt == null ? null : decidedAt.toInstant(ZoneOffset.UTC), rs.getString(17), List.of())};
                }).optional().orElseThrow(() -> new Errors.NotFound("Allocation rule " + id));
        var v = (RuleView) row[1];
        var targets = targets((long) row[0]).stream().map(t -> {
            var unit = org.unit(t.unitId());
            return new TargetView(t.lineNo(), unit.map(OrgDirectory.UnitRef::publicId).orElse(null), unit.map(OrgDirectory.UnitRef::code).orElse(null),
                    unit.map(OrgDirectory.UnitRef::name).orElse(null), t.account(), accountName(t.account(), today),
                    t.ratio() == null ? null : plain(t.ratio()));
        }).toList();
        return new RuleView(v.id(), v.code(), v.name(), v.fundCode(), v.sourceAccount(), v.sourceAccountName(), v.sourceUnitId(), v.sourceUnitCode(),
                v.basis(), v.basisAccount(), v.basisLabel(), v.status(), v.replacement(), v.preparedBy(), v.preparedAt(), v.decidedBy(), v.decidedAt(),
                v.decisionReason(), targets);
    }

    // --- runs ---

    public Preview preview(RunInput in) {
        access.require(READ);
        var r = approvedRule(in.ruleId());
        var p = compute(r, in);
        return new Preview(r.publicId(), r.code(), in.periodFrom(), in.periodTo(), p.pool, p.lines);
    }

    @Transactional
    public RunView submit(RunInput in) {
        access.require(MANAGE);
        var r = approvedRule(in.ruleId());
        if (in.periodFrom() == null || in.periodTo() == null || in.periodTo().isBefore(in.periodFrom())) {
            throw new Errors.RuleViolation("INVALID_PERIOD", "Give the period to allocate: from and to dates, in order");
        }
        var taken = jdbc.sql("""
                SELECT COUNT(*) FROM acct.allocation_run WHERE rule_id = :r AND status IN ('PENDING', 'POSTED')
                  AND period_from <= :t AND period_to >= :f""").param("r", r.id()).param("f", in.periodFrom()).param("t", in.periodTo())
                .query(Long.class).single();
        if (taken > 0) {
            throw new Errors.Conflict("PERIOD_ALLOCATED", r.code() + " already has a run waiting or posted for a period overlapping "
                    + in.periodFrom() + " to " + in.periodTo());
        }
        var p = compute(r, in);
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO acct.allocation_run (public_id, rule_id, period_from, period_to, pool_amount, status, prepared_by, prepared_at)
                VALUES (:id, :r, :f, :t, :pool, 'PENDING', :by, :at)""")
                .param("id", id).param("r", r.id()).param("f", in.periodFrom()).param("t", in.periodTo()).param("pool", p.pool)
                .param("by", currentUser.requireId()).param("at", utc(clock.now())).update();
        var runId = jdbc.sql("SELECT id FROM acct.allocation_run WHERE public_id = :id").param("id", id).query(Long.class).single();
        var targets = targets(r.id());
        for (int i = 0; i < p.lines.size(); i++) {
            var l = p.lines.get(i);
            jdbc.sql("""
                    INSERT INTO acct.allocation_run_line (run_id, line_no, org_unit_id, target_account, basis_value, share, amount)
                    VALUES (:run, :n, :u, :a, :b, :s, :amt)""").param("run", runId).param("n", l.lineNo()).param("u", targets.get(i).unitId())
                    .param("a", l.targetAccount()).param("b", l.basisValue()).param("s", p.shares.get(i)).param("amt", l.amount()).update();
        }
        var instance = workflow.start(new WorkflowApi.StartRequest(RUN_WORKFLOW, id.toString(), "Cost allocation " + r.code() + " · "
                + in.periodFrom() + " to " + in.periodTo(), p.pool, "PHP", r.fund(), r.sourceUnit(), Set.of()));
        jdbc.sql("UPDATE acct.allocation_run SET workflow_instance_id = :wf WHERE id = :id").param("wf", instance).param("id", runId).update();
        audit.record(AuditEntry.of(JournalService.MODULE, "allocation", "ALLOCATION_RUN_SUBMITTED").object("AllocationRun", id).transactionRef(r.code())
                .after(Map.of("pool", p.pool.toPlainString(), "from", in.periodFrom().toString(), "to", in.periodTo().toString())).build());
        return run(id);
    }

    @Transactional
    void completeRun(WorkflowEvents.InstanceCompleted e) {
        var id = UUID.fromString(e.documentRef());
        var row = jdbc.sql("""
                SELECT r.id, r.rule_id, r.period_from, r.period_to, r.pool_amount, r.status FROM acct.allocation_run r WHERE r.public_id = :id""")
                .param("id", id).query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getObject(3, LocalDate.class),
                        rs.getObject(4, LocalDate.class), rs.getBigDecimal(5), rs.getString(6)}).single();
        if (!"PENDING".equals(row[5])) {
            return;
        }
        var runId = (long) row[0];
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            decide("acct.allocation_run", runId, "REJECTED", e);
            audit.record(AuditEntry.of(JournalService.MODULE, "allocation", "ALLOCATION_RUN_REJECTED").object("AllocationRun", id).build());
            return;
        }
        var r = ruleById((long) row[1]);
        var from = (LocalDate) row[2];
        var to = (LocalDate) row[3];
        var pool = (BigDecimal) row[4];
        var now = pool(r, from, to);
        if (now.compareTo(pool) != 0) {
            throw new Errors.Conflict("POOL_CHANGED", "The cost pool for " + from + " to " + to + " is now " + now.toPlainString()
                    + ", not the " + pool.toPlainString() + " this run allocates; reject it and prepare it again");
        }
        var sourceUnit = org.unit(r.sourceUnit()).orElseThrow().publicId();
        var text = "Cost allocation " + r.code() + " · " + from + " to " + to;
        var lines = new ArrayList<PostingApi.Line>();
        jdbc.sql("SELECT org_unit_id, target_account, amount FROM acct.allocation_run_line WHERE run_id = :r AND amount > 0 ORDER BY line_no")
                .param("r", runId).query((rs, n) -> new PostingApi.Line(rs.getString(2), r.fund(), org.unit(rs.getLong(1)).orElseThrow().publicId(),
                        rs.getBigDecimal(3), null, text, null, null)).list().forEach(lines::add);
        lines.add(new PostingApi.Line(r.sourceAccount(), r.fund(), sourceUnit, null, pool, text, null, null));
        var posted = posting.post(new PostingApi.PostingRequest(JournalService.MODULE, "ALLOCATION_RUN", id.toString(), "POSTED", "alloc:" + id, to, to,
                false, text, lines));
        var journalId = jdbc.sql("SELECT id FROM acct.journal WHERE public_id = :j").param("j", posted.journalId()).query(Long.class).single();
        jdbc.sql("UPDATE acct.allocation_run SET journal_id = :j WHERE id = :id").param("j", journalId).param("id", runId).update();
        decide("acct.allocation_run", runId, "POSTED", e);
        audit.record(AuditEntry.of(JournalService.MODULE, "allocation", "ALLOCATION_RUN_POSTED").object("AllocationRun", id).transactionRef(posted.journalNo())
                .after(Map.of("pool", pool.toPlainString(), "targets", lines.size() - 1)).build());
    }

    public List<RunView> runs(UUID ruleId) {
        access.require(READ);
        var ids = ruleId == null
                ? jdbc.sql("SELECT TOP 500 public_id FROM acct.allocation_run ORDER BY period_to DESC, id DESC").query(UUID.class).list()
                : jdbc.sql("""
                        SELECT TOP 500 x.public_id FROM acct.allocation_run x JOIN acct.allocation_rule r ON r.id = x.rule_id
                        WHERE r.code = (SELECT code FROM acct.allocation_rule WHERE public_id = :rule) ORDER BY x.period_to DESC, x.id DESC""")
                        .param("rule", ruleId).query(UUID.class).list();
        return ids.stream().map(this::run).toList();
    }

    public RunView run(UUID id) {
        access.require(READ);
        var row = jdbc.sql("""
                SELECT x.id, r.public_id, r.code, r.name, r.basis, x.period_from, x.period_to, x.pool_amount, x.status, j.public_id, j.journal_no,
                       x.prepared_by, x.prepared_at, x.decided_by, x.decided_at, x.decision_reason, x.public_id
                FROM acct.allocation_run x JOIN acct.allocation_rule r ON r.id = x.rule_id LEFT JOIN acct.journal j ON j.id = x.journal_id
                WHERE x.public_id = :id""").param("id", id).query((rs, n) -> {
                    var decidedBy = rs.getObject(14) == null ? null : rs.getLong(14);
                    var decidedAt = rs.getObject(15, LocalDateTime.class);
                    return new Object[] {rs.getLong(1), new RunView(rs.getObject(17, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getObject(6, LocalDate.class), rs.getObject(7, LocalDate.class), rs.getBigDecimal(8),
                            rs.getString(9), rs.getObject(10, UUID.class), rs.getString(11), name(rs.getLong(12)),
                            rs.getObject(13, LocalDateTime.class).toInstant(ZoneOffset.UTC), name(decidedBy),
                            decidedAt == null ? null : decidedAt.toInstant(ZoneOffset.UTC), rs.getString(16), List.of())};
                }).optional().orElseThrow(() -> new Errors.NotFound("Allocation run " + id));
        var v = (RunView) row[1];
        var lines = jdbc.sql("""
                SELECT line_no, org_unit_id, target_account, basis_value, share, amount FROM acct.allocation_run_line WHERE run_id = :r ORDER BY line_no""")
                .param("r", row[0]).query((rs, n) -> {
                    var unit = org.unit(rs.getLong(2));
                    return new RunLine(rs.getInt(1), unit.map(OrgDirectory.UnitRef::publicId).orElse(null), unit.map(OrgDirectory.UnitRef::code).orElse(null),
                            rs.getString(3), plain(rs.getBigDecimal(4)), percent(rs.getBigDecimal(5)), rs.getBigDecimal(6));
                }).list();
        return new RunView(v.id(), v.ruleId(), v.ruleCode(), v.ruleName(), v.basis(), v.periodFrom(), v.periodTo(), v.pool(), v.status(), v.journalId(),
                v.journalNo(), v.preparedBy(), v.preparedAt(), v.decidedBy(), v.decidedAt(), v.decisionReason(), lines);
    }

    // --- computation ---

    private static final class Computed {
        BigDecimal pool;
        List<RunLine> lines = new ArrayList<>();
        List<BigDecimal> shares = new ArrayList<>();
    }

    private Computed compute(Rule r, RunInput in) {
        if (in.periodFrom() == null || in.periodTo() == null || in.periodTo().isBefore(in.periodFrom())) {
            throw new Errors.RuleViolation("INVALID_PERIOD", "Give the period to allocate: from and to dates, in order");
        }
        var targets = targets(r.id());
        var values = new ArrayList<BigDecimal>();
        switch (r.basis()) {
            case "RATIO" -> targets.forEach(t -> values.add(t.ratio()));
            case "VARIABLE" -> {
                var f = in.figures() == null ? List.<BigDecimal>of() : in.figures();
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
            default -> {
                for (var t : targets) {
                    var v = balance(r.basisAccount(), t.unitId(), r.fund(), in.periodFrom(), in.periodTo());
                    if (v.signum() < 0) {
                        throw new Errors.RuleViolation("NEGATIVE_CRITERION", "The criterion account " + r.basisAccount() + " has a credit balance at "
                                + org.unit(t.unitId()).map(OrgDirectory.UnitRef::code).orElse("?") + " for the period");
                    }
                    values.add(v);
                }
            }
        }
        var total = values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.signum() <= 0) {
            throw new Errors.RuleViolation("NO_BASIS", "The basis adds up to zero for the period; nothing can be shared");
        }
        var pool = pool(r, in.periodFrom(), in.periodTo());
        if (pool.signum() <= 0) {
            throw new Errors.RuleViolation("NOTHING_TO_ALLOCATE", "The cost pool " + r.sourceAccount() + " has no debit balance to allocate for "
                    + in.periodFrom() + " to " + in.periodTo());
        }
        var c = new Computed();
        c.pool = pool;
        var amounts = new ArrayList<BigDecimal>();
        var largest = 0;
        for (int i = 0; i < values.size(); i++) {
            var share = values.get(i).divide(total, 10, RoundingMode.HALF_UP);
            c.shares.add(share);
            amounts.add(pool.multiply(values.get(i)).divide(total, 2, RoundingMode.HALF_UP));
            if (values.get(i).compareTo(values.get(largest)) > 0) {
                largest = i;
            }
        }
        // shares are rounded to centavos; the rounding difference goes to the largest share
        var diff = pool.subtract(amounts.stream().reduce(BigDecimal.ZERO, BigDecimal::add));
        amounts.set(largest, amounts.get(largest).add(diff));
        for (int i = 0; i < targets.size(); i++) {
            var t = targets.get(i);
            var unit = org.unit(t.unitId());
            c.lines.add(new RunLine(t.lineNo(), unit.map(OrgDirectory.UnitRef::publicId).orElse(null), unit.map(OrgDirectory.UnitRef::code).orElse(null),
                    t.account(), plain(values.get(i)), percent(c.shares.get(i)), amounts.get(i)));
        }
        return c;
    }

    /** The pool's net debit over the period, from posted journals. */
    private BigDecimal pool(Rule r, LocalDate from, LocalDate to) {
        return balance(r.sourceAccount(), r.sourceUnit(), r.fund(), from, to);
    }

    private BigDecimal balance(String account, long unitId, String fund, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(l.debit - l.credit), 0) FROM acct.journal_line l
                JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE a.code = :a AND l.org_unit_id = :u AND l.fund_code = :f AND j.status IN ('POSTED', 'REVERSED')
                  AND j.posting_date BETWEEN :from AND :to""")
                .param("a", account).param("u", unitId).param("f", fund).param("from", from).param("to", to)
                .query(BigDecimal.class).single().setScale(2, RoundingMode.HALF_UP);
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

    private static final String RULE = "SELECT id, public_id, code, fund_code, source_account, source_unit_id, basis, basis_account, status FROM acct.allocation_rule";

    private static Rule rule(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Rule(rs.getLong(1), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getString(5), rs.getLong(6), rs.getString(7),
                rs.getString(8), rs.getString(9));
    }

    private List<Target> targets(long ruleId) {
        return jdbc.sql("SELECT line_no, org_unit_id, target_account, ratio FROM acct.allocation_target WHERE rule_id = :r ORDER BY line_no")
                .param("r", ruleId).query((rs, n) -> new Target(rs.getInt(1), rs.getLong(2), rs.getString(3), rs.getBigDecimal(4))).list();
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
        return chart.account(code, date).map(ChartApi.AccountRef::name).orElse(null);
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
