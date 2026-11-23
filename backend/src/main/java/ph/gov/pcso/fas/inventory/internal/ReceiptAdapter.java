package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.inventory.ReceiptApi;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.procurement.PurchaseOrderApi;

/** Serves accepted IAR lines to accounts payable for the three-way match. */
@Component
class ReceiptAdapter implements ReceiptApi {

    private final IarRepository iars;
    private final WarehouseRepository warehouses;
    private final PurchaseOrderApi orders;
    private final OrgDirectory org;
    private final StockDocumentRepository docs;

    ReceiptAdapter(IarRepository iars, WarehouseRepository warehouses, PurchaseOrderApi orders, OrgDirectory org, StockDocumentRepository docs) {
        this.iars = iars;
        this.docs = docs;
        this.warehouses = warehouses;
        this.orders = orders;
        this.org = org;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Receipt> accepted(UUID poId) {
        return receipts(iars.findByPoIdAndStatusIn(poId, List.of(Iar.Status.ACCEPTED)).stream(), returned(poId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Receipt> accepted() {
        return receipts(iars.findByStatus(Iar.Status.ACCEPTED).stream(), returned(null));
    }

    /** Approved purchase returns per IAR line: quantity and value. */
    private Map<Long, BigDecimal[]> returned(UUID poId) {
        var out = new HashMap<Long, BigDecimal[]>();
        for (var r : docs.returned(poId)) {
            out.put((Long) r[0], new BigDecimal[] {(BigDecimal) r[1], (BigDecimal) r[2]});
        }
        return out;
    }

    private List<Receipt> receipts(Stream<Iar> accepted, Map<Long, BigDecimal[]> returned) {
        var pos = new HashMap<UUID, PurchaseOrderApi.Order>();
        var units = new HashMap<Long, UUID>();
        return accepted.sorted(Comparator.comparing(Iar::getDeliveryDate).thenComparing(Iar::getId))
                .flatMap(i -> i.getLines().stream().filter(l -> net(l, returned)[0].signum() > 0).map(l -> {
                    // the same office as the acceptance entry (ReceivingService.accept)
                    UUID unit = l.getItemId() != null
                            ? units.computeIfAbsent(i.getWarehouseId(), w -> org.unit(warehouses.findById(w).orElseThrow().getOrgUnitId()).orElseThrow().publicId())
                            : pos.computeIfAbsent(i.getPoId(), p -> orders.find(p).orElseThrow()).lines().stream()
                                    .filter(x -> x.id() == l.getPoLineId()).findFirst().orElseThrow().chargedOrgUnit();
                    var net = net(l, returned);
                    return new Receipt(l.getId(), i.getPublicId(), i.getIarNo(), i.getPoId(), i.getPoNo(), i.getSupplierId(), i.getFundCode(),
                            i.getDeliveryDate(), i.getDrNo(), i.getSiNo(), l.getPoLineId(), l.getDescription(), l.getUnit(), net[0],
                            l.getUnitCost(), net[1].setScale(2, java.math.RoundingMode.UNNECESSARY), unit,
                            l.getItemId() != null);
                })).toList();
    }

    private static BigDecimal[] net(IarLine l, Map<Long, BigDecimal[]> returned) {
        var r = returned.get(l.getId());
        return r == null ? new BigDecimal[] {l.getQtyAccepted(), l.getAmount()} : new BigDecimal[] {l.getQtyAccepted().subtract(r[0]), l.getAmount().subtract(r[1])};
    }
}
