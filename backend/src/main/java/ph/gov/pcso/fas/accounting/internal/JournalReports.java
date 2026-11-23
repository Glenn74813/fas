package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/**
 * Books and ledgers read from posted journals (MP-5.6-02, 5.6-03, 5.6-05, 5.6-14, 5.6-16): the General Journal, the
 * subsidiary ledgers by subledger type (suppliers, agents, employees, customers …), the post-closing trial balance of
 * a closed year, and the monthly trend of account balances. Posted and later reversed journals both count, as their
 * reversals do. Amounts are signed debit-positive.
 */
@Service
class JournalReports {

    private static final int JOURNAL_LIMIT = 2_000;
    private static final int LINE_LIMIT = 20_000;

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final OrgDirectory org;
    private final FiscalYearRepository years;

    JournalReports(JdbcClient jdbc, AccessGuard access, OrgDirectory org, FiscalYearRepository years) {
        this.jdbc = jdbc;
        this.access = access;
        this.org = org;
        this.years = years;
    }

    // --- General Journal ---

    record JournalLineRow(int lineNo, String accountCode, String accountName, String fundCode, String orgUnitCode, String description,
            BigDecimal debit, BigDecimal credit, String subledgerType, String subledgerRef) {
    }

    record JournalEntryRow(UUID journalId, String journalNo, LocalDate postingDate, LocalDate documentDate, String journalType, String sourceModule,
            String sourceRef, String description, String status, List<JournalLineRow> lines, BigDecimal totalDebit, BigDecimal totalCredit) {
    }

    record GeneralJournal(LocalDate from, LocalDate to, String fundCode, String journalType, String sourceModule, List<JournalEntryRow> entries,
            BigDecimal totalDebit, BigDecimal totalCredit, boolean truncated) {
    }

