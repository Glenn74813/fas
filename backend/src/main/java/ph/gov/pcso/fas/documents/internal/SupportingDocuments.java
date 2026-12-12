package ph.gov.pcso.fas.documents.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.AttachmentApi;
import ph.gov.pcso.fas.documents.SupportingDocumentPolicy;
import ph.gov.pcso.fas.documents.SupportingDocumentsApi;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** A file filed with a business document as one of its supporting documents. */
@Entity
@Table(name = "supporting_document", schema = "doc")
class SupportingDocument extends BaseEntity {
    @Column(name = "owner_type", nullable = false, updatable = false, length = 30)
    private String ownerType;
    @Column(name = "owner_ref", nullable = false, updatable = false, length = 100)
    private String ownerRef;
    @Column(name = "document_kind", nullable = false, updatable = false, length = 200)
    private String documentKind;
    @Column(name = "attachment_id", nullable = false, updatable = false)
    private UUID attachmentId;
    @Column(name = "file_name", nullable = false, updatable = false, length = 255)
    private String fileName;
    @Column(name = "uploaded_by", nullable = false, updatable = false)
    private long uploadedBy;
    @Column(name = "uploaded_at", nullable = false, updatable = false)
    private Instant uploadedAt;

    protected SupportingDocument() {
    }

    SupportingDocument(String ownerType, String ownerRef, String documentKind, UUID attachmentId, String fileName, long uploadedBy, Instant uploadedAt) {
        this.ownerType = ownerType;
        this.ownerRef = ownerRef;
        this.documentKind = documentKind;
        this.attachmentId = attachmentId;
        this.fileName = fileName;
        this.uploadedBy = uploadedBy;
        this.uploadedAt = uploadedAt;
    }

    String getDocumentKind() {
        return documentKind;
    }

    UUID getAttachmentId() {
        return attachmentId;
    }

    String getFileName() {
        return fileName;
    }

    long getUploadedBy() {
        return uploadedBy;
    }

    Instant getUploadedAt() {
        return uploadedAt;
    }
}

interface SupportingDocumentRepository extends JpaRepository<SupportingDocument, Long> {
    List<SupportingDocument> findByOwnerTypeAndOwnerRefOrderByUploadedAtAsc(String ownerType, String ownerRef);
}

/**
 * Supporting documents of vouchers, journals, invoices, receipts and liquidations (PD 1445 s.4(6)). Files are
 * validated and scanned like every attachment; they cannot be removed, so what supported a claim stays on record.
 */
@Service
class SupportingDocumentService implements SupportingDocumentsApi {

    record DocumentView(UUID attachmentId, String kind, String fileName, String uploadedBy, Instant uploadedAt) {
    }

    record Listing(String ownerName, boolean canAttach, List<DocumentView> documents) {
    }

    private final SupportingDocumentRepository documents;
    private final Map<String, SupportingDocumentPolicy> policies;
    private final AttachmentApi attachments;
    private final ph.gov.pcso.fas.shared.security.UserDirectory users;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    SupportingDocumentService(SupportingDocumentRepository documents, List<SupportingDocumentPolicy> policies, AttachmentApi attachments,
            ph.gov.pcso.fas.shared.security.UserDirectory users, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.documents = documents;
        this.policies = policies.stream().collect(Collectors.toMap(SupportingDocumentPolicy::ownerType, Function.identity()));
        this.attachments = attachments;
        this.users = users;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    private SupportingDocumentPolicy policy(String ownerType) {
        var p = policies.get(ownerType);
        if (p == null) {
            throw new Errors.NotFound("Document type " + ownerType);
        }
        return p;
    }

    @Transactional(readOnly = true)
    public Listing list(String ownerType, String ownerRef) {
        var p = policy(ownerType);
        if (!p.canRead(ownerRef)) {
            throw new Errors.Forbidden("You may not see the supporting documents of this " + p.ownerName().toLowerCase());
        }
        boolean attach;
        try {
            attach = p.canAttach(ownerRef);
        } catch (Errors.Forbidden e) {
            attach = false;
        }
        return new Listing(p.ownerName(), attach, documents.findByOwnerTypeAndOwnerRefOrderByUploadedAtAsc(ownerType, ownerRef).stream()
                .map(d -> new DocumentView(d.getAttachmentId(), d.getDocumentKind(), d.getFileName(),
                        users.find(d.getUploadedBy()).map(ph.gov.pcso.fas.shared.security.UserDirectory.UserRef::displayName).orElse(null), d.getUploadedAt()))
                .toList());
    }

    @Transactional
    public DocumentView attach(String ownerType, String ownerRef, String kind, String fileName, java.io.InputStream content) throws IOException {
        var p = policy(ownerType);
        if (!p.canAttach(ownerRef)) {
            throw new Errors.Forbidden("You may not add supporting documents to this " + p.ownerName().toLowerCase());
        }
        if (kind == null || kind.isBlank() || kind.length() > 200) {
            throw new Errors.RuleViolation("REQUIRED", "Say what the document is, e.g. Sales invoice (up to 200 characters)");
        }
        var stored = attachments.store(ownerType, ownerRef, fileName, content);
        var d = documents.save(new SupportingDocument(ownerType, ownerRef, kind.trim(), stored.id(), stored.fileName(), currentUser.requireId(),
                Instant.from(clock.now())));
        audit.record(AuditEntry.of("documents", "supporting-documents", "SUPPORTING_DOCUMENT_ADDED").object(ownerType, ownerRef)
                .after(Map.of("kind", kind.trim(), "file", stored.fileName())).build());
        return new DocumentView(d.getAttachmentId(), d.getDocumentKind(), d.getFileName(), null, d.getUploadedAt());
    }

    @Override
    @Transactional(readOnly = true)
    public Set<String> kinds(String ownerType, String ownerRef) {
        return documents.findByOwnerTypeAndOwnerRefOrderByUploadedAtAsc(ownerType, ownerRef).stream().map(SupportingDocument::getDocumentKind)
                .collect(Collectors.toCollection(() -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER)));
    }

    @Override
    @Transactional(readOnly = true)
    public int count(String ownerType, String ownerRef) {
        return documents.findByOwnerTypeAndOwnerRefOrderByUploadedAtAsc(ownerType, ownerRef).size();
    }
}

@RestController
@RequestMapping("/api/v1/supporting-documents")
class SupportingDocumentController {

    private final SupportingDocumentService documents;

    SupportingDocumentController(SupportingDocumentService documents) {
        this.documents = documents;
    }

    @GetMapping("/{ownerType}/{ownerRef}")
    public SupportingDocumentService.Listing list(@PathVariable String ownerType, @PathVariable String ownerRef) {
        return documents.list(ownerType, ownerRef);
    }

    @PostMapping(value = "/{ownerType}/{ownerRef}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SupportingDocumentService.DocumentView attach(@PathVariable String ownerType, @PathVariable String ownerRef, @RequestParam String kind,
            @RequestPart("file") MultipartFile file) throws IOException {
        try (var in = file.getInputStream()) {
            return documents.attach(ownerType, ownerRef, kind, file.getOriginalFilename(), in);
        }
    }
}
