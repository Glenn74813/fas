package localportal;

import java.util.Map;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigDemoSupport;

/**
 * Increment 161: one change waiting for approval in each module group of Settings, proposed by the configuration maker
 * on the forms, so the approver (and Demo All Roles) sees a pending change per module and can open "What changes".
 * All values are demo values; each passes its module's own checks, since they run when a change is proposed.
 */
final class SettingsFormsDemo implements DemoArea {

    static final String MAKER = "Ivan Config Maker";

    /** Setting → proposed value, one per module group. */
    static final Map<String, String> CHANGES = Map.of(
            "acct.fx-rate-tolerance", "{\"warnPercent\":3,\"refusePercent\":10}",
            "ar.impairment-rates", "[{\"overDays\":0,\"rate\":0.01},{\"overDays\":31,\"rate\":0.06},{\"overDays\":91,\"rate\":0.25},{\"overDays\":181,\"rate\":0.5},"
                    + "{\"overDays\":366,\"rate\":1}]",
            "ap.late-delivery-penalty", "{\"ratePerDay\":0.001,\"graceDays\":5,\"maxRatio\":0.10,\"rescissionRatio\":0.10}",
            "cash.collection-rules", "{\"acknowledgmentNatures\":[\"SHORTAGE_RESTITUTION\"],\"staleCheckDays\":180,\"acceptPostdatedChecks\":true}",
            "bill.statement-email-monthly", "{\"enabled\":true,\"dayOfMonth\":10,\"delinquentOnly\":true,\"minBalance\":100}",
            "bud.expense-classes", "{\"PS\":[\"50101010\",\"50102010\"],\"MOOE\":[\"50203010\",\"50215030\",\"50299150\"],\"CO\":[\"10605030\",\"10406010\"]}",
            "rev.forfeiture-treatment", "{\"fromFund\":\"PRIZE\",\"toFund\":\"CHARITY\",\"basis\":\"RA 1169 Sec. 6: forfeited prizes form part of the charity fund (demo change)\"}",
            "notifications.templates", "[{\"category\":\"TASK_PENDING\",\"subject\":\"Approval waiting: {subject}\",\"body\":\"Good day, {name}.\\n{body}\\n{link}\","
                    + "\"sms\":\"PCSO FAS: {subject}\"}]",
            "intg.feeds.accounts", "{\"csisFund\":\"CHARITY\",\"csisCharge\":\"50214120\",\"payrollFund\":\"OPERATING\",\"salaries\":\"50101010\",\"pera\":\"50102010\","
                    + "\"dueBir\":\"20201010\",\"dueGsis\":\"20201020\",\"duePagibig\":\"20201030\",\"duePhilhealth\":\"20201040\",\"netPay\":\"20101020\",\"cashInBank\":\"10102020\"}",
            "rpt.export-row-limit", "50000");

    @Override
    public void load(DemoContext d) {
        var cfg = new ConfigDemoSupport(d.ctx());
        long maker = d.user(MAKER);
        var from = d.today().plusMonths(2).withDayOfMonth(1);
        CHANGES.forEach((key, value) -> {
            if (!cfg.pending(maker, key)) {
                cfg.proposeSetting(maker, key, value, from, "Demo: change proposed on the Settings form, waiting for the configuration approver");
            }
        });
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("cfg.config_version WHERE status = 'PENDING_APPROVAL' AND config_key IN ('acct.fx-rate-tolerance', 'ar.impairment-rates', "
                + "'ap.late-delivery-penalty', 'cash.collection-rules', 'bill.statement-email-monthly', 'bud.expense-classes', 'rev.forfeiture-treatment', "
                + "'notifications.templates', 'intg.feeds.accounts', 'rpt.export-row-limit')", 10);
    }
}
