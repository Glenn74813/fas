package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.notifications.AlertSource;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * The daily posting proof (TOR 14.1: A/P entries reach the general ledger). For one business day it records the
 * payables documents finalised that day (approved vouchers, approved matched invoices, posted expense schedule months,
 * checks prepared and cash payments of vouchers) and their journals, every finalised document without a posted journal,
 * every voucher whose journal credits the supplier with another amount, and the supplier-tagged AP ledger beside the
 * general ledger movement of the payables accounts, flagging the lines that name no supplier. The nightly job runs the
 * days just ended; a user may run any past day again. An accountant other than the person who ran it reviews each day.
 */
@Service
class DailyPostingProof {

    static final String REVIEW = "ap:ledger:review";
    static final String REVIEW_DAYS_KEY = "ap.daily-posting-review-days";
    static final int DEFAULT_REVIEW_DAYS = 2;

    record Item(String kind, String kindName, String document, String path, String journalNo, String accountCode, BigDecimal amount, String detail) {
    }

    record Day(UUID id, LocalDate date, int documents, int journals, int missingJournals, int amountDifferences, int untaggedLines, BigDecimal glDebit,
            BigDecimal glCredit, BigDecimal apLedger, BigDecimal generalLedger, BigDecimal difference, boolean agrees, boolean reviewRequired, int runs,
            Instant runAt, String runBy, String reviewedBy, Instant reviewedAt, String reviewNote, long rowVersion, String status, List<Item> items,
            List<PayablesRecords.ControlRow> controls) {
    }

    /** What one run found, before it is stored. */
    record Result(int documents, int journals, int missing, int amountDifferences, int untagged, BigDecimal glDebit, BigDecimal glCredit,
            BigDecimal apLedger, BigDecimal generalLedger, List<Item> items, int controlDifferences) {

        BigDecimal difference() {
            return ApLedgerReports.r(generalLedger.subtract(apLedger));
        }

        boolean agrees() {
            return missing == 0 && amountDifferences == 0 && untagged == 0 && controlDifferences == 0 && difference().signum() == 0;
        }

        boolean empty() {
            return documents == 0 && glDebit.signum() == 0 && glCredit.signum() == 0;
        }
    }

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final UserDirectory users;
    private final AuditTrail audit;
    private final ConfigLookup config;
    private final PayablesRecords records;

    DailyPostingProof(JdbcClient jdbc, AccessGuard access, BusinessClock clock, UserDirectory users, AuditTrail audit, ConfigLookup config,
            PayablesRecords records) {
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
        this.users = users;
        this.audit = audit;
        this.config = config;
        this.records = records;
    }

    /** Runs the proof of a past day (or today, so far) for the signed-in user ("Run now"). */
    @Transactional
    public Day runNow(LocalDate date) {
        if (!access.can(REVIEW, AccessGuard.Scope.ANY)) {
            access.require(VoucherService.CREATE);
        }
        if (date == null || date.isAfter(clock.today())) {
            throw new Errors.RuleViolation("FUTURE_DATE", "Run the proof for today or an earlier day");
        }
        store(date, RequestContext.current().actorUserId());
        return get(date);
    }

    /**
     * Runs the proof as the nightly job (no user). Several application nodes may run the job: a day is taken under a
     * range lock, and a day another node has proved since the job started is left alone; returns whether it ran.
     */
    @Transactional
    public boolean runAsSystem(LocalDate date) {
        return runAsSystem(date, null);
    }

    /** As {@link #runAsSystem(LocalDate)}; a day the job (on any node) proved at or after {@code notBefore} is skipped. */
    @Transactional
    public boolean runAsSystem(LocalDate date, Instant notBefore) {
        // the day's row (or its key range) is locked until this transaction ends: a second node waits, then sees it was just run
        var lastSystemRun = jdbc.sql("SELECT run_at FROM ap.daily_posting WITH (UPDLOCK, HOLDLOCK) WHERE business_date = :d AND run_by IS NULL")
                .param("d", date).query(LocalDateTime.class).optional();
        var justRun = notBefore != null && lastSystemRun.isPresent() && !lastSystemRun.get().isBefore(LocalDateTime.ofInstant(notBefore, ZoneOffset.UTC));
        if (justRun) {
            return false;
        }
        store(date, null);
        return true;
    }

