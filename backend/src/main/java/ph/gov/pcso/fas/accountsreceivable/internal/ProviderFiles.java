package ph.gov.pcso.fas.accountsreceivable.internal;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.imports.BatchIngestion;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Files from the lottery systems provider / Branch Operations Sector (TOR 25.1.1, 25.1.2), increment 181: the provider's
 * own file, in the demo layout of {@link ProviderFileLayouts} until its approved specification is received, is checked as
 * a whole (encoding, record lengths, header and trailer, record count and control total, sales and remittance dates
 * against the business date, master-file actions against the agents on file, and the provider's file numbering: a file
 * number never loads twice and a gap is reported) and then becomes an ordinary SALES, REMITTANCE or AGENT_MASTER upload
 * in the upload pipeline, where its rows are validated, previewed, approved by another person and committed all or
 * nothing, then read back. The original file is kept.
 */
@Service
class ProviderFiles {

    static final String MAX_FILE_BYTES_TEXT = "10 MB";
    private static final int MAX_FILE_BYTES = 10 * 1024 * 1024;
    private static final Map<String, String> PERMISSION = Map.of("SALES", "rev:sales:upload", "REMITTANCE", RemittanceService.UPLOAD,
            "AGENT_MASTER", AgentService.MANAGE);

    private final JdbcClient jdbc;
    private final BatchIngestion ingestion;
    private final AgentService agents;
    private final AccessGuard access;
    private final AuditTrail audit;
    private final BusinessClock clock;

