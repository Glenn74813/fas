package ph.gov.pcso.fas.billing.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.notifications.OutboundMail;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Statements of account e-mailed to customers (TOR 16.2, 16.3; CL-079): the same selection as on screen and in print,
 * one e-mail per customer to the address on record (or, for one customer, an address given). The e-mail states the
 * period's figures, the unpaid bills, the aging and how to pay; each one is kept with its outcome.
 */
@Service
class AccountStatementMail {

    private static final String EMAIL = "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$";

    private final AccountStatements statements;
    private final OutboundMail mail;
    private final BillSettings settings;
    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ph.gov.pcso.fas.systemconfiguration.ConfigLookup config;
    private final com.fasterxml.jackson.databind.ObjectMapper json;
    private final boolean scheduling;

    AccountStatementMail(AccountStatements statements, OutboundMail mail, BillSettings settings, JdbcClient jdbc, AccessGuard access, CurrentUser currentUser,
            BusinessClock clock, AuditTrail audit, ph.gov.pcso.fas.systemconfiguration.ConfigLookup config, com.fasterxml.jackson.databind.ObjectMapper json,
            @org.springframework.beans.factory.annotation.Value("${fas.scheduling.enabled:true}") boolean scheduling) {
        this.config = config;
        this.json = json;
        this.scheduling = scheduling;
        this.statements = statements;
        this.mail = mail;
        this.settings = settings;
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    /** The outcome for one customer: SENT, FAILED (the mail service refused it) or SKIPPED (no address on record). */
    record MailResult(UUID customerId, String customerNo, String customerName, String email, String status, boolean simulated, String error,
            BigDecimal closingBalance) {
    }

    record MailRun(int sent, int failed, int skipped, List<MailResult> results) {
    }

    /** An e-mail sent earlier. */
    record SentMail(UUID id, String customerNo, String customerName, String email, LocalDate from, LocalDate asOf, BigDecimal closingBalance,
            BigDecimal overdue, String status, boolean simulated, String error, String sentBy, Instant sentAt) {
    }

    static final String MONTHLY_KEY = "bill.statement-email-monthly";

    /** The monthly run's rule: on {@code dayOfMonth}, last month's statement to each customer with at least {@code minBalance}. */
    record Monthly(Boolean enabled, Integer dayOfMonth, Boolean delinquentOnly, BigDecimal minBalance) {
    }

    static Monthly parseMonthly(String value, com.fasterxml.jackson.databind.ObjectMapper json) {
        Monthly m;
        try {
            m = json.readValue(value, Monthly.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON object {\"enabled\": true, \"dayOfMonth\": 5, \"delinquentOnly\": false, \"minBalance\": 0.01}");
        }
        if (m == null || m.enabled() == null || m.dayOfMonth() == null || m.dayOfMonth() < 1 || m.dayOfMonth() > 28) {
            throw new IllegalArgumentException("enabled is true or false, and dayOfMonth is from 1 to 28 (every month has it)");
        }
        if (m.minBalance() != null && m.minBalance().signum() < 0) {
            throw new IllegalArgumentException("minBalance is zero or more");
        }
        return m;
    }

    /**
     * The monthly run (CL-079): on the day set, last month's statement (consolidated under each customer) to every
     * customer with an e-mail address on record and at least the minimum balance; once a month, kept as automatic.
     * Returns how many were sent, or -1 when it is not the day or the run is off.
     */
    @Transactional
    public int monthly(LocalDate today) {
        var rule = config.effective(MONTHLY_KEY, today).map(v -> parseMonthly(v.value(), json)).orElse(null);
        if (rule == null || !rule.enabled() || today.getDayOfMonth() != rule.dayOfMonth()) {
            return -1;
        }
        var asOf = today.withDayOfMonth(1).minusDays(1);
        var done = jdbc.sql("SELECT COUNT(*) FROM bill.statement_mail WHERE automatic = 1 AND as_of = :a").param("a", asOf).query(Long.class).single();
        if (done > 0) {
            return 0;
        }
        var q = new AccountStatements.Query(null, null, null, null, null, Boolean.TRUE.equals(rule.delinquentOnly()), null, asOf.withDayOfMonth(1), asOf,
                true);
        var min = rule.minBalance() == null ? new BigDecimal("0.01") : rule.minBalance();
        var list = statements.compute(q).stream().filter(st -> st.closingBalance().compareTo(min) >= 0).toList();
        return deliver(list, q, null, null, true).sent();
    }

    @org.springframework.scheduling.annotation.Scheduled(cron = "${fas.billing.statement-mail-cron:0 30 6 * * *}", zone = "Asia/Manila")
    void scheduled() {
        if (!scheduling) {
            return;
        }
        ph.gov.pcso.fas.shared.context.RequestContext.set(ph.gov.pcso.fas.shared.context.RequestContext.system("billing-statements-monthly"));
        try {
            monthly(clock.today());
        } finally {
            ph.gov.pcso.fas.shared.context.RequestContext.clear();
        }
    }

    @Transactional
    public MailRun send(AccountStatements.Query q, String address) {
        if (access.scopeOf(Bill.CREATE).isEmpty()) {
            access.requireAny(Bill.PAYMENT);
        }
        var to = address == null || address.isBlank() ? null : address.trim();
        if (to != null && q.customerId() == null) {
            throw new Errors.RuleViolation("ONE_CUSTOMER", "An address can be given only when e-mailing one customer's statement");
        }
        if (to != null && (!to.matches(EMAIL) || to.length() > 254)) {
            throw new Errors.RuleViolation("INVALID_EMAIL", "Not an e-mail address: " + to);
        }
        return deliver(statements.statements(q), q, to, currentUser.requireId(), false);
    }

    /** Sends the statements given; {@code by} is null for the monthly run. */
    private MailRun deliver(List<AccountStatements.Statement> list, AccountStatements.Query q, String to, Long by, boolean automatic) {
        var seller = settings.seller(q.asOf() == null ? clock.today() : q.asOf()).map(BillSettings.Seller::name).filter(n -> !n.isBlank()).orElse("PCSO");
        var results = new ArrayList<MailResult>();
        int sent = 0, failed = 0, skipped = 0;
        for (var st : list) {
            var row = jdbc.sql("SELECT id, email FROM bill.customer WHERE public_id = :p").param("p", st.customerId())
                    .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).single();
            var email = to != null ? to : row[1] == null || ((String) row[1]).isBlank() ? null : ((String) row[1]).trim();
            if (email == null || !email.matches(EMAIL)) {
                skipped++;
                results.add(new MailResult(st.customerId(), st.customerNo(), st.customerName(), email, "SKIPPED", false,
                        email == null ? "No e-mail address on record" : "The address on record is not valid", st.closingBalance()));
                continue;
            }
            var r = mail.send(email, "Statement of account " + st.customerNo() + " as of " + DocumentFormat.date(st.asOf()), body(seller, st));
            var status = r.sent() ? "SENT" : "FAILED";
            if (r.sent()) {
                sent++;
            } else {
                failed++;
            }
            jdbc.sql("""
                    INSERT INTO bill.statement_mail (public_id, customer_id, period_from, as_of, consolidated, email, closing_balance, overdue, status, simulated,
                        error, sent_by, sent_at, automatic)
                    VALUES (:id, :c, :f, :a, :cons, :e, :cb, :o, :s, :sim, :err, :by, :at, :auto)""").param("id", UUID.randomUUID()).param("c", (Long) row[0])
                    .param("f", st.from()).param("a", st.asOf()).param("cons", !st.accounts().isEmpty()).param("e", email).param("cb", st.closingBalance())
                    .param("o", st.overdue()).param("s", status).param("sim", r.simulated()).param("err", r.error() == null ? null : cut(r.error(), 1000))
                    .param("by", by).param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).param("auto", automatic).update();
            results.add(new MailResult(st.customerId(), st.customerNo(), st.customerName(), email, status, r.simulated(), r.error(), st.closingBalance()));
        }
        audit.record(AuditEntry.of(Bill.MODULE, "statements", automatic ? "STATEMENTS_EMAILED_MONTHLY" : "STATEMENTS_EMAILED")
                .after(Map.of("sent", sent, "failed", failed, "skipped", skipped, "asOf", String.valueOf(q.asOf()))).build());
        return new MailRun(sent, failed, skipped, results);
    }

