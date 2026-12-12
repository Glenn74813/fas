package localportal;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import ph.gov.pcso.fas.accounting.internal.AccountingDemoSupport;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.organization.OrgDirectory;

/**
 * Journal entry, TOR 4.1-4.9 (increment 76): accruals that reverse themselves (one under its own approval, one sent
 * for approval on its date, whose reversal the job has prepared and which waits for the chief accountant), a draft made
 * from line items of two earlier journals with links to them, and a batch of journal lines received through the API
 * waiting for approval. Accounts follow the demo chart (Revised Chart of Accounts codes); amounts are synthetic.
 */
class JournalEntryDemo implements DemoArea {

    private static final String ACCRUED = "29999990";

    @Override
    public void load(DemoContext d) {
        var acct = new AccountingDemoSupport(d.ctx());
        long ben = d.user("Ben Accountant");
        long carla = d.user("Carla Chief Accountant");
        var adm = d.bean(OrgDirectory.class).unitByCodeOn("HO-ADM", d.today()).orElseThrow().publicId();
        var gs = d.bean(OrgDirectory.class).unitByCodeOn("HO-ADM-GS", d.today()).orElseThrow().publicId();
        // stay out of the demo's closed January and February
        var earliest = d.today().withDayOfYear(1).plusMonths(2);
        var twelveDaysAgo = d.today().minusDays(12).isBefore(earliest) ? d.today() : d.today().minusDays(12);
        var nextMonth = d.today().withDayOfMonth(1).plusMonths(1);

        // TOR 4.7: an accrual whose reversal is prepared on its date and sent for approval (due already: the job prepares it)
        var due = twelveDaysAgo.equals(d.today()) ? nextMonth : twelveDaysAgo.plusDays(10);
        var rent = acct.accrual(ben, twelveDaysAgo, "Accrual of rent of the district office warehouse (demo)", gs, "50299050", ACCRUED, "64000.00",
                due, "FOR_APPROVAL");
        acct.submit(ben, rent);
        acct.approve(AccountingDemoSupport.JOURNAL_WORKFLOW, rent, carla);
        // and one posted on the first day of next month under its own approval
        var fuel = acct.accrual(ben, d.today(), "Accrual of fuel for service vehicles, month end (demo)", gs, "50203090", ACCRUED, "27450.00",
                nextMonth, "AUTO_POST");
        acct.submit(ben, fuel);
        acct.approve(AccountingDemoSupport.JOURNAL_WORKFLOW, fuel, carla);
        acct.runAutoReversals(d.today());

        // TOR 4.5a: lines picked from two earlier journals into a new draft
        var postage = acct.draft(ben, twelveDaysAgo, "Postage and courier for the month (demo)", adm, "50205010", ACCRUED, "5200.00", null);
        acct.submit(ben, postage);
        acct.approve(AccountingDemoSupport.JOURNAL_WORKFLOW, postage, carla);
        var supplies = acct.draft(ben, twelveDaysAgo, "Office supplies issued to the admin office (demo)", adm, "50203010", ACCRUED, "18350.00", null);
        acct.submit(ben, supplies);
        acct.approve(AccountingDemoSupport.JOURNAL_WORKFLOW, supplies, carla);
        acct.copyLines(ben, d.today(), "Postage and supplies for the new month, from last month's entries (demo)",
                List.<Object[]>of(new Object[] {postage, 1}, new Object[] {supplies, 1}, new Object[] {postage, 2}, new Object[] {supplies, 2}));

        // TOR 4.8: a batch of journal lines posted through the API by an interfacing system, waiting for approval
        var date = d.today().toString();
        var rows = List.of(
                row("API-DEMO-0001", date, 1, "50203010", "2450.00", ""),
                row("API-DEMO-0001", date, 2, ACCRUED, "", "2450.00"));
        d.as("Ben Accountant", () -> ImportTestSupport.ingest(d.ctx(), "demo-batch-" + date + "-0001", "JOURNALS", "API-DEMO-0001", rows, 2,
                new BigDecimal("2450.00"), true));
    }

    private static Map<String, String> row(String ref, String date, int line, String account, String debit, String credit) {
        return Map.of("journal_ref", ref, "posting_date", date, "description", "Supplies issued, from the supply system's daily feed (demo)",
                "line_no", Integer.toString(line), "account_code", account, "fund_code", "OPERATING", "org_unit_code", "HO-ADM",
                "line_description", "Feed of " + date + " (demo)", "debit", debit, "credit", credit);
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("acct.journal WHERE auto_reverse_mode = 'FOR_APPROVAL'", 1,
                "acct.journal WHERE auto_reverse_mode = 'AUTO_POST'", 1,
                "acct.journal_copy_source WHERE line_no IS NOT NULL", 4,
                "imp.import_job WHERE channel = 'API' AND status = 'PENDING_APPROVAL'", 1);
    }
}