    ProviderFiles(JdbcClient jdbc, BatchIngestion ingestion, AgentService agents, AccessGuard access, AuditTrail audit, BusinessClock clock) {
        this.jdbc = jdbc;
        this.ingestion = ingestion;
        this.agents = agents;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * A provider file accepted: {@code importJobId} the upload it became, with that upload's status and row figures;
     * {@code warnings} what the uploader and the approver should know (e.g. earlier file numbers not received).
     */
    record ProviderFileView(UUID id, String providerCode, String kind, String kindName, int fileSeq, LocalDate businessDate, String fileName,
            String encoding, int recordCount, BigDecimal controlTotal, UUID importJobId, String importStatus, int validRows, int invalidRows,
            int duplicateRows, List<String> warnings, String uploadedBy, Instant uploadedAt) {
    }

    record FieldView(String name, int start, int length, String type, boolean required, String fillsColumn, String description) {
    }

    record RecordView(String recordType, String name, int length, List<FieldView> fields) {
    }

    record LayoutView(String kind, String name, String uploadType, String description, String label, String controlField, List<RecordView> records) {
    }

    List<LayoutView> layouts() {
        requireAnyUpload();
        return ProviderFileLayouts.LAYOUTS.stream().map(l -> new LayoutView(l.kind(), l.name(), l.importType(), l.description(), ProviderFileLayouts.LABEL,
                l.totalField(), List.of(record(l.header()), record(l.detail()), record(l.trailer())))).toList();
    }

    private static RecordView record(ProviderFileLayouts.RecordLayout r) {
        var fields = new ArrayList<FieldView>();
        int at = 1;
        for (var f : r.fields()) {
            fields.add(new FieldView(f.name(), at, f.length(), switch (f.type()) {
                case DATE -> "Date (yyyyMMdd)";
                case CENTAVOS -> "Amount in centavos";
                case COUNT -> "Number";
                case FLAG -> "One letter";
                case CODE -> "Code";
                default -> "Text";
            }, f.required(), f.column(), f.description()));
            at += f.length();
        }
        return new RecordView(r.recordType(), r.name(), r.length(), fields);
    }

    String sample(String kind, String encoding) {
        requireAnyUpload();
        var layout = ProviderFileLayouts.layout(kind);
        if (layout == null) {
            throw new Errors.NotFound("Provider file layout " + kind);
        }
        return ProviderFileLayouts.sample(layout, encoding, clock.today());
    }

    @Transactional
    public ProviderFileView upload(String fileName, byte[] content) {
        requireAnyUpload();
        if (content.length == 0 || content.length > MAX_FILE_BYTES) {
            throw new Errors.RuleViolation("PROVIDER_FILE_SIZE", "The provider's file must hold data and be at most " + MAX_FILE_BYTES_TEXT);
        }
        var name = fileName == null || fileName.isBlank() ? "provider-file.txt" : fileName.replaceAll("[\\\\/]", "_").trim();
        var parsed = ProviderFileLayouts.parse(name, content, clock.today());
        if (parsed.layout() != null) {
            access.require(PERMISSION.get(parsed.layout().kind()));
        }
        var errors = new ArrayList<>(parsed.errors());
        var sha = sha256(content);
        if (jdbc.sql("SELECT COUNT(*) FROM ar.provider_file WHERE sha256 = :s").param("s", sha).query(Long.class).single() > 0) {
            errors.add("This exact file was already loaded");
        }
        var warnings = new ArrayList<String>();
        if (errors.isEmpty()) {
            var kind = parsed.layout().kind();
            var earlier = jdbc.sql("""
                    SELECT f.uploaded_at FROM ar.provider_file f WHERE f.provider_code = :p AND f.file_kind = :k AND f.file_seq = :n""")
                    .param("p", parsed.providerCode()).param("k", kind).param("n", parsed.fileSeq()).query(java.sql.Timestamp.class).optional();
            if (earlier.isPresent()) {
                errors.add("File number " + parsed.fileSeq() + " of " + parsed.providerCode() + " (" + parsed.layout().name()
                        + ") was already loaded; the provider numbers each file once");
            } else {
                var last = jdbc.sql("SELECT MAX(file_seq) FROM ar.provider_file WHERE provider_code = :p AND file_kind = :k")
                        .param("p", parsed.providerCode()).param("k", kind).query(Integer.class).optional().orElse(null);
                if (last != null && parsed.fileSeq() > last + 1) {
                    warnings.add("Files " + (last + 1) + (parsed.fileSeq() - 1 > last + 1 ? " to " + (parsed.fileSeq() - 1) : "")
                            + " of this provider have not been received");
                } else if (last == null && parsed.fileSeq() > 1) {
                    warnings.add("The first file received from this provider is number " + parsed.fileSeq());
                } else if (last != null && parsed.fileSeq() < last) {
                    warnings.add("A late file: number " + last + " was already received");
                }
            }
            if ("AGENT_MASTER".equals(kind)) {
                errors.addAll(masterActions(parsed));
            }
        }
        if (!errors.isEmpty()) {
            audit.recordIndependently(AuditEntry.of(AgentService.MODULE, "provider-files", "PROVIDER_FILE_REFUSED").severity(AuditEntry.Severity.MEDIUM)
                    .after(Map.of("fileName", name, "sha256", sha, "problems", String.join("; ", errors.subList(0, Math.min(errors.size(), 20)))))
                    .build());
            throw new Errors.RuleViolation("PROVIDER_FILE_INVALID", "The provider's file was not loaded: nothing was changed. Ask the provider for a "
                    + "corrected file.", errors.stream().limit(200).map(e -> new DomainException.Violation("file", "PROVIDER_FILE", e)).toList());
        }
        var kind = parsed.layout().kind();
        var key = "LPF:" + parsed.providerCode() + ":" + kind + ":" + parsed.fileSeq();
        var outcome = ingestion.ingest(key, new BatchIngestion.Batch(parsed.layout().importType(), name, parsed.rows(), false));
        var id = UUID.randomUUID();
        Long uploader = RequestContext.current().actorUserId();
        jdbc.sql("""
                INSERT INTO ar.provider_file (public_id, provider_code, file_kind, file_seq, business_date, file_name, encoding, sha256, content,
                    record_count, control_total, import_job, warnings, uploaded_by, uploaded_at)
                VALUES (:id, :p, :k, :n, :d, :f, :e, :s, :c, :rc, :t, :j, :w, :u, :at)""")
                .param("id", id).param("p", parsed.providerCode()).param("k", kind).param("n", parsed.fileSeq()).param("d", parsed.businessDate())
                .param("f", name).param("e", parsed.encoding()).param("s", sha).param("c", content).param("rc", parsed.recordCount())
                .param("t", parsed.controlTotal()).param("j", outcome.jobId()).param("w", warnings.isEmpty() ? null : String.join("\n", warnings))
                .param("u", uploader == null ? -1L : uploader).param("at", java.sql.Timestamp.from(clock.now())).update();
        audit.record(AuditEntry.of(AgentService.MODULE, "provider-files", "PROVIDER_FILE_LOADED").object("ProviderFile", id).transactionRef(key)
                .severity(AuditEntry.Severity.MEDIUM).after(Map.of("fileName", name, "sha256", sha, "kind", kind, "provider", parsed.providerCode(),
                        "fileSeq", parsed.fileSeq(), "records", parsed.recordCount(), "controlTotal", parsed.controlTotal().toPlainString(),
                        "importJob", outcome.jobId().toString()))
                .build());
        return get(id);
    }

    /** The agent master file's actions against the agents on file: add only a new agency; change, deactivate or reactivate a known one. */
    private List<String> masterActions(ProviderFileLayouts.Parsed parsed) {
        var out = new ArrayList<String>();
        for (int i = 0; i < parsed.rows().size(); i++) {
            var code = parsed.rows().get(i).get("agency_code");
            var action = parsed.actions().get(i);
            if (code == null || code.isEmpty() || action == null) {
                continue;
            }
            var onFile = agents.templateValues(code);
            var line = "Record " + (i + 1) + " (" + code + "): ";
            if ("ADD".equals(action) && onFile.isPresent()) {
                out.add(line + "an add for an agency already in the master file; send it as a change (C)");
            } else if (!"ADD".equals(action) && onFile.isEmpty()) {
                out.add(line + "the agency is not in the master file; send it as an add (A)");
            } else if ("DEACTIVATE".equals(action) && "INACTIVE".equals(onFile.get().get("status"))) {
                out.add(line + "the agency is already inactive");
            } else if ("REACTIVATE".equals(action) && "ACTIVE".equals(onFile.get().get("status"))) {
                out.add(line + "the agency is already active");
            }
        }
        return out;
    }

    @Transactional(readOnly = true)
    public List<ProviderFileView> list() {
        requireAnyUpload();
        return jdbc.sql("SELECT TOP 200 public_id FROM ar.provider_file ORDER BY uploaded_at DESC, id DESC").query(UUID.class).list().stream()
                .map(this::get).toList();
    }

    @Transactional(readOnly = true)
    public ProviderFileView get(UUID id) {
        requireAnyUpload();
        return jdbc.sql("""
                SELECT f.public_id, f.provider_code, f.file_kind, f.file_seq, f.business_date, f.file_name, f.encoding, f.record_count, f.control_total,
                    f.import_job, f.warnings, COALESCE(u.display_name, CONCAT('User ', f.uploaded_by)), f.uploaded_at
                FROM ar.provider_file f LEFT JOIN iam.fas_user u ON u.id = f.uploaded_by WHERE f.public_id = :id""")
                .param("id", id).query((rs, n) -> {
                    var job = UUID.fromString(rs.getString(10));
                    var status = ingestion.status(job).orElse(null);
                    var layout = ProviderFileLayouts.layout(rs.getString(3));
                    return new ProviderFileView(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), layout == null ? rs.getString(3) : layout.name(),
                            rs.getInt(4), rs.getObject(5, LocalDate.class), rs.getString(6), rs.getString(7), rs.getInt(8), rs.getBigDecimal(9), job,
                            status == null ? null : status.status(), status == null ? 0 : status.validRows(), status == null ? 0 : status.invalidRows(),
                            status == null ? 0 : status.duplicateRows(), rs.getString(11) == null ? List.of() : List.of(rs.getString(11).split("\n")),
                            rs.getString(12), rs.getTimestamp(13).toInstant());
                }).optional().orElseThrow(() -> new Errors.NotFound("Provider file"));
    }

