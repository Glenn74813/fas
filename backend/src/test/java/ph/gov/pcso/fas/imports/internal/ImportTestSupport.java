package ph.gov.pcso.fas.imports.internal;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.imports.ImportType;

/** Test access to the package-private import service for integration tests in owning modules. */
public final class ImportTestSupport {

    public record Job(UUID id, String status, int validRows, int invalidRows, int duplicateRows) {
    }

    /** The control figures and the reconciliation of an upload. */
    public record Controls(Integer declaredRows, BigDecimal declaredTotal, BigDecimal hashTotal, BigDecimal computedTotal, String reconciliation,
            Integer reconciledRows, BigDecimal reconciledTotal, String reconciliationNote, java.util.List<String> fileErrors) {
    }

    /** A row of an upload as shown in the job: its change (NEW or UPDATE) and the values before an update. */
    public record Row(int rowNo, String status, java.util.Map<String, String> values, String change, java.util.Map<String, String> before,
            java.util.List<String> errors) {
    }

    private ImportTestSupport() {
    }

    private static Job job(ImportService.JobView v) {
        return new Job(v.id(), v.status(), v.validRows(), v.invalidRows(), v.duplicateRows());
    }

    /**
     * Uploads as a careful uploader would: the row count and, for a financial upload, the control total are declared
     * from the file itself (the pipeline requires them, TOR 1.19).
     */
    public static Job upload(ApplicationContext ctx, String type, String fileName, InputStream content) {
        try {
            var bytes = content.readAllBytes();
            Integer rows = null;
            BigDecimal total = null;
            if (fileName.toLowerCase(Locale.ROOT).endsWith(".csv")) {
                var sheet = SheetReader.csv(new ByteArrayInputStream(bytes));
                rows = sheet.rows().size();
                var t = ctx.getBeansOfType(ImportType.class).values().stream().filter(x -> x.code().equals(type)).findFirst();
                if (t.isPresent() && t.get().controlTotalColumn().isPresent()) {
                    var col = t.get().controlTotalColumn().get();
                    int i = -1;
                    for (int c = 0; c < sheet.header().size(); c++) {
                        if (sheet.header().get(c) != null && sheet.header().get(c).trim().equalsIgnoreCase(col)) {
                            i = c;
                        }
                    }
                    total = BigDecimal.ZERO;
                    for (var r : sheet.rows()) {
                        if (i >= 0 && i < r.size() && r.get(i) != null && !r.get(i).isBlank()) {
                            try {
                                total = total.add(new BigDecimal(r.get(i).trim().replace(",", "")));
                            } catch (NumberFormatException ignored) {
                                // the row is invalid; the pipeline reports it
                            }
                        }
                    }
                }
            }
            return job(ctx.getBean(ImportService.class).upload(type, fileName, new ByteArrayInputStream(bytes), rows, total, null));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Uploads with exactly the declared figures given (null = not declared). */
    public static Job uploadDeclared(ApplicationContext ctx, String type, String fileName, InputStream content, Integer rows, BigDecimal total,
            BigDecimal hash) {
        try {
            return job(ctx.getBean(ImportService.class).upload(type, fileName, content, rows, total, hash));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Job submit(ApplicationContext ctx, UUID id) {
        return job(ctx.getBean(ImportService.class).submit(id));
    }

    public static Controls controls(ApplicationContext ctx, UUID id) {
        var v = ctx.getBean(ImportService.class).job(id);
        return new Controls(v.declaredRows(), v.declaredTotal(), v.hashTotal(), v.computedTotal(), v.reconciliation(), v.reconciledRows(),
                v.reconciledTotal(), v.reconciliationNote(), v.fileErrors());
    }

    public static java.util.List<Row> rows(ApplicationContext ctx, UUID id) {
        return ctx.getBean(ImportService.class).rows(id, null).stream()
                .map(r -> new Row(r.rowNo(), r.status(), r.values(), r.change(), r.before(), r.errors())).toList();
    }

    /** Each row's names beside its codes, as the preview shows them (TOR 2.1.10). */
    public static java.util.List<java.util.Map<String, String>> names(ApplicationContext ctx, UUID id) {
        return ctx.getBean(ImportService.class).rows(id, null).stream().map(ImportService.RowView::names).toList();
    }

    public static String errors(ApplicationContext ctx, UUID id) {
        try {
            return ctx.getBean(ImportService.class).errorReportCsv(id);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Committed uploads whose read-back did not match their control totals (TOR 1.19), not yet resolved. */
    public static java.util.List<UUID> reconciliationExceptions(ApplicationContext ctx) {
        return ctx.getBean(ImportService.class).reconciliationExceptions().stream().map(ImportService.JobView::id).toList();
    }

    public static Controls resolveReconciliation(ApplicationContext ctx, UUID id, String note) {
        ctx.getBean(ImportService.class).resolveReconciliation(id, note);
        return controls(ctx, id);
    }

    /** An API batch (TOR 4.8) as the system client posts it; {@code replayed} when the key had been used for it before. */
    public record Batch(Job job, boolean replayed, java.util.List<Row> rows) {
    }

    public static Batch ingest(ApplicationContext ctx, String idempotencyKey, String type, String batchRef,
            java.util.List<java.util.Map<String, String>> rows, Integer declaredRows, BigDecimal declaredTotal, boolean submit) {
        var b = ctx.getBean(ImportBatchService.class).ingest(idempotencyKey,
                new ImportBatchService.BatchInput(type, batchRef, rows, declaredRows, declaredTotal, null, submit));
        return new Batch(job(b.job()), b.replayed(), b.rows().stream()
                .map(r -> new Row(r.rowNo(), r.status(), r.values(), r.change(), r.before(), r.errors())).toList());
    }

    /** The details stated with an upload (TOR 9.3) and the format version it was checked against, as the history shows them. */
    public record Details(String reference, String period, String fundCode, String officeCode, String remarks, Integer formatVersion, String channel,
            String sha256, UUID attachmentId) {
    }

    /** Uploads with the declared figures and the details stated with the file (TOR 9.3). */
    public static Job uploadWithDetails(ApplicationContext ctx, String type, String fileName, InputStream content, Integer rows, BigDecimal total,
            String reference, String period, String fund, String office, String remarks) {
        try {
            return job(ctx.getBean(ImportService.class).upload(type, fileName, content, rows, total, null,
                    UploadDetails.of(reference, period, fund, office, remarks)));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Details details(ApplicationContext ctx, UUID id) {
        var v = ctx.getBean(ImportService.class).job(id);
        return new Details(v.reference(), v.period(), v.fundCode(), v.officeCode(), v.remarks(), v.formatVersion(), v.channel(), v.fileSha256(),
                v.attachmentId());
    }

    /** The upload history as found by the filter (TOR 9.2): the uploads' IDs, newest first. */
    public static java.util.List<UUID> history(ApplicationContext ctx, String type, String uploader, java.time.LocalDate from, java.time.LocalDate to,
            String status, String channel, String text, boolean everyone) {
        return ctx.getBean(UploadHistory.class).search(new UploadHistory.Filter(type, uploader, from, to, status, channel, text, everyone)).items()
                .stream().map(ImportService.JobView::id).toList();
    }

    public static byte[] historyXlsx(ApplicationContext ctx, String type, boolean everyone) {
        try {
            return ctx.getBean(UploadHistory.class).exportXlsx(new UploadHistory.Filter(type, null, null, null, null, null, null, everyone));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String historyCsv(ApplicationContext ctx, String type, boolean everyone) {
        try {
            return ctx.getBean(UploadHistory.class).exportCsv(new UploadHistory.Filter(type, null, null, null, null, null, null, everyone));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The records an upload wrote, as "kind reference" strings, and the note when there are none. */
    public static java.util.List<String> records(ApplicationContext ctx, UUID id) {
        return ctx.getBean(UploadHistory.class).records(id).records().stream().map(r -> r.kind() + " " + r.reference()).toList();
    }

    /** Other stored files (attachments) listed in the history, by file name. */
    public static java.util.List<String> otherFiles(ApplicationContext ctx, String text) {
        return ctx.getBean(UploadHistory.class).otherFiles(null, null, text).stream().map(UploadHistory.StoredFileView::fileName).toList();
    }

    /** The published format of a type (TOR 9.3): its version, the code list of each column, the sample rows and the version history. */
    public record Format(int version, java.util.Map<String, String> codeLists, java.util.List<java.util.Map<String, String>> samples, int versions,
            String periodColumn) {
    }

    public static Format format(ApplicationContext ctx, String type) {
        var f = ctx.getBean(UploadFormats.class).format(type);
        var lists = new java.util.LinkedHashMap<String, String>();
        f.columns().forEach(c -> {
            if (c.codeList() != null) {
                lists.put(c.name(), c.codeList());
            }
        });
        return new Format(f.version(), lists, f.sampleRows(), f.versions().size(), f.periodColumn());
    }

    public static byte[] templateXlsx(ApplicationContext ctx, String type) {
        try {
            return ctx.getBean(ImportService.class).templateXlsx(type);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The batch's channel (FILE or API) and idempotency key as recorded on its job. */
    public static String[] channel(ApplicationContext ctx, UUID id) {
        return ctx.getBean(org.springframework.jdbc.core.simple.JdbcClient.class)
                .sql("SELECT channel, idempotency_key FROM imp.import_job WHERE public_id = :id").param("id", id)
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).single();
    }
}
