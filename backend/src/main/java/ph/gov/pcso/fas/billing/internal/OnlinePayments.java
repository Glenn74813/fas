package ph.gov.pcso.fas.billing.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.billing.PaymentGateway;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.SecurityEvents;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Online payment of bills (MP 14-01 to 14-04; TOR 26.1.3). The billing officer creates a payment link for a bill's
 * balance; the customer pays on the gateway's hosted page. A payment is recorded against the bill only when the
 * gateway's own status, asked server to server, says it is paid for the right amount: after a callback whose
 * signature checks out, or when the reconciliation job asks about links still pending. Each gateway reference is
 * recorded once, however many callbacks arrive (idempotent). Amounts that differ are held as MISMATCH for a person.
 */
@Service
class OnlinePayments {

    private static final Logger log = LoggerFactory.getLogger(OnlinePayments.class);

    private final List<PaymentGateway> gateways;
    private final JdbcClient jdbc;
    private final BillingStatementRepository bills;
    private final CustomerRepository customers;
    private final PaymentService payments;
    private final OrgDirectory org;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final SecurityEvents security;
    private final TransactionTemplate tx;
    private final TransactionTemplate recording;
    private final boolean enabled;

    OnlinePayments(List<PaymentGateway> gateways, JdbcClient jdbc, BillingStatementRepository bills, CustomerRepository customers, PaymentService payments,
            OrgDirectory org, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            org.springframework.beans.factory.ObjectProvider<SecurityEvents> security, PlatformTransactionManager txm,
            @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.gateways = gateways;
        this.jdbc = jdbc;
        this.bills = bills;
        this.customers = customers;
        this.payments = payments;
        this.org = org;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.security = security.getIfAvailable(() -> SecurityEvents.NONE);
        this.tx = new TransactionTemplate(txm);
        this.recording = new TransactionTemplate(txm);
        this.recording.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.enabled = enabled;
    }

    record GatewayView(String code, String name) {
    }

    record IntentView(UUID id, String billNo, String gateway, BigDecimal amount, String status, String providerRef, String checkoutUrl, Instant expiresAt,
            Instant createdAt, Instant paidAt, BigDecimal paidAmount, UUID paymentId, String failureReason, Instant refundedAt) {
    }

    @Transactional(readOnly = true)
    public List<GatewayView> gateways() {
        access.require(Bill.READ);
        return gateways.stream().map(g -> new GatewayView(g.code(), g.name())).toList();
    }

