package ph.gov.pcso.fas.cashmanagement.internal;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigPlaceholders;

/**
 * Placeholders for the petty cash settings PCSO has not decided (TOR 17; CL-066, CL-115). None is in force: each is
 * shown on the Settings screen for a maker to propose, changed or as it is, and another person approves.
 */
@Component
class PettyCashPlaceholders implements ConfigPlaceholders {

    static final String MARK = "PLACEHOLDER — for PCSO to confirm";

    @Override
    public Map<String, Placeholder> placeholders() {
        var m = new LinkedHashMap<String, Placeholder>();
        m.put(PettyCashRules.LIQUIDATION_KEY, new Placeholder(
                "{\"advancesAllowed\":true,\"liquidateWithinDays\":5,\"replenishAtPercent\":25,\"countTolerance\":0.00,\"certificationMax\":300.00}",
                MARK + " (CL-115, TOR 17.1, 17.2). Advances: allowed, granted through a petty cash voucher (GAM 2016 Vol. I ch. 6 Sec. 38). "
                        + "Liquidation: as soon as the purpose is served (GAM Sec. 14, COA Circular 97-002); no number of days is fixed there, "
                        + "5 days is our placeholder. Replenishment: when disbursements reach at least 75% of the fund, i.e. cash on hand at "
                        + "25% of the imprest (GAM Sec. 35). Cash count: no difference passes unexplained; a shortage is a receivable from the "
                        + "custodian, who is liable for it, and an overage is miscellaneous income (GAM Sec. 42-43; PD 1445 Sec. 105). "
                        + "Certification in lieu of a receipt: only for an expense of 300.00 or less (COA Circular 2017-001)."));
        m.put(PettyCashRules.KEY, new Placeholder("{\"maxPerVoucher\":15000.00,\"splitWindowDays\":1,\"excludedAccounts\":[\"50101010\"]}",
                MARK + " (CL-066): at most 15,000.00 for each transaction unless allowed by law or COA (GAM 2016 Vol. I ch. 6 Sec. 35); "
                        + "vouchers to the same payee for the same account within a day count together so a purchase is not split; salaries "
                        + "and wages (50101010) are paid through payroll, never from petty cash."));
        return m;
    }
}
