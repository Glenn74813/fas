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

    ImportService(List<ImportType> types, ImportJobRepository jobs, ImportRowRepository rows, AttachmentApi attachments,
            WorkflowApi workflow, AccessGuard access, UserDirectory users, BusinessClock clock, AuditTrail audit,
            ObjectMapper json, @Value("${fas.imports.max-rows:50000}") int maxRows) {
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

    record TypeView(String code, String name, String requiredPermission, List<ImportType.Column> columns,
            String controlTotalColumn) {
    }

    record JobView(UUID id, String typeCode, String fileName, String status, List<String> fileErrors, int totalRows,
            int validRows, int invalidRows, int duplicateRows, Integer declaredRows, BigDecimal declaredTotal,
            BigDecimal computedTotal, String uploadedBy, Instant uploadedAt, String decidedBy, Instant decidedAt,
            String decisionReason, Integer committedRows, UUID attachmentId) {
    }

    record RowView(int rowNo, String status, Map<String, String> values, List<String> errors) {
    }

    @Transactional(readOnly = true)
    public List<TypeView> types() {
        return types.values().stream().filter(t -> access.can(t.requiredPermission(), AccessGuard.Scope.ANY))
                .sorted(java.util.Comparator.comparing(ImportType::code))
                .map(t -> new TypeView(t.code(), t.name(), t.requiredPermission(), t.columns(),
                        t.controlTotalColumn().orElse(null)))
                .toList();
    }

    /** Validates and records an upload. Every outcome, including a rejected file, becomes a job in the history. */
    @Transactional
    public JobView upload(String typeCode, String fileName, InputStream content, Integer declaredRows,
            BigDecimal declaredTotal) throws IOException {
        var type = type(typeCode);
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
        var result = sheet.header().isEmpty()
                ? new ImportValidator.Result(List.of("The file is empty"), List.of(), BigDecimal.ZERO)
                : ImportValidator.validate(type, sheet.header(), sheet.rows(), declaredRows, declaredTotal, clock.today(), maxRows);
        var job = jobs.save(new ImportJob(typeCode, stored.fileName(), stored.id(), stored.sha256(), result, declaredRows,
                declaredTotal, uploader, clock.now()));
        for (var r : result.rows()) {
            rows.save(new ImportRow(job.getId(), r.rowNo(), r.status().name(), toJson(r.values()),
                    r.errors().isEmpty() ? null : clip(String.join("; ", r.errors()), 2000), r.duplicateKey()));
        }
        audit.record(AuditEntry.of("imports", typeCode, "IMPORT_UPLOADED").object("ImportJob", job.getPublicId())
                .after(Map.of("fileName", stored.fileName(), "sha256", stored.sha256(), "status", job.getStatus().name(),
                        "rows", job.getTotalRows(), "valid", job.getValidRows(), "invalid", job.getInvalidRows(),
                        "duplicates", job.getDuplicateRows()))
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
                type(job.getTypeCode()).name() + " upload: " + job.getFileName() + " (" + job.getValidRows() + " rows)",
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
                var valid = rows.findByJobIdAndStatusOrderByRowNoAsc(job.getId(), "VALID").stream()
                        .map(r -> fromJson(r.getValuesJson())).toList();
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
                type.commit(valid, new ImportType.CommitContext(job.getUploadedBy(), e.actorUserId(), job.getPublicId().toString()));
                job.committed(e.actorUserId(), clock.now(), e.reason(), valid.size());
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
        return list.stream().map(r -> new RowView(r.getRowNo(), r.getStatus(), fromJson(r.getValuesJson()),
                r.getErrors() == null ? List.of() : List.of(r.getErrors().split("; ")))).toList();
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
            var header = data.createRow(0);
            var info = wb.createSheet("Instructions");
            var infoHeader = info.createRow(0);
            String[] titles = {"Column", "Required", "Type", "Max length", "Description"};
            for (int i = 0; i < titles.length; i++) {
                var c = infoHeader.createCell(i);
                c.setCellValue(titles[i]);
                c.setCellStyle(bold);
            }
            var cols = type.columns();
            for (int i = 0; i < cols.size(); i++) {
                var col = cols.get(i);
                var cell = header.createCell(i);
                cell.setCellValue(col.name());
                cell.setCellStyle(bold);
                data.setColumnWidth(i, 20 * 256);
                var r = info.createRow(i + 1);
                r.createCell(0).setCellValue(col.name());
                r.createCell(1).setCellValue(col.required() ? "yes" : "no");
                r.createCell(2).setCellValue(col.type().name() + (col.type() == ImportType.ColumnType.DATE ? " (yyyy-mm-dd)" : ""));
                r.createCell(3).setCellValue(col.maxLength());
                r.createCell(4).setCellValue(col.description());
            }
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
        return new JobView(j.getPublicId(), j.getTypeCode(), j.getFileName(), j.getStatus().name(),
                j.getFileErrors() == null ? List.of() : List.of(j.getFileErrors().split("\n")), j.getTotalRows(),
                j.getValidRows(), j.getInvalidRows(), j.getDuplicateRows(), j.getDeclaredRows(), j.getDeclaredTotal(),
                j.getComputedTotal(), name(j.getUploadedBy()), j.getUploadedAt(),
                j.getDecidedBy() == null ? null : name(j.getDecidedBy()), j.getDecidedAt(), j.getDecisionReason(),
                j.getCommittedRows(), j.getAttachmentId());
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
