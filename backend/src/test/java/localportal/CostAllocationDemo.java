package localportal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accounting.internal.CostAllocationDemoSupport;
import ph.gov.pcso.fas.accounting.internal.CostAllocationDemoSupport.Criterion;
import ph.gov.pcso.fas.accounting.internal.CostAllocationDemoSupport.Target;
import ph.gov.pcso.fas.organization.OrgDirectory;

/**
 * Cost allocation, increment 77 (TOR 1.15, 2.1.15): the statistics master (headcount and transactions entered on
 * screen, floor area uploaded), a step-down pair (ICT services first, then administrative services, which includes what
 * ICT charged to it), a weighted-criteria rule, a monthly scheduled rule and a cross-fund rule waiting for approval.
 * Prepared by Ben Accountant and approved by Carla Chief Accountant. Costs are accrued (never cash) at the head office's
 * departments, on accounts no other demo pool uses; all figures and amounts are synthetic "(demo)".
 */
final class CostAllocationDemo implements DemoArea {

    private static final String ACCRUED = "29999990";

    @Override
    public void load(DemoContext d) {
        var ben = d.user("Ben Accountant");
        var carla = d.user("Carla Chief Accountant");
        var s = new CostAllocationDemoSupport(d.ctx());
        var org = d.bean(OrgDirectory.class);
        var fin = org.unitByCodeOn("HO-FIN", d.today()).orElseThrow().publicId();
        var ops = org.unitByCodeOn("HO-OPS", d.today()).orElseThrow().publicId();
        var adm = org.unitByCodeOn("HO-ADM", d.today()).orElseThrow().publicId();
        var itd = org.unitByCodeOn("HO-ITD", d.today()).orElseThrow().publicId();
        // the last finished month of this year (in January: the days so far)
        var today = d.today();
        var from = today.getMonthValue() >= 2 ? today.withDayOfMonth(1).minusMonths(1) : today.withDayOfYear(1);
        var to = today.getMonthValue() >= 2 ? today.withDayOfMonth(1).minusDays(1) : today;
        var month = from.withDayOfMonth(1);

        // statistics master, approved by a second person
        var headcount = s.statistic(ben, carla, "HEADCOUNT", "Headcount", "persons", "Plantilla and contract personnel per office at month end (demo)");
        var floor = s.statistic(ben, carla, "FLOOR-AREA", "Floor area", "square metres", "Floor area occupied per the building plan (demo)");
        var transactions = s.statistic(ben, carla, "TRANSACTIONS", "Number of transactions", "transactions", "Vouchers and receipts processed in the month (demo)");
        s.figures(ben, carla, headcount, month, "HR plantilla report (demo)", ordered(fin, "42", ops, "118", adm, "35", itd, "22"));
        d.upload("Ben Accountant", "Carla Chief Accountant", "ALLOC_STATISTICS", "IMPORT_ALLOC_STATISTICS", "floor-area-demo.csv",
                "statistic,office,month,value,note\n"
                        + "FLOOR-AREA,HO-FIN," + month + ",420,Building plan (demo)\n"
                        + "FLOOR-AREA,HO-OPS," + month + ",960,Building plan (demo)\n"
                        + "FLOOR-AREA,HO-ADM," + month + ",310,Building plan (demo)\n"
                        + "FLOOR-AREA,HO-ITD," + month + ",180,Building plan (demo)\n");
        s.figures(ben, null, transactions, month, "Transaction counts from the system logs (demo)", ordered(fin, "1840", ops, "3215", adm, "610", itd, "95"));
        s.statistic(ben, null, "VEHICLES", "Vehicles assigned", "vehicles", "Service vehicles assigned per office (demo)");

        // step-down: ICT services (step 1) by headcount, charging administration too; administrative services (step 2) by floor area
        post(d, itd, "DEMO-ALLOC-ICT", from, "Software subscriptions for the month (demo)", "50299070", "186000.00");
        post(d, adm, "DEMO-ALLOC-ADM1", from, "Membership dues of the administrative services (demo)", "50299060", "42000.00");
        post(d, adm, "DEMO-ALLOC-ADM2", from, "Subscriptions of the administrative services (demo)", "50299070", "18500.00");
        var ict = s.rule(ben, carla, "ICT-SD", "ICT services by headcount, step 1 (demo)", "OPERATING", List.of("50299070"), itd, "STATISTIC", headcount, null,
                List.of(new Target(fin, false, "50299070", null, null), new Target(ops, false, "50299070", null, null),
                        new Target(adm, false, "50299070", null, null)), null, null, null, null, 1, null, null);
        var admin = s.rule(ben, carla, "ADM-SD", "Administrative services by floor area, step 2 (demo)", "OPERATING", List.of("50299070", "50299060"), adm,
                "STATISTIC", floor, null, List.of(new Target(fin, false, "50299070", null, null), new Target(ops, false, "50299070", null, null)), null, null,
                null, null, 2, null, null);
        var runs = s.stepDown(ben, from, to, List.of(ict, admin));
        for (var run : runs) {
            s.approve(CostAllocationDemoSupport.RUN_WORKFLOW, run, carla); // step 1 first, then step 2
        }

        // weighted criteria: 60% headcount, 40% salaries
        s.rule(ben, carla, "RECORDS-WT", "Records management by headcount and salaries (demo)", "OPERATING", List.of("50213050"), adm, "WEIGHTED", null,
                List.of(new Criterion(headcount, null, "60"), new Criterion(null, "50101010", "40")),
                List.of(new Target(fin, false, "50213050", null, null), new Target(ops, false, "50213050", null, null)), null, null, null, null, null, null, null);
        // prepared every month by the schedule (for approval), from this month
        s.rule(ben, carla, "TAX-M", "Building taxes and licenses by floor area, monthly (demo)", "OPERATING", List.of("50215010"), adm, "STATISTIC", floor,
                null, List.of(new Target(fin, false, "50215010", null, null), new Target(ops, false, "50215010", null, null),
                        new Target(itd, false, "50215010", null, null)), null, null, null, null, null, "MONTHLY", today.withDayOfMonth(1));
        // cross-fund: 30% of the operations office's ICT share charged to the Charity Fund, through the inter-fund accounts (waits for approval)
        s.rule(ben, null, "ICT-CHARITY", "ICT services shared with the Charity Fund (demo)", "OPERATING", List.of("50205030"), itd, "RATIO", null, null,
                List.of(new Target(ops, false, "50205030", "70", null), new Target(ops, false, "50205030", "30", "CHARITY")), null, null, "10304050", "20301050",
                null, null, null);
    }

