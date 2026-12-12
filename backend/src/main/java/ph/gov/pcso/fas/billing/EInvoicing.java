package ph.gov.pcso.fas.billing;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Electronic invoicing for documents other modules issue (published API of billing): a cashier's receipt becomes an
 * e-invoice as the BIR defines one (RMC 98-2026). It is written in the BIR's structured format and queued for the
 * BIR's Electronic Invoicing System, and it is made available to the payor by a private link (e-mailed when the payor
 * gave an address, and printed on the receipt as a QR code).
 */
public interface EInvoicing {

    /** @param nature the nature of collection; its tax comes from the approved {@code bill.cashier-tax-codes} */
    record Item(String description, String nature, BigDecimal amount) {
    }

    record CashierReceipt(UUID id, String number, LocalDate date, String payorName, String payorTin, String payorAddress, String payorEmail, List<Item> items,
            String paymentMethod, String reference) {
    }

    /**
     * Where a receipt stands as an e-invoice.
     *
     * @param emailStatus NOT_SENT, PENDING, SENT or FAILED
     * @param birStatus   QUEUED, HELD, SENT, ACCEPTED, REJECTED or FAILED
     */
    record Online(String url, String email, String emailStatus, String emailError, Instant sentAt, int viewCount, String birStatus, String birMessage,
            String eisUniqueIds) {
    }

    /** Queues the receipt for the BIR and makes it available to the payor, in the caller's transaction. */
    void issued(CashierReceipt receipt);

    /** The receipt was cancelled: the BIR is told and the payor's online copy says so. */
    void cancelled(UUID receiptId, String reason);

    /** E-mails the payor the receipt's link, to {@code email} or the address on record. */
    void send(UUID receiptId, String email);

    Optional<Online> online(UUID receiptId);

    /**
     * What the BIR requires on the printed receipt beyond the cashier's own data: {@code sellerName}, {@code sellerAddress},
     * {@code sellerTin}, {@code ptiNumber}, {@code vatableSales}, {@code vatAmount}, {@code vatExemptSales},
     * {@code zeroRatedSales} (formatted amounts, blank when zero), {@code viewUrl} and {@code qrImage} (a PNG data URI).
     */
    Map<String, Object> printFields(UUID receiptId, LocalDate date);
}
