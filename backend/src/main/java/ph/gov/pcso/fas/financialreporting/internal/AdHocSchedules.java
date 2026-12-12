package ph.gov.pcso.fas.financialreporting.internal;

import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.notifications.NotificationApi;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Scheduled ad hoc reports (TOR 6.2, 6.11): a user has a saved report (their own or one shared with them) run daily,
 * weekly, monthly, quarterly, semi-annually or yearly over a range of dates relative to the run (the previous day, week,
 * month, quarter, half or year, or the month or year to date). Each run executes as that user, so it holds only the
 * records the user may read on the day; its CSV is kept for the user to download and the user is told through the bell
 * (and by e-mail when an address is on file). A run that fails is recorded on the schedule and retried next time.
 */
@Service
class AdHocSchedules {

    private static final Logger log = LoggerFactory.getLogger(AdHocSchedules.class);

    static final Set<String> FREQUENCIES = Set.of("DAILY", "WEEKLY", "MONTHLY", "QUARTERLY", "SEMI_ANNUAL", "YEARLY");
    static final Set<String> RANGES = Set.of("PREVIOUS_DAY", "PREVIOUS_WEEK", "PREVIOUS_MONTH", "PREVIOUS_QUARTER", "PREVIOUS_HALF", "PREVIOUS_YEAR",
            "MONTH_TO_DATE", "YEAR_TO_DATE");

    private final AdHocReportService adhoc;
    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final NotificationApi notifications;
    private final TransactionTemplate tx;
    private final boolean enabled;

    AdHocSchedules(AdHocReportService adhoc, JdbcClient jdbc, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            NotificationApi notifications, TransactionTemplate tx, @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.adhoc = adhoc;
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.notifications = notifications;
        this.tx = tx;
        this.enabled = enabled;
    }

    record ScheduleRequest(UUID reportId, String frequency, String dateRange) {
    }

    record ScheduleView(UUID id, UUID reportId, String reportName, String frequency, String dateRange, LocalDate nextRunOn, boolean active,
            LocalDateTime lastRunAt, String lastError) {
    }

    record OutputView(UUID id, LocalDateTime runAt, LocalDate from, LocalDate to, String fileName, int rows, boolean truncated) {
    }

    // --- dates ---

