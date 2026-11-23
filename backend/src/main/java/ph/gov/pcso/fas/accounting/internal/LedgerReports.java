package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.sql.Types;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/**
 * Trial balance and general ledger inquiry (TOR 6.1-6.4, 7.x) read from posted data only. Balances are signed
 * debit-positive. Until year-end closing exists, income and expense of earlier fiscal years are shown on one line,
 * "unclosed results of prior years", so the trial balance still balances.
 */
@Service
class LedgerReports implements ph.gov.pcso.fas.accounting.LedgerApi {

    static final String READ = "acct:report:read";
    private static final int GL_LIMIT = 20_000;

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final PeriodService periods;
    private final OrgDirectory org;

    LedgerReports(JdbcClient jdbc, AccessGuard access, PeriodService periods, OrgDirectory org) {
        this.jdbc = jdbc;
        this.access = access;
        this.periods = periods;
        this.org = org;
    }

    /**
     * {@code normalBalance}: DEBIT or CREDIT, from the type and whether the account is a contra account;
     * {@code abnormal}: the closing balance is on the other side (GAM Vol. III), e.g. a credit balance in a cash account.
     */
    record TrialBalanceRow(String accountCode, String accountName, String accountType, BigDecimal opening,
            BigDecimal periodDebit, BigDecimal periodCredit, BigDecimal closing, String normalBalance, boolean abnormal) {

        TrialBalanceRow(String accountCode, String accountName, String accountType, BigDecimal opening, BigDecimal periodDebit,
                BigDecimal periodCredit, BigDecimal closing) {
            this(accountCode, accountName, accountType, opening, periodDebit, periodCredit, closing, null, false);
        }
    }

    record TrialBalance(String periodName, LocalDate startDate, LocalDate endDate, String fundCode, UUID orgUnitId,
            List<TrialBalanceRow> rows, BigDecimal totalDebit, BigDecimal totalCredit, BigDecimal periodDebit,
            BigDecimal periodCredit, boolean balanced) {
    }

    record LedgerLine(UUID journalId, String journalNo, LocalDate postingDate, String journalType, String description,
            String fundCode, String orgUnitCode, BigDecimal debit, BigDecimal credit, BigDecimal balance) {
    }

    record GeneralLedger(String accountCode, String accountName, String accountType, LocalDate from, LocalDate to,
            String fundCode, UUID orgUnitId, BigDecimal opening, List<LedgerLine> lines, BigDecimal totalDebit,
            BigDecimal totalCredit, BigDecimal closing, boolean truncated) {
    }

    @Transactional(readOnly = true)
    public TrialBalance trialBalance(UUID periodId, String fundCode, UUID orgUnitId) {
        return trialBalance(periodId, fundCode, orgUnitId, false);
    }

