package ph.gov.pcso.fas.imports.internal;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;

/**
 * API-based data ingestion (TOR 4.8, 27.3.3): a system client posts a batch of rows as JSON (for example the journal
 * lines of the {@code JOURNALS} type) instead of uploading a file. The batch runs through the very same pipeline as an
 * uploaded Excel or CSV file: the same column checks, row checks, file-level checks (a journal must balance, per fund),
 * control totals, duplicate detection, approval by another person before anything is written, and the read-back after
 * commit. The rows are kept as a CSV attachment of the job, like an upload.
 *
 * <p>Every batch carries the client's {@code Idempotency-Key}: posting the same batch again under the same key returns
 * the first job (nothing is created twice); a different batch under a key already used is refused.
 */
@Service
class ImportBatchService implements ph.gov.pcso.fas.imports.BatchIngestion {

    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:-]{8,100}");

    private final ImportService imports;
    private final JdbcClient jdbc;
    private final AuditTrail audit;

    ImportBatchService(ImportService imports, JdbcClient jdbc, AuditTrail audit) {
        this.imports = imports;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    /**
     * A batch: the import type, the client's own reference for it, the rows (template column name to value), the control
     * figures the client declares (TOR 1.19: the row count, and the control total for financial types) and whether to
     * send a clean batch for approval at once.
     */
    record BatchInput(String type, String batchRef, List<Map<String, String>> rows, Integer declaredRows, BigDecimal declaredTotal,
            BigDecimal declaredHash, Boolean submit) {
    }

    /** The job the batch became, with every row's outcome and reasons ({@code replayed}: an earlier post of the same batch). */
    record BatchView(ImportService.JobView job, String idempotencyKey, boolean replayed, List<ImportService.RowView> rows) {
    }

    @Transactional
    public BatchView ingest(String idempotencyKey, BatchInput in) {
        var key = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (!KEY.matcher(key).matches()) {
            throw new Errors.RuleViolation("IDEMPOTENCY_KEY_REQUIRED",
                    "Send an Idempotency-Key header of 8 to 100 letters, digits, '.', '_', ':' or '-', unique per batch");
        }
        if (in == null || in.type() == null || in.type().isBlank()) {
            throw new Errors.RuleViolation("TYPE_REQUIRED", "Say which kind of records the batch holds (type)");
        }
        var typeCode = in.type().trim().toUpperCase(java.util.Locale.ROOT);
        var type = imports.types().stream().filter(t -> t.code().equals(typeCode)).findFirst()
                .orElseThrow(() -> new Errors.NotFound("Import type " + typeCode));
        if (in.rows() == null || in.rows().isEmpty()) {
            throw new Errors.RuleViolation("ROWS_REQUIRED", "The batch has no rows");
        }
        var columns = type.columns().stream().map(c -> c.name()).toList();
        var unknown = new ArrayList<DomainException.Violation>();
        for (int i = 0; i < in.rows().size(); i++) {
            var row = in.rows().get(i);
            if (row == null) {
                unknown.add(new DomainException.Violation("rows[" + i + "]", "EMPTY_ROW", "Row " + (i + 1) + " is empty"));
                continue;
            }
            for (var k : row.keySet()) {
                if (!columns.contains(k)) {
                    unknown.add(new DomainException.Violation("rows[" + i + "]." + k, "UNKNOWN_FIELD", "Row " + (i + 1) + ": " + k
                            + " is not a field of " + type.name() + "; the fields are " + String.join(", ", columns)));
                }
            }
        }
        if (!unknown.isEmpty()) {
            throw new Errors.RuleViolation("BATCH_INVALID", "The batch has fields the " + type.name() + " template does not have", unknown);
        }
        var csv = csv(columns, in.rows());
        var sha = sha256(csv);
        long caller = RequestContext.current().actorUserId() == null ? -1 : RequestContext.current().actorUserId();
        var earlier = jdbc.sql("SELECT public_id, file_sha256, type_code FROM imp.import_job WHERE uploaded_by = :u AND idempotency_key = :k")
                .param("u", caller).param("k", key).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2).trim(), rs.getString(3)}).optional();
        if (earlier.isPresent()) {
            if (!earlier.get()[1].equalsIgnoreCase(sha) || !earlier.get()[2].equals(typeCode)) {
                throw new Errors.Conflict("IDEMPOTENCY_KEY_REUSED", "Idempotency-Key " + key + " was already used for a different batch");
            }
            var id = UUID.fromString(earlier.get()[0]);
            return new BatchView(imports.job(id), key, true, imports.rows(id, null));
        }
        ImportService.JobView job;
        try {
            job = imports.upload(typeCode, fileName(in.batchRef(), key), new ByteArrayInputStream(csv), in.declaredRows(), in.declaredTotal(),
                    in.declaredHash());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        jdbc.sql("UPDATE imp.import_job SET channel = 'API', idempotency_key = :k WHERE public_id = :id").param("k", key).param("id", job.id()).update();
        audit.record(AuditEntry.of("imports", typeCode, "IMPORT_API_BATCH_RECEIVED").object("ImportJob", job.id()).transactionRef(key)
                .after(Map.of("rows", job.totalRows(), "valid", job.validRows(), "invalid", job.invalidRows(), "status", job.status())).build());
        if (Boolean.TRUE.equals(in.submit()) && "VALIDATED".equals(job.status())) {
            imports.submit(job.id());
        }
        return new BatchView(imports.job(job.id()), key, false, imports.rows(job.id(), null));
    }

    /**
     * For another module's connector (increment 100): the same pipeline as {@link #ingest(String, BatchInput)}, with the
     * row count and the control total declared from the rows.
     */
    @Override
    @Transactional
    public Outcome ingest(String idempotencyKey, Batch batch) {
        var typeCode = batch.type() == null ? "" : batch.type().trim().toUpperCase(java.util.Locale.ROOT);
        var type = imports.types().stream().filter(t -> t.code().equals(typeCode)).findFirst()
                .orElseThrow(() -> new Errors.Forbidden("upload of " + typeCode));
        BigDecimal total = null;
        if (type.financial() && type.controlTotalColumn() != null) {
            total = BigDecimal.ZERO;
            for (var row : batch.rows()) {
                var v = row.get(type.controlTotalColumn());
                if (v != null && !v.isBlank()) {
                    try {
                        total = total.add(new BigDecimal(v.trim()));
                    } catch (NumberFormatException e) {
                        // the pipeline reports the row
                    }
                }
            }
        }
        var view = ingest(idempotencyKey, new BatchInput(typeCode, batch.batchRef(), batch.rows(), batch.rows().size(), total, null, batch.submit()));
        var job = view.job();
        return new Outcome(job.id(), job.status(), job.totalRows(), job.validRows(), job.invalidRows(), job.duplicateRows(),
                job.fileErrors() == null ? List.of() : job.fileErrors(),
                view.rows().stream().map(r -> new RowOutcome(r.rowNo(), r.status(), r.errors() == null ? List.of() : r.errors())).toList(),
                view.replayed(), job.computedTotal());
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Optional<Outcome> status(UUID jobId) {
        return jdbc.sql("""
                SELECT status, total_rows, valid_rows, invalid_rows, duplicate_rows, computed_total FROM imp.import_job WHERE public_id = :id""")
                .param("id", jobId).query((rs, n) -> new Outcome(jobId, rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), List.of(),
                        List.of(), false, rs.getBigDecimal(6))).optional();
    }

    /** A batch posted through the API, with its rows; only its sender or a reader of all uploads may see it. */
    @Transactional(readOnly = true)
    public BatchView batch(UUID id) {
        var job = imports.job(id);
        var key = jdbc.sql("SELECT idempotency_key FROM imp.import_job WHERE public_id = :id").param("id", id)
                .query((rs, n) -> rs.getString(1)).optional().orElse(null);
        return new BatchView(job, key, false, imports.rows(id, null));
    }

    /** The caller's batch posted under {@code idempotencyKey}, to look up its outcome after a lost response. */
    @Transactional(readOnly = true)
    public BatchView byKey(String idempotencyKey) {
        var caller = RequestContext.current().actorUserId();
        var id = jdbc.sql("SELECT public_id FROM imp.import_job WHERE uploaded_by = :u AND idempotency_key = :k")
                .param("u", caller == null ? -1 : caller).param("k", idempotencyKey == null ? "" : idempotencyKey.trim())
                .query((rs, n) -> UUID.fromString(rs.getString(1))).optional()
                .orElseThrow(() -> new Errors.NotFound("Batch " + idempotencyKey));
        return batch(id);
    }

    static byte[] csv(List<String> columns, List<Map<String, String>> rows) {
        var out = new StringWriter();
        try (var printer = new CSVPrinter(out, CSVFormat.DEFAULT)) {
            printer.printRecord(columns);
            for (var row : rows) {
                var record = new ArrayList<String>(columns.size());
                columns.forEach(c -> {
                    var v = row.get(c);
                    record.add(v == null ? "" : v);
                });
                printer.printRecord(record);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String fileName(String batchRef, String key) {
        var base = batchRef == null || batchRef.isBlank() ? key : batchRef.trim();
        base = base.replaceAll("[^A-Za-z0-9._-]", "_");
        return "api-" + (base.length() > 200 ? base.substring(0, 200) : base) + ".csv";
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
