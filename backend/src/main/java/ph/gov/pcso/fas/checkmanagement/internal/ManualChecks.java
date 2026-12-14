package ph.gov.pcso.fas.checkmanagement.internal;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accountspayable.DisbursementApi;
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
 * Manual checks (TOR 15.9): a check written by hand (an emergency payment, the check printer unavailable, a bank that
 * requires it), still only for an approved disbursement voucher (PD 1445 Sec. 4(6): no payment without a voucher and its
 * supporting documents). The preparer asks for it with the ground and reason; it is approved level by level through
 * {@value #WORKFLOW}, whose amount bands PCSO sets (demo: the Treasurer; the Finance Head from ₱500,000; the General
 * Manager from ₱5,000,000), by people other than the requester. While open, its amount is earmarked on the bank account
 * and the voucher cannot be paid any other way. The funds are checked when it is asked for, at its final approval and
 * when the check is drawn (TOR 15.13, no override). Once approved, a preparer who did not approve it draws the check:
 * the next number of the account's booklet, posted like any check, then signed and released as usual. Manual checks
 * are not sent to the check printer (they are written by hand on the numbered form).
 */
@Service
class ManualChecks {

    static final String WORKFLOW = "CHK_MANUAL";
    static final List<String> GROUNDS = List.of("EMERGENCY", "PRINTER_UNAVAILABLE", "BANK_REQUIREMENT", "OTHER");

    private final JdbcClient jdbc;
    private final CheckService checks;
    private final CheckControls controls;
    private final CheckAssignmentRules rules;
    private final DisbursementApi vouchers;
    private final BankAccountDirectory banks;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final CheckScope scope; // Inc 164

