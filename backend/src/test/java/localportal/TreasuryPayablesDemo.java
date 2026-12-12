package localportal;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.accountspayable.internal.ApDemoSupport;
import ph.gov.pcso.fas.accountspayable.internal.ApTestSupport;
import ph.gov.pcso.fas.bankreconciliation.internal.ReconDemoSupport;
import ph.gov.pcso.fas.cashmanagement.internal.CashDemoSupport;
import ph.gov.pcso.fas.cashmanagement.internal.CashDemoSupport.Payment;
import ph.gov.pcso.fas.cashmanagement.internal.CashTestSupport;
import ph.gov.pcso.fas.checkmanagement.internal.CheckDemoSupport;
import ph.gov.pcso.fas.checkmanagement.internal.CheckTestSupport;
import ph.gov.pcso.fas.inventory.internal.InvTestSupport;
import ph.gov.pcso.fas.procurement.PurchaseOrderApi;
import ph.gov.pcso.fas.procurement.internal.PayablesPoDemoSupport;
import ph.gov.pcso.fas.procurement.internal.ProcTestSupport;
import ph.gov.pcso.fas.suppliers.internal.SupplierDemoSupport;
import ph.gov.pcso.fas.suppliers.internal.SupplierDemoSupport.Spec;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Demo records for: Treasury (cash, checks, bank reconciliation, petty cash) and payables (vouchers, payment requests,
 * invoices, schedules, suppliers). All synthetic. They top up the foundation's records (its three approved vouchers,
 * HO-OPR-01 with its booklet 1001-1100 and statement, PCF-HO-01) without touching what the browser tests use there:
 * this area's checks are drawn on its own disbursement account, no voucher is paid in cash, nothing is left waiting
 * for the department manager's approval of a Request for Payment, and no new amount reads 5,550.00, 3,330.00 or
 * 1,110.00.
 */
final class TreasuryPayablesDemo implements DemoArea {

    private static final String MIA = "Mia Treasury Officer";
    private static final String NOEL = "Noel Treasurer";
    private static final String KIM = "Kim Collecting Officer";
    private static final String LEO = "Leo Cashier";
    private static final String OLGA = "Olga AP Clerk";
    private static final String CARLA = "Carla Chief Accountant";
    private static final String BEN = "Ben Accountant";
    private static final String PIA = "Pia Check Preparer";
    private static final String QUIN = "Quin Countersignatory";
    private static final String ROSA = "Rosa Principal Signatory";
    private static final String SAM = "Sam Disbursing Officer";
    private static final String TESS = "Tess Bank Reconciler";
    private static final String UMA = "Uma Petty Cash Custodian";
    private static final String RIA = "Ria Requisitioner";
    private static final String DINA = "Dina Department Manager";
    private static final String GIO = "Gio Supplier Admin";
    private static final String HANA = "Hana Supplier Approver";

    private DemoContext d;
    private final Map<String, UUID> suppliers = new HashMap<>();
    private final Map<String, UUID> banks = new HashMap<>();
    private UUID disbursements;

    @Override
    public void load(DemoContext d) {
        this.d = d;
        suppliers();
        budget();
        bankAccounts();
        transfers();
        collections();
        vouchersAndChecks();
        paymentRequests();
        supplierInvoices();
        pettyCash();
        reconciliations();
        schedules();
        // last, so the newest numbered voucher of today is one that went through the whole approval (the voucher list opens on it)
        var ap = new ApTestSupport(d.ctx());
        var dv = ap.draft(d.user(OLGA), "OPERATING", d.ho(), suppliers.get("SUP-0006"), d.today(), "Light fixtures for the third floor (demo)", "BS-3402",
                "50213050", "4480.00");
        ap.submit(d.user(OLGA), dv, null);
        new ApDemoSupport(d.ctx()).approveVoucher(d.user(CARLA), dv);
    }

    @Override
    public Map<String, Integer> expected() {
        var tables = new HashMap<String, Integer>();
        for (var t : List.of("cash.bank_account", "cash.order_of_payment", "cash.receipt", "cash.deposit", "cash.fund_transfer", "cash.petty_cash_voucher",
                "chk.[check]", "ap.disbursement_voucher", "ap.payment_request", "ap.supplier_invoice", "ap.expense_schedule", "sup.supplier")) {
            tables.put(t, 10);
        }
        tables.put("brec.reconciliation", Math.min(10, reconciledMonths(LocalDate.now(ZoneId.of("Asia/Manila")))));
        return tables;
    }

    /** One reconciliation per month ended this year (January to October in November). */
    private static int reconciledMonths(LocalDate today) {
        return today.getMonthValue() - 1;
    }

    /** A date of this year, kept between 2 January and today so the demo loads on any day. */
    private LocalDate on(int month, int day) {
        var t = d.today();
        var x = LocalDate.of(t.getYear(), month, day);
        var first = LocalDate.of(t.getYear(), 1, 2);
        return x.isAfter(t) ? t : x.isBefore(first) ? (first.isAfter(t) ? t : first) : x;
    }

    private LocalDate ago(int days) {
        var x = d.today().minusDays(days);
        return x.getYear() == d.today().getYear() ? x : d.today();
    }

