package ph.gov.pcso.fas.billing.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Penalties and fees billed at other than the computed amount (TOR 16.1, "allows users to adjust penalties and fees"):
 * the adjustment (each charge computed and proposed, the reason) waits for another person's approval (workflow
 * {@value #WORKFLOW}, permission {@code bill:charge:approve}) and the penalty bill is finalized only once it is approved
 * ({@link BillService#finalizeInternal}). Who asked and who decided, and when, are kept.
 */
@Service
class BillingChargeAdjustments {

    static final String WORKFLOW = "BILL_CHARGE_ADJUST";
    static final String APPROVE = "bill:charge:approve";

    private final JdbcClient jdbc;
    private final BillService bills;
    private final WorkflowApi workflow;
    private final ObjectMapper json;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    BillingChargeAdjustments(JdbcClient jdbc, BillService bills, WorkflowApi workflow, ObjectMapper json, AccessGuard access, CurrentUser currentUser,
            BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.bills = bills;
        this.workflow = workflow;
        this.json = json;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    /** One charge of the adjustment: the penalty or a fee, its computed and its proposed amount. */
    record ChargeAdjustmentLine(String code, String name, String revenueCode, BigDecimal computed, BigDecimal proposed) {
    }

    record ChargeAdjustmentView(UUID id, UUID billId, String billStatus, UUID ofBillId, String ofBillNo, String customerName, BigDecimal computed,
            BigDecimal proposed, List<ChargeAdjustmentLine> charges, String reason, String status, String requestedBy, Instant requestedAt, String decidedBy,
            Instant decidedAt, String decisionReason, UUID resubmittedBillId, String resubmittedBillNo) {

        /** An adjustment not approved (waiting, rejected or withdrawn) whose draft was not yet replaced can be resubmitted. */
        public boolean resubmittable() {
            return !"APPROVED".equals(status) && "DRAFT".equals(billStatus) && resubmittedBillId == null;
        }
    }

    /** The adjustment of a penalty bill, locked, for its resubmission. */
    ChargeAdjustmentView forResubmit(UUID billId) {
        jdbc.sql("SELECT a.id FROM bill.charge_adjustment a WITH (UPDLOCK, ROWLOCK) JOIN bill.billing_statement b ON b.id = a.bill_id WHERE b.public_id = :b")
                .param("b", billId).query(Long.class).optional().orElseThrow(() -> new Errors.NotFound("Penalty and fee adjustment"));
        var v = jdbc.sql(SELECT + " WHERE b.public_id = :b").param("b", billId).query(this::row).single();
        if (!v.resubmittable()) {
            throw new Errors.RuleViolation("NOT_RESUBMITTABLE", "APPROVED".equals(v.status()) ? "The adjustment is approved; finalize the bill"
                    : v.resubmittedBillId() != null ? "The adjustment was already resubmitted as bill " + v.resubmittedBillNo()
                    : "Only the adjustment of a draft bill is resubmitted");
        }
        if ("PENDING".equals(v.status())) {
            // its approval is withdrawn first, so nobody decides amounts that are being replaced
            workflow.withdraw(WORKFLOW, v.id().toString(), "Resubmitted with other amounts");
        }
        return v;
    }

    /** Links the adjustment to the penalty bill raised in its place. */
    void resubmitted(UUID adjustmentId, UUID newBillId, String reason) {
        jdbc.sql("UPDATE bill.charge_adjustment SET resubmitted_bill_id = (SELECT id FROM bill.billing_statement WHERE public_id = :nb), "
                + "row_version = row_version + 1 WHERE public_id = :id").param("nb", newBillId).param("id", adjustmentId).update();
        audit.record(AuditEntry.of(Bill.MODULE, "penalties", "CHARGE_ADJUSTMENT_RESUBMITTED").object("ChargeAdjustment", adjustmentId).reason(reason)
                .after(Map.of("newBill", newBillId.toString())).build());
    }

    /** Records the adjustment of a penalty bill's charges and starts its approval. */
    void request(UUID billId, BillingStatement ofBill, BigDecimal computed, BigDecimal proposed, List<Map<String, Object>> charges, String reason) {
        var bill = bills.entity(billId).orElseThrow();
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO bill.charge_adjustment (public_id, bill_id, of_bill_id, computed, proposed, detail_json, reason, status, requested_by, requested_at,
                    row_version)
                VALUES (:id, :b, :of, :c, :p, :d, :r, 'PENDING', :by, :at, 0)""").param("id", id).param("b", bill.getId()).param("of", ofBill.getId())
                .param("c", computed).param("p", proposed).param("d", write(charges)).param("r", reason).param("by", currentUser.requireId())
                .param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).update();
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Penalty and fees on bill " + ofBill.getBillNo() + ": computed "
                + computed.toPlainString() + ", billed " + proposed.toPlainString() + " · " + reason, proposed, "PHP", bill.getFundCode(), bill.getOrgUnitId(),
                Set.of()));
        audit.record(AuditEntry.of(Bill.MODULE, "penalties", "CHARGE_ADJUSTMENT_REQUESTED").object("ChargeAdjustment", id).transactionRef(ofBill.getBillNo())
                .reason(reason).after(Map.of("computed", computed.toPlainString(), "proposed", proposed.toPlainString())).build());
    }

    /** On the approval's outcome; the approver is never the officer who set the amounts (the engine and the table both refuse it). */
    @Transactional(propagation = Propagation.MANDATORY)
    void complete(WorkflowEvents.InstanceCompleted e) {
        var id = UUID.fromString(e.documentRef());
        var row = jdbc.sql("SELECT status, requested_by FROM bill.charge_adjustment WITH (UPDLOCK, ROWLOCK) WHERE public_id = :id").param("id", id)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getLong(2)}).optional().orElseThrow();
        if (!"PENDING".equals(row[0])) {
            return;
        }
        var approved = e.outcome() == WorkflowEvents.Outcome.APPROVED;
        if (e.outcome() == WorkflowEvents.Outcome.CANCELLED || e.actorUserId() == null || e.actorUserId().equals(row[1])) {
            if (approved) {
                throw new Errors.Forbidden("officer who set the penalty and fees; another person approves them");
            }
            // withdrawn by the officer: the bill stays a draft that cannot be finalized until it is resubmitted (CL-114)
            jdbc.sql("UPDATE bill.charge_adjustment SET status = 'WITHDRAWN', decision_reason = :r, row_version = row_version + 1 WHERE public_id = :id")
                    .param("r", e.reason() == null ? null : e.reason().strip()).param("id", id).update();
            audit.record(AuditEntry.of(Bill.MODULE, "penalties", "CHARGE_ADJUSTMENT_WITHDRAWN").object("ChargeAdjustment", id).reason(e.reason()).build());
            return;
        }
        jdbc.sql("""
                UPDATE bill.charge_adjustment SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :r, row_version = row_version + 1
                WHERE public_id = :id""").param("s", approved ? "APPROVED" : "REJECTED").param("by", e.actorUserId())
                .param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).param("r", e.reason() == null ? null : e.reason().strip())
                .param("id", id).update();
        audit.record(AuditEntry.of(Bill.MODULE, "penalties", approved ? "CHARGE_ADJUSTMENT_APPROVED" : "CHARGE_ADJUSTMENT_REJECTED")
                .object("ChargeAdjustment", id).reason(e.reason()).build());
    }

    @Transactional(readOnly = true)
    public List<ChargeAdjustmentView> list(String status) {
        // placed by the penalty bill's office and fund (Inc 165)
        var f = ph.gov.pcso.fas.shared.security.OfficeFilter.of(access.requireAny(Bill.READ), "b.org_unit_id", "b.fund_code", "sc");
        var s = status == null || status.isBlank() ? null : status.trim().toUpperCase(java.util.Locale.ROOT);
        return jdbc.sql(SELECT + " WHERE " + f.sql() + (s == null ? "" : " AND a.status = :s") + " ORDER BY a.requested_at DESC")
                .params(s == null ? Map.of() : Map.of("s", s)).params(f.params()).query(this::row).list();
    }

    @Transactional(readOnly = true)
    public ChargeAdjustmentView forBill(UUID billId) {
        var f = ph.gov.pcso.fas.shared.security.OfficeFilter.of(access.requireAny(Bill.READ), "b.org_unit_id", "b.fund_code", "sc");
        return jdbc.sql(SELECT + " WHERE b.public_id = :b AND " + f.sql()).param("b", billId).params(f.params()).query(this::row).optional()
                .orElseThrow(() -> new Errors.NotFound("Penalty and fee adjustment"));
    }

    private static final String SELECT = """
            SELECT a.public_id, b.public_id AS bill_id, b.status AS bill_status, o.public_id AS of_bill_id, o.bill_no AS of_bill_no, c.name AS customer_name,
                a.computed, a.proposed, a.detail_json, a.reason, a.status, ru.display_name AS requested_by, a.requested_at, du.display_name AS decided_by,
                a.decided_at, a.decision_reason, nb.public_id AS resubmitted_id, nb.bill_no AS resubmitted_no
            FROM bill.charge_adjustment a JOIN bill.billing_statement b ON b.id = a.bill_id JOIN bill.billing_statement o ON o.id = a.of_bill_id
                LEFT JOIN bill.billing_statement nb ON nb.id = a.resubmitted_bill_id
                JOIN bill.customer c ON c.id = b.customer_id JOIN iam.fas_user ru ON ru.id = a.requested_by LEFT JOIN iam.fas_user du ON du.id = a.decided_by""";

    private ChargeAdjustmentView row(ResultSet rs, int n) throws SQLException {
        List<ChargeAdjustmentLine> lines;
        try {
            lines = json.readValue(rs.getString("detail_json"), new TypeReference<List<ChargeAdjustmentLine>>() {
            });
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        var decided = rs.getObject("decided_at", LocalDateTime.class);
        return new ChargeAdjustmentView(UUID.fromString(rs.getString("public_id")), UUID.fromString(rs.getString("bill_id")), rs.getString("bill_status"),
                UUID.fromString(rs.getString("of_bill_id")), rs.getString("of_bill_no"), rs.getString("customer_name"), rs.getBigDecimal("computed"),
                rs.getBigDecimal("proposed"), lines, rs.getString("reason"), rs.getString("status"), rs.getString("requested_by"),
                rs.getObject("requested_at", LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getString("decided_by"),
                decided == null ? null : decided.toInstant(ZoneOffset.UTC), rs.getString("decision_reason"),
                rs.getString("resubmitted_id") == null ? null : UUID.fromString(rs.getString("resubmitted_id")), rs.getString("resubmitted_no"));
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
