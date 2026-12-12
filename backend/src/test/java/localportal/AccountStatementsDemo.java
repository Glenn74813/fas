package localportal;

import java.util.Map;
import ph.gov.pcso.fas.billing.internal.AccountStatementsDemoSupport;
import ph.gov.pcso.fas.organization.OrgDirectory;

/**
 * Increment 94, statements of account (TOR 16.2, 16.3): the Accounting Division (under Finance) billed as an internal
 * customer, so choosing the Finance department lists it; and a branch kiosk account grouped under the demo lessee with
 * a bill, a part payment and an approved credit note, so the lessee's consolidated statement has activity. Synthetic.
 */
final class AccountStatementsDemo implements DemoArea {

    @Override
    public void load(DemoContext d) {
        var division = d.bean(OrgDirectory.class).unitByCodeOn("HO-FIN-ACC", d.today()).orElseThrow().publicId();
        new AccountStatementsDemoSupport(d.ctx()).load(d.user("Bea Billing Officer"), d.user("Bo Billing Supervisor"), d.ho(), division, d.today());
    }

    @Override
    public Map<String, Integer> expected() {
        // two customers and three bills on top of the receivables demo's eleven customers and fifteen bills
        return Map.of("bill.customer", 13, "bill.billing_statement", 18);
    }
}
