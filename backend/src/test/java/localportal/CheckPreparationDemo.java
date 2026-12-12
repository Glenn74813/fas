package localportal;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.accountspayable.internal.ApDemoSupport;
import ph.gov.pcso.fas.accountspayable.internal.ApTestSupport;
import ph.gov.pcso.fas.checkmanagement.internal.CheckPreparationDemoSupport;

/**
 * Demo records for check preparation, controls and banking (TOR 15.9, 15.11, 15.13-15.15, 15.18, 15.19; increment
 * 93): a demo bank interface profile for HO-DSB-01 delivering by API to the simulated bank (demo layouts, not a bank's
 * specification), an approved assignment rule for very large payments and a pending one, a batch of two checks printed
 * in one run (with an alignment test), a manual check approved by the treasurer and drawn, a manual check request
 * waiting, a positive pay file sent to the simulated bank and acknowledged by it, a presented check PCSO never issued
 * (returned), and an altered check flagged by the simulated bank, waiting for the treasurer's decision. Increment 132: the
 * placeholder assignment rule set (one approved rule per fund: operating for the head office and NCR-01, charity, prize)
 * and a second profile, BI-DEMO-02 on HO-PRZ-01, on the fixed-width positive pay and MT940-style statement placeholders. Vouchers of this area only; no amount repeats another area's.
 */
final class CheckPreparationDemo implements DemoArea {

    private static final String OLGA = "Olga AP Clerk";
    private static final String CARLA = "Carla Chief Accountant";
    private static final String PIA = "Pia Check Preparer";
    private static final String NOEL = "Noel Treasurer";
    private static final String MIA = "Mia Treasury Officer";

    @Override
    public void load(DemoContext d) {
        var ap = new ApTestSupport(d.ctx());
        var decide = new ApDemoSupport(d.ctx());
        var demo = new CheckPreparationDemoSupport(d.ctx());
        var bank = d.jdbc().sql("SELECT public_id FROM cash.bank_account WHERE code = 'HO-DSB-01'").query(UUID.class).single();
        var date = d.today();
        demo.demoProfile(d.user(MIA), d.user(NOEL), "BI-DEMO-01", "Head office disbursing account, simulated bank (demo)", "Simulated bank (demo)",
                bank, date);
        demo.rule(d.user(MIA), d.user(NOEL), "Very large operating payments from the head office disbursing account (demo)", 10, "OPERATING", null,
                new BigDecimal("50000000.00"), bank, date, "Treasury instruction: one account for very large payments (demo)");
        demo.rule(d.user(MIA), null, "Claimants paid from the head office disbursing account (demo)", 20, "OPERATING", "CLAIMANT", null, bank, date.plusDays(1),
                "Proposed: claimants' checks from one account (demo)");
        // increment 132: the placeholder rule set, one approved rule per fund (operating, charity, prize) for the head office and
        // the NCR-01 branch, until PCSO approves its own (pcso-decisions row 14)
        var ncr = d.bean(ph.gov.pcso.fas.organization.OrgDirectory.class).unitByCodeOn("NCR-01", date).orElseThrow().publicId();
        for (var r : List.of(
                new Object[] {"Placeholder rule: operating fund, NCR-01 branch, from the branch operations account (demo)", 80, "OPERATING", ncr, "NCR-OPR-01"},
                new Object[] {"Placeholder rule: operating fund, head office, from the head office disbursing account (demo)", 90, "OPERATING", d.ho(), "HO-DSB-01"},
                new Object[] {"Placeholder rule: charity fund, head office, from the charity fund account (demo)", 90, "CHARITY", d.ho(), "HO-CHR-01"},
                new Object[] {"Placeholder rule: prize fund, head office, from the prize fund account (demo)", 90, "PRIZE", d.ho(), "HO-PRZ-01"})) {
            var account = d.jdbc().sql("SELECT public_id FROM cash.bank_account WHERE code = :c").param("c", r[4]).query(UUID.class).single();
            demo.officeRule(d.user(MIA), d.user(NOEL), (String) r[0], (Integer) r[1], (String) r[2], (UUID) r[3], "PHP", account, date,
                    "Placeholder rule set: each fund's checks from its own account until PCSO approves its rules (demo)");
        }
        var prize = d.jdbc().sql("SELECT public_id FROM cash.bank_account WHERE code = 'HO-PRZ-01'").query(UUID.class).single();
        demo.placeholderProfile(d.user(MIA), d.user(NOEL), "BI-DEMO-02", "Prize fund account, placeholder fixed-width and MT940 layouts (demo)",
                "Demo Bank (placeholder layouts)", prize, date);
        var dvs = new ArrayList<UUID>();
        for (var v : List.of(
                new String[] {"SUP-0005", "Fumigation of the archive room (demo, inc 93)", "JS-2026-093", "50212020", "2193.93"},
                new String[] {"SUP-0007", "Courier of check advices (demo, inc 93)", "IC-1293", "50205010", "1393.39"},
                new String[] {"SUP-0010", "Check printer ribbons (demo, inc 93)", "KS-1293", "50213050", "3093.30"},
                new String[] {"SUP-0005", "Emergency pest control, vault (demo, inc 93)", "JS-2026-193", "50212020", "4193.19"})) {
            var supplier = d.jdbc().sql("SELECT public_id FROM sup.supplier WHERE code = :c").param("c", v[0]).query(UUID.class).single();
            var dv = ap.draft(d.user(OLGA), "OPERATING", d.ho(), supplier, date, v[1], v[2], v[3], v[4]);
            ap.submit(d.user(OLGA), dv, null);
            decide.approveVoucher(d.user(CARLA), dv);
            dvs.add(dv);
        }
        var checks = demo.batch(d.user(PIA), dvs.subList(0, 2), bank, date, "demo-inc93-batch-1", "Head office suppliers, today's approved vouchers (demo)");
        demo.printRun(d.user(PIA), bank, checks);
        demo.manual(d.user(PIA), dvs.get(2), bank, date, "PRINTER_UNAVAILABLE", "Check printer under repair; supplier collecting today (demo)",
                List.of(d.user(NOEL)), d.user(PIA));
        demo.manual(d.user(PIA), dvs.get(3), bank, date, "EMERGENCY", "Vault infestation; contractor paid on completion today (demo)", List.of(), null);
        demo.positivePay(d.user(PIA), bank); // sent to the simulated bank and acknowledged by it (SIMBANK-...)
        demo.exception(d.user(PIA), d.user(NOEL), bank, "9999093", date, new BigDecimal("48500.00"));
        demo.presentAltered(d.user(PIA), bank); // an altered check flagged by the bank, waiting for the treasurer
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("chk.assignment_rule", 6, "chk.bank_interface", 2, "chk.check_batch", 1, "chk.print_run", 2, "chk.manual_check_request", 2,
                "chk.positive_pay_file", 1, "chk.positive_pay_exception", 2, "chk.check_origin", 3);
    }
}
