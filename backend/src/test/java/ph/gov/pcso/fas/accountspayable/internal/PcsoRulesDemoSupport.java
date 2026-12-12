package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 101, demo portal: the late-delivery penalty of an approved invoice set by the AP clerk as computed and
 * approved by the Department Manager, and what the accounts payable settings screens show (approved or default).
 */
public final class PcsoRulesDemoSupport {

    private final ApplicationContext ctx;

    public PcsoRulesDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /** The clerk proposes the computed penalty of the invoice and the manager approves it; returns the amount. */
    public BigDecimal penalize(long clerk, long manager, UUID invoice) {
        var penalties = ctx.getBean(DeliveryPenaltyService.class);
        var computed = Actors.as(clerk, () -> penalties.assess(invoice)).computation().computed();
        var proposed = Actors.as(clerk, () -> penalties.propose(invoice, computed, null));
        new WorkflowFixtures(ctx).approve(DeliveryPenaltyService.WORKFLOW, proposed.penalty().id(), manager);
        return computed;
    }

    /** The penalty rule's basis as the penalty screens show it. */
    public String penaltyBasis(long user, UUID invoice) {
        return Actors.as(user, () -> ctx.getBean(DeliveryPenaltyService.class).assess(invoice)).computation().basis();
    }

    /** The keys of the Tax settings tab still on their built-in default (none once PCSO's or the demo's versions are approved). */
    public List<String> taxSettingsOnDefault(long user) {
        return Actors.as(user, () -> ctx.getBean(TaxComplianceController.class).settings()).stream().filter(TaxComplianceController.SettingView::legalDefault)
                .map(TaxComplianceController.SettingView::key).toList();
    }

    /** The kinds of claim in force today and whether they are an approved list (not the built-in COA one). */
    public List<String> claimTypeCodes() {
        var types = ctx.getBean(ClaimTypes.class);
        var today = ctx.getBean(ph.gov.pcso.fas.shared.time.BusinessClock.class).today();
        return types.approvedOn(today) ? types.on(today).stream().map(ClaimTypes.ClaimType::code).toList() : List.of();
    }
}
