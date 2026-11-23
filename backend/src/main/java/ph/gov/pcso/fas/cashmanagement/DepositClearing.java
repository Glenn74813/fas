package ph.gov.pcso.fas.cashmanagement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Deposits as the bank sees them, for bank reconciliation (TOR 18.4). */
public interface DepositClearing {

    record InTransit(UUID depositId, String depositNo, LocalDate depositDate, BigDecimal amount) {
    }

    /** Deposits dated on or before {@code asOf} that the bank has not yet credited. */
    List<InTransit> inTransit(long bankAccountId, LocalDate asOf);

    /**
     * Clears the uncleared deposit of exactly this amount dated on or before the credit, but only when it is the only
     * one: with two candidates of the same amount the line waits for a person to choose (no silent force-matching).
     */
    Optional<UUID> clear(long bankAccountId, BigDecimal amount, LocalDate creditedOn, UUID lineId);

    void clearById(UUID depositId, long bankAccountId, BigDecimal amount, LocalDate creditedOn, UUID lineId);

    /** Puts the deposit statement line {@code lineId} cleared back in transit; the deposit number, or empty if none. */
    Optional<String> unclear(UUID lineId);
}
