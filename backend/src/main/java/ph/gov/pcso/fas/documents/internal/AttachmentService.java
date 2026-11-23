package ph.gov.pcso.fas.documents.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.AttachmentAccessPolicy;
import ph.gov.pcso.fas.documents.AttachmentApi;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;

@Entity
@Table(name = "attachment", schema = "doc")
class Attachment extends ph.gov.pcso.fas.shared.persistence.BaseEntity {

    @Column(name = "owner_type", nullable = false, updatable = false, length = 40)
    private String ownerType;

    @Column(name = "owner_ref", nullable = false, updatable = false, length = 100)
    private String ownerRef;

    @Column(name = "file_name", nullable = false, updatable = false, length = 255)
    private String fileName;

    @Column(name = "content_type", nullable = false, updatable = false, length = 120)
    private String contentType;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private long sizeBytes;

    @Column(name = "sha256", nullable = false, updatable = false, length = 64)
    private String sha256;

    @Column(name = "scan_engine", nullable = false, updatable = false, length = 100)
    private String scanEngine;

    @Column(name = "uploaded_by", updatable = false)
    private Long uploadedBy;

    @Column(name = "uploaded_at", nullable = false, updatable = false)
    private Instant uploadedAt;

    protected Attachment() {
    }

    Attachment(String ownerType, String ownerRef, String fileName, String contentType, long sizeBytes, String sha256,
            String scanEngine, Long uploadedBy, Instant uploadedAt) {
        this.ownerType = ownerType;
        this.ownerRef = ownerRef;
        this.fileName = fileName;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.sha256 = sha256;
        this.scanEngine = scanEngine;
        this.uploadedBy = uploadedBy;
        this.uploadedAt = uploadedAt;
    }

    AttachmentApi.StoredFile view() {
        return new AttachmentApi.StoredFile(getPublicId(), fileName, contentType, sizeBytes, sha256);
    }

    String getOwnerType() {
        return ownerType;
    }

    String getOwnerRef() {
        return ownerRef;
    }

    String getSha256() {
        return sha256;
    }
}

interface AttachmentRepository extends JpaRepository<Attachment, Long> {
    Optional<Attachment> findByPublicId(UUID publicId);
}

/**
 * Upload pipeline: size limit while streaming → SHA-256 → type by extension and content → OOXML archive checks →
 * malware scan → store → record → audit. Files that fail any step are never stored. Without a configured scanner,
 * uploads are refused rather than accepted unscanned.
 */
@Service
class AttachmentService implements AttachmentApi {

    private final AttachmentRepository attachments;
    private final FileStore store;
    private final Optional<MalwareScanner> scanner;
    private final Map<String, AttachmentAccessPolicy> policies;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final long maxBytes;