    /** A payment link for the bill's open balance. */
    @Transactional
    public IntentView create(UUID billId, String gatewayCode) {
        access.require(Bill.PAYMENT);
        var gw = gateway(gatewayCode);
        var bill = bills.findByPublicId(billId).orElseThrow(() -> new Errors.NotFound("Bill"));
        if (!bill.open() || bill.balance().signum() <= 0) {
            throw new Errors.RuleViolation("BILL_NOT_PAYABLE", "Bill " + bill.getBillNo() + " has no open balance");
        }
        var amount = bill.balance().setScale(2, RoundingMode.HALF_UP);
        var id = UUID.randomUUID();
        var checkout = gw.checkout(new PaymentGateway.CheckoutRequest(id.toString(), amount, "PHP", "PCSO bill " + bill.getBillNo()));
        jdbc.sql("""
                INSERT INTO bill.payment_intent (public_id, bill_id, gateway, amount, status, provider_ref, checkout_url, expires_at, created_by, created_at, row_version)
                VALUES (:id, :b, :g, :a, 'PENDING', :ref, :url, :exp, :by, :at, 0)""").param("id", id).param("b", bill.getId()).param("g", gw.code())
                .param("a", amount).param("ref", checkout.providerRef()).param("url", checkout.checkoutUrl())
                .param("exp", checkout.expiresAt() == null ? null : utc(checkout.expiresAt())).param("by", currentUser.requireId()).param("at", utc(clock.now()))
                .update();
        audit.record(AuditEntry.of(Bill.MODULE, "online-payments", "PAYMENT_LINK_CREATED").object("PaymentIntent", id).transactionRef(bill.getBillNo())
                .after(Map.of("gateway", gw.code(), "amount", amount.toPlainString(), "providerRef", checkout.providerRef())).build());
        return view(id).orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<IntentView> forBill(UUID billId) {
        access.require(Bill.READ);
        var bill = bills.findByPublicId(billId).orElseThrow(() -> new Errors.NotFound("Bill"));
        return jdbc.sql("SELECT public_id FROM bill.payment_intent WHERE bill_id = :b ORDER BY created_at DESC").param("b", bill.getId()).query(UUID.class)
                .list().stream().map(this::view).flatMap(Optional::stream).toList();
    }

    /** Links that need a person: paid for a different amount, or any whose gateway status could not be matched. */
    @Transactional(readOnly = true)
    public List<IntentView> exceptions() {
        access.require(Bill.READ);
        return jdbc.sql("SELECT public_id FROM bill.payment_intent WHERE status = 'MISMATCH' ORDER BY created_at").query(UUID.class).list().stream()
                .map(this::view).flatMap(Optional::stream).toList();
    }

    /**
     * The gateway's notification (no user session: the signature is the proof). The reference it names is then asked
     * about server to server, and only that answer is acted on. Returns false when the callback is not genuine.
     */
    public boolean callback(String gatewayCode, Map<String, String> headers, String body) {
        var gw = gateways.stream().filter(g -> g.code().equalsIgnoreCase(gatewayCode)).findFirst().orElse(null);
        var ref = gw == null ? null : gw.verifiedReference(headers, body);
        if (ref == null) {
            security.signal(SecurityEvents.Kind.SIGN_IN_FAILED, "Payment callback refused (" + gatewayCode + ")");
            return false;
        }
        var id = jdbc.sql("SELECT public_id FROM bill.payment_intent WHERE gateway = :g AND provider_ref = :r").param("g", gw.code()).param("r", ref)
                .query(UUID.class).optional();
        id.ifPresent(this::settle);
        return true;
    }

    /** Asks the gateway about one link and records what it says (idempotent). */
    void settle(UUID intentId) {
        tx.executeWithoutResult(s -> {
            var row = jdbc.sql("""
                    SELECT i.id, i.gateway, i.provider_ref, i.amount, i.status, i.created_by, b.public_id
                    FROM bill.payment_intent i WITH (UPDLOCK) JOIN bill.billing_statement b ON b.id = i.bill_id WHERE i.public_id = :id""")
                    .param("id", intentId).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getString(5),
                            rs.getLong(6), rs.getObject(7, UUID.class)}).optional().orElse(null);
            if (row == null || !"PENDING".equals(row[4])) {
                return; // already settled: a repeated callback changes nothing
            }
            var gw = gateway((String) row[1]);
            var st = gw.status((String) row[2]);
            var now = clock.now();
            switch (st.state()) {
                case PENDING -> jdbc.sql("UPDATE bill.payment_intent SET last_checked_at = :t WHERE id = :id").param("t", utc(now)).param("id", row[0]).update();
                case FAILED, EXPIRED -> {
                    jdbc.sql("UPDATE bill.payment_intent SET status = :s, failure_reason = :r, last_checked_at = :t, row_version = row_version + 1 WHERE id = :id")
                            .param("s", st.state().name()).param("r", st.detail()).param("t", utc(now)).param("id", row[0]).update();
                    audit.record(AuditEntry.of(Bill.MODULE, "online-payments", "PAYMENT_LINK_" + st.state().name()).object("PaymentIntent", intentId).build());
                }
                case PAID, REFUNDED -> {
                    var expected = (BigDecimal) row[3];
                    if (st.amount() == null || st.amount().compareTo(expected) != 0) {
                        jdbc.sql("UPDATE bill.payment_intent SET status = 'MISMATCH', paid_amount = :a, failure_reason = :r, last_checked_at = :t, "
                                + "row_version = row_version + 1 WHERE id = :id").param("a", st.amount()).param("r", "The gateway reports "
                                        + (st.amount() == null ? "no amount" : st.amount().toPlainString()) + " for " + expected.toPlainString())
                                .param("t", utc(now)).param("id", row[0]).update();
                        audit.record(AuditEntry.of(Bill.MODULE, "online-payments", "PAYMENT_AMOUNT_MISMATCH").object("PaymentIntent", intentId)
                                .severity(AuditEntry.Severity.MEDIUM).alert().build());
                        return;
                    }
                    UUID paymentId;
                    try {
                        paymentId = recordPayment((long) row[5], (UUID) row[6], expected, (String) row[2], gw.code());
                    } catch (Errors.RuleViolation e) {
                        // paid at the gateway but not recordable here (e.g. no approved payment order): a person must act
                        jdbc.sql("UPDATE bill.payment_intent SET status = 'MISMATCH', paid_amount = :a, failure_reason = :r, last_checked_at = :t, "
                                + "row_version = row_version + 1 WHERE id = :id").param("a", st.amount()).param("r", "Paid at the gateway but not recorded: "
                                        + e.getMessage()).param("t", utc(now)).param("id", row[0]).update();
                        audit.record(AuditEntry.of(Bill.MODULE, "online-payments", "ONLINE_PAYMENT_NOT_RECORDED").object("PaymentIntent", intentId)
                                .severity(AuditEntry.Severity.MEDIUM).alert().reason(e.getMessage()).build());
                        return;
                    }
                    jdbc.sql("UPDATE bill.payment_intent SET status = 'PAID', paid_at = :p, paid_amount = :a, payment_id = :pid, last_checked_at = :t, "
                            + "row_version = row_version + 1 WHERE id = :id").param("p", utc(st.paidAt() == null ? now : st.paidAt())).param("a", st.amount())
                            .param("pid", paymentId).param("t", utc(now)).param("id", row[0]).update();
                    audit.record(AuditEntry.of(Bill.MODULE, "online-payments", "ONLINE_PAYMENT_CONFIRMED").object("PaymentIntent", intentId)
                            .after(Map.of("providerRef", row[2], "amount", expected.toPlainString(), "payment", paymentId.toString())).build());
                }
            }
        });
    }

    /** Records the confirmed payment as the person who created the link, with the gateway reference. */
    private UUID recordPayment(long creator, UUID billId, BigDecimal amount, String providerRef, String gateway) {
        var bill = bills.findByPublicId(billId).orElseThrow();
        var customer = customers.findById(bill.getCustomerId()).orElseThrow();
        var unit = org.unit(bill.getOrgUnitId()).orElseThrow();
        var previous = RequestContext.current();
        RequestContext.set(previous.withActor(creator, null, "online payment"));
        try {
            // its own transaction: if it is refused, the link is still marked for a person
            return recording.execute(s -> payments.record(new PaymentService.PaymentInput(customer.getPublicId(), clock.today(), "ONLINE",
                    gateway + " " + providerRef, amount, bill.getFundCode(), unit.publicId(), List.of(billId), null, null)).id());
        } finally {
            RequestContext.set(previous);
        }
    }

    /** Refunds a paid link through the gateway; the recorded payment then goes for voiding through its usual approval. */
    @Transactional
    public IntentView refund(UUID intentId, String reason) {
        access.require(Bill.PAYMENT);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason for the refund");
        }
        var row = jdbc.sql("SELECT gateway, provider_ref, status, payment_id FROM bill.payment_intent WITH (UPDLOCK) WHERE public_id = :id").param("id", intentId)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getObject(4, UUID.class)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Payment link"));
        if (!"PAID".equals(row[2])) {
            throw new Errors.Conflict("NOT_PAID", "Only a paid online payment is refunded");
        }
        var st = gateway((String) row[0]).refund((String) row[1], reason.trim());
        if (st.state() != PaymentGateway.State.REFUNDED) {
            throw new Errors.RuleViolation("REFUND_REFUSED", "The gateway did not refund the payment" + (st.detail() == null ? "" : ": " + st.detail()));
        }
        jdbc.sql("UPDATE bill.payment_intent SET status = 'REFUNDED', refunded_at = :t, refund_reason = :r, row_version = row_version + 1 WHERE public_id = :id")
                .param("t", utc(clock.now())).param("r", reason.trim()).param("id", intentId).update();
        payments.requestVoid((UUID) row[3], "Refunded through the gateway: " + reason.trim());
        audit.record(AuditEntry.of(Bill.MODULE, "online-payments", "ONLINE_PAYMENT_REFUNDED").object("PaymentIntent", intentId).reason(reason)
                .severity(AuditEntry.Severity.MEDIUM).build());
        return view(intentId).orElseThrow();
    }

    /** Reconciliation (MP 14-02): asks about every link still pending; a link past its expiry is closed by the gateway's answer. */
    int reconcile() {
        var pending = jdbc.sql("SELECT public_id FROM bill.payment_intent WHERE status = 'PENDING' ORDER BY created_at").query(UUID.class).list();
        for (var id : pending) {
            try {
                settle(id);
            } catch (RuntimeException e) {
                log.warn("Reconciling payment link {} failed", id, e);
            }
        }
        return pending.size();
    }

    @Scheduled(fixedDelayString = "${fas.payments.reconcile-interval:PT5M}", initialDelayString = "PT2M")
    void scheduled() {
        if (!enabled || gateways.isEmpty()) {
            return;
        }
        RequestContext.set(RequestContext.system("payment-reconciliation"));
        try {
            reconcile();
        } finally {
            RequestContext.clear();
        }
    }

    private PaymentGateway gateway(String code) {
        return gateways.stream().filter(g -> g.code().equalsIgnoreCase(code == null ? "" : code)).findFirst()
                .orElseThrow(() -> new Errors.RuleViolation("NO_GATEWAY", "No payment gateway " + code + " is set up"));
    }

    private Optional<IntentView> view(UUID id) {
        return jdbc.sql("""
                SELECT i.public_id, b.bill_no, i.gateway, i.amount, i.status, i.provider_ref, i.checkout_url, i.expires_at, i.created_at, i.paid_at, i.paid_amount,
                    i.payment_id, i.failure_reason, i.refunded_at
                FROM bill.payment_intent i JOIN bill.billing_statement b ON b.id = i.bill_id WHERE i.public_id = :id""").param("id", id)
                .query((rs, n) -> new IntentView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getBigDecimal(4).setScale(2, RoundingMode.HALF_UP),
                        rs.getString(5), rs.getString(6), rs.getString(7), inst(rs.getObject(8, LocalDateTime.class)), inst(rs.getObject(9, LocalDateTime.class)),
                        inst(rs.getObject(10, LocalDateTime.class)), rs.getBigDecimal(11), rs.getObject(12, UUID.class), rs.getString(13),
                        inst(rs.getObject(14, LocalDateTime.class)))).optional();
    }

    private static Instant inst(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }
}