    /**
     * Suppliers: eight more, with their contact details, three with a bank account for payments, a water refiller put on
     * hold, and a furniture trader waiting for the approver.
     */
    private void suppliers() {
        var s = new SupplierDemoSupport(d.ctx());
        long gio = d.user(GIO);
        long hana = d.user(HANA);
        var specs = List.of(
                new Spec("SUP-0005", "Metro Janitorial Services Co. (demo)", "CORPORATION", "310000005-00000", "VAT", "Unit 4, Shaw Blvd., Mandaluyong City",
                        "accounts@metro-janitorial.example", "02-8531-0005", "Liza Ramos", 30, null),
                new Spec("SUP-0006", "Bright Spark Electrical Supply (demo)", "SOLE_PROPRIETOR", "310000006-00000", "VAT", "Evangelista St., Quiapo, Manila",
                        "sales@brightspark.example", "02-8733-0006", "Ramon Uy", 30, "DEMO_GOODS"),
                new Spec("SUP-0007", "Island Courier Express Inc. (demo)", "CORPORATION", "310000007-00000", "VAT", "Domestic Road, Pasay City",
                        "billing@islandcourier.example", "02-8851-0007", "Grace Lim", 15, null),
                new Spec("SUP-0008", "Pasig Printing Press (demo)", "PARTNERSHIP", "310000008-00000", "VAT", "Caruncho Ave., Pasig City",
                        "orders@pasigprinting.example", "02-8641-0008", "Nestor Cruz", 30, "DEMO_GOODS"),
                new Spec("SUP-0009", "Reliable Security Agency Inc. (demo)", "CORPORATION", "310000009-00000", "VAT", "Aurora Blvd., Quezon City",
                        "finance@reliablesecurity.example", "02-8721-0009", "Ben Torres", 30, null),
                new Spec("SUP-0010", "Kalinga IT Solutions Corp. (demo)", "CORPORATION", "310000010-00000", "VAT", "Ortigas Center, Pasig City",
                        "ar@kalinga-it.example", "02-8635-0010", "Aileen Bautista", 30, "DEMO_GOODS"),
                new Spec("SUP-0011", "Malinis Water Refilling Station (demo)", "SOLE_PROPRIETOR", "310000011-00000", "NON_VAT", "Boni Ave., Mandaluyong City",
                        "malinis.water@example.invalid", "0917-000-0011", "Tess Garcia", 7, null),
                new Spec("SUP-0012", "Taal Vista Events Center (demo)", "CORPORATION", "310000012-00000", "VAT", "Aguinaldo Highway, Tagaytay City",
                        "events@taalvista.example", "046-413-0012", "Mara Villanueva", 30, null));
        for (var spec : specs) {
            suppliers.put(spec.code(), s.supplier(gio, hana, spec, "Accredited after document review (demo)"));
        }
        s.supplier(gio, null, new Spec("SUP-0013", "Cebu Office Furniture Trading (demo)", "SOLE_PROPRIETOR", "310000013-00000", "VAT", "Mandaue City, Cebu",
                "sales@cebufurniture.example", "032-345-0013", "Dennis Go", 30, "DEMO_GOODS"), "New furniture supplier for the Cebu office (demo)");
        for (var b : List.of(new String[] {"SUP-0005", "1000000500"}, new String[] {"SUP-0009", "1000000900"}, new String[] {"SUP-0010", "1000001000"})) {
            s.bankAccount(gio, hana, b[0], "Demo Commercial Bank", "Ortigas", "Supplier account " + b[0] + " (demo)", b[1]);
        }
        s.status(gio, hana, "SUP-0011", "ON_HOLD", "Sanitary permit expired; on hold until it is renewed (demo)");
    }

    /** The head office's budget for the services and supplies this area's vouchers, requests and orders charge (illustrative). */
    private void budget() {
        var csv = new StringBuilder("year,fund_code,org_unit_code,account_code,amount\n");
        for (var b : List.of(new String[] {"50212020", "600000.00"}, new String[] {"50212030", "800000.00"}, new String[] {"50205010", "150000.00"},
                new String[] {"50299020", "400000.00"}, new String[] {"50213050", "500000.00"}, new String[] {"50205030", "250000.00"},
                new String[] {"50202010", "400000.00"}, new String[] {"50201010", "150000.00"})) {
            csv.append(d.today().getYear()).append(",OPERATING,HO,").append(b[0]).append(',').append(b[1]).append('\n');
        }
        d.upload("Ella Budget Officer", "Fe Budget Approver", "BUDGET_LINES", "IMPORT_BUDGET_LINES", "demo-budget-treasury-payables.csv", csv.toString());
    }

    /**
     * Bank accounts: seven more opened by the treasury officer and approved by the treasurer (disbursements, collections,
     * savings, a time deposit, prize and charity accounts, a branch account), one waiting for approval, and the time
     * deposit and savings account funded on 2 January.
     */
    private void bankAccounts() {
        var cash = new CashDemoSupport(d.ctx());
        long mia = d.user(MIA);
        long noel = d.user(NOEL);
        var ncr = d.bean(ph.gov.pcso.fas.organization.OrgDirectory.class).unitByCodeOn("NCR-01", d.today()).orElseThrow().publicId();
        for (var a : List.of(
                new Object[] {"HO-DSB-01", "Demo Bank", "Head office disbursements", "CURRENT", "OPERATING", d.ho(), "10102010", "000123450001"},
                new Object[] {"HO-COL-01", "Demo Bank", "Head office collections", "CURRENT", "OPERATING", d.ho(), "10102030", "000123450002"},
                new Object[] {"HO-SAV-01", "Demo Savings Bank", "Head office savings", "SAVINGS", "OPERATING", d.ho(), "10105060", "000223450003"},
                new Object[] {"HO-TD-01", "Demo Savings Bank", "Head office time deposit", "SAVINGS", "OPERATING", d.ho(), "10105020", "000223450004"},
                new Object[] {"HO-PRZ-01", "Demo Bank", "Prize fund", "CURRENT", "PRIZE", d.ho(), "10102020", "000123450005"},
                new Object[] {"HO-CHR-02", "Demo Savings Bank", "Charity fund savings", "SAVINGS", "CHARITY", d.ho(), "10105060", "000223450006"},
                new Object[] {"NCR-OPR-01", "Demo Bank", "NCR-01 branch operations", "CURRENT", "OPERATING", ncr, "10102060", "000123450007"})) {
            var code = (String) a[0];
            banks.put(code, cash.bankAccount(mia, noel, code, (String) a[1], "Ortigas Center", "PCSO " + a[2] + " (demo)", (String) a[7], (String) a[3],
                    (String) a[4], (UUID) a[5], (String) a[6], "Opened under the board's banking resolution (demo)"));
        }
        cash.bankAccount(mia, null, "HO-PRZ-02", "Demo Savings Bank", "Ortigas Center", "PCSO Prize fund savings (demo)", "000223450008", "SAVINGS", "PRIZE",
                d.ho(), "10105060", "Savings account for unclaimed prizes (demo)");
        banks.put("HO-OPR-01", d.jdbc().sql("SELECT public_id FROM cash.bank_account WHERE code = 'HO-OPR-01'").query(UUID.class).single());
        banks.put("HO-CHR-01", d.jdbc().sql("SELECT public_id FROM cash.bank_account WHERE code = 'HO-CHR-01'").query(UUID.class).single());
        disbursements = banks.get("HO-DSB-01");
        d.post(CARLA, "DEMO-TD-OPEN", on(1, 2), "Opening balance of the time deposit HO-TD-01 (demo)", "10105020", "30101020", "5000000.00");
        d.post(CARLA, "DEMO-SAV-OPEN", on(1, 2), "Opening balance of the savings account HO-SAV-01 (demo)", "10105060", "30101020", "2000000.00");
        // the disbursement account's checks: booklet 5001-5100 (HO-OPR-01's 1001-1100 is left for the browser tests)
        new CheckTestSupport(d.ctx()).booklet(d.user(PIA), disbursements, 5001, 5100, 7);
    }

