package ph.gov.pcso.fas.checkmanagement.internal;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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
 * Check printing (TOR 15.19). The print queue lists each bank account's checks not yet printed (manual checks are
 * written by hand and never printed). The preparer selects them (or all) and starts a print run: the checks print in
 * number order through PCSO's approved check template on the check stock of the account's bank interface profile, moved
 * by its print alignment; an alignment test prints a voided sample on the stock first, without using a check. After the
 * run the preparer confirms the forms came out right or names the spoiled ones, which are taken back as spoiled through
 * the treasurer's approval (their numbers are voided, never reused). Every copy is in the print log (document type
 * CHECK). A check already printed is printed again only once another person approves a reprint request
 * ({@value #WORKFLOW}) and then only once.
 */
@Service
class CheckPrinting {

    static final String WORKFLOW = "CHK_REPRINT";
    static final String ALIGNMENT = "ALIGNMENT:";

    private final JdbcClient jdbc;
    private final CheckService checks;
    private final BankInterfaces interfaces;
    private final BankAccountDirectory banks;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final CheckScope scope; // Inc 164

    CheckPrinting(JdbcClient jdbc, CheckService checks, BankInterfaces interfaces, BankAccountDirectory banks, WorkflowApi workflow, AccessGuard access,
            CurrentUser currentUser, UserDirectory users, BusinessClock clock, AuditTrail audit,
            ph.gov.pcso.fas.systemconfiguration.ConfigLookup config, com.fasterxml.jackson.databind.ObjectMapper json, CheckScope scope) {
        this.scope = scope;
        this.config = config;
        this.json = json;
        this.jdbc = jdbc;
        this.checks = checks;
        this.interfaces = interfaces;
        this.banks = banks;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    record QueueItem(UUID checkId, String checkNo, String bankAccount, String dvNo, String payee, BigDecimal amount, LocalDate checkDate, String status,
            String origin, String batchNo, String pendingRun) {
    }

    record Stock(String bankAccount, String profile, String checkStock, BigDecimal offsetTopMm, BigDecimal offsetLeftMm) {
    }

    record Queue(Stock stock, List<QueueItem> checks, int count, BigDecimal total) {
    }

    private static final String NOT_PRINTED = """
            NOT EXISTS (SELECT 1 FROM doc.print_log l WHERE l.document_type = 'CHECK' AND l.document_ref = CONVERT(NVARCHAR(36), c.public_id)
                        AND l.draft_copy = 0)""";

    @Transactional(readOnly = true)
    public Queue queue(UUID bankAccountId) {
        var bank = scope.bank(CheckService.PREPARE, bankAccountId);
        var list = jdbc.sql("""
                SELECT c.public_id, c.check_no, dv.dv_no, c.payee_name, c.amount, c.check_date, c.status, COALESCE(o.origin, 'SINGLE'), cb.batch_no,
                       (SELECT TOP 1 r.run_no FROM chk.print_run_item i JOIN chk.print_run r ON r.id = i.run_id WHERE i.check_id = c.id AND r.confirmed_at IS NULL)
                FROM chk.[check] c JOIN ap.disbursement_voucher dv ON dv.id = c.dv_id LEFT JOIN chk.check_origin o ON o.check_id = c.id
                LEFT JOIN chk.check_batch cb ON cb.id = o.batch_id
                WHERE c.bank_account_id = :b AND c.status IN ('PREPARED', 'PARTLY_SIGNED', 'AVAILABLE') AND COALESCE(o.origin, 'SINGLE') <> 'MANUAL'
                  AND\s""" + NOT_PRINTED + " ORDER BY c.check_no").param("b", bank.id())
                .query((rs, n) -> new QueueItem(rs.getObject(1, UUID.class), rs.getString(2), bank.code(), rs.getString(3), rs.getString(4),
                        CheckControls.two(rs.getBigDecimal(5)), rs.getObject(6, LocalDate.class), rs.getString(7), rs.getString(8), rs.getString(9),
                        rs.getString(10))).list();
        return new Queue(stock(bank), list, list.size(), CheckControls.two(list.stream().map(QueueItem::amount).reduce(BigDecimal.ZERO, BigDecimal::add)));
    }

    /** Increment 111 (TOR 15.19): the print alignment of the account's profile in force, {@code "<top>;<left>"} mm, for the CHECK document. */
    String printOffset(long bankAccountId) {
        var p = interfaces.inForce(bankAccountId, clock.today());
        return p.map(x -> mm(x.offsetTopMm()) + ";" + mm(x.offsetLeftMm())).orElse("0;0");
    }

    /** Increment 132 (TOR 15.19): the BRSTN of each bank account for the MICR line, an approved setting (JSON by account code). */
    static final String MICR_BRSTN_KEY = "checks.micr-brstn";
    /** Printed while the account's BRSTN is not set (labelled as a placeholder on the check). */
    static final String MICR_BRSTN_PLACEHOLDER = "000000000";

    // constructor-injected (Spring Modulith refuses field injection; ModularityTest, Increment 150)
    private final ph.gov.pcso.fas.systemconfiguration.ConfigLookup config;
    private final com.fasterxml.jackson.databind.ObjectMapper json;

    /**
     * The check's MICR line (E-13B symbols as Unicode: on-us ⑈, transit ⑆), in the order of the placeholder check stock
     * CS-BLK-01: check number, the bank's BRSTN, the account number. {@code micrPlaceholder} is true while the BRSTN is
     * not set in {@value #MICR_BRSTN_KEY}. Puts {@code micrLine}, {@code micrBrstn} and {@code micrPlaceholder}.
     */
    void putMicr(Map<String, Object> m, String checkNo, String bankCode, String accountNumber) {
        String brstn = null;
        try {
            var v = config.effective(MICR_BRSTN_KEY, clock.today());
            if (v.isPresent()) {
                var node = json.readTree(v.get().value()).path(bankCode);
                if (node.isTextual() && node.asText().trim().matches("\\d{9}")) {
                    brstn = node.asText().trim();
                }
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException | RuntimeException e) {
            brstn = null;
        }
        var b = brstn == null ? MICR_BRSTN_PLACEHOLDER : brstn;
        var account = accountNumber == null ? "" : accountNumber.replaceAll("[^0-9]", "");
        m.put("micrLine", "\u2448" + (checkNo == null ? "" : checkNo) + "\u2448 \u2446" + b + "\u2446 " + account + "\u2448");
        m.put("micrBrstn", b);
        m.put("micrPlaceholder", brstn == null);
    }

    private static String mm(BigDecimal v) {
        return v == null ? "0" : v.stripTrailingZeros().toPlainString();
    }

    private Stock stock(BankAccountDirectory.BankAccountRef bank) {
        var p = interfaces.inForce(bank.id(), clock.today());
        return new Stock(bank.code(), p.map(x -> x.name()).orElse(null), p.map(BankInterfaces.Profile::checkStock).orElse(null),
                p.map(BankInterfaces.Profile::offsetTopMm).orElse(BigDecimal.ZERO), p.map(BankInterfaces.Profile::offsetLeftMm).orElse(BigDecimal.ZERO));
    }

    record RunItem(UUID checkId, String checkNo, String payee, BigDecimal amount, int seq, String outcome) {
    }

    /** {@code printRef}: what to print through the CHECK template for each item (the check's ID, or the alignment sample). */
    record RunView(UUID id, String runNo, String kind, String bankAccount, String checkStock, BigDecimal offsetTopMm, BigDecimal offsetLeftMm,
            int checkCount, BigDecimal totalAmount, String printedBy, Instant printedAt, String confirmedBy, Instant confirmedAt, int spoiledCount,
            String printRef, List<RunItem> items) {
    }

    /** Starts a print run of the chosen checks (in number order); they are then printed through the CHECK template. */
    @Transactional
    public RunView run(UUID bankAccountId, List<UUID> checkIds) {
        access.requireAny(CheckService.PREPARE);
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        scope.requireFor(CheckService.PREPARE, bank);
        if (checkIds == null || checkIds.isEmpty()) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the checks to print");
        }
        var queue = queue(bankAccountId).checks();
        var allowed = new HashMap<UUID, QueueItem>();
        queue.forEach(q -> allowed.put(q.checkId(), q));
        var chosen = new ArrayList<QueueItem>();
        for (var id : new HashSet<>(checkIds)) {
            var q = allowed.get(id);
            if (q == null) {
                var no = jdbc.sql("SELECT check_no FROM chk.[check] WHERE public_id = :id").param("id", id).query(String.class).optional().orElse("?");
                throw new Errors.Conflict("NOT_IN_QUEUE", "Check " + no + " is not waiting to be printed on " + bank.code()
                        + " (already printed, written by hand, cancelled or released): a check printed before needs an approved reprint");
            }
            if (q.pendingRun() != null) {
                throw new Errors.Conflict("IN_ANOTHER_RUN", "Check " + q.checkNo() + " is in print run " + q.pendingRun() + ", not yet confirmed");
            }
            chosen.add(q);
        }
        chosen.sort((a, b) -> a.checkNo().compareTo(b.checkNo()));
        var stock = stock(bank);
        var id = insertRun(bank, "CHECKS", stock, chosen.size(), chosen.stream().map(QueueItem::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
        var internal = jdbc.sql("SELECT id FROM chk.print_run WHERE public_id = :id").param("id", id).query(Long.class).single();
        var seq = 0;
        for (var q : chosen) {
            jdbc.sql("""
                    INSERT INTO chk.print_run_item (run_id, check_id, seq) SELECT :r, c.id, :s FROM chk.[check] c WHERE c.public_id = :c""")
                    .param("r", internal).param("s", ++seq).param("c", q.checkId()).update();
        }
        return view(id);
    }

    /** An alignment test on the account's check stock: a voided sample, no check number used. */
    @Transactional
    public RunView alignment(UUID bankAccountId) {
        access.requireAny(CheckService.PREPARE);
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        scope.requireFor(CheckService.PREPARE, bank);
        return view(insertRun(bank, "ALIGNMENT", stock(bank), 0, BigDecimal.ZERO));
    }

    private UUID insertRun(BankAccountDirectory.BankAccountRef bank, String kind, Stock stock, int count, BigDecimal total) {
        var id = UUID.randomUUID();
        var no = String.format("PR-%d-%05d", clock.today().getYear(), jdbc.sql("SELECT NEXT VALUE FOR chk.print_run_seq").query(Long.class).single());
        jdbc.sql("""
                INSERT INTO chk.print_run (public_id, run_no, bank_account_id, kind, check_stock, offset_top_mm, offset_left_mm, check_count, total_amount,
                    printed_by, printed_at)
                VALUES (:id, :no, :b, :k, :stock, :top, :left, :n, :t, :by, :at)""").param("id", id).param("no", no).param("b", bank.id()).param("k", kind)
                .param("stock", stock.checkStock(), Types.NVARCHAR).param("top", stock.offsetTopMm()).param("left", stock.offsetLeftMm()).param("n", count)
                .param("t", total).param("by", currentUser.requireId()).param("at", CheckControls.utc(clock.now())).update();
        audit.record(AuditEntry.of(CheckService.MODULE, "printing", "ALIGNMENT".equals(kind) ? "CHECK_ALIGNMENT_TEST" : "CHECK_PRINT_RUN").object("PrintRun", no)
                .after(Map.of("bankAccount", bank.code(), "checks", count)).build());
        return id;
    }

    /** The forms came out: confirmed, with the spoiled ones taken back as spoiled (the treasurer approves; numbers voided). */
    @Transactional
    public RunView confirm(UUID runId, List<UUID> spoiled, String reason) {
        access.requireAny(CheckService.PREPARE);
        var r = jdbc.sql("SELECT id, run_no, confirmed_at, kind, bank_account_id FROM chk.print_run WITH (UPDLOCK) WHERE public_id = :id").param("id", runId)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getObject(3, LocalDateTime.class), rs.getString(4), rs.getLong(5)})
                .optional().orElseThrow(() -> new Errors.NotFound("Print run"));
        scope.requireRecord(CheckService.PREPARE, (long) r[4], "Print run");
        if (r[2] != null) {
            throw new Errors.Conflict("ALREADY_CONFIRMED", "Print run " + r[1] + " was already confirmed");
        }
        var bad = spoiled == null ? Set.<UUID>of() : new HashSet<>(spoiled);
        if (!bad.isEmpty() && CheckAssignmentRules.trim(reason) == null) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say what happened to the spoiled forms");
        }
        var items = view(runId).items();
        for (var id : bad) {
            if (items.stream().noneMatch(i -> i.checkId().equals(id))) {
                throw new Errors.RuleViolation("NOT_IN_RUN", "A spoiled check must be one of the run's checks");
            }
        }
        for (var i : items) {
            var out = bad.contains(i.checkId()) ? "SPOILED" : "PRINTED";
            jdbc.sql("UPDATE chk.print_run_item SET outcome = :o WHERE run_id = :r AND seq = :s").param("o", out).param("r", r[0]).param("s", i.seq()).update();
            if ("SPOILED".equals(out)) {
                checks.requestCancel(i.checkId(), "Spoiled in print run " + r[1] + ": " + reason.trim(), "SPOILED");
            }
        }
        jdbc.sql("UPDATE chk.print_run SET confirmed_by = :by, confirmed_at = :at, spoiled_count = :n WHERE id = :id").param("by", currentUser.requireId())
                .param("at", CheckControls.utc(clock.now())).param("n", bad.size()).param("id", r[0]).update();
        audit.record(AuditEntry.of(CheckService.MODULE, "printing", "CHECK_PRINT_RUN_CONFIRMED").object("PrintRun", r[1])
                .after(Map.of("spoiled", bad.size())).build());
        return view(runId);
    }

    @Transactional(readOnly = true)
    public List<RunView> runs(LocalDate from, LocalDate to, UUID bankAccountId) {
        var visible = access.requireAny(CheckService.READ);
        var inScope = CheckScope.filter(visible, "p.bank_account_id", "pr");
        var f = from == null ? clock.today().minusDays(30) : from;
        var t = to == null ? clock.today() : to;
        Long bank = bankAccountId == null ? null : banks.find(bankAccountId).map(BankAccountDirectory.BankAccountRef::id).orElse(-1L);
        return jdbc.sql("""
                SELECT p.public_id FROM chk.print_run p WHERE p.printed_at >= :f AND p.printed_at < :t AND (:b IS NULL OR p.bank_account_id = :b)
                  AND\s""" + inScope.sql() + " ORDER BY p.printed_at DESC, p.id DESC").params(inScope.params()).param("f", f.atStartOfDay()).param("t", t.plusDays(1).atStartOfDay()).param("b", bank, Types.BIGINT)
                .query(UUID.class).list().stream().map(this::view).toList();
    }

    RunView view(UUID id) {
        var r = jdbc.sql("""
                SELECT p.id, p.run_no, p.kind, b.code, p.check_stock, p.offset_top_mm, p.offset_left_mm, p.check_count, p.total_amount, p.printed_by,
                       p.printed_at, p.confirmed_by, p.confirmed_at, p.spoiled_count
                FROM chk.print_run p JOIN cash.bank_account b ON b.id = p.bank_account_id WHERE p.public_id = :id""").param("id", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getBigDecimal(6),
                        rs.getBigDecimal(7), rs.getInt(8), rs.getBigDecimal(9), rs.getLong(10), rs.getObject(11, LocalDateTime.class),
                        rs.getObject(12, Long.class), rs.getObject(13, LocalDateTime.class), rs.getInt(14)}).single();
        var items = jdbc.sql("""
                SELECT c.public_id, c.check_no, c.payee_name, c.amount, i.seq, i.outcome FROM chk.print_run_item i JOIN chk.[check] c ON c.id = i.check_id
                WHERE i.run_id = :r ORDER BY i.seq""").param("r", r[0]).query((rs, n) -> new RunItem(rs.getObject(1, UUID.class), rs.getString(2),
                        rs.getString(3), CheckControls.two(rs.getBigDecimal(4)), rs.getInt(5), rs.getString(6))).list();
        return new RunView(id, (String) r[1], (String) r[2], (String) r[3], (String) r[4], (BigDecimal) r[5], (BigDecimal) r[6], (int) r[7],
                CheckControls.two((BigDecimal) r[8]), name((Long) r[9]), instant((LocalDateTime) r[10]), name((Long) r[11]), instant((LocalDateTime) r[12]),
                (int) r[13], "ALIGNMENT".equals(r[2]) ? ALIGNMENT + id : null, items);
    }

    // --- the print guard (called by the CHECK document) ---

    /**
     * Before the CHECK document is filled for printing: a manual check is never printed, and a check already printed is
     * printed again only with an approved reprint request, used up by this print.
     */
    void beforePrint(Check c) {
        var origin = jdbc.sql("SELECT origin FROM chk.check_origin WHERE check_id = :id").param("id", c.getId()).query(String.class).optional();
        if (origin.filter("MANUAL"::equals).isPresent()) {
            throw new Errors.Conflict("MANUAL_CHECK_NOT_PRINTED", "Check " + c.getCheckNo() + " is a manual check, written by hand; it is not printed");
        }
        var printed = jdbc.sql("""
                SELECT COUNT(*) FROM doc.print_log WHERE document_type = 'CHECK' AND document_ref = :r AND draft_copy = 0""")
                .param("r", c.getPublicId().toString()).query(Long.class).single() > 0;
        if (!printed) {
            return;
        }
        var approved = jdbc.sql("SELECT id FROM chk.reprint_request WITH (UPDLOCK) WHERE check_id = :c AND status = 'APPROVED'").param("c", c.getId())
                .query(Long.class).optional();
        if (approved.isEmpty()) {
            throw new Errors.Conflict("REPRINT_NEEDS_APPROVAL", "Check " + c.getCheckNo() + " was already printed: ask for a reprint and have it approved first");
        }
        var by = ph.gov.pcso.fas.shared.context.RequestContext.current().actorUserId();
        jdbc.sql("UPDATE chk.reprint_request SET status = 'USED', used_by = :by, used_at = :at, row_version = row_version + 1 WHERE id = :id")
                .param("by", by, Types.BIGINT).param("at", CheckControls.utc(clock.now())).param("id", approved.get()).update();
    }

    /** The voided sample printed by an alignment test, in the check's fields. */
    Map<String, Object> alignmentSample(String ref) {
        access.requireAny(CheckService.PREPARE);
        var runId = UUID.fromString(ref.substring(ALIGNMENT.length()));
        var run = jdbc.sql("""
                SELECT b.code, b.bank_name, b.fund_code, p.kind, CONCAT(CONVERT(NVARCHAR(10), p.offset_top_mm), ';', CONVERT(NVARCHAR(10), p.offset_left_mm)),
                       CONVERT(NVARCHAR(20), b.id)
                FROM chk.print_run p JOIN cash.bank_account b ON b.id = p.bank_account_id WHERE p.public_id = :id""")
                .param("id", runId).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6)})
                .optional()
                .filter(x -> "ALIGNMENT".equals(x[3])).orElseThrow(() -> new Errors.NotFound("Alignment test"));
        scope.requireRecord(CheckService.PREPARE, Long.parseLong(run[5]), "Alignment test");
        var m = new HashMap<String, Object>();
        m.put("checkNo", "0000000");
        m.put("checkDate", ph.gov.pcso.fas.documents.DocumentFormat.date(clock.today()));
        m.put("payee", "*** ALIGNMENT TEST — VOID ***");
        m.put("amount", "0.00");
        m.put("amountInWords", "VOID — ALIGNMENT TEST ONLY");
        m.put("bankName", run[1]);
        m.put("bankAccount", run[0]);
        m.put("fundCluster", run[2]);
        m.put("dvNo", "");
        m.put("particulars", "Alignment test on the check stock; not a check");
        m.put("status", "Void");
        m.put("isVoid", true);
        for (var k : List.of("countersignedBy", "countersignedOn", "signedBy", "signedOn", "thirdSignedBy", "thirdSignedOn", "preparedBy", "preparedOn")) {
            m.put(k, "");
        }
        m.put("hasThird", false);
        putMicr(m, "0000000", run[0], "000000000000"); // increment 132: where the MICR line falls, with no real account number
        m.put(ph.gov.pcso.fas.documents.DocumentDataSource.NOT_FINAL, "ALIGNMENT TEST — VOID");
        m.put(ph.gov.pcso.fas.documents.DocumentDataSource.PRINT_OFFSET, run[4]); // increment 111: the run's alignment, as the checks print
        return m;
    }

    // --- reprints ---

    record ReprintView(UUID id, UUID checkId, String checkNo, String bankAccount, String payee, BigDecimal amount, String reason, String status,
            String requestedBy, Instant requestedAt, String decidedBy, Instant decidedAt, String decisionReason, String usedBy, Instant usedAt) {
    }

    @Transactional
    public ReprintView requestReprint(UUID checkId, String reason) {
        access.requireAny(CheckService.PREPARE);
        var why = CheckAssignmentRules.required(reason, "Say why the check must be printed again", 1000);
        var c = jdbc.sql("SELECT id, check_no, status, amount, payee_name, bank_account_id FROM chk.[check] WHERE public_id = :id").param("id", checkId)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getString(5), rs.getLong(6)})
                .optional().orElseThrow(() -> new Errors.NotFound("Check"));
        scope.requireRecord(CheckService.PREPARE, (long) c[5], "Check");
        if (!List.of("PREPARED", "PARTLY_SIGNED", "AVAILABLE").contains((String) c[2])) {
            throw new Errors.Conflict("CHECK_STATUS", "Check " + c[1] + " is " + CheckAssignmentRules.words((String) c[2]).toLowerCase()
                    + "; only an unreleased check is reprinted");
        }
        var printed = jdbc.sql("SELECT COUNT(*) FROM doc.print_log WHERE document_type = 'CHECK' AND document_ref = :r AND draft_copy = 0")
                .param("r", checkId.toString()).query(Long.class).single() > 0;
        if (!printed) {
            throw new Errors.Conflict("NOT_PRINTED", "Check " + c[1] + " has not been printed yet: print it from the print queue");
        }
        var id = UUID.randomUUID();
        try {
            jdbc.sql("""
                    INSERT INTO chk.reprint_request (public_id, check_id, reason, status, requested_by, requested_at, row_version)
                    VALUES (:id, :c, :r, 'PENDING', :by, :at, 0)""").param("id", id).param("c", c[0]).param("r", why).param("by", currentUser.requireId())
                    .param("at", CheckControls.utc(clock.now())).update();
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new Errors.Conflict("REPRINT_OPEN", "Check " + c[1] + " already has a reprint request open");
        }
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Reprint check " + c[1] + " · " + c[4], (BigDecimal) c[3], "PHP", null, null,
                Set.of()));
        audit.record(AuditEntry.of(CheckService.MODULE, "printing", "CHECK_REPRINT_REQUESTED").object("Check", c[1]).reason(why).build());
        return reprint(id);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var status = e.outcome() == WorkflowEvents.Outcome.APPROVED ? "APPROVED" : "REJECTED";
        var n = jdbc.sql("""
                UPDATE chk.reprint_request SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :r, row_version = row_version + 1
                WHERE public_id = :id AND status = 'PENDING'""").param("s", status)
                .param("by", e.outcome() == WorkflowEvents.Outcome.CANCELLED ? null : e.actorUserId(), Types.BIGINT)
                .param("at", CheckControls.utc(clock.now())).param("r", e.reason(), Types.NVARCHAR).param("id", UUID.fromString(e.documentRef())).update();
        if (n > 0) {
            audit.record(AuditEntry.of(CheckService.MODULE, "printing", "CHECK_REPRINT_" + status).object("ReprintRequest", e.documentRef())
                    .severity(AuditEntry.Severity.MEDIUM).reason(e.reason()).build());
        }
    }

    @Transactional(readOnly = true)
    public List<ReprintView> reprints(String status) {
        var visible = access.requireAny(CheckService.READ);
        var inScope = CheckScope.filter(visible, "c.bank_account_id", "rp");
        return jdbc.sql("SELECT r.public_id FROM chk.reprint_request r JOIN chk.[check] c ON c.id = r.check_id WHERE (:s IS NULL OR r.status = :s) AND "
                + inScope.sql() + " ORDER BY r.requested_at DESC, r.id DESC").params(inScope.params())
                .param("s", CheckAssignmentRules.trim(status), Types.NVARCHAR).query(UUID.class).list().stream().map(this::reprint).toList();
    }

    ReprintView reprint(UUID id) {
        var r = jdbc.sql("""
                SELECT c.public_id, c.check_no, b.code, c.payee_name, c.amount, r.reason, r.status, r.requested_by, r.requested_at, r.decided_by, r.decided_at,
                       r.decision_reason, r.used_by, r.used_at
                FROM chk.reprint_request r JOIN chk.[check] c ON c.id = r.check_id JOIN cash.bank_account b ON b.id = c.bank_account_id
                WHERE r.public_id = :id""").param("id", id).query((rs, n) -> new Object[] {rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getBigDecimal(5), rs.getString(6), rs.getString(7), rs.getLong(8), rs.getObject(9, LocalDateTime.class),
                        rs.getObject(10, Long.class), rs.getObject(11, LocalDateTime.class), rs.getString(12), rs.getObject(13, Long.class),
                        rs.getObject(14, LocalDateTime.class)}).single();
        return new ReprintView(id, (UUID) r[0], (String) r[1], (String) r[2], (String) r[3], CheckControls.two((BigDecimal) r[4]), (String) r[5],
                (String) r[6], name((Long) r[7]), instant((LocalDateTime) r[8]), name((Long) r[9]), instant((LocalDateTime) r[10]), (String) r[11],
                name((Long) r[12]), instant((LocalDateTime) r[13]));
    }

    // --- print log ---

    record LogEntry(String documentRef, String checkNo, String bankAccount, String payee, String copy, int copyNo, String printedBy, Instant printedAt,
            String reprintReason, String reprintApprovedBy, String printRun) {
    }

    /** Every copy of a check printed in the period (originals, reprints and alignment tests), with the reprint's approval. */
    @Transactional(readOnly = true)
    public List<LogEntry> printLog(LocalDate from, LocalDate to) {
        var visible = access.requireAny(CheckService.READ);
        // a copy's bank account: its check's, or for an alignment test its print run's (Inc 164)
        var inScope = CheckScope.filter(visible, "COALESCE(c.bank_account_id, (SELECT pr.bank_account_id FROM chk.print_run pr"
                + " WHERE CONCAT(N'" + ALIGNMENT + "', CONVERT(NVARCHAR(36), pr.public_id)) = l.document_ref))", "pl");
        var f = from == null ? clock.today().minusDays(30) : from;
        var t = to == null ? clock.today() : to;
        var rows = jdbc.sql("""
                SELECT l.document_ref, c.check_no, b.code, c.payee_name, l.copy_no, l.draft_copy, l.printed_by, l.printed_at, c.id
                FROM doc.print_log l LEFT JOIN chk.[check] c ON CONVERT(NVARCHAR(36), c.public_id) = l.document_ref
                LEFT JOIN cash.bank_account b ON b.id = c.bank_account_id
                WHERE l.document_type = 'CHECK' AND l.printed_at >= :f AND l.printed_at < :t AND\s""" + inScope.sql()
                + " ORDER BY l.printed_at DESC, l.id DESC").params(inScope.params())
                .param("f", f.atStartOfDay()).param("t", t.plusDays(1).atStartOfDay())
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5), rs.getBoolean(6),
                        rs.getLong(7), rs.getObject(8, LocalDateTime.class), rs.getObject(9, Long.class)}).list();
        var out = new ArrayList<LogEntry>();
        for (var r : rows) {
            var ref = (String) r[0];
            var alignment = ref.startsWith(ALIGNMENT);
            var checkId = (Long) r[8];
            var printedAt = (LocalDateTime) r[7];
            String reason = null;
            String approver = null;
            if (checkId != null && (int) r[4] > 1) {
                var rr = jdbc.sql("""
                        SELECT TOP 1 reason, decided_by FROM chk.reprint_request WHERE check_id = :c AND status = 'USED' AND used_at <= :at
                        ORDER BY ABS(DATEDIFF(SECOND, used_at, :at))""").param("c", checkId).param("at", printedAt)
                        .query((rs, n) -> new Object[] {rs.getString(1), rs.getObject(2, Long.class)}).optional();
                reason = rr.map(x -> (String) x[0]).orElse(null);
                approver = rr.map(x -> name((Long) x[1])).orElse(null);
            }
            var run = checkId == null ? (alignment ? jdbc.sql("SELECT run_no FROM chk.print_run WHERE public_id = :id")
                    .param("id", UUID.fromString(ref.substring(ALIGNMENT.length()))).query(String.class).optional().orElse(null) : null)
                    : jdbc.sql("""
                            SELECT TOP 1 r.run_no FROM chk.print_run_item i JOIN chk.print_run r ON r.id = i.run_id WHERE i.check_id = :c
                            ORDER BY r.printed_at DESC""").param("c", checkId).query(String.class).optional().orElse(null);
            out.add(new LogEntry(ref, alignment ? "Alignment test" : (String) r[1], (String) r[2], (String) r[3], alignment ? "Alignment test (void)"
                    : (boolean) r[5] ? "Draft copy" : (int) r[4] > 1 ? "Reprint" : "Original", (int) r[4], name((Long) r[6]),
                    printedAt.toInstant(ZoneOffset.UTC), reason, approver, run));
        }
        return out;
    }

    private String name(Long id) {
        return id == null ? null : users.find(id).map(UserDirectory.UserRef::displayName).orElse(null);
    }

    private static Instant instant(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }
}
