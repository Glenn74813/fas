package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The books of accounts (TOR 1.16; RR 9-2009; RMC 5-2021 Annex B item 3.a–b; GAM Vol. II Appendices 1–6), each in
 * full, printed through its approved template and saved as CSV (and as Excel where the template has COA's form): the
 * General Journal and General Ledger with the BIR header; the Cash Receipts, Cash Disbursements and Check Disbursements
 * Journals in columns with sundry columns, monthly totals, the recapitulation and the certification; and the Subsidiary
 * Ledger book per control account and party, adding up to the control account.
 */
@Component
class BookDocuments extends ReportDocuments {

    private final JournalReports journals;
    private final LedgerReports ledgers;
    private final BookLedgers books;
    private final BusinessClock clock;

    BookDocuments(JournalReports journals, LedgerReports ledgers, BookLedgers books, BusinessClock clock) {
        this.journals = journals;
        this.ledgers = ledgers;
        this.books = books;
        this.clock = clock;
    }

    private static final String PERIOD = "a period, from:to (e.g. 2026-01-01:2026-11-10); fund= to limit to a fund";
    private static final String BY = "; dimensionUnitId= (and dimensionAsOf=REPORT_DATE or CURRENT) for the offices under a sector, region, branch …";
    private static final String CUT_SHORT = "CUT SHORT: this book stops at " + String.format(Locale.ROOT, "%,d", BookLedgers.BOOK_LINE_LIMIT)
            + " lines and does not hold every entry of the period. Print it for a shorter period.";
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);

    /** The fields of the three cash journals, which share one shape (the COA forms differ only in where each goes). */
    private static final List<String> CASH_JOURNAL_FIELDS = List.of("periodLabel", "fundCluster", "coverage", "dTitle1", "dTitle2", "dTitle3", "dTitle4",
            "cTitle1", "cTitle2", "cTitle3", "cTitle4",
            "rows[date, jevNo, reference, officer, particulars, checkFrom, checkTo, d1, d2, d3, d4, c1, c2, c3, c4, sundryDebitTitle, sundryDebitCode, "
                    + "sundryDebitP, sundryDebit, sundryCreditTitle, sundryCreditCode, sundryCreditP, sundryCredit]",
            "total.d1", "total.d2", "total.d3", "total.d4", "total.c1", "total.c2", "total.c3", "total.c4", "total.sundryDebit", "total.sundryCredit",
            "totalDebit", "totalCredit", "recap[accountCode, accountTitle, posted, debit, credit]", "recapTotal.debit", "recapTotal.credit", "count",
            "truncated", "copyLabel", "printedBy", "printedAt");

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(
                new Report("BOOK_GENERAL_JOURNAL", "General Journal (book of accounts)",
                        PERIOD + "; others=true for only the entries not in the cash receipts, cash disbursements and check disbursements journals (GAM)" + BY,
                        List.of("periodLabel", "fund", "rows[date, reference, explanation, accountTitle, accountCode, debit, credit]", "count", "totalDebit",
                                "totalCredit", "truncated", "copyLabel", "printedBy", "printedAt"),
                        this::generalJournal),
                new Report("BOOK_GENERAL_LEDGER", "General Ledger (book of accounts)",
                        PERIOD + "; account= for one account; dimensionUnitId= (and dimensionAsOf=REPORT_DATE or CURRENT) for the offices under a sector, region, branch …",
                        List.of("periodLabel", "coverage", "fund", "groups[accountCode, accountTitle, opening, rows[date, documentDate, reference, explanation, debit, credit, balance], totalDebit, totalCredit, closing]",
                                "count", "truncated", "copyLabel", "printedBy", "printedAt"),
                        this::generalLedger),
                new Report("BOOK_CASH_RECEIPTS_JOURNAL", "Cash Receipts Journal (book of accounts)", PERIOD + BY, CASH_JOURNAL_FIELDS,
                        r -> cashJournal(r, CashJournals.Book.CASH_RECEIPTS)),
                new Report("BOOK_CASH_DISBURSEMENTS_JOURNAL", "Cash Disbursements Journal (book of accounts)", PERIOD + BY, CASH_JOURNAL_FIELDS,
                        r -> cashJournal(r, CashJournals.Book.CASH_DISBURSEMENTS)),
                new Report("BOOK_CHECK_DISBURSEMENTS_JOURNAL", "Check Disbursements Journal (book of accounts)", PERIOD + BY, CASH_JOURNAL_FIELDS,
                        r -> cashJournal(r, CashJournals.Book.CHECK_DISBURSEMENTS)),
                new Report("BOOK_SUBSIDIARY_LEDGER", "Subsidiary Ledger (book of accounts)",
                        PERIOD + "; account= the control account and/or type= the subledger (SUPPLIER, AGENT, EMPLOYEE, CUSTOMER …); subledgerRef= for one party" + BY,
                        List.of("periodLabel", "fundCluster", "coverage", "subledger", "accountCode", "accountTitle",
                                "groups[accountOf, address, glCode, glTitle, slCode, mark, opening, rows[date, particulars, reference, debit, credit, balance], "
                                        + "totalDebit, totalCredit, closing]",
                                "total.opening", "total.debit", "total.credit", "total.closing", "reconciled", "count", "truncated", "copyLabel", "printedBy",
                                "printedAt"),
                        this::subsidiaryLedger));
    }

    private static ReportingDimensions.By by(Request r) {
        return ReportingDimensions.By.of(r.param("dimensionUnitId"), r.param("dimensionAsOf"));
    }

    private static String fund(Request r) {
        return r.param("fund") == null ? "All funds" : r.param("fund").toUpperCase(Locale.ROOT);
    }

    private static String heading(LocalDate[] p, String coverage) {
        return coverage == null || coverage.isEmpty() ? periodLabel(p) : periodLabel(p) + " · " + coverage;
    }

    /**
     * Every posted journal of the period, read a page at a time (no cap below {@value BookLedgers#BOOK_LINE_LIMIT} lines,
     * where the book says it is cut short). With others=true only the entries the cash journals do not hold (GAM: the
     * General Journal records the transactions no special journal takes).
     */
    /** Adjusting and closing entries are marked in the book (TOR 2.1.1); regular entries are not. */
    static String kindPrefix(String entryKind) {
        return "ADJUSTING".equals(entryKind) ? "(Adjusting entry) " : "CLOSING".equals(entryKind) ? "(Closing entry) " : "";
    }

    private Map<String, Object> generalJournal(Request r) {
        var p = r.period();
        var offices = books.offices(by(r), p[1]);
        var others = "true".equalsIgnoreCase(r.param("others"));
        var special = others ? books.cashJournalIds(p[0], p[1], r.param("fund")) : java.util.Set.<java.util.UUID>of();
        var rows = new ArrayList<Map<String, Object>>();
        var count = new int[1];
        var totals = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO};
        var truncated = new boolean[1];
        journals.eachJournal(p[0], p[1], r.param("fund"), offices.all() ? null : offices.unitIds(), 1_000, e -> {
            if (special.contains(e.journalId())) {
                return true;
            }
            if (rows.size() + e.lines().size() > BookLedgers.BOOK_LINE_LIMIT) {
                truncated[0] = true;
                return false;
            }
            var first = true;
            for (var l : e.lines()) {
                rows.add(row("date", first ? date(e.postingDate()) : "", "reference", first ? e.journalNo() : "", "explanation",
                        first ? kindPrefix(e.entryKind()) + text(e.description()) : text(l.description()), "accountTitle", l.accountName(), "accountCode", l.accountCode(),
                        "debit", amountOrBlank(l.debit()), "credit", amountOrBlank(l.credit())));
                first = false;
            }
            count[0]++;
            totals[0] = totals[0].add(e.totalDebit());
            totals[1] = totals[1].add(e.totalCredit());
            return true;
        });
        var m = new HashMap<String, Object>();
        var label = others ? periodLabel(p) + " · entries not in the cash receipts, cash disbursements and check disbursements journals" : periodLabel(p);
        m.put("periodLabel", offices.heading(label));
        m.put("fund", fund(r));
        m.put("rows", rows);
        m.put("count", String.valueOf(count[0]));
        m.put("totalDebit", amount(totals[0]));
        m.put("totalCredit", amount(totals[1]));
        m.put("truncated", truncated[0] ? CUT_SHORT : "");
        return m;
    }

    private Map<String, Object> generalLedger(Request r) {
        var p = r.period();
        // every account with entries in the period or a balance brought forward, from the whole ledger (not the period's
        // journals), so an account with a balance and no movement is in the book too
        var dimension = by(r);
        var accounts = new TreeSet<String>();
        if (r.param("account") != null) {
            accounts.add(r.param("account"));
        } else {
            accounts.addAll(books.ledgerAccounts(p[0], p[1], r.param("fund"), books.offices(dimension, p[1])));
        }
        var groups = new ArrayList<Map<String, Object>>();
        var coverage = "";
        var lines = 0;
        var truncated = false;
        for (var code : accounts) {
            var gl = ledgers.generalLedger(code, p[0], p[1], r.param("fund"), null, dimension, BookLedgers.BOOK_LINE_LIMIT - lines);
            coverage = gl.coverage();
            if (gl.lines().isEmpty() && gl.opening().signum() == 0) {
                continue; // nothing for the offices covered
            }
            lines += gl.lines().size();
            truncated |= gl.truncated();
            var rows = new ArrayList<Map<String, Object>>();
            for (var l : gl.lines()) {
                rows.add(row("date", date(l.postingDate()), "documentDate", date(l.documentDate()), "reference", l.journalNo(), "explanation", text(l.description()), "debit", amountOrBlank(l.debit()),
                        "credit", amountOrBlank(l.credit()), "balance", amount(l.balance())));
            }
            groups.add(Map.of("accountCode", gl.accountCode(), "accountTitle", text(gl.accountName()), "opening", amount(gl.opening()), "rows", rows,
                    "totalDebit", amount(gl.totalDebit()), "totalCredit", amount(gl.totalCredit()), "closing", amount(gl.closing())));
        }
        var m = new HashMap<String, Object>();
        // the heading names the reporting dimension covered (TOR 1.2)
        m.put("periodLabel", coverage.isEmpty() ? periodLabel(p) : periodLabel(p) + " · " + coverage);
        m.put("coverage", coverage);
        m.put("fund", r.param("fund") == null ? "All funds" : r.param("fund"));
        m.put("groups", groups);
        m.put("count", String.valueOf(groups.size()));
        m.put("truncated", truncated ? CUT_SHORT : "");
        return m;
    }

    // --- the cash journals (GAM Vol. II Appendices 2–4) ---

    private Map<String, Object> cashJournal(Request r, CashJournals.Book book) {
        var p = r.period();
        var j = books.specialJournal(book, p[0], p[1], r.param("fund"), books.offices(by(r), p[1]));
        var m = new HashMap<String, Object>();
        m.put("periodLabel", heading(p, j.coverage()));
        m.put("fundCluster", fund(r));
        m.put("coverage", j.coverage());
        for (int i = 0; i < 4; i++) {
            m.put("dTitle" + (i + 1), title(j.debitColumns(), i));
            m.put("cTitle" + (i + 1), title(j.creditColumns(), i));
        }
        var rows = new ArrayList<Map<String, Object>>();
        var grand = new Sums();
        var month = new Sums();
        var months = !YearMonth.from(p[0]).equals(YearMonth.from(p[1]));
        YearMonth current = null;
        for (var e : j.entries()) {
            var ym = YearMonth.from(e.date());
            if (months && current != null && !ym.equals(current)) {
                rows.add(month.row("Total for " + MONTH.format(current)));
                month = new Sums();
            }
            current = ym;
            var n = Math.max(1, Math.max(e.sundryDebits().size(), e.sundryCredits().size()));
            for (int i = 0; i < n; i++) {
                var row = new HashMap<String, Object>();
                var first = i == 0;
                row.put("date", first ? date(e.date()) : "");
                row.put("jevNo", first ? text(e.jevNo()) : "");
                row.put("reference", first ? text(e.reference()) : "");
                row.put("officer", first ? text(e.officer()) : "");
                row.put("particulars", first ? text(e.particulars()) : "");
                row.put("checkFrom", first ? text(e.checkNo()) : "");
                row.put("checkTo", first ? text(e.checkNo()) : "");
                for (int c = 0; c < 4; c++) {
                    row.put("d" + (c + 1), first && c < e.debits().size() ? amountOrBlank(e.debits().get(c)) : "");
                    row.put("c" + (c + 1), first && c < e.credits().size() ? amountOrBlank(e.credits().get(c)) : "");
                }
                sundry(row, "sundryDebit", i < e.sundryDebits().size() ? e.sundryDebits().get(i) : null);
                sundry(row, "sundryCredit", i < e.sundryCredits().size() ? e.sundryCredits().get(i) : null);
                rows.add(row);
            }
            grand.add(e);
            month.add(e);
        }
        if (months && current != null) {
            rows.add(month.row("Total for " + MONTH.format(current)));
        }
        m.put("rows", rows);
        m.put("total", grand.totals());
        m.put("totalDebit", amount(j.totalDebit()));
        m.put("totalCredit", amount(j.totalCredit()));
        var recap = new ArrayList<Map<String, Object>>();
        var rd = BigDecimal.ZERO;
        var rc = BigDecimal.ZERO;
        for (var x : j.recap()) {
            recap.add(row("accountCode", x.accountCode(), "accountTitle", x.accountTitle(), "posted", "\u2713", "debit", amountOrBlank(x.debit()), "credit",
                    amountOrBlank(x.credit())));
            rd = rd.add(x.debit());
            rc = rc.add(x.credit());
        }
        m.put("recap", recap);
        m.put("recapTotal", Map.of("debit", amount(rd), "credit", amount(rc)));
        m.put("count", String.valueOf(j.entries().size()));
        m.put("truncated", j.truncated() ? CUT_SHORT : "");
        return m;
    }

    private static String title(List<BookLedgers.Column> cols, int i) {
        if (i >= cols.size() || cols.get(i) == null) {
            return "";
        }
        return cols.get(i).accountTitle() + " (" + cols.get(i).accountCode() + ")";
    }

    private static void sundry(Map<String, Object> row, String prefix, BookLedgers.Sundry s) {
        row.put(prefix + "Title", s == null ? "" : text(s.accountTitle()));
        row.put(prefix + "Code", s == null ? "" : s.accountCode());
        row.put(prefix + "P", s == null ? "" : "\u2713"); // posted to the general ledger
        row.put(prefix, s == null ? "" : amount(s.amount()));
    }

    /** Column totals of a run of entries (a month, or the whole book). */
    private static final class Sums {
        final BigDecimal[] d = {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
        final BigDecimal[] c = {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
        BigDecimal sd = BigDecimal.ZERO;
        BigDecimal sc = BigDecimal.ZERO;

        void add(BookLedgers.Entry e) {
            for (int i = 0; i < e.debits().size(); i++) {
                d[i] = d[i].add(e.debits().get(i));
            }
            for (int i = 0; i < e.credits().size(); i++) {
                c[i] = c[i].add(e.credits().get(i));
            }
            sd = sd.add(sum(e.sundryDebits().stream().map(BookLedgers.Sundry::amount).toList()));
            sc = sc.add(sum(e.sundryCredits().stream().map(BookLedgers.Sundry::amount).toList()));
        }

        Map<String, Object> totals() {
            var m = new HashMap<String, Object>();
            for (int i = 0; i < 4; i++) {
                m.put("d" + (i + 1), amountOrBlank(d[i]));
                m.put("c" + (i + 1), amountOrBlank(c[i]));
            }
            m.put("sundryDebit", amountOrBlank(sd));
            m.put("sundryCredit", amountOrBlank(sc));
            return m;
        }

        /** A footing row: the month's totals under its entries. */
        Map<String, Object> row(String label) {
            var m = new HashMap<String, Object>(totals());
            for (var k : List.of("date", "jevNo", "reference", "particulars", "checkFrom", "checkTo", "sundryDebitTitle", "sundryDebitCode", "sundryDebitP",
                    "sundryCreditTitle", "sundryCreditCode", "sundryCreditP")) {
                m.put(k, "");
            }
            m.put("officer", label);
            return m;
        }
    }

    // --- the Subsidiary Ledger book (GAM Vol. II Appendix 6) ---

    private Map<String, Object> subsidiaryLedger(Request r) {
        var p = r.period();
        var b = books.subsidiaryLedger(r.param("type"), r.param("account"), r.param("subledgerRef"), p[0], p[1], r.param("fund"),
                books.offices(by(r), p[1]));
        var m = new HashMap<String, Object>();
        m.put("periodLabel", heading(p, b.coverage()));
        m.put("fundCluster", fund(r));
        m.put("coverage", b.coverage());
        m.put("subledger", b.subledgerType() == null ? "" : words(b.subledgerType()));
        m.put("accountCode", text(b.accountCode()));
        m.put("accountTitle", text(b.accountTitle()));
        var groups = new ArrayList<Map<String, Object>>();
        for (var x : b.parties()) {
            var rows = new ArrayList<Map<String, Object>>();
            rows.add(row("date", date(p[0]), "particulars", "Balance brought forward", "reference", "", "debit", "", "credit", "", "balance",
                    balance(x.opening())));
            for (var l : x.lines()) {
                rows.add(row("date", date(l.date()), "particulars", text(l.particulars()), "reference", text(l.reference()), "debit", amountOrBlank(l.debit()),
                        "credit", amountOrBlank(l.credit()), "balance", balance(l.balance())));
            }
            var g = new HashMap<String, Object>();
            g.put("accountOf", x.ref() == null ? "Postings that name no subsidiary account" : x.name() == null ? x.ref() : x.name());
            g.put("address", text(x.address()));
            g.put("glCode", x.accountCode());
            g.put("glTitle", text(x.accountTitle()));
            g.put("slCode", x.ref() == null ? "" : (x.subledgerType() == null ? "" : words(x.subledgerType()) + " ") + x.ref());
            g.put("mark", "");
            g.put("opening", balance(x.opening()));
            g.put("rows", rows);
            g.put("totalDebit", amount(x.totalDebit()));
            g.put("totalCredit", amount(x.totalCredit()));
            g.put("closing", balance(x.closing()));
            groups.add(g);
        }
        m.put("groups", groups);
        m.put("total", Map.of("opening", balance(b.opening()), "debit", amount(b.totalDebit()), "credit", amount(b.totalCredit()), "closing",
                balance(b.closing())));
        m.put("reconciled", b.controlClosing() == null ? ""
                : b.controlClosing().compareTo(b.closing()) == 0
                        ? "The subsidiary ledgers agree with the general ledger balance of " + b.accountCode() + " " + text(b.accountTitle()) + ": "
                                + balance(b.controlClosing()) + "."
                        : "The subsidiary ledgers do NOT agree with the general ledger balance of " + b.accountCode() + " " + text(b.accountTitle()) + ": "
                                + balance(b.controlClosing()) + " (difference " + balance(b.controlClosing().subtract(b.closing())) + ").");
        m.put("count", String.valueOf(groups.size()));
        m.put("truncated", b.truncated() ? CUT_SHORT : "");
        return m;
    }

    /** A balance, in parentheses when it is negative (a credit balance; GAM Vol. II Appendix 6, B.11). */
    private static String balance(BigDecimal v) {
        return v.signum() < 0 ? "(" + amount(v.negate()) + ")" : amount(v);
    }
}
