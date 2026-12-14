package ph.gov.pcso.fas.workflow.internal;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Date-bounded delegation of one's own approval authority (MP §15, F §5), e.g. an officer-in-charge during leave.
 * The delegate acts with the delegator's authority; both are subject to separation of duties, every action records
 * both identities, and delegations are not transitive (a delegate cannot pass on authority they only borrowed).
 */
@Service
class DelegationService {

    static final String CREATE = "wf:delegation:create";
    static final String MANAGE = "wf:delegation:manage";

    private final DelegationRepository delegations;
    private final UserDirectory users;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final AuditTrail audit;

    DelegationService(DelegationRepository delegations, UserDirectory users, AccessGuard access, BusinessClock clock,
            AuditTrail audit) {
        this.delegations = delegations;
        this.users = users;
        this.access = access;
        this.clock = clock;
        this.audit = audit;
    }

    record DelegationView(UUID id, String delegatorName, String delegateName, String documentType, LocalDate validFrom,
            LocalDate validTo, String reason, String status, boolean mine) {
    }

    @Transactional
    public DelegationView create(UUID delegatePublicId, String documentType, LocalDate from, LocalDate to, String reason) {
        // OFFICE permission: a branch approver may delegate too; the delegate acts only within the delegator's own scope (Inc 166)
        access.requireAny(CREATE);
        long delegator = actor();
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State why authority is delegated (e.g. leave, travel)");
        }
        var delegate = users.findByPublicId(delegatePublicId).filter(UserDirectory.UserRef::active)
                .orElseThrow(() -> new Errors.NotFound("Active user"));
        if (delegate.id() == delegator) {
            throw new Errors.RuleViolation("SELF_DELEGATION", "You cannot delegate to yourself");
        }
        var start = from == null ? clock.today() : from;
        if (to == null || to.isBefore(start)) {
            throw new Errors.RuleViolation("INVALID_PERIOD", "A delegation needs an end date on or after its start");
        }
        if (to.isBefore(clock.today())) {
            throw new Errors.RuleViolation("INVALID_PERIOD", "The delegation would already have ended");
        }
        var d = delegations.save(new Delegation(delegator, delegate.id(), blankToNull(documentType), start, to,
                reason.trim(), delegator, clock.now()));
        audit.record(AuditEntry.of("workflow", "delegations", "DELEGATION_CREATED").object("Delegation", d.getPublicId())
                .severity(AuditEntry.Severity.MEDIUM).reason(reason)
                .after(Map.of("delegator", delegator, "delegate", delegate.id(), "documentType", String.valueOf(documentType),
                        "from", start.toString(), "to", to.toString())).build());
        return view(d, delegator);
    }

    @Transactional
    public DelegationView revoke(UUID id, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        var d = delegations.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Delegation"));
        long actor = actor();
        if (d.getDelegatorUserId() != actor) {
            access.require(MANAGE);
        }
        d.revoke(clock.now());
        audit.record(AuditEntry.of("workflow", "delegations", "DELEGATION_REVOKED").object("Delegation", id)
                .reason(reason).build());
        return view(d, actor);
    }

    @Transactional(readOnly = true)
    public List<DelegationView> mine() {
        long actor = actor();
        return delegations.findInvolving(actor).stream().map(d -> view(d, actor)).toList();
    }

    /** Delegators whose authority {@code delegate} may exercise today for {@code documentType}. */
    @Transactional(readOnly = true)
    public List<Long> activeDelegatorsOf(long delegate, String documentType) {
        return delegations.findActiveFor(delegate, documentType, clock.today()).stream()
                .map(Delegation::getDelegatorUserId).distinct().toList();
    }

    /** Delegates who may exercise {@code delegator}'s authority today for {@code documentType}. */
    @Transactional(readOnly = true)
    public List<Long> activeDelegatesOf(long delegator, String documentType) {
        return delegations.findActiveFrom(delegator, documentType, clock.today()).stream()
                .map(Delegation::getDelegateUserId).distinct().toList();
    }

    private DelegationView view(Delegation d, long viewer) {
        return new DelegationView(d.getPublicId(), name(d.getDelegatorUserId()), name(d.getDelegateUserId()),
                d.getDocumentType(), d.getValidFrom(), d.getValidTo(), d.getReason(), d.getStatus().name(),
                d.getDelegatorUserId() == viewer);
    }

    private String name(long id) {
        return users.find(id).map(UserDirectory.UserRef::displayName).orElse("User " + id);
    }

    private static long actor() {
        var id = RequestContext.current().actorUserId();
        if (id == null) {
            throw new Errors.Forbidden("authenticated FAS user");
        }
        return id;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
