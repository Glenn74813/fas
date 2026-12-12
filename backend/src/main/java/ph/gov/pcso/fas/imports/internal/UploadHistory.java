package ph.gov.pcso.fas.imports.internal;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.UploadedFilesApi;
import ph.gov.pcso.fas.imports.UploadedRecords;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/**
 * The upload history (TOR 9.2): every upload of every kind, from a file or a system's API batch, searchable by type,
 * uploader, date, status, channel and text (file name, reference, remarks), exported to Excel or CSV, each leading to
 * its original file (with its SHA-256), its rows and errors, the details stated with it and the records it wrote. The
 * other files stored in the system (supporting documents, procurement papers, asset images …) are listed beside it.
 * Uploads stay on the records retention schedule (IMPORTS) and cannot be deleted.
 */
@Service
class UploadHistory {

    static final int MAX = 1000;
    private static final ZoneId MANILA = ZoneId.of("Asia/Manila");

    private final ImportService imports;
    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final List<UploadedRecords> records;
    private final UploadedFilesApi files;
    private final AuditTrail audit;

    UploadHistory(ImportService imports, JdbcClient jdbc, AccessGuard access, List<UploadedRecords> records, UploadedFilesApi files,
            AuditTrail audit) {
        this.imports = imports;
        this.jdbc = jdbc;
        this.access = access;
        this.records = records;
        this.files = files;
        this.audit = audit;
    }

    /**
     * What to look for. Dates are Philippine calendar days, both inclusive. {@code everyone}: all uploaders (needs the
     * permission to read every upload), otherwise the caller's own.
     */
    record Filter(String type, String uploader, LocalDate from, LocalDate to, String status, String channel, String text, boolean everyone) {
    }

    record HistoryPage(List<ImportService.JobView> items, int total, boolean truncated) {
    }

    @Transactional(readOnly = true)
    public HistoryPage search(Filter f) {
        var ids = ids(f, MAX + 1);
        var items = new ArrayList<ImportService.JobView>();
        for (var id : ids.subList(0, Math.min(ids.size(), MAX))) {
            items.add(imports.job(id));
        }
        return new HistoryPage(items, items.size(), ids.size() > MAX);
    }

    private List<UUID> ids(Filter f, int limit) {
        if (f.everyone()) {
            access.require(ImportService.READ_ALL);
        }
        var sql = new StringBuilder("SELECT TOP (:limit) j.public_id FROM imp.import_job j LEFT JOIN iam.fas_user u ON u.id = j.uploaded_by WHERE 1 = 1");
        var params = new java.util.LinkedHashMap<String, Object>();
        params.put("limit", limit);
        if (!f.everyone()) {
            sql.append(" AND j.uploaded_by = :me");
            params.put("me", actor());
        }
        if (notBlank(f.type())) {
            sql.append(" AND j.type_code = :type");
            params.put("type", f.type().trim().toUpperCase(Locale.ROOT));
        }
        if (notBlank(f.uploader())) {
            sql.append(" AND u.display_name LIKE :uploader");
            params.put("uploader", like(f.uploader()));
        }
        if (f.from() != null) {
            sql.append(" AND j.uploaded_at >= :from");
            params.put("from", utc(f.from()));
        }
        if (f.to() != null) {
            sql.append(" AND j.uploaded_at < :to");
            params.put("to", utc(f.to().plusDays(1)));
        }
        if (notBlank(f.status())) {
            var status = f.status().trim().toUpperCase(Locale.ROOT);
            if ("MISMATCH".equals(status)) {
                sql.append(" AND j.reconciliation = 'MISMATCH'");
            } else {
                sql.append(" AND j.status = :status");
                params.put("status", status);
            }
        }
        if (notBlank(f.channel())) {
            sql.append(" AND j.channel = :channel");
            params.put("channel", f.channel().trim().toUpperCase(Locale.ROOT));
        }
        if (notBlank(f.text())) {
            sql.append(" AND (j.file_name LIKE :text OR j.upload_reference LIKE :text OR j.remarks LIKE :text OR j.idempotency_key LIKE :text)");
            params.put("text", like(f.text()));
        }
        sql.append(" ORDER BY j.uploaded_at DESC, j.id DESC");
        var q = jdbc.sql(sql.toString());
        for (var e : params.entrySet()) {
            q = q.param(e.getKey(), e.getValue());
        }
        return q.query((rs, n) -> UUID.fromString(rs.getString(1))).list();
    }

    private static final String[] HEADERS = {"Uploaded at", "Uploaded by", "Type", "Channel", "File", "SHA-256", "Status", "Rows", "Valid", "Invalid",
        "Duplicates", "Declared rows", "Control total", "Hash total", "Reference", "Period", "Fund", "Office", "Remarks", "Format version",
        "Decided by", "Decided at", "Decision", "Rows committed", "Reconciliation"};

