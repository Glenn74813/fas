package ph.gov.pcso.fas.organization.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.context.event.EventListener;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/** A request for a new fund, applied when another person approves it. */
@Entity
@Table(name = "fund_request", schema = "org")
class FundRequest extends BaseEntity {
    @Column(name = "code", nullable = false, updatable = false, length = 30)
    private String code;
    @Column(name = "name", nullable = false, updatable = false, length = 100)
    private String name;
    @Column(name = "reason", nullable = false, updatable = false, length = 1000)
    private String reason;
    @Column(name = "status", nullable = false, length = 10)
    private String status = "PENDING";
    @Column(name = "requested_by", nullable = false, updatable = false)
    private long requestedBy;
    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;
    @Column(name = "decided_by")
    private Long decidedBy;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;

    protected FundRequest() {
    }

    FundRequest(String code, String name, String reason, long requestedBy, Instant requestedAt) {
        this.code = code;
        this.name = name;
        this.reason = reason;
        this.requestedBy = requestedBy;
        this.requestedAt = requestedAt;
    }

    void decided(String status, Long by, String reason, Instant now) {
        this.status = status;
        this.decidedBy = by;
        this.decidedAt = now;
        this.decisionReason = reason;
    }

    String getCode() {
        return code;
    }

    String getName() {
        return name;
    }

    String getReason() {
        return reason;
    }

    String getStatus() {
        return status;
    }

    Instant getRequestedAt() {
        return requestedAt;
    }

    String getDecisionReason() {
        return decisionReason;
    }
}

interface FundRequestRepository extends JpaRepository<FundRequest, Long> {
    Optional<FundRequest> findByPublicId(UUID id);

    boolean existsByCodeAndStatus(String code, String status);

    List<FundRequest> findAllByOrderByRequestedAtDesc();
}

/**
 * New funds (e.g. a Printing Cost Fund, CL-011): requested by Accounting with the authority for it and approved by
 * another person ({@value #WORKFLOW}), so a fund no longer needs a migration. Funds are never deleted.
 */
@Service
class FundRequestService {

    static final String WORKFLOW = "ORG_FUND";
    static final String REQUEST = "org:fund:request";
    private static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]{1,29}$");

    record FundInput(String code, String name, String reason) {
    }

    record RequestView(UUID id, String code, String name, String reason, String status, Instant requestedAt, String decisionReason) {
    }

    private final FundRequestRepository requests;
    private final FundRepository funds;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    FundRequestService(FundRequestRepository requests, FundRepository funds, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser,
            BusinessClock clock, AuditTrail audit) {
        this.requests = requests;
        this.funds = funds;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    @Transactional
    public RequestView request(FundInput in) {
        access.require(REQUEST);
        var code = in.code() == null ? "" : in.code().trim().toUpperCase(Locale.ROOT);
        if (!CODE.matcher(code).matches()) {
            throw new Errors.RuleViolation("INVALID_CODE", "Fund codes are 2-30 characters: A-Z, 0-9 and '_', starting with a letter");
        }
        if (in.name() == null || in.name().isBlank() || in.name().length() > 100) {
            throw new Errors.RuleViolation("REQUIRED", "Give the fund's name, up to 100 characters");
        }
        if (in.reason() == null || in.reason().isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the authority for the new fund (e.g. the board resolution)");
        }
        if (funds.existsById(code) || requests.existsByCodeAndStatus(code, "PENDING")) {
            throw new Errors.Conflict("FUND_EXISTS", "Fund " + code + " already exists or is awaiting approval");
        }
        var r = requests.save(new FundRequest(code, in.name().trim(), in.reason().trim(), currentUser.requireId(), Instant.from(clock.now())));
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, r.getPublicId().toString(), "New fund " + code + " · " + r.getName(), null, null, null, null,
                Set.of()));
        audit.record(AuditEntry.of("organization", "funds", "FUND_REQUESTED").object("Fund", code).reason(r.getReason()).build());
        return view(r);
    }

    @Transactional(readOnly = true)
    public List<RequestView> list() {
        access.require(OrgService.READ);
        return requests.findAllByOrderByRequestedAtDesc().stream().map(FundRequestService::view).toList();
    }

    @EventListener
    @Transactional
    void on(WorkflowEvents.InstanceCompleted e) {
        if (!WORKFLOW.equals(e.documentType())) {
            return;
        }
        var r = requests.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        if (!"PENDING".equals(r.getStatus())) {
            return;
        }
        switch (e.outcome()) {
            case APPROVED -> {
                if (funds.existsById(r.getCode())) {
                    throw new Errors.Conflict("FUND_EXISTS", "Fund " + r.getCode() + " exists already; reject this request");
                }
                funds.save(new Fund(r.getCode(), r.getName()));
                r.decided("APPROVED", e.actorUserId(), e.reason(), clock.now());
            }
            case REJECTED, RETURNED -> r.decided("REJECTED", e.actorUserId(), e.reason(), clock.now());
            case CANCELLED -> r.decided("CANCELLED", e.actorUserId(), e.reason(), clock.now());
        }
        audit.record(AuditEntry.of("organization", "funds", "FUND_" + r.getStatus()).object("Fund", r.getCode())
                .severity(AuditEntry.Severity.HIGH).reason(e.reason()).after(Map.of("name", r.getName())).build());
    }

    private static RequestView view(FundRequest r) {
        return new RequestView(r.getPublicId(), r.getCode(), r.getName(), r.getReason(), r.getStatus(), r.getRequestedAt(), r.getDecisionReason());
    }
}

@RestController
@RequestMapping("/api/v1/org/fund-requests")
class FundRequestController {

    private final FundRequestService requests;

    FundRequestController(FundRequestService requests) {
        this.requests = requests;
    }

    @GetMapping
    public List<FundRequestService.RequestView> list() {
        return requests.list();
    }

    @PostMapping
    public FundRequestService.RequestView request(@RequestBody FundRequestService.FundInput b) {
        return requests.request(b);
    }
}
