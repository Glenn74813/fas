package localportal;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.accountsreceivable.internal.ArTestSupport;
import ph.gov.pcso.fas.cashmanagement.internal.CashDemoSupport;
import ph.gov.pcso.fas.coaaudit.internal.CoaTestSupport;
import ph.gov.pcso.fas.fixedassets.internal.FaTestSupport;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;

/**
 * Records for the controls added after the review against the COA references (increment 52), all synthetic:
 * accountable officers' fidelity bonds; the status of last year's audit recommendations and COA notices; property
 * reported lost, stolen or damaged at each stage of relief; dishonored checks; and a cashier's overage and shortage.
 */
final class ComplianceDemo implements DemoArea {

    private static final String WES = "Wes AR Accountant";
    private static final String CARLA = "Carla Chief Accountant";
    private static final String PAT = "Pat Property Officer";
    private static final String NOEL = "Noel Treasurer";
    private static final String KIM = "Kim Collecting Officer";
    private static final String LEO = "Leo Cashier";

    @Override
    public void load(DemoContext d) {
        bonds(d);
        findings(d);
        losses(d);
        collections(d);
        controls(d);
    }

    /**
     * Increment 53: the chart's code structure and the petty cash limits as COA's references describe them (demo
     * values), a non-depreciable land class with a parcel of land, and a new fund awaiting approval.
     */
    private void controls(DemoContext d) {
        var cfg = new ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport(d.ctx());
        long maker = d.user("Ivan Config Maker");
        long checker = d.user("Joy Config Approver");
        var epoch = ph.gov.pcso.fas.accounting.internal.AccountingFixtures.EPOCH;
        cfg.approved(maker, checker, "acct.code-structure", "{\"lengths\": [1, 3, 5, 8], \"typeByFirstDigit\": {\"1\": \"ASSET\", \"2\": \"LIABILITY\", "
                + "\"3\": \"EQUITY\", \"4\": \"INCOME\", \"5\": \"EXPENSE\"}}", epoch);
        cfg.approved(maker, checker, "cash.petty-cash-rules", "{\"maxPerVoucher\": 15000.00, \"splitWindowDays\": 1, \"excludedAccounts\": [\"50101010\"]}",
                epoch);
        var acct = new ph.gov.pcso.fas.accounting.internal.AccountingFixtures(d.ctx());
        long chief = d.user(CARLA);
        long controller = d.user("Dante Controller");
        acct.rule(chief, controller, "FA", "ASSET", null, "LAND", "10601010");
        acct.rule(chief, controller, "FA", "IMPAIRMENT_REVERSAL", null, null, "40602010");
        var fa = new FaTestSupport(d.ctx());
        fa.approvedNonDepreciableClass(d.user(PAT), chief, "LAND", "Land (demo: not depreciated)");
        fa.approvedOpening(d.user(PAT), d.user("Ray Property Approver"), "LAND", "Lot for the provincial district office, 1,200 sq m (demo)", "TCT-DEMO-0001",
                "18000000.00", d.today().minusYears(6), "OPERATING", d.ho(), "Tarlac City");
        new ph.gov.pcso.fas.organization.internal.OrgFixtures(d.ctx()).fundRequest(d.ctx(), chief, "PRINTING_COST", "Printing Cost Fund (demo)",
                "Board resolution creating the fund for ticket printing costs (demo; CL-011)");
        valuation(d, cfg, acct, fa, maker, checker, chief, controller);
        remaining(d, cfg, acct, fa, maker, checker, chief, controller);
    }

