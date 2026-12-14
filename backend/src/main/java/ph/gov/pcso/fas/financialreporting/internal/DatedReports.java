package ph.gov.pcso.fas.financialreporting.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * Date-driven financial reports (TOR 6.1, 6.3, 6.5, 6.6, 6.7, 6.9, 6.10): the statements (the COA set, PCSO's approved
 * layouts and the fund utilization reports of 6.4(6)-(8)) and the trial balance for any date range rather than a
 * period, split into daily, monthly, quarterly, semi-annual or yearly columns side by side, compared with the same
 * range as of other dates (variance in amount and percent), filtered by fund, office (with the offices below it) and
 * any reporting dimension (region, sector, branch …), and, for the whole agency, with the head office–branch reciprocal
 * accounts offset (eliminated) and the elimination shown. The trial balance can also be rolled up to any level of the
 * chart's hierarchy, grouped by fund, office, area, region or branch, and taken before the closing entries
 * (pre-closing). Figures come from the posting dates of posted journals.
 */
@Service
class DatedReports {

    static final String RECIPROCAL_KEY = "acct.reciprocal-accounts";

    private final StatementService statements;
    private final CoaStatements coa;
    private final LedgerApi ledger;
    private final ChartApi chart;
    private final ReportingDimensions dimensions;
    private final OrgDirectory org;
    private final ConfigLookup config;
    private final AccessGuard access;
    private final JdbcClient jdbc;
    private final ObjectMapper json;

    DatedReports(StatementService statements, CoaStatements coa, LedgerApi ledger, ChartApi chart, ReportingDimensions dimensions, OrgDirectory org,
            ConfigLookup config, AccessGuard access, JdbcClient jdbc, ObjectMapper json) {
        this.statements = statements;
        this.coa = coa;
        this.ledger = ledger;
        this.chart = chart;
        this.dimensions = dimensions;
        this.org = org;
        this.config = config;
        this.access = access;
        this.jdbc = jdbc;
        this.json = json;
    }

    /**
     * What to report on. {@code compare}: up to four dates to compare with; {@code orgUnitId} with {@code subUnits} an
     * office and those below it; {@code eliminate}: offset the reciprocal accounts when the whole agency is reported.
     */
    record Query(LocalDate from, LocalDate to, String frequency, boolean total, List<LocalDate> compare, String fund, UUID orgUnitId,
            boolean subUnits, ReportingDimensions.By dimension, boolean eliminate) {
    }

    record DatedDefinition(String code, String name, String basis, String group) {
    }

    /** {@code components}: the line split by the statement's component columns over the whole range (null: none). */
    record DatedLine(int lineNo, String label, String kind, List<BigDecimal> amounts, List<BigDecimal> components) {
    }

    /** {@code column} less {@code against} (indexes into the columns), per line or row. */
    record DatedVariance(String label, int column, int against, List<BigDecimal> amounts, List<BigDecimal> percents) {
    }

    record DatedElimination(String accountCode, String accountName, List<BigDecimal> amounts) {
    }

    /** A fund's share of the net receipts against the legal share (TOR 6.4(6)-(8)). */
    record FundLegalShare(String fundCode, BigDecimal legalShare, boolean ceiling, BigDecimal allocation, BigDecimal totalAllocation, BigDecimal actualShare,
            BigDecimal legalAmount, BigDecimal difference, BigDecimal utilization, Boolean withinCeiling, String basis, List<String> allocationAccounts) {
    }

    record DatedStatement(String code, String name, String basis, String source, LocalDate layoutEffectiveFrom, LocalDate from, LocalDate to, String frequency,
            String fundCode, String fundName, String coverage, List<ReportColumns.ReportColumn> columns, List<DatedLine> lines, List<DatedVariance> variances,
            List<String> unmappedAccounts, List<DatedElimination> eliminations, List<BigDecimal> reciprocalDifference, FundLegalShare legal,
            List<String> components) {
    }

    // --- the statements ---

