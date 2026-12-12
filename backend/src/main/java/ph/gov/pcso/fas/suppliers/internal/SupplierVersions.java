package ph.gov.pcso.fas.suppliers.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Effective-dated versions of a supplier's details (TOR 12.8, {@code sup.supplier_version}): every approved change is a
 * new version with the date it takes effect. Versions are never rewritten (a database trigger refuses it); only their
 * {@code applied} mark changes once the supplier row carries them.
 */
@Component
class SupplierVersions {

    record Version(long supplierId, int versionNo, LocalDate effectiveFrom, SupplierService.Details details, boolean correction,
            boolean applied, Instant recordedAt, String approvedBy) {
    }

    private static final String COLUMNS = """
            v.supplier_id, v.version_no, v.effective_from, v.name, v.trade_name, v.supplier_type, v.tin, v.vat_status, v.address, v.email,
            v.phone, v.philgeps_no, v.contact_person, v.fax, v.payment_terms_days, v.account_group, v.tax_category, v.reconciliation_account,
            v.correction, v.applied, v.recorded_at, u.display_name""";

    private final JdbcClient jdbc;

    SupplierVersions(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(long supplierId, LocalDate effectiveFrom, SupplierService.Details d, boolean correction, Long changeId, Long approver,
            Instant now, boolean applied) {
        int next = jdbc.sql("SELECT ISNULL(MAX(version_no), 0) + 1 FROM sup.supplier_version WITH (UPDLOCK, HOLDLOCK) WHERE supplier_id = :s")
                .param("s", supplierId).query(Integer.class).single();
        jdbc.sql("""
                INSERT INTO sup.supplier_version (supplier_id, version_no, effective_from, name, trade_name, supplier_type, tin, vat_status,
                    address, contact_person, email, phone, fax, philgeps_no, payment_terms_days, account_group, tax_category,
                    reconciliation_account, correction, change_id, approved_by, recorded_at, applied)
                VALUES (:s, :n, :eff, :name, :trade, :type, :tin, :vat, :address, :contact, :email, :phone, :fax, :philgeps, :terms, :grp, :tax,
                    :recon, :corr, :change, :by, :at, :applied)""")
                .param("s", supplierId).param("n", next).param("eff", effectiveFrom).param("name", d.name()).param("trade", text(d.tradeName()))
                .param("type", d.supplierType()).param("tin", text(d.tin())).param("vat", d.vatStatus()).param("address", text(d.address()))
                .param("contact", text(d.contactPerson())).param("email", text(d.email())).param("phone", text(d.phone())).param("fax", text(d.fax()))
                .param("philgeps", text(d.philgepsNo())).param("terms", new SqlParameterValue(Types.INTEGER, d.paymentTermsDays()))
                .param("grp", d.accountGroup()).param("tax", text(d.taxCategory())).param("recon", text(d.reconciliationAccount()))
                .param("corr", correction).param("change", new SqlParameterValue(Types.BIGINT, changeId))
                .param("by", new SqlParameterValue(Types.BIGINT, approver)).param("at", Timestamp.from(now)).param("applied", applied).update();
    }

    /** The version in force on {@code date}: the latest effective on or before it; before the first, the first. */
    Optional<Version> inForce(long supplierId, LocalDate date) {
        var v = jdbc.sql("SELECT TOP 1 " + COLUMNS + " FROM sup.supplier_version v LEFT JOIN iam.fas_user u ON u.id = v.approved_by"
                + " WHERE v.supplier_id = :s AND v.effective_from <= :d ORDER BY v.effective_from DESC, v.version_no DESC")
                .param("s", supplierId).param("d", date).query(SupplierVersions::map).optional();
        if (v.isPresent()) {
            return v;
        }
        return jdbc.sql("SELECT TOP 1 " + COLUMNS + " FROM sup.supplier_version v LEFT JOIN iam.fas_user u ON u.id = v.approved_by"
                + " WHERE v.supplier_id = :s ORDER BY v.effective_from, v.version_no").param("s", supplierId).query(SupplierVersions::map).optional();
    }

    /** The latest version recorded (it may be scheduled for a later date). */
    Optional<Version> latest(long supplierId) {
        return jdbc.sql("SELECT TOP 1 " + COLUMNS + " FROM sup.supplier_version v LEFT JOIN iam.fas_user u ON u.id = v.approved_by"
                + " WHERE v.supplier_id = :s ORDER BY v.version_no DESC").param("s", supplierId).query(SupplierVersions::map).optional();
    }

    List<Version> all(long supplierId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM sup.supplier_version v LEFT JOIN iam.fas_user u ON u.id = v.approved_by"
                + " WHERE v.supplier_id = :s ORDER BY v.effective_from DESC, v.version_no DESC").param("s", supplierId).query(SupplierVersions::map).list();
    }

    /** Suppliers with a version or status change that has come into force but is not on the supplier row yet. */
    List<Long> due(LocalDate today) {
        return jdbc.sql("""
                SELECT supplier_id FROM sup.supplier_version WHERE applied = 0 AND effective_from <= :d
                UNION SELECT supplier_id FROM sup.supplier_status_history WHERE applied = 0 AND effective_from <= :d""")
                .param("d", today).query(Long.class).list();
    }

    void markApplied(long supplierId, LocalDate today) {
        jdbc.sql("UPDATE sup.supplier_version SET applied = 1 WHERE supplier_id = :s AND applied = 0 AND effective_from <= :d")
                .param("s", supplierId).param("d", today).update();
    }

    private static Version map(ResultSet rs, int n) throws SQLException {
        var terms = rs.getObject(15) == null ? null : rs.getInt(15);
        var d = new SupplierService.Details(rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9),
                rs.getString(10), rs.getString(11), rs.getString(12), rs.getString(13), rs.getString(14), terms, rs.getString(16), rs.getString(17),
                rs.getString(18));
        return new Version(rs.getLong(1), rs.getInt(2), rs.getObject(3, LocalDate.class), d, rs.getBoolean(19), rs.getBoolean(20),
                rs.getTimestamp(21).toInstant(), rs.getString(22));
    }

    private static SqlParameterValue text(String s) {
        return new SqlParameterValue(Types.NVARCHAR, s);
    }
}