    /**
     * The days the nightly job proves: those of the last {@code daysBack} days with no proof yet, or run before they
     * ended and not reviewed; and every proved day (in a period not hard-closed) whose figures may have changed because
     * a journal dated on or before it, touching the payables accounts or from payables, was posted after its proof ran.
     */
    @Transactional(readOnly = true)
    public List<LocalDate> dueDays(LocalDate today, int daysBack) {
        var out = new java.util.TreeSet<LocalDate>();
        for (var d = today.minusDays(daysBack); d.isBefore(today); d = d.plusDays(1)) {
            var done = jdbc.sql("SELECT COUNT(*) FROM ap.daily_posting WHERE business_date = :d AND (reviewed_by IS NOT NULL OR run_at >= :end)")
                    .param("d", d).param("end", utc(d.plusDays(1))).query(Long.class).single() > 0;
            if (!done) {
                out.add(d);
            }
        }
        out.addAll(jdbc.sql("""
                SELECT TOP 100 p.business_date FROM ap.daily_posting p
                WHERE p.business_date < :today
                  AND EXISTS (SELECT 1 FROM acct.accounting_period ap WHERE ap.kind = 'REGULAR' AND p.business_date BETWEEN ap.start_date AND ap.end_date
                              AND ap.status <> 'HARD_CLOSED')
                  AND EXISTS (SELECT 1 FROM acct.journal j WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date <= p.business_date
                              AND j.posted_at > p.run_at
                              AND (j.source_module = '""" + VoucherService.MODULE + """
                ' OR EXISTS (SELECT 1 FROM acct.journal_line l WHERE l.journal_id = j.id AND l.account_id IN (""" + ApLedgerReports.PAYABLES_ACCOUNTS + """
                ))))
                ORDER BY p.business_date""").param("today", today).query(LocalDate.class).list());
        return new ArrayList<>(out);
    }

