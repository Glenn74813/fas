package localportal;

import java.util.Map;
import ph.gov.pcso.fas.accounting.internal.AccountingDemoSupport;
import ph.gov.pcso.fas.accounting.internal.GlControlsDemoSupport;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Increment 79, GL validation and foreign-exchange controls (TOR 2.1.1, 2.1.11, 2.1.12, 2.1.14, 2.1.16):
 * <ul>
 * <li>the approved foreign-exchange settings from the first of this month: the rate sources PCSO adopts, the closing
 * rate for revaluation (PAS 21 ¶23) and the transaction rate for documents, a 2% warning and 10% refusal against the
 * previous approved rate, and the revaluation reversed on the first day of the next period;</li>
 * <li>a currency (the Hong Kong dollar, or the next one not yet maintained) added on Carla's approval, and the yen's deactivation waiting for her;</li>
 * <li>today's US dollar closing rate, a euro rate 2.6% above the last one waiting for approval and marked for
 * the approver, and the revaluation prepared by Carla, approved by Dante and posted, to be reversed on the first day of next month;</li>
 * <li>a change in an accounting estimate (shorter useful life of ICT equipment, prospective) and a change in accounting
 * policy (a higher capitalization threshold, restating last year), tagged for the PAS 8 note;</li>
 * <li>journal rules from February next year using the new checks: the document date not after the posting date, and
 * particulars on lines whose account starts with 502 (maintenance and other operating expenses).</li>
 * </ul>
 * All figures are demo values.
 */
final class GlControlsDemo implements DemoArea {

    static final String BSP = "BSP reference rate (demo)";
    static final String ADOPTED = "Reference rate adopted for the day (demo)";

    @Override
    public void load(DemoContext d) {
        long ben = d.user("Ben Accountant");
        long carla = d.user("Carla Chief Accountant");
        long dante = d.user("Dante Controller");
        var today = d.today();
        // revalued as of today: the dollar account opened on the 1st holds this month's balance (the demo closes January and
        // February, and last month-end's documents are already at last month-end's rate)
        var asOf = today;
        var from = asOf.withDayOfMonth(1);

        // the approved settings (Ivan proposes, Joy approves)
        var cfg = new ConfigTestSupport(d.ctx());
        long ivan = d.user("Ivan Config Maker");
        long joy = d.user("Joy Config Approver");
        cfg.approved(ivan, joy, "acct.fx-rate-sources", "[\"" + BSP + "\",\"" + ADOPTED + "\"]", from);
        cfg.approved(ivan, joy, "acct.fx-rate-types", "{\"TRANSACTIONS\":\"TRANSACTION\",\"REVALUATION\":\"CLOSING\"}", from);
        cfg.approved(ivan, joy, "acct.fx-rate-tolerance", "{\"warnPercent\":2,\"refusePercent\":10}", from);
        cfg.approved(ivan, joy, "acct.fx-revaluation-auto-reverse", "true", from);

        // currencies: one added on approval, one deactivation waiting
        var fx = new GlControlsDemoSupport(d.ctx());
        // the first of these not yet maintained by an earlier area
        var candidates = new String[][] {{"HKD", "Hong Kong dollar"}, {"AUD", "Australian dollar"}, {"CAD", "Canadian dollar"}, {"CHF", "Swiss franc"}};
        var added = java.util.Arrays.stream(candidates).filter(c -> d.jdbc().sql("SELECT COUNT(*) FROM acct.currency WHERE code = :c")
                .param("c", c[0]).query(Integer.class).single() == 0).findFirst().orElseThrow();
        fx.addCurrency(ben, carla, added[0], added[1], 2, "Prize fund remittances from a foreign partner (demo)");
        fx.setActive(ben, null, "JPY", false, "No yen transactions expected this year (demo)");

        // the closing rate and the revaluation, prepared by Carla and posted on Dante's approval
        fx.rate(ben, carla, "USD", asOf, "57.10", BSP, "CLOSING");
        fx.rate(ben, carla, "EUR", asOf, "61.95", BSP, "CLOSING");
        fx.rate(ben, carla, "GBP", asOf, "73.05", BSP, "CLOSING");
        // the euro rate waits on a day without one (an earlier area leaves today's waiting)
        var eurDay = today.minusDays(1);
        while (d.jdbc().sql("SELECT COUNT(*) FROM acct.exchange_rate WHERE currency_code = 'EUR' AND rate_date = :d AND status IN ('PENDING', 'APPROVED')")
                .param("d", eurDay).query(Integer.class).single() > 0) {
            eurDay = eurDay.minusDays(1);
        }
        fx.rate(ben, null, "EUR", eurDay, "63.00", BSP, "TRANSACTION");
        fx.revaluation(carla, dante, asOf, "Revaluation of foreign-currency balances as of " + asOf + " (demo)");

        // PAS 8: a change in estimate and a change in policy, posted and tagged
        var acct = new AccountingDemoSupport(d.ctx());
        var estimate = acct.draft(ben, today, "Additional depreciation of ICT equipment from its shortened useful life (demo)", d.ho(), "50501050",
                "10605031", "45000.00", null);
        acct.submit(ben, estimate);
        acct.approve(AccountingDemoSupport.JOURNAL_WORKFLOW, estimate, carla);
        fx.tag(carla, estimate, "CHANGE_IN_ESTIMATE", null, "Useful lives of ICT equipment reviewed, memorandum 2026-11 (demo)");
        var policy = acct.draft(ben, today, "ICT items below the new ₱50,000 capitalization threshold expensed, restating last year (demo)", d.ho(),
                "30701010", "10605030", "38500.00", null);
        acct.submit(ben, policy);
        acct.approve(AccountingDemoSupport.JOURNAL_WORKFLOW, policy, carla);
        fx.tag(carla, policy, "CHANGE_IN_ACCOUNTING_POLICY", today.getYear() - 1, "Board resolution no. 41 s. " + today.getYear() + " (demo)");

        // journal rules using ranges, beginnings and field comparisons, from February next year (the January rule kept)
        cfg.validationRules(ivan, joy, "JOURNAL", """
                {"rules":[{"id":"R1","name":"Descriptions say enough","field":"description","check":"MIN_LENGTH","number":10,
                  "message":"Describe the journal in at least 10 characters"},
                  {"id":"R2","name":"Document not after posting","field":"documentDate","check":"AT_MOST_FIELD","otherField":"postingDate"},
                  {"id":"R3","name":"Particulars of operating expenses","field":"particulars","check":"REQUIRED",
                   "when":{"field":"accountCode","op":"STARTS_WITH","values":["502"]},"message":"Explain each maintenance and other operating expense line"}]}""",
                today.withDayOfYear(1).plusYears(1).plusMonths(1));
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("cfg.config_version WHERE config_key LIKE 'acct.fx-%' AND status = 'APPROVED'", 4,
                "acct.currency_change WHERE status = 'APPLIED'", 1,
                "acct.currency_change WHERE status = 'PENDING'", 1,
                "acct.exchange_rate WHERE rate_type = 'CLOSING' AND status = 'APPROVED'", 1,
                "acct.exchange_rate WHERE variance_note IS NOT NULL", 1,
                "acct.fx_revaluation_run WHERE status = 'POSTED'", 1,
                "acct.journal_tag WHERE kind IN ('CHANGE_IN_ESTIMATE', 'CHANGE_IN_ACCOUNTING_POLICY')", 2,
                "acct.journal WHERE entry_kind = 'ADJUSTING'", 1);
    }
}
