package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;

/**
 * A/P entries in the general ledger (TOR 14.1, 14.2).
 *
 * <p>AP ledger by day: every line posted to the payables control and clearing accounts for a day or range, with its
 * journal, source document (and the screen that opens it), supplier, account, fund, debit and credit; per day the AP
 * subsidiary ledger (lines that name a supplier) beside the general ledger movement of the same accounts, the
 * difference being the lines that name no supplier, which are flagged.
 *
 * <p>Summary of GL postings: for a period, fund, office dimension and source (payables documents, or every module),
 * the totals by GL account, by day and by kind of source document, and the journals behind them for drill-down.
 */
@Service
class ApLedgerReports {

    static final String READ = VoucherService.READ;
    static final String JOURNAL_READ = "acct:journal:read";
    static final String CLAIMANT_READ = "sup:claimant:read";
    static final int MAX_LINES = 5000;
    static final int MAX_DAYS = 366;

    /**
     * The payables control and clearing accounts: the accounts vouchers credited, matched invoices credited to AP
     * clearing, suppliers' control (reconciliation) accounts, the posting rules for the payable and AP clearing, and
     * every account kept in the supplier subsidiary ledger.
     */
    static final String PAYABLES_ACCOUNTS = """
            SELECT pa.id FROM acct.account pa
            WHERE pa.code IN (SELECT payable_account FROM ap.disbursement_voucher WHERE payable_account IS NOT NULL
                              UNION SELECT clearing_account FROM ap.supplier_invoice WHERE clearing_account IS NOT NULL
                              UNION SELECT reconciliation_account FROM sup.supplier WHERE reconciliation_account IS NOT NULL
                              UNION SELECT account_code FROM acct.posting_rule WHERE status = 'APPROVED'
                                    AND (event_type = 'AP_VOUCHER' AND account_role = 'PAYABLE' OR event_type = 'AP_MATCH' AND account_role = 'CLEARING'))
               OR EXISTS (SELECT 1 FROM acct.account_version pv WHERE pv.account_id = pa.id AND pv.valid_to IS NULL AND pv.subledger_type = 'SUPPLIER')""";

    /** The journals of payables documents: accounts payable's own, and the checks and cash payments of vouchers. */
    static final String PAYABLES_SOURCE = "(j.source_module = '" + VoucherService.MODULE + "' OR pl.source_type IN ('CHECK', 'CASH_PAYMENT'))";

    static final String LINK = " OUTER APPLY (SELECT TOP 1 p.source_type, p.source_ref FROM acct.posting_link p WHERE p.journal_id = j.id ORDER BY p.id) pl ";

    static final String SOURCE_TYPE = "COALESCE(pl.source_type, CASE WHEN j.journal_type IN ('MANUAL', 'REVERSAL', 'IMPORTED') THEN j.journal_type "
            + "ELSE UPPER(j.source_module) END)";

    /** The account's title in force on a date (the expression), else its first version. */
    static String accountName(String date) {
        return " OUTER APPLY (SELECT TOP 1 av.name FROM acct.account_version av WHERE av.account_id = a.id ORDER BY CASE WHEN av.valid_from <= " + date
                + " THEN 0 ELSE 1 END, CASE WHEN av.valid_from <= " + date + " THEN av.valid_from END DESC, av.valid_from) an ";
    }

    record LedgerLine(LocalDate postingDate, String journalNo, String journalPath, String source, String sourceRef, String sourcePath, String supplierCode,
            String supplierName, String accountCode, String accountName, String fundCode, String office, BigDecimal debit, BigDecimal credit,
            boolean tagged) {
    }

    record LedgerDay(LocalDate date, BigDecimal debit, BigDecimal credit, BigDecimal apLedger, BigDecimal generalLedger, BigDecimal difference,
            int untaggedLines, boolean agrees) {
    }

    /**
     * {@code controls}: per payables account at the end of the last day, the subsidiary records (open vouchers and
     * unvouchered invoices) against the general ledger control balance; {@code agrees} needs every one to agree.
     */
    record ApLedger(LocalDate from, LocalDate to, String fund, String coverage, List<LedgerLine> lines, List<LedgerDay> days, BigDecimal debit,
            BigDecimal credit, BigDecimal apLedger, BigDecimal generalLedger, BigDecimal difference, int untaggedLines, boolean agrees, boolean truncated,
            List<PayablesRecords.ControlRow> controls, boolean controlsAgree) {
    }

