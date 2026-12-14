package ph.gov.pcso.fas.checkmanagement.internal;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.integration.OutboxApi;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Positive pay with every bank account (TOR 15.14). For each account its approved bank interface profile covers with
 * positive pay on, a file lists the checks drawn since the last file (ISSUE) and the checks cancelled, spoiled,
 * returned, stale or lost after being reported (VOID), in that bank's layout. Files are made by the nightly job (and on
 * demand), then downloaded for the bank's portal or sent through the outbox to the bank's API or SFTP channel, as the
 * profile says. The bank's acknowledgement is recorded; a rejected file's checks are reported again in the next file.
 * Checks the bank reports as exceptions (presented but not matching) are matched against what PCSO issued, with a
 * suggestion, and the treasurer decides to pay or return each, never the person who recorded it.
 */
@Service
class PositivePay {

    static final String MANAGE = "chk:positive-pay:manage";
    static final String DECIDE = "chk:positive-pay:decide";
    private static final Logger LOG = LoggerFactory.getLogger(PositivePay.class);

    private final JdbcClient jdbc;
    private final BankInterfaces interfaces;
    private final BankAccountDirectory banks;
    private final OutboxApi outbox;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final TransactionTemplate tx;
    private final boolean scheduling;

    PositivePay(JdbcClient jdbc, BankInterfaces interfaces, BankAccountDirectory banks, OutboxApi outbox, AccessGuard access, CurrentUser currentUser,
            UserDirectory users, BusinessClock clock, AuditTrail audit, PlatformTransactionManager txm,
            @Value("${fas.scheduling.enabled:true}") boolean scheduling) {
        this.jdbc = jdbc;
        this.interfaces = interfaces;
        this.banks = banks;
        this.outbox = outbox;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
        this.tx = new TransactionTemplate(txm);
        this.scheduling = scheduling;
    }

    record FileView(UUID id, String fileNo, String bankAccount, String bankAccountName, String profile, boolean demoLayout, String fileName,
            String delivery, int issueCount, int voidCount, BigDecimal totalAmount, String sha256, String generatedBy, Instant generatedAt, String status,
            String sentBy, Instant sentAt, String ackBy, Instant ackAt, String ackReference, String ackNote, List<FileItem> items) {
    }

    record FileItem(String action, String checkNo, LocalDate checkDate, BigDecimal amount, String payee, boolean superseded) {
    }

    // --- generation ---

    /** Makes the file of one bank account now; empty when there is nothing new to report. */
    @Transactional
    public java.util.Optional<FileView> generate(UUID bankAccountId) {
        access.require(MANAGE);
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        var p = interfaces.inForce(bank.id(), clock.today()).filter(BankInterfaces.Profile::positivePay)
                .orElseThrow(() -> new Errors.RuleViolation("NO_POSITIVE_PAY", "No approved bank interface profile with positive pay covers bank account "
                        + bank.code()));
        return generate(bank, p, currentUser.requireId()).map(this::view);
    }

    /** The nightly run: a file for every account with positive pay and something to report. */
    @Scheduled(cron = "${fas.checks.positive-pay-cron:0 30 18 * * *}", zone = "Asia/Manila")
    void nightly() {
        if (scheduling) {
            generateAll();
        }
    }

    int generateAll() {
        var made = 0;
        for (var bank : banks.all()) {
            if (!bank.active()) {
                continue;
            }
            try {
                var id = tx.execute(s -> interfaces.inForce(bank.id(), clock.today()).filter(BankInterfaces.Profile::positivePay)
                        .flatMap(p -> generate(bank, p, null)).orElse(null));
                if (id != null) {
                    made++;
                }
            } catch (RuntimeException e) {
                LOG.error("Positive pay file for {} could not be made", bank.code(), e);
            }
        }
        return made;
    }