    Result compute(LocalDate date) {
        var start = utc(date);
        var end = utc(date.plusDays(1));
        var items = new ArrayList<Item>();
        int[] counts = new int[3]; // documents, missing, amount differences
        var journals = new java.util.HashSet<Long>();
        jdbc.sql("""
                SELECT x.kind, x.ref, x.path, x.amount, j.id, j.status, j.journal_no, x.compare_by, sc.c, sc.d, j.total_debit
                FROM (
                  SELECT 'DISBURSEMENT_VOUCHER' AS kind, d.dv_no AS ref, CONCAT('/payables?id=', LOWER(CONVERT(NVARCHAR(36), d.public_id))) AS path,
                         d.net_amount AS amount, d.journal_id AS jid, CASE WHEN d.currency_code IS NULL THEN 'CREDIT' ELSE '' END AS compare_by
                  FROM ap.disbursement_voucher d
                  WHERE d.approved_at >= :s AND d.approved_at < :e AND d.approved_by IS NOT NULL
                    AND d.status IN ('APPROVED', 'PAID', 'CANCEL_PENDING', 'CANCELLED')
                  UNION ALL
                  SELECT 'SUPPLIER_INVOICE', i.invoice_no, CONCAT('/payables?tab=invoices&invoice=', LOWER(CONVERT(NVARCHAR(36), i.public_id))),
                         i.total_amount, i.journal_id, 'CREDIT'
                  FROM ap.supplier_invoice i WHERE i.decided_at >= :s AND i.decided_at < :e AND i.status IN ('APPROVED', 'VOUCHERED', 'PAID')
                  UNION ALL
                  SELECT 'EXPENSE_SCHEDULE', CONCAT('#', x.schedule_id, ' month ', x.period_no), '/expense-schedules', x.amount, x.journal_id, 'TOTAL'
                  FROM ap.expense_schedule_line x WHERE x.posted_at >= :s AND x.posted_at < :e
                  UNION ALL
                  SELECT 'CHECK', c.check_no, '/checks', cd.net_amount, c.journal_id, CASE WHEN cd.currency_code IS NULL THEN 'DEBIT' ELSE '' END
                  FROM chk.[check] c JOIN ap.disbursement_voucher cd ON cd.id = c.dv_id
                  WHERE c.prepared_at >= :s AND c.prepared_at < :e AND c.journal_id IS NOT NULL
                  UNION ALL
                  SELECT 'CASH_PAYMENT', p.dv_no, '/cash', p.amount, p.journal_id, 'DEBIT' FROM cash.cash_payment p WHERE p.payment_date = :d
                ) x
                LEFT JOIN acct.journal j ON j.public_id = x.jid
                OUTER APPLY (SELECT SUM(jl.credit) AS c, SUM(jl.debit) AS d FROM acct.journal_line jl
                             WHERE jl.journal_id = j.id AND jl.subledger_type = 'SUPPLIER' AND jl.subledger_ref IS NOT NULL) sc
                ORDER BY x.kind, x.ref""").param("s", start).param("e", end).param("d", date)
                .query((rs, n) -> {
                    counts[0]++;
                    var kind = rs.getString(1);
                    var document = ApLedgerReports.sourceName(kind) + " " + rs.getString(2);
                    var amount = ApLedgerReports.r(rs.getBigDecimal(4));
                    var journalId = rs.getObject(5) == null ? null : rs.getLong(5);
                    var status = rs.getString(6);
                    if (journalId == null) {
                        counts[1]++;
                        items.add(item("MISSING_JOURNAL", document, rs.getString(3), null, null, amount, "Finalised without a journal in the general ledger"));
                    } else if (!"POSTED".equals(status) && !"REVERSED".equals(status)) {
                        counts[1]++;
                        items.add(item("NOT_POSTED", document, rs.getString(3), rs.getString(7), null, amount,
                                "Its journal is not posted (" + ApLedgerReports.sourceName(status).toLowerCase(java.util.Locale.ROOT) + ")"));
                    } else {
                        journals.add(journalId);
                        var by = rs.getString(8);
                        var posted = switch (by) {
                            case "CREDIT" -> ApLedgerReports.r(rs.getBigDecimal(9));
                            case "DEBIT" -> ApLedgerReports.r(rs.getBigDecimal(10));
                            case "TOTAL" -> ApLedgerReports.r(rs.getBigDecimal(11));
                            default -> null;
                        };
                        if (posted != null && posted.compareTo(amount) != 0) {
                            counts[2]++;
                            var what = switch (by) {
                                case "CREDIT" -> "The journal credits the supplier ";
                                case "DEBIT" -> "The journal debits the supplier's payable ";
                                default -> "The journal totals ";
                            };
                            items.add(item("AMOUNT_DIFFERENCE", document, rs.getString(3), rs.getString(7), null, amount, what + DocumentFormat.amount(posted)
                                    + "; the document's amount is " + DocumentFormat.amount(amount)));
                        }
                    }
                    return Boolean.TRUE;
                }).list();
        var totals = jdbc.sql("""
                SELECT SUM(l.debit), SUM(l.credit),
                       SUM(CASE WHEN l.subledger_type = 'SUPPLIER' AND l.subledger_ref IS NOT NULL THEN l.credit - l.debit ELSE 0 END),
                       SUM(l.credit - l.debit),
                       SUM(CASE WHEN l.subledger_type = 'SUPPLIER' AND l.subledger_ref IS NOT NULL THEN 0 ELSE 1 END)
                FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date = :d AND l.account_id IN (""" + ApLedgerReports.PAYABLES_ACCOUNTS + ")")
                .param("d", date)
                .query((rs, n) -> new Object[] {ApLedgerReports.r(rs.getBigDecimal(1)), ApLedgerReports.r(rs.getBigDecimal(2)),
                        ApLedgerReports.r(rs.getBigDecimal(3)), ApLedgerReports.r(rs.getBigDecimal(4)), rs.getInt(5)}).single();
        jdbc.sql("SELECT TOP 200 j.journal_no, LOWER(CONVERT(NVARCHAR(36), j.public_id)), " + ApLedgerReports.SOURCE_TYPE
                + ", COALESCE(pl.source_ref, j.source_ref), a.code, l.credit - l.debit FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id"
                + " JOIN acct.account a ON a.id = l.account_id" + ApLedgerReports.LINK + """
                WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date = :d AND l.account_id IN (""" + ApLedgerReports.PAYABLES_ACCOUNTS + """
                ) AND NOT (l.subledger_type = 'SUPPLIER' AND l.subledger_ref IS NOT NULL) ORDER BY j.journal_no, l.line_no""")
                .param("d", date)
                .query((rs, n) -> items.add(item("UNTAGGED_LINE", ApLedgerReports.sourceName(rs.getString(3)) + (rs.getString(4) == null ? "" : " " + rs.getString(4)),
                        "/journals?id=" + rs.getString(2), rs.getString(1), rs.getString(5), ApLedgerReports.r(rs.getBigDecimal(6)),
                        "Posted to a payables account without naming a supplier"))).list();
        // the control: the payables records at the end of the day against the control balance of each payables account
        int controlDifferences = 0;
        for (var c : records.controls(date, null)) {
            if (c.difference().signum() != 0) {
                controlDifferences++;
                items.add(item("AMOUNT_DIFFERENCE", CONTROL_DOCUMENT + c.accountCode(), "/ap-ledger?tab=ledger", null, c.accountCode(), c.difference(),
                        "Open vouchers and invoices " + DocumentFormat.amount(c.subsidiary()) + "; general ledger balance " + DocumentFormat.amount(c.control())
                                + " at the end of the day"));
            }
        }
        return new Result(counts[0], journals.size(), counts[1], counts[2], (Integer) totals[4], (BigDecimal) totals[0], (BigDecimal) totals[1],
                (BigDecimal) totals[2], (BigDecimal) totals[3], items, controlDifferences);
    }

