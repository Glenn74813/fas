package ph.gov.pcso.fas.suppliers.internal;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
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
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Supplier and claimant master (TOR 12). Every new record and every change (details, bank account, status) is a
 * request approved through {@value #WORKFLOW} by someone other than the requester; maintaining and approving suppliers
 * are conflicting roles. Account groups ({@link SupplierAccountGroups}) set the mandatory fields, code series,
 * default control account, one-time limits and confidentiality. Changes take effect on their date and never rewrite
 * the past: each approved change is a new effective-dated version ({@link SupplierVersions}), and documents of an
 * earlier date keep the details then in force. One record per TIN and branch code. Bank account numbers are masked.
 */
@Service
class SupplierService implements SupplierDirectory {

    static final String READ = "sup:supplier:read";
    static final String MANAGE = "sup:supplier:manage";
    static final String CLAIMANT_READ = "sup:claimant:read";
    static final String WORKFLOW = "SUPPLIER_CHANGE";
    static final Set<String> TYPES = Set.of("INDIVIDUAL", "SOLE_PROPRIETOR", "PARTNERSHIP", "CORPORATION", "COOPERATIVE",
            "GOVERNMENT", "FOREIGN", "OTHER");
    static final Set<String> VAT = Set.of("VAT", "NON_VAT", "EXEMPT");
    /** The built-in groups (PCSO may approve its own list under {@value SupplierAccountGroups#KEY}). */
    static final Set<String> GROUPS = Set.of("REGULAR", "ONE_TIME", "CLAIMANT");
    private static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Z0-9_\\-]{1,29}");
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
    private static final String TAX_TABLE = "ap.withholding-taxes";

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
    private final SupplierAccountGroups groups;
    private final SupplierVersions versions;
    private final NumberingApi numbering;
    private final ConfigLookup config;

    SupplierService(SupplierRepository suppliers, SupplierBankAccountRepository banks, SupplierChangeRepository changes,
            WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            ObjectMapper json, JdbcClient jdbc, ChartApi chart, DataValidation validation, SupplierAccountGroups groups,
            SupplierVersions versions, NumberingApi numbering, ConfigLookup config) {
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
        this.groups = groups;
        this.versions = versions;
        this.numbering = numbering;
        this.config = config;
    }

    /** TOR 12.2: which details are mandatory depends on the account group (name, type, VAT status and group always). */
    record Details(String name, String tradeName, String supplierType, String tin, String vatStatus, String address,
            String email, String phone, String philgepsNo, String contactPerson, String fax, Integer paymentTermsDays,
            String accountGroup, String taxCategory, String reconciliationAccount) {
    }

    /**
     * {@code deactivateId}: an existing account to retire instead of adding one. {@code verification}: how the new account
     * was confirmed with the payee through a contact already on file (e.g. the bank certificate and a call-back), required
     * for a new account (TOR 12.7: bank changes are verified before approval).
     */
    record BankSpec(String bankName, String branch, String accountName, String accountNumber, UUID deactivateId, String verification) {

        @JsonCreator
        BankSpec {
        }

        BankSpec(String bankName, String branch, String accountName, String accountNumber, UUID deactivateId) {
            this(bankName, branch, accountName, accountNumber, deactivateId, deactivateId == null ? "Bank certificate on file" : null);
        }
    }

    /** {@code effectiveFrom}: when a details or status change takes effect; {@code correction}: an authorized backdated fix. */
    record Payload(Details details, BankSpec bank, String status, LocalDate effectiveFrom, Boolean correction) {

        @JsonCreator
        Payload {
        }

        Payload(Details details, BankSpec bank, String status) {
            this(details, bank, status, null, null);
        }

        boolean correcting() {
            return Boolean.TRUE.equals(correction);
        }
    }

    record BankView(UUID id, String bankName, String branch, String accountName, String accountNumberMasked, boolean active) {
    }

    /** A scheduled change: a version or status that takes effect on a later date. */
    record Scheduled(LocalDate effectiveFrom, String what) {
    }

    record SupplierView(UUID id, String code, String name, String tradeName, String supplierType, String tin,
            String vatStatus, String address, String email, String phone, String philgepsNo, String contactPerson,
            String fax, Integer paymentTermsDays, String accountGroup, String taxCategory, String reconciliationAccount,
            String status, String statusReason, List<BankView> bankAccounts, boolean changePending, String accountGroupName,
            String partyKind, boolean confidential, String controlAccount, boolean controlAccountFromGroup, List<Scheduled> scheduled,
            List<String> notices) {
    }

    /** One field a change alters (field-level change log, TOR 12.7). */
    record FieldChange(String field, String label, String before, String after) {
    }

    record ChangeView(UUID id, String supplierCode, String kind, String status, String reason, Instant requestedAt,
            Payload payload, LocalDate effectiveFrom, boolean correction, List<FieldChange> fields, String requestedBy, String decidedBy,
            Instant decidedAt, String decisionReason, List<String> warnings) {
    }

    record VersionView(int versionNo, LocalDate effectiveFrom, String name, String tin, String address, String vatStatus, String taxCategory,
            String accountGroup, String reconciliationAccount, Integer paymentTermsDays, boolean correction, boolean inForce, boolean scheduled,
            Instant recordedAt, String approvedBy) {
    }

    record StatusView(String fromStatus, String toStatus, String reason, LocalDate effectiveFrom, boolean applied, Instant changedAt,
            String changedBy) {
    }

    record GroupView(String code, String name, String kind, boolean oneTime, String series, String reconciliationAccount,
            String reconciliationAccountName, List<String> requiredFields, List<String> requiredFieldLabels, Integer maxVouchers,
            boolean confidential, boolean manualCode, boolean active, long records) {
    }

    record GroupList(boolean configured, String settingKey, List<GroupView> groups, Map<String, String> fields) {
    }

    record Similar(String code, String name, String tin, String status, String why) {
    }

    // --- queries ---

    @Transactional(readOnly = true)
    public List<SupplierView> search(String text, String status) {
        return search(text, status, null);
    }

    @Transactional(readOnly = true)
    public List<SupplierView> search(String text, String status, String accountGroup) {
        access.requireAny(READ); // SHARED: suppliers are reference data for every office
        Supplier.Status s = null;
        if (status != null && !status.isBlank()) {
            try {
                s = Supplier.Status.valueOf(status);
            } catch (RuntimeException e) {
                throw new Errors.RuleViolation("INVALID_STATUS", "Unknown status " + status);
            }
        }
        var t = text == null || text.isBlank() ? null : "%" + text.trim().toLowerCase().replace("%", "") + "%";
        var all = groups.on(clock.today());
        var grp = accountGroup == null || accountGroup.isBlank() ? null : accountGroup.trim().toUpperCase(Locale.ROOT);
        return suppliers.search(s, t, PageRequest.of(0, 500)).stream().filter(x -> grp == null || grp.equals(x.getAccountGroup()))
                .filter(x -> visible(x, all)).map(x -> view(x, all)).toList();
    }

    @Transactional(readOnly = true)
    public SupplierView get(String code) {
        access.requireAny(READ); // SHARED: suppliers are reference data for every office
        var all = groups.on(clock.today());
        var s = suppliers.findByCode(code).filter(x -> visible(x, all)).orElseThrow(() -> new Errors.NotFound("Supplier " + code));
        return view(s, all);
    }

    @Transactional(readOnly = true)
    public List<ChangeView> pending() {
        access.requireAny(READ); // SHARED: suppliers are reference data for every office
        var all = groups.on(clock.today());
        return changes.findByStatusOrderByRequestedAtAsc(SupplierChange.Status.PENDING_APPROVAL).stream().filter(c -> visibleChange(c, all))
                .map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public List<ChangeView> history(String code) {
        get(code);
        return changes.findBySupplierCodeOrderByRequestedAtDesc(code).stream().map(this::view).toList();
    }

    /** One change request with its field-level differences (the approval task opens it). */
    @Transactional(readOnly = true)
    public ChangeView change(UUID id) {
        access.requireAny(READ); // SHARED: suppliers are reference data for every office
        var c = changes.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Supplier change"));
        if (!visibleChange(c, groups.on(clock.today()))) {
            throw new Errors.NotFound("Supplier change");
        }
        return view(c);
    }

    /** Every version of the supplier's details with the date it took effect (TOR 12.8). */
    @Transactional(readOnly = true)
    public List<VersionView> versions(String code) {
        var s = suppliers.findByCode(get(code).code()).orElseThrow();
        var today = clock.today();
        var inForce = versions.inForce(s.getId(), today).map(SupplierVersions.Version::versionNo).orElse(-1);
        return versions.all(s.getId()).stream().map(v -> new VersionView(v.versionNo(), v.effectiveFrom(), v.details().name(), v.details().tin(),
                v.details().address(), v.details().vatStatus(), v.details().taxCategory(), v.details().accountGroup(), v.details().reconciliationAccount(),
                v.details().paymentTermsDays(), v.correction(), v.versionNo() == inForce, v.effectiveFrom().isAfter(today), v.recordedAt(), v.approvedBy()))
                .toList();
    }

    /** Status changes with reason, approver, approval time and the date each took (or takes) effect (TOR 12.1, 12.5). */
    @Transactional(readOnly = true)
    public List<StatusView> statusHistory(String code) {
        var s = suppliers.findByCode(get(code).code()).orElseThrow();
        return jdbc.sql("""
                SELECT h.from_status, h.to_status, h.reason, h.effective_from, h.applied, h.changed_at, u.display_name
                FROM sup.supplier_status_history h LEFT JOIN iam.fas_user u ON u.id = h.changed_by
                WHERE h.supplier_id = :s ORDER BY h.changed_at DESC, h.id DESC""").param("s", s.getId())
                .query((rs, n) -> new StatusView(rs.getString(1), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getBoolean(5),
                        rs.getTimestamp(6).toInstant(), rs.getString(7))).list();
    }

    /** The account groups in force, with the number of records in each (TOR 12.4). */
    @Transactional(readOnly = true)
    public GroupList groups() {
        access.requireAny(READ); // SHARED: suppliers are reference data for every office
        var today = clock.today();
        var counts = new java.util.HashMap<String, Long>();
        jdbc.sql("SELECT account_group, COUNT(*) FROM sup.supplier GROUP BY account_group").query((rs, n) -> counts.put(rs.getString(1), rs.getLong(2))).list();
        var list = groups.on(today).stream().map(g -> new GroupView(g.code(), g.name(), g.kind(), g.oneTime(), g.series(), g.reconciliationAccount(),
                g.reconciliationAccount() == null ? null : chart.account(g.reconciliationAccount(), today).map(ChartApi.AccountRef::name).orElse(null),
                g.requiredFields() == null ? List.of() : g.requiredFields(),
                (g.requiredFields() == null ? List.<String>of() : g.requiredFields()).stream().map(f -> SupplierAccountGroups.FIELDS.getOrDefault(f, f)).toList(),
                g.maxVouchers(), g.confidential(), g.manualCode(), g.isActive(), counts.getOrDefault(g.code(), 0L))).toList();
        return new GroupList(groups.configured(today), SupplierAccountGroups.KEY, list, SupplierAccountGroups.FIELDS);
    }

    /**
     * Possible duplicates of a new or changed record (TOR 12.3): another record with the same 9-digit TIN (a branch of
     * the same taxpayer, or the same one) or the same name once punctuation and company suffixes are ignored.
     */
    @Transactional(readOnly = true)
    public List<Similar> similar(String name, String tin, String exceptCode) {
        access.requireAny(READ); // SHARED: suppliers are reference data for every office
        var all = groups.on(clock.today());
        var out = new ArrayList<Similar>();
        var key = nameKey(name);
        var base = tinDigits(tin) == null || tinDigits(tin).length() < 9 ? null : tinDigits(tin).substring(0, 9);
        if (base != null) {
            for (var s : suppliers.findByTinStartingWith(base)) {
                if (!s.getCode().equals(exceptCode) && visible(s, all)) {
                    out.add(new Similar(s.getCode(), s.getName(), s.getTin(), s.getStatus().name(),
                            s.getTin().equals(tinDigits(tin)) ? "same TIN and branch code" : "same TIN, another branch"));
                }
            }
        }
        if (key != null && key.length() >= 3) {
            var first = key.split(" ")[0];
            for (var s : suppliers.search(null, "%" + first + "%", PageRequest.of(0, 200))) {
                if (!s.getCode().equals(exceptCode) && key.equals(nameKey(s.getName())) && visible(s, all)
                        && out.stream().noneMatch(o -> o.code().equals(s.getCode()))) {
                    out.add(new Similar(s.getCode(), s.getName(), s.getTin(), s.getStatus().name(), "same name"));
                }
            }
        }
        return out;
    }

    /** A name for comparison: lower case, no punctuation, no company suffixes. */
    static String nameKey(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        var s = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9ñ ]", " ")
                .replaceAll("\\b(incorporated|inc|corporation|corp|company|co|ltd|limited|opc|the)\\b", " ");
        return s.replaceAll("\\s+", " ").trim();
    }

    List<SupplierAccountGroups.Group> groupsNow() {
        return groups.on(clock.today());
    }

    boolean visible(Supplier s, List<SupplierAccountGroups.Group> all) {
        var g = all.stream().filter(x -> x.code().equals(s.getAccountGroup())).findFirst();
        return g.isEmpty() || !g.get().confidential() || !access.scopeOf(CLAIMANT_READ).isEmpty();
    }

    private boolean visibleChange(SupplierChange c, List<SupplierAccountGroups.Group> all) {
        if (!access.scopeOf(CLAIMANT_READ).isEmpty()) {
            return true;
        }
        var s = suppliers.findByCode(c.getSupplierCode());
        if (s.isPresent()) {
            return visible(s.get(), all);
        }
        var p = fromJson(c.getPayloadJson());
        var grp = p.details() == null ? null : p.details().accountGroup();
        return all.stream().filter(x -> x.code().equals(grp)).noneMatch(SupplierAccountGroups.Group::confidential);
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
    public Optional<SupplierRef> findAsOf(long id, LocalDate date) {
        var s = suppliers.findById(id);
        if (s.isEmpty()) {
            return Optional.empty();
        }
        var v = versions.inForce(id, date == null ? clock.today() : date);
        if (v.isEmpty()) {
            return s.map(this::ref);
        }
        var d = v.get().details();
        var g = groups.find(d.accountGroup(), date == null ? clock.today() : date);
        return Optional.of(new SupplierRef(id, s.get().getPublicId(), s.get().getCode(), d.name(), d.tin(), d.vatStatus(), d.supplierType(),
                s.get().getStatus().name(), d.taxCategory(), d.reconciliationAccount() != null ? d.reconciliationAccount()
                        : g.map(SupplierAccountGroups.Group::reconciliationAccount).orElse(null), d.address(), d.accountGroup(),
                g.map(SupplierAccountGroups.Group::kind).orElse("SUPPLIER"), g.map(SupplierAccountGroups.Group::maxVouchers).orElse(null)));
    }

    @Override
    @Transactional(readOnly = true)
    public List<PaymentAccount> paymentAccounts(UUID supplierId) {
        var s = suppliers.findByPublicId(supplierId).orElseThrow(() -> new Errors.NotFound("Supplier"));
        return banks.findBySupplierIdOrderByIdAsc(s.getId()).stream().filter(SupplierBankAccount::isActive)
                .map(b -> new PaymentAccount(b.getPublicId(), b.getBankName(), b.getBranch(), b.getAccountName(), b.getAccountNumber()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public int liveVouchers(long supplierId, Long exceptVoucherId) {
        return jdbc.sql("""
                SELECT COUNT(*) FROM ap.disbursement_voucher WHERE supplier_id = :s AND status NOT IN ('REJECTED', 'CANCELLED')
                  AND (:except IS NULL OR id <> :except)""").param("s", supplierId)
                .param("except", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.BIGINT, exceptVoucherId))
                .query(Integer.class).single();
    }

    private SupplierRef ref(Supplier s) {
        var g = groups.find(s.getAccountGroup(), clock.today());
        var recon = s.getReconciliationAccount() != null ? s.getReconciliationAccount() : g.map(SupplierAccountGroups.Group::reconciliationAccount).orElse(null);
        return new SupplierRef(s.getId(), s.getPublicId(), s.getCode(), s.getName(), s.getTin(), s.getVatStatus(),
                s.getSupplierType(), s.getStatus().name(), s.getTaxCategory(), recon, s.getAddress(), s.getAccountGroup(),
                g.map(SupplierAccountGroups.Group::kind).orElse("SUPPLIER"), g.map(SupplierAccountGroups.Group::maxVouchers).orElse(null));
    }

    // --- requests ---

    /** A new supplier or claimant; a blank {@code code} takes the next number of the account group's series (TOR 12.3). */
    @Transactional
    public ChangeView requestCreate(String code, Details details, String reason) {
        access.require(MANAGE);
        var d = normalize(details);
        var group = groups.find(d.accountGroup(), clock.today());
        var c = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        UUID allocation = null;
        if (c.isEmpty()) {
            if (group.isEmpty()) {
                throw new Errors.RuleViolation("INVALID_SUPPLIER", "Choose the account group; it decides the code series",
                        List.of(new DomainException.Violation("accountGroup", "INVALID_GROUP", "Choose an account group (TOR 12.4)")));
            }
            var series = group.get().series();
            if (series == null || series.isBlank()) {
                throw new Errors.RuleViolation("SUPPLIER_SERIES_NOT_SET", "Account group " + group.get().name() + " has no code series; enter a code");
            }
            try {
                var a = numbering.allocate(series, Map.of("GROUP", group.get().code()), clock.today(), "SUPPLIER", "supplier-request");
                allocation = a.id();
                c = a.number().toUpperCase(Locale.ROOT);
            } catch (Errors.RuleViolation e) {
                throw new Errors.RuleViolation("SUPPLIER_SERIES_NOT_SET", "Set up the numbering series " + series + " for "
                        + group.get().name().toLowerCase(Locale.ROOT) + " (Administration > Document numbering), or enter a code");
            }
        } else if (group.isPresent() && !group.get().manualCode()) {
            throw new Errors.RuleViolation("SUPPLIER_CODE_FROM_SERIES", "Codes of " + group.get().name().toLowerCase(Locale.ROOT)
                    + " come from their series; leave the code blank");
        }
        if (!CODE.matcher(c).matches()) {
            throw new Errors.RuleViolation("INVALID_CODE", "Supplier codes are 2-30 characters: A-Z, 0-9, '_' and '-'");
        }
        if (suppliers.findByCode(c).isPresent() || changes.existsBySupplierCodeAndStatus(c, SupplierChange.Status.PENDING_APPROVAL)) {
            throw new Errors.Conflict("SUPPLIER_EXISTS", "Supplier " + c + " already exists or has a pending request");
        }
        var problems = new ArrayList<>(validate(d, null));
        if (group.isPresent() && !group.get().isActive()) {
            problems.add(new DomainException.Violation("accountGroup", "GROUP_INACTIVE", "Account group " + group.get().name() + " takes no new records"));
        }
        if (d.tin() != null && pendingCreateWithTin(d.tin()).isPresent()) {
            problems.add(new DomainException.Violation("tin", "DUPLICATE_TIN", "New supplier " + pendingCreateWithTin(d.tin()).get()
                    + " awaiting approval has this TIN and branch code"));
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_SUPPLIER", "The supplier is not valid", problems);
        }
        return submit(c, SupplierChange.Kind.CREATE, new Payload(d, null, null, clock.today(), false), reason,
                "New " + (group.map(SupplierAccountGroups.Group::claimant).orElse(false) ? "claimant " : "supplier ") + c + " — " + d.name(), null,
                allocation);
    }

    private Optional<String> pendingCreateWithTin(String tin) {
        return changes.findByStatusOrderByRequestedAtAsc(SupplierChange.Status.PENDING_APPROVAL).stream()
                .filter(x -> x.getKind() == SupplierChange.Kind.CREATE)
                .filter(x -> {
                    var p = fromJson(x.getPayloadJson());
                    return p.details() != null && tin.equals(p.details().tin());
                }).map(SupplierChange::getSupplierCode).findFirst();
    }

    @Transactional
    public ChangeView requestDetails(String code, Details details, String reason) {
        return requestDetails(code, details, reason, null, false);
    }

    /**
     * A change of details taking effect on {@code effectiveFrom} (today when null). It may not be dated before today
     * unless it is an authorized {@code correction} of a recorded error (TOR 12.8: changes apply prospectively).
     */
    @Transactional
    public ChangeView requestDetails(String code, Details details, String reason, LocalDate effectiveFrom, boolean correction) {
        access.require(MANAGE);
        var s = existing(code);
        var d = normalize(details);
        var today = clock.today();
        var effective = effectiveFrom == null ? today : effectiveFrom;
        var latest = versions.latest(s.getId());
        if (!correction && effective.isBefore(today)) {
            throw new Errors.RuleViolation("CHANGE_NOT_PROSPECTIVE", "Changes take effect today or later; a backdated change is a correction "
                    + "(mark it so and give the reason)");
        }
        if (!correction && latest.isPresent() && effective.isBefore(latest.get().effectiveFrom())) {
            throw new Errors.RuleViolation("CHANGE_BEFORE_SCHEDULED", "A change of " + s.getCode() + " already takes effect on "
                    + latest.get().effectiveFrom() + "; date this one on or after it");
        }
        if (correction && effective.isAfter(today)) {
            throw new Errors.RuleViolation("CORRECTION_IN_FUTURE", "A correction fixes a recorded error from a past date; date it today or earlier");
        }
        var problems = validate(d, s.getId());
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_SUPPLIER", "The change is not valid", problems);
        }
        var before = latest.map(SupplierVersions.Version::details).orElse(detailsOf(s));
        if (fieldChanges(before, d).isEmpty()) {
            throw new Errors.RuleViolation("NOTHING_CHANGED", "The details are the same as the record's");
        }
        return submit(s.getCode(), SupplierChange.Kind.DETAILS, new Payload(d, null, null, effective, correction), reason,
                (correction ? "Correct supplier " : "Change supplier ") + s.getCode() + (effective.equals(today) ? "" : " from " + effective),
                before, null);
    }

    @Transactional
    public ChangeView requestBankAccount(String code, BankSpec bank, String reason) {
        access.require(MANAGE);
        var s = existing(code);
        var b = bank == null ? null : new BankSpec(trim(bank.bankName()), trim(bank.branch()), trim(bank.accountName()),
                bank.accountNumber() == null ? null : bank.accountNumber().replaceAll("[\\s-]", ""), bank.deactivateId(), trim(bank.verification()));
        if (b == null || (b.deactivateId() == null && (b.bankName() == null || b.accountName() == null
                || b.accountNumber() == null || !b.accountNumber().matches("[0-9A-Za-z]{4,40}")))) {
            throw new Errors.RuleViolation("INVALID_BANK_ACCOUNT", "Bank, account name and an account number of 4-40 letters or digits are required");
        }
        if (b.deactivateId() == null && b.verification() == null) {
            throw new Errors.RuleViolation("BANK_VERIFICATION_REQUIRED", "State how the account was verified with the payee (e.g. the bank "
                    + "certificate and a call-back to the contact on file)");
        }
        if (b.deactivateId() != null && banks.findByPublicId(b.deactivateId()).filter(x -> x.getSupplierId() == s.getId()).isEmpty()) {
            throw new Errors.NotFound("Bank account");
        }
        return submit(s.getCode(), SupplierChange.Kind.BANK_ACCOUNT, new Payload(null, b, null), reason,
                (b.deactivateId() == null ? "New bank account for " : "Retire bank account of ") + s.getCode(), null, null);
    }

    @Transactional
    public ChangeView requestStatus(String code, String status, String reason) {
        return requestStatus(code, status, reason, null);
    }

    /** Activates, deactivates, holds or blocks the supplier from {@code effectiveFrom} (today when null; never earlier). */
    @Transactional
    public ChangeView requestStatus(String code, String status, String reason, LocalDate effectiveFrom) {
        access.require(MANAGE);
        var s = existing(code);
        Supplier.Status next;
        try {
            next = Supplier.Status.valueOf(status);
        } catch (RuntimeException e) {
            throw new Errors.RuleViolation("INVALID_STATUS", "Status must be ACTIVE, ON_HOLD, BLOCKED or INACTIVE");
        }
        var today = clock.today();
        var effective = effectiveFrom == null ? today : effectiveFrom;
        if (effective.isBefore(today)) {
            throw new Errors.RuleViolation("CHANGE_NOT_PROSPECTIVE", "A status change takes effect today or later");
        }
        var scheduled = scheduledStatus(s.getId());
        var from = scheduled.isEmpty() ? s.getStatus() : Supplier.Status.valueOf(scheduled.getLast().toStatus());
        if (next == from) {
            throw new Errors.Conflict("SUPPLIER_STATUS", "Supplier is already " + next);
        }
        if (!scheduled.isEmpty() && effective.isBefore(scheduled.getLast().effectiveFrom())) {
            throw new Errors.RuleViolation("CHANGE_BEFORE_SCHEDULED", "A status change of " + s.getCode() + " already takes effect on "
                    + scheduled.getLast().effectiveFrom() + "; date this one on or after it");
        }
        return submit(s.getCode(), SupplierChange.Kind.STATUS, new Payload(null, null, next.name(), effective, false), reason,
                "Supplier " + s.getCode() + " → " + next.name().toLowerCase(Locale.ROOT).replace('_', ' ')
                        + (effective.equals(today) ? "" : " from " + effective), null, null);
    }

    private List<StatusView> scheduledStatus(long supplierId) {
        return jdbc.sql("""
                SELECT from_status, to_status, reason, effective_from, applied, changed_at, NULL FROM sup.supplier_status_history
                WHERE supplier_id = :s AND applied = 0 ORDER BY effective_from, id""").param("s", supplierId)
                .query((rs, n) -> new StatusView(rs.getString(1), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class), false,
                        rs.getTimestamp(6).toInstant(), null)).list();
    }

    private Supplier existing(String code) {
        var all = groups.on(clock.today());
        var s = suppliers.findByCode(code).filter(x -> visible(x, all)).orElseThrow(() -> new Errors.NotFound("Supplier " + code));
        if (changes.existsBySupplierCodeAndStatus(s.getCode(), SupplierChange.Status.PENDING_APPROVAL)) {
            throw new Errors.Conflict("CHANGE_PENDING", "Supplier " + s.getCode() + " already has a pending change");
        }
        return s;
    }

    private ChangeView submit(String code, SupplierChange.Kind kind, Payload payload, String reason, String summary, Details before,
            UUID allocation) {
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        var c = changes.save(new SupplierChange(code, kind, toJson(payload), reason.trim(), currentUser.requireId(), clock.now())
                .dated(payload.effectiveFrom(), payload.correcting(), before == null ? null : toJson(before), allocation));
        audit.record(AuditEntry.of("suppliers", "supplier", "SUPPLIER_CHANGE_REQUESTED").object("SupplierChange", c.getPublicId())
                .transactionRef(code).reason(reason).before(before).after(masked(payload)).build());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, c.getPublicId().toString(), summary, null, null, null, null, Set.of()));
        return view(c);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var c = changes.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                apply(c.getSupplierCode(), c.getKind(), fromJson(c.getPayloadJson()), c.getReason(), e.actorUserId(), c.getId());
                c.decide(SupplierChange.Status.APPLIED, e.actorUserId(), clock.now(), e.reason());
            }
            case REJECTED, RETURNED -> {
                c.decide(SupplierChange.Status.REJECTED, e.actorUserId(), clock.now(), e.reason());
                voidCode(c, "Supplier request rejected");
            }
            case CANCELLED -> {
                c.decide(SupplierChange.Status.WITHDRAWN, null, clock.now(), e.reason());
                voidCode(c, "Supplier request withdrawn");
            }
        }
    }

    /** A code taken from a series for a request that did not go through is voided, so the series shows why it skips. */
    private void voidCode(SupplierChange c, String reason) {
        if (c.getNumberAllocationId() != null) {
            numbering.voidNumber(c.getNumberAllocationId(), reason + " (" + c.getSupplierCode() + ")");
        }
    }

    /** Applies an approved change (or an approved upload row). */
    void apply(String code, SupplierChange.Kind kind, Payload p, String reason, Long approver) {
        apply(code, kind, p, reason, approver, null);
    }

    void apply(String code, SupplierChange.Kind kind, Payload p, String reason, Long approver, Long changeId) {
        var today = clock.today();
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
                versions.insert(s.getId(), today, p.details(), false, changeId, approver, clock.now(), true);
                history(s, null, Supplier.Status.ACTIVE.name(), reason, approver, today, true, changeId);
                audit.record(AuditEntry.of("suppliers", "supplier", "SUPPLIER_CREATED").object("Supplier", code).after(p.details()).build());
            }
            case DETAILS -> {
                var s = suppliers.lockByCode(code).orElseThrow();
                var problems = validate(p.details(), s.getId());
                if (!problems.isEmpty()) {
                    throw new Errors.RuleViolation("INVALID_SUPPLIER", "The change is no longer valid", problems);
                }
                var before = detailsOf(s);
                var effective = p.effectiveFrom() == null || (!p.correcting() && p.effectiveFrom().isBefore(today)) ? today : p.effectiveFrom();
                versions.insert(s.getId(), effective, p.details(), p.correcting(), changeId, approver, clock.now(), !effective.isAfter(today));
                syncDetails(s, today);
                audit.record(AuditEntry.of("suppliers", "supplier", p.correcting() ? "SUPPLIER_CORRECTED" : "SUPPLIER_CHANGED").object("Supplier", code)
                        .severity(p.correcting() ? AuditEntry.Severity.HIGH : AuditEntry.Severity.MEDIUM).reason("Effective " + effective + ": " + reason)
                        .before(before).after(p.details()).build());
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
                var effective = p.effectiveFrom() == null || p.effectiveFrom().isBefore(today) ? today : p.effectiveFrom();
                var from = s.getStatus().name();
                if (effective.isAfter(today)) {
                    history(s, from, p.status(), reason, approver, effective, false, changeId);
                } else {
                    s.status(Supplier.Status.valueOf(p.status()), reason, clock.now());
                    history(s, from, p.status(), reason, approver, effective, true, changeId);
                }
                audit.record(AuditEntry.of("suppliers", "supplier", "SUPPLIER_STATUS_CHANGED").object("Supplier", code)
                        .severity(AuditEntry.Severity.HIGH).reason("Effective " + effective + ": " + reason).before(from).after(p.status()).build());
            }
        }
    }

    /** Puts the version in force today on the supplier row. */
    private void syncDetails(Supplier s, LocalDate today) {
        versions.inForce(s.getId(), today).filter(v -> !v.effectiveFrom().isAfter(today)).ifPresent(v -> {
            if (!v.details().equals(detailsOf(s))) {
                s.details(v.details(), clock.now());
            }
        });
        versions.markApplied(s.getId(), today);
    }

    /**
     * Applies the versions and status changes that have come into force (run daily by {@link SupplierEffectiveDateJob}).
     * Returns the number of suppliers updated.
     */
    @Transactional
    public int applyDue() {
        var today = clock.today();
        int n = 0;
        for (var id : versions.due(today)) {
            var s = suppliers.findById(id).orElseThrow();
            s = suppliers.lockByCode(s.getCode()).orElseThrow();
            syncDetails(s, today);
            var rows = jdbc.sql("""
                    SELECT id, to_status, reason FROM sup.supplier_status_history
                    WHERE supplier_id = :s AND applied = 0 AND effective_from <= :d ORDER BY effective_from, id""")
                    .param("s", id).param("d", today).query((rs, i) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3)}).list();
            for (var r : rows) {
                if (s.statusIfChanged(Supplier.Status.valueOf((String) r[1]), (String) r[2], clock.now())) {
                    audit.record(AuditEntry.of("suppliers", "supplier", "SUPPLIER_STATUS_EFFECTIVE").object("Supplier", s.getCode())
                            .severity(AuditEntry.Severity.HIGH).reason((String) r[2]).after(r[1]).build());
                }
                jdbc.sql("UPDATE sup.supplier_status_history SET applied = 1 WHERE id = :id").param("id", r[0]).update();
            }
            n++;
        }
        return n;
    }

    private void history(Supplier s, String from, String to, String reason, Long by, LocalDate effective, boolean applied, Long changeId) {
        jdbc.sql("""
                INSERT INTO sup.supplier_status_history (supplier_id, from_status, to_status, reason, changed_by, changed_at, effective_from,
                    applied, change_id)
                VALUES (:s, :f, :t, :r, :by, :at, :eff, :applied, :change)
                """).param("s", s.getId()).param("f", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.NVARCHAR, from))
                .param("t", to).param("r", reason)
                .param("by", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.BIGINT, by))
                .param("at", java.sql.Timestamp.from(clock.now())).param("eff", effective).param("applied", applied)
                .param("change", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.BIGINT, changeId)).update();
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

    /**
     * The same checks on screen, upload and API (TOR 12.2): the account group's mandatory fields, formats (TIN of 9 digits
     * with a 3- or 5-digit branch code, email), TIN uniqueness, an active control account and PCSO's validation rules.
     *
     * @param selfId the supplier being changed (its own TIN is not a duplicate)
     */
    List<DomainException.Violation> validate(Details d, Long selfId) {
        var p = new ArrayList<DomainException.Violation>();
        var group = groups.find(d.accountGroup(), clock.today());
        var required = group.map(SupplierAccountGroups.Group::requiredFields).orElse(SupplierAccountGroups.TOR_FIELDS);
        java.util.function.Predicate<String> req = required::contains;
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
            if (req.test("tin") && !"FOREIGN".equals(d.supplierType())) {
                p.add(new DomainException.Violation("tin", "REQUIRED", "A TIN is required for local payees in this account group"));
            }
        } else if (!d.tin().matches("\\d{9}(\\d{3}|\\d{5})?")) {
            p.add(new DomainException.Violation("tin", "INVALID_TIN", "TIN must be 9 digits, optionally followed by a 3- or 5-digit branch code "
                    + "(000 or 00000 for the head office)"));
        } else {
            suppliers.findByTin(d.tin()).filter(o -> !o.getId().equals(selfId)).ifPresent(o -> p.add(new DomainException.Violation(
                    "tin", "DUPLICATE_TIN", "Supplier " + o.getCode() + " already has this TIN and branch code")));
        }
        if (d.email() == null) {
            if (req.test("email")) {
                p.add(new DomainException.Violation("email", "REQUIRED", "An email address is required (TOR 12.2)"));
            }
        } else if (!EMAIL.matcher(d.email()).matches()) {
            p.add(new DomainException.Violation("email", "INVALID_EMAIL", "Not a valid email address"));
        }
        if (d.address() == null ? req.test("address") : d.address().length() > 500) {
            p.add(new DomainException.Violation("address", "REQUIRED", "An address of up to 500 characters is required"));
        }
        if (d.contactPerson() == null && req.test("contactPerson")) {
            p.add(new DomainException.Violation("contactPerson", "REQUIRED", "A contact person is required"));
        }
        if (d.phone() == null && d.fax() == null && req.test("phoneOrFax")) {
            p.add(new DomainException.Violation("phone", "REQUIRED", "A phone or fax number is required"));
        }
        if (d.phone() == null && req.test("phone")) {
            p.add(new DomainException.Violation("phone", "REQUIRED", "A phone number is required"));
        }
        if (d.fax() == null && req.test("fax")) {
            p.add(new DomainException.Violation("fax", "REQUIRED", "A fax number is required"));
        }
        if (d.paymentTermsDays() == null ? req.test("paymentTermsDays") : d.paymentTermsDays() < 0 || d.paymentTermsDays() > 365) {
            p.add(new DomainException.Violation("paymentTermsDays", "REQUIRED", "Payment terms of 0-365 days are required"));
        }
        if (d.tradeName() == null && req.test("tradeName")) {
            p.add(new DomainException.Violation("tradeName", "REQUIRED", "A trade name is required"));
        }
        if (d.philgepsNo() == null && req.test("philgepsNo")) {
            p.add(new DomainException.Violation("philgepsNo", "REQUIRED", "A PhilGEPS registration number is required"));
        }
        if (d.taxCategory() == null && req.test("taxCategory")) {
            p.add(new DomainException.Violation("taxCategory", "REQUIRED", "A tax category is required"));
        }
        if (group.isEmpty()) {
            p.add(new DomainException.Violation("accountGroup", "INVALID_GROUP", "Choose one of the account groups (TOR 12.4)"));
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

    /** Warnings for the approver that do not stop the request (possible duplicates, tax category not in the tax table). */
    private List<String> warnings(String code, Details d) {
        var w = new ArrayList<String>();
        if (d == null) {
            return w;
        }
        for (var s : similar(d.name(), d.tin(), code)) {
            w.add("Possible duplicate: " + s.code() + " " + s.name() + " (" + s.why() + ")");
        }
        taxCategoryNotice(d.taxCategory()).ifPresent(w::add);
        var g = groups.find(d.accountGroup(), clock.today());
        if (d.reconciliationAccount() != null && g.isPresent() && g.get().reconciliationAccount() != null
                && !d.reconciliationAccount().equals(g.get().reconciliationAccount())) {
            w.add("The control account " + d.reconciliationAccount() + " overrides the group's " + g.get().reconciliationAccount());
        }
        return w;
    }

    private Optional<String> taxCategoryNotice(String category) {
        if (category == null) {
            return Optional.empty();
        }
        var table = config.effective(TAX_TABLE, clock.today());
        if (table.isEmpty() || table.get().value().contains("\"" + category + "\"")) {
            return Optional.empty();
        }
        return Optional.of("Tax category " + category + " is not in the approved withholding tax table; no tax will be withheld");
    }

    // --- views ---

    private SupplierView view(Supplier s, List<SupplierAccountGroups.Group> all) {
        var accounts = banks.findBySupplierIdOrderByIdAsc(s.getId()).stream().map(b -> new BankView(b.getPublicId(), b.getBankName(),
                b.getBranch(), b.getAccountName(), mask(b.getAccountNumber()), b.isActive())).toList();
        var g = all.stream().filter(x -> x.code().equals(s.getAccountGroup())).findFirst();
        var today = clock.today();
        var scheduled = new ArrayList<Scheduled>();
        versions.all(s.getId()).stream().filter(v -> v.effectiveFrom().isAfter(today))
                .forEach(v -> scheduled.add(new Scheduled(v.effectiveFrom(), "New details (version " + v.versionNo() + ")")));
        scheduledStatus(s.getId()).forEach(x -> scheduled.add(new Scheduled(x.effectiveFrom(), "Status " + words(x.toStatus()))));
        scheduled.sort(java.util.Comparator.comparing(Scheduled::effectiveFrom));
        var notices = new ArrayList<String>();
        taxCategoryNotice(s.getTaxCategory()).ifPresent(notices::add);
        var control = s.getReconciliationAccount() != null ? s.getReconciliationAccount() : g.map(SupplierAccountGroups.Group::reconciliationAccount).orElse(null);
        if (control == null) {
            notices.add("No control account: its vouchers credit the default accounts payable account of the posting rules");
        }
        return new SupplierView(s.getPublicId(), s.getCode(), s.getName(), s.getTradeName(), s.getSupplierType(), s.getTin(),
                s.getVatStatus(), s.getAddress(), s.getEmail(), s.getPhone(), s.getPhilgepsNo(), s.getContactPerson(), s.getFax(),
                s.getPaymentTermsDays(), s.getAccountGroup(), s.getTaxCategory(), s.getReconciliationAccount(), s.getStatus().name(),
                s.getStatusReason(), accounts, changes.existsBySupplierCodeAndStatus(s.getCode(), SupplierChange.Status.PENDING_APPROVAL),
                g.map(SupplierAccountGroups.Group::name).orElse(s.getAccountGroup()), g.map(SupplierAccountGroups.Group::kind).orElse("SUPPLIER"),
                g.map(SupplierAccountGroups.Group::confidential).orElse(false), control, s.getReconciliationAccount() == null && control != null,
                scheduled, notices);
    }

    private ChangeView view(SupplierChange c) {
        var p = fromJson(c.getPayloadJson());
        var fields = new ArrayList<FieldChange>();
        if (p.details() != null) {
            var before = c.getBeforeJson() == null ? null : fromJsonDetails(c.getBeforeJson());
            fields.addAll(fieldChanges(before, p.details()));
        } else if (p.status() != null) {
            fields.add(new FieldChange("status", "Status", null, words(p.status())));
        }
        var warnings = c.getStatus() == SupplierChange.Status.PENDING_APPROVAL ? warnings(c.getSupplierCode(), p.details()) : List.<String>of();
        return new ChangeView(c.getPublicId(), c.getSupplierCode(), c.getKind().name(), c.getStatus().name(), c.getReason(),
                c.getRequestedAt(), masked(p), c.getEffectiveFrom() != null ? c.getEffectiveFrom() : p.effectiveFrom(), c.isCorrection(), fields,
                userName(c.getRequestedBy()), c.getDecidedBy() == null ? null : userName(c.getDecidedBy()), c.getDecidedAt(), c.getDecisionReason(),
                warnings);
    }

    private String userName(long id) {
        return jdbc.sql("SELECT display_name FROM iam.fas_user WHERE id = :id").param("id", id).query(String.class).optional().orElse(null);
    }

    private static final Map<String, String> LABELS = labels();

    private static Map<String, String> labels() {
        var m = new LinkedHashMap<String, String>();
        m.put("name", "Registered name");
        m.put("tradeName", "Trade name");
        m.put("supplierType", "Type");
        m.put("tin", "TIN");
        m.put("vatStatus", "VAT status");
        m.put("address", "Address");
        m.put("email", "Email");
        m.put("phone", "Phone");
        m.put("fax", "Fax");
        m.put("contactPerson", "Contact person");
        m.put("philgepsNo", "PhilGEPS number");
        m.put("paymentTermsDays", "Payment terms (days)");
        m.put("accountGroup", "Account group");
        m.put("taxCategory", "Tax category");
        m.put("reconciliationAccount", "Control account");
        return m;
    }

    /** The fields that differ ({@code before} null: a new record, every filled field). */
    static List<FieldChange> fieldChanges(Details before, Details after) {
        var out = new ArrayList<FieldChange>();
        var b = before == null ? null : asMap(before);
        var a = asMap(after);
        for (var e : LABELS.entrySet()) {
            var x = b == null ? null : b.get(e.getKey());
            var y = a.get(e.getKey());
            if (!Objects.equals(x, y) && !(b == null && y == null)) {
                out.add(new FieldChange(e.getKey(), e.getValue(), x, y));
            }
        }
        return out;
    }

    private static Map<String, String> asMap(Details d) {
        var m = new java.util.HashMap<String, String>();
        m.put("name", d.name());
        m.put("tradeName", d.tradeName());
        m.put("supplierType", d.supplierType());
        m.put("tin", d.tin());
        m.put("vatStatus", d.vatStatus());
        m.put("address", d.address());
        m.put("email", d.email());
        m.put("phone", d.phone());
        m.put("fax", d.fax());
        m.put("contactPerson", d.contactPerson());
        m.put("philgepsNo", d.philgepsNo());
        m.put("paymentTermsDays", d.paymentTermsDays() == null ? null : String.valueOf(d.paymentTermsDays()));
        m.put("accountGroup", d.accountGroup());
        m.put("taxCategory", d.taxCategory());
        m.put("reconciliationAccount", d.reconciliationAccount());
        return m;
    }

    private static Details detailsOf(Supplier s) {
        return new Details(s.getName(), s.getTradeName(), s.getSupplierType(), s.getTin(), s.getVatStatus(), s.getAddress(),
                s.getEmail(), s.getPhone(), s.getPhilgepsNo(), s.getContactPerson(), s.getFax(), s.getPaymentTermsDays(),
                s.getAccountGroup(), s.getTaxCategory(), s.getReconciliationAccount());
    }

    static String words(String code) {
        return code == null ? null : code.substring(0, 1) + code.substring(1).toLowerCase(Locale.ROOT).replace('_', ' ');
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
        return new Payload(p.details(), new BankSpec(b.bankName(), b.branch(), b.accountName(), mask(b.accountNumber()), b.deactivateId(),
                b.verification()), p.status(), p.effectiveFrom(), p.correction());
    }

    private String toJson(Object p) {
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

    private Details fromJsonDetails(String s) {
        try {
            return json.readValue(s, Details.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String upper(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase(Locale.ROOT);
    }
}
