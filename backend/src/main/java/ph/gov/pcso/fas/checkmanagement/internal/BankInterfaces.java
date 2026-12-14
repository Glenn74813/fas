package ph.gov.pcso.fas.checkmanagement.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Bank interface profiles (TOR 15.14, 15.15): for the PCSO accounts at one bank, the positive pay file layout (CSV or
 * fixed width, see {@link BankFileLayouts}), how files reach the bank (downloaded and uploaded to the bank's portal, sent
 * to the bank's API through an integration channel of the outbox, or SFTP), the statement layout that turns the bank's
 * statement file into PCSO's upload, and the check stock with its print alignment. A profile is proposed by the
 * treasury officer and applies from its effective date once another person approves it ({@value #WORKFLOW}); every
 * version is kept, with the bank's specification reference. Until a bank's own specification is loaded the profile is
 * marked as a demo layout (CL-031, CL-062).
 */
@Service
class BankInterfaces {

    static final String MANAGE = "chk:interface:manage";
    static final String APPROVE = "chk:interface:approve";
    static final String WORKFLOW = "CHK_BANK_INTERFACE";

    private final JdbcClient jdbc;
    private final BankAccountDirectory banks;
    private final WorkflowApi workflow;
    private final ObjectMapper json;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    BankInterfaces(JdbcClient jdbc, BankAccountDirectory banks, WorkflowApi workflow, ObjectMapper json, AccessGuard access, CurrentUser currentUser,
            UserDirectory users, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.banks = banks;
        this.workflow = workflow;
        this.json = json;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    /** A profile version as used by the services. */
    record Profile(long id, UUID publicId, String code, int version, String name, String bankName, String specStatus, String specReference,
            boolean positivePay, String positivePayLayout, String fileNamePattern, String delivery, String apiChannel, String sftpHost, String sftpPath,
            String statementLayout, String checkStock, BigDecimal offsetTopMm, BigDecimal offsetLeftMm, LocalDate effectiveFrom, String status) {
    }

    private static final String SELECT = """
            SELECT i.id, i.public_id, i.code, i.version_no, i.name, i.bank_name, i.spec_status, i.spec_reference, i.positive_pay_enabled,
                   i.positive_pay_layout, i.file_name_pattern, i.delivery, i.api_channel, i.sftp_host, i.sftp_path, i.statement_layout, i.check_stock,
                   i.offset_top_mm, i.offset_left_mm, i.effective_from, i.status
            FROM chk.bank_interface i""";

    private static Profile profile(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Profile(rs.getLong(1), rs.getObject(2, UUID.class), rs.getString(3), rs.getInt(4), rs.getString(5), rs.getString(6), rs.getString(7),
                rs.getString(8), rs.getBoolean(9), rs.getString(10), rs.getString(11), rs.getString(12), rs.getString(13), rs.getString(14),
                rs.getString(15), rs.getString(16), rs.getString(17), rs.getBigDecimal(18), rs.getBigDecimal(19), rs.getObject(20, LocalDate.class),
                rs.getString(21));
    }

    /** The approved profile in force on {@code date} for a bank account: the latest approved version of its code that lists it. */
    Optional<Profile> inForce(long bankAccountId, LocalDate date) {
        return jdbc.sql(SELECT + "\n" + """
                 WHERE i.status = 'APPROVED' AND i.effective_from <= :d
                   AND i.id = (SELECT TOP 1 x.id FROM chk.bank_interface x WHERE x.code = i.code AND x.status = 'APPROVED' AND x.effective_from <= :d
                               ORDER BY x.effective_from DESC, x.version_no DESC)
                   AND EXISTS (SELECT 1 FROM chk.bank_interface_account a WHERE a.interface_id = i.id AND a.bank_account_id = :b)
                ORDER BY i.effective_from DESC""").param("d", date).param("b", bankAccountId).query((rs, n) -> profile(rs)).list().stream().findFirst();
    }

    Optional<Profile> byId(long id) {
        return jdbc.sql(SELECT + " WHERE i.id = :id").param("id", id).query((rs, n) -> profile(rs)).optional();
    }

    // --- screen ---

    record ProfileView(UUID id, String code, int version, String name, String bankName, String specStatus, String specReference, boolean positivePay,
            String positivePayLayout, String fileNamePattern, String delivery, String apiChannel, String sftpHost, String sftpPath, String statementLayout,
            String checkStock, BigDecimal offsetTopMm, BigDecimal offsetLeftMm, List<String> bankAccounts, LocalDate effectiveFrom, String status,
            boolean inForce, String reason, String proposedBy, Instant proposedAt, String decidedBy, Instant decidedAt, String decisionReason) {
    }

    @Transactional(readOnly = true)
    public List<ProfileView> list() {
        var visible = access.requireAny(CheckService.READ);
        var today = clock.today();
        var current = new java.util.HashSet<Long>();
        for (var b : banks.all()) {
            inForce(b.id(), today).ifPresent(p -> current.add(p.id()));
        }
        var rows = jdbc.sql(SELECT + " ORDER BY i.code, i.version_no DESC").query((rs, n) -> profile(rs)).list();
        var out = new ArrayList<ProfileView>();
        for (var p : rows) {
            var meta = jdbc.sql("""
                    SELECT reason, proposed_by, proposed_at, decided_by, decided_at, decision_reason FROM chk.bank_interface WHERE id = :id""")
                    .param("id", p.id()).query((rs, n) -> new Object[] {rs.getString(1), rs.getLong(2), rs.getObject(3, LocalDateTime.class),
                            rs.getObject(4, Long.class), rs.getObject(5, LocalDateTime.class), rs.getString(6)}).single();
            // Inc 164: a branch user sees the profiles of their bank accounts, listing those accounts only
            var inScope = BankAccountDirectory.inScope(visible, "b.id", "bi");
            var accounts = jdbc.sql("""
                    SELECT b.code FROM chk.bank_interface_account a JOIN cash.bank_account b ON b.id = a.bank_account_id WHERE a.interface_id = :id
                      AND\s""" + inScope.sql() + " ORDER BY b.code").params(inScope.params()).param("id", p.id()).query(String.class).list();
            if (!visible.everything() && accounts.isEmpty()) {
                continue;
            }
            out.add(new ProfileView(p.publicId(), p.code(), p.version(), p.name(), p.bankName(), p.specStatus(), p.specReference(), p.positivePay(),
                    p.positivePayLayout(), p.fileNamePattern(), p.delivery(), p.apiChannel(), p.sftpHost(), p.sftpPath(), p.statementLayout(), p.checkStock(),
                    p.offsetTopMm(), p.offsetLeftMm(), accounts, p.effectiveFrom(), p.status(), current.contains(p.id()), (String) meta[0], name((Long) meta[1]), instant((LocalDateTime) meta[2]), name((Long) meta[3]),
                    instant((LocalDateTime) meta[4]), (String) meta[5]));
        }
        return out;
    }

    record Proposal(String code, String name, String bankName, String specStatus, String specReference, boolean positivePay, String positivePayLayout,
            String fileNamePattern, String delivery, String apiChannel, String sftpHost, String sftpPath, String statementLayout, String checkStock,
            BigDecimal offsetTopMm, BigDecimal offsetLeftMm, List<UUID> bankAccountIds, LocalDate effectiveFrom, String reason) {
    }

    @Transactional
    public ProfileView propose(Proposal p) {
        access.require(MANAGE);
        var name = CheckAssignmentRules.required(p.name(), "Name the profile", 200);
        var bankName = CheckAssignmentRules.required(p.bankName(), "Name the bank", 200);
        var reason = CheckAssignmentRules.required(p.reason(), "Give the reason", 1000);
        var spec = p.specStatus() == null ? "DEMO" : p.specStatus().trim().toUpperCase(Locale.ROOT);
        if (!spec.equals("DEMO") && !spec.equals("BANK_APPROVED")) {
            throw new Errors.RuleViolation("INVALID_SPEC_STATUS", "The layouts are a demo, or follow the bank's approved specification");
        }
        if (spec.equals("BANK_APPROVED") && CheckAssignmentRules.trim(p.specReference()) == null) {
            throw new Errors.RuleViolation("SPEC_REFERENCE_REQUIRED", "Name the bank's specification document and version the layouts follow");
        }
        var delivery = p.delivery() == null ? "DOWNLOAD" : p.delivery().trim().toUpperCase(Locale.ROOT);
        switch (delivery) {
            case "DOWNLOAD" -> {
            }
            case "API" -> {
                if (CheckAssignmentRules.trim(p.apiChannel()) == null) {
                    throw new Errors.RuleViolation("CHANNEL_REQUIRED", "Name the integration channel of the bank's API");
                }
            }
            case "SFTP" -> {
                if (CheckAssignmentRules.trim(p.sftpHost()) == null) {
                    throw new Errors.RuleViolation("SFTP_HOST_REQUIRED", "Give the bank's SFTP host");
                }
            }
            default -> throw new Errors.RuleViolation("INVALID_DELIVERY", "Files are downloaded, sent to an API or sent by SFTP");
        }
        if (p.positivePay()) {
            if (CheckAssignmentRules.trim(p.positivePayLayout()) == null) {
                throw new Errors.RuleViolation("LAYOUT_REQUIRED", "Give the positive pay layout");
            }
            layout(p.positivePayLayout());
        }
        if (CheckAssignmentRules.trim(p.statementLayout()) != null) {
            try {
                BankFileLayouts.statement(p.statementLayout(), json);
            } catch (IllegalArgumentException e) {
                throw new Errors.RuleViolation("INVALID_LAYOUT", e.getMessage());
            }
        }
        var top = p.offsetTopMm() == null ? BigDecimal.ZERO : p.offsetTopMm();
        var left = p.offsetLeftMm() == null ? BigDecimal.ZERO : p.offsetLeftMm();
        if (top.abs().compareTo(BigDecimal.valueOf(50)) > 0 || left.abs().compareTo(BigDecimal.valueOf(50)) > 0) {
            throw new Errors.RuleViolation("INVALID_OFFSET", "The print alignment moves the check at most 50 mm each way");
        }
        if (p.bankAccountIds() == null || p.bankAccountIds().isEmpty()) {
            throw new Errors.RuleViolation("ACCOUNTS_REQUIRED", "List the PCSO accounts at this bank the profile covers");
        }
        var from = p.effectiveFrom() == null ? clock.today() : p.effectiveFrom();
        if (from.isBefore(clock.today())) {
            throw new Errors.RuleViolation("BACKDATED", "A profile takes effect today or later");
        }
        String code;
        int version;
        if (CheckAssignmentRules.trim(p.code()) == null) {
            throw new Errors.RuleViolation("REQUIRED", "Give the profile a code (e.g. the bank's short name)");
        }
        code = p.code().trim().toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z0-9_-]{2,30}")) {
            throw new Errors.RuleViolation("INVALID_CODE", "The code is 2-30 capital letters, digits, - or _");
        }
        if (jdbc.sql("SELECT COUNT(*) FROM chk.bank_interface WHERE code = :c AND status = 'PENDING'").param("c", code).query(Long.class).single() > 0) {
            throw new Errors.Conflict("CHANGE_PENDING", "Profile " + code + " already has a change awaiting approval");
        }
        version = jdbc.sql("SELECT COALESCE(MAX(version_no), 0) + 1 FROM chk.bank_interface WHERE code = :c").param("c", code).query(Integer.class).single();
        var accountIds = new ArrayList<Long>();
        var accountCodes = new ArrayList<String>();
        for (var id : p.bankAccountIds().stream().distinct().toList()) {
            var b = banks.find(id).orElseThrow(() -> new Errors.NotFound("Bank account"));
            // an account follows one profile: no other code's version in force or awaiting approval may list it
            var other = jdbc.sql("""
                    SELECT TOP 1 i.code FROM chk.bank_interface i JOIN chk.bank_interface_account a ON a.interface_id = i.id
                    WHERE a.bank_account_id = :b AND i.code <> :c AND i.status IN ('PENDING', 'APPROVED')
                      AND i.id = (SELECT TOP 1 x.id FROM chk.bank_interface x WHERE x.code = i.code AND x.status IN ('PENDING', 'APPROVED')
                                  ORDER BY x.version_no DESC)""").param("b", b.id()).param("c", code).query(String.class).optional();
            if (other.isPresent()) {
                throw new Errors.Conflict("ACCOUNT_IN_OTHER_PROFILE", "Bank account " + b.code() + " follows profile " + other.get());
            }
            accountIds.add(b.id());
            accountCodes.add(b.code());
        }
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO chk.bank_interface (public_id, code, version_no, name, bank_name, spec_status, spec_reference, positive_pay_enabled,
                    positive_pay_layout, file_name_pattern, delivery, api_channel, sftp_host, sftp_path, statement_layout, check_stock, offset_top_mm,
                    offset_left_mm, effective_from, status, reason, proposed_by, proposed_at, row_version)
                VALUES (:id, :code, :v, :name, :bank, :spec, :ref, :pp, :layout, :pattern, :delivery, :channel, :host, :path, :stmt, :stock, :top, :left,
                    :from, 'PENDING', :reason, :by, :at, 0)""").param("id", id).param("code", code).param("v", version).param("name", name)
                .param("bank", bankName).param("spec", spec).param("ref", CheckAssignmentRules.trim(p.specReference()), Types.NVARCHAR)
                .param("pp", p.positivePay()).param("layout", CheckAssignmentRules.trim(p.positivePayLayout()), Types.NVARCHAR)
                .param("pattern", CheckAssignmentRules.trim(p.fileNamePattern()), Types.NVARCHAR).param("delivery", delivery)
                .param("channel", CheckAssignmentRules.trim(p.apiChannel()), Types.NVARCHAR).param("host", CheckAssignmentRules.trim(p.sftpHost()), Types.NVARCHAR)
                .param("path", CheckAssignmentRules.trim(p.sftpPath()), Types.NVARCHAR)
                .param("stmt", CheckAssignmentRules.trim(p.statementLayout()), Types.NVARCHAR)
                .param("stock", CheckAssignmentRules.trim(p.checkStock()), Types.NVARCHAR).param("top", top).param("left", left).param("from", from)
                .param("reason", reason).param("by", currentUser.requireId()).param("at", CheckControls.utc(clock.now())).update();
        var internal = jdbc.sql("SELECT id FROM chk.bank_interface WHERE public_id = :id").param("id", id).query(Long.class).single();
        for (var a : accountIds) {
            jdbc.sql("INSERT INTO chk.bank_interface_account (interface_id, bank_account_id) VALUES (:i, :b)").param("i", internal).param("b", a).update();
        }
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Bank interface " + code + " v" + version + ": " + name + " ("
                + String.join(", ", accountCodes) + ")", null, null, null, null, Set.of()));
        audit.record(AuditEntry.of(CheckService.MODULE, "bank-interfaces", "BANK_INTERFACE_PROPOSED").object("BankInterface", code + " v" + version)
                .reason(reason).after(Map.of("delivery", delivery, "positivePay", p.positivePay(), "accounts", String.join(", ", accountCodes),
                        "spec", spec)).build());
        return list().stream().filter(v -> v.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var status = switch (e.outcome()) {
            case APPROVED -> "APPROVED";
            case CANCELLED -> "WITHDRAWN";
            default -> "REJECTED";
        };
        var n = jdbc.sql("""
                UPDATE chk.bank_interface SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :r, row_version = row_version + 1
                WHERE public_id = :id AND status = 'PENDING'""").param("s", status)
                .param("by", e.outcome() == WorkflowEvents.Outcome.CANCELLED ? null : e.actorUserId(), Types.BIGINT)
                .param("at", CheckControls.utc(clock.now())).param("r", e.reason(), Types.NVARCHAR).param("id", UUID.fromString(e.documentRef())).update();
        if (n > 0) {
            audit.record(AuditEntry.of(CheckService.MODULE, "bank-interfaces", "BANK_INTERFACE_" + status).object("BankInterface", e.documentRef())
                    .severity(AuditEntry.Severity.MEDIUM).reason(e.reason()).build());
        }
    }

    /** A positive pay file in {@code layout} for sample checks (never real data), to check a layout before proposing it. */
    public String preview(String layout) {
        access.require(MANAGE);
        var l = layout(layout);
        return BankFileLayouts.render(l, "000123456789", List.of(
                new BankFileLayouts.Item("ISSUE", "0005001", clock.today(), new BigDecimal("12345.60"), "Sample Supplier Inc. (sample)"),
                new BankFileLayouts.Item("ISSUE", "0005002", clock.today(), new BigDecimal("980.00"), "Juan dela Cruz (sample)"),
                new BankFileLayouts.Item("VOID", "0004999", clock.today().minusDays(3), new BigDecimal("500.00"), "Sample Payee (sample)")));
    }

    /** The bank's statement file of {@code bankAccountId} in PCSO's statement upload format, with the profile's layout. */
    @Transactional(readOnly = true)
    public String convertStatement(UUID bankAccountId, String text) {
        access.requireAny("brec:recon:read");
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        access.requireRecord("brec:recon:read", bank.orgUnitId(), bank.fundCode(), "Bank account"); // Inc 164
        var p = inForce(bank.id(), clock.today()).orElseThrow(() -> new Errors.RuleViolation("NO_BANK_INTERFACE",
                "No approved bank interface profile covers bank account " + bank.code()));
        if (p.statementLayout() == null) {
            throw new Errors.RuleViolation("NO_STATEMENT_LAYOUT", "Profile " + p.code() + " has no statement layout");
        }
        try {
            var out = BankFileLayouts.convertStatement(BankFileLayouts.statement(p.statementLayout(), json), bank.code(), text);
            audit.record(AuditEntry.of(CheckService.MODULE, "bank-interfaces", "BANK_STATEMENT_CONVERTED").object("BankAccount", bank.code())
                    .after(Map.of("profile", p.code() + " v" + p.version())).build());
            return out;
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("STATEMENT_NOT_IN_LAYOUT", e.getMessage());
        }
    }

    BankFileLayouts.PositivePayLayout layout(String text) {
        try {
            return BankFileLayouts.positivePay(text, json);
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("INVALID_LAYOUT", e.getMessage());
        }
    }

    /** The demo layouts, labelled, to start a profile from. */
    Map<String, String> demoLayouts() {
        var m = new LinkedHashMap<String, String>();
        m.put("positivePay", BankFileLayouts.DEMO_POSITIVE_PAY);
        m.put("statement", BankFileLayouts.DEMO_STATEMENT);
        return m;
    }

    private String name(Long id) {
        return id == null ? null : users.find(id).map(UserDirectory.UserRef::displayName).orElse(null);
    }

    private static Instant instant(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }
}
