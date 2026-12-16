package localportal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import ph.gov.pcso.fas.accountsreceivable.internal.FloatDemoSupport;

/**
 * Increment 183, float and Not-on-Us remittances (TOR 25.1.10; demo definitions for PCSO to confirm, CL-028): four
 * outlets of the NCR-01 branch with a week of sales, remitted exactly to the NCR-01 collecting account (Demo Bank)
 * through every demo channel — cash over the counter, the bank's e-payment, checks drawn on Demo Bank and on other
 * banks, InstaPay and PESONet — and the bank's clearing advices: a check cleared, one returned for insufficient funds,
 * one deposited over the counter, the others still in float. Loaded once: skipped when AG-0201 exists.
 */
final class FloatNotOnUsDemo implements DemoArea {

    private static final String WES = "Wes AR Accountant";
    private static final String XIA = "Xia AR Supervisor";
    private static final String VIC = "Vic Revenue Accountant";

    /** agency, sales day (days ago), remittance day (days ago), gross, deductions, mode, bank reference. */
    private static final String[][] FLOWS = {
        {"AG-0201", "6", "5", "8000.00", "800.00", "CHECK", "DEMO-FL-01"},
        {"AG-0201", "2", "1", "6500.00", "650.00", "CHECK", "DEMO-FL-02"},
        {"AG-0202", "5", "4", "12000.00", "1200.00", "INSTAPAY", "DEMO-FL-03"},
        {"AG-0202", "1", "0", "9000.00", "900.00", "CHECK", "DEMO-FL-04"},
        {"AG-0203", "4", "3", "7000.00", "700.00", "CHECK", "DEMO-FL-05"},
        {"AG-0203", "2", "1", "5500.00", "550.00", "PESONET", "DEMO-FL-06"},
        {"AG-0204", "3", "2", "10000.00", "1000.00", "ONCOLL", "DEMO-FL-07"},
        {"AG-0204", "1", "0", "4000.00", "400.00", "ONCOLL", "DEMO-FL-08"},
        {"AG-0201", "0", "0", "3000.00", "300.00", "PESONET", "DEMO-FL-09"}};

    @Override
    public void load(DemoContext d) {
        if (d.jdbc().sql("SELECT COUNT(*) FROM ar.agent WHERE agency_code = 'AG-0201'").query(Integer.class).single() > 0) {
            return;
        }
        var today = d.today();
        var agents = new StringBuilder("agency_code,agency_name,branch_code,agent_type,bond_type,bond_amount,bond_expiry,agreement_expiry,address\n");
        var names = new String[] {"Alpha", "Bravo", "Charlie", "Delta"};
        for (int i = 0; i < names.length; i++) {
            agents.append(String.format("AG-%04d,Demo Float Outlet %s,NCR-01,INDIVIDUAL,SURETY,50000.00,%s,%s,%d Demo Avenue Quezon City%n",
                    201 + i, names[i], today.plusYears(1), today.plusYears(2), 40 + i));
        }
        d.upload(WES, XIA, "AGENT_MASTER", "IMPORT_AGENT_MASTER", "demo-float-agents.csv", agents.toString());

        var sales = new StringBuilder("business_date,draw_date,game_code,agency_code,gross_sales,deductions,net_due\n");
        var remit = new StringBuilder("bank_account_code,remittance_date,bank_ref,agency_code,agency_name,branch_code,payment_mode,amount,sales_date_to\n");
        for (var f : FLOWS) {
            var sold = day(today, f[1]);
            var net = new BigDecimal(f[3]).subtract(new BigDecimal(f[4]));
            sales.append(sold).append(',').append(sold).append(",DEMO_LOTTO,").append(f[0]).append(',').append(f[3]).append(',').append(f[4]).append(',')
                    .append(net.toPlainString()).append('\n');
            remit.append("NCR-COL-01,").append(day(today, f[2])).append(',').append(f[6]).append(',').append(f[0]).append(",Demo Float Outlet,NCR-01,")
                    .append(f[5]).append(',').append(net.toPlainString()).append(',').append(sold).append('\n');
        }
        d.upload(VIC, XIA, "SALES", "IMPORT_SALES", "demo-float-sales.csv", sales.toString());
        d.upload(WES, XIA, "REMITTANCE", "IMPORT_REMITTANCE", "demo-float-remittances.csv", remit.toString());

        var fl = new FloatDemoSupport(d.ctx());
        long wes = d.user(WES);
        fl.clearing(wes, "DEMO-FL-01", null, "Metro Demo Savings Bank", "0004512", "CLEARED", day(today, "4"), null,
                "PCHC clearing advice of Demo Bank (demo)");
        fl.clearing(wes, "DEMO-FL-02", null, "Island Demo Bank", "1100873", "PENDING", null, null, "Check deposited; clearing advice awaited (demo)");
        fl.clearing(wes, "DEMO-FL-04", null, "Demo Bank", "0098811", "PENDING", null, null, "On-us check, drawn on Demo Bank (demo)");
        fl.clearing(wes, "DEMO-FL-05", null, "Metro Demo Savings Bank", "0004530", "RETURNED", day(today, "2"), "Drawn against insufficient funds (DAIF)",
                "Returned-check advice of Demo Bank (demo); the agent is asked to replace it in cash");
        fl.clearing(wes, "DEMO-FL-08", "CHECK", "Island Demo Bank", "1100901", "PENDING", null, null,
                "Check deposited over the counter with the ONCOLL collection (demo)");
    }

    private static LocalDate day(LocalDate today, String daysAgo) {
        return today.minusDays(Integer.parseInt(daysAgo));
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("ar.remittance_clearing", 5);
    }
}
