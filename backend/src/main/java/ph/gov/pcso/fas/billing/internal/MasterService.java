package ph.gov.pcso.fas.billing.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.AttachmentAccessPolicy;
import ph.gov.pcso.fas.documents.AttachmentApi;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * The customer master (TOR 26.5) and the templates for bills, e-invoices and e-receipts (TOR 26.2.2, 26.3.2).
 * A template's layout names its title, header and footer lines (the information COA, BIR and PCSO require) and which
 * optional fields it shows; it can carry PCSO's logo, and is used only once approved ({@value Bill#TEMPLATE_WORKFLOW}).
 * Templates are versioned per kind like the document templates (TOR 1.22): each version is numbered, proposed by one
 * person and approved by another, takes effect on its effective date, and stays on record; a bill or e-document is
 * issued with the version in force on its date and keeps it. An earlier version comes back as a new proposal copying
 * it; a scheduled version can be retired before it takes effect; two versions can be compared.
 */
@Service
class MasterService {

    static final String LOGO_OWNER = "BILL_TEMPLATE";
    static final String TEMPLATE_APPROVE = "bill:template:approve";
    static final Set<String> FIELDS = Set.of("TIN", "ADDRESS", "DUE_DATE", "DISCOUNT", "TAX_BREAKDOWN", "BARCODE", "PAYMENT_DETAILS", "REFERENCE");

    private final CustomerRepository customers;
    private final TemplateRepository templates;
    private final AttachmentApi attachments;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ObjectMapper json;

    private final ph.gov.pcso.fas.systemconfiguration.DataValidation validation;
    private final ph.gov.pcso.fas.shared.security.UserDirectory users;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    MasterService(ph.gov.pcso.fas.systemconfiguration.DataValidation validation, CustomerRepository customers, TemplateRepository templates, AttachmentApi attachments, WorkflowApi workflow, AccessGuard access,
            CurrentUser currentUser, BusinessClock clock, AuditTrail audit, ObjectMapper json, ph.gov.pcso.fas.shared.security.UserDirectory users,
            org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        this.users = users;
        this.jdbc = jdbc;
        this.validation = validation;
        this.customers = customers;
        this.templates = templates;
        this.attachments = attachments;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.json = json;
    }

    // --- customers ---

    /** @param collectionInstructions how this customer pays (TOR 16.5); printed on its bills that give none; null keeps them on update */
    record CustomerInput(String customerNo, String name, String tin, String address, String email, String phone, String customerType, Boolean active,
            String collectionInstructions) {

        CustomerInput(String customerNo, String name, String tin, String address, String email, String phone, String customerType, Boolean active) {
            this(customerNo, name, tin, address, email, phone, customerType, active, null);
        }
    }

    record CustomerView(UUID id, String customerNo, String name, String tin, String address, String email, String phone, String customerType, String status,
            String collectionInstructions) {

        CustomerView(UUID id, String customerNo, String name, String tin, String address, String email, String phone, String customerType, String status) {
            this(id, customerNo, name, tin, address, email, phone, customerType, status, null);
        }
    }