    private java.util.Optional<UUID> generate(BankAccountDirectory.BankAccountRef bank, BankInterfaces.Profile p, Long by) {
        // serializes the files of one account
        jdbc.sql("SELECT id FROM cash.bank_account WITH (UPDLOCK) WHERE id = :id").param("id", bank.id()).query(Long.class).single();
        var foreign = bank.foreign() ? 1 : 0;
        var issues = jdbc.sql("""
                SELECT c.id, c.check_no, c.check_date, CASE WHEN :f = 1 AND c.fc_amount IS NOT NULL THEN c.fc_amount ELSE c.amount END, c.payee_name
                FROM chk.[check] c WHERE c.bank_account_id = :b AND c.status NOT IN ('CANCELLED', 'STALE')
                  AND NOT EXISTS (SELECT 1 FROM chk.positive_pay_item i WHERE i.check_id = c.id AND i.action = 'ISSUE' AND i.superseded = 0)
                ORDER BY c.check_no""").param("b", bank.id()).param("f", foreign)
                .query((rs, n) -> new Object[] {rs.getLong(1), new BankFileLayouts.Item("ISSUE", rs.getString(2), rs.getObject(3, LocalDate.class),
                        rs.getBigDecimal(4), rs.getString(5))}).list();
        var voids = jdbc.sql("""
                SELECT c.id, c.check_no, c.check_date, CASE WHEN :f = 1 AND c.fc_amount IS NOT NULL THEN c.fc_amount ELSE c.amount END, c.payee_name
                FROM chk.[check] c WHERE c.bank_account_id = :b AND c.status IN ('CANCELLED', 'STALE')
                  AND EXISTS (SELECT 1 FROM chk.positive_pay_item i WHERE i.check_id = c.id AND i.action = 'ISSUE' AND i.superseded = 0)
                  AND NOT EXISTS (SELECT 1 FROM chk.positive_pay_item i WHERE i.check_id = c.id AND i.action = 'VOID' AND i.superseded = 0)
                ORDER BY c.check_no""").param("b", bank.id()).param("f", foreign)
                .query((rs, n) -> new Object[] {rs.getLong(1), new BankFileLayouts.Item("VOID", rs.getString(2), rs.getObject(3, LocalDate.class),
                        rs.getBigDecimal(4), rs.getString(5))}).list();
        // a check drawn and cancelled before it was ever reported is not sent at all
        var all = new ArrayList<Object[]>();
        all.addAll(issues);
        all.addAll(voids);
        if (all.isEmpty()) {
            return java.util.Optional.empty();
        }
        var layout = interfaces.layout(p.positivePayLayout());
        var items = all.stream().map(r -> (BankFileLayouts.Item) r[1]).toList();
        var content = BankFileLayouts.render(layout, bank.accountNumber(), items);
        var today = clock.today();
        var seq = jdbc.sql("SELECT COUNT(*) FROM chk.positive_pay_file WHERE bank_account_id = :b AND CAST(generated_at AS DATE) >= :d")
                .param("b", bank.id()).param("d", today.minusDays(1)).query(Long.class).single() + 1;
        var ymd = today.format(DateTimeFormatter.BASIC_ISO_DATE);
        var fileNo = String.format("PP-%s-%s-%02d", bank.code(), ymd, seq);
        while (jdbc.sql("SELECT COUNT(*) FROM chk.positive_pay_file WHERE file_no = :n").param("n", fileNo).query(Long.class).single() > 0) {
            fileNo = String.format("PP-%s-%s-%02d", bank.code(), ymd, ++seq);
        }
        var pattern = p.fileNamePattern() == null ? "PP_{ACCOUNT}_{DATE}_{SEQ}." + (layout.fixed() ? "txt" : "csv") : p.fileNamePattern();
        var fileName = pattern.replace("{ACCOUNT}", bank.code()).replace("{DATE}", ymd).replace("{SEQ}", String.format("%02d", seq));
        var issueTotal = items.stream().filter(i -> "ISSUE".equals(i.action())).map(BankFileLayouts.Item::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO chk.positive_pay_file (public_id, file_no, bank_account_id, interface_id, file_name, content, sha256, issue_count, void_count,
                    total_amount, generated_by, generated_at, status, row_version)
                VALUES (:id, :no, :b, :i, :name, :content, :sha, :ic, :vc, :total, :by, :at, 'GENERATED', 0)""").param("id", id).param("no", fileNo)
                .param("b", bank.id()).param("i", p.id()).param("name", CheckControls.cut(fileName, 200)).param("content", content)
                .param("sha", sha256(content)).param("ic", (int) items.stream().filter(i -> "ISSUE".equals(i.action())).count())
                .param("vc", (int) items.stream().filter(i -> "VOID".equals(i.action())).count()).param("total", issueTotal).param("by", by, Types.BIGINT)
                .param("at", CheckControls.utc(clock.now())).update();
        var fileId = jdbc.sql("SELECT id FROM chk.positive_pay_file WHERE public_id = :id").param("id", id).query(Long.class).single();
        for (var r : all) {
            var it = (BankFileLayouts.Item) r[1];
            jdbc.sql("""
                    INSERT INTO chk.positive_pay_item (file_id, check_id, action, check_no, check_date, amount, payee_name)
                    VALUES (:f, :c, :a, :no, :d, :amt, :p)""").param("f", fileId).param("c", r[0]).param("a", it.action()).param("no", it.checkNo())
                    .param("d", it.checkDate()).param("amt", it.amount()).param("p", it.payee()).update();
        }
        audit.record(AuditEntry.of(CheckService.MODULE, "positive-pay", "POSITIVE_PAY_GENERATED").object("PositivePayFile", fileNo)
                .after(Map.of("bankAccount", bank.code(), "issued", items.size() - voids.size(), "voided", voids.size(), "profile", p.code() + " v" + p.version()))
                .build());
        return java.util.Optional.of(id);
    }

    // --- delivery and acknowledgement ---

    /** The file's content to upload to the bank's portal (it carries full account numbers); marks a download-delivery file downloaded. */
    @Transactional
    public FileView download(UUID fileId) {
        access.require(MANAGE);
        var f = row(fileId);
        var p = interfaces.byId(f.interfaceId()).orElseThrow();
        if ("GENERATED".equals(f.status()) && "DOWNLOAD".equals(p.delivery())) {
            jdbc.sql("UPDATE chk.positive_pay_file SET status = 'DOWNLOADED', sent_by = :by, sent_at = :at, row_version = row_version + 1 WHERE id = :id")
                    .param("by", currentUser.requireId()).param("at", CheckControls.utc(clock.now())).param("id", f.id()).update();
        }
        audit.record(AuditEntry.of(CheckService.MODULE, "positive-pay", "POSITIVE_PAY_DOWNLOADED").object("PositivePayFile", f.fileNo()).build());
        return view(fileId);
    }

    String content(UUID fileId) {
        return jdbc.sql("SELECT content FROM chk.positive_pay_file WHERE public_id = :id").param("id", fileId).query(String.class).single();
    }

    /** Sends the file through the outbox to the bank's API or SFTP channel (delivered with retries; held until the channel is set up). */
    @Transactional
    public FileView send(UUID fileId) {
        access.require(MANAGE);
        var f = row(fileId);
        var p = interfaces.byId(f.interfaceId()).orElseThrow();
        if (!"GENERATED".equals(f.status())) {
            throw new Errors.Conflict("ALREADY_SENT", "File " + f.fileNo() + " is " + f.status().toLowerCase(Locale.ROOT));
        }
        if ("DOWNLOAD".equals(p.delivery())) {
            throw new Errors.RuleViolation("DOWNLOAD_DELIVERY", "Profile " + p.code() + " delivers files by download: download it and upload it to the bank's portal");
        }
        var channel = "API".equals(p.delivery()) ? p.apiChannel() : "sftp:" + p.sftpHost() + (p.sftpPath() == null ? "" : p.sftpPath());
        var data = new LinkedHashMap<String, Object>();
        data.put("fileNo", f.fileNo());
        data.put("fileName", f.fileName());
        data.put("bankAccount", f.bankCode());
        data.put("sha256", f.sha256());
        data.put("content", content(fileId));
        var msg = outbox.enqueue(new OutboxApi.Message(channel, "POSITIVE_PAY_FILE", CheckService.MODULE, f.fileNo(), "positive-pay:" + f.fileNo(), data));
        jdbc.sql("""
                UPDATE chk.positive_pay_file SET status = 'SENT', sent_by = :by, sent_at = :at, outbox_message_id = :m, row_version = row_version + 1
                WHERE id = :id""").param("by", currentUser.requireId()).param("at", CheckControls.utc(clock.now())).param("m", msg).param("id", f.id()).update();
        audit.record(AuditEntry.of(CheckService.MODULE, "positive-pay", "POSITIVE_PAY_SENT").object("PositivePayFile", f.fileNo())
                .after(Map.of("channel", channel)).build());
        return view(fileId);
    }

    /** The bank's answer: accepted (with its reference), or rejected with the reason, whose checks go in the next file. */
    @Transactional
    public FileView acknowledge(UUID fileId, boolean accepted, String reference, String note) {
        access.require(MANAGE);
        return answer(fileId, accepted, reference, note, currentUser.requireId());
    }

    /** The bank's own answer through its interface (the simulated bank): recorded with no user, as the bank's. */
    @Transactional
    FileView answerFromBank(UUID fileId, boolean accepted, String reference, String note) {
        return answer(fileId, accepted, reference, note, null);
    }

    private FileView answer(UUID fileId, boolean accepted, String reference, String note, Long by) {
        var f = row(fileId);
        if (!"SENT".equals(f.status()) && !"DOWNLOADED".equals(f.status())) {
            throw new Errors.Conflict("NOT_SENT", "File " + f.fileNo() + " is " + f.status().toLowerCase(Locale.ROOT) + "; record the bank's answer once it is sent");
        }
        if (accepted && CheckAssignmentRules.trim(reference) == null) {
            throw new Errors.RuleViolation("REFERENCE_REQUIRED", "Give the bank's acknowledgement reference");
        }
        if (!accepted && CheckAssignmentRules.trim(note) == null) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the bank's reason for rejecting the file");
        }
        jdbc.sql("""
                UPDATE chk.positive_pay_file SET status = :s, ack_by = :by, ack_at = :at, ack_reference = :ref, ack_note = :note, row_version = row_version + 1
                WHERE id = :id""").param("s", accepted ? "ACKNOWLEDGED" : "REJECTED").param("by", by, Types.BIGINT)
                .param("at", CheckControls.utc(clock.now())).param("ref", CheckAssignmentRules.trim(reference), Types.NVARCHAR)
                .param("note", CheckControls.cut(CheckAssignmentRules.trim(note), 1000), Types.NVARCHAR).param("id", f.id()).update();
        if (!accepted) {
            jdbc.sql("UPDATE chk.positive_pay_item SET superseded = 1 WHERE file_id = :id").param("id", f.id()).update();
        }
        audit.record(AuditEntry.of(CheckService.MODULE, "positive-pay", accepted ? "POSITIVE_PAY_ACKNOWLEDGED" : "POSITIVE_PAY_REJECTED")
                .object("PositivePayFile", f.fileNo()).severity(accepted ? AuditEntry.Severity.INFO : AuditEntry.Severity.HIGH)
                .reason(accepted ? reference : note).build());
        return view(fileId);
    }

    @Transactional(readOnly = true)
    public List<FileView> files(UUID bankAccountId) {
        var inScope = BankAccountDirectory.inScope(access.requireAny(CheckService.READ), "f.bank_account_id", "ppf"); // Inc 164
        Long bank = bankAccountId == null ? null : banks.find(bankAccountId).map(BankAccountDirectory.BankAccountRef::id).orElse(-1L);
        return jdbc.sql("SELECT f.public_id FROM chk.positive_pay_file f WHERE (:b IS NULL OR f.bank_account_id = :b) AND " + inScope.sql()
                + " ORDER BY f.generated_at DESC, f.id DESC").params(inScope.params()).param("b", bank, Types.BIGINT).query(UUID.class).list().stream().map(this::view).toList();
    }

    private record Row(long id, String fileNo, long interfaceId, String status, String fileName, String sha256, String bankCode) {
    }

    private Row row(UUID fileId) {
        return jdbc.sql("""
                SELECT f.id, f.file_no, f.interface_id, f.status, f.file_name, f.sha256, b.code FROM chk.positive_pay_file f WITH (UPDLOCK)
                JOIN cash.bank_account b ON b.id = f.bank_account_id WHERE f.public_id = :id""").param("id", fileId)
                .query((rs, n) -> new Row(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7)))
                .optional().orElseThrow(() -> new Errors.NotFound("Positive pay file"));
    }

    FileView view(UUID id) {
        var r = jdbc.sql("""
                SELECT f.id, f.file_no, b.code, b.account_name, CONCAT(i.code, ' v', i.version_no), i.spec_status, f.file_name, i.delivery, f.issue_count,
                       f.void_count, f.total_amount, f.sha256, f.generated_by, f.generated_at, f.status, f.sent_by, f.sent_at, f.ack_by, f.ack_at,
                       f.ack_reference, f.ack_note
                FROM chk.positive_pay_file f JOIN cash.bank_account b ON b.id = f.bank_account_id JOIN chk.bank_interface i ON i.id = f.interface_id
                WHERE f.public_id = :id""").param("id", id).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getInt(9), rs.getInt(10), rs.getBigDecimal(11), rs.getString(12),
                        rs.getObject(13, Long.class), rs.getObject(14, LocalDateTime.class), rs.getString(15), rs.getObject(16, Long.class),
                        rs.getObject(17, LocalDateTime.class), rs.getObject(18, Long.class), rs.getObject(19, LocalDateTime.class), rs.getString(20),
                        rs.getString(21)}).single();
        var items = jdbc.sql("""
                SELECT action, check_no, check_date, amount, payee_name, superseded FROM chk.positive_pay_item WHERE file_id = :f ORDER BY action, check_no""")
                .param("f", r[0]).query((rs, n) -> new FileItem(rs.getString(1), rs.getString(2), rs.getObject(3, LocalDate.class),
                        CheckControls.two(rs.getBigDecimal(4)), rs.getString(5), rs.getBoolean(6))).list();
        return new FileView(id, (String) r[1], (String) r[2], (String) r[3], (String) r[4], "DEMO".equals(r[5]), (String) r[6], (String) r[7], (int) r[8],
                (int) r[9], CheckControls.two((BigDecimal) r[10]), (String) r[11], r[12] == null ? "Nightly job" : name((Long) r[12]),
                instant((LocalDateTime) r[13]), (String) r[14], name((Long) r[15]), instant((LocalDateTime) r[16]), name((Long) r[17]),
                instant((LocalDateTime) r[18]), (String) r[19], (String) r[20], items);
    }

    // --- exceptions ---

    record PresentedCheck(String checkNo, LocalDate presentedOn, BigDecimal amount, String payee, String bankReason) {
    }

    record ExceptionView(UUID id, String bankAccount, LocalDate presentedOn, String checkNo, BigDecimal presentedAmount, String presentedPayee,
            String bankReason, BigDecimal issuedAmount, String issuedPayee, String checkStatus, String finding, String suggested, String decision,
            String decisionReason, String recordedBy, Instant recordedAt, String decidedBy, Instant decidedAt, boolean recordedByMe) {
    }

    /** Records the bank's exception report: each presented check is matched against what PCSO issued, with a suggestion. */
    @Transactional
    public List<ExceptionView> recordExceptions(UUID bankAccountId, List<PresentedCheck> presented) {
        access.require(MANAGE);
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        return record(bank, presented, currentUser.requireId());
    }

    /**
     * The bank's exception report received through its interface (the simulated bank): recorded on behalf of
     * {@code recorder}, the person who sent the file or presented the check, who therefore cannot decide it.
     */
    @Transactional
    List<ExceptionView> recordFromBank(long bankAccountId, List<PresentedCheck> presented, long recorder) {
        return record(banks.findById(bankAccountId).orElseThrow(), presented, recorder);
    }

    private List<ExceptionView> record(BankAccountDirectory.BankAccountRef bank, List<PresentedCheck> presented, long recorder) {
        if (presented == null || presented.isEmpty()) {
            throw new Errors.RuleViolation("REQUIRED", "List the checks the bank reported");
        }
        var ids = new ArrayList<UUID>();
        for (var p : presented) {
            if (CheckAssignmentRules.trim(p.checkNo()) == null || p.amount() == null || p.presentedOn() == null) {
                throw new Errors.RuleViolation("REQUIRED", "Each exception needs the check number, the amount presented and the date");
            }
            var check = jdbc.sql("""
                    SELECT c.id, c.status, CASE WHEN :f = 1 AND c.fc_amount IS NOT NULL THEN c.fc_amount ELSE c.amount END, c.payee_name, c.cleared_on,
                           (SELECT COUNT(*) FROM chk.positive_pay_item i WHERE i.check_id = c.id AND i.action = 'ISSUE' AND i.superseded = 0)
                    FROM chk.[check] c WHERE c.bank_account_id = :b AND c.check_no = :no""").param("b", bank.id()).param("no", p.checkNo().trim())
                    .param("f", bank.foreign() ? 1 : 0)
                    .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getBigDecimal(3), rs.getString(4), rs.getObject(5, LocalDate.class),
                            rs.getInt(6)}).optional();
            var finding = check.map(c -> finding(p, (String) c[1], (BigDecimal) c[2], (String) c[3], c[4] != null, (int) c[5] > 0)).orElse("NOT_ISSUED");
            var suggested = "MATCHES".equals(finding) || "NOT_REPORTED".equals(finding) ? "PAY" : "RETURN";
            var id = UUID.randomUUID();
            jdbc.sql("""
                    INSERT INTO chk.positive_pay_exception (public_id, bank_account_id, presented_on, check_no, presented_amount, presented_payee, bank_reason,
                        check_id, finding, suggested, recorded_by, recorded_at, row_version)
                    VALUES (:id, :b, :on, :no, :amt, :payee, :why, :c, :finding, :sug, :by, :at, 0)""").param("id", id).param("b", bank.id())
                    .param("on", p.presentedOn()).param("no", p.checkNo().trim()).param("amt", p.amount())
                    .param("payee", CheckControls.cut(CheckAssignmentRules.trim(p.payee()), 300), Types.NVARCHAR)
                    .param("why", CheckControls.cut(CheckAssignmentRules.trim(p.bankReason()), 300), Types.NVARCHAR)
                    .param("c", check.map(c -> (Long) c[0]).orElse(null), Types.BIGINT).param("finding", finding).param("sug", suggested)
                    .param("by", recorder).param("at", CheckControls.utc(clock.now())).update();
            ids.add(id);
        }
        audit.record(AuditEntry.of(CheckService.MODULE, "positive-pay", "POSITIVE_PAY_EXCEPTIONS_RECORDED").object("BankAccount", bank.code())
                .after(Map.of("count", presented.size())).build());
        return ids.stream().map(this::exception).toList();
    }

    /** What the system finds about a presented check against PCSO's check of that number. */
    static String finding(PresentedCheck p, String status, BigDecimal amount, String payee, boolean cleared, boolean reported) {
        if ("CANCELLED".equals(status) || "STALE".equals(status) || "CANCEL_PENDING".equals(status) || "STALE_PENDING".equals(status)) {
            return "VOIDED";
        }
        if (cleared) {
            return "ALREADY_PAID";
        }
        if (amount.compareTo(p.amount()) != 0) {
            return "AMOUNT_DIFFERS";
        }
        if (p.payee() != null && !p.payee().isBlank() && !normal(p.payee()).equals(normal(payee))) {
            return "PAYEE_DIFFERS";
        }
        if (!"RELEASED".equals(status)) {
            return "NOT_RELEASED";
        }
        return reported ? "MATCHES" : "NOT_REPORTED";
    }

    private static String normal(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }

    /** The treasurer pays or returns the presented check (not the person who recorded the exception). */
    @Transactional
    public ExceptionView decide(UUID exceptionId, String decision, String reason) {
        access.require(DECIDE);
        var d = decision == null ? "" : decision.trim().toUpperCase(Locale.ROOT);
        if (!"PAY".equals(d) && !"RETURN".equals(d)) {
            throw new Errors.RuleViolation("DECISION_REQUIRED", "Decide to pay or to return the check");
        }
        var why = CheckAssignmentRules.required(reason, "Give the reason for the decision", 1000);
        var r = jdbc.sql("SELECT id, recorded_by, decision, check_no FROM chk.positive_pay_exception WITH (UPDLOCK) WHERE public_id = :id").param("id", exceptionId)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Positive pay exception"));
        if (r[2] != null) {
            throw new Errors.Conflict("ALREADY_DECIDED", "The exception for check " + r[3] + " was already decided");
        }
        if ((long) r[1] == currentUser.requireId()) {
            throw new Errors.SodViolation("SOD-PP", "The person who recorded the bank's exception cannot decide it");
        }
        jdbc.sql("""
                UPDATE chk.positive_pay_exception SET decision = :d, decision_reason = :r, decided_by = :by, decided_at = :at, row_version = row_version + 1
                WHERE id = :id""").param("d", d).param("r", why).param("by", currentUser.requireId()).param("at", CheckControls.utc(clock.now()))
                .param("id", r[0]).update();
        audit.record(AuditEntry.of(CheckService.MODULE, "positive-pay", "POSITIVE_PAY_EXCEPTION_" + d).object("Check", r[3])
                .severity(AuditEntry.Severity.HIGH).reason(why).build());
        return exception(exceptionId);
    }

    @Transactional(readOnly = true)
    public List<ExceptionView> exceptions(String status) {
        var inScope = BankAccountDirectory.inScope(access.requireAny(CheckService.READ), "e.bank_account_id", "ppe"); // Inc 164
        var open = "OPEN".equals(status);
        return jdbc.sql("SELECT e.public_id FROM chk.positive_pay_exception e WHERE (:open = 0 OR e.decision IS NULL) AND " + inScope.sql()
                + " ORDER BY e.recorded_at DESC, e.id DESC").params(inScope.params()).param("open", open ? 1 : 0).query(UUID.class).list().stream().map(this::exception).toList();
    }

    ExceptionView exception(UUID id) {
        var me = RequestContext.current().actorUserId();
        var r = jdbc.sql("""
                SELECT b.code, e.presented_on, e.check_no, e.presented_amount, e.presented_payee, e.bank_reason, c.amount, c.payee_name, c.status,
                       e.finding, e.suggested, e.decision, e.decision_reason, e.recorded_by, e.recorded_at, e.decided_by, e.decided_at
                FROM chk.positive_pay_exception e JOIN cash.bank_account b ON b.id = e.bank_account_id LEFT JOIN chk.[check] c ON c.id = e.check_id
                WHERE e.public_id = :id""").param("id", id).query((rs, n) -> new Object[] {rs.getString(1), rs.getObject(2, LocalDate.class), rs.getString(3),
                        rs.getBigDecimal(4), rs.getString(5), rs.getString(6), rs.getBigDecimal(7), rs.getString(8), rs.getString(9), rs.getString(10),
                        rs.getString(11), rs.getString(12), rs.getString(13), rs.getLong(14), rs.getObject(15, LocalDateTime.class),
                        rs.getObject(16, Long.class), rs.getObject(17, LocalDateTime.class)}).single();
        return new ExceptionView(id, (String) r[0], (LocalDate) r[1], (String) r[2], CheckControls.two((BigDecimal) r[3]), (String) r[4], (String) r[5],
                CheckControls.two((BigDecimal) r[6]), (String) r[7], (String) r[8], (String) r[9], (String) r[10], (String) r[11], (String) r[12],
                name((Long) r[13]), instant((LocalDateTime) r[14]), name((Long) r[15]), instant((LocalDateTime) r[16]), me != null && me == (long) (Long) r[13]);
    }

    // --- helpers ---

    static String sha256(String content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private String name(Long id) {
        return id == null ? null : users.find(id).map(UserDirectory.UserRef::displayName).orElse(null);
    }

    private static Instant instant(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }
}
