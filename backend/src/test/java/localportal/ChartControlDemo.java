package localportal;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import ph.gov.pcso.fas.accounting.internal.ChartControlDemoSupport;

/**
 * Increment 75, chart of accounts control (TOR 3.1-3.7). Two administrator-defined segments: the program, activity or
 * project in the 15-digit UACS PAP format of the DBM (values marked "(demo)", not PCSO's approved PAP list) and PCSO's
 * gaming product lines; account-segment rules (gaming income names its product line; charity expenses take only the
 * charity and medical assistance programs; cash takes no product line); journals carrying segment values for the
 * ledger by segment; a new product line awaiting approval; a scheduled (next month) retitling of an account; and an
 * account created in error, deleted with the Controller's approval, with a second deletion awaiting approval. The chart
 * administrator (Chief Accountant) proposes, the Controller approves; amounts are synthetic.
 */
final class ChartControlDemo implements DemoArea {

    static final String PAP = "PAP";
    static final String GAME = "GAME";

    @Override
    public void load(DemoContext d) {
        var coa = new ChartControlDemoSupport(d.ctx());
        long carla = d.user("Carla Chief Accountant");
        long dante = d.user("Dante Controller");
        long ben = d.user("Ben Accountant");
        var from = LocalDate.of(2020, 1, 1);

        // TOR 3.1: segments defined by the administrator, in order after fund, office and account
        coa.segment(carla, dante, PAP, "Program/Activity/Project (demo)",
                "UACS PAP code of the activity charged (DBM UACS format, 15 digits); demo values", 1, 15, 15, from, "Budget execution by PAP (demo)");
        coa.segment(carla, dante, GAME, "Gaming product line (demo)", "PCSO product line whose sales, prizes and charity fund are recorded", 2, 2, 10,
                from, "Revenue reporting by product line (demo)");
        // TOR 3.6: the lists of values
        for (var v : List.of(new String[] {"100000100001000", "General management and supervision (demo)"},
                new String[] {"200000100001000", "Support to operations (demo)"},
                new String[] {"310100100001000", "Charity assistance program (demo)"},
                new String[] {"310100100002000", "Medical assistance program (demo)"})) {
            coa.value(carla, dante, PAP, v[0], v[1], from, "PAP list for the year (demo)");
        }
        for (var v : List.of(new String[] {"LOTTO", "Lotto games (demo)"}, new String[] {"STL", "Small Town Lottery (demo)"},
                new String[] {"KENO", "Keno (demo)"}, new String[] {"ISW", "Instant sweepstakes / scratch tickets (demo)"})) {
            coa.value(carla, dante, GAME, v[0], v[1], from, "Product lines (demo)");
        }
        coa.value(carla, null, GAME, "EGAMES", "Electronic games (demo)", d.today(), "New product line under the Board resolution (demo)");

        // account-segment rules
        coa.rule(carla, dante, "40202300", GAME, "REQUIRED", "ENTERED", null, from, "Gaming income is reported by product line (demo)");
        coa.rule(carla, dante, "50214120", PAP, "RESTRICTED", "ENTERED", List.of("310100100001000", "310100100002000"), from,
                "Charity expenses are charged only to the charity programs (demo)");
        coa.rule(carla, dante, "101", GAME, "FORBIDDEN", "ALL", null, from, "Cash is not kept by product line (demo)");

        // journals carrying segment values
        var today = d.today();
        coa.journal(ben, carla, today, d.ho(), "Medical assistance to indigent patients, batch 12 (demo)", "50214120", Map.of(PAP, "310100100002000"),
                "10102020", null, "250000.00");
        coa.journal(ben, carla, today, d.ho(), "Lotto sales remitted by the outlets, week 49 (demo)", "10102020", null, "40202300", Map.of(GAME, "LOTTO"),
                "1850000.00");
        coa.journal(ben, carla, today, d.ho(), "Small Town Lottery guaranteed minimum monthly retail receipts (demo)", "10102020", null, "40202300",
                Map.of(GAME, "STL"), "920000.00");
        coa.journal(ben, carla, today, d.ho(), "Courier services for the central office (demo)", "50299990", Map.of(PAP, "100000100001000"), "10102020",
                null, "15000.00");

        // TOR 3.7: a retitling scheduled for next month, approved now
        coa.retitle(ben, dante, "10404180", "Play/Bet Slips, Thermal Rolls and Ticket Paper Inventory (demo revision)",
                today.withDayOfMonth(1).plusMonths(1), "Revised title under the chart update (demo)");

        // TOR 3.5: an account created in error and deleted with approval; another deletion awaiting approval
        coa.newAccount(ben, dante, "50299995", "EXPENSE", "Other Maintenance and Operating Expenses - Miscellaneous (entered in error) (demo)", "50299",
                from, "Requested for miscellaneous charges (demo)");
        coa.delete(carla, dante, "50299995", "Created in error: duplicates 50299990 Other Maintenance and Operating Expenses (demo)");
        coa.newAccount(ben, dante, "50299996", "EXPENSE", "Other Maintenance and Operating Expenses - Sundry (demo)", "50299", from,
                "Requested for sundry charges (demo)");
        coa.delete(carla, null, "50299996", "Never used; sundry charges go to 50299990 (demo)");
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("acct.coa_segment", 2, "acct.coa_segment_value", 8, "acct.coa_segment_rule", 3, "acct.coa_segment_rule_value", 2,
                "acct.coa_segment_change", 14, "acct.journal_line_segment", 4, "acct.account_deleted", 1);
    }
}
