package ph.gov.pcso.fas.budget.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * Budget utilization and monitoring (TOR 21.2, 21.5, 21.6), from the budget ledger at any time:
 * <ul>
 * <li><b>Utilization</b> of a month range: the allotment of the months (the approved monthly phasing, or the annual
 * budget spread evenly, plus amendments in the month they took effect), obligations (committed, incurred or paid),
 * utilization (incurred or paid), disbursements, the year to date and the balance. The same report, grouped by fund,
 * office, account or expense class, gives the Monthly and Cumulative Budget Utilization, the Registry by PS / MOOE / CO,
 * the Monitoring per item, the comparative report and ad hoc reports.</li>
 * <li><b>Revenue</b>: the revenue budget of the months against the income posted.</li>
 * <li><b>Five years</b> of each account: three years before, the year and the next.</li>
 * </ul>
 * Expense classes come from the approved {@code bud.expense-classes} (account code prefixes); without it, every
 * account is UNCLASSIFIED.
 */
@Service
class BudgetReports {

    static final String CLASSES_KEY = "bud.expense-classes";

    enum Group { FUND, OFFICE, ACCOUNT, CLASS }

    private final JdbcClient jdbc;
    private final ChartApi chart;
    private final OrgDirectory org;
    private final LedgerApi ledger;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final AccessGuard access;
    private final BusinessClock clock;

    BudgetReports(JdbcClient jdbc, ChartApi chart, OrgDirectory org, LedgerApi ledger, ConfigLookup config, ObjectMapper json, AccessGuard access,
            BusinessClock clock) {
        this.jdbc = jdbc;
        this.chart = chart;
        this.org = org;
        this.ledger = ledger;
        this.config = config;
        this.json = json;
        this.access = access;
        this.clock = clock;
    }

    record Row(String fundCode, String orgUnitCode, String accountCode, String accountName, String expenseClass, BigDecimal annualBudget,
            BigDecimal periodBudget, BigDecimal periodObligations, BigDecimal periodUtilized, BigDecimal periodDisbursed, BigDecimal ytdUtilized,
            BigDecimal balance, BigDecimal utilizationRate) {
    }

    record Utilization(int yearNo, int fromMonth, int toMonth, String fundCode, List<String> groupBy, boolean classesConfigured, List<Row> rows, Row total) {
    }

    record RevenueRow(String fundCode, String orgUnitCode, String accountCode, String accountName, BigDecimal annualBudget, BigDecimal periodBudget,
            BigDecimal periodActual, BigDecimal ytdActual, BigDecimal variance) {
    }

    record Revenue(int yearNo, int fromMonth, int toMonth, String fundCode, List<RevenueRow> rows, RevenueRow total) {
    }

    record YearFigures(int yearNo, BigDecimal budget, BigDecimal utilized) {
    }

    record MultiYearRow(String fundCode, String accountCode, String accountName, List<YearFigures> years) {
    }

    record MultiYear(int yearNo, List<Integer> years, List<MultiYearRow> rows) {
    }

    // --- utilization ---

