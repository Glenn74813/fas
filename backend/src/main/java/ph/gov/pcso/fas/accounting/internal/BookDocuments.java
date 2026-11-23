package ph.gov.pcso.fas.accounting.internal;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The General Journal and General Ledger as books of accounts (RR 9-2009; RMC 5-2021 Annex B item 3.a–b): date,
 * reference, explanation, account title and code, debit and credit, printed with the BIR header and saved as CSV.
 */
@Component
class BookDocuments extends ReportDocuments {

    private final JournalReports journals;
    private final LedgerReports ledgers;
    private final BusinessClock clock;

    BookDocuments(JournalReports journals, LedgerReports ledgers, BusinessClock clock) {
        this.journals = journals;
        this.ledgers = ledgers;
        this.clock = clock;
    }

    private static final String PERIOD = "a period, from:to (e.g. 2026-01-01:2026-11-10); fund= to limit to a fund";

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(
                new Report("BOOK_GENERAL_JOURNAL", "General Journal (book of accounts)", PERIOD,
                        List.of("periodLabel", "fund", "rows[date, reference, explanation, accountTitle, accountCode, debit, credit]", "count", "totalDebit",
                                "totalCredit", "truncated", "copyLabel", "printedBy", "printedAt"),
                        this::generalJournal),
                new Report("BOOK_GENERAL_LEDGER", "General Ledger (book of accounts)", PERIOD + "; account= for one account",
                        List.of("periodLabel", "fund", "groups[accountCode, accountTitle, opening, rows[date, reference, explanation, debit, credit, balance], totalDebit, totalCredit, closing]",
                                "count", "copyLabel", "printedBy", "printedAt"),
                        this::generalLedger));
    }

    private Map<String, Object> generalJournal(Request r) {
        var p = r.period();
        var gj = journals.generalJournal(p[0], p[1], r.param("fund"), null, null);
        var rows = new ArrayList<Map<String, Object>>();
        for (var e : gj.entries()) {
            var first = true;
            for (var l : e.lines()) {
                rows.add(row("date", first ? date(e.postingDate()) : "", "reference", first ? e.journalNo() : "", "explanation",
                        first ? text(e.description()) : text(l.description()), "accountTitle", l.accountName(), "accountCode", l.accountCode(),
                        "debit", amountOrBlank(l.debit()), "credit", amountOrBlank(l.credit())));
                first = false;
            }
        }
        var m = new HashMap<String, Object>();
        m.put("periodLabel", periodLabel(p));
        m.put("fund", r.param("fund") == null ? "All funds" : r.param("fund"));
        m.put("rows", rows);
        m.put("count", String.valueOf(gj.entries().size()));
        m.put("totalDebit", amount(gj.totalDebit()));
        m.put("totalCredit", amount(gj.totalCredit()));
        m.put("truncated", gj.truncated() ? "Too many entries for one book: narrow the period." : "");
        return m;
    }

    private Map<String, Object> generalLedger(Request r) {
        var p = r.period();
        var accounts = new TreeSet<String>();
        if (r.param("account") != null) {
            accounts.add(r.param("account"));
        } else {
            journals.generalJournal(p[0], p[1], r.param("fund"), null, null).entries()
                    .forEach(e -> e.lines().forEach(l -> accounts.add(l.accountCode())));
        }
        var groups = new ArrayList<Map<String, Object>>();
        for (var code : accounts) {
            var gl = ledgers.generalLedger(code, p[0], p[1], r.param("fund"), null);
            var rows = new ArrayList<Map<String, Object>>();
            for (var l : gl.lines()) {
                rows.add(row("date", date(l.postingDate()), "reference", l.journalNo(), "explanation", text(l.description()), "debit", amountOrBlank(l.debit()),
                        "credit", amountOrBlank(l.credit()), "balance", amount(l.balance())));
            }
            groups.add(Map.of("accountCode", gl.accountCode(), "accountTitle", text(gl.accountName()), "opening", amount(gl.opening()), "rows", rows,
                    "totalDebit", amount(gl.totalDebit()), "totalCredit", amount(gl.totalCredit()), "closing", amount(gl.closing())));
        }
        var m = new HashMap<String, Object>();
        m.put("periodLabel", periodLabel(p));
        m.put("fund", r.param("fund") == null ? "All funds" : r.param("fund"));
        m.put("groups", groups);
        m.put("count", String.valueOf(groups.size()));
        return m;
    }
}
