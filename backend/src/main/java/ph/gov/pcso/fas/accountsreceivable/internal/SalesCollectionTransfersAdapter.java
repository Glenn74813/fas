package ph.gov.pcso.fas.accountsreceivable.internal;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.cashmanagement.SalesCollectionTransfers;

/**
 * The agents' remittances distributed to the funds (TOR 25.1.5) and their transfers from the collecting accounts to the
 * funds' accounts (TOR 25.1.7), for cash management's breakdown of fund transfers of collections (TOR 10.1.15).
 * The caller checks the reader's permission.
 */
@Component
class SalesCollectionTransfersAdapter implements SalesCollectionTransfers {

    private final JdbcClient jdbc;

    SalesCollectionTransfersAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Allocation> allocated(LocalDate from, LocalDate to) {
        return jdbc.sql("""
                SELECT x.bank_account_id, x.fund_code, COUNT(DISTINCT x.remittance_id), SUM(x.amount) FROM (
                    SELECT r.bank_account_id, a.fund_code, r.id AS remittance_id, a.amount
                    FROM ar.remittance r JOIN ar.remittance_application a ON a.remittance_id = r.id
                    WHERE r.status = 'APPLIED' AND r.remittance_date BETWEEN :from AND :to
                    UNION ALL
                    SELECT r.bank_account_id, r.excess_fund, r.id, r.excess_amount
                    FROM ar.remittance r
                    WHERE r.status = 'APPLIED' AND r.excess_amount > 0 AND r.excess_fund IS NOT NULL AND r.remittance_date BETWEEN :from AND :to) x
                GROUP BY x.bank_account_id, x.fund_code
                ORDER BY x.bank_account_id, x.fund_code""")
                .param("from", from).param("to", to)
                .query((rs, n) -> new Allocation(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getBigDecimal(4))).list();
    }

    @Override
    public List<Transfer> transfers(LocalDate from, LocalDate to) {
        return jdbc.sql("""
                SELECT public_id, collecting_account_id, fund_account_id, fund_code, transfer_date, reference, amount, status, journal_id
                FROM ar.remittance_transfer
                WHERE status IN ('PENDING', 'POSTED') AND transfer_date BETWEEN :from AND :to
                ORDER BY transfer_date, id""")
                .param("from", from).param("to", to)
                .query((rs, n) -> new Transfer(UUID.fromString(rs.getString(1)), rs.getLong(2), rs.getLong(3), rs.getString(4),
                        rs.getObject(5, LocalDate.class), rs.getString(6), rs.getBigDecimal(7), rs.getString(8),
                        rs.getString(9) == null ? null : UUID.fromString(rs.getString(9)))).list();
    }
}