    /** The statements that can be run by date: the COA set, the fund utilization reports and PCSO's approved layouts. */
    @Transactional(readOnly = true)
    public List<DatedDefinition> definitions() {
        statements.requireRead();
        var out = new ArrayList<DatedDefinition>();
        coa.list().forEach(d -> out.add(new DatedDefinition(d.code(), d.name(), d.basis(), "COA financial statements")));
        for (var f : List.of("PRIZE", "CHARITY", "OPERATING")) {
            out.add(new DatedDefinition(FundUtilization.code(f), FundUtilization.name(f), "ACTIVITY", "Fund utilization"));
        }
        statements.list().stream().filter(s -> !s.code().startsWith(FundUtilization.PREFIX))
                .filter(s -> s.versions().stream().anyMatch(v -> "APPROVED".equals(v.status())))
                .forEach(s -> out.add(new DatedDefinition(s.code(), s.name(), s.basis(), "PCSO layouts")));
        return out;
    }

    @Transactional(readOnly = true)
    public DatedStatement statement(String code, Query q) {
        statements.requireRead();
        var c = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        if (c.startsWith(FundUtilization.PREFIX)) {
            return fundUtilization(c.substring(FundUtilization.PREFIX.length()), q);
        }
        var def = coa.definition(c).or(() -> statements.approvedLayout(c, q.to()))
                .orElseThrow(() -> new Errors.NotFound("No approved layout of statement " + c + " is in force on " + q.to()));
        return run(def, q, q.fund(), null);
    }

    /** The utilization of one fund (PRIZE, CHARITY or OPERATING): PCSO's approved format if one is in force, else the default. */
    @Transactional(readOnly = true)
    public DatedStatement fundUtilization(String fundCode, Query q) {
        statements.requireRead();
        var fund = fundCode == null ? "" : fundCode.trim().toUpperCase(Locale.ROOT);
        if (!List.of("PRIZE", "CHARITY", "OPERATING").contains(fund)) {
            throw new Errors.NotFound("Fund utilization report for " + fundCode);
        }
        ReportColumns.checkRange(q.from(), q.to());
        var settings = settings(q.to());
        var rule = settings.funds().stream().filter(f -> f.fund().equals(fund)).findFirst()
                .orElse(FundUtilization.DEFAULT.funds().stream().filter(f -> f.fund().equals(fund)).findFirst().orElseThrow());
        var code = FundUtilization.code(fund);
        var def = statements.approvedLayout(code, q.to()).orElseGet(() -> new StatementService.LayoutDef(code, FundUtilization.name(fund),
                ph.gov.pcso.fas.financialreporting.internal.Statement.Basis.ACTIVITY, FundUtilization.defaultLines(fund, rule.legalShare()),
                null, "DEFAULT_FORMAT"));
        var units = statements.narrow(units(q), fund).orgUnitIds();
        // the fund's share of the net receipts against the legal share, for the whole range
        var all = ledger.balancesBetween(q.from(), q.to(), null, units, false);
        var allocation = new TreeMap<String, BigDecimal>();
        var utilization = BigDecimal.ZERO;
        var chartOn = chart.chartOn(q.to());
        var ancestry = ancestry(chartOn);
        var allocationCodes = Set.copyOf(settings.allocationAccounts());
        for (var b : all) {
            var codes = ancestry.getOrDefault(b.accountId(), List.of(b.code()));
            if (codes.stream().anyMatch(allocationCodes::contains)) {
                allocation.merge(b.fundCode(), b.credit().subtract(b.debit()), BigDecimal::add);
            }
            if (fund.equals(b.fundCode()) && "EXPENSE".equals(b.type())) {
                utilization = utilization.add(b.debit()).subtract(b.credit());
            }
        }
        var mine = allocation.getOrDefault(fund, BigDecimal.ZERO);
        var totalAllocation = allocation.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        var actual = totalAllocation.signum() == 0 ? null : mine.divide(totalAllocation, 4, RoundingMode.HALF_UP);
        var legalAmount = totalAllocation.multiply(rule.legalShare()).setScale(2, RoundingMode.HALF_UP);
        var ceiling = Boolean.TRUE.equals(rule.ceiling());
        var legal = new FundLegalShare(fund, rule.legalShare(), ceiling, mine.setScale(2, RoundingMode.HALF_UP), totalAllocation.setScale(2, RoundingMode.HALF_UP),
                actual, legalAmount, mine.subtract(legalAmount).setScale(2, RoundingMode.HALF_UP), utilization.setScale(2, RoundingMode.HALF_UP),
                ceiling ? utilization.compareTo(legalAmount) <= 0 : null, settings.basis(), settings.allocationAccounts());
        return run(def, q, fund, legal);
    }

