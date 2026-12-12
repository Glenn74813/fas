package localportal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.cashmanagement.internal.CashDemoSupport;
import ph.gov.pcso.fas.cashmanagement.internal.CollectionDeskDemoSupport;
import ph.gov.pcso.fas.financialreporting.internal.FundUtilizationLayoutDemoSupport;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Increment 102: the decisions still waiting on PCSO, built as approved demo versions PCSO may replace under Settings
 * (each proposed by Ivan Config Maker and approved by Joy Config Approver; posting rules by Carla and Dante; layouts by
 * Carla and Dante). The per-game ratios themselves (CL-011: lotto, digit games, STL and instant tickets, each with its
 * authority) are in {@link ReceivablesDemo}, where the games are made.
 * <ul>
 * <li>JEV numbers per fund and book of original entry, restarting every month (CL-022, CL-057): series JEV_FUND_BOOK,
 * e.g. JEV-CF-GJ-2026-12-0001; this area's journals and every later one this month are numbered by it.</li>
 * <li>Receipt numbers per cashier at the Head Office (CL-022): series AR_CASHIER, Leo C01 and Rod C02, each on a series
 * of their own; card and bank-transfer payments (CL-021) beside cash and checks, split tenders, and the acquiring bank's
 * settlement of Leo's card payment net of its fee (Rod's waits for the next settlement).</li>
 * <li>The target time for a check (CL-083): 24 working hours by the workflow calendar, with two checks whose vouchers
 * were approved six days before the check was prepared, so they show as over the target.</li>
 * <li>The fund utilization formats (CL-017): the three reports approved as statement layouts.</li>
 * </ul>
 */
final class PcsoDecisionsDemo implements DemoArea {

    static final String MAKER = "Ivan Config Maker";
    static final String CHECKER = "Joy Config Approver";
    static final String JEV_FORMAT = "JEV-{FUNDPREFIX}-{BOOK}-{YYYY}-{MM}-{SEQ:4}";
    static final String RECEIPT_FORMAT = "AR-{FUND}-{ORG_UNIT}-{CASHIER}-{YYYY}-{SEQ:5}";

