package ph.gov.pcso.fas.systemconfiguration;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

/**
 * Official document numbers (journal, voucher, invoice, receipt, PR, PO, IAR, PAR/ICS …). See G §7.
 *
 * <p>Numbers are allocated inside the caller's transaction: if the document fails to save, the number is not
 * consumed, so series stay gap-free (TOR 26.3.3.3). Once committed a number is never reused; a cancelled document
 * keeps its number as VOID with a reason (TOR 26.3.3.4).
 */
public interface NumberingApi {

    record Allocation(UUID id, String seriesCode, String scopeKey, long sequence, String number) {
    }

    /**
     * @param scope values for the series' scope dimensions, e.g. {@code {"FUND": "CHARITY"}}; it may carry more values
     *              than the series uses (PCSO decides each series' dimensions), and only the series' own are used
     * @param documentRef the owning document's public ID, for traceability
     */
    Allocation allocate(String seriesCode, Map<String, String> scope, LocalDate businessDate, String documentType,
            String documentRef);

    void voidNumber(UUID allocationId, String reason);
}