    /** Fund transfers requested by the treasury officer: seven posted, one rejected and two waiting for the treasurer. */
    private void transfers() {
        var cash = new CashDemoSupport(d.ctx());
        var wf = new WorkflowFixtures(d.ctx());
        long mia = d.user(MIA);
        long noel = d.user(NOEL);
        // from, to, amount, month, day, reference, purpose, decision (A approve, R reject, P pending)
        for (var t : List.of(
                new Object[] {"HO-TD-01", "HO-DSB-01", "400000.00", 1, 15, "TRF-0115", "Funding of the disbursement account (demo)", "A"},
                new Object[] {"HO-TD-01", "HO-PRZ-01", "150000.00", 2, 16, "TRF-0216", "Prize fund share for small prizes (demo)", "A"},
                new Object[] {"HO-TD-01", "HO-CHR-02", "250000.00", 3, 16, "TRF-0316", "Charity fund share for medical assistance (demo)", "A"},
                new Object[] {"HO-TD-01", "HO-DSB-01", "200000.00", 4, 15, "TRF-0415", "Second-quarter disbursements (demo)", "A"},
                new Object[] {"HO-TD-01", "NCR-OPR-01", "100000.00", 5, 15, "TRF-0515", "Operating fund of the NCR-01 branch (demo)", "A"},
                new Object[] {"HO-CHR-02", "HO-CHR-01", "80000.00", 6, 15, "TRF-0615", "Charity checks for the June assistance batch (demo)", "A"},
                new Object[] {"HO-TD-01", "HO-DSB-01", "150000.00", 8, 14, "TRF-0814", "Third-quarter disbursements (demo)", "A"},
                new Object[] {"HO-PRZ-01", "HO-TD-01", "50000.00", 10, 15, "TRF-1015", "Return of unused prize money (demo)", "R"},
                new Object[] {"HO-TD-01", "HO-DSB-01", "100000.00", 11, 9, "TRF-1109", "Year-end disbursements (demo)", "P"},
                new Object[] {"HO-TD-01", "NCR-OPR-01", "25000.00", 11, 10, "TRF-1110", "Branch top-up for the Christmas draw (demo)", "P"})) {
            var id = cash.transfer(mia, banks.get((String) t[0]), banks.get((String) t[1]), (String) t[2], on((int) t[3], (int) t[4]), (String) t[5],
                    (String) t[6]);
            switch ((String) t[7]) {
                case "A" -> wf.approve(CashDemoSupport.transferWorkflow(), id, noel);
                case "R" -> wf.reject(CashDemoSupport.transferWorkflow(), id, noel, "Keep it for the December prize payouts (demo)");
                default -> {
                }
            }
        }
    }

