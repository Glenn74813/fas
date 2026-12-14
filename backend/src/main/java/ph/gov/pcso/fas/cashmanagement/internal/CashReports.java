package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.OfficeFilter;

/**
 * Cash disbursement reports (TOR 10.1.14(5), (13)): the Cash Disbursement Record of petty cash and of vouchers paid in
 * cash, in date order with a running total per book, and the Report of Cash Disbursed summarised by book and account.
 * Cancelled petty cash vouchers are listed but not counted.
 */
@Service
class CashReports {

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final ReportingDimensions dimensions;
    private final ph.gov.pcso.fas.organization.OrgDirectory units;

    CashReports(JdbcClient jdbc, AccessGuard access, ReportingDimensions dimensions, ph.gov.pcso.fas.organization.OrgDirectory units) {
        this.units = units;
        this.jdbc = jdbc;
        this.access = access;
        this.dimensions = dimensions;
    }

    /**
     * {@code book}: the petty cash fund, or the cash account the disbursing officer paid vouchers from; {@code officeCode}
     * the responsibility center (the petty cash fund's office, or the voucher's).
     */
    record DisbursementRow(UUID id, LocalDate date, String reference, String source, String book, String fundCode, String payee, String purpose,
            String accountCode, BigDecimal amount, String status, BigDecimal runningTotal, String officeCode, UUID dvId) {
    }

    /** {@code coverage}: the reporting dimension covered (TOR 1.2), empty for all offices. */
    record CashDisbursementRecord(LocalDate from, LocalDate to, String fundCode, List<DisbursementRow> rows, BigDecimal total, String coverage) {
    }

    record DisbursedRow(String source, String book, String fundCode, String accountCode, long vouchers, BigDecimal amount) {
    }

    record CashDisbursed(LocalDate from, LocalDate to, String fundCode, List<DisbursedRow> rows, BigDecimal total, String coverage) {
    }

    /**
     * Every cash payment of the period: petty cash vouchers per petty cash fund, and vouchers the disbursing officer
     * paid in cash per cash account, each book with its running total.
     */
    @Transactional(readOnly = true)
    public CashDisbursementRecord disbursementRecord(LocalDate from, LocalDate to, String fundCode) {
        return disbursementRecord(from, to, fundCode, ReportingDimensions.By.ALL);
    }

    /**
     * As above for the offices under a unit of a reporting dimension (TOR 1.2): a petty cash fund's office, or the
     * office of the voucher paid in cash.
     */
    @Transactional(readOnly = true)
    public CashDisbursementRecord disbursementRecord(LocalDate from, LocalDate to, String fundCode, ReportingDimensions.By dimension) {
        var visible = access.requireAny(CollectionService.REPORT);
        var pcf = OfficeFilter.of(visible, "f.org_unit_id", "f.fund_code", "cdp");
        var cpv = OfficeFilter.of(visible, "dv.org_unit_id", "p.fund_code", "cdv");
        range(from, to);
        var by = dimensions.filter(dimension, to);
        var fund = upper(fundCode);
        var raw = jdbc.sql("""
                SELECT x.* FROM (
                    SELECT v.public_id AS id, v.pcv_date AS d, v.pcv_no AS ref, 'PETTY_CASH' AS source, f.code AS book, f.fund_code AS fund, v.payee,
                           v.purpose, v.account_code AS account, v.amount, v.status, f.org_unit_id AS unit, CAST(NULL AS UNIQUEIDENTIFIER) AS dv
                    FROM cash.petty_cash_voucher v JOIN cash.petty_cash_fund f ON f.id = v.fund_id
                    WHERE v.pcv_date BETWEEN :from AND :to AND (:fund IS NULL OR f.fund_code = :fund)
                      AND (:allUnits = 1 OR f.org_unit_id IN (:units)) AND\s""" + pcf.sql() + """
                    UNION ALL
                    SELECT p.public_id, p.payment_date, p.dv_no, 'VOUCHER', p.cash_account, p.fund_code, p.payee, p.particulars, p.cash_account, p.amount,
                           'PAID', dv.org_unit_id, dv.public_id
                    FROM cash.cash_payment p JOIN ap.disbursement_voucher dv ON dv.id = p.dv_id
                    WHERE p.payment_date BETWEEN :from AND :to AND (:fund IS NULL OR p.fund_code = :fund)
                      AND (:allUnits = 1 OR dv.org_unit_id IN (:units)) AND\s""" + cpv.sql() + """
                    ) x
                ORDER BY x.source, x.book, x.d, x.ref
                """).params(pcf.params()).params(cpv.params()).param("from", from).param("to", to).param("fund", new SqlParameterValue(Types.NVARCHAR, fund))
                .param("allUnits", by.sqlAll()).param("units", by.sqlUnits())
                .query((rs, n) -> new Object[] {UUID.fromString(rs.getString(1)), rs.getObject(2, LocalDate.class), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getBigDecimal(10), rs.getString(11),
                        rs.getLong(12), rs.getString(13) == null ? null : UUID.fromString(rs.getString(13))}).list();
        var offices = new java.util.HashMap<Long, String>();
        var rows = new ArrayList<DisbursementRow>();
        var running = new LinkedHashMap<String, BigDecimal>();
        var total = BigDecimal.ZERO;
        for (var r : raw) {
            var counts = !"CANCELLED".equals(r[10]);
            var amount = (BigDecimal) r[9];
            var run = running.merge(r[3] + "|" + r[4], counts ? amount : BigDecimal.ZERO, BigDecimal::add);
            if (counts) {
                total = total.add(amount);
            }
            rows.add(new DisbursementRow((UUID) r[0], (LocalDate) r[1], (String) r[2], (String) r[3], (String) r[4], (String) r[5], (String) r[6],
                    (String) r[7], (String) r[8], amount, (String) r[10], run,
                    offices.computeIfAbsent((Long) r[11], k -> units.unit(k).map(ph.gov.pcso.fas.organization.OrgDirectory.UnitRef::code).orElse("")),
                    (UUID) r[12]));
        }
        return new CashDisbursementRecord(from, to, fund, rows, total, by.label());
    }

