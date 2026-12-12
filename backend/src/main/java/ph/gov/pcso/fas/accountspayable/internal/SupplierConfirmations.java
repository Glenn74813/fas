package ph.gov.pcso.fas.accountspayable.internal;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.notifications.AlertSource;
import ph.gov.pcso.fas.notifications.OutboundMail;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;

/**
 * Supplier confirmation letters (TOR 14.3; an audit confirmation of accounts payable). The balance per books of a
 * supplier as of a date is the credit balance of the lines posted to the payables control and clearing accounts that
 * name the supplier; its open items are the unpaid vouchers and the approved invoices not yet vouchered (the payables
 * records); the difference between them is to be reconciled. Letters are prepared in batches (chosen suppliers, or
 * every supplier whose balance is at least an amount), numbered from the {@code AP_CONFIRMATION} series, printed
 * (template {@code SUPPLIER_CONFIRMATION}) or e-mailed with a private link to an online copy where the supplier replies:
 * agree, or give its own balance with an explanation. A clerk records replies received otherwise. Disputed balances
 * are followed up until resolved; unanswered letters get a second request after the set number of days.
 */
@Service
class SupplierConfirmations {

    static final String MANAGE = "ap:confirm:manage";
    static final String SERIES = "AP_CONFIRMATION";
    static final String DOCUMENT_TYPE = "SUPPLIER_CONFIRMATION";
    static final String SECOND_REQUEST_KEY = "ap.confirmation-second-request-days";
    static final int DEFAULT_SECOND_REQUEST_DAYS = 30;
    static final int MAX_BATCH = 500;
    static final List<String> CHANNELS = List.of("EMAIL", "MAIL", "PHONE", "IN_PERSON");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Logger log = LoggerFactory.getLogger(SupplierConfirmations.class);

    record OpenItem(String kind, String docNo, LocalDate date, LocalDate dueDate, String particulars, BigDecimal amount, String path) {
    }

    record Balance(UUID supplierId, String supplierCode, String supplierName, String email, BigDecimal balanceBooks, BigDecimal openItemsTotal,
            BigDecimal difference, List<OpenItem> items) {
    }

    record Letter(UUID id, String letterNo, String batchRef, UUID supplierId, String supplierCode, String supplierName, String email, LocalDate letterDate,
            LocalDate asOf, BigDecimal balanceBooks, BigDecimal openItemsTotal, BigDecimal difference, String status, String registerStatus,
            String emailStatus, int emailAttempts, String emailError, boolean emailSimulated, Instant sentAt, int requests, Instant lastRequestAt,
            boolean secondRequestDue, int viewCount, String replyResult, BigDecimal replyBalance, BigDecimal replyDifference, String replyExplanation,
            String replyReference, String replyName, String replyChannel, Instant repliedAt, String replyRecordedBy, String resolutionNote,
            String resolvedBy, Instant resolvedAt, String cancelReason, String preparedBy, Instant preparedAt, String onlineLink, long rowVersion,
            List<OpenItem> items) {
    }

    record BatchInput(LocalDate asOf, LocalDate letterDate, List<UUID> supplierIds, BigDecimal minBalance, Boolean send) {
    }

    record BatchResult(String batchRef, List<Letter> letters, List<String> skipped) {
    }

    record ReplyInput(String result, BigDecimal balance, String explanation, String reference, String repliedBy, String channel, LocalDate repliedOn) {
    }

    record Register(LocalDate from, LocalDate to, int letters, int sent, int replied, int agreed, int disputed, int outstanding, int openDifferences,
            int secondRequestsDue, List<Letter> items) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final SupplierDirectory suppliers;
    private final NumberingApi numbering;
    private final UserDirectory users;
    private final AuditTrail audit;
    private final ConfigLookup config;
    private final ConfirmationMailer mailer;
    private final PayablesRecords records;
    private final String baseUrl;

    SupplierConfirmations(JdbcClient jdbc, AccessGuard access, BusinessClock clock, SupplierDirectory suppliers, NumberingApi numbering, UserDirectory users,
            AuditTrail audit, ConfigLookup config, ConfirmationMailer mailer, PayablesRecords records, @Value("${fas.public-base-url:}") String baseUrl) {
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
        this.suppliers = suppliers;
        this.numbering = numbering;
        this.users = users;
        this.audit = audit;
        this.config = config;
        this.mailer = mailer;
        this.records = records;
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
    }

    // --- balances ---

    /** The supplier's balance per books, its open items and the difference, as of a date. */
    @Transactional(readOnly = true)
    public Balance balance(UUID supplierId, LocalDate asOf) {
        access.require(VoucherService.READ);
        var s = suppliers.find(supplierId).orElseThrow(() -> new Errors.NotFound("Supplier"));
        checkVisible(s);
        return balanceOf(s, asOf(asOf));
    }

    /** Suppliers whose balance per books is at least {@code minBalance} as of the date (the batch preview). */
    @Transactional(readOnly = true)
    public List<Balance> balances(LocalDate asOf, BigDecimal minBalance) {
        if (!access.can(MANAGE, AccessGuard.Scope.ANY)) {
            access.require(VoucherService.READ);
        }
        var date = asOf(asOf);
        var min = minBalance == null ? new BigDecimal("0.01") : minBalance;
        var out = new ArrayList<Balance>();
        for (var code : codesWithBalance(date, min)) {
            suppliers.findByCode(code).filter(this::visible).ifPresent(s -> out.add(balanceOf(s, date)));
        }
        return out;
    }

    private List<String> codesWithBalance(LocalDate date, BigDecimal min) {
        return jdbc.sql("""
                SELECT l.subledger_ref FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date <= :d AND l.subledger_type = 'SUPPLIER' AND l.subledger_ref IS NOT NULL
                  AND l.account_id IN (""" + ApLedgerReports.PAYABLES_ACCOUNTS + """
                ) GROUP BY l.subledger_ref HAVING SUM(l.credit - l.debit) >= :min ORDER BY l.subledger_ref""")
                .param("d", date).param("min", dec(min)).query(String.class).list();
    }

    Balance balanceOf(SupplierDirectory.SupplierRef s, LocalDate date) {
        var books = ApLedgerReports.r(jdbc.sql("""
                SELECT SUM(l.credit - l.debit) FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date <= :d AND l.subledger_type = 'SUPPLIER' AND l.subledger_ref = :code
                  AND l.account_id IN (""" + ApLedgerReports.PAYABLES_ACCOUNTS + ")")
                .param("d", date).param("code", s.code()).query(BigDecimal.class).optional().orElse(null));
        var items = openItems(s.id(), date);
        var open = ApLedgerReports.sum(items.stream().map(OpenItem::amount).toList());
        var email = jdbc.sql("SELECT email FROM sup.supplier WHERE id = :id").param("id", s.id()).query(String.class).optional().orElse(null);
        return new Balance(s.publicId(), s.code(), s.name(), email, books, open, ApLedgerReports.r(books.subtract(open)), items);
    }

    /**
     * Unpaid vouchers and matched invoices not yet vouchered at the end of the date, by the posting dates of their
     * journals (approval, payment, cancellation), so they reconcile with the balance per books of the same date.
     */
    private List<OpenItem> openItems(long supplierId, LocalDate date) {
        return records.openItems(supplierId, date);
    }

