package ph.gov.pcso.fas.checkmanagement.internal;

import static ph.gov.pcso.fas.checkmanagement.internal.CheckJournalVouchers.instant;
import static ph.gov.pcso.fas.checkmanagement.internal.CheckJournalVouchers.required;
import static ph.gov.pcso.fas.checkmanagement.internal.CheckJournalVouchers.text;
import static ph.gov.pcso.fas.checkmanagement.internal.CheckJournalVouchers.utc;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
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
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * The tags of a check beside its status (TOR 15.5, 15.10, 15.12):
 * <ul>
 * <li>on hand: the disbursing officer receives unreleased checks into custody (custodian and place), one or many at a
 * time, each tag kept;</li>
 * <li>released: to whom, on what ID and authority, and later the payee's official receipt;</li>
 * <li>reported as disbursed: the released checks of a bank account and period in a numbered report of checks disbursed,
 * prepared by the disbursing officer and received (or returned) by accounting, another person;</li>
 * <li>void blank forms: a check form spoiled before use is voided by number, nothing posted, with the treasurer's
 * approval ({@value #FORM_VOID_WORKFLOW});</li>
 * <li>paid: each voucher is tagged paid on its own payment (its check released, or paid in cash), with who and when;</li>
 * <li>stale: several checks from the list of stale checks, each tagged and approved on its own with its JEV.</li>
 * </ul>
 */
@Service
class CheckTagging {

    static final String FORM_VOID_WORKFLOW = "CHK_FORM_VOID";
    static final String RECEIVE = "chk:disbursed:receive";
    static final String RELEASE = "chk:check:release";
    static final Set<String> UNRELEASED = Set.of("PREPARED", "PARTLY_SIGNED", "AVAILABLE");

    private final JdbcClient jdbc;
    private final CheckService checks;
    private final CheckRepository repository;
    private final CheckBookletRepository booklets;
    private final BankAccountDirectory banks;
    private final WorkflowApi workflow;
    private final UserDirectory users;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final CheckScope scope; // Inc 164

    CheckTagging(JdbcClient jdbc, CheckService checks, CheckRepository repository, CheckBookletRepository booklets, BankAccountDirectory banks,
            WorkflowApi workflow, UserDirectory users, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            CheckScope scope) {
        this.scope = scope;
        this.jdbc = jdbc;
        this.checks = checks;
        this.repository = repository;
        this.booklets = booklets;
        this.banks = banks;
        this.workflow = workflow;
        this.users = users;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    // --- release with the receiver's ID, and the payee's official receipt -------------------------------------------

    record ReleaseInput(String releasedTo, String idType, String idNumber, String authority, String payeeOrNo, LocalDate payeeOrDate) {
    }

    /**
     * Releases an available check (TOR 15.12) to the payee or the payee's authorized representative, recording the ID
     * presented and, for a representative, the authority (special power of attorney or letter); the payee's official
     * receipt may be given now or later. Releasing tags the check released and its voucher paid.
     */
    @Transactional
    public CheckService.CheckView release(UUID checkId, ReleaseInput in) {
        access.requireAny(RELEASE); // checks.release checks the check's office
        var idType = required(in.idType(), "The kind of ID presented");
        var idNumber = required(in.idNumber(), "The ID number");
        var view = checks.release(checkId, in.releasedTo());
        var c = repository.findByPublicId(checkId).orElseThrow();
        jdbc.sql("""
                INSERT INTO chk.check_release_detail (check_id, id_type, id_number, authority, payee_or_no, payee_or_date, recorded_by, recorded_at,
                                                      or_recorded_by, or_recorded_at)
                VALUES (:c, :t, :n, :a, :or, :od, :by, :at, :orby, :orat)""").param("c", c.getId()).param("t", trim(idType, 100))
                .param("n", trim(idNumber, 100)).param("a", text(blank(in.authority()) ? null : trim(in.authority(), 300)))
                .param("or", text(blank(in.payeeOrNo()) ? null : trim(in.payeeOrNo(), 60)))
                .param("od", new SqlParameterValue(Types.DATE, blank(in.payeeOrNo()) ? null : orDate(in.payeeOrDate())))
                .param("by", currentUser.requireId()).param("at", utc(clock.now()))
                .param("orby", new SqlParameterValue(Types.BIGINT, blank(in.payeeOrNo()) ? null : currentUser.requireId()))
                .param("orat", new SqlParameterValue(Types.TIMESTAMP, blank(in.payeeOrNo()) ? null : java.sql.Timestamp.valueOf(utc(clock.now()))))
                .update();
        return view;
    }

    /** The payee's official receipt for a released check (number and date), recorded after the release. */
    @Transactional
    public void payeeReceipt(UUID checkId, String orNo, LocalDate orDate) {
        access.requireAny(RELEASE);
        var no = required(orNo, "The official receipt number");
        var c = repository.findByPublicId(checkId).orElseThrow(() -> new Errors.NotFound("Check"));
        scope.requireCheck(RELEASE, c);
        if (c.getReleasedAt() == null) {
            throw new Errors.Conflict("CHECK_NOT_RELEASED", "Check " + c.getCheckNo() + " has not been released");
        }
        var updated = jdbc.sql("""
                UPDATE chk.check_release_detail SET payee_or_no = :or, payee_or_date = :od, or_recorded_by = :by, or_recorded_at = :at
                WHERE check_id = :c""").param("or", trim(no, 60)).param("od", orDate(orDate)).param("by", currentUser.requireId())
                .param("at", utc(clock.now())).param("c", c.getId()).update();
        if (updated == 0) { // released before the ID was recorded at release
            jdbc.sql("""
                    INSERT INTO chk.check_release_detail (check_id, id_type, id_number, payee_or_no, payee_or_date, recorded_by, recorded_at,
                                                          or_recorded_by, or_recorded_at)
                    VALUES (:c, N'Not recorded at release', N'-', :or, :od, :by, :at, :by, :at)""").param("c", c.getId()).param("or", trim(no, 60))
                    .param("od", orDate(orDate)).param("by", currentUser.requireId()).param("at", utc(clock.now())).update();
        }
        audit.record(AuditEntry.of(CheckService.MODULE, "checks", "CHECK_PAYEE_RECEIPT").object("Check", c.getCheckNo()).after(Map.of("or", no)).build());
    }

    private LocalDate orDate(LocalDate d) {
        var date = d == null ? clock.today() : d;
        if (date.isAfter(clock.today())) {
            throw new Errors.RuleViolation("FUTURE_DATE", "The official receipt cannot be dated after today");
        }
        return date;
    }

    // --- on hand --------------------------------------------------------------------------------------------------

    /** Tags unreleased checks as on hand: received into the custody of {@code custodian} at {@code location} (TOR 15.12). */
    @Transactional
    public int onHand(List<UUID> checkIds, String custodian, String location, String note) {
        scope.requireAnyOf(RELEASE, CheckService.PREPARE);
        var who = required(custodian, "The custodian");
        if (checkIds == null || checkIds.isEmpty()) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the checks on hand");
        }
        for (var id : new LinkedHashSet<>(checkIds)) {
            var c = repository.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Check"));
            scope.requireEither(RELEASE, CheckService.PREPARE, c.getBankAccountId(), "Check");
            if (!UNRELEASED.contains(c.getStatus().name())) {
                throw new Errors.Conflict("CHECK_STATUS", "Check " + c.getCheckNo() + " is " + label(c.getStatus().name())
                        + "; only a check not yet released is on hand");
            }
            jdbc.sql("""
                    INSERT INTO chk.check_on_hand (check_id, custodian, location, note, tagged_by, tagged_at)
                    VALUES (:c, :w, :l, :n, :by, :at)""").param("c", c.getId()).param("w", trim(who, 200))
                    .param("l", text(blank(location) ? null : trim(location, 200))).param("n", text(blank(note) ? null : trim(note, 500)))
                    .param("by", currentUser.requireId()).param("at", utc(clock.now())).update();
            audit.record(AuditEntry.of(CheckService.MODULE, "checks", "CHECK_ON_HAND").object("Check", c.getCheckNo()).after(Map.of("custodian", who)).build());
        }
        return new LinkedHashSet<>(checkIds).size();
    }

    // --- stale, several at once -----------------------------------------------------------------------------------

    record TagResult(UUID checkId, String checkNo, boolean tagged, String message) {
    }

    /**
     * Tags several checks stale (TOR 15.8): each on its own, with its own JEV held for its own approval; a check that
     * cannot be tagged (not yet stale, not released) is reported and the others go ahead.
     */
    public List<TagResult> tagStale(List<UUID> checkIds, String reason) {
        required(reason, "A reason");
        if (checkIds == null || checkIds.isEmpty()) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the checks to tag stale");
        }
        var out = new ArrayList<TagResult>();
        for (var id : new LinkedHashSet<>(checkIds)) {
            try {
                var v = checks.requestStale(id, reason);
                out.add(new TagResult(id, v.checkNo(), true, "Tagged stale; its JEV waits for approval"));
            } catch (DomainException e) {
                out.add(new TagResult(id, repository.findByPublicId(id).map(Check::getCheckNo).orElse(null), false, e.getMessage()));
            }
        }
        return out;
    }

    // --- reports of checks disbursed --------------------------------------------------------------------------------

    record ReportCheck(UUID checkId, String checkNo, LocalDate checkDate, String payee, BigDecimal amount, Instant releasedAt, String releasedTo,
            String dvNo, String status) {
    }

    record DisbursementReport(UUID id, String reportNo, String bankAccountCode, String bankName, LocalDate periodFrom, LocalDate periodTo, String status,
            int checkCount, BigDecimal total, String preparedBy, Instant preparedAt, String decidedBy, Instant decidedAt, String remarks,
            boolean preparedByMe, List<ReportCheck> checks) {
    }

    /**
     * The disbursing officer reports the checks of a bank account released in a period and not yet reported (TOR 15.12):
     * they are tagged reported as disbursed under the report's number until accounting returns the report.
     */
    @Transactional
    public DisbursementReport report(UUID bankAccountId, LocalDate from, LocalDate to) {
        access.requireAny(RELEASE);
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        scope.requireFor(RELEASE, bank);
        if (from == null || to == null || to.isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_PERIOD", "Give the period's first and last day");
        }
        if (to.isAfter(clock.today())) {
            throw new Errors.RuleViolation("FUTURE_PERIOD", "Report only days that have passed");
        }
        var ids = jdbc.sql("""
                SELECT c.id FROM chk.[check] c WITH (UPDLOCK, HOLDLOCK)
                WHERE c.bank_account_id = :b AND c.released_at IS NOT NULL AND c.released_at >= :f AND c.released_at < :t
                  AND NOT EXISTS (SELECT 1 FROM chk.disbursement_report_check r WHERE r.check_id = c.id AND r.active = 1)
                ORDER BY c.check_no""").param("b", bank.id()).param("f", utc(from)).param("t", utc(to.plusDays(1))).query(Long.class).list();
        if (ids.isEmpty()) {
            throw new Errors.RuleViolation("NOTHING_TO_REPORT", "No check of " + bank.code() + " released from " + from + " to " + to + " is left to report");
        }
        var prefix = "RCDISB-" + to.getYear() + "-";
        var last = jdbc.sql("SELECT MAX(report_no) FROM chk.disbursement_report WITH (UPDLOCK, HOLDLOCK) WHERE report_no LIKE :p")
                .param("p", prefix + "%").query(String.class).list().stream().filter(java.util.Objects::nonNull).findFirst().orElse(null);
        var next = last == null ? 1 : Integer.parseInt(last.substring(prefix.length())) + 1;
        var no = prefix + String.format("%04d", next);
        var total = jdbc.sql("SELECT SUM(amount) FROM chk.[check] WHERE id IN (:ids)").param("ids", ids).query(BigDecimal.class).single();
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO chk.disbursement_report (public_id, report_no, bank_account_id, period_from, period_to, status, check_count, total, prepared_by, prepared_at)
                VALUES (:id, :no, :b, :f, :t, 'SUBMITTED', :n, :tot, :by, :at)""").param("id", id).param("no", no).param("b", bank.id())
                .param("f", from).param("t", to).param("n", ids.size()).param("tot", total).param("by", currentUser.requireId())
                .param("at", utc(clock.now())).update();
        var reportId = jdbc.sql("SELECT id FROM chk.disbursement_report WHERE public_id = :id").param("id", id).query(Long.class).single();
        for (var c : ids) {
            jdbc.sql("INSERT INTO chk.disbursement_report_check (report_id, check_id, active) VALUES (:r, :c, 1)").param("r", reportId).param("c", c).update();
        }
        audit.record(AuditEntry.of(CheckService.MODULE, "checks", "CHECKS_REPORTED_DISBURSED").object("DisbursementReport", no)
                .after(Map.of("checks", ids.size(), "total", total.toPlainString())).build());
        return get(id);
    }

    /** Accounting receives the report (another person than its preparer): its checks stay reported as disbursed. */
    @Transactional
    public DisbursementReport receive(UUID reportId, String remarks) {
        return decide(reportId, true, remarks);
    }

    /** Accounting returns the report with the reason: its checks are no longer reported and can be reported again. */
    @Transactional
    public DisbursementReport returnReport(UUID reportId, String reason) {
        return decide(reportId, false, required(reason, "The reason"));
    }

    private DisbursementReport decide(UUID reportId, boolean receive, String remarks) {
        access.requireAny(RECEIVE);
        var head = jdbc.sql("SELECT id, prepared_by, status, report_no, bank_account_id FROM chk.disbursement_report WITH (UPDLOCK) WHERE public_id = :id")
                .param("id", reportId).query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getLong(5)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Report of checks disbursed"));
        scope.requireRecord(RECEIVE, (long) head[4], "Report of checks disbursed");
        if (!"SUBMITTED".equals(head[2])) {
            throw new Errors.Conflict("REPORT_STATUS", "Report " + head[3] + " was already " + label((String) head[2]));
        }
        if ((long) head[1] == currentUser.requireId()) {
            throw new Errors.SodViolation("SOD-04", "The preparer of a report of checks disbursed cannot receive it");
        }
        jdbc.sql("""
                UPDATE chk.disbursement_report SET status = :s, decided_by = :by, decided_at = :at, remarks = :r WHERE id = :id""")
                .param("s", receive ? "RECEIVED" : "RETURNED").param("by", currentUser.requireId()).param("at", utc(clock.now()))
                .param("r", text(blank(remarks) ? null : trim(remarks, 1000))).param("id", head[0]).update();
        if (!receive) {
            jdbc.sql("UPDATE chk.disbursement_report_check SET active = 0 WHERE report_id = :id").param("id", head[0]).update();
        }
        audit.record(AuditEntry.of(CheckService.MODULE, "checks", receive ? "DISBURSEMENT_REPORT_RECEIVED" : "DISBURSEMENT_REPORT_RETURNED")
                .object("DisbursementReport", head[3]).reason(remarks).build());
        return get(reportId);
    }

    @Transactional(readOnly = true)
    public List<DisbursementReport> reports(UUID bankAccountId, LocalDate from, LocalDate to) {
        var visible = access.requireAny(CheckService.READ);
        var inScope = CheckScope.filter(visible, "r.bank_account_id", "dr");
        Long bank = bankAccountId == null ? null : banks.find(bankAccountId).map(BankAccountDirectory.BankAccountRef::id).orElse(-1L);
        return jdbc.sql("""
                SELECT r.public_id FROM chk.disbursement_report r WHERE (:b IS NULL OR r.bank_account_id = :b) AND r.period_to >= :f AND r.period_from <= :t
                  AND\s""" + inScope.sql() + " ORDER BY r.prepared_at DESC").params(inScope.params()).param("b", new SqlParameterValue(Types.BIGINT, bank))
                .param("f", from == null ? LocalDate.of(2000, 1, 1) : from).param("t", to == null ? LocalDate.of(2200, 1, 1) : to)
                .query(UUID.class).list().stream().map(this::get).toList();
    }

    @Transactional(readOnly = true)
    public DisbursementReport report(UUID reportId) {
        access.requireAny(CheckService.READ);
        var bankId = jdbc.sql("SELECT bank_account_id FROM chk.disbursement_report WHERE public_id = :id").param("id", reportId).query(Long.class).optional()
                .orElseThrow(() -> new Errors.NotFound("Report of checks disbursed"));
        scope.requireRecord(CheckService.READ, bankId, "Report of checks disbursed");
        return get(reportId);
    }

    private DisbursementReport get(UUID id) {
        var me = RequestContext.current().actorUserId();
        return jdbc.sql("""
                SELECT r.id, r.public_id, r.report_no, r.bank_account_id, r.period_from, r.period_to, r.status, r.check_count, r.total, r.prepared_by,
                       r.prepared_at, r.decided_by, r.decided_at, r.remarks
                FROM chk.disbursement_report r WHERE r.public_id = :id""").param("id", id).query((rs, n) -> {
                    var bank = banks.findById(rs.getLong(4)).orElseThrow();
                    var rows = jdbc.sql("""
                            SELECT c.public_id, c.check_no, c.check_date, c.payee_name, c.amount, c.released_at, c.released_to, v.dv_no, c.status
                            FROM chk.disbursement_report_check x JOIN chk.[check] c ON c.id = x.check_id JOIN ap.disbursement_voucher v ON v.id = c.dv_id
                            WHERE x.report_id = :r ORDER BY c.check_no""").param("r", rs.getLong(1))
                            .query((r2, m) -> new ReportCheck(UUID.fromString(r2.getString(1)), r2.getString(2), r2.getObject(3, LocalDate.class), r2.getString(4),
                                    r2.getBigDecimal(5), instant(r2.getObject(6, LocalDateTime.class)), r2.getString(7), r2.getString(8), r2.getString(9))).list();
                    var decidedBy = rs.getObject(12, Long.class);
                    return new DisbursementReport(UUID.fromString(rs.getString(2)), rs.getString(3), bank.code(), bank.bankName(), rs.getObject(5, LocalDate.class),
                            rs.getObject(6, LocalDate.class), rs.getString(7), rs.getInt(8), rs.getBigDecimal(9), name(rs.getLong(10)),
                            instant(rs.getObject(11, LocalDateTime.class)), decidedBy == null ? null : name(decidedBy), instant(rs.getObject(13, LocalDateTime.class)),
                            rs.getString(14), me != null && me == rs.getLong(10), rows);
                }).optional().orElseThrow(() -> new Errors.NotFound("Report of checks disbursed"));
    }

    // --- spoiled blank forms ----------------------------------------------------------------------------------------

    record FormVoid(UUID id, String bankAccountCode, String checkNo, String reason, String status, String requestedBy, Instant requestedAt,
            String decidedBy, Instant decidedAt, String decisionReason) {
    }

    /**
     * Voids the next blank form of the bank account's booklet, spoiled before use (TOR 15.10): its number is taken and
     * never used, nothing is posted, and the treasurer approves the voiding (the spoiled form is surrendered).
     */
    @Transactional
    public FormVoid voidForm(UUID bankAccountId, String reason) {
        access.requireAny(CheckService.PREPARE);
        var why = required(reason, "The reason");
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        scope.requireFor(CheckService.PREPARE, bank);
        var active = booklets.lockActive(bank.id());
        if (active.isEmpty()) {
            throw new Errors.RuleViolation("NO_CHECK_BOOKLET", "Bank account " + bank.code() + " has no check booklet in use");
        }
        var booklet = active.get(0);
        var number = booklet.take();
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO chk.check_form_void (public_id, bank_account_id, booklet_id, check_no, reason, status, requested_by, requested_at)
                VALUES (:id, :b, :k, :no, :r, 'PENDING', :by, :at)""").param("id", id).param("b", bank.id()).param("k", booklet.getId())
                .param("no", number).param("r", trim(why, 1000)).param("by", currentUser.requireId()).param("at", utc(clock.now())).update();
        workflow.start(new WorkflowApi.StartRequest(FORM_VOID_WORKFLOW, id.toString(), "Spoiled check form " + number + " (" + bank.code() + ")", null, null,
                bank.fundCode(), bank.orgUnitId(), Set.of()));
        audit.record(AuditEntry.of(CheckService.MODULE, "checks", "CHECK_FORM_VOIDED").object("Check", bank.code() + ":" + number).reason(why).build());
        return formVoid(id);
    }

    @EventListener
    @Transactional
    void on(WorkflowEvents.InstanceCompleted e) {
        if (!FORM_VOID_WORKFLOW.equals(e.documentType())) {
            return;
        }
        var approved = e.outcome() == WorkflowEvents.Outcome.APPROVED;
        // a refused or withdrawn voiding leaves the number used: the form must still be accounted for (it is listed as not accepted)
        jdbc.sql("""
                UPDATE chk.check_form_void SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :r
                WHERE public_id = :id AND status = 'PENDING'""").param("s", approved ? "APPROVED" : "REJECTED")
                .param("by", new SqlParameterValue(Types.BIGINT, e.outcome() == WorkflowEvents.Outcome.CANCELLED ? null : e.actorUserId()))
                .param("at", utc(clock.now())).param("r", text(e.reason())).param("id", UUID.fromString(e.documentRef())).update();
    }

    @Transactional(readOnly = true)
    public List<FormVoid> formVoids(UUID bankAccountId) {
        var visible = access.requireAny(CheckService.READ);
        var inScope = CheckScope.filter(visible, "v.bank_account_id", "fv");
        Long bank = bankAccountId == null ? null : banks.find(bankAccountId).map(BankAccountDirectory.BankAccountRef::id).orElse(-1L);
        return jdbc.sql("SELECT v.public_id FROM chk.check_form_void v WHERE (:b IS NULL OR v.bank_account_id = :b) AND " + inScope.sql()
                + " ORDER BY v.requested_at DESC").params(inScope.params()).param("b", new SqlParameterValue(Types.BIGINT, bank)).query(UUID.class).list().stream().map(this::formVoid).toList();
    }

    private FormVoid formVoid(UUID id) {
        return jdbc.sql("""
                SELECT public_id, bank_account_id, check_no, reason, status, requested_by, requested_at, decided_by, decided_at, decision_reason
                FROM chk.check_form_void WHERE public_id = :id""").param("id", id).query((rs, n) -> {
                    var decided = rs.getObject(8, Long.class);
                    return new FormVoid(UUID.fromString(rs.getString(1)), banks.findById(rs.getLong(2)).map(BankAccountDirectory.BankAccountRef::code).orElse(null),
                            rs.getString(3), rs.getString(4), rs.getString(5), name(rs.getLong(6)), instant(rs.getObject(7, LocalDateTime.class)),
                            decided == null ? null : name(decided), instant(rs.getObject(9, LocalDateTime.class)), rs.getString(10));
                }).single();
    }

    // --- paid tags ---------------------------------------------------------------------------------------------------

    /**
     * Tags the voucher paid as it is paid (TOR 15.5): by whom, when, how and under which reference, with the check that
     * paid it. Each voucher is tagged on its own payment; nothing tags vouchers paid in bulk.
     */
    @EventListener
    void on(DisbursementApi.VoucherPaid e) {
        // read from the tables, not the voucher's payment columns: those may not be written yet in this transaction
        var dvId = jdbc.sql("SELECT id FROM ap.disbursement_voucher WHERE public_id = :id").param("id", e.dvId()).query(Long.class).single();
        var check = jdbc.sql("""
                SELECT TOP 1 c.id, b.code + ':' + c.check_no FROM chk.[check] c JOIN cash.bank_account b ON b.id = c.bank_account_id
                WHERE c.dv_id = :dv AND c.status <> 'CANCELLED' ORDER BY c.id DESC""").param("dv", dvId)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).optional().orElse(null);
        jdbc.sql("""
                INSERT INTO chk.paid_tag (dv_id, method, payment_ref, check_id, paid_on, tagged_by, tagged_at)
                SELECT :dv, :m, :ref, :c, :on, :by, :at WHERE NOT EXISTS (SELECT 1 FROM chk.paid_tag WHERE dv_id = :dv AND lifted_at IS NULL)""").param("dv", dvId)
                .param("m", check == null ? "CASH" : "CHECK").param("ref", check == null ? "CASH:" + e.dvNo() : (String) check[1])
                .param("c", new SqlParameterValue(Types.BIGINT, check == null ? null : (Long) check[0]))
                .param("on", clock.today()).param("by", new SqlParameterValue(Types.BIGINT, RequestContext.current().actorUserId()))
                .param("at", utc(clock.now())).update();
    }

    // --- helpers ---

    private String name(long userId) {
        return users.find(userId).map(UserDirectory.UserRef::displayName).orElse("User " + userId);
    }

    static String label(String code) {
        return code == null ? "" : code.toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String trim(String s, int max) {
        var t = s.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