    /** The dates a run on {@code day} covers. */
    static LocalDate[] range(String dateRange, LocalDate day) {
        return switch (dateRange) {
            case "PREVIOUS_DAY" -> new LocalDate[] {day.minusDays(1), day.minusDays(1)};
            case "PREVIOUS_WEEK" -> {
                var monday = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1);
                yield new LocalDate[] {monday, monday.plusDays(6)};
            }
            case "PREVIOUS_MONTH" -> {
                var first = day.withDayOfMonth(1).minusMonths(1);
                yield new LocalDate[] {first, first.withDayOfMonth(first.lengthOfMonth())};
            }
            case "PREVIOUS_QUARTER" -> {
                var first = LocalDate.of(day.getYear(), ((day.getMonthValue() - 1) / 3) * 3 + 1, 1).minusMonths(3);
                yield new LocalDate[] {first, first.plusMonths(3).minusDays(1)};
            }
            case "PREVIOUS_HALF" -> {
                var first = LocalDate.of(day.getYear(), day.getMonthValue() <= 6 ? 1 : 7, 1).minusMonths(6);
                yield new LocalDate[] {first, first.plusMonths(6).minusDays(1)};
            }
            case "PREVIOUS_YEAR" -> new LocalDate[] {LocalDate.of(day.getYear() - 1, 1, 1), LocalDate.of(day.getYear() - 1, 12, 31)};
            case "MONTH_TO_DATE" -> new LocalDate[] {day.withDayOfMonth(1), day};
            case "YEAR_TO_DATE" -> new LocalDate[] {day.withDayOfYear(1), day};
            default -> throw new Errors.RuleViolation("INVALID_RANGE", "Unknown date range " + dateRange);
        };
    }

    /** The first run day after {@code day} for the frequency (each on the first day of its week, month, quarter, half or year). */
    static LocalDate next(String frequency, LocalDate day) {
        return switch (frequency) {
            case "DAILY" -> day.plusDays(1);
            case "WEEKLY" -> day.with(TemporalAdjusters.next(DayOfWeek.MONDAY));
            case "MONTHLY" -> day.withDayOfMonth(1).plusMonths(1);
            case "QUARTERLY" -> LocalDate.of(day.getYear(), ((day.getMonthValue() - 1) / 3) * 3 + 1, 1).plusMonths(3);
            case "SEMI_ANNUAL" -> LocalDate.of(day.getYear(), day.getMonthValue() <= 6 ? 1 : 7, 1).plusMonths(6);
            case "YEARLY" -> LocalDate.of(day.getYear() + 1, 1, 1);
            default -> throw new Errors.RuleViolation("INVALID_FREQUENCY", "Unknown frequency " + frequency);
        };
    }

    // --- the user's schedules ---

    public List<ScheduleView> mine() {
        access.require(AdHocReportService.RUN);
        return jdbc.sql("""
                SELECT s.public_id, r.public_id, r.name, s.frequency, s.date_range, s.next_run_on, s.active, s.last_run_at, s.last_error
                FROM rpt.adhoc_schedule s JOIN rpt.adhoc_report r ON r.id = s.report_id
                WHERE s.user_id = :me ORDER BY s.active DESC, r.name
                """).param("me", currentUser.requireId()).query((rs, n) -> new ScheduleView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getString(3), rs.getString(4), rs.getString(5), rs.getObject(6, LocalDate.class), rs.getBoolean(7),
                rs.getObject(8, LocalDateTime.class), rs.getString(9))).list();
    }

    public ScheduleView schedule(ScheduleRequest in) {
        access.require(AdHocReportService.RUN);
        var me = currentUser.requireId();
        var frequency = upper(in.frequency());
        var range = upper(in.dateRange());
        if (!FREQUENCIES.contains(frequency)) {
            throw new Errors.RuleViolation("INVALID_FREQUENCY", "Run it daily, weekly, monthly, quarterly, semi-annually or yearly");
        }
        if (!RANGES.contains(range)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Choose the dates each run covers");
        }
        // only a report the user can see: their own or one shared with them, on records they may read
        var report = adhoc.saved().stream().filter(s -> s.id().equals(in.reportId())).findFirst()
                .orElseThrow(() -> new Errors.NotFound("Report " + in.reportId()));
        var id = UUID.randomUUID();
        var nextRun = next(frequency, clock.today());
        return tx.execute(s -> {
            var active = jdbc.sql("""
                    SELECT COUNT(*) FROM rpt.adhoc_schedule s JOIN rpt.adhoc_report r ON r.id = s.report_id
                    WHERE r.public_id = :r AND s.user_id = :me AND s.active = 1""").param("r", report.id()).param("me", me).query(Long.class).single();
            if (active > 0) {
                throw new Errors.Conflict("ADHOC_ALREADY_SCHEDULED", "You already have " + report.name() + " on a schedule; cancel it first");
            }
            jdbc.sql("""
                    INSERT INTO rpt.adhoc_schedule (public_id, report_id, user_id, frequency, date_range, next_run_on, active, created_at, row_version)
                    SELECT :id, r.id, :me, :f, :range, :next, 1, :now, 0 FROM rpt.adhoc_report r WHERE r.public_id = :r
                    """).param("id", id).param("me", me).param("f", frequency).param("range", range).param("next", nextRun)
                    .param("now", utc(clock.now())).param("r", report.id()).update();
            audit.record(AuditEntry.of("financialreporting", "adhoc", "ADHOC_REPORT_SCHEDULED").object("AdHocReport", report.id())
                    .transactionRef(report.name() + " " + frequency + " " + range).build());
            return find(id, me);
        });
    }

    public void cancel(UUID id) {
        access.require(AdHocReportService.RUN);
        var me = currentUser.requireId();
        find(id, me);
        tx.executeWithoutResult(s -> {
            jdbc.sql("UPDATE rpt.adhoc_schedule SET active = 0, row_version = row_version + 1 WHERE public_id = :id").param("id", id).update();
            audit.record(AuditEntry.of("financialreporting", "adhoc", "ADHOC_SCHEDULE_CANCELLED").object("AdHocSchedule", id).build());
        });
    }

    /** Runs one of the user's schedules now, for the dates it would cover today (its next run day stays). */
    public OutputView runNow(UUID id) {
        access.require(AdHocReportService.RUN);
        var me = currentUser.requireId();
        var v = find(id, me);
        if (!v.active()) {
            throw new Errors.RuleViolation("ADHOC_SCHEDULE_CANCELLED", "This schedule was cancelled");
        }
        return run(id, clock.today(), false);
    }

    public List<OutputView> outputs(UUID scheduleId) {
        access.require(AdHocReportService.RUN);
        var me = currentUser.requireId();
        find(scheduleId, me);
        return jdbc.sql("""
                SELECT TOP 50 o.public_id, o.run_at, o.range_from, o.range_to, o.file_name, o.row_count, o.truncated
                FROM rpt.adhoc_schedule_output o JOIN rpt.adhoc_schedule s ON s.id = o.schedule_id
                WHERE s.public_id = :id ORDER BY o.run_at DESC, o.id DESC
                """).param("id", scheduleId).query((rs, n) -> new OutputView(rs.getObject(1, UUID.class), rs.getObject(2, LocalDateTime.class),
                rs.getObject(3, LocalDate.class), rs.getObject(4, LocalDate.class), rs.getString(5), rs.getInt(6), rs.getBoolean(7))).list();
    }

    record File(String name, String content) {
    }

    /** A kept run's CSV, for the schedule's own user only. */
    public File output(UUID outputId) {
        access.require(AdHocReportService.RUN);
        var me = currentUser.requireId();
        var f = jdbc.sql("""
                SELECT o.file_name, o.content FROM rpt.adhoc_schedule_output o JOIN rpt.adhoc_schedule s ON s.id = o.schedule_id
                WHERE o.public_id = :id AND s.user_id = :me""").param("id", outputId).param("me", me)
                .query((rs, n) -> new File(rs.getString(1), rs.getString(2))).optional().orElseThrow(() -> new Errors.NotFound("Report run " + outputId));
        tx.executeWithoutResult(s -> audit.record(AuditEntry.of("financialreporting", "adhoc", "ADHOC_SCHEDULE_OUTPUT_DOWNLOADED")
                .object("AdHocScheduleOutput", outputId).build()));
        return f;
    }

    // --- the job ---

    @Scheduled(cron = "${fas.reporting.adhoc-schedule-cron:0 30 6 * * *}", zone = "Asia/Manila")
    void scheduled() {
        if (!enabled) {
            return;
        }
        RequestContext.set(RequestContext.system("rpt-adhoc-schedules"));
        try {
            runDue(clock.today());
        } finally {
            RequestContext.clear();
        }
    }

    /** Runs every active schedule due on or before {@code today}; @return the number run. */
    int runDue(LocalDate today) {
        var due = jdbc.sql("SELECT public_id FROM rpt.adhoc_schedule WHERE active = 1 AND next_run_on <= :d ORDER BY id").param("d", today)
                .query(UUID.class).list();
        int done = 0;
        for (var id : due) {
            try {
                run(id, today, true);
                done++;
            } catch (RuntimeException e) {
                log.warn("Scheduled ad hoc report {} failed: {}", id, e.getMessage());
            }
        }
        return done;
    }

    private OutputView run(UUID scheduleId, LocalDate day, boolean advance) {
        var row = jdbc.sql("""
                SELECT s.id, s.user_id, s.frequency, s.date_range, r.public_id, r.name FROM rpt.adhoc_schedule s
                JOIN rpt.adhoc_report r ON r.id = s.report_id WHERE s.public_id = :id""").param("id", scheduleId)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getObject(5, UUID.class), rs.getString(6)})
                .single();
        long user = (Long) row[1];
        var dates = range((String) row[3], day);
        var previous = RequestContext.current();
        RequestContext.set((previous == null ? RequestContext.system("rpt-adhoc-schedules") : previous).withActor(user, null, "scheduled report"));
        try {
            return tx.execute(s -> {
                var report = adhoc.saved().stream().filter(v -> v.id().equals(row[4])).findFirst()
                        .orElseThrow(() -> new Errors.NotFound("The report is no longer available to you"));
                var csv = adhoc.export(new AdHocReportService.RunRequest(report.definition(), dates[0], dates[1]));
                var outputId = UUID.randomUUID();
                var now = clock.now();
                var rows = (int) csv.content().chars().filter(c -> c == '\n').count() - 1;
                jdbc.sql("""
                        INSERT INTO rpt.adhoc_schedule_output (public_id, schedule_id, run_at, range_from, range_to, file_name, content, row_count, truncated)
                        VALUES (:id, :s, :at, :from, :to, :name, :content, :rows, :t)""").param("id", outputId).param("s", row[0]).param("at", utc(now))
                        .param("from", dates[0]).param("to", dates[1]).param("name", csv.fileName()).param("content", csv.content())
                        .param("rows", Math.max(0, rows)).param("t", csv.truncated()).update();
                jdbc.sql("""
                        UPDATE rpt.adhoc_schedule SET last_run_at = :at, last_error = NULL, row_version = row_version + 1
                        %s WHERE id = :s""".formatted(advance ? ", next_run_on = :next" : "")).param("at", utc(now)).param("s", row[0])
                        .params(advance ? java.util.Map.of("next", next((String) row[2], day)) : java.util.Map.of()).update();
                notifications.notify(new NotificationApi.Notice(user, "REPORT", "Your scheduled report " + row[5] + " is ready",
                        "The report for " + ReportColumns.rangeLabel(dates[0], dates[1]) + " is ready to download under Ad hoc reports, Scheduled.",
                        "/adhoc-reports?tab=schedules"));
                return new OutputView(outputId, utc(now), dates[0], dates[1], csv.fileName(), Math.max(0, rows), csv.truncated());
            });
        } catch (RuntimeException e) {
            var message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            tx.executeWithoutResult(s -> jdbc.sql("""
                    UPDATE rpt.adhoc_schedule SET last_run_at = :at, last_error = :e, row_version = row_version + 1 %s WHERE id = :s"""
                    .formatted(advance ? ", next_run_on = :next" : "")).param("at", utc(clock.now())).param("e", message.length() > 500 ? message.substring(0, 500) : message)
                    .param("s", row[0]).params(advance ? java.util.Map.of("next", next((String) row[2], day)) : java.util.Map.of()).update());
            tx.executeWithoutResult(s -> notifications.notify(new NotificationApi.Notice(user, "REPORT", "Your scheduled report " + row[5] + " could not run",
                    message, "/adhoc-reports?tab=schedules")));
            throw e;
        } finally {
            RequestContext.set(previous);
        }
    }

    private ScheduleView find(UUID id, long me) {
        return jdbc.sql("""
                SELECT s.public_id, r.public_id, r.name, s.frequency, s.date_range, s.next_run_on, s.active, s.last_run_at, s.last_error
                FROM rpt.adhoc_schedule s JOIN rpt.adhoc_report r ON r.id = s.report_id WHERE s.public_id = :id AND s.user_id = :me
                """).param("id", id).param("me", me).query((rs, n) -> new ScheduleView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getString(3), rs.getString(4), rs.getString(5), rs.getObject(6, LocalDate.class), rs.getBoolean(7),
                rs.getObject(8, LocalDateTime.class), rs.getString(9))).optional().orElseThrow(() -> new Errors.NotFound("Schedule " + id));
    }

    private static String upper(String s) {
        return s == null ? "" : s.trim().toUpperCase(Locale.ROOT);
    }

    private static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }
}

