package ph.gov.pcso.fas.financialreporting.internal;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.reporting.NoteSchedule;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Notes to the financial statements of a fiscal year (PPSAS 1; GAM Vol. I ch. 19): numbered notes the accountant
 * writes (accounting policies, explanations), each optionally with a schedule, either the closing balances of chosen
 * accounts this year and last, or a schedule a module provides ({@link NoteSchedule}, e.g. the PPE roll-forward).
 * A note is final once someone other than its writer approves it; changing an approved note makes it a draft again.
 */
@Service
class StatementNotes {

    static final String APPROVE = "rpt:statement:approve";

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ChartApi chart;
    private final LedgerApi ledger;
    private final List<NoteSchedule> schedules;

    private final FrApprovals approvals;

    StatementNotes(JdbcClient jdbc, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, ChartApi chart, LedgerApi ledger,
            List<NoteSchedule> schedules, FrApprovals approvals) {
        this.approvals = approvals;
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.chart = chart;
        this.ledger = ledger;
        this.schedules = schedules;
    }

    record NoteInput(int yearNo, int noteNo, String title, String body, List<String> accounts, String scheduleCode) {
    }

    record NoteView(UUID id, int yearNo, int noteNo, String title, String body, List<String> accounts, String scheduleCode, String status,
            String preparedBy, String approvedBy, boolean mine) {
    }

    record ScheduleView(String code, String title) {
    }

    /** A note's schedule: headings and rows of printed amounts. */
    record Schedule(String title, List<String> columns, List<List<String>> rows) {
    }

    @Transactional(readOnly = true)
    public List<NoteView> list(int yearNo) {
        access.require(StatementService.READ);
        return jdbc.sql(SELECT + " WHERE n.year_no = :y ORDER BY n.note_no").param("y", yearNo).query((rs, i) -> view(rs)).list();
    }

    /** The module schedules a note can carry, for the user's permissions. */
    public List<ScheduleView> schedules() {
        access.require(StatementService.READ);
        return schedules.stream().filter(s -> access.can(s.permission(), AccessGuard.Scope.ANY)).map(s -> new ScheduleView(s.code(), s.title())).toList();
    }