    @Transactional(readOnly = true)
    public List<SentMail> sent(UUID customerId) {
        // a mail has no office: its statement covered the sender's offices, so a branch user sees the mails they sent (Inc 165)
        var all = access.requireAny(Bill.READ).everything();
        var params = new java.util.HashMap<String, Object>();
        var where = new ArrayList<String>();
        if (customerId != null) {
            where.add("c.public_id = :c");
            params.put("c", customerId);
        }
        if (!all) {
            where.add("m.sent_by = :me");
            params.put("me", currentUser.requireId());
        }
        return jdbc.sql("""
                SELECT TOP 200 m.public_id, c.customer_no, c.name, m.email, m.period_from, m.as_of, m.closing_balance, m.overdue, m.status, m.simulated,
                    m.error, u.display_name, m.sent_at
                FROM bill.statement_mail m JOIN bill.customer c ON c.id = m.customer_id LEFT JOIN iam.fas_user u ON u.id = m.sent_by
                """ + (where.isEmpty() ? "" : "WHERE " + String.join(" AND ", where) + " ") + "ORDER BY m.sent_at DESC, m.id DESC")
                .params(params)
                .query((rs, n) -> new SentMail(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getObject(5, LocalDate.class), rs.getObject(6, LocalDate.class), rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getString(9),
                        rs.getBoolean(10), rs.getString(11), rs.getString(12) == null ? "Monthly run" : rs.getString(12),
                        rs.getObject(13, LocalDateTime.class).toInstant(ZoneOffset.UTC)))
                .list();
    }

