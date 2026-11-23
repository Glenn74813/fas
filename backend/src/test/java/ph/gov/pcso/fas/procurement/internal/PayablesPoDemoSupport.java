package ph.gov.pcso.fas.procurement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Approved purchase orders for the demo's supplier invoices (three-way match): a PR with its own purpose approved,
 * quoted and awarded to one supplier, and its PO approved, through the real two-person steps.
 */
public final class PayablesPoDemoSupport {

    private final ApplicationContext ctx;

    public PayablesPoDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    public UUID approvedPo(long requisitioner, long officer, long approver, String fund, UUID office, String purpose, List<ProcTestSupport.Item> items,
            UUID supplier, List<String> prices, LocalDate expected, String deliveryPlace) {
        var category = ctx.getBean(PrCategories.class).on(ctx.getBean(ph.gov.pcso.fas.shared.time.BusinessClock.class).today()).stream()
                .map(PrCategories.Category::code).filter(c -> c.equals("SERVICES")).findFirst().orElse(null);
        var prId = new ProcTestSupport(ctx).approvedPr(requisitioner, approver, fund, office, category, purpose, expected, items);
        var pr = Actors.as(requisitioner, () -> ctx.getBean(PurchaseRequestService.class).get(prId));
        var canvass = ctx.getBean(CanvassService.class);
        for (int i = 0; i < pr.lines().size(); i++) {
            var line = pr.lines().get(i).id();
            var price = new BigDecimal(prices.get(i));
            Actors.as(officer, () -> canvass.quote(line, new CanvassService.QuoteInput(supplier, price, 7, null)));
            Actors.as(officer, () -> canvass.award(line, supplier, null));
        }
        var orders = ctx.getBean(PurchaseOrderService.class);
        var po = Actors.as(officer, () -> orders.generate(List.of(prId), new PurchaseOrderService.Terms(expected, deliveryPlace, "30 days after acceptance")))
                .get(0);
        Actors.as(officer, () -> orders.submit(po.id(), null));
        new WorkflowFixtures(ctx).approve(PurchaseOrderService.WORKFLOW, po.id(), approver);
        return po.id();
    }
}