    FundUtilization.Settings settings(LocalDate date) {
        return config.effective(FundUtilization.KEY, date).map(v -> FundUtilization.parse(v.value(), json)).orElse(FundUtilization.DEFAULT);
    }

    private DatedStatement run(StatementService.LayoutDef def, Query q, String fundCode, FundLegalShare legal) {
        var frequency = ReportColumns.frequency(q.frequency());
        var basis = switch (def.basis()) {
            case BALANCE -> StatementLayout.Basis.CLOSING;
            case ACTIVITY -> StatementLayout.Basis.ACTIVITY;
            case CASH_FLOW -> StatementLayout.Basis.CASH_FLOW;
        };
        // a balance as at a date has no total over the columns: the last column is the balance at the end
        var columns = ReportColumns.columns(q.from(), q.to(), frequency, q.total() && basis != StatementLayout.Basis.CLOSING, q.compare());
        var narrowed = statements.narrow(units(q), blank(fundCode) ? null : fundCode.trim().toUpperCase(Locale.ROOT));
        var fund = narrowed.fundCode();
        var units = narrowed.orgUnitIds();
        var by = dimensions.filter(q.dimension() == null ? ReportingDimensions.By.ALL : q.dimension(), q.to());
        var reciprocal = q.eliminate() && units == null ? reciprocalAccounts(q.to()) : List.<String>of();
        var chartOn = chart.chartOn(q.to());
        var ancestry = ancestry(chartOn);
        var types = new HashMap<String, String>();
        chartOn.forEach(a -> types.put(a.code(), a.type()));
        var needsCash = basis == StatementLayout.Basis.CASH_FLOW || def.lines().stream().anyMatch(l -> l.basis() == StatementLayout.Basis.CASH_FLOW);
        var cash = needsCash ? cashIds(def, q.to(), chartOn, ancestry) : Set.<Long>of();
        var perColumn = new ArrayList<List<StatementLayout.Result>>();
        var unmapped = new java.util.TreeSet<String>();
        var eliminated = new LinkedHashMap<String, BigDecimal[]>();
        for (int i = 0; i < columns.size(); i++) {
            var col = columns.get(i);
            var rows = ledger.balancesBetween(col.from(), col.to(), fund, units, false);
            var posted = new EnumMap<StatementLayout.Basis, List<StatementLayout.Posted>>(StatementLayout.Basis.class);
            var opening = new ArrayList<StatementLayout.Posted>();
            var activity = new ArrayList<StatementLayout.Posted>();
            var closing = new ArrayList<StatementLayout.Posted>();
            for (var b : rows) {
                var up = ancestry.getOrDefault(b.accountId(), List.of(b.code()));
                var move = b.debit().subtract(b.credit());
                if (reciprocal.contains(b.code())) {
                    var e = eliminated.computeIfAbsent(b.code(), k -> zeros(columns.size()));
                    e[i] = e[i].add(basis == StatementLayout.Basis.CLOSING ? b.before().add(move) : move);
                    continue;
                }
                opening.add(new StatementLayout.Posted(b.code(), up, b.before()));
                activity.add(new StatementLayout.Posted(b.code(), up, move));
                closing.add(new StatementLayout.Posted(b.code(), up, b.before().add(move)));
            }
            posted.put(StatementLayout.Basis.OPENING, opening);
            posted.put(StatementLayout.Basis.ACTIVITY, activity);
            posted.put(StatementLayout.Basis.CLOSING, closing);
            if (needsCash) {
                posted.put(StatementLayout.Basis.CASH_FLOW, ledger.cashFlowsBetween(col.from(), col.to(), fund, cash, units).stream()
                        .filter(b -> !reciprocal.contains(b.code()))
                        .map(b -> new StatementLayout.Posted(b.code(), ancestry.getOrDefault(b.accountId(), List.of(b.code())), b.ytdActivity())).toList());
            }
            var computed = StatementLayout.compute(def.lines(), basis, posted);
            perColumn.add(computed.lines());
            for (var code : computed.unmappedAccounts()) {
                var type = types.get(code);
                if (basis != StatementLayout.Basis.ACTIVITY || "INCOME".equals(type) || "EXPENSE".equals(type)) {
                    unmapped.add(code);
                }
            }
        }
        // the components of equity (COA_SCE, or an approved layout with columns) for the whole range, as the COA matrix
        var componentColumns = "COA".equals(def.source()) ? coa.columnsOf(def.code())
                : "APPROVED_LAYOUT".equals(def.source()) ? statements.approvedColumns(def.code(), q.to()) : List.<StatementLayout.Column>of();
        List<List<BigDecimal>> byComponent = null;
        var keptComponents = new ArrayList<Integer>();
        if (!componentColumns.isEmpty()) {
            var posted = postedBetween(q.from(), q.to(), fund, units, reciprocal, ancestry);
            byComponent = StatementLayout.byColumn(def.lines(), componentColumns, basis, posted);
            for (int c = 0; c < componentColumns.size(); c++) {
                final int k = c;
                if (!"COA".equals(def.source()) || byComponent.stream().anyMatch(row -> row != null && row.get(k) != null && row.get(k).signum() != 0)) {
                    keptComponents.add(c);
                }
            }
        }
        var lines = new ArrayList<DatedLine>();
        var template = perColumn.get(0);
        for (int n = 0; n < template.size(); n++) {
            final int k = n;
            var r = template.get(n);
            var amounts = perColumn.stream().map(c -> c.get(k).amount()).toList();
            var zero = r.kind() == StatementLayout.Kind.ACCOUNTS && amounts.stream().allMatch(a -> a == null || a.signum() == 0);
            if ("COA".equals(def.source()) && zero) {
                continue; // as the COA statements page: an account group with nothing in any column is left out
            }
            var row = byComponent == null ? null : byComponent.get(n);
            lines.add(new DatedLine(r.lineNo(), r.label(), r.kind().name(), amounts, row == null ? null : keptComponents.stream().map(row::get).toList()));
        }
        var variances = variances(columns, lines.stream().map(DatedLine::amounts).toList());
        var eliminations = eliminated.entrySet().stream().map(e -> new DatedElimination(e.getKey(),
                chart.account(e.getKey(), q.to()).map(ChartApi.AccountRef::name).orElse(e.getKey()), negate(e.getValue()))).toList();
        var difference = new ArrayList<BigDecimal>();
        for (int i = 0; i < columns.size(); i++) {
            final int k = i;
            difference.add(eliminated.values().stream().map(v -> v[k]).reduce(BigDecimal.ZERO, BigDecimal::add));
        }
        var coverage = coverage(q, by);
        return new DatedStatement(def.code(), def.name(), def.basis().name(), def.source(), def.effectiveFrom(), q.from(), q.to(), frequency.name(), fund,
                fundName(fund), coverage, columns, lines, variances, List.copyOf(unmapped), eliminations,
                reciprocal.isEmpty() ? List.of() : difference, legal, keptComponents.stream().map(c -> componentColumns.get(c).label()).toList());
    }