    /** Posted journals in posting-date order with their lines (MP-5.6-03); each filter is optional. */
    @Transactional(readOnly = true)
    public GeneralJournal generalJournal(LocalDate from, LocalDate to, String fundCode, String journalType, String sourceModule) {
        access.require(LedgerReports.READ);
        range(from, to);
        var fund = upper(fundCode);
        var type = upper(journalType);
        var module = blank(sourceModule) ? null : sourceModule.trim();
        var params = new HashMap<String, Object>();
        params.put("from", from);
        params.put("to", to);
        params.put("type", new SqlParameterValue(Types.NVARCHAR, type));
        params.put("module", new SqlParameterValue(Types.NVARCHAR, module));
        params.put("fund", new SqlParameterValue(Types.NVARCHAR, fund));
        var heads = jdbc.sql("""
                SELECT TOP (%d) j.id, j.public_id, j.journal_no, j.posting_date, j.document_date, j.journal_type, j.source_module, j.source_ref,
                       j.description, j.status
                FROM acct.journal j
                WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date BETWEEN :from AND :to
                  AND (:type IS NULL OR j.journal_type = :type) AND (:module IS NULL OR j.source_module = :module)
                  AND (:fund IS NULL OR EXISTS (SELECT 1 FROM acct.journal_line x WHERE x.journal_id = j.id AND x.fund_code = :fund))
                ORDER BY j.posting_date, j.journal_no, j.id
                """.formatted(JOURNAL_LIMIT + 1)).params(params).query((rs, n) -> new Object[] {rs.getLong(1), UUID.fromString(rs.getString(2)),
                        rs.getString(3), rs.getObject(4, LocalDate.class), rs.getObject(5, LocalDate.class), rs.getString(6), rs.getString(7),
                        rs.getString(8), rs.getString(9), rs.getString(10)}).list();
        var truncated = heads.size() > JOURNAL_LIMIT;
        heads = heads.subList(0, Math.min(heads.size(), JOURNAL_LIMIT));
        var linesByJournal = new HashMap<Long, List<JournalLineRow>>();
        var units = new HashMap<Long, String>();
        for (var chunk : chunks(heads.stream().map(h -> (Long) h[0]).toList(), 1000)) {
            jdbc.sql("""
                    SELECT l.journal_id, l.line_no, a.code, v.name, l.fund_code, l.org_unit_id, l.description, l.debit, l.credit,
                           l.subledger_type, l.subledger_ref
                    FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                    OUTER APPLY (SELECT TOP 1 av.name FROM acct.account_version av WHERE av.account_id = a.id AND av.valid_from <= j.posting_date
                                 ORDER BY av.valid_from DESC) v
                    WHERE l.journal_id IN (:ids)
                    ORDER BY l.journal_id, l.line_no
                    """).param("ids", chunk).query((rs, n) -> {
                        var unit = units.computeIfAbsent(rs.getLong(6), id -> org.unit(id).map(OrgDirectory.UnitRef::code).orElse(null));
                        linesByJournal.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new JournalLineRow(rs.getInt(2), rs.getString(3),
                                rs.getString(4), rs.getString(5), unit, rs.getString(7), rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getString(10),
                                rs.getString(11)));
                        return Boolean.TRUE;
                    }).list();
        }
        var entries = new ArrayList<JournalEntryRow>();
        var td = BigDecimal.ZERO;
        var tc = BigDecimal.ZERO;
        for (var h : heads) {
            var lines = linesByJournal.getOrDefault((Long) h[0], List.of()).stream().filter(l -> fund == null || fund.equals(l.fundCode())).toList();
            var d = sum(lines, JournalLineRow::debit);
            var c = sum(lines, JournalLineRow::credit);
            td = td.add(d);
            tc = tc.add(c);
            entries.add(new JournalEntryRow((UUID) h[1], (String) h[2], (LocalDate) h[3], (LocalDate) h[4], (String) h[5], (String) h[6], (String) h[7],
                    (String) h[8], (String) h[9], lines, d, c));
        }
        return new GeneralJournal(from, to, fund, type, module, entries, td, tc, truncated);
    }

    // --- subsidiary ledgers ---

    record SubledgerRow(String subledgerRef, BigDecimal opening, BigDecimal debit, BigDecimal credit, BigDecimal closing) {
    }

    record SubledgerSummary(String subledgerType, String accountCode, LocalDate from, LocalDate to, String fundCode, List<SubledgerRow> rows,
            BigDecimal opening, BigDecimal debit, BigDecimal credit, BigDecimal closing) {
    }

    record SubledgerLine(UUID journalId, String journalNo, LocalDate postingDate, String accountCode, String description, String fundCode,
            BigDecimal debit, BigDecimal credit, BigDecimal balance) {
    }

    record SubledgerDetail(String subledgerType, String subledgerRef, String accountCode, LocalDate from, LocalDate to, String fundCode,
            BigDecimal opening, List<SubledgerLine> lines, BigDecimal closing, boolean truncated) {
    }

    /**
     * Each party of a subledger type (MP-5.6-05): its opening balance at {@code from}, movements to {@code to} and closing
     * balance, optionally for one control account. The control account's general-ledger balance equals the total.
     */
    @Transactional(readOnly = true)
    public SubledgerSummary subsidiaryLedger(String subledgerType, String accountCode, LocalDate from, LocalDate to, String fundCode) {
        access.require(LedgerReports.READ);
        range(from, to);
        var type = requireType(subledgerType);
        var account = account(accountCode);
        var params = subledgerParams(type, account, from, to, fundCode, null);
        var rows = jdbc.sql("""
                SELECT l.subledger_ref,
                       SUM(CASE WHEN j.posting_date < :from THEN l.debit - l.credit ELSE 0 END),
                       SUM(CASE WHEN j.posting_date >= :from THEN l.debit ELSE 0 END),
                       SUM(CASE WHEN j.posting_date >= :from THEN l.credit ELSE 0 END)
                FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE l.subledger_type = :type AND j.status IN ('POSTED', 'REVERSED') AND j.posting_date <= :to
                  AND (:acct IS NULL OR a.code = :acct) AND (:fund IS NULL OR l.fund_code = :fund)
                GROUP BY l.subledger_ref
                ORDER BY l.subledger_ref
                """).params(params).query((rs, n) -> {
                    var opening = rs.getBigDecimal(2);
                    var d = rs.getBigDecimal(3);
                    var c = rs.getBigDecimal(4);
                    return new SubledgerRow(rs.getString(1), opening, d, c, opening.add(d).subtract(c));
                }).list().stream().filter(r -> r.opening().signum() != 0 || r.debit().signum() != 0 || r.credit().signum() != 0).toList();
        return new SubledgerSummary(type, account, from, to, upper(fundCode), rows, sum(rows, SubledgerRow::opening), sum(rows, SubledgerRow::debit),
                sum(rows, SubledgerRow::credit), sum(rows, SubledgerRow::closing));
    }

    /** One party's postings with a running balance. */
    @Transactional(readOnly = true)
    public SubledgerDetail subsidiaryLedgerDetail(String subledgerType, String subledgerRef, String accountCode, LocalDate from, LocalDate to,
            String fundCode) {
        access.require(LedgerReports.READ);
        range(from, to);
        var type = requireType(subledgerType);
        if (blank(subledgerRef)) {
            throw new Errors.RuleViolation("REQUIRED", "Give the subledger reference");
        }
        var account = account(accountCode);
        var params = subledgerParams(type, account, from, to, fundCode, subledgerRef.trim());
        var opening = jdbc.sql("""
                SELECT COALESCE(SUM(l.debit - l.credit), 0) FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.account a ON a.id = l.account_id
                WHERE l.subledger_type = :type AND l.subledger_ref = :ref AND j.status IN ('POSTED', 'REVERSED') AND j.posting_date < :from
                  AND (:acct IS NULL OR a.code = :acct) AND (:fund IS NULL OR l.fund_code = :fund)
                """).params(params).query(BigDecimal.class).single();
        var raw = jdbc.sql("""
                SELECT TOP (%d) j.public_id, j.journal_no, j.posting_date, a.code, COALESCE(l.description, j.description), l.fund_code, l.debit, l.credit
                FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE l.subledger_type = :type AND l.subledger_ref = :ref AND j.status IN ('POSTED', 'REVERSED')
                  AND j.posting_date BETWEEN :from AND :to AND (:acct IS NULL OR a.code = :acct) AND (:fund IS NULL OR l.fund_code = :fund)
                ORDER BY j.posting_date, j.journal_no, l.line_no
                """.formatted(LINE_LIMIT + 1)).params(params).query((rs, n) -> new Object[] {UUID.fromString(rs.getString(1)), rs.getString(2),
                        rs.getObject(3, LocalDate.class), rs.getString(4), rs.getString(5), rs.getString(6), rs.getBigDecimal(7), rs.getBigDecimal(8)}).list();
        var running = opening;
        var lines = new ArrayList<SubledgerLine>();
        for (var r : raw.subList(0, Math.min(raw.size(), LINE_LIMIT))) {
            running = running.add((BigDecimal) r[6]).subtract((BigDecimal) r[7]);
            lines.add(new SubledgerLine((UUID) r[0], (String) r[1], (LocalDate) r[2], (String) r[3], (String) r[4], (String) r[5], (BigDecimal) r[6],
                    (BigDecimal) r[7], running));
        }
        return new SubledgerDetail(type, subledgerRef.trim(), account, from, to, upper(fundCode), opening, lines, running, raw.size() > LINE_LIMIT);
    }

    /** The subledger types in use, for the report's selector. */
    @Transactional(readOnly = true)
    public List<String> subledgerTypes() {
        access.require(LedgerReports.READ);
        return jdbc.sql("SELECT DISTINCT subledger_type FROM acct.journal_line WHERE subledger_type IS NOT NULL ORDER BY subledger_type")
                .query(String.class).list();
    }

    private Map<String, Object> subledgerParams(String type, String account, LocalDate from, LocalDate to, String fundCode, String ref) {
        var params = new HashMap<String, Object>();
        params.put("type", type);
        params.put("from", from);
        params.put("to", to);
        params.put("acct", new SqlParameterValue(Types.NVARCHAR, account));
        params.put("fund", new SqlParameterValue(Types.NVARCHAR, upper(fundCode)));
        params.put("ref", new SqlParameterValue(Types.NVARCHAR, ref));
        return params;
    }

    private static String account(String accountCode) {
        return blank(accountCode) ? null : ChartService.normalizeCode(accountCode);
    }

    private static String requireType(String subledgerType) {
        if (blank(subledgerType)) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the subledger (e.g. SUPPLIER, AGENT, EMPLOYEE)");
        }
        return subledgerType.trim().toUpperCase(Locale.ROOT);
    }

    // --- post-closing trial balance ---

    record ClosingRow(String accountCode, String accountName, String accountType, BigDecimal debit, BigDecimal credit) {
    }

    record PostClosingTrialBalance(int yearNo, LocalDate asOf, String fundCode, List<ClosingRow> rows, BigDecimal totalDebit, BigDecimal totalCredit,
            boolean balanced, boolean nominalAccountsClosed) {
    }

    /**
     * Balances after the year-end closing journal (MP-5.6-02): every period of the closed year, adjustment periods
     * included. Income and expense must then be zero; if an earlier year was never closed, its results show here.
     */
    @Transactional(readOnly = true)
    public PostClosingTrialBalance postClosing(int yearNo, String fundCode) {
        access.require(LedgerReports.READ);
        var year = years.findByYearNo(yearNo).orElseThrow(() -> new Errors.NotFound("Fiscal year " + yearNo));
        if (year.getClosedAt() == null) {
            throw new Errors.RuleViolation("YEAR_NOT_CLOSED", "Fiscal year " + yearNo + " has not been closed");
        }
        var fund = upper(fundCode);
        var rows = jdbc.sql("""
                SELECT a.code, v.name, a.account_type, SUM(b.debit_total - b.credit_total)
                FROM acct.gl_balance b
                JOIN acct.accounting_period p ON p.id = b.period_id JOIN acct.fiscal_year y ON y.id = p.fiscal_year_id
                JOIN acct.account a ON a.id = b.account_id
                OUTER APPLY (SELECT TOP 1 av.name FROM acct.account_version av WHERE av.account_id = a.id AND av.valid_from <= :end
                             ORDER BY av.valid_from DESC) v
                WHERE y.year_no <= :year AND (:fund IS NULL OR b.fund_code = :fund)
                GROUP BY a.code, v.name, a.account_type
                HAVING SUM(b.debit_total - b.credit_total) <> 0
                ORDER BY a.code
                """).param("end", year.getEndDate()).param("year", yearNo).param("fund", new SqlParameterValue(Types.NVARCHAR, fund))
                .query((rs, n) -> {
                    var net = rs.getBigDecimal(4);
                    return new ClosingRow(rs.getString(1), rs.getString(2), rs.getString(3), net.signum() > 0 ? net : BigDecimal.ZERO,
                            net.signum() < 0 ? net.negate() : BigDecimal.ZERO);
                }).list();
        var d = sum(rows, ClosingRow::debit);
        var c = sum(rows, ClosingRow::credit);
        var nominalClear = rows.stream().noneMatch(r -> r.accountType().equals("INCOME") || r.accountType().equals("EXPENSE"));
        return new PostClosingTrialBalance(yearNo, year.getEndDate(), fund, rows, d, c, d.compareTo(c) == 0, nominalClear);
    }

    // --- monthly trend ---

    record TrendRow(String accountCode, String accountName, String accountType, BigDecimal opening, List<BigDecimal> activity, List<BigDecimal> closing) {
    }

    record AccountTrend(int yearNo, String fundCode, String accountCode, List<String> periods, List<TrendRow> rows) {
    }

    /**
     * Each account's movement in every period of the year and its cumulative balance at each period end (MP-5.6-14,
     * 5.6-16), optionally for one account and what is below it in the chart. Balance-sheet accounts open with all
     * earlier years; income and expense open at zero.
     */
    @Transactional(readOnly = true)
    public AccountTrend trend(int yearNo, String fundCode, String accountCode) {
        access.require(LedgerReports.READ);
        var year = years.findByYearNo(yearNo).orElseThrow(() -> new Errors.NotFound("Fiscal year " + yearNo));
        var periods = jdbc.sql("SELECT period_no, name FROM acct.accounting_period WHERE fiscal_year_id = :fy ORDER BY period_no")
                .param("fy", year.getId()).query((rs, n) -> new Object[] {rs.getInt(1), rs.getString(2)}).list();
        var index = new HashMap<Integer, Integer>();
        for (int i = 0; i < periods.size(); i++) {
            index.put((Integer) periods.get(i)[0], i);
        }
        var fund = upper(fundCode);
        var root = account(accountCode);
        var below = root == null ? null : belowCodes(root, year.getEndDate());
        // the period number is worked out once in the inner query: SQL Server does not match a parameterised CASE
        // in the select list with the same CASE in GROUP BY
        var raw = jdbc.sql("""
                SELECT x.code, x.name, x.account_type, x.pno, SUM(x.net)
                FROM (SELECT a.code, v.name, a.account_type, CASE WHEN y.year_no = :year THEN p.period_no ELSE -1 END AS pno,
                             b.debit_total - b.credit_total AS net
                      FROM acct.gl_balance b
                      JOIN acct.accounting_period p ON p.id = b.period_id JOIN acct.fiscal_year y ON y.id = p.fiscal_year_id
                      JOIN acct.account a ON a.id = b.account_id
                      OUTER APPLY (SELECT TOP 1 av.name FROM acct.account_version av WHERE av.account_id = a.id AND av.valid_from <= :end
                                   ORDER BY av.valid_from DESC) v
                      WHERE (y.year_no = :year OR (y.year_no < :year AND a.account_type IN ('ASSET', 'LIABILITY', 'EQUITY')))
                        AND (:fund IS NULL OR b.fund_code = :fund)) x
                GROUP BY x.code, x.name, x.account_type, x.pno
                """).param("end", year.getEndDate()).param("year", yearNo).param("fund", new SqlParameterValue(Types.NVARCHAR, fund))
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getBigDecimal(5)}).list();
        var byCode = new TreeMap<String, Trend>();
        for (var r : raw) {
            var code = (String) r[0];
            if (below != null && !below.contains(code)) {
                continue;
            }
            var t = byCode.computeIfAbsent(code, k -> new Trend((String) r[1], (String) r[2], periods.size()));
            var periodNo = (Integer) r[3];
            if (periodNo < 0) {
                t.opening = t.opening.add((BigDecimal) r[4]);
            } else {
                var i = index.get(periodNo);
                t.activity.set(i, t.activity.get(i).add((BigDecimal) r[4]));
            }
        }
        var rows = new ArrayList<TrendRow>();
        byCode.forEach((code, t) -> {
            var closing = new ArrayList<BigDecimal>();
            var running = t.opening;
            for (var a : t.activity) {
                running = running.add(a);
                closing.add(running);
            }
            rows.add(new TrendRow(code, t.name, t.type, t.opening, t.activity, closing));
        });
        return new AccountTrend(yearNo, fund, root, periods.stream().map(p -> (String) p[1]).toList(), rows);
    }

    private static final class Trend {
        final String name;
        final String type;
        BigDecimal opening = BigDecimal.ZERO;
        final List<BigDecimal> activity = new ArrayList<>();

        Trend(String name, String type, int periods) {
            this.name = name;
            this.type = type;
            for (int i = 0; i < periods; i++) {
                activity.add(BigDecimal.ZERO);
            }
        }
    }

    /** The account and every account below it in the chart (as it stood on {@code date}). */
    private Set<String> belowCodes(String root, LocalDate date) {
        var parents = new HashMap<String, String>();
        jdbc.sql("""
                SELECT a.code, pa.code FROM acct.account a
                CROSS APPLY (SELECT TOP 1 av.parent_account_id FROM acct.account_version av WHERE av.account_id = a.id AND av.valid_from <= :d
                             ORDER BY av.valid_from DESC) v
                LEFT JOIN acct.account pa ON pa.id = v.parent_account_id
                """).param("d", date).query((rs, n) -> {
                    parents.put(rs.getString(1), rs.getString(2));
                    return Boolean.TRUE;
                }).list();
        if (!parents.containsKey(root)) {
            throw new Errors.NotFound("Account " + root);
        }
        var out = new HashSet<String>();
        for (var code : parents.keySet()) {
            var c = code;
            var guard = 0;
            while (c != null && guard++ < 50) {
                if (c.equals(root)) {
                    out.add(code);
                    break;
                }
                c = parents.get(c);
            }
        }
        return out;
    }

    // --- helpers ---

    private static void range(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Give a from and to date, from not after to");
        }
    }

    private static <T> BigDecimal sum(List<T> rows, Function<T, BigDecimal> f) {
        return rows.stream().map(f).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static <T> List<List<T>> chunks(List<T> list, int size) {
        var out = new ArrayList<List<T>>();
        for (int i = 0; i < list.size(); i += size) {
            out.add(list.subList(i, Math.min(list.size(), i + size)));
        }
        return out;
    }

    private static String upper(String s) {
        return blank(s) ? null : s.trim().toUpperCase(Locale.ROOT);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
