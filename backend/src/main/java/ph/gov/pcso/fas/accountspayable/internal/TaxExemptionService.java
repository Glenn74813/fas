package ph.gov.pcso.fas.accountspayable.internal;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;

/**
 * Exemptions from withholding (TOR 11.3): a supplier's certificate (BIR Certificate of Tax Exemption, BOI or PEZA
 * registration, treaty relief) recorded by one person and approved by another. On a voucher dated within an approved
 * exemption, the taxes it covers are not withheld and the voucher names the certificate.
 */
@Service
class TaxExemptionService {

    static final String PREPARE = "ap:tax:prepare";
    static final String APPROVE = "ap:tax:approve";

    private final JdbcClient jdbc;
    private final SupplierDirectory suppliers;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final AuditTrail audit;

    TaxExemptionService(JdbcClient jdbc, SupplierDirectory suppliers, AccessGuard access, CurrentUser currentUser, AuditTrail audit) {
        this.jdbc = jdbc;
        this.suppliers = suppliers;
        this.access = access;
        this.currentUser = currentUser;
        this.audit = audit;
    }

    record Input(UUID supplierId, String certificateNo, String issuedBy, String legalBasis, List<String> taxCodes, LocalDate validFrom, LocalDate validTo) {
    }

    record ExemptionView(UUID id, UUID supplierId, String supplierCode, String supplierName, String certificateNo, String issuedBy, String legalBasis,
            List<String> taxCodes, LocalDate validFrom, LocalDate validTo, String status, String recordedBy, Instant recordedAt, String decidedBy,
            Instant decidedAt, String decisionReason, boolean recordedByMe) {
    }

    /** The approved exemption in force for a supplier on a date: its row id, certificate and the codes it covers (empty = all). */
    record InForce(long id, String certificateNo, Set<String> taxCodes) {

        boolean covers(String code) {
            return taxCodes.isEmpty() || taxCodes.contains(code);
        }
    }

