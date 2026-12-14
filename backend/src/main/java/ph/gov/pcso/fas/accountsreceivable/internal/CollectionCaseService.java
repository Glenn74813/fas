package ph.gov.pcso.fas.accountsreceivable.internal;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.AttachmentApi;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Collection efforts on a debtor (TOR 25.3.1; MP-8.3-06, MP-8.3-08): one open case per agent or employee, with a
 * dated log of activities (calls, visits, letters, payment arrangements) and their supporting documents. Wage and
 * bank garnishment and endorsement for legal action are recorded only by holders of {@value #LEGAL}; endorsement
 * marks the case as under legal action. Entries are never edited or deleted.
 */
@Service
class CollectionCaseService {

    static final String MANAGE = "ar:collection:manage";
    static final String LEGAL = "ar:collection:legal";
    static final String OWNER = "AR_COLLECTION";
    static final Set<String> TYPES = Set.of("CALL", "VISIT", "LETTER", "PAYMENT_ARRANGEMENT", "WAGE_GARNISHMENT", "BANK_GARNISHMENT",
            "LEGAL_ENDORSEMENT", "OTHER");
    static final Set<String> LEGAL_TYPES = Set.of("WAGE_GARNISHMENT", "BANK_GARNISHMENT", "LEGAL_ENDORSEMENT");

    private final CollectionCaseRepository cases;
    private final CollectionActionRepository actions;
    private final AgentRepository agents;
    private final EmployeeRepository employees;
    private final ReceivableService receivables;
    private final CashAdvanceRepository advances;
    private final LetterService letters;
    private final AttachmentApi attachments;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    CollectionCaseService(CollectionCaseRepository cases, CollectionActionRepository actions, AgentRepository agents, EmployeeRepository employees,
            ReceivableService receivables, CashAdvanceRepository advances, LetterService letters, AttachmentApi attachments, AccessGuard access,
            CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.cases = cases;
        this.actions = actions;
        this.agents = agents;
        this.employees = employees;
        this.receivables = receivables;
        this.advances = advances;
        this.letters = letters;
        this.attachments = attachments;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record ActionView(UUID id, String actionType, LocalDate actionDate, String notes, BigDecimal amount, String reference, UUID attachmentId,
            String attachmentName) {
    }

    record CaseView(UUID id, String debtorType, String debtorCode, String debtorName, BigDecimal balance, String status, Instant openedAt,
            Instant closedAt, String closeReason, List<ActionView> actions, List<LetterService.LetterView> letters) {
    }

    private record Debtor(String type, long id, String code, String name, long unitId) {
    }

    @Transactional
    public CaseView open(String debtorType, String debtorCode) {
        access.requireAny(MANAGE);
        var d = debtor(debtorType, debtorCode);
        ArScopes.requireUnit(access, MANAGE, d.unitId(), "AGENT".equals(d.type()) ? "Agency " + d.code() : "Employee " + d.code());
        if (cases.openFor(d.type(), d.id()).isPresent()) {
            throw new Errors.Conflict("CASE_OPEN", "A collection case for " + d.code() + " is already open");
        }
        var c = cases.save(new CollectionCase(d.type(), d.id(), currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of(AgentService.MODULE, "collections", "CASE_OPENED").object("CollectionCase", c.getPublicId())
                .transactionRef(d.code()).build());
        return view(c, true);
    }

    record ActionInput(String actionType, LocalDate actionDate, String notes, BigDecimal amount, String reference) {
    }

    @Transactional
    public CaseView record(UUID caseId, ActionInput in) {
        access.requireAny(MANAGE);
        var type = in.actionType() == null ? "" : in.actionType().trim().toUpperCase(Locale.ROOT);
        if (!TYPES.contains(type)) {
            throw new Errors.RuleViolation("INVALID_ACTION", "Activity type is one of " + TYPES);
        }
        if (LEGAL_TYPES.contains(type)) {
            access.requireAny(LEGAL); // garnishment and legal recovery only by authorized personnel (MP-8.3-08)
        }
        if (in.notes() == null || in.notes().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Describe the activity");
        }
        var date = in.actionDate() == null ? clock.today() : in.actionDate();
        if (date.isAfter(clock.today())) {
            throw new Errors.RuleViolation("FUTURE_DATE", "An activity cannot be dated in the future");
        }
        if (in.amount() != null && in.amount().signum() < 0) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "The amount cannot be negative");
        }
        var c = cases.findByPublicId(caseId).orElseThrow(() -> new Errors.NotFound("Collection case"));
        requireCase(MANAGE, c);
        if (LEGAL_TYPES.contains(type)) {
            requireCase(LEGAL, c);
        }
        c.requireOpen();
        var a = actions.save(new CollectionAction(c.getId(), type, date, in.notes().trim(), in.amount(),
                in.reference() == null || in.reference().isBlank() ? null : in.reference().trim(), currentUser.requireId(), clock.now()));
        if ("LEGAL_ENDORSEMENT".equals(type)) {
            c.endorsedForLegal();
        }
        audit.record(AuditEntry.of(AgentService.MODULE, "collections", "COLLECTION_" + type).object("CollectionCase", c.getPublicId())
                .severity(LEGAL_TYPES.contains(type) ? AuditEntry.Severity.HIGH : AuditEntry.Severity.INFO)
                .after(Map.of("action", a.getPublicId().toString(), "date", date.toString())).build());
        return view(c, true);
    }

    /** Stores the supporting document of an activity (scanned and validated by the documents module). */
    @Transactional
    public ActionView attach(UUID actionId, String fileName, InputStream content) throws IOException {
        access.requireAny(MANAGE);
        var a = actions.findByPublicId(actionId).orElseThrow(() -> new Errors.NotFound("Collection activity"));
        var c = cases.findById(a.getCaseId()).orElseThrow();
        requireCase(MANAGE, c, "Collection activity");
        if (LEGAL_TYPES.contains(a.getActionType())) {
            requireCase(LEGAL, c, "Collection activity");
        }
        var stored = attachments.store(OWNER, a.getPublicId().toString(), fileName, content);
        a.attached(stored.id());
        audit.record(AuditEntry.of(AgentService.MODULE, "collections", "COLLECTION_DOCUMENT_ATTACHED").object("CollectionAction", a.getPublicId())
                .after(Map.of("file", stored.fileName(), "sha256", stored.sha256())).build());
        return view(a);
    }

    @Transactional
    public CaseView close(UUID caseId, String reason) {
        access.requireAny(MANAGE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State why the case is closed (e.g. paid in full)");
        }
        var c = cases.findByPublicId(caseId).orElseThrow(() -> new Errors.NotFound("Collection case"));
        requireCase(MANAGE, c);
        if ("LEGAL".equals(c.getStatus())) {
            requireCase(LEGAL, c);
        }
        c.close(reason.trim(), clock.now());
        audit.record(AuditEntry.of(AgentService.MODULE, "collections", "CASE_CLOSED").object("CollectionCase", c.getPublicId()).reason(reason).build());
        return view(c, true);
    }

    @Transactional(readOnly = true)
    public List<CaseView> list() {
        var visible = access.requireAny(AgentService.READ);
        return cases.findAllByOrderByOpenedAtDesc().stream().filter(c -> visible.everything() || visible.allowsUnit(debtorUnit(c)))
                .map(c -> view(c, false)).toList();
    }

    @Transactional(readOnly = true)
    public CaseView get(UUID id) {
        access.requireAny(AgentService.READ);
        var c = cases.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Collection case"));
        requireCase(AgentService.READ, c);
        return view(c, true);
    }

    /** A case belongs to its debtor's office: the agent's branch or the employee's office (Inc 165). */
    long debtorUnit(CollectionCase c) {
        return "AGENT".equals(c.getDebtorType()) ? agents.findById(c.getDebtorId()).orElseThrow().getBranchUnitId()
                : employees.findById(c.getDebtorId()).orElseThrow().getOrgUnitId();
    }

    private void requireCase(String permission, CollectionCase c) {
        requireCase(permission, c, "Collection case");
    }

    private void requireCase(String permission, CollectionCase c, String what) {
        ArScopes.requireUnit(access, permission, debtorUnit(c), what);
    }

    private Debtor debtor(String type, String code) {
        var t = type == null ? "" : type.trim().toUpperCase(Locale.ROOT);
        var c = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        return switch (t) {
            case "AGENT" -> agents.findByAgencyCode(c).map(a -> new Debtor(t, a.getId(), a.getAgencyCode(), a.getAgencyName(), a.getBranchUnitId()))
                    .orElseThrow(() -> new Errors.NotFound("Agency " + code));
            case "EMPLOYEE" -> employees.findByEmployeeNo(c).map(e -> new Debtor(t, e.getId(), e.getEmployeeNo(), e.getName(), e.getOrgUnitId()))
                    .orElseThrow(() -> new Errors.NotFound("Employee " + code));
            default -> throw new Errors.RuleViolation("INVALID_DEBTOR_TYPE", "The debtor is an AGENT or an EMPLOYEE");
        };
    }

    private CaseView view(CollectionCase c, boolean detail) {
        String code;
        String name;
        BigDecimal balance;
        if ("AGENT".equals(c.getDebtorType())) {
            var a = agents.findById(c.getDebtorId()).orElseThrow();
            code = a.getAgencyCode();
            name = a.getAgencyName();
            balance = receivables.openTotal(a.getId());
        } else {
            var e = employees.findById(c.getDebtorId()).orElseThrow();
            code = e.getEmployeeNo();
            name = e.getName();
            balance = advances.findByEmployeeIdOrderByCaDateAsc(e.getId()).stream().filter(x -> "OUTSTANDING".equals(x.getStatus()))
                    .map(CashAdvance::unliquidated).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
        return new CaseView(c.getPublicId(), c.getDebtorType(), code, name, balance, c.getStatus(), c.getOpenedAt(), c.getClosedAt(), c.getCloseReason(),
                detail ? actions.findByCaseIdOrderByActionDateAscIdAsc(c.getId()).stream().map(this::view).toList() : List.of(),
                detail ? letters.releasedTo(c.getDebtorType(), c.getDebtorId()) : List.of());
    }

    private ActionView view(CollectionAction a) {
        return new ActionView(a.getPublicId(), a.getActionType(), a.getActionDate(), a.getNotes(), a.getAmount(), a.getReference(), a.getAttachmentId(),
                a.getAttachmentId() == null ? null : attachments.describe(a.getAttachmentId()).fileName());
    }
}
