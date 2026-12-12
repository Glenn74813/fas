package localportal;

import java.util.List;
import java.util.Map;
import ph.gov.pcso.fas.financialreporting.internal.ManagementToolsTestSupport;

/**
 * Increment 82, management tools (TOR 7.1-7.8): shared transaction inquiries saved by the chief accountant (only roles
 * holding rpt:adhoc:share may share), so the
 * Transaction inquiry screen opens with queries by batch number, by process owner and by amount range. The drilldown,
 * cumulative balance and exports read the journals the other areas post. Names say "(demo)".
 */
final class ManagementToolsDemo implements DemoArea {

    @Override
    public void load(DemoContext d) {
        var support = new ManagementToolsTestSupport(d.ctx());
        support.savedInquiry(d.user("Carla Chief Accountant"), "Uploaded journal lines, any batch (demo)", List.<String[]>of(
                new String[] {"importBatch", "NOT_BLANK"}));
        support.savedInquiry(d.user("Carla Chief Accountant"), "Expense lines of 50,000 pesos and up (demo)", List.of(
                new String[] {"accountType", "IN", "EXPENSE"}, new String[] {"lineAmount", "GTE", "50000"}));
        support.savedInquiry(d.user("Carla Chief Accountant"), "Payables journals approved by the department manager (demo)", List.of(
                new String[] {"sourceModule", "EQ", "accountspayable"}, new String[] {"approvedBy", "CONTAINS", "Dina"}));
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("rpt.adhoc_report", 13, "rpt.adhoc_report_version", 13);
    }
}
