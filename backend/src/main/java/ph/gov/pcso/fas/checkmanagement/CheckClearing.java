package ph.gov.pcso.fas.checkmanagement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Checks as the bank sees them, for bank reconciliation (TOR 18.1, 18.4). */
public interface CheckClearing {

    record Outstanding(UUID checkId, String checkNo, LocalDate checkDate, String payeeName, BigDecimal amount, String status) {
    }

    /**
     * A check that moved on a day: {@code issued} when dated that day (cancelled ones excluded), {@code released} when
     * handed to the payee (disbursed) that day, {@code cleared} when a statement line of that day cleared it.
     */
    record DayCheck(UUID checkId, String checkNo, BigDecimal amount, boolean issued, boolean released, boolean cleared) {
    }

    /** The account's checks issued, released or cleared on {@code day} (TOR 18.1, 18.4). */
    List<DayCheck> dayActivity(long bankAccountId, LocalDate day);

    /** Issued checks (prepared to released, not stale or cancelled) dated on or before {@code asOf} and not yet cleared. */
    List<Outstanding> outstanding(long bankAccountId, LocalDate asOf);

    /** Marks the check with this number and amount cleared by statement line {@code lineId}; empty if none matches. */
    Optional<UUID> clear(long bankAccountId, String checkNo, BigDecimal amount, LocalDate clearedOn, UUID lineId);

    /** Manual match of one check (same amount required). */
    void clearById(UUID checkId, long bankAccountId, BigDecimal amount, LocalDate clearedOn, UUID lineId);

    /** Makes the check statement line {@code lineId} cleared outstanding again; the check number, or empty if none. */
    Optional<String> unclear(UUID lineId);
}
