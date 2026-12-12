package ph.gov.pcso.fas.financialreporting.internal;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.reporting.CashForecastSource;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Cash flows forecast across multiple periods and years (TOR 15.16), per fund: by month, quarter or year, one to five
 * calendar years ahead. Each fund starts from the book balance of its open bank accounts today and adds, period by
 * period:
 * <ul>
 * <li>the open documents every module reports ({@link CashForecastSource}: orders of payment, unpaid bills, agents'
 * receivables expected in; approved vouchers expected out), settled as the scenario says (the share of open receipts
 * collected, days late);</li>
 * <li>the assumptions of an approved scenario ({@link CashForecastScenarios}): recurring receipts and payments of the
 * fund, a yearly amount growing by a rate each year, spread evenly over the months.</li>
 * </ul>
 * A forecast can be saved as a baseline; the actual receipts and payments posted later to the funds' bank accounts are
 * then set against it, period by period (actual versus forecast, with the variance).
 */
@Service
class MultiYearCashForecast {

    enum Span { MONTH, QUARTER, YEAR }

    static final int MAX_YEARS = 5;

    private final List<CashForecastSource> sources;
    private final CashForecastScenarios scenarios;
    private final BankAccountDirectory banks;
    private final LedgerApi ledger;
    private final ChartApi chart;
    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    MultiYearCashForecast(List<CashForecastSource> sources, CashForecastScenarios scenarios, BankAccountDirectory banks, LedgerApi ledger, ChartApi chart,
            JdbcClient jdbc, AccessGuard access, CurrentUser currentUser, UserDirectory users, BusinessClock clock, AuditTrail audit) {
        this.sources = sources;
        this.scenarios = scenarios;
        this.banks = banks;
        this.ledger = ledger;
        this.chart = chart;
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    // --- the projection (pure) --------------------------------------------------------------------------------------

    /** An assumption of a scenario, as the projection uses it. */
    record Assumption(String fundCode, String direction, String category, BigDecimal annualAmount, BigDecimal growthPct, int fromYear, int toYear) {
    }

    /** How open documents are expected to settle: share of open receipts collected (percent), days late. */
    record Settlement(BigDecimal receiptsPct, int receiptDelayDays, int paymentDelayDays) {
        static final Settlement AS_DUE = new Settlement(new BigDecimal("100"), 0, 0);
    }

    record Period(int no, LocalDate from, LocalDate to, String label, BigDecimal opening, BigDecimal documentReceipts, BigDecimal assumedReceipts,
            BigDecimal documentPayments, BigDecimal assumedPayments, BigDecimal receipts, BigDecimal payments, BigDecimal closing) {
    }

    record YearTotal(int year, BigDecimal receipts, BigDecimal payments, BigDecimal net, BigDecimal closing) {
    }

    /** What one assumption brings in or takes out in each forecast year. */
    record AssumptionYear(String direction, String category, int year, BigDecimal amount) {
    }

    record FundForecast(String fundCode, BigDecimal opening, List<Period> periods, List<YearTotal> years, LocalDate firstShortfall,
            BigDecimal lowestClosing, List<AssumptionYear> assumptions) {
    }

    /** The periods from {@code start} to {@code end}: calendar months, quarters or years, the first starting on {@code start}. */
    static List<LocalDate[]> periods(LocalDate start, Span span, LocalDate end) {
        var out = new ArrayList<LocalDate[]>();
        var from = start;
        while (!from.isAfter(end)) {
            var to = switch (span) {
                case MONTH -> from.withDayOfMonth(from.lengthOfMonth());
                case QUARTER -> LocalDate.of(from.getYear(), ((from.getMonthValue() - 1) / 3) * 3 + 3, 1).plusMonths(1).minusDays(1);
                case YEAR -> LocalDate.of(from.getYear(), 12, 31);
            };
            out.add(new LocalDate[] {from, to.isAfter(end) ? end : to});
            from = to.plusDays(1);
        }
        return out;
    }

    static String label(LocalDate from, LocalDate to, Span span) {
        var partial = switch (span) {
            case MONTH -> from.getDayOfMonth() != 1;
            case QUARTER -> from.getDayOfMonth() != 1 || (from.getMonthValue() - 1) % 3 != 0;
            case YEAR -> from.getDayOfYear() != 1;
        };
        var base = switch (span) {
            case MONTH -> from.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + " " + from.getYear();
            case QUARTER -> "Q" + ((from.getMonthValue() - 1) / 3 + 1) + " " + from.getYear();
            case YEAR -> String.valueOf(from.getYear());
        };
        return partial ? base + " (from " + from.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + " " + from.getDayOfMonth() + ")" : base;
    }

    /** The monthly amount of an assumption in a year: a twelfth of the yearly amount grown from its first year; zero outside its years. */
    static BigDecimal monthly(Assumption a, int year) {
        if (year < a.fromYear() || year > a.toYear()) {
            return BigDecimal.ZERO;
        }
        var factor = BigDecimal.ONE.add(a.growthPct().movePointLeft(2)).pow(year - a.fromYear(), MathContext.DECIMAL64);
        return a.annualAmount().multiply(factor).divide(BigDecimal.valueOf(12), 8, RoundingMode.HALF_UP);
    }

    /** What an assumption brings in [from, to]: each month's amount, a part month by its days. Rounded to centavos. */
    static BigDecimal amountIn(Assumption a, LocalDate from, LocalDate to) {
        var total = BigDecimal.ZERO;
        var month = from.withDayOfMonth(1);
        while (!month.isAfter(to)) {
            var monthEnd = month.withDayOfMonth(month.lengthOfMonth());
            var a0 = from.isAfter(month) ? from : month;
            var a1 = to.isBefore(monthEnd) ? to : monthEnd;
            if (!a1.isBefore(a0)) {
                var days = ChronoUnit.DAYS.between(a0, a1) + 1;
                total = total.add(monthly(a, month.getYear()).multiply(BigDecimal.valueOf(days)).divide(BigDecimal.valueOf(month.lengthOfMonth()), 8,
                        RoundingMode.HALF_UP));
            }
            month = month.plusMonths(1);
        }
        return total.setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * One fund's projection: open documents (settled per {@code s}; anything already due falls in the first period)
     * and assumptions, period by period from {@code opening}.
     */
    static FundForecast project(String fund, BigDecimal opening, List<CashForecastSource.Flow> flows, List<Assumption> assumptions, Settlement s,
            List<LocalDate[]> bounds, Span span) {
        var pct = s.receiptsPct().movePointLeft(2);
        var expected = new ArrayList<Object[]>(); // [date, direction, amount]
        for (var f : flows) {
            if (!f.fundCode().equals(fund)) {
                continue;
            }
            var in = f.direction() == CashForecastSource.Direction.IN;
            var date = f.expected().plusDays(in ? s.receiptDelayDays() : s.paymentDelayDays());
            var amount = in ? f.amount().multiply(pct).setScale(2, RoundingMode.HALF_UP) : f.amount();
            expected.add(new Object[] {date, in, amount});
        }
        var mine = assumptions.stream().filter(a -> a.fundCode().equals(fund)).toList();
        var periods = new ArrayList<Period>();
        var running = opening;
        LocalDate shortfall = null;
        var lowest = opening;
        for (int i = 0; i < bounds.size(); i++) {
            var from = bounds.get(i)[0];
            var to = bounds.get(i)[1];
            var first = i == 0;
            var docIn = BigDecimal.ZERO;
            var docOut = BigDecimal.ZERO;
            for (var e : expected) {
                var d = (LocalDate) e[0];
                if (!d.isAfter(to) && (first || !d.isBefore(from))) {
                    if ((Boolean) e[1]) {
                        docIn = docIn.add((BigDecimal) e[2]);
                    } else {
                        docOut = docOut.add((BigDecimal) e[2]);
                    }
                }
            }
            var asIn = BigDecimal.ZERO;
            var asOut = BigDecimal.ZERO;
            for (var a : mine) {
                var amt = amountIn(a, from, to);
                if ("IN".equals(a.direction())) {
                    asIn = asIn.add(amt);
                } else {
                    asOut = asOut.add(amt);
                }
            }
            var receipts = docIn.add(asIn);
            var payments = docOut.add(asOut);
            var start = running;
            running = running.add(receipts).subtract(payments);
            if (shortfall == null && running.signum() < 0) {
                shortfall = from;
            }
            if (running.compareTo(lowest) < 0) {
                lowest = running;
            }
            periods.add(new Period(i + 1, from, to, label(from, to, span), start, docIn, asIn, docOut, asOut, receipts, payments, running));
        }
        var years = new ArrayList<YearTotal>();
        var byYear = new TreeMap<Integer, List<Period>>();
        periods.forEach(p -> byYear.computeIfAbsent(p.from().getYear(), k -> new ArrayList<>()).add(p));
        byYear.forEach((y, list) -> {
            var r = list.stream().map(Period::receipts).reduce(BigDecimal.ZERO, BigDecimal::add);
            var p = list.stream().map(Period::payments).reduce(BigDecimal.ZERO, BigDecimal::add);
            years.add(new YearTotal(y, r, p, r.subtract(p), list.getLast().closing()));
        });
        var lines = new ArrayList<AssumptionYear>();
        if (!bounds.isEmpty()) {
            var start = bounds.getFirst()[0];
            var end = bounds.getLast()[1];
            for (var a : mine) {
                for (int y = start.getYear(); y <= end.getYear(); y++) {
                    var from = y == start.getYear() ? start : LocalDate.of(y, 1, 1);
                    var to = y == end.getYear() ? end : LocalDate.of(y, 12, 31);
                    var amt = amountIn(a, from, to);
                    if (amt.signum() != 0) {
                        lines.add(new AssumptionYear(a.direction(), a.category(), y, amt));
                    }
                }
            }
        }
        return new FundForecast(fund, opening, periods, years, shortfall, lowest, lines);
    }

    // --- running it -------------------------------------------------------------------------------------------------

    /**
     * {@code scenario}: the approved scenario used (null: open documents only, settled as due); {@code placeholder}: its
     * assumptions are a placeholder for PCSO to replace; {@code byDefault}: it was used as the default scenario in force.
     */
    record ScenarioRef(UUID id, String name, String kind, boolean placeholder, boolean byDefault, LocalDate defaultFrom) {
    }

    record Forecast(LocalDate asOf, String granularity, int years, LocalDate horizon, String fundCode, ScenarioRef scenario, List<FundForecast> funds,
            List<String> notes) {
    }

    @Transactional(readOnly = true)
    public Forecast forecast(String fundCode, String granularity, int years, UUID scenarioId) {
        return forecast(fundCode, granularity, years, scenarioId, false);
    }

    /** {@code useDefault}: without a scenario, use the approved default scenario in force today (if any). */
    @Transactional(readOnly = true)
    public Forecast forecast(String fundCode, String granularity, int years, UUID scenarioId, boolean useDefault) {
        access.require(AccomplishmentReport.READ);
        return run(fundCode, granularity, years, scenarioId, useDefault);
    }

    private Forecast run(String fundCode, String granularity, int years, UUID scenarioId) {
        return run(fundCode, granularity, years, scenarioId, false);
    }

    private Forecast run(String fundCode, String granularity, int years, UUID scenarioId, boolean useDefault) {
        Span span;
        try {
            span = Span.valueOf(granularity == null ? "MONTH" : granularity.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("INVALID_GRANULARITY", "Forecast by MONTH, QUARTER or YEAR");
        }
        if (years < 1 || years > MAX_YEARS) {
            throw new Errors.RuleViolation("INVALID_YEARS", "Forecast 1 to " + MAX_YEARS + " years");
        }
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(Locale.ROOT);
        var today = clock.today();
        var horizon = LocalDate.of(today.getYear() + years - 1, 12, 31);
        ScenarioRef ref = null;
        var settlement = Settlement.AS_DUE;
        var assumptions = new ArrayList<Assumption>();
        var chosen = scenarioId != null ? java.util.Optional.of(scenarios.approved(scenarioId))
                : useDefault ? scenarios.defaultOn(today) : java.util.Optional.<CashForecastScenarios.Scenario>empty();
        if (chosen.isPresent()) {
            var s = chosen.get();
            ref = new ScenarioRef(s.id(), s.name(), s.kind(), s.placeholder(), scenarioId == null, s.defaultFrom());
            settlement = new Settlement(s.receiptsPct(), s.receiptDelayDays(), s.paymentDelayDays());
            s.assumptions().forEach(a -> assumptions.add(new Assumption(a.fundCode(), a.direction(), a.category(), a.annualAmount(), a.growthPct(),
                    a.fromYear(), a.toYear())));
        }
        var balances = openingBalances(fund, today);
        var flows = new ArrayList<CashForecastSource.Flow>();
        sources.forEach(src -> flows.addAll(src.openFlows(fund)));
        var funds = new TreeSet<String>(MultiYearCashForecast::fundOrder);
        funds.addAll(balances.keySet());
        flows.forEach(f -> funds.add(f.fundCode()));
        assumptions.stream().map(Assumption::fundCode).filter(f -> fund == null || fund.equals(f)).forEach(funds::add);
        var bounds = periods(today, span, horizon);
        var out = new ArrayList<FundForecast>();
        for (var f : funds) {
            out.add(project(f, balances.getOrDefault(f, BigDecimal.ZERO), flows, assumptions, settlement, bounds, span));
        }
        var notes = new ArrayList<String>();
        notes.add("Opening cash: the book balance of each fund's open bank accounts on " + today + ".");
        if (ref != null && ref.placeholder()) {
            notes.add("PLACEHOLDER: the assumptions of scenario \"" + ref.name() + "\" are a placeholder for PCSO to confirm; PCSO replaces it by "
                    + "approving its own scenario marked as the default from a date.");
        }
        if (ref == null && useDefault) {
            notes.add("No default scenario is approved: open documents only.");
        }
        notes.add(ref == null ? "Open documents only (orders of payment, unpaid bills, agents' receivables, approved vouchers), each on its due date."
                : "Scenario \"" + ref.name() + "\": " + settlement.receiptsPct().stripTrailingZeros().toPlainString() + "% of open receipts collected, "
                        + settlement.receiptDelayDays() + " days after due; vouchers paid " + settlement.paymentDelayDays()
                        + " days after due; and its approved assumptions.");
        return new Forecast(today, span.name(), years, horizon, fund, ref, out, notes);
    }

    /** The book balance of each fund's open bank accounts (a cash account shared by two bank accounts counts once). */
    private Map<String, BigDecimal> openingBalances(String fund, LocalDate asOf) {
        var out = new LinkedHashMap<String, BigDecimal>();
        var seen = new HashSet<String>();
        for (var b : banks.all()) {
            if (b.active() && (fund == null || b.fundCode().equals(fund)) && seen.add(b.glAccountCode() + "|" + b.fundCode())) {
                out.merge(b.fundCode(), ledger.bookBalanceAsOf(b.glAccountCode(), b.fundCode(), asOf), BigDecimal::add);
            }
        }
        return out;
    }

    static int fundOrder(String a, String b) {
        var order = List.of("OPERATING", "CHARITY", "PRIZE");
        int ia = order.indexOf(a);
        int ib = order.indexOf(b);
        return ia >= 0 && ib >= 0 ? Integer.compare(ia, ib) : ia >= 0 ? -1 : ib >= 0 ? 1 : a.compareTo(b);
    }

    // --- baselines and actual versus forecast -----------------------------------------------------------------------

    record Baseline(UUID id, String name, String scenarioName, String fundCode, String granularity, LocalDate asOf, String savedBy, Instant savedAt,
            int periods) {
    }

    /** Runs the forecast and keeps its figures as a baseline. */
    @Transactional
    public Baseline saveBaseline(String name, String fundCode, String granularity, int years, UUID scenarioId) {
        access.require(CashForecastScenarios.PREPARE);
        if (name == null || name.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Give the baseline a name");
        }
        var f = run(fundCode, granularity, years, scenarioId);
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO rpt.cash_forecast_baseline (public_id, name, scenario_id, fund_code, granularity, as_of, saved_by, saved_at)
                VALUES (:id, :name, :scenario, :fund, :gran, :asOf, :by, :at)""").param("id", id).param("name", name.trim())
                .param("scenario", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.BIGINT,
                        scenarioId == null ? null : scenarios.internalId(scenarioId)))
                .param("fund", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.NVARCHAR, f.fundCode()))
                .param("gran", f.granularity()).param("asOf", f.asOf()).param("by", currentUser.requireId()).param("at", Timestamp.from(clock.now())).update();
        var baselineId = jdbc.sql("SELECT id FROM rpt.cash_forecast_baseline WHERE public_id = :id").param("id", id).query(Long.class).single();
        for (var fund : f.funds()) {
            for (var p : fund.periods()) {
                jdbc.sql("""
                        INSERT INTO rpt.cash_forecast_baseline_period (baseline_id, fund_code, period_no, period_from, period_to, opening, receipts, payments, closing)
                        VALUES (:b, :fund, :no, :from, :to, :opening, :receipts, :payments, :closing)""").param("b", baselineId).param("fund", fund.fundCode())
                        .param("no", p.no()).param("from", p.from()).param("to", p.to()).param("opening", p.opening()).param("receipts", p.receipts())
                        .param("payments", p.payments()).param("closing", p.closing()).update();
            }
        }
        audit.record(AuditEntry.of("financialreporting", "cash-forecast", "BASELINE_SAVED").object("Forecast baseline", name.trim())
                .after(Map.of("granularity", f.granularity(), "years", years, "scenario", f.scenario() == null ? "" : f.scenario().name())).build());
        return baselines().stream().filter(b -> b.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<Baseline> baselines() {
        access.require(AccomplishmentReport.READ);
        var names = new HashMap<Long, String>();
        return jdbc.sql("""
                SELECT b.public_id, b.name, s.name, b.fund_code, b.granularity, b.as_of, b.saved_by, b.saved_at,
                       (SELECT COUNT(DISTINCT p.period_no) FROM rpt.cash_forecast_baseline_period p WHERE p.baseline_id = b.id)
                FROM rpt.cash_forecast_baseline b LEFT JOIN rpt.cash_forecast_scenario s ON s.id = b.scenario_id
                ORDER BY b.saved_at DESC, b.id DESC""")
                .query((rs, n) -> new Baseline(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getObject(6, LocalDate.class), names.computeIfAbsent(rs.getLong(7), k -> users.find(k).map(UserDirectory.UserRef::displayName)
                                .orElse("user " + k)), rs.getObject(8, LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getInt(9))).list();
    }

    /**
     * One period of a baseline against what happened. {@code status}: ACTUAL (the period has ended), TO_DATE (it is
     * running: actuals so far) or FUTURE (no actuals yet).
     */
    record VarianceRow(int no, LocalDate from, LocalDate to, String label, String status, BigDecimal forecastReceipts, BigDecimal actualReceipts,
            BigDecimal receiptsVariance, BigDecimal receiptsVariancePct, BigDecimal forecastPayments, BigDecimal actualPayments,
            BigDecimal paymentsVariance, BigDecimal paymentsVariancePct, BigDecimal forecastClosing, BigDecimal actualClosing, BigDecimal closingVariance) {
    }

    record FundVariance(String fundCode, List<VarianceRow> periods, BigDecimal forecastReceipts, BigDecimal actualReceipts, BigDecimal forecastPayments,
            BigDecimal actualPayments) {
    }

    record Variance(Baseline baseline, LocalDate asOf, List<FundVariance> funds) {
    }

    /**
     * Actual versus forecast for a baseline: for each period begun, the receipts and payments posted to the fund's bank
     * accounts (direct method: what the other lines of each journal brought in or took out; transfers between the fund's
     * own bank accounts do not count) and the book balance at its end (or today), against what the baseline expected.
     */
    @Transactional(readOnly = true)
    public Variance variance(UUID baselineId) {
        access.require(AccomplishmentReport.READ);
        var baseline = baselines().stream().filter(b -> b.id().equals(baselineId)).findFirst().orElseThrow(() -> new Errors.NotFound("Forecast baseline"));
        var span = Span.valueOf(baseline.granularity());
        var today = clock.today();
        var rows = jdbc.sql("""
                SELECT p.fund_code, p.period_no, p.period_from, p.period_to, p.receipts, p.payments, p.closing
                FROM rpt.cash_forecast_baseline_period p JOIN rpt.cash_forecast_baseline b ON b.id = p.baseline_id
                WHERE b.public_id = :id ORDER BY p.fund_code, p.period_no""").param("id", baselineId)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getInt(2), rs.getObject(3, LocalDate.class), rs.getObject(4, LocalDate.class),
                        rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7)}).list();
        var byFund = new TreeMap<String, List<Object[]>>(MultiYearCashForecast::fundOrder);
        rows.forEach(r -> byFund.computeIfAbsent((String) r[0], k -> new ArrayList<>()).add(r));
        var out = new ArrayList<FundVariance>();
        byFund.forEach((fund, list) -> {
            var pairs = new ArrayList<String[]>();
            var seen = new HashSet<String>();
            banks.all().stream().filter(b -> b.fundCode().equals(fund)).forEach(b -> {
                if (seen.add(b.glAccountCode())) {
                    pairs.add(new String[] {b.glAccountCode(), b.fundCode()});
                }
            });
            var cashIds = new HashSet<Long>();
            pairs.forEach(p -> chart.account(p[0], today).ifPresent(a -> cashIds.add(a.id())));
            var periods = new ArrayList<VarianceRow>();
            for (var r : list) {
                var from = (LocalDate) r[2];
                var to = (LocalDate) r[3];
                var fr = (BigDecimal) r[4];
                var fp = (BigDecimal) r[5];
                var fc = (BigDecimal) r[6];
                if (from.isAfter(today)) {
                    periods.add(new VarianceRow((Integer) r[1], from, to, label(from, to, span), "FUTURE", fr, null, null, null, fp, null, null, null, fc, null,
                            null));
                    continue;
                }
                var until = to.isAfter(today) ? today : to;
                var ar = BigDecimal.ZERO;
                var ap = BigDecimal.ZERO;
                for (var flow : ledger.cashFlowsBetween(from, until, fund, cashIds, null)) {
                    if (flow.ytdActivity().signum() > 0) {
                        ar = ar.add(flow.ytdActivity());
                    } else {
                        ap = ap.add(flow.ytdActivity().negate());
                    }
                }
                var ac = BigDecimal.ZERO;
                for (var p : pairs) {
                    ac = ac.add(ledger.bookBalanceAsOf(p[0], p[1], until));
                }
                periods.add(new VarianceRow((Integer) r[1], from, to, label(from, to, span), to.isAfter(today) ? "TO_DATE" : "ACTUAL", fr, ar, ar.subtract(fr),
                        pct(ar.subtract(fr), fr), fp, ap, ap.subtract(fp), pct(ap.subtract(fp), fp), fc, ac, ac.subtract(fc)));
            }
            var begun = periods.stream().filter(p -> !"FUTURE".equals(p.status())).toList();
            out.add(new FundVariance(fund, periods, sum(begun, VarianceRow::forecastReceipts), sum(begun, VarianceRow::actualReceipts),
                    sum(begun, VarianceRow::forecastPayments), sum(begun, VarianceRow::actualPayments)));
        });
        return new Variance(baseline, today, out);
    }

    static BigDecimal pct(BigDecimal variance, BigDecimal forecast) {
        return forecast == null || forecast.signum() == 0 ? null : variance.multiply(BigDecimal.valueOf(100)).divide(forecast.abs(), 2, RoundingMode.HALF_UP);
    }

    private static <T> BigDecimal sum(List<T> rows, java.util.function.Function<T, BigDecimal> f) {
        return rows.stream().map(f).filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