    /**
     * Increments 57 and 58: computer software as an intangible asset, the warehouse lease measured under PFRS 16, a time
     * deposit, a journal tagged as a COA audit adjustment, notes to the statements and the BIR remittance day (demo values).
     */
    private void remaining(DemoContext d, ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport cfg,
            ph.gov.pcso.fas.accounting.internal.AccountingFixtures acct, FaTestSupport fa, long maker, long checker, long chief, long controller) {
        long pat = d.user(PAT);
        long ray = d.user("Ray Property Approver");
        acct.rule(chief, controller, "FA", "ASSET", null, "SOFTWARE", "10801020");
        acct.rule(chief, controller, "FA", "ACCUMULATED_DEPRECIATION", null, "SOFTWARE", "10801021");
        acct.rule(chief, controller, "FA", "DEPRECIATION_EXPENSE", null, "SOFTWARE", "50502010");
        fa.approvedClass(pat, chief, "SOFTWARE", "Computer software (demo)", "INTANGIBLE", 60, "0");
        fa.approvedOpening(pat, ray, "SOFTWARE", "Accounting software licence, perpetual, 50 users (demo)", "LIC-DEMO-0001", "1200000.00", d.today().minusYears(1),
                "OPERATING", d.ho(), "Data center");
        // the warehouse PCSO rents, measured as a right-of-use asset and a lease liability (PFRS 16)
        acct.rule(chief, controller, "LEASE", "ROU_ASSET", null, null, "10608020");
        acct.rule(chief, controller, "LEASE", "ROU_ACCUMULATED_DEPRECIATION", null, null, "10608021");
        acct.rule(chief, controller, "LEASE", "LEASE_LIABILITY", null, null, "20101070");
        acct.rule(chief, controller, "LEASE", "INTEREST_EXPENSE", null, null, "50301020");
        acct.rule(chief, controller, "LEASE", "ROU_DEPRECIATION", null, null, "50501990");
        acct.rule(chief, controller, "LEASE", "DIRECT_COSTS", null, null, "20101010");
        fa.leaseMeasured(pat, chief, "LW-DEMO-01", d.today().withDayOfMonth(1), "6.5", "0", "PCSO's incremental borrowing rate from its depository bank (demo)");
        fa.leaseMonthEnds(d.today());
        // a time deposit placed from the operating account
        acct.rule(chief, controller, "INVESTMENT", "TIME_DEPOSIT", null, null, "10211010");
        acct.rule(chief, controller, "INVESTMENT", "TREASURY_BILL", null, null, "10202010");
        acct.rule(chief, controller, "INVESTMENT", "INTEREST_RECEIVABLE", null, null, "10301050");
        acct.rule(chief, controller, "INVESTMENT", "INTEREST_INCOME", null, null, "40202210");
        var cash = new CashDemoSupport(d.ctx());
        cash.investment(d.user("Mia Treasury Officer"), d.user(NOEL), "TIME_DEPOSIT", "Demo Bank", "TD-DEMO-0001", "HO-OPR-01", "500000.00", "5.25",
                d.today().minusMonths(2).withDayOfMonth(1), d.today().plusMonths(4));
        cash.accrueInvestments(d.today());
        // remittance of taxes withheld by the 10th of the next month (demo value; PCSO sets it)
        cfg.approved(maker, checker, "ap.withholding-remittance-day", "10", ph.gov.pcso.fas.accounting.internal.AccountingFixtures.EPOCH);
        // a correction the COA auditor asked for, tagged with its audit observation memorandum
        var j = acct.approvedJournal(d.user("Ben Accountant"), chief, d.today(), d.ho(), "50299990", "10102020", "1250.00");
        acct.tag(chief, j, null, "AOM No. " + d.today().getYear() + "-005: unrecorded bank charges (demo)");
        // notes to the statements of the year: the accounting policies, and the PPE schedule
        var st = new ph.gov.pcso.fas.financialreporting.internal.StatementTestSupport(d.ctx());
        var year = d.today().getYear();
        st.note(chief, controller, year, 1, "General information", "The Philippine Charity Sweepstakes Office (demo) is a government-owned and controlled corporation "
                + "raising and providing funds for health programs, medical assistance and services, and charities of national character.\n\nThese financial "
                + "statements were authorized for issue by the Board of Directors (demo).", List.of(), null);
        st.note(chief, null, year, 2, "Property, plant and equipment and intangible assets", "Property is carried at cost less accumulated depreciation and "
                + "impairment. Depreciation is straight-line over the useful lives PCSO approves; land is not depreciated. Computer software is amortized over five "
                + "years.", List.of(), "PPE_ROLL_FORWARD");
        st.note(chief, null, year, 3, "Cash and cash equivalents", "Cash in banks earns interest at the banks' rates for deposits.", List.of("10102010", "10102020"), null);
    }

