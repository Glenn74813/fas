package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.security.DataScope;
import ph.gov.pcso.fas.shared.security.OfficeFilter;

/**
 * The payables subsidiary records as of the end of a day, read from the posted journals by their posting dates (not from
 * today's document statuses), so a month-end confirmation or proof run later gives the same answer: a voucher is open on
 * a day when its approval journal is in effect on that day (posted on or before it and not reversed by then), it was not
 * cancelled by then, and no check or cash payment of it was in effect by then; a matched invoice is open when its
 * journal is in effect and no voucher paying it was in effect by then. Beside them, the control (general ledger)
 * balance of each payables account as of the same day (TOR 14.1, 14.3).
 */
@Component
class PayablesRecords {

    record ControlRow(String accountCode, String accountName, BigDecimal subsidiary, BigDecimal control, BigDecimal difference) {
    }

    /** A journal (by public id) in effect at the end of :d: posted on or before it and not reversed by a journal posted by then. */
    static String inEffect(String journalId, String alias) {
        return "EXISTS (SELECT 1 FROM acct.journal " + alias + " WHERE " + alias + ".public_id = " + journalId + " AND " + alias
                + ".status IN ('POSTED', 'REVERSED') AND " + alias + ".posting_date <= :d AND NOT EXISTS (SELECT 1 FROM acct.journal " + alias
                + "r WHERE " + alias + "r.id = " + alias + ".reversed_by_id AND " + alias + "r.status IN ('POSTED', 'REVERSED') AND " + alias
                + "r.posting_date <= :d))";
    }

    /** A journal (by public id) posted on or before :d. */
    static String postedBy(String journalId, String alias) {
        return "EXISTS (SELECT 1 FROM acct.journal " + alias + " WHERE " + alias + ".public_id = " + journalId + " AND " + alias
                + ".status IN ('POSTED', 'REVERSED') AND " + alias + ".posting_date <= :d)";
    }

    /** Voucher {@code d} unpaid at the end of :d. */
    static final String VOUCHER_OPEN = "d.dv_no IS NOT NULL AND d.journal_id IS NOT NULL AND " + inEffect("d.journal_id", "vj")
            + " AND NOT (d.cancel_journal_id IS NOT NULL AND " + postedBy("d.cancel_journal_id", "vc") + ")"
            + " AND NOT EXISTS (SELECT 1 FROM chk.[check] c WHERE c.dv_id = d.id AND " + inEffect("c.journal_id", "cj")
            + " AND NOT (c.cancel_journal_id IS NOT NULL AND " + postedBy("c.cancel_journal_id", "cc") + "))"
            + " AND NOT EXISTS (SELECT 1 FROM cash.cash_payment p WHERE p.dv_id = d.id AND " + inEffect("p.journal_id", "pj") + ")";

    /** Matched invoice {@code i} not on a voucher in effect at the end of :d. */
    static final String INVOICE_OPEN = "i.journal_id IS NOT NULL AND " + inEffect("i.journal_id", "ij")
            + " AND NOT EXISTS (SELECT 1 FROM ap.disbursement_voucher v WHERE (v.id = i.dv_id OR v.invoice_id = i.id) AND v.journal_id IS NOT NULL AND "
            + inEffect("v.journal_id", "ivj") + ")";

    private final JdbcClient jdbc;

