package localportal;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.cashmanagement.internal.CashDemoSupport;
import ph.gov.pcso.fas.cashmanagement.internal.CollectionDeskDemoSupport;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Increment 86, collections and deposits (TOR 10.2). Leo's session of today (opened by his first receipt) is closed
 * with a cash count 20 pesos short, explained; he opens a new session with a 2,000-peso change fund and collects three
 * more orders: a rental in cash with change, bid documents in cash and check, and bid documents in exact cash. Two
 * receipts are assigned to HO-COL-01 and one is then moved to HO-OPR-01 with the reason; the rental is deposited with
 * its bills and coins and the bank's validation, and an earlier deposit is validated too; the third receipt is left
 * unassigned and undeposited. The collection rules make a shortage restitution an acknowledgment receipt.
 */
final class CollectionsDepositsDemo implements DemoArea {

    @Override
    public void load(DemoContext d) {
        long kim = d.user("Kim Collecting Officer");
        long leo = d.user("Leo Cashier");
        var today = d.today();
        new ConfigTestSupport(d.ctx()).approved(d.user("Ivan Config Maker"), d.user("Joy Config Approver"), "cash.collection-rules",
                "{\"acknowledgmentNatures\": [\"SHORTAGE_RESTITUTION\"], \"staleCheckDays\": 180, \"acceptPostdatedChecks\": false}", today);
        var desk = new CollectionDeskDemoSupport(d.ctx());
        var cash = new CashDemoSupport(d.ctx());
        var onHand = desk.cashOnHand(leo);
        if (onHand != null) {
            var shortBy = new BigDecimal("20.00");
            if (onHand.compareTo(shortBy) > 0) {
                var closed = desk.close(leo, onHand.subtract(shortBy), "A 20-peso bill short at the count; charged to the cashier pending restitution (demo)");
                // the Treasurer, Leo's supervisor, approves posting it as a receivable from Leo (TOR 10.2.4)
                new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(d.ctx()).approve("CASH_COUNT_VARIANCE", closed, d.user("Noel Treasurer"));
            } else {
                desk.close(leo, onHand, null);
            }
        }
        desk.open(leo, "2000.00");
        var rental = desk.collect(leo, cash.order(kim, "OPERATING", d.ho(), "Demo Kiosk Lessee C", "Quezon City (demo)", null, "Stall rental (demo)",
                "RENTAL", "Monthly stall rental, kiosk C (demo)", "12350.50"), "12350.50", null, null, null, null, "12500.00");
        var bid = desk.collect(leo, cash.order(kim, "OPERATING", d.ho(), "Reyes Trading (demo)", "Makati City (demo)", null, "ITB-2026-047 (demo)",
                "BID_DOCUMENTS", "Bid documents, ITB-2026-047 (demo)", "5000.00"), "2000.00", "3000.00", "CHK-DEMO-8601", "Demo Savings Bank",
                today.minusDays(2), null);
        desk.collect(leo, cash.order(kim, "OPERATING", d.ho(), "Santos Supply (demo)", "Manila (demo)", null, "ITB-2026-048 (demo)", "BID_DOCUMENTS",
                "Bid documents, ITB-2026-048 (demo)", "1000.00"), "1000.00", null, null, null, null, "1000.00");
        var col = bank(d, "HO-COL-01");
        desk.assign(leo, List.of(rental, bid), col, null);
        desk.assign(leo, List.of(bid), bank(d, "HO-OPR-01"), "Bid document fees go to the operating account, per the Treasurer (demo)");
        var dep = desk.deposit(leo, col, today, List.of(rental), new BigDecimal("12350.50"));
        desk.validate(leo, dep, "VAL-DEMO-8601", today);
        var earlier = d.jdbc().sql("""
                SELECT TOP 1 d.public_id FROM cash.deposit d JOIN cash.bank_account b ON b.id = d.bank_account_id
                WHERE b.code = 'HO-COL-01' AND d.validation_ref IS NULL AND d.public_id <> :dep ORDER BY d.id""").param("dep", dep).query(UUID.class).optional();
        earlier.ifPresent(e -> desk.validate(leo, e, "VAL-DEMO-8600", today));
    }

    private static UUID bank(DemoContext d, String code) {
        return d.jdbc().sql("SELECT public_id FROM cash.bank_account WHERE code = :c").param("c", code).query(UUID.class).single();
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("cash.cashier_session", 2, "cash.cashier_session_count", 1, "cash.receipt_bank_assignment", 3, "cash.deposit_denomination", 1);
    }
}
