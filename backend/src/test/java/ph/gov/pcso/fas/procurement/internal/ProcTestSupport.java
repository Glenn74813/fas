package ph.gov.pcso.fas.procurement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Procurement actions for the local demo portal and other modules' tests, as the given users. */
public final class ProcTestSupport {

    public record Item(UUID orgUnitId, String accountCode, String itemCode, String description, String unit, String quantity, String unitCost) {
    }

    private final ApplicationContext ctx;
    private final PurchaseRequestService requests;
    private final CanvassService canvass;
    private final PurchaseOrderService orders;

    public ProcTestSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.requests = ctx.getBean(PurchaseRequestService.class);
        this.canvass = ctx.getBean(CanvassService.class);
        this.orders = ctx.getBean(PurchaseOrderService.class);
    }

    /**
     * A PR approved, every line quoted by the supplier at {@code prices} (one per item) and awarded, and one PO for all
     * of it submitted and approved. Returns the PO's ID.
     */
    public UUID approvedPo(long requisitioner, long officer, long approver, String fund, UUID office, List<Item> items, UUID supplier, List<String> prices,
            LocalDate expected) {
        // a category is required once PCSO has approved the list; take the first one
        var category = ctx.getBean(PrCategories.class).on(ctx.getBean(ph.gov.pcso.fas.shared.time.BusinessClock.class).today()).stream()
                .map(PrCategories.Category::code).findFirst().orElse(null);
        var prId = approvedPr(requisitioner, approver, fund, office, category, "Test purchase", null, items);
        var pr = Actors.as(requisitioner, () -> requests.get(prId));
        for (int i = 0; i < pr.lines().size(); i++) {
            var line = pr.lines().get(i).id();
            var price = new BigDecimal(prices.get(i));
            Actors.as(officer, () -> canvass.quote(line, new CanvassService.QuoteInput(supplier, price, null, null)));
            Actors.as(officer, () -> canvass.award(line, supplier, null));
        }
        var po = Actors.as(officer, () -> orders.generate(List.of(prId), new PurchaseOrderService.Terms(expected, null, null))).get(0);
        Actors.as(officer, () -> orders.submit(po.id(), null));
        new WorkflowFixtures(ctx).approve(PurchaseOrderService.WORKFLOW, po.id(), approver);
        return po.id();
    }

    /** A PR drafted and submitted by the requisitioner and approved by the approver; returns its ID. */
    public UUID approvedPr(long requisitioner, long approver, String fund, UUID office, String category, String purpose, LocalDate neededBy,
            List<Item> items) {
        // a catalogued item is requested in its own unit of measure (TOR 22.3.2)
        var catalog = ctx.getBean(ph.gov.pcso.fas.procurement.ItemCatalog.class);
        var lines = items.stream().map(i -> new PurchaseRequestService.LineInput(i.orgUnitId(), i.accountCode(), i.itemCode(), i.description(),
                i.itemCode() == null ? i.unit() : catalog.find(i.itemCode()).map(ph.gov.pcso.fas.procurement.ItemCatalog.CatalogItem::unit).orElse(i.unit()),
                new BigDecimal(i.quantity()), new BigDecimal(i.unitCost()))).toList();
        var pr = Actors.as(requisitioner, () -> requests.save(null, new PurchaseRequestService.PrInput(fund, office, category, purpose, neededBy, lines)));
        Actors.as(requisitioner, () -> requests.submit(pr.id(), null));
        new WorkflowFixtures(ctx).approve(PurchaseRequestService.WORKFLOW, pr.id(), approver);
        return pr.id();
    }

    /** The APP comparison of one office as "item|status|ordered quantity|ordered amount|variance" rows. */
    public java.util.Map<String, List<String>> appComparison(int year, String fund, String officeCode) {
        var c = ctx.getBean(AnnualProcurementPlan.class).compare(year, fund);
        java.util.function.Function<List<AnnualProcurementPlan.Row>, List<String>> rows = l -> l.stream().filter(r -> r.orgUnitCode().equals(officeCode))
                .map(r -> r.itemCode() + "|" + r.status() + "|" + r.orderedQuantity().toPlainString() + "|" + r.orderedAmount().toPlainString() + "|"
                        + r.variance().toPlainString()).toList();
        return java.util.Map.of("planned", rows.apply(c.planned()), "unplanned", rows.apply(c.unplanned()));
    }

    /** PCSO's first PR category when the list is approved, else null. */
    public String firstCategory() {
        return ctx.getBean(PrCategories.class).on(ctx.getBean(ph.gov.pcso.fas.shared.time.BusinessClock.class).today()).stream()
                .map(PrCategories.Category::code).findFirst().orElse(null);
    }

    /** A PR's status and lines (item, quantity, unit cost, account), for other modules' tests. */
    public java.util.List<String> prLines(long user, UUID prId) {
        return Actors.as(user, () -> requests.get(prId)).lines().stream()
                .map(l -> l.itemCode() + "|" + l.quantity().stripTrailingZeros().toPlainString() + "|" + l.unitCost().setScale(2) + "|" + l.accountCode()).toList();
    }
}