    // --- batch preparation ---

    @Transactional
    public BatchResult prepare(BatchInput in) {
        access.require(MANAGE);
        var me = RequestContext.current().actorUserId();
        var today = clock.today();
        var asOf = asOf(in.asOf());
        var letterDate = in.letterDate() == null ? today : in.letterDate();
        if (letterDate.isBefore(asOf)) {
            throw new Errors.RuleViolation("INVALID_DATE", "The letter is dated on or after the date of the balance");
        }
        if (letterDate.isAfter(today)) {
            throw new Errors.RuleViolation("FUTURE_DATE", "Date the letter today or earlier");
        }
        var chosen = new ArrayList<SupplierDirectory.SupplierRef>();
        var skipped = new ArrayList<String>();
        if (in.supplierIds() != null && !in.supplierIds().isEmpty()) {
            if (in.supplierIds().size() > MAX_BATCH) {
                throw new Errors.RuleViolation("TOO_MANY", "Choose up to " + MAX_BATCH + " suppliers in one batch");
            }
            for (var id : new java.util.LinkedHashSet<>(in.supplierIds())) {
                var s = suppliers.find(id).orElseThrow(() -> new Errors.NotFound("Supplier " + id));
                checkVisible(s);
                chosen.add(s);
            }
        } else if (in.minBalance() != null) {
            if (in.minBalance().signum() < 0) {
                throw new Errors.RuleViolation("INVALID_AMOUNT", "The least balance cannot be negative");
            }
            for (var code : codesWithBalance(asOf, in.minBalance().signum() == 0 ? new BigDecimal("0.01") : in.minBalance())) {
                var s = suppliers.findByCode(code);
                if (s.isEmpty()) {
                    skipped.add(code + ": not in the supplier master");
                } else if (visible(s.get())) {
                    chosen.add(s.get());
                }
            }
            if (chosen.size() > MAX_BATCH) {
                throw new Errors.RuleViolation("TOO_MANY", chosen.size() + " suppliers have that balance; raise the amount (up to " + MAX_BATCH + " letters a batch)");
            }
        } else {
            throw new Errors.RuleViolation("REQUIRED", "Choose the suppliers, or give the least balance for which letters are prepared");
        }
        ensureSeries();
        var batch = "CB-" + letterDate.toString().replace("-", "") + "-" + Long.toString(Math.abs(RANDOM.nextLong()) % 1_000_000L, 36).toUpperCase(Locale.ROOT);
        var ids = new ArrayList<Long>();
        for (var s : chosen) {
            // locked over the range, so two batches at once cannot both confirm the same supplier and date
            var live = jdbc.sql("""
                    SELECT TOP 1 letter_no FROM ap.confirmation_letter WITH (UPDLOCK, HOLDLOCK)
                    WHERE supplier_id = :s AND as_of = :d AND status <> 'CANCELLED'""")
                    .param("s", s.id()).param("d", asOf).query(String.class).optional();
            if (live.isPresent()) {
                skipped.add(s.code() + " " + displayName(s) + ": letter " + live.get() + " already confirms this date");
                continue;
            }
            var b = balanceOf(s, asOf);
            var details = suppliers.findAsOf(s.id(), letterDate).orElse(s);
            var publicId = UUID.randomUUID();
            NumberingApi.Allocation number;
            try {
                number = numbering.allocate(SERIES, Map.of(), letterDate, DOCUMENT_TYPE, publicId.toString());
            } catch (Errors.RuleViolation e) {
                throw new Errors.RuleViolation(e.code(), "Letters are numbered from the series " + SERIES + " (Administration, Document numbering): "
                        + e.getMessage());
            }
            var id = jdbc.sql("""
                    INSERT INTO ap.confirmation_letter (public_id, letter_no, number_allocation_id, batch_ref, supplier_id, supplier_code, supplier_name,
                        supplier_tin, supplier_address, email, letter_date, as_of, balance_books, open_items_total, difference, status, token, email_status,
                        email_attempts, email_simulated, requests, view_count, prepared_by, prepared_at, row_version)
                    OUTPUT INSERTED.id
                    VALUES (:pid, :no, :alloc, :batch, :sid, :code, :name, :tin, :address, :email, :ld, :asOf, :books, :open, :diff, 'PREPARED', :token,
                        'NOT_SENT', 0, 0, 0, 0, :me, :now, 0)""")
                    .param("pid", publicId).param("no", number.number()).param("alloc", number.id()).param("batch", batch).param("sid", s.id())
                    .param("code", s.code()).param("name", cut(details.name(), 300)).param("tin", text(details.tin()))
                    .param("address", text(cut(details.address(), 500))).param("email", text(b.email())).param("ld", letterDate).param("asOf", asOf)
                    .param("books", dec(b.balanceBooks())).param("open", dec(b.openItemsTotal())).param("diff", dec(b.difference()))
                    .param("token", token()).param("me", me).param("now", now()).query(Long.class).single();
            int no = 1;
            for (var i : b.items()) {
                jdbc.sql("""
                        INSERT INTO ap.confirmation_item (letter_id, line_no, kind, doc_no, doc_date, due_date, particulars, amount, path)
                        VALUES (:l, :no, :kind, :doc, :date, :due, :part, :amount, :path)""")
                        .param("l", id).param("no", no++).param("kind", i.kind()).param("doc", i.docNo()).param("date", i.date()).param("due", i.dueDate())
                        .param("part", text(cut(i.particulars(), 1000))).param("amount", dec(i.amount())).param("path", text(i.path())).update();
            }
            ids.add(id);
            audit.record(AuditEntry.of(VoucherService.MODULE, "confirmation", "CONFIRMATION_PREPARED").object("ConfirmationLetter", number.number())
                    .after(Map.of("supplier", s.code(), "asOf", asOf.toString(), "balancePerBooks", b.balanceBooks().toPlainString())).build());
        }
        var letters = new ArrayList<Letter>();
        for (var id : ids) {
            if (Boolean.TRUE.equals(in.send())) {
                var email = jdbc.sql("SELECT email FROM ap.confirmation_letter WHERE id = :id").param("id", id).query(String.class).optional().orElse(null);
                if (email != null) {
                    queue(id, null, false);
                } else {
                    skipped.add(jdbc.sql("SELECT CONCAT(letter_no, ' ', supplier_name) FROM ap.confirmation_letter WHERE id = :id").param("id", id)
                            .query(String.class).single() + ": no e-mail address on record; print it and mark it sent");
                }
            }
            letters.add(load(id));
        }
        return new BatchResult(batch, letters, skipped);
    }

    static final String SERIES_NAME = "Supplier confirmation letters (placeholder format)";

    /**
     * Letters take numbers from the series AP_CONFIRMATION. When no administrator has set it up, it is created now, by the
     * system, with the placeholder format CL-{YYYY}-{SEQ:5} reset yearly ({@link ConfirmationPlaceholders}); PCSO may approve
     * its own format later. They print from PCSO's approved template, or the built-in placeholder format until there is one.
     */
    private void ensureSeries() {
        if (numbering.ensureSeries(SERIES, SERIES_NAME, DOCUMENT_TYPE, "YEARLY", ConfirmationPlaceholders.FORMAT)) {
            log.info("Created the number series {} with its placeholder format", SERIES);
        }
    }