    /** The e-mail's text: the period's figures, the accounts of a consolidated statement, the unpaid bills, the aging and how to pay. */
    static String body(String seller, AccountStatements.Statement st) {
        var b = new StringBuilder();
        b.append("Dear ").append(st.customerName()).append(",\n\n");
        b.append("This is your statement of account with ").append(seller).append(" (customer no. ").append(st.customerNo()).append(") for ")
                .append(DocumentFormat.date(st.from())).append(" to ").append(DocumentFormat.date(st.asOf())).append(".\n\n");
        b.append(line("Balance brought forward", st.openingBalance()));
        b.append(line("Charges in the period", st.totalCharges()));
        b.append(line("Payments and credits", st.totalCredits()));
        b.append(line("BALANCE AS OF " + DocumentFormat.date(st.asOf()), st.closingBalance()));
        b.append(line("of which overdue", st.overdue()));
        if (!st.accounts().isEmpty()) {
            b.append("\nBy account:\n");
            for (var a : st.accounts()) {
                b.append("  ").append(a.customerNo()).append(" ").append(a.name()).append(": ").append(DocumentFormat.amount(a.balance()))
                        .append(a.overdue().signum() > 0 ? " (overdue " + DocumentFormat.amount(a.overdue()) + ")" : "").append('\n');
            }
        }
        if (!st.openBills().isEmpty()) {
            b.append("\nUnpaid bills:\n");
            for (var o : st.openBills()) {
                b.append("  ").append(o.billNo()).append(" dated ").append(DocumentFormat.date(o.billDate())).append(", due ")
                        .append(DocumentFormat.date(o.dueDate())).append(": ").append(DocumentFormat.amount(o.balance()))
                        .append(o.daysOverdue() > 0 ? " (" + o.daysOverdue() + " days overdue)" : "").append('\n');
            }
        }
        var ag = st.aging();
        b.append("\nAging: current ").append(DocumentFormat.amount(ag.current())).append(" · 1-30 days ").append(DocumentFormat.amount(ag.days1to30()))
                .append(" · 31-60 days ").append(DocumentFormat.amount(ag.days31to60())).append(" · 61-90 days ").append(DocumentFormat.amount(ag.days61to90()))
                .append(" · over 90 days ").append(DocumentFormat.amount(ag.over90())).append('\n');
        if (st.collectionInstructions() != null && !st.collectionInstructions().isBlank()) {
            b.append("\nHow to pay:\n").append(st.collectionInstructions().strip()).append('\n');
        }
        b.append("\nIf this statement does not agree with your records, please reply to this e-mail with the details. Payments made after ")
                .append(DocumentFormat.date(st.asOf())).append(" are not shown. A statement of account is not an invoice or official receipt.\n");
        return b.toString();
    }

    private static String line(String label, BigDecimal v) {
        return String.format("  %-34s %18s%n", label, DocumentFormat.amount(v == null ? BigDecimal.ZERO : v));
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}

/** Checks the monthly statement e-mail rule when proposed and at approval. */
@org.springframework.stereotype.Component
class StatementMailConfigValidator implements ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator {

    private final com.fasterxml.jackson.databind.ObjectMapper json;

    StatementMailConfigValidator(com.fasterxml.jackson.databind.ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return AccountStatementMail.MONTHLY_KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            AccountStatementMail.parseMonthly(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}