    private static Map<UUID, String> ordered(Object... pairs) {
        var m = new LinkedHashMap<UUID, String>();
        for (int i = 0; i < pairs.length; i += 2) {
            m.put((UUID) pairs[i], (String) pairs[i + 1]);
        }
        return m;
    }

    /** An accrued expense of an office of the head office (OPERATING fund), dated within the period. */
    private static void post(DemoContext d, UUID unit, String ref, LocalDate date, String text, String debit, String amount) {
        var a = new BigDecimal(amount);
        d.as("Carla Chief Accountant", () -> d.tx().execute(x -> d.bean(PostingApi.class).post(new PostingApi.PostingRequest("demo", "DEMO", ref, "POSTED",
                "demo:" + ref, date, date, false, text, List.of(new PostingApi.Line(debit, "OPERATING", unit, a, null, text, null, null),
                        new PostingApi.Line(ACCRUED, "OPERATING", unit, null, a, text, null, null))))));
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.ofEntries(Map.entry("acct.allocation_statistic", 4), Map.entry("acct.allocation_stat_batch", 3),
                Map.entry("acct.allocation_stat_value", 12), Map.entry("acct.allocation_criterion", 2), Map.entry("acct.allocation_run_carry", 1),
                Map.entry("acct.allocation_pool_account", 15));
    }
}