    /**
     * Today's collections: fifteen orders of payment by the collecting officer, thirteen collected by the cashier (cash,
     * check or both) and eleven of them deposited to HO-COL-01 in ten slips; one receipt waits for the treasurer's
     * cancellation, one is not yet deposited, one order is still open and one was cancelled.
     */
    private void collections() {
        var cash = new CashDemoSupport(d.ctx());
        long kim = d.user(KIM);
        long leo = d.user(LEO);
        var today = d.today();
        // payor, address, nature, what for, amount, how paid (CASH, CHECK, SPLIT), what happens next
        var orders = List.of(
                new String[] {"Northpoint Builders Corp. (demo)", "Pasig City", "BID_DOCUMENTS", "Bid documents, ITB-2026-041 (demo)", "5000.00", "CASH", "DEPOSIT"},
                new String[] {"Lakeshore Security Services Inc. (demo)", "Taguig City", "BID_DOCUMENTS", "Bid documents, ITB-2026-042 (demo)", "2500.00", "CHECK",
                        "DEPOSIT"},
                new String[] {"Demo Caterer Inc.", "Mandaluyong City", "RENTAL", "Canteen space rent for the month (demo)", "15000.00", "CHECK", "DEPOSIT"},
                new String[] {"Rivera Sari-Sari Store (demo)", "Mandaluyong City", "RENTAL", "Kiosk space rent for the month (demo)", "3500.00", "CASH", "DEPOSIT"},
                new String[] {"Bayanihan Printing Co. (demo)", "Manila", "BID_DOCUMENTS", "Bid documents, ITB-2026-043 (demo)", "1000.00", "CASH", "DEPOSIT"},
                new String[] {"Golden Harvest Trading (demo)", "Quezon City", "BID_DOCUMENTS", "Bid documents, ITB-2026-041 (demo)", "5000.00", "CHECK", "DEPOSIT"},
                new String[] {"Santos Tower Leasing Corp. (demo)", "Makati City", "RENTAL", "Rooftop space for a cell site, fourth quarter (demo)", "45000.00",
                        "CHECK", "DEPOSIT"},
                new String[] {"Mabini Medical Supply (demo)", "Manila", "BID_DOCUMENTS", "Bid documents, ITB-2026-044 (demo)", "1000.00", "CASH", "DEPOSIT"},
                new String[] {"Demo Savings Bank (ATM lessee)", "Ortigas Center", "RENTAL", "ATM space rent for the month (demo)", "8000.00", "SPLIT", "DEPOSIT"},
                new String[] {"Cruz Engineering Services (demo)", "Antipolo City", "BID_DOCUMENTS", "Bid documents, ITB-2026-045 (demo)", "5000.00", "CHECK",
                        "DEPOSIT"},
                new String[] {"Luzon Office Systems Inc. (demo)", "Pasig City", "BID_DOCUMENTS", "Bid documents, ITB-2026-043 (demo)", "1000.00", "CASH", "DEPOSIT"},
                new String[] {"Del Pilar Car Wash (demo)", "Mandaluyong City", "RENTAL", "Car wash concession in the parking lot (demo)", "6000.00", "CASH",
                        "UNDEPOSITED"},
                new String[] {"Pacific Bid Consultants (demo)", "Makati City", "BID_DOCUMENTS", "Bid documents, ITB-2026-044 (demo)", "1000.00", "CASH", "CANCEL"},
                new String[] {"Tondo Hardware (demo)", "Manila", "BID_DOCUMENTS", "Bid documents, ITB-2026-045 (demo)", "2500.00", null, "OPEN"},
                new String[] {"Quiapo Trading (demo)", "Manila", "RENTAL", "Stall space rent (demo)", "4000.00", null, "CANCEL_ORDER"});
        var toDeposit = new java.util.ArrayList<UUID>();
        int n = 0;
        for (var o : orders) {
            n++;
            var opNo = cash.order(kim, "OPERATING", d.ho(), o[0], o[1], null, "REF-" + (1000 + n), o[2], o[3], o[4]);
            if (o[5] == null) {
                if (o[6].equals("CANCEL_ORDER")) {
                    cash.cancelOrder(kim, opNo, "The payor withdrew from the lease (demo)");
                }
                continue;
            }
            var payments = switch (o[5]) {
                case "CASH" -> List.of(new Payment("CASH", o[4], null, null));
                case "CHECK" -> List.of(new Payment("CHECK", o[4], String.format("%06d", 304100 + n), "Demo Commercial Bank"));
                default -> List.of(new Payment("CASH", "5000.00", null, null), new Payment("CHECK", "3000.00", "304199", "Demo Savings Bank"));
            };
            var receipt = cash.receipt(leo, opNo, today, payments);
            switch (o[6]) {
                case "DEPOSIT" -> toDeposit.add(receipt);
                case "CANCEL" -> cash.requestReceiptCancel(leo, receipt, "The payor paid twice; this second receipt is to be cancelled (demo)");
                default -> {
                }
            }
        }
        // ten slips: the first two receipts go together, the rest one per slip
        cash.deposit(leo, banks.get("HO-COL-01"), today, toDeposit.subList(0, 2));
        for (var r : toDeposit.subList(2, toDeposit.size())) {
            cash.deposit(leo, banks.get("HO-COL-01"), today, List.of(r));
        }
    }

