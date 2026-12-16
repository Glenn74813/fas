package ph.gov.pcso.fas.revenueallocation.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Revenue allocation actions for other modules' integration tests, as the given user. */
public final class RevTestSupport {

    public record Summary(Map<String, BigDecimal> grossByFund, boolean balanced, BigDecimal sourceGross, BigDecimal allocatedNet,
            List<String> areaCodes) {
    }

    private final GameService games;
    private final SalesService sales;
    private final ForfeitureService forfeitures;
    private final ApplicationContext ctx;

    public RevTestSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.games = ctx.getBean(GameService.class);
        this.sales = ctx.getBean(SalesService.class);
        this.forfeitures = ctx.getBean(ForfeitureService.class);
    }

    /** Forfeited prizes as of the date: prize reference to amount. */
    public Map<String, BigDecimal> forfeitures(long actor, LocalDate asOf) {
        return Actors.as(actor, () -> forfeitures.report(asOf).forfeited().stream()
                .collect(java.util.stream.Collectors.toMap(ForfeitureService.ForfeitedPrize::prizeRef, ForfeitureService.ForfeitedPrize::amount)));
    }

    /** Creates the game unless it already exists. */
    public void game(long actor, String code) {
        Actors.as(actor, () -> {
            if (games.list().stream().noneMatch(g -> g.code().equals(code))) {
                games.create(code, "Test game " + code, "TEST");
            }
        });
    }

    public int recognize(long actor, LocalDate upTo) {
        return Actors.as(actor, () -> sales.recognizeAdvance(upTo).lines());
    }

    /** One run of the evening advance-sales job, as the scheduler runs it (no user); the lines it recognized, -1 if it failed. */
    public int recognizeByJob() {
        var r = ctx.getBean(AdvanceRecognitionJob.class).run();
        return r == null ? -1 : r.lines();
    }

    public Summary allocation(long actor, LocalDate from, LocalDate to, String level) {
        return Actors.as(actor, () -> {
            var r = sales.allocation(from, to, level, null);
            return new Summary(r.grossByFund(), r.reconciliation().balanced(), r.reconciliation().sourceGross(), r.reconciliation().allocatedNet(),
                    r.rows().stream().map(SalesService.AllocationRow::areaCode).distinct().toList());
        });
    }

    public List<String> advanceStatuses(long actor, LocalDate from, LocalDate to) {
        return Actors.as(actor, () -> sales.advanceSales(from, to).stream().map(SalesService.AdvanceRow::status).toList());
    }

    /** A recalculation preview: lines changed and agencies that block it. */
    public record ReallocationPreview(int lines, int changedLines, List<String> blockedAgencies) {
    }

    public ReallocationPreview previewReallocation(long actor, String game, LocalDate date) {
        return Actors.as(actor, () -> {
            var p = ctx.getBean(ReallocationService.class).preview(game, date);
            return new ReallocationPreview(p.lines(), p.changedLines(), p.blockedAgencies());
        });
    }

    /** Requests a recalculation; returns its ID (the workflow document reference). */
    public java.util.UUID requestReallocation(long actor, String game, LocalDate date, LocalDate posting, String reason) {
        return Actors.as(actor, () -> ctx.getBean(ReallocationService.class).request(new ReallocationService.RequestInput(game, date, posting, reason)).id());
    }

    /** Status, journal and the PRIZE fund's old and new gross of a recalculation. */
    public record ReallocationState(String status, java.util.UUID journalId, BigDecimal prizeOldGross, BigDecimal prizeNewGross) {
    }

    public ReallocationState reallocation(long actor, java.util.UUID id) {
        return Actors.as(actor, () -> {
            var v = ctx.getBean(ReallocationService.class).get(id);
            var prize = v.changes().stream().filter(c -> c.fundCode().equals("PRIZE")).findFirst().orElseThrow();
            return new ReallocationState(v.status(), v.journalId(), prize.oldGross(), prize.newGross());
        });
    }

    public static String reallocationWorkflow() {
        return ReallocationService.WORKFLOW;
    }
}
