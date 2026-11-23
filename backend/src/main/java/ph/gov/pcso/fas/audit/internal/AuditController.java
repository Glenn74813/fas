package ph.gov.pcso.fas.audit.internal;

import java.time.Instant;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/** Audit log viewer and chain verification for auditors (F §7). Every query is itself audited. */
@RestController
@RequestMapping("/api/v1/audit")
class AuditController {

    static final String READ = "aud:audit:read";
    static final String VERIFY = "aud:audit:verify";

    private final AuditReader reader;
    private final AuditVerifier verifier;
    private final AuditTrail trail;
    private final AccessGuard access;

    AuditController(AuditReader reader, AuditVerifier verifier, AuditTrail trail, AccessGuard access) {
        this.reader = reader;
        this.verifier = verifier;
        this.trail = trail;
        this.access = access;
    }

    record EventView(long seq, String id, Instant occurredAt, Long actorUserId, String actorName, String clientIp,
            String module, String submodule, String action, String objectType, String objectId, String transactionRef,
            String outcome, String severity, String reason, boolean alert, String before, String after) {

        static EventView of(StoredAuditEvent e) {
            return new EventView(e.seq(), e.publicId().toString(), e.occurredAt(), e.actorUserId(), e.actorName(),
                    e.clientIp(), e.module(), e.submodule(), e.action(), e.objectType(), e.objectId(), e.transactionRef(),
                    e.outcome(), e.severity(), e.reason(), e.alert(), e.beforeJson(), e.afterJson());
        }
    }

    @GetMapping("/events")
    @Transactional
    public List<EventView> search(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) String module,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) Long actorUserId,
            @RequestParam(required = false) String objectType,
            @RequestParam(required = false) String objectId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        access.require(READ);
        var filter = new AuditReader.Filter(from, to, module, action, actorUserId, objectType, objectId);
        int pageSize = Math.min(Math.max(size, 1), 200);
        trail.record(AuditEntry.of("audit", "viewer", "AUDIT_QUERIED").after(filter).build());
        return reader.search(filter, Math.max(page, 0), pageSize).stream().map(EventView::of).toList();
    }

    @GetMapping("/verify")
    @Transactional
    public AuditVerifier.Result verify() {
        access.require(VERIFY);
        var result = verifier.verify();
        var entry = AuditEntry.of("audit", "chain", "AUDIT_CHAIN_VERIFIED").after(result);
        if (!result.intact()) {
            entry.outcome(AuditEntry.Outcome.FAILED).severity(AuditEntry.Severity.CRITICAL).alert();
        }
        trail.record(entry.build());
        return result;
    }
}
