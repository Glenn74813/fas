package localportal;

import java.util.Map;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.cashmanagement.internal.CashDemoSupport;
import ph.gov.pcso.fas.cashmanagement.internal.InvestmentTestSupport;
import ph.gov.pcso.fas.fixedassets.internal.FaTestSupport;
import ph.gov.pcso.fas.fixedassets.internal.PfrsMeasureTestSupport;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Increment 67, PFRS measurement (TOR 1.1) with demo values: investment property leased out (PAS 40), a vehicle held for
 * sale (PFRS 5), land under the revaluation model (PAS 16), borrowing costs capitalised on construction in progress
 * (PAS 23), investments classified under PFRS 9 with the effective interest method, fair values (PFRS 13) and expected
 * credit losses, and the PFRS 18 categories. Accounts are the COA chart for government corporations; the accountant
 * prepares, the controller approves.
 */
final class PfrsMeasurementDemo implements DemoArea {

    private static final String CARLA = "Carla Chief Accountant";
    private static final String DANTE = "Dante Controller";

    @Override
    public void load(DemoContext d) {
        var acct = new AccountingFixtures(d.ctx());
        var cfg = new ConfigTestSupport(d.ctx());
        long chief = d.user(CARLA);
        long controller = d.user(DANTE);
        long pat = d.user("Pat Property Officer");
        long ray = d.user("Ray Property Approver");
        var epoch = AccountingFixtures.EPOCH;
        var today = d.today();
        var firstOfMonth = today.withDayOfMonth(1);

        // posting rules: the COA chart's own accounts for each
        String[][] rules = {
            {"HFS", "ASSET", null, "11101010"}, {"HFS", "ACCUMULATED_IMPAIRMENT", null, "11101012"}, {"HFS", "IMPAIRMENT_LOSS", null, "50503160"},
            {"HFS", "IMPAIRMENT_REVERSAL", null, "40602010"}, {"HFS", "PROCEEDS", null, "10399990"}, {"HFS", "GAIN", null, "40501040"},
            {"HFS", "LOSS", null, "50504040"},
            {"REVALUATION", "SURPLUS", null, "30201010"}, {"REVALUATION", "GAIN", null, "40501990"}, {"REVALUATION", "LOSS", null, "50504990"},
            {"BORROWING", "SOURCE", null, "50301020"},
            {"FA", "ASSET", "IP_BUILDINGS", "10501020"}, {"FA", "ACCUMULATED_DEPRECIATION", "IP_BUILDINGS", "10501021"},
            {"FA", "ACCUMULATED_IMPAIRMENT", "IP_BUILDINGS", "10501022"}, {"FA", "DEPRECIATION_EXPENSE", "IP_BUILDINGS", "50501010"},
            {"FA", "IMPAIRMENT_LOSS", "IP_BUILDINGS", "50503080"},
            {"FA", "ASSET", "BUILDINGS", "10604010"}, {"FA", "ACCUMULATED_DEPRECIATION", "BUILDINGS", "10604011"},
            {"FA", "ASSET", "MOTOR_VEHICLES", "10606010"}, {"FA", "ACCUMULATED_DEPRECIATION", "MOTOR_VEHICLES", "10606011"},
            {"FA", "ASSET", "LAND_REVALUED", "10601010"}, {"FA", "ASSET", "CIP_BUILDINGS", "10698030"},
            {"INVESTMENT", "FVOCI", null, "10213010"}, {"INVESTMENT", "FVTPL", null, "10201010"}, {"INVESTMENT", "FV_GAIN", null, "40501110"},
            {"INVESTMENT", "FV_LOSS", null, "50504120"}, {"INVESTMENT", "FV_RESERVE", null, "30501020"},
            {"INVESTMENT", "ECL_ALLOWANCE", null, "10299992"}, {"INVESTMENT", "ECL_ALLOWANCE", "TREASURY_BILL", "10202012"},
            {"INVESTMENT", "ECL_LOSS", null, "50503190"}, {"INVESTMENT", "ECL_REVERSAL", null, "40602010"},
            {"INVESTMENT", "TREASURY_BOND", null, "10212010"}, {"INVESTMENT", "OTHER", null, "10299990"}};
        for (var r : rules) {
            acct.rule(chief, controller, r[0], r[1], null, r[2], r[3]);
        }

        // property classes: investment property (PAS 40, cost model, depreciated like buildings), land under the revaluation model, construction in progress
        var fa = new FaTestSupport(d.ctx());
        var pfrs = new PfrsMeasureTestSupport(d.ctx());
        fa.approvedClass(pat, chief, "IP_BUILDINGS", "Investment property, buildings (demo: cost model, 30 years, 5%)", "INVESTMENT_PROP", 360, "5");
        fa.approvedNonDepreciableClass(pat, chief, "LAND_REVALUED", "Land, revaluation model (demo)");
        fa.approvedNonDepreciableClass(pat, chief, "CIP_BUILDINGS", "Construction in progress, buildings (demo: not depreciated)");
        pfrs.policy(chief, controller, "LAND_REVALUED", "REVALUATION", "Board Resolution No. 2026-77 (demo): land carried at revalued amounts, appraised every three years (PAS 16 ¶31, ¶34)");

        // investment property leased to a third party, its rentals the investment property's income (PAS 40 ¶75(f))
        // property held before the system: registered as opening property, its opening balance booked against government equity
        var building = fa.approvedOpening(pat, ray, "IP_BUILDINGS", "Former Dagupan district office building, leased out (demo)", "IP-DEMO-0001",
                "18000000.00", firstOfMonth, "OPERATING", d.ho(), "Dagupan City");
        d.post(CARLA, "OB-IP-DEMO-0001", firstOfMonth, "Opening balance: investment property IP-DEMO-0001 (demo)", "10501020", "30101010", "18000000.00");
        pfrs.lessorLease(pat, building, "Former Dagupan district office building (demo)", "Dagupan City", "Demo Retail Corp.", "LR-DEMO-01", firstOfMonth,
                firstOfMonth.plusYears(5).minusDays(1), "150000.00", d.ho());
        pfrs.investmentPropertyFairValue(chief, controller, building, today, "21500000.00", 3,
                "Appraisal by an independent appraiser, income approach at an 8% capitalisation rate (demo)");

        // a service vehicle to be sold at auction: held for sale, written down to fair value less costs to sell (PFRS 5 ¶15, ¶20)
        var vehicle = fa.approvedOpening(pat, ray, "MOTOR_VEHICLES", "Service van, 15-seater (demo)", "MV-DEMO-0001", "1450000.00", firstOfMonth, "OPERATING",
                d.ho(), "Motor pool");
        d.post(CARLA, "OB-MV-DEMO-0001", firstOfMonth, "Opening balance: motor vehicle MV-DEMO-0001 (demo)", "10606010", "30101010", "1450000.00");
        pfrs.heldForSale(chief, controller, vehicle, today, "1100000.00", "25000.00", 2,
                "Board Resolution No. 2026-81 (demo): sale by public auction within the year approved; dealer quotations for similar units (Level 2)");

        // land revalued under the class policy: the increase to the revaluation surplus in other comprehensive income (PAS 16 ¶39)
        var lot = fa.approvedOpening(pat, ray, "LAND_REVALUED", "Lot for the Iloilo branch office, 900 sq m (demo)", "TCT-DEMO-0002", "5000000.00", firstOfMonth,
                "OPERATING", d.ho(), "Iloilo City");
        d.post(CARLA, "OB-TCT-DEMO-0002", firstOfMonth, "Opening balance: land TCT-DEMO-0002 (demo)", "10601010", "30101010", "5000000.00");
        pfrs.revalued(chief, controller, lot, today, "6200000.00", 2, "Appraisal report of an independent appraiser, market approach with comparable sales (demo)");

        // borrowing costs on the annex building under construction (PAS 23 ¶8, ¶14)
        var annex = fa.approvedOpening(pat, ray, "CIP_BUILDINGS", "Construction in progress: head office annex building (demo)", "CIP-DEMO-0002", "12000000.00",
                today.withDayOfYear(1), "OPERATING", d.ho(), "Head office");
        d.post(CARLA, "OB-CIP-DEMO-0002", firstOfMonth, "Opening balance: construction in progress CIP-DEMO-0002 (demo)", "10698030", "30101010", "12000000.00");
        pfrs.borrowingCost(chief, controller, annex, today.withDayOfYear(1), firstOfMonth.minusDays(1), "6.0", "10000000.00", "600000.00",
                "Term loan LBP-DEMO-2026-01 for the annex (demo)", "Weighted average expenditure from the progress billings; capitalisation rate of the term loan (demo)");

        // investments under PFRS 9: a treasury bill bought at a discount (amortised cost), a bond at a premium (FVOCI), money market fund units (FVTPL)
        cfg.approved(d.user("Ivan Config Maker"), d.user("Joy Config Approver"), "cash.investment-ecl-rates", """
                {"rates": [{"kind": "TIME_DEPOSIT", "stage1": 0.0010, "stage2": 0.0200, "stage3": 0.4500},
                           {"kind": "TREASURY_BILL", "stage1": 0.0000, "stage2": 0.0050, "stage3": 0.2500},
                           {"kind": "TREASURY_BOND", "stage1": 0.0005, "stage2": 0.0100, "stage3": 0.3000},
                           {"kind": "OTHER", "stage1": 0.0050, "stage2": 0.0500, "stage3": 0.5000}],
                 "basis": "Demo: probability of default by the issuer's credit rating times loss given default (PFRS 9 ¶5.5.17); PCSO to approve its own"}""", epoch);
        cfg.approved(d.user("Ivan Config Maker"), d.user("Joy Config Approver"), "fr.pfrs18-categories", """
                {"investing": ["40202210", "40202050", "40501110", "50504120", "50503190", "40501160", "50501010", "50503080"],
                 "financing": ["50301020"],
                 "basis": "Demo: income and expenses of investments and investment property are investing; interest on borrowings and lease liabilities is financing (PFRS 18 ¶53, ¶59-61)"}""",
                epoch);
        var inv = new InvestmentTestSupport(d.ctx());
        long mia = d.user("Mia Treasury Officer");
        long noel = d.user("Noel Treasurer");
        var bill = inv.placed(mia, noel, "TREASURY_BILL", "Bureau of the Treasury", "TB-DEMO-0364", "HO-OPR-01", "1000000.00", "975000.00", "0", firstOfMonth.minusMonths(3),
                firstOfMonth.minusMonths(3).plusDays(364), "AMORTISED_COST", null);
        var bond = inv.placed(mia, noel, "TREASURY_BOND", "Bureau of the Treasury", "RTB-DEMO-0305", "HO-OPR-01", "2000000.00", "2050000.00", "6.5",
                firstOfMonth.minusMonths(4), firstOfMonth.minusMonths(4).plusYears(3), "FVOCI",
                "Held to collect the coupons and to sell when the cash is needed for charity programs (demo)");
        var fund = inv.placed(mia, noel, "OTHER", "Demo Asset Management Inc.", "MMF-DEMO-0001", "HO-OPR-01", "300000.00", "300000.00", "0", firstOfMonth.minusMonths(2),
                today.plusYears(1), "FVTPL", null);
        new CashDemoSupport(d.ctx()).accrueInvestments(today);
        inv.fairValue(chief, controller, bond, today, "2061250.00", 2, "BVAL of the day, Bloomberg valuation of the series (demo)");
        inv.fairValue(chief, controller, fund, today, "305400.00", 1, "Published net asset value per unit times units held (demo)");
        inv.fairValue(chief, controller, bill, today, "985900.00", 2, "BVAL of the day (demo); disclosed only, the bill is at amortised cost");
        inv.ecl(chief, controller, bill, today, 1, "Issuer: the national government, investment grade; not past due (demo)");
        inv.ecl(chief, controller, bond, today, 1, "Issuer: the national government, investment grade; not past due (demo)");
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("fa.asset_measure", 4, "fa.class_measurement_change", 1, "cash.investment_valuation", 5, "rpt.tax_carryover", 1);
    }
}
