package ph.gov.pcso.fas.checkmanagement.internal;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigPlaceholders;

/**
 * Placeholders for the cash position rules PCSO has not decided (TOR 15.1, 15.2; docs/evidence/tor-15/pcso-decisions.md
 * rows 1 to 4). They are in force until a value is approved, so the reports work out of the box and say on their heading
 * that a placeholder is used; a maker proposes PCSO's value (or this one) on the Settings screen and another person
 * approves it, effective from a date.
 */
@Component
class CashRequirementPlaceholders implements ConfigPlaceholders {

    static final String MARK = "PLACEHOLDER — for PCSO to confirm";

    static final String DUE_RULE = "{\"basis\":\"BILLING_RECEIVED_PLUS_TERMS\",\"defaultTermsDays\":0}";

    static final String BUCKETS = """
            [{"code":"OVERDUE_31","label":"Overdue more than 30 days","to":-31},\
            {"code":"OVERDUE_1_30","label":"Overdue 1 to 30 days","from":-30,"to":-1},\
            {"code":"DUE_0_7","label":"Due today to 7 days","from":0,"to":7},\
            {"code":"DUE_8_30","label":"Due in 8 to 30 days","from":8,"to":30},\
            {"code":"DUE_31_60","label":"Due in 31 to 60 days","from":31,"to":60},\
            {"code":"DUE_61_90","label":"Due in 61 to 90 days","from":61,"to":90},\
            {"code":"DUE_LATER","label":"Due after 90 days","from":91}]""";

    static final String OBLIGATIONS = "false";

    static final String CASH_ACCOUNTS = "{\"accounts\":[\"101\"],\"includeBankAccounts\":true}";

    @Override
    public Map<String, Placeholder> placeholders() {
        var m = new LinkedHashMap<String, Placeholder>();
        m.put(CashRequirementSettings.DUE_RULE_KEY, new Placeholder(DUE_RULE, MARK + " (TOR 15.1): a voucher falls due on its latest billing's "
                + "received date (else its invoice date, else the voucher date) plus the supplier's payment terms; a supplier without terms is "
                + "due at once (0 days). Other bases: INVOICE_DATE_PLUS_TERMS, VOUCHER_DATE_PLUS_TERMS, VOUCHER_DATE_PLUS_FIXED_DAYS with fixedDays."));
        m.put(CashRequirementSettings.BUCKETS_KEY, new Placeholder(BUCKETS, MARK + " (TOR 15.1): the due buckets of the cash requirement report, "
                + "in days from today (negative: overdue). The first has no from and the last no to; each starts the day after the one before."));
        m.put(CashRequirementSettings.OBLIGATIONS_KEY, new Placeholder(OBLIGATIONS, MARK + " (TOR 15.1): whether approved purchase orders not yet "
                + "vouchered count as cash required, as their own section and in the cumulative requirement. Placeholder: not counted."));
        m.put(FundSourcesCashAccounts.KEY, new Placeholder(CASH_ACCOUNTS, MARK + " (TOR 15.2): the accounts counted as cash in the statement of "
                + "sources and application of funds: UACS 101 Cash and Cash Equivalents and every account under it, plus the cash account of "
                + "every PCSO bank account."));
        return m;
    }

    @Override
    public boolean inForceUntilApproved() {
        return true;
    }
}
