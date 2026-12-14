package ph.gov.pcso.fas.bankreconciliation.internal;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkingHours;

/**
 * When the bank sends each account's data file (TOR 18.2: "daily or on another user-defined schedule"): every working
 * day, on chosen weekdays, or monthly on a day; for the cash account statement or the investment statement. One person
 * proposes a schedule, someone else with {@value #REVIEW} approves it, and the latest approved version in force
 * applies. The file of a day is late when no statement covers that day by the end of the grace working days after it;
 * a late file is flagged in the daily reconciliation and as an alert. Working days follow the approved workflow
 * calendar (office days and holidays).
 */
@Service
class StatementSchedules {

    static final String REVIEW = "brec:recon:review";
    static final List<String> KINDS = List.of("BANK_STATEMENT", "INVESTMENT_STATEMENT");
    static final List<String> FREQUENCIES = List.of("DAILY", "WEEKLY", "MONTHLY");

    private final JdbcClient jdbc;
    private final BankAccountDirectory banks;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final WorkingHours hours;

    StatementSchedules(JdbcClient jdbc, BankAccountDirectory banks, AccessGuard access, CurrentUser currentUser, UserDirectory users,
            BusinessClock clock, AuditTrail audit, WorkingHours hours) {
        this.jdbc = jdbc;
        this.banks = banks;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
        this.hours = hours;
    }

    record Schedule(UUID id, long bankAccountId, String fileKind, String frequency, List<String> weekdays, Integer dayOfMonth, int graceDays,
            LocalDate effectiveFrom, boolean active, String status, String reason, long proposedById, Instant proposedAt, Long decidedById,
            Instant decidedAt, String decisionReason) {
    }

    record ScheduleView(UUID id, UUID bankAccountId, String bankAccountCode, String bankName, String fundCode, String fileKind, String frequency,
            List<String> weekdays, Integer dayOfMonth, int graceDays, LocalDate effectiveFrom, boolean active, String status, String reason,
            String proposedBy, Instant proposedAt, String decidedBy, Instant decidedAt, String decisionReason, String description) {
    }

    record ScheduleInput(UUID bankAccountId, String fileKind, String frequency, List<String> weekdays, Integer dayOfMonth, Integer graceDays,
            LocalDate effectiveFrom, Boolean active, String reason) {
    }

    /** A file the bank has not sent in time: the day it covers, the latest file on hand and the working days overdue. */
    record LateFile(UUID bankAccountId, String bankAccountCode, String fileKind, LocalDate expectedFor, LocalDate latestOnHand) {
    }

    // --- proposing and approving ---