    /**
     * Disbursement vouchers through the year and their checks on HO-DSB-01: some paid (both signatures and released),
     * some signed and waiting for release, partly signed or just prepared, one check cancelled and drawn again, one voucher
     * awaiting its check, two waiting for approval, two drafts, one rejected and one cancelled after approval.
     */
    private void vouchersAndChecks() {
        var ap = new ApTestSupport(d.ctx());
        var decide = new ApDemoSupport(d.ctx());
        long olga = d.user(OLGA);
        long carla = d.user(CARLA);
        // supplier, month, day, particulars, invoice no., account, gross, what happens
        for (var v : List.of(
                new Object[] {"SUP-0005", 2, 10, "Janitorial services for January (demo)", "JS-2026-001", "50212020", "45000.00", "PAID"},
                new Object[] {"SUP-0009", 3, 9, "Security services for February (demo)", "SG-0215", "50212030", "60000.00", "PAID"},
                new Object[] {"SUP-0008", 5, 8, "Printing of raffle ticket forms (demo)", "PP-1187", "50299020", "33600.00", "PAID"},
                new Object[] {"SUP-0006", 7, 7, "Electrical supplies for the annex (demo)", "BS-3302", "50213050", "22400.00", "PAID"},
                new Object[] {"SUP-0007", 9, 8, "Courier services for August (demo)", "IC-0899", "50205010", "7200.00", "REDRAWN"},
                new Object[] {"SUP-0009", 9, 22, "Security services, overtime for the August draw (demo)", "SG-0822", "50212030", "12000.00", "CANCELLED"},
                new Object[] {"SUP-0009", 10, 6, "Security services for September (demo)", "SG-0930", "50212030", "60000.00", "AVAILABLE"},
                new Object[] {"SUP-0010", 10, 20, "Repair of the network switch, records section (demo)", "KS-0412", "50213050", "8960.00", "AVAILABLE"},
                new Object[] {"SUP-0006", 10, 27, "Light fixtures, second billing (demo)", "BS-3410", "50213050", "4480.00", "REJECTED"},
                new Object[] {"SUP-0005", 11, 3, "Janitorial services for October (demo)", "JS-2026-010", "50212020", "45000.00", "PARTLY_SIGNED"},
                new Object[] {"SUP-0007", 11, 4, "Courier services for October (demo)", "IC-1031", "50205010", "6750.00", "PARTLY_SIGNED"},
                new Object[] {"SUP-0008", 11, 5, "Printing of the annual report (demo)", "PP-1290", "50299020", "17920.00", "PREPARED"},
                new Object[] {"SUP-0010", 11, 6, "Internet subscription for October (demo)", "KS-0433", "50205030", "13440.00", "PREPARED"},
                new Object[] {"SUP-0009", 11, 7, "Security services for October (demo)", "SG-1031", "50212030", "60000.00", "APPROVED"},
                new Object[] {"SUP-0010", 11, 9, "Laptop repair, budget section (demo)", "KS-0440", "50213050", "6720.00", "PENDING"},
                new Object[] {"SUP-0007", 11, 9, "Courier services, early November (demo)", "IC-1107", "50205010", "2350.00", "PENDING"},
                new Object[] {"SUP-0008", 11, 10, "Printing of desk calendars (demo)", "PP-1301", "50299020", "26880.00", "DRAFT"},
                new Object[] {"SUP-0005", 11, 10, "Janitorial supplies, restock (demo)", "JS-2026-011", "50212020", "5040.00", "DRAFT"})) {
            var date = on((int) v[1], (int) v[2]);
            var dv = ap.draft(olga, "OPERATING", d.ho(), suppliers.get((String) v[0]), date, (String) v[3], (String) v[4], (String) v[5], (String) v[6]);
            var fate = (String) v[7];
            if (fate.equals("DRAFT")) {
                continue;
            }
            ap.submit(olga, dv, null);
            switch (fate) {
                case "PENDING" -> {
                    continue;
                }
                case "REJECTED" -> {
                    decide.rejectVoucher(carla, dv, "Already paid under an earlier voucher; duplicate billing (demo)");
                    continue;
                }
                default -> decide.approveVoucher(carla, dv);
            }
            if (fate.equals("CANCELLED")) {
                decide.cancelApprovedVoucher(olga, carla, dv, "The agency billed the overtime again in its September invoice (demo)");
            } else if (!fate.equals("APPROVED")) {
                check(dv, date.plusDays(2).isAfter(d.today()) ? d.today() : date.plusDays(2), fate);
            }
        }
    }

    /** Draws the voucher's check on HO-DSB-01 and takes it as far as {@code stage}; returns the check's ID. */
    private UUID check(UUID dv, LocalDate date, String stage) {
        var checks = new CheckTestSupport(d.ctx());
        var id = checks.prepare(d.user(PIA), dv, disbursements, date);
        if (stage.equals("REDRAWN")) {
            new CheckDemoSupport(d.ctx()).cancel(d.user(PIA), d.user(NOEL), id, "Misprinted amount in words (demo)");
            return checks.prepare(d.user(PIA), dv, disbursements, date);
        }
        if (stage.equals("PREPARED")) {
            return id;
        }
        checks.sign(d.user(QUIN), id, 1);
        if (stage.equals("PARTLY_SIGNED")) {
            return id;
        }
        checks.sign(d.user(ROSA), id, 2);
        if (stage.equals("PAID")) {
            checks.release(d.user(SAM), id, "Supplier's authorized representative (demo)");
        }
        return id;
    }

    /**
     * Requests for Payment by the requisitioner, with their supporting documents: three vouchered (one voucher paid, one
     * approved, one still a draft), three approved and waiting for AP, two rejected by the department manager and two
     * drafts. None is left waiting for the manager, whose task list a browser test approves from the top.
     */
    private void paymentRequests() {
        var ap = new ApDemoSupport(d.ctx());
        long ria = d.user(RIA);
        long dina = d.user(DINA);
        long olga = d.user(OLGA);
        int n = 0;
        // supplier, month, day, purpose, account, charge, computation, amount, what happens
        for (var r : List.of(
                new Object[] {"SUP-0012", 2, 3, "Venue and meals, budget planning workshop (demo)", "50202010", "Venue and meals", "2 days x 40 persons x 650",
                        "52000.00", "VOUCHER_APPROVED"},
                new Object[] {"SUP-0007", 3, 2, "Courier of draw results to provincial offices (demo)", "50205010", "Courier", "48 parcels x 125", "6000.00",
                        "VOUCHER_PAID"},
                new Object[] {"SUP-0012", 6, 15, "Venue, mid-year performance review (demo)", "50202010", "Venue and meals", "1 day x 60 persons x 700",
                        "42000.00", "VOUCHER_DRAFT"},
                new Object[] {"SUP-0010", 8, 3, "Antivirus licence renewal (demo)", "50205030", "Licences", "120 seats x 350", "42000.00", "APPROVED"},
                new Object[] {"SUP-0012", 9, 14, "Venue, charity partners' forum (demo)", "50202010", "Venue and meals", "1 day x 80 persons x 550", "44000.00",
                        "APPROVED"},
                new Object[] {"SUP-0007", 10, 12, "Courier of raffle tickets to outlets (demo)", "50205010", "Courier", "60 parcels x 140", "8400.00", "APPROVED"},
                new Object[] {"SUP-0008", 10, 19, "Printing of seminar kits (demo)", "50299020", "Printing", "150 kits x 120", "18000.00", "REJECTED"},
                new Object[] {"SUP-0012", 10, 26, "Venue, year-end planning (demo)", "50202010", "Venue and meals", "2 days x 30 persons x 700", "42000.00",
                        "REJECTED"},
                new Object[] {"SUP-0010", 11, 9, "Cloud backup subscription for November (demo)", "50205030", "Subscription", "1 month", "9500.00", "DRAFT"},
                new Object[] {"SUP-0007", 11, 10, "Courier of year-end reports (demo)", "50205010", "Courier", "20 parcels x 150", "3000.00", "DRAFT"})) {
            n++;
            var date = on((int) r[1], (int) r[2]);
            var id = ap.request(ria, "OPERATING", d.ho(), suppliers.get((String) r[0]), date, (String) r[3], (String) r[4], (String) r[5], (String) r[6],
                    (String) r[7], "SOA-D-" + (100 + n), "soa-" + (100 + n) + ".txt");
            var fate = (String) r[8];
            if (fate.equals("DRAFT")) {
                continue;
            }
            ap.submitRequest(ria, id);
            if (fate.equals("REJECTED")) {
                ap.rejectRequest(dina, id, n == 7 ? "Charge it to the seminar's purchase order instead (demo)" : "Use the head office conference room (demo)");
                continue;
            }
            ap.approveRequest(dina, id);
            if (!fate.startsWith("VOUCHER")) {
                continue;
            }
            var dvDate = date.plusDays(3).isAfter(d.today()) ? d.today() : date.plusDays(3);
            var dv = ap.voucherFromRequest(olga, id, dvDate);
            if (fate.equals("VOUCHER_DRAFT")) {
                continue;
            }
            ap.submitVoucher(olga, dv);
            ap.approveVoucher(d.user(CARLA), dv);
            if (fate.equals("VOUCHER_PAID")) {
                check(dv, d.today(), "PAID");
            }
        }
    }

