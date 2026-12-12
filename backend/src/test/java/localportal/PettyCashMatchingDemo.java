package localportal;

import java.util.List;
import java.util.Map;
import ph.gov.pcso.fas.cashmanagement.internal.CashDemoSupport;
import ph.gov.pcso.fas.cashmanagement.internal.CashDemoSupport.Receipt;

/**
 * Petty cash, TOR 17.1 and 17.2 (increment 112), on PCF-HO-01 after the treasury demo: a voucher paid against two
 * receipts; a cash advance liquidated with change returned to the fund, another overspent and topped up; a
 * replenishment of every matched voucher with the custodian's cash count, short by 5.00 and explained (its check not
 * yet released); a cash advance still to be liquidated and one past the days allowed. The advances and replenishment
 * setting (cash.petty-cash-liquidation, CL-115) runs as an approved demo version of its placeholder, proposed by Ivan
 * Config Maker and approved by Joy Config Approver; the petty cash limits are approved in ComplianceDemo.
 * Synthetic suppliers, receipts and amounts.
 */
final class PettyCashMatchingDemo implements DemoArea {

    private static final String UMA = "Uma Petty Cash Custodian";

    @Override
    public void load(DemoContext d) {
        var cash = new CashDemoSupport(d.ctx());
        long uma = d.user(UMA);
        var fund = cash.fund(uma, "PCF-HO-01");
        var today = d.today();
        int y = today.getYear();

        // the placeholders, approved as demo versions so the screens run on them (PCSO to confirm, CL-115 / question 123)
        var cfg = new ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport(d.ctx());
        long ivan = d.user(PcsoRulesDemo.MAKER);
        long joy = d.user(PcsoRulesDemo.CHECKER);
        cfg.approved(ivan, joy, "cash.petty-cash-liquidation", "{\"advancesAllowed\":true,\"liquidateWithinDays\":5,\"replenishAtPercent\":25,\"countTolerance\":0.00,\"certificationMax\":300.00}",
                PcsoRulesDemo.after(d, "cash.petty-cash-liquidation"));

        // TOR 17.1: one voucher, two receipts, two accounts
        cash.pcvWithReceipts(uma, fund, today.minusDays(3), "Juan's Hardware and Quick Copy Center (demo)", "Records room supplies and copies (demo)", List.of(
                new Receipt("OFFICIAL_RECEIPT", "OR-JH-" + y + "-0418", "Juan's Hardware (demo)", "000-111-222-000", "Shelf brackets and screws (demo)", "50203010", "620.00"),
                new Receipt("SALES_INVOICE", "SI-QC-" + y + "-1187", "Quick Copy Center (demo)", null, "Copies of the records disposal schedule (demo)", "50203010", "380.00")));

        // an advance for a meeting: receipts of 1,320.00, the 180.00 change returned to the fund
        var snacks = cash.advance(uma, fund, today.minusDays(3), "Rhea Santos (demo)", "Snacks for the audit exit conference (demo)", "50203010", "1500.00");
        cash.liquidate(uma, snacks, today.minusDays(2), List.of(
                new Receipt("OFFICIAL_RECEIPT", "OR-MB-" + y + "-2290", "Mabuhay Bakeshop (demo)", "000-222-333-000", "Pastries, 30 persons (demo)", "50203010", "1080.00"),
                new Receipt("CASH_INVOICE", "CI-MW-" + y + "-0077", "Malinis Water Refilling Station (demo)", null, "Bottled water (demo)", "50203010", "240.00")));

        // an advance for fares overspent by 45.00, paid out of the fund on liquidation
        var fares = cash.advance(uma, fund, today.minusDays(2), "Mark Reyes (demo)", "Fares, delivery of documents to three branches (demo)", "50201010", "300.00");
        cash.liquidate(uma, fares, today.minusDays(1), List.of(
                new Receipt("CERTIFICATION", null, "Jeepney and tricycle fares (demo)", null, "Certified fares, two branches (demo)", "50201010", "180.00"),
                new Receipt("CERTIFICATION", null, "Tricycle fares (demo)", null, "Certified fares, third branch (demo)", "50201010", "165.00")));

        // TOR 17.2: replenishment of the matched vouchers, with the custodian's count short by 5.00
        var books = jdbcBalance(d);
        cash.replenish(uma, fund, books.subtract(new java.math.BigDecimal("5.00")).toPlainString(),
                "Short by 5.00: coins short-changed on the bakeshop refund; the custodian refunds it (demo)");

        // an advance past the 5 days allowed to liquidate it
        cash.advance(uma, fund, today.minusDays(8), "Rhea Santos (demo)", "Registration, records management seminar (demo)", "50203010", "400.00");
        // an advance still to be liquidated
        cash.advance(uma, fund, today, "Leo Cashier (demo)", "Fuel for the service vehicle, bank deposit run (demo)", "50201010", "1000.00");
    }

    /** The fund's cash on hand per books today. */
    private static java.math.BigDecimal jdbcBalance(DemoContext d) {
        var cash = new CashDemoSupport(d.ctx());
        long uma = d.user(UMA);
        return new ph.gov.pcso.fas.cashmanagement.internal.CashTestSupport(d.ctx()).balance(uma, cash.fund(uma, "PCF-HO-01"));
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("cash.petty_cash_expense", 15, "cash.petty_cash_replenishment", 2);
    }
}
