package ph.gov.pcso.fas.checkmanagement.internal;

import static ph.gov.pcso.fas.checkmanagement.internal.CheckJournalVouchers.abbreviate;
import static ph.gov.pcso.fas.checkmanagement.internal.CheckJournalVouchers.instant;
import static ph.gov.pcso.fas.checkmanagement.internal.CheckJournalVouchers.required;
import static ph.gov.pcso.fas.checkmanagement.internal.CheckJournalVouchers.text;
import static ph.gov.pcso.fas.checkmanagement.internal.CheckJournalVouchers.utc;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accountspayable.DisbursementApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Increment 110, TOR 15.10: voiding a check after its release, when it comes back uncashed (returned to the cashier, or
 * reported by the bank as not negotiated). The void is approved by the treasurer ({@value #WORKFLOW}), never by the
 * requester. Its reversing JEV is generated on tagging and held (as in TOR 15.8); on approval it posts, which puts the
 * payable back on the supplier's account; the voucher returns to awaiting payment, its paid tag is lifted (kept, with who,
 * when and why), and the check number stays voided. A check the bank has paid, cleared in the bank reconciliation or
 * appearing on a bank statement, is refused. A replacement of a stale or lost check is not voided this way.
 */
@Service
class CheckReleasedVoids {

    static final String WORKFLOW = "CHK_RELEASED_VOID";
    static final Set<String> SOURCES = Set.of("CASHIER", "BANK");

    private final JdbcClient jdbc;
    private final CheckRepository checks;
    private final CheckJournalVouchers jevs;
    private final DisbursementApi vouchers;
    private final BankAccountDirectory banks;
    private final WorkflowApi workflow;
    private final UserDirectory users;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final CheckScope scope; // Inc 164

    CheckReleasedVoids(JdbcClient jdbc, CheckRepository checks, CheckJournalVouchers jevs, DisbursementApi vouchers, BankAccountDirectory banks,
            WorkflowApi workflow, UserDirectory users, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            CheckScope scope) {
        this.scope = scope;
        this.jdbc = jdbc;
        this.checks = checks;
        this.jevs = jevs;
        this.vouchers = vouchers;
        this.banks = banks;
        this.workflow = workflow;
        this.users = users;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record VoidInput(String source, LocalDate returnedOn, String bankRef, String reason) {
    }

    record ReleasedVoid(UUID id, UUID checkId, String checkNo, String bankAccountCode, String payee, BigDecimal amount, String dvNo, String source,
            LocalDate returnedOn, String bankRef, String reason, String status, String requestedBy, Instant requestedAt, String decidedBy,
            Instant decidedAt, String decisionReason, String journalNo) {
    }

    /** Tags a released check returned uncashed for voiding; its reversing JEV is generated now and held for the approval. */
    @Transactional
    public ReleasedVoid request(UUID checkId, VoidInput in) {
        scope.requireAnyOf(CheckTagging.RELEASE, CheckService.PREPARE);
        var source = in.source() == null || in.source().isBlank() ? "CASHIER" : in.source().trim().toUpperCase(Locale.ROOT);
        if (!SOURCES.contains(source)) {
            throw new Errors.RuleViolation("INVALID_SOURCE", "Say whether the check came back to the cashier or the bank reported it");
        }
        var why = required(in.reason(), "The reason");
        var returned = in.returnedOn() == null ? clock.today() : in.returnedOn();
        if (returned.isAfter(clock.today())) {
            throw new Errors.RuleViolation("INVALID_DATE", "The check cannot come back on a future date");
        }
        var bankRef = in.bankRef() == null || in.bankRef().isBlank() ? null : in.bankRef().trim();
        if ("BANK".equals(source) && bankRef == null) {
            throw new Errors.RuleViolation("REQUIRED", "Give the bank's reference for its report");
        }
        var c = checks.lockByPublicId(checkId).orElseThrow(() -> new Errors.NotFound("Check"));
        var bank = scope.requireEither(CheckTagging.RELEASE, CheckService.PREPARE, c.getBankAccountId(), "Check");
        if (jdbc.sql("SELECT COUNT(*) FROM chk.check_replacement WHERE new_check_id = :id").param("id", c.getId()).query(Long.class).single() > 0) {
            throw new Errors.RuleViolation("REPLACEMENT_CHECK", "Check " + c.getCheckNo() + " replaces a stale or lost check; tag it stale or lost instead");
        }
        // the bank must not have paid it: not cleared, and on no statement of the account
        var onStatement = jdbc.sql("""
                SELECT TOP 1 CONVERT(NVARCHAR(10), txn_date, 23) FROM brec.statement_line
                WHERE bank_account_id = :b AND debit > 0 AND (reference = :no OR (match_kind = 'CHECK' AND match_ref = :id))
                ORDER BY txn_date""").param("b", c.getBankAccountId()).param("no", c.getCheckNo()).param("id", c.getPublicId().toString())
                .query(String.class).optional();
        if (c.getClearedOn() == null && onStatement.isPresent()) {
            throw new Errors.Conflict("CHECK_ON_STATEMENT", "Check " + c.getCheckNo() + " appears on the bank statement of " + onStatement.get()
                    + " as paid; it cannot be voided");
        }
        var text = ("BANK".equals(source) ? "Reported uncashed by the bank (" + bankRef + ")" : "Returned uncashed to the cashier") + " on " + returned
                + ": " + why;
        c.voidRequested(abbreviate("Voided after release: " + text, 1000));
        history(c, Check.Status.RELEASED, Check.Status.CANCEL_PENDING, "Void after release requested. " + text);
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO chk.released_check_void (public_id, check_id, source, returned_on, bank_ref, reason, status, requested_by, requested_at)
                VALUES (:id, :c, :s, :d, :ref, :r, 'PENDING', :by, :at)""").param("id", id).param("c", c.getId()).param("s", source).param("d", returned)
                .param("ref", text(bankRef)).param("r", abbreviate(why, 1000)).param("by", currentUser.requireId()).param("at", utc(clock.now())).update();
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Void released check " + c.getCheckNo() + " (" + bank.code() + ") · "
                + c.getPayeeName(), c.getAmount(), "PHP", bank.fundCode(), bank.orgUnitId(), Set.of()));
        jevs.generate(c, "VOIDED", text, currentUser.requireId()); // held until approved, as in TOR 15.8
        audit.record(AuditEntry.of(CheckService.MODULE, "checks", "CHECK_VOID_REQUESTED").object("Check", bank.code() + ":" + c.getCheckNo())
                .severity(AuditEntry.Severity.HIGH).reason(text).build());
        return find(id);
    }

    @EventListener
    @Transactional
    void on(WorkflowEvents.InstanceCompleted e) {
        if (!WORKFLOW.equals(e.documentType())) {
            return;
        }
        var row = jdbc.sql("SELECT check_id, reason FROM chk.released_check_void WHERE public_id = :id AND status = 'PENDING'")
                .param("id", UUID.fromString(e.documentRef())).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).optional().orElse(null);
        if (row == null) {
            return;
        }
        var c = checks.findById((Long) row[0]).flatMap(x -> checks.lockByPublicId(x.getPublicId())).orElseThrow();
        var bank = banks.findById(c.getBankAccountId()).orElseThrow();
        var now = utc(clock.now());
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            var status = switch (e.outcome()) {
                case REJECTED -> "REJECTED";
                case RETURNED -> "RETURNED";
                default -> "WITHDRAWN";
            };
            c.cancelRefused(Check.Status.RELEASED);
            history(c, Check.Status.CANCEL_PENDING, Check.Status.RELEASED, "Void after release " + status.toLowerCase(Locale.ROOT)
                    + (e.reason() == null ? "" : ": " + e.reason()));
            jevs.closed(c, e); // nothing posts
            jdbc.sql("""
                    UPDATE chk.released_check_void SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :r
                    WHERE public_id = :id AND status = 'PENDING'""").param("s", status)
                    .param("by", new SqlParameterValue(Types.BIGINT, "WITHDRAWN".equals(status) ? null : e.actorUserId())).param("at", now)
                    .param("r", text(abbreviate(e.reason(), 1000))).param("id", UUID.fromString(e.documentRef())).update();
            return;
        }
        // the reversing JEV generated on tagging posts now: the bank gets the amount back and the payable is reinstated
        var journal = jevs.post(c, e, "VOIDED", c.getStatusReason());
        c.cancelled(journal);
        history(c, Check.Status.CANCEL_PENDING, Check.Status.CANCELLED, "Voided after release; the voucher awaits payment again"
                + (e.reason() == null ? "" : ": " + e.reason()));
        var dv = vouchers.findById(c.getDvId()).orElseThrow();
        var ref = bank.code() + ":" + c.getCheckNo();
        vouchers.paymentVoided(dv.publicId(), clock.today(), ref, (String) row[1]);
        jdbc.sql("""
                UPDATE chk.paid_tag SET lifted_by = :by, lifted_at = :at, lifted_reason = :r WHERE dv_id = :dv AND lifted_at IS NULL""")
                .param("by", e.actorUserId()).param("at", now).param("r", abbreviate("Check " + ref + " voided after release: " + row[1], 1000))
                .param("dv", c.getDvId()).update();
        jdbc.sql("""
                UPDATE chk.released_check_void SET status = 'APPROVED', decided_by = :by, decided_at = :at, decision_reason = :r, journal_id = :j
                WHERE public_id = :id AND status = 'PENDING'""").param("by", e.actorUserId()).param("at", now)
                .param("r", text(abbreviate(e.reason(), 1000))).param("j", journal).param("id", UUID.fromString(e.documentRef())).update();
        audit.record(AuditEntry.of(CheckService.MODULE, "checks", "CHECK_VOIDED_AFTER_RELEASE").object("Check", ref).transactionRef(dv.dvNo())
                .severity(AuditEntry.Severity.HIGH).after(Map.of("amount", c.getAmount().toPlainString())).reason((String) row[1]).build());
    }

    @Transactional(readOnly = true)
    public List<ReleasedVoid> list(String status, UUID checkId) {
        var visible = access.requireAny(CheckService.READ);
        var inScope = CheckScope.filter(visible, "c.bank_account_id", "rv");
        Long check = checkId == null ? null : checks.findByPublicId(checkId).map(Check::getId).orElse(-1L);
        var s = status == null || status.isBlank() ? null : status.trim().toUpperCase(Locale.ROOT);
        return jdbc.sql("""
                SELECT v.public_id FROM chk.released_check_void v JOIN chk.[check] c ON c.id = v.check_id
                WHERE (:s IS NULL OR v.status = :s) AND (:c IS NULL OR v.check_id = :c) AND\s""" + inScope.sql() + " ORDER BY v.requested_at DESC")
                .params(inScope.params()).param("s", new SqlParameterValue(Types.NVARCHAR, s)).param("c", new SqlParameterValue(Types.BIGINT, check))
                .query(UUID.class).list().stream().map(this::find).toList();
    }

    private ReleasedVoid find(UUID id) {
        return jdbc.sql("""
                SELECT v.public_id, c.public_id, c.check_no, b.code, c.payee_name, c.amount, d.dv_no, v.source, v.returned_on, v.bank_ref, v.reason,
                       v.status, v.requested_by, v.requested_at, v.decided_by, v.decided_at, v.decision_reason, j.journal_no
                FROM chk.released_check_void v JOIN chk.[check] c ON c.id = v.check_id JOIN cash.bank_account b ON b.id = c.bank_account_id
                JOIN ap.disbursement_voucher d ON d.id = c.dv_id
                OUTER APPLY (SELECT TOP 1 x.journal_no FROM chk.check_jev x WHERE x.check_id = c.id AND x.event = 'VOIDED' AND x.journal_id = v.journal_id) j
                WHERE v.public_id = :id""").param("id", id).query((rs, n) -> {
                    var decided = rs.getObject(15, Long.class);
                    return new ReleasedVoid(UUID.fromString(rs.getString(1)), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getString(4),
                            rs.getString(5), rs.getBigDecimal(6), rs.getString(7), rs.getString(8), rs.getObject(9, LocalDate.class), rs.getString(10),
                            rs.getString(11), rs.getString(12), name(rs.getLong(13)), instant(rs.getObject(14, LocalDateTime.class)),
                            decided == null ? null : name(decided), instant(rs.getObject(16, LocalDateTime.class)), rs.getString(17), rs.getString(18));
                }).single();
    }

    private void history(Check c, Check.Status from, Check.Status to, String reason) {
        jdbc.sql("""
                INSERT INTO chk.check_status_history (check_id, from_status, to_status, changed_by, changed_at, reason)
                VALUES (:c, :f, :t, :by, :at, :r)""").param("c", c.getId()).param("f", from.name()).param("t", to.name())
                .param("by", new SqlParameterValue(Types.BIGINT, RequestContext.current().actorUserId()))
                .param("at", java.time.LocalDateTime.ofInstant(clock.now(), java.time.ZoneOffset.UTC)).param("r", text(abbreviate(reason, 1000))).update();
    }

    private String name(long userId) {
        return users.find(userId).map(UserDirectory.UserRef::displayName).orElse("User " + userId);
    }
}
