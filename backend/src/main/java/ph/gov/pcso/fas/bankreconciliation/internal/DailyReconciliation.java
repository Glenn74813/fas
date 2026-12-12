package ph.gov.pcso.fas.bankreconciliation.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.checkmanagement.CheckClearing;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.notifications.AlertSource;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The daily bank reconciliation (TOR 18.1, 18.4). Every night, and whenever a user asks, it goes over every bank
 * account (any number of them) for one business day: the checks issued (dated that day), released to payees
 * (disbursed) and cleared by the uploaded statement lines of that day; the list of checks still outstanding at the end
 * of the day, kept per account; and the statement balance reconciled with the books (outstanding checks, deposits in
 * transit, bank items not yet booked), per account and fund. Accounts whose figures do not agree, or whose statement
 * is missing, awaited or late by their schedule, are flagged. A later run of the same day replaces it as the current
 * one (earlier runs are kept). Someone with {@value StatementSchedules#REVIEW} reviews the current run, never the person
 * who ran it.
 */
@Service
class DailyReconciliation {

    private final JdbcClient jdbc;
    private final BankAccountDirectory banks;
    private final CheckClearing checks;
    private final ReconService recon;
    private final StatementSchedules schedules;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    DailyReconciliation(JdbcClient jdbc, BankAccountDirectory banks, CheckClearing checks, ReconService recon, StatementSchedules schedules,
            AccessGuard access, CurrentUser currentUser, UserDirectory users, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.banks = banks;
        this.checks = checks;
        this.recon = recon;
        this.schedules = schedules;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    record RunView(UUID id, LocalDate runDate, String runKind, String runBy, Instant runAt, int accountCount, int outstandingCount,
            BigDecimal outstandingTotal, int differenceCount, boolean current, String reviewedBy, Instant reviewedAt, String reviewNote) {
    }

    record AccountDay(UUID bankAccountId, String bankAccountCode, String bankName, String fundCode, String currency, int issuedCount,
            BigDecimal issuedAmount, int releasedCount, BigDecimal releasedAmount, int clearedCount, BigDecimal clearedAmount, int outstandingCount,
            BigDecimal outstandingAmount, BigDecimal inTransitAmount, int statementLines, int unmatchedLines, BigDecimal statementBalance,
            LocalDate statementDate, BigDecimal bookBalance, BigDecimal adjustedBank, BigDecimal adjustedBook, BigDecimal difference,
            boolean expectedFile, String status) {
    }

    /** Totals of a fund (peso accounts and foreign ones in their currency are totalled apart). */
    record FundTotal(String fundCode, String currency, int accounts, int notReconciled, int issuedCount, BigDecimal issuedAmount, int releasedCount,
            BigDecimal releasedAmount, int clearedCount, BigDecimal clearedAmount, int outstandingCount, BigDecimal outstandingAmount) {
    }

    record RunDetail(RunView run, List<AccountDay> accounts, List<FundTotal> funds) {
    }

    record OutstandingItem(String bankAccountCode, String fundCode, String currency, String checkNo, LocalDate checkDate, String payeeName,
            BigDecimal amount, String checkStatus, int daysOutstanding) {
    }

    // --- running ---

    /** Runs the day on request (a day not after today); it becomes the day's current run. */
    @Transactional
    public RunView run(LocalDate day) {
        access.require(ReconService.MATCH);
        var d = day == null ? clock.today() : day;
        if (d.isAfter(clock.today())) {
            throw new Errors.RuleViolation("FUTURE_DAY", "A day not yet ended cannot be reconciled in advance");
        }
        var id = store(d, "ON_DEMAND", currentUser.requireId());
        return runView(id).orElseThrow();
    }

    /** The nightly run of a day; skipped when a run of the day already started after the day ended (another node). */
    @Transactional
    public boolean runAsSystem(LocalDate day) {
        var end = day.plusDays(1).atStartOfDay(BusinessClock.BUSINESS_ZONE).toInstant();
        var done = jdbc.sql("SELECT COUNT(*) FROM brec.daily_run WITH (UPDLOCK, HOLDLOCK) WHERE run_date = :d AND current_run = 1 AND run_at >= :end")
                .param("d", day).param("end", Timestamp.from(end)).query(Long.class).single() > 0;
        if (done) {
            return false;
        }
        store(day, "SCHEDULED", null);
        return true;
    }

    /** The days of the last {@code back} days with no run since they ended (the nightly job runs them). */
    @Transactional(readOnly = true)
    public List<LocalDate> dueDays(LocalDate today, int back) {
        var out = new ArrayList<LocalDate>();
        for (var d = today.minusDays(back); d.isBefore(today); d = d.plusDays(1)) {
            var end = d.plusDays(1).atStartOfDay(BusinessClock.BUSINESS_ZONE).toInstant();
            if (jdbc.sql("SELECT COUNT(*) FROM brec.daily_run WHERE run_date = :d AND run_at >= :end").param("d", d)
                    .param("end", Timestamp.from(end)).query(Long.class).single() == 0) {
                out.add(d);
            }
        }
        return out;
    }

    private UUID store(LocalDate day, String kind, Long userId) {
        var working = schedules.workingDays();
        var today = clock.today();
        var rows = new ArrayList<Object[]>();
        int outstandingCount = 0;
        int notReconciled = 0;
        var outstandingPeso = BigDecimal.ZERO;
        var accounts = banks.all().stream().filter(BankAccountDirectory.BankAccountRef::active).toList();
        for (var bank : accounts) {
            var r = recon.compute(bank, day);
            var moved = checks.dayActivity(bank.id(), day);
            var issued = moved.stream().filter(CheckClearing.DayCheck::issued).toList();
            var released = moved.stream().filter(CheckClearing.DayCheck::released).toList();
            var cleared = moved.stream().filter(CheckClearing.DayCheck::cleared).toList();
            var lineCounts = jdbc.sql("""
                    SELECT COUNT(*), COALESCE(SUM(CASE WHEN status = 'UNMATCHED' THEN 1 ELSE 0 END), 0)
                    FROM brec.statement_line WHERE bank_account_id = :b AND txn_date = :d""").param("b", bank.id()).param("d", day)
                    .query((rs, n) -> new int[] {rs.getInt(1), rs.getInt(2)}).single();
            var schedule = schedules.inForce(bank.id(), "BANK_STATEMENT", day);
            var expected = schedule.isPresent() && StatementSchedules.expects(schedule.get(), day, working);
            String status;
            if (r.bankBalance() == null) {
                status = "NO_STATEMENT";
            } else if (expected && (r.bankBalanceDate() == null || r.bankBalanceDate().isBefore(day))
                    && schedules.latestOnHand(bank.id(), "BANK_STATEMENT").map(x -> x.isBefore(day)).orElse(true)) {
                status = schedules.late(schedule.get(), day, today, schedules.latestOnHand(bank.id(), "BANK_STATEMENT"), working)
                        ? "STATEMENT_LATE" : "AWAITING_FILE";
            } else {
                status = r.difference().signum() == 0 ? "RECONCILED" : "DIFFERENCE";
            }
            if (!"RECONCILED".equals(status)) {
                notReconciled++;
            }
            outstandingCount += r.outstandingChecks().size();
            if (!bank.foreign()) {
                outstandingPeso = outstandingPeso.add(r.outstandingChecksTotal());
            }
            rows.add(new Object[] {bank, r, issued, released, cleared, lineCounts, expected, status});
        }
        jdbc.sql("UPDATE brec.daily_run SET current_run = 0 WHERE run_date = :d AND current_run = 1").param("d", day).update();
        var id = UUID.randomUUID();
        var runId = jdbc.sql("""
                INSERT INTO brec.daily_run (public_id, run_date, run_kind, run_by, run_at, account_count, outstanding_count, outstanding_total,
                    difference_count, current_run)
                OUTPUT INSERTED.id
                VALUES (:id, :d, :k, :by, :at, :n, :oc, :ot, :dc, 1)""").param("id", id).param("d", day).param("k", kind)
                .param("by", userId, Types.BIGINT).param("at", Timestamp.from(clock.now())).param("n", accounts.size()).param("oc", outstandingCount)
                .param("ot", dec(outstandingPeso)).param("dc", notReconciled).query(Long.class).single();
        for (var row : rows) {
            var bank = (BankAccountDirectory.BankAccountRef) row[0];
            var r = (ReconService.Reconciliation) row[1];
            @SuppressWarnings("unchecked") var issued = (List<CheckClearing.DayCheck>) row[2];
            @SuppressWarnings("unchecked") var released = (List<CheckClearing.DayCheck>) row[3];
            @SuppressWarnings("unchecked") var cleared = (List<CheckClearing.DayCheck>) row[4];
            var counts = (int[]) row[5];
            var accountRowId = jdbc.sql("""
                    INSERT INTO brec.daily_run_account (run_id, bank_account_id, fund_code, currency, issued_count, issued_amount, released_count,
                        released_amount, cleared_count, cleared_amount, outstanding_count, outstanding_amount, in_transit_amount, statement_lines,
                        unmatched_lines, statement_balance, statement_date, book_balance, adjusted_bank, adjusted_book, difference, expected_file, status)
                    OUTPUT INSERTED.id
                    VALUES (:run, :b, :fund, :cur, :ic, :ia, :rc, :ra, :cc, :ca, :oc, :oa, :ta, :sl, :ul, :sb, :sd, :bb, :ab, :abk, :diff, :exp, :st)""")
                    .param("run", runId).param("b", bank.id()).param("fund", bank.fundCode()).param("cur", bank.currency() == null ? "PHP" : bank.currency())
                    .param("ic", issued.size()).param("ia", dec(sum(issued))).param("rc", released.size()).param("ra", dec(sum(released)))
                    .param("cc", cleared.size()).param("ca", dec(sum(cleared))).param("oc", r.outstandingChecks().size())
                    .param("oa", dec(r.outstandingChecksTotal())).param("ta", dec(r.depositsInTransitTotal())).param("sl", counts[0])
                    .param("ul", counts[1]).param("sb", r.bankBalance() == null ? new SqlParameterValue(Types.DECIMAL, null) : dec(r.bankBalance()))
                    .param("sd", r.bankBalanceDate(), Types.DATE).param("bb", dec(r.bookBalance()))
                    .param("ab", r.adjustedBankBalance() == null ? new SqlParameterValue(Types.DECIMAL, null) : dec(r.adjustedBankBalance()))
                    .param("abk", dec(r.adjustedBookBalance()))
                    .param("diff", r.difference() == null ? new SqlParameterValue(Types.DECIMAL, null) : dec(r.difference()))
                    .param("exp", (Boolean) row[6]).param("st", (String) row[7]).query(Long.class).single();
            for (var c : r.outstandingChecks()) {
                jdbc.sql("""
                        INSERT INTO brec.daily_outstanding (run_account_id, check_public_id, check_no, check_date, payee_name, amount, check_status,
                            days_outstanding)
                        VALUES (:a, :c, :no, :d, :p, :amt, :s, :days)""").param("a", accountRowId).param("c", c.checkId()).param("no", c.checkNo())
                        .param("d", c.checkDate()).param("p", c.payeeName()).param("amt", dec(c.amount())).param("s", c.status())
                        .param("days", (int) Math.max(0, ChronoUnit.DAYS.between(c.checkDate(), day))).update();
            }
        }
        audit.record(AuditEntry.of("bankreconciliation", "daily", "DAILY_RECONCILIATION_RUN").object("DailyReconciliation", id)
                .transactionRef(day.toString()).after(Map.of("kind", kind, "accounts", Integer.toString(accounts.size()),
                        "outstandingChecks", Integer.toString(outstandingCount), "notReconciled", Integer.toString(notReconciled)))
                .build());
        return id;
    }

    // --- reading ---

    @Transactional(readOnly = true)
    public List<RunView> runs(LocalDate from, LocalDate to, boolean currentOnly) {
        access.require(ReconService.READ);
        var t = to == null ? clock.today() : to;
        var f = from == null ? t.minusDays(31) : from;
        return jdbc.sql(RUN_SELECT + " WHERE run_date BETWEEN :f AND :t AND (:c = 0 OR current_run = 1) ORDER BY run_date DESC, id DESC")
                .param("f", f).param("t", t).param("c", currentOnly ? 1 : 0).query(this::runRow).list();
    }

    @Transactional(readOnly = true)
    public RunDetail detail(UUID runId, String fundCode) {
        access.require(ReconService.READ);
        var run = runView(runId).orElseThrow(() -> new Errors.NotFound("Daily reconciliation"));
        var accounts = jdbc.sql("""
                SELECT b.public_id, b.code, b.bank_name, a.fund_code, a.currency, a.issued_count, a.issued_amount, a.released_count, a.released_amount,
                       a.cleared_count, a.cleared_amount, a.outstanding_count, a.outstanding_amount, a.in_transit_amount, a.statement_lines,
                       a.unmatched_lines, a.statement_balance, a.statement_date, a.book_balance, a.adjusted_bank, a.adjusted_book, a.difference,
                       a.expected_file, a.status
                FROM brec.daily_run_account a JOIN brec.daily_run r ON r.id = a.run_id JOIN cash.bank_account b ON b.id = a.bank_account_id
                WHERE r.public_id = :id AND (:fund IS NULL OR a.fund_code = :fund) ORDER BY a.fund_code, b.code""")
                .param("id", runId).param("fund", blank(fundCode), Types.NVARCHAR)
                .query((rs, n) -> new AccountDay(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getInt(6), money(rs.getBigDecimal(7)), rs.getInt(8), money(rs.getBigDecimal(9)), rs.getInt(10), money(rs.getBigDecimal(11)),
                        rs.getInt(12), money(rs.getBigDecimal(13)), money(rs.getBigDecimal(14)), rs.getInt(15), rs.getInt(16),
                        money(rs.getBigDecimal(17)), rs.getObject(18, LocalDate.class), money(rs.getBigDecimal(19)), money(rs.getBigDecimal(20)),
                        money(rs.getBigDecimal(21)), money(rs.getBigDecimal(22)), rs.getBoolean(23), rs.getString(24))).list();
        var funds = new java.util.LinkedHashMap<String, FundTotal>();
        for (var a : accounts) {
            var key = a.fundCode() + "|" + a.currency();
            var f = funds.getOrDefault(key, new FundTotal(a.fundCode(), a.currency(), 0, 0, 0, BigDecimal.ZERO, 0, BigDecimal.ZERO, 0, BigDecimal.ZERO,
                    0, BigDecimal.ZERO));
            funds.put(key, new FundTotal(f.fundCode(), f.currency(), f.accounts() + 1, f.notReconciled() + ("RECONCILED".equals(a.status()) ? 0 : 1),
                    f.issuedCount() + a.issuedCount(), f.issuedAmount().add(a.issuedAmount()), f.releasedCount() + a.releasedCount(),
                    f.releasedAmount().add(a.releasedAmount()), f.clearedCount() + a.clearedCount(), f.clearedAmount().add(a.clearedAmount()),
                    f.outstandingCount() + a.outstandingCount(), f.outstandingAmount().add(a.outstandingAmount())));
        }
        return new RunDetail(run, accounts, List.copyOf(funds.values()));
    }

    /** The day's outstanding checks list of the run: one account, or every account when none is named. */
    @Transactional(readOnly = true)
    public List<OutstandingItem> outstanding(UUID runId, UUID bankAccountId) {
        access.require(ReconService.READ);
        runView(runId).orElseThrow(() -> new Errors.NotFound("Daily reconciliation"));
        var bank = bankAccountId == null ? null : banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account")).id();
        return jdbc.sql("""
                SELECT b.code, a.fund_code, a.currency, o.check_no, o.check_date, o.payee_name, o.amount, o.check_status, o.days_outstanding
                FROM brec.daily_outstanding o JOIN brec.daily_run_account a ON a.id = o.run_account_id JOIN brec.daily_run r ON r.id = a.run_id
                JOIN cash.bank_account b ON b.id = a.bank_account_id
                WHERE r.public_id = :id AND (:b IS NULL OR a.bank_account_id = :b) ORDER BY b.code, o.check_date, o.check_no""")
                .param("id", runId).param("b", bank, Types.BIGINT)
                .query((rs, n) -> new OutstandingItem(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getObject(5, LocalDate.class), rs.getString(6), money(rs.getBigDecimal(7)), rs.getString(8), rs.getInt(9))).list();
    }

    /** The outstanding checks list as CSV (audited: a payee list leaves the system). */
    @Transactional
    public byte[] outstandingCsv(UUID runId, UUID bankAccountId) {
        var run = runView(runId).orElseThrow(() -> new Errors.NotFound("Daily reconciliation"));
        var items = outstanding(runId, bankAccountId);
        var sb = new StringBuilder("Bank account,Fund,Currency,Check no.,Check date,Payee,Amount,Status,Days outstanding\r\n");
        for (var i : items) {
            sb.append(String.join(",", Csv.cell(i.bankAccountCode()), Csv.cell(i.fundCode()), Csv.cell(i.currency()), Csv.cell(i.checkNo()),
                    i.checkDate().toString(), Csv.cell(i.payeeName()), i.amount().toPlainString(), Csv.cell(i.checkStatus()),
                    Integer.toString(i.daysOutstanding()))).append("\r\n");
        }
        audit.record(AuditEntry.of("bankreconciliation", "daily", "OUTSTANDING_CHECKS_DOWNLOADED").object("DailyReconciliation", runId)
                .transactionRef(run.runDate().toString()).after(Map.of("rows", Integer.toString(items.size()))).build());
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** Reviews the day's current run (TOR 18.4); not by the person who ran it. */
    @Transactional
    public RunView review(UUID runId, String note) {
        access.require(StatementSchedules.REVIEW);
        var run = runView(runId).orElseThrow(() -> new Errors.NotFound("Daily reconciliation"));
        if (!run.current()) {
            throw new Errors.Conflict("RUN_REPLACED", "A later run of " + run.runDate() + " replaced this one; review the current run");
        }
        if (run.reviewedAt() != null) {
            throw new Errors.Conflict("RUN_REVIEWED", "The run is already reviewed");
        }
        var me = currentUser.requireId();
        var runBy = jdbc.sql("SELECT run_by FROM brec.daily_run WHERE public_id = :id").param("id", runId).query((rs, n) -> (Long) rs.getObject(1, Long.class))
                .optional().orElse(null);
        if (runBy != null && runBy == me) {
            throw new Errors.RuleViolation("SEGREGATION_OF_DUTIES", "Someone other than the person who ran the reconciliation reviews it");
        }
        var why = blank(note);
        if (run.differenceCount() > 0 && why == null) {
            throw new Errors.RuleViolation("NOTE_REQUIRED", run.differenceCount() + " account(s) are not reconciled: say what is being done about them");
        }
        if (why != null && why.length() > 1000) {
            throw new Errors.RuleViolation("TOO_LONG", "The remarks are limited to 1,000 characters");
        }
        jdbc.sql("UPDATE brec.daily_run SET reviewed_by = :by, reviewed_at = :at, review_note = :n WHERE public_id = :id AND reviewed_at IS NULL")
                .param("by", me).param("at", Timestamp.from(clock.now())).param("n", why, Types.NVARCHAR).param("id", runId).update();
        audit.record(AuditEntry.of("bankreconciliation", "daily", "DAILY_RECONCILIATION_REVIEWED").object("DailyReconciliation", runId)
                .transactionRef(run.runDate().toString()).reason(why).build());
        return runView(runId).orElseThrow();
    }

    /** Accounts not reconciled in the latest current run not yet reviewed (for the alert). */
    List<AlertSource.Item> openDifferences() {
        var latest = jdbc.sql(RUN_SELECT + " WHERE current_run = 1 AND reviewed_at IS NULL ORDER BY run_date DESC").query(this::runRow).list();
        if (latest.isEmpty()) {
            return List.of();
        }
        var run = latest.get(0);
        return jdbc.sql("""
                SELECT b.code, a.status, a.difference FROM brec.daily_run_account a JOIN brec.daily_run r ON r.id = a.run_id
                JOIN cash.bank_account b ON b.id = a.bank_account_id WHERE r.public_id = :id AND a.status <> 'RECONCILED' ORDER BY b.code""")
                .param("id", run.id()).query((rs, n) -> new AlertSource.Item(rs.getString(1) + " on " + run.runDate() + ": " + statusText(rs.getString(2))
                        + (rs.getBigDecimal(3) != null && rs.getBigDecimal(3).signum() != 0 ? " (" + rs.getBigDecimal(3).setScale(2, RoundingMode.HALF_UP).toPlainString() + ")" : ""),
                        "/bank-reconciliation?tab=daily")).list();
    }

    static String statusText(String status) {
        return switch (status) {
            case "DIFFERENCE" -> "does not reconcile";
            case "NO_STATEMENT" -> "no bank statement on file";
            case "AWAITING_FILE" -> "the bank's file is awaited";
            case "STATEMENT_LATE" -> "the bank's file is late";
            default -> "reconciled";
        };
    }

    private static final String RUN_SELECT = """
            SELECT public_id, run_date, run_kind, run_by, run_at, account_count, outstanding_count, outstanding_total, difference_count, current_run,
                   reviewed_by, reviewed_at, review_note FROM brec.daily_run""";

    private Optional<RunView> runView(UUID id) {
        return jdbc.sql(RUN_SELECT + " WHERE public_id = :id").param("id", id).query(this::runRow).optional();
    }

    private RunView runRow(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        var by = rs.getObject(4) == null ? null : rs.getLong(4);
        var reviewer = rs.getObject(11) == null ? null : rs.getLong(11);
        var reviewedAt = rs.getTimestamp(12);
        return new RunView(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class), rs.getString(3), by == null ? "Nightly job" : name(by),
                rs.getTimestamp(5).toInstant(), rs.getInt(6), rs.getInt(7), money(rs.getBigDecimal(8)), rs.getInt(9), rs.getBoolean(10),
                reviewer == null ? null : name(reviewer), reviewedAt == null ? null : reviewedAt.toInstant(), rs.getString(13));
    }

    private String name(long userId) {
        return users.find(userId).map(UserDirectory.UserRef::displayName).orElse("user " + userId);
    }

    private static BigDecimal sum(List<CheckClearing.DayCheck> checks) {
        return checks.stream().map(CheckClearing.DayCheck::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal money(BigDecimal v) {
        return v == null ? null : v.setScale(2, RoundingMode.HALF_UP);
    }

    private static SqlParameterValue dec(BigDecimal v) {
        return new SqlParameterValue(Types.DECIMAL, 4, v.setScale(4, RoundingMode.HALF_UP));
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}

/** CSV cells: quoted when needed; a leading formula character is neutralised (spreadsheet injection). */
final class Csv {

    private Csv() {
    }

    static String cell(String v) {
        if (v == null) {
            return "";
        }
        var s = v;
        if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0) {
            s = "'" + s;
        }
        return s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r") || s.contains(";") || s.contains("\t")
                ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }
}

/** Runs the daily bank reconciliation of the days just ended, after midnight (TOR 18.1, 18.4). */
@Component
class DailyReconciliationJob {

    private static final Logger log = LoggerFactory.getLogger(DailyReconciliationJob.class);

    private final DailyReconciliation daily;
    private final BusinessClock clock;
    private final boolean enabled;

    DailyReconciliationJob(DailyReconciliation daily, BusinessClock clock, @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.daily = daily;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${fas.brec.daily-run-cron:0 45 0 * * *}", zone = "Asia/Manila")
    void scheduled() {
        if (!enabled) {
            return;
        }
        RequestContext.set(RequestContext.system("brec-daily-reconciliation"));
        try {
            int ran = 0;
            for (var d : daily.dueDays(clock.today(), 3)) {
                try {
                    if (daily.runAsSystem(d)) {
                        ran++;
                    }
                } catch (RuntimeException e) {
                    log.warn("The daily bank reconciliation of {} could not be run: {}", d, e.getMessage());
                }
            }
            if (ran > 0) {
                log.info("Ran the daily bank reconciliation of {} day(s)", ran);
            }
        } catch (RuntimeException e) {
            log.warn("The daily bank reconciliation could not be run: {}", e.getMessage());
        } finally {
            RequestContext.clear();
        }
    }
}

/** Alerts of the daily bank reconciliation and the statement schedules (TOR 18.2, 18.4). */
@Configuration
class DailyReconciliationAlerts {

    @Bean
    AlertSource brecNotReconciledAlert(DailyReconciliation daily) {
        return AlertSource.of("BREC_NOT_RECONCILED", "Bank accounts not reconciled",
                "bank accounts that do not reconcile, or whose statement is missing or late, in the latest daily reconciliation not yet reviewed",
                ReconService.READ, null, (today, days) -> daily.openDifferences());
    }

    @Bean
    AlertSource brecLateFileAlert(StatementSchedules schedules) {
        return AlertSource.of("BREC_FILE_LATE", "Bank files not received on schedule",
                "bank and investment statements the bank has not sent by their schedule", ReconService.READ, null,
                (today, days) -> schedules.lateFiles(today).stream().map(l -> new AlertSource.Item(l.bankAccountCode() + ": the "
                        + StatementSchedules.kindName(l.fileKind()) + " of " + l.expectedFor() + " has not been received"
                        + (l.latestOnHand() == null ? "" : " (latest on hand: " + l.latestOnHand() + ")"), "/bank-reconciliation?tab=schedules")).toList());
    }
}
