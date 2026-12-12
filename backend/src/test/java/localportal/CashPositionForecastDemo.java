package localportal;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.accountspayable.internal.ApDemoSupport;
import ph.gov.pcso.fas.accountspayable.internal.ApTestSupport;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.checkmanagement.internal.CashRequirementDemoSupport;
import ph.gov.pcso.fas.checkmanagement.internal.CheckDemoSupport;
import ph.gov.pcso.fas.checkmanagement.internal.CheckTestSupport;
import ph.gov.pcso.fas.financialreporting.internal.CashForecastDemoSupport;
import ph.gov.pcso.fas.financialreporting.internal.CashForecastDemoSupport.Line;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Demo records for cash position and the forecast (TOR 15.1-15.4, 15.6, 15.16; increment 91): a check drawn on
 * HO-DSB-01 near the end of last month and spoiled this month, so this month's cash balance report shows a check voided
 * after it was recorded as issued; an approved base-case forecast scenario with yearly assumptions per fund for the next
 * three years, a pessimistic one awaiting approval, and a monthly baseline saved from the base case for actual versus
 * forecast. Amounts are illustrative, not PCSO projections (demo).
 *
 * <p>Increment 130: the cash position settings (due-date rule, due buckets, obligations not yet vouchered, accounts
 * counted as cash) approved with their placeholder values, so they show as approved settings PCSO replaces with its own;
 * and the base case is the placeholder default scenario of the forecast.
 */
final class CashPositionForecastDemo implements DemoArea {

    private static final String MIA = "Mia Treasury Officer";
    private static final String NOEL = "Noel Treasurer";

    @Override
    public void load(DemoContext d) {
        voidedCheck(d);
        var cfg = new ConfigTestSupport(d.ctx());
        CashRequirementDemoSupport.placeholders().forEach((key, value) ->
                cfg.approved(d.user("Ivan Config Maker"), d.user("Joy Config Approver"), key, value, AccountingFixtures.EPOCH));
        var y = d.today().getYear();
        var forecast = new CashForecastDemoSupport(d.ctx());
        var base = forecast.scenario(d.user(MIA), d.user(NOEL), "Placeholder base case " + (y + 1) + "-" + (y + 3) + " (demo)", "BASE",
                "Yearly amounts from the corporate operating budget and sales projections (demo figures)", "95", 15, 0, List.of(
                        new Line("PRIZE", "IN", "Prize fund share of sales (demo)", "55% of projected net sales (demo)", "1800000000", "5", y + 1, y + 3),
                        new Line("PRIZE", "OUT", "Prizes paid to winners (demo)", "Prize payout history (demo)", "1650000000", "5", y + 1, y + 3),
                        new Line("CHARITY", "IN", "Charity fund share of sales (demo)", "30% of projected net sales (demo)", "980000000", "5", y + 1, y + 3),
                        new Line("CHARITY", "OUT", "Medical and institutional assistance (demo)", "Charity program budget (demo)", "900000000", "3", y + 1, y + 3),
                        new Line("OPERATING", "IN", "Operating fund share of sales (demo)", "15% of projected net sales (demo)", "490000000", "5", y + 1, y + 3),
                        new Line("OPERATING", "OUT", "Personnel services and MOOE (demo)", "Corporate operating budget (demo)", "460000000", "4", y + 1, y + 3)),
                true, d.today().withDayOfYear(1));
        forecast.scenario(d.user(MIA), null, "Pessimistic case " + (y + 1) + "-" + (y + 3) + " (demo)", "PESSIMISTIC",
                "Sales 10% under the budget; collections 30 days late (demo)", "85", 30, 0, List.of(
                        new Line("PRIZE", "IN", "Prize fund share of sales (demo)", "Budget less 10% (demo)", "1620000000", "0", y + 1, y + 3),
                        new Line("CHARITY", "IN", "Charity fund share of sales (demo)", "Budget less 10% (demo)", "882000000", "0", y + 1, y + 3)));
        forecast.baseline(d.user(MIA), "Monthly forecast from the base case, " + d.today() + " (demo)", null, "MONTH", 2, base);
    }

    /** A check dated in the last days of last month and spoiled now: void after being recorded as issued. */
    private static void voidedCheck(DemoContext d) {
        var lastMonth = d.today().withDayOfMonth(1).minusDays(3);
        if (lastMonth.getYear() != d.today().getYear()) {
            return; // early January: last month is in a closed year
        }
        var ap = new ApTestSupport(d.ctx());
        var checks = new CheckTestSupport(d.ctx());
        var bank = d.jdbc().sql("SELECT public_id FROM cash.bank_account WHERE code = 'HO-DSB-01'").query(UUID.class).single();
        var supplier = d.jdbc().sql("SELECT public_id FROM sup.supplier WHERE code = 'SUP-0010'").query(UUID.class).single();
        var dv = ap.draft(d.user("Olga AP Clerk"), "OPERATING", d.ho(), supplier, lastMonth, "Filing cabinets, treasury vault room (demo, inc 91)",
                "KS-0991", "50213050", "1591.91");
        ap.submit(d.user("Olga AP Clerk"), dv, null);
        new ApDemoSupport(d.ctx()).approveVoucher(d.user("Carla Chief Accountant"), dv);
        var check = checks.prepare(d.user("Pia Check Preparer"), dv, bank, lastMonth);
        new CheckDemoSupport(d.ctx()).cancel(d.user("Pia Check Preparer"), d.user(NOEL), check,
                "Payee's name misspelled; check found unreleased at the start of the month (demo)", "SPOILED");
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("rpt.cash_forecast_scenario", 2, "rpt.cash_forecast_assumption", 8, "rpt.cash_forecast_baseline", 1,
                "rpt.cash_forecast_baseline_period", 13, "cfg.config_version", 4);
    }
}