    // --- sending ---

    /** E-mails (or e-mails again) the letter's private link, to {@code address} or the supplier's address on record. */
    @Transactional
    public Letter send(UUID id, String address) {
        return send(id, address, null);
    }

    @Transactional
    public Letter send(UUID id, String address, Long rowVersion) {
        access.require(MANAGE);
        var row = lock(id, rowVersion);
        if ("CANCELLED".equals(row.status()) || "REPLIED".equals(row.status())) {
            throw new Errors.Conflict("NOT_OPEN", "The letter was " + row.status().toLowerCase(Locale.ROOT) + "; there is nothing to send");
        }
        var to = address == null || address.isBlank() ? row.email() : address.trim();
        if (to == null) {
            throw new Errors.RuleViolation("NO_ADDRESS", "There is no e-mail address on record for the supplier; give one, or print the letter and mark it sent");
        }
        if (!to.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$") || to.length() > 254) {
            throw new Errors.RuleViolation("INVALID_EMAIL", "Not an e-mail address: " + to);
        }
        jdbc.sql("UPDATE ap.confirmation_letter SET email = :to WHERE id = :id").param("to", to).param("id", row.dbId()).update();
        queue(row.dbId(), to, false);
        return load(row.dbId());
    }

    /** The letter was printed and mailed or handed to the supplier. */
    @Transactional
    public Letter markSent(UUID id) {
        access.require(MANAGE);
        var row = lock(id, null);
        if (!"PREPARED".equals(row.status())) {
            throw new Errors.Conflict("NOT_PREPARED", "Only a letter not yet sent is marked sent");
        }
        jdbc.sql("""
                UPDATE ap.confirmation_letter SET status = 'SENT', sent_at = :now, sent_by = :me, requests = 1, last_request_at = :now,
                    row_version = row_version + 1 WHERE id = :id""").param("now", now()).param("me", RequestContext.current().actorUserId())
                .param("id", row.dbId()).update();
        audit.record(AuditEntry.of(VoucherService.MODULE, "confirmation", "CONFIRMATION_SENT").object("ConfirmationLetter", row.letterNo())
                .after(Map.of("by", "printed letter")).build());
        return load(row.dbId());
    }

    /**
     * The second request of one letter now due: e-mailed when the supplier has an address, else recorded as printed (the
     * letter then prints as a SECOND REQUEST).
     */
    @Transactional
    public Letter secondRequest(UUID id, Long rowVersion) {
        access.require(MANAGE);
        var row = lock(id, rowVersion);
        var l = load(row.dbId());
        if (!l.secondRequestDue()) {
            throw new Errors.Conflict("NOT_DUE", "A second request is sent for a letter not answered within the set number of days, once");
        }
        if (row.email() != null) {
            queue(row.dbId(), null, true);
        } else {
            jdbc.sql("""
                    UPDATE ap.confirmation_letter SET requests = 2, last_request_at = :now, row_version = row_version + 1 WHERE id = :id""")
                    .param("now", now()).param("id", row.dbId()).update();
            audit.record(AuditEntry.of(VoucherService.MODULE, "confirmation", "CONFIRMATION_SECOND_REQUEST").object("ConfirmationLetter", row.letterNo())
                    .after(Map.of("by", "printed letter")).build());
        }
        return load(row.dbId());
    }

    /** Second requests for letters sent at least the set number of days ago and not answered; returns how many were queued. */
    @Transactional
    public int secondRequests() {
        if (RequestContext.current().actorUserId() != null) {
            access.require(MANAGE);
        }
        int days = secondRequestDays(clock.today());
        var due = jdbc.sql("""
                SELECT id FROM ap.confirmation_letter WHERE status = 'SENT' AND requests = 1 AND email IS NOT NULL AND last_request_at <= :before
                ORDER BY id""").param("before", LocalDateTime.ofInstant(clock.now().minus(days, ChronoUnit.DAYS), ZoneOffset.UTC)).query(Long.class).list();
        for (var id : due) {
            queue(id, null, true);
        }
        return due.size();
    }