    /** The document of a control difference item (the schema keeps it as an amount difference with its account). */
    static final String CONTROL_DOCUMENT = "Payables records against control account ";

    private void store(LocalDate date, Long actor) {
        var r = compute(date);
        var now = LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
        var existing = jdbc.sql("""
                SELECT id, documents, journals, missing_journals, amount_differences, untagged_lines, ap_ledger_total, gl_total, reviewed_by, row_version,
                       gl_debit, gl_credit, difference
                FROM ap.daily_posting WITH (UPDLOCK, HOLDLOCK) WHERE business_date = :d""").param("d", date)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6), rs.getBigDecimal(7),
                        rs.getBigDecimal(8), rs.getObject(9) == null ? null : rs.getLong(9), rs.getLong(10), rs.getBigDecimal(11), rs.getBigDecimal(12),
                        rs.getBigDecimal(13)}).optional();
        long id;
        if (existing.isEmpty()) {
            id = jdbc.sql("""
                    INSERT INTO ap.daily_posting (public_id, business_date, documents, journals, missing_journals, amount_differences, untagged_lines,
                        gl_debit, gl_credit, ap_ledger_total, gl_total, difference, agrees, review_required, runs, run_at, run_by, row_version)
                    OUTPUT INSERTED.id
                    VALUES (:pid, :d, :docs, :journals, :missing, :amounts, :untagged, :gld, :glc, :ap, :gl, :diff, :agrees, :required, 1, :now, :by, 0)""")
                    .param("pid", UUID.randomUUID()).param("d", date).params(figures(r)).param("now", now).param("by", new SqlParameterValue(Types.BIGINT, actor))
                    .query(Long.class).single();
        } else {
            var e = existing.get();
            id = (Long) e[0];
            var unchanged = (Integer) e[1] == r.documents() && (Integer) e[2] == r.journals() && (Integer) e[3] == r.missing()
                    && (Integer) e[4] == r.amountDifferences() && (Integer) e[5] == r.untagged() && ((BigDecimal) e[6]).compareTo(r.apLedger()) == 0
                    && ((BigDecimal) e[7]).compareTo(r.generalLedger()) == 0 && ((BigDecimal) e[10]).compareTo(r.glDebit()) == 0
                    && ((BigDecimal) e[11]).compareTo(r.glCredit()) == 0 && ((BigDecimal) e[12]).compareTo(r.difference()) == 0
                    && sameItems(id, r.items());
            var reviewer = (Long) e[8];
            // a review stands while the figures it saw stand, and while its reviewer is not the one running the day again
            var keepReview = reviewer != null && unchanged && !Objects.equals(reviewer, actor);
            jdbc.sql("""
                    UPDATE ap.daily_posting SET documents = :docs, journals = :journals, missing_journals = :missing, amount_differences = :amounts,
                        untagged_lines = :untagged, gl_debit = :gld, gl_credit = :glc, ap_ledger_total = :ap, gl_total = :gl, difference = :diff,
                        agrees = :agrees, review_required = :required, runs = runs + 1, run_at = :now, run_by = :by,
                        reviewed_by = CASE WHEN :keep = 1 THEN reviewed_by END, reviewed_at = CASE WHEN :keep = 1 THEN reviewed_at END,
                        review_note = CASE WHEN :keep = 1 THEN review_note END, row_version = row_version + 1
                    WHERE id = :id""").params(figures(r)).param("now", now).param("by", new SqlParameterValue(Types.BIGINT, actor))
                    .param("keep", keepReview ? 1 : 0).param("id", id).update();
            jdbc.sql("DELETE FROM ap.daily_posting_item WHERE daily_posting_id = :id").param("id", id).update();
            if (reviewer != null && !keepReview) {
                audit.record(AuditEntry.of(VoucherService.MODULE, "ledger", "AP_POSTING_REVIEW_CLEARED").object("DailyPosting", date.toString())
                        .reason("Run again with different figures, or by its reviewer; to be reviewed again").build());
            }
        }
        int no = 1;
        for (var i : r.items()) {
            jdbc.sql("""
                    INSERT INTO ap.daily_posting_item (daily_posting_id, line_no, kind, document, path, journal_no, account_code, amount, detail)
                    VALUES (:day, :no, :kind, :doc, :path, :jno, :acct, :amount, :detail)""")
                    .param("day", id).param("no", no++).param("kind", i.kind()).param("doc", cut(i.document(), 200)).param("path", cut(i.path(), 300))
                    .param("jno", new SqlParameterValue(Types.NVARCHAR, i.journalNo())).param("acct", new SqlParameterValue(Types.NVARCHAR, i.accountCode()))
                    .param("amount", i.amount() == null ? new SqlParameterValue(Types.DECIMAL, null) : new SqlParameterValue(Types.DECIMAL, 4, i.amount().setScale(4)))
                    .param("detail", cut(i.detail(), 500)).update();
        }
        audit.record(AuditEntry.of(VoucherService.MODULE, "ledger", "AP_POSTING_PROOF_RUN").object("DailyPosting", date.toString())
                .after(Map.of("agrees", r.agrees(), "documents", r.documents(), "missingJournals", r.missing(), "difference", r.difference().toPlainString(),
                        "by", actor == null ? "nightly job" : "user"))
                .build());
    }

    /** Whether the exceptions found are the ones the review saw (kind, document, account and amount). */
    private boolean sameItems(long dayId, List<Item> now) {
        var before = jdbc.sql("SELECT kind, document, account_code, amount FROM ap.daily_posting_item WHERE daily_posting_id = :id ORDER BY line_no")
                .param("id", dayId).query((rs, n) -> rs.getString(1) + "|" + rs.getString(2) + "|" + rs.getString(3) + "|"
                        + (rs.getBigDecimal(4) == null ? "" : ApLedgerReports.r(rs.getBigDecimal(4)).toPlainString())).list();
        var after = now.stream().map(i -> i.kind() + "|" + cut(i.document(), 200) + "|" + i.accountCode() + "|"
                + (i.amount() == null ? "" : ApLedgerReports.r(i.amount()).toPlainString())).toList();
        return before.equals(after);
    }

    private static Map<String, Object> figures(Result r) {
        var m = new java.util.HashMap<String, Object>();
        m.put("docs", r.documents());
        m.put("journals", r.journals());
        m.put("missing", r.missing());
        m.put("amounts", r.amountDifferences());
        m.put("untagged", r.untagged());
        m.put("gld", dec(r.glDebit()));
        m.put("glc", dec(r.glCredit()));
        m.put("ap", dec(r.apLedger()));
        m.put("gl", dec(r.generalLedger()));
        m.put("diff", dec(r.difference()));
        m.put("agrees", r.agrees());
        m.put("required", !r.empty());
        return m;
    }

    /** The accountant's review: someone other than the person who ran it, after the day has ended; a note when it does not agree. */
    @Transactional
    public Day review(LocalDate date, String note, Long rowVersion) {
        access.require(REVIEW);
        var me = RequestContext.current().actorUserId();
        var row = jdbc.sql("SELECT id, run_by, reviewed_by, agrees, row_version FROM ap.daily_posting WITH (UPDLOCK) WHERE business_date = :d")
                .param("d", date).query((rs, n) -> new Object[] {rs.getLong(1), rs.getObject(2) == null ? null : rs.getLong(2),
                        rs.getObject(3) == null ? null : rs.getLong(3), rs.getBoolean(4), rs.getLong(5)}).optional()
                .orElseThrow(() -> new Errors.NotFound("The posting proof of " + date + " (run it first)"));
        if (!date.isBefore(clock.today())) {
            throw new Errors.RuleViolation("DAY_NOT_ENDED", "Review a day after it has ended; postings may still be made today");
        }
        if (rowVersion == null) {
            throw new Errors.RuleViolation("ROW_VERSION_REQUIRED", "Open the proof again and review the figures shown");
        }
        if (!rowVersion.equals(row[4])) {
            throw new Errors.Conflict("STALE", "The proof was run again since you opened it; look at the new figures and review again");
        }
        if (row[2] != null) {
            throw new Errors.Conflict("ALREADY_REVIEWED", "This day was already reviewed");
        }
        if (Objects.equals(row[1], me)) {
            throw new Errors.RuleViolation("SAME_PERSON", "You ran this proof; another accountant reviews it (or let the nightly job run it again)");
        }
        var text = note == null || note.isBlank() ? null : note.trim();
        if (!(Boolean) row[3] && text == null) {
            throw new Errors.RuleViolation("NOTE_REQUIRED", "The day does not agree: say what was found and what is being done about it");
        }
        if (text != null && text.length() > 1000) {
            throw new Errors.RuleViolation("TOO_LONG", "A note of up to 1,000 characters");
        }
        jdbc.sql("""
                UPDATE ap.daily_posting SET reviewed_by = :me, reviewed_at = :now, review_note = :note, row_version = row_version + 1
                WHERE id = :id""").param("me", me).param("now", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC))
                .param("note", new SqlParameterValue(Types.NVARCHAR, text)).param("id", row[0]).update();
        audit.record(AuditEntry.of(VoucherService.MODULE, "ledger", "AP_POSTING_PROOF_REVIEWED").object("DailyPosting", date.toString())
                .reason(text).build());
        return get(date);
    }

    @Transactional(readOnly = true)
    public Day get(LocalDate date) {
        access.require(VoucherService.READ);
        var days = select("WHERE p.business_date = :d", Map.of("d", date));
        if (days.isEmpty()) {
            throw new Errors.NotFound("The posting proof of " + date + " (run it first)");
        }
        var d = days.getFirst();
        var items = jdbc.sql("""
                SELECT kind, document, path, journal_no, account_code, amount, detail FROM ap.daily_posting_item i
                JOIN ap.daily_posting p ON p.id = i.daily_posting_id WHERE p.business_date = :d ORDER BY i.line_no""").param("d", date)
                .query((rs, n) -> {
                    var kind = rs.getString(1);
                    if ("AMOUNT_DIFFERENCE".equals(kind) && rs.getString(2) != null && rs.getString(2).startsWith(CONTROL_DOCUMENT)) {
                        kind = "CONTROL_DIFFERENCE";
                    }
                    return new Item(kind, kindName(kind), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                            rs.getBigDecimal(6) == null ? null : ApLedgerReports.r(rs.getBigDecimal(6)), rs.getString(7));
                }).list();
        // the subsidiary records against each control account as they stand now for the end of that day
        var controls = records.controls(date, null);
        return new Day(d.id(), d.date(), d.documents(), d.journals(), d.missingJournals(), d.amountDifferences(), d.untaggedLines(), d.glDebit(), d.glCredit(),
                d.apLedger(), d.generalLedger(), d.difference(), d.agrees(), d.reviewRequired(), d.runs(), d.runAt(), d.runBy(), d.reviewedBy(),
                d.reviewedAt(), d.reviewNote(), d.rowVersion(), d.status(), items, controls);
    }

    /** The days of a range, latest first, without their exceptions. */
    @Transactional(readOnly = true)
    public List<Day> list(LocalDate from, LocalDate to) {
        access.require(VoucherService.READ);
        var t = to == null ? clock.today() : to;
        var f = from == null ? t.minusDays(30) : from;
        if (t.isBefore(f) || f.plusDays(ApLedgerReports.MAX_DAYS).isBefore(t)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Choose up to " + ApLedgerReports.MAX_DAYS + " days, the first before the last");
        }
        return select("WHERE p.business_date BETWEEN :f AND :t", Map.of("f", f, "t", t));
    }

    private List<Day> select(String where, Map<String, Object> params) {
        return jdbc.sql("""
                SELECT p.public_id, p.business_date, p.documents, p.journals, p.missing_journals, p.amount_differences, p.untagged_lines, p.gl_debit,
                       p.gl_credit, p.ap_ledger_total, p.gl_total, p.difference, p.agrees, p.review_required, p.runs, p.run_at, p.run_by, p.reviewed_by,
                       p.reviewed_at, p.review_note, p.row_version
                FROM ap.daily_posting p
                """ + " " + where + " ORDER BY p.business_date DESC").params(params)
                .query((rs, n) -> {
                    var runBy = rs.getObject(17) == null ? null : rs.getLong(17);
                    var reviewedBy = rs.getObject(18) == null ? null : rs.getLong(18);
                    var agrees = rs.getBoolean(13);
                    var required = rs.getBoolean(14);
                    var status = reviewedBy != null ? (agrees ? "REVIEWED" : "REVIEWED_WITH_DIFFERENCE") : !required ? "NOTHING_POSTED"
                            : agrees ? "AGREES_NOT_REVIEWED" : "DIFFERENCE";
                    return new Day(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6),
                            rs.getInt(7), ApLedgerReports.r(rs.getBigDecimal(8)), ApLedgerReports.r(rs.getBigDecimal(9)), ApLedgerReports.r(rs.getBigDecimal(10)),
                            ApLedgerReports.r(rs.getBigDecimal(11)), ApLedgerReports.r(rs.getBigDecimal(12)), agrees, required, rs.getInt(15),
                            instant(rs.getObject(16, LocalDateTime.class)), runBy == null ? "Nightly job" : name(runBy), reviewedBy == null ? null : name(reviewedBy),
                            instant(rs.getObject(19, LocalDateTime.class)), rs.getString(20), rs.getLong(21), status, List.of(), List.of());
                }).list();
    }

    /** Days not agreeing and not reviewed, for the alert (TOR 14.1). */
    List<AlertSource.Item> notAgreeing(LocalDate today) {
        return jdbc.sql("""
                SELECT business_date, difference, missing_journals, amount_differences, untagged_lines FROM ap.daily_posting
                WHERE agrees = 0 AND reviewed_by IS NULL AND business_date >= :since ORDER BY business_date""").param("since", today.minusDays(90))
                .query((rs, n) -> new AlertSource.Item("AP postings of " + DocumentFormat.date(rs.getObject(1, LocalDate.class))
                        + " do not agree with the general ledger: difference " + DocumentFormat.amount(rs.getBigDecimal(2)) + ", " + rs.getInt(3)
                        + " document(s) without a posted journal, " + rs.getInt(4) + " amount difference(s), " + rs.getInt(5) + " line(s) naming no supplier",
                        "/ap-ledger?tab=proof&date=" + rs.getObject(1, LocalDate.class))).list();
    }

    /** Days with postings not reviewed within the set number of days, and ended days the proof has not run for. */
    List<AlertSource.Item> notReviewed(LocalDate today, Integer withinDays) {
        int days = withinDays != null ? withinDays : reviewDays(today);
        var out = new ArrayList<AlertSource.Item>(jdbc.sql("""
                SELECT business_date FROM ap.daily_posting WHERE review_required = 1 AND reviewed_by IS NULL AND business_date <= :until
                  AND business_date >= :since ORDER BY business_date""").param("until", today.minusDays(Math.max(days, 1))).param("since", today.minusDays(90))
                .query((rs, n) -> new AlertSource.Item("The AP posting proof of " + DocumentFormat.date(rs.getObject(1, LocalDate.class))
                        + " is not yet reviewed by an accountant", "/ap-ledger?tab=proof&date=" + rs.getObject(1, LocalDate.class))).list());
        return out;
    }

    int reviewDays(LocalDate today) {
        try {
            return config.effective(REVIEW_DAYS_KEY, today).map(v -> Integer.parseInt(v.value().trim())).orElse(DEFAULT_REVIEW_DAYS);
        } catch (NumberFormatException e) {
            return DEFAULT_REVIEW_DAYS;
        }
    }

    static String kindName(String kind) {
        return switch (kind) {
            case "MISSING_JOURNAL" -> "No journal";
            case "NOT_POSTED" -> "Journal not posted";
            case "AMOUNT_DIFFERENCE" -> "Amount differs";
            case "CONTROL_DIFFERENCE" -> "Records differ from control account";
            case "UNTAGGED_LINE" -> "Names no supplier";
            default -> kind;
        };
    }

    private String name(long userId) {
        return users.find(userId).map(UserDirectory.UserRef::displayName).orElse("User #" + userId);
    }

    private static Item item(String kind, String document, String path, String journalNo, String account, BigDecimal amount, String detail) {
        return new Item(kind, kindName(kind), document, path, journalNo, account, amount, detail);
    }

    /** The start of a business day (Asia/Manila) as the UTC date-time the database keeps timestamps in. */
    static LocalDateTime utc(LocalDate day) {
        return LocalDateTime.ofInstant(day.atStartOfDay(BusinessClock.BUSINESS_ZONE).toInstant(), ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }

    private static SqlParameterValue dec(BigDecimal v) {
        return new SqlParameterValue(Types.DECIMAL, 4, v.setScale(4));
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }
}