    /**
     * As {@link #trialBalance(UUID, String, UUID)}; with {@code includeSubUnits} the org unit is a cost centre and
     * everything below it in the structure (as it stood at the period end) is included (MP-5.6-19).
     */
    @Transactional(readOnly = true)
    public TrialBalance trialBalance(UUID periodId, String fundCode, UUID orgUnitId, boolean includeSubUnits) {
        access.require(READ);
        var p = periods.byPublicId(periodId).orElseThrow(() -> new Errors.NotFound("Period"));
        var fund = blank(fundCode) ? null : fundCode.trim().toUpperCase();
        Long unit = orgUnitId == null ? null : org.unitOn(orgUnitId, p.getEndDate()).map(OrgDirectory.UnitRef::id)
                .orElseThrow(() -> new Errors.NotFound("Org unit"));
        var units = new java.util.ArrayList<Long>();
        if (unit != null) {
            units.add(unit);
            if (includeSubUnits) {
                for (var u : jdbc.sql("SELECT DISTINCT org_unit_id FROM acct.gl_balance").query(Long.class).list()) {
                    if (!u.equals(unit) && org.selfAndAncestorsOn(u, p.getEndDate()).contains(unit)) {
                        units.add(u);
                    }
                }
            }
        }
        var fyStart = jdbc.sql("SELECT start_date FROM acct.fiscal_year WHERE id = :id").param("id", p.getFiscalYearId())
                .query(LocalDate.class).single();
        var params = new HashMap<String, Object>();
        params.put("pid", p.getId());
        params.put("fy", p.getFiscalYearId());
        params.put("pno", p.getPeriodNo());
        params.put("fyStart", fyStart);
        params.put("asOf", p.getEndDate());
        params.put("fund", new SqlParameterValue(Types.NVARCHAR, fund));
        params.put("unit", new SqlParameterValue(Types.BIGINT, unit));
        params.put("units", units.isEmpty() ? List.of(-1L) : units);
        // bucket: P = this period, O = opening (earlier periods of this year, or earlier years for balance-sheet
        // accounts), R = earlier years' income/expense (shown on one line)
        var rows = jdbc.sql("""
                WITH b AS (
                    SELECT gb.account_id, a.account_type,
                           CASE WHEN gb.period_id = :pid THEN 'P'
                                WHEN q.fiscal_year_id = :fy AND q.period_no < :pno THEN 'O'
                                WHEN y.start_date < :fyStart AND a.account_type IN ('ASSET', 'LIABILITY', 'EQUITY') THEN 'O'
                                WHEN y.start_date < :fyStart THEN 'R'
                           END AS bucket,
                           gb.debit_total, gb.credit_total
                    FROM acct.gl_balance gb
                    JOIN acct.accounting_period q ON q.id = gb.period_id
                    JOIN acct.fiscal_year y ON y.id = q.fiscal_year_id
                    JOIN acct.account a ON a.id = gb.account_id
                    WHERE (:fund IS NULL OR gb.fund_code = :fund) AND (:unit IS NULL OR gb.org_unit_id IN (:units))
                )
                SELECT b.account_id, a.code, v.name, b.account_type, b.bucket,
                       SUM(b.debit_total) AS d, SUM(b.credit_total) AS c
                FROM b
                JOIN acct.account a ON a.id = b.account_id
                OUTER APPLY (SELECT TOP 1 av.name FROM acct.account_version av
                             WHERE av.account_id = b.account_id AND av.valid_from <= :asOf
                             ORDER BY av.valid_from DESC) v
                WHERE b.bucket IS NOT NULL
                GROUP BY b.account_id, a.code, v.name, b.account_type, b.bucket
                ORDER BY a.code
                """).params(params).query((rs, n) -> new Object[] {rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getBigDecimal(6), rs.getBigDecimal(7)}).list();

        var byCode = new java.util.TreeMap<String, BigDecimal[]>(); // opening, pd, pc
        var meta = new HashMap<String, String[]>();
        var priorResults = BigDecimal.ZERO;
        for (var r : rows) {
            var code = (String) r[0];
            var d = (BigDecimal) r[4];
            var c = (BigDecimal) r[5];
            switch ((String) r[3]) {
                case "R" -> priorResults = priorResults.add(d).subtract(c);
                case "O" -> acc(byCode, code)[0] = acc(byCode, code)[0].add(d).subtract(c);
                default -> {
                    var a = acc(byCode, code);
                    a[1] = a[1].add(d);
                    a[2] = a[2].add(c);
                }
            }
            if (!"R".equals(r[3])) {
                meta.put(code, new String[] {(String) r[1], (String) r[2]});
            }
        }
        var out = new ArrayList<TrialBalanceRow>();
        var totalDr = BigDecimal.ZERO;
        var totalCr = BigDecimal.ZERO;
        var pd = BigDecimal.ZERO;
        var pc = BigDecimal.ZERO;
        if (priorResults.signum() != 0) {
            out.add(new TrialBalanceRow(null, "Unclosed results of prior years", "EQUITY", priorResults, BigDecimal.ZERO,
                    BigDecimal.ZERO, priorResults));
        }
        var contra = new java.util.HashSet<>(jdbc.sql("SELECT code FROM acct.account WHERE contra = 1").query(String.class).list());
        for (var e : byCode.entrySet()) {
            var a = e.getValue();
            var closing = a[0].add(a[1]).subtract(a[2]);
            if (a[0].signum() == 0 && a[1].signum() == 0 && a[2].signum() == 0) {
                continue;
            }
            var type = meta.get(e.getKey())[1];
            var debitNormal = ("ASSET".equals(type) || "EXPENSE".equals(type)) != contra.contains(e.getKey());
            var abnormal = debitNormal ? closing.signum() < 0 : closing.signum() > 0;
            out.add(new TrialBalanceRow(e.getKey(), meta.get(e.getKey())[0], type, a[0], a[1], a[2], closing, debitNormal ? "DEBIT" : "CREDIT", abnormal));
        }
        for (var r : out) {
            if (r.closing().signum() > 0) {
                totalDr = totalDr.add(r.closing());
            } else {
                totalCr = totalCr.add(r.closing().negate());
            }
            pd = pd.add(r.periodDebit());
            pc = pc.add(r.periodCredit());
        }
        return new TrialBalance(p.getName(), p.getStartDate(), p.getEndDate(), fund, orgUnitId, out, totalDr, totalCr, pd, pc,
                totalDr.compareTo(totalCr) == 0 && pd.compareTo(pc) == 0);
    }