    @Transactional(readOnly = true)
    public Utilization utilization(int yearNo, int fromMonth, int toMonth, String fundCode, List<String> groupBy, List<String> classes) {
        var visible = access.requireAny(BudgetService.READ);
        var bf = ph.gov.pcso.fas.shared.security.OfficeFilter.of(visible, "bl.org_unit_id", "bl.fund_code", "bus");
        checkMonths(fromMonth, toMonth);
        var groups = groups(groupBy, EnumSet.of(Group.FUND, Group.ACCOUNT));
        var fund = upper(fundCode);
        var wanted = classes == null ? Set.<String>of() : classes.stream().map(c -> c.trim().toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
        var classify = classifier();
        // per budget line: [annual, period budget, period obligations, period utilized, period disbursed, ytd utilized]
        var lines = jdbc.sql("""
                SELECT bl.id, bl.fund_code, bl.org_unit_id, a.code, bl.original_amount, bl.amendments,
                    (SELECT COUNT(*) FROM bud.budget_month m WHERE m.budget_line_id = bl.id)
                FROM bud.budget_line bl JOIN acct.account a ON a.id = bl.account_id
                WHERE bl.year_no = :y AND (:fund IS NULL OR bl.fund_code = :fund)""" + " AND " + bf.sql()).params(bf.params())
                .param("y", yearNo).param("fund", fund)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4), rs.getBigDecimal(5), rs.getBigDecimal(6),
                        rs.getInt(7)}).list();
        var months = new HashMap<Long, BigDecimal[]>();
        jdbc.sql("""
                SELECT m.budget_line_id, m.month_no, m.amount FROM bud.budget_month m JOIN bud.budget_line bl ON bl.id = m.budget_line_id
                WHERE bl.year_no = :y""").param("y", yearNo).query((rs, n) -> {
                    months.computeIfAbsent(rs.getLong(1), k -> zeros(12))[rs.getInt(2) - 1] = rs.getBigDecimal(3);
                    return 1;
                }).list();
        var amendments = new HashMap<Long, BigDecimal[]>();
        var moves = new HashMap<Long, BigDecimal[][]>(); // [obligations, utilized, disbursed][month]
        jdbc.sql("""
                SELECT e.budget_line_id, e.entry_type, e.from_stage, e.to_stage,
                    CASE WHEN YEAR(e.entry_date) < bl.year_no THEN 1 WHEN YEAR(e.entry_date) > bl.year_no THEN 12 ELSE MONTH(e.entry_date) END,
                    SUM(e.amount)
                FROM bud.budget_ledger_entry e JOIN bud.budget_line bl ON bl.id = e.budget_line_id
                WHERE bl.year_no = :y AND e.entry_type IN ('AMENDMENT', 'MOVEMENT')
                GROUP BY e.budget_line_id, e.entry_type, e.from_stage, e.to_stage,
                    CASE WHEN YEAR(e.entry_date) < bl.year_no THEN 1 WHEN YEAR(e.entry_date) > bl.year_no THEN 12 ELSE MONTH(e.entry_date) END
                """).param("y", yearNo).query((rs, n) -> {
                    var line = rs.getLong(1);
                    var month = rs.getInt(5) - 1;
                    var amount = rs.getBigDecimal(6);
                    if ("AMENDMENT".equals(rs.getString(2))) {
                        var a = amendments.computeIfAbsent(line, k -> zeros(12));
                        a[month] = a[month].add(amount);
                        return 1;
                    }
                    var from = rs.getString(3);
                    var to = rs.getString(4);
                    var m = moves.computeIfAbsent(line, k -> new BigDecimal[][] {zeros(12), zeros(12), zeros(12)});
                    m[0][month] = m[0][month].add(amount.multiply(BigDecimal.valueOf(in(to, OBLIGATED) - in(from, OBLIGATED))));
                    m[1][month] = m[1][month].add(amount.multiply(BigDecimal.valueOf(in(to, UTILIZED) - in(from, UTILIZED))));
                    m[2][month] = m[2][month].add(amount.multiply(BigDecimal.valueOf(in(to, PAID) - in(from, PAID))));
                    return 1;
                }).list();
        var acc = new LinkedHashMap<List<String>, BigDecimal[]>();
        var names = new HashMap<String, String>();
        var unitCodes = new HashMap<Long, String>();
        for (var l : lines) {
            var id = (long) l[0];
            var account = (String) l[3];
            var cls = classify.apply(account);
            if (!wanted.isEmpty() && !wanted.contains(cls)) {
                continue;
            }
            var original = (BigDecimal) l[4];
            var amended = (BigDecimal) l[5];
            var allot = (int) l[6] == 12 ? months.get(id) : even(original);
            var am = amendments.getOrDefault(id, zeros(12));
            var mv = moves.getOrDefault(id, new BigDecimal[][] {zeros(12), zeros(12), zeros(12)});
            var f = new BigDecimal[6];
            f[0] = original.add(amended);
            f[1] = range(allot, fromMonth, toMonth).add(range(am, fromMonth, toMonth));
            f[2] = range(mv[0], fromMonth, toMonth);
            f[3] = range(mv[1], fromMonth, toMonth);
            f[4] = range(mv[2], fromMonth, toMonth);
            f[5] = range(mv[1], 1, toMonth);
            var unit = unitCodes.computeIfAbsent((long) l[2], u -> org.unit(u).map(OrgDirectory.UnitRef::code).orElse("?"));
            var key = List.of(groups.contains(Group.FUND) ? (String) l[1] : "", groups.contains(Group.OFFICE) ? unit : "",
                    groups.contains(Group.ACCOUNT) ? account : "", groups.contains(Group.CLASS) ? cls : "");
            var sum = acc.computeIfAbsent(key, k -> zeros(6));
            for (int i = 0; i < 6; i++) {
                sum[i] = sum[i].add(f[i]);
            }
        }
        var asOf = LocalDate.of(yearNo, 12, 31);
        var rows = acc.entrySet().stream().map(e -> {
            var k = e.getKey();
            var accountName = k.get(2).isEmpty() ? null : names.computeIfAbsent(k.get(2), c -> chart.account(c, asOf).map(ChartApi.AccountRef::name).orElse(c));
            return row(nullIfEmpty(k.get(0)), nullIfEmpty(k.get(1)), nullIfEmpty(k.get(2)), accountName, nullIfEmpty(k.get(3)), e.getValue());
        }).sorted(Comparator.comparing((Row r) -> String.valueOf(r.fundCode())).thenComparing(r -> String.valueOf(r.expenseClass()))
                .thenComparing(r -> String.valueOf(r.orgUnitCode())).thenComparing(r -> String.valueOf(r.accountCode()))).toList();
        var total = zeros(6);
        acc.values().forEach(v -> {
            for (int i = 0; i < 6; i++) {
                total[i] = total[i].add(v[i]);
            }
        });
        return new Utilization(yearNo, fromMonth, toMonth, fund, groups.stream().map(Enum::name).toList(), classesConfigured(),
                rows, row(null, null, null, "Total", null, total));
    }

    private static Row row(String fund, String unit, String account, String name, String cls, BigDecimal[] f) {
        var rate = f[0].signum() == 0 ? null : f[5].multiply(BigDecimal.valueOf(100)).divide(f[0], 2, RoundingMode.HALF_UP);
        return new Row(fund, unit, account, name, cls, s(f[0]), s(f[1]), s(f[2]), s(f[3]), s(f[4]), s(f[5]), s(f[0].subtract(f[5])), rate);
    }

    private static final Set<String> OBLIGATED = Set.of("COMMITMENT", "ACTUAL", "DISBURSED");
    private static final Set<String> UTILIZED = Set.of("ACTUAL", "DISBURSED");
    private static final Set<String> PAID = Set.of("DISBURSED");

    private static int in(String stage, Set<String> set) {
        return stage != null && set.contains(stage) ? 1 : 0;
    }

    // --- revenue ---

    @Transactional(readOnly = true)
    public Revenue revenue(int yearNo, int fromMonth, int toMonth, String fundCode, List<String> groupBy) {
        var visible = access.requireAny(BudgetService.READ);
        var rf = ph.gov.pcso.fas.shared.security.OfficeFilter.of(visible, "rb.org_unit_id", "rb.fund_code", "brv");
        checkMonths(fromMonth, toMonth);
        var groups = groups(groupBy, EnumSet.of(Group.FUND, Group.ACCOUNT));
        groups.remove(Group.CLASS);
        var fund = upper(fundCode);
        // [annual, period budget, period actual, ytd actual]
        var acc = new LinkedHashMap<List<String>, BigDecimal[]>();
        var unitCodes = new HashMap<Long, String>();
        java.util.function.Function<Object[], List<String>> key = k -> List.of(groups.contains(Group.FUND) ? (String) k[0] : "",
                groups.contains(Group.OFFICE) ? unitCodes.computeIfAbsent((Long) k[1], u -> org.unit(u).map(OrgDirectory.UnitRef::code).orElse("?")) : "",
                groups.contains(Group.ACCOUNT) ? (String) k[2] : "");
        jdbc.sql("""
                SELECT rb.fund_code, rb.org_unit_id, a.code, rb.amount, m.month_no, m.amount
                FROM bud.revenue_budget rb JOIN acct.account a ON a.id = rb.account_id JOIN bud.revenue_month m ON m.revenue_budget_id = rb.id
                WHERE rb.year_no = :y AND (:fund IS NULL OR rb.fund_code = :fund)""" + " AND " + rf.sql()).params(rf.params())
                .param("y", yearNo).param("fund", fund).query((rs, n) -> {
                    var v = acc.computeIfAbsent(key.apply(new Object[] {rs.getString(1), rs.getLong(2), rs.getString(3)}), k -> zeros(4));
                    if (rs.getInt(5) == 1) {
                        v[0] = v[0].add(rs.getBigDecimal(4));
                    }
                    var month = rs.getInt(5);
                    if (month >= fromMonth && month <= toMonth) {
                        v[1] = v[1].add(rs.getBigDecimal(6));
                    }
                    return 1;
                }).list();
        for (var a : ledger.activity(yearNo, 1, toMonth, fund, "INCOME")) {
            if (!visible.allows(a.orgUnitId(), a.fundCode())) {
                continue; // another office's income (Inc 163)
            }
            var v = acc.computeIfAbsent(key.apply(new Object[] {a.fundCode(), a.orgUnitId(), a.accountCode()}), k -> zeros(4));
            var earned = a.credit().subtract(a.debit());
            v[3] = v[3].add(earned);
            if (a.periodNo() >= fromMonth) {
                v[2] = v[2].add(earned);
            }
        }
        var asOf = LocalDate.of(yearNo, 12, 31);
        var names = new HashMap<String, String>();
        var rows = acc.entrySet().stream().map(e -> {
            var k = e.getKey();
            var v = e.getValue();
            var name = k.get(2).isEmpty() ? null : names.computeIfAbsent(k.get(2), c -> chart.account(c, asOf).map(ChartApi.AccountRef::name).orElse(c));
            return new RevenueRow(nullIfEmpty(k.get(0)), nullIfEmpty(k.get(1)), nullIfEmpty(k.get(2)), name, s(v[0]), s(v[1]), s(v[2]), s(v[3]),
                    s(v[2].subtract(v[1])));
        }).sorted(Comparator.comparing((RevenueRow r) -> String.valueOf(r.fundCode())).thenComparing(r -> String.valueOf(r.orgUnitCode()))
                .thenComparing(r -> String.valueOf(r.accountCode()))).toList();
        var t = zeros(4);
        acc.values().forEach(v -> {
            for (int i = 0; i < 4; i++) {
                t[i] = t[i].add(v[i]);
            }
        });
        return new Revenue(yearNo, fromMonth, toMonth, fund, rows, new RevenueRow(null, null, null, "Total", s(t[0]), s(t[1]), s(t[2]), s(t[3]),
                s(t[2].subtract(t[1]))));
    }

    // --- five years ---

    /** TOR 21.2: per fund and account, the budget and utilization of the three years before {@code yearNo}, the year and the next. */
    @Transactional(readOnly = true)
    public MultiYear multiYear(int yearNo, String fundCode, String accountCode) {
        var visible = access.requireAny(BudgetService.READ);
        var mf = ph.gov.pcso.fas.shared.security.OfficeFilter.of(visible, "bl.org_unit_id", "bl.fund_code", "bmy");
        if (yearNo < 2003 || yearNo > 2199) {
            throw new Errors.RuleViolation("INVALID_YEAR", "Give a fiscal year");
        }
        var years = List.of(yearNo - 3, yearNo - 2, yearNo - 1, yearNo, yearNo + 1);
        var account = accountCode == null || accountCode.isBlank() ? null : accountCode.trim();
        var acc = new LinkedHashMap<List<String>, Map<Integer, BigDecimal[]>>();
        jdbc.sql("""
                SELECT bl.fund_code, a.code, bl.year_no, SUM(bl.original_amount + bl.amendments), SUM(bl.actual + bl.disbursed)
                FROM bud.budget_line bl JOIN acct.account a ON a.id = bl.account_id
                WHERE bl.year_no BETWEEN :from AND :to AND (:fund IS NULL OR bl.fund_code = :fund) AND (:acct IS NULL OR a.code LIKE :acct + '%%')
                  AND %s
                GROUP BY bl.fund_code, a.code, bl.year_no""".formatted(mf.sql())).params(mf.params()).param("from", yearNo - 3).param("to", yearNo + 1).param("fund", upper(fundCode))
                .param("acct", account).query((rs, n) -> {
                    acc.computeIfAbsent(List.of(rs.getString(1), rs.getString(2)), k -> new HashMap<>()).put(rs.getInt(3),
                            new BigDecimal[] {rs.getBigDecimal(4), rs.getBigDecimal(5)});
                    return 1;
                }).list();
        var asOf = LocalDate.of(yearNo, 12, 31);
        var rows = acc.entrySet().stream().map(e -> new MultiYearRow(e.getKey().get(0), e.getKey().get(1),
                chart.account(e.getKey().get(1), asOf).map(ChartApi.AccountRef::name).orElse(e.getKey().get(1)), years.stream().map(y -> {
                    var v = e.getValue().get(y);
                    return new YearFigures(y, v == null ? null : s(v[0]), v == null ? null : s(v[1]));
                }).toList())).sorted(Comparator.comparing(MultiYearRow::fundCode).thenComparing(MultiYearRow::accountCode)).toList();
        return new MultiYear(yearNo, years, rows);
    }

    // --- helpers ---

    private static void checkMonths(int from, int to) {
        if (from < 1 || to > 12 || from > to) {
            throw new Errors.RuleViolation("INVALID_MONTHS", "Months are from 1 to 12, the first not after the last");
        }
    }

    private static EnumSet<Group> groups(List<String> groupBy, EnumSet<Group> fallback) {
        if (groupBy == null || groupBy.isEmpty()) {
            return EnumSet.copyOf(fallback);
        }
        var out = EnumSet.noneOf(Group.class);
        for (var g : groupBy) {
            try {
                out.add(Group.valueOf(g.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new Errors.RuleViolation("INVALID_GROUP", "Group by FUND, OFFICE, ACCOUNT or CLASS");
            }
        }
        return out;
    }

    private boolean classesConfigured() {
        return config.effective(CLASSES_KEY, clock.today()).isPresent();
    }

    /** Longest matching prefix of the approved classes; UNCLASSIFIED without a match or a setting. */
    java.util.function.Function<String, String> classifier() {
        var setting = config.effective(CLASSES_KEY, clock.today());
        if (setting.isEmpty()) {
            return a -> "UNCLASSIFIED";
        }
        var classes = parseClasses(setting.get().value(), json);
        return account -> {
            String best = null;
            int len = -1;
            for (var e : classes.entrySet()) {
                for (var prefix : e.getValue()) {
                    if (account.startsWith(prefix) && prefix.length() > len) {
                        best = e.getKey();
                        len = prefix.length();
                    }
                }
            }
            return best == null ? "UNCLASSIFIED" : best;
        };
    }

    static Map<String, List<String>> parseClasses(String value, ObjectMapper json) {
        Map<String, List<String>> m;
        try {
            m = json.readValue(value, new TypeReference<LinkedHashMap<String, List<String>>>() {
            });
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON object of class name to account code prefixes, e.g. {\"PS\": [\"501\"], \"MOOE\": [\"502\"], \"CO\": [\"1\"]}");
        }
        if (m.isEmpty()) {
            throw new IllegalArgumentException("Name at least one expense class");
        }
        var seen = new HashMap<String, String>();
        for (var e : m.entrySet()) {
            if (!e.getKey().matches("[A-Z][A-Z0-9_]{0,19}") || e.getValue() == null || e.getValue().isEmpty()) {
                throw new IllegalArgumentException("Class " + e.getKey() + ": an upper-case name with at least one account code prefix");
            }
            for (var p : e.getValue()) {
                if (p == null || p.isBlank()) {
                    throw new IllegalArgumentException("Class " + e.getKey() + " has a blank prefix");
                }
                var other = seen.put(p, e.getKey());
                if (other != null && !other.equals(e.getKey())) {
                    throw new IllegalArgumentException("Prefix " + p + " is in both " + other + " and " + e.getKey());
                }
            }
        }
        return m;
    }

    private static BigDecimal[] even(BigDecimal annual) {
        var out = zeros(12);
        var each = annual.divide(BigDecimal.valueOf(12), 2, RoundingMode.DOWN);
        for (int i = 0; i < 11; i++) {
            out[i] = each;
        }
        out[11] = annual.subtract(each.multiply(BigDecimal.valueOf(11)));
        return out;
    }

    private static BigDecimal range(BigDecimal[] months, int from, int to) {
        var sum = BigDecimal.ZERO;
        for (int m = from; m <= to; m++) {
            sum = sum.add(months[m - 1]);
        }
        return sum;
    }

    private static BigDecimal[] zeros(int n) {
        var a = new BigDecimal[n];
        java.util.Arrays.fill(a, BigDecimal.ZERO);
        return a;
    }

    private static BigDecimal s(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static String upper(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase(Locale.ROOT);
    }

    private static String nullIfEmpty(String s) {
        return s.isEmpty() ? null : s;
    }
}

/** Checks the expense classes when proposed and at approval. */
@Component
class ExpenseClassesValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    ExpenseClassesValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return BudgetReports.CLASSES_KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            BudgetReports.parseClasses(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}
