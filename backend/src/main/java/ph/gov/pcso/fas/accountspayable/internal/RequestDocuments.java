package ph.gov.pcso.fas.accountspayable.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.SupportingDocumentsApi;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The supporting documents of a Request for Payment (TOR 13.1; PD 1445 s.4(6); COA Circular 2012-001). The request names
 * its kind of claim; each scanned document is filed under what it is (e.g. "Delivery receipt") through the supporting
 * documents of the documents module (file type and content checked, malware scanned, at most the attachment size limit,
 * never removed); the checklist shows what the kind needs and what is still missing, and submission is refused until
 * the request is complete. The documents stay readable from the voucher prepared from the request, and count for its
 * own checklist.
 */
@Component
class RequestDocuments {

    static final String OWNER = "PAYMENT_REQUEST";

    /** The checklist of one request: what its kind of claim needs, what is filed and what is missing. */
    record Check(UUID requestId, String claimType, String claimName, boolean builtIn, List<String> required, List<String> missing, List<String> filed,
            int documents, boolean complete) {
    }

    private final JdbcClient jdbc;
    private final ClaimTypes claimTypes;
    private final SupportingDocumentsApi supporting;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final RequestDocumentPolicy policy;

    RequestDocuments(JdbcClient jdbc, ClaimTypes claimTypes, SupportingDocumentsApi supporting, AccessGuard access, CurrentUser currentUser,
            BusinessClock clock, AuditTrail audit, RequestDocumentPolicy policy) {
        this.policy = policy;
        this.jdbc = jdbc;
        this.claimTypes = claimTypes;
        this.supporting = supporting;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    private record Row(long id, String status, long requestedBy, String claimType, String rfpNo, Long dvId, long orgUnitId, String fundCode) {
    }

    private Row row(UUID id) {
        return jdbc.sql("SELECT id, status, requested_by, claim_type, rfp_no, dv_id, org_unit_id, fund_code FROM ap.payment_request WHERE public_id = :id")
                .param("id", id)
                .query((rs, n) -> new Row(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4), rs.getString(5),
                        rs.getObject(6) == null ? null : rs.getLong(6), rs.getLong(7), rs.getString(8)))
                .optional().orElseThrow(() -> new Errors.NotFound("Request for Payment"));
    }

    // --- the checklist ---

    @Transactional(readOnly = true)
    public Check check(UUID id) {
        if (!policy.canRead(id.toString())) {
            throw new Errors.NotFound("Request for Payment");
        }
        return check(id, row(id));
    }

    private Check check(UUID id, Row r) {
        var date = clock.today();
        var builtIn = !claimTypes.approvedOn(date);
        var filed = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        filed.addAll(supporting.kinds(OWNER, id.toString()));
        var older = jdbc.sql("SELECT COUNT(*) FROM ap.payment_request_attachment WHERE request_id = :r").param("r", r.id).query(Integer.class).single();
        var count = supporting.count(OWNER, id.toString()) + older;
        var type = r.claimType == null ? null : claimTypes.find(r.claimType, date).orElse(null);
        var required = type == null ? List.<String>of() : type.documents();
        var missing = required.stream().filter(d -> !filed.contains(d.trim())).toList();
        var complete = count > 0 && missing.isEmpty() && (type != null || builtIn);
        return new Check(id, r.claimType, type == null ? null : type.name(), builtIn, required, missing, new ArrayList<>(filed), count, complete);
    }

    /** The requester sets the kind of claim of a draft request. */
    @Transactional
    public Check setClaimType(UUID id, String code) {
        access.requireAny(PaymentRequestService.CREATE);
        var r = row(id);
        access.requireRecord(PaymentRequestService.CREATE, r.orgUnitId, r.fundCode, "Request for Payment");
        if (!"DRAFT".equals(r.status) || currentUser.requireId() != r.requestedBy) {
            throw new Errors.Conflict("RFP_NOT_DRAFT", "Only the requester changes the kind of claim, while the request is a draft");
        }
        var c = code == null || code.isBlank() ? null : claimTypes.find(code.trim(), clock.today())
                .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_CLAIM_TYPE", "Choose one of the listed kinds of claim"));
        jdbc.sql("UPDATE ap.payment_request SET claim_type = :c, row_version = row_version + 1 WHERE id = :r").param("c", c == null ? null : c.code())
                .param("r", r.id).update();
        audit.record(AuditEntry.of(VoucherService.MODULE, "payment-request", "RFP_CLAIM_TYPE").object("PaymentRequest", id)
                .after(Map.of("claimType", c == null ? "" : c.code())).build());
        return check(id, row(id));
    }

