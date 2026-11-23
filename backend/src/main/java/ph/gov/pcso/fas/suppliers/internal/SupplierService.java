package ph.gov.pcso.fas.suppliers.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Supplier master (TOR 12). Every new supplier and every change (details, bank account, status) is a request approved
 * through {@value #WORKFLOW} by someone other than the requester; maintaining and approving suppliers are
 * conflicting roles. One record per TIN and branch code. Bank account numbers are shown masked.
 */
@Service
class SupplierService implements SupplierDirectory {

    static final String READ = "sup:supplier:read";
    static final String MANAGE = "sup:supplier:manage";
    static final String WORKFLOW = "SUPPLIER_CHANGE";
    static final Set<String> TYPES = Set.of("INDIVIDUAL", "SOLE_PROPRIETOR", "PARTNERSHIP", "CORPORATION", "COOPERATIVE",
            "GOVERNMENT", "FOREIGN", "OTHER");
    static final Set<String> VAT = Set.of("VAT", "NON_VAT", "EXEMPT");
    static final Set<String> GROUPS = Set.of("REGULAR", "ONE_TIME");
    private static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Z0-9_\\-]{1,29}");
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");

    private final SupplierRepository suppliers;
    private final SupplierBankAccountRepository banks;
    private final SupplierChangeRepository changes;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ObjectMapper json;
    private final JdbcClient jdbc;
    private final ChartApi chart;
    private final DataValidation validation;

    SupplierService(SupplierRepository suppliers, SupplierBankAccountRepository banks, SupplierChangeRepository changes,
            WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            ObjectMapper json, JdbcClient jdbc, ChartApi chart, DataValidation validation) {
        this.chart = chart;
        this.validation = validation;
        this.suppliers = suppliers;
        this.banks = banks;
        this.changes = changes;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.json = json;
        this.jdbc = jdbc;
    }

    /** TOR 12.2: name, address, TIN, contact person, phone or fax, email, terms and account group are mandatory. */
    record Details(String name, String tradeName, String supplierType, String tin, String vatStatus, String address,
            String email, String phone, String philgepsNo, String contactPerson, String fax, Integer paymentTermsDays,
            String accountGroup, String taxCategory, String reconciliationAccount) {
    }

    /** {@code deactivateId}: an existing account to retire instead of adding one. */
    record BankSpec(String bankName, String branch, String accountName, String accountNumber, UUID deactivateId) {
    }

    record Payload(Details details, BankSpec bank, String status) {
    }

    record BankView(UUID id, String bankName, String branch, String accountName, String accountNumberMasked, boolean active) {
    }

    record SupplierView(UUID id, String code, String name, String tradeName, String supplierType, String tin,
            String vatStatus, String address, String email, String phone, String philgepsNo, String contactPerson,
            String fax, Integer paymentTermsDays, String accountGroup, String taxCategory, String reconciliationAccount,
            String status, String statusReason, List<BankView> bankAccounts, boolean changePending) {
    }

    record ChangeView(UUID id, String supplierCode, String kind, String status, String reason, Instant requestedAt,
            Payload payload) {
    }

    // --- queries ---

    @Transactional(readOnly = true)
    public List<SupplierView> search(String text, String status) {
        access.require(READ);
        Supplier.Status s = null;
        if (status != null && !status.isBlank()) {
            try {
                s = Supplier.Status.valueOf(status);
            } catch (RuntimeException e) {
                throw new Errors.RuleViolation("INVALID_STATUS", "Unknown status " + status);
            }
        }
        var t = text == null || text.isBlank() ? null : "%" + text.trim().toLowerCase().replace("%", "") + "%";
        return suppliers.search(s, t, PageRequest.of(0, 500)).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public SupplierView get(String code) {
        access.require(READ);
        return view(suppliers.findByCode(code).orElseThrow(() -> new Errors.NotFound("Supplier " + code)));
    }

    @Transactional(readOnly = true)
    public List<ChangeView> pending() {
        access.require(READ);
        return changes.findByStatusOrderByRequestedAtAsc(SupplierChange.Status.PENDING_APPROVAL).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public List<ChangeView> history(String code) {
        access.require(READ);
        return changes.findBySupplierCodeOrderByRequestedAtDesc(code).stream().map(this::view).toList();
    }

    // --- SupplierDirectory ---

    @Override
    @Transactional(readOnly = true)
    public Optional<SupplierRef> find(UUID supplierId) {
        return suppliers.findByPublicId(supplierId).map(this::ref);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SupplierRef> findByCode(String code) {
        return suppliers.findByCode(code).map(this::ref);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SupplierRef> findById(long id) {
        return suppliers.findById(id).map(this::ref);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PaymentAccount> paymentAccounts(UUID supplierId) {
        var s = suppliers.findByPublicId(supplierId).orElseThrow(() -> new Errors.NotFound("Supplier"));
        return banks.findBySupplierIdOrderByIdAsc(s.getId()).stream().filter(SupplierBankAccount::isActive)
                .map(b -> new PaymentAccount(b.getPublicId(), b.getBankName(), b.getBranch(), b.getAccountName(), b.getAccountNumber()))
                .toList();
    }

    private SupplierRef ref(Supplier s) {
        return new SupplierRef(s.getId(), s.getPublicId(), s.getCode(), s.getName(), s.getTin(), s.getVatStatus(),
                s.getSupplierType(), s.getStatus().name(), s.getTaxCategory(), s.getReconciliationAccount(), s.getAddress());
    }

    // --- requests ---

    @Transactional
    public ChangeView requestCreate(String code, Details details, String reason) {
        access.require(MANAGE);
        var c = code == null ? "" : code.trim().toUpperCase();
        if (!CODE.matcher(c).matches()) {
            throw new Errors.RuleViolation("INVALID_CODE", "Supplier codes are 2-30 characters: A-Z, 0-9, '_' and '-'");
        }
        if (suppliers.findByCode(c).isPresent() || changes.existsBySupplierCodeAndStatus(c, SupplierChange.Status.PENDING_APPROVAL)) {
            throw new Errors.Conflict("SUPPLIER_EXISTS", "Supplier " + c + " already exists or has a pending request");
        }
        var d = normalize(details);
        var problems = validate(d, null);
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_SUPPLIER", "The supplier is not valid", problems);
        }
        return submit(c, SupplierChange.Kind.CREATE, new Payload(d, null, null), reason, "New supplier " + c + " — " + d.name());
    }

    @Transactional
    public ChangeView requestDetails(String code, Details details, String reason) {
        access.require(MANAGE);
        var s = existing(code);
        var d = normalize(details);
        var problems = validate(d, s.getId());
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_SUPPLIER", "The change is not valid", problems);
        }
        return submit(s.getCode(), SupplierChange.Kind.DETAILS, new Payload(d, null, null), reason, "Change supplier " + s.getCode());
    }

    @Transactional
    public ChangeView requestBankAccount(String code, BankSpec bank, String reason) {
        access.require(MANAGE);
        var s = existing(code);
        var b = bank == null ? null : new BankSpec(trim(bank.bankName()), trim(bank.branch()), trim(bank.accountName()),
                bank.accountNumber() == null ? null : bank.accountNumber().replaceAll("[\\s-]", ""), bank.deactivateId());
        if (b == null || (b.deactivateId() == null && (b.bankName() == null || b.accountName() == null
                || b.accountNumber() == null || !b.accountNumber().matches("[0-9A-Za-z]{4,40}")))) {
            throw new Errors.RuleViolation("INVALID_BANK_ACCOUNT", "Bank, account name and an account number of 4-40 letters or digits are required");
        }
        if (b.deactivateId() != null && banks.findByPublicId(b.deactivateId()).filter(x -> x.getSupplierId() == s.getId()).isEmpty()) {
            throw new Errors.NotFound("Bank account");
        }
        return submit(s.getCode(), SupplierChange.Kind.BANK_ACCOUNT, new Payload(null, b, null), reason,
                (b.deactivateId() == null ? "New bank account for " : "Retire bank account of ") + s.getCode());
    }

    @Transactional
    public ChangeView requestStatus(String code, String status, String reason) {
        access.require(MANAGE);
        var s = existing(code);
        Supplier.Status next;
        try {
            next = Supplier.Status.valueOf(status);
        } catch (RuntimeException e) {
            throw new Errors.RuleViolation("INVALID_STATUS", "Status must be ACTIVE, ON_HOLD, BLOCKED or INACTIVE");
        }
        if (next == s.getStatus()) {
            throw new Errors.Conflict("SUPPLIER_STATUS", "Supplier is already " + next);
        }
        return submit(s.getCode(), SupplierChange.Kind.STATUS, new Payload(null, null, next.name()), reason,
                "Supplier " + s.getCode() + " → " + next.name().toLowerCase());
    }

    private Supplier existing(String code) {
        var s = suppliers.findByCode(code).orElseThrow(() -> new Errors.NotFound("Supplier " + code));
        if (changes.existsBySupplierCodeAndStatus(s.getCode(), SupplierChange.Status.PENDING_APPROVAL)) {
            throw new Errors.Conflict("CHANGE_PENDING", "Supplier " + s.getCode() + " already has a pending change");
        }
        return s;
    }

    private ChangeView submit(String code, SupplierChange.Kind kind, Payload payload, String reason, String summary) {
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        var c = changes.save(new SupplierChange(code, kind, toJson(payload), reason.trim(), currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of("suppliers", "supplier", "SUPPLIER_CHANGE_REQUESTED").object("SupplierChange", c.getPublicId())
                .transactionRef(code).reason(reason).after(masked(payload)).build());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, c.getPublicId().toString(), summary, null, null, null, null, Set.of()));
        return view(c);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var c = changes.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                apply(c.getSupplierCode(), c.getKind(), fromJson(c.getPayloadJson()), c.getReason(), e.actorUserId());
                c.decide(SupplierChange.Status.APPLIED, e.actorUserId(), clock.now(), e.reason());
            }
            case REJECTED, RETURNED -> c.decide(SupplierChange.Status.REJECTED, e.actorUserId(), clock.now(), e.reason());
            case CANCELLED -> c.decide(SupplierChange.Status.WITHDRAWN, null, clock.now(), e.reason());
        }
    }

    /** Applies an approved change (or an approved upload row). */
    void apply(String code, SupplierChange.Kind kind, Payload p, String reason, Long approver) {
        switch (kind) {
            case CREATE -> {
                if (suppliers.findByCode(code).isPresent()) {
                    throw new Errors.Conflict("SUPPLIER_EXISTS", "Supplier " + code + " was created meanwhile");
                }
                var problems = validate(p.details(), null);
                if (!problems.isEmpty()) {
                    throw new Errors.RuleViolation("INVALID_SUPPLIER", "The supplier is no longer valid", problems);
                }
                var s = new Supplier(code, clock.now(), currentUser.requireId());
                s.details(p.details(), clock.now());
                suppliers.saveAndFlush(s);
                history(s, null, Supplier.Status.ACTIVE.name(), reason, approver);
                audit.record(AuditEntry.of("suppliers", "supplier", "SUPPLIER_CREATED").object("Supplier", code).after(p.details()).build());
            }
            case DETAILS -> {
                var s = suppliers.lockByCode(code).orElseThrow();
                var problems = validate(p.details(), s.getId());
                if (!problems.isEmpty()) {
                    throw new Errors.RuleViolation("INVALID_SUPPLIER", "The change is no longer valid", problems);
                }
                var before = detailsOf(s);
                s.details(p.details(), clock.now());
                audit.record(AuditEntry.of("suppliers", "supplier", "SUPPLIER_CHANGED").object("Supplier", code)
                        .severity(AuditEntry.Severity.MEDIUM).before(before).after(p.details()).build());
            }
            case BANK_ACCOUNT -> {
                var s = suppliers.lockByCode(code).orElseThrow();
                var b = p.bank();
                if (b.deactivateId() != null) {
                    banks.findByPublicId(b.deactivateId()).orElseThrow().deactivate();
                } else {
                    banks.save(new SupplierBankAccount(s.getId(), b.bankName(), b.branch(), b.accountName(), b.accountNumber(), clock.now()));
                }
                // Bank detail changes are a classic payment-fraud vector: HIGH severity.
                audit.record(AuditEntry.of("suppliers", "supplier", "SUPPLIER_BANK_CHANGED").object("Supplier", code)
                        .severity(AuditEntry.Severity.HIGH).after(masked(p)).build());
            }
            case STATUS -> {
                var s = suppliers.lockByCode(code).orElseThrow();
                var from = s.getStatus().name();
                s.status(Supplier.Status.valueOf(p.status()), reason, clock.now());
                history(s, from, p.status(), reason, approver);
                audit.record(AuditEntry.of("suppliers", "supplier", "SUPPLIER_STATUS_CHANGED").object("Supplier", code)
                        .severity(AuditEntry.Severity.HIGH).reason(reason).before(from).after(p.status()).build());
            }
        }
    }

    private void history(Supplier s, String from, String to, String reason, Long by) {
        jdbc.sql("""
                INSERT INTO sup.supplier_status_history (supplier_id, from_status, to_status, reason, changed_by, changed_at)
                VALUES (:s, :f, :t, :r, :by, :at)
                """).param("s", s.getId()).param("f", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.NVARCHAR, from))
                .param("t", to).param("r", reason)
                .param("by", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.BIGINT, by))
                .param("at", java.sql.Timestamp.from(clock.now())).update();
    }

    // --- validation ---

    static Details normalize(Details d) {
        if (d == null) {
            return new Details(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        }
        return new Details(trim(d.name()), trim(d.tradeName()), upper(d.supplierType()), tinDigits(d.tin()), upper(d.vatStatus()),
                trim(d.address()), trim(d.email()), trim(d.phone()), trim(d.philgepsNo()), trim(d.contactPerson()), trim(d.fax()),
                d.paymentTermsDays(), upper(d.accountGroup()), upper(d.taxCategory()), upper(d.reconciliationAccount()));
    }

    /** TIN as digits only; null when blank. */
    static String tinDigits(String tin) {
        if (tin == null || tin.isBlank()) {
            return null;
        }
        return tin.replaceAll("[\\s-]", "");
    }

    /** @param selfId the supplier being changed (its own TIN is not a duplicate) */
    List<DomainException.Violation> validate(Details d, Long selfId) {
        var p = new ArrayList<DomainException.Violation>();
        if (d.name() == null || d.name().length() > 300) {
            p.add(new DomainException.Violation("name", "REQUIRED", "A registered name of up to 300 characters is required"));
        }
        if (d.supplierType() == null || !TYPES.contains(d.supplierType())) {
            p.add(new DomainException.Violation("supplierType", "INVALID_TYPE", "Type must be one of " + TYPES));
        }
        if (d.vatStatus() == null || !VAT.contains(d.vatStatus())) {
            p.add(new DomainException.Violation("vatStatus", "INVALID_VAT_STATUS", "VAT status must be VAT, NON_VAT or EXEMPT"));
        }
        if (d.tin() == null) {
            if (!"FOREIGN".equals(d.supplierType())) {
                p.add(new DomainException.Violation("tin", "REQUIRED", "A TIN is required for local suppliers"));
            }
        } else if (!d.tin().matches("\\d{9}(\\d{3}|\\d{5})?")) {
            p.add(new DomainException.Violation("tin", "INVALID_TIN", "TIN must be 9 digits, optionally followed by a 3- or 5-digit branch code"));
        } else {
            suppliers.findByTin(d.tin()).filter(o -> !o.getId().equals(selfId)).ifPresent(o -> p.add(new DomainException.Violation(
                    "tin", "DUPLICATE_TIN", "Supplier " + o.getCode() + " already has this TIN and branch code")));
        }
        if (d.email() == null) {
            p.add(new DomainException.Violation("email", "REQUIRED", "An email address is required (TOR 12.2)"));
        } else if (!EMAIL.matcher(d.email()).matches()) {
            p.add(new DomainException.Violation("email", "INVALID_EMAIL", "Not a valid email address"));
        }
        if (d.address() == null || d.address().length() > 500) {
            p.add(new DomainException.Violation("address", "REQUIRED", "An address of up to 500 characters is required"));
        }
        if (d.contactPerson() == null) {
            p.add(new DomainException.Violation("contactPerson", "REQUIRED", "A contact person is required"));
        }
        if (d.phone() == null && d.fax() == null) {
            p.add(new DomainException.Violation("phone", "REQUIRED", "A phone or fax number is required"));
        }
        if (d.paymentTermsDays() == null || d.paymentTermsDays() < 0 || d.paymentTermsDays() > 365) {
            p.add(new DomainException.Violation("paymentTermsDays", "REQUIRED", "Payment terms of 0-365 days are required"));
        }
        if (d.accountGroup() == null || !GROUPS.contains(d.accountGroup())) {
            p.add(new DomainException.Violation("accountGroup", "INVALID_GROUP", "Account group must be REGULAR or ONE_TIME (TOR 12.4)"));
        }
        if (d.reconciliationAccount() != null) {
            var a = chart.account(d.reconciliationAccount(), clock.today());
            if (a.isEmpty() || !a.get().controlAccount() || !a.get().active() || !a.get().postable()) {
                p.add(new DomainException.Violation("reconciliationAccount", "INVALID_ACCOUNT", "The reconciliation account must be an "
                        + "active control account in the chart (TOR 12.9)"));
            }
        }
        p.addAll(validation.check(SupplierValidationTarget.CODE, clock.today(), SupplierValidationTarget.subject(d)));
        return p;
    }

    // --- views ---

    private SupplierView view(Supplier s) {
        var accounts = banks.findBySupplierIdOrderByIdAsc(s.getId()).stream().map(b -> new BankView(b.getPublicId(), b.getBankName(),
                b.getBranch(), b.getAccountName(), mask(b.getAccountNumber()), b.isActive())).toList();
        return new SupplierView(s.getPublicId(), s.getCode(), s.getName(), s.getTradeName(), s.getSupplierType(), s.getTin(),
                s.getVatStatus(), s.getAddress(), s.getEmail(), s.getPhone(), s.getPhilgepsNo(), s.getContactPerson(), s.getFax(),
                s.getPaymentTermsDays(), s.getAccountGroup(), s.getTaxCategory(), s.getReconciliationAccount(), s.getStatus().name(),
                s.getStatusReason(), accounts, changes.existsBySupplierCodeAndStatus(s.getCode(), SupplierChange.Status.PENDING_APPROVAL));
    }

    private ChangeView view(SupplierChange c) {
        return new ChangeView(c.getPublicId(), c.getSupplierCode(), c.getKind().name(), c.getStatus().name(), c.getReason(),
                c.getRequestedAt(), masked(fromJson(c.getPayloadJson())));
    }

    private static Details detailsOf(Supplier s) {
        return new Details(s.getName(), s.getTradeName(), s.getSupplierType(), s.getTin(), s.getVatStatus(), s.getAddress(),
                s.getEmail(), s.getPhone(), s.getPhilgepsNo(), s.getContactPerson(), s.getFax(), s.getPaymentTermsDays(),
                s.getAccountGroup(), s.getTaxCategory(), s.getReconciliationAccount());
    }

    static String mask(String number) {
        if (number == null) {
            return null;
        }
        return number.length() <= 4 ? "****" : "*".repeat(Math.min(8, number.length() - 4)) + number.substring(number.length() - 4);
    }

    private static Payload masked(Payload p) {
        if (p.bank() == null) {
            return p;
        }
        var b = p.bank();
        return new Payload(p.details(), new BankSpec(b.bankName(), b.branch(), b.accountName(), mask(b.accountNumber()), b.deactivateId()),
                p.status());
    }

    private String toJson(Payload p) {
        try {
            return json.writeValueAsString(p);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Payload fromJson(String s) {
        try {
            return json.readValue(s, Payload.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String upper(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase();
    }
}