    @Override
    public void load(DemoContext d) {
        long ivan = d.user(MAKER);
        long joy = d.user(CHECKER);
        long carla = d.user("Carla Chief Accountant");
        long dante = d.user("Dante Controller");
        var today = d.today();
        var cfg = new ConfigTestSupport(d.ctx());

        // 1. JEV numbering per fund and book, monthly
        cfg.series(ivan, joy, "JEV_FUND_BOOK", "Journal entry vouchers per fund and book (demo)", "JOURNAL", List.of("FUNDPREFIX", "BOOK"), JEV_FORMAT,
                AccountingFixtures.EPOCH, "MONTHLY");
        cfg.approved(ivan, joy, "accounting.jev-numbering", """
                {"series":"JEV_FUND_BOOK","fundPrefixes":{"PRIZE":"PF","CHARITY":"CF","OPERATING":"OF"},"multiFundPrefix":"MF",
                 "bookCodes":{"GENERAL":"GJ","CASH_RECEIPTS":"CRJ","CASH_DISBURSEMENTS":"CDJ","CHECK_DISBURSEMENTS":"CKDJ"},
                 "basis":"GAM for GCs Vol. I: JEVs numbered per fund cluster and book of original entry, restarting every month (demo)"}""",
                today.withDayOfMonth(1));
        journal(d, 1, today, "PhilHealth share of the Charity Fund, RA 11223 (demo)", "CHARITY", "50214990", "20201060", "120000.00");
        journal(d, 2, today, "Prizes won in today's draws (demo)", "PRIZE", "50206020", "20101120", "350000.00");

        // 2. receipts per cashier; card and bank-transfer payments
        var acct = new AccountingFixtures(d.ctx());
        acct.rule(carla, dante, "COLLECTION", "CARD_CLEARING", null, null, "10399990"); // card payments to be settled by the acquiring bank
        acct.rule(carla, dante, "COLLECTION", "CARD_FEES", null, null, "50301040");     // the bank's merchant discount fee
        cfg.series(ivan, joy, "AR_CASHIER", "Receipts per cashier (demo)", "CASH_RECEIPT", List.of("FUND", "ORG_UNIT", "CASHIER"), RECEIPT_FORMAT,
                AccountingFixtures.EPOCH);
        cfg.approved(ivan, joy, "cash.receipt-numbering", d.ho().toString(), """
                {"series":"AR_CASHIER","cashierCodes":{"leo.cashier@test.invalid":"C01","rod.cashier@test.invalid":"C02"},
                 "basis":"COA Circular 2001-004 and GAM Vol. I ch. 5: each cashier accounts for the receipts issued to them (demo)"}""", today);
        long kim = d.user("Kim Collecting Officer");
        long leo = d.user("Leo Cashier");
        long rod = d.user("Rod Cashier");
        var cash = new CashDemoSupport(d.ctx());
        var desk = new CollectionDeskDemoSupport(d.ctx());
        var leoCard = desk.collectMixed(leo, cash.order(kim, "OPERATING", d.ho(), "Demo Kiosk Lessee D", "Quezon City (demo)", null, "Stall rental (demo)",
                "RENTAL", "Monthly stall rental, kiosk D, cash and card (demo)", "12500.00"), null, "CASH|5000.00",
                "CARD|7500.00|VISA|4242|TID-HO-0001|AP7731");
        desk.collectMixed(rod, cash.order(kim, "OPERATING", d.ho(), "Cruz Printing (demo)", "Pasig City (demo)", null, "ITB-2026-102 (demo)",
                "BID_DOCUMENTS", "Bid documents, ITB-2026-102, by card (demo)", "1000.00"), null, "CARD|1000.00|MASTERCARD|5100|TID-HO-0002|AP1188");
        desk.collectMixed(rod, cash.order(kim, "OPERATING", d.ho(), "Demo Canteen Operator", "Manila (demo)", null, "Canteen rental (demo)",
                "RENTAL", "Canteen space rental, by InstaPay (demo)", "25000.00"), null,
                "TRANSFER|25000.00|Demo Savings Bank (InstaPay)|IP-DEMO-102-0001|" + today + "|HO-OPR-01");
        desk.collectMixed(rod, cash.order(kim, "OPERATING", d.ho(), "Lim Hardware (demo)", "Caloocan City (demo)", null, "ITB-2026-103 (demo)",
                "BID_DOCUMENTS", "Bid documents, ITB-2026-103, check and e-wallet (demo)", "5000.00"), null,
                "CHECK|3000.00|CHK-DEMO-10201|Demo Savings Bank|" + today.minusDays(1), "TRANSFER|2000.00|Demo E-Wallet|EW-DEMO-102-0002|" + today + "|HO-OPR-01");
        desk.collectMixed(leo, cash.order(kim, "OPERATING", d.ho(), "Reyes Trading (demo)", "Makati City (demo)", null, "ITB-2026-104 (demo)",
                "BID_DOCUMENTS", "Bid documents, ITB-2026-104 (demo)", "1000.00"), "1000.00", "CASH|1000.00");
        // the acquiring bank settles Leo's card payment the same day, net of its 2% merchant discount (demo rate)
        desk.settleCards(leo, "HO-OPR-01", today, "DEMO-ACQ-10201", "150.00", List.of(leoCard));

        // 3. target time for a check: 24 working hours (office hours on working days)
        cfg.approved(ivan, joy, "checks.preparation-sla-hours", "24", PcsoRulesDemo.after(d, "checks.preparation-sla-hours"));
        cfg.approved(ivan, joy, "checks.preparation-sla-basis", "WORKING_HOURS", PcsoRulesDemo.after(d, "checks.preparation-sla-basis"));
        // two vouchers reached the cash division six days before their checks were prepared (demo): over the target
        var late = d.jdbc().sql("""
                SELECT TOP 2 c.dv_id FROM chk.[check] c WHERE c.status <> 'CANCELLED' ORDER BY c.id""").query(Long.class).list();
        for (var dv : late) {
            d.jdbc().sql("""
                    UPDATE ap.disbursement_voucher SET approved_at = DATEADD(DAY, -6, (SELECT MIN(prepared_at) FROM chk.[check] WHERE dv_id = :dv))
                    WHERE id = :dv""").param("dv", dv).update();
        }

        // 4. fund utilization formats as approved layouts, from the date the demo chart (COA Circular 2020-002) takes effect
        new FundUtilizationLayoutDemoSupport(d.ctx()).approveAll(carla, dante, LocalDate.of(2020, 1, 1));
    }

    private static void journal(DemoContext d, int n, LocalDate date, String text, String fund, String debit, String credit, String amount) {
        var ref = "DEMO-102-" + n;
        var a = new BigDecimal(amount);
        var lines = new ArrayList<PostingApi.Line>();
        lines.add(new PostingApi.Line(debit, fund, d.ho(), a, null, text, null, null));
        lines.add(new PostingApi.Line(credit, fund, d.ho(), null, a, text, null, null));
        d.as("Carla Chief Accountant", () -> d.tx().execute(s -> d.bean(PostingApi.class).post(new PostingApi.PostingRequest("demo", "DEMO", ref, "POSTED",
                "demo:" + ref, date, date, false, text, lines))));
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("cash.card_settlement", 1);
    }

}