/** Runs the proof of the days just ended, after midnight (TOR 14.1). */
@Component
class DailyPostingProofJob {

    private static final Logger log = LoggerFactory.getLogger(DailyPostingProofJob.class);

    private final DailyPostingProof proof;
    private final BusinessClock clock;
    private final boolean enabled;

    DailyPostingProofJob(DailyPostingProof proof, BusinessClock clock, @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.proof = proof;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${fas.ap.daily-posting-cron:0 30 0 * * *}", zone = "Asia/Manila")
    void scheduled() {
        if (!enabled) {
            return;
        }
        RequestContext.set(RequestContext.system("ap-daily-posting-proof"));
        try {
            int ran = 0;
            var started = clock.now();
            for (var d : proof.dueDays(clock.today(), 7)) {
                try {
                    if (proof.runAsSystem(d, started)) { // each day in its own transaction, under its lock
                        ran++;
                    }
                } catch (RuntimeException e) {
                    log.warn("The AP posting proof of {} could not be run: {}", d, e.getMessage());
                }
            }
            if (ran > 0) {
                log.info("Ran the AP posting proof of {} day(s)", ran);
            }
        } catch (RuntimeException e) {
            log.warn("The AP posting proof could not be run: {}", e.getMessage());
        } finally {
            RequestContext.clear();
        }
    }
}

/** Alerts of the daily posting proof (TOR 14.1), to payables and accounting staff who subscribe. */
@Configuration
class DailyPostingAlerts {

    @Bean
    AlertSource apPostingNotAgreeingAlert(DailyPostingProof proof) {
        return AlertSource.of("AP_POSTING_DIFFERENCE", "AP postings not agreeing with the general ledger",
                "business days whose AP posting proof found a document without a posted journal, an amount difference or a posting naming no supplier",
                DailyPostingProof.REVIEW, null, (today, days) -> proof.notAgreeing(today));
    }

    @Bean
    AlertSource apPostingNotReviewedAlert(DailyPostingProof proof) {
        return AlertSource.of("AP_POSTING_NOT_REVIEWED", "AP posting proof not reviewed",
                "business days with AP postings whose proof an accountant has not reviewed within the chosen number of days",
                DailyPostingProof.REVIEW, DailyPostingProof.DEFAULT_REVIEW_DAYS, proof::notReviewed);
    }
}
