package localportal;

import java.math.BigDecimal;
import java.util.Map;
import ph.gov.pcso.fas.accountspayable.internal.ApLedgerDemoSupport;

/**
 * A/P entries to the general ledger (TOR 14.1-14.3, increment 90): a posting day proved by one
 * accountant and reviewed by another, a day that does not agree because a manual entry to the AP clearing account names
 * no supplier (left for review), and supplier confirmation letters e-mailed (simulated) in one batch: one agreed online,
 * one disputed by mail, the rest outstanding. Synthetic amounts and replies.
 */
final class ApLedgerConfirmationDemo implements DemoArea {

    private static final String BEN = "Ben Accountant";
    private static final String CARLA = "Carla Chief Accountant";
    private static final String OLGA = "Olga AP Clerk";

    @Override
    public void load(DemoContext d) {
        // the series AP_CONFIRMATION is not set up here: the first batch creates it with its placeholder format, as on a new installation
        var p = new ApLedgerDemoSupport(d.ctx());
        var today = d.today();
        long ben = d.user(BEN);
        long carla = d.user(CARLA);
        long olga = d.user(OLGA);

        // TOR 14.1: a day proved by one accountant and reviewed by another
        p.proveDay(ben, carla, today.minusDays(9), "Checked against the day's vouchers and checks (demo)");
        // a manual entry to the AP clearing account naming no supplier: the AP ledger and the general ledger differ that day
        var differing = today.minusDays(2);
        d.post(BEN, "AP-CLR-90", differing, "Accrual of courier fees, supplier not named (demo)", "50205010", "29999030", "1850.00");
        p.proveDay(ben, null, differing, null);
        p.proveDay(ben, null, today.minusDays(1), null);

        // TOR 14.3: letters to the suppliers with the largest balances, e-mailed (simulated) with their private links
        var suppliers = p.suppliersWithBalance(olga, today, "1.00");
        if (suppliers.isEmpty()) {
            return;
        }
        var letters = p.sendLetters(olga, today, suppliers.subList(0, Math.min(4, suppliers.size())));
        p.agreeOnline(olga, letters.getFirst(), "Maria Santos, Accounts Receivable (demo)");
        if (letters.size() > 1) {
            p.disputedByMail(olga, letters.get(1), p.balanceOf(olga, letters.get(1)).add(new BigDecimal("2400.00")),
                    "Our invoice of 2,400.00 delivered last week is not in your balance (demo)", "SOA-90-001 (demo)", "Jose Cruz, Credit and Collection (demo)",
                    today);
        }
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("ap.daily_posting", 3, "ap.confirmation_letter", 3);
    }
}