    /** Opening, activity and closing amounts of each account from {@code from} to {@code to}, the reciprocal accounts left out. */
    private Map<StatementLayout.Basis, List<StatementLayout.Posted>> postedBetween(LocalDate from, LocalDate to, String fund, Set<Long> units,
            List<String> reciprocal, Map<Long, List<String>> ancestry) {
        var opening = new ArrayList<StatementLayout.Posted>();
        var activity = new ArrayList<StatementLayout.Posted>();
        var closing = new ArrayList<StatementLayout.Posted>();
        for (var b : ledger.balancesBetween(from, to, fund, units, false)) {
            if (reciprocal.contains(b.code())) {
                continue;
            }
            var up = ancestry.getOrDefault(b.accountId(), List.of(b.code()));
            var move = b.debit().subtract(b.credit());
            opening.add(new StatementLayout.Posted(b.code(), up, b.before()));
            activity.add(new StatementLayout.Posted(b.code(), up, move));
            closing.add(new StatementLayout.Posted(b.code(), up, b.before().add(move)));
        }
        var posted = new EnumMap<StatementLayout.Basis, List<StatementLayout.Posted>>(StatementLayout.Basis.class);
        posted.put(StatementLayout.Basis.OPENING, opening);
        posted.put(StatementLayout.Basis.ACTIVITY, activity);
        posted.put(StatementLayout.Basis.CLOSING, closing);
        return posted;
    }

    // --- the trial balance ---

    record DatedTrialBalanceRow(String group, String accountCode, String accountName, String accountType, int level, BigDecimal opening, BigDecimal debit,
            BigDecimal credit, BigDecimal closing, List<BigDecimal> columns, boolean abnormal) {
    }

    record DatedGroupTotal(String group, BigDecimal debit, BigDecimal credit) {
    }