    @Transactional(readOnly = true)
    public byte[] content(UUID id) {
        requireAnyUpload();
        return jdbc.sql("SELECT content FROM ar.provider_file WHERE public_id = :id").param("id", id).query(byte[].class).optional()
                .orElseThrow(() -> new Errors.NotFound("Provider file"));
    }

    String fileName(UUID id) {
        return jdbc.sql("SELECT file_name FROM ar.provider_file WHERE public_id = :id").param("id", id).query(String.class).single();
    }

    private void requireAnyUpload() {
        if (PERMISSION.values().stream().noneMatch(p -> access.can(p, AccessGuard.Scope.ANY))) {
            access.require(RemittanceService.UPLOAD); // throws the usual 403
        }
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

/** The provider's files: the demo layouts with samples, the upload, and the files received (TOR 25.1.1, 25.1.2). */
@RestController
@RequestMapping("/api/v1/ar/provider-files")
class ProviderFileController {

    private final ProviderFiles files;

    ProviderFileController(ProviderFiles files) {
        this.files = files;
    }

    @GetMapping("/layouts")
    public List<ProviderFiles.LayoutView> layouts() {
        return files.layouts();
    }

    @GetMapping("/layouts/{kind}/sample.txt")
    public ResponseEntity<byte[]> sampleFixed(@PathVariable String kind) {
        return file(files.sample(kind, "FIXED").getBytes(StandardCharsets.UTF_8), kind.toLowerCase(Locale.ROOT) + "-provider-sample-demo.txt",
                MediaType.TEXT_PLAIN);
    }

    @GetMapping("/layouts/{kind}/sample.csv")
    public ResponseEntity<byte[]> sampleCsv(@PathVariable String kind) {
        return file(files.sample(kind, "CSV").getBytes(StandardCharsets.UTF_8), kind.toLowerCase(Locale.ROOT) + "-provider-sample-demo.csv",
                MediaType.parseMediaType("text/csv"));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ProviderFiles.ProviderFileView upload(@RequestPart("file") MultipartFile file) throws IOException {
        return files.upload(file.getOriginalFilename(), file.getBytes());
    }

    @GetMapping
    public List<ProviderFiles.ProviderFileView> list() {
        return files.list();
    }

    @GetMapping("/{id}")
    public ProviderFiles.ProviderFileView get(@PathVariable UUID id) {
        return files.get(id);
    }

    @GetMapping("/{id}/file")
    public ResponseEntity<byte[]> original(@PathVariable UUID id) {
        var content = files.content(id);
        return file(content, files.fileName(id), MediaType.APPLICATION_OCTET_STREAM);
    }

    private static ResponseEntity<byte[]> file(byte[] body, String name, MediaType type) {
        return ResponseEntity.ok().contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString())
                .body(body);
    }
}
