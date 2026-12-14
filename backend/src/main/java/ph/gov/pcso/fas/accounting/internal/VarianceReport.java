package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/**
 * The GL variance report (MP-5.6-20; TOR 7.3): each account's figure for a period beside a comparison period (the one
 * before, the same dates a year earlier, or any dates), with the change in pesos and per cent. Amounts are on each
 * account's normal side (assets and expenses debit-positive, the others credit-positive), so a rise is positive.
 * ACTIVITY compares movements in the periods; BALANCE compares balances at the period ends (income and expense from the
 * start of their fiscal year). Year-end closing journals are left out, so closed income and expense still compare.
 * Thresholds are the user's: a row is flagged when its change reaches both the amount and the per cent given (either may be
 * left out; with neither, nothing is flagged).
 */
@Service
class VarianceReport {

    private static final Set<String> TYPES = Set.of("ASSET", "LIABILITY", "EQUITY", "INCOME", "EXPENSE");

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final ph.gov.pcso.fas.organization.ReportingDimensions dimensions;

    private final JournalScope scope;

    VarianceReport(JdbcClient jdbc, AccessGuard access, ph.gov.pcso.fas.organization.ReportingDimensions dimensions, JournalScope scope) {
        this.scope = scope;
        this.jdbc = jdbc;
        this.access = access;
        this.dimensions = dimensions;
    }

    /** {@code dimension}: the offices under a unit of a reporting dimension (TOR 2.1.6), as the structure stood on {@code to} or stands now. */
    record Query(LocalDate from, LocalDate to, String basis, LocalDate compareFrom, LocalDate compareTo, String measure, String fundCode,
            String accountCode, String accountType, BigDecimal minAmount, BigDecimal minPercent, boolean onlyFlagged,
            ph.gov.pcso.fas.organization.ReportingDimensions.By dimension) {

        Query(LocalDate from, LocalDate to, String basis, LocalDate compareFrom, LocalDate compareTo, String measure, String fundCode,
                String accountCode, String accountType, BigDecimal minAmount, BigDecimal minPercent, boolean onlyFlagged) {
            this(from, to, basis, compareFrom, compareTo, measure, fundCode, accountCode, accountType, minAmount, minPercent, onlyFlagged, null);
        }
    }

    record Row(String accountCode, String accountName, String accountType, BigDecimal current, BigDecimal comparison, BigDecimal variance,
            BigDecimal percent, boolean flagged) {
    }

    record TypeTotal(String accountType, BigDecimal current, BigDecimal comparison, BigDecimal variance, BigDecimal percent) {
    }

    record Report(LocalDate from, LocalDate to, LocalDate compareFrom, LocalDate compareTo, String basis, String measure, String fundCode,
            String accountCode, List<Row> rows, List<TypeTotal> totals, int flaggedCount, String coverage) {
    }

    @Transactional(readOnly = true)
    public Report run(Query q) {
        var visible = access.requireAny(LedgerReports.READ);
        if (q.from() == null || q.to() == null || q.to().isBefore(q.from())) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Give a from and to date, from not after to");
        }
        if (q.from().plusYears(5).isBefore(q.to())) {
            throw new Errors.RuleViolation("RANGE_TOO_LONG", "Compare at most five years at a time");
        }
        var basis = q.basis() == null || q.basis().isBlank() ? "PRIOR_YEAR" : q.basis().trim().toUpperCase(Locale.ROOT);
        var measure = q.measure() == null || q.measure().isBlank() ? "ACTIVITY" : q.measure().trim().toUpperCase(Locale.ROOT);
        if (!measure.equals("ACTIVITY") && !measure.equals("BALANCE")) {
            throw new Errors.RuleViolation("INVALID_MEASURE", "Compare movements (ACTIVITY) or balances (BALANCE)");
        }
        var cmp = comparison(basis, q.from(), q.to(), q.compareFrom(), q.compareTo());
        var type = q.accountType() == null || q.accountType().isBlank() ? null : q.accountType().trim().toUpperCase(Locale.ROOT);
        if (type != null && !TYPES.contains(type)) {
            throw new Errors.RuleViolation("INVALID_ACCOUNT_TYPE", "Unknown account type " + q.accountType());
        }
        if (q.minAmount() != null && q.minAmount().signum() < 0 || q.minPercent() != null && q.minPercent().signum() < 0) {
            throw new Errors.RuleViolation("INVALID_THRESHOLD", "Thresholds are zero or more");
        }
        var fund = q.fundCode() == null || q.fundCode().isBlank() ? null : q.fundCode().trim().toUpperCase(Locale.ROOT);
        var root = q.accountCode() == null || q.accountCode().isBlank() ? null : q.accountCode().trim();
        var below = root == null ? null : below(root);

