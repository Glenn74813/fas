package ph.gov.pcso.fas.accountspayable.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.inventory.ReceiptApi;
import ph.gov.pcso.fas.procurement.PurchaseOrderApi;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Penalties on late delivery (TOR 13.13, 13.14). The approved rule {@code ap.late-delivery-penalty} gives a rate per
 * day late (a fraction of the late delivery's value), grace days and a cap (a fraction of the PO total). For a matched,
 * approved invoice the system computes, per receipt it pays, the days between the PO's expected delivery and the
 * delivery date; the AP clerk then sets the final amount (with a reason when it differs) and the Department Manager
 * approves it. Its voucher withholds the approved penalty from what is paid and credits the penalty income account of
 * the posting rules ({@code AP_VOUCHER / PENALTY}). While PCSO has not approved its rule, the rule of law ({@link #STATUTORY}) applies.
 */
@Service
class DeliveryPenaltyService {

    static final String RULE_KEY = "ap.late-delivery-penalty";
    static final String WORKFLOW = "AP_PENALTY";

    private final JdbcClient jdbc;
    private final SupplierInvoiceRepository invoices;
    private final ReceiptApi receipts;
    private final PurchaseOrderApi orders;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final AuditTrail audit;
    private final BusinessClock clock;

    DeliveryPenaltyService(JdbcClient jdbc, SupplierInvoiceRepository invoices, ReceiptApi receipts, PurchaseOrderApi orders, ConfigLookup config,
            ObjectMapper json, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, AuditTrail audit, BusinessClock clock) {
        this.jdbc = jdbc;
        this.invoices = invoices;
        this.receipts = receipts;
        this.orders = orders;
        this.config = config;
        this.json = json;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * @param rescissionRatio the share of the contract price at which cumulative liquidated damages let PCSO rescind or
     *                        terminate the contract (null = ten percent)
     */
    record Rule(BigDecimal ratePerDay, Integer graceDays, BigDecimal maxRatio, BigDecimal rescissionRatio) {

        Rule(BigDecimal ratePerDay, Integer graceDays, BigDecimal maxRatio) {
            this(ratePerDay, graceDays, maxRatio, null);
        }

        int grace() {
            return graceDays == null ? 0 : graceDays;
        }

        BigDecimal rescission() {
            return rescissionRatio == null ? new BigDecimal("0.10") : rescissionRatio;
        }
    }

    /**
     * The rule of law used until PCSO approves its own (TOR 13.13, increment 89): liquidated damages of one-tenth of one
     * percent (0.001) of the cost of the delayed goods for every day of delay, the delivery period counting duly granted
     * time extensions; once they reach ten percent of the contract price PCSO may rescind the contract (IRR of RA 12009,
     * the New Government Procurement Act, GPPB Resolution No. 02-2025, Sec. 71.1.4; formerly 2016 Revised IRR of RA 9184,
     * Sec. 68 and Annex D). No grace days; damages capped at the ten percent.
     */
    static final Rule STATUTORY = new Rule(new BigDecimal("0.001"), 0, new BigDecimal("0.10"), new BigDecimal("0.10"));
    static final String STATUTORY_BASIS = "IRR of RA 12009 (New Government Procurement Act), Sec. 71.1.4: 1/10 of 1% of the cost of the delayed goods "
            + "per day of delay, delivery period inclusive of duly granted time extensions; at 10% of the contract price PCSO may rescind";

    record Row(String iarNo, String drNo, String description, LocalDate expected, LocalDate delivered, long daysLate, BigDecimal amount, BigDecimal penalty) {
    }

    /**
     * @param basis           the approved setting or the rule of law the computation used
     * @param extensionDays   approved time extensions, force majeure and suspensions on the PO (days added to its delivery date)
     * @param dueDate         the PO's delivery date with those days
     * @param otherPenalties  penalties already approved on the PO's other invoices (the cap is cumulative per contract)
     * @param rescissionReached cumulative damages on the PO reach the share at which PCSO may rescind or terminate it
     */
    record Computation(boolean ruleSet, BigDecimal ratePerDay, int graceDays, BigDecimal maxRatio, List<Row> rows, BigDecimal uncapped, BigDecimal cap,
            BigDecimal computed, UUID ruleVersionId, String basis, int extensionDays, LocalDate dueDate, BigDecimal contractPrice,
            BigDecimal otherPenalties, BigDecimal rescissionThreshold, boolean rescissionReached) {
    }

    record PenaltyView(UUID id, BigDecimal computedAmount, BigDecimal finalAmount, String reason, String status, Long preparedBy, String decisionReason) {
    }

    record Assessment(Computation computation, PenaltyView penalty) {
    }

    @Transactional(readOnly = true)
    public Assessment assess(UUID invoiceId) {
        access.requireAny(VoucherService.READ);
        var inv = invoices.findByPublicId(invoiceId).orElseThrow(() -> new Errors.NotFound("Supplier invoice"));
        access.requireRecord(VoucherService.READ, inv.getOrgUnitId(), inv.getFundCode(), "Supplier invoice");
        return new Assessment(compute(inv), current(inv.getId()));
    }

    Computation compute(SupplierInvoice inv) {
        var date = clock.today();
        var setting = config.effective(RULE_KEY, date);
        var po = orders.find(inv.getPoId()).orElseThrow();
        // PCSO's approved rule, else the rule of law (increment 89)
        var rule = setting.isPresent() ? parse(setting.get().value(), json) : STATUTORY;
        var basis = setting.isPresent() ? "PCSO's approved late-delivery penalty rule" : STATUTORY_BASIS;
        var extension = extensionDays(po.id());
        var due = po.expectedDelivery().plusDays(extension);
        var byLine = new HashMap<Long, ReceiptApi.Receipt>();
        receipts.accepted(inv.getPoId()).forEach(r -> byLine.put(r.iarLineId(), r));
        var rows = new ArrayList<Row>();
        var total = BigDecimal.ZERO;
        for (var line : inv.getLines()) {
            for (var r : line.getReceipts()) {
                var receipt = byLine.get(r.getIarLineId());
                if (receipt == null) {
                    continue;
                }
                var late = Math.max(0, ChronoUnit.DAYS.between(due, receipt.deliveryDate()) - rule.grace());
                var penalty = r.getAmount().multiply(rule.ratePerDay()).multiply(BigDecimal.valueOf(late)).setScale(2, RoundingMode.HALF_UP);
                rows.add(new Row(r.getIarNo(), r.getDrNo(), line.getDescription(), due, receipt.deliveryDate(), late,
                        r.getAmount().setScale(2, RoundingMode.HALF_UP), penalty));
                total = total.add(penalty);
            }
        }
        var poTotal = po.lines().stream().map(l -> l.quantity().multiply(l.unitPrice())).reduce(BigDecimal.ZERO, BigDecimal::add);
        // the cap is on the contract: what the PO's other invoices were already charged counts against it
        var others = jdbc.sql("""
                SELECT COALESCE(SUM(p.final_amount), 0) FROM ap.delivery_penalty p JOIN ap.supplier_invoice i ON i.id = p.invoice_id
                WHERE i.po_id = :po AND p.invoice_id <> :inv AND p.status = 'APPROVED'""").param("po", po.publicId()).param("inv", inv.getId())
                .query(BigDecimal.class).single();
        var cap = poTotal.multiply(rule.maxRatio()).subtract(others).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        var computed = total.min(cap);
        var threshold = poTotal.multiply(rule.rescission()).setScale(2, RoundingMode.HALF_UP);
        return new Computation(true, rule.ratePerDay(), rule.grace(), rule.maxRatio(), rows, total, cap, computed,
                setting.map(ConfigLookup.Value::versionId).orElse(null), basis, extension, due, poTotal.setScale(2, RoundingMode.HALF_UP),
                others.setScale(2, RoundingMode.HALF_UP), threshold, others.add(total).compareTo(threshold) >= 0);
    }

    /** Days added to a PO's delivery date by its approved time extensions, force majeure and suspensions. */
    int extensionDays(long poId) {
        return jdbc.sql("SELECT COALESCE(SUM(days), 0) FROM ap.delivery_extension WHERE po_id = :po AND status = 'APPROVED'").param("po", poId)
                .query(Integer.class).single();
    }

    private PenaltyView current(long invoiceId) {
        return jdbc.sql("""
                SELECT TOP 1 public_id, computed_amount, final_amount, reason, status, prepared_by, decision_reason
                FROM ap.delivery_penalty WHERE invoice_id = :i ORDER BY id DESC""").param("i", invoiceId)
                .query((rs, n) -> new PenaltyView(UUID.fromString(rs.getString(1)), rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getString(4), rs.getString(5),
                        rs.getLong(6), rs.getString(7)))
                .optional().orElse(null);
    }

    /** The AP clerk submits the final penalty (TOR 13.13: "subject to final computation") for approval (TOR 13.14). */
    @Transactional
    public Assessment propose(UUID invoiceId, BigDecimal finalAmount, String reason) {
        access.requireAny(InvoiceMatchService.CREATE);
        var inv = invoices.lockByPublicId(invoiceId).orElseThrow(() -> new Errors.NotFound("Supplier invoice"));
        access.requireRecord(InvoiceMatchService.CREATE, inv.getOrgUnitId(), inv.getFundCode(), "Supplier invoice");
        if (inv.getStatus() != SupplierInvoice.Status.APPROVED) {
            throw new Errors.Conflict("INVOICE_STATUS", "Invoice " + inv.getInvoiceNo() + " is " + inv.getStatus()
                    + "; a penalty is set on an approved invoice before its voucher is prepared");
        }
        var c = compute(inv);
        if (!c.ruleSet()) {
            throw new Errors.RuleViolation("PENALTY_RULE_NOT_SET", "Approve " + RULE_KEY + " (rate per day, grace days and cap) first");
        }
        var open = current(inv.getId());
        if (open != null && !open.status().equals("REJECTED")) {
            throw new Errors.Conflict("PENALTY_EXISTS", "This invoice's penalty is already " + open.status().toLowerCase().replace('_', ' '));
        }
        if (finalAmount == null || finalAmount.signum() < 0 || finalAmount.scale() > 2 || finalAmount.compareTo(inv.getTotalAmount()) > 0) {
            throw new Errors.RuleViolation("INVALID_PENALTY", "The final penalty is from zero up to the invoice amount, in centavos");
        }
        var why = reason == null || reason.isBlank() ? null : reason.trim();
        if (finalAmount.compareTo(c.computed()) != 0 && why == null) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the final penalty differs from the computed " + c.computed().toPlainString());
        }
        var id = UUID.randomUUID();
        var instance = workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Late-delivery penalty · invoice " + inv.getInvoiceNo()
                + " · PO " + inv.getPoNo(), finalAmount, "PHP", inv.getFundCode(), inv.getOrgUnitId(), Set.of()));
        jdbc.sql("""
                INSERT INTO ap.delivery_penalty (public_id, invoice_id, computed_amount, final_amount, computation_json, rule_version_id, reason, status,
                    prepared_by, prepared_at, workflow_instance_id, row_version)
                VALUES (:id, :inv, :computed, :final, :json, :rule, :reason, 'PENDING_APPROVAL', :by, :at, :wf, 0)
                """).param("id", id).param("inv", inv.getId()).param("computed", c.computed()).param("final", finalAmount)
                .param("json", toJson(c)).param("rule", c.ruleVersionId()).param("reason", why).param("by", currentUser.requireId())
                .param("at", utc()).param("wf", instance).update();
        audit.record(AuditEntry.of(VoucherService.MODULE, "penalty", "PENALTY_PROPOSED").object("SupplierInvoice", inv.getPublicId())
                .transactionRef(inv.getInvoiceNo()).reason(why).after(Map.of("computed", c.computed().toPlainString(), "final", finalAmount.toPlainString()))
                .build());
        return new Assessment(c, current(inv.getId()));
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var status = switch (e.outcome()) {
            case APPROVED -> "APPROVED";
            default -> "REJECTED"; // returned, rejected or withdrawn: the clerk proposes again
        };
        var n = jdbc.sql("""
                UPDATE ap.delivery_penalty SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :why, row_version = row_version + 1
                WHERE public_id = :id AND status = 'PENDING_APPROVAL'""").param("s", status).param("by", e.actorUserId()).param("at", utc())
                .param("why", e.reason()).param("id", UUID.fromString(e.documentRef())).update();
        if (n != 1) {
            throw new Errors.Conflict("PENALTY_STATUS", "The penalty is no longer awaiting approval");
        }
        audit.record(AuditEntry.of(VoucherService.MODULE, "penalty", "PENALTY_" + status).object("DeliveryPenalty", e.documentRef()).reason(e.reason())
                .build());
    }

    /**
     * What the invoice's voucher withholds: the approved final penalty, or zero when no rule is set or nothing was late.
     * Refuses while a computed penalty is undecided or awaiting approval.
     */
    BigDecimal toWithhold(SupplierInvoice inv) {
        var p = current(inv.getId());
        if (p != null && p.status().equals("APPROVED")) {
            return p.finalAmount();
        }
        if (p != null && p.status().equals("PENDING_APPROVAL")) {
            throw new Errors.Conflict("PENALTY_PENDING", "The late-delivery penalty of invoice " + inv.getInvoiceNo() + " is awaiting approval");
        }
        var c = compute(inv);
        if (c.computed().signum() > 0) {
            throw new Errors.RuleViolation("PENALTY_UNDECIDED", "Deliveries of invoice " + inv.getInvoiceNo() + " were late: a penalty of "
                    + c.computed().toPlainString() + " is computed; set and approve the final penalty before preparing the voucher");
        }
        return BigDecimal.ZERO;
    }

    private String toJson(Computation c) {
        try {
            return json.writeValueAsString(c);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private LocalDateTime utc() {
        return LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
    }

    static Rule parse(String value, ObjectMapper json) {
        Rule r;
        try {
            r = json.readValue(value, Rule.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON object {\"ratePerDay\", \"graceDays\", \"maxRatio\"}");
        }
        if (r.ratePerDay() == null || r.ratePerDay().signum() <= 0 || r.ratePerDay().compareTo(BigDecimal.ONE) >= 0) {
            throw new IllegalArgumentException("ratePerDay is a fraction above 0 and below 1 (e.g. 0.001 for one tenth of one percent)");
        }
        if (r.maxRatio() == null || r.maxRatio().signum() <= 0 || r.maxRatio().compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("maxRatio is a fraction above 0 and at most 1 (e.g. 0.10 for ten percent of the PO total)");
        }
        if (r.graceDays() != null && (r.graceDays() < 0 || r.graceDays() > 365)) {
            throw new IllegalArgumentException("graceDays is from 0 to 365");
        }
        if (r.rescissionRatio() != null && (r.rescissionRatio().signum() <= 0 || r.rescissionRatio().compareTo(BigDecimal.ONE) > 0)) {
            throw new IllegalArgumentException("rescissionRatio is a fraction above 0 and at most 1 (e.g. 0.10: PCSO may rescind at ten percent)");
        }
        return r;
    }
}

/** Checks the late-delivery penalty rule when proposed and at approval. */
@Component
class PenaltyRuleValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    PenaltyRuleValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return DeliveryPenaltyService.RULE_KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            DeliveryPenaltyService.parse(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}
