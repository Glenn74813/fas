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
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/**
 * Books and ledgers read from posted journals (MP-5.6-02, 5.6-03, 5.6-05, 5.6-14, 5.6-16): the General Journal, the
 * subsidiary ledgers by subledger type (suppliers, agents, employees, customers …), the post-closing trial balance of
 * a closed year, and the monthly trend of account balances. Posted and later reversed journals both count, as their
 * reversals do. Amounts are signed debit-positive. Each can be run for the offices under a unit of a reporting
 * dimension (TOR 1.2, 2.1.6: a sector, region, branch …), grouped as the structure stood on the report date or as it
 * stands now; {@code coverage} names it for the heading (empty for all offices).
 */
@Service
class JournalReports {

    private static final int JOURNAL_LIMIT = 2_000;
    private static final int LINE_LIMIT = 20_000;

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final OrgDirectory org;
    private final FiscalYearRepository years;
    private final ReportingDimensions dimensions;

    private final JournalScope scope;

    JournalReports(JdbcClient jdbc, AccessGuard access, OrgDirectory org, FiscalYearRepository years, ReportingDimensions dimensions, JournalScope scope) {
        this.scope = scope;
        this.dimensions = dimensions;
        this.jdbc = jdbc;
        this.access = access;
        this.org = org;
        this.years = years;
    }

    // --- General Journal ---

    record JournalLineRow(int lineNo, String accountCode, String accountName, String fundCode, String orgUnitCode, String description,
            BigDecimal debit, BigDecimal credit, String subledgerType, String subledgerRef, String orgUnitName) {

        JournalLineRow(int lineNo, String accountCode, String accountName, String fundCode, String orgUnitCode, String description,
                BigDecimal debit, BigDecimal credit, String subledgerType, String subledgerRef) {
            this(lineNo, accountCode, accountName, fundCode, orgUnitCode, description, debit, credit, subledgerType, subledgerRef, null);
        }
    }

    record JournalEntryRow(UUID journalId, String journalNo, LocalDate postingDate, LocalDate documentDate, String journalType, String sourceModule,
            String sourceRef, String description, String status, List<JournalLineRow> lines, BigDecimal totalDebit, BigDecimal totalCredit,
            String entryKind) {

        /** {@code entryKind}: REGULAR, ADJUSTING or CLOSING (TOR 2.1.1). */
        JournalEntryRow(UUID journalId, String journalNo, LocalDate postingDate, LocalDate documentDate, String journalType, String sourceModule,
                String sourceRef, String description, String status, List<JournalLineRow> lines, BigDecimal totalDebit, BigDecimal totalCredit) {
            this(journalId, journalNo, postingDate, documentDate, journalType, sourceModule, sourceRef, description, status, lines, totalDebit,
                    totalCredit, null);
        }
    }

    record GeneralJournal(LocalDate from, LocalDate to, String fundCode, String journalType, String sourceModule, List<JournalEntryRow> entries,
            BigDecimal totalDebit, BigDecimal totalCredit, boolean truncated, String coverage) {
    }

    /**
     * Posted journals in posting-date order with their lines (MP-5.6-03); each filter is optional. For the screen: at
     * most {@value #JOURNAL_LIMIT} journals, {@code truncated} saying there are more (the printed book has them all).
     */
    @Transactional(readOnly = true)
    public GeneralJournal generalJournal(LocalDate from, LocalDate to, String fundCode, String journalType, String sourceModule) {
        return generalJournal(from, to, fundCode, journalType, sourceModule, ReportingDimensions.By.ALL);
    }

    /**
     * As above for the offices under a unit of a reporting dimension (TOR 2.1.6): the journals with a line of those
     * offices, all their lines shown so each entry still balances.
     */
    @Transactional(readOnly = true)
    public GeneralJournal generalJournal(LocalDate from, LocalDate to, String fundCode, String journalType, String sourceModule,
            ReportingDimensions.By dimension) {
        var visible = access.requireAny(LedgerReports.READ);
        range(from, to);
        var by = dimensions.filter(dimension, to);
        var page = page(from, to, fundCode, journalType, sourceModule, by.all() ? null : by.unitIds(), 0, JOURNAL_LIMIT + 1, visible);
        var truncated = page.size() > JOURNAL_LIMIT;
        var entries = page.subList(0, Math.min(page.size(), JOURNAL_LIMIT));
        return new GeneralJournal(from, to, upper(fundCode), upper(journalType), blank(sourceModule) ? null : sourceModule.trim(), entries,
                sum(entries, JournalEntryRow::totalDebit), sum(entries, JournalEntryRow::totalCredit), truncated, by.label());
    }

