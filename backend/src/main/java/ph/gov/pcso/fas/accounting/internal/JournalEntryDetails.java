package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/**
 * What a journal carries besides its lines (TOR 4.1, 4.5, 4.7): the temporary reference of a draft until it is
 * numbered at posting, where its lines were copied from and where they were copied to, how its accrual reversal is
 * cleared and the auto-reversal job's runs on it; and the list of accruals waiting for their automatic reversal.
 */
@Service
class JournalEntryDetails {

    private static final int LIMIT = 500;

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final JournalScope scope;

    JournalEntryDetails(JdbcClient jdbc, AccessGuard access, JournalScope scope) {
        this.scope = scope;
        this.jdbc = jdbc;
        this.access = access;
    }

    /**
     * The reference a journal goes by until posting gives it its JEV number (TOR 4.1): {@code REF-} and the first
     * eight characters of its ID. It is the same while the journal is a draft, waiting for approval, rejected or
     * cancelled (its status says which), so it never reads as a draft once submitted. It is never a JEV number, so the
     * official series has no gaps or reuse.
     */
    static String draftRef(UUID id) {
        return "REF-" + id.toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT);
    }

    /** A line copied into this journal: from which journal and line (all lines when {@code lineNo} is null). */
    record CopiedFrom(Integer lineNo, UUID journalId, String journalNo, String journalRef, Integer sourceLineNo, String copiedBy,
            Instant copiedAt) {
    }

    /** A later journal that copied this one or some of its lines. */
    record CopiedInto(UUID journalId, String journalNo, String journalRef, String status, Integer lineNo, Integer sourceLineNo,
            Instant copiedAt) {
    }

    /** One run of the auto-reversal job on this accrual. */
    record Run(LocalDate dueOn, Instant runAt, String outcome, UUID reversalId, String reversalNo, String message) {
    }

    record Details(UUID id, String reference, boolean numbered, String autoReverseMode, List<CopiedFrom> copiedFrom,
            List<CopiedInto> copiedInto, List<Run> autoReversalRuns) {
    }

    @Transactional(readOnly = true)
    public Details details(UUID id) {
        access.requireAny(JournalService.READ);
        var head = jdbc.sql("SELECT id, journal_no, auto_reverse_mode FROM acct.journal WHERE public_id = :p").param("p", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Journal"));
        long jid = (Long) head[0];
        scope.requireVisible(jid, JournalService.READ);
        var no = (String) head[1];
        var from = jdbc.sql("""
                SELECT c.line_no, s.public_id, s.journal_no, c.source_line_no, u.display_name, c.copied_at
                FROM acct.journal_copy_source c JOIN acct.journal s ON s.id = c.source_journal_id
                LEFT JOIN iam.v_user u ON u.id = c.copied_by
                WHERE c.journal_id = :j ORDER BY c.id""").param("j", jid)
                .query((rs, n) -> {
                    var sid = rs.getObject(2, UUID.class);
                    return new CopiedFrom((Integer) rs.getObject(1), sid, rs.getString(3), ref(sid, rs.getString(3)), (Integer) rs.getObject(4),
                            rs.getString(5), utc(rs.getObject(6, LocalDateTime.class)));
                }).list();
        var into = jdbc.sql("""
                SELECT t.public_id, t.journal_no, t.status, c.line_no, c.source_line_no, c.copied_at
                FROM acct.journal_copy_source c JOIN acct.journal t ON t.id = c.journal_id
                WHERE c.source_journal_id = :j ORDER BY c.id""").param("j", jid)
                .query((rs, n) -> {
                    var tid = rs.getObject(1, UUID.class);
                    return new CopiedInto(tid, rs.getString(2), ref(tid, rs.getString(2)), rs.getString(3), (Integer) rs.getObject(4),
                            (Integer) rs.getObject(5), utc(rs.getObject(6, LocalDateTime.class)));
                }).list();
        var runs = jdbc.sql("""
                SELECT r.due_on, r.run_at, r.outcome, v.public_id, v.journal_no, r.message
                FROM acct.auto_reversal_run r LEFT JOIN acct.journal v ON v.id = r.reversal_id
                WHERE r.journal_id = :j ORDER BY r.id""").param("j", jid)
                .query((rs, n) -> new Run(rs.getObject(1, LocalDate.class), utc(rs.getObject(2, LocalDateTime.class)), rs.getString(3),
                        rs.getObject(4, UUID.class), rs.getString(5), rs.getString(6))).list();
        return new Details(id, ref(id, no), no != null, (String) head[2], from, into, runs);
    }

    /**
     * An accrual waiting for its automatic reversal (TOR 4.7). {@code state}: SCHEDULED (not yet due), DUE (due; the
     * job reverses it on its next run), AWAITING_APPROVAL (its reversal was prepared and waits for approval) or
     * FAILED (the last run could not reverse it; it is retried).
     */
    record PendingAutoReversal(UUID id, String journalNo, String description, LocalDate postingDate, LocalDate autoReverseOn,
            String mode, BigDecimal amount, String state, UUID reversalId, String lastMessage, Instant lastRunAt) {
    }

    /** Posted accruals not yet reversed, by auto-reversal date (those due by {@code dueBy} only, if given). */
    @Transactional(readOnly = true)
    public List<PendingAutoReversal> pendingAutoReversals(LocalDate dueBy, LocalDate today) {
        var visible = access.requireAny(JournalService.READ);
        var params = new java.util.HashMap<String, Object>();
        var inScope = scope.journals(visible, "j", params);
        return jdbc.sql("""
                SELECT TOP (%d) j.public_id, j.journal_no, j.description, j.posting_date, j.auto_reverse_on, j.auto_reverse_mode, j.total_debit,
                       pr.public_id, lr.outcome, lr.message, lr.run_at
                FROM acct.journal j
                OUTER APPLY (SELECT TOP 1 r.public_id FROM acct.journal r WHERE r.reversal_of_id = j.id
                             AND r.status IN ('DRAFT', 'PENDING_APPROVAL') ORDER BY r.id DESC) pr
                OUTER APPLY (SELECT TOP 1 x.outcome, x.message, x.run_at FROM acct.auto_reversal_run x WHERE x.journal_id = j.id
                             ORDER BY x.id DESC) lr
                WHERE j.status = 'POSTED' AND j.auto_reverse_on IS NOT NULL AND j.reversed_by_id IS NULL
                  AND (:dueBy IS NULL OR j.auto_reverse_on <= :dueBy) %s
                ORDER BY j.auto_reverse_on, j.id""".formatted(LIMIT, inScope)).params(params)
                .param("dueBy", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.DATE, dueBy == null ? null : java.sql.Date.valueOf(dueBy)))
                .query((rs, n) -> {
                    var reversal = rs.getObject(8, UUID.class);
                    var due = rs.getObject(5, LocalDate.class);
                    var last = rs.getString(9);
                    var state = reversal != null ? "AWAITING_APPROVAL" : "FAILED".equals(last) ? "FAILED" : due.isAfter(today) ? "SCHEDULED" : "DUE";
                    return new PendingAutoReversal(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class), due,
                            rs.getString(6) == null ? "AUTO_POST" : rs.getString(6), rs.getBigDecimal(7), state, reversal,
                            "FAILED".equals(last) ? rs.getString(10) : null, utc(rs.getObject(11, LocalDateTime.class)));
                }).list();
    }

    private static String ref(UUID id, String journalNo) {
        return journalNo != null ? journalNo : draftRef(id);
    }

    private static Instant utc(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }
}