    /**
     * Supplier invoices matched with three purchase orders of services and their accepted deliveries (TOR 13.2-13.4):
     * approved by the department manager and vouchered (one paid), approved and waiting for a voucher, waiting for the
     * manager, a matched draft, two drafts with exceptions (a price above the PO, more than was delivered) and one
     * cancelled entry.
     */
    private void supplierInvoices() {
        var po = new PayablesPoDemoSupport(d.ctx());
        var inv = new InvTestSupport(d.ctx());
        var ap = new ApDemoSupport(d.ctx());
        long ria = d.user(RIA);
        long ken = d.user("Ken Procurement Officer");
        long lou = d.user("Lou Procurement Approver");
        long sol = d.user("Sol Supply Officer");
        long ike = d.user("Ike Inspection Officer");
        long olga = d.user(OLGA);
        long dina = d.user(DINA);
        var today = d.today();
        var room = d.jdbc().sql("SELECT public_id FROM inv.warehouse WHERE code = 'HO-WH1'").query(UUID.class).single();
        var ho = d.ho();

        var ict = po.approvedPo(ria, ken, lou, "OPERATING", ho, "Maintenance of ICT equipment (demo)", List.of(
                new ProcTestSupport.Item(ho, "50213050", null, "Preventive maintenance of desktop computers", "lot", "1", "48000.00"),
                new ProcTestSupport.Item(ho, "50213050", null, "Repair of the network switch", "lot", "1", "12500.00"),
                new ProcTestSupport.Item(ho, "50213050", null, "UPS battery replacement, installed", "unit", "6", "3800.00")),
                suppliers.get("SUP-0010"), List.of("48000.00", "12500.00", "3800.00"), today, "Head office, ICT section");
        inv.acceptedIar(sol, ike, ict, room, today, "DR-KS-2201", List.of(new InvTestSupport.Delivered(line(ict, 1), "1", null),
                new InvTestSupport.Delivered(line(ict, 3), "6", null)));
        inv.acceptedIar(sol, ike, ict, room, today, "DR-KS-2202", List.of(new InvTestSupport.Delivered(line(ict, 2), "1", null)));

        var printing = po.approvedPo(ria, ken, lou, "OPERATING", ho, "Printing of information materials (demo)", List.of(
                new ProcTestSupport.Item(ho, "50299020", null, "Raffle posters, A2, full colour", "piece", "2000", "18.00"),
                new ProcTestSupport.Item(ho, "50299020", null, "Information leaflets, A5", "piece", "5000", "4.50"),
                new ProcTestSupport.Item(ho, "50299020", null, "Annual report, 120 pages", "copy", "300", "95.00")),
                suppliers.get("SUP-0008"), List.of("18.00", "4.50", "95.00"), today, "Head office, corporate communications");
        inv.acceptedIar(sol, ike, printing, room, today, "DR-PP-0501", List.of(new InvTestSupport.Delivered(line(printing, 1), "2000", null),
                new InvTestSupport.Delivered(line(printing, 2), "5000", null)));
        inv.acceptedIar(sol, ike, printing, room, today, "DR-PP-0502", List.of(new InvTestSupport.Delivered(line(printing, 3), "300", null)));

        var electrical = po.approvedPo(ria, ken, lou, "OPERATING", ho, "Electrical works, third floor (demo)", List.of(
                new ProcTestSupport.Item(ho, "50213050", null, "Electrical repairs, third floor", "lot", "1", "35000.00"),
                new ProcTestSupport.Item(ho, "50213050", null, "LED panel light, installed", "unit", "40", "1450.00")),
                suppliers.get("SUP-0006"), List.of("35000.00", "1450.00"), today, "Head office, third floor");
        inv.acceptedIar(sol, ike, electrical, room, today, "DR-BS-7701", List.of(new InvTestSupport.Delivered(line(electrical, 1), "1", null),
                new InvTestSupport.Delivered(line(electrical, 2), "25", null)));

        // approved, vouchered and the voucher approved: waiting for its check
        var a1 = ap.invoice(olga, ict, "KS-INV-2201", today, "48000.00", null, List.of(new ApDemoSupport.InvoiceLine(line(ict, 1), "1", "48000.00")));
        approved(ap, olga, dina, a1);
        ap.approveVoucher(d.user(CARLA), ap.voucherFromInvoice(olga, a1, today, "Preventive maintenance of desktop computers (demo)"));
        // waiting for the department manager
        var a2 = ap.invoice(olga, ict, "KS-INV-2202", today, "22800.00", null, List.of(new ApDemoSupport.InvoiceLine(line(ict, 3), "6", "3800.00")));
        ap.submitInvoice(olga, a2);
        // matched, not yet submitted; and an entry made against the wrong number, cancelled
        ap.invoice(olga, ict, "KS-INV-2203", today, "12500.00", null, List.of(new ApDemoSupport.InvoiceLine(line(ict, 2), "1", "12500.00")));
        var wrong = ap.invoice(olga, ict, "KS-INV-2199", today, "12500.00", "Typed from the delivery receipt (demo)",
                List.of(new ApDemoSupport.InvoiceLine(line(ict, 2), "1", "12500.00")));
        ap.cancelInvoice(olga, wrong, "Wrong invoice number; entered again as KS-INV-2203 (demo)");

        // paid by check; approved and waiting for a voucher; a price above the PO (an exception)
        var b1 = ap.invoice(olga, printing, "PP-INV-0501", today, "36000.00", null, List.of(new ApDemoSupport.InvoiceLine(line(printing, 1), "2000", "18.00")));
        approved(ap, olga, dina, b1);
        var dvB1 = ap.voucherFromInvoice(olga, b1, today, "Raffle posters (demo)");
        ap.approveVoucher(d.user(CARLA), dvB1);
        check(dvB1, today, "PAID");
        var b2 = ap.invoice(olga, printing, "PP-INV-0502", today, "22500.00", null, List.of(new ApDemoSupport.InvoiceLine(line(printing, 2), "5000", "4.50")));
        approved(ap, olga, dina, b2);
        ap.invoice(olga, printing, "PP-INV-0503", today, "29400.00", "Supplier billed 98.00 a copy; PO price is 95.00 (demo)",
                List.of(new ApDemoSupport.InvoiceLine(line(printing, 3), "300", "98.00")));

        // vouchered and the voucher waiting for approval; more LED lights billed than delivered (an exception); the delivered ones waiting
        var c1 = ap.invoice(olga, electrical, "BS-INV-7701", today, "35000.00", null, List.of(new ApDemoSupport.InvoiceLine(line(electrical, 1), "1", "35000.00")));
        approved(ap, olga, dina, c1);
        ap.voucherFromInvoice(olga, c1, today, "Electrical repairs, third floor (demo)");
        ap.invoice(olga, electrical, "BS-INV-7702", today, "43500.00", "Billed 30 lights; 25 were delivered (demo)",
                List.of(new ApDemoSupport.InvoiceLine(line(electrical, 2), "30", "1450.00")));
        var c3 = ap.invoice(olga, electrical, "BS-INV-7703", today, "36250.00", null, List.of(new ApDemoSupport.InvoiceLine(line(electrical, 2), "25", "1450.00")));
        ap.submitInvoice(olga, c3);
    }