    record DatedTrialBalance(LocalDate from, LocalDate to, String frequency, String fundCode, String fundName, String coverage, String stage, int level,
            String groupBy, List<ReportColumns.ReportColumn> columns, List<DatedTrialBalanceRow> rows, List<DatedGroupTotal> groups, BigDecimal totalDebit,
            BigDecimal totalCredit, BigDecimal periodDebit, BigDecimal periodCredit, boolean balanced, List<DatedVariance> variances,
            List<DatedElimination> eliminations, List<BigDecimal> reciprocalDifference, int maxLevel) {
    }

    static final Set<String> GROUPS = Set.of("NONE", "FUND", "OFFICE", "AREA", "REGION", "BRANCH", "SEGMENT");

    /**
     * The trial balance for a date range (TOR 6.1, 6.4(1), 6.7): opening balance, the debits and credits of the range
     * and the closing balance of each account, or of each account of the chart at {@code level} (1 the top; 0 the
     * posting accounts), optionally per fund, office, area, region or branch; with {@code preClosing} the year's closing
     * entries are left out. Columns give the closing balance at the end of each column.
     */
    @Transactional(readOnly = true)
    public DatedTrialBalance trialBalance(Query q, int level, String groupBy, boolean preClosing) {
        return trialBalance(q, level, groupBy, preClosing, null);
    }

