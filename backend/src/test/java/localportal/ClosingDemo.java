package localportal;

import java.time.LocalDate;
import java.util.Map;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.accounting.internal.ClosingDemoSupport;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Increment 80, closing (TOR 5.1-5.3), loaded last so the other areas post into open months first:
 * <ul>
 * <li>last fiscal year with its twelve months hard-closed after the closing checklist (items not met overridden with a
 * reason), adjustment period 13 holding a year-end accrual and a COA audit adjustment, the closing entries posted into
 * Retained Earnings/(Deficit), and a further audit adjustment after the closing, closed again automatically; the year
 * awaits its hard close while this year is open;</li>
 * <li>this year: Accounts payable closed for the month before last while the ledger stays open (soft close by module);
 * January and February are closed by {@link AccountingAdminDemo}.</li>
 * </ul>
 * All amounts are synthetic and marked "(demo)".
 */
final class ClosingDemo implements DemoArea {

    private static final String CARLA = "Carla Chief Accountant";
    private static final String BEN = "Ben Accountant";

    @Override
    public void load(DemoContext d) {
        long carla = d.user(CARLA);
        long ben = d.user(BEN);
        long dante = d.user("Dante Controller");
        var closing = new ClosingDemoSupport(d.ctx());
        var prior = d.today().getYear() - 1;
        // the equity account that receives the year's result (COA 2019 chart, GAM): Retained Earnings/(Deficit)
        new ConfigTestSupport(d.ctx()).approved(d.user("Ivan Config Maker"), d.user("Joy Config Approver"), "accounting.year-end-equity-account",
                "30701010", AccountingFixtures.EPOCH);
        if (!closing.yearExists(prior)) {
            new AccountingFixtures(d.ctx()).year(carla, prior);
        }
        for (int m = 1; m <= 12; m++) {
            closing.move(carla, closing.period(carla, prior, m), "OPEN", "Books of FY " + prior + " (demo)");
        }
        // last year's transactions (demo)
        d.post(CARLA, "CLOSE-DEMO-1", LocalDate.of(prior, 3, 14), "Bid documents sold, FY " + prior + " (demo)", "10101030", "40201990", "250000.00");
        d.post(CARLA, "CLOSE-DEMO-2", LocalDate.of(prior, 6, 20), "Office supplies, FY " + prior + " (demo)", "50203010", "10102020", "42000.00");
        d.post(CARLA, "CLOSE-DEMO-3", LocalDate.of(prior, 11, 5), "Telephone, November " + prior + " (demo)", "50205020", "10102020", "8600.00");
        for (int m = 1; m <= 12; m++) {
            var p = closing.period(carla, prior, m);
            closing.move(carla, p, "SOFT_CLOSED", "Month-end close of " + LocalDate.of(prior, m, 1).getMonth() + " " + prior + " (demo)");
            closing.move(carla, p, "HARD_CLOSED", "Books of " + LocalDate.of(prior, m, 1).getMonth() + " " + prior + " final (demo)");
        }
        var adj13 = closing.period(carla, prior, 13);
        closing.purpose(carla, adj13, "Year-end adjustments and COA audit adjustments (demo)", "Audit adjustments of the AAR go here too (demo)");
        closing.move(carla, adj13, "OPEN", "Year-end adjustments of FY " + prior + " (demo)");
        var dec31 = LocalDate.of(prior, 12, 31);
        // a year-end accrual: December electricity billed in January (GAM: expenses recognized when incurred)
        closing.adjustment(ben, carla, dec31, "Accrual of December electricity, FY " + prior + " (demo)", d.ho(), "50204020", "29999990", "15400.00");
        // a COA audit adjustment: bank service charges unrecorded at year end, per the audit observation memorandum
        closing.adjustment(ben, carla, dec31, "COA audit adjustment: unrecorded bank service charges per AOM (demo)", d.ho(), "50299990", "10102020",
                "1250.00");
        closing.closeYear(carla, dante, prior, "Closing entries of FY " + prior + " (demo)");
        // a further COA adjustment after the closing entries, from the Annual Audit Report: closed again automatically
        closing.adjustment(ben, carla, dec31, "COA audit adjustment per AAR: telephone bill of December unrecorded (demo)", d.ho(), "50205020",
                "29999990", "2300.00");

        // this year: Accounts payable closed for the month before last while the ledger stays open
        var month = d.today().minusMonths(2);
        if (month.getYear() == d.today().getYear() && month.getMonthValue() > 2) {
            var p = closing.period(carla, month.getYear(), month.getMonthValue());
            if ("OPEN".equals(closing.status(carla, p))) {
                closing.closeModule(carla, p, "accountspayable", "Payables reconciled to the subsidiary ledger and closed for the month (demo)");
            }
        }
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("acct.period_close_check", 24, "acct.fiscal_year", 2, "acct.period_status_history", 37);
    }
}