    record AccountTotal(String accountCode, String accountName, BigDecimal debit, BigDecimal credit, BigDecimal net) {
    }

    record DayTotal(LocalDate date, int journals, BigDecimal debit, BigDecimal credit) {
    }

    record SourceTotal(String sourceType, String sourceName, int journals, BigDecimal debit, BigDecimal credit) {
    }

    record JournalRow(String journalNo, LocalDate postingDate, String sourceName, String sourceRef, String description, BigDecimal debit,
            BigDecimal credit, String path) {
    }

    record GlSummary(LocalDate from, LocalDate to, String fund, String source, String sourceLabel, String coverage, List<AccountTotal> accounts,
            List<DayTotal> days, List<SourceTotal> sources, List<JournalRow> journals, int journalCount, BigDecimal debit, BigDecimal credit,
            boolean balanced, boolean truncated) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final ReportingDimensions dimensions;
    private final SupplierDirectory suppliers;
    private final PayablesRecords records;

    ApLedgerReports(JdbcClient jdbc, AccessGuard access, ReportingDimensions dimensions, SupplierDirectory suppliers, PayablesRecords records) {
        this.jdbc = jdbc;
        this.access = access;
        this.dimensions = dimensions;
        this.suppliers = suppliers;
        this.records = records;
    }

    // --- 14.1: AP ledger by day ---

