package ph.gov.pcso.fas.organization.internal;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.support.Actors;

/** Test data for other modules' integration tests: org units created without the permission check. */
public final class OrgFixtures {

    private final OrgService org;
    private final TransactionTemplate tx;

    public OrgFixtures(ApplicationContext ctx) {
        this.org = ctx.getBean(OrgService.class);
        this.tx = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
    }

    /** A top-level unit existing from {@code from}; returns its public ID. */
    public UUID unit(long actor, String code, LocalDate from) {
        return child(actor, code, null, from);
    }

    /** A unit under {@code parent} (null = top level). */
    public UUID child(long actor, String code, UUID parent, LocalDate from) {
        return Actors.as(actor, () -> tx.execute(s -> org.createUnchecked(new OrgService.NewUnit(code, code + " (test)",
                parent == null ? "HEAD_OFFICE" : "DEPARTMENT", parent, from, "test fixture"), "ORG_UNIT_CREATED").id()));
    }

    /** A unit of the given type (e.g. AREA, REGION, BRANCH) under {@code parent} (null = top level). */
    public UUID typed(long actor, String code, String type, UUID parent, LocalDate from) {
        return Actors.as(actor, () -> tx.execute(s -> org.createUnchecked(new OrgService.NewUnit(code, code + " (test)", type, parent, from,
                "test fixture"), "ORG_UNIT_CREATED").id()));
    }

    /** A unit of the given type with its own name (for the demo). */
    public UUID named(long actor, String code, String name, String type, UUID parent, LocalDate from) {
        return Actors.as(actor, () -> tx.execute(s -> org.createUnchecked(new OrgService.NewUnit(code, name, type, parent, from,
                "demo structure"), "ORG_UNIT_CREATED").id()));
    }

    /** Reports {@code unit} under {@code value} for a dimension (TOR 1.2), across the structure. */
    public void place(org.springframework.context.ApplicationContext ctx, long actor, UUID unit, String dimension, UUID value, String reason) {
        Actors.as(actor, () -> ctx.getBean(ReportingDimensionService.class).assign(unit, dimension, new ReportingDimensionService.AssignInput(value, reason)));
    }

    /** Reports {@code unit} under {@code value} for a dimension from {@code from} (TOR 1.3: effective-dated placements). */
    public void place(org.springframework.context.ApplicationContext ctx, long actor, UUID unit, String dimension, UUID value, String reason, LocalDate from) {
        Actors.as(actor, () -> ctx.getBean(ReportingDimensionService.class).assign(unit, dimension,
                new ReportingDimensionService.AssignInput(value, reason, from)));
    }

    /** Names {@code successor} to take over {@code unit} from {@code from} (the day after its last), as an org administrator. */
    public void successor(org.springframework.context.ApplicationContext ctx, long actor, UUID unit, UUID successor, LocalDate from, String reason) {
        Actors.as(actor, () -> ctx.getBean(UnitSuccessionService.class).nameSuccessor(unit,
                new UnitSuccessionService.SuccessorInput(successor, from, reason)));
    }

    /** What the closure check says of a unit: whether it can close, what holds it (count by what), its transfer journal. */
    public record Closure(boolean canClose, java.util.Map<String, Long> blockers, UUID transferJournalId) {
    }

    public Closure closure(org.springframework.context.ApplicationContext ctx, long actor, UUID unit, LocalDate lastDay) {
        var c = Actors.as(actor, () -> ctx.getBean(UnitSuccessionService.class).check(unit, lastDay));
        var m = new java.util.LinkedHashMap<String, Long>();
        c.blockers().forEach(b -> m.merge(b.what(), b.count(), Long::sum));
        return new Closure(c.canClose(), m, c.successor() == null ? null : c.successor().transferJournalId());
    }

    /** The code of the unit that succeeded the unit with {@code fromCode}, from the list of successions. */
    public java.util.Optional<String> successorCode(org.springframework.context.ApplicationContext ctx, long actor, String fromCode) {
        return Actors.as(actor, () -> ctx.getBean(UnitSuccessionService.class).list()).stream().filter(v -> v.fromCode().equals(fromCode))
                .map(UnitSuccessionService.SuccessionView::toCode).findFirst();
    }

    /** Closes a unit on {@code lastDay} through the service (refused while it holds anything). */
    public void close(long actor, UUID unit, LocalDate lastDay, String reason) {
        Actors.as(actor, () -> tx.execute(s -> org.close(unit, lastDay, reason)));
    }

    /** Requests a new fund; returns the request's ID (approved through the ORG_FUND workflow). */
    public UUID fundRequest(org.springframework.context.ApplicationContext ctx, long actor, String code, String name, String reason) {
        return ph.gov.pcso.fas.support.Actors.as(actor, () -> ctx.getBean(FundRequestService.class).request(new FundRequestService.FundInput(code, name, reason)))
                .id();
    }

    public static String fundWorkflow() {
        return FundRequestService.WORKFLOW;
    }
}
