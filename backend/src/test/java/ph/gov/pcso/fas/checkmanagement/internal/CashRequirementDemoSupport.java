package ph.gov.pcso.fas.checkmanagement.internal;

import java.util.LinkedHashMap;
import java.util.Map;

/** The placeholder values of the cash position settings (TOR 15.1, 15.2), for the demo to approve as they are. */
public final class CashRequirementDemoSupport {

    private CashRequirementDemoSupport() {
    }

    /** Setting key → its placeholder value, in the order the demo approves them. */
    public static Map<String, String> placeholders() {
        var m = new LinkedHashMap<String, String>();
        m.put(CashRequirementSettings.DUE_RULE_KEY, CashRequirementPlaceholders.DUE_RULE);
        m.put(CashRequirementSettings.BUCKETS_KEY, CashRequirementPlaceholders.BUCKETS);
        m.put(CashRequirementSettings.OBLIGATIONS_KEY, CashRequirementPlaceholders.OBLIGATIONS);
        m.put(FundSourcesCashAccounts.KEY, CashRequirementPlaceholders.CASH_ACCOUNTS);
        return m;
    }
}
