package ph.gov.pcso.fas.billing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/**
 * The online payments recorded in billing, as the gateway's settlement reconciliation (bank reconciliation) needs them
 * (TOR 1.21): a payment found by the gateway's reference, and the settlement recorded on it once the gateway paid out.
 */
public interface OnlinePaymentRecords {

    /**
     * @param status the link's status (PENDING, PAID, FAILED, EXPIRED, REFUNDED, MISMATCH, REVERSED, WRITTEN_OFF)
     * @param paidAmount what the gateway reported as paid; {@code amount} the bill balance the link asked for
     */
    record OnlinePayment(UUID intentId, String gateway, String providerRef, String status, BigDecimal amount, BigDecimal paidAmount,
            String fundCode, String billNo, LocalDate settledOn) {
    }

    boolean knownGateway(String code);

    Optional<OnlinePayment> byReference(String gateway, String providerRef);

    /** Records that the gateway settled the payment: the date, the fee (MDR) withheld and the net paid out. */
    void settled(UUID intentId, LocalDate settledOn, BigDecimal fee, BigDecimal net, String importJob);
}
