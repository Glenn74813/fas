package ph.gov.pcso.fas.procurement.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Framework agreements and call-offs (MP 12.2-05). The procurement officer records an agreement awarded to a supplier:
 * its items with fixed unit prices (and optional maximum quantities), its period and its ceiling; another person
 * approves it ({@value #WORKFLOW}). While it is in force, an approved purchase request line is awarded against it by a
 * call-off at the agreed price, without a canvass; the purchase order is then generated as for any award. A call-off is
 * refused outside the period, past an item's maximum quantity or past the ceiling, and when the line's item code or unit
 * differs from the agreement's item. The rules PCSO applies under RA 12009 are to be confirmed (CL-020).
 */
@Service
class FrameworkService {

    static final String WORKFLOW = "PROC_FRAMEWORK";
    static final int MAX_ITEMS = 200;

    private final JdbcClient jdbc;
    private final CanvassService canvass;
    private final QuotationRepository quotes;
    private final SupplierDirectory suppliers;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    FrameworkService(JdbcClient jdbc, CanvassService canvass, QuotationRepository quotes, SupplierDirectory suppliers, WorkflowApi workflow,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.canvass = canvass;
        this.quotes = quotes;
        this.suppliers = suppliers;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record ItemInput(String itemCode, String description, String unit, BigDecimal unitPrice, BigDecimal maxQuantity) {
    }

    record AgreementInput(String reference, String title, UUID supplierId, LocalDate startDate, LocalDate endDate, BigDecimal ceiling,
            List<ItemInput> items) {
    }

    record ItemView(UUID id, int lineNo, String itemCode, String description, String unit, BigDecimal unitPrice, BigDecimal maxQuantity,
            BigDecimal calledQuantity) {
    }

    record CallOffView(String prNo, int prLineNo, int itemLineNo, BigDecimal quantity, BigDecimal amount, Instant at) {
    }

    record AgreementView(UUID id, String reference, String title, UUID supplierId, String supplierCode, String supplierName, LocalDate startDate,
            LocalDate endDate, BigDecimal ceiling, BigDecimal calledOff, BigDecimal remaining, String status, boolean inForce, boolean preparedByMe,
            String decisionReason, List<ItemView> items, List<CallOffView> callOffs) {
    }

    // --- agreements ---

    @Transactional
    public AgreementView create(AgreementInput in) {
        access.require(CanvassService.MANAGE);
        var supplier = in.supplierId() == null ? null : suppliers.find(in.supplierId()).filter(SupplierDirectory.SupplierRef::active).orElse(null);
        var problems = new ArrayList<DomainException.Violation>();
        if (in.reference() == null || in.reference().isBlank() || in.reference().length() > 60) {
            problems.add(new DomainException.Violation("reference", "REQUIRED", "Give the contract or award reference (up to 60 characters)"));
        }
        if (in.title() == null || in.title().isBlank() || in.title().length() > 300) {
            problems.add(new DomainException.Violation("title", "REQUIRED", "Give the agreement a title (up to 300 characters)"));
        }
        if (supplier == null) {
            problems.add(new DomainException.Violation("supplierId", "SUPPLIER_NOT_ACTIVE", "Choose the awarded supplier from the supplier master"));
        }
        if (in.startDate() == null || in.endDate() == null || in.endDate().isBefore(in.startDate())) {
            problems.add(new DomainException.Violation("endDate", "INVALID_PERIOD", "Give the period, its end not before its start"));
        }
        if (in.ceiling() == null || in.ceiling().signum() <= 0 || in.ceiling().stripTrailingZeros().scale() > 2) {
            problems.add(new DomainException.Violation("ceiling", "INVALID_CEILING", "Give the ceiling, a positive amount in centavos"));
        }
        var items = in.items() == null ? List.<ItemInput>of() : in.items();
        if (items.isEmpty() || items.size() > MAX_ITEMS) {
            problems.add(new DomainException.Violation("items", "ITEMS", "List 1 to " + MAX_ITEMS + " items with their agreed prices"));
        }
        for (int i = 0; i < items.size(); i++) {
            var it = items.get(i);
            if (it.description() == null || it.description().isBlank() || it.unit() == null || it.unit().isBlank()) {
                problems.add(new DomainException.Violation("items[" + i + "]", "REQUIRED", "Item " + (i + 1) + ": describe it and give its unit"));
            }
            if (it.unitPrice() == null || it.unitPrice().signum() <= 0 || it.unitPrice().stripTrailingZeros().scale() > 2) {
                problems.add(new DomainException.Violation("items[" + i + "]", "INVALID_PRICE", "Item " + (i + 1) + ": a positive unit price in centavos"));
            }
            if (it.maxQuantity() != null && it.maxQuantity().signum() <= 0) {
                problems.add(new DomainException.Violation("items[" + i + "]", "INVALID_QUANTITY", "Item " + (i + 1) + ": a positive maximum quantity, or none"));
            }
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_AGREEMENT", "The framework agreement has errors", problems);
        }
        var ref = in.reference().trim();
        if (jdbc.sql("SELECT COUNT(*) FROM procurement.framework_agreement WHERE reference = :r").param("r", ref).query(Integer.class).single() > 0) {
            throw new Errors.Conflict("REFERENCE_TAKEN", "An agreement with reference " + ref + " is already recorded");
        }
        var id = UUID.randomUUID();
        var faId = jdbc.sql("""
                INSERT INTO procurement.framework_agreement (public_id, reference, title, supplier_id, start_date, end_date, ceiling, status, prepared_by,
                    created_at, row_version)
                OUTPUT inserted.id
                VALUES (:id, :ref, :t, :s, :f, :e, :c, 'DRAFT', :by, :at, 0)""").param("id", id).param("ref", ref).param("t", in.title().trim())
                .param("s", supplier.id()).param("f", in.startDate()).param("e", in.endDate()).param("c", in.ceiling()).param("by", currentUser.requireId())
                .param("at", utc(clock.now())).query(Long.class).single();
        for (int i = 0; i < items.size(); i++) {
            var it = items.get(i);
            jdbc.sql("""
                    INSERT INTO procurement.framework_item (public_id, agreement_id, line_no, item_code, description, unit, unit_price, max_quantity)
                    VALUES (NEWID(), :fa, :n, :code, :d, :u, :p, :m)""").param("fa", faId).param("n", i + 1)
                    .param("code", it.itemCode() == null || it.itemCode().isBlank() ? null : it.itemCode().trim().toUpperCase(Locale.ROOT))
                    .param("d", it.description().trim()).param("u", it.unit().trim()).param("p", it.unitPrice()).param("m", it.maxQuantity()).update();
        }
        audit.record(AuditEntry.of(Proc.MODULE, "framework", "FRAMEWORK_RECORDED").object("FrameworkAgreement", id).transactionRef(ref)
                .after(Map.of("supplier", supplier.code(), "ceiling", in.ceiling().toPlainString(), "items", items.size())).build());
        return get(id);
    }

    @Transactional
    public AgreementView submit(UUID id) {
        access.require(CanvassService.MANAGE);
        var a = get(id);
        if (!"DRAFT".equals(a.status()) || !a.preparedByMe()) {
            throw new Errors.Conflict("NOT_A_DRAFT", "Only its preparer submits a draft agreement");
        }
        var instance = workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Framework agreement " + a.reference() + " · " + a.supplierName(),
                a.ceiling(), "PHP", null, null, Set.of()));
        jdbc.sql("UPDATE procurement.framework_agreement SET status = 'PENDING', workflow_instance_id = :w, row_version = row_version + 1 WHERE public_id = :id")
                .param("w", instance).param("id", id).update();
        audit.record(AuditEntry.of(Proc.MODULE, "framework", "FRAMEWORK_SUBMITTED").object("FrameworkAgreement", id).transactionRef(a.reference()).build());
        return get(id);
    }

    /** Applies the approval outcome; a returned agreement goes back to draft. */
    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var id = UUID.fromString(e.documentRef());
        var status = switch (e.outcome()) {
            case APPROVED -> "ACTIVE";
            case REJECTED -> "REJECTED";
            case RETURNED, CANCELLED -> "DRAFT";
        };
        jdbc.sql("""
                UPDATE procurement.framework_agreement SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :r, row_version = row_version + 1
                WHERE public_id = :id""").param("s", status).param("by", "ACTIVE".equals(status) || "REJECTED".equals(status) ? e.actorUserId() : null)
                .param("at", "DRAFT".equals(status) ? null : utc(clock.now())).param("r", e.reason()).param("id", id).update();
        audit.record(AuditEntry.of(Proc.MODULE, "framework", "FRAMEWORK_" + e.outcome().name()).object("FrameworkAgreement", id).reason(e.reason()).build());
    }

    @Transactional
    public AgreementView terminate(UUID id, String reason) {
        access.require(CanvassService.MANAGE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason for ending the agreement early");
        }
        var n = jdbc.sql("UPDATE procurement.framework_agreement SET status = 'TERMINATED', decision_reason = :r, row_version = row_version + 1 "
                + "WHERE public_id = :id AND status = 'ACTIVE'").param("r", reason.trim()).param("id", id).update();
        if (n == 0) {
            throw new Errors.Conflict("NOT_ACTIVE", "Only an agreement in force can be ended");
        }
        audit.record(AuditEntry.of(Proc.MODULE, "framework", "FRAMEWORK_TERMINATED").object("FrameworkAgreement", id).reason(reason)
                .severity(AuditEntry.Severity.MEDIUM).build());
        return get(id);
    }

    @Transactional(readOnly = true)
    public List<AgreementView> list() {
        access.requireAny(Proc.READ); // agreements are entity-wide; their call-offs are filtered by office (Inc 166)
        return jdbc.sql("SELECT public_id FROM procurement.framework_agreement ORDER BY CASE status WHEN 'ACTIVE' THEN 0 ELSE 1 END, end_date DESC")
                .query(UUID.class).list().stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public AgreementView get(UUID id) {
        access.requireAny(Proc.READ);
        return view(id);
    }

    // --- call-offs ---

    /**
     * Awards an approved PR line to the agreement's supplier at the agreed price of {@code itemId}, for the line's whole
     * remaining quantity. The award then becomes a PO like any other.
     */
    @Transactional
    public AgreementView callOff(UUID agreementId, UUID itemId, UUID prLineId) {
        access.requireAny(CanvassService.MANAGE);
        var fa = jdbc.sql("SELECT id, reference, supplier_id, start_date, end_date, ceiling, status FROM procurement.framework_agreement WITH (UPDLOCK) "
                + "WHERE public_id = :id").param("id", agreementId).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getLong(3),
                        rs.getObject(4, LocalDate.class), rs.getObject(5, LocalDate.class), rs.getBigDecimal(6), rs.getString(7)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Framework agreement"));
        var today = clock.today();
        if (!"ACTIVE".equals(fa[6])) {
            throw new Errors.RuleViolation("FRAMEWORK_NOT_IN_FORCE", "The agreement is not approved and in force");
        }
        if (today.isBefore((LocalDate) fa[3]) || today.isAfter((LocalDate) fa[4])) {
            throw new Errors.RuleViolation("OUTSIDE_PERIOD", "Call-offs are made from " + fa[3] + " to " + fa[4]);
        }
        var item = jdbc.sql("SELECT id, line_no, item_code, unit, unit_price, max_quantity FROM procurement.framework_item WHERE public_id = :i AND agreement_id = :fa")
                .param("i", itemId).param("fa", fa[0]).query((rs, n) -> new Object[] {rs.getLong(1), rs.getInt(2), rs.getString(3), rs.getString(4),
                        rs.getBigDecimal(5), rs.getBigDecimal(6)}).optional().orElseThrow(() -> new Errors.NotFound("Item of the agreement"));
        var pr = canvass.approvedPrOf(prLineId, CanvassService.MANAGE);
        var line = CanvassService.line(pr, prLineId);
        var qty = line.remaining();
        if (qty.signum() <= 0) {
            throw new Errors.RuleViolation("LINE_CLOSED", "Line " + line.getLineNo() + " has nothing left to order");
        }
        if (item[2] != null && !item[2].equals(line.getItemCode())) {
            throw new Errors.RuleViolation("ITEM_MISMATCH", "Line " + line.getLineNo() + " requests " + (line.getItemCode() == null ? "an uncoded item" : line.getItemCode())
                    + "; the agreement's item is " + item[2]);
        }
        if (!((String) item[3]).equalsIgnoreCase(line.getUnit())) {
            throw new Errors.RuleViolation("UNIT_MISMATCH", "Line " + line.getLineNo() + " is in " + line.getUnit() + "; the agreement prices " + item[3]);
        }
        if (item[5] != null) {
            var called = jdbc.sql("SELECT COALESCE(SUM(quantity), 0) FROM procurement.framework_call_off WHERE item_id = :i").param("i", item[0])
                    .query(BigDecimal.class).single();
            if (called.add(qty).compareTo((BigDecimal) item[5]) > 0) {
                throw new Errors.RuleViolation("ABOVE_MAX_QUANTITY", "Item " + item[1] + " allows " + ((BigDecimal) item[5]).stripTrailingZeros().toPlainString()
                        + " in all; " + called.stripTrailingZeros().toPlainString() + " are already called off");
            }
        }
        var price = (BigDecimal) item[4];
        var amount = price.multiply(qty).setScale(2, RoundingMode.HALF_UP);
        var used = jdbc.sql("SELECT COALESCE(SUM(amount), 0) FROM procurement.framework_call_off WHERE agreement_id = :fa").param("fa", fa[0])
                .query(BigDecimal.class).single();
        if (used.add(amount).compareTo((BigDecimal) fa[5]) > 0) {
            throw new Errors.RuleViolation("ABOVE_CEILING", "This call-off of " + amount.toPlainString() + " would pass the ceiling; "
                    + ((BigDecimal) fa[5]).subtract(used).setScale(2, RoundingMode.HALF_UP).toPlainString() + " remains");
        }
        // the agreed price stands as the line's quotation, and the line is awarded to the agreement's supplier
        var supplierId = (long) fa[2];
        var q = quotes.findByPrLineIdAndSupplierId(line.getId(), supplierId).orElseGet(() -> new Quotation(line.getId(), supplierId));
        q.quote(price, null, "Framework agreement " + fa[1], currentUser.requireId(), clock.now());
        quotes.save(q);
        line.awarded(supplierId, price, "Call-off under framework agreement " + fa[1], currentUser.requireId(), clock.now());
        jdbc.sql("""
                INSERT INTO procurement.framework_call_off (agreement_id, item_id, pr_line_id, quantity, amount, called_by, called_at)
                VALUES (:fa, :i, :l, :q, :a, :by, :at)""").param("fa", fa[0]).param("i", item[0]).param("l", line.getId()).param("q", qty).param("a", amount)
                .param("by", currentUser.requireId()).param("at", utc(clock.now())).update();
        audit.record(AuditEntry.of(Proc.MODULE, "framework", "FRAMEWORK_CALL_OFF").object("FrameworkAgreement", agreementId).transactionRef(pr.getPrNo())
                .after(Map.of("line", line.getLineNo(), "item", item[1], "quantity", qty.toPlainString(), "amount", amount.toPlainString())).build());
        return view(agreementId);
    }

    // --- views ---

    private AgreementView view(UUID id) {
        var me = currentUser.requireId();
        var today = clock.today();
        var a = jdbc.sql("""
                SELECT id, reference, title, supplier_id, start_date, end_date, ceiling, status, prepared_by, decision_reason
                FROM procurement.framework_agreement WHERE public_id = :id""").param("id", id).query((rs, n) -> new Object[] {rs.getLong(1),
                        rs.getString(2), rs.getString(3), rs.getLong(4), rs.getObject(5, LocalDate.class), rs.getObject(6, LocalDate.class),
                        rs.getBigDecimal(7), rs.getString(8), rs.getLong(9), rs.getString(10)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Framework agreement"));
        var faId = (long) a[0];
        var items = jdbc.sql("""
                SELECT i.public_id, i.line_no, i.item_code, i.description, i.unit, i.unit_price, i.max_quantity,
                    (SELECT COALESCE(SUM(c.quantity), 0) FROM procurement.framework_call_off c WHERE c.item_id = i.id)
                FROM procurement.framework_item i WHERE i.agreement_id = :fa ORDER BY i.line_no""").param("fa", faId)
                .query((rs, n) -> new ItemView(rs.getObject(1, UUID.class), rs.getInt(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getBigDecimal(6).setScale(2, RoundingMode.HALF_UP), rs.getBigDecimal(7) == null ? null : rs.getBigDecimal(7).stripTrailingZeros(),
                        rs.getBigDecimal(8).stripTrailingZeros())).list();
        // a branch user sees the call-offs of their offices' PRs; the agreement's balance stays entity-wide (Inc 166)
        var scope = access.scopeOf(Proc.READ).isEmpty() ? access.scopeOf(CanvassService.MANAGE) : access.scopeOf(Proc.READ);
        var f = OfficeFilter.of(scope, "pr.org_unit_id", "pr.fund_code", "sc");
        var calls = jdbc.sql("""
                SELECT pr.pr_no, l.line_no, i.line_no, c.quantity, c.amount, c.called_at
                FROM procurement.framework_call_off c JOIN procurement.pr_line l ON l.id = c.pr_line_id
                JOIN procurement.purchase_request pr ON pr.id = l.pr_id JOIN procurement.framework_item i ON i.id = c.item_id
                WHERE c.agreement_id = :fa AND\s""" + f.sql() + " ORDER BY c.called_at").param("fa", faId).params(f.params())
                .query((rs, n) -> new CallOffView(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getBigDecimal(4).stripTrailingZeros(),
                        rs.getBigDecimal(5).setScale(2, RoundingMode.HALF_UP), rs.getObject(6, LocalDateTime.class).toInstant(ZoneOffset.UTC))).list();
        var used = jdbc.sql("SELECT COALESCE(SUM(amount), 0) FROM procurement.framework_call_off WHERE agreement_id = :fa").param("fa", faId)
                .query(BigDecimal.class).single().setScale(2, RoundingMode.HALF_UP);
        var ceiling = ((BigDecimal) a[6]).setScale(2, RoundingMode.HALF_UP);
        var supplier = suppliers.findById((long) a[3]).orElseThrow();
        var inForce = "ACTIVE".equals(a[7]) && !today.isBefore((LocalDate) a[4]) && !today.isAfter((LocalDate) a[5]);
        return new AgreementView(id, (String) a[1], (String) a[2], supplier.publicId(), supplier.code(), supplier.name(), (LocalDate) a[4], (LocalDate) a[5],
                ceiling, used, ceiling.subtract(used), (String) a[7], inForce, (long) a[8] == me, (String) a[9], items, calls);
    }

    private static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }
}
