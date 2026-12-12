package ph.gov.pcso.fas.imports;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Published API of the upload pipeline for other modules (increment 100): an interface connector (the CSIS, HRIS or
 * lottery sales feed) hands over a batch of rows of an upload type, exactly as a system client posting an API batch
 * would ({@code POST /api/v1/imports/batches}). The batch is validated by the type's own rules, kept in the upload
 * history with the client's idempotency key, and written only after another person approves it. The current user is
 * the uploader.
 */
public interface BatchIngestion {

    /**
     * @param type     the upload type, e.g. SALES or JOURNALS
     * @param batchRef the sender's reference (becomes the file name)
     * @param rows     template column name to value
     * @param submit   send a batch whose rows are all valid for approval at once
     */
    record Batch(String type, String batchRef, List<Map<String, String>> rows, boolean submit) {
    }

    /** One row's outcome: VALID, INVALID or DUPLICATE, with the reasons. */
    record RowOutcome(int rowNo, String status, List<String> errors) {
    }

    /**
     * The upload job the batch became. {@code status}: VALIDATED, HAS_ERRORS, FILE_REJECTED, PENDING_APPROVAL, COMMITTED,
     * REJECTED or CANCELLED; {@code replayed}: the same batch was posted earlier under the same key.
     */
    record Outcome(UUID jobId, String status, int totalRows, int validRows, int invalidRows, int duplicateRows, List<String> fileErrors,
            List<RowOutcome> rows, boolean replayed, BigDecimal controlTotal) {
    }

    /**
     * Posts the batch under the idempotency key; the row count and the control total are declared from the rows
     * themselves (the sender's control figures are checked by the caller against its own message).
     */
    Outcome ingest(String idempotencyKey, Batch batch);

    /** The job's state now (e.g. after approval), without its rows. */
    Optional<Outcome> status(UUID jobId);
}
