package ph.gov.pcso.fas.imports.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.AttachmentApi;
import ph.gov.pcso.fas.imports.ImportType;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Runs the upload pipeline for every {@link ImportType}. Uploads are validated immediately and kept with every row;
 * a clean upload is submitted to the {@code IMPORT_<TYPE>} approval workflow (TOR 27.5.9: review and approval before
 * committing to the database) and committed, all rows or none, when the workflow approves.
 */
@Service
class ImportService {

    static final String OWNER = "IMPORT_JOB";
    static final String READ_ALL = "imp:job:read";
    static final String UPLOAD = "imp:job:upload";
    static final String WORKFLOW_PREFIX = "IMPORT_";

    private final Map<String, ImportType> types;
    private final ImportJobRepository jobs;
    private final ImportRowRepository rows;
    private final AttachmentApi attachments;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ObjectMapper json;
    private final int maxRows;
    private final UploadFormats formats;

    ImportService(List<ImportType> types, ImportJobRepository jobs, ImportRowRepository rows, AttachmentApi attachments,
            WorkflowApi workflow, AccessGuard access, UserDirectory users, BusinessClock clock, AuditTrail audit,
            ObjectMapper json, @Value("${fas.imports.max-rows:50000}") int maxRows, UploadFormats formats) {
        this.formats = formats;
        this.types = types.stream().collect(Collectors.toMap(ImportType::code, Function.identity()));
        this.jobs = jobs;
        this.rows = rows;
        this.attachments = attachments;
        this.workflow = workflow;
        this.access = access;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
        this.json = json;
        this.maxRows = maxRows;
    }

    /** @param financial the row count and the control total must be declared (TOR 1.19) */
    record TypeView(String code, String name, String requiredPermission, List<ImportType.Column> columns,
            String controlTotalColumn, boolean financial, Integer formatVersion, String periodColumn) {
    }

    /**
     * @param hashTotal hash total of the key fields of the valid rows; {@code declaredHash} the uploader's, if stated
     * @param reconciliation after commit: MATCHED, MISMATCH or NOT_AVAILABLE, with the rows and amount read back
     */
    record JobView(UUID id, String typeCode, String typeName, String fileName, String status, List<String> fileErrors, int totalRows,
            int validRows, int invalidRows, int duplicateRows, Integer declaredRows, BigDecimal declaredTotal,
            BigDecimal computedTotal, BigDecimal declaredHash, BigDecimal hashTotal, String uploadedBy, Instant uploadedAt, String decidedBy,
            Instant decidedAt, String decisionReason, Integer committedRows, UUID attachmentId, String reconciliation, Integer reconciledRows,
            BigDecimal reconciledTotal, String reconciliationNote, Instant reconciledAt, String reconResolvedBy, Instant reconResolvedAt,
            String reconResolution, String reference, String period, String fundCode, String officeCode, String remarks, Integer formatVersion,
            String channel, String fileSha256) {
    }

    /** @param change NEW or UPDATE for master-data uploads; {@code before} the values on file before the update */
    record RowView(int rowNo, String status, Map<String, String> values, List<String> errors, String change, Map<String, String> before,
            Map<String, String> names) {
    }

    @Transactional(readOnly = true)
    public List<TypeView> types() {
        return types.values().stream().filter(t -> access.can(t.requiredPermission(), AccessGuard.Scope.ANY))
                .sorted(java.util.Comparator.comparing(ImportType::code))
                .map(t -> new TypeView(t.code(), t.name(), t.requiredPermission(), t.columns(),
                        t.controlTotalColumn().orElse(null), t.financial(), formatVersion(t), t.periodColumn().orElse(null)))
                .toList();
    }

    /** Validates and records an upload. Every outcome, including a rejected file, becomes a job in the history. */
    @Transactional
    public JobView upload(String typeCode, String fileName, InputStream content, Integer declaredRows,
            BigDecimal declaredTotal) throws IOException {
        return upload(typeCode, fileName, content, declaredRows, declaredTotal, null);
    }

    /**
     * Validates and records an upload with its declared control figures: the row count always, the control total for
     * financial uploads, and optionally the hash total of the key fields (TOR 1.19). A file without them is rejected.
     */
    @Transactional
    public JobView upload(String typeCode, String fileName, InputStream content, Integer declaredRows,
            BigDecimal declaredTotal, BigDecimal declaredHash) throws IOException {
        return upload(typeCode, fileName, content, declaredRows, declaredTotal, declaredHash, UploadDetails.NONE);
    }