    @Transactional(readOnly = true)
    public ApLedger ledger(LocalDate from, LocalDate to, String fundCode, UUID dimensionUnitId, String dimensionAsOf) {
        var visible = access.requireAny(READ);
        var lf = OfficeFilter.of(visible, "l.org_unit_id", "l.fund_code", "sc");
        var range = range(from, to);
        var fund = fund(fundCode);
        var by = dimensions.filter(dimensionUnitId, dimensionAsOf, range[1]);
        var names = new SupplierNames();
        var raw = jdbc.sql("SELECT TOP " + (MAX_LINES + 1) + " " + """
                j.posting_date, j.journal_no, LOWER(CONVERT(NVARCHAR(36), j.public_id)),\s""" + SOURCE_TYPE + """
                , COALESCE(pl.source_ref, j.source_ref), l.subledger_type, l.subledger_ref, a.code, an.name, l.fund_code, u.code, l.debit, l.credit,
                       LOWER(CONVERT(NVARCHAR(36), dv.public_id)), LOWER(CONVERT(NVARCHAR(36), si.public_id))
                FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                JOIN org.org_unit u ON u.id = l.org_unit_id""" + LINK + accountName("j.posting_date") + """
                OUTER APPLY (SELECT TOP 1 d.public_id FROM ap.disbursement_voucher d WHERE pl.source_type = 'DISBURSEMENT_VOUCHER' AND d.journal_id = j.public_id) dv
                OUTER APPLY (SELECT TOP 1 i.public_id FROM ap.supplier_invoice i WHERE pl.source_type = 'SUPPLIER_INVOICE' AND i.journal_id = j.public_id) si
                WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date BETWEEN :from AND :to AND l.account_id IN (""" + PAYABLES_ACCOUNTS + """
                ) AND (:fund IS NULL OR l.fund_code = :fund) AND (:allUnits = 1 OR l.org_unit_id IN (:units)) AND {office}
                ORDER BY j.posting_date, j.journal_no, l.line_no""".replace("{office}", lf.sql())).params(lf.params())
                .param("from", range[0]).param("to", range[1]).param("fund", fund).param("allUnits", by.sqlAll()).param("units", by.sqlUnits())
                .query((rs, n) -> {
                    var type = rs.getString(4);
                    var tagged = "SUPPLIER".equals(rs.getString(6)) && rs.getString(7) != null;
                    var journalPath = "/journals?id=" + rs.getString(3);
                    return new LedgerLine(rs.getObject(1, LocalDate.class), rs.getString(2), journalPath, sourceName(type), rs.getString(5),
                            sourcePath(type, rs.getString(14), rs.getString(15), journalPath), tagged ? rs.getString(7) : null, tagged ? rs.getString(7) : null,
                            rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11), r(rs.getBigDecimal(12)), r(rs.getBigDecimal(13)), tagged);
                }).list();
        var truncated = raw.size() > MAX_LINES;
        var lines = new ArrayList<LedgerLine>();
        for (var l : truncated ? raw.subList(0, MAX_LINES) : raw) {
            lines.add(l.tagged() ? new LedgerLine(l.postingDate(), l.journalNo(), l.journalPath(), l.source(), l.sourceRef(), l.sourcePath(), l.supplierCode(),
                    names.name(l.supplierCode()), l.accountCode(), l.accountName(), l.fundCode(), l.office(), l.debit(), l.credit(), true) : l);
        }
        var days = days(range[0], range[1], fund, by, lf);
        var debit = sum(days.stream().map(LedgerDay::debit).toList());
        var credit = sum(days.stream().map(LedgerDay::credit).toList());
        var ap = sum(days.stream().map(LedgerDay::apLedger).toList());
        var gl = sum(days.stream().map(LedgerDay::generalLedger).toList());
        var untagged = days.stream().mapToInt(LedgerDay::untaggedLines).sum();
        var controls = records.controls(range[1], fund, visible);
        var controlsAgree = controls.stream().allMatch(c -> c.difference().signum() == 0);
        return new ApLedger(range[0], range[1], fund == null ? null : (String) fund.getValue(), by.label(), lines, days, debit, credit, ap, gl,
                r(gl.subtract(ap)), untagged, untagged == 0 && gl.compareTo(ap) == 0 && controlsAgree, truncated, controls, controlsAgree);
    }

    private List<LedgerDay> days(LocalDate from, LocalDate to, SqlParameterValue fund, ReportingDimensions.Filter by, OfficeFilter lf) {
        return jdbc.sql("""
                SELECT j.posting_date, SUM(l.debit), SUM(l.credit),
                       SUM(CASE WHEN l.subledger_type = 'SUPPLIER' AND l.subledger_ref IS NOT NULL THEN l.credit - l.debit ELSE 0 END),
                       SUM(l.credit - l.debit),
                       SUM(CASE WHEN l.subledger_type = 'SUPPLIER' AND l.subledger_ref IS NOT NULL THEN 0 ELSE 1 END)
                FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date BETWEEN :from AND :to AND l.account_id IN (""" + PAYABLES_ACCOUNTS + """
                ) AND (:fund IS NULL OR l.fund_code = :fund) AND (:allUnits = 1 OR l.org_unit_id IN (:units)) AND {office}
                GROUP BY j.posting_date ORDER BY j.posting_date""".replace("{office}", lf.sql())).params(lf.params())
                .param("from", from).param("to", to).param("fund", fund).param("allUnits", by.sqlAll()).param("units", by.sqlUnits())
                .query((rs, n) -> {
                    var ap = r(rs.getBigDecimal(4));
                    var gl = r(rs.getBigDecimal(5));
                    return new LedgerDay(rs.getObject(1, LocalDate.class), r(rs.getBigDecimal(2)), r(rs.getBigDecimal(3)), ap, gl, r(gl.subtract(ap)),
                            rs.getInt(6), rs.getInt(6) == 0 && gl.compareTo(ap) == 0);
                }).list();
    }

    String ledgerCsv(ApLedger l) {
        var rows = new ArrayList<List<Object>>();
        rows.add(List.of("AP ledger by day", l.from() + " to " + l.to(), l.fund() == null ? "All funds" : l.fund(), l.coverage()));
        rows.add(List.of("Posting date", "Journal", "Source", "Reference", "Supplier code", "Supplier", "Account", "Account title", "Fund", "Office",
                "Debit", "Credit", "Names a supplier"));
        for (var x : l.lines()) {
            rows.add(java.util.Arrays.asList(x.postingDate(), x.journalNo(), x.source(), x.sourceRef(), x.supplierCode(), x.supplierName(), x.accountCode(),
                    x.accountName(), x.fundCode(), x.office(), x.debit(), x.credit(), x.tagged() ? "Yes" : "NO - flagged"));
        }
        rows.add(List.of());
        rows.add(List.of("Day", "Debit", "Credit", "AP ledger (net credit)", "General ledger (net credit)", "Difference", "Lines naming no supplier", "Agrees"));
        for (var d : l.days()) {
            rows.add(List.of(d.date(), d.debit(), d.credit(), d.apLedger(), d.generalLedger(), d.difference(), d.untaggedLines(), d.agrees() ? "Yes" : "No"));
        }
        rows.add(List.of("Total", l.debit(), l.credit(), l.apLedger(), l.generalLedger(), l.difference(), l.untaggedLines(), l.agrees() ? "Yes" : "No"));
        rows.add(List.of());
        rows.add(List.of("Account (as of " + l.to() + ")", "Account title", "Payables records (open vouchers and invoices)", "General ledger control",
                "Difference"));
        for (var c : l.controls()) {
            rows.add(java.util.Arrays.asList(c.accountCode(), c.accountName(), c.subsidiary(), c.control(), c.difference()));
        }
        return ApCsv.write(rows);
    }

    // --- 14.2: summary of GL postings ---

    @Transactional(readOnly = true)
    public GlSummary summary(LocalDate from, LocalDate to, String fundCode, String source, UUID dimensionUnitId, String dimensionAsOf) {
        var all = "ALL".equalsIgnoreCase(source == null ? "" : source.trim());
        var visible = access.requireAny(all ? JOURNAL_READ : READ);
        var lf = OfficeFilter.of(visible, "l.org_unit_id", "l.fund_code", "sc");
        var range = range(from, to);
        var fund = fund(fundCode);
        var by = dimensions.filter(dimensionUnitId, dimensionAsOf, range[1]);
        var where = """
                 WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date BETWEEN :from AND :to AND (:fund IS NULL OR l.fund_code = :fund)
                   AND (:allUnits = 1 OR l.org_unit_id IN (:units))""" + " AND " + lf.sql() + (all ? "" : " AND " + PAYABLES_SOURCE) + " ";
        var base = " FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id" + LINK;
        var accounts = bind(jdbc.sql("SELECT a.code, MIN(an.name), SUM(l.debit), SUM(l.credit)" + base + " JOIN acct.account a ON a.id = l.account_id"
                + accountName(":to") + where + " GROUP BY a.code ORDER BY a.code"), range, fund, by, lf)
                .query((rs, n) -> new AccountTotal(rs.getString(1), rs.getString(2), r(rs.getBigDecimal(3)), r(rs.getBigDecimal(4)),
                        r(rs.getBigDecimal(3).subtract(rs.getBigDecimal(4))))).list();
        var days = bind(jdbc.sql("SELECT j.posting_date, COUNT(DISTINCT j.id), SUM(l.debit), SUM(l.credit)" + base + where
                + " GROUP BY j.posting_date ORDER BY j.posting_date"), range, fund, by, lf)
                .query((rs, n) -> new DayTotal(rs.getObject(1, LocalDate.class), rs.getInt(2), r(rs.getBigDecimal(3)), r(rs.getBigDecimal(4)))).list();
        var sources = bind(jdbc.sql("SELECT x.t, COUNT(DISTINCT x.id), SUM(x.debit), SUM(x.credit) FROM (SELECT " + SOURCE_TYPE
                + " AS t, j.id, l.debit, l.credit" + base + where + ") x GROUP BY x.t ORDER BY x.t"), range, fund, by, lf)
                .query((rs, n) -> new SourceTotal(rs.getString(1), sourceName(rs.getString(1)), rs.getInt(2), r(rs.getBigDecimal(3)),
                        r(rs.getBigDecimal(4)))).list();
        var journals = bind(jdbc.sql("SELECT TOP " + (MAX_LINES + 1) + " MIN(j.journal_no), MIN(j.posting_date), MIN(" + SOURCE_TYPE
                + "), MIN(COALESCE(pl.source_ref, j.source_ref)), MIN(j.description), SUM(l.debit), SUM(l.credit), LOWER(CONVERT(NVARCHAR(36), j.public_id))"
                + base + where + " GROUP BY j.public_id ORDER BY MIN(j.posting_date), MIN(j.journal_no)"), range, fund, by, lf)
                .query((rs, n) -> new JournalRow(rs.getString(1), rs.getObject(2, LocalDate.class), sourceName(rs.getString(3)), rs.getString(4),
                        rs.getString(5), r(rs.getBigDecimal(6)), r(rs.getBigDecimal(7)), "/journals?id=" + rs.getString(8))).list();
        maskConfidential(journals);
        var truncated = journals.size() > MAX_LINES;
        var debit = sum(accounts.stream().map(AccountTotal::debit).toList());
        var credit = sum(accounts.stream().map(AccountTotal::credit).toList());
        int count = days.stream().mapToInt(DayTotal::journals).sum();
        return new GlSummary(range[0], range[1], fund == null ? null : (String) fund.getValue(), all ? "ALL" : "PAYABLES",
                all ? "Every module" : "Payables documents (vouchers, matched invoices, expense schedules, checks and cash payments of vouchers)",
                by.label(), accounts, days, sources, truncated ? journals.subList(0, MAX_LINES) : journals, count, debit, credit,
                debit.compareTo(credit) == 0, truncated);
    }

    String summaryCsv(GlSummary s) {
        var rows = new ArrayList<List<Object>>();
        rows.add(java.util.Arrays.asList("Summary of GL postings", s.from() + " to " + s.to(), s.fund() == null ? "All funds" : s.fund(), s.sourceLabel(),
                s.coverage()));
        rows.add(List.of("Account", "Account title", "Debit", "Credit", "Net (debit - credit)"));
        s.accounts().forEach(a -> rows.add(java.util.Arrays.asList(a.accountCode(), a.accountName(), a.debit(), a.credit(), a.net())));
        rows.add(List.of("Total", "", s.debit(), s.credit(), r(s.debit().subtract(s.credit()))));
        rows.add(List.of());
        rows.add(List.of("Posting date", "Journals", "Debit", "Credit"));
        s.days().forEach(d -> rows.add(List.of(d.date(), d.journals(), d.debit(), d.credit())));
        rows.add(List.of());
        rows.add(List.of("Source document", "Journals", "Debit", "Credit"));
        s.sources().forEach(x -> rows.add(List.of(x.sourceName(), x.journals(), x.debit(), x.credit())));
        rows.add(List.of());
        rows.add(List.of("Journal", "Posting date", "Source", "Reference", "Description", "Debit", "Credit"));
        s.journals().forEach(j -> rows.add(java.util.Arrays.asList(j.journalNo(), j.postingDate(), j.sourceName(), j.sourceRef(), j.description(), j.debit(),
                j.credit())));
        return ApCsv.write(rows);
    }

    /** Journal descriptions name the payee: a journal of a claimant's record is described without it for those who may not see claimants. */
    private void maskConfidential(List<JournalRow> journals) {
        if (journals.isEmpty() || !access.scopeOf(CLAIMANT_READ).isEmpty()) {
            return;
        }
        var ids = journals.stream().map(j -> j.path().substring(j.path().indexOf('=') + 1)).toList();
        var hidden = new java.util.HashSet<String>();
        for (int from = 0; from < ids.size(); from += 1000) {
            jdbc.sql("""
                    SELECT DISTINCT LOWER(CONVERT(NVARCHAR(36), j.public_id)), l.subledger_ref FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                    WHERE j.public_id IN (:ids) AND l.subledger_type = 'SUPPLIER' AND l.subledger_ref IS NOT NULL""")
                    .param("ids", ids.subList(from, Math.min(ids.size(), from + 1000)).stream().map(UUID::fromString).toList())
                    .query((rs, n) -> {
                        if (suppliers.findByCode(rs.getString(2)).map(SupplierDirectory.SupplierRef::claimant).orElse(false)) {
                            hidden.add(rs.getString(1));
                        }
                        return Boolean.TRUE;
                    }).list();
        }
        if (hidden.isEmpty()) {
            return;
        }
        journals.replaceAll(j -> hidden.contains(j.path().substring(j.path().indexOf('=') + 1)) ? new JournalRow(j.journalNo(), j.postingDate(),
                j.sourceName(), j.sourceRef(), "(payment to a confidential payee)", j.debit(), j.credit(), j.path()) : j);
    }

    private static JdbcClient.StatementSpec bind(JdbcClient.StatementSpec spec, LocalDate[] range, SqlParameterValue fund, ReportingDimensions.Filter by,
            OfficeFilter lf) {
        return spec.params(lf.params()).param("from", range[0]).param("to", range[1]).param("fund", fund).param("allUnits", by.sqlAll()).param("units", by.sqlUnits());
    }

    // --- shared ---

    /** The name of a kind of source document. */
    static String sourceName(String type) {
        if (type == null) {
            return "";
        }
        return switch (type) {
            case "DISBURSEMENT_VOUCHER" -> "Disbursement voucher";
            case "SUPPLIER_INVOICE" -> "Supplier invoice (AP clearing)";
            case "EXPENSE_SCHEDULE" -> "Prepaid or accrued expense schedule";
            case "CHECK" -> "Check";
            case "CASH_PAYMENT" -> "Cash payment";
            case "MANUAL" -> "Manual journal";
            case "REVERSAL" -> "Reversal";
            case "IMPORTED" -> "Imported journal";
            case "ACCOUNTSPAYABLE" -> "Accounts payable";
            case "CHECKMANAGEMENT" -> "Check management";
            case "CASHMANAGEMENT" -> "Cash management";
            case "ACCOUNTING" -> "Accounting";
            default -> {
                var s = type.replace('_', ' ').toLowerCase(Locale.ROOT);
                yield s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
            }
        };
    }

    /** The screen that opens a source document; the journal itself when the document has no screen of its own. */
    static String sourcePath(String type, String voucherId, String invoiceId, String journalPath) {
        if (type == null) {
            return journalPath;
        }
        return switch (type) {
            case "DISBURSEMENT_VOUCHER" -> voucherId == null ? "/payables" : "/payables?id=" + voucherId;
            case "SUPPLIER_INVOICE" -> invoiceId == null ? "/payables?tab=invoices" : "/payables?tab=invoices&invoice=" + invoiceId;
            case "EXPENSE_SCHEDULE" -> "/expense-schedules";
            case "CHECK" -> "/checks";
            case "CASH_PAYMENT" -> "/cash";
            default -> journalPath;
        };
    }

    static LocalDate[] range(LocalDate from, LocalDate to) {
        if (from == null && to == null) {
            throw new Errors.RuleViolation("REQUIRED", "Give the day or the first and last day");
        }
        var f = from == null ? to : from;
        var t = to == null ? f : to;
        if (t.isBefore(f)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "The last day is before the first");
        }
        if (ChronoUnit.DAYS.between(f, t) >= MAX_DAYS) {
            throw new Errors.RuleViolation("RANGE_TOO_LONG", "Choose at most " + MAX_DAYS + " days");
        }
        return new LocalDate[] {f, t};
    }

    static SqlParameterValue fund(String fundCode) {
        var f = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(Locale.ROOT);
        return f == null ? new SqlParameterValue(Types.NVARCHAR, null) : new SqlParameterValue(Types.NVARCHAR, f);
    }

    static BigDecimal r(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal sum(List<BigDecimal> values) {
        return r(values.stream().reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    /** Supplier names by code, with claimants' names shown only to those who may see claimants. */
    final class SupplierNames {

        private final Map<String, String> cache = new HashMap<>();
        private final boolean claimants = !access.scopeOf(CLAIMANT_READ).isEmpty();

        String name(String code) {
            if (code == null) {
                return null;
            }
            return cache.computeIfAbsent(code, c -> suppliers.findByCode(c)
                    .map(s -> s.claimant() && !claimants ? "(confidential payee)" : s.name()).orElse("(not in the supplier master)"));
        }
    }
}

/** CSV files of the payables reports: comma-separated, quoted where needed, UTF-8 with a byte-order mark for Excel. */
final class ApCsv {

    private ApCsv() {
    }

    static String write(List<List<Object>> rows) {
        var sb = new StringBuilder("﻿");
        for (var row : rows) {
            var first = true;
            for (var v : row) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                sb.append(cell(v));
            }
            sb.append("\r\n");
        }
        return sb.toString();
    }

    static String cell(Object v) {
        if (v == null) {
            return "";
        }
        var s = v instanceof BigDecimal b ? b.toPlainString() : String.valueOf(v);
        // a cell starting with a formula character is opened as text by spreadsheets (CSV injection)
        if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0 && !(v instanceof BigDecimal)) {
            s = "'" + s;
        }
        return s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    static Map<String, Object> asMap(Object... kv) {
        var m = new LinkedHashMap<String, Object>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }
}
