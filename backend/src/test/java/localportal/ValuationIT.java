package localportal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Testcontainers;
import ph.gov.pcso.fas.FasApplication;

/**
 * Increment 54 on the demo data: property acquired other than by purchase posts against its source, the allowance for
 * impairment equals what the loss rates require, and the write-down to net realizable value keeps stock, layers, stock
 * card and ledger together.
 */
@SpringBootTest(classes = FasApplication.class)
@Import(LocalPortalConfig.class)
@Testcontainers(disabledWithoutDocker = true)
@Tag("db")
class ValuationIT {

    @Autowired
    JdbcClient jdbc;

    private List<String> sides(String sourceType) {
        return jdbc.sql("""
                SELECT a.code + ':' + CASE WHEN SUM(l.debit) > 0 THEN 'Dr' ELSE 'Cr' END FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.account a ON a.id = l.account_id
                WHERE j.status = 'POSTED' AND EXISTS (SELECT 1 FROM acct.posting_link pl WHERE pl.journal_id = j.id AND pl.source_type = :t)
                GROUP BY a.code ORDER BY a.code""").param("t", sourceType).query(String.class).list();
    }

    @Test
    void acquisitionsOtherThanByPurchasePostAgainstTheirSource() {
        assertThat(jdbc.sql("SELECT source FROM fa.asset WHERE serial_no IN ('DON-0001', 'TRF-0001', 'CIP-0001') AND status = 'IN_STORAGE' ORDER BY serial_no")
                .query(String.class).list()).containsExactly("CONSTRUCTION", "DONATION", "TRANSFER_IN");
        // donation Cr Donations in Kind; transfer in Cr accumulated depreciation and Government Equity; construction Cr CIP
        assertThat(sides("ASSET_ACQUISITION")).contains("40402020:Cr", "30101020:Cr", "10605031:Cr", "10698030:Cr", "10605030:Dr", "10601010:Dr");
        assertThat(jdbc.sql("""
                SELECT SUM(j.total_debit) FROM acct.journal j
                WHERE EXISTS (SELECT 1 FROM acct.posting_link pl WHERE pl.journal_id = j.id AND pl.source_type = 'ASSET_ACQUISITION')""")
                .query(BigDecimal.class).single()).isEqualByComparingTo("1765000.00");
    }

    @Test
    void theAllowanceEqualsWhatTheRatesRequire() {
        var run = jdbc.sql("SELECT required, adjustment, status FROM ar.impairment_allowance WHERE fund_code = 'OPERATING'")
                .query((rs, n) -> new Object[] {rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getString(3)}).single();
        assertThat(run[2]).isEqualTo("APPROVED");
        assertThat((BigDecimal) run[0]).isPositive();
        // the ledger now holds exactly the required allowance (a credit on the contra account)
        assertThat(jdbc.sql("""
                SELECT SUM(l.credit - l.debit) FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE a.code = '10301262' AND l.fund_code = 'OPERATING' AND j.status = 'POSTED'""").query(BigDecimal.class).single())
                .isEqualByComparingTo((BigDecimal) run[0]);
        assertThat(sides("IMPAIRMENT_ALLOWANCE")).containsExactly("10301262:Cr", "50503020:Dr");
    }

    @Test
    void theWriteDownKeepsStockLayersCardAndLedgerTogether() {
        var w = jdbc.sql("SELECT item_id, warehouse_id, fund_code, write_down, status FROM inv.write_down")
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getBigDecimal(4), rs.getString(5)}).single();
        assertThat(w[4]).isEqualTo("APPROVED");
        assertThat((BigDecimal) w[3]).isPositive();
        var balance = jdbc.sql("SELECT total_cost FROM inv.stock_balance WHERE item_id = :i AND warehouse_id = :w AND fund_code = :f").param("i", w[0])
                .param("w", w[1]).param("f", w[2]).query(BigDecimal.class).single();
        var layers = jdbc.sql("SELECT SUM(cost_remaining) FROM inv.stock_lot WHERE item_id = :i AND warehouse_id = :w AND fund_code = :f").param("i", w[0])
                .param("w", w[1]).param("f", w[2]).query(BigDecimal.class).single();
        assertThat(layers).isEqualByComparingTo(balance);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM inv.stock_movement WHERE movement_type = 'REVALUE' AND quantity = 0 AND total_cost < 0").query(Integer.class)
                .single()).isEqualTo(1);
        assertThat(sides("WRITE_DOWN")).containsExactly("10404010:Cr", "50503070:Dr");
    }
}