    private static void approved(ApDemoSupport ap, long clerk, long manager, UUID invoice) {
        ap.submitInvoice(clerk, invoice);
        ap.approveInvoice(manager, invoice);
    }

    private long line(UUID po, int lineNo) {
        return d.bean(PurchaseOrderApi.class).find(po).orElseThrow().lines().stream().filter(l -> l.lineNo() == lineNo).findFirst().orElseThrow().id();
    }

    /**
     * Petty cash of PCF-HO-01: six vouchers replenished (the replenishment voucher approved and paid by check), four
     * since then waiting for the next replenishment, and one cancelled.
     */
    private void pettyCash() {
        var cash = new CashDemoSupport(d.ctx());
        long uma = d.user(UMA);
        var fund = cash.fund(uma, "PCF-HO-01");
        // days ago, payee, purpose, account, amount
        for (var v : List.of(
                new Object[] {7, "Juan's Hardware (demo)", "Padlocks for the records room (demo)", "50203010", "480.00"},
                new Object[] {7, "Quick Copy Center (demo)", "Photocopying of bid documents (demo)", "50203010", "650.00"},
                new Object[] {6, "Island Courier counter (demo)", "Same-day courier to the audit office (demo)", "50205010", "320.00"},
                new Object[] {5, "Taxi fare, Rhea Santos (demo)", "Taxi fare, delivery of deposit slips to the bank (demo)", "50201010", "275.00"},
                new Object[] {5, "Corner Bookstore (demo)", "Folders and fasteners (demo)", "50203010", "860.00"},
                new Object[] {4, "Taxi fare, Mark Reyes (demo)", "Taxi fare, filing at the revenue district office (demo)", "50201010", "340.00"})) {
            cash.pcv(uma, fund, ago((int) v[0]), (String) v[1], (String) v[2], (String) v[3], (String) v[4]);
        }
        var replenishment = new CashTestSupport(d.ctx()).replenish(uma, fund);
        new ApDemoSupport(d.ctx()).approveVoucher(d.user(CARLA), replenishment);
        check(replenishment, d.today(), "PAID");
        for (var v : List.of(
                new Object[] {3, "Malinis Water Refilling Station (demo)", "Drinking water, 10 gallons (demo)", "50203010", "350.00"},
                new Object[] {2, "Taxi fare, Rhea Santos (demo)", "Taxi fare, bank errand (demo)", "50201010", "230.00"},
                new Object[] {1, "Island Courier counter (demo)", "Courier of signed contracts (demo)", "50205010", "410.00"},
                new Object[] {0, "Juan's Hardware (demo)", "Extension cords (demo)", "50203010", "560.00"})) {
            cash.pcv(uma, fund, ago((int) v[0]), (String) v[1], (String) v[2], (String) v[3], (String) v[4]);
        }
        var wrong = cash.pcv(uma, fund, d.today(), "Corner Bookstore (demo)", "Marker pens (demo)", "50203010", "190.00");
        cash.cancelPcv(uma, wrong, "Paid from the wrong fund; refunded by the supplier (demo)");
    }

