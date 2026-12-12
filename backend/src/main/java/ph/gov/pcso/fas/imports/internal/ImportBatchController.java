package ph.gov.pcso.fas.imports.internal;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * API-based ingestion (TOR 4.8): system clients (API key or OAuth client credentials, TOR 27.3.3) post batches of rows,
 * e.g. journal lines ({@code type = JOURNALS}), with an {@code Idempotency-Key} header; the batch is validated by the
 * same engine as an Excel or CSV upload and answered with every row's outcome and reasons. Requests are rate limited
 * like every API call (429 with Retry-After).
 */
@RestController
@RequestMapping("/api/v1/imports/batches")
class ImportBatchController {

    private final ImportBatchService batches;

    ImportBatchController(ImportBatchService batches) {
        this.batches = batches;
    }

    /** Receives a batch: 201 with the new job, or 200 with the first job when the same batch is posted again under its key. */
    @PostMapping
    public ResponseEntity<ImportBatchService.BatchView> ingest(@RequestHeader(name = "Idempotency-Key", required = false) String key,
            @RequestBody ImportBatchService.BatchInput body) {
        var view = batches.ingest(key, body);
        return ResponseEntity.status(view.replayed() ? HttpStatus.OK : HttpStatus.CREATED).body(view);
    }

    /** A batch's job and rows, by the job ID. */
    @GetMapping("/{id}")
    public ImportBatchService.BatchView batch(@PathVariable UUID id) {
        return batches.batch(id);
    }

    /** The caller's batch posted under an idempotency key (to learn its outcome after a lost response). */
    @GetMapping
    public ImportBatchService.BatchView byKey(@RequestParam String idempotencyKey) {
        return batches.byKey(idempotencyKey);
    }
}
