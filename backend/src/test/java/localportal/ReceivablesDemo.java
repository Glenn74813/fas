package localportal;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.accountsreceivable.internal.ArDemoSupport;
import ph.gov.pcso.fas.billing.internal.BillingDemoSupport;
import ph.gov.pcso.fas.cashmanagement.internal.CashFixtures;
import ph.gov.pcso.fas.checkmanagement.internal.CheckTestSupport;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.revenueallocation.internal.RevDemoSupport;
import ph.gov.pcso.fas.suppliers.internal.SupplierFixtures;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Demo records for: Receivables, employee receivables, revenue allocation and billing. Everything is synthetic and is
 * loaded through the real uploads, services and approvals (maker and checker always differ). The foundation's records
 * that the browser tests rely on are left alone: AG-0001 and AG-0002 keep their open sales (the sample remittance file
 * pays them), yesterday's DEMO_LOTTO sales stay at the old ratios (for the recalculation test) and CUST-0001 keeps its
 * one overdue bill (for the penalty and statement test).
 */
final class ReceivablesDemo implements DemoArea {

    private static final String WES = "Wes AR Accountant";
    private static final String XIA = "Xia AR Supervisor";
    private static final String VIC = "Vic Revenue Accountant";
    private static final String YUL = "Yul Legal Officer";
    private static final String CARLA = "Carla Chief Accountant";
    private static final String BEA = "Bea Billing Officer";
    private static final String BO = "Bo Billing Supervisor";

    private static final String SALES = "business_date,draw_date,game_code,agency_code,gross_sales,deductions,net_due\n";
    private static final String REMIT = "bank_account_code,remittance_date,bank_ref,agency_code,agency_name,branch_code,payment_mode,amount,sales_date_to\n";

    /** Agents paying weekly: code, two weeks' gross sales and deductions, and a centavo sales adjustment left open. */
    private static final String[][] WEEKLY = {
        {"AG-0003", "12000.00", "1200.00", "11500.00", "1150.00", "0.60"},
        {"AG-0004", "9000.00", "900.00", "9500.00", "950.00", "0.45"},
        {"AG-0011", "15000.00", "1500.00", "14200.00", "1420.00", "0.80"},
        {"AG-0012", "7000.00", "700.00", "6800.00", "680.00", "0.35"}};

    /** Games added to DEMO_LOTTO: code, name, product line, and the illustrative prize / charity shares (not PCSO's). */
    private static final String[][] GAMES = {
        {"DEMO_642", "Demo Lotto 6/42", "LOTTO", "0.55", "0.30"}, {"DEMO_645", "Demo Mega Lotto 6/45", "LOTTO", "0.55", "0.30"},
        {"DEMO_649", "Demo Super Lotto 6/49", "LOTTO", "0.55", "0.30"}, {"DEMO_655", "Demo Grand Lotto 6/55", "LOTTO", "0.55", "0.30"},
        {"DEMO_658", "Demo Ultra Lotto 6/58", "LOTTO", "0.55", "0.30"}, {"DEMO_2D", "Demo 2D", "DIGIT", "0.60", "0.25"},
        {"DEMO_3D", "Demo 3D", "DIGIT", "0.60", "0.25"}, {"DEMO_4D", "Demo 4D", "DIGIT", "0.60", "0.25"},
        {"DEMO_6D", "Demo 6D", "DIGIT", "0.60", "0.25"}};

    /** Increment 102 (CL-011): the other product lines, with ratios only (no sales); and the authority shown with each product line's ratios. */
    private static final String[][] OTHER_GAMES = {
        {"DEMO_STL", "Demo Small Town Lottery", "STL", "0.50", "0.30"}, {"DEMO_INSTANT", "Demo Instant Tickets", "INSTANT", "0.50", "0.35"}};
    private static final java.util.Map<String, String> RATIO_BASIS = java.util.Map.of(
            "LOTTO", "RA 1169 Sec. 6 as amended by BP 42: prize 55%, charity 30%, operating 15% (printing cost 3% within it) (demo)",
            "DIGIT", "PCSO Board resolution for digit games: prize 60%, charity 25%, operating 15% (variation of RA 1169 Sec. 6) (demo)",
            "STL", "2020 STL Revised IRR and the Board's STL resolution: prize 50%, charity 30%, operating 20% (demo)",
            "INSTANT", "PCSO Board resolution for instant tickets: prize 50%, charity 35%, operating 15% (demo)");

    private DemoContext d;
    private LocalDate today;
    private WorkflowFixtures wf;

    @Override
    public void load(DemoContext d) {
        this.d = d;
        this.today = d.today();
        this.wf = new WorkflowFixtures(d.ctx());
        loadAgentsAndSales();
        loadRemittancesAndWriteOffs();
        var advances = loadEmployees();
        loadCollections(advances);
        loadPrizes();
        loadBilling();
    }

    private LocalDate day(int daysAgo) {
        return today.minusDays(daysAgo);
    }

    private static String net(String gross, String deductions) {
        return new BigDecimal(gross).subtract(new BigDecimal(deductions)).toPlainString();
    }

