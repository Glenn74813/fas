package localportal;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.financialreporting.internal.PfrsTestSupport;
import ph.gov.pcso.fas.fixedassets.internal.FaTestSupport;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Increments 62-63, PFRS conformity (TOR 1.1) with demo values until PCSO gives its own: useful lives of every property
 * class after COA Circular 2017-004 (CL-010), the revenue recognition point of each stream (CL-002), a grant held as
 * deferred income (PAS 20), accrued leave valued the CSC way (PAS 19), income tax with the minimum corporate income tax
 * (PAS 12), and the disclosures of PAS 10, 24 and 37. Accounts are the COA chart for government corporations.
 */
final class PfrsDemo implements DemoArea {

    private static final String CARLA = "Carla Chief Accountant";
    private static final String DANTE = "Dante Controller";

    @Override
    public void load(DemoContext d) {
        var cfg = new ConfigTestSupport(d.ctx());
        var acct = new AccountingFixtures(d.ctx());
        long chief = d.user(CARLA);
        long controller = d.user(DANTE);
        long maker = d.user("Ivan Config Maker");
        long checker = d.user("Joy Config Approver");
        var epoch = AccountingFixtures.EPOCH;
        var pfrs = new PfrsTestSupport(d.ctx());

        // posting rules: the COA chart's own accounts for each
        String[][] rules = {
            {"GRANT", "RECEIPT", "10102020"}, {"GRANT", "DEFERRED", "20501040"}, {"GRANT", "INCOME", "40403010"},
            {"LEAVE", "EXPENSE", "50104030"}, {"LEAVE", "LIABILITY", "20601020"},
            {"INCOME_TAX", "EXPENSE", "50215040"}, {"INCOME_TAX", "PAYABLE", "20201130"},
            {"INCOME_TAX", "DEFERRED_ASSET", "11201010"}, {"INCOME_TAX", "DEFERRED_LIABILITY", "20901010"}};
        for (var r : rules) {
            acct.rule(chief, controller, r[0], r[1], null, null, r[2]);
        }

        // useful lives of the PPE classes after COA Circular 2017-004, Annex A; residual value 5% of cost (demo; CL-010)
        long pat = d.user("Pat Property Officer");
        var fa = new FaTestSupport(d.ctx());
        Object[][] classes = {
            {"LAND_IMPROVEMENTS", "Land improvements", 10}, {"BUILDINGS", "Buildings", 30}, {"OTHER_STRUCTURES", "Other structures", 30},
            {"OFFICE_EQUIPMENT", "Office equipment", 5}, {"COMMUNICATION", "Communication equipment", 10},
            {"DISASTER_RESPONSE", "Disaster response and rescue equipment", 5}, {"MEDICAL", "Medical equipment", 10}, {"PRINTING", "Printing equipment", 10},
            {"SPORTS", "Sports equipment", 5}, {"TECHNICAL", "Technical and scientific equipment", 10}, {"OTHER_MACHINERY", "Other machinery and equipment", 10},
            {"MOTOR_VEHICLES", "Motor vehicles", 7}, {"FURNITURE_FIXTURES", "Furniture and fixtures", 10}, {"BOOKS", "Books", 5}};
        for (var c : classes) {
            fa.approvedClass(pat, chief, (String) c[0], c[1] + " (demo: COA Circular 2017-004, " + c[2] + " years, 5%)", "PPE", (int) c[2] * 12, "5");
        }

        cfg.approved(maker, checker, "rev.recognition-points", """
                [{"stream": "Lotto and digit games", "point": "ON_DRAW", "basis": "Demo: the performance obligation is met when the draw is held (PFRS 15 ¶38); sales for later draws are unearned until then (CL-002)"},
                 {"stream": "Sweepstakes", "point": "ON_DRAW", "basis": "Demo: as for lotto, at the draw the ticket is for (PFRS 15 ¶38; CL-002)"},
                 {"stream": "Keno", "point": "ON_DRAW", "basis": "Demo: each game is drawn when played (PFRS 15 ¶38; CL-002)"},
                 {"stream": "Instant sweepstakes (scratch tickets)", "point": "ON_SALE", "basis": "Demo: the outcome is known when the ticket is sold to the player (PFRS 15 ¶38; CL-002)"},
                 {"stream": "Small Town Lottery", "point": "ON_SALE", "basis": "Demo: PCSO's share of the retail receipts the authorized agent corporation reports for the month (PFRS 15 ¶B63, sales-based; CL-002)"},
                 {"stream": "Rent income", "point": "OVER_TIME", "basis": "Demo: straight-line over the lease term (PFRS 16 ¶81)"},
                 {"stream": "Interest income", "point": "OVER_TIME", "basis": "Demo: effective interest method (PFRS 9 ¶5.4.1)"}]""", epoch);
        cfg.approved(maker, checker, "tax.income-tax", "{\"rate\": 0.25, \"mcitRate\": 0.02, \"basis\": \"Demo: regular corporate income tax rate and minimum "
                + "corporate income tax, NIRC Sec. 27(A) and (E) as amended by RA 11534 (CREATE); PCSO and COA to confirm PCSO's tax position\"}", epoch);

        var today = d.today();
        int year = today.getYear();

        // a grant with conditions, part of it earned (PAS 20 ¶12)
        pfrs.grant(chief, controller, "Partner foundation (demo)", "Medical equipment for the charity clinics (demo)",
                "Spent only on medical equipment for the charity clinics by the end of the year; any unspent balance is returned (demo)", "1500000.00",
                today.minusDays(90), "OPERATING", d.ho(), "600000.00", today.minusDays(30), "Two ultrasound machines bought and delivered, IAR 2026-118 (demo)");

        // accrued leave of the active employees, from the HRIS (demo figures)
        var employees = d.jdbc().sql("SELECT employee_no FROM ar.employee WHERE status = 'ACTIVE' ORDER BY employee_no").query(String.class).list();
        var rows = new ArrayList<String[]>();
        for (int i = 0; i < employees.size(); i++) {
            rows.add(new String[] {employees.get(i), String.valueOf(15 + (i * 7) % 60) + ".500", String.valueOf(10 + (i * 11) % 50) + ".250",
                    new BigDecimal(29165 + (i * 4371) % 60000).setScale(2).toPlainString()});
        }
        pfrs.leaveBalances(chief, controller, today.withDayOfMonth(1).minusDays(1), "HRIS leave credits report as of the end of last month (demo)", rows);
        pfrs.leaveAccrual(chief, controller, today.withDayOfMonth(1).minusDays(1), "OPERATING", d.ho());

        // disclosures (PAS 37, 24, 10)
        pfrs.disclosure(chief, controller, year, "PROVISION", "Pending labor case of a former contractual employee (demo)",
                "Claim for back wages; counsel expects an adverse decision within the year (demo)", null, null, "350000.00", null, null, null, null);
        pfrs.disclosure(chief, controller, year, "CONTINGENT_LIABILITY", "Civil case on a disputed prize claim (demo)",
                "Counsel considers an outflow possible but not probable; the amount cannot be estimated reliably (demo)", null, null, null, null, null, null, null);
        pfrs.disclosure(chief, controller, year, "RELATED_PARTY", "Salaries, allowances and benefits", "Compensation of the Board and the General Manager (demo)",
                "Key management personnel", "Directors and officers of PCSO", "18500000.00", "0.00", null, null, null);
        pfrs.disclosure(chief, controller, year, "RELATED_PARTY", "Remittances of the charter shares", "Shares remitted under RA 1169 as amended (demo)",
                "National Government and agencies receiving charter shares", "The national government that owns PCSO", "8861000.00", "0.00", null, null, null);
        pfrs.disclosure(chief, controller, year - 1, "SUBSEQUENT_EVENT", "Typhoon damage to a branch office (demo)",
                "Roof and equipment damaged after the reporting date; the condition did not exist on December 31 (demo)", null, null, "420000.00", null,
                java.time.LocalDate.of(year, 1, 20), false, null);

        // income tax of the year (PAS 12); a loss year: deferred tax asset not recognised, minimum corporate income tax due
        pfrs.incomeTax(chief, controller, year, "OPERATING", d.ho(), List.of(
                new String[] {"Interest income already subjected to final tax (demo)", "PERMANENT", "-340.00", null},
                new String[] {"Allowance for impairment of receivables, deductible when written off (demo)", "TEMPORARY", "50000.00", "50000.00"},
                new String[] {"Accrued leave, deductible when paid (demo)", "TEMPORARY", "250000.00", "250000.00"}), false);
    }

    @Override
    public java.util.Map<String, Integer> expected() {
        return java.util.Map.of("rpt.grant_award", 1, "rpt.grant_recognition", 1, "rpt.leave_balance", 5, "rpt.leave_accrual", 1, "rpt.income_tax", 1,
                "rpt.income_tax_item", 3, "rpt.disclosure", 5);
    }
}
