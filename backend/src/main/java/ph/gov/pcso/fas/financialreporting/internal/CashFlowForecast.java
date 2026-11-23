package ph.gov.pcso.fas.financialreporting.internal;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.TreeSet;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.reporting.CashForecastSource;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Multi-period cash-flow forecast per fund (MP-6.2-10; TOR 15.1). It starts from the book balance of the fund's open
 * bank accounts and adds, period by period, the receipts expected (open orders of payment, unpaid bills by due date,
 * agents' open receivables) and the payments expected (approved vouchers not yet being paid), as each module reports
 * them through {@link CashForecastSource}. Items already past due fall in the first period. Only open documents are
 * counted: the forecast does not project collections nobody has billed yet.
 */
@Service
class CashFlowForecast {

    enum Granularity { WEEK, MONTH }

    private final List<CashForecastSource> sources;
    private final BankAccountDirectory banks;
    private final LedgerApi ledger;
    private final AccessGuard access;
    private final BusinessClock clock;

    CashFlowForecast(List<CashForecastSource> sources, BankAccountDirectory banks, LedgerApi ledger, AccessGuard access, BusinessClock clock) {
        this.sources = sources;
        this.banks = banks;
        this.ledger = ledger;
        this.access = access;
        this.clock = clock;
    }

    record Bucket(LocalDate from, LocalDate to, BigDecimal opening, BigDecimal receipts, BigDecimal payments, BigDecimal closing) {
    }

    record Item(LocalDate expected, boolean overdue, String direction, String source, String reference, String counterparty, BigDecimal amount) {
    }

    record FundForecast(String fundCode, BigDecimal bankBalance, List<Bucket> periods, BigDecimal receiptsBeyond, BigDecimal paymentsBeyond,
            LocalDate firstShortfall, List<Item> items) {
    }

    record Forecast(LocalDate asOf, String granularity, int periods, List<FundForecast> funds) {
    }

    @Transactional(readOnly = true)
    public Forecast forecast(String fundCode, String granularity, int periods) {
        access.require(AccomplishmentReport.READ);
        Granularity g;
        try {
            g = Granularity.valueOf(granularity == null ? "WEEK" : granularity.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("INVALID_GRANULARITY", "Forecast by WEEK or MONTH");
        }
        if (periods < 1 || periods > 26) {
            throw new Errors.RuleViolation("INVALID_PERIODS", "Forecast 1 to 26 periods ahead");
        }
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(Locale.ROOT);
        var today = clock.today();
        var bounds = bounds(today, g, periods);
        var balances = new TreeMap<String, BigDecimal>();
        for (var b : banks.all()) {
            if (b.active() && (fund == null || b.fundCode().equals(fund))) {
                balances.merge(b.fundCode(), ledger.bookBalance(b.glAccountCode(), b.fundCode()), BigDecimal::add);
            }
        }
        var flows = new ArrayList<CashForecastSource.Flow>();
        sources.forEach(s -> flows.addAll(s.openFlows(fund)));
        var funds = new TreeSet<>(balances.keySet());
        flows.forEach(f -> funds.add(f.fundCode()));
        var out = new ArrayList<FundForecast>();
        for (var code : funds) {
            var mine = flows.stream().filter(f -> f.fundCode().equals(code)).sorted(Comparator.comparing(CashForecastSource.Flow::expected)).toList();
            var opening = balances.getOrDefault(code, BigDecimal.ZERO);
            var running = opening;
            LocalDate shortfall = null;
            var buckets = new ArrayList<Bucket>();
            for (int i = 0; i < bounds.size(); i++) {
                var from = bounds.get(i)[0];
                var to = bounds.get(i)[1];
                var first = i == 0;
                var in = sum(mine, f -> f.direction() == CashForecastSource.Direction.IN && (first ? !f.expected().isAfter(to) : !f.expected().isBefore(from)
                        && !f.expected().isAfter(to)));
                var outs = sum(mine, f -> f.direction() == CashForecastSource.Direction.OUT && (first ? !f.expected().isAfter(to) : !f.expected().isBefore(from)
                        && !f.expected().isAfter(to)));
                var start = running;
                running = running.add(in).subtract(outs);
                if (shortfall == null && running.signum() < 0) {
                    shortfall = from;
                }
                buckets.add(new Bucket(from, to, start, in, outs, running));
            }
            var last = bounds.getLast()[1];
            var inBeyond = sum(mine, f -> f.direction() == CashForecastSource.Direction.IN && f.expected().isAfter(last));
            var outBeyond = sum(mine, f -> f.direction() == CashForecastSource.Direction.OUT && f.expected().isAfter(last));
            out.add(new FundForecast(code, opening, buckets, inBeyond, outBeyond, shortfall, mine.stream()
                    .map(f -> new Item(f.expected(), f.expected().isBefore(today), f.direction().name(), f.source(), f.reference(), f.counterparty(), f.amount()))
                    .toList()));
        }
        return new Forecast(today, g.name(), periods, out);
    }

    /** Calendar weeks (Monday to Sunday) or months, the first one starting today. */
    static List<LocalDate[]> bounds(LocalDate today, Granularity g, int periods) {
        var out = new ArrayList<LocalDate[]>();
        var from = today;
        for (int i = 0; i < periods; i++) {
            var to = g == Granularity.WEEK ? from.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)) : from.with(TemporalAdjusters.lastDayOfMonth());
            out.add(new LocalDate[] {from, to});
            from = to.plusDays(1);
        }
        return out;
    }

    private static BigDecimal sum(List<CashForecastSource.Flow> flows, java.util.function.Predicate<CashForecastSource.Flow> p) {
        return flows.stream().filter(p).map(CashForecastSource.Flow::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