    ManualChecks(JdbcClient jdbc, CheckService checks, CheckControls controls, CheckAssignmentRules rules, DisbursementApi vouchers,
            BankAccountDirectory banks, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, UserDirectory users, BusinessClock clock,
            AuditTrail audit, CheckScope scope) {
        this.scope = scope;
        this.jdbc = jdbc;
        this.checks = checks;
        this.controls = controls;
        this.rules = rules;
        this.vouchers = vouchers;
        this.banks = banks;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    record Approval(int level, String step, String by, Instant at) {
    }

    record ManualView(UUID id, String requestNo, UUID dvId, String dvNo, String payee, BigDecimal amount, String bankAccount, String bankAccountName,
            String ruleName, LocalDate checkDate, String ground, String reason, String status, String requestedBy, Instant requestedAt,
            List<Approval> approvals, String waitingFor, String decidedBy, Instant decidedAt, String decisionReason, UUID checkId, String checkNo,
            String drawnBy, Instant drawnAt, boolean requestedByMe) {
    }

    record Request(UUID dvId, UUID bankAccountId, LocalDate checkDate, String ground, String reason) {
    }

    @Transactional
    public ManualView request(Request in) {
        access.requireAny(CheckService.PREPARE);
        var dv = vouchers.find(in.dvId() == null ? new UUID(0, 0) : in.dvId()).orElseThrow(() -> new Errors.NotFound("Voucher"));
        access.requireRecord(CheckService.PREPARE, dv.orgUnitId(), dv.fundCode(), "Voucher"); // the voucher's office too (Inc 164)
        if (!dv.payable()) {
            throw new Errors.Conflict("DV_NOT_PAYABLE", "Voucher " + dv.dvNo() + " is " + dv.status() + "; only an approved, unpaid voucher is paid");
        }
        if (dv.paymentMethod() != null) {
            throw new Errors.Conflict("CHECK_EXISTS", "Voucher " + dv.dvNo() + " is already being paid (" + dv.paymentRef() + ")");
        }
        var ground = in.ground() == null ? "" : in.ground().trim().toUpperCase(Locale.ROOT);
        if (!GROUNDS.contains(ground)) {
            throw new Errors.RuleViolation("GROUND_REQUIRED", "Say why the check is written by hand: emergency, printer unavailable, bank requirement or other");
        }
        var reason = CheckAssignmentRules.required(in.reason(), "Explain why a manual check is needed", 1000);
        var date = in.checkDate() == null ? clock.today() : in.checkDate();
        var rule = rules.resolve(dv, date);
        BankAccountDirectory.BankAccountRef bank;
        if (rule.isPresent()) {
            bank = banks.findById(rule.get().bankAccountId()).orElseThrow();
            if (in.bankAccountId() != null && !in.bankAccountId().equals(bank.publicId())) {
                throw new Errors.RuleViolation("RULE_ASSIGNS_OTHER_ACCOUNT", "Assignment rule \"" + rule.get().name() + "\" assigns voucher " + dv.dvNo()
                        + " to bank account " + bank.code());
            }
        } else {
            bank = banks.find(in.bankAccountId() == null ? new UUID(0, 0) : in.bankAccountId())
                    .orElseThrow(() -> new Errors.RuleViolation("BANK_ACCOUNT_REQUIRED", "No assignment rule covers voucher " + dv.dvNo()
                            + ": choose the bank account"));
        }
        scope.requireFor(CheckService.PREPARE, bank); // the account's office and fund (Inc 164)
        if (!bank.active()) {
            throw new Errors.RuleViolation("BANK_ACCOUNT_CLOSED", "Bank account " + bank.code() + " is closed");
        }
        if (!dv.fundCode().equals(bank.fundCode())) {
            throw new Errors.RuleViolation("FUND_MISMATCH", "Voucher " + dv.dvNo() + " is charged to " + dv.fundCode() + "; bank account " + bank.code()
                    + " holds " + bank.fundCode() + " money");
        }
        if (dv.foreign() || bank.foreign()) {
            throw new Errors.RuleViolation("MANUAL_PESO_ONLY", "Manual checks are drawn in pesos on peso accounts; pay foreign-currency vouchers by printed check");
        }
        controls.requireFunds(new CheckControls.Attempt("MANUAL_REQUEST", bank, dv, dv.netAmount(), null, date, dv.dvNo(), null));
        var year = clock.today().getYear();
        var seq = jdbc.sql("SELECT NEXT VALUE FOR chk.manual_check_seq").query(Long.class).single();
        var no = String.format("MC-%d-%05d", year, seq);
        var id = UUID.randomUUID();
        try {
            jdbc.sql("""
                    INSERT INTO chk.manual_check_request (public_id, request_no, dv_id, bank_account_id, rule_id, amount, check_date, ground, reason, status,
                        requested_by, requested_at, row_version)
                    VALUES (:id, :no, :dv, :bank, :rule, :amt, :d, :g, :r, 'PENDING', :by, :at, 0)""").param("id", id).param("no", no).param("dv", dv.id())
                    .param("bank", bank.id()).param("rule", rule.map(CheckAssignmentRules.Match::ruleId).orElse(null), Types.BIGINT)
                    .param("amt", dv.netAmount()).param("d", in.checkDate(), Types.DATE).param("g", ground).param("r", reason)
                    .param("by", currentUser.requireId()).param("at", CheckControls.utc(clock.now())).update();
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new Errors.Conflict("MANUAL_CHECK_REQUESTED", "Voucher " + dv.dvNo() + " already has an open manual check request");
        }
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Manual check " + no + " · " + dv.payeeName() + " · " + dv.dvNo(),
                dv.netAmount(), "PHP", dv.fundCode(), null, Set.of()));
        audit.record(AuditEntry.of(CheckService.MODULE, "manual-checks", "MANUAL_CHECK_REQUESTED").object("ManualCheckRequest", no)
                .transactionRef(dv.dvNo()).reason(reason).after(Map.of("bankAccount", bank.code(), "amount", dv.netAmount().toPlainString(), "ground", ground))
                .build());
        return view(id);
    }

    /** The approval came to an end. At the final approval the funds must still cover it, or the approval is refused. */
    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var r = jdbc.sql("SELECT id, bank_account_id, dv_id, amount, request_no, check_date FROM chk.manual_check_request WHERE public_id = :id AND status = 'PENDING'")
                .param("id", UUID.fromString(e.documentRef()))
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getBigDecimal(4), rs.getString(5),
                        rs.getObject(6, LocalDate.class)}).optional().orElse(null);
        if (r == null) {
            return;
        }
        var status = switch (e.outcome()) {
            case APPROVED -> "APPROVED";
            case CANCELLED -> "WITHDRAWN";
            default -> "REJECTED";
        };
        if ("APPROVED".equals(status)) {
            var bank = banks.findById((long) r[1]).orElseThrow();
            var dv = vouchers.findById((long) r[2]).orElseThrow();
            controls.requireFunds(new CheckControls.Attempt("MANUAL_APPROVAL", bank, dv, (BigDecimal) r[3], null, (LocalDate) r[5], (String) r[4],
                    (Long) r[0]));
        }
        jdbc.sql("""
                UPDATE chk.manual_check_request SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :r, row_version = row_version + 1
                WHERE id = :id""").param("s", status).param("by", e.outcome() == WorkflowEvents.Outcome.CANCELLED ? null : e.actorUserId(), Types.BIGINT)
                .param("at", CheckControls.utc(clock.now())).param("r", CheckControls.cut(e.reason(), 1000), Types.NVARCHAR).param("id", r[0]).update();
        audit.record(AuditEntry.of(CheckService.MODULE, "manual-checks", "MANUAL_CHECK_" + status).object("ManualCheckRequest", r[4])
                .severity(AuditEntry.Severity.MEDIUM).reason(e.reason()).build());
    }

    /**
     * Draws the approved manual check: the next number of the bank account's booklet, posted and sent for signature like
     * any check. Drawn by a preparer who approved none of its levels; the funds are checked again.
     */
    @Transactional
    public ManualView draw(UUID requestId, String duplicateReason) {
        access.requireAny(CheckService.PREPARE);
        var r = jdbc.sql("SELECT id, status, dv_id, bank_account_id, check_date, request_no FROM chk.manual_check_request WITH (UPDLOCK) WHERE public_id = :id")
                .param("id", requestId).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getLong(4),
                        rs.getObject(5, LocalDate.class), rs.getString(6)}).optional().orElseThrow(() -> new Errors.NotFound("Manual check request"));
        scope.requireRecord(CheckService.PREPARE, (long) r[3], "Manual check request");
        if (!"APPROVED".equals(r[1])) {
            throw new Errors.Conflict("NOT_APPROVED", "Manual check request " + r[5] + " is " + words((String) r[1]).toLowerCase(Locale.ROOT)
                    + "; only an approved request is drawn");
        }
        var me = currentUser.requireId();
        if (approvals(requestId).stream().anyMatch(a -> a.byId() == me)) {
            throw new Errors.SodViolation("SOD-04", "An approver of manual check request " + r[5] + " cannot draw the check");
        }
        var dv = vouchers.findById((long) r[2]).orElseThrow();
        var bank = banks.findById((long) r[3]).orElseThrow();
        var view = CheckControls.within(new CheckControls.Context("MANUAL", null, (Long) r[0], duplicateReason, "MANUAL_CHECK"),
                () -> checks.prepare(dv.publicId(), bank.publicId(), (LocalDate) r[4]));
        var checkId = jdbc.sql("SELECT id FROM chk.[check] WHERE public_id = :id").param("id", view.id()).query(Long.class).single();
        jdbc.sql("""
                UPDATE chk.manual_check_request SET status = 'DRAWN', check_id = :c, drawn_by = :by, drawn_at = :at, row_version = row_version + 1
                WHERE id = :id""").param("c", checkId).param("by", me).param("at", CheckControls.utc(clock.now())).param("id", r[0]).update();
        audit.record(AuditEntry.of(CheckService.MODULE, "manual-checks", "MANUAL_CHECK_DRAWN").object("ManualCheckRequest", r[5])
                .transactionRef(dv.dvNo()).after(Map.of("check", bank.code() + ":" + view.checkNo())).build());
        return view(requestId);
    }

    /** The requester withdraws an open request (its approval is withdrawn and the earmark lifted). */
    @Transactional
    public ManualView withdraw(UUID requestId, String reason) {
        access.requireAny(CheckService.PREPARE);
        var why = CheckAssignmentRules.required(reason, "Give the reason", 1000);
        var r = jdbc.sql("SELECT id, status, requested_by, request_no, bank_account_id FROM chk.manual_check_request WITH (UPDLOCK) WHERE public_id = :id")
                .param("id", requestId).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4), rs.getLong(5)})
                .optional().orElseThrow(() -> new Errors.NotFound("Manual check request"));
        scope.requireRecord(CheckService.PREPARE, (long) r[4], "Manual check request");
        if (!"PENDING".equals(r[1]) && !"APPROVED".equals(r[1])) {
            throw new Errors.Conflict("NOT_OPEN", "Manual check request " + r[3] + " is no longer open");
        }
        if ((long) r[2] != currentUser.requireId()) {
            throw new Errors.Forbidden("requester", "Only the requester withdraws a manual check request");
        }
        if ("PENDING".equals(r[1])) {
            workflow.withdraw(WORKFLOW, requestId.toString(), why);
        }
        jdbc.sql("UPDATE chk.manual_check_request SET status = 'WITHDRAWN', decision_reason = :r, row_version = row_version + 1 WHERE id = :id")
                .param("r", why).param("id", r[0]).update();
        audit.record(AuditEntry.of(CheckService.MODULE, "manual-checks", "MANUAL_CHECK_WITHDRAWN").object("ManualCheckRequest", r[3]).reason(why).build());
        return view(requestId);
    }

    @Transactional(readOnly = true)
    public List<ManualView> list(String status) {
        var visible = access.requireAny(CheckService.READ);
        var inScope = CheckScope.filter(visible, "m.bank_account_id", "mc");
        var s = status == null || status.isBlank() ? null : status.trim().toUpperCase(Locale.ROOT);
        return jdbc.sql("SELECT m.public_id FROM chk.manual_check_request m WHERE (:s IS NULL OR m.status = :s) AND " + inScope.sql()
                + " ORDER BY m.requested_at DESC, m.id DESC").params(inScope.params())
                .param("s", s, Types.NVARCHAR).query(UUID.class).list().stream().map(this::view).toList();
    }

    /** One approval level of manual checks: from what amount (inclusive; null = every amount). */
    public record Level(int stepNo, String step, java.math.BigDecimal fromAmount) {
    }

    /**
     * The approval levels and amount bands in force today, read from the approved routing of {@value #WORKFLOW} (the
     * workflow routing matrix, the same the engine routes by). {@code placeholder}: still the version shipped with FAS
     * (Treasurer; Finance Head from 500,000; General Manager from 5,000,000), until PCSO approves its own (CL-016).
     */
    public record Levels(int version, LocalDate effectiveFrom, boolean placeholder, List<Level> levels) {
    }

    @Transactional(readOnly = true)
    public Levels levels() {
        access.requireAny(CheckService.READ); // the routing is entity-wide; any office's reader sees it (Inc 164)
        var v = jdbc.sql("""
                SELECT TOP 1 v.id, v.version_no, v.effective_from, v.proposed_by FROM wf.workflow_version v
                JOIN wf.workflow_definition d ON d.id = v.definition_id
                WHERE d.document_type = :t AND v.status = 'APPROVED' AND v.effective_from <= :today
                ORDER BY v.effective_from DESC, v.version_no DESC""").param("t", WORKFLOW).param("today", clock.today())
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getInt(2), rs.getObject(3, LocalDate.class), rs.getObject(4, Long.class)})
                .optional().orElseThrow(() -> new Errors.NotFound("Approval routing of manual checks"));
        var levels = jdbc.sql("SELECT step_no, name, min_amount FROM wf.workflow_step WHERE version_id = :v ORDER BY step_no").param("v", (Long) v[0])
                .query((rs, n) -> new Level(rs.getInt(1), rs.getString(2), rs.getBigDecimal(3) == null ? null
                        : rs.getBigDecimal(3).setScale(2, java.math.RoundingMode.HALF_UP))).list();
        // seeded by the migration (no proposer): the placeholder shipped with FAS
        return new Levels((int) v[1], (LocalDate) v[2], v[3] == null, levels);
    }

    private record Acted(int level, String step, long byId, Instant at) {
    }

    private List<Acted> approvals(UUID requestId) {
        return jdbc.sql("""
                SELECT t.step_no, t.step_name, t.acted_by, t.acted_at FROM wf.approval_task t JOIN wf.workflow_instance i ON i.id = t.instance_id
                WHERE i.document_type = :t AND i.document_ref = :r AND t.status = 'APPROVED' AND t.acted_by IS NOT NULL ORDER BY t.step_no""")
                .param("t", WORKFLOW).param("r", requestId.toString())
                .query((rs, n) -> new Acted(rs.getInt(1), rs.getString(2), rs.getLong(3), rs.getObject(4, LocalDateTime.class).toInstant(ZoneOffset.UTC)))
                .list();
    }

    ManualView view(UUID id) {
        var me = currentUser.requireId();
        var row = jdbc.sql("""
                SELECT r.request_no, dv.public_id, dv.dv_no, dv.payee_name, r.amount, b.code, b.account_name, ar.name, r.check_date, r.ground, r.reason,
                       r.status, r.requested_by, r.requested_at, r.decided_by, r.decided_at, r.decision_reason, c.public_id, c.check_no, r.drawn_by, r.drawn_at
                FROM chk.manual_check_request r JOIN ap.disbursement_voucher dv ON dv.id = r.dv_id JOIN cash.bank_account b ON b.id = r.bank_account_id
                LEFT JOIN chk.assignment_rule ar ON ar.id = r.rule_id LEFT JOIN chk.[check] c ON c.id = r.check_id
                WHERE r.public_id = :id""").param("id", id).query((rs, n) -> new Object[] {rs.getString(1), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getString(4), rs.getBigDecimal(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getObject(9, LocalDate.class),
                        rs.getString(10), rs.getString(11), rs.getString(12), rs.getLong(13), rs.getObject(14, LocalDateTime.class), rs.getObject(15, Long.class),
                        rs.getObject(16, LocalDateTime.class), rs.getString(17), rs.getObject(18, UUID.class), rs.getString(19), rs.getObject(20, Long.class),
                        rs.getObject(21, LocalDateTime.class)}).single();
        var r = row;
        var status = (String) r[11];
        var acted = approvals(id).stream().map(a -> new Approval(a.level(), a.step(), name(a.byId()), a.at())).toList();
        var waiting = "PENDING".equals(status) ? workflow.openStep(WORKFLOW, id.toString()).map(WorkflowApi.OpenStep::stepName).orElse(null) : null;
        return new ManualView(id, (String) r[0], (UUID) r[1], (String) r[2], (String) r[3], CheckControls.two((BigDecimal) r[4]), (String) r[5],
                (String) r[6], (String) r[7], (LocalDate) r[8], (String) r[9], (String) r[10], status, name((Long) r[12]), instant((LocalDateTime) r[13]),
                acted, waiting, name((Long) r[14]), instant((LocalDateTime) r[15]), (String) r[16], (UUID) r[17], (String) r[18], name((Long) r[19]),
                instant((LocalDateTime) r[20]), (Long) r[12] == me);
    }

    private String name(Long id) {
        return id == null ? null : users.find(id).map(UserDirectory.UserRef::displayName).orElse(null);
    }

    private static Instant instant(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }

    private static String words(String s) {
        return CheckAssignmentRules.words(s);
    }
}