    private static BigDecimal[] acc(java.util.Map<String, BigDecimal[]> m, String code) {
        return m.computeIfAbsent(code, k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
    }

    /** Posted lines of one account between two dates with a running balance (TOR 6.2: drill-down to the journal). */
    @Transactional(readOnly = true)
    public GeneralLedger generalLedger(String accountCode, LocalDate from, LocalDate to, String fundCode, UUID orgUnitId) {
        access.require(READ);
        if (from == null || to == null || to.isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Give a from and to date, from not after to");
        }
        var code = ChartService.normalizeCode(accountCode);
        var account = jdbc.sql("""
                SELECT a.id, a.account_type, v.name FROM acct.account a
                OUTER APPLY (SELECT TOP 1 av.name FROM acct.account_version av WHERE av.account_id = a.id
                             AND av.valid_from <= :to ORDER BY av.valid_from DESC) v
                WHERE a.code = :code
                """).param("code", code).param("to", to)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Account " + accountCode));
        var fund = blank(fundCode) ? null : fundCode.trim().toUpperCase();
        Long unit = orgUnitId == null ? null : org.unitOn(orgUnitId, to).map(OrgDirectory.UnitRef::id)
                .orElseThrow(() -> new Errors.NotFound("Org unit"));
        var type = (String) account[1];
        var balanceSheet = List.of("ASSET", "LIABILITY", "EQUITY").contains(type);
        // Income and expense restart each fiscal year.
        LocalDate openingFrom = balanceSheet ? null : jdbc.sql(
                        "SELECT start_date FROM acct.fiscal_year WHERE start_date <= :d AND end_date >= :d")
                .param("d", from).query(LocalDate.class).optional().orElse(from);
        var params = new HashMap<String, Object>();
        params.put("acct", account[0]);
        params.put("from", from);
        params.put("to", to);
        params.put("openFrom", new SqlParameterValue(Types.DATE, openingFrom == null ? null : java.sql.Date.valueOf(openingFrom)));
        params.put("fund", new SqlParameterValue(Types.NVARCHAR, fund));
        params.put("unit", new SqlParameterValue(Types.BIGINT, unit));
        var opening = jdbc.sql("""
                SELECT COALESCE(SUM(l.debit - l.credit), 0) FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                WHERE l.account_id = :acct AND j.status IN ('POSTED', 'REVERSED') AND j.posting_date < :from
                  AND (:openFrom IS NULL OR j.posting_date >= :openFrom)
                  AND (:fund IS NULL OR l.fund_code = :fund) AND (:unit IS NULL OR l.org_unit_id = :unit)
                """).params(params).query(BigDecimal.class).single();
        var raw = jdbc.sql("""
                SELECT TOP (%d) j.public_id, j.journal_no, j.posting_date, j.journal_type,
                       COALESCE(l.description, j.description), l.fund_code, l.org_unit_id, l.debit, l.credit
                FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                WHERE l.account_id = :acct AND j.status IN ('POSTED', 'REVERSED') AND j.posting_date BETWEEN :from AND :to
                  AND (:fund IS NULL OR l.fund_code = :fund) AND (:unit IS NULL OR l.org_unit_id = :unit)
                ORDER BY j.posting_date, j.journal_no, l.line_no
                """.formatted(GL_LIMIT + 1)).params(params).query((rs, n) -> new Object[] {UUID.fromString(rs.getString(1)),
                        rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4), rs.getString(5), rs.getString(6),
                        rs.getLong(7), rs.getBigDecimal(8), rs.getBigDecimal(9)}).list();
        var truncated = raw.size() > GL_LIMIT;
        var unitCodes = new HashMap<Long, String>();
        var lines = new ArrayList<LedgerLine>();
        var running = opening;
        var td = BigDecimal.ZERO;
        var tc = BigDecimal.ZERO;
        for (var r : raw.subList(0, Math.min(raw.size(), GL_LIMIT))) {
            var d = (BigDecimal) r[7];
            var c = (BigDecimal) r[8];
            running = running.add(d).subtract(c);
            td = td.add(d);
            tc = tc.add(c);
            var unitCode = unitCodes.computeIfAbsent((Long) r[6], id -> org.unit(id).map(OrgDirectory.UnitRef::code).orElse(null));
            lines.add(new LedgerLine((UUID) r[0], (String) r[1], (LocalDate) r[2], (String) r[3], (String) r[4], (String) r[5],
                    unitCode, d, c, running));
        }
        return new GeneralLedger(code, (String) account[2], type, from, to, fund, orgUnitId, opening, lines, td, tc, running,
                truncated);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AccountBalance> balances(int yearNo, int throughPeriodNo, String fundCode) {
        var fund = blank(fundCode) ? null : fundCode.trim().toUpperCase();
        return jdbc.sql("""
                SELECT a.id, a.code, a.account_type,
                       SUM(CASE WHEN y.year_no = :year AND p.period_no <= :pno THEN b.debit_total - b.credit_total ELSE 0 END),
                       SUM(b.debit_total - b.credit_total)
                FROM acct.gl_balance b
                JOIN acct.accounting_period p ON p.id = b.period_id
                JOIN acct.fiscal_year y ON y.id = p.fiscal_year_id
                JOIN acct.account a ON a.id = b.account_id
                WHERE (y.year_no < :year OR (y.year_no = :year AND p.period_no <= :pno))
                  AND (:fund IS NULL OR b.fund_code = :fund)
                GROUP BY a.id, a.code, a.account_type
                ORDER BY a.code
                """).param("year", yearNo).param("pno", throughPeriodNo).param("fund", new SqlParameterValue(Types.NVARCHAR, fund))
                .query((rs, n) -> new AccountBalance(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4),
                        rs.getBigDecimal(5))).list();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Activity> activity(int yearNo, int fromPeriod, int toPeriod, String fundCode, String accountType) {
        var fund = blank(fundCode) ? null : fundCode.trim().toUpperCase();
        return jdbc.sql("""
                SELECT a.id, a.code, b.fund_code, b.org_unit_id, p.period_no, SUM(b.debit_total), SUM(b.credit_total)
                FROM acct.gl_balance b
                JOIN acct.accounting_period p ON p.id = b.period_id
                JOIN acct.fiscal_year y ON y.id = p.fiscal_year_id
                JOIN acct.account a ON a.id = b.account_id
                WHERE y.year_no = :year AND p.period_no BETWEEN :from AND :to AND a.account_type = :type
                  AND (:fund IS NULL OR b.fund_code = :fund)
                GROUP BY a.id, a.code, b.fund_code, b.org_unit_id, p.period_no
                """).param("year", yearNo).param("from", fromPeriod).param("to", toPeriod).param("type", accountType)
                .param("fund", new SqlParameterValue(Types.NVARCHAR, fund))
                .query((rs, n) -> new Activity(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getInt(5), rs.getBigDecimal(6),
                        rs.getBigDecimal(7))).list();
    }

    @Override
    @Transactional(readOnly = true)
    public List<AccountBalance> cashFlows(int yearNo, int throughPeriodNo, String fundCode, java.util.Collection<Long> cashAccountIds) {
        if (cashAccountIds == null || cashAccountIds.isEmpty()) {
            return List.of();
        }
        var fund = blank(fundCode) ? null : fundCode.trim().toUpperCase();
        // Each journal that moves cash: its other lines, with the sign of the cash they brought in (credit = inflow).
        return jdbc.sql("""
                WITH cj AS (
                    SELECT DISTINCT l.journal_id FROM acct.journal_line l
                    JOIN acct.journal j ON j.id = l.journal_id
                    JOIN acct.accounting_period p ON p.id = j.period_id JOIN acct.fiscal_year y ON y.id = p.fiscal_year_id
                    WHERE y.year_no = :year AND p.period_no <= :pno AND j.status IN ('POSTED', 'REVERSED') AND l.account_id IN (:cash)
                      AND (:fund IS NULL OR l.fund_code = :fund))
                SELECT a.id, a.code, a.account_type, SUM(l.credit - l.debit)
                FROM acct.journal_line l JOIN cj ON cj.journal_id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE l.account_id NOT IN (:cash) AND (:fund IS NULL OR l.fund_code = :fund)
                GROUP BY a.id, a.code, a.account_type
                HAVING SUM(l.credit - l.debit) <> 0
                ORDER BY a.code
                """).param("year", yearNo).param("pno", throughPeriodNo).param("cash", List.copyOf(cashAccountIds))
                .param("fund", new SqlParameterValue(Types.NVARCHAR, fund))
                .query((rs, n) -> new AccountBalance(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getBigDecimal(4))).list();
    }

    @Override
    @Transactional(readOnly = true)
    public BigDecimal bookBalance(String accountCode, String fundCode) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(b.debit_total - b.credit_total), 0) FROM acct.gl_balance b
                JOIN acct.account a ON a.id = b.account_id WHERE a.code = :code AND b.fund_code = :fund
                """).param("code", ChartService.normalizeCode(accountCode)).param("fund", fundCode).query(BigDecimal.class).single();
    }

    @Override
    @Transactional(readOnly = true)
    public BigDecimal bookBalanceAsOf(String accountCode, String fundCode, LocalDate asOf) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(l.debit - l.credit), 0) FROM acct.journal_line l
                JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE a.code = :code AND l.fund_code = :fund AND j.status IN ('POSTED', 'REVERSED') AND j.posting_date <= :d
                """).param("code", ChartService.normalizeCode(accountCode)).param("fund", fundCode).param("d", asOf)
                .query(BigDecimal.class).single();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Restatement> restatements(Integer postedInYear, Integer restatesYear, String fundCode) {
        var fund = blank(fundCode) ? null : fundCode.trim().toUpperCase();
        return jdbc.sql("""
                SELECT a.id, a.code, SUM(l.debit - l.credit) FROM acct.journal_tag t JOIN acct.journal j ON j.id = t.journal_id
                JOIN acct.journal_line l ON l.journal_id = j.id JOIN acct.account a ON a.id = l.account_id
                WHERE t.kind = 'PRIOR_PERIOD_ERROR' AND j.status = 'POSTED'
                  AND (:posted IS NULL OR YEAR(j.posting_date) = :posted) AND (:restated IS NULL OR t.restates_year = :restated)
                  AND (:fund IS NULL OR l.fund_code = :fund)
                GROUP BY a.id, a.code""").param("posted", new SqlParameterValue(Types.INTEGER, postedInYear))
                .param("restated", new SqlParameterValue(Types.INTEGER, restatesYear)).param("fund", new SqlParameterValue(Types.NVARCHAR, fund))
                .query((rs, n) -> new Restatement(rs.getLong(1), rs.getString(2), rs.getBigDecimal(3))).list();
    }
}