    private static List<Object> line(ImportService.JobView j) {
        var out = new ArrayList<Object>();
        out.add(local(j.uploadedAt()));
        out.add(j.uploadedBy());
        out.add(j.typeName());
        out.add("API".equals(j.channel()) ? "API batch" : "File");
        out.add(j.fileName());
        out.add(j.fileSha256());
        out.add(j.status());
        out.add(j.totalRows());
        out.add(j.validRows());
        out.add(j.invalidRows());
        out.add(j.duplicateRows());
        out.add(j.declaredRows());
        out.add(j.computedTotal());
        out.add(j.hashTotal());
        out.add(j.reference());
        out.add(j.period());
        out.add(j.fundCode());
        out.add(j.officeCode());
        out.add(j.remarks());
        out.add(j.formatVersion());
        out.add(j.decidedBy());
        out.add(local(j.decidedAt()));
        out.add(j.decisionReason());
        out.add(j.committedRows());
        out.add(j.reconciliation());
        return out;
    }

    /** The history found by the filter as CSV (every match, up to the limit), audited. */
    @Transactional(readOnly = true)
    public String exportCsv(Filter f) throws IOException {
        var page = search(f);
        var out = new StringWriter();
        try (var csv = new CSVPrinter(out, CSVFormat.DEFAULT)) {
            csv.printRecord((Object[]) HEADERS);
            for (var j : page.items()) {
                csv.printRecord(line(j).stream().map(v -> v == null ? "" : ImportService.neutralize(v.toString())).toList());
            }
        }
        exported(f, "CSV", page.items().size());
        return out.toString();
    }

    @Transactional(readOnly = true)
    public byte[] exportXlsx(Filter f) throws IOException {
        var page = search(f);
        try (var wb = new XSSFWorkbook(); var bytes = new ByteArrayOutputStream()) {
            var bold = wb.createCellStyle();
            var font = wb.createFont();
            font.setBold(true);
            bold.setFont(font);
            var sheet = wb.createSheet("Upload history");
            var head = sheet.createRow(0);
            for (int i = 0; i < HEADERS.length; i++) {
                var c = head.createCell(i);
                c.setCellValue(HEADERS[i]);
                c.setCellStyle(bold);
                sheet.setColumnWidth(i, 18 * 256);
            }
            int r = 1;
            for (var j : page.items()) {
                var row = sheet.createRow(r++);
                var values = line(j);
                for (int i = 0; i < values.size(); i++) {
                    var v = values.get(i);
                    var cell = row.createCell(i);
                    if (v instanceof Number n) {
                        cell.setCellValue(n.doubleValue());
                    } else if (v != null) {
                        cell.setCellValue(v.toString());
                    }
                }
            }
            if (page.truncated()) {
                sheet.createRow(r + 1).createCell(0).setCellValue("Only the newest " + MAX + " uploads are listed; narrow the filter for the rest.");
            }
            wb.write(bytes);
            exported(f, "XLSX", page.items().size());
            return bytes.toByteArray();
        }
    }

    private void exported(Filter f, String format, int rows) {
        audit.record(AuditEntry.of("imports", "history", "UPLOAD_HISTORY_EXPORTED")
                .after(Map.of("format", format, "rows", rows, "filter", String.valueOf(f))).build());
    }

    /** The records an upload wrote, from the module that owns its type (TOR 9.2), with the details stated with it. */
    record UploadRecords(ImportService.JobView job, List<UploadedRecords.Link> records, boolean truncated, String note) {
    }

    @Transactional(readOnly = true)
    public UploadRecords records(UUID id) {
        var job = imports.job(id); // checks the caller may read it
        if (!"COMMITTED".equals(job.status())) {
            return new UploadRecords(job, List.of(), false, "Nothing is written until the upload is approved and committed.");
        }
        var owner = records.stream().filter(r -> r.typeCodes().contains(job.typeCode())).findFirst();
        if (owner.isEmpty()) {
            return new UploadRecords(job, List.of(), false, "The records of this kind of upload are listed on their own screen.");
        }
        var list = owner.get().records(job.typeCode(), id.toString(), 501);
        return new UploadRecords(job, list.size() > 500 ? list.subList(0, 500) : list, list.size() > 500, null);
    }

    /** The other files stored in the system, as upload records (TOR 9.2); readers of every upload only. */
    @Transactional(readOnly = true)
    public List<StoredFileView> otherFiles(LocalDate from, LocalDate to, String text) {
        access.require(ImportService.READ_ALL);
        return files.uploads(from == null ? null : utc(from).toInstant(ZoneOffset.UTC), to == null ? null : utc(to.plusDays(1)).toInstant(ZoneOffset.UTC),
                null, null, text, MAX).stream().filter(f -> !ImportService.OWNER.equals(f.ownerType()))
                .map(f -> new StoredFileView(f.id(), ownerName(f.ownerType()), f.ownerRef(), f.fileName(), f.contentType(), f.sizeBytes(), f.sha256(),
                        f.uploadedByName(), f.uploadedAt()))
                .toList();
    }

