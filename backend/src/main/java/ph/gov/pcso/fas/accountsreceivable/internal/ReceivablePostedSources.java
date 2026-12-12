package ph.gov.pcso.fas.accountsreceivable.internal;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.integrity.PostedSources;

/** The accounts receivable documents whose status says they posted, with their journals (TOR 1.5 recovery validation). */
@Component
class ReceivablePostedSources implements PostedSources {

    private final JdbcClient jdbc;

    ReceivablePostedSources(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Accounts receivable";
    }

    @Override
    public List<Source> finalised() {
        return jdbc.sql("""
                SELECT CONCAT('Remittance ', bank_ref), journal_id FROM ar.remittance WHERE status = 'APPLIED'
                UNION ALL SELECT CONCAT('Remittance transfer ', COALESCE(reference, CAST(public_id AS NVARCHAR(36)))), journal_id FROM ar.remittance_transfer WHERE status = 'POSTED'
                UNION ALL SELECT CONCAT('Write-off ', CAST(public_id AS NVARCHAR(36))), journal_id FROM ar.write_off WHERE status = 'POSTED'
                UNION ALL SELECT CONCAT('Fee ', rule_code, ' of ', CONVERT(NVARCHAR(10), charge_date, 23)), journal_id FROM ar.fee_charge WHERE status = 'POSTED'
                UNION ALL SELECT CONCAT('Liquidation of ', CONVERT(NVARCHAR(10), liquidation_date, 23)), journal_id FROM ar.liquidation WHERE status = 'POSTED'
                UNION ALL SELECT CONCAT('Impairment allowance ', fund_code, ' as of ', CONVERT(NVARCHAR(10), as_of, 23)), journal_id FROM ar.impairment_allowance WHERE status = 'APPROVED'""").query((rs, n) -> PostedSources.of(rs.getString(1), rs.getString(2))).list();
    }
}
