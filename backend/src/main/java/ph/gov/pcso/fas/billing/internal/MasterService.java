package ph.gov.pcso.fas.billing.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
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
 */
@Service
class MasterService {

    static final String LOGO_OWNER = "BILL_TEMPLATE";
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

    MasterService(CustomerRepository customers, TemplateRepository templates, AttachmentApi attachments, WorkflowApi workflow, AccessGuard access,
            CurrentUser currentUser, BusinessClock clock, AuditTrail audit, ObjectMapper json) {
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

    record CustomerInput(String customerNo, String name, String tin, String address, String email, String phone, String customerType, Boolean active) {
    }

    record CustomerView(UUID id, String customerNo, String name, String tin, String address, String email, String phone, String customerType, String status) {
    }

    @Transactional
    public CustomerView saveCustomer(UUID id, CustomerInput in) {
        access.require(Bill.CUSTOMER_MANAGE);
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
        c.edit(in.name().trim(), blank(in.tin()), blank(in.address()), blank(in.email()), blank(in.phone()), type, in.active() == null || in.active(),
                clock.now());
        customers.save(c);
        audit.record(AuditEntry.of(Bill.MODULE, "customers", id == null ? "CUSTOMER_CREATED" : "CUSTOMER_UPDATED").object("Customer", c.getCustomerNo()).build());
        return view(c);
    }

    /** Search by number, name or part of it, TIN, telephone or address (TOR 26.1.3, 26.5.3). */
    @Transactional(readOnly = true)
    public List<CustomerView> customers(String q) {
        access.require(Bill.READ);
        var like = q == null || q.isBlank() ? null : "%" + q.trim().toLowerCase(Locale.ROOT) + "%";
        return customers.search(like).stream().map(MasterService::view).toList();
    }

    static CustomerView view(Customer c) {
        return new CustomerView(c.getPublicId(), c.getCustomerNo(), c.getName(), c.getTin(), c.getAddress(), c.getEmail(), c.getPhone(), c.getCustomerType(),
                c.getStatus());
    }

    // --- templates ---

    record Layout(String title, List<String> headerLines, List<String> footerLines, List<String> showFields) {
    }

    record TemplateView(UUID id, String kind, String name, Layout layout, UUID logoId, String status, boolean mine, String decisionReason) {
    }

    @Transactional
    public TemplateView requestTemplate(String kind, String name, Layout layout) {
        access.require(Bill.TEMPLATE_MANAGE);
        Template.Kind k;
        try {
            k = Template.Kind.valueOf(kind == null ? "" : kind.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("INVALID_KIND", "A template is for a BILL, E_INVOICE or E_RECEIPT");
        }
        if (name == null || name.isBlank() || name.length() > 200) {
            throw new Errors.RuleViolation("REQUIRED", "Name the template");
        }
        check(layout);
        String text;
        try {
            text = json.writeValueAsString(layout);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        var t = templates.save(new Template(k, name.trim(), text, currentUser.requireId(), clock.now()));
        workflow.start(new WorkflowApi.StartRequest(Bill.TEMPLATE_WORKFLOW, t.getPublicId().toString(), "Template " + t.getName() + " (" + k + ")", null, null,
                null, null, Set.of()));
        return view(t);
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
        return view(t);
    }

    @Transactional
    void completeTemplate(WorkflowEvents.InstanceCompleted e) {
        var t = templates.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        var approved = e.outcome() == WorkflowEvents.Outcome.APPROVED;
        if (approved) {
            // one approved template per kind is in use; the one it replaces is retired
            templates.findByKindAndStatus(t.getKind(), Template.Status.APPROVED).forEach(Template::retired);
        }
        t.decided(approved, e.actorUserId(), e.reason());
        audit.record(AuditEntry.of(Bill.MODULE, "templates", "TEMPLATE_" + e.outcome().name()).object("Template", t.getName()).reason(e.reason())
                .after(Map.of("kind", t.getKind().name())).build());
    }

    @Transactional(readOnly = true)
    public List<TemplateView> templates() {
        access.require(Bill.READ);
        return templates.findAllByOrderByKindAscCreatedAtDesc().stream().map(this::view).toList();
    }

    /** The approved template in use for a kind of document. */
    Template inUse(Template.Kind kind) {
        return templates.findByKindAndStatus(kind, Template.Status.APPROVED).stream().findFirst()
                .orElseThrow(() -> new Errors.RuleViolation("NO_TEMPLATE", "No approved " + kind + " template; PCSO must approve one first"));
    }

    UUID templateId(long id) {
        return templates.findById(id).map(Template::getPublicId).orElse(null);
    }

    TemplateView view(Template t) {
        Layout layout;
        try {
            layout = json.readValue(t.getLayout(), Layout.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return new TemplateView(t.getPublicId(), t.getKind().name(), t.getName(), layout, t.getLogoAttachmentId(), t.getStatus().name(),
                t.getRequestedBy() == currentUser.requireId(), t.getDecisionReason());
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
        return access.can(Bill.READ, AccessGuard.Scope.ANY);
    }
}