    private void queue(long id, String to, boolean second) {
        jdbc.sql("""
                UPDATE ap.confirmation_letter SET email_status = 'PENDING', email_error = NULL,
                    requests = CASE WHEN :second = 1 THEN 2 WHEN requests = 0 THEN 1 ELSE requests END, last_request_at = :now,
                    sent_by = COALESCE(sent_by, :me), row_version = row_version + 1 WHERE id = :id""")
                .param("second", second ? 1 : 0).param("now", now()).param("me", new SqlParameterValue(Types.BIGINT, RequestContext.current().actorUserId()))
                .param("id", id).update();
        var no = jdbc.sql("SELECT letter_no FROM ap.confirmation_letter WHERE id = :id").param("id", id).query(String.class).single();
        audit.record(AuditEntry.of(VoucherService.MODULE, "confirmation", second ? "CONFIRMATION_SECOND_REQUEST" : "CONFIRMATION_SENT")
                .object("ConfirmationLetter", no).after(to == null ? Map.of("by", "e-mail") : Map.of("by", "e-mail", "to", to)).build());
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    attemptQuietly(id);
                }
            });
        }
    }

    /** Retries e-mails that did not go out; returns how many were tried. */
    int retryDue() {
        var due = jdbc.sql("""
                SELECT TOP 100 id FROM ap.confirmation_letter WHERE email_status = 'PENDING' AND (last_request_at IS NULL OR last_request_at <= :before)
                ORDER BY id""").param("before", LocalDateTime.ofInstant(clock.now().minusSeconds(120), ZoneOffset.UTC)).query(Long.class).list();
        due.forEach(this::attemptQuietly);
        return due.size();
    }

    /** One attempt through the mailer bean (its own transaction, the letter locked), so a letter is never e-mailed twice. */
    private void attemptQuietly(long id) {
        try {
            mailer.attempt(id);
        } catch (RuntimeException e) {
            log.warn("Confirmation letter {} not e-mailed yet: {}", id, e.getMessage());
        }
    }

    // --- replies and follow-up ---

    /** A reply received by e-mail, mail, phone or in person, recorded by the clerk. */
    @Transactional
    public Letter recordReply(UUID id, ReplyInput in) {
        return recordReply(id, in, null);
    }

    @Transactional
    public Letter recordReply(UUID id, ReplyInput in, Long rowVersion) {
        access.require(MANAGE);
        var row = lock(id, rowVersion);
        var channel = in.channel() == null ? "" : in.channel().trim().toUpperCase(Locale.ROOT);
        if (!CHANNELS.contains(channel)) {
            throw new Errors.RuleViolation("INVALID_CHANNEL", "Say how the reply came: by e-mail, mail, phone or in person");
        }
        var on = in.repliedOn() == null ? clock.today() : in.repliedOn();
        if (on.isAfter(clock.today()) || on.isBefore(row.letterDate())) {
            throw new Errors.RuleViolation("INVALID_DATE", "The reply date is between the letter date and today");
        }
        var at = on.equals(clock.today()) ? clock.now() : on.atStartOfDay(BusinessClock.BUSINESS_ZONE).plusHours(12).toInstant();
        reply(row, in, channel, RequestContext.current().actorUserId(), at);
        return load(row.dbId());
    }

    /** Records a reply (online when {@code recordedBy} is null). */
    private void reply(LetterRow row, ReplyInput in, String channel, Long recordedBy, Instant at) {
        if (!"SENT".equals(row.status()) && !"PREPARED".equals(row.status())) {
            throw new Errors.Conflict("NOT_OPEN", "CANCELLED".equals(row.status()) ? "The letter was withdrawn" : "A reply to this letter was already received");
        }
        var result = in.result() == null ? "" : in.result().trim().toUpperCase(Locale.ROOT);
        if (!result.equals("AGREED") && !result.equals("DISPUTED")) {
            throw new Errors.RuleViolation("INVALID_RESULT", "Say whether the balance agrees with the supplier's records");
        }
        var explanation = in.explanation() == null || in.explanation().isBlank() ? null : in.explanation().trim();
        BigDecimal balance = null;
        if (result.equals("DISPUTED")) {
            if (in.balance() == null) {
                throw new Errors.RuleViolation("BALANCE_REQUIRED", "Give the balance per the supplier's records");
            }
            if (in.balance().scale() > 2 || in.balance().abs().compareTo(new BigDecimal("9999999999999.99")) > 0) {
                throw new Errors.RuleViolation("INVALID_AMOUNT", "Give the balance in pesos and centavos");
            }
            if (explanation == null) {
                throw new Errors.RuleViolation("EXPLANATION_REQUIRED", "Explain the difference (e.g. invoices or payments not in PCSO's balance)");
            }
            balance = in.balance();
        }
        var name = in.repliedBy() == null || in.repliedBy().isBlank() ? null : in.repliedBy().trim();
        if (name == null) {
            throw new Errors.RuleViolation("NAME_REQUIRED", "Give the name and position of the person replying for the supplier");
        }
        if (explanation != null && explanation.length() > 2000 || name.length() > 200 || in.reference() != null && in.reference().trim().length() > 200) {
            throw new Errors.RuleViolation("TOO_LONG", "Shorten the reply (explanation up to 2,000 characters, name and reference up to 200)");
        }
        // a reply stops any e-mail still waiting to go out: no second request or "e-mail again" after it
        jdbc.sql("""
                UPDATE ap.confirmation_letter SET status = 'REPLIED', email_status = CASE WHEN email_status = 'PENDING'
                        THEN CASE WHEN sent_at IS NULL THEN 'NOT_SENT' ELSE 'SENT' END
                        ELSE email_status END,
                    reply_result = :result, reply_balance = :balance, reply_explanation = :explanation,
                    reply_reference = :reference, reply_name = :name, reply_channel = :channel, replied_at = :at, reply_recorded_by = :by,
                    reply_recorded_at = :now, sent_at = COALESCE(sent_at, :at), row_version = row_version + 1
                WHERE id = :id""")
                .param("result", result).param("balance", balance == null ? new SqlParameterValue(Types.DECIMAL, null) : dec(balance))
                .param("explanation", text(explanation)).param("reference", text(in.reference() == null || in.reference().isBlank() ? null : in.reference().trim()))
                .param("name", name).param("channel", channel).param("at", LocalDateTime.ofInstant(at, ZoneOffset.UTC))
                .param("by", new SqlParameterValue(Types.BIGINT, recordedBy)).param("now", now()).param("id", row.dbId()).update();
        var after = new LinkedHashMap<String, Object>();
        after.put("result", result);
        after.put("channel", channel);
        if (recordedBy == null) { // the supplier, online: where the reply came from
            var ctx = RequestContext.current();
            after.put("clientIp", ctx.clientIp() == null ? "" : ctx.clientIp());
            after.put("userAgent", ctx.userAgent() == null ? "" : cut(ctx.userAgent(), 300));
            after.put("repliedBy", name);
        }
        audit.record(AuditEntry.of(VoucherService.MODULE, "confirmation", "CONFIRMATION_REPLIED").object("ConfirmationLetter", row.letterNo())
                .after(after).build());
    }

    /** How a disputed balance was resolved (adjusting entry, supplier's error, timing difference …). */
    @Transactional
    public Letter resolve(UUID id, String note) {
        return resolve(id, note, null);
    }

    @Transactional
    public Letter resolve(UUID id, String note, Long rowVersion) {
        access.require(MANAGE);
        var row = lock(id, rowVersion);
        var r = jdbc.sql("SELECT reply_result, resolved_at FROM ap.confirmation_letter WHERE id = :id").param("id", row.dbId())
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).single();
        if (!"DISPUTED".equals(r[0]) || r[1] != null) {
            throw new Errors.Conflict("NOT_DISPUTED", "Only a disputed balance not yet resolved is resolved");
        }
        if (note == null || note.isBlank() || note.trim().length() > 2000) {
            throw new Errors.RuleViolation("NOTE_REQUIRED", "Say how the difference was resolved (up to 2,000 characters)");
        }
        jdbc.sql("""
                UPDATE ap.confirmation_letter SET resolution_note = :note, resolved_by = :me, resolved_at = :now, row_version = row_version + 1
                WHERE id = :id""").param("note", note.trim()).param("me", RequestContext.current().actorUserId()).param("now", now()).param("id", row.dbId()).update();
        audit.record(AuditEntry.of(VoucherService.MODULE, "confirmation", "CONFIRMATION_DIFFERENCE_RESOLVED").object("ConfirmationLetter", row.letterNo())
                .reason(note.trim()).build());
        return load(row.dbId());
    }

    /** Withdraws a letter not yet answered; its number stays in the register, marked void, and an e-mail not yet sent is stopped. */
    @Transactional
    public Letter cancel(UUID id, String reason) {
        return cancel(id, reason, null);
    }

    @Transactional
    public Letter cancel(UUID id, String reason, Long rowVersion) {
        access.require(MANAGE);
        var row = lock(id, rowVersion);
        if (!"PREPARED".equals(row.status()) && !"SENT".equals(row.status())) {
            throw new Errors.Conflict("NOT_OPEN", "Only a letter not yet answered is withdrawn");
        }
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason for withdrawing the letter");
        }
        jdbc.sql("""
                UPDATE ap.confirmation_letter SET status = 'CANCELLED', cancel_reason = :reason, email_status = CASE WHEN email_status = 'PENDING' THEN 'FAILED'
                    ELSE email_status END, row_version = row_version + 1 WHERE id = :id""").param("reason", cut(reason.trim(), 1000)).param("id", row.dbId()).update();
        var alloc = jdbc.sql("SELECT number_allocation_id FROM ap.confirmation_letter WHERE id = :id").param("id", row.dbId()).query(UUID.class).optional();
        if (alloc.isPresent()) {
            numbering.voidNumber(alloc.get(), "Confirmation letter withdrawn: " + reason.trim());
        }
        audit.record(AuditEntry.of(VoucherService.MODULE, "confirmation", "CONFIRMATION_WITHDRAWN").object("ConfirmationLetter", row.letterNo())
                .reason(reason.trim()).build());
        return load(row.dbId());
    }

    // --- views ---

    @Transactional(readOnly = true)
    public Letter get(UUID id) {
        access.require(VoucherService.READ);
        var l = load(dbId(id));
        if (l.supplierId() != null) {
            suppliers.find(l.supplierId()).ifPresent(this::checkVisible);
        }
        return l;
    }

    /** The register of letters dated in a range: sent, replied, agreed, disputed and outstanding (TOR 14.3). */
    @Transactional(readOnly = true)
    public Register register(LocalDate from, LocalDate to, String status) {
        access.require(VoucherService.READ);
        var t = to == null ? clock.today() : to;
        var f = from == null ? t.withDayOfYear(1) : from;
        if (t.isBefore(f)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "The last day is before the first");
        }
        var ids = jdbc.sql("SELECT id FROM ap.confirmation_letter WHERE letter_date BETWEEN :f AND :t ORDER BY letter_date DESC, letter_no DESC")
                .param("f", f).param("t", t).query(Long.class).list();
        var claimants = access.can(ApLedgerReports.CLAIMANT_READ, AccessGuard.Scope.ANY);
        var all = new ArrayList<Letter>();
        for (var id : ids) {
            var l = load(id, false);
            var confidential = !claimants && l.supplierId() != null && suppliers.find(l.supplierId()).map(SupplierDirectory.SupplierRef::claimant).orElse(false);
            if (!confidential) {
                all.add(l);
            }
        }
        var wanted = status == null || status.isBlank() ? null : status.trim().toUpperCase(Locale.ROOT);
        var shown = wanted == null ? all : all.stream().filter(l -> wanted.equals(l.registerStatus()) || "OPEN_DIFFERENCE".equals(wanted)
                && "DISPUTED".equals(l.registerStatus()) || "SECOND_REQUEST_DUE".equals(wanted) && l.secondRequestDue()).toList();
        var live = all.stream().filter(l -> !"CANCELLED".equals(l.status())).toList();
        return new Register(f, t, live.size(), (int) live.stream().filter(l -> l.sentAt() != null).count(),
                (int) live.stream().filter(l -> l.replyResult() != null).count(), (int) live.stream().filter(l -> "AGREED".equals(l.replyResult())).count(),
                (int) live.stream().filter(l -> "DISPUTED".equals(l.replyResult())).count(),
                (int) live.stream().filter(l -> "OUTSTANDING".equals(l.registerStatus())).count(),
                (int) live.stream().filter(l -> "DISPUTED".equals(l.registerStatus())).count(),
                (int) live.stream().filter(Letter::secondRequestDue).count(), shown);
    }

    String registerCsv(Register r) {
        var rows = new ArrayList<List<Object>>();
        rows.add(List.of("Register of supplier confirmation letters", r.from() + " to " + r.to()));
        rows.add(List.of("Letter", "Letter date", "As of", "Supplier code", "Supplier", "Balance per books", "Open items", "Reconciling difference",
                "Status", "Sent", "Requests", "Reply", "Balance per supplier", "Difference per supplier", "Explanation", "Replied", "Resolution"));
        for (var l : r.items()) {
            rows.add(java.util.Arrays.asList(l.letterNo(), l.letterDate(), l.asOf(), l.supplierCode(), l.supplierName(), l.balanceBooks(), l.openItemsTotal(),
                    l.difference(), statusName(l.registerStatus()), l.sentAt() == null ? "" : DocumentFormat.dateTime(l.sentAt()), l.requests(),
                    l.replyResult() == null ? "" : l.replyResult().equals("AGREED") ? "Agreed" : "Disputed", l.replyBalance(), l.replyDifference(),
                    l.replyExplanation(), l.repliedAt() == null ? "" : DocumentFormat.dateTime(l.repliedAt()), l.resolutionNote()));
        }
        rows.add(List.of());
        rows.add(List.of("Letters", r.letters(), "Sent", r.sent(), "Replied", r.replied(), "Agreed", r.agreed(), "Disputed", r.disputed(), "Outstanding",
                r.outstanding(), "Differences open", r.openDifferences()));
        return ApCsv.write(rows);
    }

    static String statusName(String registerStatus) {
        return switch (registerStatus) {
            case "PREPARED" -> "Prepared, not sent";
            case "OUTSTANDING" -> "Sent, no reply";
            case "AGREED" -> "Agreed";
            case "DISPUTED" -> "Disputed, to follow up";
            case "RESOLVED" -> "Disputed, resolved";
            case "CANCELLED" -> "Withdrawn";
            default -> registerStatus;
        };
    }

    /** Disputed balances not yet resolved, for the alert. */
    List<AlertSource.Item> openDifferences() {
        return jdbc.sql("""
                SELECT letter_no, supplier_code, balance_books, reply_balance FROM ap.confirmation_letter
                WHERE reply_result = 'DISPUTED' AND resolved_at IS NULL AND status = 'REPLIED' ORDER BY replied_at""")
                .query((rs, n) -> new AlertSource.Item("Confirmation " + rs.getString(1) + " (supplier " + rs.getString(2) + "): PCSO's books "
                        + DocumentFormat.amount(rs.getBigDecimal(3)) + ", supplier " + DocumentFormat.amount(rs.getBigDecimal(4)) + "; to follow up",
                        "/supplier-confirmations")).list();
    }

    // --- printing ---

    /** The fields of the printed letter: a prepared letter by its ID, or a preview for a supplier as of a date. */
    Map<String, Object> printData(UUID ref, String asOfParam, String preparedBy) {
        access.require(VoucherService.READ);
        var letterId = jdbc.sql("SELECT id FROM ap.confirmation_letter WHERE public_id = :p").param("p", ref).query(Long.class).optional();
        var m = new HashMap<String, Object>();
        if (letterId.isPresent()) {
            var l = get(ref);
            m.put("letterNo", l.letterNo());
            m.put("letterDate", DocumentFormat.longDate(l.letterDate()));
            m.put("asOf", DocumentFormat.longDate(l.asOf()));
            m.put("supplierName", l.supplierName());
            m.put("supplierCode", l.supplierCode());
            var t = jdbc.sql("SELECT supplier_tin, supplier_address FROM ap.confirmation_letter WHERE id = :id").param("id", letterId.get())
                    .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).single();
            m.put("tin", t[0] == null ? "" : t[0]);
            m.put("address", t[1] == null ? "" : t[1]);
            fill(m, l.balanceBooks(), l.openItemsTotal(), l.difference(), l.items());
            // the private link is printed only by those who send the letters; anyone else prints it without the link
            var link = l.onlineLink();
            m.put("onlineLink", link == null ? "" : link);
            m.put("hasOnlineLink", link != null);
            m.put("qrImage", link == null ? "" : qr(link));
            m.put("secondRequest", l.requests() >= 2 || l.secondRequestDue() ? "SECOND REQUEST" : "");
            m.put(ph.gov.pcso.fas.documents.DocumentDataSource.DOCUMENT_DATE, l.letterDate());
        } else {
            var s = suppliers.find(ref).orElseThrow(() -> new Errors.NotFound("Supplier or confirmation letter"));
            checkVisible(s);
            LocalDate parsed;
            try {
                parsed = asOfParam == null || asOfParam.isBlank() ? null : LocalDate.parse(asOfParam.trim());
            } catch (java.time.format.DateTimeParseException e) {
                throw new Errors.RuleViolation("INVALID_DATE", "Give the date of the balance as YYYY-MM-DD");
            }
            var asOf = asOf(parsed);
            var details = suppliers.findAsOf(s.id(), clock.today()).orElse(s);
            var b = balanceOf(s, asOf);
            m.put("letterNo", "(preview, not numbered)");
            m.put("letterDate", DocumentFormat.longDate(clock.today()));
            m.put("asOf", DocumentFormat.longDate(asOf));
            m.put("supplierName", details.name());
            m.put("supplierCode", details.code());
            m.put("tin", details.tin() == null ? "" : details.tin());
            m.put("address", details.address() == null ? "" : details.address());
            fill(m, b.balanceBooks(), b.openItemsTotal(), b.difference(), b.items());
            m.put("onlineLink", "");
            m.put("hasOnlineLink", false);
            m.put("qrImage", "");
            m.put("secondRequest", "");
        }
        m.put("replyInstructions", REPLY_INSTRUCTIONS);
        m.put("preparedBy", preparedBy);
        return m;
    }

    static final String REPLY_INSTRUCTIONS = "Please reply within fifteen (15) days of receipt: open the online copy of this letter by its link or QR code and "
            + "choose whether the balance agrees with your records, or give the balance per your records with the details of the difference. You may "
            + "instead sign the reply portion below and return it to the PCSO Accounting Department.";

    private static void fill(Map<String, Object> m, BigDecimal books, BigDecimal open, BigDecimal diff, List<OpenItem> items) {
        m.put("balance", DocumentFormat.amount(books));
        m.put("balancePerBooks", DocumentFormat.amount(books));
        m.put("openItemsTotal", DocumentFormat.amount(open));
        m.put("difference", DocumentFormat.amount(diff));
        m.put("hasDifference", diff.signum() != 0);
        m.put("items", items.stream().map(i -> {
            var x = new LinkedHashMap<String, Object>();
            x.put("kind", i.kind().equals("VOUCHER") ? "Disbursement voucher" : "Invoice");
            x.put("dvNo", i.docNo());
            x.put("docNo", i.docNo());
            x.put("date", DocumentFormat.date(i.date()));
            x.put("dueDate", i.dueDate() == null ? "" : DocumentFormat.date(i.dueDate()));
            x.put("particulars", i.particulars() == null ? "" : i.particulars());
            x.put("amount", DocumentFormat.amount(i.amount()));
            return (Map<String, Object>) x;
        }).toList());
        m.put("hasItems", !items.isEmpty());
    }

    // --- the supplier's online copy (no sign-in; the token is the key) ---

    record OnlineLetter(String letterNo, String letterDate, String asOf, String supplierName, String supplierCode, String balance, String status,
            String replyResult, String repliedAt, boolean secondRequest, List<OpenItem> items, String openItemsTotal, String difference,
            boolean hasDifference, String replyInstructions) {
    }

    /** The letter of a private link, counting the view; null when the link is unknown or the letter was not sent yet. */
    @Transactional
    public OnlineLetter online(String token) {
        return online(token, true);
    }

    /** The letter of a private link; {@code countView} false when showing it again after a reply was posted. */
    @Transactional
    public OnlineLetter online(String token, boolean countView) {
        var id = byToken(token);
        if (id == null) {
            return null;
        }
        var l = load(id, true);
        if ("PREPARED".equals(l.status())) {
            return null; // the link works once the letter has gone out
        }
        if (countView) {
            jdbc.sql("UPDATE ap.confirmation_letter SET view_count = view_count + 1, last_viewed_at = :now WHERE id = :id").param("now", now())
                    .param("id", id).update();
        }
        return new OnlineLetter(l.letterNo(), DocumentFormat.longDate(l.letterDate()), DocumentFormat.longDate(l.asOf()), l.supplierName(), l.supplierCode(),
                DocumentFormat.amount(l.balanceBooks()), l.status(), l.replyResult(), l.repliedAt() == null ? null : DocumentFormat.dateTime(l.repliedAt()),
                l.requests() >= 2, l.items(), DocumentFormat.amount(l.openItemsTotal()), DocumentFormat.amount(l.difference()), l.difference().signum() != 0,
                REPLY_INSTRUCTIONS);
    }

    /** The supplier's reply through its private link. */
    @Transactional
    public void replyOnline(String token, ReplyInput in) {
        var id = byToken(token);
        if (id == null) {
            throw new Errors.NotFound("Letter");
        }
        var row = lockById(id);
        if ("PREPARED".equals(row.status())) {
            throw new Errors.NotFound("Letter"); // not sent yet: its link is not live
        }
        reply(row, in, "ONLINE", null, clock.now());
    }

    private Long byToken(String token) {
        if (token == null || !token.matches("^[A-Za-z0-9_-]{40,64}$")) {
            return null;
        }
        return jdbc.sql("SELECT id FROM ap.confirmation_letter WHERE token = :t").param("t", token).query(Long.class).optional().orElse(null);
    }

    // --- internals ---

    record LetterRow(long dbId, String letterNo, String status, String email, LocalDate letterDate, long rowVersion) {
    }

    /** Locks a letter for a change: the supplier must be visible to the user, and the row version, when given, current. */
    private LetterRow lock(UUID id, Long rowVersion) {
        var row = lockById(dbId(id));
        var supplier = jdbc.sql("SELECT s.public_id FROM ap.confirmation_letter c JOIN sup.supplier s ON s.id = c.supplier_id WHERE c.id = :id")
                .param("id", row.dbId()).query(UUID.class).single();
        suppliers.find(supplier).ifPresent(this::checkVisible);
        if (rowVersion != null && rowVersion != row.rowVersion()) {
            throw new Errors.Conflict("STALE", "The letter was changed since you opened it; open it again");
        }
        return row;
    }

    private LetterRow lockById(long id) {
        return jdbc.sql("SELECT id, letter_no, status, email, letter_date, row_version FROM ap.confirmation_letter WITH (UPDLOCK) WHERE id = :id")
                .param("id", id).query((rs, n) -> new LetterRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getObject(5, LocalDate.class), rs.getLong(6)))
                .optional().orElseThrow(() -> new Errors.NotFound("Confirmation letter"));
    }

    private long dbId(UUID id) {
        return jdbc.sql("SELECT id FROM ap.confirmation_letter WHERE public_id = :p").param("p", id).query(Long.class).optional()
                .orElseThrow(() -> new Errors.NotFound("Confirmation letter"));
    }

    private Letter load(long id) {
        return load(id, true);
    }

    private Letter load(long id, boolean withItems) {
        var secondDays = secondRequestDays(clock.today());
        var dueBefore = clock.now().minus(secondDays, ChronoUnit.DAYS);
        // the private link answers as the supplier: only those who send the letters see it
        var showLink = RequestContext.current().actorUserId() != null && access.can(MANAGE, AccessGuard.Scope.ANY);
        var l = jdbc.sql("""
                SELECT c.public_id, c.letter_no, c.batch_ref, s.public_id, c.supplier_code, c.supplier_name, c.email, c.letter_date, c.as_of, c.balance_books,
                       c.open_items_total, c.difference, c.status, c.email_status, c.email_attempts, c.email_error, c.email_simulated, c.sent_at, c.requests,
                       c.last_request_at, c.view_count, c.reply_result, c.reply_balance, c.reply_explanation, c.reply_reference, c.reply_name, c.reply_channel,
                       c.replied_at, c.reply_recorded_by, c.resolution_note, c.resolved_by, c.resolved_at, c.cancel_reason, c.prepared_by, c.prepared_at,
                       c.token, c.row_version
                FROM ap.confirmation_letter c JOIN sup.supplier s ON s.id = c.supplier_id WHERE c.id = :id""").param("id", id)
                .query((rs, n) -> {
                    var status = rs.getString(13);
                    var result = rs.getString(22);
                    var resolvedAt = instant(rs.getObject(32, LocalDateTime.class));
                    var register = "CANCELLED".equals(status) ? "CANCELLED" : "PREPARED".equals(status) ? "PREPARED" : result == null ? "OUTSTANDING"
                            : "AGREED".equals(result) ? "AGREED" : resolvedAt == null ? "DISPUTED" : "RESOLVED";
                    var lastRequest = instant(rs.getObject(20, LocalDateTime.class));
                    var books = ApLedgerReports.r(rs.getBigDecimal(10));
                    var replyBalance = rs.getBigDecimal(23) == null ? null : ApLedgerReports.r(rs.getBigDecimal(23));
                    var recordedBy = rs.getObject(29) == null ? null : rs.getLong(29);
                    return new Letter(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getObject(4, UUID.class), rs.getString(5), rs.getString(6),
                            rs.getString(7), rs.getObject(8, LocalDate.class), rs.getObject(9, LocalDate.class), books, ApLedgerReports.r(rs.getBigDecimal(11)),
                            ApLedgerReports.r(rs.getBigDecimal(12)), status, register, rs.getString(14), rs.getInt(15), rs.getString(16), rs.getBoolean(17),
                            instant(rs.getObject(18, LocalDateTime.class)), rs.getInt(19), lastRequest,
                            "OUTSTANDING".equals(register) && rs.getInt(19) == 1 && lastRequest != null && !lastRequest.isAfter(dueBefore), rs.getInt(21), result,
                            replyBalance, replyBalance == null ? null : ApLedgerReports.r(replyBalance.subtract(books)), rs.getString(24), rs.getString(25),
                            rs.getString(26), rs.getString(27), instant(rs.getObject(28, LocalDateTime.class)),
                            result == null ? null : recordedBy == null ? "The supplier, online" : userName(recordedBy), rs.getString(30),
                            rs.getObject(31) == null ? null : userName(rs.getLong(31)), resolvedAt, rs.getString(33), userName(rs.getLong(34)),
                            instant(rs.getObject(35, LocalDateTime.class)), showLink ? link(rs.getString(36)) : null, rs.getLong(37), List.of());
                }).single();
        if (!withItems) {
            return l;
        }
        var items = jdbc.sql("""
                SELECT kind, doc_no, doc_date, due_date, particulars, amount, path FROM ap.confirmation_item WHERE letter_id = :id ORDER BY line_no""")
                .param("id", id).query((rs, n) -> new OpenItem(rs.getString(1), rs.getString(2), rs.getObject(3, LocalDate.class),
                        rs.getObject(4, LocalDate.class), rs.getString(5), ApLedgerReports.r(rs.getBigDecimal(6)), rs.getString(7))).list();
        return new Letter(l.id(), l.letterNo(), l.batchRef(), l.supplierId(), l.supplierCode(), l.supplierName(), l.email(), l.letterDate(), l.asOf(),
                l.balanceBooks(), l.openItemsTotal(), l.difference(), l.status(), l.registerStatus(), l.emailStatus(), l.emailAttempts(), l.emailError(),
                l.emailSimulated(), l.sentAt(), l.requests(), l.lastRequestAt(), l.secondRequestDue(), l.viewCount(), l.replyResult(), l.replyBalance(),
                l.replyDifference(), l.replyExplanation(), l.replyReference(), l.replyName(), l.replyChannel(), l.repliedAt(), l.replyRecordedBy(),
                l.resolutionNote(), l.resolvedBy(), l.resolvedAt(), l.cancelReason(), l.preparedBy(), l.preparedAt(), l.onlineLink(), l.rowVersion(), items);
    }

    /** The private link of a letter; relative when the site's public address is not configured. */
    String link(String token) {
        return baseUrl + "/supplier-confirmation/" + token;
    }

    int secondRequestDays(LocalDate today) {
        try {
            return config.effective(SECOND_REQUEST_KEY, today).map(v -> Integer.parseInt(v.value().trim())).filter(d -> d > 0)
                    .orElse(DEFAULT_SECOND_REQUEST_DAYS);
        } catch (NumberFormatException e) {
            return DEFAULT_SECOND_REQUEST_DAYS;
        }
    }

    private boolean visible(SupplierDirectory.SupplierRef s) {
        return !s.claimant() || access.can(ApLedgerReports.CLAIMANT_READ, AccessGuard.Scope.ANY);
    }

    private void checkVisible(SupplierDirectory.SupplierRef s) {
        if (!visible(s)) {
            throw new Errors.NotFound("Supplier");
        }
    }

    private String displayName(SupplierDirectory.SupplierRef s) {
        return visible(s) ? s.name() : "(confidential payee)";
    }

    private LocalDate asOf(LocalDate asOf) {
        var today = clock.today();
        var d = asOf == null ? today : asOf;
        if (d.isAfter(today)) {
            throw new Errors.RuleViolation("FUTURE_DATE", "Confirm a balance as of today or an earlier date, e.g. the last month end");
        }
        return d;
    }

    private String userName(long id) {
        return users.find(id).map(UserDirectory.UserRef::displayName).orElse("User #" + id);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }

    private static SqlParameterValue dec(BigDecimal v) {
        return new SqlParameterValue(Types.DECIMAL, 4, v.setScale(4, RoundingMode.HALF_UP));
    }

    private static SqlParameterValue text(String v) {
        return new SqlParameterValue(Types.NVARCHAR, v);
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }

    private static String token() {
        var bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** A link as a QR code, a PNG data URI for the printed letter. */
    static String qr(String text) {
        try {
            var matrix = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0,
                    Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M, EncodeHintType.MARGIN, 2));
            int scale = 4;
            int n = matrix.getWidth();
            var image = new BufferedImage(n * scale, n * scale, BufferedImage.TYPE_BYTE_BINARY);
            for (int y = 0; y < n * scale; y++) {
                for (int x = 0; x < n * scale; x++) {
                    image.setRGB(x, y, matrix.get(x / scale, y / scale) ? 0x000000 : 0xFFFFFF);
                }
            }
            var out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (Exception e) {
            throw new IllegalStateException("QR code: " + e.getMessage(), e);
        }
    }
}