    /**
     * Bank reconciliation of HO-SAV-01, month by month: the bank's statement (balance brought forward and monthly
     * interest, net of tax), the interest booked each month, and a reconciliation kept at each month end and reviewed by
     * the chief accountant. The last month's interest and a service charge are not yet booked, and its reconciliation
     * waits for review.
     */
    private void reconciliations() {
        var months = reconciledMonths(d.today());
        if (months < 1) {
            return;
        }
        var bank = banks.get("HO-SAV-01");
        var interest = new java.math.BigDecimal("333.34");
        var balance = new java.math.BigDecimal("2000000.00");
        var csv = new StringBuilder("bank_account_code,txn_date,bank_ref,description,reference,debit,credit,balance,opening_balance,closing_balance\n");
        csv.append("HO-SAV-01,").append(on(1, 2)).append(",SAV-0102,Balance brought forward (demo),,,2000000.00,2000000.00,0.00,%CLOSING%\n");
        var year = d.today().getYear();
        for (int m = 1; m <= months; m++) {
            var end = LocalDate.of(year, m, 1).withDayOfMonth(LocalDate.of(year, m, 1).lengthOfMonth());
            balance = balance.add(interest);
            csv.append("HO-SAV-01,").append(end).append(",SAV-INT-").append(String.format("%02d", m)).append(",Interest earned net of tax (demo),,,")
                    .append(interest).append(',').append(balance).append(",,\n");
            if (m == months) {
                balance = balance.subtract(new java.math.BigDecimal("150.00"));
                csv.append("HO-SAV-01,").append(end).append(",SAV-SC-").append(String.format("%02d", m)).append(",Service charge (demo),,150.00,,")
                        .append(balance).append(",,\n");
            } else {
                d.post(CARLA, "DEMO-SAV-INT-" + m, end, "Interest on HO-SAV-01, net of tax (demo)", "10105060", "40202210", interest.toPlainString());
            }
        }
        d.upload(TESS, NOEL, "BANK_STATEMENT", "IMPORT_BANK_STATEMENT", "demo-statement-ho-sav-01.csv",
                csv.toString().replace("%CLOSING%", balance.toPlainString()));
        var recon = new ReconDemoSupport(d.ctx());
        long tess = d.user(TESS);
        recon.booked(tess, bank, "SAV-0102", "Opening balance journal DEMO-SAV-OPEN");
        for (int m = 1; m < months; m++) {
            recon.booked(tess, bank, "SAV-INT-" + String.format("%02d", m), "Interest journal DEMO-SAV-INT-" + m);
        }
        for (int m = 1; m <= months; m++) {
            var end = LocalDate.of(year, m, 1).withDayOfMonth(LocalDate.of(year, m, 1).lengthOfMonth());
            recon.reconciliation(tess, m < months ? d.user(CARLA) : null, bank, end, null);
        }
    }

    /**
     * Prepaid and accrued expenses made by the accountant and approved by the chief accountant (two wait for approval),
     * with every month ended so far posted.
     */
    private void schedules() {
        var ap = new ApDemoSupport(d.ctx());
        long ben = d.user(BEN);
        long carla = d.user(CARLA);
        var ho = d.ho();
        // kind, supplier, description, reference, balance account, expense account, total, first month, months, approved?
        for (var s : List.of(
                new Object[] {"PREPAID", null, "Rent of the Cebu satellite office, paid for the year (demo)", "LC-CEBU-01", "19902020", "50299050", "180000.00", 1, 12,
                        true},
                new Object[] {"PREPAID", null, "Vehicle insurance of the service fleet (demo)", "POL-VH-0301", "19902050", "50215030", "36000.00", 3, 12, true},
                new Object[] {"PREPAID", null, "Internet line, annual advance payment (demo)", "ISP-0401", "19902990", "50205030", "24000.00", 4, 12, true},
                new Object[] {"PREPAID", null, "Fidelity bond premiums of accountable officers (demo)", "FB-0701", "19902050", "50215020", "24000.00", 7, 12, true},
                new Object[] {"PREPAID", null, "Accounting software subscription (demo)", "SUB-0901", "19902100", "50299070", "60000.00", 9, 12, true},
                new Object[] {"PREPAID", null, "Rent of the warehouse annex, six months in advance (demo)", "LW-ANNEX-01", "19902020", "50299050", "60000.00", 12,
                        6, false},
                new Object[] {"ACCRUED", "SUP-0009", "Security services, overtime September to October, not yet billed (demo)", null, "29999990", "50212030",
                        "24000.00", 9, 2, true},
                new Object[] {"ACCRUED", null, "Electricity, August to October, awaiting the utility's billing (demo)", null, "29999990", "50204020", "75000.00", 8, 3,
                        true},
                new Object[] {"ACCRUED", "SUP-0005", "Janitorial services for November, billed in December (demo)", null, "29999990", "50212020", "45000.00", 11, 1,
                        true},
                new Object[] {"ACCRUED", null, "Water, November and December (demo)", null, "29999990", "50204010", "8000.00", 11, 2, false})) {
            ap.schedule(ben, (boolean) s[9] ? carla : null, (String) s[0], "OPERATING", ho, s[1] == null ? null : suppliers.get((String) s[1]), (String) s[2],
                    (String) s[3], (String) s[4], (String) s[5], (String) s[6], LocalDate.of(d.today().getYear(), (int) s[7], 1), (int) s[8]);
        }
        ap.postDue(ben, d.today());
    }
}