        var params = new HashMap<String, Object>();
        params.put("fund", new SqlParameterValue(Types.NVARCHAR, fund));
        params.put("type", new SqlParameterValue(Types.NVARCHAR, type));
        var by = dimensions.filter(q.dimension(), q.to());
        params.put("allUnits", by.sqlAll());
        params.put("units", by.sqlUnits());
        String current;
        String compared;
        String range;
        if (measure.equals("ACTIVITY")) {
            current = "j.posting_date BETWEEN :cf AND :ct";
            compared = "j.posting_date BETWEEN :pf AND :pt";
            range = "(j.posting_date BETWEEN :cf AND :ct OR j.posting_date BETWEEN :pf AND :pt)";
            params.put("cf", q.from());
            params.put("pf", cmp[0]);
        } else {
            current = "j.posting_date <= :ct AND (a.account_type IN ('ASSET', 'LIABILITY', 'EQUITY') OR j.posting_date >= :cys)";
            compared = "j.posting_date <= :pt AND (a.account_type IN ('ASSET', 'LIABILITY', 'EQUITY') OR j.posting_date >= :pys)";
            range = "j.posting_date <= :last";
            params.put("cys", yearStart(q.to()));
            params.put("pys", yearStart(cmp[1]));
            params.put("last", q.to().isAfter(cmp[1]) ? q.to() : cmp[1]);
        }
        params.put("ct", q.to());
        params.put("pt", cmp[1]);
        var raw = jdbc.sql(scope.apply("""
                SELECT a.code, an.name, a.account_type,
                       SUM(CASE WHEN %s THEN l.debit - l.credit ELSE 0 END),
                       SUM(CASE WHEN %s THEN l.debit - l.credit ELSE 0 END)
                FROM acct.journal_line l
                JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.account a ON a.id = l.account_id
                OUTER APPLY (SELECT TOP 1 av.name FROM acct.account_version av WHERE av.account_id = a.id ORDER BY av.valid_from DESC) an
                WHERE j.status IN ('POSTED', 'REVERSED') AND %s
                  AND (:fund IS NULL OR l.fund_code = :fund) AND (:type IS NULL OR a.account_type = :type)
                  AND (:allUnits = 1 OR l.org_unit_id IN (:units)) /*scope:lines:l*/
                  AND NOT EXISTS (SELECT 1 FROM acct.posting_link pl WHERE pl.journal_id = j.id AND pl.source_type = 'YEAR_END')
                GROUP BY a.code, an.name, a.account_type
                ORDER BY a.code
                """.formatted(current, compared, range), visible, params)).params(params)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getBigDecimal(5)}).list();

        var minAmount = q.minAmount() == null ? BigDecimal.ZERO : q.minAmount();
        var minPercent = q.minPercent();
        var thresholds = q.minAmount() != null || minPercent != null;
        var rows = new ArrayList<Row>();
        var sums = new HashMap<String, BigDecimal[]>();
        int flaggedCount = 0;
        for (var r : raw) {
            var code = (String) r[0];
            if (below != null && !below.contains(code)) {
                continue;
            }
            var accountType = (String) r[2];
            var sign = accountType.equals("ASSET") || accountType.equals("EXPENSE") ? 1 : -1;
            var cur = scale(((BigDecimal) r[3]).multiply(BigDecimal.valueOf(sign)));
            var was = scale(((BigDecimal) r[4]).multiply(BigDecimal.valueOf(sign)));
            if (cur.signum() == 0 && was.signum() == 0) {
                continue;
            }
            var variance = cur.subtract(was);
            var percent = percent(variance, was);
            var flagged = thresholds && variance.signum() != 0 && variance.abs().compareTo(minAmount) >= 0
                    && (minPercent == null || percent == null || percent.abs().compareTo(minPercent) >= 0);
            if (flagged) {
                flaggedCount++;
            }
            var s = sums.computeIfAbsent(accountType, k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
            s[0] = s[0].add(cur);
            s[1] = s[1].add(was);
            if (!q.onlyFlagged() || flagged) {
                rows.add(new Row(code, (String) r[1], accountType, cur, was, variance, percent, flagged));
            }
        }
        var totals = new ArrayList<TypeTotal>();
        for (var t : List.of("ASSET", "LIABILITY", "EQUITY", "INCOME", "EXPENSE")) {
            var s = sums.get(t);
            if (s != null) {
                var v = s[0].subtract(s[1]);
                totals.add(new TypeTotal(t, s[0], s[1], v, percent(v, s[1])));
            }
        }
        return new Report(q.from(), q.to(), cmp[0], cmp[1], basis, measure, fund, root, rows, totals, flaggedCount, by.label());
    }

    /**
     * The comparison period. PRIOR_PERIOD is the period just before: whole months shift by their number of months,
     * other ranges by their number of days. PRIOR_YEAR is the same dates a year earlier.
     */
    static LocalDate[] comparison(String basis, LocalDate from, LocalDate to, LocalDate compareFrom, LocalDate compareTo) {
        return switch (basis) {
            case "PRIOR_YEAR" -> new LocalDate[] {from.minusYears(1), to.minusYears(1)};
            case "PRIOR_PERIOD" -> {
                if (from.getDayOfMonth() == 1 && to.plusDays(1).getDayOfMonth() == 1) {
                    var months = ChronoUnit.MONTHS.between(from, to.plusDays(1));
                    yield new LocalDate[] {from.minusMonths(months), from.minusDays(1)};
                }
                var days = ChronoUnit.DAYS.between(from, to) + 1;
                yield new LocalDate[] {from.minusDays(days), from.minusDays(1)};
            }
            case "CUSTOM" -> {
                if (compareFrom == null || compareTo == null || compareTo.isBefore(compareFrom)) {
                    throw new Errors.RuleViolation("INVALID_COMPARISON", "Give the comparison period's from and to dates, from not after to");
                }
                if (compareFrom.plusYears(5).isBefore(compareTo)) {
                    throw new Errors.RuleViolation("RANGE_TOO_LONG", "Compare at most five years at a time");
                }
                yield new LocalDate[] {compareFrom, compareTo};
            }
            default -> throw new Errors.RuleViolation("INVALID_BASIS", "Compare with the prior period, the prior year or chosen dates");
        };
    }

    /** The change as a per cent of the comparison figure; none when that is zero. */
    static BigDecimal percent(BigDecimal variance, BigDecimal comparison) {
        if (comparison.signum() == 0) {
            return null;
        }
        return variance.multiply(BigDecimal.valueOf(100)).divide(comparison.abs(), 1, RoundingMode.HALF_UP);
    }

    private static BigDecimal scale(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private LocalDate yearStart(LocalDate day) {
        return jdbc.sql("SELECT start_date FROM acct.fiscal_year WHERE :d BETWEEN start_date AND end_date").param("d", day)
                .query(LocalDate.class).optional().orElse(day.withDayOfYear(1));
    }

    /** The account and every account below it in the chart as it stands. */
    private Set<String> below(String root) {
        var parents = new HashMap<String, String>();
        jdbc.sql("""
                SELECT a.code, pa.code FROM acct.account a
                OUTER APPLY (SELECT TOP 1 av.parent_account_id FROM acct.account_version av WHERE av.account_id = a.id ORDER BY av.valid_from DESC) v
                LEFT JOIN acct.account pa ON pa.id = v.parent_account_id
                """).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).list().forEach(r -> parents.put(r[0], r[1]));
        if (!parents.containsKey(root)) {
            throw new Errors.NotFound("Account " + root);
        }
        var out = new HashSet<String>();
        for (var code : parents.keySet()) {
            for (var c = code; c != null; c = parents.get(c)) {
                if (c.equals(root)) {
                    out.add(code);
                    break;
                }
            }
        }
        return out;
    }
}
