package localportal;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.accountspayable.internal.ApTestSupport;
import ph.gov.pcso.fas.billing.internal.BillingDemoSupport;
import ph.gov.pcso.fas.cashmanagement.internal.CashDemoSupport;
import ph.gov.pcso.fas.cashmanagement.internal.CashDemoSupport.Payment;
import ph.gov.pcso.fas.identity.OrgScopeResolver;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.procurement.internal.ProcTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Branch-scoped access, Increment 167 (TOR 1.6, 27.2.10): the branch demo users' grants, limited to their office and the
 * offices below it, and a few records in each of the Cebu, Davao and NCR-01 branches, so that a branch user signing in
 * sees the branch's own receipts, deposits, bank accounts, vouchers, purchase requests, bills and budget, and nothing of
 * the other branches, while head office sees them all and the consolidated trial balance has a column per branch.
 *
 * <p>Runs after {@link RevenueAllocationDemo}, which creates the Cebu (VIS-01) and Davao (MIN-01) branches; NCR-01 and
 * its bank accounts come from the foundation and {@link TreasuryPayablesDemo}. Every amount and name is synthetic.
 * Budgets and vouchers are on accounts outside the demo's PS / MOOE / CO classes, so the head office's registry of
 * budget utilization keeps its figures.
 */
final class BranchScopeDemo implements DemoArea {

    static final String CEBU = "VIS-01";
    static final String DAVAO = "MIN-01";
    static final String NCR = "NCR";
    private static final String NCR_BRANCH = "NCR-01";
    private static final String ELECTRICITY = "50204020"; // Electricity Expenses
    private static final String REPAIRS = "50213050";     // Repairs and Maintenance-Machinery and Equipment

    /**
     * A branch: its code and name, the collections bank account to open for it (null: it already has {@code bankCode}),
     * that account's number, who collects and who prepares its voucher, and the amounts of its records.
     */
    private record Branch(String code, String label, String newBank, String bankCode, String bankNo, String cashier, String clerk, String[] orders,
            String voucherGross, String prCost, String billAmount, String customerNo, String tin) {
    }

    private static final List<Branch> BRANCHES = List.of(
            new Branch(CEBU, "Cebu Branch", "VIS-COL-01", "VIS-COL-01", "000123460011", "Cebu Branch Cashier", "Cebu Branch Accountant",
                    new String[] {"3150.00", "1200.00", "2750.00"}, "4480.00", "8500.00", "7500.00", "CUST-0201", "301-456-789-000"),
            new Branch(DAVAO, "Davao Branch", "MIN-COL-01", "MIN-COL-01", "000123460012", "Davao Branch Cashier", "Olga AP Clerk",
                    new String[] {"2850.00", "1500.00", "1950.00"}, "2240.00", "6200.00", "6400.00", "CUST-0202", "302-456-789-000"),
            new Branch(NCR_BRANCH, "NCR Branch 1", null, "NCR-OPR-01", null, "Rod Cashier", "Olga AP Clerk",
                    new String[] {"1750.00", "950.00"}, "3920.00", "4800.00", "5200.00", "CUST-0203", "303-456-789-000"));

