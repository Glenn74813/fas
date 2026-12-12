package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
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
 * Allocation statistics (TOR 1.15, 2.1.15): what is counted or measured per office to share costs, such as headcount,
 * floor area or the number of transactions. A statistic is proposed by one person and approved by another
 * ({@value #STAT_WORKFLOW}). Its figures are kept per office and month: a set of figures for a month is entered and
 * approved by someone else ({@value #FIGURES_WORKFLOW}) or uploaded through the import pipeline (the upload's approval
 * is their approval). An approved figure applies from its month until a later month's figure is approved; a newer
 * approved figure for the same office and month supersedes the older one, which is kept.
 */
@Service
class AllocationStatistics {

    static final String STAT_WORKFLOW = "ACCT_ALLOC_STAT";
    static final String FIGURES_WORKFLOW = "ACCT_ALLOC_STATVAL";
    private static final BigDecimal LIMIT = new BigDecimal("1000000000000");

    private final JdbcClient jdbc;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    AllocationStatistics(JdbcClient jdbc, OrgDirectory org, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, UserDirectory users,
            BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.org = org;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    record StatisticInput(String code, String name, String unitLabel, String description) {
    }

    record StatisticView(UUID id, String code, String name, String unitLabel, String description, String status, String preparedBy, Instant preparedAt,
            String decidedBy, Instant decidedAt, String decisionReason, int offices, LocalDate latestMonth) {
    }

    record FigureInput(UUID orgUnitId, BigDecimal value) {
    }

    /** {@code periodMonth}: any day of the month the figures are for. */
    record FiguresInput(LocalDate periodMonth, String note, List<FigureInput> values) {
    }

    record FigureView(UUID orgUnitId, String orgUnitCode, String orgUnitName, LocalDate periodMonth, BigDecimal value) {
    }

    record BatchView(UUID id, UUID statisticId, String statisticName, String unitLabel, LocalDate periodMonth, String source, String note, String status,
            String preparedBy, Instant preparedAt, String decidedBy, Instant decidedAt, String decisionReason, List<FigureView> values) {
    }

    /** An approved statistic as rules use it. */
    record Ref(long id, UUID publicId, String code, String name, String unitLabel) {
    }

    // --- the master ---

    @Transactional
    public StatisticView propose(StatisticInput in) {
        access.require(CostAllocationService.MANAGE);
        var code = in.code() == null ? "" : in.code().trim().toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z0-9][A-Z0-9_-]{0,29}")) {
            throw new Errors.RuleViolation("INVALID_CODE", "A code of up to 30 letters, digits, - or _");
        }
        if (in.name() == null || in.name().isBlank() || in.name().trim().length() > 200) {
            throw new Errors.RuleViolation("REQUIRED", "Name the statistic (up to 200 characters), e.g. Headcount");
        }
        if (in.unitLabel() == null || in.unitLabel().isBlank() || in.unitLabel().trim().length() > 50) {
            throw new Errors.RuleViolation("REQUIRED", "Say what one unit of the figure is (up to 50 characters), e.g. persons or square metres");
        }
        var description = in.description() == null || in.description().isBlank() ? null : in.description().trim();
        if (description != null && description.length() > 500) {
            throw new Errors.RuleViolation("TOO_LONG", "The description is limited to 500 characters");
        }
        if (jdbc.sql("SELECT COUNT(*) FROM acct.allocation_statistic WHERE code = :c AND status IN ('PENDING', 'APPROVED')").param("c", code)
                .query(Long.class).single() > 0) {
            throw new Errors.Conflict("STATISTIC_EXISTS", "A statistic " + code + " already exists or waits for approval");
        }
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO acct.allocation_statistic (public_id, code, name, unit_label, description, status, prepared_by, prepared_at)
                VALUES (:id, :c, :n, :u, :d, 'PENDING', :by, :at)""").param("id", id).param("c", code).param("n", in.name().trim())
                .param("u", in.unitLabel().trim()).param("d", new SqlParameterValue(Types.NVARCHAR, description)).param("by", currentUser.requireId())
                .param("at", utc(clock.now())).update();
        workflow.start(new WorkflowApi.StartRequest(STAT_WORKFLOW, id.toString(), "Allocation statistic " + code + ": " + in.name().trim(), null, null,
                null, null, Set.of()));
        audit.record(AuditEntry.of(JournalService.MODULE, "allocation", "ALLOCATION_STATISTIC_PROPOSED").object("AllocationStatistic", id)
                .transactionRef(code).after(Map.of("name", in.name().trim(), "unit", in.unitLabel().trim())).build());
        return statistic(id);
    }

    @Transactional
    void completeStatistic(WorkflowEvents.InstanceCompleted e) {
        var id = UUID.fromString(e.documentRef());
        var approved = e.outcome() == WorkflowEvents.Outcome.APPROVED;
        var n = decide("acct.allocation_statistic", id, approved ? "APPROVED" : "REJECTED", e);
        if (n > 0) {
            audit.record(AuditEntry.of(JournalService.MODULE, "allocation", approved ? "ALLOCATION_STATISTIC_APPROVED" : "ALLOCATION_STATISTIC_REJECTED")
                    .object("AllocationStatistic", id).build());
        }
    }

    public List<StatisticView> statistics() {
        access.require(CostAllocationService.READ);
        return jdbc.sql("SELECT public_id FROM acct.allocation_statistic ORDER BY CASE status WHEN 'APPROVED' THEN 0 WHEN 'PENDING' THEN 1 ELSE 2 END, code")
                .query(UUID.class).list().stream().map(this::statistic).toList();
    }

    public StatisticView statistic(UUID id) {
        access.require(CostAllocationService.READ);
        return jdbc.sql("""
                SELECT s.public_id, s.code, s.name, s.unit_label, s.description, s.status, s.prepared_by, s.prepared_at, s.decided_by, s.decided_at,
                       s.decision_reason,
                       (SELECT COUNT(DISTINCT v.org_unit_id) FROM acct.allocation_stat_value v WHERE v.statistic_id = s.id AND v.status = 'APPROVED'),
                       (SELECT MAX(v.period_month) FROM acct.allocation_stat_value v WHERE v.statistic_id = s.id AND v.status = 'APPROVED')
                FROM acct.allocation_statistic s WHERE s.public_id = :id""").param("id", id).query((rs, n) -> {
                    var decidedAt = rs.getObject(10, LocalDateTime.class);
                    return new StatisticView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                            name(rs.getLong(7)), rs.getObject(8, LocalDateTime.class).toInstant(ZoneOffset.UTC),
                            name(rs.getObject(9) == null ? null : rs.getLong(9)), decidedAt == null ? null : decidedAt.toInstant(ZoneOffset.UTC),
                            rs.getString(11), rs.getInt(12), rs.getObject(13, LocalDate.class));
                }).optional().orElseThrow(() -> new Errors.NotFound("Allocation statistic " + id));
    }

    /** An approved statistic by its ID, or a rule violation naming {@code what}. */
    Ref approved(UUID id, String what) {
        return (id == null ? Optional.<Ref>empty() : jdbc.sql(REF + " WHERE public_id = :id AND status = 'APPROVED'").param("id", id)
                .query((rs, n) -> ref(rs)).optional())
                .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_STATISTIC", what + ": choose an approved allocation statistic"));
    }

    Optional<Ref> approvedByCode(String code) {
        return jdbc.sql(REF + " WHERE code = :c AND status = 'APPROVED'").param("c", code == null ? "" : code.trim().toUpperCase(Locale.ROOT))
                .query((rs, n) -> ref(rs)).optional();
    }

    Optional<Ref> byId(long id) {
        return jdbc.sql(REF + " WHERE id = :id").param("id", id).query((rs, n) -> ref(rs)).optional();
    }

    private static final String REF = "SELECT id, public_id, code, name, unit_label FROM acct.allocation_statistic";

    private static Ref ref(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Ref(rs.getLong(1), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getString(5));
    }

    // --- figures ---

    @Transactional
    public BatchView submitFigures(UUID statisticId, FiguresInput in) {
        access.require(CostAllocationService.MANAGE);
        var stat = approved(statisticId, "Figures");
        if (in.periodMonth() == null) {
            throw new Errors.RuleViolation("REQUIRED", "Give the month the figures are for");
        }
        var month = in.periodMonth().withDayOfMonth(1);
        var values = in.values() == null ? List.<FigureInput>of() : in.values();
        if (values.isEmpty() || values.size() > 2000) {
            throw new Errors.RuleViolation("REQUIRED", "Give the figure of 1 to 2,000 offices");
        }
        var seen = new HashSet<Long>();
        var units = new ArrayList<Long>();
        for (int i = 0; i < values.size(); i++) {
            var v = values.get(i);
            var unit = v.orgUnitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(v.orgUnitId(), month.plusMonths(1).minusDays(1));
            if (unit.isEmpty()) {
                throw new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "Line " + (i + 1) + ": choose an office that exists in that month");
            }
            if (!seen.add(unit.get().id())) {
                throw new Errors.RuleViolation("DUPLICATE_OFFICE", "Line " + (i + 1) + ": " + unit.get().name() + " is given twice");
            }
            checkValue(v.value(), "Line " + (i + 1));
            units.add(unit.get().id());
        }
        var note = in.note() == null || in.note().isBlank() ? null : abbreviate(in.note().trim(), 500);
        var id = createBatch(stat.id(), month, "ENTRY", null, note, "PENDING", currentUser.requireId(), null);
        var batchId = batchKey(id);
        for (int i = 0; i < values.size(); i++) {
            insertValue(batchId, stat.id(), units.get(i), month, values.get(i).value(), "PENDING");
        }
        workflow.start(new WorkflowApi.StartRequest(FIGURES_WORKFLOW, id.toString(), stat.name() + " figures for " + month.getMonth().getDisplayName(
                java.time.format.TextStyle.FULL, Locale.ENGLISH) + " " + month.getYear() + " (" + values.size() + " offices)", null, null, null, null, Set.of()));
        audit.record(AuditEntry.of(JournalService.MODULE, "allocation", "ALLOCATION_FIGURES_SUBMITTED").object("AllocationStatisticFigures", id)
                .transactionRef(stat.code()).after(Map.of("month", month.toString(), "offices", values.size())).build());
        return batch(id);
    }

    static void checkValue(BigDecimal v, String where) {
        if (v == null || v.signum() < 0 || v.stripTrailingZeros().scale() > 4 || v.compareTo(LIMIT) >= 0) {
            throw new Errors.RuleViolation("INVALID_FIGURE", where + ": a figure of zero or more, up to 4 decimals");
        }
    }

    @Transactional
    void completeFigures(WorkflowEvents.InstanceCompleted e) {
        var id = UUID.fromString(e.documentRef());
        var batchId = batchKey(id);
        var approved = e.outcome() == WorkflowEvents.Outcome.APPROVED;
        if (decide("acct.allocation_stat_batch", id, approved ? "APPROVED" : "REJECTED", e) == 0) {
            return;
        }
        if (approved) {
            approveValues(batchId);
        } else {
            jdbc.sql("UPDATE acct.allocation_stat_value SET status = 'REJECTED' WHERE batch_id = :b AND status = 'PENDING'").param("b", batchId).update();
        }
        audit.record(AuditEntry.of(JournalService.MODULE, "allocation", approved ? "ALLOCATION_FIGURES_APPROVED" : "ALLOCATION_FIGURES_REJECTED")
                .object("AllocationStatisticFigures", id).build());
    }

    /** Approves a batch's pending figures, superseding the approved figure of the same office and month. */
    private void approveValues(long batchId) {
        jdbc.sql("""
                UPDATE o SET status = 'SUPERSEDED' FROM acct.allocation_stat_value o
                JOIN acct.allocation_stat_value n ON n.statistic_id = o.statistic_id AND n.org_unit_id = o.org_unit_id AND n.period_month = o.period_month
                WHERE n.batch_id = :b AND n.status = 'PENDING' AND o.status = 'APPROVED'""").param("b", batchId).update();
        jdbc.sql("UPDATE acct.allocation_stat_value SET status = 'APPROVED' WHERE batch_id = :b AND status = 'PENDING'").param("b", batchId).update();
    }

    /**
     * Figures from an approved upload: one approved set per statistic and month, prepared by the uploader and approved by
     * the approver of the upload. {@code rows}: statistic, office ID, month and figure.
     */
    void importApproved(long statisticId, LocalDate month, Map<Long, BigDecimal> figures, String note, long uploader, Long approver, String jobId) {
        var id = createBatch(statisticId, month, "UPLOAD", UUID.fromString(jobId), note, "APPROVED", uploader, approver);
        var batchId = batchKey(id);
        figures.forEach((unit, value) -> insertValue(batchId, statisticId, unit, month, value, "PENDING"));
        approveValues(batchId);
        audit.record(AuditEntry.of(JournalService.MODULE, "allocation", "ALLOCATION_FIGURES_UPLOADED").object("AllocationStatisticFigures", id)
                .after(Map.of("month", month.toString(), "offices", figures.size(), "upload", jobId)).build());
    }

    /** The approved figure of an office for a month (to tell an unchanged upload row from a correction). */
    Optional<BigDecimal> approvedFigure(long statisticId, long unitId, LocalDate month) {
        return jdbc.sql("SELECT value FROM acct.allocation_stat_value WHERE statistic_id = :s AND org_unit_id = :u AND period_month = :m AND status = 'APPROVED'")
                .param("s", statisticId).param("u", unitId).param("m", month.withDayOfMonth(1)).query(BigDecimal.class).optional();
    }

    /** Whether figures of the statistic for the month wait for approval (entered on screen). */
    boolean pendingFor(long statisticId, LocalDate month) {
        return jdbc.sql("SELECT COUNT(*) FROM acct.allocation_stat_batch WHERE statistic_id = :s AND period_month = :m AND status = 'PENDING'")
                .param("s", statisticId).param("m", month.withDayOfMonth(1)).query(Long.class).single() > 0;
    }

    /** Each office's figure in force on {@code date}: the approved figure of the latest month on or before it. */
    Map<Long, BigDecimal> valuesOn(long statisticId, LocalDate date) {
        var out = new HashMap<Long, BigDecimal>();
        jdbc.sql("""
                SELECT org_unit_id, value FROM (
                    SELECT org_unit_id, value, ROW_NUMBER() OVER (PARTITION BY org_unit_id ORDER BY period_month DESC) AS rn
                    FROM acct.allocation_stat_value WHERE statistic_id = :s AND status = 'APPROVED' AND period_month <= :m) x
                WHERE rn = 1""").param("s", statisticId).param("m", date.withDayOfMonth(1))
                .query((rs, n) -> Map.entry(rs.getLong(1), rs.getBigDecimal(2))).list().forEach(e -> out.put(e.getKey(), e.getValue()));
        return out;
    }

    /** The figures in force on {@code asOf} (today when null), by office. */
    public List<FigureView> figures(UUID statisticId, LocalDate asOf) {
        access.require(CostAllocationService.READ);
        var s = jdbc.sql("SELECT id FROM acct.allocation_statistic WHERE public_id = :id").param("id", statisticId).query(Long.class).optional()
                .orElseThrow(() -> new Errors.NotFound("Allocation statistic " + statisticId));
        var date = asOf == null ? clock.today() : asOf;
        return jdbc.sql("""
                SELECT org_unit_id, period_month, value FROM (
                    SELECT org_unit_id, period_month, value, ROW_NUMBER() OVER (PARTITION BY org_unit_id ORDER BY period_month DESC) AS rn
                    FROM acct.allocation_stat_value WHERE statistic_id = :s AND status = 'APPROVED' AND period_month <= :m) x
                WHERE rn = 1""").param("s", s).param("m", date.withDayOfMonth(1))
                .query((rs, n) -> figure(rs.getLong(1), rs.getObject(2, LocalDate.class), rs.getBigDecimal(3))).list().stream()
                .sorted(java.util.Comparator.comparing(f -> f.orgUnitName() == null ? "" : f.orgUnitName())).toList();
    }

    /** Sets of figures, newest first; of one statistic when {@code statisticId} is given. */
    public List<BatchView> batches(UUID statisticId) {
        access.require(CostAllocationService.READ);
        var ids = statisticId == null
                ? jdbc.sql("SELECT TOP 200 public_id FROM acct.allocation_stat_batch ORDER BY CASE status WHEN 'PENDING' THEN 0 ELSE 1 END, prepared_at DESC, id DESC")
                        .query(UUID.class).list()
                : jdbc.sql("""
                        SELECT TOP 200 b.public_id FROM acct.allocation_stat_batch b JOIN acct.allocation_statistic s ON s.id = b.statistic_id
                        WHERE s.public_id = :s ORDER BY b.period_month DESC, b.id DESC""").param("s", statisticId).query(UUID.class).list();
        return ids.stream().map(this::batch).toList();
    }

    public BatchView batch(UUID id) {
        access.require(CostAllocationService.READ);
        var row = jdbc.sql("""
                SELECT b.id, b.public_id, s.public_id, s.name, s.unit_label, b.period_month, b.source, b.note, b.status, b.prepared_by, b.prepared_at,
                       b.decided_by, b.decided_at, b.decision_reason
                FROM acct.allocation_stat_batch b JOIN acct.allocation_statistic s ON s.id = b.statistic_id WHERE b.public_id = :id""").param("id", id)
                .query((rs, n) -> {
                    var decidedAt = rs.getObject(13, LocalDateTime.class);
                    return new Object[] {rs.getLong(1), new BatchView(rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getString(4),
                            rs.getString(5), rs.getObject(6, LocalDate.class), rs.getString(7), rs.getString(8), rs.getString(9), name(rs.getLong(10)),
                            rs.getObject(11, LocalDateTime.class).toInstant(ZoneOffset.UTC), name(rs.getObject(12) == null ? null : rs.getLong(12)),
                            decidedAt == null ? null : decidedAt.toInstant(ZoneOffset.UTC), rs.getString(14), List.of())};
                }).optional().orElseThrow(() -> new Errors.NotFound("Statistic figures " + id));
        var v = (BatchView) row[1];
        var values = jdbc.sql("SELECT org_unit_id, period_month, value FROM acct.allocation_stat_value WHERE batch_id = :b ORDER BY id").param("b", row[0])
                .query((rs, n) -> figure(rs.getLong(1), rs.getObject(2, LocalDate.class), rs.getBigDecimal(3))).list();
        return new BatchView(v.id(), v.statisticId(), v.statisticName(), v.unitLabel(), v.periodMonth(), v.source(), v.note(), v.status(), v.preparedBy(),
                v.preparedAt(), v.decidedBy(), v.decidedAt(), v.decisionReason(), values);
    }

    private FigureView figure(long unitId, LocalDate month, BigDecimal value) {
        var unit = org.unit(unitId);
        return new FigureView(unit.map(OrgDirectory.UnitRef::publicId).orElse(null), unit.map(OrgDirectory.UnitRef::code).orElse(null),
                unit.map(OrgDirectory.UnitRef::name).orElse(null), month, CostAllocationService.plain(value));
    }

    // --- helpers ---

    private UUID createBatch(long statisticId, LocalDate month, String source, UUID jobId, String note, String status, long preparedBy, Long decidedBy) {
        var id = UUID.randomUUID();
        var now = utc(clock.now());
        jdbc.sql("""
                INSERT INTO acct.allocation_stat_batch (public_id, statistic_id, period_month, source, import_job_id, note, status, prepared_by, prepared_at,
                                                        decided_by, decided_at)
                VALUES (:id, :s, :m, :src, :job, :note, :st, :by, :at, :dby, :dat)""").param("id", id).param("s", statisticId).param("m", month)
                .param("src", source).param("job", new SqlParameterValue(Types.VARCHAR, jobId == null ? null : jobId.toString()))
                .param("note", new SqlParameterValue(Types.NVARCHAR, note)).param("st", status).param("by", preparedBy).param("at", now)
                .param("dby", new SqlParameterValue(Types.BIGINT, decidedBy)).param("dat", decidedBy == null ? new SqlParameterValue(Types.TIMESTAMP, null) : now)
                .update();
        return id;
    }

    private long batchKey(UUID id) {
        return jdbc.sql("SELECT id FROM acct.allocation_stat_batch WHERE public_id = :id").param("id", id).query(Long.class).single();
    }

    private void insertValue(long batchId, long statisticId, long unitId, LocalDate month, BigDecimal value, String status) {
        jdbc.sql("""
                INSERT INTO acct.allocation_stat_value (batch_id, statistic_id, org_unit_id, period_month, value, status)
                VALUES (:b, :s, :u, :m, :v, :st)""").param("b", batchId).param("s", statisticId).param("u", unitId).param("m", month)
                .param("v", new SqlParameterValue(Types.DECIMAL, 4, value.setScale(4, java.math.RoundingMode.HALF_UP))).param("st", status).update();
    }

    private int decide(String table, UUID id, String status, WorkflowEvents.InstanceCompleted e) {
        return jdbc.sql("UPDATE " + table + " SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :why WHERE public_id = :id AND status = 'PENDING'")
                .param("s", status).param("by", new SqlParameterValue(Types.BIGINT, e.actorUserId())).param("at", utc(clock.now()))
                .param("why", new SqlParameterValue(Types.NVARCHAR, e.reason() == null ? null : abbreviate(e.reason(), 500))).param("id", id).update();
    }

    private static String abbreviate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    private String name(Long userId) {
        return userId == null ? null : users.find(userId).map(UserDirectory.UserRef::displayName).orElse("#" + userId);
    }
}
