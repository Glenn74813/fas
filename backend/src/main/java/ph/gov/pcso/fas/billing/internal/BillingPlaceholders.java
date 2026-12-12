package ph.gov.pcso.fas.billing.internal;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigPlaceholders;

/**
 * Placeholders for the billing settings PCSO has not decided (TOR 16, 26; CL-027, CL-079, CL-090, CL-109 to CL-111),
 * each taken from the Philippine rule that applies and citing it. They are in force until PCSO's own value is approved,
 * so billing works out of the box; each is shown on the Settings screen for a maker to propose, changed or as it is.
 */
@Component
class BillingPlaceholders implements ConfigPlaceholders {

    static final String MARK = "Placeholder until PCSO approves its own";

    @Override
    public boolean inForceUntilApproved() {
        return true;
    }

    @Override
    public Map<String, Placeholder> placeholders() {
        var m = new LinkedHashMap<String, Placeholder>();
        m.put(BillingStatements.PENALTY_KEY, new Placeholder("""
                {"ratePerMonth":0.005,"graceDays":0,"revenueCode":"PENALTY","fees":[]}""",
                MARK + " (CL-090, CL-109, CL-110): interest for delay at the legal rate of 6% a year (0.5% a month) from the due date, "
                        + "Civil Code Art. 2209 and 1169, BSP Monetary Board Circular No. 799 s. 2013 (Nacar v. Gallery Frames, G.R. No. 189871). "
                        + "No other fees: a fee needs a legal or contractual basis (a PCSO board resolution or the contract). Credited to "
                        + "Fines and Penalties under the COA Revised Chart of Accounts (revenue code PENALTY)."));
        m.put(Bill.COLLECTION_KEY, new Placeholder("""
                Pay at any PCSO cashier on working days (8:00 AM to 5:00 PM), or by deposit or bank transfer to PCSO's account stated on \
                this bill. Make checks payable to the Philippine Charity Sweepstakes Office. Quote the bill number on every payment; an \
                official receipt is issued for each payment (RR 7-2024). For questions, contact the Billing \
                Section of the Accounting Department.""",
                MARK + " (CL-111): where and how customers pay, following the GAM Vol. I rules on collections (official receipt for every "
                        + "payment, checks payable to the agency). Printed on every bill and statement that gives none of its own."));
        m.put(Bill.PRIORITY_KEY, new Placeholder("[\"PENALTY\",\"INTEREST\",\"PRINCIPAL\"]",
                MARK + " (CL-027): Civil Code Art. 1253 — a payment is applied to interest before principal; penalties are taken first "
                        + "with the interest."));
        m.put(Bill.TAX_KEY, new Placeholder("[{\"code\":\"VAT\",\"name\":\"Value-added tax 12%\",\"rate\":0.12,\"inclusive\":false}]",
                MARK + " (CL-079): NIRC Sec. 108 as amended — 12% VAT on the sale of services and lease of properties; a line is taxed "
                        + "only when its tax code is VAT (exempt or zero-rated services carry none)."));
        m.put(Bill.SELLER_KEY, new Placeholder("""
                {"tin":"000-000-000-00000","name":"Philippine Charity Sweepstakes Office","address":"(PCSO's BIR-registered address — to be entered)",\
                "branchCode":"00000","businessName":"Philippine Charity Sweepstakes Office","email":"","vatRegistered":true,\
                "ptiNumber":"0000000000000000"}""",
                MARK + " (CL-079): the seller block of e-invoices (RR 7-2024 and RR 8-2022: TIN with branch code, registered name and "
                        + "address, Permit to Issue number). Real registration data (TIN, address, e-mail, "
                        + "permit number) is left blank or zeros to be entered; it is not invented."));
        m.put(AccountStatementMail.MONTHLY_KEY, new Placeholder("{\"enabled\":true,\"dayOfMonth\":5,\"delinquentOnly\":false,\"minBalance\":0.01}",
                MARK + " (CL-079): a statement of account every month, after the books of the month are closed (GAM Vol. I: monthly "
                        + "trial balance and reports), to each customer with a balance and an e-mail address on record."));
        m.put(Bill.REALTIME_KEY, new Placeholder("false",
                MARK + " (CL-079): RR 8-2022 (EIS) requires the e-invoices' data to reach the BIR within three days of issue, not at "
                        + "once; the Billing Supervisor releases the day's queue under BIR EIS queue."));
        return m;
    }
}
