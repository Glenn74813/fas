package localportal;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.accountspayable.internal.ApDemoSupport;
import ph.gov.pcso.fas.accountspayable.internal.ApTestSupport;
import ph.gov.pcso.fas.checkmanagement.internal.CheckDemoSupport;
import ph.gov.pcso.fas.checkmanagement.internal.CheckTestSupport;

/**
 * Demo records for the check reports of TOR 10.1.14 (increment 85): a spoiled check and a returned check, each redrawn
 * and released, and a check spoiled and still waiting for the treasurer, so the report of spoiled, returned and
 * cancelled checks and the status report have one of each. Drawn on HO-DSB-01 for vouchers of this area only, dated in
 * the first days of December (or today, earlier in the year); no amount repeats another area's.
 */
final class CashManagementGeneralDemo implements DemoArea {

    private static final String OLGA = "Olga AP Clerk";
    private static final String CARLA = "Carla Chief Accountant";
    private static final String PIA = "Pia Check Preparer";
    private static final String QUIN = "Quin Countersignatory";
    private static final String ROSA = "Rosa Principal Signatory";
    private static final String SAM = "Sam Disbursing Officer";
    private static final String NOEL = "Noel Treasurer";

    @Override
    public void load(DemoContext d) {
        var ap = new ApTestSupport(d.ctx());
        var decide = new ApDemoSupport(d.ctx());
        var checks = new CheckTestSupport(d.ctx());
        var cancel = new CheckDemoSupport(d.ctx());
        var bank = d.jdbc().sql("SELECT public_id FROM cash.bank_account WHERE code = 'HO-DSB-01'").query(UUID.class).single();
        var date = d.today().getMonthValue() == 12 && d.today().getDayOfMonth() > 2 ? LocalDate.of(d.today().getYear(), 12, 2) : d.today();
        // supplier, particulars, invoice, account, amount, what happens to the first check
        for (var v : List.of(
                new String[] {"SUP-0005", "Pest control, records storage (demo, inc 85)", "JS-2026-085", "50212020", "3185.85", "SPOILED"},
                new String[] {"SUP-0007", "Courier of the year-end notices (demo, inc 85)", "IC-1285", "50205010", "1985.50", "RETURNED"},
                new String[] {"SUP-0010", "Toner cartridges, treasury (demo, inc 85)", "KS-1285", "50213050", "2685.40", "PENDING"})) {
            var supplier = d.jdbc().sql("SELECT public_id FROM sup.supplier WHERE code = :c").param("c", v[0]).query(UUID.class).single();
            var dv = ap.draft(d.user(OLGA), "OPERATING", d.ho(), supplier, date, v[1], v[2], v[3], v[4]);
            ap.submit(d.user(OLGA), dv, null);
            decide.approveVoucher(d.user(CARLA), dv);
            var first = checks.prepare(d.user(PIA), dv, bank, date);
            switch (v[5]) {
                case "SPOILED" -> {
                    cancel.cancel(d.user(PIA), d.user(NOEL), first, "Printer jammed; the check form was torn (demo)", "SPOILED");
                    var again = checks.prepare(d.user(PIA), dv, bank, date);
                    checks.sign(d.user(QUIN), again, 1);
                    checks.sign(d.user(ROSA), again, 2);
                    checks.release(d.user(SAM), again, "Supplier's authorized representative (demo)");
                }
                case "RETURNED" -> {
                    checks.sign(d.user(QUIN), first, 1);
                    checks.sign(d.user(ROSA), first, 2);
                    cancel.cancel(d.user(PIA), d.user(NOEL), first, "Returned by the supplier: payee name misspelled (demo)", "RETURNED");
                    checks.prepare(d.user(PIA), dv, bank, date);
                }
                default -> cancel.cancel(d.user(PIA), null, first, "Wrong check date printed (demo)", "SPOILED");
            }
        }
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("chk.[check]", 13);
    }
}
