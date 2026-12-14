package ph.gov.pcso.fas.billing.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.billing.OnlinePaymentRecords;
import ph.gov.pcso.fas.billing.PaymentGateway;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.SecurityEvents;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Online payment of bills (MP 14-01 to 14-04; TOR 26.1.3). The billing officer creates a payment link for a bill's
 * balance; the customer pays on the gateway's hosted page. A payment is recorded against the bill only when the
 * gateway's own status, asked server to server, says it is paid for the right amount: after a callback whose
 * signature checks out, or when the reconciliation job asks about links still pending. Each gateway reference is
 * recorded once, however many callbacks arrive (idempotent). Amounts that differ are held as MISMATCH for a person.
 *
 * <p>Payment security (TOR 1.21; BSP Circular 808 and 982 IT risk management; PCI DSS): card data never reaches the
 * FAS (hosted page; only the gateway's reference is kept); a callback is accepted only from the gateway's allowed
 * addresses, with a valid signature over its timestamp, nonce and body, sent within the replay window, and with a
 * nonce never seen before; every refusal is kept and raised as an alert. A refund, and the resolution of a mismatched
 * or reversed payment (accept the amount, refund, write off, void), is requested by one person and carried out only
 * when another approves it ({@value #REFUND_WORKFLOW}, {@value #RESOLUTION_WORKFLOW}). The polling job also asks the
 * gateway again about paid links, so chargebacks and reversals are found.
 */
@Service
class OnlinePayments implements OnlinePaymentRecords {

    static final String REFUND_WORKFLOW = "BILL_REFUND";
    static final String RESOLUTION_WORKFLOW = "BILL_GATEWAY_RESOLUTION";
    /** How far back paid links are asked about again for chargebacks and reversals. */
    static final int REVERSAL_WATCH_DAYS = 180;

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
    private final ph.gov.pcso.fas.shared.security.UserDirectory users;
    private final TransactionTemplate recording;
    private final boolean enabled;
    private final WorkflowApi workflow;
    private final Environment env;
    private final java.time.Duration replayWindow;

    OnlinePayments(List<PaymentGateway> gateways, JdbcClient jdbc, BillingStatementRepository bills, CustomerRepository customers, PaymentService payments,
            OrgDirectory org, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            org.springframework.beans.factory.ObjectProvider<SecurityEvents> security, PlatformTransactionManager txm,
            @Value("${fas.scheduling.enabled:true}") boolean enabled, WorkflowApi workflow, Environment env,
            @Value("${fas.payments.callbacks.replay-window:PT5M}") java.time.Duration replayWindow,
            ph.gov.pcso.fas.shared.security.UserDirectory users) {
        this.users = users;
        this.workflow = workflow;
        this.env = env;
        this.replayWindow = replayWindow;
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

    /**
     * @param pendingAction a refund or resolution waiting for approval (REFUND, ACCEPT, WRITE_OFF, VOID), with its reason
     * @param resolution how a mismatched or reversed payment was resolved
     */
    record IntentView(UUID id, String billNo, String gateway, BigDecimal amount, String status, String providerRef, String checkoutUrl, Instant expiresAt,
            Instant createdAt, Instant paidAt, BigDecimal paidAmount, UUID paymentId, String failureReason, Instant refundedAt, LocalDate settledOn,
            BigDecimal settledFee, BigDecimal settledNet, Instant reversedAt, String resolution, String pendingAction, String pendingReason,
            String pendingBy, Instant pendingAt) {
    }

    /** A refund or resolution request and its outcome. */
    record ActionView(UUID id, UUID intentId, String billNo, String providerRef, String action, String reason, BigDecimal amount, String status,
            String requestedBy, Instant requestedAt, String decidedBy, Instant decidedAt, String decisionReason, String outcome) {
    }

    /** A callback the FAS refused. */
    record RejectionView(UUID id, String gateway, String remoteAddress, String reasonCode, String reason, Instant receivedAt) {
    }

    @Transactional(readOnly = true)
    public List<GatewayView> gateways() {
        access.requireAny(Bill.READ);
        return gateways.stream().map(g -> new GatewayView(g.code(), g.name())).toList();
    }

    /** A payment link for the bill's open balance. */
    @Transactional
    public IntentView create(UUID billId, String gatewayCode) {
        access.requireAny(Bill.PAYMENT);
        var gw = gateway(gatewayCode);
        var bill = bills.findByPublicId(billId).orElseThrow(() -> new Errors.NotFound("Bill"));
        access.requireRecord(Bill.PAYMENT, bill.getOrgUnitId(), bill.getFundCode(), "Bill");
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
        access.requireAny(Bill.READ);
        var bill = bills.findByPublicId(billId).orElseThrow(() -> new Errors.NotFound("Bill"));
        access.requireRecord(Bill.READ, bill.getOrgUnitId(), bill.getFundCode(), "Bill");
        return jdbc.sql("SELECT public_id FROM bill.payment_intent WHERE bill_id = :b ORDER BY created_at DESC").param("b", bill.getId()).query(UUID.class)
                .list().stream().map(this::view).flatMap(Optional::stream).toList();
    }

    /**
     * Links that need a person: paid for a different amount or not recordable (MISMATCH), or reversed by the gateway after
     * they were recorded (REVERSED), until resolved; with any resolution waiting for approval.
     */
    @Transactional(readOnly = true)
    public List<IntentView> exceptions() {
        // a link is placed by its bill's office and fund (Inc 165)
        var f = ph.gov.pcso.fas.shared.security.OfficeFilter.of(access.requireAny(Bill.READ), "b.org_unit_id", "b.fund_code", "sc");
        return jdbc.sql("""
                SELECT i.public_id FROM bill.payment_intent i JOIN bill.billing_statement b ON b.id = i.bill_id
                WHERE (i.status = 'MISMATCH' OR (i.status = 'REVERSED' AND i.resolution IS NULL)) AND %s ORDER BY i.created_at""".formatted(f.sql()))
                .params(f.params()).query(UUID.class).list().stream().map(this::view).flatMap(Optional::stream).toList();
    }

    /** Refunds and resolutions requested, newest first, with who asked, who decided and what came of it. */
    @Transactional(readOnly = true)
    public List<ActionView> actions() {
        var f = ph.gov.pcso.fas.shared.security.OfficeFilter.of(access.requireAny(Bill.READ), "b.org_unit_id", "b.fund_code", "sc");
        return jdbc.sql("""
                SELECT TOP 500 a.public_id, i.public_id, b.bill_no, i.provider_ref, a.action, a.reason, a.amount, a.status, a.requested_by, a.requested_at,
                    a.decided_by, a.decided_at, a.decision_reason, a.outcome
                FROM bill.gateway_action a JOIN bill.payment_intent i ON i.id = a.intent_id JOIN bill.billing_statement b ON b.id = i.bill_id
                WHERE %s
                ORDER BY a.requested_at DESC, a.id DESC""".formatted(f.sql())).params(f.params())
                .query((rs, n) -> new ActionView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getBigDecimal(7), rs.getString(8), name(rs.getObject(9, Long.class)), inst(rs.getObject(10, LocalDateTime.class)),
                        name(rs.getObject(11, Long.class)), inst(rs.getObject(12, LocalDateTime.class)), rs.getString(13), rs.getString(14))).list();
    }

    /** Callbacks refused, newest first (the security log of the callback endpoint). */
    @Transactional(readOnly = true)
    public List<RejectionView> rejections() {
        access.require(Bill.READ); // the callback endpoint's security log: entity-wide, no office (Inc 165)
        return jdbc.sql("""
                SELECT TOP 500 public_id, gateway, remote_address, reason_code, reason, received_at FROM bill.gateway_callback_rejection
                ORDER BY received_at DESC, id DESC""").query((rs, n) -> new RejectionView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), inst(rs.getObject(6, LocalDateTime.class)))).list();
    }

    /**
     * The gateway's notification (no user session). Accepted only from an address on the gateway's allow-list
     * ({@code fas.payments.callbacks.allowed-ips.<CODE>}), with a valid signature over its timestamp, nonce and body,
     * sent within the replay window, and with a nonce not seen before. The reference it names is then asked about
     * server to server, and only that answer is acted on. Returns false when the callback is refused.
     */
    public boolean callback(String gatewayCode, Map<String, String> headers, String body, String remoteAddress) {
        var gw = gateways.stream().filter(g -> g.code().equalsIgnoreCase(gatewayCode)).findFirst().orElse(null);
        var code = gw == null ? String.valueOf(gatewayCode) : gw.code();
        if (gw == null) {
            return refuse(code, remoteAddress, "UNKNOWN_GATEWAY", "No gateway " + gatewayCode + " is set up", body);
        }
        var allowed = env.getProperty("fas.payments.callbacks.allowed-ips." + gw.code(), "").trim();
        if (allowed.isEmpty()) {
            return refuse(code, remoteAddress, "NO_ALLOW_LIST", "No callback addresses are configured for this gateway", body);
        }
        if (!CallbackAddresses.allowed(remoteAddress, allowed)) {
            return refuse(code, remoteAddress, "ADDRESS_NOT_ALLOWED", "The callback came from an address not on the gateway's allow-list", body);
        }
        var v = gw.verifiedCallback(headers, body);
        if (v == null || v.providerRef() == null) {
            return refuse(code, remoteAddress, "BAD_SIGNATURE", "The signature does not check out", body);
        }
        if (v.sentAt() == null || v.nonce() == null) {
            return refuse(code, remoteAddress, "NO_TIMESTAMP", "The callback has no signed timestamp and nonce", body);
        }
        var now = clock.now();
        if (java.time.Duration.between(v.sentAt(), now).abs().compareTo(replayWindow) > 0) {
            return refuse(code, remoteAddress, "OUTSIDE_WINDOW", "Sent at " + v.sentAt() + ", outside the replay window of " + replayWindow.toMinutes()
                    + " minutes", body);
        }
        try {
            jdbc.sql("INSERT INTO bill.gateway_callback_nonce (gateway, nonce, sent_at, received_at) VALUES (:g, :n, :s, :r)").param("g", code)
                    .param("n", v.nonce()).param("s", utc(v.sentAt())).param("r", utc(now)).update();
        } catch (DataIntegrityViolationException e) {
            return refuse(code, remoteAddress, "REPLAYED", "The nonce " + v.nonce() + " was used before: a replayed callback", body);
        }
        var id = jdbc.sql("SELECT public_id FROM bill.payment_intent WHERE gateway = :g AND provider_ref = :r").param("g", gw.code())
                .param("r", v.providerRef()).query(UUID.class).optional();
        id.ifPresent(this::settle);
        return true;
    }

    /** Keeps the refusal (never the body, only its SHA-256), records it in the audit trail and raises a security event. */
    private boolean refuse(String gateway, String remote, String code, String reason, String body) {
        try {
            tx.executeWithoutResult(st -> {
                String sha = null;
                if (body != null) {
                    try {
                        sha = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                                .digest(body.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                    } catch (java.security.NoSuchAlgorithmException e) {
                        throw new IllegalStateException(e);
                    }
                }
                jdbc.sql("""
                        INSERT INTO bill.gateway_callback_rejection (public_id, gateway, remote_address, reason_code, reason, body_sha256, received_at)
                        VALUES (:id, :g, :a, :c, :r, :sha, :at)""").param("id", UUID.randomUUID()).param("g", cut(gateway, 30))
                        .param("a", cut(remote, 60), java.sql.Types.NVARCHAR).param("c", code).param("r", cut(reason, 500))
                        .param("sha", sha, java.sql.Types.NVARCHAR).param("at", utc(clock.now())).update();
                audit.record(AuditEntry.of(Bill.MODULE, "online-payments", "PAYMENT_CALLBACK_REFUSED").object("Gateway", gateway)
                        .severity(AuditEntry.Severity.HIGH).alert().reason(code + ": " + reason + (remote == null ? "" : " (from " + remote + ")")).build());
            });
        } catch (RuntimeException e) {
            log.error("Could not keep the refused payment callback ({})", code, e);
        }
        security.signal(SecurityEvents.Kind.SIGN_IN_FAILED, "Payment callback refused (" + gateway + ", " + code + ")");
        return false;
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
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

    /**
     * Asks for a refund of a paid online payment. Nothing goes to the gateway yet: another person approves it first
     * ({@value #REFUND_WORKFLOW}); the approval then calls the gateway, marks the link refunded and voids the payment.
     */
    @Transactional
    public IntentView refund(UUID intentId, String reason) {
        return request(intentId, "REFUND", reason);
    }

    /**
     * Asks for the resolution of a mismatched or reversed online payment, carried out when another person approves it
     * ({@value #RESOLUTION_WORKFLOW}): ACCEPT records the payment for the amount the gateway reports (a shortfall stays
     * open on the bill, an excess is kept as an advance); REFUND returns it through the gateway; WRITE_OFF closes the
     * link without recording anything (nothing is collectible or applicable); VOID voids the recorded payment of a
     * reversed (charged-back) one.
     */
    @Transactional
    public IntentView resolve(UUID intentId, String action, String reason) {
        return request(intentId, action == null ? "" : action.trim().toUpperCase(java.util.Locale.ROOT), reason);
    }

    private IntentView request(UUID intentId, String action, String reason) {
        access.requireAny(Bill.PAYMENT);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason");
        }
        var row = jdbc.sql("""
                SELECT i.id, i.status, i.paid_amount, i.provider_ref, b.bill_no, b.fund_code, b.org_unit_id, i.payment_id, i.resolution
                FROM bill.payment_intent i WITH (UPDLOCK) JOIN bill.billing_statement b ON b.id = i.bill_id WHERE i.public_id = :id""")
                .param("id", intentId).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getBigDecimal(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getLong(7), rs.getObject(8, UUID.class), rs.getString(9)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Payment link"));
        access.requireRecord(Bill.PAYMENT, (Long) row[6], (String) row[5], "Payment link");
        var status = (String) row[1];
        var allowed = switch (status) {
            case "PAID" -> java.util.Set.of("REFUND");
            case "MISMATCH" -> java.util.Set.of("ACCEPT", "REFUND", "WRITE_OFF");
            case "REVERSED" -> row[8] == null ? java.util.Set.of("VOID") : java.util.Set.<String>of();
            default -> java.util.Set.<String>of();
        };
        if (!allowed.contains(action)) {
            throw new Errors.Conflict("ACTION_NOT_ALLOWED", "PAID".equals(status) || "MISMATCH".equals(status) || "REVERSED".equals(status)
                    ? "This online payment can be: " + String.join(", ", allowed).toLowerCase(java.util.Locale.ROOT).replace('_', ' ')
                    : "Only a paid, mismatched or reversed online payment is refunded or resolved");
        }
        if ("VOID".equals(action) && row[7] == null) {
            throw new Errors.Conflict("NO_PAYMENT", "No payment was recorded for this link: write it off instead");
        }
        if (jdbc.sql("SELECT COUNT(*) FROM bill.gateway_action WHERE intent_id = :i AND status = 'PENDING'").param("i", row[0]).query(Long.class).single() > 0) {
            throw new Errors.Conflict("ACTION_PENDING", "A refund or resolution of this payment is already waiting for approval");
        }
        var id = UUID.randomUUID();
        var amount = (BigDecimal) row[2];
        jdbc.sql("""
                INSERT INTO bill.gateway_action (public_id, intent_id, action, reason, amount, status, requested_by, requested_at, row_version)
                VALUES (:id, :i, :a, :r, :amt, 'PENDING', :by, :at, 0)""").param("id", id).param("i", row[0]).param("a", action)
                .param("r", reason.trim()).param("amt", amount).param("by", currentUser.requireId()).param("at", utc(clock.now())).update();
        var label = switch (action) {
            case "REFUND" -> "Refund";
            case "ACCEPT" -> "Accept the amount paid";
            case "WRITE_OFF" -> "Write off";
            default -> "Void the payment";
        };
        workflow.start(new WorkflowApi.StartRequest("REFUND".equals(action) && "PAID".equals(status) ? REFUND_WORKFLOW : RESOLUTION_WORKFLOW, id.toString(),
                label + " of online payment " + row[3] + " (bill " + row[4] + "): " + reason.trim(), amount, "PHP", (String) row[5], (Long) row[6],
                java.util.Set.of()));
        audit.record(AuditEntry.of(Bill.MODULE, "online-payments", "ONLINE_PAYMENT_" + action + "_REQUESTED").object("PaymentIntent", intentId)
                .reason(reason).severity(AuditEntry.Severity.MEDIUM).build());
        return view(intentId).orElseThrow();
    }

    /** The approval outcome of a refund or resolution, in the approver's transaction: a gateway refusal rolls the approval back. */
    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var a = jdbc.sql("""
                SELECT a.id, a.action, a.reason, i.id, i.public_id, i.gateway, i.provider_ref, i.status, i.payment_id, i.paid_amount, i.created_by,
                    b.public_id
                FROM bill.gateway_action a WITH (UPDLOCK) JOIN bill.payment_intent i ON i.id = a.intent_id JOIN bill.billing_statement b ON b.id = i.bill_id
                WHERE a.public_id = :id AND a.status = 'PENDING'""").param("id", UUID.fromString(e.documentRef()))
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getObject(5, UUID.class), rs.getString(6),
                        rs.getString(7), rs.getString(8), rs.getObject(9, UUID.class), rs.getBigDecimal(10), rs.getLong(11), rs.getObject(12, UUID.class)})
                .optional().orElse(null);
        if (a == null) {
            return;
        }
        var now = utc(clock.now());
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            jdbc.sql("UPDATE bill.gateway_action SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :r, row_version = row_version + 1 WHERE id = :id")
                    .param("s", e.outcome() == WorkflowEvents.Outcome.CANCELLED ? "WITHDRAWN" : "REJECTED").param("by", e.actorUserId(), java.sql.Types.BIGINT)
                    .param("at", now).param("r", e.reason(), java.sql.Types.NVARCHAR).param("id", a[0]).update();
            return;
        }
        var action = (String) a[1];
        var reason = (String) a[2];
        var intent = (long) a[3];
        var intentId = (UUID) a[4];
        var paymentId = (UUID) a[8];
        String outcome;
        switch (action) {
            case "REFUND" -> {
                var st = gateway((String) a[5]).refund((String) a[6], reason);
                if (st.state() != PaymentGateway.State.REFUNDED) {
                    throw new Errors.RuleViolation("REFUND_REFUSED", "The gateway did not refund the payment" + (st.detail() == null ? "" : ": " + st.detail()));
                }
                jdbc.sql("""
                        UPDATE bill.payment_intent SET status = 'REFUNDED', refunded_at = :t, refund_reason = :r, resolution = :res,
                            row_version = row_version + 1 WHERE id = :id""").param("t", now).param("r", reason)
                        .param("res", "MISMATCH".equals(a[7]) ? "REFUND" : null, java.sql.Types.NVARCHAR).param("id", intent).update();
                if (paymentId != null) {
                    payments.voidApproved(paymentId, "Refunded through the gateway: " + reason, e);
                }
                outcome = "Refunded by the gateway" + (paymentId != null ? "; the recorded payment is voided" : "");
            }
            case "ACCEPT" -> {
                var amount = (BigDecimal) a[9];
                if (amount == null || amount.signum() <= 0) {
                    throw new Errors.RuleViolation("NO_AMOUNT", "The gateway reports no amount to record");
                }
                var recorded = recordAccepted((long) a[10], (UUID) a[11], amount, (String) a[6], (String) a[5]);
                jdbc.sql("""
                        UPDATE bill.payment_intent SET status = 'PAID', payment_id = :p, paid_at = COALESCE(paid_at, :t), resolution = 'ACCEPT',
                            row_version = row_version + 1 WHERE id = :id""").param("p", recorded).param("t", now).param("id", intent).update();
                outcome = "Payment of " + amount.setScale(2, RoundingMode.HALF_UP).toPlainString() + " recorded against the bill";
            }
            case "WRITE_OFF" -> {
                jdbc.sql("UPDATE bill.payment_intent SET status = 'WRITTEN_OFF', resolution = 'WRITE_OFF', row_version = row_version + 1 WHERE id = :id")
                        .param("id", intent).update();
                outcome = "Closed without recording a payment";
            }
            default -> {
                payments.voidApproved(paymentId, "Reversed by the gateway: " + reason, e);
                jdbc.sql("UPDATE bill.payment_intent SET resolution = 'VOID', row_version = row_version + 1 WHERE id = :id").param("id", intent).update();
                outcome = "The recorded payment is voided; the bill is open again";
            }
        }
        jdbc.sql("""
                UPDATE bill.gateway_action SET status = 'DONE', decided_by = :by, decided_at = :at, decision_reason = :r, outcome = :o,
                    row_version = row_version + 1 WHERE id = :id""").param("by", e.actorUserId()).param("at", now)
                .param("r", e.reason(), java.sql.Types.NVARCHAR).param("o", outcome).param("id", a[0]).update();
        audit.record(AuditEntry.of(Bill.MODULE, "online-payments", "ONLINE_PAYMENT_" + action + "_DONE").object("PaymentIntent", intentId)
                .reason(reason).severity(AuditEntry.Severity.HIGH).after(Map.of("outcome", outcome)).build());
    }

    /** Records an accepted payment in the approver's transaction, as the person who created the link. */
    private UUID recordAccepted(long creator, UUID billId, BigDecimal amount, String providerRef, String gateway) {
        var bill = bills.findByPublicId(billId).orElseThrow();
        var customer = customers.findById(bill.getCustomerId()).orElseThrow();
        var unit = org.unit(bill.getOrgUnitId()).orElseThrow();
        var previous = RequestContext.current();
        RequestContext.set(previous.withActor(creator, null, "online payment"));
        try {
            return payments.record(new PaymentService.PaymentInput(customer.getPublicId(), clock.today(), "ONLINE", gateway + " " + providerRef, amount,
                    bill.getFundCode(), unit.publicId(), List.of(billId), null, null)).id();
        } finally {
            RequestContext.set(previous);
        }
    }

    // --- records for the settlement reconciliation (OnlinePaymentRecords) ---

    @Override
    public boolean knownGateway(String code) {
        return code != null && gateways.stream().anyMatch(g -> g.code().equalsIgnoreCase(code.trim()));
    }

    @Override
    public Optional<OnlinePayment> byReference(String gateway, String providerRef) {
        return jdbc.sql("""
                SELECT i.public_id, i.gateway, i.provider_ref, i.status, i.amount, i.paid_amount, b.fund_code, b.bill_no, i.settled_on
                FROM bill.payment_intent i JOIN bill.billing_statement b ON b.id = i.bill_id WHERE i.gateway = :g AND i.provider_ref = :r""")
                .param("g", gateway).param("r", providerRef)
                .query((rs, n) -> new OnlinePayment(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBigDecimal(5),
                        rs.getBigDecimal(6), rs.getString(7), rs.getString(8), rs.getObject(9, LocalDate.class))).optional();
    }

    @Override
    public void settled(UUID intentId, LocalDate settledOn, BigDecimal fee, BigDecimal net, String importJob) {
        jdbc.sql("""
                UPDATE bill.payment_intent SET settled_on = :d, settled_fee = :f, settled_net = :n, settlement_job = :j, row_version = row_version + 1
                WHERE public_id = :id""").param("d", settledOn).param("f", fee).param("n", net).param("j", importJob).param("id", intentId).update();
    }

    private String name(Long id) {
        return id == null ? null : users.find(id).map(ph.gov.pcso.fas.shared.security.UserDirectory.UserRef::displayName).orElse("#" + id);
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
        // paid links are asked about again: a chargeback or a reversal at the gateway must not stay recorded as paid
        var paid = jdbc.sql("SELECT public_id FROM bill.payment_intent WHERE status = 'PAID' AND paid_at >= :since ORDER BY paid_at")
                .param("since", utc(clock.now().minus(java.time.Duration.ofDays(REVERSAL_WATCH_DAYS)))).query(UUID.class).list();
        for (var id : paid) {
            try {
                recheckPaid(id);
            } catch (RuntimeException e) {
                log.warn("Re-checking paid payment link {} failed", id, e);
            }
        }
        return pending.size() + paid.size();
    }

    /** A paid link the gateway now reports reversed (charged back or refunded outside the FAS) is held as REVERSED for a person. */
    void recheckPaid(UUID intentId) {
        tx.executeWithoutResult(s -> {
            var row = jdbc.sql("SELECT id, gateway, provider_ref, status FROM bill.payment_intent WITH (UPDLOCK) WHERE public_id = :id").param("id", intentId)
                    .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)}).optional().orElse(null);
            if (row == null || !"PAID".equals(row[3])) {
                return;
            }
            var st = gateway((String) row[1]).status((String) row[2]);
            var now = clock.now();
            if (st.state() == PaymentGateway.State.CHARGEBACK || st.state() == PaymentGateway.State.REFUNDED) {
                jdbc.sql("""
                        UPDATE bill.payment_intent SET status = 'REVERSED', reversed_at = :t, failure_reason = :r, last_checked_at = :t,
                            row_version = row_version + 1 WHERE id = :id""").param("t", utc(now))
                        .param("r", "The gateway now reports the payment " + (st.state() == PaymentGateway.State.CHARGEBACK ? "charged back" : "refunded")
                                + (st.detail() == null ? "" : ": " + st.detail()) + "; void the recorded payment").param("id", row[0]).update();
                audit.record(AuditEntry.of(Bill.MODULE, "online-payments", "ONLINE_PAYMENT_REVERSED").object("PaymentIntent", intentId)
                        .severity(AuditEntry.Severity.HIGH).alert().reason(st.state().name()).build());
            } else {
                jdbc.sql("UPDATE bill.payment_intent SET last_checked_at = :t WHERE id = :id").param("t", utc(now)).param("id", row[0]).update();
            }
        });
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
                    i.payment_id, i.failure_reason, i.refunded_at, i.settled_on, i.settled_fee, i.settled_net, i.reversed_at, i.resolution,
                    a.action, a.reason, a.requested_by, a.requested_at
                FROM bill.payment_intent i JOIN bill.billing_statement b ON b.id = i.bill_id
                LEFT JOIN bill.gateway_action a ON a.intent_id = i.id AND a.status = 'PENDING'
                WHERE i.public_id = :id""").param("id", id)
                .query((rs, n) -> new IntentView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getBigDecimal(4).setScale(2, RoundingMode.HALF_UP),
                        rs.getString(5), rs.getString(6), rs.getString(7), inst(rs.getObject(8, LocalDateTime.class)), inst(rs.getObject(9, LocalDateTime.class)),
                        inst(rs.getObject(10, LocalDateTime.class)), rs.getBigDecimal(11), rs.getObject(12, UUID.class), rs.getString(13),
                        inst(rs.getObject(14, LocalDateTime.class)), rs.getObject(15, LocalDate.class), rs.getBigDecimal(16), rs.getBigDecimal(17),
                        inst(rs.getObject(18, LocalDateTime.class)), rs.getString(19), rs.getString(20), rs.getString(21), name(rs.getObject(22, Long.class)),
                        inst(rs.getObject(23, LocalDateTime.class)))).optional();
    }

    private static Instant inst(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }
}