/** One attempt to e-mail one letter's link, in its own transaction; kept with the letter (attempts, error). */
@Component
class ConfirmationMailer {

    private static final Logger log = LoggerFactory.getLogger(ConfirmationMailer.class);
    private static final int MAX_ATTEMPTS = 5;

    private final JdbcClient jdbc;
    private final OutboundMail mail;
    private final BusinessClock clock;
    private final String baseUrl;

    ConfirmationMailer(JdbcClient jdbc, OutboundMail mail, BusinessClock clock, @Value("${fas.public-base-url:}") String baseUrl) {
        this.jdbc = jdbc;
        this.mail = mail;
        this.clock = clock;
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void attempt(long id) {
        var row = jdbc.sql("""
                SELECT letter_no, supplier_name, email, as_of, balance_books, token, email_status, email_attempts, requests, status
                FROM ap.confirmation_letter WITH (UPDLOCK) WHERE id = :id""").param("id", id)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getBigDecimal(5),
                        rs.getString(6), rs.getString(7), rs.getInt(8), rs.getInt(9), rs.getString(10)}).optional().orElse(null);
        if (row == null || !"PENDING".equals(row[6])) {
            return;
        }
        if (!"PREPARED".equals(row[9]) && !"SENT".equals(row[9])) { // answered or withdrawn meanwhile: nothing goes out
            jdbc.sql("UPDATE ap.confirmation_letter SET email_status = CASE WHEN sent_at IS NULL THEN 'NOT_SENT' ELSE 'SENT' END, row_version = row_version + 1 "
                    + "WHERE id = :id").param("id", id).update();
            return;
        }
        var now = LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
        if (baseUrl.isBlank()) {
            failed(id, "The site's public address is not set (fas.public-base-url), so the link cannot be e-mailed", true, now);
            return;
        }
        var second = (Integer) row[8] >= 2;
        var subject = (second ? "Second request: " : "") + "Confirmation of your balance with PCSO, letter " + row[0];
        var body = body(id, row, second);
        var r = mail.send((String) row[2], subject, body);
        if (r.sent()) {
            jdbc.sql("""
                    UPDATE ap.confirmation_letter SET email_status = 'SENT', email_attempts = email_attempts + 1, email_error = NULL, email_simulated = :sim,
                        status = CASE WHEN status = 'PREPARED' THEN 'SENT' ELSE status END, sent_at = COALESCE(sent_at, :now), row_version = row_version + 1
                    WHERE id = :id""").param("sim", r.simulated()).param("now", now).param("id", id).update();
        } else {
            // attempts are kept across requests; each request gets up to MAX_ATTEMPTS of them
            failed(id, r.error(), (Integer) row[7] + 1 >= MAX_ATTEMPTS * Math.max(1, (Integer) row[8]), now);
        }
    }

    /** The letter itself in the e-mail (TOR 14.3 "sent via e-mail"): balance, open items, difference and how to reply, then the link. */
    private String body(long id, Object[] row, boolean second) {
        var letter = jdbc.sql("SELECT open_items_total, difference, letter_date FROM ap.confirmation_letter WHERE id = :id").param("id", id)
                .query((rs, n) -> new Object[] {rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getObject(3, LocalDate.class)}).single();
        var items = jdbc.sql("SELECT kind, doc_no, doc_date, due_date, amount FROM ap.confirmation_item WHERE letter_id = :id ORDER BY line_no")
                .param("id", id).query((rs, n) -> "  " + ("VOUCHER".equals(rs.getString(1)) ? "Voucher " : "Invoice ") + rs.getString(2) + " of "
                        + DocumentFormat.date(rs.getObject(3, LocalDate.class)) + (rs.getObject(4) == null ? "" : ", due "
                        + DocumentFormat.date(rs.getObject(4, LocalDate.class))) + ": PHP " + DocumentFormat.amount(amount(rs.getBigDecimal(5)))).list();
        var sb = new StringBuilder();
        sb.append("Dear ").append(row[1]).append(",\n\n");
        if (second) {
            sb.append("SECOND REQUEST. We have not yet received your reply to our letter below.\n\n");
        }
        sb.append("Confirmation letter ").append(row[0]).append(", dated ").append(DocumentFormat.longDate((LocalDate) letter[2])).append("\n\n")
                .append("In connection with the audit of our accounts, the Philippine Charity Sweepstakes Office asks you to confirm the balance of your ")
                .append("account with us as of ").append(DocumentFormat.longDate((LocalDate) row[3])).append(", which according to our books is PHP ")
                .append(DocumentFormat.amount(amount((BigDecimal) row[4]))).append(".\n\n");
        if (items.isEmpty()) {
            sb.append("No unpaid voucher or invoice makes up this balance.\n");
        } else {
            sb.append("It is made up of these open items:\n").append(String.join("\n", items)).append("\n")
                    .append("  Total open items: PHP ").append(DocumentFormat.amount(amount((BigDecimal) letter[0]))).append("\n");
        }
        if (((BigDecimal) letter[1]).signum() != 0) {
            sb.append("  Other entries in our books (reconciling difference): PHP ").append(DocumentFormat.amount(amount((BigDecimal) letter[1]))).append("\n");
        }
        sb.append("\n").append(SupplierConfirmations.REPLY_INSTRUCTIONS).append("\n\nOpen the letter and reply here:\n").append(baseUrl)
                .append("/supplier-confirmation/").append(row[5]).append("\n\nThis is not a request for payment. Keep this link to yourself: whoever has ")
                .append("it can open the letter and reply.\n\nPCSO Accounting Department");
        return sb.toString();
    }

    private static BigDecimal amount(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    private void failed(long id, String error, boolean giveUp, LocalDateTime now) {
        jdbc.sql("""
                UPDATE ap.confirmation_letter SET email_status = :st, email_attempts = email_attempts + 1, email_error = :err,
                    row_version = row_version + 1 WHERE id = :id""").param("st", giveUp ? "FAILED" : "PENDING")
                .param("err", new SqlParameterValue(Types.NVARCHAR, error == null ? null : error.substring(0, Math.min(error.length(), 1000))))
                .param("id", id).update();
    }
}

