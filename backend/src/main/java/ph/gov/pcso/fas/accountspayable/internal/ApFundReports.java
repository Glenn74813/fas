package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Accounts payable per fund (TOR 11.2): for each of the Charity, Prize and Operating Funds, what is owed (approved,
 * unpaid vouchers) by age, what was approved and paid in the period, and the continuity of its voucher number series
 * (numbers issued, voided and missing per series scope), so each fund's payables and numbering are reported apart.
 */
@Service
class ApFundReports {

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final BusinessClock clock;

    ApFundReports(JdbcClient jdbc, AccessGuard access, BusinessClock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
    }

    record FundRow(String fundCode, int unpaidCount, BigDecimal unpaid, BigDecimal days0to30, BigDecimal days31to60, BigDecimal days61to90,
            BigDecimal over90, BigDecimal approvedInPeriod, BigDecimal paidInPeriod, BigDecimal withheldInPeriod) {
    }

    /** @param missing sequence numbers between the first and the last issued that were never committed (should be none) */
    record SeriesRow(String fundCode, String scope, long issued, long voided, long first, long last, long missing) {
    }

    record Report(LocalDate asOf, LocalDate from, LocalDate to, List<FundRow> funds, List<SeriesRow> series) {
    }

    @Transactional(readOnly = true)
    public Report byFund(LocalDate asOf, LocalDate from, LocalDate to) {
        var visible = access.requireAny(VoucherService.READ);
        var of = OfficeFilter.of(visible, "d.org_unit_id", "d.fund_code", "sc");
        // a series is shown to a branch only when every voucher numbered in it is the branch's, so its gaps are its own (Inc 165)
        var d2 = OfficeFilter.of(visible, "d2.org_unit_id", "d2.fund_code", "sc");
        var date = asOf == null ? clock.today() : asOf;
        var f = from == null ? date.withDayOfMonth(1) : from;
        var t = to == null ? date : to;
        var funds = jdbc.sql("""
                SELECT fd.code,
                  (SELECT COUNT(*) FROM ap.disbursement_voucher d WHERE d.fund_code = fd.code AND {office} AND d.status = 'APPROVED' AND d.dv_date <= :asOf),
                  (SELECT COALESCE(SUM(d.net_amount), 0) FROM ap.disbursement_voucher d WHERE d.fund_code = fd.code AND {office} AND d.status = 'APPROVED' AND d.dv_date <= :asOf),
                  (SELECT COALESCE(SUM(d.net_amount), 0) FROM ap.disbursement_voucher d WHERE d.fund_code = fd.code AND {office} AND d.status = 'APPROVED' AND DATEDIFF(day, d.dv_date, :asOf) BETWEEN 0 AND 30),
                  (SELECT COALESCE(SUM(d.net_amount), 0) FROM ap.disbursement_voucher d WHERE d.fund_code = fd.code AND {office} AND d.status = 'APPROVED' AND DATEDIFF(day, d.dv_date, :asOf) BETWEEN 31 AND 60),
                  (SELECT COALESCE(SUM(d.net_amount), 0) FROM ap.disbursement_voucher d WHERE d.fund_code = fd.code AND {office} AND d.status = 'APPROVED' AND DATEDIFF(day, d.dv_date, :asOf) BETWEEN 61 AND 90),
                  (SELECT COALESCE(SUM(d.net_amount), 0) FROM ap.disbursement_voucher d WHERE d.fund_code = fd.code AND {office} AND d.status = 'APPROVED' AND DATEDIFF(day, d.dv_date, :asOf) > 90),
                  (SELECT COALESCE(SUM(d.gross_amount), 0) FROM ap.disbursement_voucher d WHERE d.fund_code = fd.code AND {office} AND d.status IN ('APPROVED', 'PAID', 'CANCEL_PENDING') AND d.dv_date BETWEEN :f AND :t),
                  (SELECT COALESCE(SUM(d.net_amount), 0) FROM ap.disbursement_voucher d WHERE d.fund_code = fd.code AND {office} AND d.status = 'PAID' AND CAST(d.paid_at AS DATE) BETWEEN :f AND :t),
                  (SELECT COALESCE(SUM(d.tax_amount), 0) FROM ap.disbursement_voucher d WHERE d.fund_code = fd.code AND {office} AND d.status IN ('APPROVED', 'PAID', 'CANCEL_PENDING') AND d.dv_date BETWEEN :f AND :t)
                FROM org.fund fd ORDER BY fd.code""".replace("{office}", of.sql())).params(of.params()).param("asOf", date).param("f", f).param("t", t)
                .query((rs, n) -> new FundRow(rs.getString(1), rs.getInt(2), s(rs.getBigDecimal(3)), s(rs.getBigDecimal(4)), s(rs.getBigDecimal(5)),
                        s(rs.getBigDecimal(6)), s(rs.getBigDecimal(7)), s(rs.getBigDecimal(8)), s(rs.getBigDecimal(9)), s(rs.getBigDecimal(10)))).list();
        var series = jdbc.sql("""
                SELECT d.fund_code, a.scope_key, SUM(CASE WHEN a.status = 'ISSUED' THEN 1 ELSE 0 END), SUM(CASE WHEN a.status = 'VOID' THEN 1 ELSE 0 END),
                       MIN(a.seq), MAX(a.seq), MAX(a.seq) - MIN(a.seq) + 1 - COUNT(*)
                FROM cfg.number_allocation a JOIN cfg.number_series ns ON ns.id = a.series_id
                JOIN ap.disbursement_voucher d ON CAST(d.public_id AS NVARCHAR(100)) = a.document_ref
                WHERE ns.code = :code
                  {scoped}
                GROUP BY d.fund_code, a.scope_key ORDER BY d.fund_code, a.scope_key""".replace("{scoped}", visible.everything() ? "" : """
                AND NOT EXISTS (SELECT 1 FROM cfg.number_allocation a2 JOIN ap.disbursement_voucher d2 ON CAST(d2.public_id AS NVARCHAR(100)) = a2.document_ref
                    WHERE a2.series_id = a.series_id AND a2.scope_key = a.scope_key AND NOT\s""" + d2.sql() + ")")).params(d2.params())
                .param("code", VoucherService.SERIES)
                .query((rs, n) -> new SeriesRow(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getLong(6), rs.getLong(7)))
                .list();
        return new Report(date, f, t, funds, series);
    }

    private static BigDecimal s(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }
}