    @Transactional(readOnly = true)
    public CashDisbursed cashDisbursed(LocalDate from, LocalDate to, String fundCode) {
        return cashDisbursed(from, to, fundCode, ReportingDimensions.By.ALL);
    }

    @Transactional(readOnly = true)
    public CashDisbursed cashDisbursed(LocalDate from, LocalDate to, String fundCode, ReportingDimensions.By dimension) {
        var visible = access.requireAny(CollectionService.REPORT);
        var pcf = OfficeFilter.of(visible, "f.org_unit_id", "f.fund_code", "cdp");
        var cpv = OfficeFilter.of(visible, "dv.org_unit_id", "p.fund_code", "cdv");
        range(from, to);
        var by = dimensions.filter(dimension, to);
        var fund = upper(fundCode);
        var rows = jdbc.sql("""
                SELECT 'PETTY_CASH', f.code, f.fund_code, v.account_code, COUNT(*), SUM(v.amount)
                FROM cash.petty_cash_voucher v JOIN cash.petty_cash_fund f ON f.id = v.fund_id
                WHERE v.pcv_date BETWEEN :from AND :to AND v.status <> 'CANCELLED' AND (:fund IS NULL OR f.fund_code = :fund)
                  AND (:allUnits = 1 OR f.org_unit_id IN (:units)) AND\s""" + pcf.sql() + """
                GROUP BY f.code, f.fund_code, v.account_code
                UNION ALL
                SELECT 'VOUCHER', p.cash_account, p.fund_code, p.cash_account, COUNT(*), SUM(p.amount)
                FROM cash.cash_payment p JOIN ap.disbursement_voucher dv ON dv.id = p.dv_id
                WHERE p.payment_date BETWEEN :from AND :to AND (:fund IS NULL OR p.fund_code = :fund)
                  AND (:allUnits = 1 OR dv.org_unit_id IN (:units)) AND\s""" + cpv.sql() + """
                GROUP BY p.cash_account, p.fund_code
                ORDER BY 1, 2, 4
                """).params(pcf.params()).params(cpv.params()).param("from", from).param("to", to).param("fund", new SqlParameterValue(Types.NVARCHAR, fund))
                .param("allUnits", by.sqlAll()).param("units", by.sqlUnits())
                .query((rs, n) -> new DisbursedRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5), rs.getBigDecimal(6)))
                .list();
        return new CashDisbursed(from, to, fund, rows, rows.stream().map(DisbursedRow::amount).reduce(BigDecimal.ZERO, BigDecimal::add), by.label());
    }

    private static void range(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Give a from and to date, from not after to");
        }
    }

    private static String upper(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase(Locale.ROOT);
    }
}