    /**
     * As {@link #trialBalance(Query, int, String, boolean)}; grouped by {@code SEGMENT}, per value of chart segment
     * {@code segment} on the journal lines (TOR 6.7, the segments of increment 75), named, with the lines that carry
     * no value of it together.
     */
    @Transactional(readOnly = true)
    public DatedTrialBalance trialBalance(Query q, int level, String groupBy, boolean preClosing, String segment) {
        access.requireAny(StatementService.READ);
        var frequency = ReportColumns.frequency(q.frequency());
        var columns = ReportColumns.columns(q.from(), q.to(), frequency, false, q.compare());
        var group = blank(groupBy) ? "NONE" : groupBy.trim().toUpperCase(Locale.ROOT);
        if (!GROUPS.contains(group)) {
            throw new Errors.RuleViolation("INVALID_GROUPING", "Group by NONE, FUND, OFFICE, AREA, REGION, BRANCH or SEGMENT");
        }
        LedgerApi.SegmentNames segmentNames = null;
        if ("SEGMENT".equals(group)) {
            if (blank(segment)) {
                throw new Errors.RuleViolation("REQUIRED", "Choose the chart segment to group by");
            }
            segmentNames = ledger.segmentNames(segment).orElseThrow(() -> new Errors.NotFound("Chart segment " + segment));
        }
        final var names = segmentNames;
        if (level < 0 || level > 10) {
            throw new Errors.RuleViolation("INVALID_LEVEL", "Level is 0 (posting accounts) or a level of the chart from 1");
        }
        var narrowed = statements.narrow(units(q), blank(q.fund()) ? null : q.fund().trim().toUpperCase(Locale.ROOT));
        var fund = narrowed.fundCode();
        var units = narrowed.orgUnitIds();
        var by = dimensions.filter(q.dimension() == null ? ReportingDimensions.By.ALL : q.dimension(), q.to());
        var reciprocal = q.eliminate() && units == null ? reciprocalAccounts(q.to()) : List.<String>of();
        var chartOn = chart.chartOn(q.to());
        var byId = new HashMap<Long, ChartApi.AccountRef>();
        chartOn.forEach(a -> byId.put(a.id(), a));
        var maxLevel = chartOn.stream().mapToInt(a -> a.selfAndAncestorIds().size()).max().orElse(1);
        var funds = fundNames();
        var groupNames = new HashMap<Long, String>();
        // key: group | account code → [opening, debit, credit, closing, closing at the end of each column...]
        var acc = new TreeMap<String, BigDecimal[]>();
        var meta = new HashMap<String, String[]>(); // key → group, code, name, type, level
        var eliminated = new LinkedHashMap<String, BigDecimal[]>();
        var reciprocalMovement = BigDecimal.ZERO;
        int width = 4 + columns.size();
        // pass -1 is the whole range (opening, debits, credits); pass i the closing balances at the end of column i
        for (int i = -1; i < columns.size(); i++) {
            var range = i < 0 ? null : columns.get(i);
            var rangeFrom = i < 0 ? q.from() : range.from();
            var rangeTo = i < 0 ? q.to() : range.to();
            var rows = names != null ? ledger.balancesBetweenBySegment(rangeFrom, rangeTo, fund, units, preClosing, names.code())
                    : ledger.balancesBetween(rangeFrom, rangeTo, fund, units, preClosing).stream().map(b -> new LedgerApi.SegmentedBalance(b, null)).toList();
            for (var sb : rows) {
                var b = sb.balance();
                var balanceSheet = List.of("ASSET", "LIABILITY", "EQUITY").contains(b.type());
                var opening = balanceSheet ? b.before() : b.beforeInYear();
                var priorResults = balanceSheet ? BigDecimal.ZERO : b.before().subtract(b.beforeInYear());
                var closing = opening.add(b.debit()).subtract(b.credit());
                if (reciprocal.contains(b.code())) {
                    if (i < 0) {
                        reciprocalMovement = reciprocalMovement.add(b.debit()).subtract(b.credit());
                    } else {
                        var e = eliminated.computeIfAbsent(b.code(), k -> zeros(columns.size()));
                        e[i] = e[i].add(closing);
                    }
                    continue;
                }
                var g = names != null ? segmentGroup(names, sb.valueCode()) : groupOf(group, b, q.to(), funds, groupNames);
                var account = rollUp(b, level, byId);
                var key = g + "|" + account[0];
                meta.putIfAbsent(key, new String[] {g, account[0], account[1], b.type(), account[2]});
                var a = acc.computeIfAbsent(key, k -> zeros(width));
                if (i < 0) {
                    a[0] = a[0].add(opening);
                    a[1] = a[1].add(b.debit());
                    a[2] = a[2].add(b.credit());
                } else {
                    a[4 + i] = a[4 + i].add(closing);
                }
                if (priorResults.signum() != 0) {
                    var pk = g + "|";
                    meta.putIfAbsent(pk, new String[] {g, null, "Unclosed results of prior years", "EQUITY", "0"});
                    var p = acc.computeIfAbsent(pk, k -> zeros(width));
                    if (i < 0) {
                        p[0] = p[0].add(priorResults);
                    } else {
                        p[4 + i] = p[4 + i].add(priorResults);
                    }
                }
            }
        }
        var out = new ArrayList<DatedTrialBalanceRow>();
        var groupTotals = new LinkedHashMap<String, BigDecimal[]>();
        var td = BigDecimal.ZERO;
        var tc = BigDecimal.ZERO;
        var pd = BigDecimal.ZERO;
        var pc = BigDecimal.ZERO;
        for (var e : acc.entrySet()) {
            var a = e.getValue();
            var closing = a[0].add(a[1]).subtract(a[2]);
            a[3] = closing;
            var cols = new ArrayList<BigDecimal>();
            for (int i = 0; i < columns.size(); i++) {
                cols.add(a[4 + i]);
            }
            if (a[0].signum() == 0 && a[1].signum() == 0 && a[2].signum() == 0 && cols.stream().allMatch(c -> c.signum() == 0)) {
                continue;
            }
            var m = meta.get(e.getKey());
            var debitNormal = "ASSET".equals(m[3]) || "EXPENSE".equals(m[3]);
            out.add(new DatedTrialBalanceRow(m[0].isEmpty() ? null : m[0], m[1], m[2], m[3], Integer.parseInt(m[4]), a[0], a[1], a[2], closing, cols,
                    m[1] != null && (debitNormal ? closing.signum() < 0 : closing.signum() > 0)));
            var gt = groupTotals.computeIfAbsent(m[0], k -> zeros(2));
            if (closing.signum() > 0) {
                td = td.add(closing);
                gt[0] = gt[0].add(closing);
            } else {
                tc = tc.add(closing.negate());
                gt[1] = gt[1].add(closing.negate());
            }
            pd = pd.add(a[1]);
            pc = pc.add(a[2]);
        }
        var variances = variances(columns, out.stream().map(DatedTrialBalanceRow::columns).toList());
        var eliminations = eliminated.entrySet().stream().map(e -> new DatedElimination(e.getKey(),
                chart.account(e.getKey(), q.to()).map(ChartApi.AccountRef::name).orElse(e.getKey()), negate(e.getValue()))).toList();
        var difference = new ArrayList<BigDecimal>();
        for (int i = 0; i < columns.size(); i++) {
            final int k = i;
            difference.add(eliminated.values().stream().map(v -> v[k]).reduce(BigDecimal.ZERO, BigDecimal::add));
        }
        var groups = "NONE".equals(group) ? List.<DatedGroupTotal>of()
                : groupTotals.entrySet().stream().map(e -> new DatedGroupTotal(e.getKey(), e.getValue()[0], e.getValue()[1])).toList();
        // once the reciprocal accounts are offset, a reciprocal difference not yet reconciled leaves the totals apart by that much
        // the closing column of the range is the last non-comparison column; its reciprocal balances were offset
        var lastPeriod = 0;
        for (int i = 0; i < columns.size(); i++) {
            if (!"COMPARISON".equals(columns.get(i).kind())) {
                lastPeriod = i;
            }
        }
        var offset = difference.isEmpty() ? BigDecimal.ZERO : difference.get(lastPeriod);
        var balanced = td.subtract(tc).add(offset).signum() == 0 && pd.subtract(pc).add(reciprocalMovement).signum() == 0;
        return new DatedTrialBalance(q.from(), q.to(), frequency.name(), fund, fundName(fund), coverage(q, by), preClosing ? "PRE_CLOSING" : "AS_POSTED", level,
                group, columns, out, groups, td, tc, pd, pc, balanced, variances, eliminations, reciprocal.isEmpty() ? List.of() : difference, maxLevel);
    }