@RestController
@RequestMapping("/api/v1/reports/adhoc")
class AdHocScheduleController {

    private final AdHocSchedules schedules;

    AdHocScheduleController(AdHocSchedules schedules) {
        this.schedules = schedules;
    }

    @GetMapping("/schedules")
    public List<AdHocSchedules.ScheduleView> schedules() {
        return schedules.mine();
    }

    @PostMapping("/schedules")
    public AdHocSchedules.ScheduleView schedule(@RequestBody AdHocSchedules.ScheduleRequest in) {
        return schedules.schedule(in);
    }

    @PostMapping("/schedules/{id}/cancel")
    public ResponseEntity<Void> cancel(@PathVariable UUID id) {
        schedules.cancel(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/schedules/{id}/run")
    public AdHocSchedules.OutputView runNow(@PathVariable UUID id) {
        return schedules.runNow(id);
    }

    @GetMapping("/schedules/{id}/outputs")
    public List<AdHocSchedules.OutputView> outputs(@PathVariable UUID id) {
        return schedules.outputs(id);
    }

    @GetMapping(value = "/outputs/{id}", produces = "text/csv")
    public ResponseEntity<byte[]> output(@PathVariable UUID id) {
        var f = schedules.output(id);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + f.name() + "\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8)).body(f.content().getBytes(StandardCharsets.UTF_8));
    }
}
