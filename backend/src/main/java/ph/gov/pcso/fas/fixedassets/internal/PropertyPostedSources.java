package ph.gov.pcso.fas.fixedassets.internal;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.integrity.PostedSources;

/** The property documents whose status says they posted, with their journals (TOR 1.5 recovery validation). */
@Component
class PropertyPostedSources implements PostedSources {

    private final JdbcClient jdbc;

    PropertyPostedSources(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Property";
    }

    @Override
    public List<Source> finalised() {
        return jdbc.sql("""
                SELECT CONCAT('Depreciation run ', CONVERT(NVARCHAR(10), period_end, 23)), journal_id FROM fa.depreciation_run WHERE status = 'POSTED'
                UNION ALL SELECT CONCAT('Impairment of asset #', asset_id, ' on ', CONVERT(NVARCHAR(10), impairment_date, 23)), journal_id FROM fa.impairment WHERE status = 'APPROVED'
                UNION ALL SELECT CONCAT('Asset adjustment ', COALESCE(reference, CAST(public_id AS NVARCHAR(36)))), journal_id FROM fa.asset_adjustment
                WHERE status = 'APPROVED' AND kind <> 'ESTIMATE'
                UNION ALL SELECT CONCAT('Lease measurement #', lease_id), journal_id FROM fa.lease_measurement WHERE status = 'APPROVED'
                UNION ALL SELECT CONCAT('Lease month ', CONVERT(NVARCHAR(10), month_end, 23), ' #', measurement_id), journal_id FROM fa.lease_posting
                UNION ALL SELECT CONCAT('Disposal ', doc_no), journal_id FROM fa.disposal d WHERE status = 'APPROVED'
                  AND EXISTS (SELECT 1 FROM fa.disposal_line l JOIN fa.asset a ON a.id = l.asset_id WHERE l.disposal_id = d.id AND (a.expensed = 0 OR l.proceeds <> 0))""").query((rs, n) -> PostedSources.of(rs.getString(1), rs.getString(2))).list();
    }
}
