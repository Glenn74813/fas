package ph.gov.pcso.fas.inventory.internal;

import java.math.RoundingMode;
import java.time.LocalDate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.reporting.SourceDocuments;

/** Inspection and acceptance reports and requisitions behind journals, for the drilldown from the ledgers (TOR 7.2). */
@Configuration(proxyBeanMethods = false)
class InventorySourceDocuments {

    @Bean
    SourceDocuments iarSource(JdbcClient jdbc) {
        return SourceDocuments.of("IAR", ref -> jdbc.sql("""
                SELECT i.iar_no, i.delivery_date, s.name, i.status, CONCAT('PO ', i.po_no, ', delivery receipt ', i.dr_no), i.fund_code,
                       (SELECT SUM(m.qty_accepted * m.unit_cost) FROM inv.iar_line m WHERE m.iar_id = i.id)
                FROM inv.iar i JOIN sup.supplier s ON s.id = i.supplier_id WHERE i.iar_no = :ref""").param("ref", ref)
                .query((rs, n) -> new SourceDocuments.Header("Inspection and acceptance report", rs.getString(1), rs.getObject(2, LocalDate.class),
                        rs.getString(3), rs.getBigDecimal(7) == null ? null : rs.getBigDecimal(7).setScale(2, RoundingMode.HALF_UP), rs.getString(4),
                        rs.getString(5), rs.getString(6), "/inventory")).optional());
    }

    @Bean
    SourceDocuments risSource(JdbcClient jdbc) {
        return SourceDocuments.of("RIS", ref -> jdbc.sql("""
                SELECT r.ris_no, r.ris_date, u.name, r.status, r.purpose, r.fund_code
                FROM inv.ris r JOIN org.v_unit u ON u.id = r.org_unit_id WHERE r.ris_no = :ref""").param("ref", ref)
                .query((rs, n) -> new SourceDocuments.Header("Requisition and issue slip", rs.getString(1), rs.getObject(2, LocalDate.class),
                        rs.getString(3), null, rs.getString(4), rs.getString(5), rs.getString(6), "/inventory")).optional());
    }
}