    // --- helpers ---

    /** Variances of the main column (the range's total, or its last column) against each comparison, and of each period column against the one before. */
    private static List<DatedVariance> variances(List<ReportColumns.ReportColumn> columns, List<List<BigDecimal>> rows) {
        var out = new ArrayList<DatedVariance>();
        int main = -1;
        for (int i = 0; i < columns.size(); i++) {
            if (!"COMPARISON".equals(columns.get(i).kind())) {
                main = i;
            }
        }
        for (int i = 0; i < columns.size(); i++) {
            if ("COMPARISON".equals(columns.get(i).kind()) && main >= 0) {
                out.add(variance(columns, rows, main, i));
            }
        }
        return out;
    }

    private static DatedVariance variance(List<ReportColumns.ReportColumn> columns, List<List<BigDecimal>> rows, int column, int against) {
        var amounts = new ArrayList<BigDecimal>();
        var percents = new ArrayList<BigDecimal>();
        for (var r : rows) {
            var a = r.get(column);
            var b = r.get(against);
            if (a == null && b == null) {
                amounts.add(null);
                percents.add(null);
            } else {
                amounts.add(ReportColumns.variance(a, b));
                percents.add(ReportColumns.percent(a, b));
            }
        }
        return new DatedVariance(columns.get(column).label() + " against " + columns.get(against).label(), column, against, amounts, percents);
    }

    /** The offices covered: an office (and those below it) and/or the offices under a dimension's unit; null for all. */
    private Set<Long> units(Query q) {
        var by = dimensions.filter(q.dimension() == null ? ReportingDimensions.By.ALL : q.dimension(), q.to());
        Set<Long> units = null;
        if (q.orgUnitId() != null) {
            var unit = org.unitOn(q.orgUnitId(), q.to()).map(OrgDirectory.UnitRef::id).orElseThrow(() -> new Errors.NotFound("Office"));
            units = new HashSet<>();
            units.add(unit);
            if (q.subUnits()) {
                for (var u : jdbc.sql("SELECT id FROM org.v_unit").query(Long.class).list()) {
                    if (!u.equals(unit) && org.selfAndAncestorsOn(u, q.to()).contains(unit)) {
                        units.add(u);
                    }
                }
            }
        }
        if (!by.all()) {
            if (units == null) {
                units = new HashSet<>(by.unitIds());
            } else {
                units.retainAll(by.unitIds());
            }
        }
        return units;
    }

    private String coverage(Query q, ReportingDimensions.Filter by) {
        var parts = new ArrayList<String>();
        if (q.orgUnitId() != null) {
            org.unitOn(q.orgUnitId(), q.to()).ifPresent(u -> parts.add("Office: " + u.name() + (q.subUnits() ? " and the offices below it" : "")));
        }
        if (!by.all()) {
            parts.add(by.label());
        }
        return String.join(" · ", parts);
    }

