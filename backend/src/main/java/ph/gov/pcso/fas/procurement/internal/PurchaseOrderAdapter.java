package ph.gov.pcso.fas.procurement.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.procurement.PurchaseOrderApi;
import ph.gov.pcso.fas.shared.error.Errors;

/** Serves approved POs to receiving and records the deliveries it accepts. */
@Component
class PurchaseOrderAdapter implements PurchaseOrderApi {

    private final PurchaseOrderRepository pos;
    private final PurchaseRequestRepository prs;
    private final OrgDirectory org;
    private final AuditTrail audit;

    PurchaseOrderAdapter(PurchaseOrderRepository pos, PurchaseRequestRepository prs, OrgDirectory org, AuditTrail audit) {
        this.pos = pos;
        this.prs = prs;
        this.org = org;
        this.audit = audit;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Order> find(UUID poId) {
        return pos.findByPublicId(poId).map(this::order);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Order> receivable() {
        return pos.receivable().stream().map(this::order).toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void delivered(UUID poId, List<Delivery> deliveries) {
        var po = pos.lockByPublicId(poId).orElseThrow(() -> new Errors.NotFound("Purchase order"));
        if (po.getStatus() != PurchaseOrder.Status.APPROVED && po.getStatus() != PurchaseOrder.Status.PARTIALLY_SERVED) {
            throw new Errors.RuleViolation("PO_NOT_RECEIVABLE", "PO " + po.getPoNo() + " is " + po.getStatus() + "; deliveries cannot be recorded");
        }
        for (var d : deliveries) {
            po.getLines().stream().filter(l -> l.getId() == d.lineId()).findFirst()
                    .orElseThrow(() -> new Errors.NotFound("PO line")).delivered(d.quantity());
        }
        po.refreshServed();
        audit.record(AuditEntry.of(Proc.MODULE, "orders", "PO_DELIVERY_RECORDED").object("PurchaseOrder", po.getPoNo())
                .after(java.util.Map.of("lines", deliveries.size(), "status", po.getStatus().name())).build());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void returned(UUID poId, List<Delivery> returns) {
        var po = pos.lockByPublicId(poId).orElseThrow(() -> new Errors.NotFound("Purchase order"));
        for (var d : returns) {
            po.getLines().stream().filter(l -> l.getId() == d.lineId()).findFirst()
                    .orElseThrow(() -> new Errors.NotFound("PO line")).returned(d.quantity());
        }
        po.refreshServed();
        audit.record(AuditEntry.of(Proc.MODULE, "orders", "PO_GOODS_RETURNED").object("PurchaseOrder", po.getPoNo())
                .after(java.util.Map.of("lines", returns.size(), "status", po.getStatus().name())).build());
    }

    private Order order(PurchaseOrder po) {
        var lines = po.getLines().stream().map(pl -> {
            var pr = prs.findByLineId(pl.getPrLineId()).orElseThrow();
            var l = pr.getLines().stream().filter(x -> x.getId() == pl.getPrLineId()).findFirst().orElseThrow();
            return new Line(pl.getId(), pl.getLineNo(), pr.getPrNo(), l.getItemCode(), pl.getDescription(), pl.getUnit(), pl.getQuantity(), pl.getUnitPrice(),
                    pl.getDeliveredQty(), l.getAccountCode(), org.unit(l.getOrgUnitId()).orElseThrow().publicId(), pl.getBudgetLineId());
        }).toList();
        return new Order(po.getId(), po.getPublicId(), po.getPoNo(), po.getSupplierId(), po.getFundCode(), po.getOrgUnitId(), po.getPoDate(),
                po.getExpectedDelivery(), po.getStatus().name(), lines);
    }
}
