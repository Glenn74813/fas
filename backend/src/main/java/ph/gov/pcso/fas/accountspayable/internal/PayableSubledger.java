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
    public List<Balance> balances() {
        return jdbc.sql("""
                SELECT fund_code, payable_account, -SUM(net_amount) FROM ap.disbursement_voucher
                WHERE status = 'APPROVED' AND payment_ref IS NULL AND payable_account IS NOT NULL GROUP BY fund_code, payable_account""")
                .query((rs, n) -> new Balance(rs.getString(1), rs.getString(2), rs.getBigDecimal(3))).list();
    }
}
