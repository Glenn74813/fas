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
     * @param segments values of the administrator-defined segments, checked against their lists and the account's
     *                 rules (null or empty when none)
     */
    record Line(String accountCode, String fundCode, UUID orgUnitId, BigDecimal debit, BigDecimal credit,
            String description, String subledgerType, String subledgerRef, Foreign foreign, java.util.Map<String, String> segments) {

        public Line(String accountCode, String fundCode, UUID orgUnitId, BigDecimal debit, BigDecimal credit,
                String description, String subledgerType, String subledgerRef) {
            this(accountCode, fundCode, orgUnitId, debit, credit, description, subledgerType, subledgerRef, null, null);
        }

        public Line(String accountCode, String fundCode, UUID orgUnitId, BigDecimal debit, BigDecimal credit,
                String description, String subledgerType, String subledgerRef, Foreign foreign) {
            this(accountCode, fundCode, orgUnitId, debit, credit, description, subledgerType, subledgerRef, foreign, null);
        }

        /** This line with administrator-defined segment values (segment code to value code; TOR 3.1, 3.6). */
        public Line withSegments(java.util.Map<String, String> values) {
            return new Line(accountCode, fundCode, orgUnitId, debit, credit, description, subledgerType, subledgerRef, foreign, values);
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
            LocalDate documentDate, LocalDate postingDate, boolean adjustment, String description, List<Line> lines,
            SourceApproval sourceApproval) {

        public PostingRequest(String sourceModule, String sourceType, String sourceRef, String event, String idempotencyKey,
                LocalDate documentDate, LocalDate postingDate, boolean adjustment, String description, List<Line> lines) {
            this(sourceModule, sourceType, sourceRef, event, idempotencyKey, documentDate, postingDate, adjustment, description, lines, null);
        }

        /** This request carrying who prepared and who approved the source document, and when (TOR 1.7). */
        public PostingRequest approvedBy(Long preparedBy, java.time.Instant preparedAt, Long approvedBy, java.time.Instant approvedAt) {
            return new PostingRequest(sourceModule, sourceType, sourceRef, event, idempotencyKey, documentDate, postingDate, adjustment, description,
                    lines, new SourceApproval(preparedBy, preparedAt, approvedBy, approvedAt));
        }
    }

    /**
     * Who prepared and who approved the source document and when (TOR 1.7): the journal keeps them beside the user whose
     * action posted it, so the JEV and the ledger name the document's own preparer and approver. Any part may be null
     * (a document without an approval step names only its preparer).
     */
    record SourceApproval(Long preparedBy, java.time.Instant preparedAt, Long approvedBy, java.time.Instant approvedAt) {
    }

    record Posted(UUID journalId, String journalNo, boolean alreadyPosted) {
    }

    /** Posts a system journal whose approval is the approval of its source document (G §2, INHERIT policy). */
    Posted post(PostingRequest request);

    /** Posts the reversal of a posted journal (Dr/Cr swapped) dated {@code reversalDate}; returns the new journal. */
    Posted reverse(UUID journalId, LocalDate reversalDate, String reason, String sourceModule);

    /** A posted journal's number and when it was posted, for the "posted on" column of a module's list (TOR 1.8). */
    record PostedRef(UUID journalId, String journalNo, java.time.Instant postedAt) {
    }

    /** The posted journals among {@code journalIds} (unposted and unknown ones are left out), in one lookup. */
    default java.util.Map<UUID, PostedRef> posted(java.util.Collection<UUID> journalIds) {
        return java.util.Map.of();
    }

    /** The number of a journal, for printing on its source document (e.g. Box E of the Disbursement Voucher); empty while unposted. */
    default java.util.Optional<String> journalNo(UUID journalId) {
        return java.util.Optional.empty();
    }
}