    private String[] rollUp(LedgerApi.DatedBalance b, int level, Map<Long, ChartApi.AccountRef> byId) {
        var self = byId.get(b.accountId());
        if (self == null) {
            return new String[] {b.code(), b.code(), "0"};
        }
        var chain = self.selfAndAncestorIds();
        if (level <= 0 || chain.size() <= level) {
            return new String[] {self.code(), self.name(), String.valueOf(chain.size())};
        }
        var at = byId.get(chain.get(chain.size() - level));
        return at == null ? new String[] {self.code(), self.name(), String.valueOf(chain.size())} : new String[] {at.code(), at.name(), String.valueOf(level)};
    }

    /** "code name" of a segment value, or the lines with no value of the segment. */
    static String segmentGroup(LedgerApi.SegmentNames names, String value) {
        if (value == null) {
            return "No " + names.name();
        }
        var name = names.values().get(value);
        return name == null ? value : value + " " + name;
    }

    private String groupOf(String group, LedgerApi.DatedBalance b, LocalDate date, Map<String, String> funds, Map<Long, String> cache) {
        return switch (group) {
            case "FUND" -> funds.getOrDefault(b.fundCode(), b.fundCode());
            case "OFFICE" -> cache.computeIfAbsent(b.orgUnitId(), u -> org.unit(u).map(OrgDirectory.UnitRef::name).orElse("Office " + u));
            case "AREA", "REGION", "BRANCH" -> {
                var arb = org.areaRegionBranch(b.orgUnitId(), date);
                var p = switch (group) {
                    case "AREA" -> arb.area();
                    case "REGION" -> arb.region();
                    default -> arb.branch();
                };
                yield p == null ? "Head office and offices outside any " + group.toLowerCase(Locale.ROOT) : p.name();
            }
            default -> "";
        };
    }

    private static Map<Long, List<String>> ancestry(List<ChartApi.AccountRef> chartOn) {
        var codes = new HashMap<Long, String>();
        chartOn.forEach(a -> codes.put(a.id(), a.code()));
        var out = new HashMap<Long, List<String>>();
        chartOn.forEach(a -> out.put(a.id(), a.selfAndAncestorIds().stream().map(id -> codes.getOrDefault(id, "")).toList()));
        return out;
    }

    private Set<Long> cashIds(StatementService.LayoutDef def, LocalDate date, List<ChartApi.AccountRef> chartOn, Map<Long, List<String>> ancestry) {
        var cash = "COA".equals(def.source()) ? CoaStatements.COA_CASH : statements.cashAccounts(date);
        var ids = new HashSet<Long>();
        ancestry.forEach((id, chain) -> {
            if (chain.stream().anyMatch(cash::contains)) {
                ids.add(id);
            }
        });
        return ids;
    }

    /** The approved head office and branch reciprocal accounts in force on {@code date} (TOR 6.9), if set. */
    List<String> reciprocalAccounts(LocalDate date) {
        return reciprocalAccounts(config, json, date);
    }

    /** The same, for the drilldown of a consolidated statement (Increment 150). */
    static List<String> reciprocalAccounts(ConfigLookup config, ObjectMapper json, LocalDate date) {
        return config.effective(RECIPROCAL_KEY, date).map(v -> {
            try {
                var n = json.readTree(v.value());
                var out = new ArrayList<String>();
                for (var f : List.of("dueFromBranches", "dueToHeadOffice")) {
                    if (n.hasNonNull(f) && !n.get(f).asText().isBlank()) {
                        out.add(n.get(f).asText().trim());
                    }
                }
                return (List<String>) out;
            } catch (Exception e) {
                return List.<String>of();
            }
        }).orElse(List.of());
    }

    private Map<String, String> fundNames() {
        var out = new HashMap<String, String>();
        jdbc.sql("SELECT code, name FROM org.fund").query((rs, n) -> out.put(rs.getString(1), rs.getString(2))).list();
        return out;
    }

    private String fundName(String fund) {
        return fund == null ? "All funds" : Optional.ofNullable(fundNames().get(fund)).orElse(fund);
    }

    private static BigDecimal[] zeros(int n) {
        var a = new BigDecimal[n];
        java.util.Arrays.fill(a, BigDecimal.ZERO);
        return a;
    }

    /** An elimination is the reverse of the balance it offsets. */
    private static List<BigDecimal> negate(BigDecimal[] v) {
        return java.util.Arrays.stream(v).map(BigDecimal::negate).toList();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
