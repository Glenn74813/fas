package ph.gov.pcso.fas.procurement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** The summary of purchase orders for a period, printed through PCSO's approved template. */
@Component
class ProcurementDocuments extends ReportDocuments {

    private final PurchaseOrderService orders;
    private final CnasService certificates;
    private final BusinessClock clock;

    ProcurementDocuments(PurchaseOrderService orders, CnasService certificates, BusinessClock clock) {
        this.orders = orders;
        this.certificates = certificates;
        this.clock = clock;
    }

    /** Readers of the procurement screens see the history of these documents (TOR 1.8); pseudo-types without a workflow show the audit trail. */
    @Override
    public Map<String, String> timelinePermissions() {
        return Map.of("PROC_PR", Proc.READ, "PROC_PO", Proc.READ, "PROC_PO_CANCEL", Proc.READ, "PROC_FRAMEWORK", Proc.READ);
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(new Report("PO_SUMMARY", "Summary of Purchase Orders", "a period, from:to (e.g. 2026-01-01:2026-11-10)",
                List.of("periodLabel", "rows[poNo, date, prNo, supplier, office, amount, status, qtyOrdered, qtyDelivered, delivered, expected]", "count",
                        "total.amount", "total.qtyOrdered", "total.qtyDelivered", "copyLabel", "printedBy", "printedAt"),
                this::summary),
                new Report("CNAS", "Certificate of Non-Availability of Stock (PS-DBM)", "the CNAS's ID",
                        List.of("cnasNo", "date", "aprNo", "aprDate", "prNo", "endUser", "certifiedBy", "remarks",
                                "rows[itemNo, itemCode, description, unit, quantity, remarks]", "count", "copyLabel", "printedBy", "printedAt"),
                        this::cnas));
    }

    /** PCSO's file copy of a CNAS it received from PS-DBM. */
    private Map<String, Object> cnas(Request r) {
        var c = certificates.get(r.id("CNAS"));
        var rows = new ArrayList<Map<String, Object>>();
        for (var l : c.lines()) {
            rows.add(row("itemNo", String.valueOf(l.lineNo()), "itemCode", l.itemCode(), "description", l.description(), "unit", l.unit(),
                    "quantity", qty(l.quantity()), "remarks", l.remarks()));
        }
        var m = new HashMap<String, Object>();
        m.put("cnasNo", c.cnasNo());
        m.put("date", date(c.issuedOn()));
        m.put("aprNo", c.aprNo());
        m.put("aprDate", date(c.aprDate()));
        m.put("prNo", text(c.prNo()));
        m.put("endUser", text(c.endUser()));
        m.put("certifiedBy", text(c.certifiedBy()));
        m.put("remarks", text(c.remarks()));
        m.put("rows", rows);
        m.put("count", String.valueOf(rows.size()));
        return m;
    }

    private Map<String, Object> summary(Request r) {
        var p = r.period();
        var rows = new ArrayList<Map<String, Object>>();
        BigDecimal amount = BigDecimal.ZERO, ordered = BigDecimal.ZERO, delivered = BigDecimal.ZERO;
        for (var po : orders.list(null).stream().filter(o -> o.poDate() != null && !o.poDate().isBefore(p[0]) && !o.poDate().isAfter(p[1]))
                .sorted(Comparator.comparing(PurchaseOrderService.PoView::poDate).thenComparing(o -> o.poNo() == null ? "" : o.poNo())).toList()) {
            var q = sum(po.lines().stream().map(PurchaseOrderService.LineView::quantity).toList());
            var d = sum(po.lines().stream().map(PurchaseOrderService.LineView::deliveredQty).toList());
            var prs = String.join(", ", po.lines().stream().map(PurchaseOrderService.LineView::prNo).filter(s -> s != null).distinct().toList());
            rows.add(row("poNo", po.poNo() == null ? "(draft)" : po.poNo(), "date", date(po.poDate()), "prNo", prs, "supplier", po.supplierName(), "office",
                    po.orgUnitCode(), "amount", amount(po.totalAmount()), "status", words(po.status()), "qtyOrdered", qty(q), "qtyDelivered", qty(d),
                    "delivered", d.signum() == 0 ? "No" : d.compareTo(q) >= 0 ? "Yes" : "Partial", "expected", date(po.expectedDelivery())));
            amount = amount.add(po.totalAmount() == null ? BigDecimal.ZERO : po.totalAmount());
            ordered = ordered.add(q);
            delivered = delivered.add(d);
        }
        var m = new HashMap<String, Object>();
        m.put("periodLabel", periodLabel(p));
        m.put("rows", rows);
        m.put("count", String.valueOf(rows.size()));
        m.put("total", Map.of("amount", amount(amount), "qtyOrdered", qty(ordered), "qtyDelivered", qty(delivered)));
        return m;
    }
}