    /**
     * Increment 54: property donated, transferred in and built; the allowance for impairment of agents' receivables from
     * demo loss rates; and supplies written down to net realizable value.
     */
    private void valuation(DemoContext d, ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport cfg,
            ph.gov.pcso.fas.accounting.internal.AccountingFixtures acct, FaTestSupport fa, long maker, long checker, long chief, long controller) {
        acct.rule(chief, controller, "FA", "DONATION_SOURCE", null, null, "40402020");
        acct.rule(chief, controller, "FA", "TRANSFER_IN_SOURCE", null, null, "30101020");
        acct.rule(chief, controller, "FA", "CONSTRUCTION_IN_PROGRESS", null, null, "10698030");
        acct.rule(chief, controller, "AR_ALLOWANCE", "ALLOWANCE", null, null, "10301262");
        acct.rule(chief, controller, "AR_ALLOWANCE", "IMPAIRMENT_LOSS", null, null, "50503020");
        acct.rule(chief, controller, "AR_ALLOWANCE", "IMPAIRMENT_REVERSAL", null, null, "40602010");
        acct.rule(chief, controller, "INVENTORY", "WRITE_DOWN_LOSS", null, null, "50503070");
        long pat = d.user(PAT);
        long ray = d.user("Ray Property Approver");
        fa.approvedAcquisition(pat, ray, "DONATION", "ICT", "Multifunction printer-scanner for the charity assistance desk, donated by a partner foundation (demo)", "DON-0001",
                "65000.00", null, d.today().minusDays(20), "OPERATING", d.ho(), "Charity assistance desk", "Deed of donation DD-2026-01");
        fa.approvedAcquisition(pat, ray, "TRANSFER_IN", "ICT", "Server rack transferred from another agency (demo)", "TRF-0001", "250000.00", "75000.00",
                d.today().minusDays(10), "OPERATING", d.ho(), "Data center", "PTR-2026-07 of the transferring agency");
        fa.approvedAcquisition(pat, ray, "CONSTRUCTION", "LAND", "Perimeter fence and gate of the Tarlac lot, construction completed (demo)", "CIP-0001",
                "1450000.00", null, d.today().minusDays(5), "OPERATING", d.ho(), "Tarlac City", "Certificate of completion CC-2026-03");
        cfg.approved(maker, checker, "ar.impairment-rates", "[{\"overDays\": 0, \"rate\": 0.01}, {\"overDays\": 31, \"rate\": 0.05}, "
                + "{\"overDays\": 91, \"rate\": 0.25}, {\"overDays\": 181, \"rate\": 0.50}, {\"overDays\": 366, \"rate\": 1}]",
                ph.gov.pcso.fas.accounting.internal.AccountingFixtures.EPOCH);
        new ArTestSupport(d.ctx()).allowance(d.user(WES), chief, "OPERATING", d.ho(), d.today(), "Provision matrix of the year (demo)");
        // stock on hand at the largest value, written down to 70% of its average cost
        var stock = d.jdbc().sql("""
                SELECT TOP 1 i.item_code, w.code, b.fund_code, CAST(b.total_cost / b.quantity * 0.7 AS DECIMAL(19,2)) FROM inv.stock_balance b
                JOIN inv.item i ON i.id = b.item_id JOIN inv.warehouse w ON w.id = b.warehouse_id WHERE b.quantity > 0 ORDER BY b.total_cost DESC""")
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4).toPlainString()}).single();
        new ph.gov.pcso.fas.inventory.internal.InvTestSupport(d.ctx()).writeDown(d.user("Sol Supply Officer"), d.user(CARLA), stock[0], stock[1],
                stock[2], stock[3], "Supplier price list of the month: the item now sells for less than it cost (demo)");
    }

    private void bonds(DemoContext d) {
        var ar = new ArTestSupport(d.ctx());
        var employees = d.jdbc().sql("SELECT TOP 6 public_id FROM ar.employee WHERE status = 'ACTIVE' ORDER BY employee_no").query(UUID.class).list();
        var year = d.today().getYear();
        for (int i = 0; i < employees.size(); i++) {
            // the second bond ends within the month, so the bond alert has something to show
            var to = i == 1 ? d.today().plusDays(20) : d.today().withDayOfYear(1).plusYears(1).minusDays(1);
            ar.bond(d.user(WES), employees.get(i), "FB-" + year + "-" + String.format("%04d", 101 + i), "Bureau of the Treasury, Fidelity Bond Division (demo)",
                    i < 2 ? "100000.00" : "50000.00", d.today().withDayOfYear(1), to);
        }
    }

    private void findings(DemoContext d) {
        var coa = new CoaTestSupport(d.ctx());
        long carla = d.user(CARLA);
        int last = d.today().getYear() - 1;
        String[][] recs = {
            {"AAR " + last + ", Part II, Obs. 1", "Unreconciled difference between the PPE register and the general ledger", "Reconcile the property register with the ledger monthly and adjust the difference", "IMPLEMENTED"},
            {"AAR " + last + ", Part II, Obs. 2", "Cash advances not liquidated within the prescribed period", "Demand liquidation and stop further advances to employees with unliquidated ones", "IMPLEMENTED"},
            {"AAR " + last + ", Part II, Obs. 3", "Semi-expendable items without Inventory Custodian Slips", "Issue ICS for all semi-expendable items in the custody of end-users", "PARTIAL"},
            {"AAR " + last + ", Part II, Obs. 4", "Dishonored checks not recorded as receivables", "Record dishonored checks under Other Receivables and send the Notice of Dishonored Checks", "IMPLEMENTED"},
            {"AAR " + last + ", Part II, Obs. 5", "Disbursements lacking complete supporting documents", "Require the documents of each kind of claim before approving the voucher", "PARTIAL"},
            {"AAR " + last + ", Part II, Obs. 6", "Physical count of inventories not done semi-annually", "Conduct the physical count and submit the RPCI on time", "NOT_IMPLEMENTED"},
            {"AAR " + last + ", Part II, Obs. 7", "Accountable officers not bonded for their cash accountability", "Bond all accountable officers to their maximum accountability", "IMPLEMENTED"},
            {"AAR " + last + ", Part II, Obs. 8", "Lost property not supported by a request for relief within 30 days", "File requests for relief within 30 days or charge the officer", "PARTIAL"},
            {"AAR " + last + ", Part II, Obs. 9", "Prior years' audit recommendations still unacted", "Monitor the status of implementation quarterly", "NOT_IMPLEMENTED"},
            {"AAR " + last + ", Part II, Obs. 10", "Unrecorded bank charges in the bank reconciliation", "Record bank debit memos within the month", "NOT_APPLICABLE"}};
        for (int i = 0; i < recs.length; i++) {
            var r = recs[i];
            var target = d.today().plusDays(i * 20L - 60); // some targets passed, so the alert lists them
            var id = coa.recommendation(carla, last, r[0], r[1] + " (demo)", r[2], d.ho(), "Chief Accountant", target);
            switch (r[3]) {
                case "IMPLEMENTED" -> coa.status(carla, id, "IMPLEMENTED", "Done as recommended; see the monthly reports (demo)", null, d.today().minusDays(10));
                case "PARTIAL" -> coa.status(carla, id, "PARTIAL", "Started; about half done (demo)", "Waiting on the other offices' submissions (demo)", d.today());
                case "NOT_APPLICABLE" -> coa.status(carla, id, "NOT_APPLICABLE", "Bank charges are now debited at month-end only (demo)",
                        "The condition no longer exists (demo)", d.today());
                default -> {
                }
            }
        }
        var ns = coa.notice(carla, "SUSPENSION", "NS-" + last + "-001", d.today().minusDays(70), d.today().minusDays(68), "DV for training expenses (demo)",
                "48500.00", "Lacking certificate of attendance and attendance sheet (demo)", "Training officer; Chief Accountant (demo)");
        coa.act(carla, ns, "LIFT", null, d.today().minusDays(20), "Notice of Settlement of Suspension NSS-" + last + "-001 (demo)");
        var nd = coa.notice(carla, "DISALLOWANCE", "ND-" + last + "-002", d.today().minusDays(120), d.today().minusDays(118), "DV for rice subsidy (demo)",
                "120000.00", "Benefit without legal basis (demo)", "Payees and approving officers (demo)");
        coa.act(carla, nd, "SETTLE", "30000.00", d.today().minusDays(40), "Salary deductions, OR batch 1 (demo)");
        coa.notice(carla, "DISALLOWANCE", "ND-" + last + "-003", d.today().minusDays(30), d.today().minusDays(28), "DV for overtime pay (demo)", "35600.00",
                "Overtime without approved authority (demo)", "Payees (demo)");
        var nc = coa.notice(carla, "CHARGE", "NC-" + last + "-001", d.today().minusDays(90), d.today().minusDays(88), "Collections on OR series (demo)", "8200.00",
                "Under-collection of fees (demo)", "Collecting officer (demo)");
        coa.act(carla, nc, "APPEAL", null, d.today().minusDays(60), "Appeal memorandum filed with the Director (demo)");
    }

    private void losses(DemoContext d) {
        var fa = new FaTestSupport(d.ctx());
        long pat = d.user(PAT);
        var jdbc = d.jdbc();
        var keeper = jdbc.sql("SELECT TOP 1 public_id FROM ar.employee WHERE status = 'ACTIVE' ORDER BY employee_no").query(UUID.class).single();
        var issuedSemi = jdbc.sql("""
                SELECT TOP 1 a.public_id FROM fa.asset a JOIN fa.asset_class c ON c.id = a.class_id
                WHERE c.kind = 'SEMI_EXPENDABLE' AND a.status = 'ISSUED' ORDER BY a.id DESC""").query(UUID.class).optional();
        var issuedPpe = jdbc.sql("""
                SELECT TOP 1 a.public_id FROM fa.asset a JOIN fa.asset_class c ON c.id = a.class_id
                WHERE c.kind = 'PPE' AND a.status = 'ISSUED' ORDER BY a.id DESC""").query(UUID.class).optional();
        var stored = jdbc.sql("SELECT TOP 2 a.public_id FROM fa.asset a WHERE a.status = 'IN_STORAGE' ORDER BY a.id DESC").query(UUID.class).list();
        // issued items: charged to the end-user at once, at replacement cost; the PPE's relief is then granted
        issuedSemi.ifPresent(a -> fa.loss(pat, a, "LOST", d.today().minusDays(5), "Left in a taxi after the Cebu draw; reported to the police (demo)", null,
                "4800.00"));
        issuedPpe.ifPresent(a -> {
            var loss = fa.loss(pat, a, "STOLEN", d.today().minusDays(25), "Taken from the locked office during the holiday break (demo)", null, "62000.00");
            fa.reliefRequested(pat, loss, d.today().minusDays(20), "Request for relief, letter to the COA Director (demo)");
            fa.reliefDecided(pat, loss, true, d.today().minusDays(2), "COA decision granting relief (demo)");
        });
        // property in storage: one past the 30 days without a request (charged by the daily run), one with relief requested
        if (stored.size() > 0) {
            fa.loss(pat, stored.get(0), "DESTROYED", d.today().minusDays(40), "Water damage in the storage room after the typhoon (demo)", keeper, null);
        }
        if (stored.size() > 1) {
            var loss = fa.loss(pat, stored.get(1), "DAMAGED", d.today().minusDays(3), "Dropped while moving to the new warehouse (demo)", keeper, null);
            fa.reliefRequested(pat, loss, d.today(), "Request for relief filed with the Audit Team Leader (demo)");
        }
        fa.daily(d.today());
    }

    private void collections(DemoContext d) {
        var cash = new CashDemoSupport(d.ctx());
        long kim = d.user(KIM);
        long leo = d.user(LEO);
        long noel = d.user(NOEL);
        var bank = d.jdbc().sql("SELECT public_id FROM cash.bank_account WHERE code = 'HO-OPR-01'").query(UUID.class).single();
        var day = d.today().minusDays(6);
        // two rentals paid by check and deposited; the bank returns both, and one drawer pays again in cash
        var receipts = new java.util.ArrayList<UUID>();
        String[][] payors = {{"Demo Kiosk Lessee A", "CHK-778101", "18500.00"}, {"Demo Kiosk Lessee B", "CHK-445902", "9200.00"}};
        for (var p : payors) {
            var op = cash.order(kim, "OPERATING", d.ho(), p[0], "Demo address", null, "Stall rental (demo)", "RENTAL", "Monthly stall rental", p[2]);
            receipts.add(cash.receipt(leo, op, day, List.of(new CashDemoSupport.Payment("CHECK", p[2], p[1], "Demo Rural Bank"))));
        }
        cash.deposit(leo, bank, d.today(), receipts);
        var first = cash.dishonor(noel, receipts.get(0), payors[0][1], d.today(), "Drawn against insufficient funds (DAIF) (demo)");
        cash.dishonor(noel, receipts.get(1), payors[1][1], d.today(), "Account closed (demo)");
        var redeemOp = cash.order(kim, "OPERATING", d.ho(), payors[0][0], "Demo address", null, "Redemption of dishonored check (demo)", "DISHONORED_CHECK",
                "Replacement of dishonored check " + payors[0][1], payors[0][2], "kiosk.lessee.a@demo.invalid"); // e-mailed as an e-invoice (simulator)
        cash.redeem(noel, first, cash.receipt(leo, redeemOp, d.today(), List.of(new CashDemoSupport.Payment("CASH", payors[0][2], null, null))));

        // the cashier's count: a shortage restituted the next day, and an overage taken up as income
        var leoId = new IdentityFixtures(d.ctx()).publicId(leo);
        var shortage = cash.variance(noel, "SHORTAGE", leoId, "OPERATING", d.ho(), d.today().minusDays(4), "1250.00",
                "Short on the surprise cash count; the cashier will restitute (demo)");
        var restOp = cash.order(kim, "OPERATING", d.ho(), "Leo Cashier", "PCSO main office", null, "Restitution of cash shortage (demo)", "SHORTAGE_RESTITUTION",
                "Restitution of the shortage on the cash count", "1250.00");
        cash.restitute(noel, shortage, cash.receipt(leo, restOp, d.today(), List.of(new CashDemoSupport.Payment("CASH", "1250.00", null, null))));
        cash.variance(noel, "OVERAGE", leoId, "OPERATING", d.ho(), d.today().minusDays(1), "340.00", "Unexplained overage on the daily count; forfeited (demo)");
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("ar.fidelity_bond", 5, "coa.audit_recommendation", 10, "coa.audit_notice", 4, "fa.loss_report", 3, "cash.dishonored_check", 2,
                "cash.cash_variance", 2, "org.fund_request", 1, "ar.impairment_allowance", 1, "inv.write_down", 1);
    }
}