    /**
     * Validates and records an upload with its control figures and the details stated with it (TOR 9.3): the uploader's
     * reference, the period, fund and office the file is for, and remarks. A stated fund or office must be one in use.
     */
    @Transactional
    public JobView upload(String typeCode, String fileName, InputStream content, Integer declaredRows,
            BigDecimal declaredTotal, BigDecimal declaredHash, UploadDetails details) throws IOException {
        var type = type(typeCode);
        if (details.fundCode() != null && !formats.known("fund_code", details.fundCode())) {
            throw new Errors.RuleViolation("UNKNOWN_FUND", "Fund " + details.fundCode() + " is not a fund in use");
        }
        if (details.officeCode() != null && !formats.known("org_unit_code", details.officeCode())) {
            throw new Errors.RuleViolation("UNKNOWN_OFFICE", "Office " + details.officeCode() + " is not an office in use");
        }
        access.require(UPLOAD);
        access.require(type.requiredPermission());
        long uploader = actor();
        var lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".csv") && !lower.endsWith(".xlsx")) {
            throw new Errors.RuleViolation("FILE_TYPE_NOT_ALLOWED", "Upload a .csv or .xlsx file based on the template");
        }
        var stored = attachments.store(OWNER, typeCode, fileName, content); // the job records the attachment ID
        if (jobs.existsByTypeCodeAndFileSha256AndStatusIn(typeCode, stored.sha256(),
                List.of(ImportJob.Status.PENDING_APPROVAL, ImportJob.Status.COMMITTED))) {
            throw new Errors.Conflict("DUPLICATE_FILE", "This exact file was already submitted or imported");
        }
        SheetReader.Sheet sheet;
        try (var in = attachments.open(stored.id())) {
            sheet = lower.endsWith(".csv") ? SheetReader.csv(in) : SheetReader.xlsx(in, maxRows);
        } catch (RuntimeException ex) {
            throw new Errors.RuleViolation("UNREADABLE_FILE", "The file could not be read as " + (lower.endsWith(".csv") ? "CSV" : "Excel"));
        }
        var missing = ImportValidator.missingControls(type, declaredRows, declaredTotal);
        var result = sheet.header().isEmpty()
                ? new ImportValidator.Result(List.of("The file is empty"), List.of(), BigDecimal.ZERO)
                : !missing.isEmpty() ? new ImportValidator.Result(missing, List.of(), BigDecimal.ZERO)
                : ImportValidator.validate(type, sheet.header(), sheet.rows(), declaredRows, declaredTotal, declaredHash, clock.today(), maxRows,
                        details);
        var job = jobs.save(new ImportJob(typeCode, stored.fileName(), stored.id(), stored.sha256(), result, declaredRows,
                declaredTotal, declaredHash, uploader, clock.now()).details(details, formatVersion(type)));
        for (var r : result.rows()) {
            rows.save(new ImportRow(job.getId(), r.rowNo(), r.status().name(), toJson(r.values()),
                    r.errors().isEmpty() ? null : clip(String.join("; ", r.errors()), 2000), r.duplicateKey(), r.changeKind(),
                    r.before() == null ? null : toJson(r.before())));
        }
        audit.record(AuditEntry.of("imports", typeCode, "IMPORT_UPLOADED").object("ImportJob", job.getPublicId())
                .after(Map.of("fileName", stored.fileName(), "sha256", stored.sha256(), "status", job.getStatus().name(),
                        "rows", job.getTotalRows(), "valid", job.getValidRows(), "invalid", job.getInvalidRows(),
                        "duplicates", job.getDuplicateRows(), "details", detailsMap(job)))
                .build());
        return view(job);
    }

    @Transactional
    public JobView submit(UUID jobId) {
        var job = jobs.lockByPublicId(jobId).orElseThrow(() -> new Errors.NotFound("Upload"));
        if (job.getUploadedBy() != actor()) {
            throw new Errors.Forbidden("uploader of this file");
        }
        job.submitted();
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW_PREFIX + job.getTypeCode(), jobId.toString(),
                clip(type(job.getTypeCode()).name() + " upload: " + job.getFileName() + " (" + job.getValidRows() + " rows)"
                        + (job.getUploadReference() == null ? "" : ", ref. " + job.getUploadReference())
                        + (job.getRemarks() == null ? "" : ": " + job.getRemarks()), 500),
                job.getComputedTotal() != null && job.getComputedTotal().signum() != 0 ? job.getComputedTotal() : null,
                job.getComputedTotal() != null ? "PHP" : null, null, null, Set.of()));
        audit.record(AuditEntry.of("imports", job.getTypeCode(), "IMPORT_SUBMITTED").object("ImportJob", jobId).build());
        return view(job);
    }

    @Transactional
    public JobView cancel(UUID jobId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        var job = jobs.lockByPublicId(jobId).orElseThrow(() -> new Errors.NotFound("Upload"));
        if (job.getUploadedBy() != actor()) {
            throw new Errors.Forbidden("uploader of this file");
        }
        if (job.getStatus() == ImportJob.Status.PENDING_APPROVAL) {
            throw new Errors.Conflict("IMPORT_IN_APPROVAL", "Withdraw it from your submissions (workflow) instead");
        }
        job.cancel(clock.now(), reason.trim());
        audit.record(AuditEntry.of("imports", job.getTypeCode(), "IMPORT_CANCELLED").object("ImportJob", jobId).reason(reason).build());
        return view(job);
    }

    /**
     * Applies the approval outcome in the approver's transaction. On approval the rows are re-checked for duplicates
     * committed since upload (another file may have won the race), then committed all-or-nothing and reconciled.
     */
    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var job = jobs.lockByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                var type = type(job.getTypeCode());
                var validRows = rows.findByJobIdAndStatusOrderByRowNoAsc(job.getId(), "VALID");
                var valid = validRows.stream().map(r -> fromJson(r.getValuesJson())).toList();
                if (valid.size() != job.getValidRows()) {
                    throw new IllegalStateException("Stored rows do not match the validated count for " + job.getPublicId());
                }
                for (var row : valid) {
                    var key = type.duplicateKey(row);
                    if (type.alreadyCommitted(key)) {
                        throw new Errors.Conflict("DUPLICATE_SINCE_UPLOAD", "Row " + key
                                + " was imported by another upload after this one was validated. Reject this upload and re-upload.");
                    }
                }
                // master-data updates: keep the values as they stand just before the commit changes them
                for (var r : validRows) {
                    type.onFile(fromJson(r.getValuesJson())).ifPresent(before -> r.before(toJson(before)));
                }
                type.commit(valid, new ImportType.CommitContext(job.getUploadedBy(), e.actorUserId(), job.getPublicId().toString()));
                job.committed(e.actorUserId(), clock.now(), e.reason(), valid.size());
                jobs.flush(); // the read-back sees every change the commit made, updates included
                reconcile(type, job);
                audit.record(AuditEntry.of("imports", job.getTypeCode(), "IMPORT_COMMITTED").object("ImportJob", job.getPublicId())
                        .severity(AuditEntry.Severity.MEDIUM)
                        .after(Map.of("rowsCommitted", valid.size(), "validatedRows", job.getValidRows(),
                                "controlTotal", String.valueOf(job.getComputedTotal()), "uploader", job.getUploadedBy(),
                                "reconciled", valid.size() == job.getValidRows()))
                        .build());
            }
            case REJECTED -> job.rejected(e.actorUserId(), clock.now(), e.reason());
            case RETURNED -> job.returned(e.actorUserId(), clock.now(), e.reason());
            case CANCELLED -> job.cancel(clock.now(), e.reason());
        }
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            audit.record(AuditEntry.of("imports", job.getTypeCode(), "IMPORT_" + job.getStatus().name())
                    .object("ImportJob", job.getPublicId()).reason(e.reason()).build());
        }
    }

    /**
     * Post-commit reconciliation (TOR 1.19): reads back what the upload wrote and compares it with the file's row count
     * and control total; a difference is kept on the job as an exception and raised as an alert (it does not undo the
     * approval: the records are there and must be looked into).
     */
    private void reconcile(ImportType type, ImportJob job) {
        var read = type.reconcile(job.getPublicId().toString());
        if (read.isEmpty()) {
            job.reconciled("NOT_AVAILABLE", null, null, "This kind of upload cannot be read back", clock.now());
            return;
        }
        var r = read.get();
        var problems = new java.util.ArrayList<String>();
        if (r.rows() != job.getValidRows()) {
            problems.add(r.rows() + " records written for " + job.getValidRows() + " rows in the file");
        }
        if (type.financial() && job.getComputedTotal() != null
                && (r.amount() == null || r.amount().compareTo(job.getComputedTotal()) != 0)) {
            problems.add("amount written " + (r.amount() == null ? "none" : r.amount().setScale(2, java.math.RoundingMode.HALF_UP).toPlainString())
                    + " for a file total of " + job.getComputedTotal().setScale(2, java.math.RoundingMode.HALF_UP).toPlainString());
        }
        var outcome = problems.isEmpty() ? "MATCHED" : "MISMATCH";
        job.reconciled(outcome, (int) r.rows(), r.amount(), problems.isEmpty() ? null : clip(String.join("; ", problems), 1000), clock.now());
        var entry = AuditEntry.of("imports", job.getTypeCode(), "IMPORT_RECONCILED_" + outcome).object("ImportJob", job.getPublicId())
                .after(Map.of("rowsWritten", r.rows(), "amountWritten", String.valueOf(r.amount()), "fileRows", job.getValidRows(),
                        "fileTotal", String.valueOf(job.getComputedTotal())));
        if (!problems.isEmpty()) {
            entry = entry.severity(AuditEntry.Severity.HIGH).alert().reason(String.join("; ", problems));
        }
        audit.record(entry.build());
    }

    /** Uploads whose reconciliation after commit found a difference (the exception list), newest first. */
    @Transactional(readOnly = true)
    public List<JobView> reconciliationExceptions() {
        access.require(READ_ALL);
        return jobs.findTop500ByReconciliationOrderByReconciledAtDesc("MISMATCH").stream().map(this::view).toList();
    }

    /** Closes a reconciliation difference with a note saying what was found and done. */
    @Transactional
    public JobView resolveReconciliation(UUID id, String note) {
        access.require(READ_ALL);
        if (note == null || note.isBlank()) {
            throw new Errors.RuleViolation("NOTE_REQUIRED", "Say what was found and done");
        }
        var job = jobs.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Upload"));
        job.reconciliationResolved(actor(), clock.now(), clip(note.trim(), 1000));
        audit.record(AuditEntry.of("imports", job.getTypeCode(), "IMPORT_RECONCILIATION_RESOLVED").object("ImportJob", id).reason(note).build());
        return view(job);
    }

    @Transactional(readOnly = true)
    public List<JobView> history(boolean all) {
        if (all) {
            access.require(READ_ALL);
            return jobs.findTop200ByOrderByUploadedAtDesc().stream().map(this::view).toList();
        }
        return jobs.findTop200ByUploadedByOrderByUploadedAtDesc(actor()).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public JobView job(UUID id) {
        return view(readable(id));
    }

    @Transactional(readOnly = true)
    public List<RowView> rows(UUID id, String status) {
        var job = readable(id);
        var list = status == null || status.isBlank() ? rows.findByJobIdOrderByRowNoAsc(job.getId())
                : rows.findByJobIdAndStatusOrderByRowNoAsc(job.getId(), status.toUpperCase(Locale.ROOT));
        var values = list.stream().map(r -> fromJson(r.getValuesJson())).toList();
        // the names beside the codes (TOR 2.1.10); a preview without them is still a preview
        List<Map<String, String>> names;
        try {
            names = types.containsKey(job.getTypeCode()) ? types.get(job.getTypeCode()).describe(values) : List.of();
        } catch (RuntimeException e) {
            names = List.of();
        }
        var out = new java.util.ArrayList<RowView>(list.size());
        for (int i = 0; i < list.size(); i++) {
            var r = list.get(i);
            out.add(new RowView(r.getRowNo(), r.getStatus(), values.get(i),
                    r.getErrors() == null ? List.of() : List.of(r.getErrors().split("; ")), r.getChangeKind(),
                    r.getBeforeJson() == null ? null : fromJson(r.getBeforeJson()), names.size() == list.size() ? names.get(i) : Map.of()));
        }
        return out;
    }

    /** Rejected-row report: every row that is not VALID, with its reasons, as CSV (MP §18 step 12). */
    @Transactional(readOnly = true)
    public String errorReportCsv(UUID id) throws IOException {
        var job = readable(id);
        var type = type(job.getTypeCode());
        var out = new StringWriter();
        var headers = new java.util.ArrayList<String>(List.of("row", "status", "errors"));
        type.columns().forEach(c -> headers.add(c.name()));
        try (var csv = new CSVPrinter(out, CSVFormat.DEFAULT)) {
            csv.printRecord(headers);
            // errors about the file as a whole (balances, control totals, journals that do not balance) come first
            if (job.getFileErrors() != null) {
                for (var fe : job.getFileErrors().split("\n")) {
                    csv.printRecord(List.of("file", "FILE_ERROR", neutralize(fe)));
                }
            }
            if ("MISMATCH".equals(job.getReconciliation())) {
                csv.printRecord(List.of("file", "RECONCILIATION", neutralize(job.getReconciliationNote())));
            }
            for (var r : rows.findByJobIdOrderByRowNoAsc(job.getId())) {
                if (!"VALID".equals(r.getStatus())) {
                    var values = fromJson(r.getValuesJson());
                    var record = new java.util.ArrayList<String>(List.of(Integer.toString(r.getRowNo()), r.getStatus(),
                            r.getErrors() == null ? "" : r.getErrors()));
                    type.columns().forEach(c -> record.add(neutralize(values.getOrDefault(c.name(), ""))));
                    csv.printRecord(record);
                }
            }
        }
        return out.toString();
    }

    /** CSV template: the header row (MP §18 step 1). */
    public String templateCsv(String typeCode) throws IOException {
        var type = type(typeCode);
        var out = new StringWriter();
        try (var csv = new CSVPrinter(out, CSVFormat.DEFAULT)) {
            csv.printRecord(type.columns().stream().map(ImportType.Column::name).toList());
        }
        return out.toString();
    }

    /** Excel template: header row plus an Instructions sheet describing each column. */
    public byte[] templateXlsx(String typeCode) throws IOException {
        var type = type(typeCode);
        try (var wb = new XSSFWorkbook(); var bytes = new ByteArrayOutputStream()) {
            var bold = wb.createCellStyle();
            var font = wb.createFont();
            font.setBold(true);
            bold.setFont(font);
            var data = wb.createSheet(type.code());
            var textCells = wb.createCellStyle();
            textCells.setDataFormat(wb.createDataFormat().getFormat("@"));
            var header = data.createRow(0);
            var info = wb.createSheet("Instructions");
            var infoHeader = info.createRow(0);
            String[] titles = {"Column", "Required", "Type", "Max length", "Description"};
            var controls = wb.createSheet("Control totals");
            var lines = new java.util.ArrayList<String>(List.of(
                    "Declare the number of rows (control count) when you upload" + (type.financial()
                            ? " and the total of the " + type.controlTotalColumn().orElse("") + " column (control total): both are required." : "."),
                    "Hash total (optional to declare): each key field's digits read as a whole number (last 15 digits), summed over all rows.",
                    "After approval the records written are read back and compared with these figures."));
            for (int i = 0; i < lines.size(); i++) {
                controls.createRow(i).createCell(0).setCellValue(lines.get(i));
            }
            for (int i = 0; i < titles.length; i++) {
                var c = infoHeader.createCell(i);
                c.setCellValue(titles[i]);
                c.setCellStyle(bold);
            }
            infoHeader.createCell(titles.length).setCellValue("Codes allowed");
            infoHeader.getCell(titles.length).setCellStyle(bold);
            var listed = new java.util.HashMap<String, String>();
            formats.codeLists(type).forEach(l -> l.columns().forEach(c -> listed.put(c, "See the Code lists sheet: " + l.name())));
            var cols = type.columns();
            for (int i = 0; i < cols.size(); i++) {
                var col = cols.get(i);
                var cell = header.createCell(i);
                cell.setCellValue(col.name());
                cell.setCellStyle(bold);
                data.setColumnWidth(i, 20 * 256);
                if (col.type() == ImportType.ColumnType.TEXT || col.type() == ImportType.ColumnType.CODE) {
                    data.setDefaultColumnStyle(i, textCells); // codes such as 0101 keep their leading zeros (TOR 3.2)
                }
                var r = info.createRow(i + 1);
                r.createCell(0).setCellValue(col.name());
                r.createCell(1).setCellValue(col.required() ? "yes" : "no");
                r.createCell(2).setCellValue(col.type().name() + (col.type() == ImportType.ColumnType.DATE ? " (yyyy-mm-dd)" : ""));
                r.createCell(3).setCellValue(col.maxLength());
                r.createCell(4).setCellValue(col.description());
                r.createCell(5).setCellValue(listed.getOrDefault(col.name(), ""));
            }
            formats.addSheets(wb, type, bold); // TOR 9.3: sample rows, code lists, format version and upload details
            wb.write(bytes);
            return bytes.toByteArray();
        }
    }

    // --- helpers ---

    private ImportJob readable(UUID id) {
        var job = jobs.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Upload"));
        if (job.getUploadedBy() != actor() && !access.can(READ_ALL, AccessGuard.Scope.ANY)
                && !access.can(type(job.getTypeCode()).requiredPermission(), AccessGuard.Scope.ANY)) {
            throw new Errors.NotFound("Upload");
        }
        return job;
    }

    private ImportType type(String code) {
        var t = types.get(code);
        if (t == null) {
            throw new Errors.NotFound("Import type " + code);
        }
        return t;
    }

    private JobView view(ImportJob j) {
        var t = types.get(j.getTypeCode());
        return new JobView(j.getPublicId(), j.getTypeCode(), t == null ? j.getTypeCode() : t.name(), j.getFileName(), j.getStatus().name(),
                j.getFileErrors() == null ? List.of() : List.of(j.getFileErrors().split("\n")), j.getTotalRows(),
                j.getValidRows(), j.getInvalidRows(), j.getDuplicateRows(), j.getDeclaredRows(), j.getDeclaredTotal(),
                j.getComputedTotal(), j.getDeclaredHash(), j.getHashTotal(), name(j.getUploadedBy()), j.getUploadedAt(),
                j.getDecidedBy() == null ? null : name(j.getDecidedBy()), j.getDecidedAt(), j.getDecisionReason(),
                j.getCommittedRows(), j.getAttachmentId(), j.getReconciliation(), j.getReconciledRows(), j.getReconciledTotal(),
                j.getReconciliationNote(), j.getReconciledAt(), j.getReconResolvedBy() == null ? null : name(j.getReconResolvedBy()),
                j.getReconResolvedAt(), j.getReconResolution(), j.getUploadReference(), j.getUploadPeriod(), j.getFundCode(), j.getOfficeCode(),
                j.getRemarks(), j.getFormatVersion(), j.getChannel(), j.getFileSha256() == null ? null : j.getFileSha256().trim());
    }

    private Integer formatVersion(ImportType t) {
        try {
            return formats.version(t).versionNo();
        } catch (RuntimeException e) {
            return null; // the version is shown when known; it never blocks an upload
        }
    }

    /** The details stated with the upload, for the audit trail. */
    private static Map<String, Object> detailsMap(ImportJob j) {
        var m = new LinkedHashMap<String, Object>();
        if (j.getUploadReference() != null) {
            m.put("reference", j.getUploadReference());
        }
        if (j.getUploadPeriod() != null) {
            m.put("period", j.getUploadPeriod());
        }
        if (j.getFundCode() != null) {
            m.put("fund", j.getFundCode());
        }
        if (j.getOfficeCode() != null) {
            m.put("office", j.getOfficeCode());
        }
        if (j.getRemarks() != null) {
            m.put("remarks", j.getRemarks());
        }
        if (j.getFormatVersion() != null) {
            m.put("formatVersion", j.getFormatVersion());
        }
        return m;
    }

    private String name(long userId) {
        return users.find(userId).map(UserDirectory.UserRef::displayName).orElse("User " + userId);
    }

    private String toJson(Map<String, String> values) {
        try {
            return json.writeValueAsString(values);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, String> fromJson(String s) {
        try {
            return json.readValue(s, new TypeReference<LinkedHashMap<String, String>>() { });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Spreadsheet formula injection guard for values written back into CSV reports. */
    static String neutralize(String v) {
        return !v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0 ? "'" + v : v;
    }

    private static String clip(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }

    private static long actor() {
        var id = RequestContext.current().actorUserId();
        if (id == null) {
            throw new Errors.Forbidden("authenticated FAS user");
        }
        return id;
    }
}