    @Transactional
    public NoteView create(NoteInput in) {
        access.require(StatementService.MANAGE);
        check(in);
        if (jdbc.sql("SELECT COUNT(*) FROM rpt.statement_note WHERE year_no = :y AND note_no = :n").param("y", in.yearNo()).param("n", in.noteNo())
                .query(Integer.class).single() > 0) {
            throw new Errors.Conflict("NOTE_EXISTS", "Note " + in.noteNo() + " of " + in.yearNo() + " is already written; change it instead");
        }
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO rpt.statement_note (public_id, year_no, note_no, title, body, accounts, schedule_code, status, prepared_by, prepared_at)
                VALUES (:id, :y, :n, :t, :b, :a, :s, 'DRAFT', :by, :at)""").param("id", id).param("y", in.yearNo()).param("n", in.noteNo())
                .param("t", in.title().trim()).param("b", in.body().trim()).param("a", text(accounts(in))).param("s", text(blank(in.scheduleCode())))
                .param("by", currentUser.requireId()).param("at", Timestamp.from(clock.now())).update();
        audit.record(AuditEntry.of("financialreporting", "statement", "STATEMENT_NOTE_WRITTEN").object("StatementNote", in.yearNo() + "-" + in.noteNo())
                .after(java.util.Map.of("title", in.title().trim())).build());
        approvals.submit(FrApprovals.NOTE, id, "Note " + in.noteNo() + " of " + in.yearNo() + ": " + in.title().trim(), null, null, null);
        return get(id);
    }

    @Transactional
    public NoteView update(UUID id, NoteInput in) {
        access.require(StatementService.MANAGE);
        var before = get(id);
        check(in);
        if (in.yearNo() != before.yearNo() || in.noteNo() != before.noteNo()) {
            throw new Errors.RuleViolation("NOTE_MOVED", "A note keeps its year and number; write a new note for another");
        }
        // a changed note is the writer's again and waits for approval anew
        jdbc.sql("""
                UPDATE rpt.statement_note SET title = :t, body = :b, accounts = :a, schedule_code = :s, status = 'DRAFT', prepared_by = :by, prepared_at = :at,
                       approved_by = NULL, approved_at = NULL WHERE public_id = :id""").param("t", in.title().trim()).param("b", in.body().trim())
                .param("a", text(accounts(in))).param("s", text(blank(in.scheduleCode()))).param("by", currentUser.requireId())
                .param("at", Timestamp.from(clock.now())).param("id", id).update();
        audit.record(AuditEntry.of("financialreporting", "statement", "STATEMENT_NOTE_CHANGED").object("StatementNote", before.yearNo() + "-" + before.noteNo())
                .before(java.util.Map.of("title", before.title(), "status", before.status())).after(java.util.Map.of("title", in.title().trim())).build());
        approvals.submit(FrApprovals.NOTE, id, "Note " + in.noteNo() + " of " + in.yearNo() + ": " + in.title().trim(), null, null, null);
        return get(id);
    }

    @Transactional
    public NoteView approve(UUID id) {
        access.require(APPROVE);
        var n = get(id);
        if (n.mine()) {
            throw new Errors.SodViolation("SOD-NOTE", "A note is approved by someone other than the person who wrote it");
        }
        if ("APPROVED".equals(n.status())) {
            return n;
        }
        if (!approvals.proceed(FrApprovals.NOTE, id)) {
            return get(id);
        }
        jdbc.sql("UPDATE rpt.statement_note SET status = 'APPROVED', approved_by = :by, approved_at = :at WHERE public_id = :id")
                .param("by", currentUser.requireId()).param("at", Timestamp.from(clock.now())).param("id", id).update();
        audit.record(AuditEntry.of("financialreporting", "statement", "STATEMENT_NOTE_APPROVED").object("StatementNote", n.yearNo() + "-" + n.noteNo()).build());
        return get(id);
    }

    @Transactional
    public void delete(UUID id) {
        access.require(StatementService.MANAGE);
        var n = get(id);
        if ("APPROVED".equals(n.status())) {
            throw new Errors.RuleViolation("NOTE_APPROVED", "An approved note is kept; change it if it needs correcting");
        }
        approvals.withdraw(FrApprovals.NOTE, id, "The note was deleted");
        jdbc.sql("DELETE FROM rpt.statement_note WHERE public_id = :id").param("id", id).update();
        audit.record(AuditEntry.of("financialreporting", "statement", "STATEMENT_NOTE_DELETED").object("StatementNote", n.yearNo() + "-" + n.noteNo()).build());
    }

    /** The schedule a note carries as of a date: its accounts this year and last, or its module schedule; null if none. */
    @Transactional(readOnly = true)
    public Schedule schedule(NoteView n, LocalDate asOf) {
        if (n.scheduleCode() != null) {
            var s = schedules.stream().filter(x -> x.code().equals(n.scheduleCode())).findFirst().orElse(null);
            return s == null ? null : new Schedule(s.title(), s.columns(), s.rows(asOf));
        }
        if (n.accounts().isEmpty()) {
            return null;
        }
        var lastYear = asOf.minusYears(1);
        var names = new java.util.HashMap<String, String>();
        chart.chartOn(asOf).forEach(a -> names.put(a.code(), a.name()));
        var rows = new ArrayList<List<String>>();
        var total = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO};
        var funds = jdbc.sql("SELECT code FROM org.fund ORDER BY code").query(String.class).list();
        for (var code : n.accounts()) {
            var now = BigDecimal.ZERO;
            var before = BigDecimal.ZERO;
            for (var f : funds) {
                now = now.add(ledger.bookBalanceAsOf(code, f, asOf));
                before = before.add(ledger.bookBalanceAsOf(code, f, lastYear));
            }
            total[0] = total[0].add(now);
            total[1] = total[1].add(before);
            rows.add(List.of(code + " " + names.getOrDefault(code, ""), amount(now), amount(before)));
        }
        rows.add(List.of("Total", amount(total[0]), amount(total[1])));
        return new Schedule("", List.of("Account", String.valueOf(asOf.getYear()), String.valueOf(lastYear.getYear())), rows);
    }

    private static String amount(BigDecimal v) {
        return ph.gov.pcso.fas.documents.DocumentFormat.amount(v);
    }

    private NoteView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE n.public_id = :id").param("id", id).query((rs, i) -> view(rs)).optional()
                .orElseThrow(() -> new Errors.NotFound("Note " + id));
    }

    private void check(NoteInput in) {
        if (in.yearNo() < 2000 || in.yearNo() > 2200) {
            throw new Errors.RuleViolation("YEAR_INVALID", "Give the fiscal year of the statements (2000-2200)");
        }
        if (in.noteNo() < 1 || in.noteNo() > 99) {
            throw new Errors.RuleViolation("NOTE_NO_INVALID", "Notes are numbered 1 to 99");
        }
        if (in.title() == null || in.title().isBlank() || in.title().length() > 200) {
            throw new Errors.RuleViolation("REQUIRED", "Give the note a title of up to 200 characters");
        }
        if (in.body() == null || in.body().isBlank() || in.body().length() > 20_000) {
            throw new Errors.RuleViolation("REQUIRED", "Write the note (up to 20,000 characters)");
        }
        var accounts = accounts(in);
        if (!accounts.isEmpty() && blank(in.scheduleCode()) != null) {
            throw new Errors.RuleViolation("ONE_SCHEDULE", "A note carries either accounts or a module's schedule, not both");
        }
        if (accounts.size() > 40) {
            throw new Errors.RuleViolation("TOO_MANY", "A note breaks down at most 40 accounts");
        }
        var known = new java.util.HashSet<String>();
        chart.chartOn(LocalDate.of(in.yearNo(), 12, 31)).forEach(a -> known.add(a.code()));
        for (var a : accounts) {
            if (!known.contains(a)) {
                throw new Errors.RuleViolation("UNKNOWN_ACCOUNT", "Account " + a + " is not in the chart of " + in.yearNo());
            }
        }
        var code = blank(in.scheduleCode());
        if (code != null && schedules.stream().noneMatch(s -> s.code().equals(code))) {
            throw new Errors.RuleViolation("UNKNOWN_SCHEDULE", "There is no schedule " + code);
        }
    }

    private static List<String> accounts(NoteInput in) {
        return in.accounts() == null ? List.of() : in.accounts().stream().filter(a -> a != null && !a.isBlank()).map(String::trim).distinct().toList();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static SqlParameterValue text(Object v) {
        var s = v instanceof List<?> l ? (l.isEmpty() ? null : String.join(",", l.stream().map(Object::toString).toList())) : (String) v;
        return new SqlParameterValue(java.sql.Types.NVARCHAR, s);
    }

    private NoteView view(java.sql.ResultSet rs) throws java.sql.SQLException {
        var accounts = rs.getString("accounts");
        return new NoteView(rs.getObject("public_id", UUID.class), rs.getInt("year_no"), rs.getInt("note_no"), rs.getString("title"), rs.getString("body"),
                accounts == null ? List.of() : Arrays.asList(accounts.split(",")), rs.getString("schedule_code"), rs.getString("status"),
                rs.getString("preparer"), rs.getString("approver"), rs.getLong("prepared_by") == currentUser.requireId());
    }

    private static final String SELECT = """
            SELECT n.public_id, n.year_no, n.note_no, n.title, n.body, n.accounts, n.schedule_code, n.status, n.prepared_by,
                   p.display_name AS preparer, a.display_name AS approver
            FROM rpt.statement_note n JOIN iam.v_user p ON p.id = n.prepared_by LEFT JOIN iam.v_user a ON a.id = n.approved_by""";
}

@RestController
@RequestMapping("/api/v1/reports/statement-notes")
class StatementNotesController {

    private final StatementNotes notes;

    StatementNotesController(StatementNotes notes) {
        this.notes = notes;
    }

    @GetMapping
    public List<StatementNotes.NoteView> list(@RequestParam int year) {
        return notes.list(year);
    }

    @GetMapping("/schedules")
    public List<StatementNotes.ScheduleView> schedules() {
        return notes.schedules();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public StatementNotes.NoteView create(@RequestBody StatementNotes.NoteInput body) {
        return notes.create(body);
    }

    @PutMapping("/{id}")
    public StatementNotes.NoteView update(@PathVariable UUID id, @RequestBody StatementNotes.NoteInput body) {
        return notes.update(id, body);
    }

    @PostMapping("/{id}/approve")
    public StatementNotes.NoteView approve(@PathVariable UUID id) {
        return notes.approve(id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        notes.delete(id);
    }
}