    /** Refuses submission of an incomplete request: no document at all, no kind under PCSO's list, or a document missing. */
    void requireComplete(UUID id) {
        var r = row(id);
        var c = check(id, r);
        var problems = new ArrayList<DomainException.Violation>();
        if (c.documents() == 0) {
            problems.add(new DomainException.Violation("attachments", "REQUIRED", "Attach the scanned supporting documents"));
        }
        if (c.claimName() == null && !c.builtIn()) {
            problems.add(new DomainException.Violation("claimType", "REQUIRED", "Choose the kind of claim so its supporting documents can be checked"));
        }
        if (!c.missing().isEmpty()) {
            problems.add(new DomainException.Violation("attachments", "MISSING", "Attach the supporting documents of the " + c.claimName().toLowerCase()
                    + ": " + String.join(", ", c.missing())));
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INCOMPLETE_REQUEST", "The request is not complete", problems);
        }
    }

    /** The kinds of document filed with the request a voucher was prepared from (none if it came from elsewhere). */
    Set<String> kindsForVoucher(long dvId) {
        var out = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        jdbc.sql("SELECT public_id FROM ap.payment_request WHERE dv_id = :dv").param("dv", dvId).query(UUID.class).list()
                .forEach(id -> out.addAll(supporting.kinds(OWNER, id.toString())));
        return out;
    }

    /** The kind of claim of the request a voucher is prepared from, to carry onto the voucher. */
    String claimTypeOf(long requestId) {
        return jdbc.sql("SELECT claim_type FROM ap.payment_request WHERE id = :r").param("r", requestId).query(String.class).optional().orElse(null);
    }
}

/** Who sees and who adds the supporting documents of a Request for Payment (owner type PAYMENT_REQUEST). */
@Component
class RequestDocumentPolicy implements ph.gov.pcso.fas.documents.SupportingDocumentPolicy {

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final CurrentUser currentUser;

    RequestDocumentPolicy(JdbcClient jdbc, AccessGuard access, CurrentUser currentUser) {
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
    }

    private record Row(String status, long requestedBy, long orgUnitId, String fundCode) {
    }

    private Row row(String ref) {
        UUID id;
        try {
            id = UUID.fromString(ref);
        } catch (IllegalArgumentException e) {
            throw new Errors.NotFound("Request for Payment");
        }
        return jdbc.sql("SELECT status, requested_by, org_unit_id, fund_code FROM ap.payment_request WHERE public_id = :id").param("id", id)
                .query((rs, n) -> new Row(rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getString(4))).optional().orElseThrow(() -> new Errors.NotFound("Request for Payment"));
    }

    // --- SupportingDocumentPolicy ---

    @Override
    public String ownerType() {
        return RequestDocuments.OWNER;
    }

    @Override
    public String ownerName() {
        return "Request for Payment";
    }

    /** The requester, holders of ap:rfp:read, and AP staff who voucher it (ap:dv:read). */
    @Override
    public boolean canRead(String ownerRef) {
        var r = row(ownerRef);
        return currentUser.requireId() == r.requestedBy() || access.scopeOf(PaymentRequestService.READ).allows(r.orgUnitId(), r.fundCode())
                || access.scopeOf(VoucherService.READ).allows(r.orgUnitId(), r.fundCode()); // readers of its office (Inc 165)
    }

    /** Only the requester, while the request is a draft. */
    @Override
    public boolean canAttach(String ownerRef) {
        var r = row(ownerRef);
        return "DRAFT".equals(r.status()) && currentUser.requireId() == r.requestedBy()
                && access.scopeOf(PaymentRequestService.CREATE).allows(r.orgUnitId(), r.fundCode());
    }

}
