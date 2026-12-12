package localportal;

import java.time.LocalDate;
import java.util.Map;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.revenueallocation.internal.RevAllocationReportsSupport;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Revenue allocation, TOR 19.1–19.13 (Increment 140). The sales structure of TOR 19.3 in full: the Visayas and
 * Mindanao areas with their regions, and the STBR and NCL regions beside NCR in Luzon, one demo branch each with two
 * agents and a week of sales (and a day last month), so the allocation reads daily and monthly by area, region and
 * branch. The fund distribution and forfeiture treatment are FAS's placeholders, approved as they are; forfeitures up
 * to twelve days ago are booked, later ones wait. Everything here is demo data, not PCSO's.
 */
final class RevenueAllocationDemo implements DemoArea {

    private static final String VIC = "Vic Revenue Accountant";
    private static final String XIA = "Xia AR Supervisor";
    private static final String WES = "Wes AR Accountant";
    /** Code, name, type, parent code: parents first. */
    private static final String[][] OFFICES = {
        {"STBR", "Southern Tagalog and Bicol Region (demo)", "REGION", "LUZON"}, {"NCL", "Northern and Central Luzon Region (demo)", "REGION", "LUZON"},
        {"VISAYAS-A", "Visayas Area (demo)", "AREA", null}, {"VISAYAS", "Visayas Region (demo)", "REGION", "VISAYAS-A"},
        {"MINDANAO-A", "Mindanao Area (demo)", "AREA", null}, {"MINDANAO", "Mindanao Region (demo)", "REGION", "MINDANAO-A"},
        {"STBR-01", "Lucena Branch (demo)", "BRANCH", "STBR"}, {"NCL-01", "San Fernando Branch (demo)", "BRANCH", "NCL"},
        {"VIS-01", "Cebu Branch (demo)", "BRANCH", "VISAYAS"}, {"MIN-01", "Davao Branch (demo)", "BRANCH", "MINDANAO"}};
    private static final String[] BRANCHES = {"STBR-01", "NCL-01", "VIS-01", "MIN-01"};

    private DemoContext d;
    private LocalDate today;

    @Override
    public void load(DemoContext d) {
        this.d = d;
        this.today = d.today();
        offices();
        agentsAndSales();
        settings();
        prizes();
    }

    private void offices() {
        var org = new OrgFixtures(d.ctx());
        var dir = d.bean(OrgDirectory.class);
        long admin = d.user("Ana Administrator");
        var luzon = dir.unitByCodeOn("LUZON", today).orElseThrow().publicId();
        var root = dir.unitByCodeOn("HO", today).map(OrgDirectory.UnitRef::publicId).orElse(null);
        for (var o : OFFICES) {
            var parent = o[3] == null ? root : o[3].equals("LUZON") ? luzon : dir.unitByCodeOn(o[3], today).orElseThrow().publicId();
            org.named(admin, o[0], o[1], o[2], parent, AccountingFixtures.EPOCH);
        }
    }

    private void agentsAndSales() {
        var agents = new StringBuilder("agency_code,agency_name,branch_code,agent_type,bond_type,bond_amount,bond_expiry,agreement_expiry,address,email,contact_no\n");
        var sales = new StringBuilder("business_date,draw_date,game_code,agency_code,gross_sales,deductions,net_due\n");
        int n = 0;
        for (var b : BRANCHES) {
            for (int k = 1; k <= 2; k++) {
                n++;
                var code = String.format("AG-%s-%d", b.replace("-", ""), k);
                agents.append(String.format("%s,Demo Outlet %s %d,%s,INDIVIDUAL,SURETY,%s,%s,%s,%d Demo Avenue,outlet-%s@demo-agents.invalid,0917-200-%04d%n",
                        code, b, k, b, k == 1 ? "50000.00" : "40000.00", k == 2 ? today.plusMonths(3) : today.plusYears(1),
                        today.plusYears(2), 10 + n, code.toLowerCase(java.util.Locale.ROOT), n));
                for (int day = 1; day <= 6; day++) {
                    var date = today.minusDays(day);
                    var gross = 8000 + 1000 * n + 250 * day;
                    sales.append(date).append(',').append(date).append(",DEMO_LOTTO,").append(code).append(',').append(gross).append(".00,,\n");
                }
                var lastMonth = today.minusMonths(1).withDayOfMonth(15);
                sales.append(lastMonth).append(',').append(lastMonth).append(",DEMO_LOTTO,").append(code).append(',').append(20000 + 500 * n).append(".00,,\n");
            }
        }
        d.upload(WES, XIA, "AGENT_MASTER", "IMPORT_AGENT_MASTER", "demo-agents-areas.csv", agents.toString());
        d.upload(VIC, XIA, "SALES", "IMPORT_SALES", "demo-sales-areas.csv", sales.toString());
    }

    private void settings() {
        var cfg = new ConfigTestSupport(d.ctx());
        long ivan = d.user("Ivan Config Maker");
        long joy = d.user("Joy Config Approver");
        cfg.approved(ivan, joy, "rev.fund-distribution", RevAllocationReportsSupport.placeholder("rev.fund-distribution"), AccountingFixtures.EPOCH);
        cfg.approved(ivan, joy, "rev.forfeiture-treatment", RevAllocationReportsSupport.placeholder("rev.forfeiture-treatment"), AccountingFixtures.EPOCH);
        var acct = new AccountingFixtures(d.ctx());
        long chief = d.user("Carla Chief Accountant");
        long controller = d.user("Dante Controller");
        acct.rule(chief, controller, "PRIZE_FORFEITURE", "PRIZE", null, null, "20101120");     // Prizes Payable
        acct.rule(chief, controller, "PRIZE_FORFEITURE", "DUE_TO", null, null, "20301050");    // Due to Other Funds
        acct.rule(chief, controller, "PRIZE_FORFEITURE", "DUE_FROM", null, null, "10304050");  // Due from Other Funds
        acct.rule(chief, controller, "PRIZE_FORFEITURE", "FORFEITED", null, null, "40202310"); // Forfeited Prizes
    }

    /** Prizes of the new branches: some forfeited long enough ago to be booked twelve days ago, some forfeited since. */
    private void prizes() {
        var p = new StringBuilder("prize_ref,draw_date,game_code,tier,amount,branch_code\n");
        String[][] won = {{"DEMO-PZ-V1", "60", "VIS-01", "second prize", "3500.00"}, {"DEMO-PZ-M1", "48", "MIN-01", "third prize", "900.00"},
            {"DEMO-PZ-S1", "38", "STBR-01", "second prize", "2500.00"}, {"DEMO-PZ-N1", "33", "NCL-01", "fourth prize", "200.00"},
            {"DEMO-PZ-V2", "10", "VIS-01", "third prize", "750.00"}};
        for (var w : won) {
            p.append(w[0]).append(',').append(today.minusDays(Integer.parseInt(w[1]))).append(",DEMO_LOTTO,").append(w[3]).append(',').append(w[4])
                    .append(',').append(w[2]).append('\n');
        }
        d.upload(VIC, XIA, "PRIZES", "IMPORT_PRIZES", "demo-prizes-areas.csv", p.toString());
        new RevAllocationReportsSupport(d.ctx()).bookForfeitures(d.user(VIC), today.minusDays(12));
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("org.org_unit", 10, "rev.sales_line", 56, "rev.prize", 5);
    }
}
