package ph.gov.pcso.fas.procurement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Procurement steps one at a time for the local demo portal, so its records can stop at any status (draft, waiting
 * for approval, approved, canvassed, ordered). Each step runs as the given user; approvals go through the workflow.
 */
public final class ProcDemoSupport {

    /** The reason given when a demo document goes past a SOFT budget warning. */
    private static final String BUDGET_ACK = "Demo: charged to the office's approved supplies budget";

    private final ApplicationContext ctx;
    private final PurchaseRequestService requests;
    private final CanvassService canvass;
    private final PurchaseOrderService orders;
    private final FrameworkService frameworks;

    public ProcDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.requests = ctx.getBean(PurchaseRequestService.class);
        this.canvass = ctx.getBean(CanvassService.class);
        this.orders = ctx.getBean(PurchaseOrderService.class);
        this.frameworks = ctx.getBean(FrameworkService.class);
    }

    // --- purchase requests ---

    /** A draft PR; catalogued items are requested in their own unit. Returns its ID. */
    public UUID draftPr(long requisitioner, String fund, UUID office, String category, String purpose, LocalDate neededBy, List<ProcTestSupport.Item> items) {
        var catalog = ctx.getBean(ph.gov.pcso.fas.procurement.ItemCatalog.class);
        var lines = items.stream().map(i -> new PurchaseRequestService.LineInput(i.orgUnitId(), i.accountCode(), i.itemCode(), i.description(),
                i.itemCode() == null ? i.unit() : catalog.find(i.itemCode()).map(ph.gov.pcso.fas.procurement.ItemCatalog.CatalogItem::unit).orElse(i.unit()),
                new BigDecimal(i.quantity()), new BigDecimal(i.unitCost()))).toList();
        return Actors.as(requisitioner, () -> requests.save(null, new PurchaseRequestService.PrInput(fund, office, category, purpose, neededBy, lines))).id();
    }

    public void submitPr(long requisitioner, UUID prId) {
        Actors.as(requisitioner, () -> requests.submit(prId, BUDGET_ACK));
    }

    public void approvePr(UUID prId, long approver) {
        new WorkflowFixtures(ctx).approve(PurchaseRequestService.WORKFLOW, prId, approver);
    }

    public void rejectPr(UUID prId, long approver, String reason) {
        new WorkflowFixtures(ctx).reject(PurchaseRequestService.WORKFLOW, prId, approver, reason);
    }

    /** The IDs of the PR's lines, in line order. */
    public List<UUID> prLines(long user, UUID prId) {
        return Actors.as(user, () -> requests.get(prId)).lines().stream().map(PurchaseRequestService.LineView::id).toList();
    }

    // --- CNAS ---

    /** A Certificate of Non-Availability of Stock from PS-DBM for all the PR's lines; returns its ID. */
    public UUID cnas(long officer, UUID prId, String cnasNo, LocalDate issuedOn, String aprNo, LocalDate aprDate, String certifiedBy) {
        var lines = prLines(officer, prId).stream().map(l -> new CnasService.LineInput(l, null, null)).toList();
        return Actors.as(officer, () -> ctx.getBean(CnasService.class).record(new CnasService.CnasInput(prId, cnasNo, issuedOn, aprNo, aprDate, certifiedBy,
                null, lines))).id();
    }

    /** A CNAS for the PR's first line only, with the given quantity; returns its ID. */
    public UUID cnasFirstLine(long officer, UUID prId, String cnasNo, LocalDate on, String aprNo, BigDecimal quantity) {
        var line = prLines(officer, prId).get(0);
        return Actors.as(officer, () -> ctx.getBean(CnasService.class).record(new CnasService.CnasInput(prId, cnasNo, on, aprNo, on, null, null,
                List.of(new CnasService.LineInput(line, quantity, null))))).id();
    }

    // --- canvass and award ---

    public void quote(long officer, UUID prLineId, UUID supplier, String unitPrice, Integer deliveryDays) {
        Actors.as(officer, () -> canvass.quote(prLineId, new CanvassService.QuoteInput(supplier, new BigDecimal(unitPrice), deliveryDays, null)));
    }

    public void award(long officer, UUID prLineId, UUID supplier, String reason) {
        Actors.as(officer, () -> canvass.award(prLineId, supplier, reason));
    }

    // --- purchase orders ---

    /** Draft POs (one per awarded supplier) for what is left on the PR; returns their IDs. */
    public List<UUID> draftPos(long officer, UUID prId, LocalDate expected, String deliveryPlace) {
        return Actors.as(officer, () -> orders.generate(List.of(prId), new PurchaseOrderService.Terms(expected, deliveryPlace, "30 days after acceptance")))
                .stream().map(PurchaseOrderService.PoView::id).toList();
    }

    public void submitPo(long officer, UUID poId) {
        Actors.as(officer, () -> orders.submit(poId, BUDGET_ACK));
    }

    public void approvePo(UUID poId, long approver) {
        new WorkflowFixtures(ctx).approve(PurchaseOrderService.WORKFLOW, poId, approver);
    }

    // --- framework agreements ---

    /** One agreed item: code (may be null), description, unit, unit price, maximum quantity (may be null). */
    public record AgreedItem(String itemCode, String description, String unit, String unitPrice, String maxQuantity) {
    }

    /** A draft framework agreement; returns its ID. */
    public UUID draftFramework(long officer, String reference, String title, UUID supplier, LocalDate start, LocalDate end, String ceiling,
            List<AgreedItem> items) {
        return Actors.as(officer, () -> frameworks.create(new FrameworkService.AgreementInput(reference, title, supplier, start, end, new BigDecimal(ceiling),
                items.stream().map(i -> new FrameworkService.ItemInput(i.itemCode(), i.description(), i.unit(), new BigDecimal(i.unitPrice()),
                        i.maxQuantity() == null ? null : new BigDecimal(i.maxQuantity()))).toList()))).id();
    }

    public void submitFramework(long officer, UUID agreementId) {
        Actors.as(officer, () -> frameworks.submit(agreementId));
    }

    public void approveFramework(UUID agreementId, long approver) {
        new WorkflowFixtures(ctx).approve(FrameworkService.WORKFLOW, agreementId, approver);
    }

    public void terminateFramework(long officer, UUID agreementId, String reason) {
        Actors.as(officer, () -> frameworks.terminate(agreementId, reason));
    }

    /** Awards an approved PR line against the agreement's first item (a call-off at the agreed price). */
    public void callOff(long officer, UUID agreementId, UUID prLineId) {
        var item = Actors.as(officer, () -> frameworks.get(agreementId)).items().get(0).id();
        Actors.as(officer, () -> frameworks.callOff(agreementId, item, prLineId));
    }
}
