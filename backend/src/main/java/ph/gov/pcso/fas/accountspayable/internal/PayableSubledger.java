package ph.gov.pcso.fas.accountspayable.internal;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.SubsidiaryLedger;

/** Approved vouchers not yet paid: the payables they credited, for the reconciliation with the ledger. */
@Component
class PayableSubledger implements SubsidiaryLedger {

    private final JdbcClient jdbc;

    PayableSubledger(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String code() {
        return "SUPPLIER_PAYABLES";
    }

    @Override
    public String name() {
        return "Payables: approved vouchers not yet paid";
    }

    @Override
    public String permission() {
        return VoucherService.READ;
    }

    @Override
    public List<Balance> balances(java.time.LocalDate asOf) {
        // approved on or before the date and not yet paid by then (a check or cash payment debits the payable when made)
        return jdbc.sql("""
                SELECT fund_code, payable_account, -SUM(net_amount) FROM ap.disbursement_voucher
                WHERE payable_account IS NOT NULL AND approved_at < :next
                  AND (status IN ('APPROVED', 'CANCEL_PENDING') AND payment_ref IS NULL OR status = 'PAID' AND (paid_at IS NULL OR paid_at >= :next))
                GROUP BY fund_code, payable_account""").param("next", asOf.plusDays(1).atStartOfDay())
                .query((rs, n) -> new Balance(rs.getString(1), rs.getString(2), rs.getBigDecimal(3))).list();
    }

    @Override
    public String basis() {
        return "Vouchers approved on or before the date and not paid by then";
    }
}