    record StoredFileView(UUID id, String attachedTo, String ownerRef, String fileName, String contentType, long sizeBytes, String sha256,
            String uploadedBy, Instant uploadedAt) {
    }

    /** A readable name for what a file is attached to. */
    static String ownerName(String ownerType) {
        if (ownerType == null) {
            return "";
        }
        return switch (ownerType) {
            case "OFFICIAL_RECEIPT" -> "Official receipt";
            case "PROCUREMENT" -> "Procurement document";
            case "AR_COLLECTION" -> "Collection case";
            case "LIQUIDATION" -> "Liquidation";
            case "BILL_TEMPLATE" -> "Billing template logo";
            case "DISBURSEMENT_VOUCHER" -> "Disbursement voucher";
            case "AP_RFP" -> "Request for payment";
            case "SUPPLIER_INVOICE" -> "Supplier invoice";
            case "FA_ASSET_IMAGE" -> "Property image";
            case "JOURNAL" -> "Journal entry";
            default -> {
                var s = ownerType.replace('_', ' ').toLowerCase(Locale.ROOT);
                yield s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
            }
        };
    }

    private static LocalDateTime utc(LocalDate d) {
        return d.atStartOfDay(MANILA).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    private static String local(Instant i) {
        return i == null ? null : LocalDateTime.ofInstant(i, MANILA).toString().replace('T', ' ');
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String like(String s) {
        return "%" + s.trim().replace("[", "[[]").replace("%", "[%]").replace("_", "[_]") + "%";
    }

    private static long actor() {
        var id = RequestContext.current().actorUserId();
        if (id == null) {
            throw new Errors.Forbidden("authenticated FAS user");
        }
        return id;
    }

}

@RestController
@RequestMapping("/api/v1/imports")
class UploadHistoryController {

    private final UploadHistory history;
    private final UploadFormats formats;

    UploadHistoryController(UploadHistory history, UploadFormats formats) {
        this.history = history;
        this.formats = formats;
    }

    /** The upload history, filtered (TOR 9.2). Dates are calendar days, both inclusive. */
    @GetMapping("/history")
    public UploadHistory.HistoryPage search(@RequestParam(required = false) String type, @RequestParam(required = false) String uploader,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String status, @RequestParam(required = false) String channel,
            @RequestParam(required = false) String text, @RequestParam(defaultValue = "false") boolean everyone) {
        return history.search(new UploadHistory.Filter(type, uploader, from, to, status, channel, text, everyone));
    }

    @GetMapping("/history/export.csv")
    public ResponseEntity<byte[]> exportCsv(@RequestParam(required = false) String type, @RequestParam(required = false) String uploader,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String status, @RequestParam(required = false) String channel,
            @RequestParam(required = false) String text, @RequestParam(defaultValue = "false") boolean everyone) throws IOException {
        var body = history.exportCsv(new UploadHistory.Filter(type, uploader, from, to, status, channel, text, everyone)).getBytes(StandardCharsets.UTF_8);
        return file(body, "upload-history.csv", "text/csv");
    }

    @GetMapping("/history/export.xlsx")
    public ResponseEntity<byte[]> exportXlsx(@RequestParam(required = false) String type, @RequestParam(required = false) String uploader,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String status, @RequestParam(required = false) String channel,
            @RequestParam(required = false) String text, @RequestParam(defaultValue = "false") boolean everyone) throws IOException {
        return file(history.exportXlsx(new UploadHistory.Filter(type, uploader, from, to, status, channel, text, everyone)), "upload-history.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    }

    /** The records an upload wrote, each leading to its screen. */
    @GetMapping("/{id}/records")
    public UploadHistory.UploadRecords records(@PathVariable UUID id) {
        return history.records(id);
    }

    /** Other files stored in the system (supporting documents, procurement papers, images …) with who and when. */
    @GetMapping("/other-files")
    public List<UploadHistory.StoredFileView> otherFiles(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String text) {
        return history.otherFiles(from, to, text);
    }

    /** The required format of an upload type (TOR 9.3): columns, codes, samples, details and versions. */
    @GetMapping("/types/{code}/format")
    public UploadFormats.FormatView format(@PathVariable String code) {
        formats.requireReadable(formats.type(code));
        return formats.format(code);
    }

    @GetMapping("/types/{code}/sample.csv")
    public ResponseEntity<byte[]> sampleCsv(@PathVariable String code) throws IOException {
        formats.requireReadable(formats.type(code));
        return file(formats.sampleCsv(code).getBytes(StandardCharsets.UTF_8), code.toLowerCase(Locale.ROOT) + "-sample.csv", "text/csv");
    }

    private static ResponseEntity<byte[]> file(byte[] body, String name, String type) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(type))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
                .header("X-Content-Type-Options", "nosniff").body(body);
    }
}