    PayablesRecords(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** One supplier's open items at the end of the day, with due dates from its payment terms. */
    List<SupplierConfirmations.OpenItem> openItems(long supplierId, LocalDate date) {
        int terms = jdbc.sql("SELECT COALESCE(payment_terms_days, 0) FROM sup.supplier WHERE id = :id").param("id", supplierId).query(Integer.class).optional()
                .orElse(0);
        var out = new ArrayList<SupplierConfirmations.OpenItem>();
        out.addAll(jdbc.sql("SELECT d.dv_no, d.dv_date, d.particulars, d.net_amount, LOWER(CONVERT(NVARCHAR(36), d.public_id)) FROM ap.disbursement_voucher d"
                + " WHERE d.supplier_id = :s AND " + VOUCHER_OPEN + " ORDER BY d.dv_date, d.dv_no").param("s", supplierId).param("d", date)
                .query((rs, n) -> new SupplierConfirmations.OpenItem("VOUCHER", rs.getString(1), rs.getObject(2, LocalDate.class),
                        rs.getObject(2, LocalDate.class).plusDays(terms), rs.getString(3), ApLedgerReports.r(rs.getBigDecimal(4)),
                        "/payables?id=" + rs.getString(5))).list());
        out.addAll(jdbc.sql("SELECT i.invoice_no, i.received_date, i.total_amount, LOWER(CONVERT(NVARCHAR(36), i.public_id)) FROM ap.supplier_invoice i"
                + " WHERE i.supplier_id = :s AND " + INVOICE_OPEN + " ORDER BY i.received_date, i.invoice_no").param("s", supplierId).param("d", date)
                .query((rs, n) -> new SupplierConfirmations.OpenItem("INVOICE", rs.getString(1), rs.getObject(2, LocalDate.class),
                        rs.getObject(2, LocalDate.class).plusDays(terms), "Invoice received, not yet on a voucher", ApLedgerReports.r(rs.getBigDecimal(3)),
                        "/payables?tab=invoices&invoice=" + rs.getString(4))).list());
        return out;
    }

    /**
     * Per payables account at the end of the day: the subsidiary records (open vouchers on the account they credited, open
     * invoices on their AP clearing account) against the general ledger balance of the account, optionally for one fund.
     */
    List<ControlRow> controls(LocalDate date, SqlParameterValue fund) {
        return controls(date, fund, DataScope.all());
    }

    /** As above, for the offices and funds of {@code visible} only (Inc 165). */
    List<ControlRow> controls(LocalDate date, SqlParameterValue fund, DataScope visible) {
        var f = fund == null ? new SqlParameterValue(Types.NVARCHAR, null) : fund;
        var df = OfficeFilter.of(visible, "d.org_unit_id", "d.fund_code", "ds");
        var inf = OfficeFilter.of(visible, "i.org_unit_id", "i.fund_code", "is");
        var lf = OfficeFilter.of(visible, "l.org_unit_id", "l.fund_code", "ls");
        var sub = new TreeMap<String, BigDecimal>();
        jdbc.sql("SELECT d.payable_account, SUM(d.net_amount) FROM ap.disbursement_voucher d WHERE d.payable_account IS NOT NULL AND (:fund IS NULL OR "
                + "d.fund_code = :fund) AND " + df.sql() + " AND " + VOUCHER_OPEN + " GROUP BY d.payable_account").params(df.params()).param("d", date).param("fund", f)
                .query((rs, n) -> sub.merge(rs.getString(1), ApLedgerReports.r(rs.getBigDecimal(2)), BigDecimal::add)).list();
        jdbc.sql("SELECT i.clearing_account, SUM(i.total_amount) FROM ap.supplier_invoice i WHERE i.clearing_account IS NOT NULL AND (:fund IS NULL OR "
                + "i.fund_code = :fund) AND " + inf.sql() + " AND " + INVOICE_OPEN + " GROUP BY i.clearing_account").params(inf.params()).param("d", date).param("fund", f)
                .query((rs, n) -> sub.merge(rs.getString(1), ApLedgerReports.r(rs.getBigDecimal(2)), BigDecimal::add)).list();
        var control = new TreeMap<String, BigDecimal>();
        var names = new TreeMap<String, String>();
        jdbc.sql("SELECT a.code, SUM(l.credit - l.debit) FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id"
                + " WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date <= :d AND (:fund IS NULL OR l.fund_code = :fund) AND " + lf.sql()
                + " AND l.account_id IN (" + ApLedgerReports.PAYABLES_ACCOUNTS + ") GROUP BY a.code").params(lf.params()).param("d", date).param("fund", f)
                .query((rs, n) -> control.put(rs.getString(1), ApLedgerReports.r(rs.getBigDecimal(2)))).list();
        var codes = new java.util.TreeSet<String>(sub.keySet());
        codes.addAll(control.keySet());
        if (!codes.isEmpty()) {
            jdbc.sql("SELECT a.code, an.name FROM acct.account a" + ApLedgerReports.accountName(":d") + " WHERE a.code IN (:codes)").param("d", date)
                    .param("codes", codes).query((rs, n) -> names.put(rs.getString(1), rs.getString(2))).list();
        }
        var out = new ArrayList<ControlRow>();
        for (var code : codes) {
            var s = sub.getOrDefault(code, ApLedgerReports.r(null));
            var c = control.getOrDefault(code, ApLedgerReports.r(null));
            if (s.signum() == 0 && c.signum() == 0) {
                continue;
            }
            out.add(new ControlRow(code, names.get(code), s, c, ApLedgerReports.r(c.subtract(s))));
        }
        return out;
    }
}