    @Override
    public void load(DemoContext d) {
        var today = d.today();
        var dir = d.bean(OrgDirectory.class);
        grants(d, dir, today);
        budgets(d, today);
        var cash = new CashDemoSupport(d.ctx());
        var ap = new ApTestSupport(d.ctx());
        var proc = new ProcTestSupport(d.ctx());
        var bill = new BillingDemoSupport(d.ctx());
        var wf = new WorkflowFixtures(d.ctx());
        long kim = d.user("Kim Collecting Officer");
        long mia = d.user("Mia Treasury Officer");
        long noel = d.user("Noel Treasurer");
        long carla = d.user("Carla Chief Accountant");
        long ria = d.user("Ria Requisitioner");
        long lou = d.user("Lou Procurement Approver");
        long bea = d.user("Bea Billing Officer");
        var supplier = d.jdbc().sql("SELECT public_id FROM sup.supplier WHERE code = 'SUP-0001'").query(UUID.class).single();
        int n = 0;
        for (var b : BRANCHES) {
            var office = dir.unitByCodeOn(b.code(), today).orElseThrow().publicId();
            // the branch's collections account, opened by the head office's treasury and approved by the Treasurer
            if (b.newBank() != null) {
                cash.bankAccount(mia, noel, b.newBank(), "Demo Bank", b.label() + " (demo)", "PCSO " + b.label() + " collections (demo)", b.bankNo(),
                        "CURRENT", "OPERATING", office, "10102030", "Collections account of the " + b.label() + " (demo)");
            }
            var bank = d.jdbc().sql("SELECT public_id FROM cash.bank_account WHERE code = :c").param("c", b.bankCode()).query(UUID.class).single();
            // orders of payment issued by the head office's collecting officer, collected at the branch counter; all but the
            // last receipt deposited to the branch's account, the last left undeposited for the cashier's list
            long cashier = d.user(b.cashier());
            var receipts = new ArrayList<UUID>();
            for (int i = 0; i < b.orders().length; i++) {
                n++;
                var rental = i % 2 == 0;
                var opNo = cash.order(kim, "OPERATING", office, b.label() + " Demo Payor " + (i + 1), b.label() + " (demo)", null, "BR-DEMO-" + (2000 + n),
                        rental ? "RENTAL" : "BID_DOCUMENTS", (rental ? "Stall rental, " : "Bid documents, ") + b.label() + " (demo)", b.orders()[i]);
                receipts.add(cash.receipt(cashier, opNo, today, List.of(new Payment("CASH", b.orders()[i], null, null))));
            }
            cash.deposit(cashier, bank, today, receipts.subList(0, receipts.size() - 1));
            // a disbursement voucher for the branch's electricity, prepared at the branch (Cebu) or by head office, approved
            long clerk = d.user(b.clerk());
            var dv = ap.draft(clerk, "OPERATING", office, supplier, today, "Electricity of the " + b.label() + " office (demo)",
                    "SI-" + b.code().replace("-", "") + "-0001", ELECTRICITY, b.voucherGross());
            ap.submit(clerk, dv, null);
            wf.approve("AP_DV", dv, carla);
            // a purchase request for a service at the branch, approved
            proc.approvedPr(ria, lou, "OPERATING", office, "SERVICES", "Aircon cleaning, " + b.label() + " office (demo)", today.plusDays(14),
                    List.of(new ProcTestSupport.Item(office, REPAIRS, null, "Cleaning of the office's air conditioners, " + b.label() + " (demo)", "lot", "1",
                            b.prCost())));
            // a bill to a customer of the branch, finalized
            var customer = bill.customer(bea, b.customerNo(), b.label() + " Demo Canteen Services", b.tin(), b.label() + " premises (demo)",
                    "billing-" + b.customerNo().toLowerCase(java.util.Locale.ROOT) + "@demo-customer.invalid", "0917-000-" + b.customerNo().substring(5), "CORPORATION");
            bill.bill(bea, customer, office, today, today.plusDays(30), "Canteen space rent, " + b.label() + " (demo)", "RENT",
                    "Canteen space, " + b.label() + ", this month", b.billAmount(), null, true);
        }
    }

    /** The office-limited demo users' roles, granted now that their offices exist (with the offices below them). */
    private static void grants(DemoContext d, OrgDirectory dir, LocalDate today) {
        var ids = new IdentityFixtures(d.ctx());
        var scopes = d.bean(OrgScopeResolver.class);
        for (var u : DemoData.USERS) {
            if (u.office() == null) {
                continue;
            }
            var unit = scopes.idOf(dir.unitByCodeOn(u.office(), today).orElseThrow().publicId()).orElseThrow();
            u.roles().forEach(r -> ids.activeGrant(d.user(u.name()), r, unit, true));
        }
    }

    /** The branches' own budget lines for the accounts their vouchers and purchase requests charge. */
    private static void budgets(DemoContext d, LocalDate today) {
        var csv = new StringBuilder("year,fund_code,org_unit_code,account_code,amount\n");
        for (var b : BRANCHES) {
            csv.append(today.getYear()).append(",OPERATING,").append(b.code()).append(',').append(ELECTRICITY).append(",120000.00\n");
            csv.append(today.getYear()).append(",OPERATING,").append(b.code()).append(',').append(REPAIRS).append(",60000.00\n");
        }
        d.upload("Ella Budget Officer", "Fe Budget Approver", "BUDGET_LINES", "IMPORT_BUDGET_LINES", "demo-budget-branches.csv", csv.toString());
    }

    private static String inBranches(String table, String alias, String unitColumn) {
        return table + " " + alias + " JOIN org.org_unit u ON u.id = " + alias + "." + unitColumn + " WHERE u.code IN ('VIS-01', 'MIN-01', 'NCR-01')";
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of(
                "iam.role_grant g JOIN iam.fas_user f ON f.id = g.user_id WHERE g.org_unit_id IS NOT NULL AND f.display_name IN "
                        + "('Cebu Branch Cashier', 'Cebu Branch Accountant', 'Davao Branch Cashier', 'NCR Region Head')", 5,
                "cash.bank_account WHERE code IN ('VIS-COL-01', 'MIN-COL-01')", 2,
                inBranches("cash.receipt", "r", "org_unit_id"), 8,
                "cash.deposit x JOIN cash.bank_account b ON b.id = x.bank_account_id WHERE b.code IN ('VIS-COL-01', 'MIN-COL-01')", 2,
                inBranches("ap.disbursement_voucher", "v", "org_unit_id"), 3,
                inBranches("procurement.purchase_request", "p", "org_unit_id"), 3,
                inBranches("bill.billing_statement", "s", "org_unit_id"), 3,
                inBranches("bud.budget_line", "l", "org_unit_id"), 6);
    }
}