    @Transactional
    public ScheduleView propose(ScheduleInput in) {
        access.requireAny(ReconService.MATCH);
        if (in == null) {
            throw new Errors.RuleViolation("SCHEDULE_REQUIRED", "Give the schedule");
        }
        var bank = banks.find(in.bankAccountId()).orElseThrow(() -> new Errors.NotFound("Bank account"));
        access.requireRecord(ReconService.MATCH, bank.orgUnitId(), bank.fundCode(), "Bank account"); // the branch's own accounts (Inc 164)
        var kind = upper(in.fileKind());
        if (!KINDS.contains(kind)) {
            throw new Errors.RuleViolation("FILE_KIND", "Choose the bank statement or the investment statement");
        }
        var freq = upper(in.frequency());
        if (!FREQUENCIES.contains(freq)) {
            throw new Errors.RuleViolation("FREQUENCY", "Choose daily, weekly or monthly");
        }
        String days = null;
        Integer dom = null;
        if ("WEEKLY".equals(freq)) {
            var set = EnumSet.noneOf(DayOfWeek.class);
            for (var d : in.weekdays() == null ? List.<String>of() : in.weekdays()) {
                set.add(weekday(d));
            }
            if (set.isEmpty()) {
                throw new Errors.RuleViolation("WEEKDAYS", "Choose the weekdays the bank sends the file");
            }
            days = String.join(",", set.stream().map(d -> d.name().substring(0, 3)).toList());
        }
        if ("MONTHLY".equals(freq)) {
            if (in.dayOfMonth() == null || in.dayOfMonth() < 1 || in.dayOfMonth() > 31) {
                throw new Errors.RuleViolation("DAY_OF_MONTH", "Give the day of the month (1 to 31; a shorter month uses its last day)");
            }
            dom = in.dayOfMonth();
        }
        var grace = in.graceDays() == null ? 1 : in.graceDays();
        if (grace < 0 || grace > 30) {
            throw new Errors.RuleViolation("GRACE_DAYS", "The grace period is 0 to 30 working days");
        }
        var reason = trim(in.reason());
        if (reason == null || reason.length() > 1000) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the schedule is set or changed (up to 1,000 characters)");
        }
        var from = in.effectiveFrom() == null ? clock.today() : in.effectiveFrom();
        if (jdbc.sql("SELECT COUNT(*) FROM brec.statement_schedule WHERE bank_account_id = :b AND file_kind = :k AND status = 'PENDING'")
                .param("b", bank.id()).param("k", kind).query(Long.class).single() > 0) {
            throw new Errors.Conflict("SCHEDULE_PENDING", "A schedule of this account's " + kindName(kind) + " is already waiting for approval");
        }
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO brec.statement_schedule (public_id, bank_account_id, file_kind, frequency, weekdays, day_of_month, grace_days,
                    effective_from, active, status, reason, proposed_by, proposed_at)
                VALUES (:id, :b, :k, :f, :w, :dom, :g, :from, :a, 'PENDING', :r, :by, :at)""").param("id", id).param("b", bank.id())
                .param("k", kind).param("f", freq).param("w", days, Types.NVARCHAR).param("dom", dom, Types.TINYINT).param("g", grace)
                .param("from", from).param("a", in.active() == null || in.active()).param("r", reason).param("by", currentUser.requireId())
                .param("at", Timestamp.from(clock.now())).update();
        audit.record(AuditEntry.of("bankreconciliation", "schedule", "STATEMENT_SCHEDULE_PROPOSED").object("StatementSchedule", id)
                .transactionRef(bank.code()).after(Map.of("kind", kind, "frequency", freq, "weekdays", days == null ? "" : days,
                        "dayOfMonth", dom == null ? "" : dom.toString(), "graceDays", Integer.toString(grace), "from", from.toString()))
                .reason(reason).build());
        return view(find(id).orElseThrow());
    }

    /** Approves or rejects a proposed schedule; never by the person who proposed it. */
    @Transactional
    public ScheduleView decide(UUID id, boolean approve, String reason) {
        access.requireAny(REVIEW);
        var s = find(id).orElseThrow(() -> new Errors.NotFound("Statement schedule"));
        var owner = banks.findById(s.bankAccountId()).orElseThrow();
        access.requireRecord(REVIEW, owner.orgUnitId(), owner.fundCode(), "Statement schedule");
        if (!"PENDING".equals(s.status())) {
            throw new Errors.Conflict("SCHEDULE_DECIDED", "The schedule is already " + s.status().toLowerCase(Locale.ROOT));
        }
        var me = currentUser.requireId();
        if (me == s.proposedById()) {
            throw new Errors.RuleViolation("SEGREGATION_OF_DUTIES", "Someone other than the person who proposed the schedule approves it");
        }
        var why = trim(reason);
        if (!approve && why == null) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the schedule is rejected");
        }
        jdbc.sql("""
                UPDATE brec.statement_schedule SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :r
                WHERE public_id = :id AND status = 'PENDING'""").param("s", approve ? "APPROVED" : "REJECTED").param("by", me)
                .param("at", Timestamp.from(clock.now())).param("r", why, Types.NVARCHAR).param("id", id).update();
        audit.record(AuditEntry.of("bankreconciliation", "schedule", approve ? "STATEMENT_SCHEDULE_APPROVED" : "STATEMENT_SCHEDULE_REJECTED")
                .object("StatementSchedule", id).reason(why).build());
        return view(find(id).orElseThrow());
    }

    /** Every account's schedules in force and waiting, then the history (newest first). */
    @Transactional(readOnly = true)
    public List<ScheduleView> list(UUID bankAccountId) {
        var visible = access.requireAny(ReconService.READ);
        Long bank = null;
        if (bankAccountId != null) {
            var b = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
            access.requireRecord(ReconService.READ, b.orgUnitId(), b.fundCode(), "Bank account");
            bank = b.id();
        }
        var f = BankAccountDirectory.inScope(visible, "bank_account_id", "ssc");
        return jdbc.sql(SELECT + " WHERE (:b IS NULL OR bank_account_id = :b) AND " + f.sql()
                + " ORDER BY bank_account_id, file_kind, effective_from DESC, id DESC")
                .params(f.params()).param("b", bank, Types.BIGINT).query(this::row).list().stream().map(this::view).toList();
    }

    // --- what is expected ---

    /** The approved schedule in force on {@code date} for the account's file of this kind (inactive ones included). */
    Optional<Schedule> inForce(long bankAccountId, String kind, LocalDate date) {
        return jdbc.sql(SELECT + """
                 WHERE bank_account_id = :b AND file_kind = :k AND status = 'APPROVED' AND effective_from <= :d
                ORDER BY effective_from DESC, decided_at DESC""").param("b", bankAccountId).param("k", kind).param("d", date)
                .query(this::row).list().stream().findFirst();
    }

    /** Working days by the approved workflow calendar (read once per call). */
    Predicate<LocalDate> workingDays() {
        var minutes = hours.workingMinutes();
        var zone = BusinessClock.BUSINESS_ZONE;
        var cache = new java.util.HashMap<LocalDate, Boolean>();
        return d -> cache.computeIfAbsent(d, x -> minutes.applyAsLong(x.atStartOfDay(zone).toInstant(), x.plusDays(1).atStartOfDay(zone).toInstant()) > 0);
    }

    /** Whether the schedule expects a file covering {@code day}. */
    static boolean expects(Schedule s, LocalDate day, Predicate<LocalDate> working) {
        if (!s.active() || day.isBefore(s.effectiveFrom())) {
            return false;
        }
        return switch (s.frequency()) {
            case "DAILY" -> working.test(day);
            case "WEEKLY" -> s.weekdays().contains(day.getDayOfWeek().name().substring(0, 3));
            case "MONTHLY" -> day.getDayOfMonth() == Math.min(s.dayOfMonth(), day.lengthOfMonth());
            default -> false;
        };
    }

    /** The last day by which the file covering {@code day} is due: {@code grace} working days after it. */
    static LocalDate dueBy(LocalDate day, int grace, Predicate<LocalDate> working) {
        var d = day;
        for (int left = grace, n = 0; left > 0 && n < 400; n++) {
            d = d.plusDays(1);
            if (working.test(d)) {
                left--;
            }
        }
        return d;
    }

    /** The latest date covered by the account's files of this kind on hand, if any. */
    Optional<LocalDate> latestOnHand(long bankAccountId, String kind) {
        var sql = "INVESTMENT_STATEMENT".equals(kind)
                ? "SELECT MAX(statement_date) FROM brec.investment_statement_line WHERE bank_account_id = :b"
                : "SELECT MAX(txn_date) FROM brec.statement_line WHERE bank_account_id = :b";
        var fromLines = jdbc.sql(sql).param("b", bankAccountId).query(LocalDate.class).optional();
        if ("BANK_STATEMENT".equals(kind)) {
            // a statement may cover days with no movement: its period end counts
            var period = jdbc.sql("SELECT MAX(period_to) FROM brec.bank_statement WHERE bank_account_id = :b").param("b", bankAccountId)
                    .query(LocalDate.class).optional();
            if (period.isPresent() && (fromLines.isEmpty() || period.get().isAfter(fromLines.get()))) {
                return period;
            }
        }
        return fromLines;
    }

    /** Whether the file of {@code day} is late on {@code today} (its grace passed and no file covers the day). */
    boolean late(Schedule s, LocalDate day, LocalDate today, Optional<LocalDate> onHand, Predicate<LocalDate> working) {
        return expects(s, day, working) && today.isAfter(dueBy(day, s.graceDays(), working)) && (onHand.isEmpty() || onHand.get().isBefore(day));
    }

    /** Every file the banks have not sent in time as of {@code today}: per account and kind, the latest day overdue. */
    @Transactional(readOnly = true)
    public List<LateFile> lateFiles(LocalDate today) {
        var working = workingDays();
        var out = new ArrayList<LateFile>();
        for (var bank : banks.all()) {
            if (!bank.active()) {
                continue;
            }
            for (var kind : KINDS) {
                var s = inForce(bank.id(), kind, today);
                if (s.isEmpty() || !s.get().active()) {
                    continue;
                }
                var onHand = latestOnHand(bank.id(), kind);
                for (var d = today.minusDays(1); !d.isBefore(today.minusDays(62)); d = d.minusDays(1)) {
                    if (late(s.get(), d, today, onHand, working)) {
                        out.add(new LateFile(bank.publicId(), bank.code(), kind, d, onHand.orElse(null)));
                        break;
                    }
                }
            }
        }
        return out;
    }

    /** {@link #lateFiles} for a user (the screen). */
    @Transactional(readOnly = true)
    public List<LateFile> lateFilesForUser() {
        var visible = access.requireAny(ReconService.READ);
        return lateFiles(clock.today()).stream().filter(l -> visible.everything() || banks.find(l.bankAccountId())
                .map(b -> visible.allows(b.orgUnitId(), b.fundCode())).orElse(false)).toList();
    }

    // --- reading ---

    private static final String SELECT = """
            SELECT public_id, bank_account_id, file_kind, frequency, weekdays, day_of_month, grace_days, effective_from, active, status, reason,
                   proposed_by, proposed_at, decided_by, decided_at, decision_reason FROM brec.statement_schedule""";

    private Optional<Schedule> find(UUID id) {
        return jdbc.sql(SELECT + " WHERE public_id = :id").param("id", id).query(this::row).optional();
    }

    private Schedule row(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        var days = rs.getString(5);
        var dom = rs.getObject(6) == null ? null : rs.getInt(6);
        var decided = rs.getObject(14) == null ? null : rs.getLong(14);
        var decidedAt = rs.getTimestamp(15);
        return new Schedule(rs.getObject(1, UUID.class), rs.getLong(2), rs.getString(3), rs.getString(4),
                days == null ? List.of() : Arrays.asList(days.split(",")), dom, rs.getInt(7), rs.getObject(8, LocalDate.class), rs.getBoolean(9),
                rs.getString(10), rs.getString(11), rs.getLong(12), rs.getTimestamp(13).toInstant(), decided,
                decidedAt == null ? null : decidedAt.toInstant(), rs.getString(16));
    }

    ScheduleView view(Schedule s) {
        var bank = banks.findById(s.bankAccountId()).orElseThrow();
        return new ScheduleView(s.id(), bank.publicId(), bank.code(), bank.bankName(), bank.fundCode(), s.fileKind(), s.frequency(), s.weekdays(),
                s.dayOfMonth(), s.graceDays(), s.effectiveFrom(), s.active(), s.status(), s.reason(), name(s.proposedById()), s.proposedAt(),
                s.decidedById() == null ? null : name(s.decidedById()), s.decidedAt(), s.decisionReason(), describe(s));
    }

    /** The schedule in words, e.g. "Every working day; late after 1 working day". */
    static String describe(Schedule s) {
        if (!s.active()) {
            return "Not expected (files no longer sent)";
        }
        var when = switch (s.frequency()) {
            case "DAILY" -> "Every working day";
            case "WEEKLY" -> "Every " + String.join(", ", s.weekdays().stream().map(StatementSchedules::dayName).toList());
            default -> "Monthly on day " + s.dayOfMonth() + " (the last day of a shorter month)";
        };
        return when + "; late after " + s.graceDays() + " working day" + (s.graceDays() == 1 ? "" : "s");
    }

    static String kindName(String kind) {
        return "INVESTMENT_STATEMENT".equals(kind) ? "investment statement" : "bank statement";
    }

    private static final Map<String, String> DAY_NAMES = new LinkedHashMap<>();

    static {
        for (var d : DayOfWeek.values()) {
            var name = d.name();
            DAY_NAMES.put(name.substring(0, 3), name.charAt(0) + name.substring(1).toLowerCase(Locale.ROOT));
        }
    }

    private static String dayName(String code) {
        return DAY_NAMES.getOrDefault(code, code);
    }

    private static DayOfWeek weekday(String s) {
        var key = upper(s);
        for (var d : DayOfWeek.values()) {
            if (d.name().equals(key) || d.name().substring(0, 3).equals(key)) {
                return d;
            }
        }
        throw new Errors.RuleViolation("WEEKDAYS", "Unknown weekday " + s);
    }

    private String name(long userId) {
        return users.find(userId).map(UserDirectory.UserRef::displayName).orElse("user " + userId);
    }

    private static String upper(String s) {
        return s == null ? "" : s.trim().toUpperCase(Locale.ROOT);
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
