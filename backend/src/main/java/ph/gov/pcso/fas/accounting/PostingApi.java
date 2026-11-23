package ph.gov.pcso.fas.accounting;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The only way anything reaches the general ledger (G §3-§4). Subledgers (cash, AP, AR, revenue allocation,
 * inventory, property) call {@link #post} inside the transaction that finalizes their document, so the document and
 * its journal commit together or not at all (TOR 1.5, 2.1.5: real-time posting from subsidiary ledgers).
 *
 * <p>Posting is idempotent on {@code idempotencyKey} (and on source type + ref + event): a retry returns the journal
 * already posted instead of posting twice (G §1 P5).
 */
public interface PostingApi {

    /**
     * @param foreign for a line in a foreign currency: the foreign amount and the approved rate the PHP debit/credit
     *                was computed with (null for PHP lines)
     */
    record Line(String accountCode, String fundCode, UUID orgUnitId, BigDecimal debit, BigDecimal credit,
            String description, String subledgerType, String subledgerRef, Foreign foreign) {

        public Line(String accountCode, String fundCode, UUID orgUnitId, BigDecimal debit, BigDecimal credit,
                String description, String subledgerType, String subledgerRef) {
            this(accountCode, fundCode, orgUnitId, debit, credit, description, subledgerType, subledgerRef, null);
        }
    }

    /** A foreign amount (one side, or both zero on a revaluation line) and the PHP per unit rate used. */
    record Foreign(String currency, BigDecimal debit, BigDecimal credit, BigDecimal rate) {
    }

    /**
     * @param sourceType e.g. {@code DISBURSEMENT_VOUCHER}; with {@code sourceRef} and {@code event} it links the
     *                   journal to the document for drill-down
     * @param adjustment post to the fiscal year's adjustment period instead of the regular period of {@code postingDate}
     */
    record PostingRequest(String sourceModule, String sourceType, String sourceRef, String event, String idempotencyKey,
            LocalDate documentDate, LocalDate postingDate, boolean adjustment, String description, List<Line> lines) {
    }

    record Posted(UUID journalId, String journalNo, boolean alreadyPosted) {
    }

    /** Posts a system journal whose approval is the approval of its source document (G §2, INHERIT policy). */
    Posted post(PostingRequest request);

    /** Posts the reversal of a posted journal (Dr/Cr swapped) dated {@code reversalDate}; returns the new journal. */
    Posted reverse(UUID journalId, LocalDate reversalDate, String reason, String sourceModule);

    /** The number of a journal, for printing on its source document (e.g. Box E of the Disbursement Voucher); empty while unposted. */
    default java.util.Optional<String> journalNo(UUID journalId) {
        return java.util.Optional.empty();
    }
}
