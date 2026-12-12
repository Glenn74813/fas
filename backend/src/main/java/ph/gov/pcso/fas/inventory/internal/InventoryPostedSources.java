package ph.gov.pcso.fas.inventory.internal;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.integrity.PostedSources;

/** The inventory documents whose status says they posted, with their journals (TOR 1.5 recovery validation). */
@Component
class InventoryPostedSources implements PostedSources {

    private final JdbcClient jdbc;

    InventoryPostedSources(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String area() {
        return "Inventory";
    }

    @Override
    public List<Source> finalised() {
        return jdbc.sql("""
                SELECT CONCAT('IAR ', iar_no), journal_id FROM inv.iar i WHERE status = 'ACCEPTED'
                  AND EXISTS (SELECT 1 FROM inv.iar_line l WHERE l.iar_id = i.id AND l.qty_accepted > 0)
                UNION ALL SELECT CONCAT('RIS ', ris_no), journal_id FROM inv.ris WHERE status = 'ISSUED'
                UNION ALL SELECT CONCAT('Write-down of item #', item_id, ' on ', CONVERT(NVARCHAR(10), write_down_date, 23)), journal_id FROM inv.write_down
                WHERE status = 'APPROVED' AND write_down <> 0""").query((rs, n) -> PostedSources.of(rs.getString(1), rs.getString(2))).list();
    }
}