    AttachmentService(AttachmentRepository attachments, FileStore store, Optional<MalwareScanner> scanner,
            List<AttachmentAccessPolicy> policies, BusinessClock clock, AuditTrail audit,
            @Value("${fas.attachments.max-bytes:26214400}") long maxBytes) {
        this.attachments = attachments;
        this.store = store;
        this.scanner = scanner;
        this.policies = policies.stream().collect(Collectors.toMap(AttachmentAccessPolicy::ownerType, Function.identity()));
        this.clock = clock;
        this.audit = audit;
        this.maxBytes = maxBytes;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public StoredFile store(String ownerType, String ownerRef, String fileName, InputStream content) throws IOException {
        var name = FileTypes.sanitizeName(fileName);
        var kind = FileTypes.byExtension(name).orElseThrow(() -> reject(ownerType, name, "FILE_TYPE_NOT_ALLOWED",
                "Allowed: PDF, Word, Excel, PowerPoint, PNG, JPEG, CSV, TXT"));
        var mal = scanner.orElseThrow(() -> new Errors.RuleViolation("SCANNER_UNAVAILABLE",
                "Uploads are disabled until a malware scanner is configured"));
        var temp = store.newTempFile();
        try {
            var sha = copyWithLimit(content, temp);
            long size = Files.size(temp);
            if (size == 0) {
                throw reject(ownerType, name, "EMPTY_FILE", "The file is empty");
            }
            byte[] head;
            try (var in = Files.newInputStream(temp)) {
                head = in.readNBytes(64 * 1024);
            }
            if (!FileTypes.contentMatches(kind, head)) {
                throw reject(ownerType, name, "CONTENT_MISMATCH", "The file content does not match its extension");
            }
            if (kind == FileTypes.Kind.DOCX || kind == FileTypes.Kind.XLSX || kind == FileTypes.Kind.PPTX) {
                try (var in = Files.newInputStream(temp)) {
                    var problem = FileTypes.ooxmlProblem(kind, in);
                    if (problem.isPresent()) {
                        throw reject(ownerType, name, "INVALID_DOCUMENT", problem.get());
                    }
                }
            }
            var verdict = mal.scan(temp);
            if (!verdict.clean()) {
                audit.recordIndependently(AuditEntry.of("documents", "attachments", "MALWARE_DETECTED")
                        .object(ownerType, ownerRef).outcome(AuditEntry.Outcome.DENIED).severity(AuditEntry.Severity.CRITICAL)
                        .alert().reason(verdict.signature()).after(Map.of("fileName", name, "sha256", sha, "engine", mal.engine()))
                        .build());
                throw new Errors.RuleViolation("MALWARE_DETECTED", "The file was rejected by the malware scanner");
            }
            store.put(sha, temp);
            var a = attachments.save(new Attachment(ownerType, ownerRef, name, kind.contentType, size, sha, mal.engine(),
                    RequestContext.current().actorUserId(), clock.now()));
            audit.record(AuditEntry.of("documents", "attachments", "ATTACHMENT_UPLOADED").object("Attachment", a.getPublicId())
                    .transactionRef(ownerType + ":" + ownerRef)
                    .after(Map.of("fileName", name, "contentType", kind.contentType, "sizeBytes", size, "sha256", sha,
                            "scanEngine", mal.engine()))
                    .build());
            return a.view();
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    @Override
    public InputStream open(UUID attachmentId) throws IOException {
        var a = attachments.findByPublicId(attachmentId).orElseThrow(() -> new Errors.NotFound("Attachment"));
        return verified(a);
    }

    @Override
    @Transactional(readOnly = true)
    public StoredFile describe(UUID attachmentId) {
        return attachments.findByPublicId(attachmentId).map(Attachment::view).orElseThrow(() -> new Errors.NotFound("Attachment"));
    }

    /** Download for a user: the owning module's policy decides; denied by default. Downloads are audited. */
    @Transactional
    public Download download(UUID attachmentId) throws IOException {
        var a = attachments.findByPublicId(attachmentId).orElseThrow(() -> new Errors.NotFound("Attachment"));
        var policy = policies.get(a.getOwnerType());
        if (policy == null || !policy.canRead(a.getOwnerRef())) {
            audit.recordIndependently(AuditEntry.of("documents", "attachments", "ATTACHMENT_DOWNLOAD_DENIED")
                    .object("Attachment", attachmentId).outcome(AuditEntry.Outcome.DENIED).severity(AuditEntry.Severity.MEDIUM)
                    .build());
            throw new Errors.NotFound("Attachment"); // do not reveal that it exists
        }
        audit.record(AuditEntry.of("documents", "attachments", "ATTACHMENT_DOWNLOADED").object("Attachment", attachmentId)
                .transactionRef(a.getOwnerType() + ":" + a.getOwnerRef()).build());
        return new Download(a.view(), verified(a));
    }

    record Download(StoredFile file, InputStream content) {
    }

    /** Streams the stored bytes and fails at end of stream if they no longer match the recorded hash. */
    private InputStream verified(Attachment a) throws IOException {
        var digest = sha256();
        var raw = new DigestInputStream(store.get(a.getSha256()), digest);
        return new java.io.FilterInputStream(raw) {
            private boolean checked;

            @Override
            public int read() throws IOException {
                int b = super.read();
                if (b < 0) check();
                return b;
            }

            @Override
            public int read(byte[] buf, int off, int len) throws IOException {
                int n = super.read(buf, off, len);
                if (n < 0) check();
                return n;
            }

            private void check() throws IOException {
                if (!checked) {
                    checked = true;
                    if (!HexFormat.of().formatHex(digest.digest()).equals(a.getSha256())) {
                        throw new IOException("Stored file " + a.getPublicId() + " failed its integrity check");
                    }
                }
            }
        };
    }

    private String copyWithLimit(InputStream content, Path target) throws IOException {
        var digest = sha256();
        long total = 0;
        try (var in = new DigestInputStream(content, digest); var out = Files.newOutputStream(target)) {
            var buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) {
                    throw new Errors.RuleViolation("FILE_TOO_LARGE", "Files may be at most " + (maxBytes >> 20) + " MiB");
                }
                out.write(buf, 0, n);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private Errors.RuleViolation reject(String ownerType, String name, String code, String message) {
        audit.recordIndependently(AuditEntry.of("documents", "attachments", "ATTACHMENT_REJECTED").object(ownerType, null)
                .outcome(AuditEntry.Outcome.DENIED).severity(AuditEntry.Severity.LOW).reason(code + ": " + message)
                .after(Map.of("fileName", name)).build());
        return new Errors.RuleViolation(code, message);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