/** Sends the second requests due each morning, and retries e-mails that did not go out (TOR 14.3). */
@Component
class SupplierConfirmationJobs {

    private static final Logger log = LoggerFactory.getLogger(SupplierConfirmationJobs.class);

    private final SupplierConfirmations confirmations;
    private final boolean enabled;

    SupplierConfirmationJobs(SupplierConfirmations confirmations, @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.confirmations = confirmations;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${fas.ap.confirmation-second-request-cron:0 0 7 * * *}", zone = "Asia/Manila")
    void secondRequests() {
        if (!enabled) {
            return;
        }
        RequestContext.set(RequestContext.system("ap-confirmation-second-requests"));
        try {
            var n = confirmations.secondRequests();
            if (n > 0) {
                log.info("Sent second requests for {} supplier confirmation letter(s)", n);
            }
        } catch (RuntimeException e) {
            log.warn("Second requests of confirmation letters not sent: {}", e.getMessage());
        } finally {
            RequestContext.clear();
        }
    }

    @Scheduled(fixedDelayString = "${fas.ap.confirmation-mail-interval:PT5M}")
    void retry() {
        if (!enabled) {
            return;
        }
        RequestContext.set(RequestContext.system("ap-confirmation-mail"));
        try {
            confirmations.retryDue();
        } catch (RuntimeException e) {
            log.warn("Confirmation letters not e-mailed: {}", e.getMessage());
        } finally {
            RequestContext.clear();
        }
    }
}

/** Disputed confirmation balances to follow up (TOR 14.3). */
@org.springframework.context.annotation.Configuration
class SupplierConfirmationAlerts {

    @org.springframework.context.annotation.Bean
    AlertSource apConfirmationDifferencesAlert(SupplierConfirmations confirmations) {
        return AlertSource.of("AP_CONFIRMATION_DIFFERENCE", "Supplier confirmations with a disputed balance",
                "supplier confirmation letters whose reply gives another balance, not yet resolved", SupplierConfirmations.MANAGE, null,
                (today, days) -> confirmations.openDifferences());
    }
}