    /** Uploads a file and submits it, leaving it in the approver's tasks. */
    private void uploadForApproval(String uploader, String type, String fileName, String csv) {
        var job = d.as(uploader, () -> ImportTestSupport.upload(d.ctx(), type, fileName, new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        d.as(uploader, () -> ImportTestSupport.submit(d.ctx(), job.id()));
    }

    /**
     * Ten more agents of the NCR-01 branch through the agent master upload (and an eleventh waiting for Xia), nine more
     * games with illustrative ratios from today (DEMO_LOTTO's are unchanged), and sales: old unpaid sales for the
     * collection screens, two weeks of sales for the agents who pay weekly, and today's sales of the new games.
     */
    private void loadAgentsAndSales() {
        var names = List.of("Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten", "Eleven", "Twelve");
        var cities = List.of("Mandaluyong City", "Pasig City", "Quezon City", "Manila", "Makati City", "Taguig City", "Marikina City", "San Juan City",
                "Pasay City", "Caloocan City");
        var agents = new StringBuilder("agency_code,agency_name,branch_code,agent_type,bond_type,bond_amount,bond_expiry,agreement_expiry,address,email,contact_no\n");
        for (int i = 0; i < names.size(); i++) {
            agents.append(String.format("AG-%04d,Demo Lotto Outlet %s,NCR-01,%s,%s,%s,%s,%s,%d Demo Street %s,outlet%d@demo-agents.invalid,0917-100-%04d%n",
                    i + 3, names.get(i), i % 3 == 0 ? "CORPORATION" : "INDIVIDUAL", i % 4 == 0 ? "CASH" : "SURETY", i % 4 == 0 ? "30000.00" : "50000.00",
                    today.plusMonths(6 + i), today.plusYears(1).plusMonths(i), 10 + i, cities.get(i), i + 3, i + 3));
        }
        d.upload(WES, XIA, "AGENT_MASTER", "IMPORT_AGENT_MASTER", "demo-agents.csv", agents.toString());
        uploadForApproval(WES, "AGENT_MASTER", "demo-agent-new.csv", "agency_code,agency_name,branch_code,agent_type,bond_type,bond_amount,bond_expiry,"
                + "agreement_expiry,address\nAG-0013,Demo Lotto Outlet Thirteen,NCR-01,INDIVIDUAL,SURETY,50000.00," + today.plusYears(1) + ","
                + today.plusYears(1) + ",23 Demo Street Valenzuela City\n");

        var rev = new RevDemoSupport(d.ctx());
        var rules = new StringBuilder("[{\"game\":\"DEMO_LOTTO\",\"rounding\":\"HALF_UP\",\"deductionsBorneBy\":\"OPERATING/OPERATING\",\"shares\":["
                + "{\"fund\":\"PRIZE\",\"category\":\"PRIZE\",\"rate\":0.50},{\"fund\":\"CHARITY\",\"category\":\"CHARITY\",\"rate\":0.35},"
                + "{\"fund\":\"OPERATING\",\"category\":\"OPERATING\",\"rate\":0.12},{\"fund\":\"OPERATING\",\"category\":\"PRINTING_COST\",\"rate\":0.03}],"
                + "\"basis\":\"RA 1169 Sec. 6 as amended by BP 42, corrected by the Board for this game: prize 50%, charity 35%, operating 15% (demo)\"}");
        for (var g : java.util.stream.Stream.concat(java.util.Arrays.stream(GAMES), java.util.Arrays.stream(OTHER_GAMES)).toList()) {
            rev.game(d.user(VIC), g[0], g[1], g[2]);
            var operating = BigDecimal.ONE.subtract(new BigDecimal(g[3])).subtract(new BigDecimal(g[4])).subtract(new BigDecimal("0.03"));
            rules.append(",{\"game\":\"").append(g[0]).append("\",\"rounding\":\"HALF_UP\",\"deductionsBorneBy\":\"OPERATING/OPERATING\",\"shares\":[")
                    .append("{\"fund\":\"PRIZE\",\"category\":\"PRIZE\",\"rate\":").append(g[3]).append("},")
                    .append("{\"fund\":\"CHARITY\",\"category\":\"CHARITY\",\"rate\":").append(g[4]).append("},")
                    .append("{\"fund\":\"OPERATING\",\"category\":\"OPERATING\",\"rate\":").append(operating.toPlainString()).append("},")
                    .append("{\"fund\":\"OPERATING\",\"category\":\"PRINTING_COST\",\"rate\":0.03}],\"basis\":\"").append(RATIO_BASIS.get(g[2])).append("\"}");
        }
        rules.append("]");
        // the new games' ratios start today; yesterday keeps the corrected DEMO_LOTTO ratios the recalculation test previews
        new ConfigTestSupport(d.ctx()).approved(d.user("Ivan Config Maker"), d.user("Joy Config Approver"), "rev.allocation-rules", rules.toString(), today);

        // old sales still unpaid: penalties, letters and collection cases follow them
        var old = new StringBuilder(SALES);
        for (var s : List.of(new String[] {"AG-0007", "75", "6000.00", "600.00"}, new String[] {"AG-0008", "62", "4500.00", ""},
                new String[] {"AG-0009", "40", "3000.00", "300.00"}, new String[] {"AG-0010", "35", "2500.00", ""})) {
            var date = day(Integer.parseInt(s[1]));
            old.append(date).append(',').append(date).append(",DEMO_LOTTO,").append(s[0]).append(',').append(s[2]).append(',').append(s[3]).append(",\n");
        }
        d.upload(VIC, XIA, "SALES", "IMPORT_SALES", "demo-sales-old.csv", old.toString());

        // two weeks of sales of the weekly payers (each with a small adjustment the next day), and the latest sales of the others
        var weekly = new StringBuilder(SALES);
        for (var w : WEEKLY) {
            weekly.append(day(14)).append(',').append(day(14)).append(",DEMO_LOTTO,").append(w[0]).append(',').append(w[1]).append(',').append(w[2])
                    .append(',').append(net(w[1], w[2])).append('\n');
            weekly.append(day(7)).append(',').append(day(7)).append(",DEMO_LOTTO,").append(w[0]).append(',').append(w[3]).append(',').append(w[4])
                    .append(',').append(net(w[3], w[4])).append('\n');
            weekly.append(day(6)).append(',').append(day(6)).append(",DEMO_LOTTO,").append(w[0]).append(',').append(w[5]).append(",,\n");
        }
        weekly.append(day(6)).append(',').append(day(6)).append(",DEMO_LOTTO,AG-0005,7000.00,,\n");
        weekly.append(day(5)).append(',').append(day(5)).append(",DEMO_LOTTO,AG-0006,5000.00,,\n");
        for (var code : List.of("AG-0007", "AG-0008", "AG-0009", "AG-0010")) {
            weekly.append(day(2)).append(',').append(day(2)).append(",DEMO_LOTTO,").append(code).append(",3200.00,320.00,2880.00\n");
        }
        d.upload(VIC, XIA, "SALES", "IMPORT_SALES", "demo-sales-weekly.csv", weekly.toString());

        // today's sales of the new games (two of them advance sales for tomorrow's draw); one more file waits for Xia
        var current = new StringBuilder(SALES);
        var sellers = List.of("AG-0005", "AG-0006", "AG-0007", "AG-0008", "AG-0009", "AG-0010");
        for (int i = 0; i < sellers.size(); i++) {
            for (int k = 0; k < 2; k++) {
                var game = GAMES[(i + 3 * k) % GAMES.length][0];
                var draw = i < 2 && k == 1 ? today.plusDays(1) : today;
                current.append(today).append(',').append(draw).append(',').append(game).append(',').append(sellers.get(i)).append(',')
                        .append(1500 + 250 * i + 700 * k).append(".00,,\n");
            }
        }
        d.upload(VIC, XIA, "SALES", "IMPORT_SALES", "demo-sales-today.csv", current.toString());
        uploadForApproval(VIC, "SALES", "demo-sales-pending.csv", SALES + today + "," + today + ",DEMO_645,AG-0010,1800.00,180.00,1620.00\n");
    }

    /**
     * Remittances to the NCR-01 collecting account: the weekly payers pay each week exactly, AG-0005 is short and AG-0006
     * over (both waiting until the demo rule on short and excess remittances is approved; AG-0005's is then applied by it,
     * AG-0006's stays held) and one agency is not on file. The weekly payers' centavo adjustments are then written off, one write-off per outcome.
     */
    private void loadRemittancesAndWriteOffs() {
        var csv = new StringBuilder(REMIT);
        for (int i = 0; i < WEEKLY.length; i++) {
            var w = WEEKLY[i];
            var name = "Demo Lotto Outlet " + List.of("Three", "Four", "Eleven", "Twelve").get(i);
            csv.append("NCR-COL-01,").append(day(13)).append(",DEMO-RW1-").append(w[0].substring(3)).append(',').append(w[0]).append(',').append(name)
                    .append(",NCR-01,ONCOLL,").append(net(w[1], w[2])).append(',').append(day(14)).append('\n');
            csv.append("NCR-COL-01,").append(day(6)).append(",DEMO-RW2-").append(w[0].substring(3)).append(',').append(w[0]).append(',').append(name)
                    .append(",NCR-01,EPAY,").append(net(w[3], w[4])).append(',').append(day(7)).append('\n');
        }
        csv.append("NCR-COL-01,").append(day(5)).append(",DEMO-RS-0005,AG-0005,Demo Lotto Outlet Five,NCR-01,ONCOLL,6999.50,").append(day(6)).append('\n');
        csv.append("NCR-COL-01,").append(day(4)).append(",DEMO-RX-0006,AG-0006,Demo Lotto Outlet Six,NCR-01,EPAY,5200.00,").append(day(5)).append('\n');
        csv.append("NCR-COL-01,").append(day(3)).append(",DEMO-RU-0099,AG-0099,Demo Lotto Outlet (not on file),NCR-01,ONCOLL,1500.00,\n");
        d.upload(WES, XIA, "REMITTANCE", "IMPORT_REMITTANCE", "demo-remittances.csv", csv.toString());
        var ar = new ArDemoSupport(d.ctx());
        ar.hold(d.user(WES), "DEMO-RX-0006", "Excess of 200.00 over the sales due; the bank is asked to confirm the deposit (demo)");
        // Increment 182 (TOR 25.1.6): the demo rule for short and excess remittances is approved by two people; the short
        // remittance that waited for it is applied (oldest draw first). AG-0006's excess stays held, an exception by choice.
        new ConfigTestSupport(d.ctx()).approved(d.user("Ivan Config Maker"), d.user("Joy Config Approver"), "ar.remittance-allocation",
                ArDemoSupport.DEMO_REMITTANCE_RULE, today.minusYears(1));
        ar.retry(d.user(WES), "DEMO-RS-0005");

        var reason = "Centavo sales adjustment left after the exact weekly remittance (demo)";
        wf.approve(ArDemoSupport.WRITE_OFF_WORKFLOW, ar.requestWriteOff(d.user(WES), "AG-0003", reason), d.user(XIA));
        wf.approve(ArDemoSupport.WRITE_OFF_WORKFLOW, ar.requestWriteOff(d.user(WES), "AG-0004", reason), d.user(XIA));
        wf.reject(ArDemoSupport.WRITE_OFF_WORKFLOW, ar.requestWriteOff(d.user(WES), "AG-0011", reason), d.user(XIA),
                "Collect it with the next remittance (demo)");
        ar.requestWriteOff(d.user(WES), "AG-0012", reason); // waiting for Xia
    }

    /**
     * Ten more employees (each paid as a supplier-master payee) and thirteen cash advances in every state: vouchers
     * waiting for approval, approved vouchers waiting for a check, and advances paid by check from a demo cash-advance
     * account, then liquidated in full, in part, waiting for approval or rejected; two are overdue. Returns the numbers
     * of the employees with an overdue advance.
     */
    private List<String> loadEmployees() {
        String[][] people = {
            {"EMP-0003", "Abel Field Auditor", "Field auditor"}, {"EMP-0004", "Bianca Events Officer", "Draw events officer"},
            {"EMP-0005", "Carlo Outlet Inspector", "Outlet inspector"}, {"EMP-0006", "Diwa Marketing Officer", "Marketing officer"},
            {"EMP-0007", "Edna Charity Nurse", "Charity program nurse"}, {"EMP-0008", "Fidel Agent Trainer", "Agent relations officer"},
            {"EMP-0009", "Gina Regional Clerk", "Administrative clerk"}, {"EMP-0010", "Hector Branch Auditor", "Internal auditor"},
            {"EMP-0011", "Irma Prize Officer", "Prize payment officer"}, {"EMP-0012", "Jun Board Secretary", "Board secretariat staff"}};
        var ar = new ArDemoSupport(d.ctx());
        var suppliers = new SupplierFixtures(d.ctx());
        var ids = new HashMap<String, UUID>();
        var names = new HashMap<String, String>();
        ids.put("EMP-0001", d.jdbc().sql("SELECT public_id FROM ar.employee WHERE employee_no = 'EMP-0001'").query(UUID.class).single());
        names.put("EMP-0001", "Zed Field Officer");
        for (int i = 0; i < people.length; i++) {
            var p = people[i];
            var payee = suppliers.supplier(d.user("Gio Supplier Admin"), d.user("Hana Supplier Approver"), "SUP-E" + p[0].substring(4), p[1] + " (payee)",
                    String.format("771%06d-00000", i + 3), null, "20101010");
            var email = p[1].toLowerCase().replace(' ', '.') + "@pcso-demo.invalid";
            ids.put(p[0], ar.employee(d.user(WES), p[0], p[1], d.ho(), p[2], email, payee));
            names.put(p[0], p[1]);
        }

        // the account the advances are paid from, funded by a demo journal, its check booklet, and a travel budget for the liquidations
        var mia = d.user("Mia Treasury Officer");
        new CashFixtures(d.ctx()).bankAccount(mia, d.user("Noel Treasurer"), "HO-CAF-01", "Demo Bank", "000321654987", "OPERATING", d.ho(), "10102010");
        d.post(CARLA, "DEMO-CAF", today.withDayOfMonth(1), "Cash advance fund deposited (demo)", "10102010", "30101020", "300000.00");
        var bank = d.jdbc().sql("SELECT public_id FROM cash.bank_account WHERE code = 'HO-CAF-01'").query(UUID.class).single();
        var checks = new CheckTestSupport(d.ctx());
        checks.booklet(d.user("Pia Check Preparer"), bank, 5001, 5100, 7);
        // the travel budget, unless an earlier area has already budgeted the account (a line is loaded only once)
        var travelBudgeted = d.jdbc().sql("""
                SELECT COUNT(*) FROM bud.budget_line l JOIN acct.account a ON a.id = l.account_id
                WHERE l.year_no = :y AND l.fund_code = 'OPERATING' AND a.code = '50201010'""").param("y", today.getYear()).query(Integer.class).single() > 0;
        if (!travelBudgeted) {
            d.upload("Ella Budget Officer", "Fe Budget Approver", "BUDGET_LINES", "IMPORT_BUDGET_LINES", "demo-budget-travel.csv",
                    "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",OPERATING,HO,50201010,150000.00\n");
        }

        String[][] requests = {
            {"EMP-0001", "Field audit of the Bulacan outlets", "8000.00"}, {"EMP-0003", "Agents' training in Baguio City", "15000.00"},
            {"EMP-0004", "Logistics of the Cebu draw event", "25000.00"}, {"EMP-0005", "Outlet inspection in Pampanga", "6000.00"},
            {"EMP-0006", "Sweepstakes caravan in Laguna", "12000.00"}, {"EMP-0007", "Charity medical mission in Batangas", "20000.00"},
            {"EMP-0008", "Agents' seminar in Tarlac", "5000.00"}, {"EMP-0009", "Regional meeting in Naga City", "7500.00"},
            {"EMP-0010", "Audit of the NCR-01 branch", "9000.00"}, {"EMP-0003", "Records inventory at the Pasig warehouse", "4000.00"},
            {"EMP-0011", "Prize payout support in Davao City", "18000.00"}, {"EMP-0012", "Board meeting secretariat expenses", "3500.00"},
            {"EMP-0004", "Fuel for the mobile office", "2500.00"}};
        var made = new ArrayList<ArDemoSupport.Advance>();
        // an employee gets a further advance only once the earlier one is settled (PD 1445 s.89): the 10th and 13th wait
        // until EMP-0003's and EMP-0004's first advances are liquidated below
        for (int i = 0; i < requests.length; i++) {
            if (i == 9 || i == 12) {
                continue;
            }
            var r = requests[i];
            var a = ar.advance(d.user(WES), ids.get(r[0]), d.ho(), r[1], r[2], today.plusDays(10 + 2 * i));
            made.add(a);
            if (i < 11) {
                wf.approve("AP_DV", a.dvId(), d.user(CARLA)); // the last two vouchers wait for Carla
            }
            if (i < 9) { // the first nine are paid by check; two approved vouchers wait for one
                var check = checks.prepare(d.user("Pia Check Preparer"), a.dvId(), bank, today);
                checks.sign(d.user("Quin Countersignatory"), check, 1);
                checks.sign(d.user("Rosa Principal Signatory"), check, 2);
                checks.release(d.user("Sam Disbursing Officer"), check, names.get(r[0]));
            }
        }

        // liquidations: travel and supplies with their receipts, approved by Carla unless noted
        liquidateApproved(ar, made.get(0), "1500.00", travel("Bus fares and lodging, Malolos", "OR-10231", "6500.00"));
        liquidateApproved(ar, made.get(1), null, travel("Venue and meals for 30 agents", "OR-22014", "12000.00"), supplies("Training kits", "SI-5521", "3000.00"));
        liquidateApproved(ar, made.get(2), null, travel("Airfare and hotel, Cebu", "OR-31877", "12000.00"));
        liquidateApproved(ar, made.get(2), "1200.00", travel("Stage rental and transport", "OR-31902", "11800.00"));
        liquidateApproved(ar, made.get(3), null, travel("Van rental, two days", "OR-40015", "3000.00"));
        ar.liquidate(d.user(WES), made.get(3).id(), today, List.of(travel("Meals and tolls", "OR-40022", "2500.00")), null, null); // waiting
        wf.reject(ArDemoSupport.LIQUIDATION_WORKFLOW, ar.liquidate(d.user(WES), made.get(4).id(), today,
                List.of(travel("Caravan expenses", "OR-5", "12000.00")), null, null), d.user(CARLA), "Attach the itemized receipts (demo)");
        ar.liquidate(d.user(WES), made.get(4).id(), today, List.of(travel("Sound system and tarpaulins", "OR-51203", "7000.00"),
                supplies("Flyers and giveaways", "SI-6610", "4500.00")), "500.00", "OR-REF-5"); // resubmitted, waiting
        liquidateApproved(ar, made.get(5), null, travel("Medicines transport and meals", "OR-60118", "9000.00"));
        liquidateApproved(ar, made.get(7), null, travel("Airfare and lodging, Naga City", "OR-80045", "7500.00"));
        liquidateApproved(ar, made.get(8), "800.00", travel("Transport and meals of the audit team", "OR-90061", "8200.00"));
        for (var i : new int[] {9, 12}) { // granted once the first advance was settled; the 13th's voucher waits for Carla
            var r = requests[i];
            var a = ar.advance(d.user(WES), ids.get(r[0]), d.ho(), r[1], r[2], today.plusDays(10 + 2 * i));
            if (i < 11) {
                wf.approve("AP_DV", a.dvId(), d.user(CARLA));
            }
        }

        // two advances are past their liquidation date: the medical mission (partly liquidated) and the seminar
        ar.backdate(made.get(5).caNo(), day(45), day(15));
        ar.backdate(made.get(6).caNo(), day(40), day(10));
        return List.of(requests[5][0], requests[6][0]);
    }

    /** A liquidation approved by Carla; a refund is backed by its official receipt. */
    private void liquidateApproved(ArDemoSupport ar, ArDemoSupport.Advance advance, String refund, ArDemoSupport.Expense... expenses) {
        wf.approve(ArDemoSupport.LIQUIDATION_WORKFLOW, ar.liquidate(d.user(WES), advance.id(), today, List.of(expenses), refund,
                refund == null ? null : "OR-REF-" + advance.caNo()), d.user(CARLA));
    }

    private static ArDemoSupport.Expense travel(String description, String receipt, String amount) {
        return new ArDemoSupport.Expense("50201010", description, receipt, amount);
    }

    private static ArDemoSupport.Expense supplies(String description, String receipt, String amount) {
        return new ArDemoSupport.Expense("50203010", description, receipt, amount);
    }

    /**
     * Collections: penalties charged as of two weeks ago (AG-0002's old sale is left for today's preview), returned-check
     * fees in each state, released and waiting batches of dunning and demand letters, and collection cases from a first
     * call to a legal endorsement, two of them closed.
     */
    private void loadCollections(List<String> overdueEmployees) {
        var ar = new ArDemoSupport(d.ctx());
        long wes = d.user(WES);
        long xia = d.user(XIA);
        ar.assessPenalties(wes, day(16));

        var fee = "Check returned by the bank for insufficient funds (demo)";
        wf.approve(ArDemoSupport.FEE_WORKFLOW, ar.requestFee(wes, "AG-0007", "BOUNCE", fee), xia);
        wf.approve(ArDemoSupport.FEE_WORKFLOW, ar.requestFee(wes, "AG-0008", "BOUNCE", fee), xia);
        wf.approve(ArDemoSupport.FEE_WORKFLOW, ar.requestFee(wes, "AG-0009", "BOUNCE", fee), xia);
        wf.reject(ArDemoSupport.FEE_WORKFLOW, ar.requestFee(wes, "AG-0005", "BOUNCE", fee), xia, "The check cleared on re-deposit (demo)");
        ar.requestFee(wes, "AG-0010", "BOUNCE", fee); // waiting for Xia

        // letters: first notices as of two weeks ago and today's notices released; demand letters wait for release; employees' notices are drafts
        var first = ar.dunning(wes, "AGENT", day(16));
        ar.submitLetters(wes, first);
        wf.approve(ArDemoSupport.LETTER_WORKFLOW, first, xia);
        var notices = ar.dunning(wes, "AGENT", today);
        ar.submitLetters(wes, notices);
        wf.approve(ArDemoSupport.LETTER_WORKFLOW, notices, xia);
        ar.submitLetters(wes, ar.demand(wes, "DEMAND", "4000.00", day(60)));
        ar.dunning(wes, "EMPLOYEE", today);

        // collection cases: activities by Wes, garnishment and legal endorsement by Yul
        long yul = d.user(YUL);
        var seven = ar.openCase(wes, "AGENT", "AG-0007");
        ar.caseAction(wes, seven, "CALL", day(20), "Called the agent; promised to remit by the end of the month", null, null);
        ar.caseAction(wes, seven, "LETTER", day(16), "First notice released", null, null);
        ar.caseAction(wes, seven, "VISIT", day(9), "Visited the outlet; the owner asked for more time", null, null);
        ar.caseAction(yul, seven, "BANK_GARNISHMENT", day(3), "Notice of garnishment served on the agent's bank", "5400.00", "Writ DEMO-2026-01");
        ar.caseAction(yul, seven, "LEGAL_ENDORSEMENT", day(2), "Endorsed to the Legal Department for recovery", null, null);
        var eight = ar.openCase(wes, "AGENT", "AG-0008");
        ar.caseAction(wes, eight, "CALL", day(12), "Called the agent about the second notice", null, null);
        ar.caseAction(wes, eight, "PAYMENT_ARRANGEMENT", day(5), "Agreed to pay 1,500.00 a week", "1500.00", "PA-DEMO-0008");
        for (var c : List.of(new String[] {"AG-0002", "CALL", "Reminded the agent of the unpaid sales of last month"},
                new String[] {"AG-0009", "CALL", "Left a message with the outlet's cashier"},
                new String[] {"AG-0010", "VISIT", "Visited the outlet; the manager will remit next week"},
                new String[] {"AG-0005", "CALL", "Asked the agent to remit the 0.50 short"})) {
            ar.caseAction(wes, ar.openCase(wes, "AGENT", c[0]), c[1], day(4), c[2], null, null);
        }
        for (var c : List.of(new String[] {"AG-0003", "Paid in full through the weekly remittance"}, new String[] {"AG-0004", "Paid in full"})) {
            var id = ar.openCase(wes, "AGENT", c[0]);
            ar.caseAction(wes, id, "CALL", day(10), "Reminded the agent of the week's remittance", null, null);
            ar.closeCase(wes, id, c[1]);
        }
        var nurse = ar.openCase(wes, "EMPLOYEE", overdueEmployees.get(0));
        ar.caseAction(wes, nurse, "LETTER", day(1), "Reminded the employee to liquidate the advance", null, null);
        ar.caseAction(yul, nurse, "WAGE_GARNISHMENT", today, "Salary deduction requested for the unliquidated balance", "11000.00", "Memo DEMO-HR-07");
        ar.caseAction(wes, ar.openCase(wes, "EMPLOYEE", overdueEmployees.get(1)), "CALL", today, "Called the employee about the overdue liquidation", null,
                null);
    }

    /** Prizes won over the last two months, four of them claimed and two past the 30-day claim period. */
    private void loadPrizes() {
        var prizes = new StringBuilder("prize_ref,draw_date,game_code,tier,amount,branch_code\n");
        String[][] won = {
            {"DEMO-PZ-3", "50", "DEMO_LOTTO", "third prize", "800.00"}, {"DEMO-PZ-4", "40", "DEMO_LOTTO", "second prize", "4500.00"},
            {"DEMO-PZ-5", "25", "DEMO_642", "second prize", "12000.00"}, {"DEMO-PZ-6", "20", "DEMO_645", "third prize", "1500.00"},
            {"DEMO-PZ-7", "15", "DEMO_3D", "straight win", "4500.00"}, {"DEMO-PZ-8", "12", "DEMO_2D", "straight win", "4000.00"},
            {"DEMO-PZ-9", "8", "DEMO_649", "third prize", "2000.00"}, {"DEMO-PZ-10", "6", "DEMO_4D", "first prize", "10000.00"},
            {"DEMO-PZ-11", "3", "DEMO_655", "fourth prize", "100.00"}, {"DEMO-PZ-12", "1", "DEMO_6D", "second prize", "40000.00"}};
        for (var w : won) {
            prizes.append(w[0]).append(',').append(day(Integer.parseInt(w[1]))).append(',').append(w[2]).append(',').append(w[3]).append(',').append(w[4])
                    .append(",NCR-01\n");
        }
        d.upload(VIC, XIA, "PRIZES", "IMPORT_PRIZES", "demo-prizes-more.csv", prizes.toString());
        d.upload(VIC, XIA, "PRIZE_CLAIMS", "IMPORT_PRIZE_CLAIMS", "demo-prize-claims.csv", "prize_ref,claimed_on\n"
                + "DEMO-PZ-4," + day(35) + "\nDEMO-PZ-5," + day(20) + "\nDEMO-PZ-7," + day(10) + "\nDEMO-PZ-9," + day(2) + "\n");
    }

    /**
     * Billing: ten more customers, bills in every state (draft, finalized, sent, partly and fully paid, cancelled and
     * waiting for cancellation), payments with their e-receipts (one voided, one waiting to be voided), two cash sales with
     * e-invoices, and recurring schedules (two of them already raising their monthly bills, one paused).
     */
    private void loadBilling() {
        var bill = new BillingDemoSupport(d.ctx());
        long bea = d.user(BEA);
        long bo = d.user(BO);
        var ho = d.ho();
        String[][] people = {
            {"CUST-0002", "Demo Kiosk Ventures Inc.", "CORPORATION"}, {"CUST-0003", "Demo Print Shop Co.", "CORPORATION"},
            {"CUST-0004", "Juan Demo Dela Cruz", "INDIVIDUAL"}, {"CUST-0005", "Demo Events Hub Corp.", "CORPORATION"},
            {"CUST-0006", "Demo ATM Services Corp.", "CORPORATION"}, {"CUST-0007", "Maria Demo Santos", "INDIVIDUAL"},
            {"CUST-0008", "Demo Courier Express Inc.", "CORPORATION"}, {"CUST-0009", "Demo Parking Operators Inc.", "CORPORATION"},
            {"CUST-0010", "Demo Water Refilling Station", "CORPORATION"}, {"CUST-0011", "Demo Municipal Office", "GOVERNMENT"}};
        var c = new HashMap<String, UUID>();
        for (int i = 0; i < people.length; i++) {
            var p = people[i];
            c.put(p[0], bill.customer(bea, p[0], p[1], String.format("2%02d-456-789-000", i + 2), (i + 2) + " Demo Avenue, Mandaluyong City",
                    "billing" + (i + 2) + "@demo-customer.invalid", String.format("0917-000-%04d", i + 2), p[2]));
        }

        // rent and service bills, paid by bank transfer or check
        var kiosk1 = bill.bill(bea, c.get("CUST-0002"), ho, day(60), day(45), "Kiosk space rent (demo)", "RENT", "Lobby kiosk space, September", "8000.00", "VAT",
                true);
        var kiosk2 = bill.bill(bea, c.get("CUST-0002"), ho, day(30), day(15), "Kiosk space rent (demo)", "RENT", "Lobby kiosk space, October", "8000.00", "VAT",
                true);
        bill.pay(bea, c.get("CUST-0002"), ho, day(47), "BANK_TRANSFER", "TRF-DEMO-0201", kiosk1.total(), List.of(kiosk1.id()));
        bill.pay(bea, c.get("CUST-0002"), ho, day(16), "CHECK", "CHK-DEMO-0202", kiosk2.total(), List.of(kiosk2.id()));
        var print = bill.bill(bea, c.get("CUST-0003"), ho, day(25), day(10), "Print shop space rent (demo)", "RENT", "Ground-floor print shop space, October",
                "12000.00", "VAT", true);
        bill.pay(bea, c.get("CUST-0003"), ho, day(12), "BANK_TRANSFER", "TRF-DEMO-0301", new BigDecimal("5000.00"), List.of(print.id()));
        bill.pay(bea, c.get("CUST-0003"), ho, day(3), "CASH", null, new BigDecimal("3000.00"), List.of(print.id()));
        var stall = bill.bill(bea, c.get("CUST-0004"), ho, day(2), today.plusDays(28), "Stall rent (demo)", "RENT", "Stall 4, November", "3500.00", null, true);
        bill.send(bea, stall.id());
        bill.bill(bea, c.get("CUST-0005"), ho, today, today.plusDays(30), "Function hall rent (demo)", "RENT", "Function hall, 8 hours", "15000.00", "VAT",
                false); // a draft
        var atm = bill.bill(bea, c.get("CUST-0006"), ho, day(9), today.plusDays(21), "ATM space rent (demo)", "RENT", "ATM space, November", "6000.00", "VAT",
                true);
        bill.requestCancel(bea, atm.id(), "Billed at the old rate; a corrected bill follows (demo)"); // waiting for Bo
        var booth = bill.bill(bea, c.get("CUST-0007"), ho, day(20), day(5), "Booth rent (demo)", "RENT", "Weekend booth at the lobby", "2500.00", null, true);
        bill.requestCancel(bea, booth.id(), "The event was cancelled (demo)");
        wf.approve(BillingDemoSupport.CANCEL_WORKFLOW, booth.cancelRef(), bo);
        bill.bill(bea, c.get("CUST-0008"), ho, day(40), day(30), "Parcel counter rent (demo)", "RENT", "Parcel counter, September", "4000.00", "VAT", true);
        var parking = bill.bill(bea, c.get("CUST-0009"), ho, day(15), today.plusDays(15), "Parking area rent (demo)", "RENT", "Basement parking, November",
                "20000.00", "VAT", true);
        bill.pay(bea, c.get("CUST-0009"), ho, day(1), "EFT", "EFT-DEMO-0901", parking.total().add(new BigDecimal("1000.00")), List.of(parking.id()));
        var water1 = bill.bill(bea, c.get("CUST-0010"), ho, day(35), day(20), "Refilling station space (demo)", "RENT", "Water station space, October", "3000.00",
                null, true);
        var water2 = bill.bill(bea, c.get("CUST-0010"), ho, day(5), today.plusDays(10), "Refilling station space (demo)", "RENT", "Water station space, November",
                "3000.00", null, true);
        bill.pay(bea, c.get("CUST-0010"), ho, day(4), "E_WALLET", "EW-DEMO-1001", water1.total().add(water2.total()), List.of(water1.id(), water2.id()));
        var office = bill.bill(bea, c.get("CUST-0011"), ho, day(18), today.plusDays(12), "Satellite office space (demo)", "RENT", "Office space, November",
                "10000.00", null, true);
        var bounced = bill.pay(bea, c.get("CUST-0011"), ho, day(14), "CHECK", "CHK-DEMO-1101", office.total(), List.of(office.id()));
        bill.requestVoid(bea, bounced, "The check bounced (demo)");
        wf.approve(BillingDemoSupport.CANCEL_WORKFLOW, bounced, bo);
        var keyed = bill.pay(bea, c.get("CUST-0011"), ho, day(7), "BANK_TRANSFER", "TRF-DEMO-1102", new BigDecimal("4000.00"), List.of(office.id()));
        bill.requestVoid(bea, keyed, "Amount keyed in twice (demo)"); // waiting for Bo
        bill.cashSale(bea, c.get("CUST-0004"), ho, day(8), "CASH", null, "Sale of bid documents (demo)", "RENT", "Bid documents, two sets", "1000.00", "VAT");
        bill.cashSale(bea, c.get("CUST-0005"), ho, day(1), "CREDIT_CARD", "CC-DEMO-0501", "Venue reservation fee (demo)", "RENT", "Function hall reservation",
                "2000.00", "VAT");

        // recurring schedules: the kiosk and the parcel counter bill every month from 40 days ago, the others start later
        String[][] schedules = {
            {"CUST-0002", "Lobby kiosk space", "8000.00", "MONTHLY", "40"}, {"CUST-0008", "Parcel counter", "4000.00", "MONTHLY", "40"},
            {"CUST-0003", "Ground-floor print shop space", "12000.00", "MONTHLY", "-21"}, {"CUST-0004", "Stall 4", "3500.00", "MONTHLY", "-22"},
            {"CUST-0006", "ATM space", "6000.00", "QUARTERLY", "-51"}, {"CUST-0009", "Basement parking", "20000.00", "MONTHLY", "-20"},
            {"CUST-0010", "Water station space", "3000.00", "MONTHLY", "-25"}, {"CUST-0011", "Satellite office space", "10000.00", "SEMI_ANNUAL", "-50"},
            {"CUST-0007", "Lobby display panel", "1500.00", "ANNUAL", "-30"}};
        UUID paused = null;
        for (var s : schedules) {
            var id = bill.recurring(bea, c.get(s[0]), ho, s[1] + " rent (demo)", s[1] + " at the head office, under a demo lease.", s[1] + " rent, 1 period",
                    s[2], s[3], day(Integer.parseInt(s[4])), null, 15, true);
            if (s[0].equals("CUST-0007")) {
                paused = id;
            }
        }
        bill.generateDue(bea, today);
        bill.setRecurringStatus(bea, paused, "PAUSED");
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.ofEntries(
                Map.entry("ar.agent", 12), Map.entry("ar.employee", 12), Map.entry("ar.receivable", 60), Map.entry("ar.remittance", 11),
                Map.entry("ar.write_off", 4), Map.entry("ar.fee_charge", 5), Map.entry("ar.letter", 10), Map.entry("ar.letter_batch", 4),
                Map.entry("ar.collection_case", 10), Map.entry("ar.cash_advance", 13), Map.entry("ar.liquidation", 11),
                Map.entry("rev.game", 12), Map.entry("rev.sales_line", 30), Map.entry("rev.prize", 12),
                Map.entry("bill.customer", 11), Map.entry("bill.billing_statement", 15), Map.entry("bill.recurring_bill", 10),
                Map.entry("bill.e_document", 10), Map.entry("bill.payment", 10));
    }
}
