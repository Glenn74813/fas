package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.procurement.PurchaseOrderApi;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * Late-delivery penalties beyond the single invoice (TOR 13.13, 13.14): the time extensions, force majeure and
 * suspensions granted on a purchase order (recorded by the AP clerk, approved by someone holding ap:penalty:approve, and
 * only then moving the delivery date the penalty counts from), and the penalty report: every penalty computed, set and
 * approved, and the damages accruing on goods still undelivered past their delivery date, per PO, with the contracts
 * whose damages reach the share at which PCSO may rescind them.
 */
@Service
class PenaltyRegister {

    static final String APPROVE = "ap:penalty:approve";
    static final List<String> KINDS = List.of("TIME_EXTENSION", "FORCE_MAJEURE", "SUSPENSION");

    private final JdbcClient jdbc;
    private final PurchaseOrderApi orders;
    private final ConfigLookup config;
    private final com.fasterxml.jackson.databind.ObjectMapper json;
    private final DeliveryPenaltyService penalties;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    PenaltyRegister(JdbcClient jdbc, PurchaseOrderApi orders, ConfigLookup config, com.fasterxml.jackson.databind.ObjectMapper json,
            DeliveryPenaltyService penalties, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.orders = orders;
        this.config = config;
        this.json = json;
        this.penalties = penalties;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    // --- extensions ---

    record ExtensionInput(UUID poId, String kind, Integer days, String reference, String reason) {
    }

    record Extension(UUID id, UUID poId, String poNo, String supplierName, LocalDate expectedDelivery, String kind, int days, String reference, String reason,
            String status, String recordedBy, java.time.Instant recordedAt, String decidedBy, java.time.Instant decidedAt, String decisionReason, boolean mine) {
    }

    @Transactional
    public Extension record(ExtensionInput in) {
        access.requireAny(InvoiceMatchService.CREATE);
        var po = in == null || in.poId() == null ? null : orders.find(in.poId()).orElse(null);
        if (po == null) {
            throw new Errors.NotFound("Purchase order");
        }
        access.requireRecord(InvoiceMatchService.CREATE, po.orgUnitId(), po.fundCode(), "Purchase order");
        var kind = in.kind() == null ? "" : in.kind().trim().toUpperCase(Locale.ROOT);
        if (!KINDS.contains(kind)) {
            throw new Errors.RuleViolation("INVALID_KIND", "Choose a time extension, force majeure or a suspension of work");
        }
        if (in.days() == null || in.days() < 1 || in.days() > 365) {
            throw new Errors.RuleViolation("INVALID_DAYS", "The extension is from 1 to 365 calendar days");
        }
        if (blank(in.reference()) == null || in.reference().trim().length() > 100 || blank(in.reason()) == null || in.reason().trim().length() > 1000) {
            throw new Errors.RuleViolation("REQUIRED", "Give the extension order or notice (up to 100 characters) and why it was granted");
        }
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO ap.delivery_extension (public_id, po_id, kind, days, reference, reason, status, recorded_by, recorded_at, row_version)
                VALUES (:id, :po, :k, :d, :ref, :why, 'PENDING', :by, :at, 0)""").param("id", id).param("po", po.id()).param("k", kind)
                .param("d", in.days()).param("ref", in.reference().trim()).param("why", in.reason().trim()).param("by", currentUser.requireId())
                .param("at", now()).update();
        audit.record(AuditEntry.of(VoucherService.MODULE, "penalty", "DELIVERY_EXTENSION_RECORDED").object("PurchaseOrder", po.poNo())
                .reason(in.reason().trim()).after(Map.of("kind", kind, "days", in.days(), "reference", in.reference().trim())).build());
        return get(id);
    }

    /** Approves or rejects a recorded extension; never by who recorded it. */
    @Transactional
    public Extension decide(UUID id, boolean approve, String reason) {
        access.requireAny(APPROVE);
        var at = jdbc.sql("SELECT po.org_unit_id, po.fund_code FROM ap.delivery_extension e JOIN procurement.purchase_order po ON po.id = e.po_id"
                + " WHERE e.public_id = :id").param("id", id).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Extension"));
        access.requireRecord(APPROVE, (Long) at[0], (String) at[1], "Extension"); // the PO's office (Inc 165)
        var e = get(id);
        if (!e.status().equals("PENDING")) {
            throw new Errors.Conflict("EXTENSION_STATUS", "This extension is already " + e.status().toLowerCase(Locale.ROOT));
        }
        if (e.mine()) {
            throw new Errors.Forbidden("Someone other than who recorded the extension decides it");
        }
        if (!approve && blank(reason) == null) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the extension is rejected");
        }
        jdbc.sql("""
                UPDATE ap.delivery_extension SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :why, row_version = row_version + 1
                WHERE public_id = :id AND status = 'PENDING'""").param("s", approve ? "APPROVED" : "REJECTED").param("by", currentUser.requireId())
                .param("at", now()).param("why", blank(reason)).param("id", id).update();
        audit.record(AuditEntry.of(VoucherService.MODULE, "penalty", approve ? "DELIVERY_EXTENSION_APPROVED" : "DELIVERY_EXTENSION_REJECTED")
                .object("PurchaseOrder", e.poNo()).reason(blank(reason)).build());
        return get(id);
    }

    private static final String EXT = """
            SELECT e.public_id, po.public_id, po.po_no, s.name, po.expected_delivery, e.kind, e.days, e.reference, e.reason, e.status,
                   ru.display_name, e.recorded_at, du.display_name, e.decided_at, e.decision_reason, e.recorded_by
            FROM ap.delivery_extension e JOIN procurement.purchase_order po ON po.id = e.po_id JOIN sup.v_supplier s ON s.id = po.supplier_id
            LEFT JOIN iam.fas_user ru ON ru.id = e.recorded_by LEFT JOIN iam.fas_user du ON du.id = e.decided_by
            """;

    private Extension get(UUID id) {
        return jdbc.sql(EXT + " WHERE e.public_id = :id").param("id", id).query(this::extension).optional()
                .orElseThrow(() -> new Errors.NotFound("Extension"));
    }

    private Extension extension(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new Extension(UUID.fromString(rs.getString(1)), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getString(4),
                rs.getObject(5, LocalDate.class), rs.getString(6), rs.getInt(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11),
                utc(rs.getObject(12, LocalDateTime.class)), rs.getString(13), utc(rs.getObject(14, LocalDateTime.class)), rs.getString(15),
                rs.getLong(16) == currentUser.requireId());
    }

    @Transactional(readOnly = true)
    public List<Extension> extensions(String status) {
        var f = OfficeFilter.of(access.requireAny(VoucherService.READ), "po.org_unit_id", "po.fund_code", "sc");
        var st = blank(status) == null ? null : status.trim().toUpperCase(Locale.ROOT);
        return jdbc.sql(EXT + " WHERE (:st IS NULL OR e.status = :st) AND " + f.sql() + " ORDER BY e.id DESC OFFSET 0 ROWS FETCH NEXT 500 ROWS ONLY")
                .params(f.params()).param("st", st)
                .query(this::extension).list();
    }

    // --- penalty report ---

    record PenaltyRow(UUID invoiceId, String invoiceNo, String poNo, String supplierName, String fundCode, BigDecimal computed, BigDecimal finalAmount,
            String reason, String status, String preparedBy, java.time.Instant preparedAt, String decidedBy, java.time.Instant decidedAt, String dvNo) {
    }

    /** Damages accruing on a PO line past its delivery date and not yet delivered (an estimate until delivery). */
    record AccruingRow(UUID poId, String poNo, String supplierName, String fundCode, LocalDate dueDate, int extensionDays, int lineNo, String description,
            BigDecimal undeliveredValue, long daysLate, BigDecimal accruing) {
    }

    /** Per contract: price, damages approved and accruing, and whether they reach the share at which PCSO may rescind. */
    record ContractRow(UUID poId, String poNo, String supplierName, BigDecimal contractPrice, BigDecimal approved, BigDecimal accruing,
            BigDecimal threshold, boolean rescissionReached) {
    }

    record Report(LocalDate asOf, String basis, BigDecimal ratePerDay, BigDecimal maxRatio, BigDecimal rescissionRatio, List<PenaltyRow> penalties,
            List<AccruingRow> accruing, List<ContractRow> contracts, BigDecimal approvedTotal, BigDecimal accruingTotal) {
    }

    @Transactional(readOnly = true)
    public Report report(LocalDate asOf, LocalDate from, LocalDate to) {
        var visible = access.requireAny(VoucherService.READ);
        var of = OfficeFilter.of(visible, "i.org_unit_id", "i.fund_code", "sc");
        var date = asOf == null ? clock.today() : asOf;
        var t = to == null ? date : to;
        var f = from == null ? LocalDate.of(t.getYear(), 1, 1) : from;
        var setting = config.effective(DeliveryPenaltyService.RULE_KEY, date);
        var rule = setting.isPresent() ? DeliveryPenaltyService.parse(setting.get().value(), json) : DeliveryPenaltyService.STATUTORY;
        var basis = setting.isPresent() ? "PCSO's approved late-delivery penalty rule" : DeliveryPenaltyService.STATUTORY_BASIS;
        var rows = jdbc.sql("""
                SELECT i.public_id, i.invoice_no, i.po_no, s.name, i.fund_code, p.computed_amount, p.final_amount, p.reason, p.status,
                       pu.display_name, p.prepared_at, du.display_name, p.decided_at, dv.dv_no
                FROM ap.delivery_penalty p JOIN ap.supplier_invoice i ON i.id = p.invoice_id JOIN sup.v_supplier s ON s.id = i.supplier_id
                LEFT JOIN iam.fas_user pu ON pu.id = p.prepared_by LEFT JOIN iam.fas_user du ON du.id = p.decided_by
                LEFT JOIN ap.disbursement_voucher dv ON dv.id = i.dv_id
                WHERE CAST(DATEADD(HOUR, 8, p.prepared_at) AS DATE) BETWEEN :f AND :t AND\s""" + of.sql() + """

                ORDER BY p.prepared_at DESC""").params(of.params()).param("f", f).param("t", t)
                .query((rs, n) -> new PenaltyRow(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        PaymentProcessing.money(rs.getBigDecimal(6)), PaymentProcessing.money(rs.getBigDecimal(7)), rs.getString(8), rs.getString(9),
                        rs.getString(10), utc(rs.getObject(11, LocalDateTime.class)), rs.getString(12), utc(rs.getObject(13, LocalDateTime.class)), rs.getString(14)))
                .list();
        var accruing = new ArrayList<AccruingRow>();
        var contracts = new ArrayList<ContractRow>();
        for (var po : orders.receivable()) {
            if (!visible.allows(po.orgUnitId(), po.fundCode())) {
                continue; // another office's contract (Inc 165)
            }
            var ext = penalties.extensionDays(po.id());
            var due = po.expectedDelivery().plusDays(ext);
            var supplier = jdbc.sql("SELECT name FROM sup.v_supplier WHERE id = :id").param("id", po.supplierId()).query(String.class).single();
            var late = Math.max(0, ChronoUnit.DAYS.between(due, date) - rule.grace());
            var poAccruing = BigDecimal.ZERO;
            if (late > 0) {
                for (var l : po.lines()) {
                    if (l.undelivered().signum() <= 0) {
                        continue;
                    }
                    var value = l.undelivered().multiply(l.unitPrice()).setScale(2, RoundingMode.HALF_UP);
                    var amount = value.multiply(rule.ratePerDay()).multiply(BigDecimal.valueOf(late)).setScale(2, RoundingMode.HALF_UP);
                    accruing.add(new AccruingRow(po.publicId(), po.poNo(), supplier, po.fundCode(), due, ext, l.lineNo(), l.description(), value, late, amount));
                    poAccruing = poAccruing.add(amount);
                }
            }
            var price = po.lines().stream().map(l -> l.quantity().multiply(l.unitPrice())).reduce(BigDecimal.ZERO, BigDecimal::add)
                    .setScale(2, RoundingMode.HALF_UP);
            var approved = jdbc.sql("""
                    SELECT COALESCE(SUM(p.final_amount), 0) FROM ap.delivery_penalty p JOIN ap.supplier_invoice i ON i.id = p.invoice_id
                    WHERE i.po_id = :po AND p.status = 'APPROVED'""").param("po", po.publicId()).query(BigDecimal.class).single();
            if (approved.signum() > 0 || poAccruing.signum() > 0) {
                var threshold = price.multiply(rule.rescission()).setScale(2, RoundingMode.HALF_UP);
                contracts.add(new ContractRow(po.publicId(), po.poNo(), supplier, price, PaymentProcessing.money(approved), poAccruing, threshold,
                        approved.add(poAccruing).compareTo(threshold) >= 0));
            }
        }
        return new Report(date, basis, rule.ratePerDay(), rule.maxRatio(), rule.rescission(), rows, accruing, contracts,
                PaymentProcessing.sum(rows.stream().filter(r -> r.status().equals("APPROVED")).toList(), PenaltyRow::finalAmount),
                PaymentProcessing.sum(accruing, AccruingRow::accruing));
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
    }

    private static java.time.Instant utc(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
