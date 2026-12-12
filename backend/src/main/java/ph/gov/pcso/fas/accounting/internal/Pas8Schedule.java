package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.shared.reporting.NoteSchedule;

/**
 * The PAS 8 schedule of the notes (TOR 2.1.1): the journals of the year tagged as a change in accounting policy
 * (retrospective, with the earlier year it restates, PAS 8 ¶28-29), a change in an accounting estimate (prospective,
 * PAS 8 ¶39-40) or the correction of a prior-period error (PAS 8 ¶49), each with its reference and amount.
 */
@Component
class Pas8Schedule implements NoteSchedule {

    private final JdbcClient jdbc;

    Pas8Schedule(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String code() {
        return "PAS8_CHANGES";
    }

    @Override
    public String title() {
        return "Changes in accounting policies and estimates, and corrections of errors (PAS 8)";
    }

    @Override
    public String permission() {
        return JournalService.READ;
    }

    @Override
    public List<String> columns() {
        return List.of("Kind", "Journal", "Posted on", "How applied", "Description", "Reference", "Amount");
    }

    static String label(String kind) {
        return switch (kind) {
            case "CHANGE_IN_ACCOUNTING_POLICY" -> "Change in accounting policy";
            case "CHANGE_IN_ESTIMATE" -> "Change in accounting estimate";
            case "PRIOR_PERIOD_ERROR" -> "Correction of a prior-period error";
            default -> "Adjustment asked for by the COA auditor";
        };
    }

    @Override
    @Transactional(readOnly = true)
    public List<List<String>> rows(LocalDate asOf) {
        var amount = new DecimalFormat("#,##0.00");
        return jdbc.sql("""
                SELECT t.kind, j.journal_no, j.posting_date, t.restates_year, j.description, t.reference, j.total_debit
                FROM acct.journal_tag t JOIN acct.journal j ON j.id = t.journal_id
                WHERE t.kind IN ('CHANGE_IN_ACCOUNTING_POLICY', 'CHANGE_IN_ESTIMATE', 'PRIOR_PERIOD_ERROR') AND j.status = 'POSTED'
                  AND j.posting_date BETWEEN :from AND :to
                ORDER BY CASE t.kind WHEN 'CHANGE_IN_ACCOUNTING_POLICY' THEN 0 WHEN 'CHANGE_IN_ESTIMATE' THEN 1 ELSE 2 END, j.posting_date, j.id""")
                .param("from", asOf.withDayOfYear(1)).param("to", asOf)
                .query((rs, n) -> {
                    var kind = rs.getString(1);
                    var year = rs.getObject(4) == null ? null : rs.getInt(4);
                    var applied = "CHANGE_IN_ESTIMATE".equals(kind) ? "Prospectively, from " + rs.getObject(3, LocalDate.class)
                            : "Retrospectively, restating " + year;
                    BigDecimal total = rs.getBigDecimal(7);
                    return List.of(label(kind), rs.getString(2), rs.getObject(3, LocalDate.class).toString(), applied, rs.getString(5),
                            rs.getString(6), amount.format(total));
                }).list();
    }
}
