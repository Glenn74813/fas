package ph.gov.pcso.fas.procurement.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.AttachmentAccessPolicy;
import ph.gov.pcso.fas.documents.AttachmentApi;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/** Procurement constants shared by its services. */
final class Proc {
    static final String MODULE = "procurement";
    static final String READ = "proc:read";
    static final String OWNER = "PROCUREMENT";

    private Proc() {
    }
}

/** PCSO's PR categories for reports ({@value #KEY}, TOR 24.1.4); a PR must use one once PCSO has approved the list. */
@Component
class PrCategories {

    static final String KEY = "proc.pr-categories";

    record Category(String code, String name) {
    }

    private final ConfigLookup config;
    private final ObjectMapper mapper;

    PrCategories(ConfigLookup config, ObjectMapper mapper) {
        this.config = config;
        this.mapper = mapper;
    }

    List<Category> on(LocalDate date) {
        return config.effective(KEY, date).map(v -> parse(v.value(), mapper, new ArrayList<>())).orElse(List.of());
    }

    static List<Category> parse(String json, ObjectMapper mapper, List<String> problems) {
        try {
            var list = mapper.readValue(json, new TypeReference<List<Category>>() {
            });
            var codes = new HashSet<String>();
            for (var c : list) {
                if (c.code() == null || c.code().isBlank() || c.name() == null || c.name().isBlank() || !codes.add(c.code())) {
                    problems.add("Every category needs a unique code and a name");
                }
            }
            return list;
        } catch (Exception e) {
            problems.add(KEY + " must be a JSON list of {code, name}");
            return List.of();
        }
    }
}

/** Checks proposed PR categories (kept apart from {@link PrCategories}, which reads the setting). */
@Component
class ProcConfigValidator implements ConfigValueValidator {

    private final ObjectMapper mapper;

    ProcConfigValidator(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public boolean supports(String key) {
        return PrCategories.KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        var problems = new ArrayList<String>();
        PrCategories.parse(value, mapper, problems);
        return problems;
    }
}

/** Who may download PR and PO attachments: holders of {@value Proc#READ}. */
@Component
class ProcAttachmentPolicy implements AttachmentAccessPolicy {

    private final AccessGuard access;
    private final PurchaseRequestRepository prs;
    private final PurchaseOrderRepository pos;

    ProcAttachmentPolicy(AccessGuard access, PurchaseRequestRepository prs, PurchaseOrderRepository pos) {
        this.access = access;
        this.prs = prs;
        this.pos = pos;
    }

    @Override
    public String ownerType() {
        return Proc.OWNER;
    }

    /** Only for the PR's or PO's office and fund (Inc 166); owner refs are "PR:<id>" or "PO:<id>". */
    @Override
    public boolean canRead(String ownerRef) {
        if (ownerRef == null || ownerRef.indexOf(':') < 0) {
            return false;
        }
        UUID id;
        try {
            id = UUID.fromString(ownerRef.substring(ownerRef.indexOf(':') + 1));
        } catch (IllegalArgumentException e) {
            return false;
        }
        var kind = ownerRef.substring(0, ownerRef.indexOf(':'));
        if (kind.equals("PR")) {
            return prs.findByPublicId(id).map(p -> access.can(Proc.READ, AccessGuard.Scope.of(p.getOrgUnitId(), p.getFundCode()))).orElse(false);
        }
        if (kind.equals("PO")) {
            return pos.findByPublicId(id).map(p -> access.can(Proc.READ, AccessGuard.Scope.of(p.getOrgUnitId(), p.getFundCode()))).orElse(false);
        }
        return false;
    }
}

/** Stores and lists the files attached as the basis of a PR or PO (TOR 24.1.6, 24.2.11, 24.4). */
@Component
class ProcAttachments {

    record FileView(UUID id, String fileName, Instant uploadedAt) {
    }

    private final AttachmentApi attachments;
    private final ProcAttachmentRepository links;
    private final AuditTrail audit;

    ProcAttachments(AttachmentApi attachments, ProcAttachmentRepository links, AuditTrail audit) {
        this.attachments = attachments;
        this.links = links;
        this.audit = audit;
    }

    FileView attach(String kind, long ownerId, UUID ownerPublicId, String fileName, InputStream content, long by, Instant now) throws IOException {
        if (fileName == null || fileName.isBlank()) {
            throw new Errors.RuleViolation("FILE_REQUIRED", "Choose a file");
        }
        var stored = attachments.store(Proc.OWNER, kind + ":" + ownerPublicId, fileName, content);
        var link = links.save(new ProcAttachment(kind, ownerId, stored.id(), stored.fileName(), by, now));
        audit.record(AuditEntry.of(Proc.MODULE, kind.equals("PR") ? "requests" : "orders", "ATTACHMENT_ADDED")
                .object(kind.equals("PR") ? "PurchaseRequest" : "PurchaseOrder", ownerPublicId)
                .after(Map.of("file", stored.fileName(), "sha256", stored.sha256())).build());
        return new FileView(link.getAttachmentId(), link.getFileName(), link.getUploadedAt());
    }

    List<FileView> list(String kind, long ownerId) {
        return links.findByOwnerKindAndOwnerIdOrderByUploadedAtAsc(kind, ownerId).stream()
                .map(l -> new FileView(l.getAttachmentId(), l.getFileName(), l.getUploadedAt())).toList();
    }
}
