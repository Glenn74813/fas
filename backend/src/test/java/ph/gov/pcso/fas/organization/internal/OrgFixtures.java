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

    /** Requests a new fund; returns the request's ID (approved through the ORG_FUND workflow). */
    public UUID fundRequest(org.springframework.context.ApplicationContext ctx, long actor, String code, String name, String reason) {
        return ph.gov.pcso.fas.support.Actors.as(actor, () -> ctx.getBean(FundRequestService.class).request(new FundRequestService.FundInput(code, name, reason)))
                .id();
    }

    public static String fundWorkflow() {
        return FundRequestService.WORKFLOW;
    }
}
