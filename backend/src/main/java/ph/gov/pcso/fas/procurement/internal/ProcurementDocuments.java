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
    private final BusinessClock clock;

    ProcurementDocuments(PurchaseOrderService orders, BusinessClock clock) {
        this.orders = orders;
        this.clock = clock;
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
                this::summary));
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