    @Transactional
    public CustomerView saveCustomer(UUID id, CustomerInput in) {
        access.requireAny(Bill.CUSTOMER_MANAGE); // customers are shared master data of every office (Inc 165)
        Customer c;
        if (id == null) {
            var no = in.customerNo() == null ? "" : in.customerNo().trim().toUpperCase(Locale.ROOT);
            if (!no.matches("^[A-Z0-9][A-Z0-9-]{0,29}$")) {
                throw new Errors.RuleViolation("INVALID_CUSTOMER_NO", "A customer number of up to 30 letters, digits or '-'");
            }
            if (customers.findByCustomerNo(no).isPresent()) {
                throw new Errors.Conflict("DUPLICATE_CUSTOMER", "Customer " + no + " exists");
            }
            c = new Customer(no, clock.now());
        } else {
            c = customers.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Customer"));
        }
        if (in.name() == null || in.name().isBlank() || in.name().length() > 300) {
            throw new Errors.RuleViolation("REQUIRED", "The customer's name (up to 300 characters)");
        }
        var type = in.customerType() == null ? "" : in.customerType().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("INDIVIDUAL", "CORPORATION", "GOVERNMENT").contains(type) && !("INTERNAL".equals(type) && c.getOrgUnitId() != null)) {
            throw new Errors.RuleViolation("INVALID_TYPE", "The customer is an INDIVIDUAL, CORPORATION or GOVERNMENT (internal customers are created for an office)");
        }
        if (in.tin() != null && !in.tin().isBlank() && !in.tin().trim().matches("^[0-9-]{9,20}$")) {
            throw new Errors.RuleViolation("INVALID_TIN", "The TIN is digits (and '-')");
        }
        // TOR 1.11, 1.12: the user-defined rules for customers
        validation.enforce(BillingValidationTargets.CUSTOMER, clock.today(), ph.gov.pcso.fas.systemconfiguration.DataValidation.Subject.of(ph.gov.pcso.fas.systemconfiguration.DataValidation.values("customerNo", c.getCustomerNo(),
                "name", in.name().trim(), "customerType", type, "tin", blank(in.tin()), "address", blank(in.address()), "email", blank(in.email()),
                "phone", blank(in.phone()))), "customer");
        c.edit(in.name().trim(), blank(in.tin()), blank(in.address()), blank(in.email()), blank(in.phone()), type, in.active() == null || in.active(),
                clock.now());
        if (in.collectionInstructions() != null) {
            c.collectionInstructions(BillService.checkedText(in.collectionInstructions(), BillService.INSTRUCTIONS_MAX, "collection instructions"));
        }
        customers.save(c);
        audit.record(AuditEntry.of(Bill.MODULE, "customers", id == null ? "CUSTOMER_CREATED" : "CUSTOMER_UPDATED").object("Customer", c.getCustomerNo()).build());
        return view(c);
    }

    /** Search by number, name or part of it, TIN, telephone or address (TOR 26.1.3, 26.5.3). */
    @Transactional(readOnly = true)
    public List<CustomerView> customers(String q) {
        access.requireAny(Bill.READ);
        var like = q == null || q.isBlank() ? null : "%" + q.trim().toLowerCase(Locale.ROOT) + "%";
        return customers.search(like).stream().map(MasterService::view).toList();
    }

    static CustomerView view(Customer c) {
        return new CustomerView(c.getPublicId(), c.getCustomerNo(), c.getName(), c.getTin(), c.getAddress(), c.getEmail(), c.getPhone(), c.getCustomerType(),
                c.getStatus(), c.getCollectionInstructions());
    }

    // --- templates ---

    record Layout(String title, List<String> headerLines, List<String> footerLines, List<String> showFields) {
    }

    /**
     * @param status              PENDING, APPROVED (in force today), SCHEDULED (approved, takes effect later), SUPERSEDED,
     *                            REJECTED or RETIRED (withdrawn before it took effect)
     * @param effectiveFrom       the date an approved version takes effect (on a proposal, the date asked for; none means
     *                            "on approval")
     * @param restoredFromVersion the earlier version this one copies, when proposed as a restore
     */
    record TemplateView(UUID id, String kind, String name, Layout layout, UUID logoId, String status, boolean mine, String decisionReason, int versionNo,
            LocalDate effectiveFrom, String changeNote, Integer restoredFromVersion, String requestedBy, Instant requestedAt, String decidedBy,
            Instant decidedAt, String retiredBy, Instant retiredAt, String retireReason) {
    }

    @Transactional
    public TemplateView requestTemplate(String kind, String name, Layout layout) {
        return requestTemplate(kind, name, layout, null, null);
    }

    /** Proposes a new version of the kind's template, taking effect on {@code effectiveFrom} (or on approval). */
    @Transactional
    public TemplateView requestTemplate(String kind, String name, Layout layout, LocalDate effectiveFrom, String changeNote) {
        Template.Kind k;
        try {
            k = Template.Kind.valueOf(kind == null ? "" : kind.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("INVALID_KIND", "A template is for a BILL, E_INVOICE or E_RECEIPT");
        }
        return propose(k, name, layout, effectiveFrom, changeNote, null, null);
    }

    private TemplateView propose(Template.Kind k, String name, Layout layout, LocalDate effectiveFrom, String changeNote, Integer restoredFrom, UUID logo) {
        access.require(Bill.TEMPLATE_MANAGE);
        if (name == null || name.isBlank() || name.length() > 200) {
            throw new Errors.RuleViolation("REQUIRED", "Name the template");
        }
        if (changeNote != null && changeNote.length() > 1000) {
            throw new Errors.RuleViolation("TOO_LONG", "Say what changed in up to 1,000 characters");
        }
        if (effectiveFrom != null && effectiveFrom.isBefore(clock.today())) {
            throw new Errors.RuleViolation("EFFECTIVE_DATE_PAST", "A template version takes effect today or later; documents already issued keep theirs");
        }
        check(layout);
        String text;
        try {
            text = json.writeValueAsString(layout);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        var next = templates.maxVersion(k) + 1;
        var note = changeNote == null || changeNote.isBlank() ? null : changeNote.trim();
        var t = templates.save(new Template(k, next, name.trim(), text, currentUser.requireId(), clock.now(), effectiveFrom, note, restoredFrom));
        if (logo != null) {
            t.logo(logo);
        }
        workflow.start(new WorkflowApi.StartRequest(Bill.TEMPLATE_WORKFLOW, t.getPublicId().toString(), "Template " + t.getName() + " (" + k + ") version " + next
                + (restoredFrom == null ? "" : ", restores version " + restoredFrom) + (effectiveFrom == null ? "" : " from " + effectiveFrom)
                + (note == null ? "" : ": " + (note.length() > 80 ? note.substring(0, 79) + "…" : note)), null, null, null, null, Set.of()));
        var after = new java.util.HashMap<String, Object>(Map.of("kind", k.name(), "version", next, "effectiveFrom", String.valueOf(effectiveFrom)));
        if (restoredFrom != null) {
            after.put("restores", restoredFrom);
        }
        audit.record(AuditEntry.of(Bill.MODULE, "templates", restoredFrom == null ? "TEMPLATE_PROPOSED" : "TEMPLATE_RESTORE_PROPOSED")
                .object("Template", t.getPublicId()).transactionRef(k + " v" + next).reason(note).after(after).build());
        return view(t);
    }

    /**
     * Brings an earlier version back as a new proposal copying its name, layout and logo; it takes effect on
     * {@code effectiveFrom} (or on approval) once another person approves it.
     */
    @Transactional
    public TemplateView restoreTemplate(UUID id, LocalDate effectiveFrom, String changeNote) {
        var old = templates.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Template"));
        if (!Set.of(Template.Status.APPROVED, Template.Status.SUPERSEDED, Template.Status.RETIRED).contains(old.getStatus())) {
            throw new Errors.RuleViolation("NOT_RESTORABLE", "Only a version that was approved can be restored; version " + old.getVersionNo() + " was "
                    + old.getStatus().name().toLowerCase(Locale.ROOT));
        }
        if (changeNote == null || changeNote.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Say why version " + old.getVersionNo() + " is brought back, and on whose authority");
        }
        var note = "Restores version " + old.getVersionNo() + ": " + changeNote.trim();
        return propose(old.getKind(), old.getName(), layoutOf(old), effectiveFrom, note.length() > 1000 ? note.substring(0, 1000) : note, old.getVersionNo(),
                old.getLogoAttachmentId());
    }

    /** Withdraws a scheduled version before it takes effect (an approver's decision, with the reason). */
    @Transactional
    public TemplateView retireTemplate(UUID id, String reason) {
        access.require(TEMPLATE_APPROVE);
        var t = templates.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Template"));
        if (reason == null || reason.isBlank() || reason.length() > 500) {
            throw new Errors.RuleViolation("REQUIRED", "Give the reason for retiring the version (up to 500 characters)");
        }
        if (t.getStatus() != Template.Status.APPROVED || !t.getEffectiveFrom().isAfter(clock.today())) {
            throw new Errors.RuleViolation("NOT_SCHEDULED", "Only an approved version that has not yet taken effect can be retired; version " + t.getVersionNo()
                    + " is " + view(t).status().toLowerCase(Locale.ROOT));
        }
        var used = jdbc.sql("SELECT (SELECT COUNT(*) FROM bill.billing_statement WHERE template_id = :id) + (SELECT COUNT(*) FROM bill.e_document WHERE template_id = :id)")
                .param("id", t.getId()).query(Long.class).single();
        if (used > 0) {
            throw new Errors.Conflict("TEMPLATE_IN_USE", "Version " + t.getVersionNo() + " was already used for " + used + " document(s) dated on or after "
                    + t.getEffectiveFrom() + "; it stays on record");
        }
        t.retire(currentUser.requireId(), reason.trim(), clock.now(), clock.today());
        audit.record(AuditEntry.of(Bill.MODULE, "templates", "TEMPLATE_RETIRED").object("Template", t.getPublicId())
                .transactionRef(t.getKind() + " v" + t.getVersionNo()).reason(reason.trim()).after(Map.of("effectiveFrom", t.getEffectiveFrom().toString())).build());
        return view(t);
    }

    /** Two versions of a kind's template side by side: what describes them, and the layout line by line (TOR 1.22). */
    @Transactional(readOnly = true)
    public ph.gov.pcso.fas.shared.text.VersionComparison compareTemplates(UUID leftId, UUID rightId) {
        access.requireAny(Bill.READ); // document layouts are the entity's, read by every office
        var a = templates.findByPublicId(leftId).orElseThrow(() -> new Errors.NotFound("Template"));
        var b = templates.findByPublicId(rightId).orElseThrow(() -> new Errors.NotFound("Template"));
        if (a.getKind() != b.getKind()) {
            throw new Errors.RuleViolation("DIFFERENT_TEMPLATES", "Compare two versions of the same kind of template");
        }
        var l = view(a);
        var r = view(b);
        var fields = new java.util.ArrayList<String[]>();
        fields.add(new String[] {"Name", l.name(), r.name()});
        fields.add(new String[] {"Status", statusWords(l.status()), statusWords(r.status())});
        fields.add(new String[] {"Effective from", date(l.effectiveFrom()), date(r.effectiveFrom())});
        fields.add(new String[] {"What changed", l.changeNote(), r.changeNote()});
        fields.add(new String[] {"Restores version", l.restoredFromVersion() == null ? "" : l.restoredFromVersion().toString(),
                r.restoredFromVersion() == null ? "" : r.restoredFromVersion().toString()});
        fields.add(new String[] {"Logo", l.logoId() == null ? "None" : "Logo " + l.logoId().toString().substring(0, 8),
                r.logoId() == null ? "None" : "Logo " + r.logoId().toString().substring(0, 8)});
        fields.add(new String[] {"Proposed by", l.requestedBy(), r.requestedBy()});
        fields.add(new String[] {"Approved or rejected by", l.decidedBy(), r.decidedBy()});
        return ph.gov.pcso.fas.shared.text.VersionComparison.of("Version " + l.versionNo(), "Version " + r.versionNo(), fields, layoutText(l.layout()),
                layoutText(r.layout()));
    }

    /** The layout as lines, for comparing: the title, each header line, each footer line and the optional fields shown. */
    static String layoutText(Layout l) {
        var out = new java.util.ArrayList<String>();
        out.add("Title: " + l.title());
        (l.headerLines() == null ? List.<String>of() : l.headerLines()).forEach(x -> out.add("Header: " + x));
        (l.footerLines() == null ? List.<String>of() : l.footerLines()).forEach(x -> out.add("Footer: " + x));
        (l.showFields() == null ? List.<String>of() : l.showFields().stream().sorted().toList()).forEach(x -> out.add("Shows: " + x));
        return String.join("\n", out);
    }

    private static String date(LocalDate d) {
        return d == null ? "" : ph.gov.pcso.fas.documents.DocumentFormat.date(d);
    }

    private static String statusWords(String status) {
        return switch (status) {
            case "APPROVED" -> "In force";
            case "SCHEDULED" -> "Scheduled";
            case "PENDING" -> "Waiting for approval";
            case "SUPERSEDED" -> "Superseded";
            case "REJECTED" -> "Rejected";
            case "RETIRED" -> "Retired";
            default -> status;
        };
    }

    private static void check(Layout l) {
        if (l == null || l.title() == null || l.title().isBlank() || l.title().length() > 200) {
            throw new Errors.RuleViolation("INVALID_LAYOUT", "A template needs a title (up to 200 characters)");
        }
        var lines = new java.util.ArrayList<String>();
        if (l.headerLines() != null) {
            lines.addAll(l.headerLines());
        }
        if (l.footerLines() != null) {
            lines.addAll(l.footerLines());
        }
        if (lines.size() > 20 || lines.stream().anyMatch(s -> s == null || s.length() > 300)) {
            throw new Errors.RuleViolation("INVALID_LAYOUT", "Up to 20 header and footer lines of up to 300 characters");
        }
        var shown = l.showFields() == null ? List.<String>of() : l.showFields();
        if (!FIELDS.containsAll(shown) || new HashSet<>(shown).size() != shown.size()) {
            throw new Errors.RuleViolation("INVALID_LAYOUT", "Optional fields are among " + FIELDS);
        }
    }

    @Transactional
    public TemplateView uploadLogo(UUID id, String fileName, InputStream content) throws IOException {
        access.require(Bill.TEMPLATE_MANAGE);
        var t = templates.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Template"));
        var stored = attachments.store(LOGO_OWNER, t.getPublicId().toString(), fileName, content);
        if (stored.contentType() == null || !stored.contentType().startsWith("image/")) {
            throw new Errors.RuleViolation("NOT_AN_IMAGE", "The logo must be an image");
        }
        t.logo(stored.id());
        audit.record(AuditEntry.of(Bill.MODULE, "templates", "TEMPLATE_LOGO_ATTACHED").object("Template", t.getPublicId())
                .transactionRef(t.getKind() + " v" + t.getVersionNo()).build());
        return view(t);
    }

    @Transactional
    void completeTemplate(WorkflowEvents.InstanceCompleted e) {
        var t = templates.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        var approved = e.outcome() == WorkflowEvents.Outcome.APPROVED;
        // the approved version takes effect on its date; versions already in force are not replaced retroactively
        t.decided(approved, e.actorUserId(), e.reason(), clock.now(), clock.today());
        var after = new java.util.HashMap<String, Object>(Map.of("kind", t.getKind().name(), "version", t.getVersionNo()));
        if (approved) {
            after.put("effectiveFrom", t.getEffectiveFrom().toString());
            after.put("scheduled", t.getEffectiveFrom().isAfter(clock.today()));
        }
        audit.record(AuditEntry.of(Bill.MODULE, "templates", "TEMPLATE_" + e.outcome().name()).object("Template", t.getPublicId())
                .transactionRef(t.getKind() + " v" + t.getVersionNo()).reason(e.reason()).after(after).build());
    }

    @Transactional(readOnly = true)
    public List<TemplateView> templates() {
        access.requireAny(Bill.READ);
        return templates.findAllByOrderByKindAscCreatedAtDesc().stream().sorted(java.util.Comparator.comparing((Template t) -> t.getKind())
                .thenComparing(Template::getVersionNo, java.util.Comparator.reverseOrder())).map(this::view).toList();
    }

    /** The version in force today for a kind of document. */
    Template inUse(Template.Kind kind) {
        return inUse(kind, clock.today());
    }

    /**
     * The version in force on a document's date: the approved version with the latest effective date on or before it
     * (the higher version on the same date). A document dated before the first version took effect is issued with the
     * first version already in force.
     */
    Template inUse(Template.Kind kind, LocalDate date) {
        var today = clock.today();
        var approved = approved(kind);
        Template best = null;
        for (var t : approved) {
            if (!t.getEffectiveFrom().isAfter(date)) {
                best = t;
            }
        }
        if (best == null) {
            best = approved.stream().filter(t -> !t.getEffectiveFrom().isAfter(today)).findFirst().orElse(null);
        }
        if (best == null) {
            throw new Errors.RuleViolation("NO_TEMPLATE", approved.isEmpty() ? "No approved " + kind + " template; PCSO must approve one first"
                    : "The " + kind + " template (version " + approved.getFirst().getVersionNo() + ") takes effect on " + approved.getFirst().getEffectiveFrom());
        }
        return best;
    }

    /** Approved versions (not retired) of a kind, by effective date then version. */
    private List<Template> approved(Template.Kind kind) {
        return templates.findByKindOrderByVersionNoDesc(kind).stream()
                .filter(t -> t.getStatus() == Template.Status.APPROVED || t.getStatus() == Template.Status.SUPERSEDED)
                .sorted(java.util.Comparator.comparing(Template::getEffectiveFrom).thenComparing(Template::getVersionNo)).toList();
    }

    /** A template version by ID, for the documents issued with it (the caller has checked the reader's access to them). */
    java.util.Optional<TemplateView> template(UUID id) {
        return templates.findByPublicId(id).map(this::view);
    }

    UUID templateId(long id) {
        return templates.findById(id).map(Template::getPublicId).orElse(null);
    }

    Layout layoutOf(Template t) {
        try {
            return json.readValue(t.getLayout(), Layout.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    TemplateView view(Template t) {
        var status = t.getStatus().name();
        if (t.getStatus() == Template.Status.APPROVED || t.getStatus() == Template.Status.SUPERSEDED) {
            var today = clock.today();
            var current = approved(t.getKind()).stream().filter(x -> !x.getEffectiveFrom().isAfter(today)).reduce((x, y) -> y).orElse(null);
            status = current != null && current.getId().equals(t.getId()) ? "APPROVED" : t.getEffectiveFrom().isAfter(today) ? "SCHEDULED" : "SUPERSEDED";
        }
        return new TemplateView(t.getPublicId(), t.getKind().name(), t.getName(), layoutOf(t), t.getLogoAttachmentId(), status,
                t.getRequestedBy() == currentUser.requireId(), t.getDecisionReason(), t.getVersionNo(), t.getEffectiveFrom(), t.getChangeNote(),
                t.getRestoredFromVersion(), name(t.getRequestedBy()), t.getCreatedAt(), name(t.getDecidedBy()), t.getDecidedAt(), name(t.getRetiredBy()),
                t.getRetiredAt(), t.getRetireReason());
    }

    private String name(Long userId) {
        return userId == null ? null : users.find(userId).map(ph.gov.pcso.fas.shared.security.UserDirectory.UserRef::displayName).orElse("#" + userId);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}

/** Template logos are readable by anyone who can see billing documents. */
@Component
class TemplateLogoPolicy implements AttachmentAccessPolicy {

    private final AccessGuard access;

    TemplateLogoPolicy(AccessGuard access) {
        this.access = access;
    }

    @Override
    public String ownerType() {
        return MasterService.LOGO_OWNER;
    }

    @Override
    public boolean canRead(String ownerRef) {
        return !access.scopeOf(Bill.READ).isEmpty(); // the entity's logo, on every office's documents
    }
}
