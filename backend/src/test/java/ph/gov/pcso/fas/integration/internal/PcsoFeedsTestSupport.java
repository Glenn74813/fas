package ph.gov.pcso.fas.integration.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Test and demo access to the PCSO system feeds (increment 100) from other packages. */
public final class PcsoFeedsTestSupport {

    public record Run(UUID id, String status, int received, int posted, int rejected, int duplicates, String reconciliation, String note,
            BigDecimal receivedTotal, BigDecimal postedTotal, BigDecimal rejectedTotal, String error) {
    }

    public record Rec(UUID id, String type, String key, String status, String errors, String targetKind, String targetId, String targetState,
            boolean refused, BigDecimal amount) {
    }

    public record Feed(String code, boolean enabled, String sourceKind, String format, String runAs, long openRejected, List<String> missingPermissions,
            LocalDate lastBusinessDate) {
    }

    private PcsoFeedsTestSupport() {
    }

    private static PcsoFeedService service(ApplicationContext ctx) {
        return ctx.getBean(PcsoFeedService.class);
    }

    /** The master data the simulated systems refer to (null: the demo's). */
    public static void profile(ApplicationContext ctx, List<String> outlets, String game, String branch, List<String> hospitals, String office,
            List<String[]> employees) {
        ctx.getBean(SimulatedPcsoSystems.class).profile(outlets == null ? null
                : new SimulatedPcsoSystems.Profile(outlets, game, branch, hospitals, office, employees));
    }

    public static Feed configure(ApplicationContext ctx, long admin, String code, UUID runAs, Boolean enabled, String format, String reason) {
        var v = Actors.as(admin, () -> service(ctx).update(code, new PcsoFeedService.Settings(enabled, null, null, format, null, null, runAs, reason)));
        return feed(v);
    }

    public static Feed feed(ApplicationContext ctx, long user, String code) {
        return feed(Actors.as(user, () -> service(ctx).feed(code)));
    }

    private static Feed feed(PcsoFeedService.FeedView v) {
        return new Feed(v.code(), v.enabled(), v.sourceKind(), v.messageFormat(), v.runAsName(), v.openRejected(), v.missingPermissions(), v.lastBusinessDate());
    }

    public static List<Run> pull(ApplicationContext ctx, long user, String code, LocalDate from, LocalDate to) {
        return Actors.as(user, () -> service(ctx).pull(code, new PcsoFeedService.PullRequest(from, to))).stream().map(PcsoFeedsTestSupport::run).toList();
    }

    public static Run retry(ApplicationContext ctx, long user, String code, List<UUID> ids) {
        return run(Actors.as(user, () -> service(ctx).retry(code, ids)));
    }

    public static void resolve(ApplicationContext ctx, long user, UUID id, String reason) {
        Actors.as(user, () -> service(ctx).resolve(id, reason));
    }

    public static List<Rec> records(ApplicationContext ctx, long user, String code, String status) {
        return Actors.as(user, () -> service(ctx).records(code, status, null, 1000)).stream()
                .map(r -> new Rec(r.id(), r.recordType(), r.sourceKey(), r.status(), r.errors(), r.targetKind(), r.targetRef() == null ? null : targetId(ctx, r.id()),
                        r.targetState(), r.targetRefused(), r.amount()))
                .toList();
    }

    private static String targetId(ApplicationContext ctx, UUID recordId) {
        return ctx.getBean(org.springframework.jdbc.core.simple.JdbcClient.class).sql("SELECT target_id FROM intg.pcso_feed_record WHERE public_id = :id")
                .param("id", recordId).query(String.class).optional().orElse(null);
    }

    /** Runs the scheduled pull now. */
    public static int pullDue(ApplicationContext ctx) {
        return service(ctx).pullDue();
    }

    public static String example(ApplicationContext ctx, long user, String code, LocalDate date, String format) {
        return Actors.as(user, () -> service(ctx).example(code, date, format));
    }

    private static Run run(PcsoFeedService.RunView r) {
        return new Run(r.id(), r.status(), r.receivedCount(), r.postedCount(), r.rejectedCount(), r.duplicateCount(), r.reconciliation(),
                r.reconciliationNote(), r.receivedTotal(), r.postedTotal(), r.rejectedTotal(), r.errorMessage());
    }
}