    @Transactional
    public ExemptionView record(Input in) {
        access.require(PREPARE);
        if (in.supplierId() == null || blank(in.certificateNo()) || blank(in.issuedBy()) || blank(in.legalBasis()) || in.validFrom() == null) {
            throw new Errors.RuleViolation("EXEMPTION_INCOMPLETE", "Give the supplier, the certificate number, who issued it, its legal basis and the date it takes effect");
        }
        if (in.validTo() != null && in.validTo().isBefore(in.validFrom())) {
            throw new Errors.RuleViolation("EXEMPTION_PERIOD", "The exemption cannot end before it starts");
        }
        var s = suppliers.find(in.supplierId()).orElseThrow(() -> new Errors.NotFound("Supplier"));
        var codes = in.taxCodes() == null ? "" : in.taxCodes().stream().map(String::trim).filter(c -> !c.isEmpty()).map(String::toUpperCase)
                .collect(Collectors.joining(","));
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO ap.tax_exemption (public_id, supplier_id, certificate_no, issued_by, legal_basis, tax_codes, valid_from, valid_to, status,
                                              recorded_by, recorded_at, row_version)
                VALUES (:id, :s, :no, :by, :basis, :codes, :from, :to, 'PENDING', :user, SYSUTCDATETIME(), 0)""")
                .param("id", id).param("s", s.id()).param("no", in.certificateNo().trim()).param("by", in.issuedBy().trim())
                .param("basis", in.legalBasis().trim()).param("codes", codes.isEmpty() ? null : codes).param("from", in.validFrom())
                .param("to", in.validTo()).param("user", currentUser.requireId()).update();
        audit.record(AuditEntry.of(VoucherService.MODULE, "tax-exemption", "TAX_EXEMPTION_RECORDED").object("TaxExemption", id)
                .transactionRef(s.code()).after(Map.of("certificate", in.certificateNo().trim(), "codes", codes.isEmpty() ? "ALL" : codes)).build());
        return get(id);
    }

    /** Approve or reject (by someone other than who recorded it), or revoke an approved exemption. */
    @Transactional
    public ExemptionView decide(UUID id, String decision, String reason) {
        access.require(APPROVE);
        var row = get(id);
        var user = currentUser.requireId();
        var to = switch (decision == null ? "" : decision) {
            case "APPROVE" -> "APPROVED";
            case "REJECT" -> "REJECTED";
            case "REVOKE" -> "REVOKED";
            default -> throw new Errors.RuleViolation("INVALID_DECISION", "Decide APPROVE, REJECT or REVOKE");
        };
        var from = "REVOKED".equals(to) ? "APPROVED" : "PENDING";
        if (!from.equals(row.status())) {
            throw new Errors.Conflict("EXEMPTION_STATE", "The exemption is " + row.status().toLowerCase());
        }
        if (!"APPROVED".equals(to) && blank(reason)) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason");
        }
        if (row.recordedByMe()) {
            throw new Errors.RuleViolation("SOD_SAME_USER", "Someone other than who recorded the exemption decides on it");
        }
        jdbc.sql("UPDATE ap.tax_exemption SET status = :to, decided_by = :u, decided_at = SYSUTCDATETIME(), decision_reason = :r, row_version = row_version + 1 "
                + "WHERE public_id = :id AND status = :from").param("to", to).param("u", user).param("r", blank(reason) ? null : reason.trim())
                .param("id", id).param("from", from).update();
        audit.record(AuditEntry.of(VoucherService.MODULE, "tax-exemption", "TAX_EXEMPTION_" + to).object("TaxExemption", id)
                .transactionRef(row.supplierCode()).reason(reason).build());
        return get(id);
    }

    @Transactional(readOnly = true)
    public List<ExemptionView> list(UUID supplierId) {
        access.require(VoucherService.READ);
        Long s = supplierId == null ? null : suppliers.find(supplierId).map(SupplierDirectory.SupplierRef::id).orElse(-1L);
        return jdbc.sql(SELECT + " WHERE (:s IS NULL OR e.supplier_id = :s) ORDER BY e.valid_from DESC, e.id DESC").param("s", s)
                .query((rs, n) -> map(rs)).list();
    }

    @Transactional(readOnly = true)
    public ExemptionView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE e.public_id = :id").param("id", id).query((rs, n) -> map(rs)).optional()
                .orElseThrow(() -> new Errors.NotFound("Tax exemption"));
    }

    /** The approved exemption in force for the supplier on the date, if any (the latest to start wins). */
    Optional<InForce> inForce(long supplierId, LocalDate date) {
        return jdbc.sql("""
                SELECT TOP 1 id, certificate_no, tax_codes FROM ap.tax_exemption
                WHERE supplier_id = :s AND status = 'APPROVED' AND valid_from <= :d AND (valid_to IS NULL OR valid_to >= :d)
                ORDER BY valid_from DESC, id DESC""").param("s", supplierId).param("d", date)
                .query((rs, n) -> new InForce(rs.getLong(1), rs.getString(2), rs.getString(3) == null ? Set.of()
                        : Set.copyOf(Arrays.asList(rs.getString(3).split(","))))).optional();
    }

    Optional<String> certificateOf(Long exemptionId) {
        if (exemptionId == null) {
            return Optional.empty();
        }
        return jdbc.sql("SELECT certificate_no + N' (' + issued_by + N')' FROM ap.tax_exemption WHERE id = :id").param("id", exemptionId)
                .query(String.class).optional();
    }

    private static final String SELECT = """
            SELECT e.public_id, e.supplier_id, e.certificate_no, e.issued_by, e.legal_basis, e.tax_codes, e.valid_from, e.valid_to, e.status,
                   r.display_name, e.recorded_at, d.display_name, e.decided_at, e.decision_reason, e.recorded_by
            FROM ap.tax_exemption e JOIN iam.fas_user r ON r.id = e.recorded_by LEFT JOIN iam.fas_user d ON d.id = e.decided_by""";

    private ExemptionView map(java.sql.ResultSet rs) throws java.sql.SQLException {
        var s = suppliers.findById(rs.getLong(2)).orElseThrow();
        var codes = rs.getString(6);
        var me = ph.gov.pcso.fas.shared.context.RequestContext.current().actorUserId();
        return new ExemptionView(rs.getObject(1, UUID.class), s.publicId(), s.code(), s.name(), rs.getString(3), rs.getString(4), rs.getString(5),
                codes == null ? List.of() : List.of(codes.split(",")), rs.getObject(7, LocalDate.class), rs.getObject(8, LocalDate.class), rs.getString(9),
                rs.getString(10), rs.getTimestamp(11).toInstant(), rs.getString(12), rs.getTimestamp(13) == null ? null : rs.getTimestamp(13).toInstant(),
                rs.getString(14), me != null && me == rs.getLong(15));
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
