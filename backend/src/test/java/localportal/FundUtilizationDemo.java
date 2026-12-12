package localportal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.financialreporting.internal.ReportingDemoSupport;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Increment 81, querying and reporting (TOR 6.1-6.11): a month of net receipts from sweepstakes and lotto divided as
 * PCSO's charter sets (RA 1169 Sec. 6 as amended by BP 42: Prize Fund 55%, Charity Fund 30%, operating 15%), and what
 * each fund paid out: prizes, unclaimed prizes reverting to the Charity Fund, medical assistance, the PhilHealth share
 * under RA 11223 (40% of the month's Charity Fund share), an ambulance donation, salaries and supplies; the approved
 * fund utilization setting; and a saved ad hoc report on a monthly schedule with its first run. Synthetic amounts.
 */
final class FundUtilizationDemo implements DemoArea {

    @Override
    public void load(DemoContext d) {
        new ConfigTestSupport(d.ctx()).approved(d.user("Ivan Config Maker"), d.user("Joy Config Approver"), "fr.fund-utilization", """
                {"basis":"RA 1169 Sec. 6 as amended by BP 42: net receipts to the Prize Fund 55%, the Charity Fund 30%, operating expenses and capital expenditures 15% (demo setting)",
                 "allocationAccounts":["40202300"],
                 "funds":[{"fund":"PRIZE","legalShare":0.55},{"fund":"CHARITY","legalShare":0.30},{"fund":"OPERATING","legalShare":0.15,"ceiling":true}]}""",
                AccountingFixtures.EPOCH);
        var first = d.today().withDayOfMonth(1);
        var n = new int[] {0};
        // the month's net receipts, 2,000,000.00, divided by the charter's shares
        post(d, n, first, "Net receipts of the month to the Prize Fund, 55% (demo)", "PRIZE", "10102020", "40202300", "1100000.00");
        post(d, n, first, "Net receipts of the month to the Charity Fund, 30% (demo)", "CHARITY", "10105060", "40202300", "600000.00");
        post(d, n, first, "Net receipts of the month to the Operating Fund, 15% (demo)", "OPERATING", "10102020", "40202300", "300000.00");
        // Prize Fund
        post(d, n, day(d, 2), "Prizes won in the month's draws (demo)", "PRIZE", "50206020", "20101120", "980000.00");
        post(d, n, day(d, 3), "Prizes paid to winners (demo)", "PRIZE", "20101120", "10102020", "900000.00");
        post(d, n, day(d, 4), "Prizes unclaimed after one year revert to the Charity Fund (demo)", "PRIZE", "50214090", "10102020", "15000.00");
        post(d, n, day(d, 4), "Unclaimed prizes received from the Prize Fund (demo)", "CHARITY", "10105060", "40301050", "15000.00");
        // Charity Fund
        post(d, n, day(d, 5), "Medical assistance (IMAP) to patients (demo)", "CHARITY", "50214120", "10105060", "210000.00");
        post(d, n, day(d, 5), "PhilHealth share, 40% of the month's Charity Fund share, RA 11223 (demo)", "CHARITY", "50214990", "20201060", "240000.00");
        post(d, n, day(d, 6), "Ambulance donated to a municipality (demo)", "CHARITY", "50299080", "10105060", "85000.00");
        // Operating Fund
        post(d, n, day(d, 6), "Salaries of the month (demo)", "OPERATING", "50101010", "10102020", "120000.00");
        post(d, n, day(d, 7), "Office supplies (demo)", "OPERATING", "50203010", "10102020", "45000.00");

        var reports = new ReportingDemoSupport(d.ctx());
        var chief = d.user("Carla Chief Accountant");
        var report = reports.save(chief, "Gaming income and fund utilization by account (demo)", true, "GL_LINES",
                List.of("fund", "accountCode", "accountName", "debit:SUM", "credit:SUM"), List.of(), List.of("0|ASC", "1|ASC"));
        reports.scheduleAndRun(chief, report, "MONTHLY", "MONTH_TO_DATE");
    }

    private static LocalDate day(DemoContext d, int dayOfMonth) {
        var x = d.today().withDayOfMonth(1).plusDays(dayOfMonth - 1L);
        return x.isAfter(d.today()) ? d.today() : x;
    }

    private static void post(DemoContext d, int[] n, LocalDate date, String text, String fund, String debit, String credit, String amount) {
        var ref = "DEMO-FU-" + (++n[0]);
        var a = new BigDecimal(amount);
        var lines = new ArrayList<PostingApi.Line>();
        lines.add(new PostingApi.Line(debit, fund, d.ho(), a, null, text, null, null));
        lines.add(new PostingApi.Line(credit, fund, d.ho(), null, a, text, null, null));
        d.as("Carla Chief Accountant", () -> d.tx().execute(s -> d.bean(PostingApi.class).post(new PostingApi.PostingRequest("demo", "DEMO", ref, "POSTED",
                "demo:" + ref, date, date, false, text, lines))));
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("rpt.adhoc_schedule", 1, "rpt.adhoc_schedule_output", 1);
    }
}
