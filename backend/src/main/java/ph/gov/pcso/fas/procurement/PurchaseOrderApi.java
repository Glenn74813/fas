package ph.gov.pcso.fas.procurement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Approved purchase orders for receiving (published API of procurement): what was ordered and what is still to deliver. */
public interface PurchaseOrderApi {

    /**
     * @param itemCode       the PR line's item code (an inventory item when it is in the item master)
     * @param accountCode    the PR line's account, charged for non-stock lines
     * @param chargedOrgUnit public ID of the office whose budget the line charges
     * @param budgetLineId   the budget line the PO amount is committed on
     */
    record Line(long id, int lineNo, String prNo, String itemCode, String description, String unit, BigDecimal quantity, BigDecimal unitPrice,
            BigDecimal delivered, String accountCode, UUID chargedOrgUnit, UUID budgetLineId) {
        public BigDecimal undelivered() {
            return quantity.subtract(delivered);
        }
    }

    record Order(long id, UUID publicId, String poNo, long supplierId, String fundCode, long orgUnitId, LocalDate poDate, LocalDate expectedDelivery,
            String status, List<Line> lines) {
        /** Approved or partially served: goods can still be received. */
        public boolean receivable() {
            return "APPROVED".equals(status) || "PARTIALLY_SERVED".equals(status);
        }
    }

    Optional<Order> find(UUID poId);

    /** Approved POs still awaiting deliveries, for receiving. */
    List<Order> receivable();

    /**
     * Records accepted deliveries on a PO's lines in the caller's transaction (TOR 24.2.6): the PO becomes partially
     * served or served. Refuses quantities above what is still undelivered.
     */
    void delivered(UUID poId, List<Delivery> deliveries);

    /**
     * Records goods returned to the supplier on a PO's lines in the caller's transaction (TOR 22.4.8): they count as
     * undelivered again, and a served PO becomes partially served (or approved) so a replacement can be received.
     */
    void returned(UUID poId, List<Delivery> returns);

    record Delivery(long lineId, BigDecimal quantity) {
    }
}
