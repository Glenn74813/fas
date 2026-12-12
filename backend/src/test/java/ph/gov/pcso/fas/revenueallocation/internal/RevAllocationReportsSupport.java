package ph.gov.pcso.fas.revenueallocation.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Test and demo access to the revenue allocation reports and actions of TOR 19.3, 19.9, 19.10 and 19.11. */
public final class RevAllocationReportsSupport {

    /** One row of the allocation or the fund distribution, flattened for assertions. */
    public record Line(String period, String branchCode, String fundCode, String part, BigDecimal amount) {
    }

    public record Distribution(List<Line> rows, boolean balanced) {
    }

    public record Span(LocalDate effectiveFrom, LocalDate effectiveTo, boolean defaultRatios, BigDecimal totalRate, String proposedBy, String approvedBy) {
    }

    public record Booking(int prizes, BigDecimal amount, UUID journalId) {
    }

    private final ApplicationContext ctx;

    public RevAllocationReportsSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    public List<Line> allocation(long actor, LocalDate from, LocalDate to, String period) {
        return Actors.as(actor, () -> ctx.getBean(SalesService.class).allocation(from, to, "BRANCH", null,
                ph.gov.pcso.fas.organization.ReportingDimensions.By.ALL, period).rows().stream()
                .map(r -> new Line(r.period(), r.branchCode(), r.fundCode(), r.category(), r.gross())).toList());
    }

    public Distribution distribution(long actor, LocalDate from, LocalDate to, String period) {
        return Actors.as(actor, () -> {
            var r = ctx.getBean(FundDistribution.class).report(from, to, "BRANCH", period);
            return new Distribution(r.rows().stream().map(x -> new Line(x.period(), x.branchCode(), x.fundCode(), x.partCode(), x.amount())).toList(),
                    r.balanced());
        });
    }

    public String distributionCsv(long actor, LocalDate from, LocalDate to) {
        return Actors.as(actor, () -> new String(ctx.getBean(FundDistribution.class).csv(from, to, "BRANCH", "DAY"), java.nio.charset.StandardCharsets.UTF_8));
    }

    public List<Span> ratioHistory(long actor, String gameCode) {
        return Actors.as(actor, () -> {
            var id = ctx.getBean(GameService.class).list().stream().filter(g -> g.code().equals(gameCode)).findFirst().orElseThrow().id();
            return ctx.getBean(RatioHistory.class).history(id).spans().stream().map(s -> new Span(s.effectiveFrom(), s.effectiveTo(), s.defaultRatios(),
                    s.shares().stream().map(GameService.ShareView::rate).reduce(BigDecimal.ZERO, BigDecimal::add), s.proposedBy(), s.approvedBy())).toList();
        });
    }

    public Booking bookForfeitures(long actor, LocalDate asOf) {
        return Actors.as(actor, () -> {
            var b = ctx.getBean(ForfeitureBooking.class).book(asOf);
            return new Booking(b.prizes(), b.amount(), b.journalId());
        });
    }

    /** Prize reference to the date its forfeiture was booked (null while not booked), for the forfeitures as of the date. */
    public java.util.Map<String, LocalDate> forfeitureBookings(long actor, LocalDate asOf) {
        return Actors.as(actor, () -> {
            var m = new java.util.HashMap<String, LocalDate>();
            ctx.getBean(ForfeitureService.class).report(asOf).forfeited().forEach(f -> m.put(f.prizeRef(), f.bookedOn()));
            return m;
        });
    }

    /** The placeholders' problems under their own validators (each must have none). */
    public java.util.Map<String, List<String>> placeholderProblems() {
        var m = new java.util.TreeMap<String, List<String>>();
        var validators = ctx.getBeansOfType(ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator.class).values();
        ctx.getBean(RevenuePlaceholders.class).placeholders().forEach((k, p) -> m.put(k, validators.stream().filter(v -> v.supports(k))
                .flatMap(v -> v.validate(k, p.value()).stream()).toList()));
        return m;
    }

    public static String placeholder(String key) {
        return new RevenuePlaceholders().placeholders().get(key).value();
    }
}