    /**
     * Every posted journal of the period for the printed General Journal (TOR 1.16: the book in full), read a page of
     * {@code pageSize} journals at a time and handed to {@code sink} in posting-date order. With {@code units} (the
     * offices a "Report by" covers) only journals with a line of those offices; their lines are all shown, so each
     * entry still balances. {@code sink} returns false to stop.
     */
    @Transactional(readOnly = true)
    public void eachJournal(LocalDate from, LocalDate to, String fundCode, java.util.Collection<Long> units, int pageSize,
            java.util.function.Predicate<JournalEntryRow> sink) {
        var visible = access.requireAny(LedgerReports.READ);
        range(from, to);
        for (int offset = 0;; offset += pageSize) {
            var page = page(from, to, fundCode, null, null, units, offset, pageSize, visible);
            for (var e : page) {
                if (!sink.test(e)) {
                    return;
                }
            }
            if (page.size() < pageSize) {
                return;
            }
        }
    }

    private List<JournalEntryRow> page(LocalDate from, LocalDate to, String fundCode, String journalType, String sourceModule,
            java.util.Collection<Long> offices, int offset, int limit, ph.gov.pcso.fas.shared.security.DataScope visible) {
        var fund = upper(fundCode);
        var type = upper(journalType);
        var module = blank(sourceModule) ? null : sourceModule.trim();
        var params = new HashMap<String, Object>();
        params.put("from", from);
        params.put("to", to);
        params.put("type", new SqlParameterValue(Types.NVARCHAR, type));
        params.put("module", new SqlParameterValue(Types.NVARCHAR, module));
        params.put("fund", new SqlParameterValue(Types.NVARCHAR, fund));
        params.put("allUnits", offices == null ? 1 : 0);
        params.put("units", offices == null || offices.isEmpty() ? List.of(-1L) : List.copyOf(offices));
        params.put("offset", offset);
        params.put("limit", limit);
        var heads = jdbc.sql(scope.apply("""
                SELECT j.id, j.public_id, j.journal_no, j.posting_date, j.document_date, j.journal_type, j.source_module, j.source_ref,
                       j.description, j.status, j.entry_kind
                FROM acct.journal j
                WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date BETWEEN :from AND :to
                  AND (:type IS NULL OR j.journal_type = :type) AND (:module IS NULL OR j.source_module = :module)
                  AND (:fund IS NULL OR EXISTS (SELECT 1 FROM acct.journal_line x WHERE x.journal_id = j.id AND x.fund_code = :fund))
                  AND (:allUnits = 1 OR EXISTS (SELECT 1 FROM acct.journal_line u WHERE u.journal_id = j.id AND u.org_unit_id IN (:units)))
                  AND EXISTS (SELECT 1 FROM acct.journal_line sx WHERE sx.journal_id = j.id /*scope:lines:sx*/)
                ORDER BY j.posting_date, j.journal_no, j.id
                OFFSET :offset ROWS FETCH NEXT :limit ROWS ONLY
                """, visible, params)).params(params).query((rs, n) -> new Object[] {rs.getLong(1), UUID.fromString(rs.getString(2)),
                        rs.getString(3), rs.getObject(4, LocalDate.class), rs.getObject(5, LocalDate.class), rs.getString(6), rs.getString(7),
                        rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11)}).list();
        var linesByJournal = new HashMap<Long, List<JournalLineRow>>();
        var units = new HashMap<Long, java.util.Optional<OrgDirectory.UnitRef>>();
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
                        if (!visible.allows(rs.getLong(6), rs.getString(5))) {
                            return Boolean.FALSE; // a branch user sees only their offices' lines of a shared journal
                        }
                        var unit = units.computeIfAbsent(rs.getLong(6), org::unit);
                        linesByJournal.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new JournalLineRow(rs.getInt(2), rs.getString(3),
                                rs.getString(4), rs.getString(5), unit.map(OrgDirectory.UnitRef::code).orElse(null), rs.getString(7), rs.getBigDecimal(8),
                                rs.getBigDecimal(9), rs.getString(10), rs.getString(11), unit.map(OrgDirectory.UnitRef::name).orElse(null)));
                        return Boolean.TRUE;
                    }).list();
        }
        var entries = new ArrayList<JournalEntryRow>();
        for (var h : heads) {
            var lines = linesByJournal.getOrDefault((Long) h[0], List.of()).stream().filter(l -> fund == null || fund.equals(l.fundCode())).toList();
            entries.add(new JournalEntryRow((UUID) h[1], (String) h[2], (LocalDate) h[3], (LocalDate) h[4], (String) h[5], (String) h[6], (String) h[7],
                    (String) h[8], (String) h[9], lines, sum(lines, JournalLineRow::debit), sum(lines, JournalLineRow::credit), (String) h[10]));
        }
        return entries;
    }

    // --- subsidiary ledgers ---

    record SubledgerRow(String subledgerRef, BigDecimal opening, BigDecimal debit, BigDecimal credit, BigDecimal closing) {
    }

    record SubledgerSummary(String subledgerType, String accountCode, LocalDate from, LocalDate to, String fundCode, List<SubledgerRow> rows,
            BigDecimal opening, BigDecimal debit, BigDecimal credit, BigDecimal closing, String coverage, String accountName) {
    }

    record SubledgerLine(UUID journalId, String journalNo, LocalDate postingDate, String accountCode, String description, String fundCode,
            BigDecimal debit, BigDecimal credit, BigDecimal balance, String accountName, String orgUnitCode, String orgUnitName,
            LocalDate documentDate) {
    }

    record SubledgerDetail(String subledgerType, String subledgerRef, String accountCode, LocalDate from, LocalDate to, String fundCode,
            BigDecimal opening, List<SubledgerLine> lines, BigDecimal closing, boolean truncated, String coverage) {
    }

    /**
     * Each party of a subledger type (MP-5.6-05): its opening balance at {@code from}, movements to {@code to} and closing
     * balance, optionally for one control account. The control account's general-ledger balance equals the total.
     */
    @Transactional(readOnly = true)
    public SubledgerSummary subsidiaryLedger(String subledgerType, String accountCode, LocalDate from, LocalDate to, String fundCode) {
        return subsidiaryLedger(subledgerType, accountCode, from, to, fundCode, ReportingDimensions.By.ALL);
    }

    /** As above for the offices under a unit of a reporting dimension (TOR 2.1.6). */
    @Transactional(readOnly = true)
    public SubledgerSummary subsidiaryLedger(String subledgerType, String accountCode, LocalDate from, LocalDate to, String fundCode,
            ReportingDimensions.By dimension) {
        var visible = access.requireAny(LedgerReports.READ);
        range(from, to);
        var type = requireType(subledgerType);
        var account = account(accountCode);
        var by = dimensions.filter(dimension, to);
        var params = subledgerParams(type, account, from, to, fundCode, null, by);
        var rows = jdbc.sql(scope.apply("""
                SELECT l.subledger_ref,
                       SUM(CASE WHEN j.posting_date < :from THEN l.debit - l.credit ELSE 0 END),
                       SUM(CASE WHEN j.posting_date >= :from THEN l.debit ELSE 0 END),
                       SUM(CASE WHEN j.posting_date >= :from THEN l.credit ELSE 0 END)
                FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE l.subledger_type = :type AND j.status IN ('POSTED', 'REVERSED') AND j.posting_date <= :to
                  AND (:acct IS NULL OR a.code = :acct) AND (:fund IS NULL OR l.fund_code = :fund)
                  AND (:allUnits = 1 OR l.org_unit_id IN (:units)) /*scope:lines:l*/
                GROUP BY l.subledger_ref
                ORDER BY l.subledger_ref
                """, visible, params)).params(params).query((rs, n) -> {
                    var opening = rs.getBigDecimal(2);
                    var d = rs.getBigDecimal(3);
                    var c = rs.getBigDecimal(4);
                    return new SubledgerRow(rs.getString(1), opening, d, c, opening.add(d).subtract(c));
                }).list().stream().filter(r -> r.opening().signum() != 0 || r.debit().signum() != 0 || r.credit().signum() != 0).toList();
        return new SubledgerSummary(type, account, from, to, upper(fundCode), rows, sum(rows, SubledgerRow::opening), sum(rows, SubledgerRow::debit),
                sum(rows, SubledgerRow::credit), sum(rows, SubledgerRow::closing), by.label(), accountName(account, to));
    }

    /** One party's postings with a running balance. */
    @Transactional(readOnly = true)
    public SubledgerDetail subsidiaryLedgerDetail(String subledgerType, String subledgerRef, String accountCode, LocalDate from, LocalDate to,
            String fundCode) {
        return subsidiaryLedgerDetail(subledgerType, subledgerRef, accountCode, from, to, fundCode, ReportingDimensions.By.ALL);
    }

    /** As above for the offices under a unit of a reporting dimension (TOR 2.1.6). */
    @Transactional(readOnly = true)
    public SubledgerDetail subsidiaryLedgerDetail(String subledgerType, String subledgerRef, String accountCode, LocalDate from, LocalDate to,
            String fundCode, ReportingDimensions.By dimension) {
        var visible = access.requireAny(LedgerReports.READ);
        range(from, to);
        var type = requireType(subledgerType);
        if (blank(subledgerRef)) {
            throw new Errors.RuleViolation("REQUIRED", "Give the subledger reference");
        }
        var account = account(accountCode);
        var by = dimensions.filter(dimension, to);
        var params = subledgerParams(type, account, from, to, fundCode, subledgerRef.trim(), by);
        var opening = jdbc.sql(scope.apply("""
                SELECT COALESCE(SUM(l.debit - l.credit), 0) FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.account a ON a.id = l.account_id
                WHERE l.subledger_type = :type AND l.subledger_ref = :ref AND j.status IN ('POSTED', 'REVERSED') AND j.posting_date < :from
                  AND (:acct IS NULL OR a.code = :acct) AND (:fund IS NULL OR l.fund_code = :fund)
                  AND (:allUnits = 1 OR l.org_unit_id IN (:units)) /*scope:lines:l*/
                """, visible, params)).params(params).query(BigDecimal.class).single();
        var raw = jdbc.sql(scope.apply("""
                SELECT TOP (%d) j.public_id, j.journal_no, j.posting_date, a.code, COALESCE(l.description, j.description), l.fund_code, l.debit, l.credit,
                       v.name, l.org_unit_id, j.document_date
                FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                OUTER APPLY (SELECT TOP 1 av.name FROM acct.account_version av WHERE av.account_id = a.id AND av.valid_from <= j.posting_date
                             ORDER BY av.valid_from DESC) v
                WHERE l.subledger_type = :type AND l.subledger_ref = :ref AND j.status IN ('POSTED', 'REVERSED')
                  AND j.posting_date BETWEEN :from AND :to AND (:acct IS NULL OR a.code = :acct) AND (:fund IS NULL OR l.fund_code = :fund)
                  AND (:allUnits = 1 OR l.org_unit_id IN (:units)) /*scope:lines:l*/
                ORDER BY j.posting_date, j.journal_no, l.line_no
                """.formatted(LINE_LIMIT + 1), visible, params)).params(params).query((rs, n) -> new Object[] {UUID.fromString(rs.getString(1)), rs.getString(2),
                        rs.getObject(3, LocalDate.class), rs.getString(4), rs.getString(5), rs.getString(6), rs.getBigDecimal(7), rs.getBigDecimal(8),
                        rs.getString(9), rs.getLong(10), rs.getObject(11, LocalDate.class)}).list();
        var running = opening;
        var lines = new ArrayList<SubledgerLine>();
        var units = new HashMap<Long, java.util.Optional<OrgDirectory.UnitRef>>();
        for (var r : raw.subList(0, Math.min(raw.size(), LINE_LIMIT))) {
            running = running.add((BigDecimal) r[6]).subtract((BigDecimal) r[7]);
            var unit = units.computeIfAbsent((Long) r[9], org::unit);
            lines.add(new SubledgerLine((UUID) r[0], (String) r[1], (LocalDate) r[2], (String) r[3], (String) r[4], (String) r[5], (BigDecimal) r[6],
                    (BigDecimal) r[7], running, (String) r[8], unit.map(OrgDirectory.UnitRef::code).orElse(null),
                    unit.map(OrgDirectory.UnitRef::name).orElse(null), (LocalDate) r[10]));
        }
        return new SubledgerDetail(type, subledgerRef.trim(), account, from, to, upper(fundCode), opening, lines, running, raw.size() > LINE_LIMIT,
                by.label());
    }

    /** The subledger types in use, for the report's selector. */
    @Transactional(readOnly = true)
    public List<String> subledgerTypes() {
        access.requireAny(LedgerReports.READ);
        return jdbc.sql("SELECT DISTINCT subledger_type FROM acct.journal_line WHERE subledger_type IS NOT NULL ORDER BY subledger_type")
                .query(String.class).list();
    }

    private Map<String, Object> subledgerParams(String type, String account, LocalDate from, LocalDate to, String fundCode, String ref,
            ReportingDimensions.Filter by) {
        var params = new HashMap<String, Object>();
        params.put("allUnits", by.sqlAll());
        params.put("units", by.sqlUnits());
        params.put("type", type);
        params.put("from", from);
        params.put("to", to);
        params.put("acct", new SqlParameterValue(Types.NVARCHAR, account));
        params.put("fund", new SqlParameterValue(Types.NVARCHAR, upper(fundCode)));
        params.put("ref", new SqlParameterValue(Types.NVARCHAR, ref));
        return params;
    }

    /** The account's name as it stood on {@code date}; null for none. */
    private String accountName(String code, LocalDate date) {
        return code == null ? null : jdbc.sql("""
                SELECT v.name FROM acct.account a OUTER APPLY (SELECT TOP 1 av.name FROM acct.account_version av WHERE av.account_id = a.id
                AND av.valid_from <= :d ORDER BY av.valid_from DESC) v WHERE a.code = :code""").param("code", code).param("d", date)
                .query(String.class).optional().orElse(null);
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
            boolean balanced, boolean nominalAccountsClosed, String coverage) {
    }

    /**
     * Balances after the year-end closing journal (MP-5.6-02): every period of the closed year, adjustment periods
     * included. Income and expense must then be zero; if an earlier year was never closed, its results show here.
     */
    @Transactional(readOnly = true)
    public PostClosingTrialBalance postClosing(int yearNo, String fundCode) {
        return postClosing(yearNo, fundCode, ReportingDimensions.By.ALL);
    }

    /** As above for the offices under a unit of a reporting dimension (TOR 2.1.6), as the structure stood at the year end or stands now. */
    @Transactional(readOnly = true)
    public PostClosingTrialBalance postClosing(int yearNo, String fundCode, ReportingDimensions.By dimension) {
        var visible = access.requireAny(LedgerReports.READ);
        var params = new HashMap<String, Object>();
        var year = years.findByYearNo(yearNo).orElseThrow(() -> new Errors.NotFound("Fiscal year " + yearNo));
        if (year.getClosedAt() == null) {
            throw new Errors.RuleViolation("YEAR_NOT_CLOSED", "Fiscal year " + yearNo + " has not been closed");
        }
        var fund = upper(fundCode);
        var by = dimensions.filter(dimension, year.getEndDate());
        var rows = jdbc.sql(scope.apply("""
                SELECT a.code, v.name, a.account_type, SUM(b.debit_total - b.credit_total)
                FROM acct.gl_balance b
                JOIN acct.accounting_period p ON p.id = b.period_id JOIN acct.fiscal_year y ON y.id = p.fiscal_year_id
                JOIN acct.account a ON a.id = b.account_id
                OUTER APPLY (SELECT TOP 1 av.name FROM acct.account_version av WHERE av.account_id = a.id AND av.valid_from <= :end
                             ORDER BY av.valid_from DESC) v
                WHERE y.year_no <= :year AND (:fund IS NULL OR b.fund_code = :fund) AND (:allUnits = 1 OR b.org_unit_id IN (:units)) /*scope:lines:b*/
                GROUP BY a.code, v.name, a.account_type
                HAVING SUM(b.debit_total - b.credit_total) <> 0
                ORDER BY a.code
                """, visible, params)).params(params).param("end", year.getEndDate()).param("year", yearNo).param("fund", new SqlParameterValue(Types.NVARCHAR, fund))
                .param("allUnits", by.sqlAll()).param("units", by.sqlUnits())
                .query((rs, n) -> {
                    var net = rs.getBigDecimal(4);
                    return new ClosingRow(rs.getString(1), rs.getString(2), rs.getString(3), net.signum() > 0 ? net : BigDecimal.ZERO,
                            net.signum() < 0 ? net.negate() : BigDecimal.ZERO);
                }).list();
        var d = sum(rows, ClosingRow::debit);
        var c = sum(rows, ClosingRow::credit);
        var nominalClear = rows.stream().noneMatch(r -> r.accountType().equals("INCOME") || r.accountType().equals("EXPENSE"));
        return new PostClosingTrialBalance(yearNo, year.getEndDate(), fund, rows, d, c, d.compareTo(c) == 0, nominalClear, by.label());
    }

    // --- monthly trend ---

    record TrendRow(String accountCode, String accountName, String accountType, BigDecimal opening, List<BigDecimal> activity, List<BigDecimal> closing) {
    }

    record AccountTrend(int yearNo, String fundCode, String accountCode, List<String> periods, List<TrendRow> rows, String coverage) {
    }

    /**
     * Each account's movement in every period of the year and its cumulative balance at each period end (MP-5.6-14,
     * 5.6-16), optionally for one account and what is below it in the chart. Balance-sheet accounts open with all
     * earlier years; income and expense open at zero.
     */
    @Transactional(readOnly = true)
    public AccountTrend trend(int yearNo, String fundCode, String accountCode) {
        return trend(yearNo, fundCode, accountCode, ReportingDimensions.By.ALL);
    }

    /** As above for the offices under a unit of a reporting dimension (TOR 2.1.6), as the structure stood at the year end or stands now. */
    @Transactional(readOnly = true)
    public AccountTrend trend(int yearNo, String fundCode, String accountCode, ReportingDimensions.By dimension) {
        var visible = access.requireAny(LedgerReports.READ);
        var params = new HashMap<String, Object>();
        var year = years.findByYearNo(yearNo).orElseThrow(() -> new Errors.NotFound("Fiscal year " + yearNo));
        var by = dimensions.filter(dimension, year.getEndDate());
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
        var raw = jdbc.sql(scope.apply("""
                SELECT x.code, x.name, x.account_type, x.pno, SUM(x.net)
                FROM (SELECT a.code, v.name, a.account_type, CASE WHEN y.year_no = :year THEN p.period_no ELSE -1 END AS pno,
                             b.debit_total - b.credit_total AS net
                      FROM acct.gl_balance b
                      JOIN acct.accounting_period p ON p.id = b.period_id JOIN acct.fiscal_year y ON y.id = p.fiscal_year_id
                      JOIN acct.account a ON a.id = b.account_id
                      OUTER APPLY (SELECT TOP 1 av.name FROM acct.account_version av WHERE av.account_id = a.id AND av.valid_from <= :end
                                   ORDER BY av.valid_from DESC) v
                      WHERE (y.year_no = :year OR (y.year_no < :year AND a.account_type IN ('ASSET', 'LIABILITY', 'EQUITY')))
                        AND (:fund IS NULL OR b.fund_code = :fund) AND (:allUnits = 1 OR b.org_unit_id IN (:units)) /*scope:lines:b*/) x
                GROUP BY x.code, x.name, x.account_type, x.pno
                """, visible, params)).params(params).param("end", year.getEndDate()).param("year", yearNo).param("fund", new SqlParameterValue(Types.NVARCHAR, fund))
                .param("allUnits", by.sqlAll()).param("units", by.sqlUnits())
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
        return new AccountTrend(yearNo, fund, root, periods.stream().map(p -> (String) p[1]).toList(), rows, by.label());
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
