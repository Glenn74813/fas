package ph.gov.pcso.fas.inventory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Accepted deliveries (published API of inventory), for matching supplier invoices against what was received
 * (TOR 13.3, 22.4.9). Each receipt is an accepted IAR line, valued at the PO price; its value was credited to the
 * goods-received suspense account ({@code IAR/SUSPENSE}) and moved the PO line's budget from commitment to actual.
 * Quantities and values are net of approved purchase returns (TOR 22.4.8).
 */
public interface ReceiptApi {

    /**
     * @param iarLineId   identifies the receipt; invoices match against it
     * @param poLineId    the PO line received ({@code PurchaseOrderApi.Line.id})
     * @param quantity    quantity accepted at inspection, less what was returned to the supplier
     * @param amount      value at the PO price, as posted, less the value returned
     * @param orgUnitId   public ID of the office the suspense entry was posted to (the warehouse's for stock, the
     *                    PO line's charged office otherwise)
     * @param stockItem   an item of the item master, taken into stock; otherwise charged to the PO line's account
     */
    record Receipt(long iarLineId, UUID iarId, String iarNo, UUID poId, String poNo, long supplierId, String fundCode, LocalDate deliveryDate,
            String drNo, String siNo, long poLineId, String description, String unit, BigDecimal quantity, BigDecimal unitCost, BigDecimal amount,
            UUID orgUnitId, boolean stockItem) {
    }

    /** Accepted receipts against one PO, oldest first. */
    List<Receipt> accepted(UUID poId);

    /** Every accepted receipt, oldest first (for the received-not-invoiced report). */
    List<Receipt> accepted();

    /**
     * Published, in the approver's transaction, before goods of a receipt are returned to the supplier. A listener
     * that cannot allow it (e.g. the quantity was already invoiced) throws, and the return is not approved.
     */
    record ReturningGoods(UUID poId, long iarLineId, String iarNo, BigDecimal quantity, String returnRef) {
    }
}
