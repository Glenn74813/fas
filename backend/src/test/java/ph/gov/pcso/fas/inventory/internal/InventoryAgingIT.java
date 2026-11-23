package ph.gov.pcso.fas.inventory.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * Inventory aging on SQL Server (MP-11.2-11). The stock card is written directly with synthetic movements in a
 * far-future year, so only the report is under test; receipts and issues themselves are tested in InventoryIT.
 */
@Tag("MP-11.2-11")
class InventoryAgingIT extends SqlServerIntegrationTest {

    static final LocalDate AS_OF = LocalDate.of(2231, 6, 30);

    @Autowired
    ApplicationContext ctx;
    @Autowired
    InventoryAging aging;
    @Autowired
    JdbcClient jdbc;

    private void move(String item, UUID warehouse, String date, String type, String qty, String cost, String balanceQty, String balanceCost) {
        jdbc.sql("""
                INSERT INTO inv.stock_movement (item_id, warehouse_id, fund_code, movement_date, movement_type, quantity, unit_cost, total_cost,
                    balance_qty, balance_cost, doc_type, doc_no, created_at)
                SELECT i.id, w.id, 'OPERATING', :d, :t, :q, :uc, :q * :uc, :bq, :bc, 'TEST', 'AGING-IT', SYSUTCDATETIME()
                FROM inv.item i, inv.warehouse w WHERE i.item_code = :item AND w.public_id = :wh""")
                .param("d", LocalDate.parse(date)).param("t", type).param("q", new BigDecimal(qty)).param("uc", new BigDecimal(cost))
                .param("bq", new BigDecimal(balanceQty)).param("bc", new BigDecimal(balanceCost)).param("item", item).param("wh", warehouse).update();
    }

    @Test
    void stockOnHandIsSplitByAgeAndIdleItemsAreFlagged() {
        var fx = new IdentityFixtures(ctx);
        var supply = fx.user("Supply Officer");
        fx.activeGrant(supply, "SUPPLY_OFFICER");
        var chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var office = new OrgFixtures(ctx).unit(chief, "AG" + sfx, LocalDate.of(2000, 1, 1));
        var inv = new InvTestSupport(ctx);
        var category = "AG" + sfx;
        inv.category(supply, category, "WEIGHTED_AVERAGE");
        var ink = "INK" + sfx;
        var toner = "TON" + sfx;
        inv.item(supply, ink, category, "pc");
        inv.item(supply, toner, category, "pc");
        var wh = inv.warehouse(supply, "WAG" + sfx, office);

        // ink: 20 received 400 days ago, 10 received 20 days ago, 15 issued 10 days ago -> 15 on hand worth 300.00
        move(ink, wh, "2230-05-26", "RECEIPT", "20", "20", "20", "400");
        move(ink, wh, "2231-06-10", "RECEIPT", "10", "20", "30", "600");
        move(ink, wh, "2231-06-20", "ISSUE", "-15", "20", "15", "300");
        // toner: 4 received 200 days ago and never issued -> non-moving
        move(toner, wh, "2230-12-12", "RECEIPT", "4", "50", "4", "200");

        var r = Actors.as(supply, () -> aging.aging(AS_OF, "OPERATING", category, List.of(30, 90, 365), 90));
        assertThat(r.buckets()).containsExactly("0–30 days", "31–90 days", "91–365 days", "Over 365 days");
        assertThat(r.rows()).extracting(InventoryAging.Row::itemCode).containsExactly(ink, toner);
        var inkRow = r.rows().get(0);
        // newest first: 10 from 20 days ago, then 5 from 400 days ago
        assertThat(inkRow.bucketQuantity()).extracting(BigDecimal::toPlainString).containsExactly("10", "0", "0", "5");
        assertThat(inkRow.bucketValue()).extracting(BigDecimal::toPlainString).containsExactly("200.00", "0.00", "0.00", "100.00");
        assertThat(inkRow.oldestDays()).isEqualTo(400L);
        assertThat(inkRow.daysSinceIssue()).isEqualTo(10L);
        assertThat(inkRow.nonMoving()).isFalse();
        var tonerRow = r.rows().get(1);
        assertThat(tonerRow.bucketValue()).extracting(BigDecimal::toPlainString).containsExactly("0.00", "0.00", "200.00", "0.00");
        assertThat(tonerRow.lastIssue()).isNull();
        assertThat(tonerRow.nonMoving()).isTrue();
        assertThat(r.bucketTotals()).extracting(BigDecimal::toPlainString).containsExactly("200.00", "0.00", "200.00", "100.00");
        assertThat(r.total()).isEqualByComparingTo("500.00");
        assertThat(r.nonMovingCount()).isEqualTo(1);
        assertThat(r.nonMovingValue()).isEqualByComparingTo("200.00");

        // as of before the issue, all 30 ink were on hand
        var earlier = Actors.as(supply, () -> aging.aging(LocalDate.of(2231, 6, 15), "OPERATING", category, null, null));
        assertThat(earlier.rows().get(0).quantity()).isEqualByComparingTo("30");
    }
}
