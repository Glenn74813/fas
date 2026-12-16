package ph.gov.pcso.fas.workflow.internal;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The business calendar of SLA due times (TOR 1.17): the holidays and work suspensions proclaimed each year (regular
 * holidays and special non-working days by Presidential Proclamation) and the office hours. Each entry is proposed by
 * one person and takes effect only when another approves it; removing a holiday is approved the same way. Due times
 * already set on open tasks stay as they were computed.
 */
@Service
class BusinessCalendar implements ph.gov.pcso.fas.workflow.WorkingHours {

    static final String READ = DefinitionService.READ;
    static final String MANAGE = "wf:calendar:manage";
    static final String APPROVE = "wf:calendar:approve";
    static final Set<String> KINDS = Set.of("REGULAR", "SPECIAL_NON_WORKING", "WORK_SUSPENSION");
    /** Used only if no office hours were ever approved (the migration seeds them). */
    static final WorkingTime.Hours DEFAULT_HOURS = new WorkingTime.Hours(LocalTime.of(8, 0), LocalTime.of(17, 0), LocalTime.of(12, 0),
            LocalTime.of(13, 0), Set.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY));

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    /** Tells approvers and preparers about calendar changes (TOR 8.1). */
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher events;

    private void publish(Object event) {
        if (events != null) {
            events.publishEvent(event);
        }
    }

    BusinessCalendar(JdbcClient jdbc, AccessGuard access, UserDirectory users, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.access = access;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    record HolidayView(UUID id, LocalDate date, String name, String kind, String authority, String status, String proposedBy,
            Instant proposedAt, String proposalReason, String decidedBy, Instant decidedAt, String decisionReason, String removalRequestedBy,
            String removalReason, boolean mine) {
    }

    record HolidayInput(LocalDate date, String name, String kind, String authority, String reason) {
    }

    record OfficeHoursView(UUID id, LocalDate effectiveFrom, LocalTime dayStart, LocalTime dayEnd, LocalTime breakStart, LocalTime breakEnd,
            List<Integer> workDays, java.math.BigDecimal hoursPerDay, String status, boolean inForce, String proposedBy, String proposalReason, String decidedBy,
            String decisionReason, boolean mine) {
    }

    record OfficeHoursInput(LocalDate effectiveFrom, LocalTime dayStart, LocalTime dayEnd, LocalTime breakStart, LocalTime breakEnd,
            List<Integer> workDays, String reason) {
    }

    record DuePreview(Instant from, int slaHours, Instant dueAt, List<LocalDate> holidaysSkipped) {
    }

    // --- the calendar in force ---

    /** The approved calendar now: office hours by effective date, and the holidays in force. */
    @Transactional(readOnly = true)
    public WorkingTime current() {
        var versions = new TreeMap<LocalDate, WorkingTime.Hours>();
        jdbc.sql("""
                SELECT effective_from, day_start, day_end, break_start, break_end, work_days FROM wf.office_hours
                WHERE status = 'APPROVED' ORDER BY effective_from, id""").query((rs, n) -> versions.put(rs.getObject(1, LocalDate.class),
                new WorkingTime.Hours(rs.getObject(2, LocalTime.class), rs.getObject(3, LocalTime.class), rs.getObject(4, LocalTime.class),
                        rs.getObject(5, LocalTime.class), days(rs.getString(6))))).list();
        Set<LocalDate> holidays = new HashSet<>(jdbc.sql("SELECT holiday_date FROM wf.business_holiday WHERE status IN ('APPROVED', 'REMOVAL_PENDING')")
                .query(LocalDate.class).list());
        return new WorkingTime(BusinessClock.BUSINESS_ZONE, d -> {
            var e = versions.floorEntry(d);
            return e == null ? DEFAULT_HOURS : e.getValue();
        }, holidays::contains);
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.function.ToLongBiFunction<Instant, Instant> workingMinutes() {
        var calendar = current();
        return calendar::minutesBetween;
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.function.Predicate<LocalDate> workingDays() {
        var calendar = current();
        return calendar::workingDay;
    }

    /** When a task opened at {@code from} with {@code slaHours} working hours falls due, and the holidays it skips. */
    @Transactional(readOnly = true)
    public DuePreview preview(Instant from, int slaHours) {
        access.require(READ);
        if (slaHours < 1 || slaHours > 2160) {
            throw new Errors.RuleViolation("RANGE", "Give the SLA in working hours, from 1 to 2,160");
        }
        var start = from == null ? clock.now() : from;
        var cal = current();
        var due = cal.plus(start, slaHours * 60L);
        var skipped = jdbc.sql("""
                SELECT holiday_date FROM wf.business_holiday WHERE status IN ('APPROVED', 'REMOVAL_PENDING') AND holiday_date BETWEEN :a AND :b
                ORDER BY holiday_date""").param("a", LocalDate.ofInstant(start, BusinessClock.BUSINESS_ZONE))
                .param("b", LocalDate.ofInstant(due, BusinessClock.BUSINESS_ZONE)).query(LocalDate.class).list();
        return new DuePreview(start, slaHours, due, skipped);
    }

    // --- holidays ---

    @Transactional(readOnly = true)
    public List<HolidayView> holidays(Integer year) {
        access.require(READ);
        var sql = "SELECT * FROM wf.business_holiday" + (year == null ? "" : " WHERE YEAR(holiday_date) = :y") + " ORDER BY holiday_date, id";
        var q = jdbc.sql(sql);
        if (year != null) {
            q = q.param("y", year);
        }
        return q.query((rs, n) -> holidayView(rs)).list();
    }

    @Transactional
    public HolidayView proposeHoliday(HolidayInput in) {
        access.require(MANAGE);
        if (in.date() == null || in.date().getYear() < 2000 || in.date().getYear() > 2200) {
            throw new Errors.RuleViolation("DATE_INVALID", "Give the date of the holiday");
        }
        var name = required(in.name(), 200, "Name the holiday");
        var authority = required(in.authority(), 300, "Cite the proclamation or memorandum circular that declares it");
        var reason = required(in.reason(), 1000, "Give a reason");
        if (in.kind() == null || !KINDS.contains(in.kind())) {
            throw new Errors.RuleViolation("KIND_INVALID", "Choose a regular holiday, a special non-working day or a work suspension");
        }
        if (jdbc.sql("SELECT COUNT(*) FROM wf.business_holiday WHERE holiday_date = :d AND status IN ('PENDING_APPROVAL', 'APPROVED', 'REMOVAL_PENDING')")
                .param("d", in.date()).query(Integer.class).single() > 0) {
            throw new Errors.Conflict("HOLIDAY_EXISTS", "That date is already in the calendar or waiting for approval");
        }
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO wf.business_holiday (public_id, holiday_date, name, kind, authority, status, proposed_by, proposed_at, proposal_reason, row_version)
                VALUES (:id, :d, :n, :k, :a, 'PENDING_APPROVAL', :by, :at, :r, 0)""").param("id", id).param("d", in.date()).param("n", name)
                .param("k", in.kind()).param("a", authority).param("by", actor()).param("at", utc(clock.now())).param("r", reason).update();
        audit.record(AuditEntry.of("workflow", "calendar", "HOLIDAY_PROPOSED").object("BusinessHoliday", id).reason(reason)
                .after(Map.of("date", in.date().toString(), "name", name, "kind", in.kind(), "authority", authority)).build());
        publish(new ph.gov.pcso.fas.shared.approval.ApprovalNotice.Awaiting("Holiday " + in.date() + ", " + name, APPROVE,
                ph.gov.pcso.fas.shared.security.AccessGuard.Scope.ANY, actor(), "/business-calendar"));
        return holiday(id);
    }

    @Transactional
    public HolidayView requestRemoval(UUID id, String reason) {
        access.require(MANAGE);
        var why = required(reason, 1000, "Give the reason for removing the holiday (e.g. the proclamation that moved it)");
        int n = jdbc.sql("""
                UPDATE wf.business_holiday SET status = 'REMOVAL_PENDING', removal_requested_by = :by, removal_requested_at = :at, removal_reason = :r,
                       row_version = row_version + 1
                WHERE public_id = :id AND status = 'APPROVED'""").param("by", actor()).param("at", utc(clock.now())).param("r", why)
                .param("id", id).update();
        if (n != 1) {
            throw new Errors.Conflict("HOLIDAY_STATUS", "Only an approved holiday can be removed");
        }
        audit.record(AuditEntry.of("workflow", "calendar", "HOLIDAY_REMOVAL_REQUESTED").object("BusinessHoliday", id).reason(why).build());
        var removed = holiday(id);
        publish(new ph.gov.pcso.fas.shared.approval.ApprovalNotice.Awaiting("Removal of the holiday " + removed.date() + ", " + removed.name(), APPROVE,
                ph.gov.pcso.fas.shared.security.AccessGuard.Scope.ANY, actor(), "/business-calendar"));
        return removed;
    }

    @Transactional
    public HolidayView decideHoliday(UUID id, boolean approve, String reason) {
        access.require(APPROVE);
        var h = holiday(id);
        long me = actor();
        if (!approve && (reason == null || reason.isBlank())) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required to reject");
        }
        var now = utc(clock.now());
        long preparer = jdbc.sql("SELECT CASE WHEN status = 'REMOVAL_PENDING' THEN removal_requested_by ELSE proposed_by END FROM wf.business_holiday WHERE public_id = :id")
                .param("id", id).query(Long.class).single();
        switch (h.status()) {
            case "PENDING_APPROVAL" -> {
                requireOther(id, "proposed_by", me);
                jdbc.sql("""
                        UPDATE wf.business_holiday SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :r, row_version = row_version + 1
                        WHERE public_id = :id AND status = 'PENDING_APPROVAL'""").param("s", approve ? "APPROVED" : "REJECTED").param("by", me)
                        .param("at", now).param("r", blankToNull(reason)).param("id", id).update();
            }
            case "REMOVAL_PENDING" -> {
                requireOther(id, "removal_requested_by", me);
                jdbc.sql("""
                        UPDATE wf.business_holiday SET status = :s, removal_decided_by = :by, removal_decided_at = :at, row_version = row_version + 1,
                               removal_reason = CASE WHEN :approve = 1 THEN removal_reason ELSE CONCAT(removal_reason, N' — removal refused: ', :r) END
                        WHERE public_id = :id AND status = 'REMOVAL_PENDING'""").param("s", approve ? "REMOVED" : "APPROVED").param("by", me)
                        .param("at", now).param("approve", approve ? 1 : 0).param("r", reason == null ? "" : reason.trim()).param("id", id).update();
            }
            default -> throw new Errors.Conflict("HOLIDAY_STATUS", "Nothing about this holiday is waiting for approval");
        }
        audit.record(AuditEntry.of("workflow", "calendar", approve ? "HOLIDAY_CHANGE_APPROVED" : "HOLIDAY_CHANGE_REJECTED").object("BusinessHoliday", id)
                .severity(AuditEntry.Severity.MEDIUM).reason(reason).before(Map.of("status", h.status())).build());
        publish(new ph.gov.pcso.fas.shared.approval.ApprovalNotice.Decided(("REMOVAL_PENDING".equals(h.status()) ? "Removal of the holiday " : "Holiday ")
                + h.date() + ", " + h.name(), approve, blankToNull(reason), preparer, me, "/business-calendar"));
        return holiday(id);
    }

    private void requireOther(UUID id, String column, long me) {
        var by = jdbc.sql("SELECT " + column + " FROM wf.business_holiday WHERE public_id = :id").param("id", id).query(Long.class).single();
        if (by == me) {
            audit.recordIndependently(AuditEntry.of("workflow", "calendar", "HOLIDAY_APPROVAL_BLOCKED").object("BusinessHoliday", id)
                    .outcome(AuditEntry.Outcome.DENIED).severity(AuditEntry.Severity.HIGH).reason("SOD-06").alert().build());
            throw new Errors.SodViolation("SOD-06", "A calendar change is approved by someone other than the person who proposed it");
        }
    }

    private HolidayView holiday(UUID id) {
        return jdbc.sql("SELECT * FROM wf.business_holiday WHERE public_id = :id").param("id", id).query((rs, n) -> holidayView(rs)).optional()
                .orElseThrow(() -> new Errors.NotFound("Holiday"));
    }

    private HolidayView holidayView(java.sql.ResultSet rs) throws java.sql.SQLException {
        var me = RequestContext.current().actorUserId();
        long proposer = rs.getLong("proposed_by");
        Long remover = (Long) rs.getObject("removal_requested_by", Long.class);
        boolean mine = me != null && ("REMOVAL_PENDING".equals(rs.getString("status")) ? remover != null && remover.equals(me) : proposer == me);
        return new HolidayView(rs.getObject("public_id", UUID.class), rs.getObject("holiday_date", LocalDate.class), rs.getString("name"),
                rs.getString("kind"), rs.getString("authority"), rs.getString("status"), name(proposer), instant(rs, "proposed_at"),
                rs.getString("proposal_reason"), name((Long) rs.getObject("decided_by", Long.class)),
                instant(rs, "decided_at"), rs.getString("decision_reason"),
                name(remover), rs.getString("removal_reason"), mine);
    }

    // --- office hours ---

    @Transactional(readOnly = true)
    public List<OfficeHoursView> officeHours() {
        access.require(READ);
        var today = clock.today();
        var inForce = jdbc.sql("SELECT TOP 1 id FROM wf.office_hours WHERE status = 'APPROVED' AND effective_from <= :d ORDER BY effective_from DESC, id DESC")
                .param("d", today).query(Long.class).optional().orElse(-1L);
        var me = RequestContext.current().actorUserId();
        return jdbc.sql("SELECT * FROM wf.office_hours ORDER BY effective_from DESC, id DESC").query((rs, n) -> {
            var h = new WorkingTime.Hours(rs.getObject("day_start", LocalTime.class), rs.getObject("day_end", LocalTime.class),
                    rs.getObject("break_start", LocalTime.class), rs.getObject("break_end", LocalTime.class), days(rs.getString("work_days")));
            Long proposer = (Long) rs.getObject("proposed_by", Long.class);
            return new OfficeHoursView(rs.getObject("public_id", UUID.class), rs.getObject("effective_from", LocalDate.class), h.start(), h.end(),
                    h.breakStart(), h.breakEnd(), h.days().stream().map(DayOfWeek::getValue).sorted().toList(), java.math.BigDecimal.valueOf(h.minutesPerDay()).divide(java.math.BigDecimal.valueOf(60), 2, java.math.RoundingMode.HALF_UP),
                    rs.getString("status"), rs.getLong("id") == inForce, proposer == null ? "Baseline (migration)" : name(proposer),
                    rs.getString("proposal_reason"), name((Long) rs.getObject("decided_by", Long.class)), rs.getString("decision_reason"),
                    proposer != null && proposer.equals(me));
        }).list();
    }

    @Transactional
    public OfficeHoursView proposeOfficeHours(OfficeHoursInput in) {
        access.require(MANAGE);
        var reason = required(in.reason(), 1000, "Give the reason and authority for the change");
        var from = in.effectiveFrom() == null ? clock.today() : in.effectiveFrom();
        if (from.isBefore(clock.today())) {
            throw new Errors.RuleViolation("EFFECTIVE_DATE_IN_PAST", "Office hours cannot change in the past");
        }
        if (in.dayStart() == null || in.dayEnd() == null || !in.dayEnd().isAfter(in.dayStart())) {
            throw new Errors.RuleViolation("HOURS_INVALID", "The office closes after it opens");
        }
        if ((in.breakStart() == null) != (in.breakEnd() == null)) {
            throw new Errors.RuleViolation("BREAK_INVALID", "Give both the start and end of the break, or neither");
        }
        if (in.breakStart() != null && !(in.breakStart().isAfter(in.dayStart()) && in.breakEnd().isAfter(in.breakStart())
                && in.breakEnd().isBefore(in.dayEnd()))) {
            throw new Errors.RuleViolation("BREAK_INVALID", "The break lies within the office hours");
        }
        if (in.workDays() == null || in.workDays().isEmpty() || in.workDays().stream().anyMatch(d -> d == null || d < 1 || d > 7)) {
            throw new Errors.RuleViolation("DAYS_INVALID", "Choose the working days of the week");
        }
        var id = UUID.randomUUID();
        var days = in.workDays().stream().distinct().sorted().map(String::valueOf).collect(Collectors.joining(","));
        jdbc.sql("""
                INSERT INTO wf.office_hours (public_id, effective_from, day_start, day_end, break_start, break_end, work_days, status, proposed_by, proposed_at,
                    proposal_reason, row_version)
                VALUES (:id, :f, :s, :e, :bs, :be, :w, 'PENDING_APPROVAL', :by, :at, :r, 0)""").param("id", id).param("f", from)
                .param("s", in.dayStart()).param("e", in.dayEnd()).param("bs", in.breakStart()).param("be", in.breakEnd()).param("w", days)
                .param("by", actor()).param("at", utc(clock.now())).param("r", reason).update();
        audit.record(AuditEntry.of("workflow", "calendar", "OFFICE_HOURS_PROPOSED").object("OfficeHours", id).reason(reason)
                .after(Map.of("effectiveFrom", from.toString(), "hours", in.dayStart() + "-" + in.dayEnd(), "days", days)).build());
        publish(new ph.gov.pcso.fas.shared.approval.ApprovalNotice.Awaiting("Office hours from " + from, APPROVE,
                ph.gov.pcso.fas.shared.security.AccessGuard.Scope.ANY, actor(), "/business-calendar"));
        return officeHours().stream().filter(v -> v.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional
    public OfficeHoursView decideOfficeHours(UUID id, boolean approve, String reason) {
        access.require(APPROVE);
        long me = actor();
        if (!approve && (reason == null || reason.isBlank())) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required to reject");
        }
        var row = jdbc.sql("SELECT proposed_by, status FROM wf.office_hours WHERE public_id = :id").param("id", id)
                .query((rs, n) -> new Object[] {rs.getObject(1, Long.class), rs.getString(2)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Office hours"));
        if (!"PENDING_APPROVAL".equals(row[1])) {
            throw new Errors.Conflict("OFFICE_HOURS_STATUS", "These office hours are not waiting for approval");
        }
        if (row[0] != null && (long) row[0] == me) {
            throw new Errors.SodViolation("SOD-06", "A calendar change is approved by someone other than the person who proposed it");
        }
        jdbc.sql("""
                UPDATE wf.office_hours SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :r, row_version = row_version + 1
                WHERE public_id = :id""").param("s", approve ? "APPROVED" : "REJECTED").param("by", me).param("at", utc(clock.now()))
                .param("r", blankToNull(reason)).param("id", id).update();
        audit.record(AuditEntry.of("workflow", "calendar", approve ? "OFFICE_HOURS_APPROVED" : "OFFICE_HOURS_REJECTED").object("OfficeHours", id)
                .severity(AuditEntry.Severity.MEDIUM).reason(reason).build());
        if (row[0] != null) {
            publish(new ph.gov.pcso.fas.shared.approval.ApprovalNotice.Decided("Office hours change", approve, blankToNull(reason), (long) row[0], me,
                    "/business-calendar"));
        }
        return officeHours().stream().filter(v -> v.id().equals(id)).findFirst().orElseThrow();
    }

    // --- helpers ---

    static Set<DayOfWeek> days(String csv) {
        return Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty()).map(s -> DayOfWeek.of(Integer.parseInt(s)))
                .collect(Collectors.toSet());
    }

    private String name(Long userId) {
        return userId == null ? null : users.find(userId).map(UserDirectory.UserRef::displayName).orElse("User " + userId);
    }

    private static String required(String s, int max, String message) {
        if (s == null || s.isBlank() || s.trim().length() > max) {
            throw new Errors.RuleViolation("REQUIRED", message + " (up to " + max + " characters)");
        }
        return s.trim();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static long actor() {
        var id = RequestContext.current().actorUserId();
        if (id == null) {
            throw new Errors.Forbidden("authenticated FAS user");
        }
        return id;
    }

    /** Timestamps are kept in UTC, as JPA writes them. */
    static java.time.LocalDateTime utc(Instant i) {
        return java.time.LocalDateTime.ofInstant(i, java.time.ZoneOffset.UTC);
    }

    static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        var t = rs.getObject(column, java.time.LocalDateTime.class);
        return t == null ? null : t.toInstant(java.time.ZoneOffset.UTC);
    }
}
